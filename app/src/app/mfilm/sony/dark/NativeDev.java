package app.mfilm.sony.dark;

/**
 * The darkroom's band loop in C (app/jni, library libmfilmdev.so): the same prints byte for byte, as ARM code
 * instead of Dalvik. FilmDeveloper uses it when the library loads and falls back to its own Java otherwise.
 *
 * Handles are C pointers. A job is read-only once made and may be shared; each thread needs its own band.
 */
final class NativeDev {
    /** True when libmfilmdev loaded. */
    static final boolean OK;
    /** What loading said: the library's own line ("mfilmdev 1 arm neon=off") or why it failed. */
    static final String STATE;

    static {
        boolean ok = false;
        String state;
        try {
            System.loadLibrary("mfilmdev");
            state = hello();
            ok = true;
        } catch (Throwable e) {
            // UnsatisfiedLinkError on a build without the library, or a PC without -Djava.library.path
            state = "not loaded: " + e;
        }
        OK = ok;
        STATE = state;
    }

    private NativeDev() {
    }

    /** Order of the ints jobNew takes (mf_jni.c I_*). */
    static final int I_RAWW = 0, I_CROPL = 1, I_SCALE = 2, I_Q = 3, I_NORM = 4, I_SHIFT = 5, I_OUTW = 6,
            I_OUTH = 7, I_M0 = 8, I_CLIP = 17, I_GAIN = 18, I_THR = 19, I_HALR = 20, I_HALG = 21, I_HALB = 22,
            I_GRAINS = 23, I_KQ = 24, I_KNORM = 25, I_SEED = 26, I_MONO = 27, I_STAMPW = 28, I_STAMPH = 29,
            I_STAMPX0 = 30, I_STAMPY0 = 31, I_QUALITY = 32, I_COUNT = 33;

    static native String hello();

    /** 0 when memory runs out. glow and stamp may be null; stamp is stampH rows of stampW bytes. */
    static native long jobNew(int[] ints, int[] curve, short[] tabR, short[] tabG, short[] tabB, short[] cin,
                              int[] lut, int[] glow, int[] vx, byte[] gcell, byte[] gfrac, byte[] stamp);

    static native void jobFree(long job);

    /** A job for the first reading only (free with jobFree): ints = rawW, cropL, clip, m[0..8]. 0 out of memory. */
    static native long smallNew(int[] ints, int[] curve, short[] tabR, short[] tabG, short[] tabB);

    /**
     * n rows of the small picture from raw (two raw rows, 2 * rawW bytes, for each) into small from index at;
     * 0, -1 out of memory, -2 a bad call. Threads may share the job.
     */
    static native int smallRun(long job, byte[] raw, int n, int sw, short[] small, int at);

    /** 0 when memory runs out. */
    static native long bandNew(long job);

    static native void bandFree(long band);

    /** Develops and encodes band bandNo from raw; the JPEG byte count, -1 out of memory, -2 a bad call. */
    static native int bandRun(long band, byte[] raw, int bandNo);

    /** Copies the last band's len JPEG bytes into dst. */
    static native void bandData(long band, byte[] dst, int len);

    /** Nanoseconds spent decoding, on the pixels and encoding, so far. */
    static native void bandTimes(long band, long[] ns);
}
