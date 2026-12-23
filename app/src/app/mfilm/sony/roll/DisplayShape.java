package app.mfilm.sony.roll;

/**
 * How M-Film's screens are laid out for the shape of the display that shows them. The app draws into a
 * 640x480 framebuffer that every camera stretches over its whole display: the 16:9 rear LCD of the A5000, a6000
 * class and NEX bodies, the 4:3 one of the a7, RX, HX and WX bodies, or an EVF (4:3). The layout is always
 * BASE_W wide and as high as the display's shape asks for, so shapes come out square and nothing is left empty.
 * Aspects are physical width / height as Sony's DisplayManager reports them (0 when unknown), the way ma1co's
 * PMCADemo works out a display's pixel aspect.
 */
public final class DisplayShape {
    public static final float BASE_W = 854f;
    /** The layout's height on a 16:9 display, the lowest it gets. */
    public static final float BASE_H = 480f;
    /** The shape BASE_W x BASE_H is drawn for. */
    public static final float WIDE = 16f / 9f;
    public static final float FOUR_THIRDS = 4f / 3f;
    /** Below this difference (3 %) a display counts as 16:9. */
    static final float TOLERANCE = 0.03f;
    /** No display is taken to be narrower than this (Sony names 11:9 as the narrowest). */
    static final float NARROWEST = 11f / 9f;

    private DisplayShape() {}

    /** The layout's height on a display of this aspect: BASE_H at 16:9, wider or unknown; 640.5 at 4:3. */
    public static float layoutHeight(float aspect) {
        if (!(aspect > 0f) || aspect >= WIDE * (1f - TOLERANCE)) return BASE_H;
        return BASE_W / Math.max(aspect, NARROWEST);
    }

    /**
     * How much M-Film's own screens are squeezed side to side on a display wider than 16:9, which leaves a
     * band at each side; 1 on every other.
     */
    public static float squeezeX(float aspect) {
        return aspect > WIDE * (1f + TOLERANCE) ? WIDE / aspect : 1f;
    }

    /**
     * {left, top, right, bottom} of a picture of aspect img fitted, at its own shape, in the middle of the
     * layout (BASE_W x layoutHeight) on a display of this aspect (0 = unknown, taken as 16:9).
     */
    public static float[] picture(float aspect, float img) {
        float a = aspect > 0f ? aspect : WIDE;
        float w = BASE_W, h = layoutHeight(aspect);
        if (a >= img) {
            float half = w * (img / a) / 2f;
            return new float[] {w / 2f - half, 0f, w / 2f + half, h};
        }
        float half = h * (a / img) / 2f;
        return new float[] {0f, h / 2f - half, w, h / 2f + half};
    }

    /** The physical aspect of a DisplayManager aspect code, from the codes the firmware itself names; 0 if none. */
    public static float aspectOf(int code, int[] codes, float[] values) {
        if (codes == null || values == null) return 0f;
        for (int i = 0; i < codes.length && i < values.length; i++) {
            if (codes[i] == code && codes[i] != Integer.MIN_VALUE) return values[i];
        }
        return 0f;
    }

    /**
     * The aspect to lay out for: what the firmware reports, else what is known of the body (its rear LCD's own
     * shape; every Sony EVF is 4:3).
     */
    public static float choose(float reported, boolean finder, float bodyPanel) {
        if (reported > 0f) return reported;
        return finder ? FOUR_THIRDS : bodyPanel;
    }
}
