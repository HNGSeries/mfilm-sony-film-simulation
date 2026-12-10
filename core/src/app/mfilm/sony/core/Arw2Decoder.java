package app.mfilm.sony.core;

import java.io.IOException;
import java.io.InputStream;

/**
 * Streams Sony ARW2 rows (8 bits/pixel, 16-pixel blocks) one at a time, so memory
 * use stays at two small row buffers no matter how big the sensor is.
 * Output matches LibRaw (14-bit).
 *
 * Port of dcraw sony_arw2_load_raw() by Dave Coffin (https://dechifro.org/dcraw/).
 */
public final class Arw2Decoder {
    private final int rawWidth;
    private final int[] curve;
    private final byte[] rowBuf;
    private final int[] pix = new int[16];

    public Arw2Decoder(int rawWidth, int[] curve) {
        this.rawWidth = rawWidth;
        this.curve = curve;
        this.rowBuf = new byte[rawWidth + PAD];
    }

    /**
     * Extra bytes after a row: a block whose imax == imin reads 15 deltas and touches
     * two bytes past its 16. dcraw reads past its buffer here; we pad instead.
     */
    public static final int PAD = 2;

    /** Reads one row (rawWidth bytes) from {@code in} and decodes it into {@code out}. */
    public void readRow(InputStream in, int[] out) throws IOException {
        int got = 0;
        while (got < rawWidth) {
            int n = in.read(rowBuf, got, rawWidth - got);
            if (n < 0) throw new IOException("unexpected end of raw data");
            got += n;
        }
        rowBuf[rawWidth] = 0;
        rowBuf[rawWidth + 1] = 0;
        decodeRow(rowBuf, out);
    }

    /** Decodes one row already in {@code data} (length must be at least rawWidth + {@link #PAD}). */
    public void decodeRow(byte[] data, int[] out) {
        int dp = 0;
        int col = 0;
        while (col < rawWidth - 30) {
            int val = (data[dp] & 0xff) | (data[dp + 1] & 0xff) << 8
                    | (data[dp + 2] & 0xff) << 16 | (data[dp + 3] & 0xff) << 24;
            int max = 0x7ff & val;
            int min = 0x7ff & (val >>> 11);
            int imax = 0x0f & (val >>> 22);
            int imin = 0x0f & (val >>> 26);
            int sh = 0;
            while (sh < 4 && (0x80 << sh) <= max - min) sh++;
            int bit = 30;
            for (int i = 0; i < 16; i++) {
                if (i == imax) {
                    pix[i] = max;
                } else if (i == imin) {
                    pix[i] = min;
                } else {
                    int q = dp + (bit >> 3);
                    int w = (data[q] & 0xff) | (data[q + 1] & 0xff) << 8;
                    int v = ((w >>> (bit & 7)) & 0x7f) << sh;
                    v += min;
                    pix[i] = v > 0x7ff ? 0x7ff : v;
                    bit += 7;
                }
            }
            for (int i = 0; i < 16; i++, col += 2) {
                out[col] = curve[pix[i] << 1];
            }
            col -= (col & 1) != 0 ? 1 : 31;
            dp += 16;
        }
    }
}
