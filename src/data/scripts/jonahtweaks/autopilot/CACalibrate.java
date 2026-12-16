package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.econ.MutableCommodityQuantity;
import com.fs.starfarer.api.util.Misc;

import java.util.*;

/**
 * Self-calibration against your own colonies, so estimates follow a mod's rebalance instead of trusting copied
 * numbers. Once a week, every plain building you have (working, no AI core, item or improvement, so the reading is
 * clean) is compared with what the engine would predict for it:
 * - upkeep, for every building type;
 * - output, for buildings scored from estimates rather than the game's formulas.
 * The ratio is smoothed (70% old, 30% new) and kept between 0.5x and 2x, so one odd reading can't swing it, and it's
 * applied once a building type has two readings. Kept in the save.
 */
public class CACalibrate {
    static final float MIN = 0.5f, MAX = 2f, KEEP = 0.7f;
    static float last = Float.NaN;   // 0.3.0.0 (A1 fix): never fired; the game's day is negative, so -99 read as a later date

    static void sample(Map<String, Float> f, Map<String, Integer> n, String id, float ratio) {
        float r = Math.max(MIN, Math.min(MAX, ratio));
        Integer k = n.get(id);
        Float old = f.get(id);
        f.put(id, k == null || k == 0 || old == null ? r : KEEP * old + (1f - KEEP) * r);
        n.put(id, Math.min(100, (k == null ? 0 : k) + 1));
    }

    /**
     * Before 0.2.8.0 the engine's upkeep prediction was 500x too high (it multiplied the spec's upkeep, already in credits,
     * by 500 again), so every upkeep correction in older saves sits at the 0.5 floor. Clears them once; they're re-read
     * from your colonies within a couple of weeks.
     */
    public static void migrate() {
        CAData d = CAData.get();
        if (d.calVersion < 2) {   // 0.3.11.2: 2, so the factors measured against the old fixed-size upkeep go
            d.calUp().clear();
            d.calUpN().clear();
            d.calVersion = 2;
        }
        if (d.calVersion < 3) {   // 0.3.11.4: 3, the Patrol HQ's upkeep is now predicted at size 3, so its old factor goes
            d.calUp().remove("patrolhq");
            d.calUpN().remove("patrolhq");
            d.calVersion = 3;
        }
        if (d.calVersion < 4) {   // 0.3.50.0: 4, factors read at a colony under an Industrial Evolution government held its multiplier
            d.calUp().clear();
            d.calUpN().clear();
            d.calVersion = 4;
        }
        if (d.calVersion < 5) {   // 0.3.79.2: 5, output read without the colony's supply bonus, so the old output factors go
            d.calOut().clear();
            d.calOutN().clear();
            d.calVersion = 5;
        }
    }

    /** Pure, 0.3.79.2: a supply line's units without the colony's supply bonus, which the game adds to every line the building makes. */
    static int netUnits(int modified, int bonus) { return modified <= 0 ? 0 : Math.max(0, modified - Math.max(0, bonus)); }

    /** Weekly: reads every clean building at every colony. */
    public static void run(float now) {
        // plan 2026-11-30 (change 8): the second run of a session comes 2 days after the first, so it leaves the other weekly steps' day
        if (!CATime.due(last, now, CATime.every("calibration", 7f, 1))) return;   // 0.3.0.0 (A1 fix): on the game's own (negative) clock, and an earlier save runs it at once
        last = now;
        CATime.fired("calibration");
        CAData d = CAData.get();
        final Map<String, Integer> deficit = CAEngine.empireDeficits();
        List<Runnable> parts = new ArrayList<Runnable>();   // 0.3.79.5: one colony a task in the daily pass
        for (final MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (CAHypershunt.is(m) || CAEngine.isOutpost(m)) continue;
            parts.add(() -> CAMemo.scope(() -> readColony(d, m, deficit)));
        }
        CAPass.parts("calibration (colony)", parts);
    }

    /** One colony's readings: each building's upkeep and output against the engine's numbers. */
    static void readColony(CAData d, MarketAPI m, Map<String, Integer> deficit) {
        for (Industry ind : m.getIndustries()) {
            try {
                if (ind.isHidden() || !ind.isFunctional() || ind.isBuilding() || ind.isUpgrading()
                        || ind.getAICoreId() != null || ind.isImproved() || ind.getSpecialItem() != null) continue;
                String id = ind.getId();
                // 0.3.50.0: with the government's multiplier, which CAEngine.upkeep applies itself: a factor read at a colony
                // under one would count it twice
                float pred = CAEngine.baseUpkeep(m, ind.getSpec()) * CAModContent.governmentUpkeepMult(m, ind.getSpec().getTags());
                float act = ind.getUpkeep().getModifiedValue();
                if (pred > 100f && act > 0f) sample(d.calUp(), d.calUpN(), id, act / pred);
                if (!CAEngine.estimated(id)) continue;
                if (CARatHub.has(id)) continue;   // 0.3.10.0: its live output follows expeditions coming and going; the model is the steady state
                if (CANebula.has(id)) continue;   // 0.3.82.3: its live output builds up for weeks; the estimate is where it settles
                if ("roider_union_hq".equals(id)) continue;   // 0.3.79.2: its estimate is the step up from Roider Dives, not the whole building
                CAEngine.Pick p = new CAEngine.Pick();
                p.id = id; p.name = id; p.recording = true;
                if (!CAEngine.estimate(m, id, p, deficit)) continue;
                int predU = 0, actU = 0;
                for (Integer u : p.supplied.values()) predU += Math.max(0, u);
                // 0.3.79.2: like with like: the estimate has no supply bonus (administrator, research, Domain forge), and a line
                // it leaves out (a Secondary Drydocks line that adds nothing next to a forge) isn't counted
                int bonus = 0;
                try { bonus = ind.getSupplyBonus().getModifiedInt(); } catch (Throwable ignored) { }
                for (MutableCommodityQuantity q : ind.getAllSupply())
                    if (p.supplied.containsKey(q.getCommodityId())) actU += netUnits(q.getQuantity().getModifiedInt(), bonus);
                if (predU > 0 && actU > 0) sample(d.calOut(), d.calOutN(), id, actU / (float) predU);
            } catch (Throwable t) {
                CAStep.warn("calibration", "calibration reading failed for " + ind.getId() + " at " + m.getName(), t);   // 0.3.0.0 (07 M8): one trace, then a short line weekly
            }
        }
    }

    static float factor(Map<String, Float> f, Map<String, Integer> n, String id) {
        Integer k = n.get(id);
        Float v = f.get(id);
        return k == null || k < 2 || v == null ? 1f : v;
    }

    public static float upkeepFactor(String id) { CAData d = CAData.get(); return factor(d.calUp(), d.calUpN(), id); }

    public static float outputFactor(String id) { CAData d = CAData.get(); return factor(d.calOut(), d.calOutN(), id); }

    /** Enough readings that the estimate is checked against real output. */
    public static boolean calibrated(String id) { Integer k = CAData.get().calOutN().get(id); return k != null && k >= 3; }

    /** Building types whose output or upkeep differs from the engine's numbers by more than 15%, for Diagnostics. */
    public static List<String> notable() {
        CAData d = CAData.get();
        List<String> out = new ArrayList<String>();
        for (Map.Entry<String, Float> e : d.calOut().entrySet()) {
            float f = factor(d.calOut(), d.calOutN(), e.getKey());
            if (Math.abs(f - 1f) > 0.15f) out.add(e.getKey() + " output x" + String.format(Locale.ROOT, "%.2f", f));
        }
        for (Map.Entry<String, Float> e : d.calUp().entrySet()) {
            float f = factor(d.calUp(), d.calUpN(), e.getKey());
            if (Math.abs(f - 1f) > 0.15f) out.add(e.getKey() + " upkeep x" + String.format(Locale.ROOT, "%.2f", f));
        }
        return out;
    }
}
