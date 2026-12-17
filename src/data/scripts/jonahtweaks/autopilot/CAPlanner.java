package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.*;

/**
 * 0.3.0.0 (WS-B3, research 02 "Construction 0.3.0" model and sections 3, 4, 5, 13, 14; research 01 section 3 items 1, 2, 6, 7):
 * one queue for every colony. Before 0.3.0 the build pass, surplus terraforming, surplus research, wonders, stable locations
 * and story points each spent on their own, by their own value and from their own money, so a 360-day TME structure held
 * Ming Adi's one construction queue for eleven months while a Heavy Industry worth ~218,000 a month waited, cheap picks
 * spent every month's budget ahead of a big one that never saved up, and two colonies could start the same producer or a
 * Research Facility the same day.
 *
 * Now every module offers CAActions (worth, price and fee, days, upkeep, NPV over the horizon, what each ties up) and one
 * pass ranks and starts them all:
 * - Per colony, new buildings go through its one construction queue by NPV per construction day (Smith's rule); a lesser
 *   one may take the queue while a better one waits only when it finishes before the better one could start (gate).
 *   Upgrades and TME projects run in parallel, limited by money and upkeep room, never two on one building.
 *   0.3.0.0 (B3 fix): a better new build that waits keeps its industry slot and its stability room at the colony, so a lesser
 *   one that slips through the gate can't take them (not one short of money it can't save up in six months: it has no date,
 *   and the slot would stall for good); one waiting for stability room, or whose start failed for now, keeps long builds
 *   out of the queue too (DECISIONS 19).
 * - Across colonies, money goes by NPV per credit from one pool (the month's budget with savings, plus surplus credits
 *   where 0.2.45.1 let a colony draw on them), with an earmark for the first pick that waits for money: what else starts may
 *   only spend what keeps that pick's savings date, so cheap picks never starve it (02 section 5). The date is the month
 *   roll-over that brings the money in, and only the roll-overs still to come before it count (fix: an earmark set
 *   mid-month counted one month's budget too many, so cheap picks spent it and the pick never started). Fix: the earmark
 *   stays while its pick only waits for its colony's queue (a short build the gate let go first), and it lapses a month
 *   after its date (at least EARMARK_DAYS after it was set), so a pick five or six months off keeps it to its date.
 * - The new-upkeep cap counts net risk, the upkeep a building doesn't cover itself; a big step waiting for upkeep room gets
 *   the month's room held for it once its price is covered by the next roll-over (fix: also while it still saves up, and
 *   it's saved up for too), and only the build engine's picks that pay may be the month's first over the whole cap (02 s3;
 *   fix: rule-only and module actions fit within the cap, as in 0.2.45.1). Fix: the hold keeps the room from that roll-over
 *   on, not for the rest of the month it was set in, which its step could never use.
 * - Fix: defenses at a colony under siege are emergencies, as in 0.2.45.1: never held for the earmark or the upkeep hold.
 * - Fix: a proposal you rejected isn't proposed (or started) again at that colony for 180 days (0.3.6.4), whatever wakes it.
 * - The plan's own TME projects (CATerraform) and CAItems' paid core, item and administrator moves don't offer actions
 *   (0.3.8.8: still true): they spend in their own steps after this pass, but ask setAside first, so they never spend
 *   what's saved up for the earmarked pick or take the upkeep room kept for the hold.
 * - After every start the actions that share its colony, a good, a building or a one-per-empire flag are re-scored before
 *   they can start (02 section 14: no same-pass staleness).
 * - Event-driven: a colony gets a fresh look when a construction, upgrade or project at it starts or finishes, a slot
 *   opens, its threat or siege state changes, the month rolls over (colonies that waited for money), the money tier or
 *   spending freely changes; otherwise weekly (CAAuto.wait). In between, its last offer is kept and re-scored before
 *   anything from it starts, so money arriving mid-week is spent the same day. Emergencies (0 stability, the industry
 *   limit, sieges) stay outside and run first (CAAuto.runPass).
 * - Approve colonies get the first action by the same ranking proposed; nothing there starts or spends.
 * - Removals' marks (CATombstone) keep anything from being built again at the same colony within a year.
 * The hidden legacyPlanner switch (and the planner stopping for the session after three failed days) hands everything
 * back to the 0.2.45 build pass and the modules' own spending (inCharge). Nothing here is saved: every static is cleared on
 * load (CAAuto.reset -> reset). JTPlannerCheck and JTPlannerSim test the pure part (execute and the event rules).
 */
public class CAPlanner {

    // ---------------- tuning (0.3.0.0, B3; the numbers live in CATuning) ----------------

    /** Days an earmark holds other spending back at most (research 02 section 5, EARMARK_DAYS). */
    static final float EARMARK_DAYS = CATuning.PLAN_EARMARK_DAYS;
    /** A pick that needs more than this many months of budget isn't saved up for (the savings hold 6 months of budget). */
    static final float EARMARK_MAX_MONTHS = CATuning.PLAN_EARMARK_MAX_MONTHS;
    /** Days an upkeep hold (next month's room kept for a waiting step) lasts at most (02 section 3: "or 1 month passes"). */
    static final float UPKEEP_HOLD_DAYS = CATuning.PLAN_UPKEEP_HOLD_DAYS;
    /**
     * While a better new building waits at a colony with no known start date (your approval, or money it can't save up in six
     * months), longer builds than this don't take its queue: a 360-day TME structure must not start ahead of it (DECISIONS 19).
     */
    static final float LONG_BUILD_DAYS = CATuning.PLAN_LONG_BUILD_DAYS;
    /** Days a colony's offer is kept between its looks (a weekly look and a day's slack). */
    static final float OFFER_DAYS = CATuning.PLAN_OFFER_DAYS;
    /** Every colony at once (wake). */
    static final String ALL = "*";
    /** One-per-empire flags (02 section 14): their worth assumes no other starts the same day. */
    static final String ONCE_RESEARCH = "research facility", ONCE_WONDER = "wonder site", ONCE_CREW = "stable location crew",
            ONCE_STORY = "story point";
    static final Map<String, String> ONCE_IDS = new HashMap<String, String>();
    static {
        ONCE_IDS.put("aotd_research_facility", ONCE_RESEARCH);
        ONCE_IDS.put("aotd_blacksite", ONCE_RESEARCH);
        ONCE_IDS.put("aotd_bfc_ind", "bifrost control");
        ONCE_IDS.put("IndEvo_PrivatePort", "courier port");
        ONCE_IDS.put("aotd_gw_construction_site", ONCE_WONDER);
    }

    // ---------------- session state (nothing saved; reset() on every load) ----------------

    /** A colony's last offer: its actions as scored at its last look, kept until the next. */
    static final class Offer {
        float day;
        boolean approve;
        final List<CAAction> list = new ArrayList<CAAction>();
    }

    static final Map<String, Offer> offers = new HashMap<String, Offer>();
    /** Per colony: what's under construction or upgrading (a change wakes it), free industry slots, threat and siege. */
    static final Map<String, String> sigs = new HashMap<String, String>();
    static final Map<String, Integer> slotsSeen = new HashMap<String, Integer>();
    static final Map<String, String> threatSeen = new HashMap<String, String>();
    /** Wake-ups asked for (wake): colony ids, or ALL. */
    static final Set<String> wakes = new HashSet<String>();
    /** Colonies whose pick waited for money or upkeep room in the last pass: woken when the month rolls over. */
    static final Set<String> waiting = new HashSet<String>();
    /** Per colony: nothing worth starting at its last look (for the money tiers' idle months, WS-C). */
    static final Map<String, Boolean> idle = new HashMap<String, Boolean>();
    /** A colony's actions as re-scored since the last start this pass (one evaluation re-scores all of them). */
    static final Map<String, Map<String, CAAction>> regen = new HashMap<String, Map<String, CAAction>>();
    /** The month and the money state the last pass saw (-1 / null: none yet). */
    static int lastMonth = -1;
    static String lastTier = null;
    /** The pick money is saved up for, and the pick next month's upkeep room is kept for (null: none). */
    static Earmark earmark = null;
    static Hold hold = null;
    /** The last pass: when, and how many it started (the panels' status line). */
    static float lastPass = Float.NaN;
    static int lastStarted = 0;

    /** Called by CAAuto.reset (CAReset.onLoad): a load starts with no offers, events, earmark or hold. */
    static void reset() {
        offers.clear(); sigs.clear(); slotsSeen.clear(); threatSeen.clear(); wakes.clear(); waiting.clear(); idle.clear(); regen.clear();
        lastMonth = -1; lastTier = null; earmark = null; hold = null; lastPass = Float.NaN; lastStarted = 0; floorPass = false;
        worldSave = null;   // 0.3.17.7
        idleSigs.clear(); idleWake.clear();   // plan 2026-11-30 (change 3)
        idleUntil.clear(); passDay = Integer.MIN_VALUE;
    }

    // ---------------- plan 2026-11-30 (change 3): idle colonies look weekly while spending freely ----------------
    // Spending freely gave every colony a look a day (CAAuto.wait), a full CAEngine.evaluate each, also where the last look
    // found nothing worth starting. Such a colony now looks every IDLE_LOOK_DAYS, as every colony does outside spending
    // freely, and is woken earlier by the planner's own events and by a change in what its look was read from (idleSig).
    // What can come later: the first build or upgrade at a colony whose last look offered nothing, when it turns worthwhile
    // through drift alone (market shares, unit value, income, shortage sizes, the surplus amount inside one money tier) or
    // through a time-based hold inside the look running out. Up to 6 days later. A colony whose look offered anything
    // keeps the daily look.

    /** Days between the looks of a colony whose last look offered nothing, while spending freely. */
    static final float IDLE_LOOK_DAYS = 7f;
    /** Per colony whose last look offered nothing: what that look was read from (idleSig). */
    static final Map<String, Long> idleSigs = new HashMap<String, Long>();
    /** Per colony whose last look offered nothing: the day the first removal mark there runs out (none: no entry). */
    static final Map<String, Float> idleWake = new HashMap<String, Float>();
    /** Per colony on the idle wait: the next-look date that wait set (review). Another date in CAAuto.nextPass means another wait is in force. */
    static final Map<String, Float> idleUntil = new HashMap<String, Float>();
    /** The day of the planner pass under way or last run (begin); Integer.MIN_VALUE: none this session. */
    static int passDay = Integer.MIN_VALUE;

    /** Pure: the colony's wait in force is the idle wait: its next-look date is the one the idle wait set. */
    static boolean idleWait(Float next, Float until) { return next != null && until != null && next.floatValue() == until.floatValue(); }

    /**
     * Pure (review): a colony has nothing worth starting, for the readers outside the planner (CAMilitary, idleShare for
     * CARich.monthEnded). Up to 0.3.40.0 a colony looked every day while spending freely, so these readers had the answer
     * of the last planner pass. A colony on the idle wait keeps an older answer; for these readers it counts only when
     * its look is from the last planner pass. A colony on any other wait (the weekly look outside spending freely, a
     * rejection's hold) is read as before. What can be later: CAMilitary's Patrol HQ upgrade at such a colony, up to 6 days.
     */
    static boolean idleNow(Boolean idle, boolean idleWait, float lookDay, int passDay) {
        if (!Boolean.TRUE.equals(idle)) return false;
        return !idleWait || lookDay == passDay;
    }

    /** A colony has nothing worth starting, as CAMilitary and idleShare read it (idleNow above). */
    public static boolean idleNow(String id) {
        Offer o = offers.get(id);
        return idleNow(idle.get(id), idleWait(CAAuto.nextPass.get(id), idleUntil.get(id)), o == null ? Float.NaN : o.day, passDay);
    }

    /**
     * The month ends within two days by the game's calendar (false when the clock can't be read). The month's idle count
     * (CARich.monthEnded, the first step of the new month's first pass) reads the looks of the last pass before it, so the
     * colonies on the idle wait look in the passes of these days. Passes are under 2 days apart, so the last one of a
     * month is always inside the two days.
     */
    static boolean monthEnding() {
        try {
            com.fs.starfarer.api.campaign.CampaignClockAPI c = Global.getSector().getClock();
            // 0.3.46.0: against the month this pass's roll-over step saw (CABudget.rollMonth, the pass's first step), so a pass
            // that crosses midnight on the month's last day still counts as the month's last
            int month = c.getMonth();
            // 0.3.49.0: only on the month's first day (a pass that crossed midnight); a roll-over step that failed leaves an old
            // month behind, which would make every pass a month-end pass
            try { int seen = CAData.settings().month; if (seen >= 0 && c.getDay() <= 1) month = seen; } catch (Throwable ignored) { }
            return monthEnding(month, c.createClock(c.getTimestamp() + 2L * 86400000L).getMonth());
        } catch (Throwable t) { return false; }
    }

    /** Pure: the month in two days' time is another one. */
    static boolean monthEnding(int month, int monthInTwoDays) { return month != monthInTwoDays; }

    /**
     * Pure: days to a colony's next look after a look. Under siege 1. Spending freely: 1 where the look offered something,
     * IDLE_LOOK_DAYS where it offered nothing (idle). Else CAAuto.wait's 7.
     */
    static float lookWait(boolean siege, boolean rich, boolean idle) {
        if (rich && !siege && idle) return IDLE_LOOK_DAYS;
        return CAAuto.wait(siege, rich);
    }

    /**
     * Pure: an idle colony gets its look before its date: there is no record of what its last look was read from, a
     * removal mark there has run out, or what the look was read from has changed.
     */
    static boolean idleWoken(Long sigWas, long sigNow, Float wakeDay, float now) {
        if (sigWas == null) return true;
        if (wakeDay != null && !Float.isNaN(wakeDay) && now >= wakeDay) return true;
        return sigWas != sigNow;
    }

    /**
     * Pure: what an idle colony's look was read from, as one number: the cache epoch (a build, an item or core move, a
     * settings or plan step change anywhere), the colony's result signature (CAEngine.resultSig: every colony's buildings,
     * items, cores, conditions, size and administrator; its own stability, goal, mode and locks), its special project and
     * production floor plan steps, the set of goods your colonies are short of, the colony items in Autopilot Storage, and
     * how many techs are researched.
     */
    static long idleSig(int epoch, long result, long steps, long shortGoods, long stored, int researched) {
        long h = CACache.mix(epoch, result);
        h = CACache.mix(h, steps);
        h = CACache.mix(h, shortGoods);
        h = CACache.mix(h, stored);
        return CACache.mix(h, researched);
    }

    /** The ids of the special project and production floor plan steps at m, in order, as one number. */
    static long stepsSig(MarketAPI m) {
        long h = 17L;
        try {
            for (CAPlan.Step st : CAProjects.stepsFor(m)) h = CACache.mix(h, CACache.spread(st.id));
            h = CACache.mix(h, 31L);
            for (CAPlan.Step st : CAFloors.stepsFor(m)) h = CACache.mix(h, CACache.spread(st.id));
        } catch (Throwable t) { return System.nanoTime(); }   // unreadable: a value that never repeats, so the colony looks
        return h;
    }

    /** The idle signature of m today. The empire's parts are read once a pass (the run keeps them). */
    static long idleSigNow(Run r, MarketAPI m) {
        if (!r.idleRead) {
            r.idleRead = true;
            r.resultSigs = CAEngine.resultSigs();
            try { r.shortSig = CACache.unordered(CAEngine.empireDeficits().keySet()); } catch (Throwable t) { r.shortSig = System.nanoTime(); }
            try { r.storedSig = CAStores.specialSig(); } catch (Throwable t) { r.storedSig = System.nanoTime(); }
            r.researched = CAResearch.researchedNow();   // 0.3.46.0: read now; the ranking's counts stay 0 with Research Off
        }
        Long rs = r.resultSigs == null ? null : r.resultSigs.get(m.getId());
        return idleSig(CACache.epoch(), rs != null ? rs : CAEngine.resultSig(m), stepsSig(m), r.shortSig, r.storedSig, r.researched);
    }

    /** The day the first removal mark at this colony runs out, or NaN with none. */
    static float markEnd(String marketId) {
        long first = Long.MAX_VALUE;
        try {
            for (CATombstone.Mark k : CATombstone.all(CAData.get())) if (k != null && marketId.equals(k.market) && k.until < first) first = k.until;
        } catch (Throwable t) { return Float.NaN; }
        return first == Long.MAX_VALUE ? Float.NaN : CADay.of(first);
    }

    // ---------------- 0.3.17.7: saving up for a colony plan's terraforming step ----------------

    /**
     * 0.3.17.7: a plan's terraforming step (CATerraform: a condition project, or the Unification Center's world project at the
     * end) that waits for credits above the reserve. It's saved up for as the earmark is for a build: a start that would leave
     * the credits above the reserve, plus the budget still to come by its date, short of its price waits (keepsWorld). Set
     * again each day it waits; it lapses WORLD_SEEN_DAYS after the last. The Waste World plans' 6,000,000 world projects never
     * started: the month's spending kept the credits under the reserve plus the price, so Heavy Industry stayed held for them.
     */
    static final class WorldSave {
        String market, name;
        float total, due, seen;
    }

    static WorldSave worldSave = null;
    static final float WORLD_SEEN_DAYS = 3f;

    /** 0.3.17.7: the plan step saved up for today, or null. */
    static WorldSave worldNow(float now) {
        WorldSave w = worldSave;
        return w != null && now >= w.seen - 0.5f && now - w.seen <= WORLD_SEEN_DAYS ? w : null;
    }

    /** 0.3.17.7 (CATerraform): a plan step at m waits for `total` above the reserve; saved up for unless another one is. */
    static void saveForWorld(MarketAPI m, String name, float total) {
        try {
            if (!inCharge() || m == null || total <= 0f) return;
            float now = CATime.now();
            WorldSave cur = worldNow(now);
            if (cur != null && !cur.market.equals(m.getId())) return;   // one at a time: the first that waits keeps it
            Pool p = moneyPool(CAData.settings(), now);
            float room = p.spendable();
            if (monthsToAfford(total, room, p.monthly) > EARMARK_MAX_MONTHS) { if (cur != null) worldSave = null; return; }   // no date: as an earmark
            WorldSave w = cur != null && name.equals(cur.name) ? cur : new WorldSave();
            if (w != cur || now >= w.due) w.due = now + readyIn(total, room, p.monthly, p.daysLeft);
            w.market = m.getId(); w.name = name; w.total = total; w.seen = now;
            worldSave = w;
            if (CALog.once("worldsave:" + m.getId() + ":" + name))
                CALog.think(m.getName() + ": Saving up for " + name + " (" + Misc.getDGSCredits(total) + "). Smaller buys wait.");
        } catch (Throwable t) { CAStep.warn("planner", "plan step saving failed", t); }
    }

    /** 0.3.17.7 (CATerraform): the step saved up for at m started. */
    static void worldStarted(MarketAPI m) {
        WorldSave w = worldSave;
        if (w != null && m != null && w.market.equals(m.getId())) worldSave = null;
    }

    /**
     * Pure (0.3.18.3): what a held start waits for: the plan step saved up for when spending `total` breaks its date, else the
     * earmarked pick. 0.3.17.7's saving held starts with no earmark, and the line read the earmark's name (a crash).
     */
    static String heldFor(Pool p, float total) {
        if (p.world != null && !keepsWorld(p, total)) return p.world.name;
        return p.earmark != null ? p.earmark.name : "a pick saved up for";
    }

    /**
     * Pure (0.3.17.7): spending `total` keeps the saved-up-for plan step's date: the credits left above the reserve, plus the
     * budget still to come by its date, still cover its price. True with nothing saved up for, or for spending nothing.
     */
    static boolean keepsWorld(Pool p, float total) {
        WorldSave w = p.world;
        if (w == null || total <= 0f) return true;
        float left = Math.max(0f, p.credits - total - p.reserve);
        return left + arrivals(w.due, p.now, p.daysLeft) * Math.max(0f, p.monthly) >= w.total;
    }

    /** Money saved up for one pick: its key and price, the day it should be affordable by, when it was set, and whether it may also draw on the surplus. */
    static final class Earmark {
        /** 0.3.80.0: set for a step of your sequence (CAAction.order). */
        boolean seq;
        String key, name, what, place;   // name: "Heavy Industry at Ming Adi"; what and place for the "Place: sentence" log line
        float total, due, set;
        boolean surplus;
        /**
         * 0.3.0.0 (B3 fix): its colony and whether it's a new build (it then keeps the earmark while that colony's queue is busy
         * and its look doesn't offer it), and the day it lapses: a month after its first date, EARMARK_DAYS after it was set
         * at the soonest (it lapsed EARMARK_DAYS after it was set, before the date of a pick five or six months off).
         */
        String market;
        boolean queue;
        float lapse;
        /** 0.3.2.0: saved up for a floor producer (another floor producer doesn't take it over). */
        boolean floor;
        // 0.3.8.8: the no-argument constructor is gone (nothing called it)
        Earmark(String key, String name, float total, float due, float set) {
            this.key = key; this.name = name; this.total = total; this.due = due; this.set = set;
            this.lapse = lapseDay(set, due);
        }
    }

    /** 0.3.0.0 (B3 fix): the day an earmark lapses: a month after its date, EARMARK_DAYS after it was set at the soonest. */
    static float lapseDay(float set, float due) { return Math.max(set + EARMARK_DAYS, due + EARMARK_GRACE); }

    /** 0.3.0.0 (B3 fix): days after its date an earmark still holds (the date slips when the month's budget comes in short). */
    static final float EARMARK_GRACE = 30f;

    /** Next month's new-upkeep room kept for one pick that waits only for it. */
    static final class Hold {
        /** 0.3.80.0: set for a step of your sequence (CAAction.order). */
        boolean seq;
        String key, name, what, place;
        float net, set;
        /**
         * 0.3.0.0 (B3 fix): its colony and whether it's a new build (as Earmark), the day of the roll-over after it was set and
         * the month it was set in (-1: unknown). It keeps the room from that roll-over on: the rest of the month it was set
         * in is no use to its step, and holding it then took two months of everyone else's new-upkeep room for one step.
         */
        String market;
        boolean queue;
        float from;
        int month = -1;
        // 0.3.8.8: the no-argument and four-argument constructors are gone (nothing called them; the checks use this one)
        Hold(String key, String name, float net, float set, float from, int month) {
            this.key = key; this.name = name; this.net = net; this.set = set; this.from = from; this.month = month;
        }
    }

    /**
     * Pure (0.3.0.0 B3 fix): whether the hold keeps the room today: from the roll-over after it was set (by the game's month
     * when both are known, else by the day; half a day of slack on a float clock), until it lapses.
     */
    static boolean holdApplies(Hold k, int month, float now) {
        if (k == null || holdLapsed(k, now)) return false;
        if (k.month >= 0 && month >= 0) return month != k.month;
        return now + 0.5f >= k.from;
    }

    /** Pure (0.3.0.0 B3 fix): a hold lapses UPKEEP_HOLD_DAYS after the roll-over it starts on (or on a clock gone back: an earlier save). */
    static boolean holdLapsed(Hold k, float now) { return now < k.set || now > k.from + UPKEEP_HOLD_DAYS; }

    // ---------------- who's in charge ----------------

    /**
     * Whether the planner starts things: not with the hidden legacyPlanner switch, and not once it stopped for the session
     * after three failed days (CAStep); then the 0.2.45 build pass and each module's own spending take over again.
     */
    public static boolean inCharge() {
        try {
            CASettings s = CAData.settings();
            if (s == null || s.legacyPlanner) return false;
        } catch (Throwable t) { return false; }
        return !CAStep.broken("planner") && !CAStep.broken("planner actions");   // 0.3.6.9: the actions are their own step
    }

    /** Marks a wake-up: "finish:<market>", "slot:<market>", "threat:<market>" for one colony; "month", "tier" for all. */
    public static void wake(String event) {
        if (event == null) return;
        int i = event.indexOf(':');
        wakes.add(i < 0 ? ALL : event.substring(i + 1));
    }

    // ---------------- the pure part: money, upkeep and ordering ----------------

    /** The money and room one pass works with. Plain numbers: live() reads them from the game, the checks set them by hand. */
    static final class Pool {
        /** Credits on hand, the credit reserve, what's left of the month's budget with savings, and a month's new budget. */
        float credits, reserve, budget, monthly;
        /** Credits over this are surplus (the surplus line or the reserve, whichever is higher, plus committed production); MAX: none. */
        float surplusLine = Float.MAX_VALUE;
        /** New upkeep (net risk) added this month. */
        float upkeepAdded;
        /** Story points on hand. */
        int storyPoints;
        /** Today, days left in the month, and the stability floor. */
        float now, daysLeft = 30f, floor = CATuning.MIN_STABILITY;
        /** 0.3.0.0 (B3 fix): the game's month (CASettings.month), for the upkeep hold; -1: unknown (the checks count days). */
        int month = -1;
        /** Per colony: stability now, free industry slots (no entry: no limit). */
        final Map<String, Float> stability = new HashMap<String, Float>();
        final Map<String, Integer> slots = new HashMap<String, Integer>();
        /** Colonies with a new building under way, buildings ("market|id") busy, one-per-empire flags taken this pass. */
        final Set<String> busyQueue = new HashSet<String>(), busyBuildings = new HashSet<String>(), onceTaken = new HashSet<String>();
        /** 0.3.6.7: per colony, room for more new buildings at once (no entry: 1, the game's rule); at 0 the colony is in busyQueue. */
        final Map<String, Integer> buildRoom = new HashMap<String, Integer>();
        Earmark earmark;
        Hold hold;
        /** 0.3.17.7: the plan step saved up for (keepsWorld), or null. */
        WorldSave world;

        float surplus() { return surplusLine >= Float.MAX_VALUE / 2f ? 0f : Math.max(0f, credits - surplusLine); }

        float spendable() { return Math.max(0f, credits - reserve); }

        /** What this action may spend now: budget and surplus as it draws on them, never into the reserve (0.2.45.1's avail). */
        float room(CAAction a) {
            if (a.wholePurse) return spendable();   // 0.3.80.0: a building you queued
            float b = a.fromBudget ? Math.max(0f, Math.min(budget, spendable())) : 0f;
            float s = a.fromSurplus ? surplus() : 0f;
            return Math.min(spendable(), b + s);
        }

        /** Books a start: credits, the month's budget (the whole price, or only the fee), upkeep, story points and what it ties up. */
        void spend(CAAction a) {
            float total = a.total();
            credits -= total;
            budget -= a.chargeAll ? total : Math.max(0f, a.fee);
            upkeepAdded += a.netUpkeep();
            storyPoints -= Math.max(0, a.storyPoints);
            String m = a.marketId;
            if (a.usesQueue && m != null) {   // 0.3.6.7: a colony with room for 2 or 3 at once (story mode) takes another new building
                Integer r = buildRoom.get(m);
                int left = (r == null ? 1 : r) - 1;
                buildRoom.put(m, left);
                if (left <= 0) busyQueue.add(m);
            }
            if (a.building != null) busyBuildings.add(m + "|" + a.building);
            if (a.once != null) onceTaken.add(a.once);
            if (a.usesSlot && m != null && slots.containsKey(m)) slots.put(m, slots.get(m) - 1);
            if (a.stabilityDelta < 0f && m != null && stability.containsKey(m)) stability.put(m, stability.get(m) + a.stabilityDelta);
        }
    }

    /** What a pass did: what started, what was proposed, and every action with why it didn't start. */
    static final class Result {
        final List<CAAction> all = new ArrayList<CAAction>(), started = new ArrayList<CAAction>(), proposed = new ArrayList<CAAction>();
        Earmark earmarkSet;
        Hold holdSet;
        /** plan 2026-11-30 (change 2d): a re-score may wait for a pass task; the colony the sweep stopped for (null: none). */
        boolean defer;
        MarketAPI needs;
        String needsId;

        int count(String reasonKind) {
            int n = 0;
            for (CAAction a : all) if (reasonKind.equals(a.reasonKind)) n++;
            return n;
        }
    }

    /** What execute needs from the game; the checks use PURE (or their own). */
    interface Hooks {
        /** Starts it; null on success, else why not. */
        String start(CAAction a);
        /** Re-scores a stale action in place; false drops it. */
        boolean rescore(CAAction a);
        /** After a start, with the pool already booked: the live hooks read the real numbers back. */
        void after(CAAction a, Pool p);
        /** Proposes it for your approval. */
        void propose(CAAction a, String why);
        /** plan 2026-11-30 (change 2d): the colony whose fresh evaluation rescore(a) would make now, or null when it needs none. */
        default MarketAPI needs(CAAction a) { return null; }
    }

    static final Hooks PURE = new Hooks() {
        public String start(CAAction a) { return a.starter != null ? a.starter.start(a) : null; }
        public boolean rescore(CAAction a) { return a.rescore == null || a.rescore.rescore(a); }
        public void after(CAAction a, Pool p) { }
        public void propose(CAAction a, String why) { }
    };

    /** Pure: the upkeep the new-upkeep cap counts, what the building doesn't cover itself at its confidence (02 section 3). */
    static float netRisk(float upkeep, float gross, float confidence) {
        if (upkeep <= 0f) return 0f;
        float covered = Math.max(0f, Math.min(1f, confidence)) * Math.max(0f, gross);
        return Math.max(0f, upkeep - covered);
    }

    /**
     * Pure: new upkeep (net risk) fits this month: within the cap less what's kept for another waiting pick; or, for a pick
     * whose upkeep alone is over the whole cap, as the month's first new upkeep when nothing is kept for another (0.2.45 only
     * let plan steps do that, and it waited a month at most only if nothing else came first).
     */
    static boolean upkeepFits(float added, float net, float cap, float heldForOther) { return upkeepFits(added, net, cap, heldForOther, true); }

    /**
     * Pure: as above; allowBig false (0.3.0.0 B3 fix): no month's-first route over the whole cap. Only the build engine's picks
     * that pay get it (bigStep): 0.2.45.1 never started a rule-only or module action over the cap (an endgame Research Facility
     * at 40,000 a month against the 20,000 floor would otherwise go up the first pass of every month).
     */
    static boolean upkeepFits(float added, float net, float cap, float heldForOther, boolean allowBig) {
        if (net <= 0f) return true;
        float held = Math.max(0f, heldForOther);
        if (added + net <= cap - held) return true;
        return allowBig && net > cap && added <= 0f && held <= 0f;
    }

    /** 0.3.0.0 (B3 fix): may be the month's first new upkeep over the whole cap: the build engine's picks that pay. */
    static boolean bigStep(CAAction a) { return a.order > 0 || !ruleOnly(a) && CAAction.SOURCE_BUILD.equals(a.source); }   // 0.3.80.0: a step of your sequence too

    /** 0.3.0.0 (B3 fix): its net upkeep can fit in some month: within the whole cap, or as the month's first (bigStep). */
    static boolean canFit(CAAction a, float net) { return net <= 0f || net <= a.upkeepCap || bigStep(a); }

    /** Pure: months of budget until `total` is affordable from `room` (0 now; infinite with no budget coming). */
    static float monthsToAfford(float total, float room, float monthly) {
        if (total <= room) return 0f;
        if (monthly <= 0f) return Float.POSITIVE_INFINITY;
        return (float) Math.ceil((total - room) / monthly);
    }

    /** Pure (0.3.0.0 B3 fix): short of money with no date: more than six months of budget off, or none coming (CAAction.openWait). */
    static boolean openWait(float total, float room, float monthly) {
        return total > room && monthsToAfford(total, room, monthly) > EARMARK_MAX_MONTHS;
    }

    /** Pure: days until a pick waiting for money can start (the next month rolls over in daysLeft); LONG_BUILD_DAYS when unknown. */
    static float readyIn(float total, float room, float monthly, float daysLeft) {
        float months = monthsToAfford(total, room, monthly);
        if (months <= 0f) return 0f;
        if (Float.isInfinite(months) || months > EARMARK_MAX_MONTHS) return LONG_BUILD_DAYS;
        return Math.max(1f, daysLeft) + (months - 1f) * 30f;
    }

    /**
     * Pure: whether starting this action keeps the earmarked pick's savings date (02 section 5): after its price comes off
     * the credits and its charge off the month's budget (the whole price, or only the fee), what the saved-up-for pick could
     * draw on, plus the budget still to come by its date, must still cover it. True for the earmarked pick itself, with no
     * earmark, or for an action that costs nothing.
     */
    static boolean keepsDate(Pool p, CAAction a) {
        Earmark e = p.earmark;
        if (e != null && e.key.equals(a.key())) return true;
        float total = a.total();
        return keepsDate(p, total, a.chargeAll ? total : Math.max(0f, a.fee));   // 0.3.17.7: and the plan step saved up for (keepsWorld)
    }

    /**
     * Pure: the same for spending outside the pass (setAside): `total` off the credits, `charge` off the month's budget.
     * 0.3.0.0 (B3 fix): the budget still to come is one month's per roll-over left before the date (arrivals), not the months
     * to the date rounded up, which counted one roll-over too many all month long after an earmark set mid-month.
     */
    static boolean keepsDate(Pool p, float total, float charge) {
        if (!keepsWorld(p, total)) return false;   // 0.3.17.7
        Earmark e = p.earmark;
        if (e == null || total <= 0f) return true;
        float credits = p.credits - total, budget = p.budget - Math.max(0f, charge);
        float spendable = Math.max(0f, credits - p.reserve);
        float b = Math.max(0f, Math.min(budget, spendable));
        float s = e.surplus && p.surplusLine < Float.MAX_VALUE / 2f ? Math.max(0f, credits - p.surplusLine) : 0f;
        float room = Math.min(spendable, b + s);
        return room + arrivals(e.due, p.now, p.daysLeft) * Math.max(0f, p.monthly) >= e.total;
    }

    /**
     * Pure (0.3.0.0 B3 fix): month roll-overs from now up to and including `due`: the next is daysLeft away, then one every
     * 30 days. Half a day of slack: the clock is a float and the daily pass doesn't run on the day's first tick.
     */
    static float arrivals(float due, float now, float daysLeft) {
        float next = now + Math.max(1f, daysLeft), slack = 0.5f;
        if (due + slack < next) return 0f;
        return 1f + (float) Math.floor((due + slack - next) / 30f);
    }

    /** Ranked only by the rule you set: no positive NPV of its own. */
    static boolean ruleOnly(CAAction a) { return a.byRule && a.order == 0 && !(a.value() > 0f); }   // 0.3.0.9: a NaN NPV counts as none (CAAction.value)

    /**
     * 0.3.2.0 (M2): a floor action (CAAction.floorFirst) ranks ahead of the rest. While a pass has one, emergencies (a siege's
     * defenses) rank ahead of it: set by execute for the length of one sort, so a pass with no floor action sorts as 0.3.1.0.
     */
    static boolean floorPass = false;

    /** 0.3.80.0: the rank group of your sequence's steps and queued buildings: after emergencies, ahead of floor actions. */
    static final int SEQUENCE_RANK = -1;

    /** 0.3.2.0: the rank group: 0 an emergency in a floor pass, 1 a floor action, 2 the rest, 3 rule-only. 0.3.80.0: SEQUENCE_RANK (groupOrder). */
    static int rankGroup(CAAction a) {
        if (ruleOnly(a)) return 3;
        if (a.emergency && floorPass) return 0;
        if (a.order > 0) return SEQUENCE_RANK;
        return a.floorFirst ? 1 : 2;
    }

    /** Pure (0.3.80.0): where a rank group goes: emergencies, the sequence, floor actions, the rest, rule-only. */
    static int groupOrder(int g) { return g == 0 ? 0 : g == SEQUENCE_RANK ? 1 : g + 1; }

    /** Across colonies: NPV per credit, rule-only actions last (stable for ties, so a module's own order stands). 0.3.2.0: floor actions first, by floor value per credit. */
    static final Comparator<CAAction> RANK = new Comparator<CAAction>() {
        public int compare(CAAction x, CAAction y) {
            int gx = rankGroup(x), gy = rankGroup(y);
            if (gx != gy) return groupOrder(gx) < groupOrder(gy) ? -1 : 1;
            if (gx == SEQUENCE_RANK) { int o = Integer.compare(x.order, y.order); return o != 0 ? o : Float.compare(x.total(), y.total()); }   // 0.3.80.0: your order, then the cheapest
            if (gx == 3) return 0;
            if (gx == 1) { int f = Float.compare(y.floorPerCredit(), x.floorPerCredit()); if (f != 0) return f; }
            int c = Float.compare(y.perCredit(), x.perCredit());
            return c != 0 ? c : Float.compare(y.value(), x.value());   // 0.3.0.9: a NaN NPV as 0 (CAAction.value)
        }
    };

    /** A colony's construction queue: NPV per construction day (Smith's rule), rule-only actions last. 0.3.2.0: floor actions head the queue. */
    static final Comparator<CAAction> QUEUE = new Comparator<CAAction>() {
        public int compare(CAAction x, CAAction y) {
            boolean rx = ruleOnly(x), ry = ruleOnly(y);
            if (rx != ry) return rx ? 1 : -1;
            if (rx) return 0;
            if (x.order != y.order) return x.order == 0 ? 1 : y.order == 0 ? -1 : Integer.compare(x.order, y.order);   // 0.3.80.0: your sequence first, in its order
            if (x.floorFirst != y.floorFirst) return x.floorFirst ? -1 : 1;
            int c = Float.compare(y.perDay(), x.perDay());
            return c != 0 ? c : Float.compare(y.value(), x.value());   // 0.3.0.9: a NaN NPV as 0 (CAAction.value)
        }
    };

    /** The scaffold's form: one pool of money and a month's upkeep room, nothing else limited (for quick checks). */
    static List<CAAction> execute(List<CAAction> all, float pool, float upkeepRoom) {
        Pool p = new Pool();
        p.credits = pool; p.budget = pool;
        for (CAAction a : all) if (a != null && a.upkeepCap <= 0f) a.upkeepCap = upkeepRoom;
        return execute(all, p, PURE).started;
    }

    static final int NOT_YET = 0, MOVED = 1, RESTART = 2, STARTED = 3;
    /** plan 2026-11-30 (change 2d): consider() stopped before a re-score that needs a colony's fresh evaluation (Result.needs). */
    static final int NEEDS = 4;

    /**
     * plan 2026-11-30 (change 2d): one execute under way: what the sweeps keep between them, so a sweep can stop for a
     * colony's fresh evaluation (a pass task of its own) and go on afterwards with the same actions, pool, gate and marks.
     */
    static final class Sweep {
        final Pool pool; final Hooks h;
        final Result res = new Result();
        final List<CAAction> alive = new ArrayList<CAAction>();
        final Map<String, Float> gate = new HashMap<String, Float>();
        final Set<String> proposedAt = new HashSet<String>();
        /** floorPass for this execute (0.3.2.0), and the sweep guard's count. */
        boolean floor;
        int guard = 0;
        /**
         * Where a stopped sweep goes on (review): it stopped inside a loop over the actions (mid) at index `at`, with that
         * loop's own flag (again: an action was marked earlier in the loop, so another loop follows).
         */
        boolean mid = false, again = true;
        int at = 0;
        Sweep(Pool pool, Hooks h) { this.pool = pool; this.h = h == null ? PURE : h; }
    }

    /** Pure: the index a sweep's loop over the actions begins at: the action it stopped at when it stopped inside a loop, else the first. */
    static int resumeAt(boolean mid, int at) { return mid ? Math.max(0, at) : 0; }

    /** What stays in a stopped sweep (drop). */
    interface Keeps { boolean keep(CAAction a); }

    /**
     * Pure (plan 2026-11-30, change 2d, review): takes out of a stopped sweep every action not yet started that `k` turns
     * down, also from the result's list, as if it had never been offered. The resume index moves with the actions taken
     * out ahead of it; when the action the sweep stopped at leaves, the sweep goes on with the one after it. Returns how
     * many left the sweep's ranked list.
     */
    static int drop(Sweep w, Keeps k) {
        int n = 0;
        for (int i = w.alive.size() - 1; i >= 0; i--) {
            CAAction a = w.alive.get(i);
            if (a.started || k.keep(a)) continue;
            w.alive.remove(i);
            if (i < w.at) w.at--;
            n++;
        }
        for (Iterator<CAAction> it = w.res.all.iterator(); it.hasNext(); ) { CAAction a = it.next(); if (!a.started && !k.keep(a)) it.remove(); }
        return n;
    }

    /**
     * Pure: ranks the actions, starts what fits, and marks why the rest didn't (CAAction.reasonKind). The pool is booked as
     * things start (the live hooks read the game's numbers back after each); its earmark and hold carry the saving-up state
     * between passes. Never throws for one action: a starter that throws is that action's failure.
     */
    static Result execute(List<CAAction> all, Pool pool, Hooks h) {
        Sweep w = sweepStart(all, pool, h, false);
        sweep(w);   // nothing is deferred, so one sweep finishes it
        return w.res;
    }

    /** The start of an execute: every action reset and checked, the earmark and hold validated, the rest ranked. defer: a re-score may wait for a pass task (sweep). */
    static Sweep sweepStart(List<CAAction> all, Pool pool, Hooks h, boolean defer) {
        Sweep w = new Sweep(pool, h);
        w.res.defer = defer;
        for (CAAction a : all) if (a != null && (a.floorFirst || a.order > 0)) w.floor = true;   // 0.3.2.0: emergencies rank ahead of floor actions
        boolean was = floorPass;
        floorPass = w.floor;
        try {
            Result res = w.res;
            List<CAAction> alive = w.alive;
            for (CAAction a : all) {
                if (a == null) continue;
                res.all.add(a);
                a.started = false; a.dropped = false; a.passed = false; a.reason = null; a.reasonKind = null; a.failWaits = false; a.openWait = false;
                if (!a.worthwhile()) { mark(a, true, CAAction.WORTHLESS, "doesn't pay back its price within the horizon"); continue; }
                if (a.tombstone > 0f) { mark(a, true, CAAction.TOMBSTONE, "was taken down here; not built again for " + Math.round(a.tombstone) + " more days"); continue; }
                // 0.3.0.0 (B3 fix): you rejected it here: not proposed or started again till the rejection's 180 days are up
                if (a.rejected > 0f) { mark(a, true, CAAction.REJECTED, "you turned it down; not proposed again for " + Math.max(1, Math.round(a.rejected)) + " more days"); continue; }
                alive.add(a);
            }
            validate(pool, alive);
            Collections.sort(alive, RANK);
        } finally { floorPass = was; }
        return w;
    }

    /**
     * Sweeps until every action is started, marked or dropped (true). With res.defer it stops (false, res.needs) when the
     * next action to start is stale and its colony has no fresh evaluation yet: the caller makes that evaluation and calls
     * sweep again. Nothing is changed on that action before the stop. The next call goes on inside the same loop over the
     * actions, at the action it stopped at (resumeAt), with the loop's flag as it was, so the starts and marks are the
     * ones a single sweep makes. A sweep that began again at the first action could start an action that became its
     * queue's head earlier in that loop, ahead of the re-score; one sweep re-scores first, sorts, then takes both.
     */
    static boolean sweep(Sweep w) {
        Pool pool = w.pool; Hooks h = w.h; Result res = w.res;
        List<CAAction> alive = w.alive;
        boolean was = floorPass;
        floorPass = w.floor;
        try {
            res.needs = null; res.needsId = null;
            // every loop marks, starts or re-scores one action at least; the guard only stops a bug looping. A sweep that
            // stopped inside a loop (mid) goes on in that loop: no new loop is counted or begun for it
            while (w.mid || (w.again && w.guard++ < 20000)) {
                int from = resumeAt(w.mid, w.at);
                if (!w.mid) w.again = false;
                w.mid = false;
                for (int i = from; i < alive.size(); i++) {
                    CAAction a = alive.get(i);
                    if (a.started || a.dropped || a.passed) continue;
                    int r = consider(a, alive, pool, h, w.gate, w.proposedAt, res);
                    if (r == NOT_YET) continue;
                    if (r == NEEDS) { w.at = i; w.mid = true; return false; }
                    if (r == MOVED) { w.again = true; continue; }
                    if (r == STARTED && a.followUp != null) {
                        List<CAAction> more = null;
                        try { more = a.followUp.next(a); } catch (Throwable t) { more = null; }
                        if (more != null) for (CAAction x : more) {
                            if (x == null) continue;
                            res.all.add(x);
                            if (!x.worthwhile()) { mark(x, true, CAAction.WORTHLESS, "doesn't pay back its price within the horizon"); continue; }
                            alive.add(x);
                        }
                    }
                    Collections.sort(alive, RANK);
                    w.again = true;
                    break;
                }
            }
            // the saved-up-for pick keeps its earmark only while it waits for money or upkeep room; the same for the upkeep hold.
            // 0.3.0.0 (B3 fix): a big step waits for both (upkeep is tested first), and an earmarked pick held back by the upkeep
            // room kept for another still waits its turn, so neither loses what's kept for it
            // 0.3.0.0 (B3 fix): also while the pick only waits for its colony's queue (QUEUE, or not offered while that colony
            // builds): a short build the gate let go first there dropped it the next day, and cheap picks spent its savings
            if (pool.earmark != null) {
                CAAction e = find(alive, pool.earmark.key);
                if (e == null ? !queueBusy(pool, pool.earmark.queue, pool.earmark.market) : !waits(e, true)) pool.earmark = null;
            }
            if (pool.hold != null) {
                CAAction e = find(alive, pool.hold.key);
                if (e == null ? !queueBusy(pool, pool.hold.queue, pool.hold.market) : !waits(e, false)) pool.hold = null;
            }
            return true;
        } finally { floorPass = was; }
    }

    /**
     * 0.3.0.0 (B3 fix): the pick still waits for money or upkeep room it can get (orHeld: or for the upkeep room kept for
     * another), or only for its own colony's queue (QUEUE: a build under way there, which the gate lets go first only when it
     * finishes before the pick could start).
     */
    static boolean waits(CAAction a, boolean orHeld) {
        String k = a.reasonKind;
        if (CAAction.MONEY.equals(k) || CAAction.QUEUE.equals(k)) return true;
        if (CAAction.UPKEEP.equals(k)) return canFit(a, a.netUpkeep());   // over a cap it can never fit (a module's, or the cap fell): nothing to keep
        return orHeld && CAAction.HELD.equals(k);
    }

    /** 0.3.0.0 (B3 fix): a new build's colony has a new building under way (its look then doesn't offer the pick at all). */
    static boolean queueBusy(Pool pool, boolean queue, String market) { return queue && market != null && pool.busyQueue.contains(market); }

    /**
     * The earmark and hold from earlier passes: only while their pick is still offered (or, for a new build, its colony's
     * queue is busy) and not too old; a late date is set again. 0.3.0.0 (B3 fix): the earmark lapses a month after its first
     * date (lapse), not EARMARK_DAYS after it was set; the hold UPKEEP_HOLD_DAYS after the roll-over it starts on.
     */
    static void validate(Pool pool, List<CAAction> alive) {
        if (pool.earmark != null) {
            Earmark e = pool.earmark;
            CAAction a = find(alive, e.key);
            if (pool.now < e.set || pool.now > e.lapse || (a == null && !queueBusy(pool, e.queue, e.market))) pool.earmark = null;
            else if (a != null) {   // not offered while its colony builds: kept as it was
                e.total = a.total();   // its price as scored today
                if (pool.now >= e.due) {   // the budget came in slower than planned: a new date, or none
                    float room = pool.room(a), months = monthsToAfford(e.total, room, pool.monthly);
                    if (months > EARMARK_MAX_MONTHS) pool.earmark = null;
                    else e.due = pool.now + readyIn(e.total, room, pool.monthly, pool.daysLeft);   // 0.3.0.0 (B3 fix): on the roll-over that brings it in
                }
            }
        }
        if (pool.hold != null) {
            Hold k = pool.hold;
            CAAction a = find(alive, k.key);
            if (holdLapsed(k, pool.now) || (a == null && !queueBusy(pool, k.queue, k.market))) pool.hold = null;
            else if (a != null) k.net = a.netUpkeep();
        }
    }

    /** One action's turn: NOT_YET (not its queue's turn), MOVED (marked; something else may now go), RESTART (re-scored), STARTED. */
    static int consider(CAAction a, List<CAAction> alive, Pool pool, Hooks h, Map<String, Float> gate, Set<String> proposedAt, Result res) {
        String m = a.marketId;
        if (a.usesQueue) {
            if (m != null && pool.busyQueue.contains(m)) { mark(a, false, CAAction.QUEUE, "a new building is already under construction here"); return MOVED; }
            if (head(m, alive) != a) return NOT_YET;
            Float g = m == null ? null : gate.get(m);
            if (g != null && a.days > g) {
                mark(a, false, CAAction.GATE, "a better pick goes through this colony's construction queue first (" + Math.round(a.days) + " days of building)");
                return MOVED;
            }
        }
        if (a.once != null && pool.onceTaken.contains(a.once)) { mark(a, true, CAAction.ONCE, "another " + a.once + " started this pass"); return MOVED; }
        if (a.building != null && pool.busyBuildings.contains(m + "|" + a.building)) { mark(a, true, CAAction.BUILDING, "that building is busy"); return MOVED; }
        if (a.usesSlot && m != null) {
            Integer f = pool.slots.get(m);
            if (f != null && f <= 0) { mark(a, false, CAAction.SLOT, "no free industry slot"); return MOVED; }
            // 0.3.0.0 (B3 fix): a better new build waiting here keeps its slot: the gate looked only at construction days, so a
            // lesser industry that finished before it took the colony's last slot and it never started
            CAAction by = f == null ? null : keptSlot(a, alive, f);
            if (by != null) { mark(a, false, CAAction.SLOT, "the free industry slot is kept for " + by.label()); return MOVED; }
        }
        if (a.stabilityDelta < 0f && m != null) {
            Float st = pool.stability.get(m);
            if (st != null && !CAStability.canLose(st, a.stabilityDelta, 0f, pool.floor)) {
                mark(a, false, CAAction.STABILITY, "stability " + Math.round(st) + " would go to " + Math.round(st + a.stabilityDelta) + ", under Autopilot's floor of "
                        + Math.round(pool.floor));
                if (a.usesQueue) narrow(gate, m, LONG_BUILD_DAYS);   // 0.3.0.0 (B3 fix): a better new build waits for stability: no long build takes its queue meanwhile
                return MOVED;
            }
            // 0.3.0.0 (B3 fix): nor the stability room a better new build waiting here needs (the same gap as its slot)
            float keep = 0f;
            CAAction by = null;
            for (CAAction w : alive) if (w != a && w.stabilityDelta < 0f && m.equals(w.marketId) && keeps(w) && !CAAction.STABILITY.equals(w.reasonKind)) { keep -= w.stabilityDelta; by = w; }
            if (st != null && by != null && !CAStability.canLose(st - keep, a.stabilityDelta, 0f, pool.floor)) {
                mark(a, false, CAAction.STABILITY, KEPT_STABILITY + by.label());
                if (a.usesQueue) narrow(gate, m, LONG_BUILD_DAYS);
                return MOVED;
            }
        }
        if (a.storyPoints > 0 && a.storyPoints > pool.storyPoints) { mark(a, false, CAAction.STORY, "needs " + a.storyPoints + " story points"); return MOVED; }
        if (a.approveOnly || a.approval != null) {
            String why = a.approveOnly ? APPROVE_MODE : a.approval;
            if (a.fresh && m != null && proposedAt.add(m)) {
                h.propose(a, why);
                res.proposed.add(a);
                mark(a, false, CAAction.PROPOSED, why);
            } else mark(a, false, CAAction.APPROVAL, why);
            // a better new building waits for you: no long build takes its queue meanwhile (DECISIONS 19)
            if (a.usesQueue && !a.approveOnly) narrow(gate, m, LONG_BUILD_DAYS);
            return MOVED;
        }
        // upkeep: net risk against the cap, less what's kept for another waiting pick. 0.3.0.0 (B3 fix): only the build
        // engine's picks that pay may be the month's first over the whole cap (bigStep); a step short of both upkeep room and
        // money is still saved up for, and gets the room kept once the next roll-over covers its price
        // 0.3.0.0 (B3 fix): the hold keeps the room from the roll-over after it was set (holdApplies), and a siege's defenses
        // (emergency) never wait for it, as in 0.2.45.1
        float net = a.netUpkeep();
        boolean big = bigStep(a);
        float heldForOther = !a.emergency && !(a.order > 0 && pool.hold != null && !pool.hold.seq) && pool.hold != null && !pool.hold.key.equals(a.key()) && holdApplies(pool.hold, pool.month, pool.now) ? pool.hold.net : 0f;
        if (!upkeepFits(pool.upkeepAdded, net, a.upkeepCap, heldForOther, big)) {
            boolean real = !upkeepFits(pool.upkeepAdded, net, a.upkeepCap, 0f, big);
            if (real) {
                float total = a.total(), room = pool.room(a);
                boolean fits = canFit(a, net);
                a.openWait = openWait(total, room, pool.monthly);
                if (total > room) earmarkFor(a, pool, res, total, room, fits);
                if (fits) holdFor(a, pool, res, net);
                float ready = total > room ? Math.max(pool.daysLeft, readyIn(total, room, pool.monthly, pool.daysLeft)) : pool.daysLeft;
                if (!fits) mark(a, false, CAAction.UPKEEP, "for upkeep room: its " + credits(net) + "/month is over the month's new-upkeep cap (" + credits(a.upkeepCap) + ")");
                else mark(a, false, CAAction.UPKEEP, "for next month's upkeep room (" + credits(net) + " of " + credits(a.upkeepCap) + ")");
                if (a.usesQueue) narrow(gate, m, fits ? ready : LONG_BUILD_DAYS);
            } else {
                mark(a, false, CAAction.HELD, "this month's upkeep room is kept for " + pool.hold.name);
                if (a.usesQueue) narrow(gate, m, LONG_BUILD_DAYS);
            }
            return MOVED;
        }
        // money: what it may draw on, less what the earmark keeps for the pick that's saved up for
        float total = a.total();
        if (total > 0f) {
            float room = pool.room(a);
            if (total > room) {
                a.openWait = openWait(total, room, pool.monthly);
                earmarkFor(a, pool, res, total, room, true);
                if (big && net > a.upkeepCap) holdFor(a, pool, res, net);   // 0.3.0.0 (B3 fix): the month's first route stays open for it on the roll-over it can pay
                mark(a, false, CAAction.MONEY, "for " + (a.fromBudget ? "budget" : "surplus credits") + " (" + credits(total) + ", " + credits(room) + " left; saving up)");
                if (a.usesQueue) narrow(gate, m, readyIn(total, room, pool.monthly, pool.daysLeft));
                return MOVED;
            }
            if (a.order > 0 && pool.earmark != null && !pool.earmark.seq) pool.earmark = null;   // 0.3.80.0: a step of your sequence goes before a pick that's saved up for
            if (!a.emergency && !a.wholePurse && !keepsDate(pool, a)) {   // 0.3.0.0 (B3 fix): a siege's defenses go as in 0.2.45.1
                mark(a, false, CAAction.HELD, "credits are set aside for " + heldFor(pool, total));   // 0.3.18.3: the plan step saved up for, with no earmark
                if (a.usesQueue) narrow(gate, m, LONG_BUILD_DAYS);   // it goes once the saved-up-for pick has: no long build takes its queue meanwhile
                return MOVED;
            }
        }
        // it would start: re-score it first if something started since it was scored
        if (a.stale) {
            // plan 2026-11-30 (change 2d): in a daily pass the colony's fresh evaluation is a task of its own (finish, go).
            // Nothing on the action changes before the stop, so the sweep that goes on from here re-scores it as before
            if (res.defer) {
                MarketAPI need;
                try { need = h.needs(a); } catch (Throwable t) { need = null; }
                if (need != null) { res.needs = need; res.needsId = a.marketId; return NEEDS; }
            }
            a.stale = false;
            boolean ok;
            try { ok = h.rescore(a); } catch (Throwable t) { ok = false; }
            if (!ok) { mark(a, true, CAAction.RESCORE, "no longer offered once scored again"); return MOVED; }
            if (!a.worthwhile()) { mark(a, true, CAAction.WORTHLESS, "doesn't pay back its price once scored again"); return MOVED; }
            // 0.3.8.8: the fresh numbers carry the removal mark and your rejection as they are now (copyNumbers), as run() reads them
            if (a.tombstone > 0f) { mark(a, true, CAAction.TOMBSTONE, "was taken down here; not built again for " + Math.round(a.tombstone) + " more days"); return MOVED; }
            if (a.rejected > 0f) { mark(a, true, CAAction.REJECTED, "you turned it down; not proposed again for " + Math.max(1, Math.round(a.rejected)) + " more days"); return MOVED; }
            return RESTART;
        }
        String err;
        try { err = h.start(a); } catch (Throwable t) { err = "failed: " + t.getClass().getSimpleName(); }
        if (err != null) {
            mark(a, false, CAAction.FAILED, err);
            // 0.3.0.0 (B3 fix): a better new build that failed for now (the endgame's income floor, credits, stability) still
            // waits: no long build takes its queue meanwhile (DECISIONS 19)
            if (a.usesQueue && a.failWaits) narrow(gate, m, LONG_BUILD_DAYS);
            return MOVED;
        }
        a.started = true;
        res.started.add(a);
        pool.spend(a);
        try { h.after(a, pool); } catch (Throwable ignored) { }
        boolean freed = false;
        if (pool.earmark != null && pool.earmark.key.equals(a.key())) { pool.earmark = null; freed = true; }
        if (pool.hold != null && pool.hold.key.equals(a.key())) { pool.hold = null; freed = true; }
        affect(a, alive, freed);
        return STARTED;
    }

    /**
     * Saves up for a pick that waits for money, when nothing else is saved up for yet: it pays, draws on the budget (which
     * comes in monthly), its upkeep can fit in some month, and six months of budget cover it. 0.3.0.0 (B3 fix): its date is
     * the month roll-over that brings the money in (readyIn), as keepsDate counts it, not "now + months x 30".
     */
    static void earmarkFor(CAAction a, Pool pool, Result res, float total, float room, boolean fits) {
        // 0.3.2.0 (M2): the first waiting floor producer takes the earmark from a pick that isn't one
        boolean takeOver = pool.earmark != null && a.floorFirst && !pool.earmark.floor && !pool.earmark.seq && !pool.earmark.key.equals(a.key());
        if (pool.earmark != null && a.order > 0 && !pool.earmark.seq) takeOver = true;   // 0.3.80.0: your sequence's first waiting step takes it
        if ((pool.earmark != null && !takeOver) || !fits || ruleOnly(a) || !(a.value() > 0f || a.order > 0) || !a.fromBudget || a.emergency) return;   // 0.3.0.0 (B3 fix): never for a siege's defense; 0.3.0.9: nor a NaN NPV
        if (monthsToAfford(total, room, pool.monthly) > EARMARK_MAX_MONTHS) return;
        pool.earmark = new Earmark(a.key(), a.label(), total, pool.now + readyIn(total, room, pool.monthly, pool.daysLeft), pool.now);
        pool.earmark.floor = a.floorFirst;
        pool.earmark.seq = a.order > 0;
        pool.earmark.surplus = a.fromSurplus;
        pool.earmark.what = a.name != null ? a.name : a.id; pool.earmark.place = a.place();
        pool.earmark.market = a.marketId; pool.earmark.queue = a.usesQueue;
        res.earmarkSet = pool.earmark;
    }

    /**
     * Keeps next month's new-upkeep room for a pick that waits for it, when none is kept yet: it pays and its price is
     * covered by the next roll-over. 0.3.0.0 (B3 fix): the first 0.3.0.0 form held it only for a pick it could pay for today, so a
     * big step short of money as well was never held for, and cheap picks took the upkeep room every month.
     */
    static void holdFor(CAAction a, Pool pool, Result res, float net) {
        if (pool.hold != null && !(a.order > 0 && !pool.hold.seq) || ruleOnly(a) || net <= 0f || a.emergency || a.wholePurse) return;   // 0.3.0.0 (B3 fix): never for a siege's defense
        if (a.total() > pool.room(a) + (a.fromBudget ? Math.max(0f, pool.monthly) : 0f)) return;   // it can't start next month either
        // 0.3.0.0 (B3 fix): it keeps the room from the next roll-over on (holdApplies)
        pool.hold = new Hold(a.key(), a.label(), net, pool.now, pool.now + Math.max(1f, pool.daysLeft), pool.month);
        pool.hold.seq = a.order > 0;
        pool.hold.what = a.name != null ? a.name : a.id; pool.hold.place = a.place();
        pool.hold.market = a.marketId; pool.hold.queue = a.usesQueue;
        res.holdSet = pool.hold;
    }

    // 0.3.8.8: total(CAAction) is gone (nothing called it; CAAction.total() is the one)

    /** 0.3.0.0 (B3 fix): the reason line of an action held back by the stability room a better new build at its colony needs. */
    static final String KEPT_STABILITY = "stability room is kept for ";

    /**
     * 0.3.0.0 (B3 fix): a new build passed over this pass for something it waits for (money, upkeep room it can get, the
     * earmark or the hold, your approval, story points, stability room, a start that failed for now). It's the better
     * pick at its colony (the queue and gate only let a lesser one through after it was marked), so it keeps its industry
     * slot and stability room there (keptSlot, consider), as the gate keeps its construction days.
     */
    static boolean keeps(CAAction h) {
        if (!h.usesQueue || !h.passed || h.started || h.dropped || h.approveOnly) return false;
        String k = h.reasonKind;
        // 0.3.0.0 (B3 fix): money it can't save up in six months has no date: keeping the colony's last slot for it stalled
        // the slot for good (the savings hold six months of budget), where 0.2.45.1 built the next pick
        if (h.openWait && (CAAction.MONEY.equals(k) || CAAction.UPKEEP.equals(k))) return false;
        if (CAAction.MONEY.equals(k) || CAAction.HELD.equals(k) || CAAction.APPROVAL.equals(k) || CAAction.PROPOSED.equals(k)
                || CAAction.STORY.equals(k) || CAAction.STABILITY.equals(k)) return true;
        if (CAAction.UPKEEP.equals(k)) return canFit(h, h.netUpkeep());   // never fits: nothing to keep
        return CAAction.FAILED.equals(k) && h.failWaits;
    }

    /** 0.3.0.0 (B3 fix): the better new build waiting at a's colony that the last of its `free` industry slots is kept for, or null. */
    static CAAction keptSlot(CAAction a, List<CAAction> alive, int free) {
        int n = 0;
        CAAction by = null;
        for (CAAction h : alive) {
            if (h == a || !h.usesSlot || !a.marketId.equals(h.marketId) || !keeps(h)) continue;
            if (a.order > 0 && (h.order == 0 || h.order > a.order)) continue;   // 0.3.80.0: a step isn't held back for a later one or for a pick
            if (a.floorFirst && !h.floorFirst && h.order == 0) continue;   // 0.3.2.0 (M2): a floor producer isn't held back by a slot kept for a pick that isn't one
            n++;
            if (by == null) by = h;
        }
        return n >= free ? by : null;
    }

    /** The colony's queue head: its best waiting new build by NPV per construction day. */
    static CAAction head(String marketId, List<CAAction> alive) {
        CAAction best = null;
        for (CAAction x : alive) {
            if (!x.usesQueue || x.started || x.dropped || x.passed) continue;
            if (marketId == null ? x.marketId != null : !marketId.equals(x.marketId)) continue;
            if (best == null || QUEUE.compare(x, best) < 0) best = x;
        }
        return best;
    }

    static void narrow(Map<String, Float> gate, String m, float days) {
        if (m == null) return;
        Float g = gate.get(m);
        if (g == null || days < g) gate.put(m, days);
    }

    /**
     * After a start: an action with the same one-per-empire flag, or on the same building, is out of the pass; one that shares
     * its colony (stability, slots, the plan) or a good it makes (deficits, the market model's claims) is re-scored before it
     * can start (02 section 14). freed: the earmark or the upkeep hold went, so what it held back gets another look.
     */
    static void affect(CAAction s, List<CAAction> alive, boolean freed) {
        for (CAAction x : alive) {
            if (x == s || x.started || x.dropped) continue;
            if (s.once != null && s.once.equals(x.once)) { mark(x, true, CAAction.ONCE, "another " + s.once + " started this pass"); continue; }
            boolean same = s.marketId != null && s.marketId.equals(x.marketId);
            if (same && s.building != null && s.building.equals(x.building)) { mark(x, true, CAAction.BUILDING, "that building is busy"); continue; }
            if (same && (CAAction.SOURCE_BUILD.equals(s.source) || CAAction.SOURCE_BUILD.equals(x.source) || eq(s.source, x.source))) x.stale = true;
            else if (!x.goods.isEmpty() && !Collections.disjoint(s.goods, x.goods)) x.stale = true;
            if (freed && x.passed && CAAction.HELD.equals(x.reasonKind)) { x.passed = false; x.reason = null; x.reasonKind = null; }
        }
    }

    static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    static CAAction find(List<CAAction> list, String key) {
        if (key == null) return null;
        for (CAAction a : list) if (key.equals(a.key())) return a;
        return null;
    }

    static void mark(CAAction a, boolean drop, String kind, String why) {
        if (drop) a.dropped = true; else a.passed = true;
        a.reasonKind = kind;
        a.reason = why;
    }

    static String credits(float v) {
        try { return Misc.getDGSCredits(v); } catch (Throwable t) { return String.valueOf(Math.round(v)); }
    }

    // ---------------- events (pure) ----------------

    /** Pure: why a colony gets a look today, or null: what's under construction changed, a slot opened, its threat or siege changed. */
    static String event(String sigWas, String sigNow, Integer slotsWas, int slotsNow, String threatWas, String threatNow) {
        if (sigWas != null && !sigWas.equals(sigNow)) return "finish";
        if (slotsWas != null && slotsNow > slotsWas) return "slot";
        if (threatWas != null && !threatWas.equals(threatNow)) return "threat";
        return null;
    }

    /** Pure: a colony looks today when woken, when it has no date, when its date has come, or when the date is further off than any wait (an earlier save). */
    static boolean dueColony(boolean woke, Float next, float now) {
        if (woke || next == null) return true;
        return now >= next || next - now > CAAuto.MAX_WAIT + 1f;
    }

    /**
     * Pure: an empire-wide wake-up (the month, the money tier) doesn't override a rejected proposal's hold: a colony whose
     * next look is further off than any normal wait (CAAuto.reject sets 30 days) keeps it.
     */
    static boolean heldByRejection(Float next, float now, float normalWait) {
        return next != null && next > now && next - now > normalWait + 1f && next - now <= CAAuto.MAX_WAIT + 1f;
    }

    /** Pure: what's under construction or upgrading at a colony, as one string (sorted ids). */
    static String signature(List<String> busy) {
        List<String> l = new ArrayList<String>(busy);
        Collections.sort(l);
        StringBuilder b = new StringBuilder();
        for (String x : l) b.append(x).append(';');
        return b.toString();
    }

    // ---------------- the daily pass ----------------

    public static void run(CAData d, CASettings s) { run(d, s, null); }

    /** 0.3.6.9: one planner pass: what begin() works out once, each colony's look adds to, and finish() starts from. */
    static final class Run {
        CAData d; CASettings s; List<MarketAPI> auto; float now; int today; boolean rich;
        final List<MarketAPI> markets = new ArrayList<MarketAPI>();
        final List<CAAction> all = new ArrayList<CAAction>();
        final Set<String> managed = new HashSet<String>();
        /** plan 2026-11-30 (change 2a): the modules' offers ran as pass tasks of their own (offerTasks), so finish adds none. */
        boolean offered;
        /** plan 2026-11-30: the actions task's own parts in ms (pool, starts), and colonies scored again, for the planner parts line. */
        final Map<String, Float> parts = new LinkedHashMap<String, Float>();
        int rescored;
        /** plan 2026-11-30 (change 3): the empire's parts of the idle colonies' signature, read once a pass on first need (idleSigNow). */
        boolean idleRead;
        /** review: the month ends within two days: colonies on the idle wait look in this pass (monthEnding). */
        boolean monthEnd;
        Map<String, Long> resultSigs;
        long shortSig, storedSig;
        int researched;

        void lap(String name, long t0) {
            Float cur = parts.get(name);
            parts.put(name, (cur == null ? 0f : cur) + (System.nanoTime() - t0) / 1000000f);
        }
    }

    /**
     * Daily from CAAuto (step "planner"). auto: the Auto colonies not under siege (null: worked out here). 0.3.6.9: during
     * the daily pass (CAPass.draining) each colony's look is its own queued task ("planner look") and the actions start in a
     * last task ("planner actions", with its own breaker); called any other way, it all runs at once.
     * plan 2026-11-30 (change 2): in a daily pass the modules' offers are tasks of their own between the looks and the
     * actions (offerTasks), and a colony's fresh evaluation before a start is one too (go). The same actions start.
     */
    public static void run(CAData d, CASettings s, List<MarketAPI> auto) {
        if (!inCharge()) return;
        final Run r = begin(d, s, auto);
        List<Runnable> tasks = new ArrayList<Runnable>();
        for (final MarketAPI m : r.markets) tasks.add(() -> CAStep.guard("planner look", () -> lookColony(r, m)));
        if (CAPass.draining()) tasks.addAll(offerTasks(r));
        tasks.add(() -> CAStep.run("planner actions", () -> finish(r)));   // its own breaker: three failed days stop the planner (inCharge)
        CAPass.next(tasks);
    }

    /** One module's offer (offerTasks). */
    interface Offers { List<CAAction> get() throws Exception; }

    /** One module's offer as a pass task: timed, added to the run's actions; a failure keeps the other modules' offers, as in modules. */
    static Runnable offerTask(final Run r, final String what, final String failed, final Offers o) {
        return () -> {
            long t0 = System.nanoTime();
            try { List<CAAction> l = o.get(); if (l != null) r.all.addAll(l); }
            catch (Throwable t) { CAStep.warn("planner", failed, t); }
            finally { try { CAPerf.record("planner offer: " + what, System.nanoTime() - t0); } catch (Throwable ignored) { } }
        };
    }

    /**
     * plan 2026-11-30 (change 2a to 2c): modules() as pass tasks, in its order and under its tests, each adding to the
     * run's actions. Before surplus terraforming's offer, each Auto colony whose kept plan ran out is planned in a task of
     * its own (2c); before surplus research's offer, a what-if valuation that ran out is made one colony a task (2b,
     * CAResearch.valueInPass). The offers read the game and their own kept answers, never each other, the looks, the
     * wake-ups or the kept offers, so finish gets the actions modules() would give it.
     */
    static List<Runnable> offerTasks(final Run r) {
        final com.fs.starfarer.api.ModManagerAPI mods = Global.getSettings().getModManager();
        List<Runnable> out = new ArrayList<Runnable>();
        out.add(() -> {
            r.offered = true;
            if (r.auto.isEmpty()) return;
            try { CAPass.parts("surplus terraforming plan (colony)", terraformingPlans(r.auto)); }
            catch (Throwable t) { CAStep.warn("planner", "surplus terraforming plans failed", t); }
        });
        out.add(offerTask(r, "surplus terraforming", "surplus terraforming offer failed", () -> r.auto.isEmpty() ? null : terraforming(r.auto)));
        out.add(() -> {
            if (r.auto.isEmpty() || !mods.isModEnabled(CAResearch.MOD)) return;
            try { if (CASurplusResearch.ranks(r.s)) CAResearch.valueInPass(null); }
            catch (Throwable t) { CAStep.warn("planner", "research valuation tasks failed", t); }
        });
        out.add(offerTask(r, "surplus research", "surplus research offer failed",
                () -> r.auto.isEmpty() || !mods.isModEnabled(CAResearch.MOD) ? null : CASurplusResearch.offer(r.auto)));
        out.add(offerTask(r, "tier 4 station", "tier 4 station offer failed", () -> r.auto.isEmpty() ? null : CAStationTier4.offer(r.auto)));   // 0.3.11.3
        out.add(offerTask(r, "ruin restoration", "ruin restoration offer failed",
                () -> r.auto.isEmpty() || !mods.isModEnabled(CARuins.MOD) ? null : CARuins.offer(r.auto)));   // 0.3.10.7
        out.add(offerTask(r, "wonders", "wonders offer failed", () -> mods.isModEnabled(CAResearch.MOD) ? CAWonders.offer() : null));
        out.add(offerTask(r, "stable locations", "stable location offer failed", () -> CAObjectives.offer(r.d, r.s, r.auto)));
        out.add(offerTask(r, "story points", "story point offer failed", () -> CAStory.offer(r.auto)));
        return out;
    }

    /** plan 2026-11-30 (change 2c): surplus terraforming's plans that ran out, one colony a task (Terraforming Made Easy only; this method checks it, as terraforming does). */
    static List<Runnable> terraformingPlans(List<MarketAPI> auto) {
        if (!Global.getSettings().getModManager().isModEnabled("terraformingmadeeasy") || !CACompat.linked("CATerraformSurplus")) return new ArrayList<Runnable>();
        return CATerraformSurplus.planTasks(auto);
    }

    static Run begin(CAData d, CASettings s, List<MarketAPI> auto) {
        Run r = new Run();
        r.d = d; r.s = s;
        r.now = CATime.now();
        r.today = CATime.today();
        r.auto = auto != null ? auto : CAArkship.settled(CASiege.free(CAItems.autoMarkets()));
        r.rich = CASurplus.rich(s);
        r.monthEnd = monthEnding();
        passDay = r.today;   // review: the readers outside the planner count an idle-wait colony's answer on the day of its look (idleNow)
        empireEvents(d, s);
        regen.clear();
        r.markets.addAll(Misc.getPlayerMarkets(false));
        return r;
    }

    /** One colony's part of the pass: its look, or its kept offer re-scored. */
    static void lookColony(Run r, MarketAPI m) {
        CAData d = r.d; CASettings s = r.s; float now = r.now; int today = r.today; boolean rich = r.rich;
        List<CAAction> all = r.all; Set<String> managed = r.managed;
        if (m == null || !m.isPlayerOwned() || CAArkship.travelling(m)) return;   // lost since the pass began; 0.3.81.0: an Arkship on its way
        {
            String id = m.getId();
            try {   // one colony's failure never skips the rest
                CAData.Colony c = d.colony(id);
                if (c.buildout && c.mode != CAData.Mode.AUTO) CABuildout.stop(m, c, "the colony left Auto");
                if (c.mode != CAData.Mode.APPROVE && c.mode != CAData.Mode.AUTO) {
                    offers.remove(id); idle.remove(id);
                    // 0.3.80.0: a building you queued at an Advisor colony is your order (CASequence)
                    if (CASequence.queues(c) && !CAEngine.isOutpost(m) && !CAHypershunt.is(m) && !m.hasTag("market_no_industries_allowed"))
                        all.addAll(CASequence.offer(m, c, s, CASiege.held(m)));
                    return;
                }
                // 0.3.9.6 (B6): an outpost, a Coronal Hypershunt or a no-industries colony never builds: not idle, no offers
                if (CAEngine.isOutpost(m) || CAHypershunt.is(m) || m.hasTag("market_no_industries_allowed")) { offers.remove(id); idle.remove(id); return; }
                managed.add(id);
                boolean siege = CASiege.held(m);
                CASequence.tidy(m, c);
                if (CASequence.any(d, c)) {   // 0.3.80.0: your queue and steps, every day, ahead of the colony's own look
                    all.addAll(CASequence.offer(m, c, s, siege));
                    if (!siege && CASequence.only(d, c)) { offers.remove(id); idle.remove(id); return; }   // Only: no picks of its own
                } else CASequence.WHY.remove(id);
                String ev = colonyEvent(m, c, siege);
                Float next = CAAuto.nextPass.get(id);
                float wait = CAAuto.wait(siege, rich);
                boolean woke = ev != null || wakes.contains(id) || (wakes.contains(ALL) && !heldByRejection(next, now, CAAuto.wait(false, false)));
                Offer kept = offers.get(id);
                if (kept != null && kept.approve != (c.mode == CAData.Mode.APPROVE)) woke = true;   // switched between Approve and Auto: a fresh look
                // plan 2026-11-30 (change 3): a colony whose last look offered nothing waits IDLE_LOOK_DAYS while spending freely;
                // a change in what that look was read from, or a removal mark there running out, brings its look forward
                // review: only a colony whose wait in force is the idle wait (idleWait). One held by a rejection keeps its hold,
                // as in 0.3.40.0. In the passes of the month's last two days every such colony looks, for the month's idle
                // count (monthEnding); that look keeps the colony's own next date
                boolean monthEnd = false;
                // 0.3.46.0: a colony still on the idle wait whose idle flag is gone (an action started there, or it went Off and
                // back to Auto) looks now. The wake-up test used to be skipped for it, and it waited out the 7 days
                if (!woke && rich && !siege && !dueColony(false, next, now) && idleWait(next, idleUntil.get(id))) {
                    if (!Boolean.TRUE.equals(idle.get(id)) || idleWoken(idleSigs.get(id), idleSigNow(r, m), idleWake.get(id), now)) woke = true;
                    else if (r.monthEnd) { woke = true; monthEnd = true; }
                    if (woke) CAPerf.count(CAPerf.LOOKS_WOKEN);
                }
                if (!dueColony(woke, next, now)) {
                    CAPerf.count(CAPerf.LOOKS_SKIPPED);   // plan 2026-11-30: for the pass line
                    Offer o = kept;
                    if (o == null || o.approve || !CATime.fresh(o.day, now, OFFER_DAYS)) return;
                    for (CAAction a : o.list) {   // kept: re-scored before anything starts
                        a.fresh = false;
                        if (o.day < today) a.stale = true;
                        if (CAAction.SOURCE_BUILD.equals(a.source)) a.rejected = CAAuto.rejectedDays(id, a.id, now);   // 0.3.0.0 (B3 fix): rejected since the look
                        all.add(a);
                    }
                    return;
                }
                CAAuto.nextPass.put(id, now + wait);
                CAPerf.count(CAPerf.LOOKS_DUE);
                Offer o = look(m, c, s, now, siege);
                o.day = today;
                offers.put(id, o);
                all.addAll(o.list);
                // plan 2026-11-30 (change 3): nothing worth starting here. What the look was read from is kept for the wake-up
                // test, and while spending freely the next look is IDLE_LOOK_DAYS on. The colony's first such wait of a
                // session is 1 to 7 days by its slot, so the idle colonies' looks fall on different days
                if (Boolean.TRUE.equals(idle.get(id))) {
                    idleSigs.put(id, idleSigNow(r, m));
                    float end = markEnd(id);
                    if (Float.isNaN(end)) idleWake.remove(id); else idleWake.put(id, end);
                    if (lookWait(siege, rich, true) != wait) {
                        float until = monthEnd && next != null && next > now ? next
                                : CATime.staggered("idle look|" + id, now, IDLE_LOOK_DAYS, CATime.slot("idle look", id)) + IDLE_LOOK_DAYS;
                        CAAuto.nextPass.put(id, until);
                        idleUntil.put(id, until);
                    } else idleUntil.remove(id);
                } else { idleSigs.remove(id); idleWake.remove(id); idleUntil.remove(id); }
            } catch (Throwable t) { CAStep.warn("planner", "planner look failed at " + m.getName(), t); }
        }
    }

    /** The day's actions from every colony's look: the modules' own, the money pool, then what starts. */
    static void finish(Run run) {
        CAData d = run.d; CASettings s = run.s; float now = run.now; List<MarketAPI> auto = run.auto;
        List<CAAction> all = run.all; Set<String> managed = run.managed;
        long t0 = System.nanoTime();
        wakes.clear();
        for (Iterator<String> it = offers.keySet().iterator(); it.hasNext(); ) if (!managed.contains(it.next())) it.remove();   // colonies lost or Off
        // 0.3.8.8: the colonies' event and idle records too, so a lost or Off colony's last idle look no longer counts (idleShare)
        for (Map<String, ?> seen : Arrays.<Map<String, ?>>asList(idle, sigs, slotsSeen, threatSeen))
            for (Iterator<String> it = seen.keySet().iterator(); it.hasNext(); ) if (!managed.contains(it.next())) it.remove();
        if (!run.offered) all.addAll(modules(d, s, auto));   // plan 2026-11-30 (change 2a): in a daily pass the offers ran as tasks of their own (offerTasks)
        // 0.3.8.8: the looks ran frames earlier: nothing starts at a colony lost since, or set to Off or Advisor since; one set
        // to Approve since gets proposals only
        for (Iterator<CAAction> it = all.iterator(); it.hasNext(); ) if (!stillManaged(it.next(), d)) it.remove();
        CASequence.filter(all, d);   // 0.3.80.0
        Pool pool = live(d, s, now, all);
        Live hooks = new Live(s);
        hooks.defer = CAPass.draining();   // plan 2026-11-30 (change 2d): in a daily pass a colony's fresh evaluation is a task of its own
        Sweep w = sweepStart(all, pool, hooks, hooks.defer);
        run.lap("pool", t0);
        go(run, w);
    }

    /**
     * plan 2026-11-30 (change 2d): the starts. One sweep outside a daily pass. In one, the sweep stops when the next action
     * to start needs its colony scored again; that evaluation runs as the next task, then this goes on (still the step
     * "planner actions", so its breaker counts a failure here as before). When the sweeps are done: the earmark and the
     * hold are kept and the pass is closed (afterPass), as finish did after execute.
     */
    static void go(final Run run, final Sweep w) {
        long t0 = System.nanoTime();
        // review: the sweep goes on frames after finish filtered the actions. Nothing starts at a colony lost since, or set
        // to Off or Advisor since; one set to Approve since gets proposals only (stillManaged, as finish asks it)
        if (w.mid) {
            drop(w, a -> stillManaged(a, run.d));
            try { readMoney(w.pool, run.s); } catch (Throwable ignored) { }   // 0.3.46.0: credits may have been spent between slices (the player docked and bought)
        }
        boolean done = sweep(w);
        run.lap("starts", t0);
        if (!done) {
            final MarketAPI m = w.res.needs;
            final String id = w.res.needsId;
            List<Runnable> next = new ArrayList<Runnable>();
            next.add(() -> rescoreTask(run, m, id));
            next.add(() -> CAStep.run("planner actions", () -> go(run, w)));
            CAPass.next(next);
            CAStep.more();   // review: this step goes on in another slice; its failures in a row are counted when the last slice ends
            return;
        }
        long t1 = System.nanoTime();
        earmark = w.pool.earmark;
        hold = w.pool.hold;
        afterPass(w.res, w.pool, run.now);
        run.lap("after", t1);
        try {
            Map<String, Float> parts = new LinkedHashMap<String, Float>();
            CAPerf.addRuns(parts, "surplus terraforming plan (colony)", "research what-if (colony)", "planner offer: ", "planner re-score (colony)");
            parts.putAll(run.parts);
            CAPerf.plannerParts(parts, w.res.started.size() + " started, " + run.rescored + " colonies scored again");
        } catch (Throwable ignored) { }   // the log line never fails the step
    }

    /** plan 2026-11-30 (change 2d): one colony's fresh evaluation for the re-score, kept in regen for the sweep that goes on. */
    static void rescoreTask(Run run, MarketAPI m, String id) {
        long t0 = System.nanoTime();
        Map<String, CAAction> fresh;
        try { fresh = freshPicks(m); }
        catch (Throwable t) { fresh = new HashMap<String, CAAction>(); }   // as a rescore that threw inside the sweep: the action is dropped as no longer offered
        regen.put(id, fresh);
        run.rescored++;
        try { CAPerf.record("planner re-score (colony)", System.nanoTime() - t0); } catch (Throwable ignored) { }
    }

    /**
     * 0.3.8.8: an action may still go: its colony (if it has one) is still yours; a build engine pick's colony is still Auto, or
     * Approve for a proposal (approveOnly). The looks and the actions run in different frames of the daily pass.
     */
    static boolean stillManaged(CAAction a, CAData d) {
        if (a == null) return false;
        if (a.market == null) return true;
        try {
            if (!a.market.isPlayerOwned()) return false;
            if (CASequence.SOURCE.equals(a.source)) return CASequence.stillOn(a, d);   // 0.3.80.0
            if (!CAAction.SOURCE_BUILD.equals(a.source)) return true;
            CAData.Mode mode = d.colony(a.market.getId()).mode;
            return mode == CAData.Mode.AUTO || (mode == CAData.Mode.APPROVE && a.approveOnly);
        } catch (Throwable t) { return true; }
    }

    /** Empire-wide wake-ups: the month rolled over (colonies that waited for money), the money tier or spending freely changed (all). */
    static void empireEvents(CAData d, CASettings s) {
        if (lastMonth >= 0 && s.month != lastMonth) wakes.addAll(waiting);
        lastMonth = s.month;
        String tier = d.richTier + "|" + CASurplus.rich(s) + "|" + CASurplus.on(s);
        if (lastTier != null && !lastTier.equals(tier)) wakes.add(ALL);
        lastTier = tier;
    }

    /** The colony's own event since yesterday; updates what was seen. */
    static String colonyEvent(MarketAPI m, CAData.Colony c, boolean siege) {
        String id = m.getId();
        List<String> busy = new ArrayList<String>();
        for (Industry ind : m.getIndustries()) {
            try {
                if (ind.isBuilding()) busy.add(ind.getId() + ":b");
                else if (ind.isUpgrading()) busy.add(ind.getId() + ":u");   // TME projects run as upgrades too
            } catch (Throwable ignored) { }
        }
        String sig = signature(busy);
        int slots = CABuild.freeSlots(m);
        String threat = c.threatHigh + "|" + c.profile + "|" + siege;   // CAPolicies keeps the threat state current daily
        String ev = event(sigs.get(id), sig, slotsSeen.get(id), slots, threatSeen.get(id), threat);
        sigs.put(id, sig);
        slotsSeen.put(id, slots);
        threatSeen.put(id, threat);
        return ev;
    }

    /**
     * A colony's look: the build engine's picks as actions, as the 0.2.45 build pass took them (only what pays for itself, only
     * defenses under siege, no new building while one is under way), the endgame's or the capital's replacement when every
     * industry slot is taken, and fast buildout's own pass first. Logs why nothing is worth starting (CAAuto.trace).
     */
    static Offer look(MarketAPI m, CAData.Colony c, CASettings s, float now, boolean siege) {
        Offer o = new Offer();
        o.approve = c.mode == CAData.Mode.APPROVE;
        boolean building = CABuild.buildsFull(m);   // 0.3.6.7: no room for another new building (story mode may build 2 or 3 at once)
        if (c.buildout && c.mode == CAData.Mode.AUTO) {
            // 0.3.8.8: a colony in fast buildout isn't idle (its last idle look no longer counts for the money tiers' idleShare)
            if (siege) { idle.put(m.getId(), false); return o; }   // a buildout builds no defenses, so it waits out the siege
            try { if (CABuildout.pass(m, c, now, building)) { idle.put(m.getId(), false); return o; } }
            catch (Throwable t) { CAStep.warn("planner", "fast buildout pass failed at " + m.getName(), t); return o; }
        }
        CAData.Profile used;
        CAEngine.Result r;
        try {
            CAData.Profile prof = CAThreat.effective(m, c.profile);   // keeps the threat state current
            used = siege ? CAData.Profile.SECURITY : prof;
            r = CAEngine.evaluate(m, used, s.minStability);
        } catch (Throwable t) { CAStep.warn("planner", "planner look failed at " + m.getName(), t); return o; }
        o.list.addAll(pickActions(m, c, s, r, building, siege));
        // the endgame economy, then the capital: with every industry slot taken, the best industry with no slot may replace the weakest
        boolean replaced = false;
        if (c.mode == CAData.Mode.AUTO && !building && !siege && r.blocked == null && CAEngine.worthwhile(r.bestNoSlot)) {
            CAEndgame.Weakest wk = null;
            try { wk = CAEndgame.replacement(m, c, r.bestNoSlot, used); }
            catch (Throwable t) { CAStep.warn("planner", "endgame replacement check failed at " + m.getName(), t); }
            if (wk == null) {
                try { wk = CACapital.replacement(m, c, r.bestNoSlot, used); }
                catch (Throwable t) { CAStep.warn("planner", "capital room check failed at " + m.getName(), t); }
            }
            if (wk != null) {
                CAAction k = fromPick(m, c, r.bestNoSlot, s, false, wk);
                // 0.3.8.8: one that needs your approval isn't offered: Approve finds only slot picks (CAAuto.approve), so it was
                // cleared as out of date and proposed again at every look
                if (k.approval == null) {
                    o.list.add(k);
                    replaced = true;
                }
            }
        }
        // 0.3.2.0 (Batch E): make room: a floor producer with no slot may replace the weakest income-only industry; Ask first proposes it.
        // 0.3.21.0: a producer CAProjects plans (a good your colonies make none of) also when it scores 0 or less (CAFloors.makeRoom)
        boolean projectRoom = projectProducer(m, r.bestFloorNoSlot);
        if (!replaced && (c.mode == CAData.Mode.AUTO || c.mode == CAData.Mode.APPROVE) && !building && !siege && r.blocked == null
                && (CAEngine.worthwhile(r.bestFloorNoSlot) || projectRoom)) {
            CAEndgame.Weakest wk = null;
            try { wk = CAFloors.makeRoom(m, c, r.bestFloorNoSlot, used); }
            catch (Throwable t) { CAStep.warn("planner", "make room check failed at " + m.getName(), t); }
            if (wk == null) noRoomLine(m, r.bestFloorNoSlot.name, CAFloors.noRoom);   // 0.3.25.1
            if (wk != null) {
                boolean approve = c.mode == CAData.Mode.APPROVE;
                CAAction k = fromPick(m, c, r.bestFloorNoSlot, s, approve, wk);
                ((PickRef) k.payload).why = PickRef.FLOOR;
                if (projectRoom && !k.worthwhile()) k.byRule = true;   // 0.3.21.0: ranked after the actions that pay, as other rule actions
                if (!approve && s.makeRoom != CATuning.MAKE_ROOM_AUTO) k.approval = makeRoomApproval(wk.ind.getCurrentName());
                o.list.add(k);
            }
        }
        // 0.3.25.1: a producer CAProjects plans here that the evaluation didn't offer at all (not buildable here today)
        if (r.bestFloorNoSlot == null && !building) {
            List<CAPlan.Step> ps = CAProjects.stepsFor(m);
            if (!ps.isEmpty() && CABuild.freeSlots(m) <= 0) noRoomLine(m, ps.get(0).label, "the evaluation offered no build for it here");
        }
        idle.put(m.getId(), o.list.isEmpty());
        if (o.list.isEmpty()) CAAuto.trace(m, r, building, now);
        return o;
    }

    /** The evaluation's picks as actions: what pays for itself; under siege only defenses; no new building while one is under way. */
    static List<CAAction> pickActions(MarketAPI m, CAData.Colony c, CASettings s, CAEngine.Result r, boolean building, boolean siege) {
        List<CAAction> out = new ArrayList<CAAction>();
        boolean approve = c.mode == CAData.Mode.APPROVE;
        for (CAEngine.Pick q : r.picks) {
            if (!CAEngine.worthwhile(q)) continue;   // never the least-bad option: only what pays for itself
            if (siege && !CASiege.defensive(q)) continue;   // under siege only defenses are built
            if (!q.upgrade && building) continue;   // no room for another new building (one at a time, 2 or 3 in story mode); upgrades still run
            try {
                CAAction a = fromPick(m, c, q, s, approve, null);
                a.emergency = siege && CASiege.defensive(q);   // 0.3.0.0 (B3 fix): a siege's defenses never wait for the earmark or the upkeep hold
                out.add(a);
            }
            catch (Throwable t) { CAStep.warn("planner", "planner offer failed at " + m.getName(), t); }
        }
        return out;
    }

    /** What a pick action carries for its starter. */
    static final class PickRef {
        final CAData.Colony c;
        final CAEngine.Pick p;
        final CAEndgame.Weakest remove;
        /** 0.3.2.0: why a replacement takes its industry down: null the endgame or the capital (CAEndgame.takeDown decides), FLOOR make room. */
        String why;
        static final String FLOOR = "production floor";
        PickRef(CAData.Colony c, CAEngine.Pick p, CAEndgame.Weakest remove) { this.c = c; this.p = p; this.remove = remove; }
    }

    /** 0.3.25.1: make room's reasons already logged this session ("marketId|pick|reason"). */
    static final Set<String> NO_ROOM_LOGGED = new HashSet<String>();

    /** 0.3.25.1: one starsector.log line a session per colony, pick and reason when make room finds no swap. */
    static void noRoomLine(MarketAPI m, String pick, String why) {
        if (why == null || CAEngine.forDisplay || !NO_ROOM_LOGGED.add(m.getId() + "|" + pick + "|" + why)) return;
        CADiagnostics.LOG.info(CADiagnostics.TAG + m.getName() + ": no room made for " + pick + ": " + why);
    }

    /** 0.3.21.0: a producer CAProjects plans at this colony (not a floor pick): it may make room by a duplicate whatever it scores. */
    static boolean projectProducer(MarketAPI m, CAEngine.Pick p) {
        try { return p != null && !(p.floorValue > 0f) && CAProjects.isStep(m, p.id); } catch (Throwable t) { return false; }
    }

    /** 0.3.2.0: the approval reason of a make-room swap under Ask first. */
    static String makeRoomApproval(String replaced) { return "Approval needed: takes down " + replaced + " to make room for a production floor producer"; }

    /** One of the build engine's picks as an action. remove: the industry a replacement takes down first (its slot and upkeep). */
    static CAAction fromPick(MarketAPI m, CAData.Colony c, CAEngine.Pick p, CASettings s, boolean approveOnly, CAEndgame.Weakest remove) {
        CAAction a = new CAAction();
        a.kind = p.upgrade ? CAAction.Kind.UPGRADE : CAAction.Kind.BUILD;
        a.market = m; a.marketId = m.getId(); a.source = CAAction.SOURCE_BUILD;
        a.id = p.id; a.name = p.name;
        a.why = p.lines.isEmpty() ? null : p.lines.get(0);
        a.cost = p.cost; a.fee = CABudget.constructionFee(s, p.cost); a.days = p.days;
        a.rapid = CABudget.rapidFee(p.cost);   // 0.3.8.5: Rapid construction's fee counts in the reserve and money checks (total)
        a.upkeep = p.upkeep - (remove != null ? remove.upkeep : 0f);   // a replaced industry's upkeep stops
        a.worth = p.worth;
        a.gross = p.fx[0] + p.upkeep;   // money before upkeep (fx[0] is after it)
        a.confidence = p.confidence;
        float h = p.horizon > 0f ? p.horizon : CAHorizon.months();
        a.npv = (p.score - (remove != null ? remove.keep : 0f)) * h;   // the score is NPV a month over the horizon (B2); a replacement gives up what it removes
        a.usesQueue = !p.upgrade;
        a.usesSlot = remove == null && CABuild.takesSlot(m, p);
        a.enabler = p.enabler;
        a.stabilityDelta = p.fx[1];
        a.building = remove != null ? "replace:" + remove.ind.getId() : p.upgrade && p.existing != null ? p.existing.getId() : null;
        a.once = ONCE_IDS.get(p.id);
        a.goods = goods(p);
        a.fromBudget = true;
        a.fromSurplus = CASurplus.spends(m);   // the focus world (every colony while spending freely) may draw on the surplus, as in 0.2.45.1
        a.chargeAll = true;
        a.upkeepCap = CASurplus.upkeepCap(m, s);
        a.approveOnly = approveOnly;
        if (!approveOnly) a.approval = approval(m, p, s);
        // 0.3.16.6: the best-ruins Tech-Mining comes back. 0.3.84.0: not one you took down
        a.tombstone = CATechMining.isStep(m, p.id) && !CASequence.yoursDown(m.getId(), p.id, 0L) ? 0f : tombstoneDays(m.getId(), p.id);
        a.rejected = CAAuto.rejectedDays(m.getId(), p.id, CATime.now());   // 0.3.0.0 (B3 fix): you rejected it here within 180 days
        a.payload = new PickRef(c, p, remove);
        a.starter = PICK_START;
        a.rescore = PICK_RESCORE;
        a.floor = p.floorValue;   // 0.3.2.0 (M2): floor actions rank first (CASettings.needsFirst)
        a.floorFirst = p.floorValue > 0f && CAFloors.needsFirst();
        return a;
    }

    /** 0.3.1.0: an Approve colony's proposal reason (CAAuto.propose, the planner's marks). */
    static final String APPROVE_MODE = "Approval needed: Approve mode";

    /** Why a pick at an Auto colony needs your approval (0.2.45.1's rules), or null. 0.3.1.0: "Approval needed: ..." (THE FORMAT). */
    static String approval(MarketAPI m, CAEngine.Pick p, CASettings s) {
        float cap = CASurplus.projectCap(m, s);   // the focus world may go past it with surplus credits
        if (p.cost > cap) return "Approval needed: over the per-project cap";
        if (p.measured && s.measuredMode == 1) return "Approval needed: mod building scored from measurements";
        if (p.confidence < 0.9f && p.cost > 0.5f * cap) return "Approval needed: estimated score, over half the per-project cap";
        return null;
    }

    /** Goods a pick makes: its output lines and what it's worth in the market model. */
    static Set<String> goods(CAEngine.Pick p) {
        Set<String> out = new LinkedHashSet<String>();
        try {
            for (Map.Entry<String, Integer> e : p.supplied.entrySet()) if (e.getValue() != null && e.getValue() > 0) out.add(e.getKey());
            for (Map.Entry<String, Float> e : p.marketValue.entrySet()) if (e.getValue() != null && e.getValue() > 0f) out.add(e.getKey());
        } catch (Throwable ignored) { }
        return out;
    }

    /**
     * Days a removal's mark keeps this from being built here again (CATombstone, WS-B4), counting a mark on what it upgrades
     * into too: Wind built a Junkyard Forge a month after its Scrapyard came down (research 01 section 3 item 4).
     */
    static float tombstoneDays(String marketId, String id) {
        float days = 0f;
        try { days = CATombstone.blocked(marketId, id); } catch (Throwable ignored) { }
        try {
            List<CATombstone.Mark> marks = CATombstone.all(CAData.get());
            if (marks != null) for (CATombstone.Mark k : marks) {
                if (k == null || k.id == null || !marketId.equals(k.market) || k.id.equals(id)) continue;
                if (CAPlan.leadsTo(id, k.id)) days = Math.max(days, CATombstone.blocked(marketId, k.id));
            }
        } catch (Throwable ignored) { }
        return Math.max(0f, days);
    }

    /** Starts a pick the way the 0.2.45 build pass did: the endgame's income floor, a replacement's take-down, then CAAuto.execute. */
    static final CAAction.Starter PICK_START = new CAAction.Starter() {
        public String start(CAAction a) {
            PickRef ref = (PickRef) a.payload;
            MarketAPI m = a.market;
            CAEngine.Pick p = ref.p;
            CASettings s = CAData.settings();
            // the endgame economy gives up income only down to a third of what it was when it started
            boolean eg = CAEndgame.at(m);
            float loss = eg ? (ref.remove != null ? ref.remove.money : 0f) - p.fx[0] : 0f;
            // 0.3.0.0 (B3 fix): failWaits marks the failures that are for now (the income floor, credits, stability), so a better
            // new build that hit one still keeps long builds out of its colony's queue
            boolean noCredits = CABuild.credits() - s.reserve < CABudget.buildTotal(s, p.cost);   // 0.3.8.5: above the reserve, Rapid construction's fee included (CAAuto.execute's gate)
            if (eg && !CAEndgame.lossFits(s, loss)) {
                if (CALog.once(m.getId() + ":" + p.id + ":endgame")) CALog.think(m.getName() + ": " + p.name + " waits. Income cost: " + Misc.getDGSCredits(loss)
                        + "/month. Endgame floor: " + Misc.getDGSCredits(CAEndgame.floor(s)) + "/month.");
                a.failWaits = true;
                return "the endgame keeps its income floor";
            }
            if (ref.remove != null) {
                String why = CAEndgame.cantStart(m, p);
                if (why != null) {
                    if (CALog.once(m.getId() + ":" + p.id + ":replace")) CALog.quiet(m.getName() + ": " + p.name + " would replace " + ref.remove.ind.getCurrentName() + ", but " + why);   // 0.3.0.9: skipped, starsector.log only
                    a.failWaits = noCredits;
                    return why;
                }
                if (!CAEndgame.takeDown(m, ref.remove, p, ref.why)) { a.failWaits = true; return "stability held the swap"; }   // CAStability logs why
            }
            String err = CAAuto.execute(m, ref.c, p, "Auto");
            if (err != null) { a.failWaits = noCredits || failsForNow(err); return err; }
            if (eg) { CAEndgame.charge(s, loss); CAEndgame.built(m, p); }
            return null;
        }
    };

    /**
     * 0.3.0.0 (B3 fix): CABuild.start's refusals that pass with time: credits, stability, a new building the planner didn't
     * know was under way. The others (not supported, locked by research, paused for the session) aren't waits.
     */
    static boolean failsForNow(String err) {
        return err != null && (err.startsWith("Not enough credits") || err.startsWith("It would take stability") || err.startsWith("A new building is already under construction"));
    }

    /** Re-scores a pick from a fresh look at its colony (one evaluation re-scores every pick there until the next start). */
    static final CAAction.Rescore PICK_RESCORE = new CAAction.Rescore() {
        public boolean rescore(CAAction a) {
            if (a.market == null || !(a.payload instanceof PickRef)) return false;
            if (((PickRef) a.payload).remove != null) return false;   // a replacement is offered again at the colony's next look
            Map<String, CAAction> fresh = regen.get(a.marketId);
            if (fresh == null) {
                fresh = freshPicks(a.market);
                regen.put(a.marketId, fresh);
            }
            CAAction f = fresh.get(a.key());
            if (f == null) return false;
            copyNumbers(f, a);
            return true;
        }
    };

    /** A fresh evaluation of a colony's picks as actions, by key. */
    static Map<String, CAAction> freshPicks(MarketAPI m) {
        try { CAPerf.count(CAPerf.RESCORED); } catch (Throwable ignored) { }   // plan 2026-11-30: for the pass line
        Map<String, CAAction> out = new HashMap<String, CAAction>();
        CAData d = CAData.get();
        CASettings s = d.settings;
        CAData.Colony c = d.colony(m.getId());
        if (c.mode != CAData.Mode.AUTO && c.mode != CAData.Mode.APPROVE) return out;
        boolean building = CABuild.buildsFull(m), siege = CASiege.held(m);
        CAData.Profile used = siege ? CAData.Profile.SECURITY : CAThreat.effective(m, c.profile);
        CAEngine.Result r = CAEngine.evaluate(m, used, s.minStability);
        for (CAAction x : pickActions(m, c, s, r, building, siege)) out.put(x.key(), x);
        return out;
    }

    /** Copies what scoring decides from a re-scored action (not the pass's own marks). */
    static void copyNumbers(CAAction f, CAAction a) {
        a.worth = f.worth; a.cost = f.cost; a.fee = f.fee; a.days = f.days; a.upkeep = f.upkeep; a.npv = f.npv;
        a.rapid = f.rapid;   // 0.3.8.5
        a.gross = f.gross; a.confidence = f.confidence; a.stabilityDelta = f.stabilityDelta; a.usesSlot = f.usesSlot;
        a.goods = f.goods; a.upkeepCap = f.upkeepCap; a.fromBudget = f.fromBudget; a.fromSurplus = f.fromSurplus;
        a.approval = f.approval; a.tombstone = f.tombstone; a.payload = f.payload; a.basis = f.basis; a.why = f.why;
        a.byRule = f.byRule; a.storyPoints = f.storyPoints; a.approveOnly = a.approveOnly || f.approveOnly;
        a.emergency = f.emergency; a.rejected = f.rejected;   // 0.3.0.0 (B3 fix): the siege and your rejection as they are now
        a.floor = f.floor; a.floorFirst = f.floorFirst;       // 0.3.2.0: the floors as they are now
    }

    /** Every other module's actions, each in its own try so one failing never keeps the rest out. */
    static List<CAAction> modules(CAData d, CASettings s, List<MarketAPI> auto) {
        List<CAAction> out = new ArrayList<CAAction>();
        com.fs.starfarer.api.ModManagerAPI mods = Global.getSettings().getModManager();
        if (!auto.isEmpty()) {
            try { out.addAll(terraforming(auto)); } catch (Throwable t) { CAStep.warn("planner", "surplus terraforming offer failed", t); }
            if (mods.isModEnabled(CAResearch.MOD)) {
                try { out.addAll(CASurplusResearch.offer(auto)); } catch (Throwable t) { CAStep.warn("planner", "surplus research offer failed", t); }
            }
            try { out.addAll(CAStationTier4.offer(auto)); } catch (Throwable t) { CAStep.warn("planner", "tier 4 station offer failed", t); }   // 0.3.11.3
            if (mods.isModEnabled(CARuins.MOD)) {   // 0.3.10.7: United Aurora Federation's ruin restoration
                try { out.addAll(CARuins.offer(auto)); } catch (Throwable t) { CAStep.warn("planner", "ruin restoration offer failed", t); }
            }
        }
        if (mods.isModEnabled(CAResearch.MOD)) {
            try { out.addAll(CAWonders.offer()); } catch (Throwable t) { CAStep.warn("planner", "wonders offer failed", t); }
        }
        try { out.addAll(CAObjectives.offer(d, s, auto)); } catch (Throwable t) { CAStep.warn("planner", "stable location offer failed", t); }
        try { out.addAll(CAStory.offer(auto)); } catch (Throwable t) { CAStep.warn("planner", "story point offer failed", t); }
        return out;
    }

    /** Surplus terraforming's offer (Terraforming Made Easy only; this method checks it, for audit_combos' guard rule). */
    static List<CAAction> terraforming(List<MarketAPI> auto) {
        if (!Global.getSettings().getModManager().isModEnabled("terraformingmadeeasy") || !CACompat.linked("CATerraformSurplus")) return new ArrayList<CAAction>();
        return CATerraformSurplus.offer(auto);
    }

    /** The pool from the game: credits, the month's budget, the surplus line, upkeep added, story points, and each colony's state. */
    static Pool live(CAData d, CASettings s, float now, List<CAAction> all) {
        Pool p = moneyPool(s, now);
        p.floor = CAStability.floor();
        p.earmark = earmark;
        p.hold = hold;
        Set<String> seen = new HashSet<String>();
        for (CAAction a : all) {
            if (a.market == null || !seen.add(a.marketId)) continue;
            MarketAPI m = a.market;
            try {
                p.stability.put(a.marketId, CAStability.own(m) + CAStability.pending(m));   // 0.3.9.6 (B3): costs under way count
                p.slots.put(a.marketId, CABuild.freeSlots(m));
                int room = CABuild.buildRoom(m);   // 0.3.6.7: 1 by the game's rule, 2 or 3 with the story perks
                p.buildRoom.put(a.marketId, room);
                if (room <= 0) p.busyQueue.add(a.marketId);
                for (Industry ind : m.getIndustries()) if (ind.isUpgrading() || ind.isBuilding()) p.busyBuildings.add(a.marketId + "|" + ind.getId());
            } catch (Throwable t) { CAStep.warn("planner", "planner read failed at " + m.getName(), t); }
        }
        // 0.3.0.0 (B3 fix): the saved-up-for pick's colony and the held-for step's, even with nothing offered there today (a new
        // build under way: its look offers no other new build), so they keep their earmark and hold while it builds
        for (String id : new String[]{earmark != null && earmark.queue ? earmark.market : null, hold != null && hold.queue ? hold.market : null}) {
            if (id == null || seen.contains(id)) continue;
            try {
                MarketAPI m = CAAuto.market(id);
                if (m != null && CABuild.buildsFull(m)) p.busyQueue.add(id);
            } catch (Throwable t) { CAStep.warn("planner", "planner read failed at " + id, t); }
        }
        return p;
    }

    /** The pool's money from the game: credits, the reserve, the month's budget, the surplus line, upkeep added, days left in the month. */
    static Pool moneyPool(CASettings s, float now) {
        Pool p = new Pool();
        p.now = now;
        p.world = worldNow(now);   // 0.3.17.7
        p.credits = CABuild.credits();
        p.reserve = s.reserve;
        p.month = s.month;   // 0.3.0.0 (B3 fix): for the upkeep hold (holdApplies); CABudget.rollMonth runs first in the day
        readMoney(p, s);
        float line = CASurplus.line(s);
        p.surplusLine = line <= 0f ? Float.MAX_VALUE : Math.max(line, s.reserve) + CASurplus.committed();
        try {
            int day = Global.getSector().getClock().getDay();
            p.daysLeft = Math.max(1f, 31f - day);
        } catch (Throwable ignored) { }
        return p;
    }

    /**
     * 0.3.0.0 (B3 fix; 0.3.8.8: they still offer no actions of their own): what spending outside the pass asks before it goes: the plan's
     * own TME projects (CATerraform) and CAItems' paid core, item and administrator moves. Null when it may spend; else why
     * it waits: it would push back the savings date of the pick the planner saves up for (keepsDate), or its new upkeep
     * would take the room kept for a big waiting step (the hold). Asks nothing while the planner isn't in charge or nothing
     * is saved up for or kept, so 0.2.45.1's own tests stay the only ones then. Emergencies (the colony limit's administrators)
     * don't ask. total: credits it pays now; charge: what counts against the month's budget; upkeep: new upkeep a month
     * (net); m: the colony, for its new-upkeep cap (null: the empire's).
     */
    public static String setAside(float total, float charge, float upkeep, MarketAPI m) { return setAside(total, charge, upkeep, m, false); }

    /** 0.3.17.7: ownStep: a plan step of m's own (CATerraform), which the step saved up for at m doesn't hold back. */
    static String setAside(float total, float charge, float upkeep, MarketAPI m, boolean ownStep) {
        try {
            if (!inCharge()) return null;
            Earmark e = earmark;
            Hold k = hold;
            WorldSave w = worldNow(CATime.now());
            if (w != null && ownStep && m != null && w.market.equals(m.getId())) w = null;
            if (e == null && k == null && w == null) return null;
            CASettings s = CAData.settings();
            Pool p = moneyPool(s, CATime.now());
            p.world = w;
            if (!keepsWorld(p, total)) return "credits are saved up for " + w.name;
            p.world = null;   // checked; keepsDate below is the earmark's
            // 0.3.0.0 (B3 fix): the earmark until it lapses (a month after its date); the hold from the roll-over after it was
            // set until it lapses (holdApplies), as in the pass
            if (e != null && p.now >= e.set && p.now <= e.lapse) {
                p.earmark = e;
                if (!keepsDate(p, total, charge)) return "credits are set aside for " + e.name;
            }
            if (k != null && upkeep > 0f && holdApplies(k, p.month, p.now)) {
                float cap = m != null ? CASurplus.upkeepCap(m, s) : CABudget.upkeepCap(s);
                if (!upkeepFits(p.upkeepAdded, upkeep, cap, k.net, false)) return "this month's upkeep room is kept for " + k.name;
            }
        } catch (Throwable t) { CAStep.warn("planner", "planner set-aside check failed", t); }
        return null;
    }

    /** The numbers that move as things start: credits, the month's budget, upkeep added, story points. */
    static void readMoney(Pool p, CASettings s) {
        p.credits = CABuild.credits();
        boolean paused = CABudget.paused(s);
        p.monthly = paused ? 0f : CABudget.limit(s);
        p.budget = paused ? 0f : CABudget.limit(s) + s.budgetCarry - s.spent;
        p.upkeepAdded = s.upkeepAdded;
        try { p.storyPoints = Global.getSector().getPlayerStats().getStoryPoints(); } catch (Throwable t) { p.storyPoints = 0; }
    }

    /** The live hooks: starters, re-scoring, the pool read back from the game, proposals. */
    static final class Live implements Hooks {
        final CASettings s;
        float upkeepBefore;
        /** plan 2026-11-30 (change 2d): in a daily pass a colony's fresh evaluation waits for a task of its own (go). */
        boolean defer;
        Live(CASettings s) { this.s = s; }

        /** The colony PICK_RESCORE would evaluate now: a pick with no fresh picks kept since the last start. Null outside a daily pass. */
        public MarketAPI needs(CAAction a) {
            if (!defer || a.rescore != PICK_RESCORE) return null;
            if (a.market == null || !(a.payload instanceof PickRef) || ((PickRef) a.payload).remove != null) return null;   // PICK_RESCORE answers these with no evaluation
            return regen.containsKey(a.marketId) ? null : a.market;
        }

        public String start(CAAction a) {
            upkeepBefore = s.upkeepAdded;
            return a.starter == null ? "nothing to start" : a.starter.start(a);
        }

        public boolean rescore(CAAction a) { return a.rescore == null || a.rescore.rescore(a); }

        public void after(CAAction a, Pool p) {
            // the cap counts net risk: the starters booked the gross upkeep (CABudget.charge), which the monthly colony lines keep
            float added = s.upkeepAdded - upkeepBefore, net = a.netUpkeep();
            if (added > net) s.upkeepAdded = upkeepBefore + Math.max(0f, net);
            readMoney(p, s);
            regen.clear();   // anything re-scored before this start is scored again
            CALog.forget(waitKey(a, CAAction.MONEY));
            CALog.forget(waitKey(a, CAAction.UPKEEP));
            CALog.forget("planner:held:" + a.key());
            if (a.marketId != null && idle.containsKey(a.marketId)) idle.put(a.marketId, false);
        }

        public void propose(CAAction a, String why) {
            if (!(a.payload instanceof PickRef) || a.market == null) return;
            PickRef ref = (PickRef) a.payload;
            // 0.3.2.0 (Batch E): a make-room swap carries the industry it takes down, so Approve can do the swap
            CAAuto.propose(a.market, ref.c, ref.p, why, PickRef.FLOOR.equals(ref.why) && ref.remove != null && ref.remove.ind != null ? ref.remove.ind.getId() : null);
        }
    }

    /**
     * 0.3.0.0 (B3 fix): one once-key for surplus research's waits, whichever colony: it offers a Research Facility at every
     * candidate colony, and one line each (six colonies, six lines, again every 90 days) was new spam; 0.2.45.1 logged one.
     */
    static final String RESEARCH_WAIT = "planner:research-wait";

    /** The once-key of a wait line: 0.2.45.1's for the build engine's picks (CAAuto.execute forgets them), the action's own otherwise. */
    static String waitKey(CAAction a, String kind) {
        String base = CAAction.SOURCE_BUILD.equals(a.source) ? a.marketId + ":" + a.id
                : CASurplusResearch.SOURCE.equals(a.source) ? RESEARCH_WAIT : "planner:" + a.key();
        return CAAction.UPKEEP.equals(kind) ? base + ":upkeep" : base;
    }

    /** After a pass: the kept offers lose what started, colonies that waited are remembered, waits and the earmark are logged once. */
    static void afterPass(Result r, Pool pool, float now) {
        for (CAAction a : r.started) {
            Offer o = a.marketId == null ? null : offers.get(a.marketId);
            if (o != null) o.list.remove(a);
        }
        waiting.clear();
        for (CAAction a : r.all) {
            if (CASequence.SOURCE.equals(a.source)) CASequence.waited(a);   // 0.3.80.0: the Sequence page's reason
            if (!a.passed || a.reasonKind == null) continue;
            String k = a.reasonKind;
            if ((CAAction.MONEY.equals(k) || CAAction.UPKEEP.equals(k) || CAAction.HELD.equals(k)) && a.marketId != null) waiting.add(a.marketId);
            try { logWait(a); } catch (Throwable t) { CAStep.warn("planner", "planner log failed", t); }
        }
        if (r.earmarkSet != null && pool.earmark == r.earmarkSet) {
            Earmark e = r.earmarkSet;
            if (CALog.once("planner:earmark:" + e.key))
                CALog.think(e.place + ": Saving up for " + e.what + " (" + credits(e.total) + ", about " + Math.max(1, Math.round((e.due - now) / 30f))
                        + (Math.round((e.due - now) / 30f) <= 1 ? " month" : " months") + "). Smaller buys wait.");
        }
        if (r.holdSet != null && pool.hold == r.holdSet) {
            Hold k = r.holdSet;
            if (CALog.once("planner:hold:" + k.key))   // 0.3.0.9: a hold is a wait, starsector.log only
                CALog.quiet(k.place + ": next month's new upkeep room is kept for " + k.what + " (" + credits(k.net) + "/month)");
        }
        lastPass = now;
        lastStarted = r.started.size();
        if (!r.started.isEmpty() || r.earmarkSet != null) {
            CADiagnostics.LOG.info(CADiagnostics.TAG + "planner: " + r.started.size() + " started, " + r.count(CAAction.MONEY) + " wait for money, "
                    + r.count(CAAction.UPKEEP) + " for upkeep room, " + r.count(CAAction.HELD) + " held back, " + r.proposed.size() + " proposed"
                    + (pool.earmark != null ? "; saving up for " + pool.earmark.name + " (" + credits(pool.earmark.total) + ")" : ""));
        }
    }

    /** 0.3.0.9: one starsector.log line for a wait, once per key (CALog.once). A wait is not acting, so none is on screen. */
    static void logWait(CAAction a) {
        String k = a.reasonKind, name = a.name != null ? a.name : a.id;
        if (CASurplusResearch.SOURCE.equals(a.source) && CAAction.MONEY.equals(k)) {
            // 0.3.0.0 (B3 fix): as 0.2.45.1, surplus research's money wait is in its Surplus research summary, not on screen
            if (CALog.once(waitKey(a, k))) CALog.quiet(a.place() + ": " + name + " waits " + a.reason);
        } else if (CAAction.MONEY.equals(k) || CAAction.UPKEEP.equals(k)) {
            if (CALog.once(waitKey(a, k))) CALog.quiet(a.place() + ": " + name + " waits " + a.reason);
        } else if (CAAction.STABILITY.equals(k) && a.reason != null && a.reason.startsWith(KEPT_STABILITY)) {
            // 0.3.0.0 (B3 fix): held for a better pick's stability room: starsector.log only, like the other holds
            if (CALog.once("planner:stabkept:" + a.key())) CALog.quiet(a.place() + ": " + name + " waits: " + a.reason);
        } else if (CAAction.STABILITY.equals(k)) {
            if (CALog.once("planner:stab:" + a.key())) CALog.quiet(a.place() + ": " + name + " waits: " + a.reason);
        } else if (CAAction.HELD.equals(k) || CAAction.GATE.equals(k) || CAAction.SLOT.equals(k)) {
            if (CALog.once("planner:" + k + ":" + a.key())) CALog.quiet(a.place() + ": " + name + " waits: " + a.reason);
        } else if (CAAction.TOMBSTONE.equals(k)) {
            if (CALog.once("planner:tomb:" + a.key())) CALog.quiet(a.place() + ": " + name + " " + a.reason);
        }
    }

    // ---------------- for the money tiers (WS-C) and the panels (WS-F) ----------------

    /** Share of the managed colonies that had nothing worth starting at their last look (0 with none), for CARich's idle months. */
    public static float idleShare() {
        if (idle.isEmpty()) return 0f;
        int n = 0;
        for (String id : idle.keySet()) if (idleNow(id)) n++;   // review: a colony on the idle wait counts when its look is from the last pass
        return n / (float) idle.size();
    }

    // 0.3.8.8: earmarkText() is gone (nothing called it; status() shows the earmark)

    /** Short lines for the Budget panel: the last pass, the earmark and the upkeep hold. */
    public static List<String> status() {
        List<String> out = new ArrayList<String>();
        if (!inCharge()) { out.add("Planner: off (the 0.2.45 build pass is in charge)"); return out; }
        out.add(Float.isNaN(lastPass) ? "Planner: no pass yet this session" : "Planner: " + lastStarted + " started in the last pass");
        if (earmark != null) out.add("Saving up for " + earmark.name + " (" + credits(earmark.total) + ")");
        if (hold != null) out.add("Upkeep room kept for " + hold.name + " (" + credits(hold.net) + "/month)");
        return out;
    }
}
