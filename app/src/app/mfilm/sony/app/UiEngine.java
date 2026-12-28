package app.mfilm.sony.app;

/**
 * Picks who draws the shelf's moving part and the dithering at launch: C (libmfilmui) or Java and Skia.
 *
 * The C code takes a pixel of an ARGB_8888 Bitmap as one 32-bit word with alpha in the top byte and red in the
 * low byte: in memory R, G, B, A, as Android keeps it. The NEX-5T (#328) keeps it in another order: C then read
 * red as alpha, so the canisters came out see-through and glowing, their shadows red and the film's name gone,
 * while MFILM/JAVAUI.TXT (Skia, which knows its own order) drew them right. So at launch a probe pixel's bytes are
 * read back and a C oval is drawn on a 1x1 test picture; C is used only when both come out as C expects.
 * No Android classes here, so app/test/app/mfilm/sony/app/UiEngineTests runs on a PC JDK.
 */
final class UiEngine {
    /** Written with Bitmap.setPixel into the probe picture. */
    static final int PROBE = 0xFF112233;
    /** PROBE's bytes in memory, in the order the C code expects (red first, alpha last). */
    static final byte[] PROBE_BYTES = {0x11, 0x22, 0x33, (byte) 0xFF};
    /** The test oval: black at OVAL_ALPHA over an opaque white 1x1 picture, covering it whole. */
    static final int OVAL_ALPHA = 128;
    /**
     * What the oval leaves, read back with Bitmap.getPixel: (128 << 24) + white * 128 / 256, as mf_ui.c does.
     * tools/native_ui_check.sh draws it with the real mfu_oval (tools/uicheck/oval_check.c) and fails when this
     * value, OVAL_ALPHA or OVAL_SLACK no longer match it. Keep them on one line each: the script reads them.
     */
    static final int OVAL_WANT = 0xFF7F7F7F;
    /** Slack a channel for the oval's read-back. */
    static final int OVAL_SLACK = 2;
    /** ovalRc when the oval was not drawn (the probe failed first). */
    static final int OVAL_NOT_RUN = -100;

    /** Who draws, and the "ui engine: ..." log line's text. */
    static final class Choice {
        final boolean c;
        final String log;

        Choice(boolean c, String log) {
            this.c = c;
            this.log = log;
        }
    }

    private UiEngine() {
    }

    /**
     * @param javaUiFile MFILM/JAVAUI.TXT is on the card
     * @param libOk      libmfilmui loaded
     * @param libState   what loading said (NativeUi.STATE)
     * @param probe      the probe pixel's bytes as copyPixelsToBuffer gave them, or null when it could not be read
     * @param probeError why the probe could not be run, or null
     * @param ovalRc     NativeUi.oval's return code on the test picture (0 = drawn)
     * @param ovalPixel  the test picture's pixel after the oval, from getPixel
     * @param ovalError  what the oval or its test picture threw, or null
     */
    static Choice choose(boolean javaUiFile, boolean libOk, String libState, byte[] probe, String probeError,
                         int ovalRc, int ovalPixel, String ovalError) {
        if (javaUiFile) return new Choice(false, "java (MFILM/JAVAUI.TXT)");
        if (!libOk) return new Choice(false, libState);
        if (probeError != null) return new Choice(false, "java (pixel order not read: " + probeError + "; " + libState + ")");
        if (!orderOk(probe)) {
            return new Choice(false, "java (pixel order " + hex(probe) + ", C wants " + hex(PROBE_BYTES) + "; "
                    + libState + ")");
        }
        if (ovalError != null) return new Choice(false, "java (C test oval threw: " + ovalError + "; " + libState + ")");
        if (ovalRc != 0) return new Choice(false, "java (C test oval failed: " + ovalRc + "; " + libState + ")");
        if (!ovalOk(ovalPixel)) {
            return new Choice(false, "java (C test pixel " + argb(ovalPixel) + ", want " + argb(OVAL_WANT) + "; "
                    + libState + ")");
        }
        return new Choice(true, libState + ", pixel order " + hex(probe));
    }

    /** probe holds exactly PROBE_BYTES at its start. */
    static boolean orderOk(byte[] probe) {
        if (probe == null || probe.length < PROBE_BYTES.length) return false;
        for (int i = 0; i < PROBE_BYTES.length; i++) {
            if (probe[i] != PROBE_BYTES[i]) return false;
        }
        return true;
    }

    /** px is OVAL_WANT, opaque, each colour channel within OVAL_SLACK. */
    static boolean ovalOk(int px) {
        if ((px >>> 24) != 0xFF) return false;
        for (int sh = 0; sh <= 16; sh += 8) {
            int got = (px >> sh) & 0xFF, want = (OVAL_WANT >> sh) & 0xFF;
            if (Math.abs(got - want) > OVAL_SLACK) return false;
        }
        return true;
    }

    /** The first four bytes as "11 22 33 ff", or "none". */
    static String hex(byte[] b) {
        if (b == null || b.length == 0) return "none";
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < b.length && i < 4; i++) {
            if (i > 0) s.append(' ');
            s.append(Character.forDigit((b[i] >> 4) & 0xF, 16)).append(Character.forDigit(b[i] & 0xF, 16));
        }
        return s.toString();
    }

    static String argb(int px) {
        String h = Integer.toHexString(px);
        while (h.length() < 8) h = "0" + h;
        return "0x" + h;
    }
}
