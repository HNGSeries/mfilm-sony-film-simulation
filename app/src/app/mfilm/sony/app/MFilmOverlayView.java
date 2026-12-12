package app.mfilm.sony.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.List;
import java.util.Locale;

import app.mfilm.sony.roll.ExposureModel;
import app.mfilm.sony.roll.FilmCatalog;
import app.mfilm.sony.roll.RollLog;
import app.mfilm.sony.roll.RollStore;

/**
 * M-Film 0.3.4 "Film OS" Canvas UI (Mina's ui-spec-0.3.1.md + 0.3.2 canister/motion + 0.3.3 smoothness pass
 * + 0.3.4 Barlow type and cached layers).
 *
 * Draws on an 854x480 logical canvas scaled to the 640x480 framebuffer, which the A5000 stretches onto its
 * 16:9 LCD, so shapes come out square. Every Paint, Path, RectF, Matrix and gradient is created once in the
 * constructor. All text that needs formatting is built in {@link UiModel#refreshDerived()} (called
 * from {@link #refresh()}), never inside onDraw.
 *
 * Motion: API 10 has no ValueAnimator, so {@link #refresh()} notes what changed and stamps a start time;
 * onDraw eases from SystemClock.uptimeMillis() and re-posts itself only while some animation is still running.
 * Nothing animates while the camera is saving.
 *
 * 0.3.3 smoothness: frames are paced to {@link #FRAME_MS} minus the draw time (not draw + delay), each animation
 * declares the area it touches so only that rectangle is redrawn, text sizes stay on whole pixels and the canvas
 * is never rotated/scaled for text (keeps Skia's glyph cache warm), and the shelf carries its leftover offset
 * between fast presses instead of snapping back.
 *
 * 0.3.4 looks and speed, after the Magic Lantern Film OS:
 * - Type is Barlow (Medium, SemiBold, Condensed SemiBold; SIL OFL, app/assets/fonts), the face the ML build uses,
 *   instead of the Android 2.3 system font. If an asset fails to load the system font is used and the log says so.
 * - Each menu screen is split in two layers. The parts that only change when the model changes (top bar, cards,
 *   hints, tab labels, the shelf glow...) are painted once into a screen-sized Bitmap; every frame copies that
 *   Bitmap and draws only the moving parts on top. The Bitmap is repainted only when its inputs change
 *   ({@link #bgKey()}), so a cursor press does not repaint it.
 * - Shelf canisters are painted once per film and size into small sprite Bitmaps and copied (scaled while they
 *   slide) instead of re-tracing paths, gradients and label text for 7 canisters every frame.
 * - Small all-caps labels are letter-spaced like the ML screens.
 * - The static layer is RGB_565 and gradients are painted with dithering: the A5000 shows 16-bit colour, and the
 *   faint shelf glow banded into red/green rings in the first 0.3.4 build.
 * If a Bitmap cannot be allocated the screen is drawn the 0.3.3 way (everything, every frame).
 */
final class MFilmOverlayView extends View {
    static final int SCREEN_HOME = 0;
    static final int SCREEN_SHELF = 1;
    static final int SCREEN_ROLL = 2;
    static final int SCREEN_SETTINGS = 3;
    static final int SCREEN_SHOOTING = 4;

    static final int HOME_HERO = 0;
    static final int HOME_CHANGE = 1;
    static final int HOME_SETTINGS = 2;
    static final int HOME_EXIT = 3;

    static final int SETTINGS_ROWS = 5;
    static final int SETTINGS_HUD = 0;
    static final int SETTINGS_MODE = 1;

    static final int BANNER_INFO = 0;
    static final int BANNER_WARN = 1;
    static final int BANNER_AMBER = 2;

    private static final float W = 854f;
    private static final float H = 480f;

    // Design tokens (ui-spec-0.3.1 section 2)
    private static final int C_BG = 0xFF0B0B0A;
    private static final int C_PANEL = 0xFF141413;
    private static final int C_PANEL_HI = 0xFF1C1B19;
    private static final int C_LINE = 0xFF2B2A27;
    private static final int C_LINE_STRONG = 0xFF3D3B37;
    private static final int C_TEXT = 0xFFECE8E1;
    private static final int C_TEXT2 = 0xFFB0A99F;
    private static final int C_TEXT3 = 0xFF7A756E;
    private static final int C_AMBER = 0xFFECA834;
    private static final int C_AMBER_DIM = 0xFF9C6E20;
    private static final int C_RED = 0xFFE0442F;
    private static final int C_DIMMED = 0xFF5C5852;
    private static final int C_KEYCAP = 0xFF4A4742;
    private static final int C_HUD_BAR = 0xE60B0B0A;
    private static final int C_SHEET = 0xFF161615;
    private static final int C_SCRIM = 0x99000000;
    private static final int C_EXP_CHIP = 0xFF221B0F;
    private static final int C_ROLL_PILL = 0xFF1A1918;
    private static final int C_SPOOL = 0xFF2C2B29;
    private static final int C_LEADER = 0xFF3A2F26;
    private static final int C_SLOT_EMPTY = 0xFF2A2926;
    private static final int C_DIAL_INNER = 0xFF181817;
    private static final int C_LABEL_BAND = 0xE6141413;

    private static final char UP = '▲';
    private static final char DOWN = '▼';
    private static final char LEFT = '◄';
    private static final char RIGHT = '►';

    static final String[] NUM = new String[100];

    static {
        for (int i = 0; i < NUM.length; i++) NUM[i] = Integer.toString(i);
    }

    private static final String[] SLOT_NAMES = {"SS", "F", "ISO", "EV"};
    private static final String[] SETTINGS_LABELS = {
        "Viewfinder HUD", "Shooting Mode", "Storage Quality", "Memory & Card", "About"
    };
    // Shelf carousel slots k = -3..3 (index k + 3); the two outer slots sit off-screen for the slide.
    // Values are the canister body width u; a 135 cartridge drawn by drawCanister is about 2u tall.
    private static final float[] CAR_CX = {-40f, 120f, 262f, 427f, 592f, 734f, 894f};
    private static final float[] CAR_U = {34f, 46f, 62f, 86f, 62f, 46f, 34f};
    private static final float[] CAR_DIM = {255f, 166f, 89f, 0f, 89f, 166f, 255f};
    private static final float SHELF_FLOOR = 266f;
    static final int CAR_SLOTS = 7;

    // Canister sprite sizes: the distinct CAR_U slot widths, largest first. A canister of width u is copied from
    // the smallest sprite that is at least u wide, so a canister at rest is copied 1:1.
    private static final float[] SPRITE_U = {86f, 62f, 46f, 34f};
    private static final int SPRITE_SLOTS = 24;
    /** Margin (logical px) around a canister sprite for anti-aliased edges. */
    private static final float SPRITE_PAD = 2f;
    private static final int DIM_STEPS = 32;

    // Which parts of a screen a draw pass paints.
    private static final int LAYER_ALL = 0;
    private static final int LAYER_BG = 1;
    private static final int LAYER_FG = 2;

    /** Target frame period. The next frame is posted FRAME_MS after the previous one started, not after it ended. */
    private static final int FRAME_MS = 16;
    /** Furthest the shelf may lag behind its cursor (in slots) when keys or the dial are pressed quickly. */
    private static final float SHELF_MAX_LAG = 1.35f;

    /** Number of rows on HOME for the current state. */
    static int homeItemCount(UiModel m) {
        return hasRoll(m) ? 4 : 3;
    }

    /** HOME_* id of row i (Change film only exists while a roll is loaded). */
    static int homeItem(UiModel m, int i) {
        if (hasRoll(m)) return i;
        return i == 0 ? HOME_HERO : (i == 1 ? HOME_SETTINGS : HOME_EXIT);
    }

    static boolean hasRoll(UiModel m) {
        return m.storeState != null && m.storeState.activeRoll != null;
    }

    static final class UiModel {
        int screen = SCREEN_SHELF;
        int homeCursor = 0;

        // Shelf
        int groupIndex = 0; // 0 = ALL, 1..4 = FilmCatalog groups 0..3
        List<FilmCatalog.Film> visibleFilms;
        int filmCursor = 0;
        int expCursor = 2; // 36

        // Roll sheet
        boolean sheetOpen;
        boolean sheetThenLoad;

        int settingsCursor = 0;

        // Exposure (mirrors SonyCameraController)
        boolean exposureLive;
        int expMode = ExposureModel.MODE_UNKNOWN;
        int focusSlot = ExposureModel.SLOT_NONE;
        boolean apertureKnown;
        int ssNum;
        int ssDen;
        int apertureX100;
        int iso = -1;
        int ev;
        boolean badgeFlash;
        boolean expPill;

        RollStore.State storeState;
        boolean demoMode;
        boolean saving;
        boolean jpegOnly;
        boolean clockUnset;
        String storageFmt = "rawjpeg";
        int batteryPct = -1;
        long cardFreeMb = -1;
        String heapText = "";
        String heapShort = "";
        String versionText = "";
        String uiPerf = "";
        String bannerText = null;
        int bannerKind = BANNER_INFO;

        // ---- Derived text (built in refreshDerived, read-only in onDraw)
        String dCard = "CARD?";
        String dBatt = "--%";
        String dPill;
        boolean dPillRed;
        FilmCatalog.Film dRollFilm;
        String dRollName = "";
        String dRollLabel = "";
        String dHomeStatus = "";
        boolean dHomeStatusRed;
        String dHeroTitle = "Load film";
        String dHeroSub = "Choose a stock and start shooting";
        String dShelfName = "";
        String dShelfBrand = "";
        String dShelfDesc = "";
        String dIsoVal = "";
        String dProcVal = "";
        String dExpVal = "";
        final FilmCatalog.Film[] dCanFilm = new FilmCatalog.Film[CAR_SLOTS];
        String dRollMeta = "";
        String dRollQuality = "";
        boolean dRollQualityRed;
        final String[] dFrameNo = new String[4];
        final String[] dFrameFile = new String[4];
        final String[] dFrameInfo = new String[4];
        int dFrameCount;
        String dSheetTitle = "";
        String dSheetBody = "";
        String dSheetAction = "";
        String dHudValue = "";
        String dModeValue = "";
        String dStorageValue = "";
        boolean dStorageRed;
        String dMemValue = "";
        String dAbout = "";
        String dModeLetter = "-";
        final String[] dSlot = {"--", "f/--", "ISO --", "±0.0"};
        String dCount = "0";
        String dTotal = "/36";
        String dHudFilm = "";
        String dShortFilm = "";
        String dAlertLong;
        String dAlertShort;
        boolean dAlertRed;

        void refreshDerived() {
            dCard = cardFreeMb >= 1024 ? String.format(Locale.US, "%.1fGB", cardFreeMb / 1024.0)
                    : (cardFreeMb >= 0 ? (cardFreeMb + "MB") : "CARD?");
            dBatt = batteryPct >= 0 ? (batteryPct + "%") : "--%";
            boolean cardLow = cardFreeMb >= 0 && cardFreeMb < 100;
            String storage = storageLabel(storageFmt);

            RollLog r = storeState != null ? storeState.activeRoll : null;
            dRollFilm = r != null ? FilmCatalog.byKey(r.filmKey) : null;
            if (r != null) {
                boolean full = r.isFull();
                dRollName = dRollFilm != null ? dRollFilm.name : r.filmKey;
                dShortFilm = shortLabel(dRollName);
                dHudFilm = (dRollFilm != null ? dRollFilm.displayName() : r.filmKey).toUpperCase(Locale.US);
                dRollLabel = "ROLL " + r.rollId();
                if (jpegOnly) {
                    dPill = "JPEG ONLY!";
                    dPillRed = true;
                } else if (full) {
                    dPill = "END OF ROLL";
                    dPillRed = true;
                } else {
                    dPill = dShortFilm + " " + r.shotCount() + "/" + r.exposures;
                    dPillRed = false;
                }
                dHomeStatusRed = full;
                dHomeStatus = full ? "End of roll · rewind to load"
                        : (r.shotCount() + " shot · " + r.remainingCount() + " left");
                if (full) {
                    dHeroTitle = "Finish Roll " + r.rollId();
                    dHeroSub = r.shotCount() + " of " + r.exposures + " · rewind to load next";
                } else {
                    dHeroTitle = dRollName + " · " + r.shotCount() + " of " + r.exposures;
                    dHeroSub = r.remainingCount() + " left · last frames · rewind roll";
                }
                String group = dRollFilm != null && dRollFilm.group >= 0 && dRollFilm.group + 1 < FilmCatalog.GROUP_NAMES.length
                        ? FilmCatalog.GROUP_NAMES[dRollFilm.group + 1] : "FILM";
                dRollMeta = group + " · ISO " + (dRollFilm != null ? dRollFilm.iso : 0)
                        + " · " + r.exposures + " exposures";
                dRollQualityRed = jpegOnly;
                dRollQuality = (jpegOnly ? "JPEG ONLY!" : storage) + " · " + freeText(cardFreeMb);
                int n = r.frames.size();
                dFrameCount = Math.min(4, n);
                for (int i = 0; i < dFrameCount; i++) {
                    RollLog.Frame f = r.frames.get(n - 1 - i);
                    dFrameNo[i] = "#" + f.no;
                    dFrameFile[i] = f.filename;
                    String fs = f.fstop != null ? f.fstop : "";
                    dFrameInfo[i] = f.jpegOnly ? (fs.length() > 0 ? fs + " [JPG]" : "[JPG]") : fs;
                }
                dSheetTitle = full ? ("Roll " + r.rollId() + " is finished") : ("Rewind Roll " + r.rollId() + "?");
                dSheetBody = "Closes " + RollLog.fileNameFor(r.rollNumber) + " for Darkrooms. Photos in DCIM stay untouched.";
                dSheetAction = sheetThenLoad ? "Rewind & Load" : "Rewind & New Roll";
                int shot = r.shotCount();
                dCount = shot < NUM.length ? NUM[shot] : Integer.toString(shot);
                dTotal = "/" + r.exposures;
            } else {
                dPill = null;
                dPillRed = false;
                dRollName = "";
                dShortFilm = "";
                dHudFilm = "";
                dRollLabel = "";
                dHomeStatus = "";
                dHomeStatusRed = false;
                dHeroTitle = "Load film";
                dHeroSub = "Choose a stock and start shooting";
                dRollMeta = "";
                dRollQuality = "";
                dFrameCount = 0;
                dCount = "0";
                dTotal = "/--";
            }

            // Shelf
            int nFilms = visibleFilms != null ? visibleFilms.size() : 0;
            if (nFilms > 0) {
                int cur = clamp(filmCursor, 0, nFilms - 1);
                FilmCatalog.Film f = visibleFilms.get(cur);
                dShelfBrand = f.brand;
                dShelfName = f.name;
                dShelfDesc = f.desc;
                dIsoVal = Integer.toString(f.iso);
                dProcVal = f.process;
                for (int k = -3; k <= 3; k++) {
                    int idx = cur + k;
                    if (nFilms >= 5) idx = (idx % nFilms + nFilms) % nFilms;
                    dCanFilm[k + 3] = (idx >= 0 && idx < nFilms) ? visibleFilms.get(idx) : null;
                }
            } else {
                dShelfBrand = "";
                dShelfName = "No films";
                dShelfDesc = "";
                dIsoVal = "";
                dProcVal = "";
                for (int k = 0; k < CAR_SLOTS; k++) dCanFilm[k] = null;
            }
            dExpVal = Integer.toString(RollStore.EXPOSURE_CHOICES[clamp(expCursor, 0, RollStore.EXPOSURE_CHOICES.length - 1)]);

            // Settings
            dHudValue = storeState != null && storeState.minimalHud ? "Minimal" : "Classic";
            dModeValue = (expMode >= ExposureModel.MODE_M && expMode <= ExposureModel.MODE_P)
                    ? (ExposureModel.MODE_LETTERS[expMode] + " · " + ExposureModel.MODE_NAMES[expMode]) : "--";
            dStorageRed = jpegOnly;
            dStorageValue = jpegOnly ? "JPEG ONLY!" : storage;
            dMemValue = "Heap " + heapShort + " · " + dCard;
            dAbout = uiPerf.length() > 0 ? versionText + " · " + uiPerf : "M-Film Sony " + versionText;

            // Shooting
            dModeLetter = ExposureModel.letter(expMode);
            dSlot[ExposureModel.SLOT_SS] = ExposureModel.formatShutter(ssNum, ssDen);
            dSlot[ExposureModel.SLOT_F] = ExposureModel.formatAperture(apertureX100);
            dSlot[ExposureModel.SLOT_ISO] = ExposureModel.formatIso(iso);
            dSlot[ExposureModel.SLOT_EV] = ExposureModel.formatEv(ev);

            dAlertRed = true;
            if (saving) {
                dAlertLong = "SAVING... DO NOT POWER OFF";
                dAlertShort = dAlertLong;
            } else if (jpegOnly) {
                dAlertLong = "JPEG ONLY! SET RAW+JPG";
                dAlertShort = "JPEG ONLY!";
            } else if (cardLow) {
                dAlertLong = "CARD LOW (<100 MB)";
                dAlertShort = "CARD LOW!";
            } else if (r != null && r.isFull()) {
                dAlertLong = "ROLL COMPLETE - PRESS CTR";
                dAlertShort = "ROLL COMPLETE (CTR)";
                dAlertRed = false;
            } else {
                dAlertLong = null;
                dAlertShort = null;
            }
        }

        private static String storageLabel(String fmt) {
            if (fmt == null) return "RAW+JPG";
            String f = fmt.toLowerCase(Locale.US);
            if (f.equals("rawjpeg")) return "RAW+JPG";
            if (f.equals("raw")) return "RAW";
            return fmt.toUpperCase(Locale.US);
        }

        private static String freeText(long mb) {
            if (mb >= 1024) return String.format(Locale.US, "%.1f GB free", mb / 1024.0);
            if (mb >= 0) return mb + " MB free";
            return "card ?";
        }

        /** "HP5 Plus 400" -> "HP5", "Portra 400" -> "Portra 400" (names up to 10 chars stay whole). */
        private static String shortLabel(String name) {
            if (name == null) return "";
            if (name.length() <= 10) return name;
            int sp = name.indexOf(' ');
            return sp > 0 ? name.substring(0, sp) : name.substring(0, 10);
        }
    }

    private static final class HintSet {
        final char[][] keys;
        final String[] labels;

        HintSet(String[] pairs) {
            int n = pairs.length / 2;
            keys = new char[n][];
            labels = new String[n];
            for (int i = 0; i < n; i++) {
                keys[i] = pairs[2 * i].toCharArray();
                labels[i] = pairs[2 * i + 1];
            }
        }
    }

    private final UiModel m;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint previewSky = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final Path hexPath = new Path();
    private final Path pointerPath = new Path();
    private final Matrix matrix = new Matrix();
    private final LinearGradient metalGrad;
    private final LinearGradient cylGrad;
    private final char[] oneChar = new char[1];
    private final char[] digits = new char[8];
    private final RectF rect2 = new RectF();
    private final Path sil = new Path();
    private final float[] carP = new float[CAR_SLOTS];
    private final int[] carOrder = new int[CAR_SLOTS];
    /** Global alpha (0..255) applied by text() and the fill/stroke primitives, for fades. */
    private int gAlpha = 255;

    // ---- Type (Barlow from app/assets/fonts, system font if an asset is missing)
    private final Typeface fRegular;
    private final Typeface fBold;
    private final Typeface fCond;
    private final String fontState;

    // ---- Cached layers (UI thread only)
    /** What the current draw pass paints: LAYER_ALL (no cache), LAYER_BG (into bgBmp) or LAYER_FG (over it). */
    private int layer = LAYER_ALL;
    private Bitmap bgBmp;
    private Canvas bgCanvas;
    private boolean bgValid;
    private int bgKeyBuilt;
    private boolean cacheFailed;
    private final Paint bmpPaint = new Paint();
    private long stBgBuilds;
    // Canister sprites, least recently used slot is reused
    private final FilmCatalog.Film[] spFilm = new FilmCatalog.Film[SPRITE_SLOTS];
    private final int[] spSize = new int[SPRITE_SLOTS];
    private final Bitmap[] spBmp = new Bitmap[SPRITE_SLOTS];
    private final long[] spUsed = new long[SPRITE_SLOTS];
    private long spClock;
    private long stSprites;
    private final Paint spPaint = new Paint();
    /** Shelf depth dimming as a colour filter that blends a sprite toward the background, by DIM_STEPS levels. */
    private final PorterDuffColorFilter[] dimFilter = new PorterDuffColorFilter[DIM_STEPS + 1];
    private final RectF spDst = new RectF();

    // ---- Motion state (UI thread only; all times are SystemClock.uptimeMillis, 0 = idle)
    private long frameNow;
    private boolean animPending;
    private boolean freeze;
    // Area (logical 854x480 coords) that the running animations touch; only that part is redrawn next frame.
    private final RectF dirty = new RectF();
    private boolean dirtyAny;
    private boolean dirtyFull;
    private float shelfFrom;
    // Frame-time statistics of animated frames, logged on pause and shown in Settings > About.
    private long stFrames;
    private long stDrawNs;
    private long stMaxNs;
    private long stAnimMs;
    private long stBurstStart;
    private boolean stInBurst;
    private int pScreen = -1;
    private int pFilmCursor;
    private int pGroup;
    private int pHome;
    private int pSettings;
    private int pFocus = ExposureModel.SLOT_NONE;
    private int pMode = ExposureModel.MODE_UNKNOWN;
    private int pShot = -1;
    private int pRollNo = -1;
    private boolean pSheet;
    private boolean pPill;
    private String pBanner;
    private String pCount = "0";
    private long tScreen;
    private long tShelf;
    private long tTab;
    private long tHomeSel;
    private long tSetSel;
    private long tSheet;
    private long tBanner;
    private long tMode;
    private long tSlot;
    private long tPillIn;
    private long tPillOut;
    private long tCount;
    private int shelfDir = 1;
    private boolean homeSelValid;
    private float homeSelTop;
    private float homeSelBot;
    private float homeFromTop;
    private float homeFromBot;
    private boolean setSelValid;
    private float setSelY;
    private float setFromY;
    private boolean tabValid;
    private float tabX;
    private float tabFromX;
    private float slotShown = -1f;
    private float slotFrom = -1f;
    private String countFrom;
    private boolean countPending;

    private final HintSet hintsHome = new HintSet(new String[] {
        "" + UP + DOWN, "Select", "CTR", "Open", "PLAY", "Roll Log", "MENU/TRASH", "Camera"});
    private final HintSet hintsShelf = new HintSet(new String[] {
        "" + LEFT + RIGHT + "/DIAL", "Film", "" + UP + DOWN, "Shelf", "PLAY", "Exp 12/24/36", "CTR", "Load", "TRASH", "Back"});
    private final HintSet hintsShelfNoRoll = new HintSet(new String[] {
        "" + LEFT + RIGHT + "/DIAL", "Film", "" + UP + DOWN, "Shelf", "PLAY", "Exp 12/24/36", "CTR", "Load", "TRASH", "Home"});
    private final HintSet hintsRoll = new HintSet(new String[] {
        "CTR", "Rewind roll", "TRASH/MENU", "Back"});
    private final HintSet hintsSettings = new HintSet(new String[] {
        "" + UP + DOWN, "Select", "" + LEFT + RIGHT + "/CTR", "Change", "TRASH/MENU", "Back"});
    private final char[] keyCtr = "CTR".toCharArray();
    private final char[] keyTrash = "TRASH".toCharArray();

    MFilmOverlayView(Context ctx, UiModel model) {
        super(ctx);
        this.m = model;
        Typeface reg = loadFont(ctx, "fonts/Barlow-Medium.ttf");
        Typeface bold = loadFont(ctx, "fonts/Barlow-SemiBold.ttf");
        Typeface cond = loadFont(ctx, "fonts/BarlowCondensed-SemiBold.ttf");
        fontState = (reg != null && bold != null && cond != null) ? "Barlow"
                : ("system (missing:" + (reg == null ? " Medium" : "") + (bold == null ? " SemiBold" : "")
                        + (cond == null ? " Condensed" : "") + ")");
        fRegular = reg != null ? reg : Typeface.DEFAULT;
        fBold = bold != null ? bold : Typeface.DEFAULT_BOLD;
        fCond = cond != null ? cond : fBold;
        bmpPaint.setDither(true);
        spPaint.setDither(true);
        // gradients are dithered (the camera shows 16-bit colour: 32 levels of red/blue, 64 of green)
        glow.setDither(true);
        previewSky.setDither(true);
        shade.setDither(true);
        for (int i = 1; i <= DIM_STEPS; i++) {
            int a = Math.min(255, i * 256 / DIM_STEPS);
            dimFilter[i] = new PorterDuffColorFilter((a << 24) | (C_BG & 0x00FFFFFF), PorterDuff.Mode.SRC_ATOP);
        }
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        shade.setStyle(Paint.Style.FILL);
        glow.setStyle(Paint.Style.FILL);
        dashed.setStyle(Paint.Style.STROKE);
        dashed.setStrokeWidth(2f);
        dashed.setColor(C_LINE_STRONG);
        dashed.setPathEffect(new DashPathEffect(new float[] {8f, 6f}, 0f));

        metalGrad = new LinearGradient(0f, 0f, 1f, 0f,
                new int[] {0xFF555555, 0xFFBBBBBB, 0xFF444444}, new float[] {0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
        cylGrad = new LinearGradient(0f, 0f, 1f, 0f,
                new int[] {0x77000000, 0x10FFFFFF, 0x38FFFFFF, 0x00000000, 0x88000000},
                new float[] {0f, 0.18f, 0.32f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        glow.setShader(new RadialGradient(427f, 196f, 130f, 0x40ECA834, 0x00ECA834, Shader.TileMode.CLAMP));
        previewSky.setShader(new LinearGradient(0f, 164f, 0f, 320f, 0xFF3A4250, 0xFF1E1D1B, Shader.TileMode.CLAMP));

        // 18x18 hexagon mark centred at (33, 23)
        for (int i = 0; i < 6; i++) {
            double a = Math.toRadians(60 * i - 90);
            float x = 33f + (float) (9.5 * Math.cos(a));
            float y = 23f + (float) (9.5 * Math.sin(a));
            if (i == 0) hexPath.moveTo(x, y);
            else hexPath.lineTo(x, y);
        }
        hexPath.close();
        pointerPath.moveTo(212f, 84f);
        pointerPath.lineTo(228f, 84f);
        pointerPath.lineTo(220f, 98f);
        pointerPath.close();
    }

    private static Typeface loadFont(Context ctx, String asset) {
        try {
            return Typeface.createFromAsset(ctx.getAssets(), asset);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "Barlow", or which font assets failed to load (logged at launch). */
    String fontState() {
        return fontState;
    }

    /** Rebuilds derived strings and schedules a redraw (UI thread only). */
    void refresh() {
        if (m.screen == SCREEN_SETTINGS) m.uiPerf = perfShort();
        m.refreshDerived();
        // paint any canister sprite the next slide needs now, before its start time is stamped, so the
        // first frame of the slide is not the one that pays for it (that frame used to jump)
        if (m.screen == SCREEN_SHELF) prewarmSprites();
        noteChanges(SystemClock.uptimeMillis());
        if (bgValid && bgKey() != bgKeyBuilt) bgValid = false;
        invalidate();
    }

    /**
     * Hash of everything the cached background layer of the current screen shows. The layer is repainted only
     * when this changes, so the fields here must cover every value a LAYER_BG part reads.
     */
    private int bgKey() {
        int h = m.screen;
        h = 31 * h + hs(m.dPill);
        h = 31 * h + (m.dPillRed ? 1 : 0);
        h = 31 * h + hs(m.dCard);
        h = 31 * h + hs(m.dBatt);
        h = 31 * h + m.batteryPct;
        h = 31 * h + (hasRoll(m) ? 1 : 0);
        switch (m.screen) {
            case SCREEN_HOME:
                h = 31 * h + (m.dRollFilm != null ? m.dRollFilm.key.hashCode() : 0);
                h = 31 * h + hs(m.dRollLabel);
                h = 31 * h + hs(m.dRollName);
                h = 31 * h + hs(m.dHomeStatus);
                h = 31 * h + (m.dHomeStatusRed ? 1 : 0);
                break;
            case SCREEN_SHELF:
                h = 31 * h + m.groupIndex;
                break;
            case SCREEN_ROLL:
                h = 31 * h + hs(m.dRollLabel);
                h = 31 * h + hs(m.dRollName);
                h = 31 * h + hs(m.dRollMeta);
                h = 31 * h + hs(m.dRollQuality);
                h = 31 * h + (m.dRollQualityRed ? 1 : 0);
                h = 31 * h + m.dFrameCount;
                for (int i = 0; i < m.dFrameCount; i++) {
                    h = 31 * h + hs(m.dFrameNo[i]);
                    h = 31 * h + hs(m.dFrameFile[i]);
                    h = 31 * h + hs(m.dFrameInfo[i]);
                }
                h = 31 * h + (m.sheetOpen ? 1 : 0);
                break;
            case SCREEN_SETTINGS:
                h = 31 * h + (m.storeState != null && m.storeState.minimalHud ? 1 : 0);
                break;
            default:
                break;
        }
        return h;
    }

    private static int hs(String s) {
        return s != null ? s.hashCode() : 0;
    }

    /** False when the screen-sized layer Bitmap cannot be had (then everything is drawn every frame). */
    private boolean ensureBg(int w, int h) {
        if (cacheFailed) return false;
        if (bgBmp != null && bgBmp.getWidth() == w && bgBmp.getHeight() == h) return true;
        releaseBg();
        try {
            // 16-bit like the A5000's display path: gradients are dithered to 565 levels while they are painted
            // into it, so the glow and sky do not band into coloured rings, and copying it is a plain copy.
            bgBmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            bgCanvas = new Canvas(bgBmp);
            return true;
        } catch (OutOfMemoryError e) {
            cacheFailed = true;
            releaseBg();
            return false;
        }
    }

    private void releaseBg() {
        if (bgBmp != null) bgBmp.recycle();
        bgBmp = null;
        bgCanvas = null;
        bgValid = false;
    }

    /** Paints the static layer of the current screen into bgBmp. */
    private void buildBg(int w, int h) {
        Canvas bc = bgCanvas;
        bc.save();
        bc.scale(w / W, h / H);
        layer = LAYER_BG;
        gAlpha = 255;
        drawScreen(bc);
        layer = LAYER_ALL;
        bc.restore();
        bgKeyBuilt = bgKey();
        bgValid = true;
        stBgBuilds++;
    }

    private void drawScreen(Canvas c) {
        switch (m.screen) {
            case SCREEN_HOME:
                drawHome(c);
                break;
            case SCREEN_SHELF:
                drawShelf(c);
                break;
            case SCREEN_ROLL:
                drawRoll(c);
                break;
            case SCREEN_SETTINGS:
                drawSettings(c);
                break;
            case SCREEN_SHOOTING:
                drawShooting(c);
                break;
            default:
                break;
        }
    }

    private boolean bgPart() {
        return layer != LAYER_FG;
    }

    private boolean fgPart() {
        return layer != LAYER_BG;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        releaseSprites();
        bgValid = false;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        releaseBg();
        releaseSprites();
    }

    private void releaseSprites() {
        for (int i = 0; i < SPRITE_SLOTS; i++) {
            if (spBmp[i] != null) spBmp[i].recycle();
            spBmp[i] = null;
            spFilm[i] = null;
        }
    }

    /** Compares the model with the last refresh and stamps the start time of each animation it triggers. */
    private void noteChanges(long now) {
        RollLog r = m.storeState != null ? m.storeState.activeRoll : null;
        int shot = r != null ? r.shotCount() : -1;
        int rollNo = r != null ? r.rollNumber : -1;
        int nFilms = m.visibleFilms != null ? m.visibleFilms.size() : 0;

        if (m.screen != pScreen) {
            tScreen = m.screen == SCREEN_SHOOTING ? 0L : now;
            tShelf = 0L;
            tTab = 0L;
            tHomeSel = 0L;
            tSetSel = 0L;
            tSheet = 0L;
            tSlot = 0L;
            tPillIn = 0L;
            tPillOut = 0L;
            tCount = 0L;
            countPending = false;
            homeSelValid = false;
            setSelValid = false;
            tabValid = false;
            slotShown = -1f;
        } else if (m.screen == SCREEN_SHELF) {
            if (m.groupIndex != pGroup) {
                shelfDir = wrapDir(m.groupIndex - pGroup, FilmCatalog.GROUP_NAMES.length);
                shelfFrom = shelfDir;
                tShelf = now;
                if (tabValid) {
                    tabFromX = tabX;
                    tTab = now;
                }
            } else if (m.filmCursor != pFilmCursor && nFilms > 0) {
                shelfDir = nFilms >= 5 ? wrapDir(m.filmCursor - pFilmCursor, nFilms)
                        : (m.filmCursor > pFilmCursor ? 1 : -1);
                // keep moving from where the carousel is now instead of snapping back a slot
                float lag = shelfOffsetAt(now) + shelfDir;
                shelfFrom = Math.max(-SHELF_MAX_LAG, Math.min(SHELF_MAX_LAG, lag));
                tShelf = now;
            }
        } else if (m.screen == SCREEN_HOME) {
            if (m.homeCursor != pHome && homeSelValid) {
                homeFromTop = homeSelTop;
                homeFromBot = homeSelBot;
                tHomeSel = now;
            }
        } else if (m.screen == SCREEN_SETTINGS) {
            if (m.settingsCursor != pSettings && setSelValid) {
                setFromY = setSelY;
                tSetSel = now;
            }
        } else if (m.screen == SCREEN_ROLL) {
            if (m.sheetOpen && !pSheet) tSheet = now;
        } else if (m.screen == SCREEN_SHOOTING) {
            if (m.bannerText != null && !m.bannerText.equals(pBanner)) tBanner = now;
            if (m.expMode != pMode && pMode != ExposureModel.MODE_UNKNOWN) tMode = now;
            if (m.focusSlot != pFocus) {
                slotFrom = slotShown;
                tSlot = now;
            }
            if (m.expPill && !pPill) {
                tPillIn = now;
                tPillOut = 0L;
            } else if (!m.expPill && pPill) {
                tPillOut = now;
            }
            if (rollNo == pRollNo && shot > pShot && pShot >= 0) {
                countFrom = pCount;
                countPending = true;
            }
        }
        // A frame counted while the camera saves rolls over once saving has finished.
        if (countPending && !m.saving && m.screen == SCREEN_SHOOTING) {
            tCount = now;
            countPending = false;
        }

        pScreen = m.screen;
        pFilmCursor = m.filmCursor;
        pGroup = m.groupIndex;
        pHome = m.homeCursor;
        pSettings = m.settingsCursor;
        pFocus = m.focusSlot;
        pMode = m.expMode;
        pShot = shot;
        pRollNo = rollNo;
        pSheet = m.sheetOpen;
        pPill = m.expPill;
        pBanner = m.bannerText;
        pCount = m.dCount;
    }

    private static int wrapDir(int d, int n) {
        if (n > 1) {
            if (d > n / 2) d -= n;
            else if (d < -n / 2) d += n;
        }
        return d >= 0 ? 1 : -1;
    }

    private static final int SHELF_MS = 280;

    /** Carousel offset (slots) shown at time t: eases from shelfFrom to 0 over SHELF_MS. */
    private float shelfOffsetAt(long t) {
        if (tShelf == 0L) return 0f;
        long d = t - tShelf;
        if (d >= SHELF_MS) return 0f;
        float p = d <= 0L ? 0f : (float) d / (float) SHELF_MS;
        return shelfFrom * (1f - easeOut(p));
    }

    /** Marks a logical-coordinate area that a running animation draws into (redrawn next frame). */
    private void animArea(float l, float t, float r, float b) {
        if (dirtyFull) return;
        if (!dirtyAny) {
            dirty.set(l, t, r, b);
            dirtyAny = true;
        } else {
            dirty.union(l, t, r, b);
        }
    }

    /** Short motion stats for Settings > About, e.g. "UI 41 fps · 9 ms". */
    String perfShort() {
        if (stFrames < 5 || stAnimMs <= 0L) return "";
        long fps = stFrames * 1000L / stAnimMs;
        long avg = stDrawNs / stFrames / 1000000L;
        return "UI " + fps + " fps · " + avg + " ms";
    }

    /** Motion stats for MFILM.LOG. */
    String perfSummary() {
        String base = "font=" + fontState + " layers=" + (cacheFailed ? "off(OOM)" : "on")
                + " bgBuilds=" + stBgBuilds + " sprites=" + stSprites + " ";
        if (stFrames == 0L || stAnimMs <= 0L) return base + "no animated frames";
        return base + "frames=" + stFrames + " fps=" + (stFrames * 1000L / stAnimMs)
                + " drawAvg=" + (stDrawNs / stFrames / 100000L) / 10f + "ms"
                + " drawMax=" + (stMaxNs / 100000L) / 10f + "ms";
    }

    /** 0..1 progress of an animation that started at start (0 = idle) and lasts dur ms. */
    private float prog(long start, int dur) {
        if (start == 0L || freeze) return 1f;
        long d = frameNow - start;
        if (d >= dur) return 1f;
        animPending = true;
        return d <= 0L ? 0f : (float) d / (float) dur;
    }

    private static float easeOut(float t) {
        float u = 1f - t;
        return 1f - u * u * u;
    }

    private static float easeOutBack(float t) {
        final float s = 1.6f;
        float u = t - 1f;
        return 1f + (s + 1f) * u * u * u + s * u * u;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        long t0 = System.nanoTime();
        frameNow = SystemClock.uptimeMillis();
        animPending = false;
        freeze = false;
        dirtyAny = false;
        dirtyFull = false;
        gAlpha = 255;
        // The shooting HUD stays a transparent overlay over live view; menu screens are opaque and cached.
        boolean cached = m.screen != SCREEN_SHOOTING && ensureBg(w, h);
        if (cached && !bgValid) buildBg(w, h);
        float es = 1f;
        if (m.screen != SCREEN_SHOOTING) {
            es = easeOut(prog(tScreen, 240));
            if (es < 1f) dirtyFull = true;
        }
        float rise = es < 1f ? (1f - es) * 16f : 0f;   // screens rise 16 logical px into place
        if (cached) {
            // copy the static layer at whole device pixels (a plain copy), then paint only the moving parts
            c.drawBitmap(bgBmp, 0f, (float) Math.round(rise * h / H), bmpPaint);
            layer = LAYER_FG;
        } else {
            layer = LAYER_ALL;
        }
        c.save();
        c.scale(w / W, h / H);
        if (rise > 0f) c.translate(0f, rise);
        drawScreen(c);
        layer = LAYER_ALL;
        if (es < 1f) {
            // screen fade-in from the background colour
            gAlpha = 255;
            fill.setColor(((int) ((1f - es) * 255f) << 24) | (C_BG & 0x00FFFFFF));
            c.drawRect(0f, -20f, W, H + 20f, fill);
        }
        gAlpha = 255;
        c.restore();

        long drawNs = System.nanoTime() - t0;
        if (animPending || stInBurst) {
            stFrames++;
            stDrawNs += drawNs;
            if (drawNs > stMaxNs) stMaxNs = drawNs;
            if (!stInBurst) {
                stInBurst = true;
                stBurstStart = frameNow;
            }
            if (!animPending) {
                stInBurst = false;
                stAnimMs += Math.max(1L, frameNow - stBurstStart);
            }
        }
        if (animPending) {
            long delay = Math.max(0L, FRAME_MS - drawNs / 1000000L);
            if (dirtyFull || !dirtyAny) {
                postInvalidateDelayed(delay);
            } else {
                float sx = w / W;
                float sy = h / H;
                postInvalidateDelayed(delay,
                        Math.max(0, (int) (dirty.left * sx) - 2), Math.max(0, (int) (dirty.top * sy) - 2),
                        Math.min(w, (int) (dirty.right * sx) + 3), Math.min(h, (int) (dirty.bottom * sy) + 3));
            }
        }
    }

    // ------------------------------------------------------------ HOME

    private void drawHome(Canvas c) {
        RollLog r = m.storeState != null ? m.storeState.activeRoll : null;
        int n = homeItemCount(m);
        float total = 104f + (n - 1) * (74f + 12f);
        float y = 240f - total / 2f;

        if (bgPart()) {
            // static layer: chrome, the IN CAMERA card (but its film strip) and the hero card base
            c.drawColor(C_BG);
            drawTopBar(c, "HOME");
            roundRect(c, 24, 56, 316, 424, 16, C_PANEL);
            text(15f, C_TEXT3, true);
            tracked(c, "IN CAMERA", 170f, 84f, 2.5f, 1);
            if (r != null) {
                drawCanister(c, 150f, 262f, 76f, m.dRollFilm, true, 0);
                text(15f, C_AMBER, true);
                tracked(c, m.dRollLabel, 170f, 294f, 2.5f, 1);
                textCond(32f, C_TEXT);
                fit(c, m.dRollName, 170f, 330f, 268f, 1);
                text(18f, m.dHomeStatusRed ? C_RED : C_TEXT2, m.dHomeStatusRed);
                fit(c, m.dHomeStatus, 170f, 398f, 268f, 1);
            } else {
                rect.set(132f, 108f, 208f, 256f);
                c.drawRoundRect(rect, 10f, 10f, dashed);
                text(26f, C_TEXT, true);
                centered(c, "No film", 170f, 318f);
                text(18f, C_TEXT3, false);
                centered(c, "Load a roll to start", 170f, 348f);
            }
            roundRect(c, 342f, y, 830f, y + 104f, 14f, C_PANEL);
            strokeRound(c, 342f, y, 830f, y + 104f, 14f, C_LINE, 1f);
            drawHints(c, hintsHome);
        }
        if (!fgPart()) return;

        // moving layer: film strip fill-in, sliding selection and the action rows over it
        if (r != null) drawFilmStrip(c, r);
        int cur = clamp(m.homeCursor, 0, n - 1);
        float selTop = cur == 0 ? y : y + 116f + (cur - 1) * 86f;
        float selBot = selTop + (cur == 0 ? 104f : 74f);
        if (!homeSelValid || tHomeSel == 0L) {
            homeFromTop = selTop;
            homeFromBot = selBot;
        }
        float es = easeOut(prog(tHomeSel, 200));
        if (es < 1f) animArea(336f, 50f, 840f, 430f);
        homeSelTop = lerp(homeFromTop, selTop, es);
        homeSelBot = lerp(homeFromBot, selBot, es);
        homeSelValid = true;

        // the sliding selection highlight under every row's text (hero card base is in the static layer)
        roundRect(c, 342f, homeSelTop, 830f, homeSelBot, 13f, C_PANEL_HI);
        roundRect(c, 342f, homeSelTop + 10f, 347f, homeSelBot - 10f, 2f, C_AMBER);
        for (int i = 0; i < n; i++) {
            int item = homeItem(m, i);
            boolean sel = i == m.homeCursor;
            if (item == HOME_HERO) {
                if (sel) {
                    gAlpha = (int) (255f * es);
                    strokeRound(c, 342f, y, 830f, y + 104f, 14f, C_AMBER, 2.5f);
                    gAlpha = 255;
                }
                drawCanisterGlyph(c, 382f, y + 52f, sel ? C_AMBER : C_TEXT2);
                text(28f, C_TEXT, true);
                fit(c, m.dHeroTitle, 414f, y + 46f, 370f, 0);
                text(18f, C_TEXT2, false);
                fit(c, m.dHeroSub, 414f, y + 78f, 370f, 0);
                triangle(c, 806f, y + 52f, 12f, RIGHT, sel ? C_AMBER : C_TEXT3);
                y += 104f + 12f;
            } else {
                String title;
                String sub;
                if (item == HOME_CHANGE) {
                    title = "Change film";
                    sub = "Rewinds this roll first";
                } else if (item == HOME_SETTINGS) {
                    title = "Settings";
                    sub = m.dHudValue + " HUD · Camera status";
                } else {
                    title = "Exit M-Film";
                    sub = "Return to Sony camera";
                }
                text(24f, C_TEXT, true);
                c.drawText(title, 366f, y + 34f, tp);
                text(18f, C_TEXT2, false);
                c.drawText(sub, 366f, y + 60f, tp);
                if (sel) triangle(c, 806f, y + 37f, 10f, RIGHT, C_AMBER);
                y += 74f + 12f;
            }
        }
    }

    private void drawFilmStrip(Canvas c, RollLog r) {
        roundRect(c, 40f, 344f, 300f, 368f, 4f, C_BG);
        int n = Math.max(1, r.exposures);
        int shot = r.shotCount();
        // frames fill in from the left when HOME opens
        float pf = prog(tScreen, 600);
        if (pf < 1f) animArea(36f, 340f, 304f, 372f);
        float filled = shot * easeOut(pf);
        float gap = n > 24 ? 2f : 3f;
        float slotW = (252f - (n - 1) * gap) / n;
        float x = 44f;
        for (int i = 0; i < n; i++) {
            int col = i < filled ? C_AMBER_DIM : (i == shot ? C_AMBER : C_SLOT_EMPTY);
            rectFill(c, x, 348f, x + slotW, 364f, col);
            x += slotW + gap;
        }
    }

    private void drawCanisterGlyph(Canvas c, float cx, float cy, int color) {
        // slim 135 cartridge icon: body 16x28, nub on top, leader tongue to the right
        stroke.setColor(color);
        stroke.setStrokeWidth(2.5f);
        rect.set(cx - 10f, cy - 12f, cx + 6f, cy + 16f);
        c.drawRoundRect(rect, 3f, 3f, stroke);
        rectFill(c, cx - 5f, cy - 17f, cx + 1f, cy - 12f, color);
        rect.set(cx + 6f, cy - 4f, cx + 17f, cy + 10f);
        c.drawRect(rect, stroke);
    }

    // ------------------------------------------------------------ SHELF

    private void drawShelf(Canvas c) {
        if (bgPart()) {
            c.drawColor(C_BG);
            drawTopBar(c, "FILM");
        }

        // Tabs (labels are static, the underline slides)
        text(20f, C_TEXT3, true);
        float total = 0f;
        for (int i = 0; i < FilmCatalog.GROUP_NAMES.length; i++) {
            total += tabWidth(FilmCatalog.GROUP_NAMES[i]);
        }
        total += 34f * (FilmCatalog.GROUP_NAMES.length - 1);
        float tx = 427f - total / 2f;
        float tabTarget = 427f;
        for (int i = 0; i < FilmCatalog.GROUP_NAMES.length; i++) {
            boolean act = i == m.groupIndex;
            String label = FilmCatalog.GROUP_NAMES[i];
            float lw = tabWidth(label);
            if (bgPart()) {
                tp.setColor(act ? C_AMBER : C_TEXT3);
                tracked(c, label, tx, 80f, 1.5f, 0);
            }
            if (act) tabTarget = tx + lw / 2f;
            tx += lw + 34f;
        }
        if (bgPart()) {
            // the light pool and the shelf floor sit under the canisters
            c.drawCircle(427f, 196f, 130f, glow);
            stroke.setColor(C_LINE);
            stroke.setStrokeWidth(1f);
            c.drawLine(40f, SHELF_FLOOR, 814f, SHELF_FLOOR, stroke);
            drawHints(c, hasRoll(m) ? hintsShelf : hintsShelfNoRoll);
        }
        if (!fgPart()) return;

        if (!tabValid || tTab == 0L) tabFromX = tabTarget;
        float pTab = prog(tTab, 220);
        if (pTab < 1f) animArea(0f, 84f, W, 94f);
        tabX = lerp(tabFromX, tabTarget, easeOut(pTab));
        tabValid = true;
        rectFill(c, tabX - 14f, 87f, tabX + 14f, 90f, C_AMBER);

        // Carousel: films slide one slot and grow/shrink between slot sizes
        float pt = prog(tShelf, SHELF_MS);
        if (pt < 1f) animArea(0f, 48f, W, 296f);
        float off = shelfOffsetAt(frameNow);
        for (int k = 0; k < CAR_SLOTS; k++) {
            carP[k] = (k - 3) + off;
            carOrder[k] = k;
        }
        // far canisters first so nearer ones overlap them (insertion sort, |p| descending)
        for (int i = 1; i < CAR_SLOTS; i++) {
            int v = carOrder[i];
            float key = Math.abs(carP[v]);
            int j = i - 1;
            while (j >= 0 && Math.abs(carP[carOrder[j]]) < key) {
                carOrder[j + 1] = carOrder[j];
                j--;
            }
            carOrder[j + 1] = v;
        }
        for (int i = 0; i < CAR_SLOTS; i++) {
            int k = carOrder[i];
            FilmCatalog.Film f = m.dCanFilm[k];
            float p = carP[k];
            if (f == null || p < -3f || p > 3f) continue;
            float u = slotLerp(CAR_U, p);
            float cx = slotLerp(CAR_CX, p);
            int dim = (int) slotLerp(CAR_DIM, p);
            fill.setColor(((0x80 * (255 - dim) / 255) << 24));
            rect.set(cx - u * 0.66f, SHELF_FLOOR - 4f, cx + u * 0.66f, SHELF_FLOOR + 6f);
            c.drawOval(rect, fill);
            if (!drawCanisterSprite(c, cx, SHELF_FLOOR, u, f, dim)) drawCanister(c, cx, SHELF_FLOOR, u, f, false, dim);
        }

        // Position dots
        int n = m.visibleFilms != null ? m.visibleFilms.size() : 0;
        if (n > 0) {
            int cur = clamp(m.filmCursor, 0, n - 1);
            int shown = Math.min(17, n);
            int start = clamp(cur - shown / 2, 0, n - shown);
            float width = (shown - 1) * 12f + 12f;
            float x = 427f - width / 2f;
            for (int i = start; i < start + shown; i++) {
                if (i == cur) {
                    roundRect(c, x - 3f, 283f, x + 15f, 289f, 3f, C_AMBER);
                    x += 24f;
                } else {
                    fill.setColor(C_LINE_STRONG);
                    c.drawCircle(x, 286f, 3f, fill);
                    x += 12f;
                }
            }
        }

        // Selected film text slides in after the canister and fades up
        float pText = prog(tShelf, 240);
        if (pText < 1f) animArea(0f, 292f, W, 400f);
        float et = easeOut(pText);
        c.save();
        if (et < 1f) c.translate(shelfDir * (1f - et) * 28f, 0f);
        gAlpha = (int) (255f * et);
        text(17f, C_AMBER, true);
        tracked(c, m.dShelfBrand, 427f, 318f, 3f, 1);
        textCond(48f, C_TEXT);
        fit(c, m.dShelfName, 427f, 364f, 800f, 1);
        text(20f, C_TEXT2, false);
        fit(c, m.dShelfDesc, 427f, 392f, 800f, 1);
        gAlpha = 255;
        c.restore();

        // Spec chips
        if (n > 0) {
            text(18f, C_TEXT3, true);
            float w1 = chipWidth("ISO", m.dIsoVal);
            float w2 = chipWidth("PROCESS", m.dProcVal);
            float w3 = chipWidth("EXP", m.dExpVal);
            float x = 427f - (w1 + w2 + w3 + 28f) / 2f;
            x = drawChip(c, x, "ISO", m.dIsoVal, false) + 14f;
            x = drawChip(c, x, "PROCESS", m.dProcVal, false) + 14f;
            drawChip(c, x, "EXP", m.dExpVal, true);
        }

        // Warning pill
        String warn = m.jpegOnly ? "JPEG ONLY! SET RAW+JPG"
                : ((m.cardFreeMb >= 0 && m.cardFreeMb < 100) ? "CARD LOW (<100 MB)" : null);
        if (warn != null) {
            text(18f, C_TEXT, true);
            float ww = tp.measureText(warn) + 32f;
            roundRect(c, 427f - ww / 2f, 96f, 427f + ww / 2f, 124f, 14f, C_RED);
            centered(c, warn, 427f, 116f);
        }
    }

    /** Width of a letter-spaced tab label (text paint already set). */
    private float tabWidth(String label) {
        return tp.measureText(label) + 1.5f * (label.length() - 1);
    }

    /** Linear interpolation of a per-slot table at fractional slot p (-3..3). */
    private static float slotLerp(float[] a, float p) {
        float q = p + 3f;
        if (q <= 0f) return a[0];
        if (q >= CAR_SLOTS - 1) return a[CAR_SLOTS - 1];
        int i = (int) q;
        return lerp(a[i], a[i + 1], q - i);
    }

    private float chipWidth(String label, String value) {
        return tp.measureText(label) + 6f + tp.measureText(value) + 28f;
    }

    /** Draws a chip starting at x and returns its right edge. Text paint must already be 18px bold. */
    private float drawChip(Canvas c, float x, String label, String value, boolean amber) {
        float lw = tp.measureText(label);
        float vw = tp.measureText(value);
        float r = x + lw + 6f + vw + 28f;
        if (amber) roundRect(c, x, 402f, r, 432f, 15f, C_EXP_CHIP);
        strokeRound(c, x, 402f, r, 432f, 15f, amber ? C_AMBER : C_LINE_STRONG, 1.5f);
        tp.setColor(amber ? C_AMBER_DIM : C_TEXT3);
        c.drawText(label, x + 14f, 423f, tp);
        tp.setColor(amber ? C_AMBER : C_TEXT);
        c.drawText(value, x + 14f + lw + 6f, 423f, tp);
        return r;
    }

    // ------------------------------------------------------------ Canister (vector, zero Bitmap)

    /**
     * A 135 film cartridge seen slightly from above, standing on y = floor, centred on cx.
     * u is the body width; metal end caps are 1.08u wide and the whole cartridge (spool nub to bottom rim)
     * is about 2.0u tall, which matches a real 135 cartridge (~27 mm caps, ~50 mm with the spool end).
     * With leader, the film tongue comes out of the felt light-trap lip on the right.
     * dimAlpha (0..255) fades the cartridge into the background (shelf depth).
     */
    private void drawCanister(Canvas c, float cx, float floor, float u, FilmCatalog.Film f,
                              boolean leader, int dimAlpha) {
        if (dimAlpha >= 255) return;
        final float cw = u * 1.08f;       // end-cap width
        final float ec = cw * 0.2f;       // ellipse height of the cap faces (viewing angle)
        final float eb = u * 0.2f;        // ellipse height on the body
        final float nw = u * 0.36f;       // spool nub width
        final float en = nw * 0.24f;
        final float botH = u * 0.10f;
        final float bodyH = u * 1.50f;
        final float capH = u * 0.12f;
        final float nubH = u * 0.15f;

        float yB = floor - ec / 2f;          // centre of the bottom rim ellipse
        float yBodyBot = yB - botH;          // body / bottom-cap seam
        float yBodyTop = yBodyBot - bodyH;   // body / top-cap seam
        float yCapTop = yBodyTop - capH;     // centre of the top face ellipse
        float yNubTop = yCapTop - nubH;
        float bl = cx - u / 2f;
        float br = cx + u / 2f;
        float cl = cx - cw / 2f;
        float cr = cx + cw / 2f;
        int accent = f != null ? f.accentColor : C_LINE_STRONG;

        // metal sheen across the cap width
        matrix.setScale(cw, 1f);
        matrix.postTranslate(cl, 0f);
        metalGrad.setLocalMatrix(matrix);

        // 1. bottom cap (its front rim curves below the body)
        shade.setShader(metalGrad);
        c.drawRect(cl, yBodyBot, cr, yB, shade);
        rect.set(cl, yB - ec / 2f, cr, yB + ec / 2f);
        c.drawOval(rect, shade);

        // 2. body, with a curved lower edge over the cap
        fill.setColor(accent);
        c.drawRect(bl, yBodyTop, br, yBodyBot, fill);
        rect.set(bl, yBodyBot - eb / 2f, br, yBodyBot + eb / 2f);
        c.drawOval(rect, fill);

        // 3. label band that wraps around the cylinder
        float bandTop = yBodyTop + bodyH * 0.24f;
        float bandBot = yBodyTop + bodyH * 0.76f;
        path.reset();
        rect.set(bl, bandTop - eb / 2f, br, bandTop + eb / 2f);
        path.arcTo(rect, 180f, -180f, true);
        rect.set(bl, bandBot - eb / 2f, br, bandBot + eb / 2f);
        path.arcTo(rect, 0f, 180f, false);
        path.close();
        fill.setColor(C_LABEL_BAND);
        c.drawPath(path, fill);
        // thin accent pin-stripe under the label
        path.reset();
        rect.set(bl, bandBot + u * 0.05f - eb / 2f, br, bandBot + u * 0.05f + eb / 2f);
        path.arcTo(rect, 180f, -180f, true);
        stroke.setColor(C_LABEL_BAND);
        stroke.setStrokeWidth(Math.max(1f, u * 0.02f));
        c.drawPath(path, stroke);

        // Label text uses whole-pixel sizes: a moving canister otherwise asks the font engine for a new size
        // every frame, which re-rasterises every glyph and was the main cost of the shelf slide in 0.3.2.
        // Far canisters (u < 40) are almost fully dimmed, so their tiny text is skipped.
        if (f != null && u >= 40f) {
            float maxW = u * 0.86f;
            text(Math.round(u * 0.15f), C_TEXT2, true);
            fit(c, f.brand, cx, bandTop + u * 0.24f, maxW, 1);
            textCond(Math.round(u * 0.30f), C_TEXT);
            fit(c, f.name, cx, bandTop + u * 0.51f, maxW, 1);
            text(Math.round(u * 0.14f), C_AMBER, true);
            drawIsoLine(c, f.iso, cx, bandTop + u * 0.70f);
        }

        // 4. cylinder shading over body (rect + lower half of the seam ellipse)
        matrix.setScale(u, 1f);
        matrix.postTranslate(bl, 0f);
        cylGrad.setLocalMatrix(matrix);
        shade.setShader(cylGrad);
        c.drawRect(bl, yBodyTop, br, yBodyBot, shade);
        rect.set(bl, yBodyBot - eb / 2f, br, yBodyBot + eb / 2f);
        c.drawArc(rect, 0f, 180f, true, shade);

        // 5. film leader out of the light-trap
        if (leader) {
            float fy1 = yBodyTop + bodyH * 0.10f;   // film edges: 35 mm film is ~85% of the body height
            float fy2 = yBodyBot - bodyH * 0.05f;
            float lx0 = br - u * 0.02f;
            float lx1 = br + u * 0.20f;              // full-width section
            float lx2 = br + u * 0.62f;              // tongue tip
            float tongueTop = fy1 + (fy2 - fy1) * 0.46f;
            float rr = u * 0.07f;
            path.reset();
            path.moveTo(lx0, fy1);
            path.lineTo(lx1, fy1);
            path.cubicTo(lx1 + u * 0.10f, fy1, lx1 + u * 0.04f, tongueTop, lx1 + u * 0.16f, tongueTop);
            path.lineTo(lx2 - rr, tongueTop);
            path.quadTo(lx2, tongueTop, lx2, tongueTop + rr);
            path.lineTo(lx2, fy2 - rr);
            path.quadTo(lx2, fy2, lx2 - rr, fy2);
            path.lineTo(lx0, fy2);
            path.close();
            fill.setColor(C_LEADER);
            c.drawPath(path, fill);
            // perforations along both film edges (top row only on the full-width part)
            float hw = u * 0.045f;
            float hh = u * 0.06f;
            float step = u * 0.09f;
            for (float hx = lx0 + u * 0.05f; hx + hw < lx2 - rr; hx += step) {
                rectFill(c, hx, fy2 - u * 0.04f - hh, hx + hw, fy2 - u * 0.04f, C_PANEL);
                if (hx + hw < lx1) rectFill(c, hx, fy1 + u * 0.04f, hx + hw, fy1 + u * 0.04f + hh, C_PANEL);
            }
        }

        // 6. black felt lip of the light-trap on the right edge
        rect.set(br - u * 0.07f, yBodyTop + u * 0.02f, br + u * 0.025f, yBodyBot + u * 0.02f);
        fill.setColor(0xFF15110E);
        c.drawRoundRect(rect, u * 0.02f, u * 0.02f, fill);

        // 7. top cap: band, front lip over the body, then the flat top face with a pressed ring
        shade.setShader(metalGrad);
        c.drawRect(cl, yCapTop, cr, yBodyTop, shade);
        rect.set(cl, yBodyTop - ec / 2f, cr, yBodyTop + ec / 2f);
        c.drawArc(rect, 0f, 180f, true, shade);
        shade.setShader(null);
        rect.set(cl, yCapTop - ec / 2f, cr, yCapTop + ec / 2f);
        fill.setColor(0xFF9C9A95);
        c.drawOval(rect, fill);
        rect.set(cx - cw * 0.4f, yCapTop - ec * 0.4f, cx + cw * 0.4f, yCapTop + ec * 0.4f);
        fill.setColor(0xFF7A7873);
        c.drawOval(rect, fill);

        // 8. spool nub with its key slot
        float nl = cx - nw / 2f;
        float nr = cx + nw / 2f;
        fill.setColor(C_SPOOL);
        c.drawRect(nl, yNubTop, nr, yCapTop, fill);
        rect.set(nl, yCapTop - en / 2f, nr, yCapTop + en / 2f);
        c.drawArc(rect, 0f, 180f, true, fill);
        rect.set(nl, yNubTop - en / 2f, nr, yNubTop + en / 2f);
        fill.setColor(0xFF4C4A46);
        c.drawOval(rect, fill);
        fill.setColor(0xFF121211);
        c.drawRect(cx - nw * 0.3f, yNubTop - en * 0.14f, cx + nw * 0.3f, yNubTop + en * 0.14f, fill);

        // depth dimming: one union silhouette so overlapping parts are not dimmed twice
        if (dimAlpha > 0) {
            sil.reset();
            rect2.set(nl, yNubTop - en / 2f, nr, yNubTop + en / 2f);
            sil.addOval(rect2, Path.Direction.CW);
            sil.addRect(nl, yNubTop, nr, yCapTop, Path.Direction.CW);
            rect2.set(cl, yCapTop - ec / 2f, cr, yCapTop + ec / 2f);
            sil.addOval(rect2, Path.Direction.CW);
            sil.addRect(cl, yCapTop, cr, yBodyTop, Path.Direction.CW);
            rect2.set(cl, yBodyTop - ec / 2f, cr, yBodyTop + ec / 2f);
            sil.addOval(rect2, Path.Direction.CW);
            sil.addRect(bl, yBodyTop, br + u * 0.025f, yBodyBot, Path.Direction.CW);
            sil.addRect(cl, yBodyBot, cr, yB, Path.Direction.CW);
            rect2.set(cl, yB - ec / 2f, cr, yB + ec / 2f);
            sil.addOval(rect2, Path.Direction.CW);
            fill.setColor((dimAlpha << 24) | (C_BG & 0x00FFFFFF));
            c.drawPath(sil, fill);
        }
    }

    /**
     * Copies film f's canister from its sprite: 1:1 at a slot's rest size, scaled with filtering while it slides.
     * dim (0..255) blends it toward the background like drawCanister's depth dimming. Returns false when no
     * sprite can be had (then the caller draws the vector canister).
     */
    private boolean drawCanisterSprite(Canvas c, float cx, float floor, float u, FilmCatalog.Film f, int dim) {
        if (dim >= 255) return true;
        if (cacheFailed) return false;
        int si = spriteIndex(u);
        Bitmap b = sprite(f, si);
        if (b == null) return false;
        float sx = getWidth() / W;
        float sy = getHeight() / H;
        float su = SPRITE_U[si];
        float k = u / su;
        float left = cx - (su * 0.54f + SPRITE_PAD) * k;
        float top = floor - (su * 2.03f + SPRITE_PAD) * k;
        boolean exact = Math.abs(k - 1f) < 0.001f;
        if (exact) {
            // whole device pixels, so a canister at rest is a plain copy
            left = Math.round(left * sx) / sx;
            top = Math.round(top * sy) / sy;
        }
        spDst.set(left, top, left + b.getWidth() / sx * k, top + b.getHeight() / sy * k);
        spPaint.setFilterBitmap(!exact);
        int step = (dim * DIM_STEPS + 128) / 256;
        spPaint.setColorFilter(step > 0 ? dimFilter[Math.min(DIM_STEPS, step)] : null);
        spPaint.setAlpha(gAlpha);
        c.drawBitmap(b, null, spDst, spPaint);
        return true;
    }

    /**
     * Makes sure each shelf film has the sprites a slide can ask for: its own slot size and the size of the slot
     * next to it toward the centre (a canister that slides outward is drawn from the larger sprite).
     */
    private void prewarmSprites() {
        if (cacheFailed || getWidth() <= 0 || getHeight() <= 0) return;
        for (int k = 0; k < CAR_SLOTS; k++) {
            FilmCatalog.Film f = m.dCanFilm[k];
            if (f == null || CAR_DIM[k] >= 255f) continue;
            sprite(f, spriteIndex(CAR_U[k]));
            int inner = k < 3 ? k + 1 : (k > 3 ? k - 1 : k);
            sprite(f, spriteIndex(CAR_U[inner]));
        }
    }

    /** Index of the smallest sprite size that is at least u wide. */
    private static int spriteIndex(float u) {
        int si = SPRITE_U.length - 1;
        while (si > 0 && SPRITE_U[si] < u - 0.01f) si--;
        return si;
    }

    private static boolean sameFilm(FilmCatalog.Film a, FilmCatalog.Film b) {
        return a == b || (a != null && b != null && a.key.equals(b.key));
    }

    /** The sprite of film f at size index si, painted on first use; null if it cannot be allocated. */
    private Bitmap sprite(FilmCatalog.Film f, int si) {
        spClock++;
        int victim = 0;
        for (int i = 0; i < SPRITE_SLOTS; i++) {
            if (spBmp[i] != null && spSize[i] == si && sameFilm(spFilm[i], f)) {
                spUsed[i] = spClock;
                return spBmp[i];
            }
            if (spBmp[i] == null) {
                if (spBmp[victim] != null) victim = i;
            } else if (spBmp[victim] != null && spUsed[i] < spUsed[victim]) {
                victim = i;
            }
        }
        float sx = getWidth() / W;
        float sy = getHeight() / H;
        if (sx <= 0f || sy <= 0f) return null;
        float su = SPRITE_U[si];
        float lw = su * 1.08f + 2f * SPRITE_PAD;   // end caps are the widest part (1.08u)
        float lh = su * 2.03f + 2f * SPRITE_PAD;   // spool nub top to bottom rim is about 2.02u
        int bw = (int) Math.ceil(lw * sx);
        int bh = (int) Math.ceil(lh * sy);
        if (spBmp[victim] != null) {
            spBmp[victim].recycle();
            spBmp[victim] = null;
        }
        Bitmap b;
        try {
            b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            cacheFailed = true;
            releaseSprites();
            return null;
        }
        Canvas sc = new Canvas(b);
        sc.scale(sx, sy);
        int savedAlpha = gAlpha;
        gAlpha = 255;
        drawCanister(sc, su * 0.54f + SPRITE_PAD, su * 2.03f + SPRITE_PAD, su, f, false, 0);
        gAlpha = savedAlpha;
        spBmp[victim] = b;
        spFilm[victim] = f;
        spSize[victim] = si;
        spUsed[victim] = spClock;
        stSprites++;
        return b;
    }

    /** "ISO 400" centred on cx without allocating (text paint already set). */
    private void drawIsoLine(Canvas c, int iso, float cx, float y) {
        int n = 0;
        int v = Math.max(0, iso);
        do {
            digits[digits.length - 1 - n] = (char) ('0' + v % 10);
            v /= 10;
            n++;
        } while (v > 0 && n < digits.length);
        float lw = tp.measureText("ISO ");
        float dw = tp.measureText(digits, digits.length - n, n);
        float x = cx - (lw + dw) / 2f;
        c.drawText("ISO ", x, y, tp);
        c.drawText(digits, digits.length - n, n, x + lw, y, tp);
    }

    // ------------------------------------------------------------ ROLL

    private void drawRoll(Canvas c) {
        RollLog r = m.storeState != null ? m.storeState.activeRoll : null;
        if (bgPart()) {
            c.drawColor(C_BG);
            drawTopBar(c, "ROLL");
            if (r == null) {
                text(24f, C_TEXT2, true);
                centered(c, "No roll loaded", 427f, 240f);
                drawHints(c, hintsRoll);
            } else {
                drawRollInfo(c);
                if (!m.sheetOpen) drawHints(c, hintsRoll);
            }
        }
        if (r == null || !fgPart()) return;
        drawDial(c, r);
        if (m.sheetOpen) drawSheet(c);
    }

    /** Right-hand roll details and the last frames (static layer). */
    private void drawRollInfo(Canvas c) {
        text(16f, C_AMBER, true);
        tracked(c, m.dRollLabel, 420f, 104f, 2.5f, 0);
        textCond(42f, C_TEXT);
        fit(c, m.dRollName, 420f, 148f, 406f, 0);
        text(20f, C_TEXT2, false);
        fit(c, m.dRollMeta, 420f, 178f, 406f, 0);
        text(18f, m.dRollQualityRed ? C_RED : C_TEXT3, m.dRollQualityRed);
        fit(c, m.dRollQuality, 420f, 206f, 406f, 0);
        line(c, 420f, 232f, 826f, 232f, C_LINE, 1f);
        text(15f, C_TEXT3, true);
        tracked(c, "LAST FRAMES", 420f, 256f, 2.5f, 0);
        if (m.dFrameCount == 0) {
            text(20f, C_TEXT3, false);
            c.drawText("No frames yet", 420f, 290f, tp);
        }
        for (int i = 0; i < m.dFrameCount; i++) {
            float y = 290f + i * 34f;
            text(22f, C_AMBER, true);
            c.drawText(m.dFrameNo[i], 420f, y, tp);
            text(22f, C_TEXT, false);
            fit(c, m.dFrameFile[i], 482f, y, 200f, 0);
            text(18f, C_TEXT2, false);
            fit(c, m.dFrameInfo[i], 690f, y, 136f, 0);
        }
    }

    /** Rewind sheet that slides up over a dimmed roll screen (moving layer). */
    private void drawSheet(Canvas c) {
        {
            float ps = prog(tSheet, 260);
            if (ps < 1f) dirtyFull = true;
            float e = easeOut(ps);
            gAlpha = (int) (255f * e);
            rectFill(c, 0f, -20f, W, H + 20f, C_SCRIM);
            gAlpha = 255;
            c.save();
            if (e < 1f) c.translate(0f, (1f - e) * 170f);
            roundRect(c, 16f, 320f, 838f, 476f, 18f, C_SHEET);
            strokeRound(c, 16f, 320f, 838f, 476f, 18f, C_LINE_STRONG, 1.5f);
            text(30f, C_TEXT, true);
            fit(c, m.dSheetTitle, 48f, 364f, 760f, 0);
            text(20f, C_TEXT2, false);
            fit(c, m.dSheetBody, 48f, 398f, 760f, 0);
            float x = drawKeycap(c, keyCtr, 48f, 444f);
            text(22f, C_AMBER, true);
            c.drawText(m.dSheetAction, x + 10f, 444f, tp);
            x += 10f + tp.measureText(m.dSheetAction) + 40f;
            x = drawKeycap(c, keyTrash, x, 444f);
            text(22f, C_TEXT, false);
            c.drawText("Cancel", x + 10f, 444f, tp);
            c.restore();
        }
    }

    private void drawDial(Canvas c, RollLog r) {
        final float cx = 220f;
        final float cy = 242f;
        fill.setColor(C_PANEL);
        c.drawCircle(cx, cy, 148f, fill);
        stroke.setColor(C_LINE);
        stroke.setStrokeWidth(2f);
        c.drawCircle(cx, cy, 148f, stroke);
        fill.setColor(C_DIAL_INNER);
        c.drawCircle(cx, cy, 104f, fill);
        stroke.setStrokeWidth(1f);
        c.drawCircle(cx, cy, 104f, stroke);

        int exp = Math.max(1, r.exposures);
        int shot = r.shotCount();
        // the dial winds from frame 0 to the current frame when the screen opens
        float pw = prog(tScreen, 700);
        if (pw < 1f) animArea(60f, 84f, 384f, 400f);
        float wind = easeOut(pw);
        float shotF = shot * wind;
        float deg = Math.min(18f, 330f / (exp + 3));
        // Ticks and numbers are placed with sin/cos instead of rotating the canvas: rotated text has to be
        // re-rasterised at every new angle, which made the wind-up stutter. Numbers now stay upright.
        for (int k = -2; k <= exp; k++) {
            if (k == -1) continue;
            float a = (k - shotF) * deg;
            if (a < -168f || a > 168f) continue;
            double rad = Math.toRadians(a);
            float sn = (float) Math.sin(rad);
            float cs = (float) Math.cos(rad);
            if (k == -2) {
                text(18f, C_RED, true);
                centered(c, "S", cx + sn * 120f, cy - cs * 120f + 6f);
            } else {
                boolean even = (k % 2) == 0;
                float rIn = even ? 132f : 139f;
                line(c, cx + sn * 146f, cy - cs * 146f, cx + sn * rIn, cy - cs * rIn,
                        even ? C_TEXT2 : C_TEXT3, even ? 2f : 1.5f);
                if (even) {
                    text(16f, k == shot ? C_AMBER : C_TEXT2, true);
                    centered(c, NUM[Math.min(k, NUM.length - 1)], cx + sn * 118f, cy - cs * 118f + 6f);
                }
            }
        }
        fill.setColor(C_AMBER);
        c.drawPath(pointerPath, fill);
        textCond(84f, C_TEXT);
        int shown = (int) (shotF + 0.5f);
        centered(c, wind < 1f && shown < NUM.length ? NUM[shown] : m.dCount, cx, 270f);
        text(15f, C_TEXT3, true);
        tracked(c, "FRAMES", cx, 298f, 3f, 1);
    }

    // ------------------------------------------------------------ SETTINGS

    private void drawSettings(Canvas c) {
        if (bgPart()) {
            c.drawColor(C_BG);
            drawTopBar(c, "SETTINGS");
            text(32f, C_TEXT, true);
            c.drawText("Settings", 24f, 92f, tp);
            text(18f, C_TEXT3, false);
            c.drawText("Viewfinder HUD and camera status", 24f, 122f, tp);
            drawHudPreview(c);
            drawHints(c, hintsSettings);
        }
        if (!fgPart()) return;

        float selTarget = 148f + clamp(m.settingsCursor, 0, SETTINGS_ROWS - 1) * 56f;
        if (!setSelValid || tSetSel == 0L) setFromY = selTarget;
        float pSel = prog(tSetSel, 180);
        if (pSel < 1f) animArea(20f, 140f, 514f, 430f);
        setSelY = lerp(setFromY, selTarget, easeOut(pSel));
        setSelValid = true;
        roundRect(c, 24f, setSelY, 510f, setSelY + 52f, 12f, C_PANEL_HI);
        rectFill(c, 24f, setSelY + 8f, 28f, setSelY + 44f, C_AMBER);
        for (int i = 0; i < SETTINGS_ROWS; i++) {
            float y = 148f + i * 56f;
            boolean sel = i == m.settingsCursor;
            text(22f, C_TEXT, false);
            c.drawText(SETTINGS_LABELS[i], 44f, y + 34f, tp);
            String value;
            int col;
            boolean interactive = i == SETTINGS_HUD || i == SETTINGS_MODE;
            if (i == SETTINGS_HUD) {
                value = m.dHudValue;
                col = sel ? C_AMBER : C_TEXT2;
            } else if (i == SETTINGS_MODE) {
                value = m.dModeValue;
                col = sel ? C_AMBER : C_TEXT2;
            } else if (i == 2) {
                value = m.dStorageValue;
                col = m.dStorageRed ? C_RED : C_TEXT2;
            } else if (i == 3) {
                value = m.dMemValue;
                col = C_TEXT2;
            } else {
                value = m.dAbout;
                col = C_TEXT2;
            }
            text(interactive ? 22f : 18f, col, interactive || (i == 2 && m.dStorageRed));
            float right = interactive && sel ? 474f : 494f;
            float vw = Math.min(tp.measureText(value), 230f);
            fit(c, value, right - vw, y + 34f, 230f, 0);
            if (interactive && sel) {
                triangle(c, right - vw - 14f, y + 27f, 10f, LEFT, C_AMBER);
                triangle(c, 488f, y + 27f, 10f, RIGHT, C_AMBER);
            }
        }
    }

    /** Live HUD preview card on the right of Settings (static layer). */
    private void drawHudPreview(Canvas c) {
        boolean minimal = m.storeState != null && m.storeState.minimalHud;
        roundRect(c, 536f, 148f, 830f, 410f, 14f, C_PANEL);
        c.drawRect(552f, 164f, 814f, 320f, previewSky);
        fill.setColor(0xFF2A2926);
        path.reset();
        path.moveTo(552f, 290f);
        path.lineTo(610f, 250f);
        path.lineTo(650f, 272f);
        path.lineTo(720f, 232f);
        path.lineTo(814f, 284f);
        path.lineTo(814f, 320f);
        path.lineTo(552f, 320f);
        path.close();
        c.drawPath(path, fill);
        if (!minimal) {
            rectFill(c, 552f, 298f, 814f, 320f, C_HUD_BAR);
            rectFill(c, 552f, 298f, 552f + 262f * 0.33f, 299.5f, C_AMBER);
            strokeRound(c, 557f, 302f, 571f, 316f, 2f, C_LINE_STRONG, 1f);
            text(9f, C_TEXT, true);
            c.drawText("M", 561f, 313f, tp);
            c.drawText("1/250  f/2.8  ISO 400", 580f, 313f, tp);
            text(13f, C_RED, true);
            c.drawText("12", 724f, 314f, tp);
            text(9f, C_TEXT2, false);
            c.drawText("/36", 741f, 314f, tp);
        } else {
            roundRect(c, 734f, 300f, 810f, 317f, 3f, C_HUD_BAR);
            text(12f, C_RED, true);
            c.drawText("12", 752f, 313f, tp);
            text(9f, C_TEXT2, false);
            c.drawText("/36", 768f, 313f, tp);
        }
        text(18f, C_TEXT2, false);
        fit(c, minimal ? "Minimal corner counter only" : "Full bottom bar with LED counter", 552f, 354f, 262f, 0);
        text(16f, C_TEXT3, false);
        fit(c, "UP (DISP) toggles while shooting", 552f, 384f, 262f, 0);
    }

    // ------------------------------------------------------------ SHOOTING

    private void drawShooting(Canvas c) {
        RollLog r = m.storeState != null ? m.storeState.activeRoll : null;
        if (r == null) return;
        if (m.demoMode) {
            rectFill(c, 0f, 0f, W, H, C_PANEL);
            text(22f, C_TEXT3, true);
            centered(c, "DEMO MODE (NO SONY CAMERA)", 427f, 220f);
            text(18f, C_TEXT3, false);
            centered(c, "Shutter simulates a shot · MENU for Home", 427f, 252f);
        }
        // never animate while the camera is writing files
        freeze = m.saving;
        boolean minimal = m.storeState.minimalHud;
        if (minimal) {
            drawMinimal(c);
        } else {
            drawClassic(c, r);
        }
    }

    private void drawClassic(Canvas c, RollLog r) {
        // Top banner: saving > transient banner > persistent alert
        if (m.saving) {
            banner(c, m.dAlertLong, BANNER_WARN);
        } else if (m.bannerText != null) {
            popBanner(c, m.bannerText, m.bannerKind);
        } else if (m.dAlertLong != null) {
            banner(c, m.dAlertLong, m.dAlertRed ? BANNER_WARN : BANNER_AMBER);
        }

        rectFill(c, 0f, 420f, W, H, C_HUD_BAR);
        float pc = prog(tCount, 300);
        if (pc < 1f) animArea(0f, 416f, W, H);
        float ec = easeOut(pc);
        float shotNow = r.shotCount() - (1f - ec);
        float prog = r.exposures > 0 ? Math.max(0f, Math.min(1f, shotNow / (float) r.exposures)) : 0f;
        if (prog > 0f) rectFill(c, 0f, 420f, W * prog, 423f, C_AMBER);

        // Mode badge (pops when P/A/S/M changes)
        drawBadge(c, badgePop(), 23f, 18f, 6f, 22f, 8f, m.badgeFlash ? 2.5f : 1.5f);

        drawSlots(c, 74f, 504f, 450f, 458f, 38f, 22f, 20f);

        // LED counter (rolls up by one frame after each shot)
        textCond(36f, C_RED);
        drawRollingCount(c, 528f, 463f, ec, 424f, 476f);
        textCond(36f, C_RED);
        float cw = tp.measureText(m.dCount);
        text(20f, C_TEXT2, false);
        c.drawText(m.dTotal, 530f + cw, 462f, tp);

        // Film + battery
        text(18f, C_TEXT, true);
        fit(c, m.dHudFilm, 838f, 446f, 186f, 2);
        text(16f, C_TEXT2, false);
        fit(c, m.dBatt, 838f, 470f, 186f, 2);
    }

    private void drawMinimal(Canvas c) {
        if (m.bannerText != null && !m.saving) popBanner(c, m.bannerText, m.bannerKind);

        // Idle corner bar
        roundRect(c, 540f, 428f, 840f, 472f, 6f, C_HUD_BAR);
        text(18f, C_TEXT2, true);
        c.drawText(m.dModeLetter, 552f, 457f, tp);
        drawBattery(c, 806f, 444f, C_TEXT2);
        text(18f, C_TEXT2, false);
        float tw = tp.measureText(m.dTotal);
        float totalX = 798f - tw;
        c.drawText(m.dTotal, totalX, 457f, tp);
        textCond(32f, C_RED);
        float cw = tp.measureText(m.dCount);
        float countX = totalX - 2f - cw;
        float pc = prog(tCount, 300);
        if (pc < 1f) animArea(536f, 424f, 844f, 476f);
        drawRollingCount(c, countX, 459f, easeOut(pc), 430f, 470f);
        text(18f, C_TEXT2, false);
        fit(c, m.dShortFilm, 576f, 457f, Math.max(10f, countX - 584f), 0);

        // Bottom-left: alert overrides exposure pill
        if (m.dAlertShort != null) {
            text(18f, m.dAlertRed ? C_TEXT : C_AMBER, true);
            float aw = tp.measureText(m.dAlertShort) + 32f;
            if (m.dAlertRed) {
                roundRect(c, 14f, 428f, 14f + aw, 472f, 6f, C_RED);
            } else {
                roundRect(c, 14f, 428f, 14f + aw, 472f, 6f, C_HUD_BAR);
                strokeRound(c, 14f, 428f, 14f + aw, 472f, 6f, C_AMBER, 2f);
            }
            c.drawText(m.dAlertShort, 30f, 457f, tp);
        } else {
            // exposure pill slides up on any exposure key and fades away when it times out
            float e;
            if (m.expPill) {
                float pin = prog(tPillIn, 200);
                if (pin < 1f) animArea(10f, 420f, 530f, H);
                e = easeOut(pin);
            } else {
                float out = prog(tPillOut, 180);
                if (tPillOut != 0L && out < 1f) animArea(10f, 420f, 530f, H);
                e = tPillOut != 0L && out < 1f ? 1f - out : 0f;
            }
            if (e > 0f) {
                c.save();
                if (e < 1f) c.translate(0f, (1f - e) * 36f);
                gAlpha = (int) (255f * e);
                roundRect(c, 14f, 428f, 524f, 472f, 6f, C_HUD_BAR);
                drawBadge(c, badgePop(), 17f, 16f, 5f, 20f, 7f, 1.5f);
                drawSlots(c, 64f, 520f, 450f, 457f, 34f, 20f, 18f);
                gAlpha = 255;
                c.restore();
            }
        }
    }

    /** Scale of the mode badge for the P/A/S/M change pop (1 = at rest). */
    private float badgePop() {
        float e = prog(tMode, 280);
        if (e >= 1f) return 1f;
        animArea(0f, 416f, 130f, H);
        return 1f + 0.3f * (1f - easeOut(e));
    }

    /**
     * Mode badge centred at (39, 450), scaled by s. The box is scaled by hand and the letter uses a
     * whole-pixel size, so the pop does not force the font engine to re-rasterise at a new matrix every frame.
     */
    private void drawBadge(Canvas c, float s, float hw, float hh, float rad, float textSize, float baseOff,
                           float strokeW) {
        strokeRound(c, 39f - hw * s, 450f - hh * s, 39f + hw * s, 450f + hh * s, rad * s,
                m.badgeFlash ? C_AMBER : C_LINE_STRONG, strokeW);
        text(Math.round(textSize * s), m.badgeFlash ? C_AMBER : C_TEXT, true);
        centered(c, m.dModeLetter, 39f, 450f + baseOff * s);
    }

    /**
     * Draws the frame counter at (x, y). While a shot rolls over (e < 1) the old number slides up and out
     * and the new one slides up into place, clipped to top..bottom. Text paint must already be set.
     */
    private void drawRollingCount(Canvas c, float x, float y, float e, float top, float bottom) {
        if (e >= 1f || countFrom == null) {
            c.drawText(m.dCount, x, y, tp);
            return;
        }
        float dy = bottom - top;
        int base = tp.getColor();
        c.save();
        c.clipRect(x - 40f, top, x + 120f, bottom);
        tp.setColor(withAlpha(base, (int) (255f * (1f - e))));
        float ow = tp.measureText(countFrom);
        float nw = tp.measureText(m.dCount);
        c.drawText(countFrom, x + nw - ow, y - dy * e, tp);
        tp.setColor(withAlpha(base, (int) (255f * e)));
        c.drawText(m.dCount, x, y + dy * (1f - e), tp);
        tp.setColor(base);
        c.restore();
    }

    private static int withAlpha(int color, int alpha) {
        int a = ((color >>> 24) * alpha) / 255;
        return (a << 24) | (color & 0x00FFFFFF);
    }

    /**
     * Transient banner that drops in from above with a small overshoot and fades up. Translation only:
     * a scaled banner made the font engine re-rasterise the whole line every frame.
     */
    private void popBanner(Canvas c, String s, int kind) {
        float e = prog(tBanner, 240);
        if (e >= 1f) {
            banner(c, s, kind);
            return;
        }
        animArea(0f, 0f, W, 72f);
        c.save();
        c.translate(0f, -14f * (1f - easeOutBack(e)));
        gAlpha = (int) (255f * Math.min(1f, e * 2.5f));
        banner(c, s, kind);
        gAlpha = 255;
        c.restore();
    }

    private void drawSlots(Canvas c, float left, float right, float cy, float baseline,
                           float pillH, float activeSize, float dimSize) {
        float sw = (right - left) / 4f;
        int target = -1;
        if (m.focusSlot >= 0 && m.focusSlot < 4 && m.exposureLive
                && ExposureModel.slotAvailable(m.expMode, m.focusSlot, m.apertureKnown)) {
            target = m.focusSlot;
        }
        if (target >= 0) {
            // focus frame glides between slots; it fades in when nothing was focused before
            float pSlot = prog(tSlot, 170);
            if (pSlot < 1f) animArea(left - 4f, cy - pillH / 2f - 4f, right + 4f, cy + pillH / 2f + 4f);
            float e = easeOut(pSlot);
            boolean slide = slotFrom >= 0f;
            float pos = slide ? lerp(slotFrom, target, e) : target;
            slotShown = pos;
            int saved = gAlpha;
            if (!slide) gAlpha = gAlpha * (int) (255f * e) / 255;
            float l = left + sw * pos;
            roundRect(c, l + 3f, cy - pillH / 2f, l + sw - 3f, cy + pillH / 2f, 6f, C_PANEL_HI);
            strokeRound(c, l + 3f, cy - pillH / 2f, l + sw - 3f, cy + pillH / 2f, 6f, C_AMBER, 2.5f);
            gAlpha = saved;
        } else {
            slotShown = -1f;
        }
        for (int s = 0; s < 4; s++) {
            boolean avail = m.exposureLive && ExposureModel.slotAvailable(m.expMode, s, m.apertureKnown);
            boolean active = avail && s == m.focusSlot;
            float l = left + sw * s;
            float cx = l + sw / 2f;
            if (active) {
                text(activeSize, C_AMBER, true);
            } else if (avail) {
                text(activeSize, C_TEXT, true);
            } else {
                text(dimSize, C_DIMMED, false);
            }
            fit(c, m.dSlot[s], cx, baseline, sw - 14f, 1);
        }
    }

    private void banner(Canvas c, String s, int kind) {
        if (s == null) return;
        text(20f, C_TEXT, true);
        float tw = Math.min(tp.measureText(s), 760f);
        float half = tw / 2f + 24f;
        if (kind == BANNER_WARN) {
            roundRect(c, 427f - half, 14f, 427f + half, 56f, 8f, C_RED);
            tp.setColor(a(C_TEXT));
        } else if (kind == BANNER_AMBER) {
            roundRect(c, 427f - half, 14f, 427f + half, 56f, 8f, C_HUD_BAR);
            strokeRound(c, 427f - half, 14f, 427f + half, 56f, 8f, C_AMBER, 2f);
            tp.setColor(a(C_AMBER));
        } else {
            roundRect(c, 427f - half, 14f, 427f + half, 56f, 8f, C_HUD_BAR);
            strokeRound(c, 427f - half, 14f, 427f + half, 56f, 8f, C_LINE_STRONG, 1f);
            tp.setColor(a(C_TEXT));
        }
        fit(c, s, 427f, 42f, 760f, 1);
    }

    // ------------------------------------------------------------ Shared chrome

    private void drawTopBar(Canvas c, String page) {
        line(c, 0f, 46f, W, 46f, C_LINE, 1f);
        fill.setColor(C_AMBER);
        c.drawPath(hexPath, fill);
        fill.setColor(C_BG);
        c.drawCircle(33f, 23f, 3.5f, fill);
        text(18f, C_TEXT, true);
        c.drawText("M·FILM", 50f, 29f, tp);
        float x = 50f + tp.measureText("M·FILM") + 10f;
        tp.setColor(C_LINE_STRONG);
        c.drawText("|", x, 29f, tp);
        x += tp.measureText("|") + 10f;
        text(18f, C_TEXT3, false);
        c.drawText(page, x, 29f, tp);

        float rx = 830f;
        drawBattery(c, rx - 24f, 17f, C_TEXT2);
        rx -= 32f;
        text(18f, C_TEXT2, false);
        float bw = tp.measureText(m.dBatt);
        c.drawText(m.dBatt, rx - bw, 29f, tp);
        rx -= bw + 18f;
        float cw = tp.measureText(m.dCard);
        c.drawText(m.dCard, rx - cw, 29f, tp);
        rx -= cw + 18f;
        if (m.dPill != null) {
            text(16f, C_TEXT, true);
            float pw = tp.measureText(m.dPill) + 44f;
            roundRect(c, rx - pw, 9f, rx, 37f, 14f, C_ROLL_PILL);
            fill.setColor(m.dPillRed ? C_RED : C_AMBER);
            c.drawCircle(rx - pw + 16f, 23f, 4f, fill);
            c.drawText(m.dPill, rx - pw + 28f, 29f, tp);
        }
    }

    private void drawBattery(Canvas c, float x, float y, int color) {
        stroke.setColor(color);
        stroke.setStrokeWidth(1.5f);
        rect.set(x, y, x + 22f, y + 12f);
        c.drawRoundRect(rect, 2f, 2f, stroke);
        rectFill(c, x + 22f, y + 3f, x + 24f, y + 9f, color);
        int pct = m.batteryPct;
        if (pct >= 0) {
            float w = 18f * Math.min(100, pct) / 100f;
            rectFill(c, x + 2f, y + 2f, x + 2f + w, y + 10f, pct <= 15 ? C_RED : color);
        }
    }

    private void drawHints(Canvas c, HintSet hs) {
        line(c, 0f, 434f, W, 434f, C_LINE, 1f);
        float total = 0f;
        for (int i = 0; i < hs.keys.length; i++) {
            text(16f, C_TEXT, true);
            total += keyWidth(hs.keys[i]) + 16f + 8f;
            text(18f, C_TEXT2, false);
            total += tp.measureText(hs.labels[i]);
        }
        total += 22f * (hs.keys.length - 1);
        float f = total > 806f ? 806f / total : 1f;
        c.save();
        if (f < 1f) c.scale(f, f, 24f, 463f);
        float x = 24f;
        for (int i = 0; i < hs.keys.length; i++) {
            x = drawKeycap(c, hs.keys[i], x, 463f) + 8f;
            text(18f, C_TEXT2, false);
            c.drawText(hs.labels[i], x, 463f, tp);
            x += tp.measureText(hs.labels[i]) + 22f;
        }
        c.restore();
    }

    /** Draws a keycap whose text baseline is y; returns its right edge. */
    private float drawKeycap(Canvas c, char[] key, float x, float y) {
        text(16f, C_TEXT, true);
        float kw = keyWidth(key);
        strokeRound(c, x, y - 20f, x + kw + 16f, y + 8f, 6f, C_KEYCAP, 1.5f);
        float tx = x + 8f;
        for (int i = 0; i < key.length; i++) {
            char ch = key[i];
            if (isArrow(ch)) {
                triangle(c, tx + 5f, y - 6f, 9f, ch, C_TEXT);
                tx += 12f;
            } else {
                tp.setColor(C_TEXT);
                oneChar[0] = ch;
                c.drawText(oneChar, 0, 1, tx, y, tp);
                tx += tp.measureText(oneChar, 0, 1);
            }
        }
        return x + kw + 16f;
    }

    private float keyWidth(char[] key) {
        float w = 0f;
        for (int i = 0; i < key.length; i++) {
            if (isArrow(key[i])) {
                w += 12f;
            } else {
                oneChar[0] = key[i];
                w += tp.measureText(oneChar, 0, 1);
            }
        }
        return w;
    }

    private static boolean isArrow(char ch) {
        return ch == UP || ch == DOWN || ch == LEFT || ch == RIGHT;
    }

    /** Filled triangle centred at (cx, cy) of the given size pointing in the arrow char's direction. */
    private void triangle(Canvas c, float cx, float cy, float size, char dir, int color) {
        float h = size / 2f;
        path.reset();
        if (dir == UP) {
            path.moveTo(cx - h, cy + h * 0.8f);
            path.lineTo(cx + h, cy + h * 0.8f);
            path.lineTo(cx, cy - h * 0.8f);
        } else if (dir == DOWN) {
            path.moveTo(cx - h, cy - h * 0.8f);
            path.lineTo(cx + h, cy - h * 0.8f);
            path.lineTo(cx, cy + h * 0.8f);
        } else if (dir == LEFT) {
            path.moveTo(cx + h * 0.8f, cy - h);
            path.lineTo(cx + h * 0.8f, cy + h);
            path.lineTo(cx - h * 0.8f, cy);
        } else {
            path.moveTo(cx - h * 0.8f, cy - h);
            path.lineTo(cx - h * 0.8f, cy + h);
            path.lineTo(cx + h * 0.8f, cy);
        }
        path.close();
        fill.setColor(color);
        c.drawPath(path, fill);
    }

    // ------------------------------------------------------------ Primitives

    private void text(float size, int color, boolean bold) {
        tp.setTextSize(size);
        tp.setColor(a(color));
        tp.setTypeface(bold ? fBold : fRegular);
    }

    /** Barlow Condensed SemiBold, for big names and numbers (as on the ML screens). */
    private void textCond(float size, int color) {
        tp.setTextSize(size);
        tp.setColor(a(color));
        tp.setTypeface(fCond);
    }

    /**
     * Letter-spaced text (Android 2.3 has no letterSpacing), drawn a glyph at a time without allocating.
     * align: 0 = left at x, 1 = centred on x, 2 = right edge at x.
     */
    private void tracked(Canvas c, String s, float x, float y, float track, int align) {
        if (s == null) return;
        int n = s.length();
        if (n == 0) return;
        float tw = tp.measureText(s) + track * (n - 1);
        float px = align == 1 ? x - tw / 2f : (align == 2 ? x - tw : x);
        for (int i = 0; i < n; i++) {
            oneChar[0] = s.charAt(i);
            c.drawText(oneChar, 0, 1, px, y, tp);
            px += tp.measureText(oneChar, 0, 1) + track;
        }
    }

    /** color with the current fade (gAlpha) applied. */
    private int a(int color) {
        return gAlpha >= 255 ? color : withAlpha(color, gAlpha);
    }

    private void centered(Canvas c, String s, float cx, float y) {
        if (s == null) return;
        c.drawText(s, cx - tp.measureText(s) / 2f, y, tp);
    }

    /** Draws s shrunk to fit maxW. align: 0 = left at x, 1 = centred on x, 2 = right edge at x. */
    private void fit(Canvas c, String s, float x, float y, float maxW, int align) {
        if (s == null || s.length() == 0) return;
        float size = tp.getTextSize();
        float tw = tp.measureText(s);
        if (tw > maxW && tw > 0f) {
            // whole-pixel size keeps the glyph cache warm (see drawCanister)
            tp.setTextSize(Math.max(1f, (float) Math.floor(size * maxW / tw)));
            tw = tp.measureText(s);
        }
        float dx = align == 1 ? x - tw / 2f : (align == 2 ? x - tw : x);
        c.drawText(s, dx, y, tp);
        tp.setTextSize(size);
    }

    private void rectFill(Canvas c, float l, float t, float r, float b, int color) {
        fill.setColor(a(color));
        c.drawRect(l, t, r, b, fill);
    }

    private void roundRect(Canvas c, float l, float t, float r, float b, float rad, int color) {
        fill.setColor(a(color));
        rect.set(l, t, r, b);
        c.drawRoundRect(rect, rad, rad, fill);
    }

    private void strokeRound(Canvas c, float l, float t, float r, float b, float rad, int color, float width) {
        stroke.setColor(a(color));
        stroke.setStrokeWidth(width);
        rect.set(l, t, r, b);
        c.drawRoundRect(rect, rad, rad, stroke);
    }

    private void line(Canvas c, float x1, float y1, float x2, float y2, int color, float width) {
        stroke.setColor(a(color));
        stroke.setStrokeWidth(width);
        c.drawLine(x1, y1, x2, y2, stroke);
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
