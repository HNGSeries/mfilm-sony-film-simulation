package app.mfilm.sony.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import app.mfilm.sony.roll.AppLogger;

/**
 * M-Film's sounds: a roll being loaded and a roll being wound back (assets/sounds, made by
 * art/sounds/make_sounds.py). Settings > Sounds turns them off.
 *
 * Played through Android's own AudioTrack on a thread of their own. Whether a camera's Android lets an
 * app reach its speaker is not something M-Film can know beforehand, so every step is allowed to fail:
 * a sound that cannot be played is skipped, and MFILM.LOG says why, once.
 */
final class SoundBox {
    static final int LOAD = 0;
    static final int REWIND = 1;
    static final int REWIND_SHORT = 2;
    private static final String[] FILES = {"sounds/load.wav", "sounds/rewind.wav", "sounds/rewshort.wav"};

    private final Context ctx;
    private final AppLogger log;
    private final Object lock = new Object();
    private AudioTrack track;
    private long seq;
    private final boolean[] logged = new boolean[FILES.length];
    private int savedVolume = -1;

    SoundBox(Context context, AppLogger logger) {
        ctx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        log = logger;
    }

    /** Starts sound which, in place of any that is still playing. Returns at once. */
    void play(final int which) {
        if (which < 0 || which >= FILES.length) return;
        final long mine;
        synchronized (lock) {
            mine = ++seq;
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                playNow(which, mine);
            }
        }, "mfilm-sound");
        t.setPriority(Thread.NORM_PRIORITY + 1);
        t.start();
    }

    private void playNow(int which, long mine) {
        String note;
        try {
            byte[] wav = read(FILES[which]);
            int rate = le32(wav, 24);
            int channels = le16(wav, 22);
            int bits = le16(wav, 34);
            int at = 12;
            int len = -1;
            while (at + 8 <= wav.length) {                      // find the "data" chunk
                int size = le32(wav, at + 4);
                if (wav[at] == 'd' && wav[at + 1] == 'a' && wav[at + 2] == 't' && wav[at + 3] == 'a') {
                    len = Math.min(size, wav.length - at - 8);
                    at += 8;
                    break;
                }
                at += 8 + size + (size & 1);
            }
            if (len <= 0 || bits != 16 || channels != 1) throw new IOException("not 16-bit mono PCM");
            raiseVolume();
            AudioTrack tr = new AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, len, AudioTrack.MODE_STATIC);
            int wrote = tr.write(wav, at, len);
            int state = tr.getState();
            synchronized (lock) {
                if (mine != seq || state != AudioTrack.STATE_INITIALIZED) {
                    tr.release();
                    if (mine != seq) return;                    // a newer sound, or stop(), came first
                    throw new IOException("AudioTrack state " + state);
                }
                releaseTrack();
                track = tr;
                tr.setStereoVolume(1f, 1f);
                tr.play();
            }
            note = "sound: " + FILES[which] + " " + rate + " Hz " + (len / 2) + " samples, wrote " + wrote
                    + ", play state " + tr.getPlayState();
        } catch (Throwable e) {
            note = "WARN sound: " + FILES[which] + " not played: " + e;
        }
        if (!logged[which]) {
            logged[which] = true;
            if (log != null) log.info(note);
        }
    }

    /** A camera's media volume may sit at zero, where nothing would be heard: it is given back in release(). */
    private void raiseVolume() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (now < max) {
                if (savedVolume < 0) savedVolume = now;
                am.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0);
            }
        } catch (Throwable ignored) {
            // no audio service: the track itself will say so
        }
    }

    private byte[] read(String asset) throws IOException {
        InputStream in = ctx.getAssets().open(asset);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(120000);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            byte[] b = out.toByteArray();
            if (b.length < 44) throw new IOException("too short");
            return b;
        } finally {
            in.close();
        }
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8;
    }

    private static int le32(byte[] b, int o) {
        return le16(b, o) | le16(b, o + 2) << 16;
    }

    private void releaseTrack() {
        AudioTrack tr = track;
        track = null;
        if (tr == null) return;
        try {
            tr.stop();
        } catch (Throwable ignored) {
            // was not playing
        }
        try {
            tr.release();
        } catch (Throwable ignored) {
            // nothing to do
        }
    }

    /** Stops whatever plays. */
    void stop() {
        synchronized (lock) {
            seq++;
            releaseTrack();
        }
    }

    /** The app is leaving the screen: silence, and the camera's own volume back as it was. */
    void release() {
        stop();
        if (savedVolume >= 0) {
            try {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0);
            } catch (Throwable ignored) {
                // nothing to do
            }
            savedVolume = -1;
        }
    }
}
