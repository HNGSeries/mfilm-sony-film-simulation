#!/usr/bin/env python3
"""M-Film Sony Installer: one window that puts M-Film on a Sony PlayMemories camera.

Open it, plug the camera in, and it installs by itself. The USB and install code is
Sony-PMCA-RE by ma1co (MIT, see PMCA-RE-LICENSE.txt); this file only drives it.

The APK comes from, in this order of preference (highest versionCode wins, a file the
person picks always wins):
  1. an mfilm-*.apk next to the program (next to the .app on macOS),
  2. the APK built into the program (apk/ in the bundle).

Run from source:  PMCA_RE=/path/to/Sony-PMCA-RE python3 mfilm_installer.py
Headless check:   mfilm_installer --selftest report.txt   (no camera needed)
"""

import glob
import io
import os
import queue
import subprocess
import sys
import threading
import time
import traceback

APP_NAME = 'M-Film Sony Installer'
PACKAGE = 'app.mfilm.sony'
FROZEN = getattr(sys, 'frozen', False)
BASE = getattr(sys, '_MEIPASS', os.path.dirname(os.path.abspath(__file__)))

if not FROZEN:
    _pmca = os.environ.get('PMCA_RE') or os.path.join(BASE, 'pmca-re')
    sys.path.insert(0, _pmca)

# pmca prints its progress; keep every line for the log box. In a windowed build
# stdout is None, so this must be in place before pmca is imported.
_log_queue = queue.Queue()


class _LogWriter(io.TextIOBase):
    def __init__(self, parent=None):
        self.parent = parent

    def write(self, s):
        if s:
            _log_queue.put(('log', s))
            if self.parent:
                try:
                    self.parent.write(s)
                except Exception:
                    pass
        return len(s)

    def flush(self):
        if self.parent:
            try:
                self.parent.flush()
            except Exception:
                pass


sys.stdout = _LogWriter(sys.stdout)
sys.stderr = _LogWriter(sys.stderr)

from pmca.apk import ApkParser  # noqa: E402
from pmca import installer  # noqa: E402
from pmca.commands.usb import importDriver, listDevices, scriptRoot  # noqa: E402
from pmca.marketserver.server import LocalMarketServer, ServerContext  # noqa: E402
from pmca.usb.sony import (SonyAppInstallCamera, SonyAppInstallDevice,  # noqa: E402
                           SonyExtCmdCamera, SonyExtCmdDevice)
from pmca.usb.sony import InvalidCommandException  # noqa: E402


def _fast_tls():
    """Give tlslite-ng (the local server the camera downloads the app from) pycryptodomex's AES.

    tlslite only knows the old pycrypto, so it falls back to pure-Python AES: about a minute per MB in
    the frozen app, so the 12 MB app took many minutes. Same algorithms, same chaining: a CBC context
    keeps its IV across records like tlslite's own, and GCM is the standard AEAD.
    """
    from Cryptodome.Cipher import AES as _AES
    from tlslite import recordlayer, tlsconnection
    from tlslite.utils import aes, cipherfactory

    class CBC(aes.AES):
        def __init__(self, key, IV):
            aes.AES.__init__(self, key, 2, IV, 'pycryptodomex')
            self._ctx = _AES.new(bytes(key), _AES.MODE_CBC, bytes(IV))

        def encrypt(self, plaintext):
            return bytearray(self._ctx.encrypt(bytes(plaintext)))

        def decrypt(self, ciphertext):
            return bytearray(self._ctx.decrypt(bytes(ciphertext)))

    class GCM(object):
        isBlockCipher = False
        isAEAD = True
        nonceLength = 12
        tagLength = 16
        implementation = 'pycryptodomex'

        def __init__(self, key):
            self.key = bytes(key)
            self.name = 'aes128gcm' if len(key) == 16 else 'aes256gcm'

        def seal(self, nonce, plaintext, data):
            c = _AES.new(self.key, _AES.MODE_GCM, nonce=bytes(nonce), mac_len=16)
            c.update(bytes(data))
            ct, tag = c.encrypt_and_digest(bytes(plaintext))
            return bytearray(ct + tag)

        def open(self, nonce, ciphertext, data):
            if len(ciphertext) < 16:
                return None
            c = _AES.new(self.key, _AES.MODE_GCM, nonce=bytes(nonce), mac_len=16)
            c.update(bytes(data))
            try:
                return bytearray(c.decrypt_and_verify(bytes(ciphertext[:-16]), bytes(ciphertext[-16:])))
            except ValueError:
                return None

    def createAES(key, IV, implList=None):
        return CBC(key, IV)

    def createAESGCM(key, implList=None):
        return GCM(key)

    for mod in (cipherfactory, recordlayer, tlsconnection):
        if hasattr(mod, 'createAES'):
            mod.createAES = createAES
        if hasattr(mod, 'createAESGCM'):
            mod.createAESGCM = createAESGCM


try:
    if not os.environ.get('MFILM_SLOW_TLS'):
        _fast_tls()
except Exception:  # never stop the installer over a speed-up; tlslite's own AES still works
    traceback.print_exc()


# ---------------------------------------------------------------- APK choice

class Apk(object):
    def __init__(self, path, data, source):
        self.path = path
        self.data = data
        self.source = source  # 'built-in', 'next to the program', 'picked'
        p = ApkParser(io.BytesIO(data))
        self.package = p.getPackageName()
        self.version = p.getVersionName()
        self.code = p.getVersionCode()

    @property
    def label(self):
        return 'M-Film %s' % self.version


def _read_apk(path, source):
    try:
        with open(path, 'rb') as f:
            data = f.read()
        return Apk(path, data, source)
    except Exception:
        return None


def program_dir():
    """The folder the person sees the program in (the .app's folder on macOS)."""
    if not FROZEN:
        return os.path.dirname(os.path.abspath(__file__))
    exe = os.path.abspath(sys.executable)
    d = os.path.dirname(exe)
    if sys.platform == 'darwin' and d.endswith('.app/Contents/MacOS'):
        d = os.path.dirname(os.path.dirname(os.path.dirname(d)))
    return d


def find_apks():
    found = []
    for path in sorted(glob.glob(os.path.join(BASE, 'apk', '*.apk'))):
        a = _read_apk(path, 'built-in')
        if a:
            found.append(a)
    beside = program_dir()
    for path in sorted(glob.glob(os.path.join(beside, '*.apk'))):
        a = _read_apk(path, 'next to the program')
        if a:
            found.append(a)
    return [a for a in found if a.package == PACKAGE]


def best_apk(apks):
    if not apks:
        return None
    # newest versionCode; on a tie the file next to the program wins
    return sorted(apks, key=lambda a: (a.code, a.source != 'built-in'))[-1]


# ---------------------------------------------------------------- cameras

# Bodies M-Film is made for (same list as app/.../CameraBody.SUPPORTED). Tested = run on a real body.
# The last field is the first app build (versionCode) that knows the body: 110 = 1.0.0 rc1 (the a5100,
# a6000, a6300 and a6500), 120 = 0.1.0 for every body (the a7, RX, NEX and HX/WX bodies).
CAMERAS = (
    ('ILCE-5000', 'Sony a5000', True, 0),
    ('ILCE-6000', 'Sony a6000', True, 110),
    ('ILCE-5100', 'Sony a5100', True, 110),
    ('ILCE-6300', 'Sony a6300', False, 110),
    ('ILCE-6500', 'Sony a6500', True, 110),
    ('ILCE-7', 'Sony a7', False, 120),
    ('ILCE-7R', 'Sony a7R', False, 120),
    ('ILCE-7S', 'Sony a7S', False, 120),
    ('ILCE-7M2', 'Sony a7 II', True, 120),
    ('ILCE-7RM2', 'Sony a7R II', False, 120),
    ('ILCE-7SM2', 'Sony a7S II', False, 120),
    ('DSC-RX100M3', 'Sony RX100 III', False, 120),
    ('DSC-RX100M4', 'Sony RX100 IV', False, 120),
    ('DSC-RX100M5', 'Sony RX100 V', False, 120),
    ('DSC-RX10M2', 'Sony RX10 II', False, 120),
    ('DSC-RX10M3', 'Sony RX10 III', False, 120),
    ('DSC-RX1RM2', 'Sony RX1R II', False, 120),
    ('NEX-5R', 'Sony NEX-5R', True, 120),
    ('NEX-5T', 'Sony NEX-5T', False, 120),
    ('NEX-6', 'Sony NEX-6', False, 120),
    ('DSC-HX60', 'Sony HX60', False, 120),
    ('DSC-HX60V', 'Sony HX60V', False, 120),
    ('DSC-HX90', 'Sony HX90', False, 120),
    ('DSC-HX90V', 'Sony HX90V', False, 120),
    ('DSC-HX400', 'Sony HX400', False, 120),
    ('DSC-HX400V', 'Sony HX400V', False, 120),
    ('DSC-WX500', 'Sony WX500', False, 120),
)
# Other PlayMemories bodies, only so the window can name them (M-Film isn't made for these yet).
OTHER_NAMES = {'ILCE-QX1': 'Sony QX1'}


def _camera(model):
    m = (model or '').strip().strip('\0').upper()
    for c in CAMERAS:
        if m == c[0]:
            return c
    return None


def camera_info(model):
    """(display name, kind) for a model name such as 'ILCE-6000'. kind: tested, untested, other."""
    c = _camera(model)
    if c is not None:
        return c[1], 'tested' if c[2] else 'untested'
    m = (model or '').strip().strip('\0').upper()
    return OTHER_NAMES.get(m) or (model or '').strip().strip('\0') or 'Unknown camera', 'other'


def camera_note(model, apk):
    """One line for the window about this camera and this app file; None if there is nothing to say."""
    name, kind = camera_info(model)
    if kind == 'other':
        return 'other', ('%s: M-Film isn\'t made for this camera yet. It may not work, and darkroom colours will be '
                         'off. Press "Install anyway" only if you want to try.' % name)
    c = _camera(model)
    if apk is not None and c is not None and apk.code < c[3]:
        return 'old', ('%s: this app file (%s) is too old for this camera. Get the newer installer, or put a newer '
                       'mfilm-*.apk next to it.' % (name, apk.label))
    if kind == 'untested':
        return 'untested', '%s found. Made for this camera, not yet tested on one: please send us MFILM.LOG.' % name
    return 'tested', '%s found.' % name


def supported_line():
    return 'Works with: a5000, a5100, a6000, a6300, a6500, a7 / a7 II series, RX100 III-V, RX10 II-III, RX1R II, ' \
        'NEX-5R/5T/6, HX60, HX90, HX400, WX500'


# ---------------------------------------------------------------- camera work

MSG = {
    'search': 'Looking for the camera… Plug in the USB cable and turn the camera on.',
    'none': 'No camera yet. Check that it is on and that USB Connection is set to MTP.',
    'many': 'More than one camera is connected. Unplug all but one.',
    # Mass Storage needs the macOS storage driver out of the way, which only root can do (see _patch_mac_detach)
    'mode': 'The camera is in a USB mode that can\'t be used. Set USB Connection to MTP%s.'
            % ('' if sys.platform == 'darwin' else ' or Mass Storage'),
    'switch': 'Camera found. Switching it to app install mode…',
    'noapps': 'This camera can\'t install apps (it isn\'t a PlayMemories camera).',
    'ask': 'M-Film isn\'t made for this camera yet.',
    'old': 'This app file is too old for this camera.',
    'timeout': 'The camera didn\'t switch to install mode. Unplug and plug it back in; the installer keeps trying.',
    'install': 'Installing… Don\'t unplug the camera.',
    'done': 'Done! M-Film is installed. Unplug the camera and find it in MENU › Application List.',
    'fail': 'The install didn\'t finish. Unplug the camera, plug it back in and press "Try again".',
    'battery': 'The camera\'s battery is too low to install. Unplug the camera, charge the battery (or put in a full '
               'one), then plug it back in and press "Try again".',
    'busy': 'A camera is connected, but the Mac won\'t let the installer use it (Access denied). Quit Photos, '
            'Image Capture, Preview and any other camera app, check that USB Connection is set to MTP, then unplug '
            'the camera and plug it back in.',
}


def _say(kind, text=None, percent=None):
    _log_queue.put(('status', (kind, text or MSG.get(kind, kind), percent)))


_noted = {}


def _note(key, text):
    """Print a log line only when it differs from the last one with this key (the scan repeats every 2 s)."""
    if _noted.get(key) != text:
        _noted[key] = text
        if text:
            print(text)


def _describe(e):
    """One log line for an exception: type, message, errno, where it was raised, and what it was raised from.

    PMCA-RE turns a failed USB read/write into GenericUsbException() with no message (the empty "Scan error:"
    in issue #16), so the libusb error it came from (__context__) is the useful part."""
    parts = []
    seen = set()
    while e is not None and id(e) not in seen and len(parts) < 4:
        seen.add(id(e))
        text = str(e).strip()
        part = type(e).__name__ + (': %s' % text if text else ' (no message)')
        en = getattr(e, 'errno', None)
        if en is not None and '[Errno' not in text:
            part += ' [errno %s]' % en
        tb = traceback.extract_tb(e.__traceback__) if e.__traceback__ else None
        if tb:
            f = tb[-1]
            part += ' at %s:%d %s()' % (os.path.basename(f.filename), f.lineno, f.name)
        parts.append(part)
        e = e.__cause__ or e.__context__
    return ' <- '.join(parts)


def _access_denied(e):
    """True if this exception, or one it was raised from, is a USB 'Access denied' (errno 13, LIBUSB_ERROR_ACCESS)."""
    import errno
    seen = set()
    while e is not None and id(e) not in seen:
        seen.add(id(e))
        if getattr(e, 'errno', None) == errno.EACCES or getattr(e, 'backend_error_code', None) == -3 \
                or 'Access denied' in str(e):
            return True
        e = e.__cause__ or e.__context__
    return False


def _low_battery(e):
    """True if the camera refused the install for its battery: 'Communication error 505: ... (Low battery for install)'."""
    return 'low battery' in str(e).lower()


def _milestone(n):
    """True for 1, 2, 5, 10, 20, 50, 100, ..."""
    while n >= 10 and n % 10 == 0:
        n //= 10
    return n in (1, 2, 5)


class _MacCameraGuard(object):
    """Keeps macOS's camera services off the camera while the installer works (issues #16, #17).

    ptpcamerad (Photos and Image Capture's import service) opens every MTP camera, and then nothing else can.
    launchd starts it again within about 0.1 s of being stopped, and System Integrity Protection does not let
    launchctl turn it off, so stopping it once before a scan is not enough: the new one has the camera back
    before the scan gets there. This stops it over and over, every PERIOD seconds, from the first scan until the
    install ends; the camera reconnects in the middle, when it switches to app install mode. Nothing is changed
    on the Mac: the service is back as soon as this stops."""
    NAMES = ('ptpcamerad', 'PTPCamera', 'mscamerad-xpc')
    PERIOD = .05

    def __init__(self):
        self.stopped = 0
        self._end = threading.Event()
        self._thread = None

    def __enter__(self):
        if sys.platform == 'darwin':
            self._thread = threading.Thread(target=self._loop, daemon=True)
            self._thread.start()
        return self

    def __exit__(self, *exc):
        self._end.set()
        if self._thread:
            self._thread.join(6)
            print('macOS camera service: stopped %d time%s in all' % (self.stopped, '' if self.stopped == 1 else 's'))

    def _loop(self):
        while not self._end.is_set():
            text = None
            try:
                text = self.sweep()
            except Exception as e:
                text = 'could not stop it: %s' % _describe(e)
            _note('guard', text and 'macOS camera service: %s' % text)  # logged when the text changes
            self._end.wait(1 if text else self.PERIOD)

    def sweep(self):
        """Stop whichever of NAMES runs now. Returns what went wrong, or None."""
        # KILL, not TERM: a service that tidies up first keeps the camera for longer.
        # pkill exit 0: it signalled at least one process. Exit 1: none matched, but also when kill() was refused
        # (EPERM), which only shows on stderr. Anything else: pkill itself failed.
        p = subprocess.run(['/usr/bin/pkill', '-KILL', '-x', '|'.join(self.NAMES)], stdout=subprocess.DEVNULL,
                           stderr=subprocess.PIPE, text=True, timeout=5)
        lines = (p.stderr or '').strip().splitlines()
        err = lines[0].strip() if lines else ''
        if p.returncode == 0:
            self.stopped += 1
            if _milestone(self.stopped):
                print('macOS camera service: stopped (it can hold the camera), %d time%s this run'
                      % (self.stopped, '' if self.stopped == 1 else 's'))
            return None
        if p.returncode == 1:
            return ('could not stop it: %s' % err) if err else None
        return 'could not stop it (pkill exit %s%s)' % (p.returncode, ': ' + err if err else '')


_detach_patched = False


def _patch_mac_detach():
    """macOS: let a failed "detach kernel driver" pass, as on macOS before libusb could detach at all.

    PMCA-RE's libusb backend calls detach_kernel_driver(0) whenever something on the Mac has the camera's
    interface open (ptpcamerad, Photos, a mass-storage driver). libusb 1.0.27 only allows that as root or with the
    com.apple.vm.device-access entitlement (darwin_usb.c darwin_detach_kernel_driver), and this app is neither, so
    it always fails with Errno 13 and PMCA-RE only lets NotImplementedError pass. Without the detach the next
    step simply claims the interface: it works if nothing holds it, and fails with the same Access denied if
    something does. As root the detach works and nothing here changes."""
    global _detach_patched
    if sys.platform != 'darwin' or _detach_patched:
        return
    _detach_patched = True
    try:
        import usb.core
        from pmca.usb.driver.generic import libusb as pmca_libusb
    except Exception as e:
        print('USB setup: %s' % _describe(e))
        return
    original = pmca_libusb.UsbBackend.reset

    def reset(self):
        try:
            original(self)
        except usb.core.USBError as e:
            if not _access_denied(e):
                raise
            _note('detach', 'macOS would not hand over the camera (%s); trying without' % _describe(e))

    pmca_libusb.UsbBackend.reset = reset


def _mac_info():
    if sys.platform != 'darwin':
        return
    import platform
    try:
        uid = os.geteuid()
        print('macOS %s, %s, user id %d%s' % (platform.mac_ver()[0], platform.machine(), uid,
                                              ' (root)' if uid == 0 else ''))
    except Exception as e:
        print('macOS info: %s' % _describe(e))


def _driver():
    # Windows: built-in MTP / mass-storage drivers only (no libusb driver needed).
    # macOS: libusb (bundled).
    _patch_mac_detach()
    return importDriver('native' if sys.platform == 'win32' else None)


def _scan(driver):
    return list(listDevices(driver, True))


def _install(device, apk):
    cert = os.path.join(scriptRoot, 'certs', 'localtest.me.pem')
    with ServerContext(LocalMarketServer(cert)) as server:
        server.setApk(apk.data)
        xpd = server.getXpd()

        def status(s):
            print('%s %d%%' % (s.message, s.percent))
            _say('install', '%s  %d%%' % (MSG['install'], s.percent), s.percent)

        result = installer.install(SonyAppInstallCamera(device), *server.server_address, xpd, status)
        if result.code != 0:
            raise Exception('Communication error %d: %s' % (result.code, result.message))
        return server.getResult()


def run(apk, stop, allow_other=None):
    """Wait for one camera, install, return True on success. Runs on a worker thread.

    allow_other: an Event the window sets when the person presses "Install anyway" for a camera that is not in
    CAMERAS. None (command line) means install anyway."""
    print('Installing %s (%s, versionCode %s) from %s' % (apk.label, apk.package, apk.code, apk.source))
    _mac_info()
    with _MacCameraGuard(), _driver() as driver:
        denied_since = None  # the camera is there but macOS has had it since then
        while not stop.is_set():
            denied = False
            try:
                devices = _scan(driver)
                _note('scan', None)
            except Exception as e:
                _note('scan', 'Scan error: %s' % _describe(e))
                denied = sys.platform == 'darwin' and _access_denied(e)  # the 'busy' text is about the Mac
                devices = []
            if denied:
                # the guard is winning it back: try again at once, and ask for help only if that takes long
                denied_since = denied_since or time.monotonic()
                if time.monotonic() - denied_since > 8:
                    _say('busy')
                stop.wait(.1)
                continue
            denied_since = None
            if not devices:
                _say('none')
                stop.wait(2)
                continue
            if len(devices) > 1:
                _say('many')
                stop.wait(2)
                continue
            device = devices[0]

            if isinstance(device, SonyExtCmdDevice):
                try:
                    model = SonyExtCmdCamera(device).getCameraInfo().modelName
                except Exception as e:
                    model = None
                    print('Could not read the camera model: %s' % _describe(e))
                if model is not None:
                    print('Camera model: %s' % model)
                    kind, note = camera_note(model, apk)
                    _log_queue.put(('camera', (kind, note)))
                    if kind == 'old':
                        _say('old', note, 0)
                        return False
                    if kind == 'other' and allow_other is not None and not allow_other.is_set():
                        _say('ask', note, 0)
                        while not allow_other.is_set():
                            if stop.wait(.3):
                                return False
                        print('Installing on %s at the person\'s request' % model)
                _say('switch')
                print('Switching to app install mode')
                try:
                    SonyExtCmdCamera(device).switchToAppInstaller()
                except InvalidCommandException:
                    _say('noapps')
                    return False
                device = None
                for _ in range(60):
                    if stop.wait(.5):
                        return False
                    try:
                        found = _scan(driver)
                    except Exception as e:
                        _note('scan', 'Scan error while switching: %s' % _describe(e))
                        continue
                    if len(found) == 1 and isinstance(found[0], SonyAppInstallDevice):
                        device = found[0]
                        break
                if device is None:
                    _say('timeout')
                    stop.wait(3)
                    continue

            if isinstance(device, SonyAppInstallDevice):
                _say('install', percent=0)
                _install(device, apk)
                print('Task completed successfully')
                _say('done', percent=100)
                return True

            _say('mode')
            stop.wait(2)
    return False


# ---------------------------------------------------------------- self test

def selftest(report_path):
    """No camera needed: APK parses, local market server starts, USB drivers load."""
    ok = True
    lines = []

    def step(name, fn):
        nonlocal ok
        try:
            r = fn()
            lines.append('OK   %s%s' % (name, (': %s' % r) if r is not None else ''))
            return r
        except Exception:
            ok = False
            lines.append('FAIL %s\n%s' % (name, traceback.format_exc()))

    lines.append('%s selftest, frozen=%s, platform=%s, python=%s' % (APP_NAME, FROZEN, sys.platform, sys.version.split()[0]))
    apks = step('find APKs', lambda: ['%s %s (%s) %s' % (a.package, a.version, a.code, a.source) for a in find_apks()])
    apk = best_apk(find_apks()) if apks is not None else None
    if apk is None:
        ok = False
        lines.append('FAIL no %s APK found' % PACKAGE)
    else:
        lines.append('OK   would install %s, %d bytes' % (apk.label, len(apk.data)))

    def server():
        cert = os.path.join(scriptRoot, 'certs', 'localtest.me.pem')
        with ServerContext(LocalMarketServer(cert)) as s:
            if apk:
                s.setApk(apk.data)
            return '%d bytes of task data, port %d' % (len(s.getXpd()), s.server_address[1])
    step('local market server', server)

    def handshake(ciphers):
        # The camera talks TLS to the local server (AES-CBC); the first real-camera run failed here in the
        # frozen build, so do a real handshake and one request
        import socket
        import ssl

        def go():
            cert = os.path.join(scriptRoot, 'certs', 'localtest.me.pem')
            with ServerContext(LocalMarketServer(cert)) as s:
                s.setApk(apk.data if apk else b'\0' * 100000)
                t0 = time.time()
                ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
                ctx.check_hostname = False
                ctx.verify_mode = ssl.CERT_NONE
                ctx.minimum_version = ssl.TLSVersion.TLSv1_2
                ctx.maximum_version = ssl.TLSVersion.TLSv1_2
                ctx.set_ciphers(ciphers)
                with socket.create_connection(s.server_address, timeout=120) as raw:
                    with ctx.wrap_socket(raw) as c:
                        c.sendall(b'GET / HTTP/1.0\r\n\r\n')
                        # the server keeps the connection open (Keep-Alive): read headers, then Content-Length
                        data = b''
                        while b'\r\n\r\n' not in data:
                            d = c.recv(65536)
                            if not d:
                                break
                            data += d
                        head, _, data = data.partition(b'\r\n\r\n')
                        size = int([l.split(b':')[1] for l in head.split(b'\r\n')
                                    if l.lower().startswith(b'content-length')][0])
                        while len(data) < size:
                            d = c.recv(1 << 20)
                            if not d:
                                break
                            data += d
                        if len(data) < 1000:
                            raise Exception('reply only %d bytes' % len(data))
                        return '%s, %s, sent the app (%d bytes) in %.1f s' % (
                            c.version(), c.cipher()[0], len(data), time.time() - t0)
        return go

    step('TLS handshake, AES-CBC', handshake('AES128-SHA:@SECLEVEL=0'))
    step('TLS handshake, AES-GCM', handshake('AES128-GCM-SHA256:@SECLEVEL=0'))

    step('camera list', lambda: '%s; ILCE-6000 -> %s; ILCE-7R -> %s' % (
        supported_line(), camera_note('ILCE-6000', apk)[0], camera_note('ILCE-7R', apk)[0]))

    def errors():
        # issue #16: a libusb Access denied hidden inside PMCA-RE's empty GenericUsbException must still be seen
        import usb.core
        from pmca.usb.driver.generic import GenericUsbException
        try:
            try:
                raise usb.core.USBError('Access denied (insufficient permissions)', -3, 13)
            except usb.core.USBError:
                raise GenericUsbException()
        except Exception as e:
            line = _describe(e)
            if not (_access_denied(e) and 'GenericUsbException (no message)' in line and '[Errno 13]' in line):
                raise Exception('not recognised: %s' % line)
        if _access_denied(Exception('Communication error 1: x')):
            raise Exception('false Access denied')
        # an a5000, 2026-12-29: the whole app was sent, then the camera said this
        if not _low_battery(Exception('Communication error 505: Error completed (Low battery for install)')) \
                or _low_battery(Exception('Communication error 1: x')):
            raise Exception('low battery not told apart')
        return 'Access denied seen through PMCA-RE\'s empty exception'
    step('USB error reporting', errors)

    def guard():
        # stops the real services for a moment (nothing else uses them on a test machine)
        if sys.platform != 'darwin':
            return 'not a Mac, nothing to do'
        # a stand-in with a service's name must be gone at once, and so must the one started after it
        import shutil
        import tempfile
        if not os.environ.get('CI'):
            return 'skipped, needs a compiler'
        folder = tempfile.mkdtemp()
        try:
            fake = os.path.join(folder, 'PTPCamera')
            with open(fake + '.c', 'w') as f:
                f.write('#include <unistd.h>\nint main(void) { sleep(30); return 0; }\n')
            subprocess.run(['/usr/bin/cc', '-o', fake, fake + '.c'], check=True, capture_output=True, timeout=60)
            alone = subprocess.Popen([fake])
            try:
                alone.wait(timeout=1)
                raise Exception('the stand-in ended by itself with %s' % alone.returncode)
            except subprocess.TimeoutExpired:
                pass
            with _MacCameraGuard() as g:
                for p in (alone, None):
                    code = (p or subprocess.Popen([fake])).wait(timeout=5)
                    if code != -9:
                        raise Exception('the stand-in ended with %s' % code)
            return 'stopped %d times' % g.stopped
        finally:
            shutil.rmtree(folder, ignore_errors=True)
    step('macOS camera service guard', guard)

    def usb():
        with _driver() as d:
            n = len(_scan(d))
        extra = ''
        if sys.platform == 'darwin':
            from pmca.usb.driver.generic import libusb as pmca_libusb
            if '_patch_mac_detach' not in pmca_libusb.UsbBackend.reset.__qualname__:
                raise Exception('macOS detach fix not in place')
            extra = ', macOS detach fix in place'
        return '%d Sony camera(s) connected%s' % (n, extra)
    step('USB drivers', usb)

    def window():
        import tkinter
        return 'Tk %s' % tkinter.TkVersion
    step('window toolkit', window)

    lines.append('RESULT %s' % ('PASS' if ok else 'FAIL'))
    with open(report_path, 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')
    return 0 if ok else 1


# ---------------------------------------------------------------- window

def gui():
    import tkinter as tk
    import tkinter.font as tkfont
    from tkinter import filedialog, ttk

    BG, PANEL, FG, DIM, AMBER, GREEN, RED = '#16120f', '#221c17', '#f3ece4', '#a89a8c', '#f2b230', '#7fd18b', '#ff7a6b'

    root = tk.Tk()
    root.title(APP_NAME)
    root.configure(bg=BG)
    root.minsize(560, 520)
    try:
        root.iconphoto(True, tk.PhotoImage(file=os.path.join(BASE, 'icon.png')))
    except Exception:
        pass

    families = set(tkfont.families())
    family = next((f for f in ('Segoe UI', 'Helvetica Neue', 'Helvetica', 'Noto Sans', 'DejaVu Sans') if f in families), None)
    big = 20 if sys.platform == 'darwin' else 16
    base = 13 if sys.platform == 'darwin' else 10
    F = lambda size, weight='normal': (family, size, weight) if family else ('TkDefaultFont', size, weight)

    style = ttk.Style(root)
    style.theme_use('clam')
    style.configure('M.Horizontal.TProgressbar', troughcolor=PANEL, background=AMBER, bordercolor=PANEL,
                    lightcolor=AMBER, darkcolor=AMBER, thickness=10)

    wrap = tk.Frame(root, bg=BG, padx=24, pady=20)
    wrap.pack(fill='both', expand=True)

    head = tk.Frame(wrap, bg=BG)
    head.pack(fill='x')
    try:
        logo = tk.PhotoImage(file=os.path.join(BASE, 'icon-64.png'))
        tk.Label(head, image=logo, bg=BG).pack(side='left', padx=(0, 14))
        root._logo = logo
    except Exception:
        pass
    titles = tk.Frame(head, bg=BG)
    titles.pack(side='left', fill='x')
    tk.Label(titles, text='Install M-Film on your Sony camera', font=F(big, 'bold'), fg=FG, bg=BG, anchor='w').pack(fill='x')
    apk_label = tk.Label(titles, text='', font=F(base), fg=DIM, bg=BG, anchor='w', justify='left')
    apk_label.pack(fill='x')
    tk.Label(titles, text=supported_line(), font=F(base), fg=DIM, bg=BG, anchor='w', justify='left').pack(fill='x')

    steps = tk.Frame(wrap, bg=PANEL, padx=16, pady=12)
    steps.pack(fill='x', pady=(18, 14))
    for n, t in enumerate((
            'On the camera: MENU › Setup › USB Connection › MTP',
            'Connect the camera to this computer with a USB cable.',
            'Wait. The installer finds the camera and installs M-Film by itself (about a minute).')):
        row = tk.Frame(steps, bg=PANEL)
        row.pack(fill='x', pady=3)
        tk.Label(row, text=str(n + 1), font=F(base, 'bold'), fg=BG, bg=AMBER, width=2).pack(side='left')
        tk.Label(row, text=t, font=F(base), fg=FG, bg=PANEL, anchor='w', justify='left',
                 wraplength=460).pack(side='left', fill='x', padx=10)

    status = tk.Label(wrap, text='', font=F(base + 2, 'bold'), fg=AMBER, bg=BG, anchor='w', justify='left',
                      wraplength=500)
    status.pack(fill='x')
    bar = ttk.Progressbar(wrap, style='M.Horizontal.TProgressbar', mode='indeterminate', length=500)
    bar.pack(fill='x', pady=(8, 12))

    buttons = tk.Frame(wrap, bg=BG)
    buttons.pack(fill='x')

    logbox = tk.Text(wrap, height=8, width=60, bg=PANEL, fg=DIM, insertbackground=FG, relief='flat',
                     font=('Menlo', base - 1) if sys.platform == 'darwin' else ('Consolas', base - 1),
                     wrap='word', padx=8, pady=6, highlightthickness=0, bd=0)
    logbox.pack(fill='both', expand=True, pady=(12, 0))

    camera_line = tk.Label(wrap, text='', font=F(base), fg=DIM, bg=BG, anchor='w', justify='left', wraplength=500)
    camera_line.pack(fill='x', before=status)

    state = {'apk': None, 'stop': threading.Event(), 'thread': None, 'allow': threading.Event()}

    def show_apk():
        a = state['apk']
        if a is None:
            apk_label.config(text='No M-Film app file (mfilm-*.apk) found. Press "Choose APK…".', fg=RED)
        else:
            where = {'built-in': 'built in', 'next to the program': 'file next to the installer',
                     'picked': 'chosen file'}[a.source]
            apk_label.config(text='Will install %s  (%s)' % (a.label, where), fg=DIM)

    def set_status(kind, text, percent):
        color = {'done': GREEN, 'fail': RED, 'noapps': RED, 'old': RED, 'busy': RED, 'battery': RED}.get(kind, AMBER)
        if kind == 'ask':
            anyway.pack(side='left', padx=(0, 8), after=retry)
        else:
            anyway.pack_forget()
        status.config(text=text, fg=color)
        if percent is None:
            if str(bar.cget('mode')) != 'indeterminate':
                bar.config(mode='indeterminate')
            bar.start(12)
        else:
            bar.stop()
            bar.config(mode='determinate', maximum=100, value=percent)

    def worker(apk, stop):
        try:
            ok = run(apk, stop, state['allow'])
            if not ok and not stop.is_set():
                _log_queue.put(('end', False))
            elif ok:
                _log_queue.put(('end', True))
        except Exception as e:
            traceback.print_exc()
            _say('battery' if _low_battery(e) else 'fail', percent=0)
            _log_queue.put(('end', False))

    def start():
        if state['thread'] and state['thread'].is_alive():
            return
        if state['apk'] is None:
            set_status('fail', 'There is no app file to install.', 0)
            return
        retry.config(state='disabled')
        state['stop'] = threading.Event()
        state['allow'] = threading.Event()
        camera_line.config(text='')
        _say('search')
        t = threading.Thread(target=worker, args=(state['apk'], state['stop']), daemon=True)
        state['thread'] = t
        t.start()

    def pick():
        path = filedialog.askopenfilename(title='Choose the M-Film app file (.apk)', filetypes=[('Android app', '*.apk')])
        if not path:
            return
        a = _read_apk(path, 'picked')
        if a is None or a.package != PACKAGE:
            set_status('fail', 'That file isn\'t the M-Film Sony app.', 0)
            return
        state['apk'] = a
        show_apk()
        if not (state['thread'] and state['thread'].is_alive()):
            start()

    def copy_log():
        root.clipboard_clear()
        root.clipboard_append(logbox.get('1.0', 'end'))

    def mkbtn(text, cmd, primary=False):
        # A Label, not a Button: macOS draws tk.Button in its own colours and ignores ours
        fg, bg = (BG, AMBER) if primary else (FG, PANEL)
        b = tk.Label(buttons, text=text, font=F(base, 'bold' if primary else 'normal'), fg=fg, bg=bg,
                     disabledforeground='#6b5a3a' if primary else DIM, padx=14, pady=6, cursor='hand2')
        b.bind('<Button-1>', lambda e: None if str(b.cget('state')) == 'disabled' else cmd())
        b.pack(side='left', padx=(0, 8))
        return b

    retry = mkbtn('Try again', start, primary=True)
    anyway = mkbtn('Install anyway', lambda: state['allow'].set(), primary=True)
    anyway.pack_forget()
    mkbtn('Choose APK…', pick)
    mkbtn('Copy log', copy_log)

    def pump():
        try:
            while True:
                kind, payload = _log_queue.get_nowait()
                if kind == 'log':
                    logbox.insert('end', payload)
                    logbox.see('end')
                elif kind == 'status':
                    set_status(*payload)
                elif kind == 'camera':
                    ckind, note = payload
                    if ckind in ('tested', 'untested'):
                        camera_line.config(text=note, fg=GREEN if ckind == 'tested' else AMBER)
                    else:
                        camera_line.config(text='')
                elif kind == 'end':
                    retry.config(state='normal')
                    if payload is False and "didn't finish" not in status.cget('text') \
                            and status.cget('fg') != RED:
                        set_status('fail', MSG['fail'], 0)
        except queue.Empty:
            pass
        root.after(80, pump)

    def on_close():
        state['stop'].set()
        root.destroy()

    root.protocol('WM_DELETE_WINDOW', on_close)
    state['apk'] = best_apk(find_apks())
    show_apk()
    pump()
    root.after(300, start)
    root.mainloop()


def main():
    if len(sys.argv) >= 3 and sys.argv[1] == '--selftest':
        sys.exit(selftest(sys.argv[2]))
    gui()


if __name__ == '__main__':
    main()
