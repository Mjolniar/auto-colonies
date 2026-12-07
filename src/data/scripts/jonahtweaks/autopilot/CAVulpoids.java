package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.econ.MarketConditionAPI;
import com.fs.starfarer.api.campaign.econ.MutableCommodityQuantity;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.impl.campaign.intel.bases.LuddicPathCells;

import java.util.ArrayList;
import java.util.List;

/**
 * 0.3.40.0: Vulpoids' workforces at Auto colonies, reached by condition ids and market memory only; no class of the mod is
 * linked. A colony with a Vulpoid population of 3 or more supports workforces (population - 2, at most 4, memory
 * $workforce_cap). The mod's own menu adds and removes them as market conditions, free and at once; this does the same.
 * What each does (the mod's workforce classes):
 * - Security Foxes: put the colony's Pather cells to sleep.
 * - Servants: stability +4 (Vulpoid population at least the colony's size).
 * - Customs Agents: income +25%. Celebrities: income +10% and growth +5 per colony size.
 * - Orbital Workers: accessibility +30% (Vulpoid population 6 or more).
 * - Farmers: +2 food from Farming or Aquaculture. Mine Laborers: +1 on every mined line, stability -2.
 * - Divine Fox Cult: stability +1 (unlocked, Luddic majority).
 * - Clerks (+1 industry, income x0.8) are never assigned or removed here: a slot that goes away with the workforce is
 *   your call. Workforces you assigned are never removed; only free capacity is filled, the best first, and one of
 *   Autopilot's own is swapped for a better one at most every PACE_DAYS.
 */
public final class CAVulpoids {
    private CAVulpoids() { }

    static final String MOD = "vulpoids", POP = "vulpoid_population", TAG = "vulpoid_workforce";
    static final String CAP = "$workforce_cap", AMOUNT = "$vulpoidPopulation";
    static final String SECURITY = "vulpoid_security", SERVANTS = "vulpoid_servants", TRADERS = "vulpoid_traders", CELEBS = "vulpoid_celebrities",
            MAINT = "vulpoid_maintenance", FARMERS = "vulpoid_farmers", MINERS = "vulpoid_miners", CULTS = "vulpoid_cults";
    /** The workforces Autopilot assigns. Clerks, and the ones the mod keeps from the player, are left out. */
    static final String[] ASSIGNED = {SECURITY, SERVANTS, TRADERS, CELEBS, MAINT, FARMERS, MINERS, CULTS};
    /**
     * CAMark: a workforce Autopilot assigned (MARK + colony + "|" + id); the colony's last swap (SWAP + colony); one of
     * Autopilot's that you removed, not assigned again for CATuning.ASK_HOLD_DAYS (HOLD + colony + "|" + id).
     */
    static final String MARK = "vwf:", SWAP = "vwfswap:", HOLD = "vwfhold:";

    static String key(String prefix, MarketAPI m, String id) { return prefix + m.getId() + "|" + id; }

    static boolean held(MarketAPI m, String id) {
        Long at = CAMark.at(key(HOLD, m, id));
        return at != null && CAMark.days(at, CAMark.now()) < CATuning.ASK_HOLD_DAYS;
    }
    static final float PACE_DAYS = 30f, SWAP_MARGIN = 1.25f;
    /** Judgment: what sleeping Pather cells are worth a month beyond their stability point (the sabotage they'd do). */
    static final float SECURITY_VALUE = 10000f;
    /** A workforce that takes the colony back over its stability floor goes first. */
    static final float FLOOR_BONUS = 50000f;

    /** Pure: workforces a Vulpoid population supports (VulpoidPopulation: population - 2, 0 to 4). */
    static int capFor(int population) { return Math.max(0, Math.min(4, population - 2)); }

    /** Pure: the stability points a bonus is worth: only what fits under 10. now: the colony's stability; has: the bonus is in it. */
    static float stabilityPoints(float bonus, float now, boolean has) {
        float without = has ? now - bonus : now;
        return Math.max(0f, Math.min(bonus, 10f - without));
    }

    /** Pure: an income percent's worth a month: the game adds percents together, so against the others already there. */
    static float percentWorth(float gross, float percent, float otherPercents) {
        return Math.max(0f, gross) * (percent / 100f) / Math.max(1f, 1f + otherPercents / 100f);
    }

    static float percents(MarketAPI m) {
        float p = 0f;
        try { for (MutableStat.StatMod sm : m.getIncomeMult().getPercentMods().values()) p += sm.getValue(); } catch (Throwable ignored) { }
        return Math.max(0f, p);
    }

    static Industry tagged(MarketAPI m, String... ids) {
        for (Industry ind : m.getIndustries()) {
            if (!ind.isFunctional()) continue;
            for (String id : ids) if (id.equals(ind.getId()) || ind.getSpec().hasTag(id)) return ind;
        }
        return null;
    }

    static boolean cellsAwake(MarketAPI m) {
        try {
            MarketConditionAPI c = m.getCondition("pather_cells");
            return c != null && c.getPlugin() instanceof LuddicPathCells && !((LuddicPathCells) c.getPlugin()).getIntel().isSleeper();
        } catch (Throwable t) { return false; }
    }

    /** What the workforce is worth a month at m (0 or less: not assigned). has: it's assigned now. */
    static float score(String id, MarketAPI m, CAData.Profile prof, boolean has) {
        float[] w = CAEngine.goalWeights(prof);
        int size = m.getSize(), pop = (int) m.getMemoryWithoutUpdate().getFloat(AMOUNT);
        float gross = Math.max(0f, CAMemo.gross(m)), stab = CAStability.now(m);
        if (id.equals(SECURITY)) return m.hasCondition("pather_cells") && (has || cellsAwake(m)) ? w[1] + SECURITY_VALUE : 0f;
        if (id.equals(SERVANTS)) {
            if (pop < size) return 0f;
            float v = stabilityPoints(4f, stab, has) * w[1];
            return (has ? stab - 4f : stab) < CAStability.floor(m) ? v + FLOOR_BONUS : v;
        }
        if (id.equals(TRADERS)) return percentWorth(gross, 25f, has ? percents(m) - 25f : percents(m));
        if (id.equals(CELEBS)) {
            float v = percentWorth(gross, 10f, has ? percents(m) - 10f : percents(m));
            if (size < com.fs.starfarer.api.util.Misc.getMaxMarketSize(m)) {
                CAPolicies.Growth g = CAPolicies.growth(m);
                float own = g == null ? 0f : g.base;
                v += w[6] * CAOddisz.growthFx(5f * size, has ? own - 5f * size : own);
            }
            return v;
        }
        if (id.equals(MAINT)) return pop >= 6 ? 0.3f * w[2] : 0f;
        if (id.equals(FARMERS)) {
            Industry farm = tagged(m, "farming", "aquaculture");
            if (farm == null) return 0f;
            return 2f * CAModContent.farmFactor(m) * price("food") * CAEngine.unitValue;
        }
        if (id.equals(MINERS)) {
            Industry mine = tagged(m, "mining");
            if (mine == null) return 0f;
            if (has ? stab < CAStability.floor(m) : stab - 2f < CAStability.floor(m)) return 0f;   // never under the floor for it; stood down once the colony is
            float v = 0f;
            for (MutableCommodityQuantity q : mine.getAllSupply()) if (q.getQuantity().getModifiedInt() > 0) v += price(q.getCommodityId()) * CAEngine.unitValue;
            return v - 2f * w[1];
        }
        if (id.equals(CULTS)) {
            boolean unlocked = false;
            try { unlocked = Global.getSector().getPlayerMemoryWithoutUpdate().getBoolean("$unlockedVulpoidCults"); } catch (Throwable ignored) { }
            return unlocked && m.hasCondition("luddic_majority") ? stabilityPoints(1f, stab, has) * w[1] : 0f;
        }
        return 0f;
    }

    static float price(String com) {
        try { return Global.getSettings().getCommoditySpec(com).getBasePrice(); } catch (Throwable t) { return 0f; }
    }

    /** Pure: whether a waiting workforce replaces one of Autopilot's: it has to be worth SWAP_MARGIN times as much. */
    static boolean swaps(float waiting, float assigned) { return waiting > 0f && waiting > Math.max(0f, assigned) * SWAP_MARGIN; }

    static String name(String id) { return CAConditions.name(id); }

    /** Daily, at Auto colonies: one change at most per colony. */
    static void run(List<MarketAPI> auto) {
        CASettings s = CAData.settings();
        if (s.noWorkforces || auto == null || CALog.whatIf()) return;
        for (MarketAPI m : auto) {
            final MarketAPI fm = m;
            try { CAMemo.scope(() -> step(fm)); } catch (Throwable t) { CAStep.warn("Vulpoid workforces", "workforces failed at " + m.getName(), t); }
        }
    }

    static void step(MarketAPI m) {
        if (!m.isPlayerOwned()) return;
        if (!m.hasCondition(POP)) {   // 0.3.45.0: the population is gone and the mod took its workforces with it (a saturation bombardment): no hold
            for (String id : ASSIGNED) if (CAMark.at(key(MARK, m, id)) != null) CAMark.clear(key(MARK, m, id));
            return;
        }
        int cap = m.getMemoryWithoutUpdate().getInt(CAP);
        CAData.Profile prof = CAData.get().colony(m.getId()).profile;
        int count = 0;
        for (MarketConditionAPI c : m.getConditions()) if (c.getSpec() != null && c.getSpec().hasTag(TAG)) count++;
        // marks of workforces that are gone (you removed them) are dropped
        for (String id : ASSIGNED) if (!m.hasCondition(id) && CAMark.at(key(MARK, m, id)) != null) {
            CAMark.clear(key(MARK, m, id));
            CAMark.set(key(HOLD, m, id), CAMark.now());   // you removed it: not assigned again for the hold
        }
        // the best one not assigned, and the least of Autopilot's own
        String best = null, least = null;
        float bestV = 0f, leastV = Float.MAX_VALUE;
        for (String id : ASSIGNED) {
            if (Global.getSettings().getMarketConditionSpec(id) == null) continue;
            boolean has = m.hasCondition(id);
            float v = score(id, m, prof, has);
            if (!has && v > bestV && !held(m, id)) { best = id; bestV = v; }
            if (has && CAMark.at(key(MARK, m, id)) != null && v < leastV) { least = id; leastV = v; }
        }
        // one of its own that's worth nothing now comes off (Security once the cells are gone, Servants past their population)
        if (least != null && leastV <= 0f) { remove(m, least); return; }
        if (best != null && count < cap) { add(m, best); return; }
        if (best != null && least != null && count >= cap && swaps(bestV, leastV)) {
            Long last = CAMark.at(SWAP + m.getId());
            if (last != null && CAMark.days(last, CAMark.now()) < PACE_DAYS) return;
            remove(m, least);
            add(m, best);
            CAMark.set(SWAP + m.getId(), CAMark.now());
        }
    }

    static void add(MarketAPI m, String id) {
        m.addCondition(id);
        m.reapplyConditions();
        CAMark.set(key(MARK, m, id), CAMark.now());
        CALog.did(m.getName() + ": Assigned " + name(id) + ".");
    }

    static void remove(MarketAPI m, String id) {
        m.removeCondition(id);
        m.reapplyConditions();
        CAMark.clear(key(MARK, m, id));
        CALog.did(m.getName() + ": Stood down " + name(id) + ".");
    }

    /** For the colony panel and checks: the ids Autopilot assigned at m. */
    static List<String> own(MarketAPI m) {
        List<String> out = new ArrayList<String>();
        for (String id : ASSIGNED) if (m.hasCondition(id) && CAMark.at(key(MARK, m, id)) != null) out.add(id);
        return out;
    }
}
