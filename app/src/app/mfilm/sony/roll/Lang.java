package app.mfilm.sony.roll;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Locale;

/**
 * The app's language. Every text the photographer reads is written in English in the code and looked up here:
 * {@link #t} gives the same text in the chosen language, or the English itself when there is none.
 *
 * A language is one file, assets/lang/&lt;code&gt;.txt: the English line, then its translation on the next line,
 * with a blank line between pairs ("#" starts a comment; "\n" in a text is a line break; {0}, {1} stand for
 * values the app fills in). tools/i18n/check.py lists what a file is missing.
 *
 * The camera's Android is 2.3, which lays text out one glyph after another: no shaping. Latin, Cyrillic, Greek,
 * Chinese, Japanese and Korean need none. Thai does (a tone mark sits higher over a vowel, and moves left over
 * a tall letter), so {@link #shapeThai} picks those forms itself, from private-use codes the app's own fonts
 * carry (tools/i18n/build_fonts.py). Arabic, Persian and Hindi cannot be drawn this way and are left out.
 */
public final class Lang {
    public static final int EN = 0;
    /** Never reorder: Settings keeps the choice as a place in this list. New languages go at the end. */
    public static final String[] CODES = {
        "en", "th", "ja", "zh-CN", "zh-TW", "ko", "es", "fr", "de", "it", "pt", "ru", "nl", "pl", "tr", "vi", "id"
    };
    /** Each language's own name, shown in Settings > Language once it is chosen (so its font has the letters). */
    public static final String[] NAMES = {
        "English", "\u0e44\u0e17\u0e22", "\u65e5\u672c\u8a9e", "\u7b80\u4f53\u4e2d\u6587", "\u7e41\u9ad4\u4e2d\u6587",
        "\ud55c\uad6d\uc5b4", "Espa\u00f1ol", "Fran\u00e7ais", "Deutsch", "Italiano", "Portugu\u00eas",
        "\u0420\u0443\u0441\u0441\u043a\u0438\u0439", "Nederlands", "Polski", "T\u00fcrk\u00e7e",
        "Ti\u1ebfng Vi\u1ec7t", "Bahasa Indonesia"
    };
    /** Which fonts a language is drawn with: "" = MFilm-*.ttf (Latin, Cyrillic, Greek, Thai), else MFilm-&lt;this&gt;-*.ttf. */
    public static final String[] FONTS = {
        "", "", "ja", "sc", "tc", "kr", "", "", "", "", "", "", "", "", "", "", ""
    };

    private static volatile HashMap<String, String> map;      // null = English
    private static volatile int current = EN;
    private static volatile Locale caseLocale = Locale.US;

    private Lang() {
    }

    public static int current() {
        return current;
    }

    public static String code() {
        return CODES[current];
    }

    /** The text in the current language, or itself. Allocates nothing, so it may be called while drawing. */
    public static String t(String en) {
        HashMap<String, String> m = map;
        if (m == null || en == null) return en;
        String s = m.get(en);
        return s != null ? s : en;
    }

    /** {@link #t} with {0}, {1}... filled in. */
    public static String f(String en, Object... args) {
        String s = t(en);
        if (args == null || s == null || s.indexOf('{') < 0) return s;
        StringBuilder b = new StringBuilder(s.length() + 16);
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char ch = s.charAt(i);
            if (ch == '{' && i + 2 < n && s.charAt(i + 2) == '}') {
                int k = s.charAt(i + 1) - '0';
                if (k >= 0 && k < args.length) {
                    b.append(args[k]);
                    i += 2;
                    continue;
                }
            }
            b.append(ch);
        }
        return b.toString();
    }

    /** Capitals in the current language's own way (Turkish i becomes \u0130); scripts without capitals stay as they are. */
    public static String up(String s) {
        return s == null ? null : upper(s, caseLocale);
    }

    /** Capitals by a language's rules; the app's own name keeps its letters (Turkish would write "M-F\u0130LM"). */
    private static String upper(String s, Locale loc) {
        String u = s.toUpperCase(loc);
        return u.indexOf("M-F\u0130LM") < 0 ? u : u.replace("M-F\u0130LM", "M-FILM");
    }

    /** The place of a language code in {@link #CODES}, or -1. */
    public static int find(String code) {
        for (int i = 0; i < CODES.length; i++) {
            if (CODES[i].equalsIgnoreCase(code)) return i;
        }
        return -1;
    }

    /** The app language for the language the camera is set to; English when the app does not have it. */
    public static int detect(Locale l) {
        if (l == null) return EN;
        String lang = l.getLanguage() != null ? l.getLanguage().toLowerCase(Locale.US) : "";
        String country = l.getCountry() != null ? l.getCountry().toUpperCase(Locale.US) : "";
        if (lang.equals("zh")) {
            boolean trad = country.equals("TW") || country.equals("HK") || country.equals("MO");
            return find(trad ? "zh-TW" : "zh-CN");
        }
        if (lang.equals("in")) lang = "id";                  // Java's old code for Indonesian
        int i = find(lang);
        return i < 0 ? EN : i;
    }

    public static void useEnglish() {
        map = null;
        current = EN;
        caseLocale = Locale.US;
    }

    /**
     * Reads a language file and makes it the current language. Returns how many texts it holds. English needs
     * no file: pass null. On an I/O error the language is left as it was.
     */
    public static int load(int lang, InputStream in) throws IOException {
        if (lang <= EN || lang >= CODES.length || in == null) {
            useEnglish();
            return 0;
        }
        Locale loc = CODES[lang].equals("tr") ? new Locale("tr") : Locale.US;
        boolean thai = CODES[lang].equals("th");
        HashMap<String, String> m = new HashMap<String, String>(1024);
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 8192);
        try {
            String src = null;
            String line;
            boolean first = true;
            while ((line = r.readLine()) != null) {
                if (first) {
                    first = false;
                    if (line.length() > 0 && line.charAt(0) == '\ufeff') line = line.substring(1);
                }
                String s = line.trim();
                if (s.length() == 0) {
                    src = null;
                    continue;
                }
                if (s.charAt(0) == '#') continue;
                if (src == null) {
                    src = unescape(s);
                } else {
                    String tr = unescape(s);
                    m.put(src, thai ? shapeThai(tr) : tr);
                    src = null;
                }
            }
        } finally {
            r.close();
        }
        // a text in capitals that the file does not give is the capitals of the one it does ("Darkroom" -> "DARKROOM")
        HashMap<String, String> caps = new HashMap<String, String>();
        for (java.util.Map.Entry<String, String> e : m.entrySet()) {
            String k = e.getKey().toUpperCase(Locale.US);
            if (!m.containsKey(k)) caps.put(k, upper(e.getValue(), loc));
        }
        m.putAll(caps);
        caseLocale = loc;
        current = lang;
        map = m;
        return m.size() - caps.size();
    }

    private static String unescape(String s) {
        return s.indexOf('\\') < 0 ? s : s.replace("\\n", "\n");
    }

    // ------------------------------------------------------------ Thai

    private static boolean thaiBase(char c) {
        return c >= '\u0e01' && c <= '\u0e2e';
    }

    private static boolean thaiTall(char c) {
        return c == '\u0e1b' || c == '\u0e1d' || c == '\u0e1f';      // ป ฝ ฟ: marks over them move left
    }

    private static boolean thaiUpper(char c) {
        return c == '\u0e31' || (c >= '\u0e34' && c <= '\u0e37') || c == '\u0e47' || c == '\u0e4d';
    }

    private static boolean thaiTone(char c) {
        return c >= '\u0e48' && c <= '\u0e4c';
    }

    private static boolean thaiLower(char c) {
        return c >= '\u0e38' && c <= '\u0e3a';
    }

    /** True for a Thai mark that is drawn over or under the letter before it (it takes no room of its own). */
    public static boolean isThaiMark(char c) {
        return c == '\u0e31' || (c >= '\u0e34' && c <= '\u0e3a') || (c >= '\u0e47' && c <= '\u0e4e')
                || (c >= '\uf701' && c <= '\uf70e') || (c >= '\uf710' && c <= '\uf71f')
                || (c >= '\uf730' && c <= '\uf737');
    }

    /**
     * Thai as the camera can draw it: the right form of each mark for the letters around it, as the private-use
     * codes of the app's fonts (the layout a shaping engine would do, which Android 2.3 has none of).
     * <pre>
     * F700 tho than, F70F yo ying without their lower part   (a vowel goes under them)
     * F720 do chada, F721 to patak with a short tail, then the vowel under them lower: F718-F71A
     * F701-F704 sara i, ii, ue, uee moved left; F710 mai han-akat, F711 nikhahit, F712 mai taikhu moved left
     * F70A-F70E tone marks; F705-F709 moved left; F71B-F71F high (over a vowel); F713-F717 high and left
     * F730-F733 nikhahit with a tone mark over it (sara am); F734-F737 the same moved left
     * F722 lo chula with a short top (a mark goes over it)
     * </pre>
     */
    public static String shapeThai(String s) {
        int n = s.length();
        boolean any = false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c >= '\u0e31' && c <= '\u0e4e') {
                any = true;
                break;
            }
        }
        if (!any) return s;
        StringBuilder b = new StringBuilder(n + 4);
        char base = 0;
        boolean tall = false, upper = false, shortTail = false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            char next = i + 1 < n ? s.charAt(i + 1) : 0;
            if (thaiBase(c)) {
                base = c;
                tall = thaiTall(c);
                upper = false;
                shortTail = false;
                if (thaiLower(next)) {
                    if (c == '\u0e10') c = '\uf700';
                    else if (c == '\u0e0d') c = '\uf70f';
                    else if (c == '\u0e0e') {
                        c = '\uf720';
                        shortTail = true;
                    } else if (c == '\u0e0f') {
                        c = '\uf721';
                        shortTail = true;
                    }
                } else if (c == '\u0e2c' && (thaiUpper(next) || thaiTone(next))) {
                    c = '\uf722';
                }
                b.append(c);
            } else if (base != 0 && thaiLower(c)) {
                b.append(shortTail ? (char) ('\uf718' + (c - '\u0e38')) : c);
            } else if (base != 0 && thaiUpper(c)) {
                upper = true;
                if (!tall) b.append(c);
                else if (c == '\u0e31') b.append('\uf710');
                else if (c == '\u0e4d') b.append('\uf711');
                else if (c == '\u0e47') b.append('\uf712');
                else b.append((char) ('\uf701' + (c - '\u0e34')));
            } else if (base != 0 && thaiTone(c)) {
                int k = c - '\u0e48';
                if (next == '\u0e33' && k < 4) {
                    // sara am after a tone mark: the ring with the mark over it, then sara aa
                    b.append((char) ((tall ? '\uf734' : '\uf730') + k)).append('\u0e32');
                    i++;
                    base = 0;
                } else if (upper) {
                    b.append((char) ((tall ? '\uf713' : '\uf71b') + k));
                } else {
                    b.append((char) ((tall ? '\uf705' : '\uf70a') + k));
                }
            } else if (c == '\u0e33' && base != 0) {
                // sara am is its ring over the letter, then sara aa
                b.append(tall ? '\uf711' : '\u0e4d').append('\u0e32');
                base = 0;
            } else {
                b.append(c);
                base = 0;
            }
        }
        return b.toString();
    }
}
