package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.loading.IndustrySpecAPI;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 0.3.80.0: the sequence (plans\2026-12-15-ac-sequence-mode.md): your ordered list of buildings for the whole empire, and a
 * build queue per colony. Suggested by Darth Gravitas.
 * - A step is one building with the colonies it is for (from a size, one goal or all), whether it is built, the AI core it
 *   gets and whether it is improved. The setting Sequence is Off, First (then Autopilot's own picks) or Only.
 * - The queue goes ahead of the steps and runs on every colony that isn't Off: a queued building is your order.
 * - Both go through the planner (CAPlanner.lookColony adds offer()'s actions) with its money, upkeep, stability, slot and
 *   queue checks. The payback test, the per-project cap and the support level don't apply: the game's own check decides.
 * With no steps and no queues nothing here changes a plan.
 */
public class CASequence {
    static final int OFF = 0, FIRST = 1, ONLY = 2;
    static final int NO_CORE = 0, BEST = 1, ALPHA = 2, BETA = 3, GAMMA = 4;
    static final String[] CORE_NAMES = {"None", "Best on hand", "Alpha", "Beta", "Gamma"};
    /** The planner source of a step's or a queue entry's action. */
    static final String SOURCE = "sequence";
    /** Most actions one colony offers at a look, and most cores placed for steps in a day. */
    static final int OFFERS = 3, CORES_A_DAY = 5;
    /** The order number the steps start at: every queue entry goes ahead of them. */
    static final int STEP_ORDER = 1000;

    /** One step (saved: CAXStream alias JCM-SequenceStep). */
    public static class Step {
        public String id;
        /** From this colony size (0: any), and the goal it is for (a CAData.Profile name, null: every goal). */
        public int size;
        public String goal;
        public boolean build = true;
        public int core;
        public boolean improve;
        /** When you added it (game clock): a take-down of yours before that no longer holds it. */
        public long added;
    }

    // ---------------- pure rules (JTSequenceCheck) ----------------

    static boolean fits(Step s, int size, String goal) {
        return s != null && s.id != null && size >= s.size && (s.goal == null || s.goal.equals(goal));
    }

    /** Core tier k (0 Alpha, 1 Beta, 2 Gamma) is what this choice asks for. */
    static boolean takes(int want, int k) { return want == BEST || want == k + 2; }

    /** The tier to put in next from what's stored, or -1: nothing better than the one in there (cur, -1 for none). */
    static int nextCore(int want, int cur, int[] have) {
        if (want == NO_CORE) return -1;
        for (int k = 0; k < have.length; k++) {
            if (!takes(want, k)) continue;
            if (cur >= 0 && k >= cur) return -1;   // the same or a better core is in
            if (have[k] > 0) return k;
        }
        return -1;
    }

    /** Your take-down (until, a year long) holds a step added at `added`: not when the step is newer. */
    static boolean held(long until, long added, long now) {
        return until > now && until - (long) (CATombstone.DAYS * CATombstone.DAY_MS) >= added;
    }

    /** The choice after the first step is added: Off becomes First. */
    static int afterAdd(int mode, int stepsBefore) { return mode == OFF && stepsBefore == 0 ? FIRST : mode; }

    // ---------------- state ----------------

    static List<Step> steps() { return CAData.get().sequence(); }

    /** The steps run at this colony: the setting is on, it's on Approve or Auto, and you didn't leave it out. */
    static boolean runs(CASettings s, CAData.Colony c) {
        return s != null && c != null && s.sequence != OFF && !c.seqSkip && (c.mode == CAData.Mode.AUTO || c.mode == CAData.Mode.APPROVE);
    }

    static boolean queues(CAData.Colony c) { return c != null && c.queue != null && !c.queue.isEmpty() && c.mode != CAData.Mode.OFF; }

    /** Anything to do at this colony at all. */
    static boolean any(CAData d, CAData.Colony c) {
        return queues(c) || (d.sequence != null && !d.sequence.isEmpty() && runs(d.settings, c));
    }

    /** Only the sequence, the queue and a siege's defenses are built here. */
    static boolean only(CAData d, CAData.Colony c) { return d.settings != null && d.settings.sequence == ONLY && runs(d.settings, c); }

    static String goal(CAData.Colony c) { return c == null || c.profile == null ? null : c.profile.name(); }

    /** The building, or what it was upgraded into, stands here (under construction counts). */
    static boolean has(MarketAPI m, String id) {
        if (m.hasIndustry(id)) return true;
        for (Industry i : m.getIndustries()) if (covers(id, i.getId())) return true;
        return false;
    }

    /** 0.3.82.2: a step (or queue entry) for `target` is about the building `id`: the same one, what it's upgraded into, or a water world's farming. */
    static boolean covers(String target, String id) {
        if (target == null || id == null) return false;
        return id.equals(target) || CAPlan.leadsTo(target, id) || "farming".equals(target) && (id.equals("aquaculture") || CAPlan.leadsTo("aquaculture", id));
    }

    /** A building of a step or the queue, or one on the way to it: prune, replacements and conversions leave it. */
    static boolean keeps(MarketAPI m, CAData.Colony c, Industry ind) {
        try {
            CAData d = CAData.get();
            if (ind == null || c == null) return false;
            String id = ind.getId();
            if (c.seqBuilt != null) for (String b : c.seqBuilt) if (covers(b, id)) return true;   // 0.3.82.0
            if (!any(d, c)) return false;
            if (queues(c)) for (String q : c.queue) if (covers(q, id) || CAPlan.leadsTo(id, q)) return true;
            if (!runs(d.settings, c)) return false;
            String goal = goal(c);
            for (Step s : d.sequence()) if (fits(s, m.getSize(), goal) && (covers(s.id, id) || CAPlan.leadsTo(id, s.id))) return true;
        } catch (Throwable t) { CAStep.warn("sequence", "sequence protection check failed", t); }
        return false;
    }

    // ---------------- why a step or entry isn't built (the Sequence page's Colonies view) ----------------

    /** Colony id -> building id -> the reason of its last look. Not saved; CAReset clears it. */
    static final Map<String, Map<String, String>> WHY = new HashMap<String, Map<String, String>>();
    static final String UNDER_WAY = "under way", WAITS = "next", WAITING = "waiting", AFTER = "after", SIEGE = "under siege",
            GONE = "not installed", NO_MENU = "not in the build menu";
    /** Colony id -> why a core a step wants isn't in yet, from the last placement. Not saved. */
    static final Map<String, String> CORE_WHY = new HashMap<String, String>();

    /** Pure: the reason is a wait (money, its turn, a base first), not something that keeps it from being built here. */
    static boolean waits(String why) { return why == null || why.startsWith(WAITS) || why.startsWith(WAITING) || why.startsWith(AFTER); }

    static String why(String marketId, String id) {
        Map<String, String> w = WHY.get(marketId);
        return w == null ? null : w.get(id);
    }

    static void reset() {
        WHY.clear(); CORE_WHY.clear(); wanted = null; version = 0; counts = null; countsAt = -1; countsDay = -1; menuOf = null; menuIds = null;
    }

    /** Raised by every change to the steps, the queues or the setting: the page's counts are read again. */
    static int version = 0;

    /** You changed the steps or a queue: every colony looks again tomorrow. */
    static void changed() {
        version++;
        counts = null;
        try { CAPlanner.wakes.add(CAPlanner.ALL); } catch (Throwable ignored) { }
    }

    // ---------------- the planner's actions ----------------

    /**
     * The colony's next steps as planner actions, at most OFFERS: the queue in your order, then the steps. Entries that stand
     * leave the queue. One task a colony a day (CAPlanner.lookColony).
     */
    static List<CAAction> offer(MarketAPI m, CAData.Colony c, CASettings s, boolean siege) {
        List<CAAction> out = new ArrayList<CAAction>();
        CAData d = CAData.get();
        if (!any(d, c)) { WHY.remove(m.getId()); return out; }
        Map<String, String> why = new java.util.LinkedHashMap<String, String>();
        Set<String> seen = new HashSet<String>();
        if (queues(c)) {
            for (java.util.Iterator<String> it = c.queue.iterator(); it.hasNext(); ) {
                String id = it.next();
                if (id != null && !standing(m, id)) continue;
                it.remove();
                if (id != null) { if (c.seqBuilt == null) c.seqBuilt = new ArrayList<String>(); if (!c.seqBuilt.contains(id)) c.seqBuilt.add(id); }
                version++; counts = null;
            }
            int n = 0;
            for (String id : c.queue) add(out, m, c, s, id, 0L, ++n, true, siege, seen, why);
            for (java.util.Iterator<String> it = c.queue.iterator(); it.hasNext(); ) {   // 0.3.82.0: never possible: its mod is gone, or no menu has it
                String id = it.next(), r = why.get(id);
                if (!GONE.equals(r) && !NO_MENU.equals(r)) continue;
                it.remove();
                version++; counts = null;
                CALog.quiet(m.getName() + ": " + id + " left the build queue: " + r);
            }
        }
        if (runs(s, c)) {
            String goal = goal(c);
            int n = STEP_ORDER;
            for (Step st : d.sequence()) {
                n++;
                if (!st.build || !fits(st, m.getSize(), goal) || standing(m, st.id)) continue;
                add(out, m, c, s, st.id, st.added, n, false, siege, seen, why);
            }
        }
        logNew(m, WHY.get(m.getId()), why);
        WHY.put(m.getId(), why);
        return out;
    }

    static final int LOGGED = 20;   // 0.3.82.2: reasons in one log line; the page has them all

    /** starsector.log: one line a colony with the reasons that are new since its last look. Waits (money, its turn) are left out. */
    private static void logNew(MarketAPI m, Map<String, String> old, Map<String, String> now) {
        StringBuilder x = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, String> e : now.entrySet()) {
            String r = e.getValue();
            if (waits(r) || UNDER_WAY.equals(r) || SIEGE.equals(r) || old != null && r.equals(old.get(e.getKey()))) continue;
            if (++n > LOGGED) continue;
            x.append(x.length() > 0 ? ", " : "").append(e.getKey()).append(" (").append(r).append(")");
        }
        if (x.length() > 0) CADiagnostics.LOG.info(CADiagnostics.TAG + m.getName() + ": sequence steps that can't be built now: " + x + (n > LOGGED ? " and " + (n - LOGGED) + " more" : ""));
    }

    /** 0.3.82.0: buildings you queued that are gone since are no longer kept. */
    static void tidy(MarketAPI m, CAData.Colony c) {
        if (c.seqBuilt == null) return;
        for (java.util.Iterator<String> it = c.seqBuilt.iterator(); it.hasNext(); ) { String id = it.next(); if (id == null || !has(m, id)) it.remove(); }
        if (c.seqBuilt.isEmpty()) c.seqBuilt = null;
    }

    /** 0.3.82.0: a queued building is under way, next or waiting for money (CARelocate.blocked); one that can't be built here isn't. */
    static boolean queueMoves(String marketId, CAData.Colony c) {
        if (!queues(c)) return false;
        for (String id : c.queue) { String r = why(marketId, id); if (waits(r) || UNDER_WAY.equals(r) || SIEGE.equals(r)) return true; }
        return false;
    }

    /** It stands and isn't being built. */
    static boolean standing(MarketAPI m, String id) {
        Industry i = m.getIndustry(id);
        if (i != null) return !i.isBuilding() || i.isUpgrading();
        return has(m, id);
    }

    private static void add(List<CAAction> out, MarketAPI m, CAData.Colony c, CASettings s, String id, long added, int order, boolean queue,
                            boolean siege, Set<String> seen, Map<String, String> why) {
        if (id == null || why.containsKey(id)) return;
        if (siege) { why.put(id, SIEGE); return; }
        if (out.size() >= OFFERS) { why.put(id, AFTER + " the ones before it"); return; }
        Object r;
        try { r = resolve(m, c, id, added, queue); }
        catch (Throwable t) { CAStep.warn("sequence", "sequence check failed for " + id + " at " + m.getName(), t); why.put(id, "its check failed"); return; }
        if (!(r instanceof CAEngine.Pick)) {
            why.put(id, String.valueOf(r));
            return;
        }
        CAEngine.Pick p = (CAEngine.Pick) r;
        if (!seen.add(p.id)) { why.put(id, AFTER + " the ones before it"); return; }   // two steps on one chain: one upgrade at a time
        out.add(action(m, c, s, p, id, added, order, queue));
        why.put(id, p.id.equals(id) ? WAITS : "next: " + p.name + " first");
    }

    static CAAction action(MarketAPI m, CAData.Colony c, CASettings s, CAEngine.Pick p, String target, long added, int order, boolean queue) {
        CAAction a = CAPlanner.fromPick(m, c, p, s, false, null);
        a.source = SOURCE;
        a.order = order;
        a.byRule = true;
        a.approval = null; a.approveOnly = false;
        a.tombstone = 0f; a.rejected = 0f;
        a.why = queue ? "Queued by you" : "Sequence step " + (order - STEP_ORDER);
        a.fromSurplus = true;
        a.wholePurse = queue;   // your order for this colony: credits over the reserve, not the month's budget
        if (queue) a.upkeepCap = Float.MAX_VALUE;
        a.payload = new Ref(new CAPlanner.PickRef(c, p, null), target, added, queue);
        a.starter = START;
        a.rescore = RESCORE;
        return a;
    }

    static final class Ref {
        final CAPlanner.PickRef pick; final String target; final long added; final boolean queue;
        Ref(CAPlanner.PickRef pick, String target, long added, boolean queue) { this.pick = pick; this.target = target; this.added = added; this.queue = queue; }
    }

    static final CAAction.Starter START = new CAAction.Starter() {
        public String start(CAAction a) {
            Ref ref = (Ref) a.payload;
            CASettings s = CAData.settings();
            boolean noCredits = CABuild.credits() - s.reserve < CABudget.buildTotal(s, ref.pick.p.cost);
            String err = CAAuto.execute(a.market, ref.pick.c, ref.pick.p, "Auto");
            if (err != null) {
                a.failWaits = noCredits || CAPlanner.failsForNow(err);
                note(a, err);
                return err;
            }
            note(a, UNDER_WAY);
            version++; counts = null;
            return null;
        }
    };

    static void note(CAAction a, String why) {
        Map<String, String> w = WHY.get(a.marketId);
        if (w != null && a.payload instanceof Ref) w.put(((Ref) a.payload).target, why);
    }

    /** After the pass (CAPlanner.afterPass): what a step or queue entry that didn't start waits for. */
    static void waited(CAAction a) {
        String k = a.reasonKind;
        if (a.started || k == null || CAAction.FAILED.equals(k)) return;   // a start that failed noted its own reason
        note(a, reasonText(k, a.reason, a.total()));
    }

    static String reasonText(String kind, String reason, float total) {
        if (CAAction.MONEY.equals(kind)) return WAITING + " for money, " + CAPlanner.credits(total) + " needed";
        if (CAAction.UPKEEP.equals(kind)) return WAITING + " for next month's upkeep room";
        if (CAAction.HELD.equals(kind)) return WAITING + " while credits are saved up";
        if (CAAction.QUEUE.equals(kind)) return AFTER + " the build under way";
        if (CAAction.GATE.equals(kind)) return AFTER + " the ones before it";
        return lower(reason, "not now");
    }

    /** A step's action may still start: its colony is yours and still runs steps (or, for a queue entry, isn't Off). */
    static boolean stillOn(CAAction a, CAData d) {
        if (!(a.payload instanceof Ref)) return false;
        CAData.Colony c = d.colony(a.marketId);
        Ref ref = (Ref) a.payload;
        return ref.queue ? queues(c) && c.queue.contains(ref.target) : runs(d.settings, c);
    }

    /**
     * The other modules' builds a step stands in for leave the pass: the same building, or an upgrade of the same one, at a
     * colony with a step's action. With the sequence on Only every other new building and upgrade there leaves it too; under
     * siege the defenses stay (CAAction.emergency).
     */
    static void filter(List<CAAction> all, CAData d) {
        Set<String> mine = new HashSet<String>();
        for (CAAction a : all) if (a != null && SOURCE.equals(a.source)) {
            mine.add(a.marketId + "|" + a.id);
            if (a.building != null) mine.add(a.marketId + "|^" + a.building);
        }
        boolean only = d.settings.sequence == ONLY;
        if (mine.isEmpty() && !only) return;
        for (java.util.Iterator<CAAction> it = all.iterator(); it.hasNext(); ) {
            CAAction a = it.next();
            if (a == null || a.marketId == null || SOURCE.equals(a.source) || a.kind != CAAction.Kind.BUILD && a.kind != CAAction.Kind.UPGRADE) continue;
            if (mine.contains(a.marketId + "|" + a.id) || a.building != null && mine.contains(a.marketId + "|^" + a.building)
                    || only && !a.emergency && any(d, d.colony(a.marketId)) && only(d, d.colony(a.marketId))) it.remove();   // 0.3.82.0: with no steps and no queue, Only is First
        }
    }

    /** Something started since the look: the same building is looked up again and its numbers are taken over. */
    static final CAAction.Rescore RESCORE = new CAAction.Rescore() {
        public boolean rescore(CAAction a) {
            if (a.market == null || !(a.payload instanceof Ref)) return false;
            Ref ref = (Ref) a.payload;
            Object r = resolve(a.market, ref.pick.c, ref.target, ref.added, ref.queue);
            if (!(r instanceof CAEngine.Pick) || !((CAEngine.Pick) r).id.equals(a.id)) return false;
            CAAction f = action(a.market, ref.pick.c, CAData.settings(), (CAEngine.Pick) r, ref.target, ref.added, a.order, ref.queue);
            a.payload = f.payload; a.cost = f.cost; a.fee = f.fee; a.rapid = f.rapid; a.days = f.days; a.upkeep = f.upkeep; a.gross = f.gross;
            a.stabilityDelta = f.stabilityDelta; a.usesSlot = f.usesSlot; a.usesQueue = f.usesQueue; a.building = f.building;
            return true;
        }
    };

    // ---------------- what to build next for one building ----------------

    /** The step from `from` (which leads to target) toward target. */
    static String toward(String from, String target) {
        String t = target;
        for (int i = 0; i < 8; i++) {
            IndustrySpecAPI sp = CAPlan.spec(t);
            String down = sp == null ? null : sp.getDowngrade();
            if (down == null || down.equals(from)) return t;
            t = down;
        }
        return t;
    }

    /** The building to put up first for target: itself when the build menu has it, else the first one down its chain that is; null for none. */
    static String base(String target) {
        Set<String> menu = menuIds();
        String t = target;
        for (int i = 0; i < 8 && t != null; i++) {
            if (menu.contains(t)) return t;
            IndustrySpecAPI sp = CAPlan.spec(t);
            t = sp == null ? null : sp.getDowngrade();
        }
        return null;
    }

    private static List<IndustrySpecAPI> menuOf;
    private static Set<String> menuIds;

    static Set<String> menuIds() {
        List<IndustrySpecAPI> l = CAEngine.buildable();
        if (menuIds == null || menuOf != l) {
            Set<String> ids = new HashSet<String>();
            for (IndustrySpecAPI s : l) ids.add(s.getId());
            menuIds = ids; menuOf = l;
        }
        return menuIds;
    }

    /** A CAEngine.Pick to start for target at m, or the reason there is none (text for the page). */
    static Object resolve(MarketAPI m, CAData.Colony c, String target, long added, boolean queue) {
        IndustrySpecAPI spec = CAPlan.spec(target);
        if (spec == null) return GONE;
        if (standing(m, target)) return UNDER_WAY;
        if ("farming".equals(target) && m.hasCondition("water_surface") && CAPlan.spec("aquaculture") != null) target = "aquaculture";
        if (!queue && yoursDown(m.getId(), target, added)) return "you took it down here";
        String limit = queue ? null : CALimits.why(m, target);   // 0.3.84.0: your building limits; a queue entry is your order for this colony
        if (limit != null) return limit;
        for (Industry ind : m.getIndustries()) {
            String from = ind.getId();
            if (!from.equals(target) && !CAPlan.leadsTo(from, target)) continue;
            if (ind.isBuilding() || ind.isUpgrading()) return UNDER_WAY;
            if (c.locks.contains(from)) return ind.getCurrentName() + " is locked";
            String step = toward(from, target);
            limit = queue ? null : CALimits.why(m, step);
            if (limit != null) return CASequencePage.name(step) + ": " + limit;
            return yours(upgrade(m, ind, step), queue);
        }
        String id = base(target);
        if (id == null) return NO_MENU;
        if (c.locks.contains(id)) return "locked";
        if (CABuild.queued(m, id)) return UNDER_WAY;
        limit = queue ? null : CALimits.why(m, id);
        if (limit != null) return CASequencePage.name(id) + ": " + limit;
        IndustrySpecAPI bs = CAPlan.spec(id);
        if (!CASync.mayBuild(id)) return "needs " + CASyncCatalog.buy("stations");
        if (CADiagnostics.industryLevel(id) == CADiagnostics.Level.QUARANTINED) return "set aside after an error, see Diagnostics";
        String rogue = CARogue.forbids(m, id, null);   // Rogue Planets: the reactor pair, Fragile Biosphere
        if (rogue != null) return lower(rogue, "not on this planet");
        if (bs.hasTag("station")) for (Industry i : m.getIndustries()) if (i.getSpec().hasTag("station")) return "another station is here";
        Industry inst = bs.getNewPluginInstance(m);
        boolean open = CATasc.isTasc(bs) ? CATasc.available(m, inst) : CARatForge.available(m, inst, bs);
        if (!open) return reason(inst);
        if (CAAotD.enabled() && !CAAotD.allows(id, m)) return lower(CAAotD.lockReason(id, m), "not researched");
        if (inst.isIndustry() && CABuild.freeSlots(m) <= 0) return "no free industry slot";
        return yours(pick(m, bs, inst, null), queue);
    }

    /** 0.3.84.0: a queue entry's pick goes past your building limits (CABuild.start). */
    private static Object yours(Object r, boolean queue) {
        if (queue && r instanceof CAEngine.Pick) ((CAEngine.Pick) r).yours = true;
        return r;
    }

    static Object upgrade(MarketAPI m, Industry ind, String up) {
        IndustrySpecAPI us = CAPlan.spec(up);
        if (us == null) return "not installed";
        if (!CASync.mayBuild(up)) return "needs " + CASyncCatalog.buy("stations");
        if (CADiagnostics.industryLevel(up) == CADiagnostics.Level.QUARANTINED) return "set aside after an error, see Diagnostics";
        boolean vanilla = up.equals(ind.getSpec().getUpgrade());
        if (vanilla ? !ind.canUpgrade() : !(CAAotD.enabled() && CAAotD.children(ind.getId()).contains(up))) return "no upgrade from " + ind.getCurrentName() + " now";
        String rogue = CARogue.forbids(m, up, ind);
        if (rogue != null) return lower(rogue, "not on this planet");
        Industry inst = us.getNewPluginInstance(m);
        if (!inst.isAvailableToBuild()) return reason(inst);
        if (CAAotD.enabled() && !CAAotD.allows(up, m)) return lower(CAAotD.lockReason(up, m), "not researched");
        if (!vanilla && us.hasTag("consumes") && ind.getSpecialItem() != null) return "it would use up the item in " + ind.getCurrentName();
        if (inst.isIndustry() && !ind.isIndustry() && CABuild.freeSlots(m) <= 0) return "no free industry slot";
        return pick(m, us, inst, ind);
    }

    /** The pick: the game's price and time, with the build engine's effects when it knows the building. */
    static CAEngine.Pick pick(MarketAPI m, IndustrySpecAPI spec, Industry inst, Industry from) {
        CAEngine.Pick p = null;
        try { p = CAEngine.effectsOf(m, spec.getId(), CAEngine.empireDeficits()); } catch (Throwable ignored) { }
        if (p == null) { p = new CAEngine.Pick(); probe(m, spec.getId(), from, p); }
        p.id = spec.getId(); p.name = spec.getName();
        p.upgrade = from != null; p.existing = from;
        p.verb = from != null ? "Upgrade to" : "Build";
        p.cost = inst.getBuildCost(); p.days = inst.getBuildTime();
        p.ordered = true;
        try { CAEngine.upkeep(m, spec, from == null ? null : from.getSpec(), p); } catch (Throwable ignored) { }
        return p;
    }

    /** 0.3.82.0: a building the engine has no numbers for: read from the probe colony, else counted as 1 stability lost, so the floor holds for it. */
    static void probe(MarketAPI m, String id, Industry from, CAEngine.Pick p) {
        try {
            if (CADiagnostics.industryLevel(id) == CADiagnostics.Level.MEASURED) {
                CASimulator.Effects to = CASimulator.measure(m, id), was = from == null ? null : CASimulator.measure(m, from.getId());
                if (to.error == null && (was == null || was.error == null)) { CASimulator.apply(m, to, was, p, CAEngine.empireDeficits()); return; }
            }
        } catch (Throwable t) { CAStep.warn("sequence", "stability of " + id + " not measured", t); }
        p.fx[1] = Math.min(p.fx[1], -1f);
    }

    static String reason(Industry inst) {
        String r = null;
        try { r = inst.getUnavailableReason(); } catch (Throwable ignored) { }
        return lower(r, "not available here");
    }

    /** A reason of the game's or a mod's as part of a line: first letter small, no full stop, one line. */
    static String lower(String r, String none) {
        if (r == null) return none;
        r = r.replace('\n', ' ').trim();
        while (r.endsWith(".")) r = r.substring(0, r.length() - 1);
        if (r.isEmpty()) return none;
        return r.length() > 1 && Character.isUpperCase(r.charAt(1)) ? r : Character.toLowerCase(r.charAt(0)) + r.substring(1);
    }

    /** You took this building (or one on its chain) down here within a year, after the step was added (CATombstone.YOU). */
    static boolean yoursDown(String marketId, String target, long added) {
        try {
            long now = CATombstone.now();
            List<CATombstone.Mark> marks = CATombstone.all(CAData.get());
            if (marks != null) for (CATombstone.Mark k : marks) {
                if (k == null || k.id == null || !marketId.equals(k.market) || !CATombstone.YOU.equals(k.why)) continue;
                if ((k.id.equals(target) || CAPlan.leadsTo(k.id, target) || CAPlan.leadsTo(target, k.id)) && held(k.until, added, now)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    // ---------------- AI cores ----------------

    /** Stored cores the steps still want, by tier: CAItems.placeCore leaves that many. */
    private static int[] wanted;   // null: none

    static int wanted(int k) { return wanted == null ? 0 : wanted[k]; }

    /** The core choice for a building here (NO_CORE for none): the first step that covers it. */
    static int core(MarketAPI m, CAData.Colony c, Industry ind) {
        CAData d = CAData.get();
        if (d.sequence == null || d.sequence.isEmpty() || !runs(d.settings, c)) return NO_CORE;
        String goal = goal(c), id = ind.getId();
        for (Step s : d.sequence()) if (s.core != NO_CORE && fits(s, m.getSize(), goal) && covers(s.id, id)) return s.core;
        return NO_CORE;
    }

    /** A core may go in: it works, isn't locked, holds no other mod's core, and the game allows one. */
    static boolean coreOk(CAData.Colony c, Industry ind) {
        if (!ind.isFunctional() || ind.isHidden() || ind.isBuilding() || c.locks.contains(ind.getId())) return false;
        if (ind.getAICoreId() != null && CAItems.tier(ind.getAICoreId()) < 0) return false;
        try { return ind.canInstallAICores(); } catch (Throwable t) { return false; }
    }

    static final class Want {
        MarketAPI m; Industry ind; int order, want, cur;
    }

    static final Comparator<Want> WANTS = new Comparator<Want>() {
        public int compare(Want a, Want b) {
            if (a.order != b.order) return a.order < b.order ? -1 : 1;
            return Integer.compare(b.m.getSize(), a.m.getSize());
        }
    };

    /**
     * The day's cores for the steps, before the value-ranked placement: step order, bigger colonies first, at most
     * CORES_A_DAY. From Autopilot Storage only. One at the colony goes in, one elsewhere is shipped. The inspection limit, the
     * Pather limit and Low profile hold: a core no step asks for goes back to storage to make room under them.
     */
    static int placeCores(CAData d, CASettings s) {
        wanted = new int[3];
        CORE_WHY.clear();
        if (d.sequence == null || d.sequence.isEmpty() || s.sequence == OFF) return 0;
        boolean asks = false;
        for (Step st : d.sequence()) asks |= st.core != NO_CORE;
        if (!asks) return 0;
        int[] have = new int[3];
        for (int k = 0; k < 3; k++) have[k] = (int) CAStores.count(CAItems.CORES[k]);
        if (have[0] + have[1] + have[2] == 0) return 0;
        Set<MarketAPI> frozen = CAItems.inspected();
        Set<String> coming = new HashSet<String>();
        for (CAStores.Shipment sh : d.shipments()) if (sh.commodity != null && CAItems.tier(sh.commodity) >= 0) coming.add(sh.to);
        List<Want> wants = new ArrayList<Want>();
        for (MarketAPI m : com.fs.starfarer.api.util.Misc.getPlayerMarkets(false)) {
            CAData.Colony c = d.colony(m.getId());
            if (frozen.contains(m) || CAArkship.travelling(m) || !runs(s, c) || CARogue.noCores(m)) continue;
            String goal = goal(c);
            for (Industry ind : m.getIndustries()) {
                int n = 0, want = NO_CORE;
                for (Step st : d.sequence()) {
                    n++;
                    if (st.core == NO_CORE || !fits(st, m.getSize(), goal) || !(ind.getId().equals(st.id) || CAPlan.leadsTo(st.id, ind.getId()))) continue;
                    want = st.core;
                    break;
                }
                if (want == NO_CORE || !coreOk(c, ind)) continue;
                Want w = new Want();
                w.m = m; w.ind = ind; w.order = n; w.want = want; w.cur = CAItems.tier(ind.getAICoreId());
                if (next(w, have, s) < 0) continue;
                // 0.3.82.0: under Rural Polity a core in one more building costs 1 stability
                if (w.cur < 0 && CAModContent.ruralPolity(m) && !CAStability.canLose(m, -1f + CAStability.pending(m), null)) {
                    CORE_WHY.put(m.getId(), ind.getCurrentName() + " waits for its core: Rural Polity would take 1 stability for it");
                    continue;
                }
                wants.add(w);
            }
        }
        Collections.sort(wants, WANTS);
        String none = CAItems.noInspections();
        int placed = 0;
        Map<String, Integer> rural = new HashMap<String, Integer>();   // 0.3.82.0: the stability Rural Polity takes for the cores below
        for (Want w : wants) {
            int k = next(w, have, s);
            if (k < 0) continue;
            if (placed >= CORES_A_DAY) { wanted[k]++; have[k]--; continue; }
            if (coming.contains(w.m.getId()) && CAStores.of(w.m).getCommodityQuantity(CAItems.CORES[k]) < 1f) { wanted[k]++; have[k]--; continue; }
            // 0.3.82.0: other cores make room only once this one is here and its move can be paid; until then only whether they could
            boolean here = CAStores.of(w.m).getCommodityQuantity(CAItems.CORES[k]) >= 1f;
            if (here && !CAItems.canMove(s, CABudget.fee(s, CAItems.STANDARD_MOVE_FEE))) { wanted[k]++; have[k]--; continue; }
            boolean costs = w.cur < 0 && CAModContent.ruralPolity(w.m);
            int went = rural.containsKey(w.m.getId()) ? rural.get(w.m.getId()) : 0;
            if (costs && went > 0 && !CAStability.canLose(w.m, -1f - went + CAStability.pending(w.m), null)) { wanted[k]++; have[k]--; continue; }
            if (!fitsLimit(d, s, w, k, none, here)) {
                CORE_WHY.put(w.m.getId(), w.ind.getCurrentName() + " waits for its core: " + CAItems.limitWhy(s, w.m, none, CAItems.coreLimit(s, w.m, none)));
                continue;
            }
            have[k]--;
            if (place(s, w, k)) { placed++; coming.add(w.m.getId()); if (costs) rural.put(w.m.getId(), went + 1); } else wanted[k]++;
        }
        return placed;
    }

    /** nextCore under the Alpha cores setting: Best on hand keeps to it (0.3.82.0). A step that names Alpha is your word for it. */
    static int next(Want w, int[] have, CASettings s) {
        boolean alpha = w.want != BEST || s.alphaMode == 1 || s.alphaMode == 0 && CAItems.alphaRemovable(w.ind);
        return nextCore(w.want, w.cur, alpha ? have : new int[]{0, have[1], have[2]});
    }

    /** Pure (0.3.82.0): which of these points to take out for `over`: the smallest that covers it, else the largest. */
    static int pull(int[] points, int over) {
        int best = -1;
        for (int i = 0; i < points.length; i++) {
            if (points[i] <= 0) continue;
            if (best < 0) { best = i; continue; }
            boolean a = points[i] >= over, b = points[best] >= over;
            if (a && b ? points[i] < points[best] : a || !b && points[i] > points[best]) best = i;
        }
        return best;
    }

    /** Room under the colony's core limit for k, with cores no step asks for going back to storage: whether there is, or (move) making it. */
    static boolean fitsLimit(CAData d, CASettings s, Want w, int k, String none, boolean move) {
        int lim = CAItems.coreLimit(s, w.m, none);
        if (lim == Integer.MAX_VALUE) return true;
        int extra = CAItems.points(k) - (w.cur >= 0 ? CAItems.points(w.cur) : 0);
        int over = CAItems.aiPoints(w.m) + extra - lim;
        if (over <= 0) return true;
        CAData.Colony c = d.colony(w.m.getId());
        List<Industry> loose = new ArrayList<Industry>();
        int free = 0;
        for (Industry i : w.m.getIndustries()) {
            int t = CAItems.tier(i.getAICoreId());
            if (i == w.ind || t < 0 || !CAItems.coreSlot(c, i) || core(w.m, c, i) != NO_CORE) continue;
            if (t == 0 && s.alphaMode == 0 && !CAItems.alphaRemovable(i)) continue;
            loose.add(i);
            free += CAItems.points(t);
        }
        if (free < over) return false;
        if (!move) return true;
        int[] pts = new int[loose.size()];
        for (int j = 0; j < pts.length; j++) pts[j] = CAItems.points(CAItems.tier(loose.get(j).getAICoreId()));
        List<Industry> pulled = new ArrayList<Industry>();   // 0.3.85.0 (H042)
        List<Integer> tiers = new ArrayList<Integer>();
        while (over > 0) {
            int at = pull(pts, over);
            if (at < 0) break;
            pts[at] = 0;
            Industry i = loose.get(at);
            int t = CAItems.tier(i.getAICoreId());
            if (!CAItems.pullCore(w.m, i)) continue;
            CAStores.of(w.m).addCommodity(CAItems.CORES[t], 1f);
            over -= CAItems.points(t);
            pulled.add(i); tiers.add(t);
        }
        if (over > 0) {   // 0.3.85.0 (H042): a later core stayed (stability), the room is still short: the moved ones go back
            for (int j = 0; j < pulled.size(); j++) {
                try {
                    pulled.get(j).setAICoreId(CAItems.CORES[tiers.get(j)]);
                    CAStores.of(w.m).removeCommodity(CAItems.CORES[tiers.get(j)], 1f);
                } catch (Throwable ignored) { }
            }
            if (!pulled.isEmpty()) try { w.m.reapplyIndustries(); } catch (Throwable ignored) { }
            return false;
        }
        for (int j = 0; j < pulled.size(); j++)
            CALog.did(w.m.getName() + ": " + CAItems.coreName(tiers.get(j)) + " moved from " + pulled.get(j).getCurrentName() + " to Autopilot Storage. " + w.ind.getCurrentName() + " goes first in your sequence.");
        return true;
    }

    static boolean place(CASettings s, Want w, int k) {
        String id = CAItems.CORES[k];
        CargoAPI here = CAStores.of(w.m);
        if (here.getCommodityQuantity(id) < 1f) {
            MarketAPI holder = CAStores.nearestHolding(id, w.m);
            return holder != null && CAStores.ship(holder, w.m, id, null, 1, CAItems.coreName(k) + " for " + w.ind.getCurrentName());
        }
        float fee = CABudget.fee(s, CAItems.STANDARD_MOVE_FEE);
        if (!CAItems.canMove(s, fee)) return false;
        here.removeCommodity(id, 1f);
        w.ind.setAICoreId(id);
        if (w.cur >= 0) here.addCommodity(CAItems.CORES[w.cur], 1f);
        CABudget.charge(s, 0f, fee, 0f);
        CALog.digest("AI cores", CANeeds.name(id) + " placed", w.m.getName() + ": " + CAItems.coreName(k) + " into " + w.ind.getCurrentName() + " (sequence).");
        return true;
    }

    // ---------------- improvements ----------------

    /** The Auto colonies and, with an Improve step, the Approve ones the steps run at (CAStory.choose). */
    static List<MarketAPI> improveAt(List<MarketAPI> auto) {
        CAData d = CAData.get();
        boolean asks = false;
        if (d.sequence != null && d.settings.sequence != OFF) for (Step s : d.sequence) asks |= s.improve;
        if (!asks) return auto;
        List<MarketAPI> out = new ArrayList<MarketAPI>(auto);
        for (MarketAPI m : com.fs.starfarer.api.util.Misc.getPlayerMarkets(false)) {
            CAData.Colony c = d.colony(m.getId());
            if (c.mode == CAData.Mode.APPROVE && runs(d.settings, c) && !CAArkship.travelling(m) && !CASiege.held(m) && !out.contains(m)) out.add(m);
        }
        return out;
    }

    /** The first building here that a step improves and that can be improved now, or null. */
    static Industry improvement(MarketAPI m, CAData.Colony c) {
        CAData d = CAData.get();
        if (d.sequence == null || d.sequence.isEmpty() || !runs(d.settings, c)) return null;
        String goal = goal(c);
        for (Step s : d.sequence()) {
            if (!s.improve || !fits(s, m.getSize(), goal)) continue;
            for (Industry i : m.getIndustries()) {
                if (!covers(s.id, i.getId())) continue;
                try {
                    if (!i.isHidden() && i.isFunctional() && !i.isImproved() && i.canImprove() && !c.locks.contains(i.getId()) && !CAMods.noImprove(i.getId())) return i;
                } catch (Throwable t) { CADiagnostics.quarantine(i.getId(), "improvement check", t); }
            }
        }
        return null;
    }

    // ---------------- editing (the Sequence page) ----------------

    /** A new step at the end of the list. The first one turns Off into First. */
    static Step addStep(String id) {
        CAData d = CAData.get();
        for (Step s : d.sequence()) if (id.equals(s.id)) return s;
        Step s = new Step();
        s.id = id;
        s.added = CATombstone.now();
        d.settings.sequence = afterAdd(d.settings.sequence, d.sequence().size());
        d.sequence().add(s);
        changed();
        return s;
    }

    /** Queues a building at a colony; your own take-down of it there no longer holds it. False when it stands or is queued already. */
    static boolean queue(MarketAPI m, String id) {
        CAData d = CAData.get();
        CAData.Colony c = d.colony(m.getId());
        if (CAEngine.isOutpost(m) || CAHypershunt.is(m) || standing(m, id) || c.queue().contains(id)) return false;
        c.queue().add(id);
        changed();
        return true;
    }

    /** Steps from a colony's buildings, in the order they stand there; Population and hidden ones left out. Returns how many were added. */
    static int copyFrom(MarketAPI m) {
        int n = steps().size();
        for (Industry i : m.getIndustries()) if (!i.isHidden() && !i.getSpec().hasTag("population") && base(i.getId()) != null) addStep(i.getId());
        return steps().size() - n;
    }

    // ---------------- counts for the page ----------------

    /** Step index -> {stand, under way, can't, colonies it is for}. Read again after a change or a new day. */
    static int[][] counts;
    private static int countsAt = -1, countsDay = -1;

    static int[][] counts(List<MarketAPI> markets) {
        int day = CAEngine.today();
        if (counts != null && countsAt == version && countsDay == day) return counts;
        long t0 = System.nanoTime();
        CAData d = CAData.get();
        List<Step> steps = d.sequence();
        int[][] out = new int[steps.size()][4];
        for (MarketAPI m : markets) {
            CAData.Colony c = d.colony(m.getId());
            if (c.seqSkip || (c.mode != CAData.Mode.AUTO && c.mode != CAData.Mode.APPROVE)) continue;
            String goal = goal(c);
            for (int i = 0; i < out.length; i++) {
                Step s = steps.get(i);
                if (!fits(s, m.getSize(), goal)) continue;
                boolean up = standing(m, s.id);
                if (!up && CALimits.why(m, s.id) != null) continue;   // 0.3.84.0: your limit leaves this colony out of the step
                out[i][3]++;
                if (up) { out[i][0]++; continue; }
                String w = why(m.getId(), s.id);
                if (UNDER_WAY.equals(w)) out[i][1]++;
                else if (!waits(w)) out[i][2]++;
            }
        }
        counts = out; countsAt = version; countsDay = day;
        CAPerf.record("sequence counts", System.nanoTime() - t0);
        return out;
    }

    // ---------------- the saved list (saves/common) ----------------

    static final String FILE = "auto_colonies_sequence.json";

    static String toText(List<Step> steps) throws Exception { return toText(steps, null); }

    /** limits: the building limits saved with the steps (0.3.84.0); null leaves them out of the file. */
    static String toText(List<Step> steps, Map<String, Integer> limits) throws Exception {
        org.json.JSONArray a = new org.json.JSONArray();
        for (Step s : steps) {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("id", s.id); o.put("size", s.size); if (s.goal != null) o.put("goal", s.goal);
            o.put("build", s.build); o.put("core", s.core); o.put("improve", s.improve);
            a.put(o);
        }
        org.json.JSONObject all = new org.json.JSONObject();
        all.put("steps", a);
        if (limits != null) all.put("limits", CALimits.toJson(limits));
        return all.toString(2);
    }

    static List<Step> fromText(String text, long now) throws Exception {
        List<Step> out = new ArrayList<Step>();
        if (text == null || text.trim().isEmpty()) return out;
        org.json.JSONArray a = new org.json.JSONObject(text).optJSONArray("steps");
        for (int i = 0; a != null && i < a.length(); i++) {
            org.json.JSONObject o = a.getJSONObject(i);
            Step s = new Step();
            s.id = o.optString("id", null);
            if (s.id == null || s.id.isEmpty()) continue;
            s.size = Math.max(0, o.optInt("size", 0));
            String g = o.optString("goal", "");
            s.goal = null;
            for (CAData.Profile p : CAData.Profile.values()) if (p.name().equals(g)) s.goal = g;
            s.build = o.optBoolean("build", true);
            s.core = Math.max(NO_CORE, Math.min(GAMMA, o.optInt("core", 0)));
            s.improve = o.optBoolean("improve", false);
            s.added = now;
            out.add(s);
        }
        return out;
    }

    static boolean save() {
        try { Global.getSettings().writeTextFileToCommon(FILE, toText(steps(), CALimits.all() == null ? new HashMap<String, Integer>() : CALimits.all())); return true; }
        catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "sequence list not saved", t); return false; }
    }

    /** The saved list, empty when there is none. */
    static List<Step> saved() {
        try {
            if (!Global.getSettings().fileExistsInCommon(FILE)) return new ArrayList<Step>();
            return fromText(Global.getSettings().readTextFileFromCommon(FILE), CATombstone.now());
        } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "saved sequence list not read", t); return new ArrayList<Step>(); }
    }

    static void replace(List<Step> with) {
        CAData d = CAData.get();
        int before = d.sequence().size();
        d.sequence().clear();
        d.sequence().addAll(with);
        if (before == 0 && !with.isEmpty()) d.settings.sequence = afterAdd(d.settings.sequence, 0);
        changed();
    }

    /** The starter list of Sequence mode: a port, defenses and relays first, Megaport and Cryorevival as colonies grow. */
    static List<Step> starter() {
        List<Step> out = new ArrayList<Step>();
        starter(out, "spaceport", 0); starter(out, "grounddefenses", 0); starter(out, "patrolhq", 0); starter(out, "waystation", 4);
        starter(out, "orbitalstation", 4); starter(out, "heavybatteries", 5); starter(out, "megaport", 5); starter(out, "commerce", 5);
        starter(out, "cryorevival", 5);
        return out;
    }

    private static void starter(List<Step> out, String id, int size) {
        if (CAPlan.spec(id) == null) return;
        Step s = new Step();
        s.id = id; s.size = size; s.added = CATombstone.now();
        out.add(s);
    }
}
