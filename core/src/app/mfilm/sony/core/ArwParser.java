package app.mfilm.sony.core;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Minimal TIFF/ARW reader: finds the raw strip, Sony tone curve, crop, and the
 * black level / white balance stored in the encrypted SR2 block.
 * Tag meanings follow dcraw/LibRaw and ExifTool's Sony tag tables.
 *
 * {@code buildCurve} is a port of the Sony tone-curve code (tag 0x7010) in dcraw
 * parse_tiff_ifd() by Dave Coffin (https://dechifro.org/dcraw/).
 */
public final class ArwParser {
    private static final int TAG_MAKE = 0x10f;
    private static final int TAG_MODEL = 0x110;
    private static final int TAG_WIDTH = 0x100;
    private static final int TAG_HEIGHT = 0x101;
    private static final int TAG_BPS = 0x102;
    private static final int TAG_COMPRESSION = 0x103;
    private static final int TAG_STRIP_OFFSETS = 0x111;
    private static final int TAG_STRIP_BYTES = 0x117;
    private static final int TAG_SUB_IFDS = 0x14a;
    private static final int TAG_EXIF_IFD = 0x8769;
    private static final int TAG_DNG_PRIVATE = 0xc634;
    private static final int TAG_SONY_CURVE = 0x7010;
    private static final int TAG_SR2_OFFSET = 0x7200;
    private static final int TAG_SR2_LENGTH = 0x7201;
    private static final int TAG_SR2_KEY = 0x7221;
    private static final int TAG_WB_GRBG = 0x7303;
    private static final int TAG_BLACK = 0x7310;
    private static final int TAG_WB_RGGB = 0x7313;
    private static final int TAG_WHITE = 0x787f;
    private static final int TAG_CROP_TOPLEFT = 0x74c7;
    private static final int TAG_CROP_SIZE = 0x74c8;

    private static final int MAX_IFDS = 64;
    private static final int MAX_ENTRIES = 1024;

    private final ArwInfo info = new ArwInfo();
    private final Set<Long> visited = new HashSet<Long>();
    private long sr2Offset;
    private long sr2Length;
    private long sr2Key = -1;
    private int[] wbGrbg;
    private long bestRawArea;

    private ArwParser() {
    }

    private long firstIfd;

    public static ArwInfo parse(ByteSource src) throws IOException {
        ArwParser p = new ArwParser();
        p.run(src);
        return p.info;
    }

    private void run(ByteSource src) throws IOException {
        int b0 = src.u8(0), b1 = src.u8(1);
        if (b0 == 'I' && b1 == 'I') src.setLittleEndian(true);
        else if (b0 == 'M' && b1 == 'M') src.setLittleEndian(false);
        else throw new IOException("not a TIFF file");
        if (src.u16(2) != 42) throw new IOException("bad TIFF magic");

        long ifd = src.u32(4);
        firstIfd = ifd;
        while (ifd != 0 && visited.size() < MAX_IFDS) {
            ifd = parseIfd(src, ifd);
        }

        if (sr2Length > 0 && sr2Key >= 0 && sr2Offset > 0
                && sr2Offset + sr2Length <= src.length() && sr2Length < (1 << 20)) {
            byte[] buf = new byte[(int) sr2Length];
            src.read(sr2Offset, buf, 0, buf.length);
            SonyDecrypt.decrypt(buf, (int) sr2Key);
            ByteSource sr2 = new ByteSource.BufferSource(buf, sr2Offset, src.isLittleEndian());
            try {
                parseIfd(sr2, sr2Offset);
                info.sr2Decrypted = true;
            } catch (IOException e) {
                info.sr2Decrypted = false;
            }
        }
        if (info.wbRggb == null && wbGrbg != null) {
            info.wbRggb = new int[] {wbGrbg[1], wbGrbg[0], wbGrbg[3], wbGrbg[2]};
        }
        info.curve = buildCurve(info.curveKnots);
        if (info.cropWidth <= 0 || info.cropHeight <= 0
                || info.cropLeft + info.cropWidth > info.rawWidth
                || info.cropTop + info.cropHeight > info.rawHeight) {
            CameraTable.applyCrop(info);
        }
    }

    /** Parses one IFD, recursing into sub-IFDs. Returns the next IFD offset. */
    private long parseIfd(ByteSource src, long off) throws IOException {
        if (!visited.add(off) || off <= 0 || off + 2 > src.length()) return 0;
        int n = src.u16(off);
        if (n <= 0 || n > MAX_ENTRIES) return 0;

        int width = 0, height = 0, bps = 0, comp = 0;
        long stripOff = 0, stripBytes = 0;

        for (int i = 0; i < n; i++) {
            long e = off + 2 + 12L * i;
            int tag = src.u16(e);
            int type = src.u16(e + 2);
            long count = src.u32(e + 4);
            long valPos = valuePos(src, e, type, count);
            switch (tag) {
                case TAG_MAKE:
                    if (info.make.length() == 0) info.make = src.ascii(valPos, (int) Math.min(count, 64));
                    break;
                case TAG_MODEL:
                    if (info.model.length() == 0) info.model = src.ascii(valPos, (int) Math.min(count, 64));
                    break;
                case 0x0112:
                    if (off == firstIfd) info.orientation = (int) num(src, valPos, type, 0);
                    break;
                case TAG_WIDTH: width = (int) num(src, valPos, type, 0); break;
                case TAG_HEIGHT: height = (int) num(src, valPos, type, 0); break;
                case TAG_BPS: bps = (int) num(src, valPos, type, 0); break;
                case TAG_COMPRESSION: comp = (int) num(src, valPos, type, 0); break;
                case TAG_STRIP_OFFSETS: stripOff = num(src, valPos, type, 0); break;
                case TAG_STRIP_BYTES: stripBytes = num(src, valPos, type, 0); break;
                case TAG_SUB_IFDS:
                case TAG_EXIF_IFD:
                    for (int k = 0; k < count && k < 8; k++) {
                        try {
                            long sub = num(src, valPos, type == 13 ? 4 : type, k);
                            if (sub > 0) parseIfd(src, sub);
                        } catch (IOException ignored) {
                            // A broken sub-IFD must not hide the raw strip.
                        }
                    }
                    break;
                case TAG_DNG_PRIVATE:
                    // Sony stores the offset of the SR2Private IFD here (4 bytes).
                    if (count >= 4) {
                        byte[] b = new byte[4];
                        src.read(valPos, b, 0, 4);
                        long sr2Private = src.isLittleEndian()
                                ? (b[0] & 0xffL) | (b[1] & 0xffL) << 8 | (b[2] & 0xffL) << 16 | (b[3] & 0xffL) << 24
                                : (b[0] & 0xffL) << 24 | (b[1] & 0xffL) << 16 | (b[2] & 0xffL) << 8 | (b[3] & 0xffL);
                        parseIfd(src, sr2Private);
                    }
                    break;
                case TAG_SR2_OFFSET: sr2Offset = num(src, valPos, type, 0); break;
                case TAG_SR2_LENGTH: sr2Length = num(src, valPos, type, 0); break;
                case TAG_SR2_KEY:
                    // dcraw reads the key with get4() in file byte order.
                    sr2Key = src.u32(valPos);
                    break;
                case TAG_SONY_CURVE:
                    if (count >= 4) {
                        int[] k = new int[] {0, 0, 0, 0, 0, 4095};
                        for (int c = 0; c < 4; c++) k[c + 1] = (int) (num(src, valPos, type, c) >> 2) & 0xfff;
                        info.curveKnots = k;
                    }
                    break;
                case TAG_BLACK:
                    if (count >= 4) info.blackRggb = nums(src, valPos, type, 4);
                    break;
                case TAG_WB_RGGB:
                    if (count >= 4) info.wbRggb = nums(src, valPos, type, 4);
                    break;
                case TAG_WB_GRBG:
                    if (count >= 4) wbGrbg = nums(src, valPos, type, 4);
                    break;
                case TAG_WHITE:
                    if (count >= 1) info.whiteLevel = (int) num(src, valPos, type, 0);
                    break;
                case TAG_CROP_TOPLEFT:
                    if (count >= 2) {
                        info.cropLeft = (int) num(src, valPos, type, 0);
                        info.cropTop = (int) num(src, valPos, type, 1);
                    }
                    break;
                case TAG_CROP_SIZE:
                    if (count >= 2) {
                        info.cropWidth = (int) num(src, valPos, type, 0);
                        info.cropHeight = (int) num(src, valPos, type, 1);
                    }
                    break;
                default:
                    break;
            }
        }

        long area = (long) width * height;
        if ((comp == 32767 || comp == 1) && stripOff > 0 && stripBytes > 0 && area > bestRawArea) {
            bestRawArea = area;
            info.rawWidth = width;
            info.rawHeight = height;
            info.bitsPerSample = bps;
            info.compression = comp;
            info.dataOffset = stripOff;
            info.dataBytes = stripBytes;
        }
        long nextPos = off + 2 + 12L * n;
        return nextPos + 4 <= src.length() ? src.u32(nextPos) : 0;
    }

    private static int typeSize(int type) {
        switch (type) {
            case 3: case 8: return 2;
            case 4: case 9: case 11: case 13: return 4;
            case 5: case 10: case 12: return 8;
            default: return 1;
        }
    }

    private static long valuePos(ByteSource src, long entry, int type, long count) throws IOException {
        long size = typeSize(type) * count;
        return size <= 4 ? entry + 8 : src.u32(entry + 8);
    }

    private static long num(ByteSource src, long pos, int type, int index) throws IOException {
        switch (type) {
            case 3: case 8: return src.u16(pos + 2L * index);
            case 4: case 9: case 13: return src.u32(pos + 4L * index);
            default: return src.u8(pos + index);
        }
    }

    private static int[] nums(ByteSource src, long pos, int type, int n) throws IOException {
        int[] r = new int[n];
        for (int i = 0; i < n; i++) r[i] = (int) num(src, pos, type, i);
        return r;
    }

    /** dcraw: curve[j] = curve[j-1] + (1 << i) between knots, identity before. */
    static int[] buildCurve(int[] knots) {
        int[] curve = new int[0x1000];
        for (int i = 0; i < curve.length; i++) curve[i] = i;
        if (knots == null) return curve;
        for (int i = 0; i < 5; i++) {
            for (int j = knots[i] + 1; j <= knots[i + 1] && j < curve.length; j++) {
                curve[j] = curve[j - 1] + (1 << i);
            }
        }
        return curve;
    }
}
