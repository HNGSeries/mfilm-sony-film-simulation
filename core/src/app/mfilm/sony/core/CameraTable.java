package app.mfilm.sony.core;

/** Per-model facts that ARW files do not carry in a tag we read. */
public final class CameraTable {
    private CameraTable() {
    }

    /**
     * Sets the visible image area when the file had no Sony crop tags (0x74c7/0x74c8).
     * a5000 value checked against LibRaw on a real a5000 file. Other models use the same margins
     * (48 columns, 24 rows): on the 24 MP bodies (a5100, a6000, a6300, a6500: raw 6048 wide) that gives
     * 6000x4000, inside LibRaw's 6024-wide area (identify.cpp: raw_width 6048, width -= 24), so no edge
     * columns are developed. Not yet checked against a real file from those bodies.
     */
    public static void applyCrop(ArwInfo info) {
        String m = info.model == null ? "" : info.model.trim().toUpperCase();
        if (m.equals("ILCE-5000") && info.rawWidth == 5504 && info.rawHeight == 3656) {
            info.cropLeft = 0;
            info.cropTop = 0;
            info.cropWidth = 5456;
            info.cropHeight = 3632;
            return;
        }
        info.cropLeft = 0;
        info.cropTop = 0;
        info.cropWidth = Math.max(0, info.rawWidth - 48) & ~1;
        info.cropHeight = Math.max(0, info.rawHeight - 24) & ~1;
    }
}
