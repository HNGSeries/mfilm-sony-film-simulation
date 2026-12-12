package app.mfilm.sony.roll;

import java.util.ArrayList;
import java.util.List;

/**
 * The films a photographer has starred: the FAVORITES shelf, the first one the film screen shows.
 * At most {@link #MAX}, kept in the order they were starred, in STATE.TXT as "fav=key,key,...".
 * Pure Java (unit-tested on the PC), so the other M-Film ports can follow the same rules.
 */
public final class Favorites {
    public static final int MAX = 5;

    /** toggle() results. */
    public static final int ADDED = 1;
    public static final int REMOVED = 0;
    public static final int FULL = -1;

    private Favorites() {
    }

    /** "portra400,hp5" to the keys the catalog knows, without repeats, at most MAX. */
    public static List<String> parse(String csv) {
        List<String> out = new ArrayList<String>(MAX);
        if (csv == null) return out;
        String[] parts = csv.split(",");
        for (int i = 0; i < parts.length && out.size() < MAX; i++) {
            String k = parts[i].trim();
            if (k.length() > 0 && FilmCatalog.byKey(k) != null && !out.contains(k)) out.add(k);
        }
        return out;
    }

    public static String format(List<String> keys) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(keys.get(i));
        }
        return sb.toString();
    }

    /** Stars key, or takes its star away. FULL (and nothing changes) when MAX films are starred already. */
    public static int toggle(List<String> keys, String key) {
        if (key == null || FilmCatalog.byKey(key) == null) return FULL;
        if (keys.remove(key)) return REMOVED;
        if (keys.size() >= MAX) return FULL;
        keys.add(key);
        return ADDED;
    }

    /** The starred films, in the order they were starred. */
    public static List<FilmCatalog.Film> films(List<String> keys) {
        List<FilmCatalog.Film> out = new ArrayList<FilmCatalog.Film>(MAX);
        for (int i = 0; i < keys.size(); i++) {
            FilmCatalog.Film f = FilmCatalog.byKey(keys.get(i));
            if (f != null) out.add(f);
        }
        return out;
    }
}
