package app.mfilm.sony.roll;

/**
 * How long a shot waits for the camera's shutter event.
 *
 * Issue #293 (a6500, night, ISO 3200): the shutter event did not come in 3.5 s, the shot failed, but the
 * camera still wrote DSC00499. The next press then saw two new files, took DSC00500 and warned
 * "one press made 2 photos". DSC00499 was on the card but not on the roll.
 *
 * Now, after 3.5 s with no event, the card is checked for a new photo (only files above the newest file
 * before the press) until 8 s. If one is there the shot goes on as if the event came. With no event and
 * no new file the shot fails "Shutter timeout" at 8 s (it was 3.5 s).
 */
public final class ShotWait {
    /** No shutter event by now: start looking at the card. */
    public static final long SHUTTER_TIMEOUT_MS = 3500L;
    /** No shutter event and no new photo on the card by now: the shot failed. */
    public static final long SHUTTER_GRACE_MS = 8000L;

    private ShotWait() {
    }

    /** Look on the card for the photo although the shutter event has not come. */
    public static boolean lateScan(boolean shutterReady, boolean lateFileSeen, long elapsedMs) {
        return !shutterReady && !lateFileSeen && elapsedMs > SHUTTER_TIMEOUT_MS;
    }

    /** Follow the photo file: the shutter event came, or the card already shows the new photo. */
    public static boolean followFile(boolean shutterReady, boolean lateFileSeen) {
        return shutterReady || lateFileSeen;
    }

    /** Fail "Shutter timeout": no shutter event and no new photo on the card by the end of the grace time. */
    public static boolean shutterTimedOut(boolean shutterReady, boolean lateFileSeen, long elapsedMs) {
        if (shutterReady || lateFileSeen) return false;
        return elapsedMs > SHUTTER_GRACE_MS;
    }
}
