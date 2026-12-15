package app.mfilm.sony.core;

import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * PC tests for the Sony core. No framework needed:
 *   java -cp out app.mfilm.sony.core.CoreTests [sample.ARW ref_prefix out_dir]
 * The reference files come from tools/rawpy_ref.py (LibRaw).
 */
public final class CoreTests {
    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        run("curve identity without knots", CoreTests::curveIdentity);
        run("curve follows dcraw knots", CoreTests::curveKnots);
        run("decrypt is symmetric", CoreTests::decryptSymmetric);
        run("synthetic ARW2 block decodes", CoreTests::syntheticBlock);
        run("block clamps to 0x7ff", CoreTests::syntheticClamp);
        run("imax == imin stays inside the row", CoreTests::sameMaxMinIndex);
        run("crop table and fallback", CoreTests::cropTable);
        run("color matrix keeps white", CoreTests::colorWhite);
        run("rejects non-TIFF", CoreTests::rejectsGarbage);
        if (args.length >= 3) {
            final File arw = new File(args[0]);
            final String ref = args[1];
            final File outDir = new File(args[2]);
            run("a5000 sample: metadata matches LibRaw", () -> sampleMetadata(arw, ref));
            run("a5000 sample: every raw pixel matches LibRaw", () -> samplePixels(arw, ref));
            run("a5000 sample: half-size preview", () -> samplePreview(arw, outDir, 2));
            run("a5000 sample: quarter-size preview", () -> samplePreview(arw, outDir, 4));
        } else {
            System.out.println("SKIP sample tests (no sample given)");
        }
        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    interface Body {
        void run() throws Exception;
    }

    private static void run(String name, Body b) {
        long t = System.currentTimeMillis();
        try {
            b.run();
            passed++;
            System.out.println("PASS " + name + " (" + (System.currentTimeMillis() - t) + " ms)");
        } catch (Throwable e) {
            failed++;
            System.out.println("FAIL " + name + ": " + e);
        }
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    // ---- unit tests ----

    static void curveIdentity() {
        int[] c = ArwParser.buildCurve(null);
        for (int i = 0; i < c.length; i++) check(c[i] == i, "identity at " + i);
    }

    static void curveKnots() {
        int[] k = {0, 1000, 1600, 2700, 3300, 4095};
        int[] c = ArwParser.buildCurve(k);
        check(c[1000] == 1000, "slope 1 up to first knot");
        check(c[1600] == 1000 + 600 * 2, "slope 2 to second knot, got " + c[1600]);
        check(c[2700] == 2200 + 1100 * 4, "slope 4, got " + c[2700]);
        check(c[3300] == 6600 + 600 * 8, "slope 8, got " + c[3300]);
        check(c[4095] == 11400 + 795 * 16, "slope 16, got " + c[4095]);
        for (int i = 1; i < c.length; i++) check(c[i] > c[i - 1], "monotonic at " + i);
    }

    static void decryptSymmetric() {
        byte[] a = new byte[256];
        for (int i = 0; i < a.length; i++) a[i] = (byte) (i * 7 + 3);
        byte[] b = a.clone();
        SonyDecrypt.decrypt(b, 0x12345678);
        check(!java.util.Arrays.equals(a, b), "data changed");
        SonyDecrypt.decrypt(b, 0x12345678);
        check(java.util.Arrays.equals(a, b), "round trip restores data");
    }

    /** Packs 16 values into a dcraw ARW2 block. */
    static byte[] encodeBlock(int max, int min, int imax, int imin, int sh, int[] deltas) {
        byte[] blk = new byte[17];
        long bits = (max & 0x7ffL) | (min & 0x7ffL) << 11 | (imax & 0xfL) << 22 | (imin & 0xfL) << 26;
        // 4 + 14*7 = 128 bits; write as little-endian bit stream
        java.math.BigInteger v = java.math.BigInteger.valueOf(bits);
        int bit = 30;
        for (int i = 0, d = 0; i < 16; i++) {
            if (i == imax || i == imin) continue;
            v = v.or(java.math.BigInteger.valueOf(deltas[d++] & 0x7f).shiftLeft(bit));
            bit += 7;
        }
        byte[] le = v.toByteArray();
        for (int i = 0; i < le.length && i < 16; i++) blk[i] = le[le.length - 1 - i];
        return blk;
    }

    static void syntheticBlock() {
        int min = 100, max = 100 + 0x80 * 2 + 5; // max-min = 261 -> sh = 2
        int[] deltas = new int[14];
        for (int i = 0; i < 14; i++) deltas[i] = i * 9;
        byte[] blk = encodeBlock(max, min, 3, 9, 2, deltas);
        int rawWidth = 32;
        byte[] row = new byte[rawWidth + Arw2Decoder.PAD];
        System.arraycopy(blk, 0, row, 0, 16);
        // second block (odd columns): flat 50
        byte[] blk2 = encodeBlock(50, 50, 0, 1, 0, new int[14]);
        System.arraycopy(blk2, 0, row, 16, 16);
        int[] curve = ArwParser.buildCurve(null);
        int[] out = new int[rawWidth];
        new Arw2Decoder(rawWidth, curve).decodeRow(row, out);
        int d = 0;
        for (int i = 0; i < 16; i++) {
            int expect;
            if (i == 3) expect = max;
            else if (i == 9) expect = min;
            else expect = (deltas[d++] << 2) + min;
            check(out[i * 2] == expect << 1, "even col " + (i * 2) + " expect " + (expect << 1) + " got " + out[i * 2]);
            check(out[i * 2 + 1] == 100, "odd col " + (i * 2 + 1) + " got " + out[i * 2 + 1]);
        }
    }

    static void syntheticClamp() {
        int min = 2000, max = 2047;
        int[] deltas = new int[14];
        java.util.Arrays.fill(deltas, 127); // 2000 + 127 > 2047
        byte[] blk = encodeBlock(max, min, 0, 1, 0, deltas);
        byte[] row = new byte[32 + Arw2Decoder.PAD];
        System.arraycopy(blk, 0, row, 0, 16);
        int[] out = new int[32];
        new Arw2Decoder(32, ArwParser.buildCurve(null)).decodeRow(row, out);
        for (int i = 2; i < 16; i++) check(out[i * 2] == 0x7ff << 1, "clamped at " + i);
    }

    /** imax == imin makes the block read 15 deltas; must not run off the row. */
    static void sameMaxMinIndex() {
        byte[] row = new byte[32 + Arw2Decoder.PAD]; // all zero: imax = imin = 0
        int[] out = new int[32];
        new Arw2Decoder(32, ArwParser.buildCurve(null)).decodeRow(row, out);
        for (int v : out) check(v == 0, "flat zero row");
    }

    static void cropTable() {
        ArwInfo i = new ArwInfo();
        i.model = "ILCE-5000";
        i.rawWidth = 5504;
        i.rawHeight = 3656;
        CameraTable.applyCrop(i);
        check(i.cropWidth == 5456 && i.cropHeight == 3632, "a5000 crop " + i.cropWidth + "x" + i.cropHeight);
        ArwInfo u = new ArwInfo();
        u.model = "ILCE-9999";
        u.rawWidth = 6048;
        u.rawHeight = 4024;
        CameraTable.applyCrop(u);
        check(u.cropWidth == 6000 && u.cropHeight == 4000, "fallback crop " + u.cropWidth + "x" + u.cropHeight);
    }

    static void colorWhite() {
        float[] m = CameraColor.rgbCam(CameraColor.camXyzFor("ILCE-5000"));
        for (int r = 0; r < 3; r++) {
            float s = m[r * 3] + m[r * 3 + 1] + m[r * 3 + 2];
            check(Math.abs(s - 1f) < 1e-3, "row " + r + " sums to 1, got " + s);
        }
        // group 1 bodies (LibRaw colordata): 5100/6000 share the A5000 matrix, 6300/6500 have their own
        check(java.util.Arrays.equals(CameraColor.camXyzFor("ILCE-6000"), CameraColor.camXyzFor("ILCE-5000")),
                "a6000 uses the ILCE- matrix");
        check(java.util.Arrays.equals(CameraColor.camXyzFor("ILCE-5100"), CameraColor.camXyzFor("ILCE-5000")),
                "a5100 uses the ILCE- matrix");
        int[] m63 = CameraColor.camXyzFor("ILCE-6300");
        check(m63 != null && java.util.Arrays.equals(m63, CameraColor.camXyzFor("ILCE-6500")),
                "a6300 and a6500 share a matrix");
        check(!java.util.Arrays.equals(m63, CameraColor.camXyzFor("ILCE-5000")), "a6300 matrix differs from A5000");
        for (String body : new String[] {"ILCE-5100", "ILCE-6000", "ILCE-6300", "ILCE-6500"}) {
            float[] mb = CameraColor.rgbCam(CameraColor.camXyzFor(body));
            for (int r = 0; r < 3; r++) {
                float s = mb[r * 3] + mb[r * 3 + 1] + mb[r * 3 + 2];
                check(Math.abs(s - 1f) < 1e-3, body + " row " + r + " sums to 1, got " + s);
            }
        }
        check(CameraColor.camXyzFor("ILCE-9999") == null, "unknown model has no matrix");
    }

    static void rejectsGarbage() throws IOException {
        byte[] junk = "hello, this is not a tiff file at all".getBytes(StandardCharsets.US_ASCII);
        try {
            ArwParser.parse(new ByteSource.BufferSource(junk, 0, true));
            throw new AssertionError("expected IOException");
        } catch (IOException expected) {
            // ok
        }
    }

    // ---- sample tests ----

    static ArwInfo parseFile(File f) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(f, "r");
        try {
            return ArwParser.parse(new ByteSource.FileSource(raf));
        } finally {
            raf.close();
        }
    }

    static void sampleMetadata(File arw, String ref) throws IOException {
        ArwInfo info = parseFile(arw);
        System.out.println("     " + info);
        String json = new String(Files.readAllBytes(new File(ref + ".json").toPath()), StandardCharsets.UTF_8);
        check(info.model.equals("ILCE-5000"), "model " + info.model);
        check(info.isArw2(), "ARW2 layout");
        check(json.contains("\"raw_width\": " + info.rawWidth), "raw width " + info.rawWidth);
        check(json.contains("\"raw_height\": " + info.rawHeight), "raw height " + info.rawHeight);
        check(json.contains("\"crop_width\": " + info.cropWidth), "crop width " + info.cropWidth);
        check(json.contains("\"crop_height\": " + info.cropHeight), "crop height " + info.cropHeight);
        check(info.sr2Decrypted, "SR2 block decrypted");
        check(info.black() == 512, "black " + info.black());
        check(info.wbRggb != null && info.wbRggb[0] == 2768 && info.wbRggb[1] == 1024 && info.wbRggb[3] == 1444,
                "white balance " + java.util.Arrays.toString(info.wbRggb));
    }

    static void samplePixels(File arw, String ref) throws IOException {
        ArwInfo info = parseFile(arw);
        int w = info.rawWidth, h = info.rawHeight;
        DataInputStream refIn = new DataInputStream(new BufferedInputStream(new FileInputStream(ref + ".u16"), 1 << 16));
        InputStream in = openAt(arw, info.dataOffset);
        Arw2Decoder dec = new Arw2Decoder(w, info.curve);
        int[] row = new int[w];
        byte[] refRow = new byte[w * 2];
        long mismatches = 0, total = 0;
        int firstBadRow = -1;
        long t = System.nanoTime();
        try {
            for (int y = 0; y < h; y++) {
                dec.readRow(in, row);
                refIn.readFully(refRow);
                for (int x = 0; x < w; x++) {
                    int r = (refRow[2 * x] & 0xff) | (refRow[2 * x + 1] & 0xff) << 8;
                    total++;
                    if (r != row[x]) {
                        mismatches++;
                        if (firstBadRow < 0) firstBadRow = y;
                    }
                }
            }
        } finally {
            in.close();
            refIn.close();
        }
        System.out.println("     decoded " + total + " px, mismatches=" + mismatches
                + (firstBadRow >= 0 ? " first bad row " + firstBadRow : "")
                + ", incl. compare " + (System.nanoTime() - t) / 1000000 + " ms");
        check(mismatches == 0, mismatches + " pixels differ from LibRaw");
    }

    static void samplePreview(File arw, File outDir, int scale) throws IOException {
        ArwInfo info = parseFile(arw);
        InputStream in = openAt(arw, info.dataOffset);
        final BufferedImage[] img = new BufferedImage[1];
        PreviewDeveloper.Result r;
        try {
            r = PreviewDeveloper.develop(in, info, scale, new PreviewDeveloper.RowSink() {
                @Override
                public void begin(int width, int height) {
                    img[0] = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                }

                @Override
                public void row(int y, int[] argb, int width) {
                    img[0].setRGB(0, y, width, 1, argb, 0, width);
                }
            });
        } finally {
            in.close();
        }
        check(r.outWidth == info.cropWidth / scale && r.outHeight == info.cropHeight / scale,
                "size " + r.outWidth + "x" + r.outHeight);
        long sum = 0;
        for (int y = 0; y < r.outHeight; y += 7) {
            for (int x = 0; x < r.outWidth; x += 7) {
                int p = img[0].getRGB(x, y);
                sum += ((p >> 16) & 0xff) + ((p >> 8) & 0xff) + (p & 0xff);
            }
        }
        long n = (long) ((r.outHeight + 6) / 7) * ((r.outWidth + 6) / 7) * 3;
        double mean = sum / (double) n;
        check(mean > 20 && mean < 235, "mean brightness looks wrong: " + mean);
        outDir.mkdirs();
        File png = new File(outDir, "a5000-preview-s" + scale + ".png");
        javax.imageio.ImageIO.write(img[0], "png", png);
        System.out.println("     " + r.outWidth + "x" + r.outHeight + " decode=" + r.decodeMs + " ms total="
                + r.totalMs + " ms mean=" + Math.round(mean) + " -> " + png);
    }

    static InputStream openAt(File f, long offset) throws IOException {
        FileInputStream fin = new FileInputStream(f);
        long skipped = 0;
        while (skipped < offset) {
            long s = fin.skip(offset - skipped);
            if (s <= 0) throw new IOException("cannot seek");
            skipped += s;
        }
        return new BufferedInputStream(fin, 1 << 16);
    }
}
