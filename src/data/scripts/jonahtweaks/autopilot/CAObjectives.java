package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.CargoStackAPI;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.SpecialItemData;
import com.fs.starfarer.api.campaign.StarSystemAPI;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.impl.campaign.ids.MemFlags;
import com.fs.starfarer.api.impl.campaign.rulecmd.salvage.Objectives;
import com.fs.starfarer.api.util.Misc;

import java.util.*;

/**
 * Stable locations (0.2.40.0): what goes up at the stable locations in systems with your Auto colonies, picked the way the
 * colony plans would, by what it adds at every colony of yours in the system, valued with each colony's goal weights.
 *
 * - Vanilla's makeshift comm relay (+1 stability at your colonies in the system), nav buoy (+2 burn for your fleets there)
 *   and sensor array (+400 sensor range). One of each kind counts (the best), so a kind you already own there isn't built
 *   again. Cost: vanilla's materials (15 heavy machinery, 30 metals, 5 transplutonics), bought at base price.
 * - Terraforming Made Easy's Domain-era upgrade of a makeshift one you own (twice the effect for the relay; +3 burn,
 *   +700 range for the others): its 50 crew, 1,000 metals and 200 transplutonics bought at base price, plus a Beta core
 *   from Autopilot Storage, only a spare one (two or more stored, or spending freely).
 * - Ashes of the Domain's Hypershunt Receiver (+2 industry slots for every colony in the system while a hypershunt of
 *   yours reaches it): once researched, with a Coronal Hypershunt Tap in Autopilot Storage, in a system your hypershunt
 *   reaches, for its 1,000 refined metal and 100 Domain heavy machinery at base price. While you own a hypershunt, one
 *   stable location per system without a receiver is kept free for one.
 *
 * Fair play, like everything else: nothing appears for free. A construction crew is sent from the system's biggest colony,
 * paid from the monthly budget (the materials plus a fee), and builds it 10 days later (a receiver 30); vanilla's own
 * build does the rest (Objectives.build, the same call the in-person option makes). If the spot's gone by then, the
 * materials and any core are given back. One order a day across the empire. Industrial Evolution's Watchtower comes with
 * its artillery and Secrets of the Frontier's habitat founds a colony, so both are left to you.
 * 0.3.0.0 (WS-B3): in Auto the crew is an action in the planner's one queue (offer), paid from the same monthly budget as
 * every build and ranked against them by NPV per credit.
 */
public class CAObjectives {
    static final String STABLE = "stable_location", OBJECTIVE = "objective", MAKESHIFT = "makeshift";
    static final String COMM = "comm_relay", NAV = "nav_buoy", SENSOR = "sensor_array";
    static final String[] KINDS = {COMM, NAV, SENSOR};
    static final String RECEIVER = "aotd_hypershunt_receiver", TAP = "coronal_portal", TME = "terraformingmadeeasy";
    static final float CREW_DAYS = 10f, RECEIVER_DAYS = 30f, BASE_FEE = CATuning.OBJECTIVE_BASE_FEE, PAYBACK_MONTHS = CATuning.PAYBACK_MONTHS;   // 0.3.0.0 (A3): fee and payback in CATuning
    static final String[] MAKESHIFT_RES = {"heavy_machinery", "metals", "rare_metals"};
    static final int[] MAKESHIFT_QTY = {15, 30, 5};
    static final String[] UPGRADE_RES = {"crew", "metals", "rare_metals"};
    static final int[] UPGRADE_QTY = {50, 1000, 200};
    static final String[] RECEIVER_RES = {"refined_metal", "domain_heavy_machinery"};
    static final int[] RECEIVER_QTY = {1000, 100};
    /**
     * 0.3.12.0: a new stable location, Vaults of Knowledge's "Create a stable location" (AoTDAddStablePointScript): once
     * aotd_tech_janus_device_analysis is researched, once per system ever ($aotd_stable_point_janus), while the system has 3
     * or fewer, for 500 fuel, 100 Electronic Components and 150 Domain-grade Machinery (bought at base price here, as every
     * crew's materials), made by the game's StarSystemGenerator.addStableLocations(system, 1) when the crew arrives.
     */
    static final String NEW_STABLE = "new_stable_location", JANUS_TECH = "aotd_tech_janus_device_analysis", JANUS_MEM = "$aotd_stable_point_janus";
    static final String[] STABLE_RES = {"fuel", "advanced_components", "domain_heavy_machinery"};
    static final int[] STABLE_QTY = {500, 100, 150};

    /** Pure (0.3.12.0): VoK lets a system get one more stable location: not done there before, and 3 or fewer now. */
    static boolean roomForStable(boolean doneBefore, int stableNow) { return !doneBefore && stableNow <= 3; }

    static boolean janusReady() {
        try { return Global.getSettings().getModManager().isModEnabled(CAHypershunt.MOD) && CAHypershunt.researched(JANUS_TECH); }
        catch (Throwable t) { return false; }
    }

    static boolean canAddStable(StarSystemAPI sys) {
        try { return roomForStable(sys.getMemoryWithoutUpdate().is(JANUS_MEM, true), sys.getEntitiesWithTag(STABLE).size()); }
        catch (Throwable t) { return false; }
    }

    /** A receiver's +2 industry slots, per colony: what Autopilot counts an extra industry slot at elsewhere (CAOmega). */
    static final float RECEIVER_PER_COLONY = 40000f;

    /** A crew on its way. */
    public static class Order {
        public String system, entityId, type, what, why;
        public long sent;
        public float days;
        public float paid;          // the materials, given back if the spot's gone
        public String core;         // a Beta core or a Coronal Hypershunt Tap it took, given back if the spot's gone
        public String coreFrom;     // the colony whose Autopilot Storage it came from
    }

    // ---------------- what each one does ----------------

    /** What one objective adds per colony of yours in its system, in CAEngine's effect units ([1] stability, [4] fleet). Pure. */
    static float[] perColony(String kind, boolean domain) {
        float[] fx = new float[7];
        if (COMM.equals(kind)) fx[1] = domain ? 2f : 1f;            // CommRelayCondition: +1 makeshift, +2 Domain-era
        else if (NAV.equals(kind)) fx[4] = domain ? 0.15f : 0.1f;   // +2 / +3 burn: patrols and defense fleets get there sooner
        else if (SENSOR.equals(kind)) fx[4] = domain ? 0.09f : 0.05f;   // +400 / +700 sensor range: raiders seen sooner
        return fx;
    }

    /** Credits a month the effects are worth at these colonies, with each one's goal weights. */
    static float worth(float[] fx, List<float[]> weights) {
        float v = 0f;
        for (float[] w : weights) for (int i = 0; i < 7; i++) v += w[i] * fx[i];
        return v;
    }

    /** Materials at base price. */
    static float materials(String[] res, int[] qty) {
        float v = 0f;
        for (int i = 0; i < res.length; i++) {
            try { v += Global.getSettings().getCommoditySpec(res[i]).getBasePrice() * qty[i]; }
            catch (Throwable t) { v += 100f * qty[i]; }
        }
        return v;
    }

    /** Worth building: it pays for itself within three years. Pure. */
    static boolean pays(float monthly, float cost) { return monthly > 0f && monthly * PAYBACK_MONTHS >= cost; }

    static String label(String kind, boolean domain) {
        String n = COMM.equals(kind) ? "comm relay" : NAV.equals(kind) ? "nav buoy" : "sensor array";
        return (domain ? "Domain-era " : "makeshift ") + n;
    }

    static String effect(String kind, boolean domain) {
        if (COMM.equals(kind)) return "+" + (domain ? 2 : 1) + " stability at your colonies there";
        if (NAV.equals(kind)) return "+" + (domain ? 3 : 2) + " burn for your fleets there";
        return "+" + (domain ? 700 : 400) + " sensor range for your fleets there";
    }

    // ---------------- reading a system ----------------

    static String kindOf(SectorEntityToken e) {
        for (String k : KINDS) if (e.hasTag(k)) return k;
        return null;
    }

    static boolean usable(SectorEntityToken e) {
        return e != null && !e.isExpired() && !e.hasTag("non_clickable") && !e.hasTag("fading_out_and_expiring");
    }

    static class Sys {
        StarSystemAPI sys;
        List<MarketAPI> colonies = new ArrayList<MarketAPI>();
        int slotColonies;   // 0.3.79.9: colonies a receiver gives slots to
        List<float[]> weights = new ArrayList<float[]>();
        MarketAPI base;   // where the crew leaves from: the biggest colony
        List<SectorEntityToken> free = new ArrayList<SectorEntityToken>();
        Map<String, SectorEntityToken> mine = new HashMap<String, SectorEntityToken>();   // kind -> your best one there
        Set<String> pending = new HashSet<String>();
        boolean receiver;
    }

    static Sys read(StarSystemAPI sys, CAData d) {
        Sys x = new Sys();
        x.sys = sys;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (m.getStarSystem() != sys || CAEngine.isOutpost(m)) continue;
            x.colonies.add(m);
            if (!CAHypershunt.noSlots(m)) x.slotColonies++;
            CAData.Colony c = d.colonies == null ? null : d.colonies.get(m.getId());
            x.weights.add(c != null ? CAItems.coreWeights(m, c) : CAEngine.goalWeights(CAData.Profile.BALANCED));
            if (x.base == null || m.getSize() > x.base.getSize()) x.base = m;
        }
        Set<String> claimed = new HashSet<String>();
        for (Order o : d.objectiveOrders()) {
            if (!sys.getId().equals(o.system)) continue;
            claimed.add(o.entityId);
            x.pending.add(o.type.replace("_makeshift", ""));
        }
        if (CASystemStructures.present()) for (String id : CASystemStructures.building(sys)) x.pending.add(id.replace("_makeshift", ""));   // 0.3.63.0: what Toolbox is building there
        for (SectorEntityToken e : sys.getEntitiesWithTag(STABLE)) if (usable(e) && !claimed.contains(e.getId())) x.free.add(e);
        for (SectorEntityToken e : sys.getEntitiesWithTag(OBJECTIVE)) {
            if (!usable(e)) continue;
            if (e.hasTag(RECEIVER)) { x.receiver = true; continue; }
            String k = kindOf(e);
            if (k == null || !Factions.PLAYER.equals(e.getFaction().getId())) continue;
            if (e.getMemoryWithoutUpdate().getBoolean(MemFlags.OBJECTIVE_NON_FUNCTIONAL)) continue;
            SectorEntityToken had = x.mine.get(k);
            if (had == null || (had.hasTag(MAKESHIFT) && !e.hasTag(MAKESHIFT))) x.mine.put(k, e);
        }
        // 0.3.84.0: Industrial Evolution's Interstellar Relay is a makeshift comm relay in orbit without the game's objective tag: one of ours adds nothing next to it
        if (!x.mine.containsKey("comm_relay")) for (SectorEntityToken e : sys.getEntitiesWithTag("IndEvo_intArray"))
            if (e.isAlive() && Factions.PLAYER.equals(e.getFaction().getId())) x.pending.add("comm_relay");
        return x;
    }

    // ---------------- picking ----------------

    static class Plan {
        Sys at;
        SectorEntityToken spot;
        String type, what, why, core;
        float monthly, cost, days;
        /** 0.3.63.0: started through Theory of Toolbox's System Structures: cost is its credit price, goods what its contract takes from your production. */
        boolean toolbox;
        Map<String, Integer> goods;
    }

    /** Reachable systems for a Hypershunt Receiver, or empty: researched, a tap stored, your hypershunt reaching them. */
    static Set<String> receiverSystems(boolean[] reserve) {
        Set<String> out = new HashSet<String>();
        if (!Global.getSettings().getModManager().isModEnabled(CAHypershunt.MOD)) return out;
        try {
            List<CAHypershunt.Shunt> shunts = CAHypershunt.all();
            if (shunts.isEmpty()) return out;
            reserve[0] = true;   // you own a hypershunt: a spot stays free for a receiver in every system without one
            if (!CAHypershunt.researched(CAHypershunt.TECH_RECEIVER) || CAStores.count(TAP) < 1f) return out;
            for (CAHypershunt.Spot sp : CAHypershunt.spots(shunts)) if (sp.reachable) out.add(sp.system);
        } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "hypershunt receiver check failed", t); }
        return out;
    }

    static boolean spareBeta(CASettings s) {
        float n = CAStores.count("beta_core");
        return n >= 2f || (n >= 1f && CASurplus.rich(s));
    }

    static Plan best(CAData d, CASettings s, List<MarketAPI> auto) {
        Set<StarSystemAPI> systems = new LinkedHashSet<StarSystemAPI>();
        for (MarketAPI m : auto) if (m.getStarSystem() != null) systems.add(m.getStarSystem());
        boolean[] reserve = new boolean[1];
        Set<String> receivers = receiverSystems(reserve);
        boolean tme = Global.getSettings().getModManager().isModEnabled(TME), beta = spareBeta(s);
        float makeshiftCost = materials(MAKESHIFT_RES, MAKESHIFT_QTY), upgradeCost = materials(UPGRADE_RES, UPGRADE_QTY) + 7500f;   // a Beta core at what research counts it
        float receiverCost = materials(RECEIVER_RES, RECEIVER_QTY);
        boolean janus = janusReady();   // 0.3.12.0
        float stableCost = janus ? materials(STABLE_RES, STABLE_QTY) : 0f;
        // 0.3.63.0: Theory of Toolbox 2 builds what stands at a stable location itself (System Structures): its price, its start.
        // The game's own build, Terraforming Made Easy's upgrade and the receiver crew are for games without it
        boolean ss = CASystemStructures.present();
        if (ss && !CASystemStructures.link()) return null;   // it can't be read: stable locations are left alone
        CASystemStructures.Spec[] specs = new CASystemStructures.Spec[KINDS.length];
        if (ss) for (int i = 0; i < KINDS.length; i++) specs[i] = CASystemStructures.spec(KINDS[i] + "_makeshift");
        CASystemStructures.Spec receiver = ss ? CASystemStructures.spec(RECEIVER) : null;   // 0.3.64.0: Vaults of Knowledge 6
        Plan best = null;
        for (StarSystemAPI sys : systems) {
            Sys x = read(sys, d);
            if (x.colonies.isEmpty() || x.base == null) continue;
            boolean keep = reserve[0] && !x.receiver && !x.pending.contains(RECEIVER);
            // a Hypershunt Receiver first: +2 industry slots at every colony there
            if (keep && receivers.contains(sys.getBaseName()) && !x.free.isEmpty() && x.slotColonies > 0) {
                // 0.3.64.0: on Vaults of Knowledge 6 the receiver is a System Structure and adds 1 industry slot (2 before)
                Plan p = ss ? toolboxPlan(x, x.free.get(0), "Hypershunt Receiver", "+1 industry slot at every colony of yours there",
                                RECEIVER_PER_COLONY / 2f * x.slotColonies, receiver)
                        : plan(x, x.free.get(0), RECEIVER, "Hypershunt Receiver", "+2 industry slots at every colony of yours there",
                                RECEIVER_PER_COLONY * x.slotColonies, receiverCost, RECEIVER_DAYS);
                if (p != null) {
                    p.core = TAP;
                    if (pays(p.monthly, p.cost) && (best == null || p.monthly > best.monthly)) best = p;
                    continue;   // one plan per system a day; the rest waits
                }
            }
            int open = x.free.size() - (keep ? 1 : 0);
            for (int ki = 0; ki < KINDS.length; ki++) {
                String k = KINDS[ki];
                if (x.pending.contains(k)) continue;
                SectorEntityToken have = x.mine.get(k);
                if (ss) {   // 0.3.63.0
                    if (have != null || open <= 0) continue;
                    Plan p = toolboxPlan(x, x.free.get(0), k, specs[ki]);
                    if (p != null && pays(p.monthly, p.cost) && (best == null || p.monthly > best.monthly)) best = p;   // 0.3.64.0: Toolbox's credit price; the goods come from your production
                } else if (have == null && open > 0) {
                    float v = worth(perColony(k, false), x.weights);
                    Plan p = plan(x, x.free.get(0), k + "_makeshift", label(k, false), effect(k, false), v, makeshiftCost, CREW_DAYS);
                    if (pays(p.monthly, p.cost) && (best == null || p.monthly > best.monthly)) best = p;
                } else if (have != null && have.hasTag(MAKESHIFT) && tme && beta) {
                    float v = worth(perColony(k, true), x.weights) - worth(perColony(k, false), x.weights);
                    Plan p = plan(x, have, k, label(k, true), effect(k, true), v, upgradeCost, CREW_DAYS);
                    p.core = "beta_core";
                    p.cost -= 7500f;   // the core's value counted in the payback, not charged
                    if (pays(p.monthly, p.cost + 7500f) && (best == null || p.monthly > best.monthly)) best = p;
                }
            }
            // 0.3.12.0: no free spot left, and an objective you don't have there would pay: a new stable location for it first
            // (its worth is that objective's; it pays back the location and the objective's materials together)
            if (janus && open <= 0 && !x.pending.contains(NEW_STABLE) && canAddStable(sys)) {
                String k0 = null;
                float v = 0f, objective = makeshiftCost;
                for (int ki = 0; ki < KINDS.length; ki++) {
                    String k = KINDS[ki];
                    if (x.mine.containsKey(k) || x.pending.contains(k)) continue;
                    // 0.3.63.0: with Toolbox the objective is its structure: one it has, made from goods your colonies make
                    if (ss && (specs[ki] == null || !CAWonders.unmade(specs[ki].goods).isEmpty())) continue;
                    float w = worth(perColony(k, false), x.weights);
                    if (w > v) { v = w; k0 = k; if (ss) objective = specs[ki].credits; }
                }
                if (k0 != null) {
                    Plan p = plan(x, null, NEW_STABLE, "stable location", "room for a " + label(k0, false) + ": " + effect(k0, false), v, stableCost, CREW_DAYS);
                    if (pays(p.monthly, p.cost + objective) && (best == null || p.monthly > best.monthly)) best = p;
                }
            }
        }
        return best;
    }

    /**
     * 0.3.63.0: a makeshift objective through Theory of Toolbox's System Structures, or null: Toolbox has no such structure, your
     * colonies don't make one of its goods (it would stand unfinished), or Toolbox won't start it there (not your system, no
     * free structure slot, the price not in hand).
     */
    static Plan toolboxPlan(Sys x, SectorEntityToken spot, String k, CASystemStructures.Spec sp) {
        return toolboxPlan(x, spot, label(k, false), effect(k, false), worth(perColony(k, false), x.weights), sp);
    }

    /**
     * 0.3.64.0: any structure built at a stable location. A special item it takes can only be one Coronal Hypershunt Tap (a
     * receiver's), and a colony of yours there must have Storage for it.
     */
    static Plan toolboxPlan(Sys x, SectorEntityToken spot, String what, String why, float monthly, CASystemStructures.Spec sp) {
        if (sp == null) return null;
        for (Map.Entry<String, Integer> item : sp.items.entrySet())
            if (!TAP.equals(item.getKey()) || item.getValue() != 1 || storageColony(x) == null) return null;
        List<String> missing = CAWonders.unmade(sp.goods);
        if (!missing.isEmpty()) {
            if (CALog.once("objective:goods:" + missing)) CALog.think("Stable locations wait for " + CAContracts.join(missing) + " production.");
            return null;
        }
        if (!CASystemStructures.canStart(sp.id, x.sys, spot)) return null;
        Plan p = plan(x, spot, sp.id, what, why, monthly, sp.credits, sp.days);
        p.toolbox = true; p.goods = sp.goods;
        return p;
    }

    /** 0.3.64.0: a colony of yours in the system with the game's Storage: Theory of Toolbox takes a structure's special items from there. */
    static MarketAPI storageColony(Sys x) {
        if (x.base != null && x.base.getSubmarket("storage") != null && x.base.getSubmarket("storage").getCargo() != null) return x.base;
        for (MarketAPI m : x.colonies) if (m.getSubmarket("storage") != null && m.getSubmarket("storage").getCargo() != null) return m;
        return null;
    }

    /** What a plan costs, in words: materials at base price, or Toolbox's price and the goods its contract takes. */
    static String priceText(Plan p) {
        if (!p.toolbox) return Misc.getDGSCredits(p.cost) + " in materials";
        String g = CASystemStructures.goodsText(p.goods);
        return Misc.getDGSCredits(p.cost) + (g.isEmpty() ? "" : " and " + g + " from your production");
    }

    static Plan plan(Sys x, SectorEntityToken spot, String type, String what, String why, float monthly, float cost, float days) {
        Plan p = new Plan();
        p.at = x; p.spot = spot; p.type = type; p.what = what; p.why = why; p.monthly = monthly; p.cost = cost; p.days = days;
        return p;
    }

    // ---------------- daily ----------------

    /** Daily: delivers crews that have arrived, then sends at most one new one (Auto) or recommends it once (Recommend only). */
    public static void run(CAData d, CASettings s, List<MarketAPI> auto) {
        if (Global.getSector() == null) return;
        deliver(d);   // 0.3.9.6 (C2): crews on their way arrive with the setting Off too
        if (s.objectiveMode == 2) return;
        if (CABudget.paused(s) || auto.isEmpty()) return;
        if (s.objectiveMode == 0 && CAPlanner.inCharge()) return;   // 0.3.0.0 (B3): Auto sends crews from the planner's one queue (offer)
        Plan p = best(d, s, auto);
        if (p == null) return;
        String where = p.at.sys.getBaseName();
        if (s.objectiveMode == 1) {
            if (CALog.once("objective:" + p.at.sys.getId() + ":" + p.type))
                CALog.advise(where + ": Recommends a " + (NEW_STABLE.equals(p.type) ? "new stable location" : p.what + " at a stable location") + " (" + p.why + "; "
                        + priceText(p) + "). Set Stable locations to Auto, under Settings, to build it.");
            return;
        }
        float fee = CABudget.fee(s, BASE_FEE);
        if (!CAItems.canPay(s, p.cost + fee)) {
            if (CALog.once("objective:budget:" + p.at.sys.getId() + ":" + p.type))
                CALog.think(where + ": A " + p.what + " waits for budget (" + Misc.getDGSCredits(p.cost + fee) + ").");
            return;
        }
        send(d, s, p, fee);
    }

    // ---------------- 0.3.0.0 (WS-B3): the planner's action ----------------

    /** The planner's name for these actions. */
    static final String SOURCE = "stable locations";
    /** What research counts a Beta core at, so an upgrade that uses one pays for it in its NPV (as best() does). */
    static final float BETA_VALUE = 7500f;

    /**
     * 0.3.0.0 (WS-B3, research 02 section 13): Auto's best stable-location crew of the day as an action in the planner's one
     * queue, ranked with every other build by NPV per credit from the month's budget: what it adds a month at your colonies
     * there, over the horizon, less its materials, a Beta core it uses and the fee. One crew a day, as in 0.2.40.0 (a flag).
     * Recommend only and Off stay in run().
     */
    public static List<CAAction> offer(CAData d, CASettings s, List<MarketAPI> auto) {
        List<CAAction> out = new ArrayList<CAAction>();
        if (s.objectiveMode != 0 || Global.getSector() == null || auto.isEmpty() || CABudget.paused(s)) return out;
        Plan p = best(d, s, auto);
        if (p == null || p.at.base == null) return out;
        float fee = CABudget.fee(s, BASE_FEE), core = "beta_core".equals(p.core) ? BETA_VALUE : 0f;
        CAAction a = new CAAction();
        a.kind = CAAction.Kind.CREW; a.source = SOURCE; a.market = p.at.base; a.marketId = p.at.base.getId();
        a.id = p.type; a.name = p.what; a.why = p.why;
        a.cost = p.cost; a.fee = fee; a.days = p.days; a.worth = p.monthly;
        a.npv = CAValue.npv(p.monthly, CAHorizon.months(), p.days, p.cost + core, fee);
        a.once = CAPlanner.ONCE_CREW;
        a.fromBudget = true; a.chargeAll = true;
        a.payload = p;
        a.starter = (x) -> send(CAData.get(), CAData.settings(), (Plan) x.payload, x.fee) ? null
                : ((Plan) x.payload).toolbox ? "Theory of Toolbox did not start it" : "no " + coreName(((Plan) x.payload).core) + " left in Autopilot Storage";
        out.add(a);
        return out;
    }

    /** Sends a crew: the core first (false when none is left), then the materials and the fee, and the order. */
    static boolean send(CAData d, CASettings s, Plan p, float fee) {
        if (p.toolbox) return startStructure(s, p, fee);   // 0.3.63.0
        String where = p.at.sys.getBaseName();
        String from = null;
        if (p.core != null) {
            from = takeCore(p.core, p.at.base);
            if (from == null) return false;
        }
        CABudget.pay(s, null, p.cost, fee, 0f);
        Order o = new Order();
        o.system = p.at.sys.getId(); o.entityId = p.spot == null ? null : p.spot.getId(); o.type = p.type; o.what = p.what; o.why = p.why;   // 0.3.12.0: no spot for a new stable location
        o.paid = p.cost; o.core = p.core; o.coreFrom = from;
        o.sent = Global.getSector().getClock().getTimestamp(); o.days = p.days;
        d.objectiveOrders().add(o);
        CALog.forget("objective:budget:" + p.at.sys.getId() + ":" + p.type);
        CALog.did(where + ": Construction crew sent from " + p.at.base.getName() + " to build a " + p.what + " (" + p.why + "). "
                + Math.round(p.days) + " days, " + Misc.getDGSCredits(p.cost) + " in materials + " + Misc.getDGSCredits(fee) + " fee"
                + (p.core != null ? ", and a " + coreName(p.core) + " from Autopilot Storage" : "") + ".");
        return true;
    }

    /**
     * 0.3.63.0: Theory of Toolbox starts the structure and takes its price from your credits; what it took is counted against
     * the month here, with the fee. No crew: Toolbox's own build time runs, and its contract takes the goods from your production.
     */
    static boolean startStructure(CASettings s, Plan p, float fee) {
        String where = p.at.sys.getBaseName();
        MarketAPI store = null;
        if (p.core != null) {   // 0.3.64.0: a receiver's tap goes from Autopilot Storage to Storage there, where Toolbox takes it
            store = storageColony(p.at);
            if (store == null || CAStores.count(p.core) < 1f) return false;
        }
        float before = Global.getSector().getPlayerFleet().getCargo().getCredits().get();
        if (!CASystemStructures.start(p.type, p.at.sys, p.spot)) {
            CADiagnostics.LOG.info(CADiagnostics.TAG + where + ": Theory of Toolbox did not start the " + p.what);
            return false;
        }
        float taken = Math.max(0f, before - Global.getSector().getPlayerFleet().getCargo().getCredits().get());
        CABudget.charge(s, null, taken, fee, 0f);
        CALog.forget("objective:budget:" + p.at.sys.getId() + ":" + p.type);
        String g = CASystemStructures.goodsText(p.goods), item = "";
        if (store != null && takeCore(p.core, p.at.base) != null) {
            store.getSubmarket("storage").getCargo().addSpecial(new SpecialItemData(p.core, null), 1f);
            item = " The " + coreName(p.core) + " went from Autopilot Storage to Storage at " + store.getName() + " for it.";
        }
        CALog.did(where + ": Started a " + p.what + " (" + p.why + "). " + Math.round(p.days) + " days, " + Misc.getDGSCredits(taken)
                + (g.isEmpty() ? "" : " and " + g + " from your production") + " + " + Misc.getDGSCredits(fee) + " fee." + item);
        return true;
    }

    /** Takes one core or tap from Autopilot Storage, the given colony's first; returns the colony id it came from, or null. */
    static String takeCore(String id, MarketAPI prefer) {
        List<CAStores.Held> held = CAStores.stacks();
        CAStores.Held pick = null;
        for (CAStores.Held h : held) {
            if (!has(h.stack, id)) continue;
            if (pick == null || h.market == prefer) pick = h;
        }
        if (pick == null) return null;
        CargoAPI c = CAStores.of(pick.market);
        if (pick.stack.isSpecialStack()) c.removeItems(CargoAPI.CargoItemType.SPECIAL, pick.stack.getSpecialDataIfSpecial(), 1f);
        else c.removeCommodity(id, 1f);
        return pick.market.getId();
    }

    static boolean has(CargoStackAPI st, String id) {
        if (st.getSize() < 1f) return false;
        if (st.isCommodityStack()) return id.equals(st.getCommodityId());
        return st.isSpecialStack() && st.getSpecialDataIfSpecial() != null && id.equals(st.getSpecialDataIfSpecial().getId());
    }

    static StarSystemAPI system(String id) {
        if (id == null) return null;
        for (StarSystemAPI sys : Global.getSector().getStarSystems()) if (id.equals(sys.getId())) return sys;
        return null;
    }

    static void giveBack(Order o) {
        CABudget.refund(CAData.settings(), null, o.paid);
        if (o.core == null || o.coreFrom == null) return;
        String to = o.coreFrom;
        try {   // 0.3.85.0 (H034): the source colony may be gone; then the first colony with Autopilot Storage, as shipments do
            if (!CAStores.holds(Global.getSector().getEconomy().getMarket(to))) {
                java.util.List<MarketAPI> ms = CAStores.markets();
                if (!ms.isEmpty()) to = ms.get(0).getId();
            }
        } catch (Throwable ignored) { }
        CargoAPI c = CAStores.of(to);
        if (TAP.equals(o.core)) c.addSpecial(new SpecialItemData(TAP, null), 1f);
        else c.addCommodity(o.core, 1f);
    }

    static String coreName(String id) {
        try {
            if (TAP.equals(id)) return Global.getSettings().getSpecialItemSpec(id).getName();
            return Global.getSettings().getCommoditySpec(id).getName();
        } catch (Throwable t) { return id; }
    }

    static void deliver(CAData d) {
        Iterator<Order> it = d.objectiveOrders().iterator();
        while (it.hasNext()) {
            Order o = it.next();
            if (Global.getSector().getClock().getElapsedDaysSince(o.sent) < o.days) continue;
            it.remove();
            StarSystemAPI sys = system(o.system);
            String where = sys != null ? sys.getBaseName() : "A system";
            if (NEW_STABLE.equals(o.type)) { newStable(o, sys, where); continue; }   // 0.3.12.0
            if (CASystemStructures.present()) {   // 0.3.63.0: a crew sent before Theory of Toolbox 2, which builds these itself
                giveBack(o);
                CALog.did(where + ": The " + o.what + " was not built. Theory of Toolbox builds these as System Structures. Materials"
                        + (o.core != null ? " and the " + coreName(o.core) : "") + " returned.");
                continue;
            }
            SectorEntityToken e = Global.getSector().getEntityById(o.entityId);
            boolean upgrade = !o.type.endsWith("_makeshift") && !RECEIVER.equals(o.type);
            boolean ok = usable(e) && (upgrade ? e.hasTag(MAKESHIFT) && Factions.PLAYER.equals(e.getFaction().getId()) : e.hasTag(STABLE));
            if (!ok) {
                giveBack(o);
                CALog.did(where + ": The " + o.what + " was not built. The spot was taken or gone. Materials" + (o.core != null ? " and the " + coreName(o.core) : "") + " returned.");
                continue;
            }
            try {
                // 0.3.62.0: by name: build returns the objective on 0.98.5a and nothing on 0.98a
                CARefl.invoke(CARefl.method(Objectives.class, "build", String.class, String.class), new Objectives(e), o.type, Factions.PLAYER);
                CALog.did(where + ": Built a " + o.what + " (" + o.why + ").");
            } catch (Throwable t) {
                giveBack(o);
                CADiagnostics.LOG.warn(CADiagnostics.TAG + "building " + o.type + " failed", t);
                CALog.did(where + ": The " + o.what + " could not be built. Materials returned.");
            }
        }
    }

    /**
     * 0.3.12.0: a crew for a new stable location arrived: the game adds one (as VoK's dialog does) and the system is marked done
     * the way VoK marks it. If VoK no longer allows it there, the materials are returned.
     */
    static void newStable(Order o, StarSystemAPI sys, String where) {
        if (sys == null || !canAddStable(sys)) {
            giveBack(o);
            CALog.did(where + ": The stable location was not made. The system has no room for one now. Materials returned.");
            return;
        }
        try {
            // 0.3.62.0: by name: it returns the new locations on 0.98.5a and nothing on 0.98a
            CARefl.invoke(CARefl.method(com.fs.starfarer.api.impl.campaign.procgen.StarSystemGenerator.class, "addStableLocations", StarSystemAPI.class, int.class), null, sys, 1);
            sys.getMemoryWithoutUpdate().set(JANUS_MEM, true);
            CALog.did(where + ": Made a new stable location (" + o.why + ").");
        } catch (Throwable t) {
            giveBack(o);
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "making a stable location failed", t);
            CALog.did(where + ": The stable location could not be made. Materials returned.");
        }
    }

    /** Crews on their way, for the panels: "makeshift comm relay in Corvus (3 days)". */
    public static List<String> inTransit(CAData d) {
        List<String> out = new ArrayList<String>();
        for (Order o : d.objectiveOrders()) {
            StarSystemAPI sys = system(o.system);
            float days = Math.max(0f, o.days - Global.getSector().getClock().getElapsedDaysSince(o.sent));
            out.add(o.what + " in " + (sys != null ? sys.getBaseName() : "?") + " (" + Math.round(days) + " days)");
        }
        return out;
    }
}
