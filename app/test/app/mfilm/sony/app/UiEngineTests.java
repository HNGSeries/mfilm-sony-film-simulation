package app.mfilm.sony.app;

/**
 * UiEngine's choice of C or Java for the shelf (#328), on a PC JDK: tools/run_ui_engine_tests.ps1.
 *
 * A body is modelled by where it keeps A, R, G and B in a pixel's 32-bit word (little-endian in memory, as on
 * every Sony ARM body). setPixel, copyPixelsToBuffer, getPixel and mf_ui.c's mfu_oval are ported onto that word,
 * so the probe bytes and the test oval come out as they would on such a body.
 */
public final class UiEngineTests {
    private static int failures;
    private static int checks;

    /** Android's own order: R, G, B, A in memory (the a5000, a6000 and the other bodies C already ran on). */
    static final Body ANDROID = new Body("android", 24, 0, 8, 16);
    /** What the NEX-5T's pictures show (#328): red in the top byte, alpha in the low one. */
    static final Body RED_TOP = new Body("red-top", 0, 24, 16, 8);
    /** Alpha on top but red and blue the other way round (B, G, R, A in memory). */
    static final Body BGRA = new Body("bgra", 24, 16, 8, 0);

    static final class Body {
        final String name;
        final int a, r, g, b;

        Body(String name, int a, int r, int g, int b) {
            this.name = name;
            this.a = a;
            this.r = r;
            this.g = g;
            this.b = b;
        }

        /** Bitmap.setPixel of an opaque colour (no premultiplying needed). */
        int word(int argb) {
            return ((argb >>> 24) & 0xFF) << a | ((argb >> 16) & 0xFF) << r | ((argb >> 8) & 0xFF) << g
                    | (argb & 0xFF) << b;
        }

        /** Bitmap.getPixel: un-premultiplied ARGB. */
        int argb(int word) {
            int pa = (word >>> a) & 0xFF, pr = (word >>> r) & 0xFF, pg = (word >>> g) & 0xFF, pb = (word >>> b) & 0xFF;
            if (pa != 0 && pa != 255) {
                pr = Math.min(255, pr * 255 / pa);
                pg = Math.min(255, pg * 255 / pa);
                pb = Math.min(255, pb * 255 / pa);
            }
            return pa << 24 | pr << 16 | pg << 8 | pb;
        }

        /** copyPixelsToBuffer of one pixel: the word's bytes, low byte first. */
        byte[] bytes(int word) {
            return new byte[]{(byte) word, (byte) (word >> 8), (byte) (word >> 16), (byte) (word >> 24)};
        }

        /** NativeUi.pick on this body. */
        UiEngine.Choice pick() {
            byte[] probe = bytes(word(UiEngine.PROBE));
            int oval = UiEngine.orderOk(probe) ? argb(ovalOverWhite(word(0xFFFFFFFF), UiEngine.OVAL_ALPHA)) : 0;
            return UiEngine.choose(false, true, LIB, probe, null, 0, oval, null);
        }
    }

    static final String LIB = "mfilmui 1 armv7a neon=off";

    /** mf_ui.c's mul256. */
    static int mul256(int p, int k) {
        return ((((p & 0xff00ff) * k) >>> 8) & 0xff00ff) | ((((p >>> 8) & 0xff00ff) * k) & 0xff00ff00);
    }

    /**
     * mf_ui.c's mfu_oval on a pixel it covers whole: d = (a << 24) + mul256(d, 256 - a). A port, to model the
     * other byte orders; tools/uicheck/oval_check.c checks OVAL_WANT against the real mfu_oval.
     */
    static int ovalOverWhite(int d, int alpha) {
        return (alpha << 24) + mul256(d, 256 - alpha);
    }

    public static void main(String[] args) {
        // the expected oval pixel is what mf_ui.c gives on Android's order
        check(ANDROID.argb(ovalOverWhite(ANDROID.word(0xFFFFFFFF), UiEngine.OVAL_ALPHA)) == UiEngine.OVAL_WANT,
                "OVAL_WANT is mfu_oval's own pixel on Android's order");
        check(java.util.Arrays.equals(ANDROID.bytes(ANDROID.word(UiEngine.PROBE)), UiEngine.PROBE_BYTES),
                "PROBE_BYTES is Android's order");

        // the card file and the library come first, with the log lines they always had
        UiEngine.Choice c = UiEngine.choose(true, true, LIB, null, null, 0, 0, null);
        check(!c.c && "java (MFILM/JAVAUI.TXT)".equals(c.log), "JAVAUI.TXT keeps Java, same log: " + c.log);
        c = UiEngine.choose(false, false, "not loaded: java.lang.UnsatisfiedLinkError: x", null, null, 0, 0, null);
        check(!c.c && c.log.equals("not loaded: java.lang.UnsatisfiedLinkError: x"), "no library: Java, same log");

        // a body in Android's order keeps C, as before
        c = ANDROID.pick();
        check(c.c, "Android's order keeps C");
        check(c.log.startsWith(LIB) && c.log.endsWith("pixel order 11 22 33 ff"), "C log: " + c.log);

        // the NEX-5T's order goes to Java on its own, without JAVAUI.TXT
        c = RED_TOP.pick();
        check(!c.c, "red-top order (NEX-5T) goes to Java");
        check(c.log.equals("java (pixel order ff 33 22 11, C wants 11 22 33 ff; " + LIB + ")"), "red-top log: " + c.log);
        // and C would really have drawn it wrong there: the oval's alpha lands in red
        check(!UiEngine.ovalOk(RED_TOP.argb(ovalOverWhite(RED_TOP.word(0xFFFFFFFF), UiEngine.OVAL_ALPHA))),
                "on red-top the C oval is wrong too");

        c = BGRA.pick();
        check(!c.c && c.log.startsWith("java (pixel order 33 22 11 ff"), "B,G,R,A order goes to Java: " + c.log);

        // the bytes look right but C still draws wrong: Java
        c = UiEngine.choose(false, true, LIB, UiEngine.PROBE_BYTES.clone(), null, 0, 0x7FFF7F7F, null);
        check(!c.c && c.log.equals("java (C test pixel 0x7fff7f7f, want 0xff7f7f7f; " + LIB + ")"), "bad oval: " + c.log);
        c = UiEngine.choose(false, true, LIB, UiEngine.PROBE_BYTES.clone(), null, -3, 0, null);
        check(!c.c && c.log.startsWith("java (C test oval failed: -3"), "oval error code: " + c.log);
        // the oval (not the probe) threw: logged as the oval's, not as "pixel order not read"
        c = UiEngine.choose(false, true, LIB, UiEngine.PROBE_BYTES.clone(), null, UiEngine.OVAL_NOT_RUN, 0,
                "java.lang.OutOfMemoryError");
        check(!c.c && c.log.equals("java (C test oval threw: java.lang.OutOfMemoryError; " + LIB + ")"),
                "oval threw: " + c.log);

        // the probe could not be run or read
        c = UiEngine.choose(false, true, LIB, null, "java.lang.OutOfMemoryError", -100, 0, null);
        check(!c.c && c.log.startsWith("java (pixel order not read: java.lang.OutOfMemoryError"), "probe error: " + c.log);
        c = UiEngine.choose(false, true, LIB, null, null, -100, 0, null);
        check(!c.c && c.log.startsWith("java (pixel order none"), "no probe bytes: " + c.log);
        c = UiEngine.choose(false, true, LIB, new byte[]{0x11, 0x22}, null, 0, UiEngine.OVAL_WANT, null);
        check(!c.c, "two probe bytes are not enough");
        byte[] longer = {0x11, 0x22, 0x33, (byte) 0xFF, 0x55};
        check(UiEngine.orderOk(longer), "extra bytes after the pixel do not matter");

        // the oval's slack
        check(UiEngine.ovalOk(0xFF808080), "one level off is fine");
        check(UiEngine.ovalOk(0xFF7D817F), "two levels off is fine");
        check(!UiEngine.ovalOk(0xFF7C7F7F), "three levels off is not");
        check(!UiEngine.ovalOk(0xFE7F7F7F), "not opaque is not");
        check(!UiEngine.ovalOk(0xFFFF7F7F), "red channel off (alpha in red) is not");

        check("0x00000012".equals(UiEngine.argb(0x12)), "argb pads to 8 digits");
        check("none".equals(UiEngine.hex(new byte[0])), "hex of nothing");

        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }
}
