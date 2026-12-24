package app.mfilm.sony.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import app.mfilm.sony.roll.Lang;
import app.mfilm.sony.roll.RollLog;

/**
 * The screens added in 0.1.0: the start-up mark, the rewind, and the darkroom (its list of rolls, the
 * developing screen under the safelight, and the print viewer). They draw with MFilmOverlayView's
 * primitives and follow its two-layer rule: static parts under bgPart(), moving parts after fgPart().
 */
final class ScenePainter {
    static final int BOOT_MS = 1700;
    static final int REWIND_MS = 2400;
    static final int LOAD_MS = 1700;
    /** How long the darkroom shows a roll winding back before it is closed (the work itself is instant). */
    static final int DARK_REWIND_MS = 1100;
    static final int DARK_ROWS = 4;
    static final float DARK_PITCH = 72f;
    /** Rolls on screen at once: DARK_ROWS, more on a display higher than 16:9. */
    int darkRows = DARK_ROWS;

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
    private final char[] keyCtr = "ENTER".toCharArray();
    private final char[] keyTrash = "TRASH".toCharArray();
    private final char[] keyPlay = "PLAY".toCharArray();
    private final char[] keyMovie = "MOVIE".toCharArray();
    private final char[] keyArrows = {'◄', '►'};
    private final char[] keyUpDown = {'▲', '▼'};
    private final char[][] rowKeys = new char[5][];
    private final String[] rowLabels = new String[5];
    private int rowN;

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
        float dy = v.down(0.5f);
        v.shift(c, dy);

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
        v.unshift(c, dy);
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
        float dy = v.down(0.5f);
        v.shift(c, dy);
        v.text(16f, MFilmOverlayView.C_AMBER, true);
        v.tracked(c, Lang.t("REWINDING"), 420f, 104f, 4f, 0, 406f);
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
        v.fit(c, Lang.t(p < 0.9f ? "Winding the film back into its cartridge" : "Rewound"), 420f, 416f, 406f, 0);
        v.unshift(c, dy);
    }

    // ------------------------------------------------------------ DARKROOM: the rolls

    void drawDark(Canvas c) {
        int n = m.darkRolls != null ? m.darkRolls.size() : 0;
        if (v.bgPart()) {
            c.drawColor(v.cBg);
            v.drawTopBar(c, "DARKROOM");
            v.text(32f, MFilmOverlayView.C_TEXT, true);
            v.fit(c, Lang.t("Darkroom"), 24f, 92f, 560f, 0);
            v.text(18f, MFilmOverlayView.C_TEXT3, false);
            v.fit(c, m.dDarkSub, 24f, 122f, 800f, 0);
            v.hintLine(c, MFilmOverlayView.C_LINE);
            hint(keyUpDown, "Roll");
            hint(keyCtr, "Develop");
            hint(keyPlay, "Prints");
            hint(keyMovie, "Develop again");
            hint(keyTrash, "Back");
            hintRow(c);
        }
        if (!v.fgPart()) return;
        if (n == 0) {
            v.text(24f, MFilmOverlayView.C_TEXT2, true);
            v.fit(c, Lang.t(m.darkRolls == null ? "Reading the rolls..." : "No finished rolls yet"), 427f, 252f + v.down(0.5f), 800f, 1);
            if (m.darkRolls != null) {
                v.text(18f, MFilmOverlayView.C_TEXT3, false);
                v.fit(c, Lang.t("Shoot a roll and rewind it, then develop it here."), 427f, 284f + v.down(0.5f), 800f, 1);
            }
            return;
        }
        int cur = Math.max(0, Math.min(m.darkCursor, n - 1));
        // the display may have changed since the list was last scrolled: the cursor's roll stays in view
        int top = Math.max(cur - darkRows + 1, Math.min(m.darkTop, cur));
        top = Math.max(0, Math.min(top, Math.max(0, n - darkRows)));
        for (int i = 0; i < darkRows && top + i < n; i++) {
            MFilmOverlayView.DarkRoll d = m.darkRolls.get(top + i);
            float y = 140f + i * DARK_PITCH;
            boolean sel = top + i == cur;
            v.roundRect(c, 24f, y, 830f, y + 64f, 12f, sel ? MFilmOverlayView.C_PANEL_HI : MFilmOverlayView.C_PANEL);
            if (sel) v.rectFill(c, 24f, y + 10f, 28f, y + 54f, MFilmOverlayView.C_AMBER);
            if (!v.drawCanisterSprite(c, 62f, y + 61f, 28f, d.film, 0)) {
                v.drawCanister(c, 62f, y + 61f, 28f, d.film, false, 0);
            }
            v.text(15f, MFilmOverlayView.C_AMBER, true);
            v.tracked(c, d.label, 98f, y + 24f, 2.5f, 0, 246f);
            v.textCond(28f, MFilmOverlayView.C_TEXT);
            v.fit(c, d.name, 98f, y + 52f, 240f, 0);
            v.text(18f, MFilmOverlayView.C_TEXT2, false);
            v.fit(c, d.meta, 352f, y + 39f, 280f, 0);
            v.text(16f, d.statusKind == 0 || d.statusKind == DarkroomController.IN_CAMERA ? MFilmOverlayView.C_AMBER
                    : (d.statusKind == 3 ? MFilmOverlayView.C_RED : MFilmOverlayView.C_TEXT2), true);
            v.tracked(c, d.status, 808f, y + 38f, 1.5f, 2, 166f);
        }
        // scroll marks
        if (top > 0) v.triangle(c, 842f, 150f, 10f, '▲', MFilmOverlayView.C_TEXT3);
        if (top + darkRows < n) v.triangle(c, 842f, 418f + (darkRows - DARK_ROWS) * DARK_PITCH, 10f, '▼', MFilmOverlayView.C_TEXT3);
        if (m.rewinding) drawDarkRewind(c);
    }

    /** Adds a key and what it does (in the current language) to the row of hints that hintRow then draws. */
    private void hint(char[] key, String label) {
        if (rowN >= rowKeys.length) return;
        rowKeys[rowN] = key;
        rowLabels[rowN++] = Lang.t(label);
    }

    private void hintRow(Canvas c) {
        v.drawHintRow(c, rowKeys, rowLabels, rowN);
        rowN = 0;
    }

    /** Device-pixel area of the safelight's glow, for dithering once the static layer is painted. */
    static final float GLOW_L = 127f, GLOW_T = 0f, GLOW_R = 727f, GLOW_B = 434f;

    // ------------------------------------------------------------ DARKROOM: developing

    void drawDevelop(Canvas c) {
        final float trayDy = v.down(0.35f), textDy = v.down(0.6f);
        if (v.bgPart()) {
            c.drawColor(C_SAFE_BG);
            v.shift(c, trayDy);
            c.drawRect(GLOW_L, GLOW_T - trayDy, GLOW_R, GLOW_B + v.ex - trayDy, safelight);
            v.roundRect(c, 245f, 66f, 609f, 314f, 8f, C_SAFE_TRAY);
            v.strokeRound(c, 245f, 66f, 609f, 314f, 8f, C_SAFE_LINE, 1.5f);
            v.unshift(c, trayDy);
            v.hintLine(c, C_SAFE_LINE);
        }
        if (!v.fgPart()) return;
        if (m.devRest != 0 && !m.devDone) {
            // the screen is resting to spare the battery: black, with only how far the roll has come
            c.drawColor(0xFF000000);
            v.shift(c, v.down(0.5f));
            v.text(18f, 0xFF551408, true);
            v.centered(c, m.dDevFrame, 427f, 236f);
            v.roundRect(c, 327f, 252f, 527f, 256f, 2f, 0xFF220804);
            float fr = c01(m.devPermille / 1000f);
            if (fr > 0f) v.roundRect(c, 327f, 252f, 327f + 200f * fr, 256f, 2f, 0xFF551408);
            v.text(15f, 0xFF3A0C06, false);
            v.fit(c, Lang.t("ENTER: screen off  \u00b7  any other key: screen on"), 427f, 292f, 800f, 1);
            v.unshift(c, v.down(0.5f));
            return;
        }
        v.shift(c, trayDy);
        v.text(15f, C_SAFE_RED, true);
        v.tracked(c, m.dDevTitle, 427f, 46f, 4f, 1);
        Bitmap b = m.devPreview;
        if (b != null && !b.isRecycled()) {
            float sx = v.getWidth() / MFilmOverlayView.W, sy = v.getHeight() / v.H;
            // the size it was made to have, also when the display has changed since
            float w = m.devPreviewW > 0f ? m.devPreviewW : b.getWidth() / sx;
            float h = m.devPreviewH > 0f ? m.devPreviewH : b.getHeight() / sy;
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
            v.fit(c, m.devDone ? "" : Lang.t("The picture comes up here"), 427f, 196f, 340f, 1);
        }
        // a word for the desktop darkroom, which does in seconds what the camera does in minutes
        v.text(13f, C_SAFE_RED, true);
        v.tracked(c, Lang.t("WANT IT FASTER?"), 628f, 92f, 2f, 0, 206f);
        v.text(16f, MFilmOverlayView.C_TEXT2, false);
        v.fitLines(c, Lang.t("Darkrooms on your computer\ndevelops a whole roll in\nseconds, from this card."),
                628f, 118f, 22f, 206f);
        v.text(17f, MFilmOverlayView.C_TEXT, true);
        c.drawText("mfilm.app/darkrooms", 628f, 196f, v.tp);
        v.unshift(c, trayDy);
        v.shift(c, textDy);

        v.textCond(44f, MFilmOverlayView.C_TEXT);
        v.fit(c, m.dDevFrame, 427f, 366f, 800f, 1);
        v.text(18f, m.devError ? C_SAFE_RED : MFilmOverlayView.C_TEXT2, m.devError);
        v.fit(c, m.dDevStage, 427f, 394f, 800f, 1);
        v.roundRect(c, 227f, 408f, 627f, 416f, 4f, 0xFF3A0C08);
        float f = c01(m.devPermille / 1000f);
        if (f > 0f) v.roundRect(c, 227f, 408f, 227f + 400f * f, 416f, 4f, C_SAFE_RED);
        v.unshift(c, textDy);
        if (m.devDone) {
            hint(keyCtr, "See the prints");
            hint(keyTrash, "Back");
        } else {
            hint(keyTrash, m.devStopping ? "Stopping after this frame" : "Stop after this frame");
            hint(keyCtr, "Dim the screen (saves battery)");
        }
        hintRow(c);
    }

    // ------------------------------------------------------------ LOADING A ROLL

    /**
     * The roll going in, in place of the shelf: the cartridge drops into its chamber, the leader is drawn
     * across the film gate onto the take-up spool, and the counter comes round from S to 1.
     */
    // colours on levels a 12-bit screen shows as they are, so the spool's few flat tones stay apart on the camera
    private static final int C_FILM = 0xFF33200F;
    private static final int C_FILM_DARK = 0xFF22110A;
    private static final int C_FILM_LIGHT = 0xFF55330F;
    private static final int C_CHAMBER = 0xFF222222;
    private static final float SPOOL_X = 644f;
    private static final float SPOOL_R = 34f;

    /**
     * The take-up spool of a motor-wind camera, standing in its chamber: a ribbed drive collar on top, the
     * black barrel between two flanges where the film winds on, and the little guide roller that presses the
     * film to it. ang (radians) is how far it has turned: the grooves in the barrel and the teeth of the cap
     * cross from left to right. wind > 0 lays the film round the barrel; run (px) moves its perforations.
     */
    private void drawSpool(Canvas c, float top, float bot, float ang, boolean turning, float wind, float run) {
        final float cx = SPOOL_X;
        float r = SPOOL_R + 3f * wind;                       // the roll grows a little as film winds on
        // drive collar: stacked ribs, as on the real part
        v.rectFill(c, cx - 24f, 224f, cx + 24f, top - 8f, 0xFF111111);
        for (float y = 226f; y < top - 12f; y += 7f) {
            v.rectFill(c, cx - 27f, y, cx + 27f, y + 3f, 0xFF333333);
            v.rectFill(c, cx - 16f, y, cx - 6f, y + 3f, 0xFF777777);
        }
        v.roundRect(c, cx - 31f, 210f, cx + 31f, 224f, 3f, 0xFF333333);          // its toothed cap
        for (int k = 0; k < 12; k++) {
            double a = ang + k * (Math.PI / 6.0);
            float cs = (float) Math.cos(a);
            if (cs <= 0.15f) continue;
            float x = cx + 30f * (float) Math.sin(a);
            v.rectFill(c, x - 1.4f * cs, 211f, x + 1.4f * cs, 223f, 0xFF777777);
        }
        // barrel: black, with the light running down it
        v.rectFill(c, cx - SPOOL_R, top - 2f, cx + SPOOL_R, bot + 2f, 0xFF111111);
        v.rectFill(c, cx - SPOOL_R, top - 2f, cx - SPOOL_R + 6f, bot + 2f, 0xFF000000);
        v.rectFill(c, cx + SPOOL_R - 9f, top - 2f, cx + SPOOL_R, bot + 2f, 0xFF000000);
        v.rectFill(c, cx - 21f, top - 2f, cx - 9f, bot + 2f, 0xFF333333);
        v.rectFill(c, cx - 18f, top - 2f, cx - 14f, bot + 2f, 0xFF666666);
        for (int k = 0; k < 3; k++) {                                              // three grooves round it
            double a = ang + k * (2.0 * Math.PI / 3.0);
            float cs = (float) Math.cos(a);
            if (cs <= 0.1f) continue;
            float x = cx + (SPOOL_R - 1f) * (float) Math.sin(a);
            v.rectFill(c, x - 3f * cs, top + 6f, x + 3f * cs, bot - 6f, 0xFF000000);
            v.rectFill(c, x + 3f * cs, top + 6f, x + 3f * cs + 1.5f, bot - 6f, 0xFF444444);
        }
        if (wind > 0f) {
            // the film comes on from the left and is carried round the front
            float cover = c01(wind / 0.35f);
            float fl = cx - r, fr = cx - r + 2f * r * cover;
            c.save();
            c.clipRect(fl, top - 1f, fr, bot + 1f);
            v.rectFill(c, fl, top, cx + r, bot, C_FILM);
            v.rectFill(c, fl, top, fl + 6f, bot, C_FILM_DARK);
            v.rectFill(c, cx + r - 9f, top, cx + r, bot, C_FILM_DARK);
            v.rectFill(c, cx - 20f, top, cx - 12f, bot, C_FILM_LIGHT);
            // perforations, closer together toward the edges as they go round
            double step = 22.0 / r, a0 = (run / r) % step;
            for (double a = a0 - Math.PI / 2.0; a < Math.PI / 2.0; a += step) {
                float cs = (float) Math.cos(a);
                if (cs <= 0.12f) continue;
                float x = cx + r * (float) Math.sin(a);
                float hw = 5.5f * cs;
                v.rectFill(c, x - hw, top + 5f, x + hw, top + 13f, 0xFF000000);
                v.rectFill(c, x - hw, bot - 13f, x + hw, bot - 5f, 0xFF000000);
            }
            c.restore();
        }
        // flanges, and the foot the spool turns on
        v.roundRect(c, cx - SPOOL_R - 9f, top - 10f, cx + SPOOL_R + 9f, top - 1f, 3f, 0xFF333333);
        v.rectFill(c, cx - SPOOL_R - 7f, top - 10f, cx + SPOOL_R + 7f, top - 8f, 0xFF666666);
        v.roundRect(c, cx - SPOOL_R - 9f, bot + 1f, cx + SPOOL_R + 9f, bot + 10f, 3f, 0xFF333333);
        v.rectFill(c, cx - SPOOL_R - 7f, bot + 1f, cx + SPOOL_R + 7f, bot + 3f, 0xFF666666);
        v.rectFill(c, cx - 20f, bot + 10f, cx + 20f, 394f, 0xFF111111);
        // the guide roller on its bracket, at the foot of the barrel on the side the film comes from
        float ry = turning ? (((int) (run / 9f)) % 2) * 1f : 0f;                   // it trembles as film runs under
        v.rectFill(c, cx - SPOOL_R - 22f, bot - 36f, cx - SPOOL_R - 16f, bot + 8f, 0xFF444444);
        v.roundRect(c, cx - SPOOL_R - 17f, bot - 32f + ry, cx - SPOOL_R - 2f, bot - 4f + ry, 4f, 0xFFCCCCCC);
        v.rectFill(c, cx - SPOOL_R - 17f, bot - 19f + ry, cx - SPOOL_R - 2f, bot - 17f + ry, 0xFF777777);
    }

    /**
     * Over the darkroom's list for DARK_REWIND_MS: the roll in the camera winding back into its cartridge,
     * so the rewind is seen to happen before the roll turns up ready to develop.
     */
    void drawDarkRewind(Canvas c) {
        float p = v.progAlways(v.tRewind, DARK_REWIND_MS);
        v.dirtyFull = true;
        float t = c01((p - 0.06f) / 0.84f);
        float wind = 1f - t * t * (3f - 2f * t);
        float dy = v.down(0.5f);
        v.shift(c, dy);
        v.roundRect(c, 150f, 136f, 704f, 396f, 16f, MFilmOverlayView.C_PANEL);
        v.strokeRound(c, 150f, 136f, 704f, 396f, 16f, MFilmOverlayView.C_LINE_STRONG, 1.5f);
        v.text(16f, MFilmOverlayView.C_AMBER, true);
        v.tracked(c, Lang.t("REWINDING"), 427f, 172f, 4f, 1, 500f);
        v.textCond(30f, MFilmOverlayView.C_TEXT);
        v.fit(c, m.dRollLabel + " \u00b7 " + m.dRollName, 427f, 208f, 500f, 1);

        final float canX = 236f, floor = 352f, u = 70f;
        float x0 = canX + u * 0.60f;
        float x1 = x0 + (676f - x0) * (0.04f + 0.96f * wind);
        final float top = floor - u * 1.52f, bot = floor - u * 0.26f;
        c.save();
        c.clipRect(x0 - 2f, top - 2f, x1, bot + 2f);
        v.rectFill(c, x0 - 2f, top, 680f, bot, C_FILM);
        float run = p * 1500f;
        float phase = run % 20f;
        for (float hx = x0 - phase; hx < x1 + 20f; hx += 20f) {
            v.rectFill(c, hx, top + 4f, hx + 10f, top + 11f, MFilmOverlayView.C_PANEL);
            v.rectFill(c, hx, bot - 11f, hx + 10f, bot - 4f, MFilmOverlayView.C_PANEL);
        }
        float fphase = run % 96f;
        for (float fx = x0 - fphase; fx < x1 + 96f; fx += 96f) {
            v.rectFill(c, fx, top + 16f, fx + 89f, bot - 16f, 0xFF553318);
        }
        c.restore();
        if (!v.drawCanisterSprite(c, canX, floor, u, m.dRollFilm, 0)) {
            v.drawCanister(c, canX, floor, u, m.dRollFilm, false, 0);
        }
        v.text(18f, MFilmOverlayView.C_TEXT3, false);
        v.fit(c, Lang.t(p < 0.92f ? "Winding the film back into its cartridge" : "Rewound"), 427f, 380f, 520f, 1);
        v.unshift(c, dy);
    }

    void drawLoad(Canvas c) {
        float p = v.progAlways(v.tLoad, LOAD_MS);
        v.dirtyFull = true;
        float ms = p * LOAD_MS;
        v.rectFill(c, 0f, 47f, 854f, v.H, v.cBg);
        float dy = v.down(0.5f);
        v.shift(c, dy);
        v.text(16f, MFilmOverlayView.C_AMBER, true);
        v.tracked(c, Lang.t("LOADING"), 427f, 92f, 4f, 1, 700f);
        v.textCond(42f, MFilmOverlayView.C_TEXT);
        v.fit(c, m.dLoadName, 427f, 136f, 760f, 1);
        v.text(18f, MFilmOverlayView.C_TEXT2, false);
        v.fit(c, m.dLoadSub, 427f, 164f, 760f, 1);

        // the camera's back, open: cartridge on the left, film gate in the middle, and on the right the take-up
        // spool standing in its chamber, seen from the side as the cartridge is
        final float floor = 392f, u = 86f, canX = 214f;
        final float top = floor - u * 1.52f, bot = floor - u * 0.26f;
        v.roundRect(c, 132f, 190f, 722f, 410f, 16f, MFilmOverlayView.C_PANEL);
        v.strokeRound(c, 132f, 190f, 722f, 410f, 16f, MFilmOverlayView.C_LINE, 1.5f);
        v.roundRect(c, 322f, top + 12f, 532f, bot - 12f, 3f, 0xFF050505);            // the film gate
        v.strokeRound(c, 322f, top + 12f, 532f, bot - 12f, 3f, MFilmOverlayView.C_LINE_STRONG, 1f);
        v.roundRect(c, SPOOL_X - 68f, 198f, SPOOL_X + 64f, 402f, 8f, C_CHAMBER);     // the take-up chamber
        v.strokeRound(c, SPOOL_X - 68f, 198f, SPOOL_X + 64f, 402f, 8f, MFilmOverlayView.C_LINE_STRONG, 1f);
        v.rectFill(c, SPOOL_X - 68f, 206f, SPOOL_X - 62f, 394f, 0xFF111111);         // its near wall, in shadow

        // 1. the cartridge drops in
        float drop = MFilmOverlayView.easeOut(c01(ms / 380f));
        // 2. the leader runs across; 3. the spool takes it up and winds on to the first frame
        float pull = c01((ms - 380f) / 620f);
        float pe = pull * pull * (3f - 2f * pull);
        float wind = c01((ms - 1000f) / 600f);
        float we = wind * wind * (3f - 2f * wind);
        float run = (pe + we) * 330f;               // how far the film has run, in px
        float x0 = canX + u * 0.60f;
        float x1 = x0 + (SPOOL_X - SPOOL_R + 2f - x0) * pe;
        if (pe > 0f) {
            c.save();
            c.clipRect(x0 - 2f, top - 2f, x1, bot + 2f);
            v.rectFill(c, x0 - 2f, top, 730f, bot, C_FILM);
            float phase = run % 22f;
            for (float hx = x0 + phase - 22f; hx < x1 + 22f; hx += 22f) {
                v.rectFill(c, hx, top + 5f, hx + 11f, top + 13f, v.cBg);
                v.rectFill(c, hx, bot - 13f, hx + 11f, bot - 5f, v.cBg);
            }
            c.restore();
        }
        // the motor turns the spool from the moment the leader sets off, at the film's own speed
        drawSpool(c, top, bot, run / SPOOL_R, pull > 0f && ms < 1600f, wind, run);
        float cy = floor - (1f - drop) * 150f;
        v.gAlpha = (int) (255f * Math.min(1f, drop * 1.6f));
        if (!v.drawCanisterSprite(c, canX, cy, u, m.loadFilm, 0)) v.drawCanister(c, canX, cy, u, m.loadFilm, false, 0);
        v.gAlpha = 255;

        // the frame counter: S, then 1
        boolean ready = ms >= 1450f;
        v.roundRect(c, 750f, 262f, 822f, 338f, 10f, MFilmOverlayView.C_PANEL);
        v.strokeRound(c, 750f, 262f, 822f, 338f, 10f, ready ? MFilmOverlayView.C_AMBER : MFilmOverlayView.C_LINE, 1.5f);
        v.textCond(48f, ready ? MFilmOverlayView.C_TEXT : MFilmOverlayView.C_RED);
        v.centered(c, ready ? "1" : "S", 786f, 318f);
        v.text(13f, MFilmOverlayView.C_TEXT3, true);
        v.tracked(c, Lang.t("FRAME"), 786f, 358f, 2.5f, 1, 110f);
        v.text(18f, MFilmOverlayView.C_TEXT3, false);
        v.fit(c, Lang.t(ms < 380f ? "Cartridge in" : (ms < 1000f ? "Drawing the leader across"
                : (ready ? "Ready for frame 1" : "Winding on to the first frame"))), 427f, 446f, 800f, 1);
        v.unshift(c, dy);
    }

    // ------------------------------------------------------------ ABOUT: the donation code and where to follow

    /**
     * Modules are 8 logical px: 6 x 8 on the 640 x 480 framebuffer of a 16:9 LCD, 6 x 6 on a 4:3 one; both show
     * them square. Their height is brought to whole rows on any other.
     */
    private static final float QR_MODULE = 8f;

    void drawSupport(Canvas c) {
        if (!v.bgPart()) return;
        c.drawColor(v.cBg);
        v.drawTopBar(c, "ABOUT");
        String[] rows = DonateCode.ROWS;
        int n = rows.length;
        float size = n * QR_MODULE;
        float quiet = 4f * QR_MODULE;
        float mh = v.snap(QR_MODULE);
        float l = 40f, t = v.snap((v.H - (n + 8) * mh) / 2f);
        // plain rectangles on whole framebuffer pixels: a phone has to read every module
        Paint flat = v.fill;
        boolean aa = flat.isAntiAlias();
        flat.setAntiAlias(false);
        flat.setColor(0xFFFFFFFF);
        c.drawRect(l, t, l + size + 2f * quiet, t + (n + 8) * mh, flat);
        flat.setColor(0xFF000000);
        for (int y = 0; y < n; y++) {
            String row = rows[y];
            int x = 0;
            while (x < n) {
                if (row.charAt(x) != '1') {
                    x++;
                    continue;
                }
                int e = x;
                while (e < n && row.charAt(e) == '1') e++;
                c.drawRect(l + quiet + x * QR_MODULE, t + (y + 4) * mh,
                        l + quiet + e * QR_MODULE, t + (y + 5) * mh, flat);
                x = e;
            }
        }
        flat.setAntiAlias(aa);

        float tx = l + size + 2f * quiet + 36f;
        float maxW = 830f - tx;
        float dy = v.down(0.5f);
        v.shift(c, dy);
        v.text(15f, MFilmOverlayView.C_AMBER, true);
        v.tracked(c, Lang.t("SUPPORT M-FILM"), tx, 94f, 2.5f, 0, maxW);
        v.textCond(36f, MFilmOverlayView.C_TEXT);
        v.fit(c, Lang.t(DonateCode.LABEL), tx, 134f, maxW, 0);
        v.text(18f, MFilmOverlayView.C_TEXT2, false);
        v.fitLines(c, Lang.t("M-Film is free and open source. If it gave\nyou pictures you like, scan the code with\n"
                + "your phone. Every coffee keeps it going."), tx, 168f, 24f, maxW);
        v.text(15f, MFilmOverlayView.C_TEXT3, false);
        String url = DonateCode.URL.startsWith("https://") ? DonateCode.URL.substring(8) : DonateCode.URL;
        v.fit(c, url, tx, 244f, maxW, 0);

        // where the project lives
        v.line(c, tx, 264f, 830f, 264f, MFilmOverlayView.C_LINE, 1f);
        v.text(15f, MFilmOverlayView.C_AMBER, true);
        v.tracked(c, Lang.t("FOLLOW M-FILM"), tx, 292f, 2.5f, 0, maxW - 110f);
        v.text(19f, MFilmOverlayView.C_TEXT, true);
        v.fit(c, "mfilm.app", 830f, 292f, 200f, 2);
        float y = 322f;
        for (int i = 0; i < DonateCode.FOLLOW.length && i < 3; i++) {
            v.text(19f, MFilmOverlayView.C_TEXT2, false);
            c.drawText(DonateCode.FOLLOW[i][0], tx, y, v.tp);
            v.text(19f, MFilmOverlayView.C_TEXT, true);
            v.fit(c, DonateCode.FOLLOW[i][1], tx + 118f, y, maxW - 118f, 0);
            y += 27f;
        }
        v.text(18f, MFilmOverlayView.C_AMBER, true);
        v.fit(c, Lang.t("Thank you!"), tx, 416f, maxW - 210f, 0);
        v.text(15f, MFilmOverlayView.C_TEXT3, false);
        v.fit(c, "M-Film " + m.versionText, 830f, 416f, 200f, 2);
        v.unshift(c, dy);
        v.hintLine(c, MFilmOverlayView.C_LINE);
        hint(keyTrash, "Back");
        hintRow(c);
    }

    // ------------------------------------------------------------ DARKROOM: the prints

    void drawPrints(Canvas c) {
        c.drawColor(0xFF000000);
        Bitmap b = m.printBmp;
        if (b != null && !b.isRecycled()) {
            float sx = v.getWidth() / MFilmOverlayView.W, sy = v.getHeight() / v.H;
            float w = b.getWidth() / sx, h = b.getHeight() / sy;
            float l = Math.round((427f - w / 2f) * sx) / sx;
            float t = Math.round((v.H / 2f - h / 2f) * sy) / sy;
            dst.set(l, t, l + w, t + h);
            pic.setFilterBitmap(false);
            pic.setColorFilter(null);
            pic.setAlpha(255);
            c.drawBitmap(b, null, dst, pic);
            if (m.printBusy) {
                // the next view is on its way: the one before stays up meanwhile, under a small label
                v.rectFill(c, 327f, 16f, 527f, 48f, MFilmOverlayView.C_HUD_BAR);
                v.text(18f, MFilmOverlayView.C_AMBER, true);
                v.fit(c, Lang.t("Loading..."), 427f, 38f, 190f, 1);
            }
        } else {
            v.text(22f, MFilmOverlayView.C_TEXT2, true);
            v.fit(c, m.dPrintMsg, 427f, v.H / 2f - 4f, 800f, 1);
        }
        if (!m.printInfo) return;
        float dy = v.snap(v.ex);
        v.shift(c, dy);
        v.rectFill(c, 0f, 440f, 854f, 481f, MFilmOverlayView.C_HUD_BAR);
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
        v.unshift(c, dy);
    }
}
