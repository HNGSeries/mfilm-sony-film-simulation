package app.mfilm.sony.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import app.mfilm.sony.roll.FilmCatalog;
import app.mfilm.sony.roll.RollLog;
import app.mfilm.sony.roll.RollStore;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.robolectric.Shadows.shadowOf;

/**
 * Renders MFilmOverlayView screens on the PC (Robolectric native graphics, Android 13 Skia) for review.
 * Fonts are injected from app/assets/fonts because Robolectric does not see the APK assets here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RenderTest {
    static final int W = 640, H = 480;
    File out = new File(System.getProperty("outDir", "build/ui-preview"));

    MFilmOverlayView.UiModel model() {
        MFilmOverlayView.UiModel m = new MFilmOverlayView.UiModel();
        RollStore.State st = new RollStore.State();
        RollLog r = new RollLog(12, "portra400", 36, "2026-12-11 10:00:00");
        for (int i = 1; i <= 14; i++) {
            r.frames.add(new RollLog.Frame(i, String.format("DSC0%04d.ARW", 5540 + i), "2026-12-11 10:00:00",
                    i % 3 == 0 ? null : "f/4.0", 100, 5540 + i, false));
        }
        st.activeRoll = r;
        m.storeState = st;
        m.visibleFilms = FilmCatalog.forGroup(FilmCatalog.GROUP_ALL);
        m.filmCursor = 0;
        m.batteryPct = 82;
        m.cardFreeMb = 7700;
        m.versionText = "0.3.5";
        m.heapShort = "6/24MB";
        m.exposureLive = true;
        m.expMode = 0;
        m.iso = 400; m.ssNum = 1; m.ssDen = 250; m.apertureX100 = 280; m.apertureKnown = true;
        m.focusSlot = 0;
        return m;
    }

    MFilmOverlayView view(MFilmOverlayView.UiModel m, boolean cache) throws Exception {
        MFilmOverlayView v = new MFilmOverlayView(RuntimeEnvironment.getApplication(), m);
        if (!cache) {
            try {
                Field f = MFilmOverlayView.class.getDeclaredField("cacheFailed");
                f.setAccessible(true);
                f.setBoolean(v, true);
            } catch (NoSuchFieldException e) { /* 0.3.3 has no cache */ }
        }
        String fd = System.getProperty("fontDir", "../../app/assets/fonts");
        setFont(v, "fRegular", fd + "/Barlow-Medium.ttf");
        setFont(v, "fBold", fd + "/Barlow-SemiBold.ttf");
        setFont(v, "fCond", fd + "/BarlowCondensed-SemiBold.ttf");
        v.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, W, H);
        return v;
    }

    static void setFont(Object v, String field, String file) throws Exception {
        try {
            Field f = MFilmOverlayView.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(v, android.graphics.Typeface.createFromFile(file));
        } catch (NoSuchFieldException e) { /* 0.3.3 uses the system font */ }
    }

    Bitmap shot(View v) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        b.eraseColor(0xFF3A4250); // stands in for live view behind the HUD
        v.draw(new Canvas(b));
        return b;
    }

    void save(Bitmap b, String name) throws Exception {
        out.mkdirs();
        // what the A5000 LCD shows: 640x480 framebuffer stretched to 16:9
        Bitmap lcd = Bitmap.createScaledBitmap(b, 854, 480, true);
        try (FileOutputStream o = new FileOutputStream(new File(out, name + ".png"))) {
            lcd.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    /** What a 16-bit display path shows: each channel cut to 5/6/5 bits, no dithering. */
    static Bitmap to565(Bitmap b) {
        Bitmap o = b.copy(Bitmap.Config.ARGB_8888, true);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int p = o.getPixel(x, y);
            int r = (p >> 16) & 0xF8, g = (p >> 8) & 0xFC, bl = p & 0xF8;
            o.setPixel(x, y, 0xFF000000 | ((r | r >> 5) << 16) | ((g | g >> 6) << 8) | (bl | bl >> 5));
        }
        return o;
    }

    static void idle(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    /** Fraction of pixels whose channels differ by more than tol. */
    static double diff(Bitmap a, Bitmap b, int tol, int[] maxOut) {
        int n = 0, max = 0;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int p = a.getPixel(x, y), q = b.getPixel(x, y);
            int d = 0;
            for (int s = 0; s < 32; s += 8) d = Math.max(d, Math.abs(((p >> s) & 255) - ((q >> s) & 255)));
            if (d > tol) n++;
            max = Math.max(max, d);
        }
        maxOut[0] = max;
        return n / (double) (W * H);
    }

    void screen(String name, int screen, boolean sheet, boolean minimal) throws Exception {
        Bitmap[] r = new Bitmap[2];
        for (int pass = 0; pass < 2; pass++) {
            MFilmOverlayView.UiModel m = model();
            m.screen = screen;
            m.sheetOpen = sheet;
            m.storeState.minimalHud = minimal;
            if (screen == MFilmOverlayView.SCREEN_HOME) m.homeCursor = 0;
            MFilmOverlayView v = view(m, pass == 1);
            v.refresh();
            idle(1500);
            r[pass] = shot(v);
            // second frame: cached path reuses the layer
            r[pass] = shot(v);
        }
        save(r[1], name);
        save(to565(r[1]), name + "-565");
        save(r[0], name + "-direct");
        int[] mx = new int[1];
        double d = diff(r[0], r[1], 16, mx); // the cached layer is RGB_565 with dithering
        System.out.printf("CMP %-12s cached-vs-direct: %.4f%% px differ >16, max %d%n", name, d * 100, mx[0]);
        // the cached layer must look like drawing everything; shelf canisters are sprites, so allow AA shifts there
        org.junit.Assert.assertTrue(name + " cached layer differs", d < (screen == MFilmOverlayView.SCREEN_SHELF ? 0.03 : 0.0001));
    }

    /** Average ms per frame of an animation, drawn as full frames (no dirty-rect clip). */
    double bench(int screen, boolean cache, java.util.function.Consumer<MFilmOverlayView.UiModel> change) throws Exception {
        MFilmOverlayView.UiModel m = model();
        m.screen = screen;
        MFilmOverlayView v = view(m, cache);
        v.refresh();
        idle(1500);
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        for (int i = 0; i < 30; i++) v.draw(c); // warm up JIT and caches
        long ns = 0; int frames = 0;
        for (int rep = 0; rep < 20; rep++) {
            change.accept(m);
            v.refresh();
            for (int f = 0; f < 18; f++) {
                long t = System.nanoTime();
                v.draw(c);
                ns += System.nanoTime() - t;
                frames++;
                idle(16);
            }
            idle(1000);
        }
        return ns / 1e6 / frames;
    }

    @Test
    public void speed() throws Exception {
        for (int pass = 0; pass < 2; pass++) {
            boolean cache = pass == 1;
            double shelf = bench(MFilmOverlayView.SCREEN_SHELF, cache, m -> m.filmCursor = (m.filmCursor + 1) % m.visibleFilms.size());
            double home = bench(MFilmOverlayView.SCREEN_HOME, cache, m -> m.homeCursor = (m.homeCursor + 1) % 4);
            double set = bench(MFilmOverlayView.SCREEN_SETTINGS, cache, m -> m.settingsCursor = (m.settingsCursor + 1) % 5);
            System.out.printf("SPEED cache=%b shelf=%.2fms home=%.2fms settings=%.2fms%n", cache, shelf, home, set);
        }
    }

    @Test
    public void render() throws Exception {
        screen("home", MFilmOverlayView.SCREEN_HOME, false, false);
        screen("shelf", MFilmOverlayView.SCREEN_SHELF, false, false);
        screen("roll", MFilmOverlayView.SCREEN_ROLL, false, false);
        screen("roll-sheet", MFilmOverlayView.SCREEN_ROLL, true, false);
        screen("settings", MFilmOverlayView.SCREEN_SETTINGS, false, false);
        screen("hud", MFilmOverlayView.SCREEN_SHOOTING, false, false);
        screen("hud-minimal", MFilmOverlayView.SCREEN_SHOOTING, false, true);

        // shelf mid-slide and home selection mid-slide, plus a cursor move without a layer repaint
        for (int pass = 0; pass < 2; pass++) {
            MFilmOverlayView.UiModel m = model();
            m.screen = MFilmOverlayView.SCREEN_SHELF;
            MFilmOverlayView v = view(m, pass == 1);
            v.refresh();
            idle(1500);
            shot(v);
            m.filmCursor = 1;
            v.refresh();
            idle(120);
            Bitmap mid = shot(v);
            if (pass == 1) save(mid, "shelf-sliding");
            idle(1500);
            Bitmap end = shot(v);
            if (pass == 1) save(end, "shelf-next");
            System.out.println("PERF pass" + pass + " " + v.perfSummary());
            if (pass == 1) {
                // a film cursor move must not repaint the static layer
                org.junit.Assert.assertTrue(v.perfSummary(), v.perfSummary().contains("bgBuilds=1 "));
            }
        }
    }
}
