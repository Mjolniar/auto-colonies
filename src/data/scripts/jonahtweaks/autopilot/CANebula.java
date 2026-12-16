package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.campaign.CampaignTerrainAPI;
import com.fs.starfarer.api.campaign.LocationAPI;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.impl.campaign.terrain.NebulaTerrainPlugin;
import com.fs.starfarer.api.util.Misc;
import org.lwjgl.util.vector.Vector2f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 0.3.82.3: Nebula Skimming (Niko's Scavengable Industries 1.0.1, read from its code). It stores gas while its colony is inside
 * a nebula and makes 1 volatiles plus 1 for every 75 stored. Intake is 1 a second, 25% more for each size past 3; the store
 * loses 0.3 a second times one more than its bonus. A probe colony is in no star system, so it measured no output, and the
 * building was counted as making nothing: ranked low as a build, and first to go over the industry limit while it made 5 to 11.
 * Valued here at the output it settles at, from the share of the colony's orbit that is inside a nebula.
 */
public class CANebula {
    static final String MOD = "niko_scavengableindustries", ID = "NSI_nebulaSiphoner";
    static final String CLS = "niko_scavengableindustries.industries.NebulaSiphoner";
    static final int SAMPLES = 72;   // points of the orbit looked at

    public static boolean has(String id) { return ID.equals(id) && CAMods.on(MOD); }

    static boolean is(Industry ind) { return ind != null && ID.equals(ind.getId()); }

    /** The engine's estimate (CAMods.apply); false with no nebula in the system (the game doesn't offer it there). */
    public static boolean apply(MarketAPI m, CAEngine.Pick p, Map<String, Integer> deficit) {
        float share = share(m);
        if (share < 0f) return false;
        int u = units(m.getSize(), share, num("BASE_SIPHON_RATE_PER_SECOND", 1f), num("SIPHON_SPEED_SIZE_MULT", 0.25f), num("VOLATILES_DECAY_PER_SECOND", 0.3f),
                num("BASE_MAX_VOLATILE_STORAGE", 1500f) / num("VOLATILE_STORAGE_PER_OUTPUT", 75f));
        int add = CAEngine.callerNets() ? CAMods.above(u, CAMods.otherSupply(m, ID, "volatiles")) : u;
        if (add > 0) CAEngine.supply(p, "volatiles", add, deficit);
        CAEngine.demand(p, "heavy_machinery", m.getSize() + 2, deficit);
        CAEngine.demand(p, "crew", m.getSize() - 1, deficit);
        p.lines.add("Nebula: this colony is inside one for " + Math.round(Math.min(1f, share) * 100f) + "% of its orbit. Output builds up to about " + u + " volatiles");
        return true;
    }

    static float num(String field, float fallback) { return CAConst.num(CLS, field, fallback); }

    /**
     * Pure: the volatiles it settles at. The store stops growing where the loss (decay a second, times one more than the bonus)
     * equals the intake, so the bonus is the intake over the decay, less one; never past a full store, and 1 is always made. The
     * mod takes the loss after the intake, so a store right at a step reads the one below (size 5: 4).
     */
    static int units(int size, float share, float intake, float perSize, float decay, float most) {
        float in = intake * share * Math.max(1f, 1f + perSize * (size - 3));
        float bonus = decay <= 0f ? (in > 0f ? most : 0f) : in / decay - 1f;
        return 1 + (int) Math.floor(Math.max(0f, Math.min(most, bonus) - 1e-3f));
    }

    /** The share of its orbit the colony spends inside a nebula (two that overlap count twice, as the mod counts them); -1 with none in the system. */
    static float share(MarketAPI m) {
        try {
            SectorEntityToken e = m.getPrimaryEntity();
            LocationAPI loc = m.getContainingLocation();
            if (e == null || loc == null) return -1f;
            List<NebulaTerrainPlugin> in = new ArrayList<NebulaTerrainPlugin>();
            for (CampaignTerrainAPI t : loc.getTerrainCopy()) if (t.getPlugin() instanceof NebulaTerrainPlugin) in.add((NebulaTerrainPlugin) t.getPlugin());
            if (in.isEmpty()) return -1f;
            int inside = 0;
            for (int i = 0; i < SAMPLES; i++) {
                Vector2f at = at(e, i);
                for (NebulaTerrainPlugin n : in) if (n.containsPoint(at, e.getRadius())) inside++;
            }
            return inside / (float) SAMPLES;
        } catch (Throwable t) {
            CAStep.warn("nebula", "couldn't read the nebula around " + m.getName(), t);
            return -1f;
        }
    }

    /** Where the colony is at sample i: its place on its own orbit, around its focus's place on that one's, and so on up (a moon of a planet of a star). */
    static Vector2f at(SectorEntityToken e, int i) {
        float x = 0f, y = 0f;
        SectorEntityToken cur = e;
        for (int level = 0; level < 5; level++) {
            SectorEntityToken focus = cur.getOrbitFocus();
            if (focus == null || focus == cur) break;
            double angle = turn(i, level) * Math.PI * 2d;
            float r = Misc.getDistance(cur.getLocation(), focus.getLocation());
            x += (float) (Math.cos(angle) * r); y += (float) (Math.sin(angle) * r);
            cur = focus;
        }
        return new Vector2f(cur.getLocation().x + x, cur.getLocation().y + y);
    }

    /** Pure: how far around (0 to 1) the orbit at this level is at sample i; levels turn at unrelated rates, so a moon's samples spread over both. */
    static double turn(int i, int level) {
        double step = level == 0 ? 1d / SAMPLES : level == 1 ? 0.6180339887d : level == 2 ? 0.4142135624d : 0.7320508076d;
        double t = i * step;
        return t - Math.floor(t);
    }
}
