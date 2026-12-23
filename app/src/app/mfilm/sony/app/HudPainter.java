package app.mfilm.sony.app;

import android.graphics.Canvas;
import android.graphics.RectF;

import app.mfilm.sony.roll.ExposureModel;
import app.mfilm.sony.roll.RollLog;

/**
 * The viewfinder styles beyond Classic and Minimal (which MFilmOverlayView has drawn since 0.3.1), after
 * M-Film on Magic Lantern: Rangefinder (bright-line frame, readouts as small islands), Clean (only the
 * frame counter) and Off (nothing until something needs saying). Also the focusing screens, which are
 * decoration: the camera's own autofocus does the focusing.
 */
final class HudPainter {
    private static final int C_FRAME = 0xE6F2EFE8;
    private static final int C_SHADOW = 0x99000000;

    private final MFilmOverlayView v;
    private final MFilmOverlayView.UiModel m;
    private final RectF oval = new RectF();

    HudPainter(MFilmOverlayView view, MFilmOverlayView.UiModel model) {
        v = view;
        m = model;
    }

    /** Saving beats a passing banner, which beats a standing alert (as the Classic bar does). */
    void alerts(Canvas c) {
        if (m.saving) {
            v.banner(c, m.dAlertLong, MFilmOverlayView.BANNER_WARN);
        } else if (m.bannerText != null) {
            v.popBanner(c, m.bannerText, m.bannerKind);
        } else if (m.dAlertLong != null) {
            v.banner(c, m.dAlertLong, m.dAlertRed ? MFilmOverlayView.BANNER_WARN : MFilmOverlayView.BANNER_AMBER);
        }
    }

    /** The exposure readout that slides up for two seconds after an exposure key (Minimal's pill). */
    void exposurePill(Canvas c) {
        float dy = v.snap(v.ex);
        v.shift(c, dy);
        pill(c);
        v.unshift(c, dy);
    }

    private void pill(Canvas c) {
        float e;
        if (m.expPill) {
            float pin = v.prog(v.tPillIn, 200);
            if (pin < 1f) v.animArea(10f, 420f, 530f, 480f);
            e = MFilmOverlayView.easeOut(pin);
        } else {
            float out = v.prog(v.tPillOut, 180);
            if (v.tPillOut != 0L && out < 1f) v.animArea(10f, 420f, 530f, 480f);
            e = v.tPillOut != 0L && out < 1f ? 1f - out : 0f;
        }
        if (e <= 0f) return;
        c.save();
        if (e < 1f) c.translate(0f, (1f - e) * 36f);
        v.gAlpha = (int) (255f * e);
        v.roundRect(c, 14f, 428f, 524f, 472f, 6f, MFilmOverlayView.C_HUD_BAR);
        v.drawBadge(c, v.badgePop(), 17f, 16f, 5f, 20f, 7f, 1.5f);
        v.drawSlots(c, 64f, 520f, 450f, 457f, 34f, 20f, 18f);
        v.gAlpha = 255;
        c.restore();
    }

    private void counter(Canvas c, float right, boolean battery) {
        v.text(18f, MFilmOverlayView.C_TEXT2, false);
        float tw = v.tp.measureText(m.dTotal);
        v.textCond(32f, MFilmOverlayView.C_RED);
        float cw = v.tp.measureText(m.dCount);
        float left = right - tw - cw - 30f - (battery ? 34f : 0f);
        float dy = v.snap(v.ex);
        v.shift(c, dy);
        v.roundRect(c, left, 428f, right, 472f, 6f, MFilmOverlayView.C_HUD_BAR);
        float x = left + 14f;
        float pc = v.prog(v.tCount, 300);
        if (pc < 1f) v.animArea(left - 4f, 424f, right + 4f, 476f);
        v.textCond(32f, MFilmOverlayView.C_RED);
        v.drawRollingCount(c, x, 461f, MFilmOverlayView.easeOut(pc), 430f, 470f);
        v.text(18f, MFilmOverlayView.C_TEXT2, false);
        c.drawText(m.dTotal, x + cw + 3f, 459f, v.tp);
        if (battery) v.drawBattery(c, right - 38f, 444f, MFilmOverlayView.C_TEXT2);
        v.unshift(c, dy);
    }

    void rangefinder(Canvas c, RollLog r, boolean battery) {
        // bright-line frame: four corners and a tick in the middle of each side
        // (on a higher display it grows a little and stays over the middle of the picture)
        final float mid = 219f + v.ex / 2f, half = 185f + v.ex * 0.15f;
        final float l = 112f, t = mid - half, rt = 742f, b = mid + half, leg = 74f;
        for (int pass = 0; pass < 2; pass++) {
            float o = pass == 0 ? 1.5f : 0f;
            int col = pass == 0 ? C_SHADOW : C_FRAME;
            float w = 3f;
            v.line(c, l + o, t + o, l + leg + o, t + o, col, w);
            v.line(c, l + o, t + o, l + o, t + leg + o, col, w);
            v.line(c, rt + o, t + o, rt - leg + o, t + o, col, w);
            v.line(c, rt + o, t + o, rt + o, t + leg + o, col, w);
            v.line(c, l + o, b + o, l + leg + o, b + o, col, w);
            v.line(c, l + o, b + o, l + o, b - leg + o, col, w);
            v.line(c, rt + o, b + o, rt - leg + o, b + o, col, w);
            v.line(c, rt + o, b + o, rt + o, b - leg + o, col, w);
            v.line(c, 427f - 18f + o, t + o, 427f + 18f + o, t + o, col, w);
            v.line(c, 427f - 18f + o, b + o, 427f + 18f + o, b + o, col, w);
            v.line(c, l + o, mid - 14f + o, l + o, mid + 14f + o, col, w);
            v.line(c, rt + o, mid - 14f + o, rt + o, mid + 14f + o, col, w);
        }
        alerts(c);
        // islands along the bottom: mode, exposure, counter
        float dy = v.snap(v.ex);
        v.shift(c, dy);
        v.roundRect(c, 14f, 428f, 64f, 472f, 6f, MFilmOverlayView.C_HUD_BAR);
        v.drawBadge(c, v.badgePop(), 17f, 16f, 5f, 20f, 7f, m.badgeFlash ? 2.5f : 1.5f);
        v.roundRect(c, 207f, 428f, 647f, 472f, 6f, MFilmOverlayView.C_HUD_BAR);
        v.drawSlots(c, 213f, 641f, 450f, 457f, 34f, 20f, 18f);
        v.unshift(c, dy);
        counter(c, 840f, battery);
    }

    void clean(Canvas c, boolean battery) {
        alerts(c);
        counter(c, 840f, battery);
        if (m.dAlertLong == null) exposurePill(c);
    }

    void off(Canvas c) {
        alerts(c);
        if (m.dAlertLong == null) exposurePill(c);
    }

    /** kind: 1 split image (the rangefinder's patch in that style), 2 grid, 3 crosshair. */
    void focusScreen(Canvas c, int kind, boolean rangefinderStyle) {
        final int col = 0x99F2EFE8;
        if (kind == 2) {
            // thirds of the picture, wherever it lies on this display
            float x3 = (m.lvR - m.lvL) / 3f, y3 = (m.lvB - m.lvT) / 3f;
            for (int i = 1; i <= 2; i++) {
                v.line(c, m.lvL + i * x3, m.lvT, m.lvL + i * x3, m.lvB, 0x66F2EFE8, 1f);
                v.line(c, m.lvL, m.lvT + i * y3, m.lvR, m.lvT + i * y3, 0x66F2EFE8, 1f);
            }
            return;
        }
        float dy = v.down(0.5f);
        v.shift(c, dy);
        if (kind == 1) {
            if (rangefinderStyle) {
                v.roundRect(c, 392f, 196f, 462f, 242f, 3f, 0x30ECA834);
                v.strokeRound(c, 392f, 196f, 462f, 242f, 3f, 0x99ECA834, 1.5f);
            } else {
                v.stroke.setColor(v.a(col));
                v.stroke.setStrokeWidth(1.5f);
                c.drawCircle(427f, 219f, 44f, v.stroke);
                c.drawCircle(427f, 219f, 66f, v.stroke);
                v.line(c, 383f, 219f, 471f, 219f, col, 1.5f);
            }
        } else if (kind == 3) {
            v.line(c, 397f, 219f, 417f, 219f, col, 1.5f);
            v.line(c, 437f, 219f, 457f, 219f, col, 1.5f);
            v.line(c, 427f, 189f, 427f, 209f, col, 1.5f);
            v.line(c, 427f, 229f, 427f, 249f, col, 1.5f);
        }
        v.unshift(c, dy);
    }

    /** The small picture of a style for Settings (x 552..814, y 164..320 is the scene). */
    void preview(Canvas c, int hud, int focus, boolean battery) {
        final float l = 552f, r = 814f, b = 320f;
        if (battery && hud == Settings.HUD_CLASSIC) {
            v.text(8f, MFilmOverlayView.C_TEXT2, false);
            c.drawText("82%", 792f, 313f, v.tp);
        } else if (battery && hud != Settings.HUD_OFF) {
            v.strokeRound(c, 794f, 288f, 807f, 295f, 1f, MFilmOverlayView.C_TEXT2, 1f);
            v.rectFill(c, 796f, 290f, 803f, 293f, MFilmOverlayView.C_TEXT2);
        }
        if (hud == Settings.HUD_CLASSIC) {
            v.rectFill(c, l, 298f, r, b, MFilmOverlayView.C_HUD_BAR);
            v.rectFill(c, l, 298f, l + 262f * 0.33f, 299.5f, MFilmOverlayView.C_AMBER);
            v.strokeRound(c, 557f, 302f, 571f, 316f, 2f, MFilmOverlayView.C_LINE_STRONG, 1f);
            v.text(9f, MFilmOverlayView.C_TEXT, true);
            c.drawText("M", 561f, 313f, v.tp);
            c.drawText("1/250  f/2.8  ISO 400", 580f, 313f, v.tp);
            v.text(13f, MFilmOverlayView.C_RED, true);
            c.drawText("12", 724f, 314f, v.tp);
            v.text(9f, MFilmOverlayView.C_TEXT2, false);
            c.drawText("/36", 741f, 314f, v.tp);
        } else if (hud == Settings.HUD_RANGEFINDER) {
            float fl = 590f, ft = 176f, fr = 776f, fb = 290f, leg = 22f;
            int col = C_FRAME;
            v.line(c, fl, ft, fl + leg, ft, col, 1.5f);
            v.line(c, fl, ft, fl, ft + leg, col, 1.5f);
            v.line(c, fr, ft, fr - leg, ft, col, 1.5f);
            v.line(c, fr, ft, fr, ft + leg, col, 1.5f);
            v.line(c, fl, fb, fl + leg, fb, col, 1.5f);
            v.line(c, fl, fb, fl, fb - leg, col, 1.5f);
            v.line(c, fr, fb, fr - leg, fb, col, 1.5f);
            v.line(c, fr, fb, fr, fb - leg, col, 1.5f);
            v.roundRect(c, 628f, 300f, 738f, 316f, 3f, MFilmOverlayView.C_HUD_BAR);
            v.text(9f, MFilmOverlayView.C_TEXT, true);
            v.centered(c, "1/250  f/2.8  400", 683f, 312f);
            v.roundRect(c, 772f, 300f, 810f, 316f, 3f, MFilmOverlayView.C_HUD_BAR);
            v.text(11f, MFilmOverlayView.C_RED, true);
            c.drawText("12", 778f, 312f, v.tp);
        } else if (hud == Settings.HUD_MINIMAL) {
            v.roundRect(c, 714f, 300f, 810f, 317f, 3f, MFilmOverlayView.C_HUD_BAR);
            v.text(9f, MFilmOverlayView.C_TEXT2, true);
            c.drawText("M  Portra", 720f, 312f, v.tp);
            v.text(12f, MFilmOverlayView.C_RED, true);
            c.drawText("12", 772f, 313f, v.tp);
            v.text(9f, MFilmOverlayView.C_TEXT2, false);
            c.drawText("/36", 788f, 313f, v.tp);
        } else if (hud == Settings.HUD_CLEAN) {
            v.roundRect(c, 766f, 300f, 810f, 317f, 3f, MFilmOverlayView.C_HUD_BAR);
            v.text(12f, MFilmOverlayView.C_RED, true);
            c.drawText("12", 772f, 313f, v.tp);
            v.text(9f, MFilmOverlayView.C_TEXT2, false);
            c.drawText("/36", 788f, 313f, v.tp);
        }
        if (focus == 1) {
            if (hud == Settings.HUD_RANGEFINDER) {
                v.roundRect(c, 669f, 224f, 697f, 242f, 2f, 0x40ECA834);
            } else {
                v.stroke.setColor(0x99F2EFE8);
                v.stroke.setStrokeWidth(1f);
                c.drawCircle(683f, 236f, 16f, v.stroke);
                c.drawCircle(683f, 236f, 24f, v.stroke);
                v.line(c, 667f, 236f, 699f, 236f, 0x99F2EFE8, 1f);
            }
        } else if (focus == 2) {
            v.line(c, 639f, 164f, 639f, 320f, 0x66F2EFE8, 1f);
            v.line(c, 727f, 164f, 727f, 320f, 0x66F2EFE8, 1f);
            v.line(c, l, 216f, r, 216f, 0x66F2EFE8, 1f);
            v.line(c, l, 268f, r, 268f, 0x66F2EFE8, 1f);
        } else if (focus == 3) {
            v.line(c, 673f, 236f, 693f, 236f, 0x99F2EFE8, 1f);
            v.line(c, 683f, 226f, 683f, 246f, 0x99F2EFE8, 1f);
        }
    }
}
