package app.mfilm.sony.core;

/** What M-Film needs to know about a Sony ARW file. Filled by {@link ArwParser}. */
public final class ArwInfo {
    public String make = "";
    public String model = "";

    public int rawWidth;
    public int rawHeight;
    public int bitsPerSample;
    public int compression;
    public long dataOffset;
    public long dataBytes;

    /** dcraw-style Sony curve knots (6 values), null when tag 0x7010 is missing. */
    public int[] curveKnots;
    /** Lookup for 12-bit indexes (pix << 1). Always set; identity when no knots. */
    public int[] curve;

    /** Black level per channel in R, G, G, B order; null when unknown. */
    public int[] blackRggb;
    public int whiteLevel = -1;
    /** As-shot white balance multipliers in R, G, G, B order; null when unknown. */
    public int[] wbRggb;

    public int cropLeft;
    public int cropTop;
    public int cropWidth;
    public int cropHeight;

    /** True when the encrypted SR2 block was found and decoded. */
    public boolean sr2Decrypted;
    /** TIFF Orientation of the main image (1 = as shot landscape, 6 = turn right, 8 = turn left, 3 = upside down). */
    public int orientation = 1;

    /** Sony "ARW 2" lossy 8 bits/pixel layout that {@link Arw2Decoder} reads. */
    public boolean isArw2() {
        return compression == 32767 && dataBytes == (long) rawWidth * rawHeight;
    }

    public int black() {
        if (blackRggb == null) return CameraColor.defaultBlack(model);
        int m = Integer.MAX_VALUE;
        for (int v : blackRggb) m = Math.min(m, v);
        return m;
    }

    public int white() {
        return whiteLevel > 0 ? whiteLevel : 16383;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(make).append(' ').append(model)
          .append(" raw=").append(rawWidth).append('x').append(rawHeight)
          .append(" bps=").append(bitsPerSample)
          .append(" comp=").append(compression)
          .append(" data@").append(dataOffset).append('+').append(dataBytes)
          .append(" arw2=").append(isArw2())
          .append(" crop=").append(cropLeft).append(',').append(cropTop)
          .append(' ').append(cropWidth).append('x').append(cropHeight)
          .append(" black=").append(arr(blackRggb))
          .append(" white=").append(whiteLevel)
          .append(" wb=").append(arr(wbRggb))
          .append(" knots=").append(arr(curveKnots))
          .append(" sr2=").append(sr2Decrypted);
        return sb.toString();
    }

    private static String arr(int[] a) {
        if (a == null) return "-";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(a[i]);
        }
        return sb.append(']').toString();
    }
}
