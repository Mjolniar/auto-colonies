package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.PlanetAPI;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.StarSystemAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.econ.MarketConditionAPI;
import com.fs.starfarer.api.campaign.econ.SubmarketAPI;
import com.fs.starfarer.api.campaign.listeners.ListenerUtil;
import com.fs.starfarer.api.impl.campaign.econ.ResourceDepositsCondition;
import com.fs.starfarer.api.impl.campaign.ids.Conditions;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.impl.campaign.ids.Industries;
import com.fs.starfarer.api.impl.campaign.ids.Submarkets;
import com.fs.starfarer.api.impl.campaign.ids.Tags;
import com.fs.starfarer.api.impl.campaign.intel.PerseanLeagueMembership;
import com.fs.starfarer.api.impl.campaign.intel.events.RemnantHostileActivityFactor;
import com.fs.starfarer.api.impl.campaign.submarkets.StoragePlugin;
import com.fs.starfarer.api.plugins.SurveyPlugin;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CutStyle;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;

import java.awt.Color;
import java.util.*;

/**
 * WS-D (0.3.0.0, research 05 sections 6-7): Auto-expansion. Settings, New colonies: Off (every save starts here), Ask first
 * (a proposal you approve on the Expansion page) or Auto. No Nexerelin imports: the colony fleets are CAExpansionNex,
 * loaded only when Nexerelin is on.
 *
 * Each day (run, after the money tiers): expeditions under way arrive (deliver), administrators go to the new colonies
 * (seat), then, when every gate holds, the best planet in scope gets an expedition (Auto) or a proposal (Ask first).
 * Gates (gate): at least one Auto colony; spending not paused; no colony under siege; no colony crisis about to start; no
 * Nexerelin invasion on its way; money (below); pace (one expedition under way, two at the top tier; 120 days between
 * expeditions at Idle money, 60 when Rich, DECISIONS 6); the newest colony it founded has left its fast buildout or is 120
 * days old; room under the colony limit, or an administrator for the new colony (idle, on the way, or hired when the
 * expedition leaves). A new colony you'd govern also may not take a colony you govern under the stability floor
 * (CAStability.canGovernedLose); then it needs an administrator too.
 * Money: with the money line "Money ladder" (expandLine 0) the money tier must be Idle money or higher and the
 * expedition comes out of the money ladder's Expansion rung (CARich.allowance); the rung on Off stops Auto-expansion and on
 * Recommend only turns Auto into Ask first. With a fixed line, the credits over the surplus line must reach it and an
 * expedition may use 10% of them. Never below the credit reserve.
 * Targets (scan, kept 30 days): fully surveyed unclaimed planets in scope (your systems; then systems within 6 ly of a
 * colony; or within 15 ly of the capital; Low profile keeps it to your systems). Filters are vanilla's founding rules,
 * Nexerelin's colony rules, safety (never a Remnant nexus system) and claims. Value per month at size 5: deposits,
 * habitable, a reachable Terraforming Made Easy world, less hazard, Persean League crisis progress, an administrator past
 * the limit and nearby hostile markets. It must reach 10,000 a month and pay back within 60 months (or anything while
 * Rich). Ranked by value times location (same system x1.3, nearby x1.0, farther x0.7, less 2% per light-year from the
 * capital, at least x0.5).
 * Method: a Nexerelin colony fleet (Nexerelin's price and fleet request points) when Nexerelin is on and has the points,
 * else an Autopilot crew (the founding goods at base price, 40,000 plus 2,000 a light-year for transport, 15 days plus the
 * trip); the convenience fee on top. Charged only when it leaves. A crew founds the colony with the game's own founding
 * steps (found); a Nexerelin fleet founds it itself, and the colony is handed to you so it counts toward the limit.
 * Failures refund what came back (crew: goods and transport; Nexerelin: its own refund by stage), skip the planet or
 * system for 180 days, and after a lost Nexerelin fleet the next 180 days use crews.
 * Saved state: CAData.expandOrders (ids and numbers only), expandSkip, expandFounded, expandLast, expandPending*.
 * 0.3.10.3: story mode with managed colonies free (freeManaged: not in use, less the expeditions under way) goes faster: half
 * the wait between expeditions, one more under way for each two free (two more at most), and from two free the newest colony's
 * fast buildout doesn't hold the next one back. The Autarch administrator's free seats count as idle administrators for room.
 */
public class CAExpansion {
    // ---------------- numbers ----------------

    /** Days between expeditions at Idle money (or a fixed line); half while Rich (DECISIONS 6). */
    static final float PACE_DAYS = 120f;
    /** The newest colony Auto-expansion founded must have left its fast buildout or be this many days old. */
    static final float NEWEST_DAYS = 120f;
    /** Days the candidate scan is kept before it's made again. */
    static final float SCAN_DAYS = 30f;
    /** Days a planet or system is skipped after a failed or rejected expedition. */
    static final float SKIP_DAYS = 180f;
    /** Value a planet must reach, credits a month at VALUE_SIZE. */
    static final float MIN_VALUE = 10000f;
    /** Months an expedition (and the plan's first two buildings) must pay back in, except while Rich. */
    static final float PAYBACK_MONTHS = 60f;
    /** Scope 1: systems within this many light-years of a colony; scope 2: within CAPITAL_LY of the capital. */
    static final float NEAR_LY = 6f, CAPITAL_LY = 15f;
    /** Location multipliers: same system as a colony, nearby, farther; less PER_LY per light-year from the capital, at least MIN_LOCATION. */
    static final float SAME_SYSTEM = 1.3f, NEAR = 1f, FAR = 0.7f, PER_LY = 0.02f, MIN_LOCATION = 0.5f;
    /** The colony size a planet is valued at. */
    static final int VALUE_SIZE = 5;
    /** Value parts: a habitable world (population, light industry, commerce), upkeep per +100% hazard, threat. */
    static final float HAB_BONUS = 15000f, UPKEEP_REF = 20000f, THREAT_REF = 30000f, THREAT_LY = 8f, THREAT_CAP = 0.6f;
    /** Share of CAConditions' world bonus counted for a reachable Terraforming Made Easy world: it's years of terraforming away. */
    static final float WORLD_SHARE = 0.25f;
    /** Share of a deposit's units counted (CAConditions.value's 0.8). */
    static final float DEPOSIT_SHARE = 0.8f;
    /** Autopilot crew: transport and escort charge, per light-year, and the days to set up before the trip. */
    static final float CREW_BASE = 40000f, CREW_PER_LY = 2000f, CREW_SETUP_DAYS = 15f;
    /** Nexerelin colony fleet size: 100 points, 150 while spending freely. */
    static final float NEX_FP = 100f, NEX_FP_RICH = 150f;
    /** Nexerelin's nex_fleetRequestOrganizeTimeMult default. 0.3.9.0: only JTExpansionCheck and JTNexColonyLinkCheck read it; CAExpansionNex.days uses Nexerelin's own. */
    static final float NEX_ORGANIZE_MULT = 0.75f;
    /** Days added to Nexerelin's organizing time for the arrival estimate: assembling (3 to 6) and landing. */
    static final float NEX_ASSEMBLE_DAYS = 4.5f, NEX_LAND_DAYS = 2f;
    /** With a fixed money line, an expedition may use this share of the credits over the surplus line. */
    static final float BUDGET_SHARE = 0.1f;
    /** Days a crew that arrived waits for an administrator before it turns back (refunded). */
    static final float ADMIN_WAIT_DAYS = 30f;
    /** A Nexerelin order with Nexerelin off is dropped after this many days. */
    static final float NEX_LOST_DAYS = 365f;
    /** A Nexerelin order whose intel is gone is treated as lost this many days after its expected arrival. */
    static final float NEX_MISSING_DAYS = 30f;
    /** The game's founding goods (SurveyPluginImpl.getOutpostConsumed), when the survey plugin can't be read. */
    static final int OUTPOST_CREW = 1000, OUTPOST_MACHINERY = 100, OUTPOST_SUPPLIES = 200;
    /** Candidates on the Expansion page. */
    static final int TOP = 5;
    static final String NEX = "nex", CREW = "crew";
    /** expandSkip key: no Nexerelin colony fleets until then (after one was lost). */
    static final String NO_NEX = "method:nex";
    /** The money ladder's Expansion rung (CARich.RUNGS). */
    static final int RUNG = rungIndex();
    static final long DAY_MS = 86_400_000L;
    /** CATime stamp of the candidate scan; CATime.reset clears it on every load, so a scan from another save is never read. */
    static final String SCAN_STAMP = "expand:scan";

    static int rungIndex() {
        for (int i = 0; i < CARich.RUNGS.length; i++) if ("Expansion".equals(CARich.RUNGS[i])) return i;
        return 5;
    }

    // ---------------- saved and passing data ----------------

    /**
     * An expedition under way (saved in CAData.expandOrders): ids, numbers and a timestamp only. method "nex" or "crew"; plan
     * and goal (a CAData.Profile name) for the colony; why, the one-line reason; sent, the game timestamp it left; days, the
     * expected trip; paid, the price without the fee (what a crew refunds); fee, Auto Colonies' fee; fp, a colony fleet's
     * points (0 for a crew).
     */
    public static class Order { public String planetId, planetName, sourceId, method, plan, goal, why; public long sent; public float days, paid, fee; public int fp; }

    /** A candidate planet (not saved; the scan is kept for SCAN_DAYS in SCAN). */
    public static class Prospect {
        public String planetId, planetName, systemId, systemName, plan, reason, goal, method, near;
        public float value, location, cost, fee, steps, ly, lyCapital, payback, deposits, crisis, admin, threat, hazard, world;
        /** 0.3.38.0: a Coronal Hypershunt's extra industry slot; a share of the other good sites in the system. */
        public float shunt, neighbors;
        public int sites;
        public boolean sameSystem, pays;
        public int coloniesThere;
        /** 0.3.62.0: the projection (project): hazards Terraforming Made Easy can remove, their price with the structures and their days, the worth after, the money until then, and whether that fits. */
        public float fixCost, fixDays, valueAfter, outlay;
        public int fixes;
        public boolean affordable;
        /** 0.3.62.0: it pays as it is, or founding and terraforming it fits the money. */
        boolean candidate() { return pays || affordable; }
        float score() { return (valueAfter > value ? valueAfter : value) * location; }
        float total() { return cost + fee; }
    }

    /** The scan and the page's status line; read only while CATime's SCAN_STAMP is fresh. Holds no game objects. */
    static final class Scan {
        List<Prospect> list;
        String key;
        Map<String, Integer> blocked = new LinkedHashMap<String, Integer>();
        String status;
        float statusDay = Float.NaN;
        /** 0.3.54.0: the scope the kept scan looked at (-1: none yet), the Where setting or wider. */
        int at = -1;
    }

    static final Scan SCAN = new Scan();

    /**
     * 0.3.0.9: CAReset.onLoad empties the scan and the status line, so nothing from another save is shown or acted on. Approve,
     * Found now and the "nothing pays" reason read the scan through cached(), which needs a fresh stamp (CATime).
     */
    static void reset() {
        CAExpansionAsk.reset();
        SCAN.list = null;
        SCAN.key = null;
        SCAN.blocked.clear();
        SCAN.status = null;
        SCAN.statusDay = Float.NaN;
        SCAN.at = -1;
    }

    // ---------------- the daily step ----------------

    /** Daily from CAAuto (step "expansion"), after the money tiers; auto: your Auto colonies not under siege. */
    public static void run(CAData d, CASettings s, List<MarketAPI> auto) {
        if (Global.getSector() == null || CALog.whatIf()) return;
        deliver(d, s);   // even with the switch off: expeditions already paid for still arrive
        seat(d, s);
        try { CAProfile.askFirst(s); } catch (Throwable t) { CAStep.warn("expansion", "profile move failed", t); }   // 0.3.62.0
        if (s.expandMode > 0 && !s.expandConfirmed) notice(s);
        int mode = mode(s);
        if (mode == 0) {
            if (d.expandPendingId != null) clearPending(d, "Auto-expansion is off");
            status(offReason(s), -1f);   // says nothing to the ladder: the rung keeps its share unspent, as before 0.3.0
            return;
        }
        if (mode == 1 && d.expandPendingId != null) clearPending(d, "you pick the planet from a list now");   // 0.3.62.0: a proposal from an older version
        if (d.expandPendingId != null) {   // one proposal at a time, until you approve or reject it
            checkPending(d, s);
            if (d.expandPendingId != null) { status("Waiting for your approval: " + d.expandPendingName + ".", d.expandPendingCost); return; }
        }
        Money money = money(s);
        String war = warGate();   // 0.3.62.0: a siege or an invasion on its way stops expeditions to other systems only
        String why = gateFirst(d, s, auto, money, war != null);
        if (why == null) {
            why = gateRoom(d, s);
            // 0.3.19.2: only the colony limit or Most colonies stops it: a weak colony may make room (Relocate weak colonies)
            // 0.3.82.0: a short wait for an administrator isn't it (hardRoom)
            if (why != null && hardRoom(d, s)) CAStep.run("relocation", () -> CARelocate.look(d, s, auto, money));
        }
        if (why != null) { status(why, 0f); return; }
        boolean home = war != null;
        if (mode == 1) {   // 0.3.62.0: Ask first: you pick between the best three, or put it off (CAExpansionAsk)
            if (CAExpansionAsk.snoozed()) { status("You put the next colony off.", 0f); return; }
            List<Prospect> top = top(d, s, CAExpansionAsk.OPTIONS, home, money);
            if (top.isEmpty()) { status(home ? war : nothingReason(s), 0f); return; }
            CAExpansionAsk.offer(top);
            status("Waiting for your choice of planet.", top.get(0).total());
            return;
        }
        Prospect best = best(d, s, false, home);
        if (best == null) { status(home ? war : nothingReason(s), 0f); return; }
        ExpansionCost c = costFor(d, s, best);
        if (c.why != null) { status(c.why, 0f); return; }
        String afford = afford(money, c.total, lineIndex(s) == 0);
        if (afford != null) { status(afford, c.total); return; }   // the rung keeps its share for this expedition
        String err = launch(d, s, best, false);
        status(err == null ? "Expedition to " + best.planetName + " under way." : err, 0f);
    }

    /**
     * Remembers the day's status line for the Expansion page (and starsector.log when it changes), and tells the money
     * ladder what the Expansion rung still wants this month (CARich.want: 0 passes its share down to the next rung) with a
     * short note for the Budget panel. want below 0: Auto-expansion is off and tells the ladder nothing.
     */
    /** Pure (0.3.62.0): the same status line but for its numbers. */
    static boolean sameLine(String a, String b) { return a != null && b != null && a.replaceAll("[0-9]+", "#").equals(b.replaceAll("[0-9]+", "#")); }

    static void status(String why, float want) {
        float today = CATime.today();
        if (why != null && !sameLine(why, SCAN.status)) CALog.quiet("Auto-expansion: " + why);   // 0.3.62.0: "Next expedition in 41 days" was written every day
        SCAN.status = why;
        SCAN.statusDay = today;
        try {
            if (want < 0f) { CARich.note(RUNG, null); return; }
            if (lineIndex(CAData.settings()) != 0) want = 0f;   // a fixed line pays from the credits over the surplus line
            CARich.want(RUNG, want);
            CARich.note(RUNG, why == null ? null : lower(why));
        } catch (Throwable t) { CAStep.warn("expansion", "money ladder note failed", t); }
    }

    /** The one-time line when Auto-expansion is first turned on (the settings page may show its own dialog first). */
    static void notice(CASettings s) {
        s.expandConfirmed = true;
        String nex = nexOn() && s.expandMethod == 0 ? "about " + Misc.getDGSCredits(nexCostEstimate(NEX_FP)) + " by Nexerelin colony fleet or " : "";
        CALog.did("Auto-expansion: on (" + modeName(s) + "). Expedition cost: " + nex + Misc.getDGSCredits(crewCost(0f, goods()))
                + " and up by Autopilot crew, plus the fee. Each new colony adds Persean League crisis progress. "   // 0.3.8.6: under 40 words
                + "Scope: " + scopeName(s) + ". Candidates and expeditions: Expansion page.", true);
    }

    // ---------------- modes, scope, money ----------------

    static int lineIndex(CASettings s) { return Math.max(0, Math.min(CASettings.EXPAND_LINES.length - 1, s.expandLine)); }

    /** The mode in effect: the setting, with the money ladder's Expansion rung when the money line is the ladder. */
    static int mode(CASettings s) { return mode(s.expandMode, lineIndex(s), s.rungMode(RUNG)); }

    /**
     * Pure: the mode in effect (0 Off, 1 Ask first, 2 Auto). With the money ladder line (0), the Expansion rung's mode
     * applies too: Off (0) stops it, Recommend only (2) makes Auto ask first. A fixed line leaves the setting as it is.
     */
    static int mode(int expandMode, int line, int rung) {
        int m = Math.max(0, Math.min(2, expandMode));
        if (m == 0 || line != 0) return m;
        if (rung == 0) return 0;
        if (rung == 2) return Math.min(m, 1);
        return m;
    }

    static String modeName(CASettings s) {
        int m = mode(s);
        String n = CASettings.EXPAND_NAMES[m];
        if (m == 1 && s.expandMode == 2) n += ", Expansion rung: Recommend only";
        return n;
    }

    static String offReason(CASettings s) {
        if (s.expandMode > 0 && lineIndex(s) == 0 && s.rungMode(RUNG) == 0) return "The money ladder's Expansion rung is Off.";
        return "Auto-expansion is off.";
    }

    /** The scope in effect: Low profile keeps it to the systems you hold. */
    static int scope(CASettings s) { return scope(s.expandScope, CALowProfile.on()); }

    /**
     * Pure: 0 systems you hold, 1 those and systems within NEAR_LY of a colony, 2 also within CAPITAL_LY of the capital,
     * 3 (0.3.54.0) every system: any planet you've fully surveyed.
     */
    static int scope(int scope, boolean lowProfile) { return lowProfile ? 0 : Math.max(0, Math.min(MAX_SCOPE, scope)); }

    /** 0.3.54.0: the widest scope. */
    static final int MAX_SCOPE = 3;

    /**
     * 0.3.54.0: the widest scope a scan may reach. The Where setting is where it looks first; a scan with no planet that pays
     * is followed by one a step wider, up to every surveyed planet. A colony whose own system was all claimed by another
     * faction founded nothing in 16 months with 80,000,000 credits. Low profile keeps to the systems you hold.
     */
    static int widest(CASettings s) { return CALowProfile.on() ? 0 : MAX_SCOPE; }

    static String scopeName(CASettings s) {
        int sc = scope(s);
        return CASettings.EXPAND_SCOPE_NAMES[sc] + (sc != s.expandScope ? " (Low profile)" : "");
    }

    /** 0.3.54.0: the name of the scope the kept scan looked at (the Where setting's when there's none). */
    static String scannedName(CASettings s) {
        int sc = SCAN.at;
        return sc < 0 || sc == scope(s) ? scopeName(s) : CASettings.EXPAND_SCOPE_NAMES[Math.max(0, Math.min(MAX_SCOPE, sc))];
    }

    /** Pure (0.3.54.0): a candidate in the list pays. */
    static boolean anyPays(List<Prospect> list) {
        if (list != null) for (Prospect p : list) if (p.candidate() && p.location > 0f) return true;
        return false;
    }

    /**
     * Pure (0.3.54.0): the scope the next scan looks at. base: the Where setting; wide: the widest allowed; at: the kept
     * scan's (-1: none, or the settings changed); widen: that scan had no planet that pays.
     */
    static int nextScope(int base, int wide, int at, boolean widen) {
        if (at < 0) return Math.min(base, wide);
        return Math.max(Math.min(base, wide), Math.min(wide, widen ? at + 1 : at));
    }

    /** What the money rules allow today. */
    static final class Money {
        boolean rich, veryRich;
        /** Credits an expedition may use now, never below the credit reserve. */
        float available;
        /** Null when there's money to spend, else why not. */
        String why;
    }

    static Money money(CASettings s) {   // 0.3.9.0: the unused mode parameter is gone
        Money r = new Money();
        int line = lineIndex(s);
        float aboveReserve = Math.max(0f, CABuild.credits() - s.reserve);
        if (line == 0) {
            int tier = CARich.tier();
            r.rich = tier >= CARich.T3;
            r.veryRich = tier >= CARich.T4;
            if (tier < CARich.T2) {
                // 0.3.17.7: from Surplus up, a good or production floor no colony has room for is reason enough: a new colony is that room
                String need = tier >= CARich.T1 ? roomNeed() : null;
                if (need == null) { r.why = "Money tier: " + CARich.name(tier) + ". Auto-expansion starts at " + CARich.name(CARich.T2) + "."; return r; }
                if (CALog.once("expand:need:" + need)) CALog.think("Auto-expansion: no colony has room for " + need + ". A new colony is planned at the " + CARich.name(tier) + " tier.");
                r.available = aboveReserve;
                return r;
            }
            // the rung's allowance this month; a rung on Recommend only still has one (Ask first proposes within it)
            float a = 0f;
            try {
                if (CARich.inPreset(s.richPreset, RUNG)) a = CARich.allowance(RUNG);
                else if (CARich.saves(s.richPreset)) { r.why = "What to buy is on Save, which pays for no expedition."; return r; }
                else a = CARich.outsidePreset(RUNG);   // 0.3.55.0: Economy has no Expansion rung
            } catch (Throwable t) { CAStep.warn("expansion", "expedition allowance failed", t); }
            r.available = Math.min(Math.max(0f, a), aboveReserve);
            return r;
        }
        float want = CASettings.EXPAND_LINES[line], amount = CASurplus.amount(s);
        r.rich = amount >= 2f * want || CASurplus.rich(s);
        r.veryRich = amount >= 3f * want;
        if (amount < want) {
            r.why = "Credits over the surplus line: " + Misc.getDGSCredits(amount) + " of the " + Misc.getDGSCredits(want) + " needed.";
            return r;
        }
        r.available = Math.min(BUDGET_SHARE * amount, aboveReserve);
        return r;
    }

    /**
     * 0.3.17.7: what your colonies have no room to make: goods no colony can host a producer for (CAProjects.unhosted) and
     * production floors with no host (CAFloors.unhosted: hulls, capacity, fleets' goods), while every Auto colony's industry
     * slots are full. Null when there's room somewhere or nothing waits for it.
     */
    static String roomNeed() {
        List<String> what = new ArrayList<String>();
        try { for (String g : CAProjects.unhosted()) what.add(CAProjects.name(g)); } catch (Throwable ignored) { }
        try { what.addAll(CAFloors.unhosted()); } catch (Throwable ignored) { }
        if (what.isEmpty()) return null;
        CAData d = CAData.get();
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (d.colony(m.getId()).mode != CAData.Mode.AUTO || CAEngine.isOutpost(m)) continue;
            if (CABuild.freeSlots(m) > 0) return null;   // room at an Auto colony: the planner uses it first
        }
        return roomText(what);
    }

    /** Pure (0.3.17.7): "Food, Ships and 2 more". */
    static String roomText(List<String> what) {
        List<String> l = new ArrayList<String>();
        for (String w : what) { if (l.size() == 2) { l.add((what.size() - 2) + " more"); break; } if (!l.contains(w)) l.add(w); }
        return CAContracts.join(l);
    }

    /** Null when the money covers this total, else why not. */
    static String afford(Money m, float total, boolean ladder) {
        if (m.why != null) return m.why;
        if (total <= m.available) return null;
        return ladder ? "The Expansion rung has " + Misc.getDGSCredits(m.available) + " but the expedition costs " + Misc.getDGSCredits(total) + "."
                : "The expedition costs " + Misc.getDGSCredits(total) + " but only gets " + Misc.getDGSCredits(m.available) + " (10% of the credits over the surplus line).";
    }

    // ---------------- the gate ----------------

    /** Null when an expedition may start today (money for a given expedition is checked against it later), else why not. */
    static String gate(CAData d, CASettings s, List<MarketAPI> auto, Money money) {
        String why = gateFirst(d, s, auto, money);
        return why != null ? why : gateRoom(d, s);
    }

    /** 0.3.19.2: the colony maximum and the colony limit, the last part of the gate (CARelocate may make room). */
    /** 0.3.82.0: what stops the next colony lasts (Most colonies, hiring off, story mode's managed colonies): relocation may make room. */
    static boolean hardRoom(CAData d, CASettings s) {
        int max = CASettings.EXPAND_MAX[Math.max(0, Math.min(CASettings.EXPAND_MAX.length - 1, s.expandMax))];
        if (max > 0 && colonies().size() + d.expandOrders().size() >= max) return true;
        return (!s.expandAdmins() || storyFull(d)) && room(d, s).why != null;
    }

    /** 0.3.82.0: story mode with every managed colony in use: a new one would be on Advisor. */
    static boolean storyFull(CAData d) { return CASync.on() && freeManaged(d) <= 0; }

    static String gateRoom(CAData d, CASettings s) {
        int max = CASettings.EXPAND_MAX[Math.max(0, Math.min(CASettings.EXPAND_MAX.length - 1, s.expandMax))];
        if (max > 0 && colonies().size() + d.expandOrders().size() >= max) return "At the colony maximum (" + max + ").";
        return room(d, s).why;
    }

    /** 0.3.19.2: the gate before the colony maximum and the colony limit. */
    static String gateFirst(CAData d, CASettings s, List<MarketAPI> auto, Money money) { return gateFirst(d, s, auto, money, false); }

    /** 0.3.62.0: the siege, or the Nexerelin invasion on its way, that keeps expeditions inside the systems you hold. Null: neither. */
    static String warGate() {
        for (MarketAPI m : colonies()) if (CASiege.held(m)) return m.getName() + " is under siege.";
        if (Global.getSettings().getModManager().isModEnabled("nexerelin") && nexLoaded()) {   // isModEnabled in each caller of CAExpansionNex (audit_combos)
            try { if (CAExpansionNex.invasionUnderWay()) return "A Nexerelin invasion is on its way to one of your colonies."; }
            catch (Throwable t) { CAStep.warn("expansion", "Nexerelin invasion check failed", t); }
        }
        return null;
    }

    /** 0.3.62.0: a colony is on Auto, one under siege included. */
    static boolean anyAuto(CAData d) {
        for (MarketAPI m : colonies()) { try { if (d.colony(m.getId()).mode == CAData.Mode.AUTO) return true; } catch (Throwable ignored) { } }
        return false;
    }

    /** 0.3.62.0: war true: warGate holds and the caller keeps to the systems you hold, so the siege and the invasion don't stop it here. */
    static String gateFirst(CAData d, CASettings s, List<MarketAPI> auto, Money money, boolean war) {
        // 0.3.54.0: the siege first: a colony under siege is off the Auto list, and with one colony the line read "No colony is on Auto."
        if (!war) for (MarketAPI m : colonies()) if (CASiege.held(m)) return m.getName() + " is under siege.";
        if (auto != null && auto.isEmpty() && !(war && anyAuto(d))) return "No colony is on Auto.";   // 0.3.62.0: the daily Auto list leaves out a colony under siege
        if (CABudget.paused(s)) return "Spending is paused while net income is below 0.";
        if (CACrisis.pending() != null) return "A colony crisis is about to start.";
        if (!war && Global.getSettings().getModManager().isModEnabled("nexerelin") && nexLoaded()) {   // isModEnabled in each caller of CAExpansionNex (audit_combos)
            try { if (CAExpansionNex.invasionUnderWay()) return "A Nexerelin invasion is on its way to one of your colonies."; }
            catch (Throwable t) { CAStep.warn("expansion", "Nexerelin invasion check failed", t); }
        }
        if (money.why != null) return money.why;
        int under = d.expandOrders().size();
        float since = sinceLast(d);
        int free = freeManaged(d), extra = storyUnderWay(free);   // 0.3.10.3: story mode with managed colonies free
        float days = storyPace(PACE_DAYS, free);
        boolean fast = money.rich || aggressive(s), two = money.veryRich || aggressive(s);   // 0.3.62.0
        if (!paced(since, days, under, fast, two, extra)) {
            if (under >= underWayLimit(two) + extra) return under == 1 ? "An expedition is under way." : under + " expeditions are under way.";
            return "Next expedition in " + Math.max(1, Math.round(pace(days, fast) - since)) + " days (one per "
                    + Math.round(days) + " days, " + Math.round(days / 2f) + " at the Rich tier).";
        }
        String busy = free >= 2 ? null : newestBusy(d);
        return busy;
    }

    /** Pure: pacing. Under way: expeditions now; one at a time, two at the top tier; pace days between them, half while rich. */
    static boolean paced(float sinceLast, float pace, int underWay, boolean rich, boolean veryRich) {
        if (underWay >= underWayLimit(veryRich)) return false;
        return sinceLast >= pace(pace, rich);
    }

    static int underWayLimit(boolean veryRich) { return veryRich ? 2 : 1; }

    /** Pure (0.3.10.3): as paced, with `extra` more expeditions allowed under way. */
    static boolean paced(float sinceLast, float pace, int underWay, boolean rich, boolean veryRich, int extra) {
        if (underWay >= underWayLimit(veryRich) + Math.max(0, extra)) return false;
        return sinceLast >= pace(pace, rich);
    }

    /** Pure (0.3.10.3): more expeditions under way with free managed colonies: one more for each two free, two more at most. */
    static int storyUnderWay(int free) { return Math.min(2, Math.max(0, free) / 2); }

    /** Pure (0.3.10.3): the wait between expeditions: half while any managed colony is free. */
    static float storyPace(float pace, int free) { return free > 0 ? pace / 2f : pace; }

    /** 0.3.10.3: story mode's managed colonies not in use, less the expeditions under way (each lands on Auto); 0 off story mode. */
    static int freeManaged(CAData d) {
        if (!CASync.on()) return 0;
        int n = 0;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) if (CASync.manages(m)) n++;
        return Math.max(0, CASync.managedCap() - n - d.expandOrders().size());
    }

    /** 0.3.10.3: the Autarch administrator's seats it doesn't fill yet, up to the free managed colonies: it governs new ones. */
    static int freeSeats(int free) {
        if (free <= 0 || !CASync.has("autarchAdmin")) return 0;
        return Math.max(0, Math.min(free, CASync.seats() - CAAutarchAdmin.count()));
    }

    static float pace(float pace, boolean rich) { return rich ? pace / 2f : pace; }

    /** Days since the last expedition left (Float.MAX_VALUE for never). */
    static float sinceLast(CAData d) {
        if (d.expandLast == 0L) return Float.MAX_VALUE;
        return Global.getSector().getClock().getElapsedDaysSince(d.expandLast);
    }

    /** Why the newest colony Auto-expansion founded holds the next one back (its fast buildout, under NEWEST_DAYS old), or null. */
    static String newestBusy(CAData d) {
        if (d.expandFounded == null) return null;
        for (String pid : d.expandFounded) {
            MarketAPI m = colonyOn(pid);
            if (m == null) continue;
            CAData.Colony c = d.colonies.get(m.getId());
            if (c == null || !c.buildout) continue;
            float age = m.getDaysInExistence();
            if (age < NEWEST_DAYS) return m.getName() + " is still in its fast buildout (" + Math.round(NEWEST_DAYS - age) + " days at most).";
        }
        return null;
    }

    // ---------------- room under the colony limit ----------------

    /** The colony limit and the administrators for one more colony. */
    static final class Room {
        int governed, max, admins, maxAdmins, idle, pending;
        /** An administrator has to be hired when the expedition leaves. */
        boolean hire;
        String why;
    }

    /**
     * Pure: administrators missing for one more colony, once the colonies under way (pending) have landed: past the limit,
     * less the ones that govern nothing (idle or on their way).
     */
    static int adminsShort(int governed, int maxGoverned, int idle, int pending) {
        return Math.max(0, governed + pending + 1 - maxGoverned - idle);
    }

    /** Pure: room for one more colony, with administrators hired when needed (the 6-argument form JTExpansionCheck names). */
    static boolean room(int governed, int maxGoverned, int admins, int maxAdmins, int idle, int pending) {
        return room(governed, maxGoverned, admins, maxAdmins, idle, pending, true);
    }

    /**
     * Pure: room for one more colony that never puts the colonies you govern past the limit without an administrator.
     * False when the limit already needs administrators that aren't there; true when the new one fits under the limit or an
     * idle administrator covers it; otherwise only when one can be hired (canHire) and you employ fewer than you may.
     */
    static boolean room(int governed, int maxGoverned, int admins, int maxAdmins, int idle, int pending, boolean canHire) {
        if (governed + pending - maxGoverned - idle > 0) return false;
        if (adminsShort(governed, maxGoverned, idle, pending) == 0) return true;
        return canHire && admins < maxAdmins;
    }

    static Room room(CAData d, CASettings s) {
        Room r = new Room();
        r.max = CAItems.maxGoverned();
        r.governed = CAItems.overLimit() + r.max;
        r.admins = CAItems.adminsEmployed();
        r.maxAdmins = Integer.MAX_VALUE;   // 0.3.80.0: no limit on administrators; each one past the game's number costs the same price, fee and salary
        r.idle = CAItems.idleAdmins() + freeSeats(freeManaged(d));   // 0.3.10.3: the Autarch administrator's free seats
        r.pending = d.expandOrders().size() + d.tascOrders().size() + CAItems.comingBack(d) + invasionsComing();   // 0.3.9.7 (E3): captures under way
        if (r.governed + r.pending - r.max - r.idle > 0) {
            r.why = "Colony limit: administrators needed. Auto-expansion waits for them.";
            return r;
        }
        int shortBy = adminsShort(r.governed, r.max, r.idle, r.pending);
        // a colony you'd govern under the limit costs every colony you govern its management bonus (CAStability)
        if (shortBy == 0 && r.idle == 0 && r.governed + r.pending + 1 <= r.max
                && !CAStability.canGovernedLose(-CAStability.oneMoreGoverned(), null)) shortBy = 1;
        if (shortBy == 0) return r;
        r.hire = true;
        if (!s.expandAdmins()) r.why = "New colony needs an administrator. Hiring one for it is off.";
        // 0.3.82.0: no hire past the game's number for a colony story mode wouldn't manage
        else if (storyFull(d) && r.admins >= CAItems.adminMax()) r.why = "Every managed colony is in use.";
        return r;
    }

    // ---------------- the cost of one expedition ----------------

    /** How one expedition goes and what it costs now. */
    static final class ExpansionCost {
        String method, why;
        float price, fee, total, fp, days, ly;
        MarketAPI from;
        CAItems.ExpansionHire hire;
    }

    /** The method and the price for this candidate today, an administrator's hire included when the colony limit needs one. */
    /** 0.3.9.7 (E3): Auto Colonies' invasions under way (each capture lands governed by you); 0 without Nexerelin. */
    static int invasionsComing() {
        if (!Global.getSettings().getModManager().isModEnabled("nexerelin") || !CACompat.linked("CAWar")) return 0;
        try { return CAWar.invasionsUnderWay().size(); } catch (Throwable t) { return 0; }
    }

    static ExpansionCost costFor(CAData d, CASettings s, Prospect p) { return costFor(d, s, p, true); }

    /** 0.3.19.2: withRoom false: the price without the colony limit's checks or hire (CARelocate, before a colony makes room). */
    static ExpansionCost costFor(CAData d, CASettings s, Prospect p, boolean withRoom) {
        ExpansionCost c = new ExpansionCost();
        PlanetAPI planet = planet(p.planetId);
        if (planet == null) { c.why = "That planet is gone."; return c; }
        Room r = withRoom ? room(d, s) : new Room();
        if (r.why != null) { c.why = r.why; return c; }
        if (r.hire) {
            c.hire = CAItems.expansionHire(s);
            if (c.hire == null) { c.why = "New colony needs an administrator. None can be hired."; return c; }
        }
        boolean rich = CASurplus.rich(s);
        c.fp = rich ? NEX_FP_RICH : NEX_FP;
        if (Global.getSettings().getModManager().isModEnabled("nexerelin") && nexAllowed(d, s)) {
            try {
                if (CAExpansionNex.available(s, c.fp)) {
                    MarketAPI from = CAExpansionNex.source(planet);
                    if (from != null) {
                        c.method = NEX; c.from = from;
                        c.price = CAExpansionNex.cost(c.fp);
                        c.days = CAExpansionNex.days(c.fp, from, planet);
                    }
                }
            } catch (Throwable t) { CAStep.warn("expansion", "Nexerelin colony fleet check failed", t); c.method = null; }
        }
        if (c.method == null) crewCost(c, planet);
        if (c.from == null) { c.why = "No colony of yours can send an expedition."; return c; }
        c.fee = CABudget.constructionFee(s, c.price);
        c.total = c.price + c.fee + (c.hire == null ? 0f : c.hire.price + c.hire.fee);
        return c;
    }

    static void crewCost(ExpansionCost c, PlanetAPI planet) {
        c.method = CREW; c.fp = 0f;
        c.from = crewSource(planet, CAArkship.settled(colonies()));
        c.ly = c.from == null ? 0f : Misc.getDistanceLY(c.from.getPrimaryEntity(), planet);
        c.price = crewCost(c.ly, goods());
        c.days = crewDays(c.ly);
    }

    /** Pure: an Autopilot crew's price, the founding goods plus transport and escort. */
    static float crewCost(float ly, float goods) { return goods + CREW_BASE + CREW_PER_LY * Math.max(0f, ly); }

    /** Pure: an Autopilot crew's days, setting up plus the trip (CAStores.days). */
    static float crewDays(float ly) { return CREW_SETUP_DAYS + CAStores.days(ly); }

    /** Pure: Nexerelin's price for a colony fleet (Nex_FleetRequest.updateCost): fp x per point x 2 + the goods, rounded. */
    static float nexCost(float fp, float perFP, float goods) { return Math.round(fp * perFP * 2f + goods); }

    /** Pure: Nexerelin's organizing days for a colony fleet (getTimeToLaunch: (10 + fp/30) x 2 x the setting's multiplier). */
    static float nexLaunchDays(float fp, float mult) { return Math.max(0.1f, (10f + fp / 30f) * 2f * mult); }

    /** Pure: the share of its fee Nexerelin refunds when an expedition is cancelled at this stage (OffensiveFleetIntel.getCreditRefundMult). */
    static float nexRefundMult(int stage) {
        if (stage <= 1) return 1f;
        if (stage == 2) return 0.67f;
        if (stage == 3) return 0.33f;
        return 0f;
    }

    /** Nexerelin's price for the page and the notice, without loading Nexerelin's classes when it's off. */
    static float nexCostEstimate(float fp) {
        if (Global.getSettings().getModManager().isModEnabled("nexerelin") && nexLoaded()) { try { return CAExpansionNex.cost(fp); } catch (Throwable ignored) { } }
        return nexCost(fp, 400f, goods());
    }

    /**
     * The founding goods at base price: SurveyPlugin.getOutpostConsumed (1,000 crew, 100 heavy machinery, 200 supplies).
     * 0.3.0.9: plus the open market's tariff in survival mode (CASurvival.survivalTariff, 40%), as buying them there costs.
     */
    static float goods() {
        float v = 0f;
        for (Map.Entry<String, Integer> e : outpostConsumed().entrySet()) v += e.getValue() * basePrice(e.getKey());
        if (!(v > 0f)) v = OUTPOST_CREW * 50f + OUTPOST_MACHINERY * 150f + OUTPOST_SUPPLIES * 100f;
        return withTariff(v, CASurvival.survivalTariff());
    }

    /** Pure (0.3.0.9, JTExpansionCheck): goods worth `value` at base price, bought with this tariff (0.4 is 40%; under 0 or NaN is none). */
    static float withTariff(float value, float tariff) { return value * (1f + (tariff > 0f ? tariff : 0f)); }

    /** What founding a colony takes from your fleet in the game's own rules (the survey plugin), or the vanilla numbers. */
    static Map<String, Integer> outpostConsumed() {
        try {
            Object o = Global.getSettings().getNewPluginInstance("surveyPlugin");
            if (o instanceof SurveyPlugin) {
                Map<String, Integer> m = ((SurveyPlugin) o).getOutpostConsumed();
                if (m != null && !m.isEmpty()) return m;
            }
        } catch (Throwable ignored) { }
        Map<String, Integer> m = new LinkedHashMap<String, Integer>();
        m.put("crew", OUTPOST_CREW); m.put("heavy_machinery", OUTPOST_MACHINERY); m.put("supplies", OUTPOST_SUPPLIES);
        return m;
    }

    static float basePrice(String com) {
        try { return Global.getSettings().getCommoditySpec(com).getBasePrice(); }
        catch (Throwable t) { return "crew".equals(com) ? 50f : "heavy_machinery".equals(com) ? 150f : "supplies".equals(com) ? 100f : 0f; }
    }

    /** Your nearest colony with a working spaceport, else your nearest colony; null with none. */
    static MarketAPI crewSource(PlanetAPI p, List<MarketAPI> colonies) {
        MarketAPI best = null, any = null;
        float bd = Float.MAX_VALUE, ad = Float.MAX_VALUE;
        for (MarketAPI m : colonies) {
            if (m.getPrimaryEntity() == null) continue;
            float ly = Misc.getDistanceLY(m.getPrimaryEntity(), p);
            if (ly < ad) { ad = ly; any = m; }
            if (ly < bd && spaceport(m)) { bd = ly; best = m; }
        }
        return best != null ? best : any;
    }

    static boolean spaceport(MarketAPI m) {
        for (Industry i : m.getIndustries()) {
            try { if (i.getSpec().hasTag(Industries.TAG_SPACEPORT) && i.isFunctional() && !i.isDisrupted()) return true; }
            catch (Throwable ignored) { }
        }
        return false;
    }

    // ---------------- Nexerelin ----------------

    /** Nexerelin is on and CAExpansionNex's calls into it resolve (CACompat): expeditions under way are followed. */
    static boolean nexLoaded() {
        try { return Global.getSettings().getModManager().isModEnabled("nexerelin") && CACompat.linked("CAExpansionNex"); }
        catch (Throwable t) { return false; }
    }

    /** As nexLoaded, and new colony fleets aren't stopped for the session (CABreaker, three failed starts in a row). */
    static boolean nexOn() {
        return nexLoaded() && CABreaker.allowed(BREAKER);
    }

    static final String BREAKER = "nexerelin:expansion";

    /** Nexerelin colony fleets may be used: the setting, Nexerelin on, and none lost in the last SKIP_DAYS. */
    static boolean nexAllowed(CAData d, CASettings s) {
        return s.expandMethod == 0 && nexOn() && !skipped(d, NO_NEX);
    }

    /**
     * 0.3.0.0 (WS-D, for CAWar): fleet request points a proposal waiting for your approval would use with a Nexerelin colony
     * fleet; 0 when there is none or it would go by crew.
     */
    public static float reservedFP() {
        try {
            CAData d = CAData.get();
            CASettings s = d.settings;
            if (d.expandPendingId == null || !nexAllowed(d, s)) return 0f;
            return CASurplus.rich(s) ? NEX_FP_RICH : NEX_FP;
        } catch (Throwable t) { return 0f; }
    }

    // ---------------- proposals (Ask first) ----------------

    static void propose(CAData d, CASettings s, Prospect p, ExpansionCost c) {
        d.expandPendingId = p.planetId;
        d.expandPendingName = p.planetName;
        d.expandPendingCost = c.total;
        CAApprovals.say(p.planetName + ": Colony expedition proposed. " + p.plan + ", goal " + goalLabel(p.goal) + ". About " + Misc.getDGSCredits(p.value)
                + " a month at size " + VALUE_SIZE + ". Cost " + Misc.getDGSCredits(c.total) + " by " + methodName(c.method)
                + (c.hire != null ? " with an administrator" : "") + ". Approve or reject it on the Expansion page.", true);
    }

    /** Drops a proposal whose planet can't be colonized any more. */
    static void checkPending(CAData d, CASettings s) {
        PlanetAPI p = planet(d.expandPendingId);
        String why = p == null ? "the planet is gone" : null;
        if (why == null) {
            String b = blocked(p, s, ctx(d, s, false), false);   // 0.3.9.0: the light context, blocked() reads no more
            if (b != null) why = lower(b);
        }
        if (why != null) {
            clearPending(d, why);
            SCAN.list = null;   // 0.3.9.0: scan again, so the dropped planet is not proposed again the same day
        }
    }

    static void clearPending(CAData d, String why) {
        if (d.expandPendingId != null && why != null) CALog.quiet("Auto-expansion: proposal for " + d.expandPendingName + " dropped (" + why + ")");
        d.expandPendingId = null; d.expandPendingName = null; d.expandPendingCost = 0f;
    }

    // ---------------- launch ----------------

    /**
     * Sends an expedition to the candidate: checks the planet and the room again, starts a Nexerelin colony fleet (paid only
     * when Nexerelin keeps it running) or an Autopilot crew, hires the administrator the colony limit needs, pays, and
     * stores the order. player: you approved it or pressed Found now, so the money rules are yours (only the credit reserve
     * holds). Returns null when it left, else why not.
     */
    static String launch(CAData d, CASettings s, Prospect p, boolean player) {
        PlanetAPI planet = planet(p.planetId);
        if (planet == null) return "That planet is gone.";
        String b = blocked(planet, s, ctx(d, s, false), false);   // 0.3.9.0: the light context
        if (b != null) return b;
        ExpansionCost c = costFor(d, s, p);
        if (c.why != null) return c.why;
        Object intel = null;
        // 0.3.9.7 (E3): a Nexerelin colony fleet founds its colony on arrival, also before an administrator the colony limit
        // needs has arrived. Then an Autopilot crew goes instead: it waits on arrival for the administrator (deliver).
        if (NEX.equals(c.method) && needsAdminNow() && CAItems.idleAdmin(d) == null) {
            crewCost(c, planet);
            if (c.from == null) return "No colony of yours can send an expedition.";
            c.fee = CABudget.constructionFee(s, c.price);
            c.total = c.price + c.fee + (c.hire == null ? 0f : c.hire.price + c.hire.fee);
        }
        if (NEX.equals(c.method)) {
            // 0.3.9.0: the money first, so no Nexerelin expedition is started and cancelled at once for want of credits
            String early = moneyWhy(s, c.total, player);
            if (early != null) return early;
            boolean ok = false;
            try { intel = Global.getSettings().getModManager().isModEnabled("nexerelin") ? CAExpansionNex.start(planet, c.from, c.fp) : null; ok = true; }
            catch (Throwable t) { CAStep.warn("expansion", "starting a Nexerelin colony fleet failed", t); }
            CABreaker.check(BREAKER, ok, "a colony fleet to " + planet.getName());
            if (intel == null) {   // no jump point to it, or Nexerelin refused: a crew instead
                CALog.quiet("Auto-expansion: Nexerelin did not start a colony fleet to " + planet.getName() + "; an Autopilot crew goes instead");
                crewCost(c, planet);
                if (c.from == null) return "No colony of yours can send an expedition.";
                c.fee = CABudget.constructionFee(s, c.price);
                c.total = c.price + c.fee + (c.hire == null ? 0f : c.hire.price + c.hire.fee);
            }
        }
        String money = moneyWhy(s, c.total, player);   // 0.3.9.0: also after a crew went in place of a Nexerelin fleet
        if (money != null) {
            if (intel != null) CAExpansionNex.abort(intel);
            return money;
        }
        if (c.hire != null && !CAItems.hireForExpansion(d, s, c.hire, planet.getName())) {
            if (intel != null) CAExpansionNex.abort(intel);
            return "Hiring an administrator for the new colony failed; see starsector.log.";
        }
        CABudget.payFromPool(s, RUNG, null, c.price, c.fee);
        if (intel != null) {
            try { CAExpansionNex.commit(intel, c.price, c.fp); }
            catch (Throwable t) { CAStep.warn("expansion", "Nexerelin colony fleet fee failed", t); }
        }
        Order o = new Order();
        o.planetId = planet.getId(); o.planetName = planet.getName(); o.sourceId = c.from.getId();
        o.method = intel != null ? NEX : CREW;
        o.plan = p.plan; o.goal = p.goal; o.why = p.reason;
        o.sent = Global.getSector().getClock().getTimestamp();
        o.days = c.days; o.paid = c.price; o.fee = c.fee; o.fp = intel != null ? Math.round(c.fp) : 0;
        d.expandOrders().add(o);
        d.expandLast = o.sent;
        if (o.planetId.equals(d.expandPendingId)) clearPending(d, null);
        SCAN.list = null;   // the planet is taken by this order: scan again next time
        CALog.did(o.planetName + ": Colony expedition sent from " + c.from.getName() + " (" + methodName(o.method)
                + (intel != null ? ", " + o.fp + " points" : "") + "). About " + Math.round(o.days) + " days. " + Misc.getDGSCredits(c.price)
                + (c.fee > 0f ? " + " + Misc.getDGSCredits(c.fee) + " fee" : "") + ". " + p.plan + ", goal " + goalLabel(p.goal) + ".", true);   // 0.3.8.6: no "Ordered by you."
        return null;
    }

    /**
     * 0.3.9.0: null when this total may be spent on an expedition now, else why not: never below the credit reserve; Auto's
     * own launches (player false) also within the money rules (afford).
     */
    static String moneyWhy(CASettings s, float total, boolean player) {
        if (CABuild.credits() - total < s.reserve)
            return "The expedition costs " + Misc.getDGSCredits(total) + ", more than you have above your credit reserve.";
        return player ? null : afford(money(s), total, lineIndex(s) == 0);
    }

    // ---------------- arrivals ----------------

    /** Daily: crews that arrived found their colony; Nexerelin orders are checked against the intel and the planet. */
    static void deliver(CAData d, CASettings s) {
        if (d.expandOrders == null || d.expandOrders.isEmpty()) return;
        boolean nex = nexLoaded();
        for (Order o : new ArrayList<Order>(d.expandOrders)) {
            boolean done;
            try { done = CREW.equals(o.method) ? crewArrives(d, s, o) : nexStatus(d, s, o, nex); }
            catch (Throwable t) { CAStep.warn("expansion", "expedition to " + o.planetName + " failed", t); continue; }
            if (done) d.expandOrders.remove(o);
        }
    }

    /** A crew: true when the order is finished (founded, or turned back and refunded). */
    static boolean crewArrives(CAData d, CASettings s, Order o) {
        float elapsed = Global.getSector().getClock().getElapsedDaysSince(o.sent);
        if (elapsed < o.days) return false;
        PlanetAPI p = planet(o.planetId);
        String why = p == null ? "the planet is gone" : null;
        if (why == null) {
            String b = blocked(p, s, ctx(d, s, false), true);   // 0.3.9.0: the light context
            // 0.3.9.0: hostile fleets passing through hold the crew up to ADMIN_WAIT_DAYS; it turns back only if they stay
            if (HOSTILE.equals(b) && elapsed - o.days < ADMIN_WAIT_DAYS) {
                if (CALog.once("expand:hostilewait:" + o.planetId))
                    CALog.quiet(o.planetName + ": colony crew waits up to " + Math.round(ADMIN_WAIT_DAYS) + " days for hostile fleets to leave the system");
                return false;
            }
            if (b != null) why = lower(b);
        }
        if (why != null) { turnBack(d, s, o, why, true); return true; }
        if (needsAdminNow() && CAItems.idleAdmin(d) == null) {
            if (elapsed - o.days < ADMIN_WAIT_DAYS) {
                if (CALog.once("expand:adminwait:" + o.planetId))
                    CALog.think(o.planetName + ": Colony expedition waits up to "
                            + Math.round(ADMIN_WAIT_DAYS) + " days for an administrator.");
                return false;
            }
            turnBack(d, s, o, "no administrator arrived within " + Math.round(ADMIN_WAIT_DAYS) + " days", false);
            return true;
        }
        MarketAPI m = null;
        try { m = found(p); }
        catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "founding a colony on " + o.planetName + " failed", t); }
        // 0.3.9.0: a throw after the market joined the economy (another mod's colonization listener) still leaves your colony
        if (m == null) { MarketAPI made = colonyOn(o.planetId); if (made != null && made.isInEconomy()) m = made; }
        if (m == null) { turnBack(d, s, o, "the founding failed; see starsector.log", true); return true; }
        CALog.forget("expand:adminwait:" + o.planetId);
        CALog.forget("expand:hostilewait:" + o.planetId);
        founded(d, s, m, o);
        return true;
    }

    /** 0.3.9.0: afterFounding for a colony that exists: a throw is logged and the order still ends (no refund, no second try). */
    static void founded(CAData d, CASettings s, MarketAPI m, Order o) {
        try { afterFounding(d, s, m, o); }
        catch (Throwable t) { CAStep.warn("expansion", "setting up the new colony at " + m.getName() + " failed", t); }
    }

    /** One more colony governed by you would go past the limit, or take a colony you govern under the stability floor. */
    static boolean needsAdminNow() {
        return CAItems.overLimit() + 1 > 0 || !CAStability.canGovernedLose(-CAStability.oneMoreGoverned(), null);
    }

    /** A crew that can't found its colony: the price comes back (not the fee), and the planet is skipped for SKIP_DAYS. */
    static void turnBack(CAData d, CASettings s, Order o, String why, boolean skipPlanet) {
        CABudget.refund(s, null, o.paid);
        if (skipPlanet) skip(d, o.planetId, SKIP_DAYS);
        CALog.forget("expand:hostilewait:" + o.planetId);
        SCAN.list = null;   // 0.3.9.0: scan again without the skipped planet
        CALog.did(o.planetName + ": Colony expedition turned back: " + why + ". " + Misc.getDGSCredits(o.paid) + " refunded. Fee kept.", true);
    }

    /** A Nexerelin colony fleet: true when the order is finished. */
    static boolean nexStatus(CAData d, CASettings s, Order o, boolean nex) {
        float elapsed = Global.getSector().getClock().getElapsedDaysSince(o.sent);
        PlanetAPI p = planet(o.planetId);
        MarketAPI m = p == null ? null : p.getMarket();
        boolean colony = m != null && !m.isPlanetConditionMarketOnly() && m.isInEconomy();
        if (!nex || !Global.getSettings().getModManager().isModEnabled("nexerelin")) {
            if (colony && m.isPlayerOwned()) { founded(d, s, m, o); return true; }   // 0.3.9.0: a throw there still ends the order
            if (elapsed < NEX_LOST_DAYS) return false;
            CALog.did(o.planetName + ": Colony expedition dropped. Nexerelin is off. No colony founded in "
                    + Math.round(NEX_LOST_DAYS) + " days. " + Misc.getDGSCredits(o.paid) + " lost.", true);
            return true;
        }
        if (colony && m.isPlayerOwned() && (CAExpansionNex.foundedByNex(m) || "success".equals(CAExpansionNex.status(o)))) {
            founded(d, s, m, o);   // 0.3.9.0: a throw there still ends the order
            return true;
        }
        // 0.3.9.0: with AoTD Question of Loyalty past the colonies your commission allows, Nexerelin's expedition founds the
        // colony for your commissioning faction (ColonyExpeditionIntel.createColony); its outcome is a success
        if (colony && !m.isPlayerOwned() && m.getFaction() != null && m.getFactionId().equals(Misc.getCommissionFactionId())
                && "success".equals(CAExpansionNex.status(o))) {
            CALog.did(o.planetName + ": Colony expedition founded the colony for " + m.getFaction().getDisplayName() + ".", true);
            return true;
        }
        if (colony || p == null) {   // someone else got there first, or you founded it yourself
            float share = CAExpansionNex.cancel(o);
            String who = p == null ? "the planet is gone" : m.isPlayerOwned() ? "you founded a colony there yourself"
                    : "taken by " + (m.getFaction() == null ? "another faction" : m.getFaction().getDisplayName());
            if (p != null && !m.isPlayerOwned()) skip(d, o.planetId, SKIP_DAYS);
            CALog.did(o.planetName + ": Colony expedition cancelled: " + who + "." + (share > 0f ? " Nexerelin refunds "
                    + Math.round(share * 100f) + "% of " + Misc.getDGSCredits(o.paid) + "." : ""), true);
            return true;
        }
        String st = CAExpansionNex.status(o);
        if ("underway".equals(st)) {
            if (p != null && nexusIn(p.getStarSystem()) && CALog.once("expand:nexus:" + o.planetId))
                CALog.advise(o.planetName + ": Colony expedition under way. A Remnant nexus is now in the system.", true);
            return false;
        }
        if ("cancelled".equals(st)) {
            skip(d, o.planetId, SKIP_DAYS);
            SCAN.list = null;   // 0.3.9.0: scan again without the skipped planet
            CALog.did(o.planetName + ": Colony expedition cancelled by Nexerelin. Nexerelin refunds part of the "
                    + Misc.getDGSCredits(o.paid) + " by distance travelled.", true);
            return true;
        }
        if ("missing".equals(st) && elapsed < o.days + NEX_MISSING_DAYS) return false;
        // failed, missing long past its arrival, or "success" with no colony of yours there: lost, no refund
        String sys = p != null && p.getStarSystem() != null ? p.getStarSystem().getId() : null;
        if (sys != null) skip(d, sys, SKIP_DAYS);
        skip(d, NO_NEX, SKIP_DAYS);
        SCAN.list = null;   // 0.3.9.0: scan again without the skipped system, by crew
        CALog.did(o.planetName + ": Colony expedition failed: " + ("missing".equals(st) ? "no word from the colony fleet" : "fleet lost, short of crew, or someone else first")
                + ". No Nexerelin refund. System blocked for " + Math.round(SKIP_DAYS) + " days. Autopilot crews only for the next "
                + Math.round(SKIP_DAYS) + " days.", true);
        return true;
    }

    /**
     * After a colony is founded: a Nexerelin colony goes to you (so it counts toward the colony limit), the colony goes on
     * Auto with the goal and a fast buildout above the expansion line, an administrator is seated when the limit needs one
     * (or hired at once when none is idle or on the way), and the colony is planned on the next daily pass.
     */
    static void afterFounding(CAData d, CASettings s, MarketAPI m, Order o) {
        if (NEX.equals(o.method) && Global.getSettings().getModManager().isModEnabled("nexerelin") && nexLoaded()) {
            try {
                if (CAExpansionNex.fixAdmin(m))
                    CALog.quiet(m.getName() + ": the governor Nexerelin's founding put in place was replaced by you, so the colony counts toward your colony limit");
            } catch (Throwable t) { CAStep.warn("expansion", "Nexerelin governor handover failed at " + m.getName(), t); }
        }
        d.expandFounded().add(o.planetId);
        CAData.Colony c = d.colony(m.getId());
        c.profile = profile(o.goal);
        CALog.did(m.getName() + ": Colony expedition founded the colony. " + o.plan + ", goal " + c.profile.label + ". On Auto.", true);
        CALog.quiet(m.getName() + ": founded by " + methodName(o.method) + " after " + Math.round(Global.getSector().getClock().getElapsedDaysSince(o.sent))
                + " days for " + Misc.getDGSCredits(o.paid) + " + " + Misc.getDGSCredits(o.fee) + " fee (" + o.why + ")");
        CADevelopment.atFounding(m, c.profile);   // 0.3.31.0: Settings, Development plan
        if (s.expandBuildout()) CABuildout.start(m, buildoutFloor(s));
        else d.setMode(c, CAData.Mode.AUTO);
        if (!seatAt(d, m) && CAItems.overLimit() > 0 && CAItems.idleAdmins() == 0 && s.expandAdmins()) {
            // over the limit on arrival (an administrator left, a colony was captured): hire at once, CAOverLimit watches stability
            CAItems.ExpansionHire h = CAItems.expansionHire(s);
            if (h != null && CABuild.credits() - (h.price + h.fee) >= s.reserve) CAItems.hireForExpansion(d, s, h, m.getName());
        }
        CAAuto.nextPass.remove(m.getId());
        CACache.bump("new colony " + m.getName());
        SCAN.list = null;
    }

    /** The credits a fast buildout on a new colony keeps: the expansion line (the Idle money tier's exit line on the ladder), at least the reserve. */
    static float buildoutFloor(CASettings s) {
        int line = lineIndex(s);
        if (line > 0) return Math.max(s.reserve, Math.max(CASurplus.line(s), s.reserve) + CASettings.EXPAND_LINES[line]);
        float net = 0f, keep = 0f;
        try { net = CABudget.netIncome(s); keep = CABudget.committed() + CABudget.runway(s); } catch (Throwable ignored) { }
        return s.reserve + keep + CATuning.TIER_EXIT * CARich.lines(net)[CARich.T2];
    }

    /** Daily: an administrator who has arrived goes to a colony Auto-expansion founded, when the limit or the stability floor needs one. */
    static void seat(CAData d, CASettings s) {
        if (d.expandFounded == null || d.expandFounded.isEmpty()) return;
        Boolean need = null;   // 0.3.9.0: the colony limit and the floor are read once a day
        for (String pid : new ArrayList<String>(d.expandFounded)) {
            PlanetAPI p = planet(pid);
            MarketAPI m = p == null ? null : p.getMarket();
            if (m == null || !m.isPlayerOwned() || m.isPlanetConditionMarketOnly()) { d.expandFounded.remove(pid); continue; }   // lost or gone
            if (!CAItems.governedByYou(m)) continue;
            if (need == null) need = CAItems.overLimit() > 0 || governedBelowFloor();
            if (need && CAItems.seatForExpansion(d, m)) return;   // one a day, like the other administrator moves
        }
    }

    static boolean seatAt(CAData d, MarketAPI m) {
        if (!CAItems.governedByYou(m)) return false;
        if (!(CAItems.overLimit() > 0 || governedBelowFloor())) return false;
        return CAItems.seatForExpansion(d, m);
    }

    static boolean governedBelowFloor() {
        for (MarketAPI m : colonies()) {
            try { if (CAItems.governedByYou(m) && CAStability.below(m)) return true; } catch (Throwable ignored) { }
        }
        return false;
    }

    // ---------------- founding (the game's own steps) ----------------

    /**
     * The game's founding steps (PlanetSurveyPanel, research 05 section 2.3, checked by JTFoundLinkCheck), for an Autopilot
     * crew: the planet keeps its name; no goods leave your fleet (the crew brought them, paid at launch). Null when the planet
     * isn't an unclaimed, fully surveyed condition market any more. Fires the game's "player colonized" listeners like the
     * game does.
     */
    static MarketAPI found(PlanetAPI p) {
        if (p == null || p.getMarket() == null) return null;
        MarketAPI m = p.getMarket();
        if (!m.isPlanetConditionMarketOnly() || m.isInEconomy() || m.getSurveyLevel() != MarketAPI.SurveyLevel.FULL) return null;
        // 0.3.85.0 (H021): a step that throws before the market joins the economy leaves the planet as it was
        String planetFaction = p.getFaction() == null ? Factions.NEUTRAL : p.getFaction().getId(), marketFaction = m.getFactionId();
        int size = m.getSize();
        boolean deciv = m.hasCondition(Conditions.DECIVILIZED);
        try { return foundSteps(p, m); }
        catch (Throwable t) {
            if (!m.isInEconomy()) unfound(p, m, planetFaction, marketFaction, size, deciv);
            throw t;
        }
    }

    /** 0.3.85.0 (H021): takes back what foundSteps did to a planet whose market did not join the economy. */
    static void unfound(PlanetAPI p, MarketAPI m, String planetFaction, String marketFaction, int size, boolean deciv) {
        try { m.removeSubmarket(Submarkets.LOCAL_RESOURCES); } catch (Throwable ignored) { }
        try { m.removeSubmarket(Submarkets.SUBMARKET_STORAGE); } catch (Throwable ignored) { }
        try { if (m.hasIndustry(Industries.POPULATION)) m.removeIndustry(Industries.POPULATION, null, false); } catch (Throwable ignored) { }
        try { m.removeCondition(Conditions.POPULATION_3); } catch (Throwable ignored) { }
        try {
            if (deciv && !m.hasCondition(Conditions.DECIVILIZED)) { m.removeCondition(Conditions.DECIVILIZED_SUBPOP); m.addCondition(Conditions.DECIVILIZED); }
        } catch (Throwable ignored) { }
        try { m.getTariff().unmodifyFlat("default_tariff"); } catch (Throwable ignored) { }
        try { m.setSize(size); } catch (Throwable ignored) { }
        try { m.setPlayerOwned(false); } catch (Throwable ignored) { }
        try { m.setFactionId(marketFaction); } catch (Throwable ignored) { }
        try { p.setFaction(planetFaction); } catch (Throwable ignored) { }
        try { m.setPlanetConditionMarketOnly(true); } catch (Throwable ignored) { }
        CADiagnostics.LOG.warn(CADiagnostics.TAG + "founding at " + p.getName() + " failed before the colony existed; the planet is as it was");
    }

    static MarketAPI foundSteps(PlanetAPI p, MarketAPI m) {
        p.setFaction(Factions.PLAYER);
        m.setDaysInExistence(0f);
        m.setPlanetConditionMarketOnly(false);
        m.setFactionId(Factions.PLAYER);
        m.addCondition(Conditions.POPULATION_3);
        m.addIndustry(Industries.POPULATION);
        m.setFreePort(false);
        if (m.hasCondition(Conditions.DECIVILIZED)) {
            m.removeCondition(Conditions.DECIVILIZED);
            m.addCondition(Conditions.DECIVILIZED_SUBPOP);
        }
        m.setSize(3);
        m.addSubmarket(Submarkets.LOCAL_RESOURCES);
        m.addSubmarket(Submarkets.SUBMARKET_STORAGE);
        SubmarketAPI st = m.getSubmarket(Submarkets.SUBMARKET_STORAGE);
        if (st != null && st.getPlugin() instanceof StoragePlugin) ((StoragePlugin) st.getPlugin()).setPlayerPaidToUnlock(true);
        m.getTariff().modifyFlat("default_tariff", m.getFaction().getTariffFraction());
        // 10% to 20% of the crew stays at the colony, in its local resources (as the game does)
        Integer crew = outpostConsumed().get("crew");
        SubmarketAPI local = m.getSubmarket(Submarkets.LOCAL_RESOURCES);
        if (crew != null && local != null && local.getCargo() != null) local.getCargo().addCrew((int) (crew * (0.1f + 0.1f * (float) Math.random())));
        p.setMarket(m);
        m.setPrimaryEntity(p);
        m.setPlayerOwned(true);
        Global.getSector().getEconomy().addMarket(m, true);
        Global.getSector().getEconomy().tripleStep();
        m.advance(0f);
        m.getConstructionQueue().addToEnd(Industries.SPACEPORT, 0);
        ListenerUtil.reportPlayerColonizedPlanet(p);
        return m;
    }

    // ---------------- candidates ----------------

    /** What a scan reads once: your colonies and systems, the capital, the scope and lists. Not saved. */
    static final class Ctx {
        final List<MarketAPI> colonies = new ArrayList<MarketAPI>();
        final Map<StarSystemAPI, Integer> mine = new HashMap<StarSystemAPI, Integer>();
        final List<MarketAPI> hostile = new ArrayList<MarketAPI>();
        final Set<String> targeted = new HashSet<String>(), ordered = new HashSet<String>(), tasc = new HashSet<String>();
        MarketAPI capital;
        int scope;
        boolean nex, leagueCounts;
        String commission, settlement;
        CACrisis.Base meter;
        float adminMonthly;
        Map<String, Long> skip;
        long now;
        /** 0.3.40.0: spare Coronal Portals (Autopilot Storage and your cargo), counted on first use; -1 not yet. */
        float portals = -1f;
    }

    static Ctx ctx(CAData d, CASettings s) { return ctx(d, s, true); }

    /**
     * 0.3.9.0: full false is the light context for blocked() alone (checkPending, launch, an arrival, best): no hostile
     * markets, crisis meter, League flag or administrator cost, which only score() reads.
     */
    static Ctx ctx(CAData d, CASettings s, boolean full) {
        Ctx x = new Ctx();
        x.colonies.addAll(CAArkship.settled(colonies()));
        for (MarketAPI m : x.colonies) {
            StarSystemAPI sys = m.getStarSystem();
            if (sys == null) continue;
            Integer n = x.mine.get(sys);
            x.mine.put(sys, n == null ? 1 : n + 1);
        }
        try { x.capital = CACapital.capital(); } catch (Throwable ignored) { }
        if (x.capital == null && !x.colonies.isEmpty()) x.capital = x.colonies.get(0);
        x.scope = widest(s);   // 0.3.54.0: a scan sets its own (scan); every other check takes a planet a wider scan found
        x.nex = Global.getSettings().getModManager().isModEnabled("nexerelin") && nexLoaded();
        if (x.nex) {
            try { x.targeted.addAll(CAExpansionNex.targeted()); } catch (Throwable t) { CAStep.warn("expansion", "Nexerelin colony targets failed", t); }
        }
        for (Order o : d.expandOrders()) if (o.planetId != null) x.ordered.add(o.planetId);
        try { for (CATascStations.Order o : d.tascOrders()) if (o.gasGiantId != null) x.tasc.add(o.gasGiantId); } catch (Throwable ignored) { }
        try { x.commission = Misc.getCommissionFactionId(); } catch (Throwable ignored) { }
        x.settlement = d.settleExpeditionPlanet;
        x.skip = d.expandSkip();
        x.now = Global.getSector().getClock().getTimestamp();
        if (!full) return x;
        for (MarketAPI o : Global.getSector().getEconomy().getMarketsCopy()) {
            try {
                if (o.isPlayerOwned() || o.getFaction() == null || o.getPrimaryEntity() == null || o.isHidden()) continue;
                if (o.getFaction().isHostileTo(Factions.PLAYER)) x.hostile.add(o);
            } catch (Throwable ignored) { }
        }
        try { x.meter = CACrisis.meter(); } catch (Throwable ignored) { }
        x.leagueCounts = leagueCounts();
        // past the limit the new colony costs an administrator's salary, and the hire spread over three years
        Room r = room(d, s);
        if (r.hire || r.governed + r.pending + 1 > r.max) {
            CAItems.ExpansionHire h = r.hire ? CAItems.expansionHire(s) : null;
            float salary = 2500f;
            try { salary = Global.getSettings().getInt("adminSalaryTier0"); } catch (Throwable ignored) { }
            x.adminMonthly = (h != null ? h.salary : salary) + (h != null ? (h.price + h.fee) / 36f : 0f);
        }
        return x;
    }

    /** The Persean League's crisis counts colonies now (not a member, its blockade not beaten). */
    static boolean leagueCounts() {
        try { return !PerseanLeagueMembership.isLeagueMember() && !PerseanLeagueMembership.isDefeatedBlockadeOrPunEx(); }
        catch (Throwable t) { return true; }
    }

    /** Your colonies (not Nexerelin outposts). */
    static List<MarketAPI> colonies() {
        List<MarketAPI> out = new ArrayList<MarketAPI>();
        try {
            for (MarketAPI m : Misc.getPlayerMarkets(false)) if (!CAEngine.isOutpost(m)) out.add(m);
        } catch (Throwable t) { CAStep.warn("expansion", "colony list failed", t); }
        return out;
    }

    /** The candidates, best first, from the scan kept SCAN_DAYS (refresh: scan now). 0.3.9.0: the uncalled (CASettings, boolean) form is gone. */
    static List<Prospect> prospects(CAData d, CASettings s, boolean refresh) {
        int base = scope(s), wide = widest(s);
        String key = base + ":" + wide + ":" + s.expandGoal + ":" + s.expandMethod + ":" + colonies().size();
        boolean same = key.equals(SCAN.key);
        boolean kept = SCAN.list != null && same && CATime.fresh(SCAN_STAMP, SCAN_DAYS);
        // 0.3.54.0: a kept scan with no planet that pays is followed by one a step wider (one scan a call; your Scan button
        // looks all the way out at once). Once wider, it stays there until the settings or the number of colonies change
        boolean widen = kept && SCAN.at < wide && !anyPays(SCAN.list);
        if (!refresh && kept && !widen) return SCAN.list;
        int sc = nextScope(base, wide, same ? SCAN.at : -1, widen);
        for (;;) {
            SCAN.list = scan(d, s, sc);
            SCAN.at = sc;
            if (!refresh || sc >= wide || anyPays(SCAN.list)) break;
            sc++;
        }
        SCAN.key = key;
        CATime.stamp(SCAN_STAMP);
        return SCAN.list;
    }

    /** The scan, or null when there is none kept (for the page, which never scans by itself). */
    static List<Prospect> cached() {
        return SCAN.list != null && CATime.fresh(SCAN_STAMP, SCAN_DAYS) ? SCAN.list : null;
    }

    /**
     * The best candidate that pays, or null. 0.3.9.0: each is checked again (blocked, light context): the scan is kept
     * SCAN_DAYS, and a planet blocked since (a proposal just dropped) was proposed again the same day.
     */
    static Prospect best(CAData d, CASettings s, boolean refresh) { return best(d, s, refresh, false); }

    /** 0.3.62.0: homeOnly: only planets in systems you hold (a siege or an invasion on its way). A candidate pays or is affordable. */
    static Prospect best(CAData d, CASettings s, boolean refresh, boolean homeOnly) {
        Ctx x = null;
        for (Prospect p : prospects(d, s, refresh)) {
            if (!p.candidate() || !(p.location > 0f) || (homeOnly && !p.sameSystem)) continue;
            if (x == null) x = ctx(d, s, false);
            if (blocked(planet(p.planetId), s, x, false) == null) return p;
        }
        return null;
    }

    /** 0.3.54.0: the most planets one scan scores, the nearest to a colony first (the widest scope reads every system). */
    static final int SCAN_CAP = 40;

    // ---------------- 0.3.62.0: the projection, the three to pick from, war ----------------

    /** The share of the money in reach that founding and terraforming a colony may take; High profile on Auto takes more. */
    static final float FUNDS_SHARE = 0.5f, FUNDS_SHARE_HIGH = 0.8f;

    /** High profile with New colonies on Auto: half the wait, two expeditions at once, more of the money in reach. */
    static boolean aggressive(CASettings s) {
        try { return mode(s) == 2 && CAProfile.match(s) == CAProfile.HIGH; } catch (Throwable t) { return false; }
    }

    /** Pure: the money out until the planet is ready: the expedition and first buildings, the projects with their structures, and its loss while they run. */
    static float outlay(float founding, float fixCost, float fixDays, float valueNow) {
        return Math.max(0f, founding) + Math.max(0f, fixCost) + Math.max(0f, -valueNow) * Math.max(0f, fixDays) / 30f;
    }

    /** Pure: the money in reach until then: the credits over the reserve and the net income of those months. */
    static float funds(float credits, float reserve, float net, float fixDays) {
        return Math.max(0f, credits - reserve) + Math.max(0f, net) * Math.max(0f, fixDays) / 30f;
    }

    /** Pure: affordable: worth more than `least` a month once ready, with the outlay within `share` of the funds. */
    static boolean affordable(float valueAfter, float least, float outlay, float funds, float share) {
        return valueAfter > Math.max(0f, least) && outlay <= share * funds;
    }

    /** Pure: the worth with the hazard cost of the conditions left. */
    static float valueAfter(float value, float hazardNow, float hazardThen) { return value + hazardNow - hazardThen; }

    /** Pure: Surplus terraforming is on (0 Max output, 1 Pays back in 10 years, 2 Off) and a surplus line is set. */
    static boolean terraforms(int surplusTerraform, float surplusLine) { return surplusTerraform < 2 && surplusLine > 0f; }

    /** Pure: another faction's claim or bigger holding blocks a planet, except in a system you hold while that faction is hostile to you. */
    static boolean claimBlocks(boolean yours, boolean hostile) { return !(yours && hostile); }

    static boolean hostileId(String faction) {
        try { return Global.getSector().getFaction(faction).isHostileTo(Factions.PLAYER); } catch (Throwable t) { return false; }
    }

    /**
     * The projection for a candidate: each hazard condition a Terraforming Made Easy project removes (CATerraSim.moves on the
     * project table), on a structure research and the build menu allow at your capital. The price is the projects' and each
     * structure's once; the days are the longest structure's (its build, then its projects one after another).
     */
    static void project(Prospect r, MarketAPI m, float growthWeight) {
        if (!Global.getSettings().getModManager().isModEnabled("terraformingmadeeasy")) return;
        CASettings s = CAData.settings();
        if (s == null || !terraforms(s.surplusTerraform, CASurplus.line(s))) return;   // Surplus terraforming runs the projects at the new colony
        if (CALimits.terraOff()) return;   // 0.3.84.0
        MarketAPI cap = CACapital.capital();
        if (cap == null) return;
        Map<String, Float> days = new HashMap<String, Float>();
        float removed = 0f, time = CATme.buildTimeMult();
        for (CATerraSim.Move mv : CATerraSim.moves(CATerraform.conditions(m), CATerraform.gasGiant(m), CAWorldPlanner.rows().values(), new HashSet<String>(),
                CATme.buildCostMult(), CATme.removalCostMult())) {
            Float hz = CAConditions.HAZARD.get(mv.condition);
            if (mv.add || hz == null || hz <= 0f) continue;
            Float sofar = days.get(mv.structure);
            if (sofar == null) {
                if (!CATerraformSurplus.buildable(cap, mv.structure)) continue;
                com.fs.starfarer.api.loading.IndustrySpecAPI sp = Global.getSettings().getIndustrySpec(mv.structure);
                r.fixCost += sp.getCost();
                sofar = sp.getBuildTime();
            }
            days.put(mv.structure, sofar + mv.days * (time > 0f ? time : 1f));
            r.fixCost += mv.cost;
            r.fixes++;
            removed += hz;
        }
        for (float v : days.values()) r.fixDays = Math.max(r.fixDays, v);
        if (r.fixes > 0) r.valueAfter = valueAfter(r.value, r.hazard, hazardCost(m.getHazardValue() - removed, growthWeight));
    }

    /** The best n candidates that can be sent now (not blocked, a way to send them, the money there), best first. */
    static List<Prospect> top(CAData d, CASettings s, int n, boolean homeOnly, Money money) {
        List<Prospect> out = new ArrayList<Prospect>();
        Ctx x = null;
        for (Prospect p : prospects(d, s, false)) {
            if (out.size() >= n) break;
            if (!p.candidate() || !(p.location > 0f) || (homeOnly && !p.sameSystem)) continue;
            if (x == null) x = ctx(d, s, false);
            if (blocked(planet(p.planetId), s, x, false) != null) continue;
            ExpansionCost c = costFor(d, s, p);
            if (c.why != null || afford(money, c.total, lineIndex(s) == 0) != null) continue;
            out.add(p);
        }
        return out;
    }

    static List<Prospect> scan(CAData d, CASettings s, int sc) {
        final Ctx x = ctx(d, s);
        x.scope = Math.max(0, Math.min(MAX_SCOPE, sc));
        SCAN.blocked.clear();
        List<Prospect> out = new ArrayList<Prospect>();
        boolean rich = false;
        try { rich = money(s).rich; } catch (Throwable ignored) { }
        List<PlanetAPI> open = new ArrayList<PlanetAPI>();
        for (StarSystemAPI sys : systemsInScope(x)) {
            for (PlanetAPI p : sys.getPlanets()) {
                if (p.isStar()) continue;
                try {
                    String b = blocked(p, s, x, false);
                    if (b != null) { count(b); continue; }
                    open.add(p);
                } catch (Throwable t) { CAStep.warn("expansion scan", "candidate check failed at " + p.getName(), t); }
            }
        }
        if (open.size() > SCAN_CAP) {
            final Map<PlanetAPI, Float> ly = new HashMap<PlanetAPI, Float>();
            for (PlanetAPI p : open) ly.put(p, lyToColony(p, x));
            Collections.sort(open, new Comparator<PlanetAPI>() {
                public int compare(PlanetAPI a, PlanetAPI b) { return Float.compare(ly.get(a), ly.get(b)); }
            });
            open = new ArrayList<PlanetAPI>(open.subList(0, SCAN_CAP));
        }
        for (PlanetAPI p : open) {
            try {
                Prospect r = score(p, s, x, rich);
                if (r != null) out.add(r);
            } catch (Throwable t) { CAStep.warn("expansion scan", "candidate check failed at " + p.getName(), t); }
        }
        Collections.sort(out, new Comparator<Prospect>() {
            public int compare(Prospect a, Prospect b) {
                if (a.candidate() != b.candidate()) return a.candidate() ? -1 : 1;
                int c = Float.compare(b.score(), a.score());
                return c != 0 ? c : b.coloniesThere - a.coloniesThere;
            }
        });
        CALog.quiet("Auto-expansion: scanned " + CASettings.EXPAND_SCOPE_NAMES[x.scope] + ": " + out.size() + " candidates, " + total(SCAN.blocked) + " planets ruled out");
        return out;
    }

    static void count(String reason) {
        Integer n = SCAN.blocked.get(reason);
        SCAN.blocked.put(reason, n == null ? 1 : n + 1);
    }

    static int total(Map<String, Integer> m) {
        int n = 0;
        for (Integer v : m.values()) n += v;
        return n;
    }

    /** The systems in scope: yours; with scope 1 those within NEAR_LY of one; with scope 2 also those within CAPITAL_LY of the capital; with scope 3 all. */
    static Set<StarSystemAPI> systemsInScope(Ctx x) {
        Set<StarSystemAPI> out = new LinkedHashSet<StarSystemAPI>(x.mine.keySet());
        if (x.scope < 1) return out;
        if (x.scope >= MAX_SCOPE) { out.addAll(Global.getSector().getStarSystems()); return out; }   // 0.3.54.0
        org.lwjgl.util.vector.Vector2f capAt = x.capital == null ? null : x.capital.getLocationInHyperspace();   // 0.3.82.0: also an Arkship's on its way
        for (StarSystemAPI sys : Global.getSector().getStarSystems()) {
            if (out.contains(sys)) continue;
            boolean in = false;
            for (StarSystemAPI m : x.mine.keySet()) if (Misc.getDistanceLY(sys.getLocation(), m.getLocation()) <= NEAR_LY) { in = true; break; }
            if (!in && x.scope >= 2 && capAt != null && Misc.getDistanceLY(sys.getLocation(), capAt) <= CAPITAL_LY) in = true;
            if (in) out.add(sys);
        }
        return out;
    }

    /**
     * Null when the planet may get a colony expedition, else why not. arrival: the check when a crew arrives (the scope, the
     * lists and the order itself don't count then).
     */
    static String blocked(PlanetAPI p, CASettings s, Ctx x, boolean arrival) {
        if (p == null || p.isStar()) return "Not a planet.";
        MarketAPI m = p.getMarket();
        StarSystemAPI sys = p.getStarSystem();
        if (m == null) return "Not surveyed.";
        if (sys == null) return "Not in a star system.";
        // the game's own founding rules
        String v = vanillaBlock(m.getSurveyLevel() == MarketAPI.SurveyLevel.FULL, m.isPlanetConditionMarketOnly() && !m.isInEconomy(),
                sys.hasTag(Tags.SYSTEM_CUT_OFF_FROM_HYPER), sys.hasTag(Tags.SYSTEM_ABYSSAL), sys.isDeepSpace(), Misc.hasUnexploredRuins(m));
        if (v != null) return v;
        // Nexerelin's colony rules (ColonyTargetValuator), read without Nexerelin
        if (sys.getMemoryWithoutUpdate().getBoolean("$nex_do_not_colonize") || m.getMemoryWithoutUpdate().getBoolean("$nex_do_not_colonize"))
            return "Marked not to be colonized.";
        if (p.hasTag(Tags.NOT_RANDOM_MISSION_TARGET) || m.isInvalidMissionTarget()) return "A mission site.";
        if (Misc.doesMarketHaveMissionImportantPeopleOrIsMarketMissionImportant(p)) return "Part of a mission.";
        if (m.hasCondition("pre_collapse_facility") && !m.getMemoryWithoutUpdate().getBoolean("$aotd_defeated_pcf")) return "A pre-collapse facility is still active.";
        if (m.hasCondition("VIC_VBomb_scar")) return "Virus-bombed.";
        String index = CAIndexMods.noColony(m);   // 0.3.3.2: Tahlan Shipworks' Kassadari Claim, Gladiator Society's The Gulf
        if (index != null) return index;
        if (m.isHidden()) return "Hidden.";
        // safety
        boolean yours = x.mine.containsKey(sys);
        if (nexusIn(sys)) return "A Remnant nexus is in the system.";
        boolean inhabited = !Global.getSector().getEconomy().getMarkets(sys).isEmpty();
        if (!inhabited) {
            for (CampaignFleetAPI f : sys.getFleets()) {
                if (f.isPlayerFleet() || f.getFaction() == null || f.getFaction().isPlayerFaction() || CASurvival.supportFleet(f)) continue;   // 0.3.0.9: support fleets too
                if (f.isStationMode()) return "A station that isn't yours is in the system.";
                if (CAEnforcers.threat(f) && f.getFleetPoints() > 25) return HOSTILE;   // 0.3.9.3: Sindrian Diktat raiders too, as pirates
            }
        }
        if (!yours && sys.hasTag(Tags.THEME_UNSAFE)) return "An unsafe system.";
        if (!yours && sys.hasPulsar()) return "A pulsar system.";
        // claims
        FactionAPI claim = null;
        try { claim = Misc.getClaimingFaction(p); } catch (Throwable ignored) { }
        if (claim != null && !claim.isPlayerFaction() && !claim.getId().equals(x.commission) && claimBlocks(yours, claim.isHostileTo(Factions.PLAYER)))
            return "Claimed by " + claim.getDisplayName() + ".";   // 0.3.62.0: not in a system you hold while that faction is hostile
        String owner = null;
        if (x.nex && Global.getSettings().getModManager().isModEnabled("nexerelin")) { try { owner = CAExpansionNex.systemOwner(sys); } catch (Throwable ignored) { } }
        else owner = biggestOwner(sys);
        if (owner != null && !Factions.PLAYER.equals(owner) && !owner.equals(x.commission) && !Factions.NEUTRAL.equals(owner) && claimBlocks(yours, hostileId(owner)))
            return "Another faction holds the system.";
        // Auto Colonies' own
        if (p.getId().equals(x.settlement) || settlementOn(p)) return "Holds your Frontiers settlement.";
        if (x.tasc.contains(p.getId())) return "A TASC siphon station is planned there.";
        // a Nexerelin colony expedition headed there (any faction's): founding first would make it invade or cost reputation
        if (x.targeted.contains(p.getId())) return "A colony expedition is already headed there.";
        if (arrival) return null;
        if (x.ordered.contains(p.getId())) return "A colony expedition is already headed there.";
        Long until = x.skip.get(p.getId());
        if (until != null && until == Long.MAX_VALUE) return "On your never list.";
        if (until != null && x.now < until) return "Skipped after a failed or rejected expedition.";
        Long sysUntil = x.skip.get(sys.getId());
        if (sysUntil != null && x.now < sysUntil) return "Its system is skipped after a lost colony fleet.";
        if (!inScope(p, x)) return "Outside the scope.";
        return null;
    }

    /** 0.3.9.0: blocked()'s reason for hostile fleets in an uninhabited system; an arriving crew waits on it (crewArrives). */
    static final String HOSTILE = "Hostile fleets in the system.";

    /** Pure: the game's founding rules (PlanetSurveyPanel's "Establish colony" button). Null when they allow a colony. */
    static String vanillaBlock(boolean full, boolean condOnly, boolean cutOff, boolean abyssal, boolean deep, boolean ruins) {
        if (!full) return "Not fully surveyed.";
        if (!condOnly) return "Already colonized.";
        if (cutOff) return "The system is cut off from hyperspace.";
        if (abyssal) return "In abyssal hyperspace.";
        if (deep) return "In deep space.";
        if (ruins) return "Unexplored ruins (explore them first).";
        return null;
    }

    static boolean nexusIn(StarSystemAPI sys) {
        try { return sys != null && RemnantHostileActivityFactor.getRemnantNexus(sys) != null; } catch (Throwable t) { return false; }
    }

    /** Without Nexerelin: the faction of the system's biggest market that isn't hidden, or null. */
    static String biggestOwner(StarSystemAPI sys) {
        MarketAPI best = null;
        for (MarketAPI m : Global.getSector().getEconomy().getMarkets(sys)) {
            if (m.isHidden() || m.getFaction() == null) continue;
            if (best == null || m.getSize() > best.getSize()) best = m;
        }
        return best == null ? null : best.getFactionId();
    }

    /** Whether a Random Assortment of Things settlement orbits this planet (its station entity, found without RAT's classes). */
    static boolean settlementOn(PlanetAPI p) {
        try {
            for (SectorEntityToken e : p.getContainingLocation().getAllEntities()) {
                if (!"rat_frontiers_settlement".equals(e.getCustomEntityType())) continue;
                if (e.getOrbitFocus() == p) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    static boolean inScope(PlanetAPI p, Ctx x) {
        if (x.mine.containsKey(p.getStarSystem())) return true;
        if (x.scope < 1) return false;
        if (x.scope >= MAX_SCOPE) return true;   // 0.3.54.0: any surveyed planet
        if (lyToColony(p, x) <= NEAR_LY) return true;
        return x.scope >= 2 && lyToCapital(p, x) <= CAPITAL_LY;
    }

    static float lyToColony(PlanetAPI p, Ctx x) {
        float best = Float.MAX_VALUE;
        for (MarketAPI m : x.colonies) if (m.getPrimaryEntity() != null) best = Math.min(best, Misc.getDistanceLY(p, m.getPrimaryEntity()));
        return best;
    }

    static float lyToCapital(PlanetAPI p, Ctx x) {
        if (x.capital == null || x.capital.getPrimaryEntity() == null) return lyToColony(p, x);
        return Misc.getDistanceLY(p, x.capital.getPrimaryEntity());
    }

    /** The candidate's plan, goal, value, location and cost. */
    static Prospect score(PlanetAPI p, CASettings s, Ctx x, boolean rich) {
        MarketAPI m = p.getMarket();
        StarSystemAPI sys = p.getStarSystem();
        Prospect r = new Prospect();
        r.planetId = p.getId(); r.planetName = p.getName(); r.systemId = sys.getId(); r.systemName = sys.getBaseName();
        r.sameSystem = x.mine.containsKey(sys);
        Integer there = x.mine.get(sys);
        r.coloniesThere = there == null ? 0 : there;
        // plan and goal: the plain plan (CAPlan.buildOwn on the condition market), or a Terraforming Made Easy world in reach
        CAData.Profile fixed = fixedGoal(s.expandGoal);
        CAData.Profile look = fixed != null ? fixed : CAData.Profile.BALANCED;
        CAPlan.Plan plain = null, world = null;
        try { plain = CAPlan.buildOwn(m, look, true); } catch (Throwable t) { CAStep.warn("expansion scan", "plan failed at " + p.getName(), t); }
        try { world = CAWorldPlanner.plan(m, look); } catch (Throwable t) { CAStep.warn("expansion scan", "world plan failed at " + p.getName(), t); }
        String planName = world != null ? world.name : plain != null && plain.name != null ? plain.name : "General Colony";
        boolean hive = world != null && ("tme_hive_world".equals(world.world) || "tme_paradise_world".equals(world.world));
        CAData.Profile goal = fixed != null ? fixed : bestFit(planName, hive);
        if (fixed == null && goal != look) {
            try { plain = CAPlan.buildOwn(m, goal, true); } catch (Throwable t) { CAStep.warn("expansion scan", "plan failed at " + p.getName(), t); }
        }
        r.plan = planName;
        r.goal = goal.name();
        boolean farms = false;
        if (plain != null) for (CAPlan.Step st : plain.steps) if ("farming".equals(st.id) || "aquaculture".equals(st.id)) farms = true;
        boolean hab = m.hasCondition(Conditions.HABITABLE);
        // value at size VALUE_SIZE
        List<String> got = new ArrayList<String>();
        r.deposits = deposits(m, hab || farms, got);
        r.deposits += CARogue.prospect(m, VALUE_SIZE, CAEngine.goalWeights(goal)[1], got);   // 0.3.2.1: Rogue Planets' storage deliveries and stability
        r.world = world != null && world.world != null ? worldBonus(world.world, goal) : 0f;
        float[] w = CAEngine.goalWeights(goal);
        r.hazard = hazardCost(m.getHazardValue(), w[6]);
        r.crisis = x.leagueCounts ? crisisCost(x.meter, leagueDelta(VALUE_SIZE)) : 0f;
        r.admin = x.adminMonthly;
        int h = 0, size = 0;
        for (MarketAPI o : x.hostile) {
            if (Misc.getDistanceLY(p, o.getPrimaryEntity()) > THREAT_LY) continue;
            h++; size += o.getSize();
        }
        r.threat = threatCost(h, size);
        r.value = valueOf(r.deposits, hab, r.world, r.hazard, r.crisis, r.admin, r.threat, CASurvival.keptShare());   // 0.3.0.9: survival mode's corruption
        // 0.3.38.0: a usable Coronal Hypershunt in reach with a Coronal Portal to spare, and the system's other good sites
        r.shunt = shuntSlot(p, x);
        List<Float> others = otherSites(p, sys, s, x);
        r.sites = others.size();
        r.neighbors = neighborBonus(others);
        float kept = CASurvival.keptShare();
        r.value += (r.shunt + r.neighbors) * (kept >= 0f && kept < 1f ? kept : 1f);
        // location
        r.ly = lyToColony(p, x);
        r.lyCapital = lyToCapital(p, x);
        r.location = locationMult(r.sameSystem, r.ly, r.lyCapital, x.scope);
        MarketAPI near = nearest(p, x.colonies);
        r.near = near == null ? null : near.getName();
        // cost: the method it would use today
        r.method = CREW;
        r.cost = crewCost(r.ly, goods());
        if (x.nex && Global.getSettings().getModManager().isModEnabled("nexerelin") && CABreaker.allowed(BREAKER) && s.expandMethod == 0 && !skipped(x.skip, x.now, NO_NEX)) {
            try {
                float fp = CASurplus.rich(s) ? NEX_FP_RICH : NEX_FP;
                if (CAExpansionNex.available(s, fp) && CAExpansionNex.source(p) != null) { r.method = NEX; r.cost = CAExpansionNex.cost(fp); }
            } catch (Throwable ignored) { }
        }
        r.fee = CABudget.constructionFee(s, r.cost);
        r.steps = stepsCost(plain, 2);
        r.payback = r.value > 0f ? (r.total() + r.steps) / r.value : Float.MAX_VALUE;
        r.pays = pays(r.value, r.total() + r.steps, rich);
        // 0.3.62.0: the projection: the hazards Terraforming Made Easy can remove, their price and days, and the worth after
        r.valueAfter = r.value;
        try { project(r, m, w[6]); } catch (Throwable t) { CAStep.warn("expansion scan", "terraforming projection failed at " + p.getName(), t); }
        boolean bold = aggressive(s);
        r.outlay = outlay(r.total() + r.steps, r.fixCost, r.fixDays, r.value);
        r.affordable = affordable(r.valueAfter, rich || bold || CAEndgame.on(s) ? 0f : MIN_VALUE, r.outlay,
                funds(CABuild.credits(), s.reserve, CABudget.netIncome(s), r.fixDays), bold ? FUNDS_SHARE_HIGH : FUNDS_SHARE);
        // the reason, short
        StringBuilder why = new StringBuilder();
        for (int i = 0; i < Math.min(3, got.size()); i++) why.append(i == 0 ? "" : ", ").append(got.get(i));
        if (hab) why.append(why.length() == 0 ? "" : ", ").append("habitable");
        if (r.world > 0f) why.append(why.length() == 0 ? "" : ", ").append(world.name).append(" in reach");
        if (r.shunt > 0f) why.append(why.length() == 0 ? "" : ", ").append("Coronal Hypershunt in reach");
        if (r.neighbors > 0f) why.append(why.length() == 0 ? "" : ", ").append(r.sites).append(r.sites == 1 ? " more site" : " more sites").append(" in the system");
        if (why.length() == 0) why.append("no deposits");
        why.append(r.sameSystem ? "; same system as " + r.near : "; " + Math.round(r.ly) + " ly from " + r.near);
        r.reason = why.toString();
        return r;
    }

    static MarketAPI nearest(PlanetAPI p, List<MarketAPI> colonies) {
        MarketAPI best = null;
        float bd = Float.MAX_VALUE;
        for (MarketAPI m : colonies) {
            if (m.getPrimaryEntity() == null) continue;
            float ly = Misc.getDistanceLY(p, m.getPrimaryEntity());
            if (ly < bd) { bd = ly; best = m; }
        }
        return best;
    }

    static CAData.Profile fixedGoal(int goal) {
        CAData.Profile[] all = CAData.Profile.values();
        return goal >= 1 && goal <= all.length ? all[goal - 1] : null;
    }

    static CAData.Profile profile(String name) {
        try { return name == null ? CAData.Profile.BALANCED : CAData.Profile.valueOf(name); } catch (Throwable t) { return CAData.Profile.BALANCED; }
    }

    static String goalLabel(String name) { return profile(name).label; }

    /**
     * Pure: the goal a plan fits best (research 05 section 6.3): Forge to War production; Fortress, Bastion and a Death World
     * to Security; Paradise to Money, or Rapid growth when it's a Terraforming Made Easy hive or paradise world; a Hive
     * World to Rapid growth; a Waste World to Self-sufficiency; Mining Colony, Fuel Depot and Trade Hub to Money; anything
     * else Balanced.
     */
    static CAData.Profile bestFit(String planName, boolean hive) {
        String n = planName == null ? "" : planName.toLowerCase(Locale.ROOT);
        if (n.contains("forge")) return CAData.Profile.WAR;
        if (n.contains("fortress") || n.contains("bastion") || n.contains("death")) return CAData.Profile.SECURITY;
        if (n.contains("hive")) return CAData.Profile.GROWTH;
        if (n.contains("paradise")) return hive ? CAData.Profile.GROWTH : CAData.Profile.INCOME;
        if (n.contains("waste")) return CAData.Profile.SELF;
        if (n.contains("mining") || n.contains("fuel") || n.contains("trade")) return CAData.Profile.INCOME;
        return CAData.Profile.BALANCED;
    }

    /**
     * 0.3.66.0: planet features that give a colony goods without a building (Vaults of Knowledge: a Logistics Boneyard and
     * Crashed Ring Segments add to what the population makes). Condition id to commodity and units, in pairs. The +25%
     * hazard of each is in the planet's hazard already.
     */
    static final Map<String, Object[]> FEATURES = new HashMap<String, Object[]>();
    static {
        FEATURES.put("aotd_logistic_boneyards", new Object[]{"metals", 4, "rare_metals", 2});
        FEATURES.put("aotd_crashed_ring_segmnets", new Object[]{"metals", 3, "heavy_machinery", 3});
    }

    /** Pure: a feature's goods at these prices (units times price, summed); 0 for a condition that isn't one. */
    static float featureGoods(String cond, java.util.function.ToDoubleFunction<String> price) {
        Object[] f = FEATURES.get(cond);
        if (f == null) return 0f;
        float v = 0f;
        for (int i = 0; i + 1 < f.length; i += 2) v += ((Integer) f[i + 1]) * (float) price.applyAsDouble((String) f[i]);
        return v;
    }

    /** Credits a month of the planet's deposits at VALUE_SIZE (food only on a habitable world or with a farming plan). */
    static float deposits(MarketAPI m, boolean food, List<String> names) {
        float v = 0f;
        for (MarketConditionAPI c : m.getConditions()) {
            String id = c.getId();
            float goods = featureGoods(id, com0 -> basePrice(com0));   // 0.3.66.0
            if (goods > 0f) {
                v += goods * CAEngine.unitValue * DEPOSIT_SHARE;
                if (names != null) names.add(CAConditions.name(id).toLowerCase(Locale.ROOT));
                continue;
            }
            String com = CAConditions.depositCommodity(id);
            if (com == null) continue;
            if ("food".equals(com) && !food) continue;
            if (!"food".equals(com) && CARogue.onlyFarming(m)) continue;   // 0.3.2.1: Rogue Planets' Fragile Biosphere allows Farming only
            Integer u = depositUnitsAt(id, VALUE_SIZE);
            if (u == null || u <= 0) continue;
            v += u * basePrice(com) * CAEngine.unitValue * DEPOSIT_SHARE;
            if (names != null) names.add(CAConditions.name(id).toLowerCase(Locale.ROOT));
        }
        return v;
    }

    /** Units a deposit condition gives its industry at this colony size (CAConditions.depositUnits with a size); null if it isn't one. */
    static Integer depositUnitsAt(String cond, int size) {
        String com = ResourceDepositsCondition.COMMODITY.get(cond);
        Integer mod = ResourceDepositsCondition.MODIFIER.get(cond);
        if (com == null || mod == null) { com = CAEngine.DEPOSIT.get(cond); mod = CAEngine.DEPOSIT_MOD.get(cond); }
        if (com == null || mod == null) return null;
        Integer base = ResourceDepositsCondition.BASE_MODIFIER.get(com);
        if (base == null) base = CAEngine.BASE_MOD.containsKey(com) ? CAEngine.BASE_MOD.get(com) : 0;
        int sz = ResourceDepositsCondition.BASE_ZERO.contains(com) ? 0 : size;
        return sz + base + mod;
    }

    /** A reachable Terraforming Made Easy world: WORLD_SHARE of CAConditions' bonus (20,000, and 60,000 more when it fits the goal). */
    static float worldBonus(String world, CAData.Profile goal) {
        CAData.Profile[] fits = CAConditions.WORLD_FITS.get(world);
        if (fits == null) return 0f;
        float v = 20000f;
        for (CAData.Profile f : fits) if (f == goal) v += 60000f;
        return WORLD_SHARE * v;
    }

    /** Pure: hazard costs upkeep (UPKEEP_REF per +100%) and growth (as CAConditions.value); under 100% it's a gain. */
    static float hazardCost(float hazardValue, float growthWeight) {
        float over = hazardValue - 1f;
        return over * UPKEEP_REF + over * 10f * growthWeight / 2f;
    }

    /** Pure: the Persean League's monthly progress from one of your colonies at this size (StandardPerseanLeagueActivityCause). */
    static int leagueDelta(int size) {
        if (size <= 4) return size;
        if (size == 5) return size + 2;
        if (size == 6) return size + 4;
        return size + 6;
    }

    /** Credits a month that `delta` more monthly League progress costs (CACrisis.progressCost: the multiplier, the cap, Low profile's x10). */
    static float crisisCost(CACrisis.Base meter, int delta) {
        try {
            if (meter == null) return delta * CACrisis.pointCost();
            return CACrisis.progressCost(meter, meter.raw, meter.raw + delta);
        } catch (Throwable t) { return 0f; }
    }

    /** Pure: nearby hostile markets as a monthly cost, 0.1 each and 0.02 per size, at most THREAT_CAP, times THREAT_REF. */
    static float threatCost(int hostileMarkets, int totalSize) {
        return Math.min(THREAT_CAP, 0.1f * hostileMarkets + 0.02f * totalSize) * THREAT_REF;
    }

    /** The system's other good sites count this share of their value, the best NEIGHBOR_MAX of them (judgment: colonies in one system share defense and stable locations). */
    static final float NEIGHBOR_SHARE = 0.1f;
    static final int NEIGHBOR_MAX = 3;

    /** Pure (0.3.38.0): NEIGHBOR_SHARE of the best NEIGHBOR_MAX sites' values. */
    static float neighborBonus(List<Float> values) {
        List<Float> v = new ArrayList<Float>(values);
        Collections.sort(v, Collections.reverseOrder());
        float sum = 0f;
        for (int i = 0; i < Math.min(NEIGHBOR_MAX, v.size()); i++) sum += Math.max(0f, v.get(i));
        return NEIGHBOR_SHARE * sum;
    }

    /** The values (deposits and the habitable bonus at VALUE_SIZE) of the system's other surveyed, unsettled planets that have any. */
    static List<Float> otherSites(PlanetAPI p, StarSystemAPI sys, CASettings s, Ctx x) {
        List<Float> out = new ArrayList<Float>();
        if (sys == null) return out;
        for (PlanetAPI o : sys.getPlanets()) {
            if (o == p || o.isStar()) continue;
            MarketAPI om = o.getMarket();
            if (om == null || om.isInEconomy() || om.getSurveyLevel() != MarketAPI.SurveyLevel.FULL) continue;
            try { if (blocked(o, s, x, false) != null) continue; } catch (Throwable t) { continue; }   // a planet that can't be settled adds nothing
            boolean hab = om.hasCondition(Conditions.HABITABLE);
            float v = deposits(om, hab, null) + (hab ? HAB_BONUS : 0f);
            if (v > 0f) out.add(v);
        }
        return out;
    }

    /** Pure (0.3.38.0): what a vanilla Light Industry makes at this size, in base price: domestic goods at the size, luxury goods at size - 2. */
    static float slotPrice(int size) { return size * 50f + Math.max(0, size - 2) * 100f; }

    /**
     * 0.3.38.0: a Coronal Portal gives a colony within 10 ly of a usable Coronal Hypershunt one more industry slot
     * (ItemEffectsRepo.CORONAL_PORTAL). Counted only with a portal in Autopilot Storage or your cargo, at a vanilla Light
     * Industry's output at VALUE_SIZE, on the deposits' scale.
     */
    static float shuntSlot(PlanetAPI p, Ctx x) {
        try {
            if (x.portals < 0f) {   // once a scan
                float spare = CAStores.count(com.fs.starfarer.api.impl.campaign.ids.Items.CORONAL_PORTAL);
                CampaignFleetAPI pf = Global.getSector().getPlayerFleet();
                if (pf != null) spare += pf.getCargo().getQuantity(com.fs.starfarer.api.campaign.CargoAPI.CargoItemType.SPECIAL,
                        new com.fs.starfarer.api.campaign.SpecialItemData(com.fs.starfarer.api.impl.campaign.ids.Items.CORONAL_PORTAL, null));
                x.portals = spare;
            }
            if (x.portals < 1f) return 0f;
            com.fs.starfarer.api.util.Pair<SectorEntityToken, Float> tap =
                    com.fs.starfarer.api.impl.campaign.econ.impl.PopulationAndInfrastructure.getNearestCoronalTap(p.getLocationInHyperspace(), true);
            if (tap == null || tap.one == null || tap.two == null || tap.two > com.fs.starfarer.api.impl.campaign.econ.impl.ItemEffectsRepo.CORONAL_TAP_LIGHT_YEARS) return 0f;
            return slotPrice(VALUE_SIZE) * CAEngine.unitValue * DEPOSIT_SHARE;
        } catch (Throwable t) { return 0f; }
    }

    /** Pure: credits a month at VALUE_SIZE. */
    static float valueOf(float deposits, boolean habitable, float world, float hazard, float crisis, float admin, float threat) {
        return valueOf(deposits, habitable, world, hazard, crisis, admin, threat, 1f);
    }

    /**
     * Pure (0.3.0.9, JTExpansionCheck): credits a month at VALUE_SIZE with survival mode's corruption: the income parts
     * (deposits, the habitable bonus, a Terraforming Made Easy world) count at `kept`, the share of one more credit of colony
     * income kept (CASurvival.keptShare, 1 outside survival mode); the costs (hazard upkeep and growth, crisis progress, the
     * administrator, threat) count in full. kept outside 0-1 or NaN counts as 1.
     */
    static float valueOf(float deposits, boolean habitable, float world, float hazard, float crisis, float admin, float threat, float kept) {
        float k = kept >= 0f && kept < 1f ? kept : 1f;
        return (deposits + (habitable ? HAB_BONUS : 0f) + world) * k - hazard - crisis - admin - threat;
    }

    /**
     * Pure: the location multiplier. Same system as a colony x1.3; within NEAR_LY of one x1.0 (scope 1 and up); farther x0.7
     * (scope 2, within CAPITAL_LY of the capital; scope 3, anywhere); out of scope 0. Then less PER_LY per light-year from
     * the capital, at least MIN_LOCATION.
     */
    static float locationMult(boolean same, float lyToColony, float lyToCapital, int scope) {
        float base;
        if (same) base = SAME_SYSTEM;
        else if (scope >= 1 && lyToColony <= NEAR_LY) base = NEAR;
        else if (scope >= MAX_SCOPE || (scope >= 2 && lyToCapital <= CAPITAL_LY)) base = FAR;   // 0.3.54.0: scope 3
        else return 0f;
        return base * Math.max(MIN_LOCATION, 1f - PER_LY * Math.max(0f, lyToCapital));
    }

    /**
     * Pure: pays back. At least MIN_VALUE a month and within PAYBACK_MONTHS; while rich any positive value, with the cost at RICH_PRICE.
     * 0.3.0.9: value is valueOf's, with survival mode's corruption taken off the income (so the 10,000 line and the payback
     * are on income you keep); cost is the expedition and the plan's first two buildings, which corruption doesn't touch.
     */
    static boolean pays(float value, float cost, boolean rich) {
        if (!(value > 0f)) return false;
        if (rich) return value * PAYBACK_MONTHS >= cost * CATuning.RICH_PRICE;
        return value >= MIN_VALUE && value * PAYBACK_MONTHS >= cost;
    }

    /** The first n buildings of the plan, at their build cost (the free Spaceport left out). */
    static float stepsCost(CAPlan.Plan plan, int n) {
        if (plan == null) return 0f;
        float v = 0f;
        int k = 0;
        for (CAPlan.Step st : plan.steps) {
            if (k >= n) break;
            if (st.kind != CAPlan.Kind.BUILD || "spaceport".equals(st.id) || "megaport".equals(st.id)) continue;
            try { v += Global.getSettings().getIndustrySpec(st.id).getCost(); k++; } catch (Throwable ignored) { }
        }
        return v;
    }

    /** 0.3.9.0: Approve asks again when the cost rose more than this share over the proposal's. */
    static final float PRICE_RISE = 0.1f;

    /** Pure, 0.3.9.0: the expedition's cost now is more than PRICE_RISE over the cost you were shown. */
    static boolean priceRose(float proposed, float now) { return now > proposed * (1f + PRICE_RISE) + 0.5f; }

    // ---------------- lists ----------------

    static void skip(CAData d, String id, float days) {
        if (id == null) return;
        long until = days >= Float.MAX_VALUE ? Long.MAX_VALUE : Global.getSector().getClock().getTimestamp() + (long) (days * DAY_MS);
        d.expandSkip().put(id, until);
    }

    static boolean skipped(CAData d, String id) {
        try { return skipped(d.expandSkip(), Global.getSector().getClock().getTimestamp(), id); } catch (Throwable t) { return false; }
    }

    /** Pure: an id is skipped until its stored game timestamp (Long.MAX_VALUE: always). */
    static boolean skipped(Map<String, Long> skip, long now, String id) {
        Long until = skip == null ? null : skip.get(id);
        return until != null && now < until;
    }

    /** Pure, 0.3.9.0 (CATidy.weekly): drops skip entries whose time is over; the never list (Long.MAX_VALUE) stays. Returns how many went. */
    static int tidySkip(Map<String, Long> skip, long now) {
        if (skip == null) return 0;
        int n = 0;
        for (Iterator<Map.Entry<String, Long>> it = skip.entrySet().iterator(); it.hasNext(); ) {
            Long until = it.next().getValue();
            if (until == null || (until != Long.MAX_VALUE && now >= until)) { it.remove(); n++; }
        }
        return n;
    }

    /** 0.3.9.0 (CASettlement): a colony expedition of yours is headed for this planet. */
    static boolean ordered(CAData d, String planetId) {
        if (planetId == null || d.expandOrders == null) return false;
        for (Order o : d.expandOrders) if (planetId.equals(o.planetId)) return true;
        return false;
    }

    static PlanetAPI planet(String id) {
        if (id == null) return null;
        SectorEntityToken e = Global.getSector().getEntityById(id);
        return e instanceof PlanetAPI ? (PlanetAPI) e : null;
    }

    /** The colony of yours on this planet, or null. */
    static MarketAPI colonyOn(String planetId) {
        PlanetAPI p = planet(planetId);
        MarketAPI m = p == null ? null : p.getMarket();
        return m != null && m.isPlayerOwned() && !m.isPlanetConditionMarketOnly() ? m : null;
    }

    static String methodName(String method) { return NEX.equals(method) ? "Nexerelin colony fleet" : "Autopilot crew"; }

    static String lower(String reason) {
        String r = reason.endsWith(".") ? reason.substring(0, reason.length() - 1) : reason;
        return r.isEmpty() ? r : Character.toLowerCase(r.charAt(0)) + r.substring(1);
    }

    static String nothingReason(CASettings s) {
        List<Prospect> l = cached();   // 0.3.0.9: only a scan still fresh (SCAN_DAYS); the counts below are that scan's
        if (l != null && !l.isEmpty()) return "No planet pays back within " + Math.round(PAYBACK_MONTHS) + " months or fits your money (best: " + l.get(0).planetName + ", "
                + Misc.getDGSCredits(l.get(0).value) + " a month).";
        String top = null;
        int n = 0;
        if (l != null) for (Map.Entry<String, Integer> e : SCAN.blocked.entrySet()) if (e.getValue() > n) { n = e.getValue(); top = e.getKey(); }
        return "No planet in scope (" + scannedName(s) + ") can take a colony" + (top != null ? "; mostly: " + lower(top) + " (" + n + ")" : "") + ".";
    }

    // ---------------- the Expansion page (wired by WS-F) ----------------

    /** The Expansion page: mode, status, colony limit, the proposal, expeditions under way, the best candidates. Never scans by itself. */
    public static void render(TooltipMakerAPI t, CAData d, CASettings s) {
        Color hl = Misc.getHighlightColor(), gray = Misc.getGrayColor(), base = Misc.getBasePlayerColor(), dark = Misc.getDarkPlayerColor();
        t.addPara("Auto-expansion: %s.", 6f, hl, modeName(s));   // 0.3.0.0 (WS-F3 fix pass 2): scope, money and method are in Settings, Advanced
        String st = SCAN.status != null && SCAN.statusDay == CATime.today() ? SCAN.status : mode(s) == 0 ? offReason(s) : null;
        if (st != null) t.addPara(st, gray, 4f);   // 0.3.8.6: no CALog.esc: plain addPara text and highlight values show as is
        try { String rs = CARelocate.statusLine(s); if (rs != null) t.addPara(rs, gray, 2f); } catch (Throwable ignored) { }   // 0.3.34.0
        try {
            Room r = room(d, s);
            t.addPara("Colonies governed by you: %s, %s without a penalty. Administrators: %s, %s idle.", 4f, hl,
                    String.valueOf(r.governed), String.valueOf(r.max), String.valueOf(r.admins), String.valueOf(r.idle));
            if (Global.getSettings().getModManager().isModEnabled("nexerelin") && nexLoaded()) {
                int[] pts = CAExpansionNex.points();
                if (pts != null) t.addPara("Nexerelin fleet request points: %s of %s.", 2f, hl, String.valueOf(pts[0]), String.valueOf(pts[1]));
            }
        } catch (Throwable ignored) { }
        if (d.expandPendingId != null) {
            t.addPara("Waiting for approval: %s for %s.", 8f, hl, d.expandPendingName, Misc.getDGSCredits(d.expandPendingCost));
            ButtonAPI a = t.addButton("Approve", new String[]{"expand", "approve", d.expandPendingId}, hl, dark, Alignment.MID, CutStyle.TL_BR, 120f, 22f, 4f);
            ButtonAPI rj = t.addButton("Reject", new String[]{"expand", "reject", d.expandPendingId}, base, dark, Alignment.MID, CutStyle.TL_BR, 120f, 22f, 0f);
            rj.getPosition().rightOfTop(a, 6f);
            CALog.endRow(t, a);
        }
        if (!d.expandOrders().isEmpty()) {
            t.addPara("Expeditions under way:", 8f);
            for (Order o : d.expandOrders()) {
                float left = Math.max(0f, o.days - Global.getSector().getClock().getElapsedDaysSince(o.sent));
                t.addPara("%s: %s, about %s days left.", 2f, hl, o.planetName, methodName(o.method), String.valueOf(Math.round(left)));
            }
        }
        List<Prospect> list = cached();
        ButtonAPI scan = t.addButton(list == null ? "Scan for candidates" : "Scan again", new String[]{"expand", "scan", ""}, base, dark, Alignment.MID, CutStyle.TL_BR, 200f, 22f, 8f);
        CALog.endRow(t, scan);
        if (list == null) { t.addPara("Not scanned.", gray, 4f); }
        else if (list.isEmpty()) { t.addPara(nothingReason(s), gray, 4f); }   // 0.3.8.6: shown as is
        else {
            t.addPara("Best candidates (value at size %s):", 6f, hl, String.valueOf(VALUE_SIZE));
            for (int i = 0; i < Math.min(TOP, list.size()); i++) {
                Prospect p = list.get(i);
                t.addPara("%s. %s, %s: %s, goal %s. %s a month. %s by %s (+ %s fee). Payback %s months.", 4f, hl,
                        String.valueOf(i + 1), p.planetName, p.systemName, p.plan, goalLabel(p.goal), Misc.getDGSCredits(p.value),
                        Misc.getDGSCredits(p.cost), methodName(p.method), Misc.getDGSCredits(p.fee),
                        p.payback >= 1000f ? "over 1,000" : String.valueOf(Math.max(1, Math.round(p.payback))));
                t.addPara(p.reason + (p.candidate() ? "" : ". Payback too long"), gray, 2f);   // 0.3.8.6: shown as is
                ButtonAPI f = t.addButton("Found now", new String[]{"expand", "found", p.planetId}, base, dark, Alignment.MID, CutStyle.TL_BR, 120f, 20f, 2f);
                ButtonAPI n = t.addButton("Never this planet", new String[]{"expand", "never", p.planetId}, base, dark, Alignment.MID, CutStyle.TL_BR, 160f, 20f, 0f);
                n.getPosition().rightOfTop(f, 6f);
                f.setEnabled(CABuild.credits() - p.total() >= s.reserve);
                CALog.endRow(t, f);
            }
        }
        int never = 0;
        for (Long v : d.expandSkip().values()) if (v != null && v == Long.MAX_VALUE) never++;
        if (never > 0) {
            t.addPara("Planets on your never list: %s.", 8f, hl, String.valueOf(never));
            ButtonAPI c = t.addButton("Clear the never list", new String[]{"expand", "clearnever", ""}, base, dark, Alignment.MID, CutStyle.TL_BR, 200f, 20f, 2f);
            CALog.endRow(t, c);
        }
    }

    /**
     * The Expansion page's buttons {"expand", action, id}: approve, reject, found (a planet id), never (a planet id),
     * clearnever, scan, confirm (the settings page's first-time dialog). Logs what it did; returns null, or why the action
     * could not be carried out (for the caller to show).
     */
    public static String handle(String action, String id, CAData d, CASettings s) {
        if ("confirm".equals(action)) { s.expandConfirmed = true; return null; }
        if ("scan".equals(action)) { prospects(d, s, true); return null; }
        if ("clearnever".equals(action)) {
            int n = 0;
            for (Iterator<Map.Entry<String, Long>> it = d.expandSkip().entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, Long> e = it.next();
                if (e.getValue() != null && e.getValue() == Long.MAX_VALUE) { it.remove(); n++; }
            }
            SCAN.list = null;
            CALog.think("Auto-expansion: never list cleared (" + n + (n == 1 ? " planet)." : " planets)."));   // 0.3.8.6: your click; Thinking list
            return null;
        }
        if ("reject".equals(action)) {
            if (d.expandPendingId == null) return null;
            String name = d.expandPendingName;
            skip(d, d.expandPendingId, SKIP_DAYS);
            clearPending(d, null);
            SCAN.list = null;
            CALog.think(name + ": Colony expedition rejected. Not proposed again for " + Math.round(SKIP_DAYS) + " days.");   // 0.3.8.6: your click; Thinking list
            return null;
        }
        if ("never".equals(action)) {
            PlanetAPI p = planet(id);
            if (p == null) return "That planet is gone.";
            d.expandSkip().put(id, Long.MAX_VALUE);
            if (id.equals(d.expandPendingId)) clearPending(d, null);
            SCAN.list = null;
            CALog.think(p.getName() + ": Colony expedition: on the never list (Expansion page).");   // 0.3.8.6: your click; Thinking list
            return null;
        }
        if ("approve".equals(action) || "found".equals(action)) {
            String pid = "approve".equals(action) ? d.expandPendingId : id;
            if (pid == null) return null;
            Prospect p = null;
            List<Prospect> list = cached();   // 0.3.0.9: a stale scan is scored again below, as a planet not in it
            if (list != null) for (Prospect x : list) if (x.planetId.equals(pid)) p = x;
            if (p == null) {
                PlanetAPI planet = planet(pid);
                if (planet == null) return "That planet is gone.";
                Ctx x = ctx(d, s);
                String b = blocked(planet, s, x, false);
                if (b != null) return b;
                p = score(planet, s, x, false);
            }
            if ("approve".equals(action)) {
                // 0.3.9.0: you approved the proposal's cost; a total now over it by more than PRICE_RISE is shown before it is paid
                ExpansionCost c = costFor(d, s, p);
                if (c.why == null && priceRose(d.expandPendingCost, c.total)) {
                    d.expandPendingCost = c.total;
                    return "The cost is now " + Misc.getDGSCredits(c.total) + ". Approve again.";
                }
            }
            String err = launch(d, s, p, true);
            if (err != null && "approve".equals(action)) CALog.quiet("Auto-expansion: approval for " + p.planetName + " not carried out: " + err);
            return err;
        }
        return null;
    }
}
