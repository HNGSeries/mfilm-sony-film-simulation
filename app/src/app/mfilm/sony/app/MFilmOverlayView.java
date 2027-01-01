package app.mfilm.sony.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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
import android.graphics.Region;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

import app.mfilm.sony.roll.ExposureModel;
import app.mfilm.sony.roll.DisplayShape;
import app.mfilm.sony.roll.FilmCatalog;
import app.mfilm.sony.roll.Lang;
import app.mfilm.sony.roll.RollLog;
import app.mfilm.sony.roll.RollStore;

/**
 * M-Film 0.3.4 "Film OS" Canvas UI (Mina's ui-spec-0.3.1.md + 0.3.2 canister/motion + 0.3.3 smoothness pass
 * + 0.3.4 Barlow type and cached layers).
 *
 * Draws on a logical canvas 854 wide, scaled to the 640x480 framebuffer, which the camera stretches onto its
 * display. The canvas is as high as the display's own shape asks for ({@link #setDisplayAspect}): 480 on the
 * 16:9 LCD of the A5000 and the a6000 class, 640 on the 4:3 LCD of the a7, RX and HX bodies and in every EVF,
 * so shapes come out square and the screen is filled on all of them. The coordinates in this class are those of
 * the 480 layout; what is given extra room moves down by a share of {@link #ex} (see {@link #down}).
 * Every Paint, Path, RectF, Matrix and gradient is created once in the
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
    static final int SCREEN_BOOT = 5;
    static final int SCREEN_DARK = 6;
    static final int SCREEN_DEVELOP = 7;
    static final int SCREEN_PRINTS = 8;
    static final int SCREEN_SUPPORT = 9;

    static final int HOME_HERO = 0;
    static final int HOME_CHANGE = 1;
    static final int HOME_SETTINGS = 2;
    static final int HOME_EXIT = 3;
    static final int HOME_DARK = 4;
    static final int[] HOME_WITH_ROLL = {HOME_HERO, HOME_CHANGE, HOME_DARK, HOME_SETTINGS, HOME_EXIT};
    static final int[] HOME_NO_ROLL = {HOME_HERO, HOME_DARK, HOME_SETTINGS, HOME_EXIT};

    /** Rows of Settings on screen at once (the list scrolls). */
    static final int SETTINGS_VISIBLE = 7;
    /** The same on a higher layout (see setDisplayAspect). */
    int settingsRows = SETTINGS_VISIBLE;
    static final float SET_Y0 = 112f;
    static final float SET_PITCH = 44f;

    static final int BANNER_INFO = 0;
    static final int BANNER_WARN = 1;
    static final int BANNER_AMBER = 2;

    static final float W = 854f;
    /** The layout's height on a 16:9 display. */
    static final float H0 = DisplayShape.BASE_H;
    /** The layout's height on the display now showing the app, and how much more than H0 that is. */
    float H = H0;
    float ex = 0f;

    // Design tokens (ui-spec-0.3.1 section 2)
    static final int C_BG = 0xFF0B0B0A;
    /** The background on a 12-bit screen: a level the panel shows exactly, so dithered light fades into it. */
    static final int C_BG_EXACT = 0xFF000000;
    static final int C_PANEL = 0xFF141413;
    /** Two 4-bit steps above the background and one above a panel, so a selection shows on a 12-bit screen. */
    static final int C_PANEL_HI = 0xFF242321;
    static final int C_LINE = 0xFF2B2A27;
    static final int C_LINE_STRONG = 0xFF3D3B37;
    static final int C_TEXT = 0xFFECE8E1;
    static final int C_TEXT2 = 0xFFB0A99F;
    static final int C_TEXT3 = 0xFF7A756E;
    static final int C_AMBER = 0xFFECA834;
    static final int C_AMBER_DIM = 0xFF9C6E20;
    static final int C_RED = 0xFFE0442F;
    static final int C_GREEN = 0xFF33DD66;
    static final int C_DIMMED = 0xFF5C5852;
    static final int C_KEYCAP = 0xFF4A4742;
    static final int C_HUD_BAR = 0xE60B0B0A;
    static final int C_SHEET = 0xFF161615;
    static final int C_SCRIM = 0x99000000;
    static final int C_EXP_CHIP = 0xFF221B0F;
    static final int C_ROLL_PILL = 0xFF1A1918;
    static final int C_SPOOL = 0xFF2C2B29;
    static final int C_LEADER = 0xFF3A2F26;
    static final int C_SLOT_EMPTY = 0xFF2A2926;
    static final int C_DIAL_INNER = 0xFF181817;
    static final int C_LABEL_BAND = 0xE6141413;

    static final char UP = '▲';
    static final char DOWN = '▼';
    static final char LEFT = '◄';
    static final char RIGHT = '►';

    static final String[] NUM = new String[100];

    static {
        for (int i = 0; i < NUM.length; i++) NUM[i] = Integer.toString(i);
    }

    static final String[] SLOT_NAMES = {"SS", "F", "ISO", "EV"};
    static final String[] SETTINGS_CAPS = new String[Settings.ROWS];

    static {
        for (int i = 0; i < Settings.ROWS; i++) SETTINGS_CAPS[i] = Settings.LABELS[i].toUpperCase(Locale.US);
    }

    // Shelf carousel slots k = -3..3 (index k + 3); the two outer slots sit off-screen for the slide.
    // Values are the canister body width u; a 135 cartridge drawn by drawCanister is about 2u tall.
    static final float[] CAR_CX = {-40f, 120f, 262f, 427f, 592f, 734f, 894f};
    static final float[] CAR_U = {34f, 46f, 62f, 86f, 62f, 46f, 34f};
    static final float[] CAR_DIM = {255f, 166f, 89f, 0f, 89f, 166f, 255f};
    static final float SHELF_FLOOR = 266f;
    /** Logical rows the shelf's C band covers (everything a slide redraws), and the selected film's text. */
    static final float BAND_T = 48f;
    static final float BAND_B = 400f;
    static final float TXT_T = 292f;
    static final float TXT_B = 400f;
    /** On a higher layout the canisters are canK times larger and the shelf's parts stand this much lower. */
    float canK = 1f;
    float shFloor = SHELF_FLOOR;
    float shDots;
    float shText;
    float shChips;
    /** Settings on a higher layout: the list and card, how much longer the card is, its picture and its help. */
    float setDy;
    float setLong;
    float setPic;
    float setHelp;
    /** Outer radius of a starred canister's star at the centre slot (u 86). */
    static final float STAR_R0 = 86f * 0.13f;
    static final int CAR_SLOTS = 7;
    static final int MAX_FRAME_ROWS = 10;

    // Canister sprites. The pictures are drawn off the camera (art/canisters) and shipped in assets/cans, one
    // per film and size, already squeezed for the 640x480 framebuffer, so a canister at rest is a plain copy.
    // 0..2 are the shelf's slot widths, largest first: a shelf canister of width u is copied from the smallest
    // of them that is at least u wide. Each carries the dimming of its slot (SPRITE_DIM), so nothing is blended
    // at rest. 3 is the small one of the darkroom's list, 4 the one with its leader out on HOME.
    static final float[] SPRITE_U = {86f, 62f, 46f, 28f, 76f};
    static final String[] SPRITE_FILE = {"86", "62", "46", "28", "76l"};
    static final int[] SPRITE_DIM = {0, 89, 166, 0, 0};
    static final int SPRITE_LIST = 3;
    static final int SPRITE_LEADER = 4;
    static final int SPRITE_SLOTS = 24;
    /** How the pictures in assets/cans are laid out (art/canisters/render.py box()). */
    static final float ASSET_SX = 640f / 854f;
    static final int ASSET_PAD = 2;
    static final float CAN_LEFT = 0.56f;
    static final float CAN_RIGHT = 0.72f;
    static final float CAN_RIGHT_LEADER = 1.34f;
    static final float CAN_FLOOR = 2.03f;
    static final int DIM_STEPS = 32;
    /** Set by the PC preview (tools/ui-preview) to read assets from a folder instead of the APK. */
    static File assetDir;

    // Which parts of a screen a draw pass paints.
    static final int LAYER_ALL = 0;
    static final int LAYER_BG = 1;
    static final int LAYER_FG = 2;

    /** Target frame period. The next frame is posted FRAME_MS after the previous one started, not after it ended. */
    static final int FRAME_MS = 16;
    /** Furthest the shelf may lag behind its cursor (in slots) when keys or the dial are pressed quickly. */
    static final float SHELF_MAX_LAG = 1.35f;

    /** Number of rows on HOME for the current state. */
    static int homeItemCount(UiModel m) {
        return hasRoll(m) ? HOME_WITH_ROLL.length : HOME_NO_ROLL.length;
    }

    /** HOME_* id of row i (Change film only exists while a roll is loaded). */
    static int homeItem(UiModel m, int i) {
        int[] rows = hasRoll(m) ? HOME_WITH_ROLL : HOME_NO_ROLL;
        return rows[clamp(i, 0, rows.length - 1)];
    }

    /** A finished roll in the darkroom's list. */
    static final class DarkRoll {
        RollLog roll;
        FilmCatalog.Film film;
        String label = "";
        String name = "";
        String meta = "";
        String status = "";
        /** 0 waiting to be developed, 1 partly, 2 all developed, 3 cannot be (no RAW), 4 still in the camera. */
        int statusKind;
        int raw;
        int prints;
    }

    static boolean hasRoll(UiModel m) {
        return m.storeState != null && m.storeState.activeRoll != null;
    }

    static final class UiModel {
        int screen = SCREEN_SHELF;
        int homeCursor = 0;

        // Shelf
        int groupIndex = 0; // 0 = FAVORITES (the starred films), 1..4 = FilmCatalog groups 0..3
        List<FilmCatalog.Film> visibleFilms;
        int filmCursor = 0;
        int expCursor = 2; // 36
        /** A line shown over the shelf for a moment ("Starred", "Favorites are full"); null = none. */
        String shelfNote;
        boolean shelfNoteWarn;
        /** A roll is being loaded: the shelf gives way to the film threading onto the take-up spool. */
        boolean loading;
        FilmCatalog.Film loadFilm;
        String dLoadName = "";
        String dLoadSub = "";

        // Roll sheet
        boolean sheetOpen;
        boolean sheetThenLoad;

        int settingsCursor = 0;
        int settingsTop = 0;

        // Start-up mark and rewind
        String dBootLine = "";
        boolean rewinding;

        // Darkroom: the rolls, the developing screen, the prints
        List<DarkRoll> darkRolls;
        int darkCursor;
        int darkTop;
        String dDarkSub = "";
        String dDevTitle = "";
        String dDevFrame = "";
        String dDevStage = "";
        Bitmap devPreview;
        /** Its size in the layout (0 = as many pixels as it has). */
        float devPreviewW;
        float devPreviewH;
        int devAlpha = 255;
        int devPermille;
        /** PanelPower level while a roll develops: 0 lit, 1 dimmed (the screen is drawn nearly black), 2 off. */
        int devRest;
        boolean devDone;
        boolean devError;
        boolean devStopping;
        Bitmap printBmp;
        String dPrintMsg = "";
        boolean printBusy;
        boolean printInfo = true;
        String dPrintLeft = "";
        String dPrintMid = "";
        String dPrintRight = "";
        String displayInfo = "";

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
        /** The camera's flash mode as it reads back ("on", "auto", "off"), or null if unknown. */
        String flashMode;
        /** The camera has shown that the pop-up flash is up (false: down, or not known yet). */
        boolean flashUp;
        /** Settings > AF point = Movable: the spot's place, -1000..1000 across the picture (0, 0 = middle). */
        boolean afShown;
        /** ENTER pressed on the viewfinder: the arrows move the AF point until ENTER again. */
        boolean afMoving;
        int afX;
        int afY;
        /** The shutter button is held half and the camera says it is in focus: the green dot. */
        boolean inFocus;
        /** Where live view's picture lies on the screen, in the layout (854 wide, 480 high or more). */
        float lvL = 66.7f, lvT = 0f, lvR = 787.3f, lvB = 480f;
        /** Goes up each time the flash comes up or starts charging: the mark blinks on a change. */
        int flashPops;
        /** The camera says the flash is charging. */
        boolean flashCharging;
        /** Live view shows a magnified part of the picture, and how many times larger ("5.9x", "" if not known). */
        boolean magnified;
        String dMag = "";
        boolean expPill;
        /** Settings > Film ISO is Locked and a roll is loaded: the ISO slot cannot be chosen. */
        boolean isoLocked;

        RollStore.State storeState;
        boolean demoMode;
        boolean saving;
        boolean jpegOnly;
        /** Sony #15 / #11: still RAW only after the controller tried RAW+JPG (the camera refused). */
        boolean rawOnly;
        /** Issue #285: the camera drive mode is not single (read at open, or one press made several photos). */
        boolean driveNotSingle;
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
        final boolean[] dCanStar = new boolean[CAR_SLOTS];
        boolean dShelfStar;
        boolean dShelfEmptyFav;
        String dRollMeta = "";
        String dRollQuality = "";
        boolean dRollQualityRed;
        /** Rows of last frames ROLL has room for: 4, more on a display higher than 16:9. */
        int frameRows = 4;
        final String[] dFrameNo = new String[MAX_FRAME_ROWS];
        final String[] dFrameFile = new String[MAX_FRAME_ROWS];
        final String[] dFrameInfo = new String[MAX_FRAME_ROWS];
        int dFrameCount;
        String dSheetTitle = "";
        String dSheetBody = "";
        String dSheetAction = "";
        String dHudValue = "";
        String dHomeSetSub = "";
        String dModeValue = "";
        String dStorageValue = "";
        boolean dStorageRed;
        String dMemValue = "";
        String dAbout = "";
        String dAboutMore = "";
        final String[] dSet = new String[Settings.ROWS];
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
                dRollLabel = Lang.f("ROLL {0}", r.rollId());
                if (jpegOnly) {
                    dPill = Lang.t("JPEG ONLY!");
                    dPillRed = true;
                } else if (rawOnly) {
                    dPill = Lang.t("RAW ONLY!");
                    dPillRed = true;
                } else if (full) {
                    dPill = Lang.t("END OF ROLL");
                    dPillRed = true;
                } else {
                    dPill = dShortFilm + " " + r.shotCount() + "/" + r.exposures;
                    dPillRed = false;
                }
                dHomeStatusRed = full;
                dHomeStatus = full ? Lang.t("End of roll · rewind to load")
                        : Lang.f("{0} shot · {1} left", r.shotCount(), r.remainingCount());
                if (full) {
                    dHeroTitle = Lang.f("Finish Roll {0}", r.rollId());
                    dHeroSub = Lang.f("{0} of {1} · rewind to load next", r.shotCount(), r.exposures);
                } else {
                    dHeroTitle = dRollName + " · " + Lang.f("{0} of {1}", r.shotCount(), r.exposures);
                    dHeroSub = Lang.f("{0} left · last frames · rewind roll", r.remainingCount());
                }
                String group = dRollFilm != null && dRollFilm.group >= 0 && dRollFilm.group + 1 < FilmCatalog.GROUP_NAMES.length
                        ? Lang.t(FilmCatalog.GROUP_NAMES[dRollFilm.group + 1]) : Lang.t("FILM");
                dRollMeta = group + " · ISO " + (dRollFilm != null ? dRollFilm.iso : 0)
                        + " · " + Lang.f("{0} exposures", r.exposures);
                dRollQualityRed = jpegOnly;
                dRollQuality = (jpegOnly ? Lang.t("JPEG ONLY!") : storage) + " · " + freeText(cardFreeMb);
                int n = r.frames.size();
                dFrameCount = Math.min(frameRows, n);
                for (int i = 0; i < dFrameCount; i++) {
                    RollLog.Frame f = r.frames.get(n - 1 - i);
                    dFrameNo[i] = "#" + f.no;
                    dFrameFile[i] = f.filename;
                    String fs = f.fstop != null ? f.fstop : "";
                    dFrameInfo[i] = f.jpegOnly ? (fs.length() > 0 ? fs + " [JPG]" : "[JPG]") : fs;
                }
                dSheetTitle = full ? Lang.f("Roll {0} is finished", r.rollId()) : Lang.f("Rewind Roll {0}?", r.rollId());
                dSheetBody = Lang.f("Closes {0} for the darkroom. Photos in DCIM stay untouched.",
                        RollLog.fileNameFor(r.rollNumber));
                dSheetAction = Lang.t(sheetThenLoad ? "Rewind & Load" : "Rewind & New Roll");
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
                dHeroTitle = Lang.t("Load film");
                dHeroSub = Lang.t("Choose a stock and start shooting");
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
                dShelfDesc = Lang.t(f.desc);
                dIsoVal = Integer.toString(f.iso);
                dProcVal = f.process;
                List<String> fav = storeState != null ? storeState.favorites : null;
                dShelfStar = fav != null && fav.contains(f.key);
                dShelfEmptyFav = false;
                for (int k = -3; k <= 3; k++) {
                    int idx = cur + k;
                    if (nFilms >= 5) idx = (idx % nFilms + nFilms) % nFilms;
                    FilmCatalog.Film cf = (idx >= 0 && idx < nFilms) ? visibleFilms.get(idx) : null;
                    dCanFilm[k + 3] = cf;
                    dCanStar[k + 3] = cf != null && fav != null && fav.contains(cf.key);
                }
            } else {
                dShelfEmptyFav = groupIndex == 0;
                dShelfBrand = "";
                dShelfName = Lang.t(dShelfEmptyFav ? "No favorites yet" : "No films");
                dShelfDesc = dShelfEmptyFav ? Lang.t("DOWN for the other shelves, then MOVIE stars a film (up to 5)") : "";
                dIsoVal = "";
                dProcVal = "";
                dShelfStar = false;
                for (int k = 0; k < CAR_SLOTS; k++) {
                    dCanFilm[k] = null;
                    dCanStar[k] = false;
                }
            }
            dExpVal = Integer.toString(RollStore.EXPOSURE_CHOICES[clamp(expCursor, 0, RollStore.EXPOSURE_CHOICES.length - 1)]);

            // Settings
            dHudValue = Settings.valueName(storeState, Settings.HUD);
            dHomeSetSub = Lang.f("{0} viewfinder · Camera status", dHudValue);
            dModeValue = (expMode >= ExposureModel.MODE_M && expMode <= ExposureModel.MODE_P)
                    ? (ExposureModel.MODE_LETTERS[expMode] + " · " + Lang.t(ExposureModel.MODE_NAMES[expMode])) : "--";
            dStorageRed = jpegOnly || rawOnly;
            dStorageValue = jpegOnly ? Lang.t("JPEG ONLY!") : rawOnly ? Lang.t("RAW ONLY!") : storage;
            dMemValue = Lang.f("Heap {0}", heapShort) + " · " + dCard;
            dAbout = versionText;
            dAboutMore = uiPerf.length() > 0 ? uiPerf + " · " + displayInfo : displayInfo;
            for (int i = 0; i < Settings.ROWS; i++) {
                if (i == Settings.MODE) dSet[i] = dModeValue;
                else if (i == Settings.STORAGE) dSet[i] = dStorageValue;
                else if (i == Settings.MEMORY) dSet[i] = dMemValue;
                else if (i == Settings.ABOUT) dSet[i] = dAbout;
                else if (i == Settings.SUPPORT) dSet[i] = Lang.t("Coffee & socials");
                else dSet[i] = Settings.valueName(storeState, i);
            }

            // Shooting
            dModeLetter = ExposureModel.letter(expMode);
            dSlot[ExposureModel.SLOT_SS] = ExposureModel.formatShutter(ssNum, ssDen);
            dSlot[ExposureModel.SLOT_F] = ExposureModel.formatAperture(apertureX100);
            dSlot[ExposureModel.SLOT_ISO] = ExposureModel.formatIso(iso);
            dSlot[ExposureModel.SLOT_EV] = ExposureModel.formatEv(ev);
            isoLocked = r != null && Settings.on(storeState, Settings.ISO_LOCK);

            dAlertRed = true;
            if (saving) {
                dAlertLong = Lang.t("SAVING... DO NOT POWER OFF");
                dAlertShort = dAlertLong;
            } else if (jpegOnly) {
                dAlertLong = Lang.t("JPEG ONLY! SET RAW+JPG");
                dAlertShort = Lang.t("JPEG ONLY!");
            } else if (rawOnly) {
                dAlertLong = Lang.t("RAW ONLY - SET RAW+JPG");
                dAlertShort = Lang.t("RAW ONLY!");
            } else if (cardLow) {
                dAlertLong = Lang.t("CARD LOW (<100 MB)");
                dAlertShort = Lang.t("CARD LOW!");
            } else if (r != null && r.isFull()) {
                dAlertLong = Lang.t("ROLL COMPLETE - PRESS ENTER");
                dAlertShort = Lang.t("ROLL COMPLETE (ENTER)");
                dAlertRed = false;
            } else if (driveNotSingle) {
                dAlertLong = Lang.t("DRIVE MODE NOT SINGLE - SET SINGLE");
                dAlertShort = Lang.t("SET DRIVE SINGLE!");
            } else {
                dAlertLong = null;
                dAlertShort = null;
            }
        }

        static String storageLabel(String fmt) {
            if (fmt == null) return "RAW+JPG";
            String f = fmt.toLowerCase(Locale.US);
            if (f.equals("rawjpeg")) return "RAW+JPG";
            if (f.equals("raw")) return "RAW";
            return fmt.toUpperCase(Locale.US);
        }

        static String freeText(long mb) {
            if (mb >= 1024) return Lang.f("{0} GB free", String.format(Locale.US, "%.1f", mb / 1024.0));
            if (mb >= 0) return Lang.f("{0} MB free", mb);
            return Lang.t("card ?");
        }

        /** "HP5 Plus 400" -> "HP5", "Portra 400" -> "Portra 400" (names up to 10 chars stay whole). */
        static String shortLabel(String name) {
            if (name == null) return "";
            if (name.length() <= 10) return name;
            int sp = name.indexOf(' ');
            return sp > 0 ? name.substring(0, sp) : name.substring(0, 10);
        }
    }

    static final class HintSet {
        final char[][] keys;
        final String[] labels;

        HintSet(String[] pairs) {
            int n = pairs.length / 2;
            keys = new char[n][];
            labels = new String[n];
            for (int i = 0; i < n; i++) {
                keys[i] = pairs[2 * i].toCharArray();
                labels[i] = Lang.t(pairs[2 * i + 1]);
            }
        }
    }

    final UiModel m;
    final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint previewSky = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint ramp = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF rect = new RectF();
    final Path path = new Path();
    final Path hexPath = new Path();
    final Path pointerPath = new Path();
    final Matrix matrix = new Matrix();
    final LinearGradient metalGrad;
    final LinearGradient cylGrad;
    final char[] oneChar = new char[1];
    final char[] digits = new char[8];
    final RectF rect2 = new RectF();
    final Path sil = new Path();
    final float[] carP = new float[CAR_SLOTS];
    final int[] carOrder = new int[CAR_SLOTS];
    /** Global alpha (0..255) applied by text() and the fill/stroke primitives, for fades. */
    int gAlpha = 255;
    final HudPainter hudP;
    final ScenePainter scenes;
    /** Settings.SCREEN_*: how gradients and pictures are brought to what the camera's screen can show. */
    int screenMode = -1;
    /** The background colour for that screen (C_BG, or C_BG_EXACT on a 12-bit one). */
    int cBg = C_BG;
    /** Sliding and fading are skipped (Settings > Motion off). */
    boolean motionOff;
    /** Run once when the start-up mark has played. */
    Runnable bootDone;
    boolean bootStarted;
    boolean bootFired;

    // ---- Type (Barlow from app/assets/fonts, system font if an asset is missing)
    Typeface fRegular;
    Typeface fBold;
    Typeface fCond;
    /** Place in Lang.CODES of the language the camera is set to (the activity finds it at start). */
    int autoLang = Lang.EN;
    private int langApplied = -2;
    private String fontSet;
    private String langNote = "en";
    String fontState;

    // ---- Cached layers (UI thread only)
    /** What the current draw pass paints: LAYER_ALL (no cache), LAYER_BG (into bgBmp) or LAYER_FG (over it). */
    int layer = LAYER_ALL;
    Bitmap bgBmp;
    Canvas bgCanvas;
    boolean bgValid;
    int bgKeyBuilt;
    /** What the layer was last painted for: bgKey(false), the screen, and whether bgBmp holds a whole layer. */
    int bgBaseBuilt;
    int bgScreenBuilt = -1;
    boolean bgBuiltOnce;
    boolean cacheFailed;
    /** Set by the PC preview to draw everything every frame, to compare with the cached layer. */
    boolean noLayers;
    final Paint bmpPaint = new Paint();
    /** The cached layer copied smoothly while a squeeze is on. */
    final Paint fixPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    /** M-Film's own screens squeezed side to side on a display wider than 16:9 (none of the bodies' own is). */
    float fixX = 1f;
    long stBgBuilds;
    // Canister sprites, least recently used slot is reused
    final FilmCatalog.Film[] spFilm = new FilmCatalog.Film[SPRITE_SLOTS];
    final int[] spSize = new int[SPRITE_SLOTS];
    final Bitmap[] spBmp = new Bitmap[SPRITE_SLOTS];
    final long[] spUsed = new long[SPRITE_SLOTS];
    long spClock;
    long stSprites;
    final Paint spPaint = new Paint();
    /** Shelf depth dimming as a colour filter that blends a sprite toward the background, by DIM_STEPS levels. */
    final PorterDuffColorFilter[] dimFilter = new PorterDuffColorFilter[DIM_STEPS + 1];
    final RectF spDst = new RectF();

    // ---- The shelf's moving part drawn in C (NativeUi), UI thread only
    /** Set at launch: libmfilmui loaded, no MFILM/JAVAUI.TXT, and the body's pixels suit C (UiEngine). */
    boolean nativeShelf;
    /** Device rows [bandY0, bandY1) that C draws whole on each shelf frame: the static layer, shadows, canisters,
     *  stars and the film's text. */
    Bitmap band;
    int bandY0;
    int bandY1;
    /** This frame's band went to the screen, so drawShelf leaves out what C drew. */
    boolean bandDrawn;
    boolean bandText;
    /** Slots whose canister had no sprite for C (Java draws them over the band). */
    final boolean[] bandMissing = new boolean[CAR_SLOTS];
    /** The first thing C could not do; after a failure the shelf stays in Java. */
    String bandError;
    int bandFails;
    /** The selected film's three lines, painted once per film (device rows from txtY0). */
    Bitmap txtBmp;
    int txtY0;
    String txtKey;
    long stTxtPaints;
    /** A starred canister's star with its backing disc, painted once at the centre slot's size. */
    Bitmap starBmp;
    /** Moving frames and their draw time by screen (SCREEN_*), for the log. */
    final long[] stScrFrames = new long[10];
    final long[] stScrNs = new long[10];
    final long[] stScrMax = new long[10];
    /** Static layers painted again whole, and only around the Settings card (its cursor moved). */
    long stBgPartial;
    long stShelfFrames;
    long stShelfNs;
    long stShelfMaxNs;
    long stBandFrames;
    long stBandNs;

    // ---- Motion state (UI thread only; all times are SystemClock.uptimeMillis, 0 = idle)
    long frameNow;
    boolean animPending;
    boolean freeze;
    // Area (logical coords) that the running animations touch; only that part is redrawn next frame.
    final RectF dirty = new RectF();
    /** How far down shift() has moved what is being drawn, for animArea. */
    float areaDy;
    boolean dirtyAny;
    boolean dirtyFull;
    float shelfFrom;
    // Frame-time statistics of animated frames, logged on pause and shown in Settings > About.
    long stFrames;
    long stDrawNs;
    long stMaxNs;
    long stAnimMs;
    long stBurstStart;
    boolean stInBurst;
    /** When the last animated frame was drawn, and the longest wait between two frames of one burst. */
    long stLastFrame;
    long stMaxGap;
    int pScreen = -1;
    int pFilmCursor;
    int pGroup;
    int pHome;
    int pSettings;
    int pFocus = ExposureModel.SLOT_NONE;
    int pMode = ExposureModel.MODE_UNKNOWN;
    int pShot = -1;
    int pRollNo = -1;
    boolean pSheet;
    boolean pPill;
    boolean pRewinding;
    long tRewind;
    boolean pLoading;
    long tLoad;
    String pBanner;
    int pFlashPops;
    /** When the flash mark last started its short "charging" blink (the flash came up). */
    long tFlash;
    String pCount = "0";
    long tScreen;
    long tShelf;
    long tTab;
    long tHomeSel;
    long tSetSel;
    long tSheet;
    long tBanner;
    long tMode;
    long tSlot;
    long tPillIn;
    long tPillOut;
    long tCount;
    int shelfDir = 1;
    boolean homeSelValid;
    float homeSelTop;
    float homeSelBot;
    float homeFromTop;
    float homeFromBot;
    boolean setSelValid;
    float setSelY;
    float setFromY;
    boolean tabValid;
    float tabX;
    float tabFromX;
    float slotShown = -1f;
    float slotFrom = -1f;
    String countFrom;
    boolean countPending;

    HintSet hintsHome, hintsHomeNoRoll, hintsShelf, hintsShelfNoRoll, hintsRoll, hintsSettings, hintsSettingsOpen;

    /** The key hints in the current language (built at start and again when the language changes). */
    void buildHints() {
        hintsHome = new HintSet(new String[] {
            "" + UP + DOWN, "Select", "ENTER", "Open", "PLAY", "Rewind", "MENU/TRASH", "Camera"});
        hintsHomeNoRoll = new HintSet(new String[] {
            "" + UP + DOWN, "Select", "ENTER", "Open", "MENU/TRASH", "Exit"});
        hintsShelf = new HintSet(new String[] {
            "" + LEFT + RIGHT + "/DIAL", "Film", "" + UP + DOWN, "Shelf", "PLAY", "Exp", "MOVIE", "Favorite",
            "ENTER", "Load", "TRASH", "Back"});
        hintsShelfNoRoll = new HintSet(new String[] {
            "" + LEFT + RIGHT + "/DIAL", "Film", "" + UP + DOWN, "Shelf", "PLAY", "Exp", "MOVIE", "Favorite",
            "ENTER", "Load", "TRASH", "Home"});
        hintsRoll = new HintSet(new String[] {
            "ENTER", "Rewind roll", "TRASH/MENU", "Back"});
        hintsSettings = new HintSet(new String[] {
            "" + UP + DOWN, "Select", "" + LEFT + RIGHT + "/ENTER", "Change", "TRASH/MENU", "Back"});
        hintsSettingsOpen = new HintSet(new String[] {
            "" + UP + DOWN, "Select", "ENTER", "Open", "TRASH/MENU", "Back"});
    }

    final char[] keyCtr = "ENTER".toCharArray();
    final char[] keyTrash = "TRASH".toCharArray();
    final Path starPath = new Path();

    MFilmOverlayView(Context ctx, UiModel model) {
        super(ctx);
        this.m = model;
        hudP = new HudPainter(this, model);
        scenes = new ScenePainter(this, model);
        loadFonts("");
        buildHints();
        // dithering and the dimming filters are set up for the screen's colour depth in applyScreenMode()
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
        ramp.setShader(new LinearGradient(552f, 0f, 814f, 0f, 0xFF000000, 0xFF5A4630, Shader.TileMode.CLAMP));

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

    static Typeface loadFont(Context ctx, String asset) {
        try {
            if (assetDir != null) return Typeface.createFromFile(new File(assetDir, asset));
            return Typeface.createFromAsset(ctx.getAssets(), asset);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * The three faces for a language's letters: "" is MFilm-*.ttf (Barlow for Latin, with Cyrillic, Greek and
     * Thai added), "ja", "sc", "tc", "kr" are MFilm-&lt;set&gt;-*.ttf (the same Barlow with that language's
     * characters). False when a face of the set is missing; the base set then falls back to the system's.
     */
    private boolean loadFonts(String set) {
        if (set.equals(fontSet)) return true;
        Context ctx = getContext();
        String pre = "fonts/MFilm-" + (set.length() > 0 ? set + "-" : "");
        Typeface reg = loadFont(ctx, pre + "Medium.ttf");
        Typeface bold = loadFont(ctx, pre + "SemiBold.ttf");
        Typeface cond = loadFont(ctx, pre + "Cond.ttf");
        boolean all = reg != null && bold != null && cond != null;
        if (!all && set.length() > 0) return false;
        fontState = all ? ("Barlow" + (set.length() > 0 ? "+" + set : ""))
                : ("system (missing:" + (reg == null ? " Medium" : "") + (bold == null ? " SemiBold" : "")
                        + (cond == null ? " Condensed" : "") + ")");
        fRegular = reg != null ? reg : Typeface.DEFAULT;
        fBold = bold != null ? bold : Typeface.DEFAULT_BOLD;
        fCond = cond != null ? cond : fBold;
        fontSet = set;
        return true;
    }

    /**
     * Makes the language Settings asks for (Auto: the camera's own) the current one: its texts from
     * assets/lang, the fonts with its letters, the key hints, and every cached layer painted again.
     * English, which needs no file, is what is left when a language cannot be read.
     */
    void applyLanguage() {
        int want = Settings.language(m.storeState);
        if (want < 0 || want >= Lang.CODES.length) want = autoLang;
        if (want < 0 || want >= Lang.CODES.length) want = Lang.EN;
        if (want == langApplied) return;
        langApplied = want;
        String note = Lang.CODES[want];
        if (want == Lang.EN) {
            Lang.useEnglish();
        } else {
            InputStream in = null;
            try {
                String asset = "lang/" + Lang.CODES[want] + ".txt";
                in = assetDir != null ? new FileInputStream(new File(assetDir, asset))
                        : getContext().getAssets().open(asset);
                note += " (" + Lang.load(want, in) + " texts)";
            } catch (IOException e) {
                Lang.useEnglish();
                note += " not read (" + e + "): English";
            } catch (RuntimeException e) {
                Lang.useEnglish();
                note += " not read (" + e + "): English";
            }
        }
        if (!loadFonts(Lang.FONTS[Lang.current()])) {
            // its letters cannot be drawn: English rather than boxes
            Lang.useEnglish();
            loadFonts("");
            note += " fonts missing: English";
        }
        buildHints();
        releaseBg();
        langNote = note + (Settings.language(m.storeState) < 0 ? ", auto" : ", chosen") + ", font " + fontState;
    }

    /** What applyLanguage did, for the log. */
    String langState() {
        return langNote;
    }

    /** "Barlow", or which font assets failed to load (logged at launch). */
    String fontState() {
        return fontState;
    }

    /** Rebuilds derived strings and schedules a redraw (UI thread only). */
    void refresh() {
        if (m.screen == SCREEN_SETTINGS) m.uiPerf = perfShort();
        applyLanguage();
        m.refreshDerived();
        applyScreenMode();
        motionOff = !Settings.on(m.storeState, Settings.MOTION);
        // paint any canister sprite the next slide needs now, before its start time is stamped, so the
        // first frame of the slide is not the one that pays for it (that frame used to jump)
        if (m.screen == SCREEN_SHELF) prewarmSprites();
        noteChanges(SystemClock.uptimeMillis());
        if (bgValid && bgKey() != bgKeyBuilt) bgValid = false;
        invalidate();
    }

    /**
     * Fits the layout to the display now showing the app: aspect is its physical width / height, as DisplayWatch
     * reads it (0 = unknown, laid out for 16:9). A display higher than 16:9 gets a higher layout, whose extra
     * room goes to larger canisters, more rows in the lists and more air; the viewfinder's bars move to its edge.
     */
    void setDisplayAspect(float aspect) {
        float h = DisplayShape.layoutHeight(aspect);
        float x = DisplayShape.squeezeX(aspect);
        if (h == H && x == fixX) return;
        fixX = x;
        if (h != H) {
            H = h;
            ex = h - H0;
            layOut();
            releaseBg();
            releaseSprites();
            homeSelValid = false;
            setSelValid = false;
            m.refreshDerived();
        }
        invalidate();
    }

    /** Shares the extra height out over the screens (all zero on a 16:9 display). */
    private void layOut() {
        canK = 1f + 0.3f * ex / 160f;
        shFloor = SHELF_FLOOR + down(0.55f);
        shDots = down(0.60f);
        shText = down(0.70f);
        shChips = down(0.76f);
        int more = (int) (ex / SET_PITCH);
        settingsRows = SETTINGS_VISIBLE + more;
        setLong = more * SET_PITCH;
        setDy = snap((ex - setLong) / 2f);
        setPic = snap(setLong * 0.25f);
        setHelp = snap(setLong * 0.42f);
        scenes.darkRows = ScenePainter.DARK_ROWS + (int) (ex / ScenePainter.DARK_PITCH);
        m.frameRows = Math.min(MAX_FRAME_ROWS, 4 + (int) (ex / 34f));
    }

    /** A share of the extra height, in whole framebuffer rows (0 on a 16:9 display). */
    float down(float share) {
        return snap(ex * share);
    }

    /** A distance down the layout brought to whole framebuffer rows, so lines and copies stay sharp. */
    float snap(float y) {
        float sy = (getHeight() > 0 ? getHeight() : 480) / H;
        return Math.round(y * sy) / sy;
    }

    /** Draws what follows dy lower, until unshift(c, dy). */
    void shift(Canvas c, float dy) {
        c.save();
        c.translate(0f, dy);
        areaDy += dy;
    }

    void unshift(Canvas c, float dy) {
        areaDy -= dy;
        c.restore();
    }

    /**
     * Sets up for the screen's colour depth (Settings > Screen colour). The A5000 shows the app's layer with
     * about 16 levels a channel, so by default (12-bit) the static layer and the sprites are full colour with
     * their gradients dithered to those levels by {@link Dither}, on a background the panel shows exactly.
     * 16-bit is what 0.3.5 did (an RGB_565 layer dithered by Skia); 24-bit dithers nothing.
     */
    void applyScreenMode() {
        int mode = Settings.get(m.storeState, Settings.SCREEN);
        if (mode == screenMode) return;
        screenMode = mode;
        cBg = mode == Settings.SCREEN_12BIT ? C_BG_EXACT : C_BG;
        boolean skia = mode == Settings.SCREEN_16BIT;
        bmpPaint.setDither(skia);
        fixPaint.setDither(skia);
        spPaint.setDither(skia);
        glow.setDither(skia);
        previewSky.setDither(skia);
        ramp.setDither(skia);
        shade.setDither(skia);
        for (int i = 1; i <= DIM_STEPS; i++) {
            int a = Math.min(255, i * 256 / DIM_STEPS);
            dimFilter[i] = new PorterDuffColorFilter((a << 24) | (cBg & 0x00FFFFFF), PorterDuff.Mode.SRC_ATOP);
        }
        releaseBg();
        releaseSprites();
    }

    /**
     * Hash of everything the cached background layer of the current screen shows. The layer is repainted only
     * when this changes, so the fields here must cover every value a LAYER_BG part reads.
     */
    int bgKey() {
        return bgKey(true);
    }

    /** bgKey, or (cursor false) the same without the Settings cursor, which changes only the card beside the list. */
    int bgKey(boolean cursor) {
        int h = m.screen;
        h = 31 * h + Lang.current();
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
                h = 31 * h + (m.loading ? 1 : 0);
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
                h = 31 * h + (m.rewinding ? 1 : 0);
                break;
            case SCREEN_SETTINGS:
                // all of these show only on the card beside the list (the list itself is the moving layer),
                // so without the cursor none counts: a change repaints just the card (see buildBg)
                if (!cursor) break;
                h = 31 * h + m.settingsCursor;
                h = 31 * h + Settings.hash(m.storeState);
                for (int i = Settings.MODE; i < Settings.ROWS; i++) h = 31 * h + hs(m.dSet[i]);
                h = 31 * h + hs(m.dAboutMore);
                h = 31 * h + (m.dStorageRed ? 1 : 0);
                break;
            case SCREEN_DARK:
                h = 31 * h + hs(m.dDarkSub);
                break;
            default:
                break;
        }
        return h;
    }

    static int hs(String s) {
        return s != null ? s.hashCode() : 0;
    }

    /** False when the screen-sized layer Bitmap cannot be had (then everything is drawn every frame). */
    boolean ensureBg(int w, int h) {
        if (cacheFailed) return false;
        if (bgBmp != null && bgBmp.getWidth() == w && bgBmp.getHeight() == h) return true;
        releaseBg();
        try {
            // full colour, with Dither bringing the gradients to the screen's 16 levels (12-bit) or left as
            // painted (24-bit); RGB_565 dithered by Skia as it is painted in the 16-bit mode
            // ARGB_8888 that Skia knows is opaque, so each frame's copy of it is a plain copy, not a blend
            bgBmp = screenMode == Settings.SCREEN_16BIT ? Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
                    : opaque8888(w, h);
            bgCanvas = new Canvas(bgBmp);
            return true;
        } catch (OutOfMemoryError e) {
            cacheFailed = true;
            releaseBg();
            return false;
        }
    }

    void releaseBg() {
        if (bgBmp != null) bgBmp.recycle();
        bgBmp = null;
        bgCanvas = null;
        bgValid = false;
        bgBuiltOnce = false;
        releaseBand();
    }

    void releaseBand() {
        if (band != null) band.recycle();
        if (txtBmp != null) txtBmp.recycle();
        if (starBmp != null) starBmp.recycle();
        band = null;
        txtBmp = null;
        starBmp = null;
        txtKey = null;
    }

    void bandFail(String why) {
        bandFails++;
        if (bandError == null) bandError = why;
    }

    /** "C", or "java" and why: how the shelf's moving part is drawn (logged with the frame times). */
    String shelfEngine() {
        if (!nativeShelf) return "java";
        if (bandFails > 0) return "java (" + bandError + ")";
        return screenMode == Settings.SCREEN_16BIT ? "java (16-bit screen)" : "C";
    }

    /** False when the shelf cannot be drawn in C this frame (then Java and Skia draw it). */
    boolean bandOk(int w, int h) {
        if (!nativeShelf || bandFails > 0 || cacheFailed || bgBmp == null
                || screenMode == Settings.SCREEN_16BIT) return false;
        float sy = h / H;
        int y0 = Math.max(0, (int) Math.floor(BAND_T * sy));
        int y1 = Math.min(h, (int) Math.ceil((BAND_B + shText) * sy));
        if (y1 <= y0) return false;
        if (band != null && band.getWidth() == w && bandY0 == y0 && bandY1 == y1) return true;
        if (band != null) band.recycle();
        band = null;
        try {
            band = opaque8888(w, y1 - y0);
        } catch (OutOfMemoryError e) {
            band = null;
        }
        if (band == null) {
            bandFail("no memory for the band");
            return false;
        }
        bandY0 = y0;
        bandY1 = y1;
        return true;
    }

    /**
     * A mutable ARGB_8888 Bitmap that Skia may copy to the screen as opaque (no per-pixel blend). Android 2.3 has
     * no setHasAlpha; a copy of an RGB_565 one keeps its opaque flag. Null if memory is short.
     */
    static Bitmap opaque8888(int w, int h) {
        Bitmap b = null;
        try {
            Bitmap o = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            b = o.copy(Bitmap.Config.ARGB_8888, true);
            o.recycle();
        } catch (RuntimeException e) {
            b = null;
        }
        if (b == null) b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        return b;
    }

    /**
     * Draws the shelf's moving part into the band in C: the static layer's rows, then each canister far to near
     * (shadow, sprite, star) and the selected film's text. False (and Java draws the frame) if C fails.
     */
    boolean composeBand(int w, int h) {
        float sx = w / W;
        float sy = h / H;
        float y0 = bandY0;
        int e = NativeUi.rows(band, bgBmp, bandY0);
        if (e != 0) {
            bandFail("rows " + e);
            return false;
        }
        layoutCarousel();
        for (int i = 0; i < CAR_SLOTS; i++) {
            int k = carOrder[i];
            bandMissing[k] = false;
            FilmCatalog.Film f = m.dCanFilm[k];
            float p = carP[k];
            if (f == null || p < -3f || p > 3f) continue;
            float u = slotLerp(CAR_U, p) * canK;
            float cx = slotLerp(CAR_CX, p);
            int dim = (int) slotLerp(CAR_DIM, p);
            e = NativeUi.oval(band, (cx - u * 0.66f) * sx, (shFloor - 4f) * sy - y0,
                    (cx + u * 0.66f) * sx, (shFloor + 6f) * sy - y0, 0x80 * (255 - dim) / 255);
            if (e != 0) {
                bandFail("oval " + e);
                return false;
            }
            if (dim >= 255) continue;
            int si = spriteIndex(u);
            Bitmap b = cacheFailed ? null : sprite(f, si);
            if (b == null) {
                bandMissing[k] = true;
                continue;
            }
            // the same place drawSprite puts it, in device pixels
            float su = SPRITE_U[si];
            float kk = u / su;
            float x0 = (cx - (ASSET_PAD / ASSET_SX + CAN_LEFT * su) * kk) * sx;
            float t0 = (shFloor - (ASSET_PAD + CAN_FLOOR * su) * kk) * sy;
            float kb = kk / spriteK(si);         // against the size the sprite was made for on this display
            float x1 = x0 + b.getWidth() * kb;
            float t1 = t0 + b.getHeight() * kb;
            if (Math.abs(kb - 1f) < 0.001f) {
                x0 = Math.round(x0);
                t0 = Math.round(t0);
                x1 = x0 + b.getWidth();
                t1 = t0 + b.getHeight();
            }
            int base = SPRITE_DIM[si];
            int extra = dim <= base ? 0 : 255 - (255 - dim) * 255 / (255 - base);
            e = NativeUi.pic(band, b, x0, t0 - y0, x1, t1 - y0, extra, cBg, 255);
            if (e != 0) {
                bandFail("canister " + e);
                return false;
            }
            if (m.dCanStar[k] && dim < 200) {
                Bitmap st = starPic(sx, sy);
                if (st != null) {
                    float ks = Math.max(5f, u * 0.13f) / STAR_R0;
                    float scx = (cx + u * 0.5f) * sx;
                    float scy = (shFloor - u * 1.78f) * sy - y0;
                    float hw = st.getWidth() * ks / 2f;
                    float hh = st.getHeight() * ks / 2f;
                    NativeUi.pic(band, st, scx - hw, scy - hh, scx + hw, scy + hh, 0, cBg, 255 - dim);
                }
            }
        }
        bandText = false;
        if (!m.dShelfEmptyFav) {
            float pText = prog(tShelf, 240);
            if (pText < 1f) animArea(0f, TXT_T + shText, W, TXT_B + shText);
            float et = easeOut(pText);
            Bitmap tb = textPic(w, h, sx, sy);
            if (tb != null) {
                float dx = Math.round(shelfDir * (1f - et) * 28f * sx);
                float ty = txtY0 - y0;
                e = NativeUi.pic(band, tb, dx, ty, dx + tb.getWidth(), ty + tb.getHeight(), 0, cBg,
                        (int) (255f * et));
                if (e != 0) {
                    bandFail("text " + e);
                    return false;
                }
                bandText = true;
            }
        }
        return true;
    }

    /** The selected film's brand, name and description, painted again only when they change. Null if short of memory. */
    Bitmap textPic(int w, int h, float sx, float sy) {
        int y0 = Math.max(0, (int) Math.floor((TXT_T + shText) * sy));
        int y1 = Math.min(h, (int) Math.ceil((TXT_B + shText) * sy));
        if (txtBmp == null || txtBmp.getWidth() != w || txtBmp.getHeight() != y1 - y0) {
            if (txtBmp != null) txtBmp.recycle();
            txtBmp = null;
            txtKey = null;
            try {
                txtBmp = Bitmap.createBitmap(w, y1 - y0, Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError e) {
                return null;
            }
            txtY0 = y0;
        }
        String key = m.dShelfBrand + '\u0001' + m.dShelfName + '\u0001' + m.dShelfDesc;
        if (!key.equals(txtKey)) {
            txtBmp.eraseColor(0);
            Canvas tc = new Canvas(txtBmp);
            tc.translate(0f, -txtY0);
            tc.scale(sx, sy);
            tc.translate(0f, shText);
            int saved = gAlpha;
            gAlpha = 255;
            drawShelfText(tc);
            gAlpha = saved;
            txtKey = key;
            stTxtPaints++;
        }
        return txtBmp;
    }

    /** The star a starred canister wears, with its disc, centred in the picture. Null if short of memory. */
    Bitmap starPic(float sx, float sy) {
        if (starBmp != null) return starBmp;
        float half = STAR_R0 * 1.55f + 1.5f;
        try {
            starBmp = Bitmap.createBitmap((int) Math.ceil(2f * half * sx), (int) Math.ceil(2f * half * sy),
                    Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            return null;
        }
        Canvas sc = new Canvas(starBmp);
        sc.translate(starBmp.getWidth() / 2f, starBmp.getHeight() / 2f);
        sc.scale(sx, sy);
        int saved = gAlpha;
        gAlpha = 255;
        fill.setColor(cBg);
        sc.drawCircle(0f, 0f, STAR_R0 * 1.55f, fill);
        star(sc, 0f, 0f, STAR_R0, C_AMBER);
        gAlpha = saved;
        return starBmp;
    }

    /** Paints the static layer of the current screen into bgBmp. */
    void buildBg(int w, int h) {
        Canvas bc = bgCanvas;
        int base = bgKey(false);
        // only the Settings cursor moved: paint again just what it changes (the card, the count, the hints)
        boolean partial = bgBuiltOnce && m.screen == SCREEN_SETTINGS && bgScreenBuilt == SCREEN_SETTINGS
                && base == bgBaseBuilt;
        bc.save();
        if (partial) {
            float sx = w / W, sy = h / H;
            bc.clipRect(530f * sx, (98f + setDy) * sy, 836f * sx, (426f + setDy + setLong) * sy, Region.Op.REPLACE);
            bc.clipRect(380f * sx, (62f + setDy) * sy, 524f * sx, (100f + setDy) * sy, Region.Op.UNION);
            bc.clipRect(0f, (H - 50f) * sy, w, h, Region.Op.UNION);
            stBgPartial++;
        }
        bc.scale(w / W, h / H);
        layer = LAYER_BG;
        gAlpha = 255;
        drawScreen(bc);
        layer = LAYER_ALL;
        bc.restore();
        if (screenMode == Settings.SCREEN_12BIT) ditherBg(w, h);
        bgKeyBuilt = bgKey();
        bgBaseBuilt = base;
        bgScreenBuilt = m.screen;
        bgBuiltOnce = true;
        bgValid = true;
        stBgBuilds++;
    }

    /** Brings the gradients of the layer just painted to the 16 levels a 12-bit screen shows. */
    void ditherBg(int w, int h) {
        float l, t, r, b;
        if (m.screen == SCREEN_SHELF) {
            float cy = shFloor - 70f * canK, rad = 130f * canK;
            l = 427f - rad;       // the light pool
            t = cy - rad;
            r = 427f + rad;
            b = cy + rad;
        } else if (m.screen == SCREEN_DEVELOP) {
            l = ScenePainter.GLOW_L;
            t = ScenePainter.GLOW_T;
            r = ScenePainter.GLOW_R;
            b = ScenePainter.GLOW_B + ex;
        } else if (m.screen == SCREEN_SETTINGS && settingsScene(Settings.rowAt(m.settingsCursor))) {
            l = 552f;       // the viewfinder preview's sky
            t = 164f + setDy + setPic;
            r = 814f;
            b = 320f + setDy + setPic;
        } else if (m.screen == SCREEN_SETTINGS && Settings.rowAt(m.settingsCursor) == Settings.SCREEN) {
            l = 552f;       // the ramp the choice is judged by
            t = 280f + setDy + setPic;
            r = 814f;
            b = 324f + setDy + setPic;
        } else {
            return;
        }
        float sx = w / W;
        float sy = h / H;
        Dither.region(bgBmp, (int) Math.floor(l * sx), (int) Math.floor(t * sy),
                (int) Math.ceil(r * sx), (int) Math.ceil(b * sy));
    }

    void drawScreen(Canvas c) {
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
            case SCREEN_BOOT:
                scenes.drawBoot(c);
                break;
            case SCREEN_DARK:
                scenes.drawDark(c);
                break;
            case SCREEN_DEVELOP:
                scenes.drawDevelop(c);
                break;
            case SCREEN_PRINTS:
                scenes.drawPrints(c);
                break;
            case SCREEN_SUPPORT:
                scenes.drawSupport(c);
                break;
            default:
                break;
        }
    }

    boolean bgPart() {
        return layer != LAYER_FG;
    }

    boolean fgPart() {
        return layer != LAYER_BG;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layOut();
        releaseSprites();
        bgValid = false;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        releaseBg();
        releaseSprites();
    }

    void releaseSprites() {
        for (int i = 0; i < SPRITE_SLOTS; i++) {
            if (spBmp[i] != null) spBmp[i].recycle();
            spBmp[i] = null;
            spFilm[i] = null;
        }
    }

    /** Compares the model with the last refresh and stamps the start time of each animation it triggers. */
    void noteChanges(long now) {
        RollLog r = m.storeState != null ? m.storeState.activeRoll : null;
        int shot = r != null ? r.shotCount() : -1;
        int rollNo = r != null ? r.rollNumber : -1;
        int nFilms = m.visibleFilms != null ? m.visibleFilms.size() : 0;

        if (m.rewinding && !pRewinding) tRewind = now;
        pRewinding = m.rewinding;
        if (m.loading && !pLoading) tLoad = now;
        pLoading = m.loading;
        if (m.screen != pScreen) {
            tScreen = m.screen == SCREEN_SHOOTING ? 0L : now;
            if (m.screen == SCREEN_BOOT) {
                bootStarted = false;
                bootFired = false;
            }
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
        if (m.flashPops != pFlashPops) tFlash = now;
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
        pFlashPops = m.flashPops;
        pCount = m.dCount;
    }

    static int wrapDir(int d, int n) {
        if (n > 1) {
            if (d > n / 2) d -= n;
            else if (d < -n / 2) d += n;
        }
        return d >= 0 ? 1 : -1;
    }

    static final int SHELF_MS = 280;

    /** Carousel offset (slots) shown at time t: eases from shelfFrom to 0 over SHELF_MS. */
    float shelfOffsetAt(long t) {
        if (tShelf == 0L || motionOff) return 0f;
        long d = t - tShelf;
        if (d >= SHELF_MS) return 0f;
        float p = d <= 0L ? 0f : (float) d / (float) SHELF_MS;
        return shelfFrom * (1f - easeOut(p));
    }

    /** Marks a logical-coordinate area that a running animation draws into (redrawn next frame). */
    void animArea(float l, float t, float r, float b) {
        if (dirtyFull) return;
        t += areaDy;
        b += areaDy;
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
        String base = "font=" + fontState + " screen=" + Settings.CHOICES[Settings.SCREEN][Math.max(0, screenMode)]
                + " layers=" + (cacheFailed ? "off(OOM)" : "on")
                + " bgBuilds=" + stBgBuilds + " sprites=" + stSprites + " ";
        if (stFrames == 0L || stAnimMs <= 0L) return base + "no animated frames" + shelfStats();
        return base + "frames=" + stFrames + " fps=" + (stFrames * 1000L / stAnimMs)
                + " drawAvg=" + (stDrawNs / stFrames / 100000L) / 10f + "ms"
                + " drawMax=" + (stMaxNs / 100000L) / 10f + "ms"
                + " frameAvg=" + (stAnimMs * 10L / stFrames) / 10f + "ms worstGap=" + stMaxGap + "ms"
                + shelfStats();
    }

    /** The shelf's own frames: how many, their draw time, and how many C drew (with C's part of the time). */
    String shelfStats() {
        String s = " | shelf " + shelfEngine();
        if (stShelfFrames == 0L) return s + ": no moving frames";
        s += ": frames=" + stShelfFrames + " drawAvg=" + (stShelfNs / stShelfFrames / 100000L) / 10f + "ms"
                + " drawMax=" + (stShelfMaxNs / 100000L) / 10f + "ms";
        if (stBandFrames > 0L) {
            s += " inC=" + stBandFrames + " cAvg=" + (stBandNs / stBandFrames / 100000L) / 10f + "ms";
        }
        s += " textPaints=" + stTxtPaints;
        // every screen's own moving frames: count, average and worst draw time
        String[] names = {"home", "shelf", "roll", "settings", "shooting", "boot", "darkroom", "develop", "prints",
                "support"};
        StringBuilder b = new StringBuilder(s).append(" | screens:");
        for (int i = 0; i < stScrFrames.length; i++) {
            if (stScrFrames[i] == 0L) continue;
            b.append(' ').append(names[i]).append('=').append(stScrFrames[i]).append("f/")
                    .append((stScrNs[i] / stScrFrames[i] / 100000L) / 10f).append("ms/max")
                    .append((stScrMax[i] / 100000L) / 10f);
        }
        return b.append(" | bgPartial=").append(stBgPartial).toString();
    }

    /** 0..1 progress of an animation that started at start (0 = idle) and lasts dur ms. */
    float prog(long start, int dur) {
        if (start == 0L || freeze || motionOff) return 1f;
        long d = frameNow - start;
        if (d >= dur) return 1f;
        animPending = true;
        return d <= 0L ? 0f : (float) d / (float) dur;
    }

    /** prog() for the start-up mark and the rewind, which play whatever Settings > Motion says. */
    float progAlways(long start, int dur) {
        if (start == 0L) return 1f;
        long d = frameNow - start;
        if (d >= dur) return 1f;
        animPending = true;
        return d <= 0L ? 0f : (float) d / (float) dur;
    }

    static float easeOut(float t) {
        float u = 1f - t;
        return 1f - u * u * u;
    }

    static float easeOutBack(float t) {
        final float s = 1.6f;
        float u = t - 1f;
        return 1f + (s + 1f) * u * u * u + s * u * u;
    }

    static float lerp(float a, float b, float t) {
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
        areaDy = 0f;
        dirtyAny = false;
        dirtyFull = false;
        gAlpha = 255;
        applyScreenMode();
        if (m.screen == SCREEN_BOOT && !bootStarted) {
            // the mark starts with the first frame that is really drawn, not when the app asked for it
            bootStarted = true;
            tScreen = frameNow;
        }
        // The shooting HUD stays a transparent overlay over live view; menu screens are opaque and cached.
        // The start-up mark and a print fill the screen themselves.
        boolean menu = m.screen != SCREEN_SHOOTING && m.screen != SCREEN_BOOT && m.screen != SCREEN_PRINTS;
        boolean fix = m.screen != SCREEN_SHOOTING && fixX != 1f;
        if (fix) {
            // bands at the sides of a display wider than the layout, and all of it drawn narrower between them
            c.drawColor(0xFF000000);
            c.save();
            c.translate(w * (1f - fixX) / 2f, 0f);
            c.scale(fixX, 1f);
        }
        boolean cached = menu && !noLayers && ensureBg(w, h);
        if (cached && !bgValid) buildBg(w, h);
        float es = 1f;
        if (menu) {
            es = easeOut(prog(tScreen, 240));
            if (es < 1f) dirtyFull = true;
        }
        float rise = es < 1f ? (1f - es) * 16f : 0f;   // screens rise 16 logical px into place
        bandDrawn = false;
        long bandNs = 0L;
        if (cached && es >= 1f && m.screen == SCREEN_SHELF && !m.loading && bandOk(w, h)) {
            long b0 = System.nanoTime();
            bandDrawn = composeBand(w, h);
            bandNs = System.nanoTime() - b0;
        }
        if (bandDrawn) {
            // the static layer around the band, then the band C drew: two plain copies
            c.save();
            c.clipRect(0f, bandY0, w, bandY1, Region.Op.DIFFERENCE);
            c.drawBitmap(bgBmp, 0f, 0f, bmpPaint);
            c.restore();
            c.drawBitmap(band, 0f, bandY0, bmpPaint);
            layer = LAYER_FG;
        } else if (cached) {
            // copy the static layer at whole device pixels (a plain copy), then paint only the moving parts
            c.drawBitmap(bgBmp, 0f, (float) Math.round(rise * h / H), fix ? fixPaint : bmpPaint);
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
            fill.setColor(((int) ((1f - es) * 255f) << 24) | (cBg & 0x00FFFFFF));
            c.drawRect(0f, -20f, W, H + 20f, fill);
        }
        gAlpha = 255;
        c.restore();
        if (fix) c.restore();
        if (m.screen == SCREEN_BOOT && !bootFired && progAlways(tScreen, ScenePainter.BOOT_MS + 120) >= 1f) {
            bootFired = true;
            if (bootDone != null) post(bootDone);
        }

        long drawNs = System.nanoTime() - t0;
        if (animPending || stInBurst) {
            stFrames++;
            stDrawNs += drawNs;
            if (drawNs > stMaxNs) stMaxNs = drawNs;
            if (!stInBurst) {
                stInBurst = true;
                stBurstStart = frameNow;
            } else if (frameNow - stLastFrame > stMaxGap) {
                // the whole frame as the screen sees it: our drawing plus Android's copy to the screen
                stMaxGap = frameNow - stLastFrame;
            }
            stLastFrame = frameNow;
            if (m.screen >= 0 && m.screen < stScrFrames.length) {
                stScrFrames[m.screen]++;
                stScrNs[m.screen] += drawNs;
                if (drawNs > stScrMax[m.screen]) stScrMax[m.screen] = drawNs;
            }
            if (m.screen == SCREEN_SHELF && !m.loading) {
                stShelfFrames++;
                stShelfNs += drawNs;
                if (drawNs > stShelfMaxNs) stShelfMaxNs = drawNs;
                if (bandDrawn) {
                    stBandFrames++;
                    stBandNs += bandNs;
                }
            }
            if (!animPending) {
                stInBurst = false;
                stAnimMs += Math.max(1L, frameNow - stBurstStart);
            }
        }
        if (animPending) {
            long delay = Math.max(0L, FRAME_MS - drawNs / 1000000L);
            if (dirtyFull || !dirtyAny || fix) {       // a squeezed screen is redrawn whole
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

    void drawHome(Canvas c) {
        RollLog r = m.storeState != null ? m.storeState.activeRoll : null;
        int n = homeItemCount(m);
        // five rows (a roll is loaded, so Change film is there) are packed a little tighter than four
        boolean tight = n > 4;
        float heroH = (tight ? 92f : 104f) + ex * 0.25f;
        float rowH = (tight ? 58f : 74f) + ex * (tight ? 0.16f : 0.2f);
        float gap = (tight ? 8f : 12f) + ex * 0.025f;
        float total = heroH + (n - 1) * (rowH + gap);
        float y = snap(H / 2f - total / 2f);
        if (rowH >= 70f) tight = false;     // room for the larger letters

        if (bgPart()) {
            // static layer: chrome, the IN CAMERA card (but its film strip) and the hero card base
            c.drawColor(cBg);
            drawTopBar(c, "HOME");
            roundRect(c, 24, 56, 316, 424 + ex, 16, C_PANEL);
            text(15f, C_TEXT3, true);
            tracked(c, Lang.t("IN CAMERA"), 170f, 84f, 2.5f, 1, 276f);
            if (r != null) {
                float cu = 76f * canK, cfl = 262f + down(0.5f);
                float ccx = 170f - 20f * canK;      // the canister and its leader, together in the middle
                if (!drawSprite(c, ccx, cfl, cu, m.dRollFilm, 0, SPRITE_LEADER)) {
                    drawCanister(c, ccx, cfl, cu, m.dRollFilm, true, 0);
                }
                shift(c, down(0.62f));
                text(15f, C_AMBER, true);
                tracked(c, m.dRollLabel, 170f, 294f, 2.5f, 1, 276f);
                textCond(32f, C_TEXT);
                fit(c, m.dRollName, 170f, 330f, 268f, 1);
                unshift(c, down(0.62f));
                shift(c, down(0.75f));
                text(18f, m.dHomeStatusRed ? C_RED : C_TEXT2, m.dHomeStatusRed);
                fit(c, m.dHomeStatus, 170f, 398f, 268f, 1);
                unshift(c, down(0.75f));
            } else {
                shift(c, down(0.5f));
                rect.set(132f, 108f, 208f, 256f);
                c.drawRoundRect(rect, 10f, 10f, dashed);
                text(26f, C_TEXT, true);
                fit(c, Lang.t("No film"), 170f, 318f, 268f, 1);
                text(18f, C_TEXT3, false);
                fit(c, Lang.t("Load a roll to start"), 170f, 348f, 268f, 1);
                unshift(c, down(0.5f));
            }
            roundRect(c, 342f, y, 830f, y + heroH, 14f, C_PANEL);
            strokeRound(c, 342f, y, 830f, y + heroH, 14f, C_LINE, 1f);
            drawHints(c, r != null ? hintsHome : hintsHomeNoRoll);
        }
        if (!fgPart()) return;

        // moving layer: film strip fill-in, sliding selection and the action rows over it
        if (r != null) drawFilmStrip(c, r);
        int cur = clamp(m.homeCursor, 0, n - 1);
        float selTop = cur == 0 ? y : y + heroH + gap + (cur - 1) * (rowH + gap);
        float selBot = selTop + (cur == 0 ? heroH : rowH);
        if (!homeSelValid || tHomeSel == 0L) {
            homeFromTop = selTop;
            homeFromBot = selBot;
        }
        float es = easeOut(prog(tHomeSel, 200));
        if (es < 1f) animArea(336f, 50f, 840f, H - 50f);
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
                float mid = y + heroH / 2f;
                if (sel) {
                    gAlpha = (int) (255f * es);
                    strokeRound(c, 342f, y, 830f, y + heroH, 14f, C_AMBER, 2.5f);
                    gAlpha = 255;
                }
                drawCanisterGlyph(c, 382f, mid, sel ? C_AMBER : C_TEXT2);
                text(28f, C_TEXT, true);
                fit(c, m.dHeroTitle, 414f, mid - 6f, 370f, 0);
                text(18f, C_TEXT2, false);
                fit(c, m.dHeroSub, 414f, mid + 26f, 370f, 0);
                triangle(c, 806f, mid, 12f, RIGHT, sel ? C_AMBER : C_TEXT3);
                y += heroH + gap;
            } else {
                String title;
                String sub;
                if (item == HOME_CHANGE) {
                    title = Lang.t("Change film");
                    sub = Lang.t("Rewinds this roll first");
                } else if (item == HOME_DARK) {
                    title = Lang.t("Darkroom");
                    sub = Lang.t("Develop finished rolls in the camera");
                } else if (item == HOME_SETTINGS) {
                    title = Lang.t("Settings");
                    sub = m.dHomeSetSub;
                } else {
                    title = Lang.t("Exit M-Film");
                    sub = Lang.t("Return to Sony camera");
                }
                text(tight ? 22f : 24f, C_TEXT, true);
                fit(c, title, 366f, y + rowH / 2f - 3f, 420f, 0);
                text(tight ? 16f : 18f, C_TEXT2, false);
                fit(c, sub, 366f, y + rowH / 2f + (tight ? 18f : 23f), 420f, 0);
                if (sel) triangle(c, 806f, y + rowH / 2f, 10f, RIGHT, C_AMBER);
                y += rowH + gap;
            }
        }
    }

    void drawFilmStrip(Canvas c, RollLog r) {
        float dy = down(0.75f);
        shift(c, dy);
        roundRect(c, 40f, 344f, 300f, 368f, 4f, cBg);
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
        unshift(c, dy);
    }

    void drawCanisterGlyph(Canvas c, float cx, float cy, int color) {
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

    void drawShelf(Canvas c) {
        if (m.loading) {
            // the roll is going in: the shelf gives way to the film being threaded
            if (bgPart()) {
                c.drawColor(cBg);
                drawTopBar(c, "FILM");
            }
            if (fgPart()) scenes.drawLoad(c);
            return;
        }
        if (bgPart()) {
            c.drawColor(cBg);
            drawTopBar(c, "FILM");
        }

        // Tabs (labels are static, the underline slides)
        text(20f, C_TEXT3, true);
        float total = tabsWidth();
        if (total > 790f) {
            // long names in some languages: smaller letters, so the five still fit the screen
            tp.setTextSize(Math.max(12f, (float) Math.floor(20f * 790f / total)));
            total = tabsWidth();
        }
        float tx = 427f - total / 2f;
        float tabTarget = 427f;
        for (int i = 0; i < FilmCatalog.GROUP_NAMES.length; i++) {
            boolean act = i == m.groupIndex;
            String label = Lang.t(FilmCatalog.GROUP_NAMES[i]);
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
            c.save();
            c.translate(427f, shFloor - 70f * canK);
            c.scale(canK, canK);
            c.translate(-427f, -196f);
            c.drawCircle(427f, 196f, 130f, glow);
            c.restore();
            stroke.setColor(C_LINE);
            stroke.setStrokeWidth(1f);
            c.drawLine(40f, shFloor, 814f, shFloor, stroke);
            drawHints(c, hasRoll(m) ? hintsShelf : hintsShelfNoRoll);
        }
        if (!fgPart()) return;

        if (!tabValid || tTab == 0L) tabFromX = tabTarget;
        float pTab = prog(tTab, 220);
        if (pTab < 1f) animArea(0f, 84f, W, 94f);
        tabX = lerp(tabFromX, tabTarget, easeOut(pTab));
        tabValid = true;
        rectFill(c, tabX - 14f, 87f, tabX + 14f, 90f, C_AMBER);

        // Carousel: films slide one slot and grow/shrink between slot sizes (already in the band if C drew it)
        layoutCarousel();
        for (int i = 0; i < CAR_SLOTS; i++) {
            int k = carOrder[i];
            if (bandDrawn && !bandMissing[k]) continue;
            FilmCatalog.Film f = m.dCanFilm[k];
            float p = carP[k];
            if (f == null || p < -3f || p > 3f) continue;
            float u = slotLerp(CAR_U, p) * canK;
            float cx = slotLerp(CAR_CX, p);
            int dim = (int) slotLerp(CAR_DIM, p);
            fill.setColor(((0x80 * (255 - dim) / 255) << 24));
            rect.set(cx - u * 0.66f, shFloor - 4f, cx + u * 0.66f, shFloor + 6f);
            c.drawOval(rect, fill);
            if (!drawCanisterSprite(c, cx, shFloor, u, f, dim)) drawCanister(c, cx, shFloor, u, f, false, dim);
            // a starred film wears its star over the cartridge
            if (m.dCanStar[k] && dim < 200) {
                float sr = Math.max(5f, u * 0.13f);
                float sx = cx + u * 0.5f, sy = shFloor - u * 1.78f;
                fill.setColor(withAlpha(cBg, 255 - dim));
                c.drawCircle(sx, sy, sr * 1.55f, fill);
                star(c, sx, sy, sr, withAlpha(C_AMBER, 255 - dim));
            }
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
                    roundRect(c, x - 3f, 283f + shDots, x + 15f, 289f + shDots, 3f, C_AMBER);
                    x += 24f;
                } else {
                    fill.setColor(C_LINE_STRONG);
                    c.drawCircle(x, 286f + shDots, 3f, fill);
                    x += 12f;
                }
            }
        }

        // Selected film text slides in after the canister and fades up
        float pText = prog(tShelf, 240);
        if (pText < 1f) animArea(0f, 292f, W, 400f + shText);
        float et = easeOut(pText);
        if (!(bandDrawn && bandText)) {
            c.save();
            c.translate(et < 1f ? shelfDir * (1f - et) * 28f : 0f, m.dShelfEmptyFav ? down(0.5f) : shText);
            gAlpha = (int) (255f * et);
            drawShelfText(c);
            gAlpha = 255;
            c.restore();
        }
        if (m.dShelfEmptyFav) {
            star(c, 427f, 142f + down(0.5f), 20f, C_AMBER_DIM);
        }

        if (m.dShelfStar && n > 0) {
            text(17f, C_AMBER, true);
            float bw = tp.measureText(m.dShelfBrand) + 3f * trackGaps(m.dShelfBrand);
            star(c, 427f - bw / 2f - 16f, 312f + shText, 8f, C_AMBER);
        }

        // Spec chips
        if (n > 0) {
            text(18f, C_TEXT3, true);
            String lp = Lang.t("PROCESS"), le = Lang.t("EXP");
            float w1 = chipWidth("ISO", m.dIsoVal);
            float w2 = chipWidth(lp, m.dProcVal);
            float w3 = chipWidth(le, m.dExpVal);
            float x = 427f - (w1 + w2 + w3 + 28f) / 2f;
            shift(c, shChips);
            x = drawChip(c, x, "ISO", m.dIsoVal, false) + 14f;
            x = drawChip(c, x, lp, m.dProcVal, false) + 14f;
            drawChip(c, x, le, m.dExpVal, true);
            unshift(c, shChips);
        }

        // Warning pill
        String warn = m.jpegOnly ? Lang.t("JPEG ONLY! SET RAW+JPG")
                : m.rawOnly ? Lang.t("RAW ONLY - SET RAW+JPG")
                : (m.cardFreeMb >= 0 && m.cardFreeMb < 100) ? Lang.t("CARD LOW (<100 MB)")
                : m.driveNotSingle ? Lang.t("DRIVE MODE NOT SINGLE - SET SINGLE") : null;
        if (warn != null) {
            text(18f, C_TEXT, true);
            float ww = Math.min(tp.measureText(warn), 780f) + 32f;
            roundRect(c, 427f - ww / 2f, 96f, 427f + ww / 2f, 124f, 14f, C_RED);
            fit(c, warn, 427f, 116f, 780f, 1);
        } else if (m.shelfNote != null) {
            // what MOVIE just did: starred, unstarred, or no room for a sixth
            text(18f, m.shelfNoteWarn ? C_TEXT : C_AMBER, true);
            float ww = Math.min(tp.measureText(m.shelfNote), 780f) + 32f;
            roundRect(c, 427f - ww / 2f, 96f, 427f + ww / 2f, 124f, 14f, m.shelfNoteWarn ? C_RED : C_PANEL_HI);
            if (!m.shelfNoteWarn) strokeRound(c, 427f - ww / 2f, 96f, 427f + ww / 2f, 124f, 14f, C_AMBER_DIM, 1.5f);
            fit(c, m.shelfNote, 427f, 116f, 780f, 1);
        }
    }

    /** Where each carousel slot's film stands this frame (carP) and the order to draw them, far ones first. */
    void layoutCarousel() {
        float pt = prog(tShelf, SHELF_MS);
        if (pt < 1f) animArea(0f, 48f, W, 296f + shDots);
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
    }

    /** The selected film's brand, name and description (gAlpha and any slide already set on c). */
    void drawShelfText(Canvas c) {
        text(17f, C_AMBER, true);
        tracked(c, m.dShelfBrand, 427f, 318f, 3f, 1);
        textCond(m.dShelfEmptyFav ? 40f : 48f, m.dShelfEmptyFav ? C_TEXT2 : C_TEXT);
        fit(c, m.dShelfName, 427f, m.dShelfEmptyFav ? 206f : 364f, 800f, 1);
        text(20f, C_TEXT2, false);
        fit(c, m.dShelfDesc, 427f, m.dShelfEmptyFav ? 244f : 392f, 800f, 1);
    }

    /** A five-pointed star of outer radius r centred on (cx, cy). */
    void star(Canvas c, float cx, float cy, float r, int color) {
        starPath.reset();
        for (int i = 0; i < 10; i++) {
            double a = Math.toRadians(36 * i - 90);
            float rr = (i & 1) == 0 ? r : r * 0.42f;
            float x = cx + (float) (rr * Math.cos(a));
            float y = cy + (float) (rr * Math.sin(a));
            if (i == 0) starPath.moveTo(x, y);
            else starPath.lineTo(x, y);
        }
        starPath.close();
        fill.setColor(a(color));
        c.drawPath(starPath, fill);
    }

    /** Width of a letter-spaced tab label (text paint already set). */
    float tabWidth(String label) {
        return tp.measureText(label) + 1.5f * (trackGaps(label));
    }

    /** Width of the row of shelf tabs with the gaps between them (text paint already set). */
    float tabsWidth() {
        float total = 0f;
        for (int i = 0; i < FilmCatalog.GROUP_NAMES.length; i++) {
            total += tabWidth(Lang.t(FilmCatalog.GROUP_NAMES[i]));
        }
        return total + 34f * (FilmCatalog.GROUP_NAMES.length - 1);
    }

    /** Linear interpolation of a per-slot table at fractional slot p (-3..3). */
    static float slotLerp(float[] a, float p) {
        float q = p + 3f;
        if (q <= 0f) return a[0];
        if (q >= CAR_SLOTS - 1) return a[CAR_SLOTS - 1];
        int i = (int) q;
        return lerp(a[i], a[i + 1], q - i);
    }

    float chipWidth(String label, String value) {
        return tp.measureText(label) + 6f + tp.measureText(value) + 28f;
    }

    /** Draws a chip starting at x and returns its right edge. Text paint must already be 18px bold. */
    float drawChip(Canvas c, float x, String label, String value, boolean amber) {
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
    void drawCanister(Canvas c, float cx, float floor, float u, FilmCatalog.Film f,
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
            fill.setColor((dimAlpha << 24) | (cBg & 0x00FFFFFF));
            c.drawPath(sil, fill);
        }
    }

    /**
     * Copies film f's canister of body width u, standing on floor and centred on cx, from its sprite: a plain
     * copy at a sprite's own size, scaled with filtering while it slides. dim (0..255) fades it toward the
     * background (shelf depth). Returns false when no sprite can be had (then the caller draws the vector one).
     */
    boolean drawCanisterSprite(Canvas c, float cx, float floor, float u, FilmCatalog.Film f, int dim) {
        return drawSprite(c, cx, floor, u, f, dim, spriteIndex(u));
    }

    boolean drawSprite(Canvas c, float cx, float floor, float u, FilmCatalog.Film f, int dim, int si) {
        if (dim >= 255) return true;
        if (cacheFailed || f == null) return false;
        Bitmap b = sprite(f, si);
        if (b == null) return false;
        float sx = getWidth() / W;
        float sy = getHeight() / H;
        float su = SPRITE_U[si];
        float k = u / su;
        // the canister's centre line and floor inside the picture, in logical px
        float left = cx - (ASSET_PAD / ASSET_SX + CAN_LEFT * su) * k;
        float top = floor - (ASSET_PAD + CAN_FLOOR * su) * k;
        float kb = k / spriteK(si);              // against the size the sprite was made for on this display
        boolean exact = Math.abs(kb - 1f) < 0.001f;
        if (exact) {
            // whole device pixels, so a canister at rest is a plain copy
            left = Math.round(left * sx) / sx;
            top = Math.round(top * sy) / sy;
        }
        spDst.set(left, top, left + b.getWidth() * kb / sx, top + b.getHeight() * kb / sy);
        spPaint.setFilterBitmap(!exact);
        // the sprite already carries its own slot's dimming; blend in only what this position adds to it
        int base = SPRITE_DIM[si];
        int extra = dim <= base ? 0 : 255 - (255 - dim) * 255 / (255 - base);
        int step = (extra * DIM_STEPS + 128) / 256;
        spPaint.setColorFilter(step > 0 ? dimFilter[Math.min(DIM_STEPS, step)] : null);
        spPaint.setAlpha(gAlpha);
        c.drawBitmap(b, null, spDst, spPaint);
        return true;
    }

    /**
     * Makes sure each shelf film has the sprites a slide can ask for: its own slot size and the size of the slot
     * next to it toward the centre (a canister that slides outward is drawn from the larger sprite).
     */
    void prewarmSprites() {
        if (cacheFailed || getWidth() <= 0 || getHeight() <= 0) return;
        for (int k = 0; k < CAR_SLOTS; k++) {
            FilmCatalog.Film f = m.dCanFilm[k];
            if (f == null || CAR_DIM[k] >= 255f) continue;
            sprite(f, spriteIndex(CAR_U[k] * canK));
            int inner = k < 3 ? k + 1 : (k > 3 ? k - 1 : k);
            sprite(f, spriteIndex(CAR_U[inner] * canK));
        }
    }

    /** The darkroom list's small sprite for a canister that size, else the smallest shelf sprite at least u wide. */
    int spriteIndex(float u) {
        if (u <= SPRITE_U[SPRITE_LIST] + 0.01f) return SPRITE_LIST;
        int si = 2;
        while (si > 0 && SPRITE_U[si] * canK < u - 0.01f) si--;
        return si;
    }

    /** How much larger than its size in SPRITE_U a sprite is made: canK, but the darkroom list keeps its rows. */
    float spriteK(int si) {
        return si == SPRITE_LIST ? 1f : canK;
    }

    /**
     * A picture laid out like the ones in assets/cans (for the 16:9 display's pixels) brought to the size it has
     * on this display, so a canister at rest is a plain copy there too. b itself on a 16:9 display.
     */
    Bitmap fitSprite(Bitmap b, int si) {
        float k = spriteK(si);
        float fx = getWidth() / W * k / ASSET_SX, fy = getHeight() / H * k;
        int w = Math.max(1, Math.round(b.getWidth() * fx)), h = Math.max(1, Math.round(b.getHeight() * fy));
        if (Math.abs(fx - 1f) < 0.003f && Math.abs(fy - 1f) < 0.003f) return b;
        Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
        if (s != b) b.recycle();
        return s;
    }

    static boolean sameFilm(FilmCatalog.Film a, FilmCatalog.Film b) {
        return a == b || (a != null && b != null && a.key.equals(b.key));
    }

    /** The sprite of film f at size index si, made on first use; null if it cannot be had. */
    Bitmap sprite(FilmCatalog.Film f, int si) {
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
        if (getWidth() <= 0 || getHeight() <= 0) return null;
        if (spBmp[victim] != null) {
            spBmp[victim].recycle();
            spBmp[victim] = null;
        }
        Bitmap b;
        try {
            b = loadCanister(f, si);
            if (b == null) b = paintCanister(f, si);
            b = fitSprite(b, si);
            // its slot's dimming, then the screen's 16 levels: nothing is left to blend or to band at rest
            b = Dither.bake(b, SPRITE_DIM[si], cBg, screenMode == Settings.SCREEN_12BIT);
        } catch (OutOfMemoryError e) {
            cacheFailed = true;
            releaseSprites();
            return null;
        }
        spBmp[victim] = b;
        spFilm[victim] = f;
        spSize[victim] = si;
        spUsed[victim] = spClock;
        stSprites++;
        return b;
    }

    /** The drawn picture of film f's cartridge from assets/cans, or null (then the vector one is painted). */
    Bitmap loadCanister(FilmCatalog.Film f, int si) {
        String name = "cans/" + f.key + "_" + SPRITE_FILE[si] + ".png";
        InputStream in = null;
        try {
            in = assetDir != null ? new FileInputStream(new File(assetDir, name))
                    : getContext().getAssets().open(name);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            o.inDither = false;
            o.inScaled = false;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (IOException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
    }

    /** The vector cartridge painted into a picture laid out like the ones in assets/cans. */
    Bitmap paintCanister(FilmCatalog.Film f, int si) {
        float su = SPRITE_U[si];
        boolean leader = si == SPRITE_LEADER;
        int bw = (int) Math.ceil((CAN_LEFT + (leader ? CAN_RIGHT_LEADER : CAN_RIGHT)) * su * ASSET_SX) + 2 * ASSET_PAD;
        int bh = (int) Math.ceil(CAN_FLOOR * su) + 2 * ASSET_PAD;
        Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas sc = new Canvas(b);
        sc.translate(ASSET_PAD, ASSET_PAD);
        sc.scale(ASSET_SX, 1f);
        int savedAlpha = gAlpha;
        gAlpha = 255;
        drawCanister(sc, CAN_LEFT * su, CAN_FLOOR * su, su, f, leader, 0);
        gAlpha = savedAlpha;
        return b;
    }

    /** "ISO 400" centred on cx without allocating (text paint already set). */
    void drawIsoLine(Canvas c, int iso, float cx, float y) {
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

    void drawRoll(Canvas c) {
        RollLog r = m.storeState != null ? m.storeState.activeRoll : null;
        if (bgPart()) {
            c.drawColor(cBg);
            drawTopBar(c, "ROLL");
            if (r == null) {
                text(24f, C_TEXT2, true);
                fit(c, Lang.t("No roll loaded"), 427f, H / 2f, 800f, 1);
                drawHints(c, hintsRoll);
            } else if (!m.rewinding) {
                drawRollInfo(c);
                if (!m.sheetOpen) drawHints(c, hintsRoll);
            }
        }
        if (r == null || !fgPart()) return;
        drawDial(c, r);
        if (m.rewinding) scenes.drawRewind(c, r);
        else if (m.sheetOpen) drawSheet(c);
    }

    /** Right-hand roll details and the last frames (static layer). */
    void drawRollInfo(Canvas c) {
        float dy = snap((ex - (m.frameRows - 4) * 34f) / 2f);
        shift(c, dy);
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
        tracked(c, Lang.t("LAST FRAMES"), 420f, 256f, 2.5f, 0, 406f);
        if (m.dFrameCount == 0) {
            text(20f, C_TEXT3, false);
            fit(c, Lang.t("No frames yet"), 420f, 290f, 406f, 0);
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
        unshift(c, dy);
    }

    /** Rewind sheet that slides up over a dimmed roll screen (moving layer). */
    void drawSheet(Canvas c) {
        {
            float ps = prog(tSheet, 260);
            if (ps < 1f) dirtyFull = true;
            float e = easeOut(ps);
            gAlpha = (int) (255f * e);
            rectFill(c, 0f, -20f, W, H + 20f, C_SCRIM);
            gAlpha = 255;
            c.save();
            c.translate(0f, ex + (e < 1f ? (1f - e) * 170f : 0f));
            roundRect(c, 16f, 320f, 838f, 476f, 18f, C_SHEET);
            strokeRound(c, 16f, 320f, 838f, 476f, 18f, C_LINE_STRONG, 1.5f);
            text(30f, C_TEXT, true);
            fit(c, m.dSheetTitle, 48f, 364f, 760f, 0);
            text(20f, C_TEXT2, false);
            fit(c, m.dSheetBody, 48f, 398f, 760f, 0);
            float x = drawKeycap(c, keyCtr, 48f, 444f);
            text(22f, C_AMBER, true);
            float aw = Math.min(tp.measureText(m.dSheetAction), 420f);
            fit(c, m.dSheetAction, x + 10f, 444f, 420f, 0);
            x += 10f + aw + 40f;
            x = drawKeycap(c, keyTrash, x, 444f);
            text(22f, C_TEXT, false);
            fit(c, Lang.t("Cancel"), x + 10f, 444f, Math.max(40f, 800f - x), 0);
            c.restore();
        }
    }

    void drawDial(Canvas c, RollLog r) {
        final float cx = 220f;
        final float cy = 242f;
        float dy = down(0.5f);
        shift(c, dy);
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
        // the dial winds from frame 0 to the current frame when the screen opens, and back while the roll rewinds
        float wind;
        if (m.rewinding) {
            wind = scenes.rewindWind();
        } else {
            float pw = prog(tScreen, 700);
            if (pw < 1f) animArea(60f, 84f, 384f, 400f);
            wind = easeOut(pw);
        }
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
        tracked(c, Lang.t("FRAMES"), cx, 298f, 3f, 1, 150f);
        unshift(c, dy);
    }

    // ------------------------------------------------------------ SETTINGS

    /** Rows whose panel shows the little viewfinder instead of a big value. */
    static boolean settingsScene(int row) {
        return row == Settings.HUD || row == Settings.FOCUS || row == Settings.BATTERY;
    }

    void drawSettings(Canvas c) {
        int n = Settings.count();
        int curPos = clamp(m.settingsCursor, 0, n - 1);
        int vis = settingsRows;
        // the display may have changed since the list was last scrolled: the cursor's row stays in view
        int top = clamp(clamp(m.settingsTop, curPos - vis + 1, curPos), 0, Math.max(0, n - vis));
        int cur = Settings.rowAt(curPos);
        if (bgPart()) {
            c.drawColor(cBg);
            drawTopBar(c, "SETTINGS");
            shift(c, setDy);
            text(30f, C_TEXT, true);
            fit(c, Lang.t("Settings"), 24f, 90f, 400f, 0);
            text(15f, C_TEXT3, true);
            tracked(c, (curPos + 1) + " / " + n, 508f, 88f, 2f, 2);
            drawSettingsPanel(c, cur);
            unshift(c, setDy);
            drawHints(c, cur == Settings.ABOUT || cur == Settings.SUPPORT ? hintsSettingsOpen : hintsSettings);
        }
        if (!fgPart()) return;

        shift(c, setDy);
        float selTarget = SET_Y0 + (curPos - top) * SET_PITCH;
        if (!setSelValid || tSetSel == 0L) setFromY = selTarget;
        float pSel = prog(tSetSel, 180);
        if (pSel < 1f) animArea(20f, 100f, 514f, 432f + setLong);
        setSelY = lerp(setFromY, selTarget, easeOut(pSel));
        setSelValid = true;
        roundRect(c, 24f, setSelY, 510f, setSelY + 40f, 10f, C_PANEL_HI);
        rectFill(c, 24f, setSelY + 7f, 28f, setSelY + 33f, C_AMBER);
        for (int i = 0; i < vis && top + i < n; i++) {
            int row = Settings.rowAt(top + i);
            float y = SET_Y0 + i * SET_PITCH;
            boolean sel = row == cur;
            boolean info = Settings.isInfo(row);
            String value = m.dSet[row] != null ? m.dSet[row] : "";
            boolean red = row == Settings.STORAGE && m.dStorageRed;
            text(info ? 17f : 20f, red ? C_RED : (info ? C_TEXT3 : (sel ? C_AMBER : C_TEXT2)), !info || red);
            float right = !info && sel ? 474f : 494f;
            float vw = Math.min(tp.measureText(value), 200f);
            fit(c, value, right - vw, y + 27f, 200f, 0);
            // the row's name takes what the value leaves
            text(20f, info ? C_TEXT2 : C_TEXT, false);
            fit(c, Lang.t(Settings.LABELS[row]), 44f, y + 27f, Math.max(80f, right - vw - 30f - 44f), 0);
            if (!info && sel) {
                triangle(c, right - vw - 14f, y + 20f, 10f, LEFT, C_AMBER);
                triangle(c, 488f, y + 20f, 10f, RIGHT, C_AMBER);
            }
        }
        // more rows above or below
        if (top > 0) triangle(c, 267f, 103f, 10f, UP, C_TEXT3);
        if (top + vis < n) triangle(c, 267f, 426f + setLong, 10f, DOWN, C_TEXT3);
        unshift(c, setDy);
    }

    /** The card beside the list: what the selected row is, as a picture or a big value, and two lines of help. */
    void drawSettingsPanel(Canvas c, int row) {
        roundRect(c, 536f, 104f, 830f, 420f + setLong, 14f, C_PANEL);
        text(15f, C_AMBER, true);
        tracked(c, Lang.t(SETTINGS_CAPS[row]), 552f, 138f, 2.5f, 0, 262f);
        shift(c, setPic);
        if (settingsScene(row)) {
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
            hudP.preview(c, Settings.get(m.storeState, Settings.HUD), Settings.get(m.storeState, Settings.FOCUS),
                    Settings.on(m.storeState, Settings.BATTERY));
        } else {
            boolean red = row == Settings.STORAGE && m.dStorageRed;
            textCond(46f, red ? C_RED : C_TEXT);
            fit(c, m.dSet[row] != null ? m.dSet[row] : "", 552f, 232f, 262f, 0);
            line(c, 552f, 262f, 814f, 262f, C_LINE, 1f);
            if (row == Settings.ABOUT) {
                text(16f, C_TEXT3, false);
                fit(c, m.dAboutMore, 552f, 292f, 262f, 0);
                text(16f, C_TEXT2, false);
                fit(c, "mfilm.app · @mfilm.official", 552f, 320f, 262f, 0);
            } else if (row == Settings.SUPPORT) {
                star(c, 562f, 291f, 8f, C_AMBER);
                text(17f, C_TEXT2, false);
                fit(c, Lang.t("M-Film is free."), 580f, 297f, 234f, 0);
                text(16f, C_TEXT3, false);
                fit(c, Lang.t("A coffee keeps it going."), 552f, 324f, 262f, 0);
            } else if (row == Settings.SCREEN) {
                // a ramp to judge the choice by: it should look smooth, with no rings or stripes
                c.drawRect(552f, 280f, 814f, 324f, ramp);
            }
        }
        unshift(c, setPic);
        text(17f, C_TEXT2, false);
        fitLines(c, Settings.help(row), 552f, 358f + setHelp, 28f, 262f);
    }

    // ------------------------------------------------------------ SHOOTING

    void drawShooting(Canvas c) {
        RollLog r = m.storeState != null ? m.storeState.activeRoll : null;
        if (r == null) return;
        if (m.demoMode) {
            rectFill(c, 0f, 0f, W, H, C_PANEL);
            text(22f, C_TEXT3, true);
            fit(c, Lang.t("DEMO MODE (NO SONY CAMERA)"), 427f, H / 2f - 20f, 800f, 1);
            text(18f, C_TEXT3, false);
            fit(c, Lang.t("Shutter simulates a shot · MENU for Home"), 427f, H / 2f + 12f, 800f, 1);
        }
        // never animate while the camera is writing files
        freeze = m.saving;
        int hud = Settings.get(m.storeState, Settings.HUD);
        int focus = Settings.get(m.storeState, Settings.FOCUS);
        boolean batt = Settings.on(m.storeState, Settings.BATTERY);
        // grid and AF point belong to the whole picture
        if (focus != 0 && !m.magnified) hudP.focusScreen(c, focus, hud == Settings.HUD_RANGEFINDER);
        if (m.afShown && !m.magnified) drawAfPoint(c);
        if (m.magnified) drawMagMark(c);
        if (hud != Settings.HUD_OFF) drawFlashMark(c);
        switch (hud) {
            case Settings.HUD_MINIMAL:
                drawMinimal(c, batt);
                break;
            case Settings.HUD_RANGEFINDER:
                hudP.rangefinder(c, r, batt);
                break;
            case Settings.HUD_CLEAN:
                hudP.clean(c, batt);
                break;
            case Settings.HUD_OFF:
                hudP.off(c);
                break;
            default:
                drawClassic(c, r, batt);
                break;
        }
        if (m.inFocus) drawFocusDot(c);     // last: a banner must not hide it
    }

    /**
     * Settings > AF point = Movable: corner marks round the camera's flexible spot. While it is being moved
     * (ENTER on the viewfinder) the marks are amber with arrows and a line saying how to finish.
     */
    void drawAfPoint(Canvas c) {
        float cx = m.lvL + (m.afX + 1000) * (m.lvR - m.lvL) / 2000f;
        float cy = m.lvT + (m.afY + 1000) * (m.lvB - m.lvT) / 2000f;
        float hw = 30f, hh = 22f, leg = 10f;
        int col = m.afMoving ? C_AMBER : 0xCCF2EFE8;
        float l = cx - hw, t = cy - hh, r = cx + hw, b = cy + hh;
        line(c, l, t, l + leg, t, col, 2f);
        line(c, l, t, l, t + leg, col, 2f);
        line(c, r, t, r - leg, t, col, 2f);
        line(c, r, t, r, t + leg, col, 2f);
        line(c, l, b, l + leg, b, col, 2f);
        line(c, l, b, l, b - leg, col, 2f);
        line(c, r, b, r - leg, b, col, 2f);
        line(c, r, b, r, b - leg, col, 2f);
        if (!m.afMoving) return;
        fill.setColor(a(C_AMBER));
        float[][] tips = {{cx, t - 14f, 0f, -1f}, {cx, b + 14f, 0f, 1f}, {l - 14f, cy, -1f, 0f}, {r + 14f, cy, 1f, 0f}};
        for (float[] q : tips) {
            path.reset();
            path.moveTo(q[0] + q[2] * 6f, q[1] + q[3] * 6f);
            path.lineTo(q[0] - q[3] * 6f - q[2] * 2f, q[1] - q[2] * 6f - q[3] * 2f);
            path.lineTo(q[0] + q[3] * 6f - q[2] * 2f, q[1] + q[2] * 6f - q[3] * 2f);
            path.close();
            c.drawPath(path, fill);
        }
        text(18f, C_TEXT, true);
        String hint = Lang.t("AF POINT: ARROWS MOVE · ENTER OK · TRASH CENTRE");
        float ww = Math.min(tp.measureText(hint), 780f) + 32f;
        roundRect(c, 427f - ww / 2f, 372f + ex, 427f + ww / 2f, 404f + ex, 14f, C_HUD_BAR);
        fit(c, hint, 427f, 394f + ex, 780f, 1);
    }

    /**
     * In focus (#24, #25): a green dot at the top right, in every viewfinder style. On a 16:9 screen that is beside
     * a 3:2 picture, not on it. Banner text ends at x = 807, so the dot is clear of the longest one.
     */
    void drawFocusDot(Canvas c) {
        fill.setColor(a(0xB3000000));
        c.drawCircle(820f, 35f, 13f, fill);
        fill.setColor(a(C_GREEN));
        c.drawCircle(820f, 35f, 9f, fill);
    }

    /** Top right while live view is magnified: a magnifying glass and how many times. */
    void drawMagMark(Canvas c) {
        text(20f, C_AMBER, true);
        float r = 840f, l = r - 46f - (m.dMag.length() > 0 ? tp.measureText(m.dMag) + 8f : 0f);
        roundRect(c, l, 14f, r, 56f, 8f, C_HUD_BAR);
        text(20f, C_AMBER, true);
        c.drawText(m.dMag, l + 42f, 42f, tp);
        stroke.setColor(a(C_AMBER));
        stroke.setStrokeWidth(2.5f);
        c.drawCircle(l + 21f, 32f, 8f, stroke);
        line(c, l + 27f, 38f, l + 34f, 45f, C_AMBER, 3f);
    }

    static final int FLASH_BLINK_MS = 500;
    static final int FLASH_BLINK_PHASE_MS = 125;

    /**
     * Top left while shooting: a lightning bolt once the camera has shown the pop-up flash is up and the flash
     * is set to fire ("A" beside it for auto). When the flash comes up the bolt blinks for FLASH_BLINK_MS, like a
     * film camera's charging lamp, and keeps blinking while the camera says it is charging; then it stays on
     * until the camera shows the flash is down. Banners are drawn over it.
     */
    void drawFlashMark(Canvas c) {
        String fm = m.flashMode;
        if (fm == null || "off".equals(fm)) return;
        if (!m.flashUp && !m.flashCharging) return;
        boolean auto = "auto".equals(fm);
        float l = 14f, t = 14f, r = auto ? 82f : 60f, b = 56f;
        roundRect(c, l, t, r, b, 8f, C_HUD_BAR);
        if (!motionOff && !freeze) {
            long ph = tFlash != 0L ? Math.max(0L, frameNow - tFlash) : -1L;
            if (ph >= 0L && (m.flashCharging || ph < FLASH_BLINK_MS)) {
                animPending = true;
                animArea(l, t, r, b);
                if ((ph / FLASH_BLINK_PHASE_MS) % 2L == 1L) return;
            }
        }
        path.reset();
        path.moveTo(l + 27f, t + 6f);
        path.lineTo(l + 12f, t + 24f);
        path.lineTo(l + 21f, t + 24f);
        path.lineTo(l + 17f, t + 37f);
        path.lineTo(l + 33f, t + 17f);
        path.lineTo(l + 24f, t + 17f);
        path.lineTo(l + 28f, t + 6f);
        path.close();
        fill.setColor(a(C_AMBER));
        c.drawPath(path, fill);
        if (auto) {
            text(20f, C_AMBER, true);
            c.drawText("A", l + 42f, t + 29f, tp);
        }
    }

    void drawClassic(Canvas c, RollLog r, boolean batt) {
        // Top banner: saving > transient banner > persistent alert
        if (m.saving) {
            banner(c, m.dAlertLong, BANNER_WARN);
        } else if (m.bannerText != null) {
            popBanner(c, m.bannerText, m.bannerKind);
        } else if (m.dAlertLong != null) {
            banner(c, m.dAlertLong, m.dAlertRed ? BANNER_WARN : BANNER_AMBER);
        }

        float dy = snap(ex);
        shift(c, dy);
        rectFill(c, 0f, 420f, W, H0 + 1f, C_HUD_BAR);
        float pc = prog(tCount, 300);
        if (pc < 1f) animArea(0f, 416f, W, H0);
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
        fit(c, m.dHudFilm, 838f, batt ? 446f : 457f, 186f, 2);
        if (batt) {
            text(16f, C_TEXT2, false);
            fit(c, m.dBatt, 838f, 470f, 186f, 2);
        }
        unshift(c, dy);
    }

    void drawMinimal(Canvas c, boolean batt) {
        if (m.bannerText != null && !m.saving) popBanner(c, m.bannerText, m.bannerKind);

        float dy = snap(ex);
        shift(c, dy);
        // Idle corner bar
        roundRect(c, 540f, 428f, 840f, 472f, 6f, C_HUD_BAR);
        text(18f, C_TEXT2, true);
        c.drawText(m.dModeLetter, 552f, 457f, tp);
        if (batt) drawBattery(c, 806f, 444f, C_TEXT2);
        text(18f, C_TEXT2, false);
        float tw = tp.measureText(m.dTotal);
        float totalX = (batt ? 798f : 828f) - tw;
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
                if (pin < 1f) animArea(10f, 420f, 530f, H0);
                e = easeOut(pin);
            } else {
                float out = prog(tPillOut, 180);
                if (tPillOut != 0L && out < 1f) animArea(10f, 420f, 530f, H0);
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
        unshift(c, dy);
    }

    /** Scale of the mode badge for the P/A/S/M change pop (1 = at rest). */
    float badgePop() {
        float e = prog(tMode, 280);
        if (e >= 1f) return 1f;
        animArea(0f, 416f, 130f, H0);
        return 1f + 0.3f * (1f - easeOut(e));
    }

    /**
     * Mode badge centred at (39, 450), scaled by s. The box is scaled by hand and the letter uses a
     * whole-pixel size, so the pop does not force the font engine to re-rasterise at a new matrix every frame.
     */
    void drawBadge(Canvas c, float s, float hw, float hh, float rad, float textSize, float baseOff,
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
    void drawRollingCount(Canvas c, float x, float y, float e, float top, float bottom) {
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

    static int withAlpha(int color, int alpha) {
        int a = ((color >>> 24) * alpha) / 255;
        return (a << 24) | (color & 0x00FFFFFF);
    }

    /**
     * Transient banner that drops in from above with a small overshoot and fades up. Translation only:
     * a scaled banner made the font engine re-rasterise the whole line every frame.
     */
    void popBanner(Canvas c, String s, int kind) {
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

    void drawSlots(Canvas c, float left, float right, float cy, float baseline,
                           float pillH, float activeSize, float dimSize) {
        float sw = (right - left) / 4f;
        int target = -1;
        if (m.focusSlot >= 0 && m.focusSlot < 4 && m.exposureLive
                && ExposureModel.slotAvailable(m.expMode, m.focusSlot, m.apertureKnown)
                && !(m.isoLocked && m.focusSlot == ExposureModel.SLOT_ISO)) {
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
            boolean locked = m.isoLocked && s == ExposureModel.SLOT_ISO;
            boolean avail = m.exposureLive && ExposureModel.slotAvailable(m.expMode, s, m.apertureKnown) && !locked;
            boolean active = avail && s == m.focusSlot;
            float l = left + sw * s;
            float cx = l + sw / 2f;
            if (active) {
                text(activeSize, C_AMBER, true);
            } else if (avail) {
                text(activeSize, C_TEXT, true);
            } else if (locked) {
                // the film's own speed: shown, with a padlock, but not to be chosen
                text(dimSize, C_TEXT2, true);
                float tw = Math.min(tp.measureText(m.dSlot[s]), sw - 30f);
                padlock(c, cx - tw / 2f - 9f, baseline - 6f, C_AMBER_DIM);
                fit(c, m.dSlot[s], cx + 7f, baseline, sw - 30f, 1);
                continue;
            } else {
                text(dimSize, C_DIMMED, false);
            }
            fit(c, m.dSlot[s], cx, baseline, sw - 14f, 1);
        }
    }

    /** A small padlock centred on (cx, cy). */
    void padlock(Canvas c, float cx, float cy, int color) {
        stroke.setColor(a(color));
        stroke.setStrokeWidth(1.8f);
        rect.set(cx - 3.5f, cy - 8f, cx + 3.5f, cy + 1f);
        c.drawArc(rect, 180f, 180f, false, stroke);
        roundRect(c, cx - 5.5f, cy - 3f, cx + 5.5f, cy + 6f, 1.5f, color);
    }

    void banner(Canvas c, String s, int kind) {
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

    void drawTopBar(Canvas c, String page) {
        line(c, 0f, 46f, W, 46f, C_LINE, 1f);
        fill.setColor(C_AMBER);
        c.drawPath(hexPath, fill);
        fill.setColor(cBg);
        c.drawCircle(33f, 23f, 3.5f, fill);
        text(18f, C_TEXT, true);
        c.drawText("M·FILM", 50f, 29f, tp);
        float x = 50f + tp.measureText("M·FILM") + 10f;
        tp.setColor(C_LINE_STRONG);
        c.drawText("|", x, 29f, tp);
        x += tp.measureText("|") + 10f;
        text(18f, C_TEXT3, false);
        float pageX = x;
        String pageText = Lang.t(page);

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
            rx -= pw + 18f;
        }
        // the page's name takes the room left between the mark and the status on the right
        text(18f, C_TEXT3, false);
        fit(c, pageText, pageX, 29f, Math.max(60f, rx - pageX), 0);
    }

    void drawBattery(Canvas c, float x, float y, int color) {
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

    void drawHints(Canvas c, HintSet hs) {
        hintLine(c, C_LINE);
        drawHintRow(c, hs.keys, hs.labels, hs.keys.length);
    }

    /** The line over the key hints. */
    void hintLine(Canvas c, int color) {
        float y = 434f + snap(ex);
        line(c, 0f, y, W, y, color, 1f);
    }

    /** A row of n key hints along the bottom, made smaller as a whole when it is wider than the screen. */
    void drawHintRow(Canvas c, char[][] keys, String[] labels, int n) {
        float total = 0f;
        for (int i = 0; i < n; i++) {
            text(16f, C_TEXT, true);
            total += keyWidth(keys[i]) + 16f + 8f;
            text(18f, C_TEXT2, false);
            total += tp.measureText(labels[i]);
        }
        total += 22f * (n - 1);
        float f = total > 806f ? 806f / total : 1f;
        if (f < 1f) noteShrunk(f, "hints: " + labels[0] + " ... " + labels[n - 1]);
        c.save();
        c.translate(0f, snap(ex));
        if (f < 1f) c.scale(f, f, 24f, 463f);
        float x = 24f;
        for (int i = 0; i < n; i++) {
            x = drawKeycap(c, keys[i], x, 463f) + 8f;
            text(18f, C_TEXT2, false);
            c.drawText(labels[i], x, 463f, tp);
            x += tp.measureText(labels[i]) + 22f;
        }
        c.restore();
    }

    /** Draws a keycap whose text baseline is y; returns its right edge. */
    float drawKeycap(Canvas c, char[] key, float x, float y) {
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

    float keyWidth(char[] key) {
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

    static boolean isArrow(char ch) {
        return ch == UP || ch == DOWN || ch == LEFT || ch == RIGHT;
    }

    /** Filled triangle centred at (cx, cy) of the given size pointing in the arrow char's direction. */
    void triangle(Canvas c, float cx, float cy, float size, char dir, int color) {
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

    void text(float size, int color, boolean bold) {
        tp.setTextSize(size);
        tp.setColor(a(color));
        tp.setTypeface(bold ? fBold : fRegular);
    }

    /** Barlow Condensed SemiBold, for big names and numbers (as on the ML screens). */
    void textCond(float size, int color) {
        tp.setTextSize(size);
        tp.setColor(a(color));
        tp.setTypeface(fCond);
    }

    /**
     * Letter-spaced text (Android 2.3 has no letterSpacing), drawn a glyph at a time without allocating.
     * align: 0 = left at x, 1 = centred on x, 2 = right edge at x.
     */
    void tracked(Canvas c, String s, float x, float y, float track, int align) {
        tracked(c, s, x, y, track, align, 0f);
    }

    /** {@link #tracked}, shrunk to fit maxW when it is wider (0 = any width): translations run longer. */
    void tracked(Canvas c, String s, float x, float y, float track, int align, float maxW) {
        if (s == null) return;
        int n = s.length();
        if (n == 0) return;
        float size = tp.getTextSize();
        int gaps = trackGaps(s);
        float tw = tp.measureText(s) + track * gaps;
        if (maxW > 0f && tw > maxW) {
            float k = maxW / tw;
            noteShrunk(k, s);
            tp.setTextSize(Math.max(1f, (float) Math.floor(size * k)));
            track *= k;
            tw = tp.measureText(s) + track * gaps;
        }
        float px = align == 1 ? x - tw / 2f : (align == 2 ? x - tw : x);
        for (int i = 0; i < n; i++) {
            oneChar[0] = s.charAt(i);
            c.drawText(oneChar, 0, 1, px, y, tp);
            px += tp.measureText(oneChar, 0, 1);
            // a Thai mark sits over the letter before it: no space between the two
            if (i + 1 < n && !Lang.isThaiMark(s.charAt(i + 1))) px += track;
        }
        tp.setTextSize(size);
    }

    /** How many gaps letter-spacing puts in s: one between letters, none before a mark that sits on a letter. */
    static int trackGaps(String s) {
        int g = 0;
        for (int i = 1, n = s.length(); i < n; i++) {
            if (!Lang.isThaiMark(s.charAt(i))) g++;
        }
        return g;
    }

    /** color with the current fade (gAlpha) applied. */
    int a(int color) {
        return gAlpha >= 255 ? color : withAlpha(color, gAlpha);
    }

    void centered(Canvas c, String s, float cx, float y) {
        if (s == null) return;
        c.drawText(s, cx - tp.measureText(s) / 2f, y, tp);
    }

    /**
     * PC preview only (tools/ui-preview): every text that had to be shrunk to fit its room, as "scale|text",
     * so a translation that is too long is found without reading every screen. Null on the camera.
     */
    static java.util.List<String> shrunk;

    private static void noteShrunk(float k, String s) {
        java.util.List<String> l = shrunk;
        if (l != null) l.add(String.format(Locale.US, "%.2f|%s", k, s));
    }

    /** Draws s shrunk to fit maxW. align: 0 = left at x, 1 = centred on x, 2 = right edge at x. */
    void fit(Canvas c, String s, float x, float y, float maxW, int align) {
        if (s == null || s.length() == 0) return;
        float size = tp.getTextSize();
        float tw = tp.measureText(s);
        if (tw > maxW && tw > 0f) {
            noteShrunk(maxW / tw, s);
            // whole-pixel size keeps the glyph cache warm (see drawCanister)
            tp.setTextSize(Math.max(1f, (float) Math.floor(size * maxW / tw)));
            tw = tp.measureText(s);
        }
        float dx = align == 1 ? x - tw / 2f : (align == 2 ? x - tw : x);
        c.drawText(s, dx, y, tp);
        tp.setTextSize(size);
    }

    /** The lines of s ("\n" between them) from baseline y, pitch apart, each shrunk to fit maxW. */
    void fitLines(Canvas c, String s, float x, float y, float pitch, float maxW) {
        if (s == null) return;
        int from = 0;
        while (true) {
            int nl = s.indexOf('\n', from);
            if (nl < 0) {
                fit(c, from == 0 ? s : s.substring(from), x, y, maxW, 0);
                return;
            }
            fit(c, s.substring(from, nl), x, y, maxW, 0);
            from = nl + 1;
            y += pitch;
        }
    }

    void rectFill(Canvas c, float l, float t, float r, float b, int color) {
        fill.setColor(a(color));
        c.drawRect(l, t, r, b, fill);
    }

    void roundRect(Canvas c, float l, float t, float r, float b, float rad, int color) {
        fill.setColor(a(color));
        rect.set(l, t, r, b);
        c.drawRoundRect(rect, rad, rad, fill);
    }

    void strokeRound(Canvas c, float l, float t, float r, float b, float rad, int color, float width) {
        stroke.setColor(a(color));
        stroke.setStrokeWidth(width);
        rect.set(l, t, r, b);
        c.drawRoundRect(rect, rad, rad, stroke);
    }

    void line(Canvas c, float x1, float y1, float x2, float y2, int color, float width) {
        stroke.setColor(a(color));
        stroke.setStrokeWidth(width);
        c.drawLine(x1, y1, x2, y2, stroke);
    }

    static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
