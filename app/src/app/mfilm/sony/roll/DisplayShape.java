package app.mfilm.sony.roll;

/**
 * #285: how much M-Film's own screens must be squeezed to keep their shapes on a display whose shape
 * differs from the rear panel's, the one the layout is drawn for (a 640x480 framebuffer the panel
 * stretches to its width). Aspects are physical width / height as Sony's DisplayManager reports them
 * for each device (0 when unknown), the way ma1co's PMCADemo works out a display's pixel aspect.
 */
public final class DisplayShape {
    /** Below this difference (3 %) the screens are left as they are. */
    static final float TOLERANCE = 0.03f;

    private DisplayShape() {}

    /**
     * {x, y} scale for the whole screen about its centre; {1, 1} when an aspect is unknown or they match.
     * A display narrower than the panel stretches the framebuffer less, so everything looks squeezed side
     * to side by that ratio: the screen is then squeezed top to bottom by the same ratio instead (bands
     * above and below), and the other way round on a wider one.
     */
    public static float[] fix(float activeAspect, float panelAspect) {
        if (!(activeAspect > 0f) || !(panelAspect > 0f)) return new float[] {1f, 1f};
        float r = activeAspect / panelAspect;
        if (Math.abs(r - 1f) <= TOLERANCE) return new float[] {1f, 1f};
        return r < 1f ? new float[] {1f, r} : new float[] {1f / r, 1f};
    }

    /** The physical aspect of a DisplayManager aspect code, from the codes the firmware itself names; 0 if none. */
    public static float aspectOf(int code, int[] codes, float[] values) {
        if (codes == null || values == null) return 0f;
        for (int i = 0; i < codes.length && i < values.length; i++) {
            if (codes[i] == code && codes[i] != Integer.MIN_VALUE) return values[i];
        }
        return 0f;
    }
}
