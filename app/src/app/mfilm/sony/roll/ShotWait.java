package app.mfilm.sony.roll;

import java.util.List;

/**
 * What a shot does next while it waits for the camera, and the card check after a failed press.
 *
 * Issue #293 (a6500, night, ISO 3200): the shutter event did not come in 3.5 s, the shot failed, but the
 * camera still wrote DSC00499. The next press then saw two new files, took DSC00500 and warned
 * "one press made 2 photos". DSC00499 was on the card but not on the roll.
 *
 * Now, after 3.5 s with no event, the card is checked for a new photo (only files above the newest file
 * before the press) until 8 s. If one is there the shot goes on as if the event came. With no event and
 * no new photo the shot fails "Shutter timeout" at 8 s (it was 3.5 s). Once the new photo is on the card, a
 * late "canceled" status or camera error no longer drops it (review B3). A photo that still comes after a
 * failed press joins the baseline at the next press, so it is never counted as part of that press (B4).
 */
public final class ShotWait {
    /** No shutter event by now: start looking at the card. */
    public static final long SHUTTER_TIMEOUT_MS = 3500L;
    /** No shutter event and no new photo on the card by now: the shot failed. */
    public static final long SHUTTER_GRACE_MS = 8000L;

    /** Nothing yet: wait for the camera. */
    public static final int WAIT = 0;
    /** Follow the photo file until it is complete (shutter event OK, or the photo is on the card). */
    public static final int FOLLOW = 1;
    /** No shutter event after 3.5 s: look on the card for the new photo. */
    public static final int LATE_SCAN = 2;
    /** Camera error before any new photo was seen. */
    public static final int FAIL_ERROR = 3;
    /** Shutter event with a non-zero status (1 = canceled) before any new photo was seen. */
    public static final int FAIL_SHUTTER = 4;
    /** No shutter event and no new photo by the end of the grace time (look once more before failing). */
    public static final int FAIL_TIMEOUT = 5;

    private ShotWait() {
    }

    /**
     * The next step of the shot watcher, in this order: a new photo on the card wins over everything (B3),
     * then a camera error, then the shutter status, then the 3.5 s / 8 s times.
     */
    public static int decide(boolean camError, boolean shutterReady, int shutterStatus, boolean lateFileSeen,
                             long elapsedMs) {
        if (lateFileSeen) return FOLLOW;
        if (camError) return FAIL_ERROR;
        if (shutterReady) return shutterStatus != 0 ? FAIL_SHUTTER : FOLLOW;
        if (shutterTimedOut(false, false, elapsedMs)) return FAIL_TIMEOUT;
        if (lateScan(false, false, elapsedMs)) return LATE_SCAN;
        return WAIT;
    }

    /** A late status or camera error that came after the photo was already seen on the card (logged, not a failure). */
    public static boolean ignoredLateFailure(boolean camError, boolean shutterReady, int shutterStatus,
                                             boolean lateFileSeen) {
        return lateFileSeen && (camError || (shutterReady && shutterStatus != 0));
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

    /**
     * B4: after a failed press, photos the camera wrote later (new against the baseline) join the baseline
     * before the next press, so they never count as that press's photos.
     */
    public static DcimScanner.Snapshot absorbLatePhotos(DcimScanner.Snapshot baseline, List<DcimScanner.DcfNumber> added) {
        if (baseline == null || added == null) return baseline;
        DcimScanner.Snapshot s = baseline;
        for (int i = 0; i < added.size(); i++) {
            DcimScanner.DcfNumber n = added.get(i);
            s = s.withAdded(n.dirNo, n.fileNo);
        }
        return s;
    }
}
