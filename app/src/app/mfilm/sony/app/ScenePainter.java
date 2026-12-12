package app.mfilm.sony.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import app.mfilm.sony.roll.RollLog;

/**
 * The screens added in 0.1.0: the start-up mark, the rewind, and the darkroom (its list of rolls, the
 * developing screen under the safelight, and the print viewer). They draw with MFilmOverlayView's
 * primitives and follow its two-layer rule: static parts under bgPart(), moving parts after fgPart().
 */
final class ScenePainter {
    static final int BOOT_MS = 1700;
    static final int REWIND_MS = 2400;
    static final int DARK_ROWS = 4;

    // levels a 12-bit screen shows exactly, so the safelight's dithered glow fades into the wall without an edge
    private static final int C_SAFE_BG = 0xFF110000;
    private static final int C_SAFE_TRAY = 0xFF1C0606;
    private static final int C_SAFE_LINE = 0xFF4A120C;
    private static final int C_SAFE_RED = 0xFFE0442F;

    private final MFilmOverlayView v;
    private final MFilmOverlayView.UiModel m;
    private final Path hex = new Path();
    private final RectF dst = new RectF();
    private final Paint safelight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final char[] one = new char[1];
    private final char[] keyCtr = "CTR".toCharArray();
    private final char[] keyTrash = "TRASH".toCharArray();
    private final char[] keyPlay = "PLAY".toCharArray();
    private final char[] keyArrows = {'◄', '►'};
    private final char[] keyUpDown = {'▲', '▼'};

    ScenePainter(MFilmOverlayView view, MFilmOverlayView.UiModel model) {
        v = view;
        m = model;
        safelight.setStyle(Paint.Style.FILL);
        safelight.setShader(new RadialGradient(427f, 196f, 300f, 0x66E0301C, 0x00E0301C, Shader.TileMode.CLAMP));
    }

    private static float c01(float t) {
        return t < 0f ? 0f : (t > 1f ? 1f : t);
    }

    // ------------------------------------------------------------ BOOT

    void drawBoot(Canvas c) {
        if (v.bgPart()) c.drawColor(0xFF000000);
        if (!v.fgPart()) return;
        float p = v.progAlways(v.tScreen, BOOT_MS);
        if (p < 1f) v.dirtyFull = true;
        float ms = p * BOOT_MS;

        // the mark: an aperture that opens
        float a = c01(ms / 420f);
        float s = 0.72f + 0.28f * MFilmOverlayView.easeOutBack(a);
        final float cx = 427f, cy = 178f, rad = 58f * s;
        hex.reset();
        for (int i = 0; i < 6; i++) {
            double ang = Math.toRadians(60 * i - 90 + (1f - a) * 60f);
            float x = cx + (float) (rad * Math.cos(ang));
            float y = cy + (float) (rad * Math.sin(ang));
            if (i == 0) hex.moveTo(x, y);
            else hex.lineTo(x, y);
        }
        hex.close();
        v.fill.setColor(MFilmOverlayView.withAlpha(MFilmOverlayView.C_AMBER, (int) (255f * a)));
        c.drawPath(hex, v.fill);
        float open = MFilmOverlayView.easeOut(c01((ms - 180f) / 520f));
        float hole = 22f * s * open;
        if (hole > 0.5f) {
            // six blade edges run from the hexagon's corners to the edge of the opening
            for (int i = 0; i < 6; i++) {
                double a0 = Math.toRadians(60 * i - 90);
                double a1 = Math.toRadians(60 * i - 90 + 78);
                v.line(c, cx + (float) (rad * Math.cos(a0)), cy + (float) (rad * Math.sin(a0)),
                        cx + (float) (hole * Math.cos(a1)), cy + (float) (hole * Math.sin(a1)), 0xFF8A5F14, 2f);
            }
            v.fill.setColor(0xFF000000);
            c.drawCircle(cx, cy, hole, v.fill);
        }

        // the word, a letter at a time
        final String word = "M·FILM";
        v.textCond(76f, MFilmOverlayView.C_TEXT);
        final float track = 8f;
        float tw = v.tp.measureText(word) + track * (word.length() - 1);
        float x = 427f - tw / 2f;
        for (int i = 0; i < word.length(); i++) {
            float e = MFilmOverlayView.easeOut(c01((ms - 320f - i * 70f) / 280f));
            one[0] = word.charAt(i);
            float cw = v.tp.measureText(one, 0, 1);
            if (e > 0f) {
                v.tp.setColor(MFilmOverlayView.withAlpha(i == 1 ? MFilmOverlayView.C_AMBER : MFilmOverlayView.C_TEXT,
                        (int) (255f * e)));
                c.drawText(one, 0, 1, x, 318f + (1f - e) * 16f, v.tp);
            }
            x += cw + track;
        }
        float lw = MFilmOverlayView.easeOut(c01((ms - 820f) / 380f)) * 132f;
        if (lw > 0f) v.rectFill(c, 427f - lw, 342f, 427f + lw, 344f, MFilmOverlayView.C_AMBER);
        float e2 = c01((ms - 960f) / 320f);
        if (e2 > 0f) {
            v.gAlpha = (int) (255f * e2);
            v.text(16f, MFilmOverlayView.C_TEXT2, true);
            v.tracked(c, "35 MM FILM SYSTEM", 427f, 376f, 5f, 1);
            v.gAlpha = 255;
        }
        float e3 = c01((ms - 1150f) / 320f);
        if (e3 > 0f) {
            v.gAlpha = (int) (255f * e3);
            v.text(14f, MFilmOverlayView.C_TEXT3, false);
            v.tracked(c, m.dBootLine, 427f, 404f, 2.5f, 1);
            v.gAlpha = 255;
        }
    }

    // ------------------------------------------------------------ REWIND

    /** Wind fraction (1 = at the current frame, 0 = back at the start) while a roll rewinds. */
    float rewindWind() {
        float p = v.progAlways(v.tRewind, REWIND_MS);
        float t = c01((p - 0.08f) / 0.80f);
        float ease = t * t * (3f - 2f * t);
        return 1f - ease;
    }

    /** The right half of ROLL while it rewinds: the film running back into its cartridge. */
    void drawRewind(Canvas c, RollLog r) {
        float p = v.progAlways(v.tRewind, REWIND_MS);
        v.dirtyFull = true;
        float wind = rewindWind();
        v.text(16f, MFilmOverlayView.C_AMBER, true);
        v.tracked(c, "REWINDING", 420f, 104f, 4f, 0);
        v.textCond(42f, MFilmOverlayView.C_TEXT);
        v.fit(c, m.dRollName, 420f, 148f, 406f, 0);
        v.text(20f, MFilmOverlayView.C_TEXT2, false);
        c.drawText(m.dRollLabel, 420f, 178f, v.tp);

        // the film still out of the cartridge: it shortens as the roll winds back. The cartridge is drawn at
        // the shelf's largest size, so it is a plain copy of that sprite.
        final float canX = 474f, floor = 376f, u = 86f;
        float x0 = canX + u * 0.60f;
        float x1 = x0 + (826f - x0) * (0.05f + 0.95f * wind);
        final float top = floor - u * 1.52f, bot = floor - u * 0.26f;
        c.save();
        c.clipRect(x0 - 2f, top - 2f, x1, bot + 2f);
        v.rectFill(c, x0 - 2f, top, 830f, bot, 0xFF33200F);
        float run = p * 1700f;                       // how far the film has run, in px
        float phase = run % 22f;
        for (float hx = x0 - phase; hx < x1 + 22f; hx += 22f) {
            v.rectFill(c, hx, top + 5f, hx + 11f, top + 13f, v.cBg);
            v.rectFill(c, hx, bot - 13f, hx + 11f, bot - 5f, v.cBg);
        }
        float fphase = run % 110f;
        for (float fx = x0 - fphase; fx < x1 + 110f; fx += 110f) {
            v.rectFill(c, fx, top + 19f, fx + 102f, bot - 19f, 0xFF553318);
        }
        c.restore();
        if (!v.drawCanisterSprite(c, canX, floor, u, m.dRollFilm, 0)) {
            v.drawCanister(c, canX, floor, u, m.dRollFilm, false, 0);
        }
        v.text(18f, MFilmOverlayView.C_TEXT3, false);
        c.drawText(p < 0.9f ? "Winding the film back into its cartridge" : "Rewound", 420f, 416f, v.tp);
    }

    // ------------------------------------------------------------ DARKROOM: the rolls

    void drawDark(Canvas c) {
        int n = m.darkRolls != null ? m.darkRolls.size() : 0;
        if (v.bgPart()) {
            c.drawColor(v.cBg);
            v.drawTopBar(c, "DARKROOM");
            v.text(32f, MFilmOverlayView.C_TEXT, true);
            c.drawText("Darkroom", 24f, 92f, v.tp);
            v.text(18f, MFilmOverlayView.C_TEXT3, false);
            v.fit(c, m.dDarkSub, 24f, 122f, 800f, 0);
            v.line(c, 0f, 434f, 854f, 434f, MFilmOverlayView.C_LINE, 1f);
            float x = 24f;
            x = hint(c, keyUpDown, "Roll", x);
            x = hint(c, keyCtr, "Develop", x);
            x = hint(c, keyPlay, "Prints", x);
            hint(c, keyTrash, "Back", x);
        }
        if (!v.fgPart()) return;
        if (n == 0) {
            v.text(24f, MFilmOverlayView.C_TEXT2, true);
            v.centered(c, m.darkRolls == null ? "Reading the rolls..." : "No finished rolls yet", 427f, 252f);
            if (m.darkRolls != null) {
                v.text(18f, MFilmOverlayView.C_TEXT3, false);
                v.centered(c, "Shoot a roll and rewind it, then develop it here.", 427f, 284f);
            }
            return;
        }
        int cur = Math.max(0, Math.min(m.darkCursor, n - 1));
        int top = Math.max(0, Math.min(m.darkTop, Math.max(0, n - DARK_ROWS)));
        for (int i = 0; i < DARK_ROWS && top + i < n; i++) {
            MFilmOverlayView.DarkRoll d = m.darkRolls.get(top + i);
            float y = 140f + i * 72f;
            boolean sel = top + i == cur;
            v.roundRect(c, 24f, y, 830f, y + 64f, 12f, sel ? MFilmOverlayView.C_PANEL_HI : MFilmOverlayView.C_PANEL);
            if (sel) v.rectFill(c, 24f, y + 10f, 28f, y + 54f, MFilmOverlayView.C_AMBER);
            if (!v.drawCanisterSprite(c, 62f, y + 61f, 28f, d.film, 0)) {
                v.drawCanister(c, 62f, y + 61f, 28f, d.film, false, 0);
            }
            v.text(15f, MFilmOverlayView.C_AMBER, true);
            v.tracked(c, d.label, 98f, y + 24f, 2.5f, 0);
            v.textCond(28f, MFilmOverlayView.C_TEXT);
            v.fit(c, d.name, 98f, y + 52f, 240f, 0);
            v.text(18f, MFilmOverlayView.C_TEXT2, false);
            v.fit(c, d.meta, 352f, y + 39f, 280f, 0);
            v.text(16f, d.statusKind == 0 ? MFilmOverlayView.C_AMBER
                    : (d.statusKind == 3 ? MFilmOverlayView.C_RED : MFilmOverlayView.C_TEXT2), true);
            v.tracked(c, d.status, 808f, y + 38f, 1.5f, 2);
        }
        // scroll marks
        if (top > 0) v.triangle(c, 842f, 150f, 10f, '▲', MFilmOverlayView.C_TEXT3);
        if (top + DARK_ROWS < n) v.triangle(c, 842f, 418f, 10f, '▼', MFilmOverlayView.C_TEXT3);
    }

    private float hint(Canvas c, char[] key, String label, float x) {
        x = v.drawKeycap(c, key, x, 463f) + 8f;
        v.text(18f, MFilmOverlayView.C_TEXT2, false);
        c.drawText(label, x, 463f, v.tp);
        return x + v.tp.measureText(label) + 22f;
    }

    /** Device-pixel area of the safelight's glow, for dithering once the static layer is painted. */
    static final float GLOW_L = 127f, GLOW_T = 0f, GLOW_R = 727f, GLOW_B = 434f;

    // ------------------------------------------------------------ DARKROOM: developing

    void drawDevelop(Canvas c) {
        if (v.bgPart()) {
            c.drawColor(C_SAFE_BG);
            c.drawRect(GLOW_L, GLOW_T, GLOW_R, GLOW_B, safelight);
            v.roundRect(c, 245f, 66f, 609f, 314f, 8f, C_SAFE_TRAY);
            v.strokeRound(c, 245f, 66f, 609f, 314f, 8f, C_SAFE_LINE, 1.5f);
            v.line(c, 0f, 434f, 854f, 434f, C_SAFE_LINE, 1f);
        }
        if (!v.fgPart()) return;
        v.text(15f, C_SAFE_RED, true);
        v.tracked(c, m.dDevTitle, 427f, 46f, 4f, 1);
        Bitmap b = m.devPreview;
        if (b != null && !b.isRecycled()) {
            float sx = v.getWidth() / 854f, sy = v.getHeight() / 480f;
            float w = b.getWidth() / sx, h = b.getHeight() / sy;
            float l = Math.round((427f - w / 2f) * sx) / sx;
            float t = Math.round((190f - h / 2f) * sy) / sy;
            dst.set(l, t, l + w, t + h);
            // already red under the safelight (and in the screen's levels): the app paints it that way
            pic.setFilterBitmap(false);
            pic.setColorFilter(null);
            pic.setAlpha(Math.max(0, Math.min(255, m.devAlpha)));
            c.drawBitmap(b, null, dst, pic);
        } else {
            v.text(18f, 0xFF7A2A20, false);
            v.centered(c, m.devDone ? "" : "The picture comes up here", 427f, 196f);
        }
        v.textCond(44f, MFilmOverlayView.C_TEXT);
        v.centered(c, m.dDevFrame, 427f, 366f);
        v.text(18f, m.devError ? C_SAFE_RED : MFilmOverlayView.C_TEXT2, m.devError);
        v.fit(c, m.dDevStage, 427f, 394f, 800f, 1);
        v.roundRect(c, 227f, 408f, 627f, 416f, 4f, 0xFF3A0C08);
        float f = c01(m.devPermille / 1000f);
        if (f > 0f) v.roundRect(c, 227f, 408f, 227f + 400f * f, 416f, 4f, C_SAFE_RED);
        float x = 24f;
        if (m.devDone) {
            x = hint(c, keyCtr, "See the prints", x);
            hint(c, keyTrash, "Back", x);
        } else {
            hint(c, keyTrash, m.devStopping ? "Stopping after this frame" : "Stop after this frame", x);
        }
    }

    // ------------------------------------------------------------ DARKROOM: the prints

    void drawPrints(Canvas c) {
        c.drawColor(0xFF000000);
        Bitmap b = m.printBmp;
        if (b != null && !b.isRecycled()) {
            float sx = v.getWidth() / 854f, sy = v.getHeight() / 480f;
            float w = b.getWidth() / sx, h = b.getHeight() / sy;
            float l = Math.round((427f - w / 2f) * sx) / sx;
            float t = Math.round((240f - h / 2f) * sy) / sy;
            dst.set(l, t, l + w, t + h);
            pic.setFilterBitmap(false);
            pic.setColorFilter(null);
            pic.setAlpha(255);
            c.drawBitmap(b, null, dst, pic);
            if (m.printBusy) {
                // the next view is on its way: the one before stays up meanwhile, under a small label
                v.rectFill(c, 327f, 16f, 527f, 48f, MFilmOverlayView.C_HUD_BAR);
                v.text(18f, MFilmOverlayView.C_AMBER, true);
                v.centered(c, "Loading...", 427f, 38f);
            }
        } else {
            v.text(22f, MFilmOverlayView.C_TEXT2, true);
            v.centered(c, m.dPrintMsg, 427f, 236f);
        }
        if (!m.printInfo) return;
        v.rectFill(c, 0f, 440f, 854f, 480f, MFilmOverlayView.C_HUD_BAR);
        v.text(18f, MFilmOverlayView.C_AMBER, true);
        c.drawText(m.dPrintLeft, 24f, 467f, v.tp);
        float x = 24f + v.tp.measureText(m.dPrintLeft) + 18f;
        v.text(18f, MFilmOverlayView.C_TEXT2, false);
        v.fit(c, m.dPrintMid, x, 467f, 420f, 0);
        float rx = 830f;
        v.text(18f, MFilmOverlayView.C_TEXT, true);
        float rw = v.tp.measureText(m.dPrintRight);
        c.drawText(m.dPrintRight, rx - rw, 467f, v.tp);
        v.triangle(c, rx - rw - 16f, 461f, 10f, '►', MFilmOverlayView.C_TEXT3);
        v.triangle(c, rx - rw - 30f, 461f, 10f, '◄', MFilmOverlayView.C_TEXT3);
    }
}
