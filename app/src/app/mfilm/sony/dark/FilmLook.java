package app.mfilm.sony.dark;

/**
 * What a film stock does to a frame beyond its colour table: the scanner exposure, the glow round
 * highlights and the grain. The numbers are M-Film's own (ml-dev/films/films.py in the Canon repository,
 * the same ones Darkrooms and the Magic Lantern build develop with); the table below is generated from
 * that file by tools/gen_looks.py, so edit films.py and run it again rather than changing a row here.
 * The colour itself is the stock's table in assets/looks/<key>.lut.
 */
public final class FilmLook {
    public final String key;
    public final boolean slide;
    public final float ev;
    public final float halation;
    public final float halThr;
    public final float halR, halG, halB;
    public final float grain;
    public final float grainSize;
    public final boolean mono;

    FilmLook(String key, boolean slide, float ev, float halation, float halThr, float halR, float halG, float halB,
             float grain, float grainSize, boolean mono) {
        this.key = key;
        this.slide = slide;
        this.ev = ev;
        this.halation = halation;
        this.halThr = halThr;
        this.halR = halR;
        this.halG = halG;
        this.halB = halB;
        this.grain = grain;
        this.grainSize = grainSize;
        this.mono = mono;
    }

    public static FilmLook of(String key) {
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].key.equals(key)) return ALL[i];
        }
        return null;
    }

    // ---- generated: tools/gen_looks.py
    static final FilmLook[] ALL = {
        new FilmLook("portra400", false, 0.3f, 0.01f, 0.97f, 1.0f, 0.28f, 0.06f, 0.014f, 0.95f, false),
        new FilmLook("cinestill800t", false, 0.0f, 0.01f, 0.96f, 1.0f, 0.28f, 0.06f, 0.026f, 1.4f, false),
        new FilmLook("ektar100", false, 0.0f, 0.01f, 0.96f, 1.0f, 0.28f, 0.06f, 0.009f, 0.8f, false),
        new FilmLook("gold200", false, 0.2f, 0.01f, 0.96f, 1.0f, 0.28f, 0.06f, 0.016f, 1.1f, false),
        new FilmLook("superia400", false, 0.1f, 0.01f, 0.91f, 1.0f, 0.59f, 0.46f, 0.02f, 1.2f, false),
        new FilmLook("velvia50", true, -0.3f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.007f, 0.7f, false),
        new FilmLook("hp5", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.028f, 1.3f, true),
        new FilmLook("trix400", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.036f, 1.3f, true),
        new FilmLook("cinestill400t", false, 0.0f, 0.01f, 0.96f, 1.0f, 0.28f, 0.06f, 0.022f, 1.3f, false),
        new FilmLook("portra160", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.52f, 0.38f, 0.0181f, 1.0f, false),
        new FilmLook("portra800", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0285f, 1.25f, false),
        new FilmLook("portra160nc", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0181f, 1.0f, false),
        new FilmLook("portra160vc", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0181f, 1.0f, false),
        new FilmLook("portra400nc", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.018f, 1.05f, false),
        new FilmLook("portra400vc", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.018f, 1.05f, false),
        new FilmLook("portra400uc", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.018f, 1.05f, false),
        new FilmLook("elite200", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0195f, 1.03f, false),
        new FilmLook("elite400", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, false),
        new FilmLook("pro160c", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0181f, 1.0f, false),
        new FilmLook("pro400h", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.016f, 1.0f, false),
        new FilmLook("pro800z", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0285f, 1.25f, false),
        new FilmLook("reala100", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, false),
        new FilmLook("superia100", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, false),
        new FilmLook("superia200", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0195f, 1.03f, false),
        new FilmLook("superia800", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0285f, 1.25f, false),
        new FilmLook("superia1600", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.033f, 1.36f, false),
        new FilmLook("xtra800", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0285f, 1.25f, false),
        new FilmLook("vista200", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0195f, 1.03f, false),
        new FilmLook("ultra100", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, false),
        new FilmLook("redscale100", false, 0.2f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, false),
        new FilmLook("velvia100", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("provia100f", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("provia400f", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0168f, 1.14f, false),
        new FilmLook("provia400x", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0168f, 1.14f, false),
        new FilmLook("astia100f", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("sensia100", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("kodachrome25", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0042f, 0.7f, false),
        new FilmLook("kodachrome64", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0083f, 0.84f, false),
        new FilmLook("kodachrome200", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0136f, 1.03f, false),
        new FilmLook("e100gx", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("e100vs", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("elitechrome200", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0136f, 1.03f, false),
        new FilmLook("elitechrome400", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0168f, 1.14f, false),
        new FilmLook("extracolor100", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("precisa100", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("elite100xpro", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, false),
        new FilmLook("superia200xpro", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0195f, 1.03f, false),
        new FilmLook("xproslide200", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0195f, 1.03f, false),
        new FilmLook("tmax100", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, true),
        new FilmLook("tmax400", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, true),
        new FilmLook("tmax3200", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0375f, 1.47f, true),
        new FilmLook("bw400cn", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, true),
        new FilmLook("hie", false, 0.0f, 0.01f, 0.75f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, true),
        new FilmLook("delta100", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, true),
        new FilmLook("delta400", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, true),
        new FilmLook("delta3200", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0375f, 1.47f, true),
        new FilmLook("fp4", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0163f, 0.95f, true),
        new FilmLook("panf50", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.81f, true),
        new FilmLook("hps800", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0285f, 1.25f, true),
        new FilmLook("xp2", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, true),
        new FilmLook("acros100", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, true),
        new FilmLook("neopan1600", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.033f, 1.36f, true),
        new FilmLook("apx25", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.006f, 0.7f, true),
        new FilmLook("apx100", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, true),
        new FilmLook("retro80s", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0132f, 0.88f, true),
        new FilmLook("retro100", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.015f, 0.92f, true),
        new FilmLook("ortho25", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.006f, 0.7f, true),
        new FilmLook("ir400", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, true),
        new FilmLook("portra800p1", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.033f, 1.36f, false),
        new FilmLook("portra800p2", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0375f, 1.47f, false),
        new FilmLook("ultramax400", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, false),
        new FilmLook("c200", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0195f, 1.03f, false),
        new FilmLook("xtra400", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.024f, 1.14f, false),
        new FilmLook("e100", true, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.92f, false),
        new FilmLook("vision50d", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0105f, 0.81f, false),
        new FilmLook("vision200t", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0195f, 1.03f, false),
        new FilmLook("vision250d", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0209f, 1.07f, false),
        new FilmLook("vision500t", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0254f, 1.18f, false),
        new FilmLook("verita200d", false, 0.0f, 0.01f, 0.93f, 1.0f, 0.28f, 0.06f, 0.0195f, 1.03f, false),
    };
    // ---- end generated
}
