package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.SpecialItemSpecAPI;

/**
 * 0.3.36.0: Tech, which technology the empire runs on (Settings, Playstyle), beside Balance and Profile:
 * - Mixed: stations by score (or the line you pick), every AI core and colony item your other settings allow.
 * - High tech: the high-tech station line.
 * - Luddic: the low-tech station line, AI cores Off, and no colony item the Luddic Path counts (its pather tags). The game's
 *   Pather interest in a building is its AI core and its item (BaseIndustry.getPatherInterest); Mining, Refining and
 *   Tech-Mining add their own (1, 2, and 1 to 8), which Luddic doesn't change. Items already installed stay where they are.
 * CASettings.tech holds it: 0 Mixed (every save before it), 1 High tech, 2 Luddic. It writes stationLine and, for Luddic,
 * useAICores (0.3.40.0: only that field, so the AI cores row comes back as it was on leaving Luddic; techCoresOff remembers
 * cores that were already Off). Profile leaves AI cores alone while Tech is Luddic (CAProfile.apply and match).
 */
public final class CATech {
    private CATech() { }

    public static final String[] NAMES = {"Mixed", "High tech", "Luddic"};
    public static final int MIXED = 0, HIGH = 1, LUDDIC = 2;
    /** CASettings.stationLine by value. */
    static final String[] LINE = {"score", "high", "low"};
    /** One sentence each, for the settings descriptions. */
    public static final String[] DESC = {
            "Mixed picks stations by score and uses every AI core and colony item your other settings allow.",
            "High tech builds the high-tech station line.",
            "Luddic builds low-tech stations and uses no AI cores and no colony items the Luddic Path cares about."};

    public static int of(CASettings s) { return s == null ? MIXED : Math.max(MIXED, Math.min(LUDDIC, s.tech)); }

    static int now() {
        try { return of(CAData.settings()); } catch (Throwable t) { return MIXED; }   // offline checks: Mixed
    }

    public static boolean luddic() { return now() == LUDDIC; }

    public static String name(CASettings s) { return NAMES[of(s)]; }

    /** The settings row's value: the name and what it sets. */
    static String label(CASettings s) {
        int v = of(s);
        return v == HIGH ? "High tech (high-tech stations)" : v == LUDDIC ? "Luddic (low-tech stations, no AI cores or Pather items)" : "Mixed (stations by score)";
    }

    public static int index(String name) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return i;
        return -1;
    }

    /** Pure: AI cores on or off after a Tech change. was, v: Tech before and after; on: cores now; wereOff: they were Off before Luddic. */
    static boolean coresAfter(int was, int v, boolean on, boolean wereOff) {
        if (v == LUDDIC) return false;
        if (was == LUDDIC) return on || !wereOff;   // 0.3.45.0: cores you turned On under Luddic stay On
        return on;
    }

    public static void apply(CASettings s, int v) { apply(s, v, false); }

    /** keepLine: the Stations row was set in the same save (LunaLib), so the station line stays as that row set it. */
    public static void apply(CASettings s, int v, boolean keepLine) {
        if (s == null || v < 0 || v >= NAMES.length) return;
        int was = of(s);
        if (v == LUDDIC && was != LUDDIC) s.techCoresOff = !s.useAICores;
        s.useAICores = coresAfter(was, v, s.useAICores, s.techCoresOff);
        s.tech = v;
        if (!keepLine) s.stationLine = LINE[v];
        CAAuto.nextPass.clear();
    }

    /** After Reset to recommended: Tech is a pick that stays, so its station line and Luddic's AI cores Off are written again. */
    static void reapply(CASettings s) {
        if (s == null) return;
        int v = of(s);
        if (v == MIXED) return;
        s.stationLine = LINE[v];
        if (v == LUDDIC) { s.techCoresOff = false; s.useAICores = false; }   // the reset turned cores on: leaving Luddic keeps them on
    }

    /** The Settings page's click: Mixed, High tech, Luddic, then Mixed again. */
    public static void cycle(CASettings s) { apply(s, (of(s) + 1) % NAMES.length); }

    /** Luddic: an item the Luddic Path counts is never installed (CAItems.itemScore). */
    static boolean blocksItem(String id) {
        if (!luddic() || id == null) return false;
        try {
            SpecialItemSpecAPI spec = Global.getSettings().getSpecialItemSpec(id);
            return spec != null && CALowProfile.itemInterest(spec) > 0;
        } catch (Throwable t) { return false; }
    }
}
