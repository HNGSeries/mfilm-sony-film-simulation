# M-Film Sony Installer

A portable program (nothing to install) that puts M-Film on a Sony PlayMemories camera:
open it, plug the camera in, and it installs by itself. Guide: `docs/installer.md` (English), `docs/installer-th.md` (Thai).

- Windows: `MFilm-Sony-Installer-Windows.exe` (one file).
- macOS: `MFilm-Sony-Installer-Mac-Apple-Silicon.zip` or `-Mac-Intel.zip` (one `.app`, macOS 11 or later).

## How it works

`mfilm_installer.py` is a small Tk window around **Sony-PMCA-RE** by ma1co (MIT, shipped inside as
`PMCA-RE-LICENSE.txt`), pinned in the workflow to commit `a82f5baa`. It does what
`pmca-console install -f <apk>` does: find the camera over USB, switch it to app-install mode, serve the
APK from a local server on 127.0.0.1:4443 (no internet needed), and show the camera's progress.
The camera fetches the app from that server over TLS (tlslite-ng). Two changes make that work in a frozen
app and fast: tlslite's `.py` files ship inside (its pure-Python AES reads its own source lines and failed
with `'NoneType' object is not iterable` without them), and AES-CBC/GCM go through pycryptodomex instead of
pure Python (12 MB in about 1 s instead of 15 s or more). `--selftest` does a real TLS download of the APK. It keeps
looking for a camera every 2 seconds, so the order of opening the program and plugging in does not matter.

Cameras: before switching the camera to install mode the installer reads its model name (PMCA-RE
`getCameraInfo`). `CAMERAS` in `mfilm_installer.py` (same list as the app's `CameraBody.SUPPORTED`) says which
bodies M-Film is made for and which were tested. Another PlayMemories body waits for "Install anyway"; an
app file older than versionCode 110 (a5000 only) is refused on the a5100 to a6500. When the app gains a body,
add it to both lists.

USB: Windows uses its built-in MTP and mass-storage drivers (no libusb, no driver install). macOS uses libusb
(built for macOS 11 and bundled); while it looks for the camera and installs, it keeps stopping `ptpcamerad`,
the photo-import service that otherwise holds an MTP camera. macOS starts that service again within about 0.1 s,
so stopping it once is not enough; when the installer is done it is left alone.

Which APK: the one built in, unless an `mfilm-*.apk` with a higher versionCode sits next to the program
(next to the `.app` on macOS), or the person picks one with "Choose APK…". So one build keeps working for
new app versions.

## Build

`.github/workflows/installer.yml` builds Windows, Mac Apple Silicon and Mac Intel, runs
`--selftest` (APK parses, local server starts, USB drivers load, Tk loads; no camera), takes a screenshot of
the window, and uploads the files to the draft release "M-Film Sony test build" (made by the workflow if it is missing).
The APK comes from `installer/apk/mfilm-*.apk` if one is committed there (`mfilm-sony-0.1.4.apk`, versionCode 132, is; keep exactly one; `apk/` is git-ignored, so add a new one with `git add -f`) (it is also copied to the release),
else from the release: run it from Actions with an APK name, or empty for the newest `mfilm-<camera>-<version>.apk` there.

For a public release (`v0.1.3` and later): commit the new APK to `installer/apk/`, let this workflow build, then
put its three installers next to the nine `build\mfilm-<camera>-<version>.apk` files on the release.
From 0.1.4 every release is a full one (no Beta) and the nine files carry no `_BETA`. `.github/workflows/publish.yml`
makes a normal release marked latest; until it is changed it still adds `_BETA` to every camera but the a5000 and
a6000, so fix that before running it for 0.1.4. (`_BETA` now only comes from `build_app.ps1 -Version x.y.z-beta`, for
test builds.)

By hand:

```sh
git clone https://github.com/ma1co/Sony-PMCA-RE installer/pmca-re   # then: git -C installer/pmca-re checkout a82f5baa
pip install pyinstaller asn1crypto axmlparserpy==0.0.4 certifi pycryptodomex pyusb pyyaml tlslite-ng pillow
# Windows also: pip install comtypes pywin32
cp build/mfilm-<camera>-<version>.apk installer/apk/
python installer/make_icons.py installer/build/icons
python -m PyInstaller --distpath installer/dist --workpath installer/build/work installer/mfilm-installer.spec
installer/dist/MFilm-Sony-Installer --selftest report.txt
```

The programs are not signed by Microsoft or Apple, so Windows SmartScreen and macOS Gatekeeper ask once
before the first run (see the guide).
