package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 0.3.81.0: the Arkship of Arthr's Ships n Shit (arthrships 0.100-dev), a colony that flies. Read by ids only; no class of the
 * mod is referenced. Suggested by lchronosl.
 * - While it travels (no star system) nothing is built, shipped, placed or sent there. It is picked up again on arrival.
 * - Its own station has no tiers, so it gets no station plan, no conversion and no terraforming.
 * - Its size limit is the hull's (ass_ArkoshipArchitecture), lower than the game's, so growth isn't bought at it.
 * - It is never abandoned. Its mining and defense packages are left to you.
 * Every method is false or the game's own value for any other colony. Checked offline by JTArkshipCheck.
 */
public final class CAArkship {
    private CAArkship() { }

    public static final String MOD = "arthrships";
    static final String CONDITION = "ass_arkoship_condition", THREAT = "ass_arkoship_threat_condition", TAG = "ARKOSHIP_COLONY";
    static final String BASE = "ass_arkoship_base2", MINING = "ass_arko_mining";
    static final String[] UPGRADES = {"arkoship_upgrade_t2L", "arkoship_upgrade_t2M", "arkoship_upgrade_t2H"};
    static final String VARIANT_KEY = "$arko_variantOverride";
    /** The mod's own limit when no hull is noted. */
    static final int CAP = 5;

    public static boolean is(MarketAPI m) {
        if (m == null) return false;
        if (m.hasCondition(CONDITION)) return true;
        SectorEntityToken e = m.getPrimaryEntity();
        return e != null && e.hasTag(TAG);
    }

    /** On its way between systems: it has no star system until it arrives. */
    static boolean travelling(MarketAPI m) { return m != null && m.getStarSystem() == null && is(m); }

    /** The colonies without the Arkships on their way. The same list when there is none. */
    static List<MarketAPI> settled(List<MarketAPI> ms) {
        List<MarketAPI> out = null;
        for (int i = 0; i < ms.size(); i++) {
            boolean away = travelling(ms.get(i));
            if (away && out == null) out = new ArrayList<MarketAPI>(ms.subList(0, i));
            else if (!away && out != null) out.add(ms.get(i));
            if (away && CALog.once("arkship:" + ms.get(i).getId()))   // starsector.log, once a session
                CALog.quiet(ms.get(i).getName() + ": an Arkship on its way between systems. Nothing is built or shipped there until it arrives");
        }
        return out == null ? ms : out;
    }

    /** Pure: the mod's size limit for the crew a hull has room for. */
    static int cap(float room) { return room < 10000f ? 3 : room < 100000f ? 4 : room < 1000000f ? 5 : room < 10000000f ? 6 : CAP; }

    /** The colony's size limit: the game's, or the Arkship's own when that is lower. */
    static int maxSize(MarketAPI m) {
        int max = Misc.getMaxMarketSize(m);
        if (!is(m)) return max;
        int cap = CAP;
        try {
            String v = m.getMemoryWithoutUpdate().getString(VARIANT_KEY);
            if (v != null) {
                ShipHullSpecAPI hull = Global.getSettings().getVariant(v).getHullSpec();
                cap = cap(hull.getMaxCrew() - hull.getMinCrew());
            }
        } catch (Throwable t) { CAStep.warn("arkship", "Arkship size limit not read at " + m.getName(), t); }
        return Math.min(max, cap);
    }

    /** CAMods.LEFT: buildings Autopilot never puts up, with why. */
    static Map<String, String> left() {
        Map<String, String> l = new LinkedHashMap<String, String>();
        l.put(BASE, "the Arkship itself; it can't be built");
        l.put(MINING, "what it mines changes with the planet the Arkship orbits");
        for (String u : UPGRADES) l.put(u, "the defense package is your pick, and a second one isn't refused");
        return l;
    }
}
