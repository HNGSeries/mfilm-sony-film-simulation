package app.mfilm.sony.roll;

/**
 * What the extra dials and buttons of the bigger bodies (a6000, a6300, a6500 ...) do while shooting, as the
 * photographer sets them in Settings. Pure Java, so the rules are unit-tested on the PC.
 *
 * A dial either turns the value the viewfinder has selected (what the main wheel does), always turns one
 * value, or does nothing. A button either moves the selection, selects one value for the dials to turn,
 * or does one of the shooting screen's jobs (shooting mode, viewfinder style, the roll).
 * Everywhere but the shooting screen, every dial scrolls and these buttons do nothing.
 */
public final class KeyMap {
    public static final int DIAL_SELECTED = 0;
    public static final int DIAL_SS = 1;
    public static final int DIAL_F = 2;
    public static final int DIAL_ISO = 3;
    public static final int DIAL_EV = 4;
    public static final int DIAL_OFF = 5;
    public static final String[] DIAL_CHOICES = {"Selected value", "Shutter", "Aperture", "ISO", "Exp. comp", "Off"};

    public static final int BTN_OFF = 0;
    public static final int BTN_NEXT = 1;
    public static final int BTN_SS = 2;
    public static final int BTN_F = 3;
    public static final int BTN_ISO = 4;
    public static final int BTN_EV = 5;
    public static final int BTN_MODE = 6;
    public static final int BTN_HUD = 7;
    public static final int BTN_ROLL = 8;
    public static final String[] BUTTON_CHOICES = {
        "Off", "Next value", "Select shutter", "Select aperture", "Select ISO", "Select exp. comp",
        "Shooting mode", "Viewfinder style", "Open roll"
    };

    /** The AEL button's scan code (ScalarInput ISV_KEY_AEL). */
    public static final int SC_AEL = 532;
    /**
     * #293 (a6500, temporary for testing): ScalarInput ISV_KEY_AEL_AFMF, seen in the a6500's MFILM.LOG. It is not
     * yet known whether the AEL button or the AF/MF/AEL lever sends it; until the reporter confirms, it does
     * what the Settings AEL row says, like 532.
     */
    public static final int SC_AEL_AFMF = 638;

    private static final String[] SLOT_NAMES = {"SHUTTER", "APERTURE", "ISO", "EXP. COMP"};

    private KeyMap() {
    }

    /** True for the scan codes that do the Settings AEL row's job: 532, and (#293, temporary) the a6500's 638. */
    public static boolean isAelKey(int sc) {
        return sc == SC_AEL || sc == SC_AEL_AFMF;
    }

    /**
     * #293 (a6500, logging only): ScalarInput ISV_KEY_SLI_AF_MF_AEL, seen once in the second a6500 log. By its
     * name the AF/MF/AEL lever; it does nothing in M-Film.
     */
    public static final int SC_SLI_AF_MF_AEL = 589;

    /** #293 (temporary): the codes whose every press is logged, to tell the a6500's AEL button from its lever. */
    public static boolean isAelFamily(int sc) {
        return isAelKey(sc) || sc == SC_SLI_AF_MF_AEL;
    }

    /** The value a dial set to choice should turn, or SLOT_NONE for Off or a value this mode does not let you set. */
    public static int dialSlot(int choice, int mode, int focusSlot, boolean apertureKnown) {
        if (choice == DIAL_SELECTED) {
            return ExposureModel.sanitizeSlot(mode, focusSlot, apertureKnown);
        }
        int slot = fixedDialSlot(choice);
        return slot != ExposureModel.SLOT_NONE && ExposureModel.slotAvailable(mode, slot, apertureKnown)
                ? slot : ExposureModel.SLOT_NONE;
    }

    /** The one value a dial choice always turns (SLOT_NONE for Selected value and Off). */
    public static int fixedDialSlot(int choice) {
        switch (choice) {
            case DIAL_SS: return ExposureModel.SLOT_SS;
            case DIAL_F: return ExposureModel.SLOT_F;
            case DIAL_ISO: return ExposureModel.SLOT_ISO;
            case DIAL_EV: return ExposureModel.SLOT_EV;
            default: return ExposureModel.SLOT_NONE;
        }
    }

    /** The value a "Select ..." button choice selects (SLOT_NONE for the other choices). */
    public static int buttonSlot(int choice) {
        switch (choice) {
            case BTN_SS: return ExposureModel.SLOT_SS;
            case BTN_F: return ExposureModel.SLOT_F;
            case BTN_ISO: return ExposureModel.SLOT_ISO;
            case BTN_EV: return ExposureModel.SLOT_EV;
            default: return ExposureModel.SLOT_NONE;
        }
    }

    /** "SHUTTER", "APERTURE", "ISO", "EXP. COMP" for a banner, "" for none. */
    public static String slotName(int slot) {
        return slot >= 0 && slot < SLOT_NAMES.length ? Lang.t(SLOT_NAMES[slot]) : "";
    }

    /** Why a value cannot be set in this mode, for a short banner. */
    public static String notInMode(int slot, int mode, boolean apertureKnown) {
        if (slot == ExposureModel.SLOT_F && !apertureKnown) return Lang.t("APERTURE: SET ON THE LENS");
        return Lang.f("{0}: NOT SET BY HAND IN {1}", slotName(slot), ExposureModel.letter(mode));
    }
}
