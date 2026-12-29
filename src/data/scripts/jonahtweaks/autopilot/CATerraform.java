package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.*;

/**
 * Terraforming planner for Terraforming Made Easy. Only loaded when that mod is enabled.
 * Uses TME's own project lists and build checks, and starts projects exactly like TME's dialog.
 * Plans one project ahead, plus a two-step look-ahead for replacing a deposit with a richer one.
 */
public class CATerraform {
    static final float STANDARD_FEE = CATuning.TERRAFORM_FEE;   // 0.3.0.0 (A3): the number lives in CATuning

    // 0.3.9.2 (I C2): the HAZARD and WORLD_FITS aliases are gone; CAConditions holds both maps

    static float projectCost(MarketAPI m, CATme.Proj pd) {
        float mult = m.hasCondition(pd.id) ? CATme.removalCostMult() : 1f;
        return Math.round(pd.cost * mult * CATme.buildCostMult());
    }

    static class Cand { MarketAPI m; Industry ind; CATme.Proj pd; float cost, score; String why; boolean planned; String world; }

    /**
     * 0.3.17.7: why the structure that forms the plan's world (the Unification Center) didn't take the world project, in
     * starsector.log once per colony and reason. No log since c214 showed a Waste World project starting or waiting.
     */
    static void worldNote(MarketAPI m, Industry ind, CAPlan.Plan plan, List<CATme.Proj> projects, Set<String> moving) {
        try {
            if (m.hasCondition(plan.world) || !ind.getId().equals(CAWorldPlanner.structureFor(plan.world))) return;
            for (CAPlan.Step st : plan.steps) if (!st.done(m) && !st.id.equals(plan.world) && st.kind != CAPlan.Kind.BUILD) return;   // an earlier step first
            String why = "TME doesn't list the project";
            for (CATme.Proj pd : projects) {
                if (!pd.id.equals(plan.world)) continue;
                if (moving.contains(pd.id)) { why = "another project changes it"; continue; }
                CATme.lastError = null;
                if (CATme.canRun(ind, pd)) { why = null; continue; }
                // 0.3.17.8: what TME's check finds missing, or the error it threw
                String miss = CATme.missing(m, pd);
                why = miss != null && !miss.isEmpty() ? "it needs " + miss
                        : CATme.lastError != null ? "TME's check failed (" + CATme.lastError + ")"
                        : "TME's check says no with every listed condition and industry in place";
            }
            if (why != null && CALog.once("worldnote:" + m.getId() + ":" + why))
                CALog.quiet(m.getName() + ": " + ind.getCurrentName() + " can't start the " + CAWorldPlanner.name(plan.world) + " project: " + why + ".");
        } catch (Throwable ignored) { }
    }

    /** Pure (0.3.17.7): a TME project's name without its leading "Add " ("Add Waste World" reads "Waste World"). */
    static String plainName(String n) { return n != null && n.startsWith("Add ") ? n.substring(4) : n; }

    static final String ACTION = "terraforming";

    /** Hazards a plain plan clears (CAPlan's clean-up), which no terraforming may bring back; a Forge keeps tectonic activity and gravity. */
    static final String[] CLEANUP = {"toxic_atmosphere", "dense_atmosphere", "irradiated", "pollution", "inimical_biosphere", "high_gravity",
            "extreme_tectonic_activity"};

    /**
     * What terraforming must leave alone at a colony, shared by the plan's projects and surplus terraforming. keep: its COND
     * steps, the world its plan works toward and every condition that world needs, and a world it has formed (TME never
     * re-checks a formed world's requirements, so only the world itself). avoid: what it wants gone: NOCOND steps, what the
     * target world hates, and on a plain plan the hazards it clears, so nothing adds back what the plan just paid to remove.
     */
    @SuppressWarnings("unchecked")
    static Set<String>[] keepAvoid(MarketAPI m, CAPlan.Plan plan, Set<String> conds) {
        Set<String> keep = new HashSet<String>(), avoid = new HashSet<String>();
        // an enabler surplus terraforming added on the way to a richer deposit stays until the deposit is in
        for (String e : CATerraSim.ENABLERS) if (conds.contains(e) && CAData.enabler(m, e)) keep.add(e);
        for (CAPlan.Step st : plan.steps) {
            if (st.kind == CAPlan.Kind.COND) keep.add(st.id);
            else if (st.kind == CAPlan.Kind.NOCOND) avoid.add(st.id);
        }
        for (String w : CAWorldPlanner.WORLDS) {
            if (conds.contains(w)) { keep.add(w); continue; }
            if (!w.equals(plan.world)) continue;
            keep.add(w);
            CAWorldPlanner.Row r = CAWorldPlanner.rows().get(w);
            if (r != null) { keep.addAll(CAWorldPlanner.idsOf(r.liked)); avoid.addAll(CAWorldPlanner.idsOf(r.hated)); }
        }
        if (plan.world == null) for (String h : CLEANUP) {
            if ("Forge".equals(plan.name) && (h.equals("extreme_tectonic_activity") || h.equals("high_gravity"))) continue;
            avoid.add(h);
        }
        Set<String>[] held = CAPlan.protectedConds(m); keep.addAll(held[0]); avoid.addAll(held[1]);   // 0.3.0.0 (B5): what a committed world plan paid for, so surplus terraforming doesn't undo it either
        avoid.removeAll(keep);
        // 0.3.84.0: what the colony's items and Aquaculture need, where the plan itself doesn't want it otherwise
        Set<String>[] needs = CAConditions.needs(m, plan);
        needs[0].removeAll(avoid); needs[1].removeAll(keep);
        keep.addAll(needs[0]); avoid.addAll(needs[1]);
        return new Set[]{keep, avoid};
    }

    static Set<String> conditions(MarketAPI m) {
        Set<String> c = new HashSet<String>();
        for (com.fs.starfarer.api.campaign.econ.MarketConditionAPI mc : m.getConditions()) c.add(mc.getId());
        return c;
    }

    static boolean gasGiant(MarketAPI m) {
        return m.getPrimaryEntity() instanceof com.fs.starfarer.api.campaign.PlanetAPI && ((com.fs.starfarer.api.campaign.PlanetAPI) m.getPrimaryEntity()).isGasGiant();
    }

    /** 0.3.20.2: what the colony tasks of one run gather for the last task; failed: a colony's look threw, so nothing starts (as before). */
    static final class Sweep { final List<Cand> cands = new ArrayList<Cand>(); boolean failed; }

    /**
     * Every idle TME structure in an Auto colony works its part of the colony plan: the earliest unfinished plan step
     * it can run comes first; otherwise its best-value project. Candidates are funded in priority order within the budget.
     * Daily. 0.3.20.2: each colony's look is its own task right after this step (CAPass.parts), in the same order, with its
     * income reads kept (CAMemo); the starts are the last task. A look that throws stops the starts, as when it stopped the
     * whole step. Outside a pass it all runs at once.
     */
    public static void run(List<MarketAPI> markets) {
        final CAData d = CAData.get();
        final CASettings s = d.settings;
        if (!CALimits.terraAsk()) CAApprovals.dropLive("tf:", null);   // 0.3.84.0: the Terraforming setting
        if (CALimits.terraOff()) return;
        final Sweep w = new Sweep();
        List<Runnable> parts = new ArrayList<Runnable>();
        for (final MarketAPI m : markets) if (!CAArkship.is(m)) parts.add(() -> {
            if (w.failed) return;
            try { CAMemo.scope(() -> look(m, d, s, w.cands)); }
            catch (Throwable t) { w.failed = true; CAStep.warn("terraforming planner", "terraforming planner failed at " + m.getName(), t); }
        });
        parts.add(() -> { if (!w.failed) start(w.cands, s); });
        CAPass.parts("terraforming planner (colony)", parts);
    }

    /** One colony's terraforming candidates, into cands. */
    static void look(MarketAPI m, CAData d, CASettings s, List<Cand> cands) {
        CAData.Colony c = d.colony(m.getId());
        CAData.Profile prof = CAThreat.effective(m, c.profile);
        CAPlan.Plan plan = CAPlan.build(m, c.profile);
        Set<String> conds = conditions(m);
        Set<String>[] ka = keepAvoid(m, plan, conds);
        boolean gas = gasGiant(m), pollutionBack = CAConditions.pollutionReturns(m);
        Set<String> moving = moving(m, conds, gas);   // 0.3.9.2 (I M1)
        // 0.3.54.0: a special world's own projects wait while research still locks one of the world's industries
        CAPlan.Step locked = CAPlan.lockedWorldStep(m, plan);
        if (locked != null && CALog.once("tfworldlock:" + m.getId() + ":" + plan.world + ":" + locked.id))
            CALog.advise(CAPlan.lockedLine(m.getName(), plan.name, locked.label));
        if (pollutionBack && m.hasCondition("pollution") && CALog.once("tfpollution:" + m.getId()))
            CALog.think(m.getName() + ": Terraforming: pollution removal waits for the nanoforge upgrade. The new building adds pollution back.");
        for (Industry raw : m.getIndustries()) {
            if (!(CATme.isTerraforming(raw))) continue;
            Industry ind = raw;
            if (ind.isBuilding() || ind.isUpgrading() || CATme.ongoing(ind) || c.locks.contains(ind.getId())) continue;
            if ("tme_stellar_manufactory".equals(ind.getId())) continue;   // needs mirror and shade choices
            List<CATme.Proj> projects;
            try { projects = CATme.projects(ind); } catch (Throwable t) { CADiagnostics.quarantine(ind.getId(), "reading terraforming projects", t); continue; }
            if (projects == null) continue;
            Cand pick = null;
            // 1) the earliest unfinished plan step this structure can run
            int order = 0;
            for (CAPlan.Step st : plan.steps) {
                order++;
                if (st.done(m) || st.kind == CAPlan.Kind.BUILD) continue;
                if (locked != null) continue;   // 0.3.54.0: nothing is paid toward a world that can't form yet
                if (!ind.getId().equals(CAWorldPlanner.structureFor(st.id)) && st.kind == CAPlan.Kind.COND) continue;
                for (CATme.Proj pd : projects) {
                    if (!pd.id.equals(st.id)) continue;
                    if (moving.contains(pd.id)) continue;   // 0.3.9.2 (I M1): a running project changes it first
                    boolean adding = !m.hasCondition(pd.id);
                    if ((st.kind == CAPlan.Kind.COND) != adding) continue;
                    if (!adding && pd.id.equals("pollution") && pollutionBack) continue;
                    if (CAUndo.tfHeld(m, pd.id, adding)) {   // 0.3.33.1: not saved up for while the loop guard holds it
                        CAUndo.held(m, "tf", adding, pd.id, "Terraforming (" + (adding ? "add " : "remove ") + pd.name + ")");
                        continue;
                    }
                    try { if (!CATme.canRun(ind, pd)) continue; } catch (Throwable t) { continue; }
                    pick = new Cand(); pick.m = m; pick.ind = ind; pick.pd = pd; pick.cost = projectCost(m, pd);
                    pick.score = 1000000f - order * 1000f; pick.planned = true;
                    pick.world = plan.world;
                    pick.why = (adding ? "add " : "remove ") + pd.name + " (" + plan.name + " plan, step " + order + ")";
                    break;
                }
                if (pick != null) break;
            }
            // 2) otherwise the structure's best-value project, valued on what the colony is after it: TME removes what the
            // added condition hates (sparse transplutonics deletes abundant ones) and settles farmland, organics and habitability
            if (pick == null) {
                for (CATme.Proj pd : projects) {
                    try {
                        if (moving.contains(pd.id)) continue;   // 0.3.9.2 (I M1): a running project changes it first
                        if (!CATme.canRun(ind, pd)) continue;
                        boolean adding = !m.hasCondition(pd.id);
                        if (!adding && pd.id.equals("pollution") && pollutionBack) continue;
                        if (CAUndo.tfHeld(m, pd.id, adding)) continue;   // 0.3.33.1: a held project doesn't keep the structure's other projects waiting
                        CATerraSim.Move mv = new CATerraSim.Move();
                        mv.structure = ind.getId(); mv.condition = pd.id; mv.add = adding;
                        CAWorldPlanner.Row row = CAWorldPlanner.rows().get(pd.id);
                        Set<String> after;
                        if (row != null) after = CATerraSim.apply(conds, mv, row, gas);
                        else { after = new HashSet<String>(conds); if (adding) after.add(pd.id); else after.remove(pd.id); }
                        if (!CATerraSim.valid(conds, after, ka[0], ka[1])) continue;   // never undoes what the plan needs, never adds what it clears
                        // 0.3.84.0: changeUsed: a deposit nobody works adds nothing
                        float value = CAConditions.changeUsed(m, after, prof, plan) + CAEconomy.hazardPaySaved(m, after) + CAPlan.bonusForCondition(m, plan, pd.id, adding);   // 0.3.0.0 (C4, research 03 F9): plus the hazard pay the colony's growth no longer needs, for the months to its max size (CAEconomy.hazardPaySaved)
                        float cost = projectCost(m, pd);
                        // 0.3.0.0 (B2): the price over the payback horizon (CAHorizon), the same at every colony; legacyPlanner: 0.2.45's
                        // quarter at the focus world and 30 credits a construction day. 0.3.0.9: the price, the fee and the worth
                        // lost while it runs, over the horizon (CAHorizon.npvMonthly, as CAEngine scores builds)
                        float score = CAPlan.legacy() ? value - cost / 36f * CASurplus.costWeight(m) - pd.buildTime * 30f
                                : CAHorizon.npvMonthly(value, cost, CABudget.fee(s, STANDARD_FEE), pd.buildTime, CAHorizon.months());
                        if (score > 0f && (pick == null || score > pick.score)) {
                            pick = new Cand(); pick.m = m; pick.ind = ind; pick.pd = pd; pick.cost = cost; pick.score = score;
                            pick.why = (adding ? "add " : "remove ") + pd.name;
                        }
                    } catch (Throwable t) { CADiagnostics.quarantine(ind.getId(), "scoring terraforming project " + pd.id, t); }
                }
            }
            if (pick != null) cands.add(pick);
            else if (plan.world != null) worldNote(m, ind, plan, projects, moving);   // 0.3.17.7
        }
    }

    /** The candidates of every colony, best first: the starts. */
    static void start(List<Cand> cands, CASettings s) {
        Collections.sort(cands, new Comparator<Cand>() { public int compare(Cand a, Cand b) { return Float.compare(b.score, a.score); } });
        boolean ask = CALimits.terraAsk();   // 0.3.84.0: Ask first
        for (Cand k : cands) {
            String key = CALimits.key(k.m.getId(), false, k.ind.getId(), !k.m.hasCondition(k.pd.id), k.pd.id);
            if (ask && CAApprovals.held(key, "terraform")) continue;
            float fee = CABudget.fee(s, STANDARD_FEE);
            float terraLeft = CABudget.limit(s) * s.terraformShare - s.terraSpent;
            boolean surplus = false;   // 0.3.9.2 (I M3)
            if (k.planned) {
                // a plan step, the world's final project too: past the per-project cap and the monthly budget, paid from
                // savings above the credit reserve, since it's how the colony reaches its plan. 0.3.9.3 (I M3): its price and fee
                // count against the month's budget (CABudget.pay below, as every budget spend is booked)
                if (CABudget.paused(s)) {   // 0.3.9.2 (I M2): Pause on loss holds this spending too
                    if (CALog.once("tfpaused:" + k.m.getId()))
                        CALog.think(k.m.getName() + ": Terraforming (" + k.why + ") waits while net income is below 0.");
                    continue;
                }
                if (CABuild.credits() - s.reserve < k.cost + fee) {
                    if (CALog.once("tfsave:" + k.m.getId() + ":" + k.pd.id))
                        CALog.think(k.m.getName() + ": Terraforming (" + k.why + ") waits for " + Misc.getDGSCredits(k.cost + fee)
                                + " above the credit reserve.");
                    // 0.3.17.7: saved up for, so the month's other spending doesn't keep it waiting for good
                    if (!ask) CAPlanner.saveForWorld(k.m, k.ind.getCurrentName() + " project (" + plainName(k.pd.name) + ")", k.cost + fee);
                    continue;
                }
            } else if (CASurplus.spends(k.m)) {
                // the focus world's best-value projects (every colony's while spending freely) are paid from surplus credits,
                // past the caps and the terraforming budget
                if (k.cost + fee > CASurplus.amount(s)) {
                    if (CALog.once("tfsurplus:" + k.m.getId() + ":" + k.pd.id))
                        CALog.think(k.m.getName() + ": Terraforming (" + k.why + ") waits for " + Misc.getDGSCredits(k.cost + fee) + " of surplus credits.");
                    continue;
                }
                surplus = true;
            } else if (k.cost > CAPresets.projectCap(s)) {   // 0.3.0.0 (WS-F1 fix): the cap in effect
                if (CALog.once("tfcap:" + k.m.getId() + ":" + k.pd.id))
                    CALog.advise(k.m.getName() + ": Terraforming (" + k.why + ") is over the per-project cap. Start it from " + k.ind.getCurrentName() + " to run it.");
                continue;
            }
            else if (k.cost + fee > Math.min(CABudget.available(s), terraLeft) || CABuild.credits() < k.cost + fee) {
                if (CALog.once("tf:" + k.m.getId() + ":" + k.pd.id))
                    CALog.think(k.m.getName() + ": Terraforming (" + k.why + ") waits for the terraforming budget.");
                continue;
            }
            // 0.3.0.0 (B3 fix): the plan's projects don't offer the planner actions yet (0.3.0.x), so they ask it first: credits it saves
            // up for its earmarked pick aren't spent here (CAPlanner.setAside; null while it isn't in charge or saves up for nothing)
            String held = CAPlanner.setAside(k.cost + fee, k.cost + fee, 0f, k.m, k.planned);   // 0.3.17.7: a plan step isn't held for its own colony's saving
            if (held != null) {
                if (CALog.once("tfheld:" + k.m.getId() + ":" + k.pd.id)) CALog.quiet(k.m.getName() + ": terraforming (" + k.why + ") waits: " + held);
                continue;
            }
            // 0.3.22.0: the loop guard: the same change made here within the year isn't paid for again (Pollution added again
            // and again for a Hive World plan while something took it away)
            boolean adds = !k.m.hasCondition(k.pd.id);
            if (CAUndo.tfHeld(k.m, k.pd.id, adds)) { CAUndo.held(k.m, "tf", adds, k.pd.id, "Terraforming (" + k.why + ")"); continue; }   // 0.3.25.1: the opposite change too
            if (ask) {
                final Cand kk = k;
                final boolean sur = surplus, add = adds;
                final float due = k.cost + fee;
                CAApprovals.dropLive("tf:" + k.m.getId() + ":p:" + k.ind.getId() + ":", key);   // the structure's earlier ask goes
                CAApprovals.offer(key, "terraform", k.m, "Terraforming: " + k.why, k.cost, fee, null, () -> {
                    if (!kk.m.isPlayerOwned() || CAAuto.market(kk.m.getId()) != kk.m) return "That colony is no longer yours";   // 0.3.85.0 (H056)
                    Industry now = kk.m.getIndustry(kk.ind.getId());
                    if (now != kk.ind || now.isBuilding() || now.isUpgrading() || CATme.ongoing(now)) return "The structure is busy or gone";
                    if (kk.m.hasCondition(kk.pd.id) == add || !CATme.canRun(kk.ind, kk.pd)) return "That project can't start there now";
                    if (CABuild.credits() < due) return "Not enough credits (" + Misc.getDGSCredits(due) + " needed)";
                    return go(kk, CAData.settings(), sur);
                });
                continue;
            }
            go(k, s, surplus);
        }
    }

    /** Starts a candidate's project and pays for it; null when it started, else why not. */
    static String go(Cand k, CASettings s, boolean surplus) {
            float fee = CABudget.fee(s, STANDARD_FEE);
            boolean adds = !k.m.hasCondition(k.pd.id);
            try {
                if (!CABreaker.allowed(ACTION)) return "Paused for this session. See Diagnostics";
                CATme.setProject(k.ind, k.pd);
                k.ind.startUpgrading();
                if (!CABreaker.check(ACTION, k.ind.isUpgrading() || CATme.ongoing(k.ind), k.m.getName())) return "It didn't take effect, so nothing was charged";
                if (surplus) {
                    // 0.3.9.2 (I M3): surplus credits, as CATerraformSurplus.paid: only the fee counts against the month, the
                    // price is booked on the money ladder's Economy rung, and the terraforming share is left alone
                    CABudget.take(k.cost);
                    CATerraformSurplus.paid(s, k.m, k.cost, fee, 0f, false);
                } else {
                    CABudget.pay(s, k.m.getId(), k.cost, fee, 0f);   // 0.3.0.9: booked to the colony
                    s.terraSpent += k.cost;
                }
                if (k.planned && k.world != null) CAPlan.commitWorld(k.m, k.world, k.pd.id, !k.m.hasCondition(k.pd.id));   // 0.3.0.0 (B5): the condition this project changes is kept for the commitment
                if (k.planned) CAPlanner.worldStarted(k.m);   // 0.3.17.7
                CALog.forget("tf:" + k.m.getId() + ":" + k.pd.id);
                CALog.forget("tfheld:" + k.m.getId() + ":" + k.pd.id);
                CAUndo.did(k.m, "tf", adds, k.pd.id);   // 0.3.22.0
                CALog.did(k.m.getName() + ": " + k.ind.getCurrentName() + " started: " + k.why + " for " + Misc.getDGSCredits(k.cost)
                        + (fee > 0 ? " + " + Misc.getDGSCredits(fee) + " fee" : "") + ".");
                return null;
            } catch (Throwable t) {
                CADiagnostics.quarantine(k.ind.getId(), "starting terraforming project " + k.pd.id, t);
                return "It failed. See starsector.log";
            }
    }

    /** A Terraforming Made Easy project running at the colony now adds or removes this condition. */
    static boolean producing(MarketAPI m, String condId) {
        for (Industry raw : m.getIndustries()) {
            if (!(CATme.isDevelopment(raw))) continue;
            Industry ind = raw;
            try {
                if (!CATme.ongoing(ind)) continue;
                CATme.Proj p = CATme.project(ind);   // 0.3.9.2 (I P1): read once
                if (p != null && condId.equals(p.id)) return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /**
     * 0.3.9.2 (I M1): conditions a project started now could see change before it finishes: what the projects running here
     * add, remove or hate, and every condition that differs once they finish (CATerraSim.apply, as CATerraformSurplus.plan
     * works out its start). TME decides a project's direction when it finishes, so a project on one of these waits.
     */
    static Set<String> moving(MarketAPI m, Set<String> conds, boolean gas) {
        Set<String> out = new HashSet<String>();
        Set<String> start = conds;
        Map<String, CAWorldPlanner.Row> all = CAWorldPlanner.rows();
        for (CATme.Proj pd : CATerraformSurplus.busy(m).values()) {
            if (pd == null) continue;
            out.add(pd.id);
            CAWorldPlanner.Row row = all.get(pd.id);
            if (row == null) continue;
            out.addAll(CAWorldPlanner.idsOf(row.hated));
            CATerraSim.Move mv = new CATerraSim.Move();
            mv.structure = row.structure; mv.condition = pd.id; mv.add = !start.contains(pd.id);
            start = CATerraSim.apply(start, mv, row, gas);
        }
        for (String c : start) if (!conds.contains(c)) out.add(c);
        for (String c : conds) if (!start.contains(c)) out.add(c);
        return out;
    }

    // 0.3.9.2 (I C1): planNeeds is gone (no caller)
}