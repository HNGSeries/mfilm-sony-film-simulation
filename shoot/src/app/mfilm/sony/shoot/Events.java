package app.mfilm.sony.shoot;

import java.util.ArrayList;
import java.util.List;

/**
 * Things that happen on the UI thread (keys, camera callbacks) that the stage
 * thread waits for. Times are SystemClock.uptimeMillis().
 */
final class Events {
    static final class Event {
        final long t;
        final String type;
        final String info;
        final int code;

        Event(long t, String type, String info, int code) {
            this.t = t;
            this.type = type;
            this.info = info;
            this.code = code;
        }
    }

    private final List<Event> list = new ArrayList<Event>();

    synchronized void add(String type, String info, int code) {
        list.add(new Event(android.os.SystemClock.uptimeMillis(), type, info, code));
        if (list.size() > 500) list.remove(0);
        notifyAll();
    }

    /** First event of this type at or after time since, or null after timeoutMs (or when cancelled). */
    Event waitFor(String type, long since, long timeoutMs, Cancel cancel) throws InterruptedException {
        long end = android.os.SystemClock.uptimeMillis() + timeoutMs;
        synchronized (this) {
            while (true) {
                for (Event e : list) {
                    if (e.t >= since && e.type.equals(type)) return e;
                }
                long left = end - android.os.SystemClock.uptimeMillis();
                if (left <= 0 || cancel.isCancelled()) return null;
                wait(Math.min(left, 200));
            }
        }
    }

    /** All events of this type in [from, to]. */
    synchronized List<Event> between(String type, long from, long to) {
        List<Event> out = new ArrayList<Event>();
        for (Event e : list) {
            if (e.t >= from && e.t <= to && e.type.equals(type)) out.add(e);
        }
        return out;
    }

    interface Cancel {
        boolean isCancelled();
    }
}
