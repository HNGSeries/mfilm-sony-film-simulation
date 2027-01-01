package app.mfilm.sony.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import app.mfilm.sony.roll.DisplayShape;
import app.mfilm.sony.roll.FilmCatalog;
import app.mfilm.sony.roll.Lang;
import app.mfilm.sony.roll.RollLog;
import app.mfilm.sony.roll.RollStore;
import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.robolectric.Shadows.shadowOf;

/**
 * Renders MFilmOverlayView screens on the PC (Robolectric native graphics, Android 13 Skia) for review.
 * Fonts and canister pictures are read from app/assets (MFilmOverlayView.assetDir), because Robolectric
 * does not see the APK's assets here.
 *
 * Each screen is saved twice: name.png is what the app draws, name-lcd.png what a panel with 16 levels a
 * channel makes of it (each channel cut to 4 bits). The A5000 shows the app's layer like that, so the
 * -lcd pictures are the ones to judge rings and stripes by.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RenderTest {
    static final int W = 640, H = 480;
    /** -Daspect=1.3333 draws every screen as on a display of that shape (4:3 LCDs, EVFs); 16:9 if not given. */
    static final float ASPECT = aspect();
    /** The layout's height on it, which is also the saved pictures' height (854 wide, so shapes are as seen). */
    static final float LH = DisplayShape.layoutHeight(ASPECT);

    static float aspect() {
        String a = System.getProperty("aspect", "");
        return a.length() > 0 ? Float.parseFloat(a) : DisplayShape.WIDE;
    }

    File out = new File(System.getProperty("outDir", "build/ui-preview"));

    static RollLog roll(int no, String film, int shots, boolean rewound) {
        RollLog r = new RollLog(no, film, 36, "2026-12-11 10:00:00");
        for (int i = 1; i <= shots; i++) {
            r.frames.add(new RollLog.Frame(i, String.format("DSC0%04d.ARW", 5540 + i), "2026-12-11 10:00:00",
                    i % 3 == 0 ? null : "f/4.0", 100, 5540 + i, false));
        }
        if (rewound) r.rewound = "2026-12-12 18:30:00";
        return r;
    }

    MFilmOverlayView.UiModel model() {
        MFilmOverlayView.UiModel m = new MFilmOverlayView.UiModel();
        RollStore.State st = new RollStore.State();
        st.activeRoll = roll(12, "portra400", 14, false);
        m.storeState = st;
        // three films starred; the shelf stands on COLOUR, where two of them are
        st.favorites.add("portra400");
        st.favorites.add("hp5");
        st.favorites.add("ektar100");
        m.groupIndex = 1;
        m.visibleFilms = FilmCatalog.forGroup(0);
        m.filmCursor = 0;
        m.batteryPct = 82;
        m.cardFreeMb = 7700;
        m.versionText = MFilmActivity.VERSION;
        m.dBootLine = "SONY · FULL " + MFilmActivity.VERSION.toUpperCase();
        m.displayInfo = "LCD 640x480 format 7";
        m.heapShort = "6/24MB";
        m.exposureLive = true;
        m.expMode = 0;
        m.iso = 400; m.ssNum = 1; m.ssDen = 250; m.apertureX100 = 280; m.apertureKnown = true;
        m.focusSlot = 0;
        return m;
    }

    MFilmOverlayView view(MFilmOverlayView.UiModel m, boolean layers) {
        MFilmOverlayView.assetDir = new File(System.getProperty("assetDir", "../../app/assets"));
        MFilmOverlayView v = new MFilmOverlayView(RuntimeEnvironment.getApplication(), m);
        v.noLayers = !layers;
        shape(v, m, ASPECT);
        org.junit.Assert.assertEquals("Barlow", v.fontState());
        v.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, W, H);
        return v;
    }

    /** What MFilmActivity.fitDisplay does when a display of this shape shows the app. */
    static void shape(MFilmOverlayView v, MFilmOverlayView.UiModel m, float aspect) {
        v.setDisplayAspect(aspect);
        float[] p = DisplayShape.panelPicture(aspect, 3f / 2f);
        m.lvL = p[0];
        m.lvT = p[1];
        m.lvR = p[2];
        m.lvB = p[3];
    }

    Bitmap shot(View v) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        b.eraseColor(0xFF3A4250); // stands in for live view behind the HUD
        v.draw(new Canvas(b));
        return b;
    }

    void save(Bitmap b, String name) throws Exception {
        out.mkdirs();
        // what the display shows: the 640x480 framebuffer stretched to its shape (16:9 unless -Daspect)
        Bitmap lcd = Bitmap.createScaledBitmap(b, 854, Math.round(LH), true);
        try (FileOutputStream o = new FileOutputStream(new File(out, name + ".png"))) {
            lcd.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    /** What a panel with 16 levels a channel shows: each channel cut to its top 4 bits. */
    static Bitmap to4bit(Bitmap b) {
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int r = ((p >> 20) & 15) * 17, g = ((p >> 12) & 15) * 17, bl = ((p >> 4) & 15) * 17;
            px[i] = 0xFF000000 | r << 16 | g << 8 | bl;
        }
        return Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888);
    }

    /** The framebuffer itself, pixel for pixel (what a phone's camera is given to read, before the LCD's stretch). */
    void saveRaw(Bitmap b, String name) throws Exception {
        out.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(out, name + ".png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    void both(Bitmap b, String name) throws Exception {
        save(b, name);
        save(to4bit(b), name + "-lcd");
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

    /** The longest run of rows or columns without a change of level, as a share of the glow's radius. */
    static int levels(Bitmap b, int x0, int y, int x1) {
        int n = 0, last = -1;
        for (int x = x0; x < x1; x++) {
            int r = (b.getPixel(x, y) >> 16) & 255;
            if (r != last) n++;
            last = r;
        }
        return n;
    }

    interface Setup {
        void on(MFilmOverlayView.UiModel m);
    }

    /** Renders one screen at rest in the 12-bit mode and saves it, and returns the view for more. */
    MFilmOverlayView still(String name, int screen, Setup s) throws Exception {
        MFilmOverlayView.UiModel m = model();
        m.screen = screen;
        if (s != null) s.on(m);
        MFilmOverlayView v = view(m, true);
        v.refresh();
        idle(3000);
        shot(v);
        both(shot(v), name);
        return v;
    }

    /** The cached layer must look like drawing everything (compared in 24-bit, where nothing is dithered). */
    void sameAsDirect(String name, int screen, Setup s) throws Exception {
        Bitmap[] r = new Bitmap[2];
        for (int pass = 0; pass < 2; pass++) {
            MFilmOverlayView.UiModel m = model();
            m.screen = screen;
            Settings.set(m.storeState, Settings.SCREEN, Settings.SCREEN_24BIT);
            if (s != null) s.on(m);
            MFilmOverlayView v = view(m, pass == 1);
            v.refresh();
            idle(3000);
            shot(v);
            r[pass] = shot(v);
        }
        int[] mx = new int[1];
        double d = diff(r[0], r[1], 8, mx);
        System.out.printf("CMP %-14s cached-vs-direct: %.4f%% px differ >8, max %d%n", name, d * 100, mx[0]);
        org.junit.Assert.assertTrue(name + " cached layer differs", d < 0.0005);
    }

    /** Average ms per frame of an animation, drawn as full frames (no dirty-rect clip). */
    double bench(int screen, boolean layers, java.util.function.Consumer<MFilmOverlayView.UiModel> change) throws Exception {
        MFilmOverlayView.UiModel m = model();
        m.screen = screen;
        MFilmOverlayView v = view(m, layers);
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
            boolean layers = pass == 1;
            double shelf = bench(MFilmOverlayView.SCREEN_SHELF, layers, m -> m.filmCursor = (m.filmCursor + 1) % m.visibleFilms.size());
            double home = bench(MFilmOverlayView.SCREEN_HOME, layers, m -> m.homeCursor = (m.homeCursor + 1) % 5);
            double set = bench(MFilmOverlayView.SCREEN_SETTINGS, layers, m -> m.settingsCursor = (m.settingsCursor + 1) % 7);
            System.out.printf("SPEED layers=%b shelf=%.2fms home=%.2fms settings=%.2fms%n", layers, shelf, home, set);
        }
    }

    static ArrayList<MFilmOverlayView.DarkRoll> darkRolls() {
        String[] films = {"portra400", "hp5", "velvia50", "cinestill800t", "gold200", "trix400"};
        int[] shots = {36, 24, 36, 12, 36, 36};
        int[] prints = {0, 24, 20, 0, 36, 0};
        ArrayList<MFilmOverlayView.DarkRoll> l = new ArrayList<>();
        for (int i = 0; i < films.length; i++) {
            MFilmOverlayView.DarkRoll d = new MFilmOverlayView.DarkRoll();
            d.roll = roll(11 - i, films[i], shots[i], true);
            d.film = FilmCatalog.byKey(films[i]);
            d.label = "ROLL " + d.roll.rollId();
            d.name = d.film.name;
            d.meta = shots[i] + " frames · 2026-12-" + (12 - i);
            d.raw = shots[i];
            d.prints = prints[i];
            d.statusKind = prints[i] == 0 ? 0 : (prints[i] < shots[i] ? 1 : 2);
            d.status = prints[i] == 0 ? "TO DEVELOP" : (prints[i] < shots[i] ? prints[i] + "/" + shots[i] + " PRINTS" : "DEVELOPED");
            l.add(d);
        }
        return l;
    }

    /** A print for the darkroom screens: the first JPEG in -DprintDir, or a made-up scene. */
    static int[] print(int[] size) {
        String dir = System.getProperty("printDir", "");
        File[] fs = dir.length() > 0 ? new File(dir).listFiles((d, n) -> n.toUpperCase().endsWith(".JPG")) : null;
        if (fs != null && fs.length > 0) {
            java.util.Arrays.sort(fs);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            Bitmap b = BitmapFactory.decodeFile(fs[0].getPath(), o);
            if (b != null) {
                int[] px = new int[b.getWidth() * b.getHeight()];
                b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
                size[0] = b.getWidth();
                size[1] = b.getHeight();
                return px;
            }
        }
        int w = 682, h = 454;
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float sky = 1f - y / (float) h;
            boolean hill = y > 300 - 60 * Math.sin(x / 90.0) - 30 * Math.sin(x / 37.0);
            int r = hill ? 60 + x / 12 : (int) (120 + 110 * sky), g = hill ? 80 + x / 16 : (int) (150 + 80 * sky), b = hill ? 40 : (int) (200 + 40 * sky);
            px[y * w + x] = 0xFF000000 | Math.min(255, r) << 16 | Math.min(255, g) << 8 | Math.min(255, b);
        }
        size[0] = w;
        size[1] = h;
        return px;
    }

    @Test
    public void render() throws Exception {
        // ---- start-up mark: partway and at its end
        {
            MFilmOverlayView.UiModel m = model();
            m.screen = MFilmOverlayView.SCREEN_BOOT;
            MFilmOverlayView v = view(m, true);
            v.refresh();
            shot(v);
            idle(520);
            save(shot(v), "boot-1");
            idle(450);
            save(shot(v), "boot-2");
            idle(900);
            both(shot(v), "boot");
            idle(200);
            shot(v);
            // (the view posts bootDone to the app at this point; a view outside a window cannot run it here)
            org.junit.Assert.assertTrue("the start-up mark must report its end", v.bootFired);
        }

        // ---- menus
        still("home", MFilmOverlayView.SCREEN_HOME, null);
        still("home-nofilm", MFilmOverlayView.SCREEN_HOME, m -> m.storeState.activeRoll = null);
        MFilmOverlayView shelf = still("shelf", MFilmOverlayView.SCREEN_SHELF, null);
        still("roll", MFilmOverlayView.SCREEN_ROLL, null);
        still("roll-sheet", MFilmOverlayView.SCREEN_ROLL, m -> m.sheetOpen = true);
        still("settings", MFilmOverlayView.SCREEN_SETTINGS, null);
        still("settings-screen", MFilmOverlayView.SCREEN_SETTINGS, m -> {
            m.settingsCursor = Settings.SCREEN;
            m.settingsTop = Settings.SCREEN - 5;
        });
        still("settings-about", MFilmOverlayView.SCREEN_SETTINGS, m -> {
            m.settingsCursor = Settings.ABOUT;
            m.settingsTop = Settings.ROWS - MFilmOverlayView.SETTINGS_VISIBLE;
            m.uiPerf = "UI 38 fps · 11 ms";
        });

        // ---- 0.1.2: favourites, the film's ISO, the donation code
        still("shelf-fav", MFilmOverlayView.SCREEN_SHELF, m -> {
            m.groupIndex = 0;
            m.visibleFilms = app.mfilm.sony.roll.Favorites.films(m.storeState.favorites);
            m.filmCursor = 1;
            m.shelfNote = "HP5 Plus 400 starred (3 of 5)";
        });
        still("shelf-fav-empty", MFilmOverlayView.SCREEN_SHELF, m -> {
            m.storeState.favorites.clear();
            m.groupIndex = 0;
            m.visibleFilms = new ArrayList<>();
        });
        still("shelf-fav-full", MFilmOverlayView.SCREEN_SHELF, m -> {
            m.shelfNote = "Favorites are full (5): unstar one first";
            m.shelfNoteWarn = true;
            m.filmCursor = 2;
        });
        still("settings-iso", MFilmOverlayView.SCREEN_SETTINGS, m -> {
            m.settingsCursor = Settings.ISO_LOCK;
            Settings.set(m.storeState, Settings.ISO_LOCK, 1);
        });
        still("settings-support", MFilmOverlayView.SCREEN_SETTINGS, m -> {
            m.settingsCursor = Settings.SUPPORT;
            m.settingsTop = Settings.ROWS - MFilmOverlayView.SETTINGS_VISIBLE;
        });
        still("hud-isolock", MFilmOverlayView.SCREEN_SHOOTING, m -> Settings.set(m.storeState, Settings.ISO_LOCK, 1));
        still("hud-isolock-minimal", MFilmOverlayView.SCREEN_SHOOTING, m -> {
            Settings.set(m.storeState, Settings.ISO_LOCK, 1);
            Settings.set(m.storeState, Settings.HUD, Settings.HUD_MINIMAL);
            m.expPill = true;
        });
        {
            MFilmOverlayView v = still("support", MFilmOverlayView.SCREEN_SUPPORT, null);
            saveRaw(shot(v), "support-framebuffer");
            saveRaw(to4bit(shot(v)), "support-framebuffer-lcd");
        }

        // ---- a roll going in: three moments of it
        {
            MFilmOverlayView.UiModel m = model();
            m.storeState.activeRoll = null;
            m.screen = MFilmOverlayView.SCREEN_SHELF;
            MFilmOverlayView v = view(m, true);
            v.refresh();
            idle(1500);
            shot(v);
            m.loading = true;
            m.loadFilm = FilmCatalog.byKey("portra400");
            m.dLoadName = "KODAK Portra 400";
            m.dLoadSub = "ISO 400 \u00b7 C-41 \u00b7 36 exposures";
            v.refresh();
            shot(v);
            idle(250);
            both(shot(v), "load-1");
            idle(550);
            both(shot(v), "load-2");
            idle(300);
            both(shot(v), "load-3");
            idle(300);
            both(shot(v), "load-4");
            idle(500);
            both(shot(v), "load-5");
        }

        // ---- the shelf's glow on a 12-bit panel: rings in the old modes, none when dithered to its levels
        {
            Bitmap now = shot(shelf);
            MFilmOverlayView.UiModel m = model();
            m.screen = MFilmOverlayView.SCREEN_SHELF;
            Settings.set(m.storeState, Settings.SCREEN, Settings.SCREEN_24BIT);
            MFilmOverlayView v = view(m, true);
            v.refresh();
            idle(3000);
            shot(v);
            Bitmap old = shot(v);
            save(to4bit(old), "shelf-undithered-lcd");
            // along a row through the glow, away from the canisters: a banded picture has a few wide steps,
            // a dithered one changes level every pixel or two
            int y = Math.round((shelf.shFloor - 186f * shelf.canK) * H / LH), x0 = 300 * W / 854, x1 = 554 * W / 854;
            int stepsOld = levels(to4bit(old), x0, y, x1), stepsNew = levels(to4bit(now), x0, y, x1);
            System.out.printf("GLOW row %d: level changes undithered=%d dithered=%d%n", y, stepsOld, stepsNew);
            org.junit.Assert.assertTrue("glow is not dithered to the panel's levels", stepsNew > 4 * stepsOld);
        }

        // ---- shelf mid-slide, and a cursor move must not repaint the static layer
        {
            MFilmOverlayView.UiModel m = model();
            m.screen = MFilmOverlayView.SCREEN_SHELF;
            MFilmOverlayView v = view(m, true);
            v.refresh();
            idle(1500);
            shot(v);
            m.filmCursor = 1;
            v.refresh();
            idle(120);
            both(shot(v), "shelf-sliding");
            idle(1500);
            shot(v);
            System.out.println("PERF " + v.perfSummary());
            org.junit.Assert.assertTrue(v.perfSummary(), v.perfSummary().contains("bgBuilds=1 "));
        }

        // ---- rewind, partway
        {
            MFilmOverlayView.UiModel m = model();
            m.screen = MFilmOverlayView.SCREEN_ROLL;
            MFilmOverlayView v = view(m, true);
            v.refresh();
            idle(1500);
            shot(v);
            m.rewinding = true;
            v.refresh();
            shot(v);
            idle(700);
            both(shot(v), "rewind-1");
            idle(900);
            both(shot(v), "rewind-2");
        }

        // ---- viewfinder styles
        String[] hud = {"classic", "minimal", "rangefinder", "clean", "off"};
        for (int i = 0; i < hud.length; i++) {
            final int style = i;
            still("hud-" + hud[i], MFilmOverlayView.SCREEN_SHOOTING, m -> {
                Settings.set(m.storeState, Settings.HUD, style);
                Settings.set(m.storeState, Settings.FOCUS, style == Settings.HUD_RANGEFINDER || style == Settings.HUD_CLEAN ? 1 : 0);
                m.expPill = style == Settings.HUD_OFF;
            });
        }
        still("hud-grid", MFilmOverlayView.SCREEN_SHOOTING, m -> Settings.set(m.storeState, Settings.FOCUS, 2));
        // ---- 0.1.0 all bodies: the AF point, the drive alert
        still("hud-afpoint", MFilmOverlayView.SCREEN_SHOOTING, m -> {
            m.afShown = true;
            m.afX = 375;
            m.afY = -250;
        });
        still("hud-afpoint-moving", MFilmOverlayView.SCREEN_SHOOTING, m -> {
            m.afShown = true;
            m.afMoving = true;
            m.afX = -500;
            m.afY = 125;
        });
        // ---- in focus (#24): the green dot in every style, and beside the longest banner
        for (int i = 0; i < hud.length; i++) {
            final int style = i;
            still("hud-infocus-" + hud[i], MFilmOverlayView.SCREEN_SHOOTING, m -> {
                Settings.set(m.storeState, Settings.HUD, style);
                m.inFocus = true;
                m.afShown = style == 0;
                m.afX = 375;
                m.afY = -250;
            });
        }
        // ---- magnified live view (#25): the mark, and no grid or AF point over it
        still("hud-magnified", MFilmOverlayView.SCREEN_SHOOTING, m -> {
            Settings.set(m.storeState, Settings.FOCUS, 2);
            m.afShown = true;
            m.magnified = true;
            m.dMag = "5.9\u00d7";
        });
        still("hud-infocus-banner", MFilmOverlayView.SCREEN_SHOOTING, m -> {
            m.inFocus = true;
            m.bannerText = "SHOT INTERRUPTED - COULD NOT SAVE FRAME: DSC05541.ARW AND MORE, SO THAT IT IS SHRUNK";
            m.bannerKind = MFilmOverlayView.BANNER_WARN;
        });
        still("hud-drive", MFilmOverlayView.SCREEN_SHOOTING, m -> m.driveNotSingle = true);
        still("settings-afpoint", MFilmOverlayView.SCREEN_SETTINGS, m -> {
            Settings.set(m.storeState, Settings.AF_POINT, Settings.AF_MOVABLE);
            m.settingsCursor = Settings.AF_POINT;
            m.settingsTop = Settings.AF_POINT - 5;
        });

        // ---- darkroom
        still("dark", MFilmOverlayView.SCREEN_DARK, m -> {
            m.darkRolls = darkRolls();
            m.darkCursor = 1;
            m.dDarkSub = "4 rolls to develop";
        });
        // ---- the roll in the camera rewound from the darkroom: its short rewind over the list
        {
            MFilmOverlayView.UiModel m = model();
            m.screen = MFilmOverlayView.SCREEN_DARK;
            m.darkRolls = darkRolls();
            m.dDarkSub = "Rewinding Roll 012...";
            MFilmOverlayView v = view(m, true);
            v.refresh();
            idle(1500);
            shot(v);
            m.rewinding = true;
            v.refresh();
            shot(v);
            idle(350);
            both(shot(v), "dark-rewind-1");
            idle(500);
            both(shot(v), "dark-rewind-2");
        }
        // ---- the flash mark: only once the camera has shown the flash is up
        still("hud-flash", MFilmOverlayView.SCREEN_SHOOTING, m -> {
            m.flashMode = "on";
            m.flashUp = true;
        });
        still("dark-empty", MFilmOverlayView.SCREEN_DARK, m -> {
            m.darkRolls = new ArrayList<>();
            m.dDarkSub = "Develop a finished roll into prints, here in the camera";
        });
        int[] size = new int[2];
        int[] px = print(size);
        float s = Math.min(340f / size[0], 227f / size[1]);
        int pw = Math.round(size[0] * s * W / 854f), ph = Math.round(size[1] * s * H / LH);
        still("develop", MFilmOverlayView.SCREEN_DEVELOP, m -> {
            m.dDevTitle = "DEVELOPING ROLL 011 · KODAK PORTRA 400";
            m.dDevFrame = "Frame 7 of 36";
            m.dDevStage = "In the developer · about 16 min left";
            m.devPermille = 185;
            m.devPreview = Dither.picture(px, size[0], size[1], pw, ph, true, true);
        });
        still("develop-dim", MFilmOverlayView.SCREEN_DEVELOP, m -> {
            m.dDevTitle = "DEVELOPING ROLL 011 · KODAK PORTRA 400";
            m.dDevFrame = "Frame 7 of 36";
            m.dDevStage = "In the developer · about 16 min left";
            m.devPermille = 185;
            m.devRest = 1;
            m.devPreview = Dither.picture(px, size[0], size[1], pw, ph, true, true);
        });
        still("develop-done", MFilmOverlayView.SCREEN_DEVELOP, m -> {
            m.dDevTitle = "DEVELOPING ROLL 011 · KODAK PORTRA 400";
            m.dDevFrame = "36 prints";
            m.dDevStage = "In MFILM/ROLL011 on the card";
            m.devPermille = 1000;
            m.devDone = true;
            m.devPreview = Dither.picture(px, size[0], size[1], pw, ph, false, true);
        });
        float f = Math.min(854f / size[0], LH / size[1]);
        int fw = Math.round(size[0] * f * W / 854f), fh = Math.round(size[1] * f * H / LH);
        still("print", MFilmOverlayView.SCREEN_PRINTS, m -> {
            m.printBmp = Dither.picture(px, size[0], size[1], fw, fh, false, true);
            m.dPrintLeft = "7 / 36";
            m.dPrintMid = "Roll 011 · Kodak Portra 400 · R011_F07.JPG";
            m.dPrintRight = "ENTER Zoom";
        });

        // ---- the cached layer against drawing everything
        sameAsDirect("home", MFilmOverlayView.SCREEN_HOME, null);
        sameAsDirect("shelf", MFilmOverlayView.SCREEN_SHELF, null);
        sameAsDirect("roll", MFilmOverlayView.SCREEN_ROLL, null);
        sameAsDirect("roll-sheet", MFilmOverlayView.SCREEN_ROLL, m -> m.sheetOpen = true);
        sameAsDirect("settings", MFilmOverlayView.SCREEN_SETTINGS, null);
        sameAsDirect("support", MFilmOverlayView.SCREEN_SUPPORT, null);
        sameAsDirect("shelf-fav", MFilmOverlayView.SCREEN_SHELF, m -> {
            m.groupIndex = 0;
            m.visibleFilms = app.mfilm.sony.roll.Favorites.films(m.storeState.favorites);
        });
        sameAsDirect("dark", MFilmOverlayView.SCREEN_DARK, m -> {
            m.darkRolls = darkRolls();
            m.dDarkSub = "4 rolls to develop";
        });
    }

    /**
     * A display change while the app runs (the eye sensor of an a6000, or the 4:3 LCD of an a7): every screen
     * must come out exactly as if the app had started on that display, going there and coming back.
     */
    @Test
    public void displaySwitch() throws Exception {
        float[] shapes = {DisplayShape.FOUR_THIRDS, 3f / 2f, DisplayShape.WIDE};
        int[] screens = {MFilmOverlayView.SCREEN_HOME, MFilmOverlayView.SCREEN_SHELF, MFilmOverlayView.SCREEN_ROLL,
            MFilmOverlayView.SCREEN_SETTINGS, MFilmOverlayView.SCREEN_SHOOTING, MFilmOverlayView.SCREEN_DARK,
            MFilmOverlayView.SCREEN_SUPPORT};
        for (int screen : screens) {
            MFilmOverlayView.UiModel m = switchModel(screen);
            MFilmOverlayView v = view(m, true);
            v.refresh();
            idle(1500);
            shot(v);
            for (float a : shapes) {
                shape(v, m, a);
                v.refresh();
                idle(1500);
                shot(v);
                Bitmap switched = shot(v);
                MFilmOverlayView.UiModel m2 = switchModel(screen);
                MFilmOverlayView v2 = view(m2, true);
                shape(v2, m2, a);
                v2.refresh();
                idle(1500);
                shot(v2);
                int[] max = new int[1];
                double d = diff(switched, shot(v2), 0, max);
                System.out.printf("SWITCH screen %d aspect %.3f: %.4f%% px differ, max %d%n", screen, a, d * 100, max[0]);
                org.junit.Assert.assertEquals("screen " + screen + " at " + a, 0, max[0]);
            }
        }
    }

    MFilmOverlayView.UiModel switchModel(int screen) {
        MFilmOverlayView.UiModel m = model();
        m.screen = screen;
        m.darkRolls = darkRolls();
        m.dDarkSub = "4 rolls to develop";
        return m;
    }

    /**
     * The print viewer's reading: every JPEG in -DprintDir fitted, at 2x and at 4x in three places, as the
     * camera's 640 x 480 framebuffer would get it. A file with an EXIF turn must come out upright.
     */
    @Test
    public void printViews() throws Exception {
        String dir = System.getProperty("printDir", "");
        File[] fs = dir.length() > 0 ? new File(dir).listFiles((d, n) -> n.toUpperCase().endsWith(".JPG")) : null;
        if (fs == null || fs.length == 0) {
            System.out.println("VIEW skipped: no prints in -DprintDir");
            return;
        }
        java.util.Arrays.sort(fs);
        PrintViewer pv = new PrintViewer(null, null);
        float[][] at = {{0.5f, 0.5f}, {0f, 0f}, {1f, 1f}};
        int[] zooms = {1, 2, 4};
        for (File f : fs) {
            String base = f.getName().replace(".JPG", "").replace(".jpg", "");
            for (int z : zooms) {
                for (int k = 0; k < (z == 1 ? 1 : at.length); k++) {
                    String[] note = new String[1];
                    Bitmap b = pv.view(f, z, at[k][0], at[k][1], 640, 480, false, note);
                    org.junit.Assert.assertNotNull(f.getName() + " zoom " + z, b);
                    org.junit.Assert.assertTrue("fits the framebuffer", b.getWidth() <= 640 && b.getHeight() <= 480);
                    // a zoomed view fills the screen's height, and its width too unless the print stands upright
                    if (z > 1) org.junit.Assert.assertEquals("a zoomed view fills the screen", 480, b.getHeight());
                    int mid = b.getPixel(b.getWidth() / 2, b.getHeight() / 2);
                    int sumc = 0;
                    for (int yy = 0; yy < b.getHeight(); yy += 16) for (int xx = 0; xx < b.getWidth(); xx += 16) {
                        int px = b.getPixel(xx, yy);
                        sumc += ((px >> 16) & 255) + ((px >> 8) & 255) + (px & 255);
                    }
                    org.junit.Assert.assertTrue(f.getName() + " zoom " + z + " is not a black picture", sumc > 0);
                    System.out.println("VIEW " + f.getName() + " " + b.getWidth() + "x" + b.getHeight() + " " + note[0]);
                    // as the LCD shows it: the framebuffer stretched to 854 wide
                    Bitmap wide = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * 854f / 640f), b.getHeight(), true);
                    out.mkdirs();
                    File png = new File(out, "view-" + base + "-z" + z + (z == 1 ? "" : "-" + k) + ".png");
                    try (FileOutputStream o = new FileOutputStream(png)) {
                        wide.compress(Bitmap.CompressFormat.PNG, 100, o);
                    }
                }
            }
        }
    }

    /** Texts the language pictures had to shrink ("scale|text"), and the pictures they are in. */
    final java.util.TreeMap<String, String> langShrunk = new java.util.TreeMap<>();

    /** One screen at rest in language lang (a place in Lang.CODES), saved as out/&lt;name&gt;.png. */
    MFilmOverlayView langStill(int lang, String name, int screen, Setup s) throws Exception {
        MFilmOverlayView.UiModel m = model();
        m.screen = screen;
        Settings.set(m.storeState, Settings.LANGUAGE, lang + 1);
        if (s != null) s.on(m);
        MFilmOverlayView v = view(m, true);
        MFilmOverlayView.shrunk = new ArrayList<>();      // from the first frame: the cached layers are painted then
        v.refresh();
        idle(3000);
        shot(v);
        save(shot(v), name);
        for (String t : MFilmOverlayView.shrunk) {
            String old = langShrunk.get(t);
            if (old == null || old.length() < 40) langShrunk.put(t, old == null ? name : old + " " + name);
        }
        MFilmOverlayView.shrunk = null;
        String st = v.langState();
        org.junit.Assert.assertTrue(st, st.startsWith(Lang.CODES[lang] + " (") && !st.contains("English"));
        return v;
    }

    /**
     * Every screen in every language the app carries (-Dlang=th,ja for some of them), as out/&lt;code&gt;/*.png:
     * to read for a text that runs out of its room, is shrunk too far, or has a letter the font lacks.
     * Settings is drawn once for each of its rows, so every help text is seen.
     */
    @Test
    public void languages() throws Exception {
        String only = System.getProperty("lang", "");
        File base = out;
        File assets = new File(System.getProperty("assetDir", "../../app/assets"));
        int[] size = new int[2];
        int[] px = print(size);
        float sc = Math.min(340f / size[0], 227f / size[1]);
        int pw = Math.round(size[0] * sc * W / 854f), ph = Math.round(size[1] * sc * H / LH);
        float fs = Math.min(854f / size[0], LH / size[1]);
        int fw = Math.round(size[0] * fs * W / 854f), fh = Math.round(size[1] * fs * H / LH);
        for (int li = 1; li < Lang.CODES.length; li++) {
            if (only.length() > 0 && !("," + only + ",").contains("," + Lang.CODES[li] + ",")) continue;
            final int lang = li;
            out = new File(base, Lang.CODES[li]);
            int n;
            try (java.io.FileInputStream in = new java.io.FileInputStream(new File(assets, "lang/" + Lang.CODES[li] + ".txt"))) {
                n = Lang.load(li, in);
            }
            System.out.println("LANG " + Lang.CODES[li] + " " + n + " texts");
            langShrunk.clear();

            langStill(lang, "home", MFilmOverlayView.SCREEN_HOME, null);
            langStill(lang, "home-nofilm", MFilmOverlayView.SCREEN_HOME, m -> m.storeState.activeRoll = null);
            langStill(lang, "home-full", MFilmOverlayView.SCREEN_HOME, m -> m.storeState.activeRoll = roll(12, "portra400", 36, false));
            langStill(lang, "home-last", MFilmOverlayView.SCREEN_HOME, m -> {
                m.storeState.activeRoll = roll(12, "portra400", 34, false);
                m.homeCursor = 3;
                m.jpegOnly = true;
            });
            for (int g = 0; g < 5; g++) {
                final int group = g;
                langStill(lang, "shelf-" + g, MFilmOverlayView.SCREEN_SHELF, m -> {
                    m.groupIndex = group;
                    m.visibleFilms = group == 0 ? app.mfilm.sony.roll.Favorites.films(m.storeState.favorites)
                            : FilmCatalog.forGroup(group - 1);
                    m.filmCursor = Math.min(group, m.visibleFilms.size() - 1);
                    if (group == 1) m.shelfNote = Lang.f("{0} starred ({1} of {2})", "HP5 Plus 400", 3, 5);
                    if (group == 2) {
                        m.shelfNote = Lang.f("Favorites are full ({0}): unstar one first", 5);
                        m.shelfNoteWarn = true;
                    }
                    if (group == 3) m.shelfNote = Lang.f("{0} unstarred", "Kodak Portra 400");
                    if (group == 4) m.shelfNote = Lang.t("Card low (<100 MB): cannot start a roll");
                });
            }
            langStill(lang, "shelf-fav-empty", MFilmOverlayView.SCREEN_SHELF, m -> {
                m.storeState.favorites.clear();
                m.groupIndex = 0;
                m.visibleFilms = new ArrayList<>();
                m.shelfNote = Lang.t("Pick a film on another shelf first");
            });
            langStill(lang, "roll", MFilmOverlayView.SCREEN_ROLL, null);
            langStill(lang, "roll-jpeg", MFilmOverlayView.SCREEN_ROLL, m -> m.jpegOnly = true);
            langStill(lang, "roll-sheet", MFilmOverlayView.SCREEN_ROLL, m -> m.sheetOpen = true);
            langStill(lang, "roll-sheet-full", MFilmOverlayView.SCREEN_ROLL, m -> {
                m.storeState.activeRoll = roll(12, "portra400", 36, false);
                m.sheetOpen = true;
                m.sheetThenLoad = true;
            });
            langStill(lang, "roll-none", MFilmOverlayView.SCREEN_ROLL, m -> m.storeState.activeRoll = null);
            for (int row = 0; row < Settings.ROWS; row++) {
                final int r = row;
                langStill(lang, String.format("settings-%02d", row), MFilmOverlayView.SCREEN_SETTINGS, m -> {
                    m.settingsCursor = r;
                    m.settingsTop = Math.max(0, Math.min(r - 3, Settings.ROWS - MFilmOverlayView.SETTINGS_VISIBLE));
                    m.uiPerf = "UI 38 fps · 11 ms";
                    // the other choice of each row in half of the pictures
                    if (r % 2 == 1) for (int k = 0; k < Settings.ROWS; k++) {
                        if (k != Settings.LANGUAGE && k != Settings.SCREEN && Settings.CHOICES[k] != null
                                && Settings.CHOICES[k].length > 1) Settings.set(m.storeState, k, 1);
                    }
                });
            }
            for (int i = 0; i < 5; i++) {
                final int style = i;
                langStill(lang, "hud-" + i, MFilmOverlayView.SCREEN_SHOOTING, m -> {
                    Settings.set(m.storeState, Settings.HUD, style);
                    m.expPill = style == Settings.HUD_OFF;
                    m.flashMode = "on";
                    m.flashUp = true;
                    if (style == 1) {
                        m.bannerText = Lang.f("REWOUND ROLL {0} ({1} FRAMES) - READY FOR THE DARKROOM", "012", 36);
                    } else if (style == 2) {
                        m.bannerText = Lang.t("ISO IS LOCKED TO THE FILM (SETTINGS > FILM ISO)");
                        m.bannerKind = MFilmOverlayView.BANNER_WARN;
                    } else if (style == 3) {
                        m.bannerText = Lang.f("{0}: NOT SET BY HAND IN {1}", Lang.t("SHUTTER"), "A");
                    } else if (style == 4) {
                        m.bannerText = Lang.f("SHOT INTERRUPTED - COULD NOT SAVE FRAME: {0}", "DSC05541.ARW");
                        m.bannerKind = MFilmOverlayView.BANNER_WARN;
                    }
                });
            }
            langStill(lang, "hud-saving", MFilmOverlayView.SCREEN_SHOOTING, m -> m.saving = true);
            langStill(lang, "hud-full", MFilmOverlayView.SCREEN_SHOOTING, m -> m.storeState.activeRoll = roll(12, "portra400", 36, false));
            langStill(lang, "hud-cardlow", MFilmOverlayView.SCREEN_SHOOTING, m -> m.cardFreeMb = 50);
            langStill(lang, "hud-jpeg", MFilmOverlayView.SCREEN_SHOOTING, m -> {
                m.jpegOnly = true;
                m.clockUnset = true;
            });
            langStill(lang, "hud-demo", MFilmOverlayView.SCREEN_SHOOTING, m -> m.demoMode = true);
            langStill(lang, "hud-drive", MFilmOverlayView.SCREEN_SHOOTING, m -> m.driveNotSingle = true);
            langStill(lang, "hud-afmove", MFilmOverlayView.SCREEN_SHOOTING, m -> {
                m.afShown = true;
                m.afMoving = true;
            });
            langStill(lang, "settings-afpoint", MFilmOverlayView.SCREEN_SETTINGS, m -> {
                m.settingsCursor = Settings.AF_POINT;
                m.settingsTop = Settings.AF_POINT - 5;
            });
            String[] banners = {
                Lang.f("SAVED {0}", "DSC05541.ARW") + " (" + Lang.t("JPEG ONLY! SET RAW+JPG") + ")",
                Lang.t("CAMERA CLOCK NOT SET - CHECK DATE/TIME"),
                Lang.f("ROLL COMPLETE ({0}/{1}) - PRESS ENTER", 36, 36),
                Lang.t("CARD LOW (<100 MB) - CANNOT SHOOT"),
                Lang.t("NO CAMERA CONTROL IN DEMO MODE"),
                Lang.t("WAIT: SAVING FRAME TO CARD"),
                Lang.f("RESUMED ROLL {0} ({1}/{2})", "012", 14, 36),
                Lang.t("APERTURE: SET ON THE LENS"),
                Lang.f("VIEWFINDER: {0}", Lang.up(Lang.t("Rangefinder"))),
                Lang.t("CHECKING LAST SHOT - WAIT"),
                Lang.t("SHOT INTERRUPTED - CHECK LAST FRAME"),
                Lang.f("LOADED ROLL {0}", "013"),
                Lang.f("MODE: {0}", Lang.t("MANUAL")),
                Lang.t("PREPARING CARD - TRY AGAIN"),
                Lang.t("CARD LOW (<100 MB): CANNOT START ROLL"),
            };
            for (int i = 0; i < banners.length; i++) {
                final String b = banners[i];
                final int k = i;
                langStill(lang, String.format("banner-%02d", i), MFilmOverlayView.SCREEN_SHOOTING, m -> {
                    m.bannerText = b;
                    m.bannerKind = k % 2 == 0 ? MFilmOverlayView.BANNER_INFO : MFilmOverlayView.BANNER_WARN;
                    Settings.set(m.storeState, Settings.HUD, Settings.HUD_CLEAN);
                });
            }

            // the darkroom, with its texts made as DarkroomController makes them
            java.util.function.Supplier<ArrayList<MFilmOverlayView.DarkRoll>> rolls = () -> {
                ArrayList<MFilmOverlayView.DarkRoll> l = darkRolls();
                for (MFilmOverlayView.DarkRoll d : l) {
                    d.label = Lang.f("ROLL {0}", d.roll.rollId());
                    int shots = d.roll.frames.size();
                    d.meta = Lang.f("{0} frames", shots) + " · 2026-12-11";
                    d.status = d.statusKind == 0 ? Lang.t("TO DEVELOP")
                            : (d.statusKind == 1 ? Lang.f("{0}/{1} PRINTS", d.prints, shots) : Lang.t("DEVELOPED"));
                }
                MFilmOverlayView.DarkRoll in = new MFilmOverlayView.DarkRoll();
                in.roll = roll(12, "portra400", 14, false);
                in.film = FilmCatalog.byKey("portra400");
                in.label = Lang.f("ROLL {0}", "012") + " · " + Lang.t("IN THE CAMERA");
                in.name = in.film.name;
                in.meta = Lang.f("{0} of {1} frames shot", 14, 36);
                in.status = Lang.t("REWIND");
                in.statusKind = 4;
                l.add(0, in);
                l.get(3).status = Lang.t("NO RAW");
                l.get(3).statusKind = 3;
                return l;
            };
            String[] subs = {
                Lang.f("{0} rolls to develop", 4),
                Lang.f("Develop Roll {0} again, replacing its {1} prints? Press MOVIE once more", "010", 24),
                Lang.f("Rewind Roll {0} now, with {1} of {2} frames shot? Press ENTER once more", "012", 14, 36),
                Lang.f("ENTER rewinds Roll {0} so it can be developed", "012"),
                Lang.f("Roll {0} was shot as JPEG only: there is no RAW to develop", "009"),
                Lang.f("The card is almost full: free {0} MB to develop a roll", 420),
                Lang.t("The roll cannot be rewound just now: try again in a moment"),
                Lang.f("No prints of Roll {0} yet: ENTER develops it", "011"),
                Lang.t("The battery is too low to develop a roll"),
                Lang.t("Every finished roll is developed"),
            };
            for (int i = 0; i < subs.length; i++) {
                final String sub = subs[i];
                final int k = i;
                langStill(lang, String.format("dark-%02d", i), MFilmOverlayView.SCREEN_DARK, m -> {
                    m.darkRolls = rolls.get();
                    m.darkCursor = k % 4;
                    m.dDarkSub = sub;
                });
            }
            langStill(lang, "dark-empty", MFilmOverlayView.SCREEN_DARK, m -> {
                m.darkRolls = new ArrayList<>();
                m.dDarkSub = Lang.t("Develop a finished roll into prints, here in the camera");
            });
            {
                MFilmOverlayView.UiModel m = model();
                m.screen = MFilmOverlayView.SCREEN_DARK;
                Settings.set(m.storeState, Settings.LANGUAGE, lang + 1);
                m.darkRolls = rolls.get();
                m.dDarkSub = Lang.f("Rewinding Roll {0}...", "012");
                MFilmOverlayView v = view(m, true);
                v.refresh();
                idle(1500);
                shot(v);
                m.rewinding = true;
                v.refresh();
                shot(v);
                idle(500);
                save(shot(v), "dark-rewind");
            }
            String title = Lang.f("DEVELOPING ROLL {0}", "011") + " · KODAK PORTRA 400";
            langStill(lang, "develop", MFilmOverlayView.SCREEN_DEVELOP, m -> {
                m.dDevTitle = title;
                m.dDevFrame = Lang.f("Frame {0} of {1}", 7, 36);
                m.dDevStage = Lang.t("In the developer") + " · " + Lang.f("about {0} min left", 16);
                m.devPermille = 185;
                m.devPreview = Dither.picture(px, size[0], size[1], pw, ph, true, true);
            });
            langStill(lang, "develop-read", MFilmOverlayView.SCREEN_DEVELOP, m -> {
                m.dDevTitle = title;
                m.dDevFrame = Lang.f("Frame {0} of {1}", 36, 36);
                m.dDevStage = Lang.t("Reading the negative") + " · " + Lang.t("about a minute left");
                m.devPermille = 985;
                m.devStopping = true;
            });
            langStill(lang, "develop-mix", MFilmOverlayView.SCREEN_DEVELOP, m -> {
                m.dDevTitle = title;
                m.dDevFrame = Lang.f("Roll {0}", "011");
                m.dDevStage = Lang.t("Mixing the chemistry");
            });
            langStill(lang, "develop-done", MFilmOverlayView.SCREEN_DEVELOP, m -> {
                m.dDevTitle = title;
                m.dDevFrame = Lang.f("{0} prints", 36);
                m.dDevStage = Lang.f("In {0} on the card", "MFILM/ROLL011") + " · " + Lang.f("{0} failed (see MFILM.LOG)", 2);
                m.devPermille = 1000;
                m.devDone = true;
                m.devPreview = Dither.picture(px, size[0], size[1], pw, ph, false, true);
            });
            langStill(lang, "develop-stopped", MFilmOverlayView.SCREEN_DEVELOP, m -> {
                m.dDevTitle = title;
                m.dDevFrame = Lang.t("Stopped");
                m.dDevStage = Lang.f("{0} of {1} prints so far · develop the roll again for the rest", 20, 36);
                m.devPermille = 560;
                m.devDone = true;
            });
            langStill(lang, "develop-error", MFilmOverlayView.SCREEN_DEVELOP, m -> {
                m.dDevTitle = title;
                m.dDevFrame = Lang.t("Stopped");
                m.dDevStage = Lang.t("No colour table for this film in the app") + " · "
                        + Lang.f("{0} of {1} prints are on the card", 20, 36);
                m.devPermille = 560;
                m.devDone = true;
                m.devError = true;
            });
            langStill(lang, "print", MFilmOverlayView.SCREEN_PRINTS, m -> {
                m.printBmp = Dither.picture(px, size[0], size[1], fw, fh, false, true);
                m.dPrintLeft = "7 / 36";
                m.dPrintMid = Lang.f("Roll {0}", "011") + " · Kodak Portra 400 · R011_F07.JPG";
                m.dPrintRight = Lang.t("ENTER Zoom");
            });
            langStill(lang, "print-busy", MFilmOverlayView.SCREEN_PRINTS, m -> {
                m.printBusy = true;
                m.dPrintMsg = Lang.t("Bringing up the print...");
                m.dPrintLeft = "7 / 36";
                m.dPrintRight = Lang.f("Zoom {0}x", 2);
            });
            langStill(lang, "print-nomem", MFilmOverlayView.SCREEN_PRINTS, m -> {
                m.dPrintMsg = Lang.t("Not enough memory to show this print");
                m.dPrintLeft = "7 / 36";
            });
            langStill(lang, "support", MFilmOverlayView.SCREEN_SUPPORT, null);
            {
                MFilmOverlayView.UiModel m = model();
                m.storeState.activeRoll = null;
                m.screen = MFilmOverlayView.SCREEN_SHELF;
                Settings.set(m.storeState, Settings.LANGUAGE, lang + 1);
                MFilmOverlayView v = view(m, true);
                v.refresh();
                idle(1500);
                shot(v);
                m.loading = true;
                m.loadFilm = FilmCatalog.byKey("portra400");
                m.dLoadName = "KODAK Portra 400";
                m.dLoadSub = "ISO 400 \u00b7 C-41 \u00b7 " + Lang.f("{0} exposures", 36);
                v.refresh();
                shot(v);
                String[] at = {"load-1", "load-2", "load-3", "load-4", "load-5"};
                int[] wait = {250, 550, 300, 300, 500};
                for (int i = 0; i < at.length; i++) {
                    idle(wait[i]);
                    save(shot(v), at[i]);
                }
            }
            {
                MFilmOverlayView.UiModel m = model();
                m.screen = MFilmOverlayView.SCREEN_ROLL;
                Settings.set(m.storeState, Settings.LANGUAGE, lang + 1);
                MFilmOverlayView v = view(m, true);
                v.refresh();
                idle(1500);
                shot(v);
                m.rewinding = true;
                v.refresh();
                shot(v);
                idle(700);
                save(shot(v), "rewind-1");
                idle(900);
                save(shot(v), "rewind-2");
            }
            // the smallest first: under about 0.8 a text reads as cramped and wants a shorter translation
            for (java.util.Map.Entry<String, String> e : langShrunk.entrySet()) {
                System.out.println("SHRUNK " + Lang.CODES[li] + " " + e.getKey().replace("\n", " / ") + "   [" + e.getValue() + "]");
            }
        }
        out = base;
        Lang.useEnglish();
    }
}
