package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.campaign.econ.MarketAPI;
import niko_SA.MarketUtils;

/**
 * Station Augments (niko_stationAugments), read only. 0.3.79.0: Autopilot plans, installs and removes no augments. What is
 * left reads a station for other features: Economy Conversion's industry slot (CAOverLimit) and AI Fighter Uplink for AI
 * core placement (CAItems). Check MOD is enabled before calling anything here.
 */
public class CAAugments {
    public static final String MOD = "niko_stationAugments";
    static final String CONVERSION = "SA_economyConversion";

    /** Whether this colony's station has the augment. */
    public static boolean has(MarketAPI m, String id) {
        try { return m != null && MarketUtils.hasStationAugment(m, id); } catch (Throwable t) { return false; }
    }

    /**
     * 0.3.17.3: 1 while this colony's station has Economy Conversion but its extra industry slot is off, else 0. Station
     * Augments re-applies every augment each economy tick, and Economy Conversion adds its slot (MAX_INDUSTRIES, source
     * SA_economyConversion) only while the station is functional, so a disrupted station drops it until repaired.
     */
    public static int pausedSlots(MarketAPI m) {
        try {
            if (m == null || !MarketUtils.hasStationAugment(m, CONVERSION)) return 0;
            com.fs.starfarer.api.combat.StatBonus b = m.getStats().getDynamic().getMod(com.fs.starfarer.api.impl.campaign.ids.Stats.MAX_INDUSTRIES);
            return b != null && b.getFlatBonuses().containsKey(CONVERSION) ? 0 : 1;
        } catch (Throwable t) { return 0; }
    }
}
