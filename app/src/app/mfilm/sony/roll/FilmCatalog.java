package app.mfilm.sony.roll;

import java.util.ArrayList;
import java.util.List;

/**
 * Official M-Film stock catalog synced from Darkrooms films.json.
 * Keys match Darkrooms rolls.py / FILMS exactly so rolls develop without remapping.
 */
public final class FilmCatalog {
    public static final int GROUP_ALL = -1;
    /** The film screen's shelves: the photographer's starred films ({@link Favorites}), then groups 0..3. */
    public static final String[] GROUP_NAMES = {"FAVORITES", "COLOUR", "SLIDE", "B&W", "CINE"};

    public static final class Film {
        public final String key;
        public final String brand;
        public final String name;
        public final int iso;
        public final String process;
        public final int group;
        public final int accentColor;
        public final String desc;

        Film(String key, String brand, String name, int iso, String process, int group, int accentColor, String desc) {
            this.key = key;
            this.brand = brand;
            this.name = name;
            this.iso = iso;
            this.process = process;
            this.group = group;
            this.accentColor = accentColor;
            this.desc = desc;
        }

        public String displayName() {
            return brand + " " + name;
        }
    }

    public static final Film[] ALL = {
        new Film("portra400", "KODAK", "Portra 400", 400, "C-41", 0, 0xFFA8271F, "Soft warm skin, gentle highlights"),
        new Film("cinestill800t", "CINESTILL", "800T", 800, "C-41", 3, 0xFFA8271F, "Tungsten cine film, night goes blue"),
        new Film("ektar100", "KODAK", "Ektar 100", 100, "C-41", 0, 0xFFF6B226, "Punchy colour, ultra fine grain"),
        new Film("gold200", "KODAK", "Gold 200", 200, "C-41", 0, 0xFFA6261F, "Golden hour, all day long"),
        new Film("superia400", "FUJIFILM", "Superia 400", 400, "C-41", 0, 0xFFF7F4EC, "Green shadows, everyday snaps"),
        new Film("velvia50", "FUJIFILM", "Velvia 50", 50, "E-6", 1, 0xFF9368CF, "Vivid slide film, hard contrast"),
        new Film("hp5", "ILFORD", "HP5 Plus 400", 400, "B&W", 2, 0xFF1C5AAA, "Classic B&W, forgiving latitude"),
        new Film("trix400", "KODAK", "Tri-X 400", 400, "B&W", 2, 0xFFF6B226, "Gritty contrast, street classic"),
        new Film("cinestill400t", "CINESTILL", "400T", 400, "C-41", 3, 0xFFA8271F, "M-Film's own cine look, cool shadows"),
        new Film("portra160", "KODAK", "Portra 160", 160, "C-41", 0, 0xFFA8271F, "Fine grain, natural skin tones"),
        new Film("portra800", "KODAK", "Portra 800", 800, "C-41", 0, 0xFFA8271F, "Low light portraits, warm grain"),
        new Film("portra160nc", "KODAK", "Portra 160NC", 160, "C-41", 0, 0xFFA8271F, "Natural colour, soft contrast"),
        new Film("portra160vc", "KODAK", "Portra 160VC", 160, "C-41", 0, 0xFFA8271F, "Vivid colour for portraits"),
        new Film("portra400nc", "KODAK", "Portra 400NC", 400, "C-41", 0, 0xFFA8271F, "Neutral skin, quiet colour"),
        new Film("portra400vc", "KODAK", "Portra 400VC", 400, "C-41", 0, 0xFFA8271F, "More colour, same skin tones"),
        new Film("portra400uc", "KODAK", "Portra 400UC", 400, "C-41", 0, 0xFFA8271F, "Ultra colour, punchy everyday"),
        new Film("elite200", "KODAK", "Elite Color 200", 200, "C-41", 0, 0xFFA6261F, "Bright consumer colour"),
        new Film("elite400", "KODAK", "Elite Color 400", 400, "C-41", 0, 0xFFA6261F, "Everyday colour, more speed"),
        new Film("pro160c", "FUJIFILM", "Pro 160C", 160, "C-41", 0, 0xFF0D562F, "Crisp colour, cool and clean"),
        new Film("pro400h", "FUJIFILM", "Pro 400H", 400, "C-41", 0, 0xFF0D562F, "Airy pastels, fourth colour layer"),
        new Film("pro800z", "FUJIFILM", "Pro 800Z", 800, "C-41", 0, 0xFF0D562F, "Night portraits, soft palette"),
        new Film("reala100", "FUJIFILM", "Reala 100", 100, "C-41", 0, 0xFF127640, "Natural colour, fine grain"),
        new Film("superia100", "FUJIFILM", "Superia 100", 100, "C-41", 0, 0xFFF7F4EC, "Clean daylight colour"),
        new Film("superia200", "FUJIFILM", "Superia 200", 200, "C-41", 0, 0xFFF7F4EC, "Fuji greens, everyday snaps"),
        new Film("superia800", "FUJIFILM", "Superia 800", 800, "C-41", 0, 0xFFF7F4EC, "Indoor speed, Fuji colour"),
        new Film("superia1600", "FUJIFILM", "Superia 1600", 1600, "C-41", 0, 0xFFF7F4EC, "Night snaps, bold grain"),
        new Film("xtra800", "FUJIFILM", "X-TRA 800", 800, "C-41", 0, 0xFFF7F4EC, "Fast all-rounder, cool shadows"),
        new Film("vista200", "AGFA", "Vista 200", 200, "C-41", 0, 0xFFF7F4EC, "Warm reds, holiday colour"),
        new Film("ultra100", "AGFA", "Ultra 100", 100, "C-41", 0, 0xFFF7F4EC, "Saturated, punchy Agfa colour"),
        new Film("redscale100", "LOMOGRAPHY", "Redscale 100", 100, "C-41", 0, 0xFFEB721B, "Shot through the back: red-orange"),
        new Film("velvia100", "FUJIFILM", "Velvia 100", 100, "E-6", 1, 0xFF9368CF, "Rich colour, softer than the 50"),
        new Film("provia100f", "FUJIFILM", "Provia 100F", 100, "E-6", 1, 0xFF158649, "Neutral slide, balanced colour"),
        new Film("provia400f", "FUJIFILM", "Provia 400F", 400, "E-6", 1, 0xFF158649, "Fast slide, clean colour"),
        new Film("provia400x", "FUJIFILM", "Provia 400X", 400, "E-6", 1, 0xFF158649, "Fast slide, finer grain"),
        new Film("astia100f", "FUJIFILM", "Astia 100F", 100, "E-6", 1, 0xFFF7BD45, "Soft slide film for skin"),
        new Film("sensia100", "FUJIFILM", "Sensia 100", 100, "E-6", 1, 0xFFF6B632, "Bright consumer slide"),
        new Film("kodachrome25", "KODAK", "Kodachrome 25", 25, "K-14", 1, 0xFFA6261F, "Legendary fine grain, deep reds"),
        new Film("kodachrome64", "KODAK", "Kodachrome 64", 64, "K-14", 1, 0xFFA6261F, "Magazine colour of the 70s"),
        new Film("kodachrome200", "KODAK", "Kodachrome 200", 200, "K-14", 1, 0xFFA6261F, "Faster Kodachrome, warm grain"),
        new Film("e100gx", "KODAK", "Ektachrome E100GX", 100, "E-6", 1, 0xFFF6B226, "Warm, gentle Ektachrome"),
        new Film("e100vs", "KODAK", "Ektachrome E100VS", 100, "E-6", 1, 0xFFB42A21, "Very saturated Ektachrome"),
        new Film("elitechrome200", "KODAK", "Elite Chrome 200", 200, "E-6", 1, 0xFFF6B226, "Everyday Kodak slide"),
        new Film("elitechrome400", "KODAK", "Elite Chrome 400", 400, "E-6", 1, 0xFFF6B226, "Fast Kodak slide, more grain"),
        new Film("extracolor100", "KODAK", "ExtraColor 100", 100, "E-6", 1, 0xFFF6B226, "Extra saturated Kodak slide"),
        new Film("precisa100", "AGFA", "Precisa 100", 100, "E-6", 1, 0xFFE56F1A, "Cool, crisp Agfa slide"),
        new Film("elite100xpro", "KODAK", "Elite 100 X-Pro", 100, "X-PRO", 1, 0xFFA8271F, "Slide in C-41: wild contrast"),
        new Film("superia200xpro", "FUJIFILM", "Superia 200 X-Pro", 200, "X-PRO", 1, 0xFFF7F4EC, "Cross-processed, yellow highlights"),
        new Film("xproslide200", "LOMOGRAPHY", "X-Pro Slide 200", 200, "X-PRO", 1, 0xFF6B3BAF, "Cross-process blues and yellows"),
        new Film("tmax100", "KODAK", "T-MAX 100", 100, "B&W", 2, 0xFF161615, "Ultra fine grain, smooth tones"),
        new Film("tmax400", "KODAK", "T-MAX 400", 400, "B&W", 2, 0xFF161615, "Sharp, modern B&W"),
        new Film("tmax3200", "KODAK", "T-MAX P3200", 3200, "B&W", 2, 0xFF161615, "Push-ready, grainy nights"),
        new Film("bw400cn", "KODAK", "BW400CN", 400, "C-41", 2, 0xFFF6B226, "Chromogenic B&W, smooth grain"),
        new Film("hie", "KODAK", "HIE Infrared", 400, "B&W", 2, 0xFFA8271F, "Infrared impression, white leaves"),
        new Film("delta100", "ILFORD", "Delta 100", 100, "B&W", 2, 0xFF1C5AAA, "Fine, sharp modern B&W"),
        new Film("delta400", "ILFORD", "Delta 400", 400, "B&W", 2, 0xFF127640, "Smooth grain at 400"),
        new Film("delta3200", "ILFORD", "Delta 3200", 3200, "B&W", 2, 0xFF5E349A, "Pushes into the dark"),
        new Film("fp4", "ILFORD", "FP4 Plus", 125, "B&W", 2, 0xFFA8271F, "Classic medium speed B&W"),
        new Film("panf50", "ILFORD", "Pan F Plus", 50, "B&W", 2, 0xFF2E74CD, "Slow, super fine grain"),
        new Film("hps800", "ILFORD", "HPS 800", 800, "B&W", 2, 0xFFD86919, "Fast classic Ilford"),
        new Film("xp2", "ILFORD", "XP2 Super", 400, "C-41", 2, 0xFFF6B226, "C-41 B&W, smooth tones"),
        new Film("acros100", "FUJIFILM", "Acros 100", 100, "B&W", 2, 0xFFD0CDC7, "Fine grain, deep blacks"),
        new Film("neopan1600", "FUJIFILM", "Neopan 1600", 1600, "B&W", 2, 0xFF161615, "Fast and contrasty B&W"),
        new Film("apx25", "AGFA", "APX 25", 25, "B&W", 2, 0xFF9D241D, "Very fine, slow Agfa B&W"),
        new Film("apx100", "AGFA", "APX 100", 100, "B&W", 2, 0xFF133E74, "Classic Agfa B&W"),
        new Film("retro80s", "ROLLEI", "Retro 80S", 80, "B&W", 2, 0xFFEFECE4, "Extended red, dark skies"),
        new Film("retro100", "ROLLEI", "Retro 100 Tonal", 100, "B&W", 2, 0xFFEFECE4, "Soft tonal B&W"),
        new Film("ortho25", "ROLLEI", "Ortho 25", 25, "B&W", 2, 0xFFEFECE4, "Orthochromatic: reds go dark"),
        new Film("ir400", "ROLLEI", "Infrared 400", 400, "B&W", 2, 0xFFEFECE4, "Infrared impression, bright leaves"),
        // from spektrafilm, as M-Film Canon 0.2.6 and Darkrooms 0.3.3 have them
        new Film("portra800p1", "KODAK", "Portra 800 Push 1", 1600, "C-41", 0, 0xFFA8271F, "Portra 800 shot at 1600, pushed a stop"),
        new Film("portra800p2", "KODAK", "Portra 800 Push 2", 3200, "C-41", 0, 0xFFA8271F, "Portra 800 at 3200, pushed two stops"),
        new Film("ultramax400", "KODAK", "UltraMax 400", 400, "C-41", 0, 0xFFA6261F, "Warm everyday Kodak, bright colour"),
        new Film("c200", "FUJIFILM", "C200", 200, "C-41", 0, 0xFFF7F4EC, "Fuji's cheap and cheerful daylight film"),
        new Film("xtra400", "FUJIFILM", "X-TRA 400", 400, "C-41", 0, 0xFFF7F4EC, "Fuji all-rounder, cool greens"),
        new Film("e100", "KODAK", "Ektachrome E100", 100, "E-6", 1, 0xFFEB721B, "Clean modern slide, neutral colour"),
        new Film("vision50d", "KODAK", "Vision3 50D", 50, "ECN-2", 3, 0xFFF6B632, "Cine daylight, finest grain"),
        new Film("vision200t", "KODAK", "Vision3 200T", 200, "ECN-2", 3, 0xFF1E60B4, "Cine tungsten, night goes blue"),
        new Film("vision250d", "KODAK", "Vision3 250D", 250, "ECN-2", 3, 0xFFEB721B, "Cine daylight, soft movie colour"),
        new Film("vision500t", "KODAK", "Vision3 500T", 500, "ECN-2", 3, 0xFF6B3BAF, "Cine night film, tungsten blue"),
        new Film("verita200d", "KODAK", "Verita 200D", 200, "ECN-2", 3, 0xFFA8271F, "Kodak's new cine daylight stock"),
    };

    private FilmCatalog() {}

    public static Film byKey(String key) {
        if (key == null) return null;
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].key.equals(key)) return ALL[i];
        }
        return null;
    }

    public static int indexByKey(String key) {
        if (key == null) return 0;
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].key.equals(key)) return i;
        }
        return 0;
    }

    /** Returns films matching group (-1 = ALL, 0..3 = specific group). */
    public static List<Film> forGroup(int group) {
        List<Film> out = new ArrayList<Film>(ALL.length);
        for (int i = 0; i < ALL.length; i++) {
            if (group == GROUP_ALL || ALL[i].group == group) out.add(ALL[i]);
        }
        return out;
    }
}
