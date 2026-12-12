package app.mfilm.sony.dark;

import java.io.IOException;
import java.io.OutputStream;

/**
 * A small baseline JPEG encoder that takes the picture a band of 16 rows at a time, so a print far bigger
 * than the camera's 24 MB Java heap can be written (Android's Bitmap.compress needs the whole picture in
 * memory). YCbCr 4:2:0, the standard tables scaled by quality, the standard Huffman codes.
 *
 * Every band is a restart interval of its own (DRI = one row of MCUs), so bands can be encoded on several
 * threads at once, each by its own {@link Band}, and written in order with {@link #writeSegment}.
 *
 * The camera's processor has no divide instruction and its Java runs slowly, so the inner loops avoid
 * division (quantising multiplies by a reciprocal and corrects) and calls.
 *
 * The forward DCT is the accurate integer one of the Independent JPEG Group's library (jfdctint.c,
 * Loeffler, Ligtenberg and Moschytz), written out again here.
 */
final class JpegWriter {
    private static final int[] ZIGZAG = {
        0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5, 12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14,
        21, 28, 35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51, 58, 59, 52, 45, 38, 31, 39, 46, 53,
        60, 61, 54, 47, 55, 62, 63};
    private static final int[] Q_LUM = {
        16, 11, 10, 16, 24, 40, 51, 61, 12, 12, 14, 19, 26, 58, 60, 55, 14, 13, 16, 24, 40, 57, 69, 56,
        14, 17, 22, 29, 51, 87, 80, 62, 18, 22, 37, 56, 68, 109, 103, 77, 24, 35, 55, 64, 81, 104, 113, 92,
        49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98, 112, 100, 103, 99};
    private static final int[] Q_CHR = {
        17, 18, 24, 47, 99, 99, 99, 99, 18, 21, 26, 66, 99, 99, 99, 99, 24, 26, 56, 99, 99, 99, 99, 99,
        47, 66, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99,
        99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99};
    private static final int[] DC_LUM_BITS = {0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0};
    private static final int[] DC_CHR_BITS = {0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0};
    private static final int[] DC_VALS = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};
    private static final int[] AC_LUM_BITS = {0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d};
    private static final int[] AC_LUM_VALS = {
        0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07, 0x22, 0x71,
        0x14, 0x32, 0x81, 0x91, 0xa1, 0x08, 0x23, 0x42, 0xb1, 0xc1, 0x15, 0x52, 0xd1, 0xf0, 0x24, 0x33, 0x62, 0x72,
        0x82, 0x09, 0x0a, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2a, 0x34, 0x35, 0x36, 0x37,
        0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59,
        0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a, 0x83,
        0x84, 0x85, 0x86, 0x87, 0x88, 0x89, 0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3,
        0xa4, 0xa5, 0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3,
        0xc4, 0xc5, 0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda, 0xe1, 0xe2,
        0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8, 0xf9, 0xfa};
    private static final int[] AC_CHR_BITS = {0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77};
    private static final int[] AC_CHR_VALS = {
        0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21, 0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71, 0x13, 0x22,
        0x32, 0x81, 0x08, 0x14, 0x42, 0x91, 0xa1, 0xb1, 0xc1, 0x09, 0x23, 0x33, 0x52, 0xf0, 0x15, 0x62, 0x72, 0xd1,
        0x0a, 0x16, 0x24, 0x34, 0xe1, 0x25, 0xf1, 0x17, 0x18, 0x19, 0x1a, 0x26, 0x27, 0x28, 0x29, 0x2a, 0x35, 0x36,
        0x37, 0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58,
        0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a,
        0x82, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89, 0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a,
        0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba,
        0xc2, 0xc3, 0xc4, 0xc5, 0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda,
        0xe2, 0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8, 0xf9, 0xfa};

    private final OutputStream out;
    private final int width;
    private final int height;
    private final int[] qLum = new int[64];
    private final int[] qChr = new int[64];
    // quantising, in zigzag order: the divisor (8 x the table, as the DCT's output is 8 x the coefficient),
    // half of it, and 2^20 / divisor rounded up
    private final int[] lumDiv = new int[64], lumRcp = new int[64];
    private final int[] chrDiv = new int[64], chrRcp = new int[64];
    private final int[] dcLumCode = new int[12], dcLumSize = new int[12];
    private final int[] dcChrCode = new int[12], dcChrSize = new int[12];
    private final int[] acLumCode = new int[256], acLumSize = new int[256];
    private final int[] acChrCode = new int[256], acChrSize = new int[256];
    private static final byte[] NBITS = new byte[256];

    static {
        for (int i = 1; i < 256; i++) {
            int n = 0;
            for (int a = i; a != 0; a >>= 1) n++;
            NBITS[i] = (byte) n;
        }
    }

    private final int mcuW;
    private int rowsDone;
    private int segments;
    private Band own;
    private final byte[] buf = new byte[1024];
    private int bufLen;

    /** Writes the headers. orientation: the EXIF Orientation to record (1 = none). */
    JpegWriter(OutputStream out, int width, int height, int quality, int orientation) throws IOException {
        this.out = out;
        this.width = width;
        this.height = height;
        mcuW = (width + 15) / 16;
        int q = quality < 1 ? 1 : (quality > 100 ? 100 : quality);
        int scale = q < 50 ? 5000 / q : 200 - q * 2;
        for (int i = 0; i < 64; i++) {
            qLum[i] = clampQ((Q_LUM[i] * scale + 50) / 100);
            qChr[i] = clampQ((Q_CHR[i] * scale + 50) / 100);
        }
        for (int k = 0; k < 64; k++) {
            lumDiv[k] = qLum[ZIGZAG[k]] << 3;
            lumRcp[k] = (1 << 20) / lumDiv[k] + 1;
            chrDiv[k] = qChr[ZIGZAG[k]] << 3;
            chrRcp[k] = (1 << 20) / chrDiv[k] + 1;
        }
        huff(DC_LUM_BITS, DC_VALS, dcLumCode, dcLumSize);
        huff(DC_CHR_BITS, DC_VALS, dcChrCode, dcChrSize);
        huff(AC_LUM_BITS, AC_LUM_VALS, acLumCode, acLumSize);
        huff(AC_CHR_BITS, AC_CHR_VALS, acChrCode, acChrSize);
        header(orientation);
    }

    private static int clampQ(int v) {
        return v < 1 ? 1 : (v > 255 ? 255 : v);
    }

    private static void huff(int[] bits, int[] vals, int[] code, int[] size) {
        int c = 0, k = 0;
        for (int len = 1; len <= 16; len++) {
            for (int i = 0; i < bits[len - 1]; i++) {
                code[vals[k]] = c++;
                size[vals[k]] = len;
                k++;
            }
            c <<= 1;
        }
    }

    private void b(int v) throws IOException {
        if (bufLen == buf.length) {
            out.write(buf, 0, bufLen);
            bufLen = 0;
        }
        buf[bufLen++] = (byte) v;
    }

    private void w16(int v) throws IOException {
        b(v >> 8);
        b(v);
    }

    private void header(int orientation) throws IOException {
        w16(0xFFD8);
        // JFIF
        w16(0xFFE0);
        w16(16);
        b('J'); b('F'); b('I'); b('F'); b(0);
        w16(0x0101);
        b(0);
        w16(1); w16(1);
        b(0); b(0);
        if (orientation > 1 && orientation <= 8) {
            // EXIF with the one tag: Orientation
            w16(0xFFE1);
            w16(2 + 6 + 8 + 2 + 12 + 4);
            b('E'); b('x'); b('i'); b('f'); b(0); b(0);
            b('M'); b('M'); w16(42); w16(0); w16(8);
            w16(1);
            w16(0x0112); w16(3); w16(0); w16(1); w16(orientation); w16(0);
            w16(0); w16(0);
        }
        dqt(0, qLum);
        dqt(1, qChr);
        // SOF0, 4:2:0
        w16(0xFFC0);
        w16(17);
        b(8);
        w16(height);
        w16(width);
        b(3);
        b(1); b(0x22); b(0);
        b(2); b(0x11); b(1);
        b(3); b(0x11); b(1);
        dht(0x00, DC_LUM_BITS, DC_VALS);
        dht(0x10, AC_LUM_BITS, AC_LUM_VALS);
        dht(0x01, DC_CHR_BITS, DC_VALS);
        dht(0x11, AC_CHR_BITS, AC_CHR_VALS);
        // DRI: a restart marker after every row of MCUs
        w16(0xFFDD);
        w16(4);
        w16(mcuW);
        // SOS
        w16(0xFFDA);
        w16(12);
        b(3);
        b(1); b(0x00);
        b(2); b(0x11);
        b(3); b(0x11);
        b(0); b(63); b(0);
        out.write(buf, 0, bufLen);
        bufLen = 0;
    }

    private void dqt(int id, int[] q) throws IOException {
        w16(0xFFDB);
        w16(67);
        b(id);
        for (int i = 0; i < 64; i++) b(q[ZIGZAG[i]]);
    }

    private void dht(int id, int[] bits, int[] vals) throws IOException {
        w16(0xFFC4);
        w16(19 + vals.length);
        b(id);
        for (int i = 0; i < 16; i++) b(bits[i]);
        for (int i = 0; i < vals.length; i++) b(vals[i]);
    }

    /** An encoder for one band at a time, with buffers of its own: one for each thread that encodes. */
    Band newBand() {
        return new Band();
    }

    /**
     * The next rows of the picture: rgb holds rows x width pixels as 0xRRGGBB (the top byte is ignored).
     * Every call but the last must bring exactly 16 rows.
     */
    void writeBand(int[] rgb, int rows) throws IOException {
        if (rows <= 0) return;
        if (own == null) own = new Band();
        int n = own.encode(rgb, rows);
        writeSegment(own.data(), n, rows);
    }

    /** The next band as {@link Band#encode} left it. Bands must come in the picture's order. */
    void writeSegment(byte[] data, int len, int rows) throws IOException {
        if (segments > 0) {
            buf[0] = (byte) 0xFF;
            buf[1] = (byte) (0xD0 + ((segments - 1) & 7));
            out.write(buf, 0, 2);
        }
        out.write(data, 0, len);
        segments++;
        rowsDone += rows;
    }

    int rowsWritten() {
        return rowsDone;
    }

    /** Ends the picture. Rows never brought are an error for the caller to have avoided. */
    void finish() throws IOException {
        buf[0] = (byte) 0xFF;
        buf[1] = (byte) 0xD9;
        out.write(buf, 0, 2);
        out.flush();
    }

    final class Band {
        private final int[] d = new int[64];
        private final int[] yBand = new int[mcuW * 16 * 16];    // 16 rows of luma, padded to whole MCUs
        private final int[] cbBand = new int[mcuW * 8 * 8];     // 8 rows, half width
        private final int[] crBand = new int[mcuW * 8 * 8];
        private byte[] o = new byte[mcuW * 96 + 4096];
        private int len;
        private int bitBuf, bitCount;

        byte[] data() {
            return o;
        }

        /** Encodes rows (16, or fewer for the picture's last band) of width pixels; returns the byte count. */
        int encode(int[] rgb, int rows) {
            final int w = width;
            final int yw = mcuW * 16;
            final int cw = mcuW * 8;
            final int[] yB = yBand, cbB = cbBand, crB = crBand;
            for (int y = 0; y < 16; y++) {
                int src = (y < rows ? y : rows - 1) * w;
                int dst = y * yw;
                for (int x = 0; x < w; x++) {
                    int p = rgb[src + x];
                    yB[dst + x] = ((19595 * ((p >> 16) & 0xff) + 38470 * ((p >> 8) & 0xff) + 7471 * (p & 0xff)
                            + 32768) >> 16) - 128;
                }
                int last = yB[dst + w - 1];
                for (int x = w; x < yw; x++) yB[dst + x] = last;
            }
            final int half = w >> 1;
            for (int y = 0; y < 8; y++) {
                int s0 = (2 * y < rows ? 2 * y : rows - 1) * w;
                int s1 = (2 * y + 1 < rows ? 2 * y + 1 : rows - 1) * w;
                int dst = y * cw;
                for (int x = 0; x < half; x++) {
                    int p0 = rgb[s0], p1 = rgb[s0 + 1], p2 = rgb[s1], p3 = rgb[s1 + 1];
                    s0 += 2;
                    s1 += 2;
                    // red and blue summed together in one word, green in another
                    int rb = (p0 & 0xff00ff) + (p1 & 0xff00ff) + (p2 & 0xff00ff) + (p3 & 0xff00ff);
                    int g = ((p0 >> 8) & 0xff) + ((p1 >> 8) & 0xff) + ((p2 >> 8) & 0xff) + ((p3 >> 8) & 0xff);
                    int r = rb >> 16, bl = rb & 0xffff;
                    cbB[dst + x] = (-11059 * r - 21709 * g + 32768 * bl + 131072) >> 18;
                    crB[dst + x] = (32768 * r - 27439 * g - 5329 * bl + 131072) >> 18;
                }
                for (int x = half; x < cw; x++) {
                    int x0 = 2 * x < w ? 2 * x : w - 1;
                    int x1 = 2 * x + 1 < w ? 2 * x + 1 : w - 1;
                    int r0 = (2 * y < rows ? 2 * y : rows - 1) * w;
                    int r1 = (2 * y + 1 < rows ? 2 * y + 1 : rows - 1) * w;
                    int p0 = rgb[r0 + x0], p1 = rgb[r0 + x1], p2 = rgb[r1 + x0], p3 = rgb[r1 + x1];
                    int r = ((p0 >> 16) & 0xff) + ((p1 >> 16) & 0xff) + ((p2 >> 16) & 0xff) + ((p3 >> 16) & 0xff);
                    int g = ((p0 >> 8) & 0xff) + ((p1 >> 8) & 0xff) + ((p2 >> 8) & 0xff) + ((p3 >> 8) & 0xff);
                    int bl = (p0 & 0xff) + (p1 & 0xff) + (p2 & 0xff) + (p3 & 0xff);
                    cbB[dst + x] = (-11059 * r - 21709 * g + 32768 * bl + 131072) >> 18;
                    crB[dst + x] = (32768 * r - 27439 * g - 5329 * bl + 131072) >> 18;
                }
            }
            len = 0;
            bitBuf = 0;
            bitCount = 0;
            int predY = 0, predCb = 0, predCr = 0;
            for (int mx = 0; mx < mcuW; mx++) {
                if (o.length - len < 4096) {
                    byte[] n = new byte[o.length * 2];
                    System.arraycopy(o, 0, n, 0, len);
                    o = n;
                }
                int x0 = mx * 16;
                predY = block(yB, x0, yw, lumDiv, lumRcp, predY, dcLumCode, dcLumSize, acLumCode, acLumSize);
                predY = block(yB, x0 + 8, yw, lumDiv, lumRcp, predY, dcLumCode, dcLumSize, acLumCode, acLumSize);
                predY = block(yB, 8 * yw + x0, yw, lumDiv, lumRcp, predY, dcLumCode, dcLumSize, acLumCode,
                        acLumSize);
                predY = block(yB, 8 * yw + x0 + 8, yw, lumDiv, lumRcp, predY, dcLumCode, dcLumSize, acLumCode,
                        acLumSize);
                predCb = block(cbB, mx * 8, cw, chrDiv, chrRcp, predCb, dcChrCode, dcChrSize, acChrCode, acChrSize);
                predCr = block(crB, mx * 8, cw, chrDiv, chrRcp, predCr, dcChrCode, dcChrSize, acChrCode, acChrSize);
            }
            // pad the last byte with ones: a restart marker (or the end of the picture) follows
            if (bitCount > 0) {
                int v = ((bitBuf << (8 - bitCount)) | ((1 << (8 - bitCount)) - 1)) & 0xff;
                o[len++] = (byte) v;
                if (v == 0xff) o[len++] = 0;
                bitCount = 0;
            }
            return len;
        }

        /**
         * One 8 x 8 block: the forward DCT of the samples at s in plane, quantised and Huffman coded.
         * Returns the block's DC value, the next block's prediction. At most 500 bytes are written.
         */
        private int block(int[] plane, int s, int stride, int[] div, int[] rcp, int pred,
                          int[] dcCode, int[] dcSize, int[] acCode, int[] acSize) {
            final int[] d = this.d;
            // rows
            for (int i = 0; i < 64; i += 8, s += stride) {
                int a0 = plane[s], a1 = plane[s + 1], a2 = plane[s + 2], a3 = plane[s + 3];
                int a4 = plane[s + 4], a5 = plane[s + 5], a6 = plane[s + 6], a7 = plane[s + 7];
                int tmp0 = a0 + a7, tmp7 = a0 - a7, tmp1 = a1 + a6, tmp6 = a1 - a6;
                int tmp2 = a2 + a5, tmp5 = a2 - a5, tmp3 = a3 + a4, tmp4 = a3 - a4;
                int tmp10 = tmp0 + tmp3, tmp13 = tmp0 - tmp3, tmp11 = tmp1 + tmp2, tmp12 = tmp1 - tmp2;
                d[i] = (tmp10 + tmp11) << 2;
                d[i + 4] = (tmp10 - tmp11) << 2;
                int z1 = (tmp12 + tmp13) * 4433;
                d[i + 2] = (z1 + tmp13 * 6270 + 1024) >> 11;
                d[i + 6] = (z1 - tmp12 * 15137 + 1024) >> 11;
                z1 = tmp4 + tmp7;
                int z2 = tmp5 + tmp6, z3 = tmp4 + tmp6, z4 = tmp5 + tmp7;
                int z5 = (z3 + z4) * 9633;
                tmp4 *= 2446; tmp5 *= 16819; tmp6 *= 25172; tmp7 *= 12299;
                z1 *= -7373; z2 *= -20995; z3 = z3 * -16069 + z5; z4 = z4 * -3196 + z5;
                d[i + 7] = (tmp4 + z1 + z3 + 1024) >> 11;
                d[i + 5] = (tmp5 + z2 + z4 + 1024) >> 11;
                d[i + 3] = (tmp6 + z2 + z3 + 1024) >> 11;
                d[i + 1] = (tmp7 + z1 + z4 + 1024) >> 11;
            }
            // columns
            for (int i = 0; i < 8; i++) {
                int a0 = d[i], a1 = d[i + 8], a2 = d[i + 16], a3 = d[i + 24];
                int a4 = d[i + 32], a5 = d[i + 40], a6 = d[i + 48], a7 = d[i + 56];
                int tmp0 = a0 + a7, tmp7 = a0 - a7, tmp1 = a1 + a6, tmp6 = a1 - a6;
                int tmp2 = a2 + a5, tmp5 = a2 - a5, tmp3 = a3 + a4, tmp4 = a3 - a4;
                int tmp10 = tmp0 + tmp3, tmp13 = tmp0 - tmp3, tmp11 = tmp1 + tmp2, tmp12 = tmp1 - tmp2;
                d[i] = (tmp10 + tmp11 + 2) >> 2;
                d[i + 32] = (tmp10 - tmp11 + 2) >> 2;
                int z1 = (tmp12 + tmp13) * 4433;
                d[i + 16] = (z1 + tmp13 * 6270 + 16384) >> 15;
                d[i + 48] = (z1 - tmp12 * 15137 + 16384) >> 15;
                z1 = tmp4 + tmp7;
                int z2 = tmp5 + tmp6, z3 = tmp4 + tmp6, z4 = tmp5 + tmp7;
                int z5 = (z3 + z4) * 9633;
                tmp4 *= 2446; tmp5 *= 16819; tmp6 *= 25172; tmp7 *= 12299;
                z1 *= -7373; z2 *= -20995; z3 = z3 * -16069 + z5; z4 = z4 * -3196 + z5;
                d[i + 56] = (tmp4 + z1 + z3 + 16384) >> 15;
                d[i + 40] = (tmp5 + z2 + z4 + 16384) >> 15;
                d[i + 24] = (tmp6 + z2 + z3 + 16384) >> 15;
                d[i + 8] = (tmp7 + z1 + z4 + 16384) >> 15;
            }
            // quantise and code, in zigzag order
            final byte[] o = this.o;
            final int[] zz = ZIGZAG;
            int len = this.len, bb = bitBuf, bc = bitCount;
            int v = d[0], dv = div[0];
            int a = v < 0 ? -v : v;
            int t = a + (dv >> 1);
            int qv = (int) (((long) t * rcp[0]) >> 20);
            if (qv * dv > t) qv--;
            int dc = v < 0 ? -qv : qv;
            int diff = dc - pred;
            a = diff < 0 ? -diff : diff;
            int n = a < 256 ? NBITS[a] : 8 + NBITS[a >> 8];
            bb = (bb << dcSize[n]) | dcCode[n];
            bc += dcSize[n];
            while (bc >= 8) {
                int by = (bb >> (bc - 8)) & 0xff;
                o[len++] = (byte) by;
                if (by == 0xff) o[len++] = 0;
                bc -= 8;
            }
            if (n != 0) {
                bb = (bb << n) | ((diff < 0 ? diff - 1 : diff) & ((1 << n) - 1));
                bc += n;
                while (bc >= 8) {
                    int by = (bb >> (bc - 8)) & 0xff;
                    o[len++] = (byte) by;
                    if (by == 0xff) o[len++] = 0;
                    bc -= 8;
                }
            }
            int run = 0;
            for (int k = 1; k < 64; k++) {
                v = d[zz[k]];
                dv = div[k];
                a = v < 0 ? -v : v;
                t = a + (dv >> 1);
                if (t < dv) {
                    run++;
                    continue;
                }
                qv = (t * rcp[k]) >> 20;
                if (qv * dv > t) qv--;
                while (run > 15) {
                    bb = (bb << acSize[0xF0]) | acCode[0xF0];
                    bc += acSize[0xF0];
                    while (bc >= 8) {
                        int by = (bb >> (bc - 8)) & 0xff;
                        o[len++] = (byte) by;
                        if (by == 0xff) o[len++] = 0;
                        bc -= 8;
                    }
                    run -= 16;
                }
                n = qv < 256 ? NBITS[qv] : 8 + NBITS[qv >> 8];
                int sym = (run << 4) | n;
                bb = (bb << acSize[sym]) | acCode[sym];
                bc += acSize[sym];
                while (bc >= 8) {
                    int by = (bb >> (bc - 8)) & 0xff;
                    o[len++] = (byte) by;
                    if (by == 0xff) o[len++] = 0;
                    bc -= 8;
                }
                bb = (bb << n) | ((v < 0 ? ~qv : qv) & ((1 << n) - 1));
                bc += n;
                while (bc >= 8) {
                    int by = (bb >> (bc - 8)) & 0xff;
                    o[len++] = (byte) by;
                    if (by == 0xff) o[len++] = 0;
                    bc -= 8;
                }
                run = 0;
            }
            if (run > 0) {
                bb = (bb << acSize[0]) | acCode[0];
                bc += acSize[0];
                while (bc >= 8) {
                    int by = (bb >> (bc - 8)) & 0xff;
                    o[len++] = (byte) by;
                    if (by == 0xff) o[len++] = 0;
                    bc -= 8;
                }
            }
            this.len = len;
            bitBuf = bb;
            bitCount = bc;
            return dc;
        }
    }
}
