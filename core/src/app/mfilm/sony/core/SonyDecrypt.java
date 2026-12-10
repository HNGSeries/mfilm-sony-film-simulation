package app.mfilm.sony.core;

/**
 * Sony SR2 block cipher (XOR stream).
 * The pad is applied to data as big-endian 32-bit words, matching dcraw's htonl().
 *
 * Port of dcraw sony_decrypt() by Dave Coffin (https://dechifro.org/dcraw/).
 */
public final class SonyDecrypt {
    private SonyDecrypt() {
    }

    /** Decrypts (or encrypts, it is symmetric) {@code data} in place. Length is rounded down to 4. */
    public static void decrypt(byte[] data, int key) {
        int[] pad = new int[128];
        for (int p = 0; p < 4; p++) {
            key = key * 48828125 + 1;
            pad[p] = key;
        }
        pad[3] = pad[3] << 1 | (pad[0] ^ pad[2]) >>> 31;
        for (int p = 4; p < 127; p++) {
            pad[p] = (pad[p - 4] ^ pad[p - 2]) << 1 | (pad[p - 3] ^ pad[p - 1]) >>> 31;
        }
        int p = 127;
        int words = data.length / 4;
        for (int w = 0; w < words; w++, p++) {
            int v = pad[(p + 1) & 127] ^ pad[(p + 65) & 127];
            pad[p & 127] = v;
            int o = w * 4;
            data[o] ^= (byte) (v >>> 24);
            data[o + 1] ^= (byte) (v >>> 16);
            data[o + 2] ^= (byte) (v >>> 8);
            data[o + 3] ^= (byte) v;
        }
    }
}
