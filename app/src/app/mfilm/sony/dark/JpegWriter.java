package app.mfilm.sony.dark;

import java.io.IOException;
import java.io.OutputStream;

/**
 * A small baseline JPEG encoder that takes the picture a band of 16 rows at a time, so a print far bigger
 * than the camera's 24 MB Java heap can be written (Android's Bitmap.compress needs the whole picture in
 * memory). YCbCr 4:2:0, the standard tables scaled by quality, the standard Huffman codes.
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
    private final int[] dcLumCode = new int[12], dcLumSize = new int[12];
    private final int[] dcChrCode = new int[12], dcChrSize = new int[12];
    private final int[] acLumCode = new int[256], acLumSize = new int[256];
    private final int[] acChrCode = new int[256], acChrSize = new int[256];
    private final int[] block = new int[64];
    private final int mcuW;
    private final int[] yBand;      // 16 rows of luma, padded to whole MCUs
    private final int[] cbBand;     // 8 rows, half width
    private final int[] crBand;
    private int rowsDone;
    private int predY, predCb, predCr;
    private int bitBuf, bitCount;
    private final byte[] buf = new byte[8192];
    private int bufLen;

    /** Writes the headers. orientation: the EXIF Orientation to record (1 = none). */
    JpegWriter(OutputStream out, int width, int height, int quality, int orientation) throws IOException {
        this.out = out;
        this.width = width;
        this.height = height;
        mcuW = (width + 15) / 16;
        yBand = new int[mcuW * 16 * 16];
        cbBand = new int[mcuW * 8 * 8];
        crBand = new int[mcuW * 8 * 8];
        int q = quality < 1 ? 1 : (quality > 100 ? 100 : quality);
        int scale = q < 50 ? 5000 / q : 200 - q * 2;
        for (int i = 0; i < 64; i++) {
            qLum[i] = clampQ((Q_LUM[i] * scale + 50) / 100);
            qChr[i] = clampQ((Q_CHR[i] * scale + 50) / 100);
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
        // SOS
        w16(0xFFDA);
        w16(12);
        b(3);
        b(1); b(0x00);
        b(2); b(0x11);
        b(3); b(0x11);
        b(0); b(63); b(0);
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

    /**
     * The next rows of the picture: rgb holds rows x width pixels as 0xRRGGBB (the top byte is ignored).
     * Every call but the last must bring exactly 16 rows.
     */
    void writeBand(int[] rgb, int rows) throws IOException {
        if (rows <= 0) return;
        int yw = mcuW * 16;
        int cw = mcuW * 8;
        for (int y = 0; y < 16; y++) {
            int sy = y < rows ? y : rows - 1;
            int src = sy * width;
            int dst = y * yw;
            for (int x = 0; x < yw; x++) {
                int p = rgb[src + (x < width ? x : width - 1)];
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, bl = p & 0xff;
                yBand[dst + x] = ((19595 * r + 38470 * g + 7471 * bl + 32768) >> 16) - 128;
            }
        }
        for (int y = 0; y < 8; y++) {
            int sy0 = 2 * y < rows ? 2 * y : rows - 1;
            int sy1 = 2 * y + 1 < rows ? 2 * y + 1 : rows - 1;
            for (int x = 0; x < cw; x++) {
                int x0 = 2 * x < width ? 2 * x : width - 1;
                int x1 = 2 * x + 1 < width ? 2 * x + 1 : width - 1;
                int p0 = rgb[sy0 * width + x0], p1 = rgb[sy0 * width + x1];
                int p2 = rgb[sy1 * width + x0], p3 = rgb[sy1 * width + x1];
                int r = ((p0 >> 16) & 0xff) + ((p1 >> 16) & 0xff) + ((p2 >> 16) & 0xff) + ((p3 >> 16) & 0xff);
                int g = ((p0 >> 8) & 0xff) + ((p1 >> 8) & 0xff) + ((p2 >> 8) & 0xff) + ((p3 >> 8) & 0xff);
                int bl = (p0 & 0xff) + (p1 & 0xff) + (p2 & 0xff) + (p3 & 0xff);
                cbBand[y * cw + x] = (-11059 * r - 21709 * g + 32768 * bl + 131072) >> 18;
                crBand[y * cw + x] = (32768 * r - 27439 * g - 5329 * bl + 131072) >> 18;
            }
        }
        for (int mx = 0; mx < mcuW; mx++) {
            for (int k = 0; k < 4; k++) {
                load(yBand, yw, mx * 16 + (k & 1) * 8, (k >> 1) * 8);
                predY = encode(qLum, predY, dcLumCode, dcLumSize, acLumCode, acLumSize);
            }
            load(cbBand, cw, mx * 8, 0);
            predCb = encode(qChr, predCb, dcChrCode, dcChrSize, acChrCode, acChrSize);
            load(crBand, cw, mx * 8, 0);
            predCr = encode(qChr, predCr, dcChrCode, dcChrSize, acChrCode, acChrSize);
        }
        rowsDone += rows;
    }

    int rowsWritten() {
        return rowsDone;
    }

    private void load(int[] plane, int stride, int x0, int y0) {
        for (int y = 0; y < 8; y++) {
            int s = (y0 + y) * stride + x0;
            System.arraycopy(plane, s, block, y * 8, 8);
        }
    }

    private static int descale(int x, int n) {
        return (x + (1 << (n - 1))) >> n;
    }

    private void fdct() {
        final int[] d = block;
        for (int i = 0; i < 64; i += 8) {
            int tmp0 = d[i] + d[i + 7], tmp7 = d[i] - d[i + 7];
            int tmp1 = d[i + 1] + d[i + 6], tmp6 = d[i + 1] - d[i + 6];
            int tmp2 = d[i + 2] + d[i + 5], tmp5 = d[i + 2] - d[i + 5];
            int tmp3 = d[i + 3] + d[i + 4], tmp4 = d[i + 3] - d[i + 4];
            int tmp10 = tmp0 + tmp3, tmp13 = tmp0 - tmp3, tmp11 = tmp1 + tmp2, tmp12 = tmp1 - tmp2;
            d[i] = (tmp10 + tmp11) << 2;
            d[i + 4] = (tmp10 - tmp11) << 2;
            int z1 = (tmp12 + tmp13) * 4433;
            d[i + 2] = descale(z1 + tmp13 * 6270, 11);
            d[i + 6] = descale(z1 - tmp12 * 15137, 11);
            z1 = tmp4 + tmp7;
            int z2 = tmp5 + tmp6, z3 = tmp4 + tmp6, z4 = tmp5 + tmp7;
            int z5 = (z3 + z4) * 9633;
            tmp4 *= 2446; tmp5 *= 16819; tmp6 *= 25172; tmp7 *= 12299;
            z1 *= -7373; z2 *= -20995; z3 *= -16069; z4 *= -3196;
            z3 += z5; z4 += z5;
            d[i + 7] = descale(tmp4 + z1 + z3, 11);
            d[i + 5] = descale(tmp5 + z2 + z4, 11);
            d[i + 3] = descale(tmp6 + z2 + z3, 11);
            d[i + 1] = descale(tmp7 + z1 + z4, 11);
        }
        for (int i = 0; i < 8; i++) {
            int tmp0 = d[i] + d[i + 56], tmp7 = d[i] - d[i + 56];
            int tmp1 = d[i + 8] + d[i + 48], tmp6 = d[i + 8] - d[i + 48];
            int tmp2 = d[i + 16] + d[i + 40], tmp5 = d[i + 16] - d[i + 40];
            int tmp3 = d[i + 24] + d[i + 32], tmp4 = d[i + 24] - d[i + 32];
            int tmp10 = tmp0 + tmp3, tmp13 = tmp0 - tmp3, tmp11 = tmp1 + tmp2, tmp12 = tmp1 - tmp2;
            d[i] = descale(tmp10 + tmp11, 2);
            d[i + 32] = descale(tmp10 - tmp11, 2);
            int z1 = (tmp12 + tmp13) * 4433;
            d[i + 16] = descale(z1 + tmp13 * 6270, 15);
            d[i + 48] = descale(z1 - tmp12 * 15137, 15);
            z1 = tmp4 + tmp7;
            int z2 = tmp5 + tmp6, z3 = tmp4 + tmp6, z4 = tmp5 + tmp7;
            int z5 = (z3 + z4) * 9633;
            tmp4 *= 2446; tmp5 *= 16819; tmp6 *= 25172; tmp7 *= 12299;
            z1 *= -7373; z2 *= -20995; z3 *= -16069; z4 *= -3196;
            z3 += z5; z4 += z5;
            d[i + 56] = descale(tmp4 + z1 + z3, 15);
            d[i + 40] = descale(tmp5 + z2 + z4, 15);
            d[i + 24] = descale(tmp6 + z2 + z3, 15);
            d[i + 8] = descale(tmp7 + z1 + z4, 15);
        }
    }

    private int encode(int[] q, int pred, int[] dcCode, int[] dcSize, int[] acCode, int[] acSize) throws IOException {
        fdct();
        final int[] d = block;
        // quantise in zigzag order (the DCT's output is 8 times the true coefficient)
        int dc = quant(d[0], q[0] << 3);
        int diff = dc - pred;
        int a = diff < 0 ? -diff : diff;
        int n = 0;
        while (a != 0) {
            n++;
            a >>= 1;
        }
        put(dcCode[n], dcSize[n]);
        if (n != 0) put(diff < 0 ? diff - 1 + (1 << n) : diff, n);
        int run = 0;
        for (int k = 1; k < 64; k++) {
            int z = ZIGZAG[k];
            int v = quant(d[z], q[z] << 3);
            if (v == 0) {
                run++;
                continue;
            }
            while (run > 15) {
                put(acCode[0xF0], acSize[0xF0]);
                run -= 16;
            }
            a = v < 0 ? -v : v;
            n = 0;
            while (a != 0) {
                n++;
                a >>= 1;
            }
            int sym = (run << 4) | n;
            put(acCode[sym], acSize[sym]);
            put(v < 0 ? v - 1 + (1 << n) : v, n);
            run = 0;
        }
        if (run > 0) put(acCode[0], acSize[0]);
        return dc;
    }

    private static int quant(int v, int div) {
        return v >= 0 ? (v + (div >> 1)) / div : -((-v + (div >> 1)) / div);
    }

    private void put(int code, int size) throws IOException {
        bitBuf = (bitBuf << size) | (code & ((1 << size) - 1));
        bitCount += size;
        while (bitCount >= 8) {
            int v = (bitBuf >> (bitCount - 8)) & 0xff;
            b(v);
            if (v == 0xff) b(0);
            bitCount -= 8;
        }
    }

    /** Ends the picture. Rows never brought are an error for the caller to have avoided. */
    void finish() throws IOException {
        if (bitCount > 0) put(0x7f, 8 - bitCount);      // pad with ones
        w16(0xFFD9);
        out.write(buf, 0, bufLen);
        bufLen = 0;
        out.flush();
    }
}
