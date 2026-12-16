package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.loading.IndustrySpecAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;

import java.awt.Color;
import java.util.*;

/**
 * Special project supply (0.2.30.0). Vaults of Knowledge's black site projects take goods every month from your own colonies'
 * production (a Theory of Toolbox trade contract), and a stage stops dead while any good it takes isn't delivered at all.
 * Several are AotD goods no faction makes (Electronic Components, Domain-grade machinery, Refined Metal, Enriched
 * Transplutonics): only VoK's upgraded industries make them, and research unlocks those. For the project you're running,
 * every good your colonies don't make gets a producer: the building (and the producers of the AotD goods it needs itself)
 * becomes a first plan step at the Approve or Auto colony best placed for it, so CAResearch works toward the techs that
 * unlock it and Auto builds or upgrades it, even if it earns less than it costs (CAEngine.finish). Where a colony has the
 * building it's upgraded from, that colony goes first; Domain-grade machinery prefers Orbital Works to Orbital Skunkworks
 * (it keeps making ships), and never takes the empire's only ship maker for Civilian Heavy Production. What Autopilot can't
 * do (no colony can host it, AI cores, colony items or ships a stage takes) is logged once and shown on the empire panel's
 * Autopilot Storage page. Setting: Settings, Items and AI cores. Reflection only; without VoK it does nothing.
 */
public class CAProjects {
    static final String MGR = "data.kaysaar.aotd.vok.scripts.specialprojects.BlackSiteProjectManager";

    /** A building that makes one of the goods special projects take: what it's upgraded from (and that one's own base), and the AotD goods it needs itself (VoK 5.0.7). */
    static class Producer {
        final String good, id, base, root;
        final int minSize;
        final String[] inputs;
        /** 0.3.30.0: the mod the building comes from (null: vanilla or Ashes of the Domain); its rows count only while it's on. */
        String mod;
        Producer(String good, String id, String base, String root, int minSize, String... inputs) {
            this.good = good; this.id = id; this.base = base; this.root = root; this.minSize = minSize; this.inputs = inputs;
        }
        Producer from(String mod) { this.mod = mod; return this; }
    }

    /** 0.3.30.0: a row counts: vanilla and Ashes of the Domain always, another mod's while it's on (never in the offline checks). */
    static boolean on(Producer p) {
        if (p.mod == null) return true;
        try { return Global.getSettings().getModManager().isModEnabled(p.mod); } catch (Throwable t) { return false; }
    }

    /** In order of preference for each good. */
    static final Producer[] PRODUCERS = {
            new Producer("advanced_components", "aotd_hightech_industry", "lightindustry", null, 3, "domain_heavy_machinery"),
            new Producer("domain_heavy_machinery", "triheavy", "orbitalworks", "heavyindustry", 6, "purified_rare_metal", "advanced_components"),
            new Producer("domain_heavy_machinery", "aotd_civilian_heavy_prod", "heavyindustry", null, 3, "refined_metal", "purified_rare_metal"),
            new Producer("refined_metal", "aotd_crystalizator", "refining", null, 3),
            new Producer("purified_rare_metal", "aotd_enrichment_facility", "refining", null, 3),
            new Producer("ships", "heavyindustry", null, null, 3),
            new Producer("hand_weapons", "heavyindustry", null, null, 3),
            // 0.2.39.0, for production orders: the vanilla goods, each at its vanilla building (its own build check says
            // where it can go: Mining needs a deposit, Farming farmland)
            new Producer("heavy_machinery", "heavyindustry", null, null, 3),
            new Producer("supplies", "heavyindustry", null, null, 3),
            new Producer("metals", "refining", null, null, 3),
            new Producer("rare_metals", "refining", null, null, 3),
            new Producer("fuel", "fuelprod", null, null, 3),
            new Producer("domestic_goods", "lightindustry", null, null, 3),
            new Producer("luxury_goods", "lightindustry", null, null, 3),
            new Producer("ore", "mining", null, null, 3),
            new Producer("rare_ore", "mining", null, null, 3),
            new Producer("volatiles", "mining", null, null, 3),
            new Producer("organics", "mining", null, null, 3),
            new Producer("food", "farming", null, null, 3),
            // 0.3.30.0 (plan 2026-11-25, batch 7): other mods' producers, planned where the game builds them; no research gates them
            new Producer("ships", "yunru_heavyindustry", null, null, 3).from("yunruindustries"),
            new Producer("hand_weapons", "yunru_heavyindustry", null, null, 3).from("yunruindustries"),
            new Producer("heavy_machinery", "yunru_heavyindustry", null, null, 3).from("yunruindustries"),
            new Producer("supplies", "yunru_heavyindustry", null, null, 3).from("yunruindustries"),
            new Producer("volatiles", "NSI_nebulaSiphoner", null, null, 3).from("niko_scavengableindustries"),
    };

    /** A colony as the planner sees it. */
    static class Host {
        String id, name;
        int size, freeSlots;
        boolean auto;
        Set<String> has = new HashSet<String>();        // building ids it has, exactly
        Set<String> occupied = new HashSet<String>();   // bases already upgraded into something else (Crystalizator for Refining), or kept by id for its plan
        Set<String> unlocked = new HashSet<String>();   // producers research has opened here
        int ships;                                       // ships it makes
        /** 0.3.17.7: producers the game won't build here whatever research opens (Mining with no deposit, Farming with no farmland). */
        Set<String> cannot = new HashSet<String>();
        /**
         * 0.3.17.7: industries here that another of your colonies also has and Autopilot may take down (make room on): a new
         * producer may replace one (CAFloors.makeRoom) when no slot is free.
         */
        int spare;
    }

    /** One producer to add: at which colony, and how far it is from there. */
    static class Plan {
        String host, hostName, building, good;
        int route;          // 2 upgrade the base it has, 1 upgrade twice (Heavy Industry to Orbital Works to the producer), 0 build the base first
        boolean locked;     // research hasn't opened it here yet
    }

    static class Result {
        List<Plan> plans = new ArrayList<Plan>();
        List<String> unresolved = new ArrayList<String>();   // goods no colony can host a producer for
        Set<String> covered = new HashSet<String>();         // goods whose producer is built but not producing (its inputs are planned)
    }

    static List<Producer> producersOf(String good) {
        List<Producer> out = new ArrayList<Producer>();
        for (Producer p : PRODUCERS) if (p.good.equals(good) && on(p)) out.add(p);   // 0.3.30.0: on()
        return out;
    }

    /** 2 the colony has the producer's base, 1 its base's base, 0 neither (a new industry), -1 that chain is taken by another upgrade. */
    static int route(Host h, Producer p) {
        if (p.base == null) return h.occupied.contains(p.id) ? -1 : 0;
        if (h.occupied.contains(p.base) || (p.root != null && h.occupied.contains(p.root))) return -1;
        if (h.has.contains(p.base)) return 2;
        if (p.root != null && h.has.contains(p.root)) return 1;
        return 0;
    }

    /**
     * Producers for the goods nobody in your empire makes: for each, the best colony (the building it's upgraded from there
     * already, research open, bigger, Auto), then the AotD goods that producer needs itself if you don't make them either.
     * Pure, so it can be checked offline.
     */
    static Result plan(Collection<String> missing, List<Host> hosts, Set<String> builtAnywhere, Map<String, Integer> made, int empireShips) {
        return plan(missing, Collections.<String>emptySet(), hosts, builtAnywhere, made, empireShips);
    }

    /**
     * 0.3.11.9: short goods (made, but none left for the project) get one more producer at a colony that doesn't have one,
     * even where one is built elsewhere. They go first, so their host is claimed before the goods nobody makes.
     */
    static Result plan(Collection<String> missing, Collection<String> shortGoods, List<Host> hosts, Set<String> builtAnywhere, Map<String, Integer> made, int empireShips) {
        Result r = new Result();
        Set<String> extra = new HashSet<String>(shortGoods);
        Deque<String> queue = new ArrayDeque<String>(shortGoods);
        queue.addAll(missing);
        Set<String> seen = new HashSet<String>();
        Map<String, Set<String>> claimed = new HashMap<String, Set<String>>();
        while (!queue.isEmpty()) {
            String good = queue.poll();
            if (!seen.add(good)) continue;
            List<Producer> ps = producersOf(good);
            if (ps.isEmpty()) { r.unresolved.add(good); continue; }
            boolean more = extra.contains(good);
            Producer built = null;
            if (!more) for (Producer p : ps) if (builtAnywhere.contains(p.id) && built == null) built = p;
            if (built != null) {   // built but not making it: its own inputs are what's missing
                r.covered.add(good);
                for (String in : built.inputs) if (!madeAny(made, in)) queue.add(in);
                continue;
            }
            Host bestH = null; Producer bestP = null; float best = -1e9f; int bestRoute = -1;
            for (int i = 0; i < ps.size(); i++) {
                Producer p = ps.get(i);
                for (Host h : hosts) {
                    if (h.size < p.minSize || (more && h.has.contains(p.id))) continue;   // 0.3.11.9: one more, at a colony without one
                    Set<String> cl = claimed.get(h.id);
                    if (cl != null && (cl.contains(p.base) || (p.root != null && cl.contains(p.root)))) continue;
                    int rt = route(h, p);
                    // 0.3.17.7: a new building needs a free slot, or a duplicate industry to replace (make room), and a place the game builds it
                    if (rt < 0 || (rt == 0 && h.freeSlots <= 0 && h.spare <= 0)) continue;
                    if (rt == 0 && h.cannot.contains(p.base != null ? p.base : p.id)) continue;
                    float sc = rt * 100f + (h.unlocked.contains(p.id) ? 50f : 0f) + h.size * 5f + (h.auto ? 30f : 0f) + (ps.size() - i) * 10f
                            - (rt == 0 && h.freeSlots <= 0 ? 40f : 0f);   // 0.3.17.7: a free slot before a replacement
                    if (p.id.equals("aotd_civilian_heavy_prod") && h.ships > 0 && empireShips - h.ships <= 0) continue;   // the only ship maker stays one
                    if (sc > best) { best = sc; bestH = h; bestP = p; bestRoute = rt; }
                }
            }
            if (bestH == null) { r.unresolved.add(good); continue; }
            Plan pl = new Plan();
            pl.host = bestH.id; pl.hostName = bestH.name; pl.building = bestP.id; pl.good = good; pl.route = bestRoute;
            pl.locked = !bestH.unlocked.contains(bestP.id);
            r.plans.add(pl);
            Set<String> cl = claimed.get(bestH.id);
            if (cl == null) { cl = new HashSet<String>(); claimed.put(bestH.id, cl); }
            if (bestP.base != null) cl.add(bestP.base);
            if (bestP.root != null) cl.add(bestP.root);
            if (bestRoute == 0) { if (bestH.freeSlots > 0) bestH.freeSlots--; else bestH.spare--; }   // 0.3.17.7: or one duplicate replaced
            for (String in : bestP.inputs) if (!madeAny(made, in)) queue.add(in);
        }
        return r;
    }

    static boolean madeAny(Map<String, Integer> made, String good) { Integer n = made.get(good); return n != null && n > 0; }

    // ---------------- the game ----------------

    /** Plan steps by colony id, worked out once a day; CAPlan.build puts them first. */
    static final Map<String, List<CAPlan.Step>> STEPS = new HashMap<String, List<CAPlan.Step>>();
    static float computedAt = -99f;
    static boolean computing = false;
    static String project;                                   // the running project's name, or null
    static Map<String, Integer> monthly = new LinkedHashMap<String, Integer>(), left = new LinkedHashMap<String, Integer>();
    static Map<String, Integer> yours = new HashMap<String, Integer>(), sector = new HashMap<String, Integer>();
    static List<String> other = new ArrayList<String>();     // AI cores, items and ships the stages still take
    static Result last;
    static boolean broken = false;

    /** 0.3.24.0: goods planned today because your colonies are short of them (CANeeds), for forWhat. */
    static final Set<String> NEEDS = new HashSet<String>();

    public static void reset() { plannedSig = 0L; plannedAt = Float.NaN;   // plan 2026-11-30 (change 7)
        NEEDS.clear(); STEPS.clear(); computedAt = -99f; project = null; last = null; monthly.clear(); left.clear(); other.clear(); orders.clear(); shunt = new LinkedHashMap<String, Integer>(); shortBy.clear(); broken = false; }   // 0.3.9.6 (D6): broken too

    /**
     * 0.3.11.9: goods the running project takes this month that your colonies make but have none left over for (Theory of
     * Toolbox's production less every demand and contract, which pays the project last), and by how much (at most its need).
     * CAValue.deficits counts them as a shortage of that size, so producers, AI cores and improvements that add the good rank
     * for it; update() plans one more producer for each.
     */
    static final Map<String, Integer> shortBy = new LinkedHashMap<String, Integer>();

    public static Map<String, Integer> shortBy() { return shortBy; }

    /** 0.3.11.9: a producer of the good being built or upgraded to at one of your colonies (one more is on its way). */
    static boolean underWay(String good) {
        for (MarketAPI m : Misc.getPlayerMarkets(false)) for (Industry ind : m.getIndustries()) {
            try {
                String to = ind.isUpgrading() ? ind.getSpec().getUpgrade() : ind.isBuilding() ? ind.getId() : null;
                if (to != null) for (Producer p : producersOf(good)) if (p.id.equals(to)) return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /** Pure: how much of a month's need goes unmet, from Theory of Toolbox's spare (production less demand, the contract included). */
    static int shortfall(int need, Integer spare) { return spare == null || spare >= 0 || need <= 0 ? 0 : Math.min(need, -spare); }

    /**
     * 0.2.39.0: what Ashes of the Domain's open production orders still need, by good: each order line's remaining units times
     * its goods per unit (AoTDProductionOrderData.reqResourcesPerUnit). Production waits on those goods, which come from
     * your colonies' output, so a big order (Auto Outfitting's weapons for a fleet) crawls when nobody makes one.
     */
    static Map<String, Integer> orders = new LinkedHashMap<String, Integer>();

    /** 0.3.10.6: the goods your Coronal Hypershunts are short of (CAHypershunt.shortfalls), as of the last update. */
    static Map<String, Integer> shunt = new LinkedHashMap<String, Integer>();

    @SuppressWarnings("unchecked")
    static void readOrders() {
        orders.clear();
        try {
            Class<?> mgr = CARefl.type(CASurplus.AOTD_PRODUCTION);
            Object inst = CARefl.invoke(CARefl.method(mgr, "getInstance"), null);
            Object snaps = inst == null ? null : CARefl.call(inst, "getCurrentSnapshots");
            if (!(snaps instanceof List)) return;
            for (Object snap : (List<Object>) snaps) {
                Object lines = CARefl.get(CARefl.field(snap.getClass(), "productionData"), snap);
                if (!(lines instanceof List)) continue;
                for (Object d : (List<Object>) lines) {
                    int remaining = ((Number) CARefl.call(d, "getRemainingUnits")).intValue();
                    if (remaining <= 0) continue;
                    // the exact goods still to deliver (per unit x amount, less what's delivered); per unit x remaining
                    // units if that can't be read, which counts goods already delivered for unfinished units again
                    Map<String, Integer> need = null;
                    try { Object r = CARefl.call(d, "getReqResources"); if (r instanceof Map) need = (Map<String, Integer>) r; } catch (Throwable ignored) { }
                    int mult = 1;
                    if (need == null) {
                        Object per = CARefl.get(CARefl.field(d.getClass(), "reqResourcesPerUnit"), d);
                        if (!(per instanceof Map)) continue;
                        need = (Map<String, Integer>) per;
                        mult = remaining;
                    }
                    for (Map.Entry<String, Integer> e : need.entrySet()) {
                        // special items an order takes aren't goods your colonies make
                        if (e.getValue() == null || e.getValue() <= 0 || Global.getSettings().getCommoditySpec(e.getKey()) == null) continue;
                        Integer cur = orders.get(e.getKey());
                        orders.put(e.getKey(), (cur == null ? 0 : cur) + e.getValue() * mult);
                    }
                }
            }
        } catch (Throwable t) {
            if (CALog.once("projorders:broken")) CADiagnostics.LOG.warn(CADiagnostics.TAG + "couldn't read Ashes of the Domain's production orders' goods", t);
        }
    }

    static boolean on() {
        return !broken && Global.getSettings().getModManager().isModEnabled(CAResearch.MOD) && CAData.settings().projectSupplyMode != 2;
    }

    /** The plan steps special projects add at this colony (none while they're being worked out). */
    static List<CAPlan.Step> stepsFor(MarketAPI m) {
        if (computing || m == null || STEPS.isEmpty()) return Collections.emptyList();
        List<CAPlan.Step> l = STEPS.get(m.getId());
        return l == null ? Collections.<CAPlan.Step>emptyList() : l;
    }

    /** Whether this pick is a special project's step at m, or on the way to one: it's built even if it earns less than it costs. */
    static boolean isStep(MarketAPI m, String industryId) {
        for (CAPlan.Step s : stepsFor(m)) if (s.id.equals(industryId) || CAPlan.leadsTo(industryId, s.id)) return true;
        return false;
    }

    static String name(String com) {
        try { return Global.getSettings().getCommoditySpec(com).getName(); } catch (Throwable t) { return com; }
    }

    static String buildingName(String id) {
        try { return Global.getSettings().getIndustrySpec(id).getName(); } catch (Throwable t) { return id; }
    }

    /** Units a month your colonies make: ToT's figure (what its contracts deliver from), else the game's supply. */
    static int yours(String com) {
        Integer tot = CAContracts.production(com);
        if (tot != null) return tot;
        int n = 0;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) n += supply(m, com);
        return n;
    }

    static int supply(MarketAPI m, String com) {
        try { CommodityOnMarketAPI c = m.getCommodityData(com); return c == null ? 0 : c.getMaxSupply(); } catch (Throwable t) { return 0; }
    }

    /**
     * 0.3.8.8: per good, {units a month your colonies make (the game's supply, as yours() without ToT), units every market
     * that isn't yours makes}, from one pass over the sector's markets (it was one pass per good; others() is gone).
     */
    static Map<String, int[]> supplies(Collection<String> goods) {
        Map<String, int[]> out = new HashMap<String, int[]>();
        for (String g : goods) out.put(g, new int[2]);
        com.fs.starfarer.api.campaign.FactionAPI player = Global.getSector().getFaction(com.fs.starfarer.api.impl.campaign.ids.Factions.PLAYER);
        for (MarketAPI m : Global.getSector().getEconomy().getMarketsCopy()) {
            boolean yoursHere = m.getFaction() == player, othersHere = !m.isPlayerOwned();   // as Misc.getPlayerMarkets(false), and the old others()
            if (!yoursHere && !othersHere) continue;
            for (Map.Entry<String, int[]> e : out.entrySet()) {
                int u = supply(m, e.getKey());
                if (yoursHere) e.getValue()[0] += u;
                if (othersHere) e.getValue()[1] += u;
            }
        }
        return out;
    }

    /** Reads the running project: what its unfinished stages still take, by good, and this month's share. */
    @SuppressWarnings("unchecked")
    static boolean read() throws Exception {
        monthly.clear(); left.clear(); other.clear(); project = null;
        Class<?> c = CARefl.type(MGR);
        Object mgr = CARefl.invoke(CARefl.method(c, "getInstance"), null);
        Object p = mgr == null ? null : CARefl.call(mgr, "getCurrentlyOnGoingProject");
        if (p == null) return false;
        Object spec = CARefl.call(p, "getProjectSpec");
        Object nm = CARefl.call(p, "getNameOverride");
        project = nm instanceof String && !((String) nm).isEmpty() ? (String) nm : String.valueOf(CARefl.call(spec, "getName"));
        Object now = CARefl.call(p, "getGpCostFromStages");
        if (now instanceof Map) for (Map.Entry<String, Integer> e : ((Map<String, Integer>) now).entrySet()) if (e.getValue() != null && e.getValue() > 0) monthly.put(e.getKey(), e.getValue());
        Object stages = CARefl.call(p, "getStages");
        if (stages instanceof List) for (Object st : (List<Object>) stages) {
            if (Boolean.TRUE.equals(CARefl.call(st, "isCompleted"))) continue;
            Object rem = CARefl.call(st, "getTotalGPCostFromStageAfterDelivery");
            if (rem instanceof Map) for (Map.Entry<String, Integer> e : ((Map<String, Integer>) rem).entrySet()) {
                if (e.getValue() == null || e.getValue() <= 0) continue;
                Integer cur = left.get(e.getKey());
                left.put(e.getKey(), (cur == null ? 0 : cur) + e.getValue());
            }
            if (Boolean.TRUE.equals(CARefl.call(st, "isPaidForStage"))) continue;   // its items were taken when it started
            Object costs = CARefl.call(CARefl.call(st, "getSpec"), "getOtherCosts");
            if (costs instanceof List) for (Object oc : (List<Object>) costs) {
                String id = String.valueOf(CARefl.call(oc, "getId"));
                int n = ((Number) CARefl.call(oc, "getAmount")).intValue();
                String type = String.valueOf(CARefl.call(oc, "getCostType"));
                other.add(n + " " + itemName(id, type));
            }
        }
        return true;
    }

    static String itemName(String id, String type) {
        try {
            if ("COMMODITY".equals(type)) return Global.getSettings().getCommoditySpec(id).getName();
            if ("ITEM".equals(type)) return Global.getSettings().getSpecialItemSpec(id).getName();
            if ("SHIP".equals(type)) return Global.getSettings().getHullSpec(id).getHullName() + " (ship)";
        } catch (Throwable ignored) { }
        return id;
    }

    /** The colonies that may take a producer: Approve and Auto ones where buildings go up. */
    static List<Host> hosts() {
        List<Host> hs = new ArrayList<Host>();
        CAData d = CAData.get();
        Map<String, Integer> copies = copies(d);
        for (MarketAPI m : Misc.getPlayerMarkets(false)) { Host h = host(m, d, copies); if (h != null) hs.add(h); }
        return hs;
    }

    /** 0.3.17.7: how many of your colonies have each industry (a duplicate may make room for a producer); empty with making room off. */
    static Map<String, Integer> copies(CAData d) {
        Map<String, Integer> copies = new HashMap<String, Integer>();
        if (d.settings.makeRoom != CATuning.MAKE_ROOM_OFF) for (MarketAPI m : Misc.getPlayerMarkets(false)) for (Industry ind : m.getIndustries())
            if (ind.isIndustry() && !ind.isHidden()) copies.merge(ind.getId(), 1, Integer::sum);
        return copies;
    }

    /** One colony as a producer's host, or null (0.3.82.0: on its own, so the daily pass reads one colony a task). */
    static Host host(MarketAPI m, CAData d, Map<String, Integer> copies) {
            boolean makeRoom = d.settings.makeRoom != CATuning.MAKE_ROOM_OFF;
            CAData.Colony c = d.colony(m.getId());
            if ((c.mode != CAData.Mode.AUTO && c.mode != CAData.Mode.APPROVE) || CAEngine.isOutpost(m) || CAHypershunt.is(m)
                    || m.hasTag("market_no_industries_allowed")) return null;
            Host h = new Host();
            h.id = m.getId(); h.name = m.getName(); h.size = m.getSize(); h.auto = c.mode == CAData.Mode.AUTO;
            h.freeSlots = Math.max(0, CABuild.freeSlots(m));
            h.ships = supply(m, "ships");
            for (Industry ind : m.getIndustries()) h.has.add(ind.getId());
            // 0.3.27.1: an upgrade of a producer counts as that producer (Row's Subsidised Farming is its Farming), so one more
            // isn't planned where the game won't offer it
            for (Producer p : PRODUCERS) for (Industry ind : m.getIndustries()) {
                try { if (!ind.getId().equals(p.id) && CAPlan.leadsTo(p.id, ind.getId())) h.has.add(p.id); } catch (Throwable ignored) { }
            }
            Set<String> exact = new HashSet<String>(), keep = new HashSet<String>();
            CAPlan.Plan plan = null;
            try { plan = CAPlan.build(m, c.profile); exact = plan.exact; keep = plan.keep; } catch (Throwable ignored) { }
            if (makeRoom && h.freeSlots <= 0) for (Industry ind : m.getIndustries()) {   // 0.3.17.7
                if (spareHere(ind, copies, c.locks, exact) && !CAEndgame.planStep(plan, ind.getId()) && !isProducerHere(m, ind.getId())) h.spare++;
            }
            for (Producer p : PRODUCERS) {
                // plan 2026-11-30 (change 10): a row of a mod that is off adds nothing here (its building has no spec, and
                // producersOf leaves it out of the plan), so its lookups are left out; they threw for every colony every day
                if (!on(p)) continue;
                // 0.3.17.7: the game won't build it here (no deposit, no farmland), research aside
                String nb = p.base != null ? p.base : p.id;
                try {
                    IndustrySpecAPI bs = CAPlan.spec(nb);   // plan 2026-11-30: the spec cache (null for an id that is not there)
                    if (bs != null && !h.has.contains(nb) && !bs.getNewPluginInstance(m).isAvailableToBuild() && (!CAAotD.enabled() || CAAotD.allows(nb, m))) h.cannot.add(nb);
                } catch (Throwable ignored) { }
                if (p.base != null) for (Industry ind : m.getIndustries()) {
                    String id = ind.getId();
                    // the base, or what it's upgraded from, already became something else
                    if (!id.equals(p.base) && !id.equals(p.id) && CAPlan.leadsTo(p.base, id)) h.occupied.add(p.base);
                }
                if (keep.contains(p.base) || c.locks.contains(p.base) || (p.root != null && c.locks.contains(p.root))) h.occupied.add(p.base);   // 0.3.29.0: keep
                try {
                    IndustrySpecAPI sp = CAPlan.spec(p.id);
                    if (sp != null && sp.getNewPluginInstance(m).isAvailableToBuild() && (!CAAotD.enabled() || CAAotD.allows(p.id, m))) h.unlocked.add(p.id);
                } catch (Throwable ignored) { }
            }
            return h;
    }

    /**
     * Pure (0.3.17.7): an industry a producer may replace: another of your colonies has one too, it's a working industry
     * (not population), not a locked slot, and not one the colony's world plan needs by exact id.
     */
    static boolean spareHere(Industry ind, Map<String, Integer> copies, Set<String> locks, Set<String> exact) {
        if (ind == null || !ind.isIndustry() || ind.isHidden() || ind.isBuilding() || ind.isUpgrading()) return false;
        String id = ind.getId();
        if (locks.contains(id) || exact.contains(id)) return false;
        try { if (ind.getSpec().hasTag(com.fs.starfarer.api.impl.campaign.ids.Industries.TAG_POPULATION)) return false; } catch (Throwable ignored) { }
        Integer n = copies.get(id);
        return n != null && n >= 2;
    }

    /** 0.3.17.7: this colony's industry is a planned producer here (one planned for a good isn't replaced for another). */
    static boolean isProducerHere(MarketAPI m, String id) {
        for (Producer p : PRODUCERS) if (p.id.equals(id) && isStep(m, id)) return true;
        return false;
    }

    /** Daily: reads the running project and plans producers for the goods your colonies don't make. */
    public static void update() { CAMemo.scope(() -> updateNow()); }   // 0.3.20.1: BMO and income reads kept for the look

    static void updateNow() {
        if (!on()) { STEPS.clear(); last = null; plannedAt = Float.NaN; project = null; shortBy.clear(); return; }   // 0.3.46.0: nothing kept across Off
        float now = CADay.now();
        if (CATime.fresh(computedAt, now, 1f)) return;   // 0.3.0.0 (A1 fix): the game's day is negative, so now - (-99) < 1 held every day and this never ran
        computedAt = now;
        computing = true;   // stepsFor gives none while this runs, as when STEPS was emptied here
        // plan 2026-11-30 (change 7): STEPS and the last plan are emptied on a full run, and at the end when no plan stands
        // (nothing to plan for, or the read failed). They were emptied here every day
        boolean stands = false;
        try {
            boolean running = read();
            shortBy.clear();
            if (running) for (Map.Entry<String, Integer> e : monthly.entrySet()) {
                int gap = shortfall(e.getValue() == null ? 0 : e.getValue(), CAContracts.spare(e.getKey()));
                if (gap <= 0) continue;
                shortBy.put(e.getKey(), gap);
                if (CALog.once("projshort:" + project + ":" + e.getKey()))
                    CALog.think(project + ": " + name(e.getKey()) + " is " + gap + " a month short. Your colonies use what they make, so none is left for the project.");
            }
            // spending freely (CASurplus.rich): AotD's own goods get producers even with no project running, since Grand Wonders,
            // megastructure restoration, Bifrost gates and AotD production all take them from your colonies' exports
            boolean rich = CASurplus.rich(CAData.settings());
            // 0.3.17.7: with production priorities on (Settings, Production), every good gets a producer when your colonies make
            // none: AotD's own goods and the vanilla ones (Domain-grade machinery stayed unmade outside spending freely)
            boolean every = CAData.settings().productionOn();
            // 0.3.24.0 (plan 2026-11-25, batch 3): past the Production line, goods your colonies are short of (CANeeds) get producers
            boolean line = CANeeds.lineMet(CAData.settings());
            readOrders();   // and the goods open production orders still need (0.2.39.0)
            shunt = CAHypershunt.shortfalls();   // 0.3.10.6: and what your Coronal Hypershunts are short of
            if (!running && !rich && !every && !line && orders.isEmpty() && shunt.isEmpty()) return;
            yours.clear(); sector.clear();
            Set<String> goods = new LinkedHashSet<String>(left.keySet());
            goods.addAll(monthly.keySet());
            goods.addAll(orders.keySet());
            goods.addAll(shunt.keySet());
            for (Producer p : PRODUCERS) { goods.add(p.good); for (String in : p.inputs) goods.add(in); }
            Map<String, Integer> made = new HashMap<String, Integer>();
            // 0.3.8.8: one read of the sector's markets for every good (yours and others read the whole list per good)
            Map<String, int[]> supplies = supplies(goods);
            for (String g : goods) {
                int[] n = supplies.get(g);
                Integer tot = CAContracts.production(g);   // ToT's figure first, as yours()
                int y = tot != null ? tot : n[0];
                yours.put(g, y); made.put(g, y); sector.put(g, n[1]);
            }
            Set<String> wanted = new LinkedHashSet<String>(left.keySet());
            if (rich) wanted.addAll(Arrays.asList(AOTD_GOODS));
            if (every) for (Producer p : PRODUCERS) wanted.add(p.good);   // 0.3.17.7
            wanted.addAll(orders.keySet());
            wanted.addAll(shunt.keySet());
            List<String> missing = new ArrayList<String>();
            for (String g : wanted) if (!madeAny(made, g)) missing.add(g);
            List<String> shortGoods = new ArrayList<String>();
            for (String g : shortBy.keySet()) if (madeAny(made, g) && !underWay(g)) shortGoods.add(g);   // 0.3.11.9: made, none left over, none on the way
            NEEDS.clear();
            if (line) for (String g : CANeeds.shortGoods()) {   // 0.3.24.0
                if (producersOf(g).isEmpty() || underWay(g)) continue;
                NEEDS.add(g);
                if (!madeAny(made, g)) { if (!missing.contains(g)) missing.add(g); }
                else if (!shortGoods.contains(g)) shortGoods.add(g);
            }
            int ships = Math.max(0, yours.get("ships") == null ? 0 : yours.get("ships"));
            Set<String> built = new HashSet<String>();
            for (MarketAPI m : Misc.getPlayerMarkets(false)) for (Industry ind : m.getIndustries()) built.add(ind.getId());
            // plan 2026-11-30 (change 7): the plan and its steps stand while everything plan() reads is the same (planSig) and
            // the last full run is under PLAN_DAYS old. The hosts (a plugin instance and a build-menu check per producer row
            // per colony) and the plan are then not worked out again. What can come later, by up to 6 days: a producer step
            // whose build-menu answer changed with no change at any colony, in research or in the cache epoch
            CASettings s = CAData.settings();
            long sig;
            try { sig = planSig(missing, shortGoods, built, made, goods, ships, s); } catch (Throwable t) { sig = System.nanoTime(); }
            if (planKept(last != null, sig, plannedSig, plannedAt, now)) { stands = true; return; }
            if (CAPass.draining()) { queueHosts(missing, shortGoods, built, made, ships, s, sig, now); stands = true; return; }   // 0.3.82.0
            finishPlan(missing, shortGoods, hosts(), built, made, ships, s, sig, now);
            stands = true;
        } catch (Throwable t) {
            broken = true;
            stands = false;
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "can't read Vaults of Knowledge's special projects; their supply is left to you", t);
        } finally {
            computing = false;
            if (!stands) { STEPS.clear(); last = null; plannedAt = Float.NaN; }   // plan 2026-11-30 (change 7): no plan stands
        }
    }

    /**
     * 0.3.82.0: the hosts as one pass task a colony, then the plan. One task read them all: 23 to 50 ms at 23 colonies. The old
     * plan and its steps stay until the last task; the tasks run right after this step, before anything reads a plan.
     */
    static void queueHosts(final List<String> missing, final List<String> shortGoods, final Set<String> built, final Map<String, Integer> made, final int ships,
                           final CASettings s, final long sig, final float now) {
        final CAData d = CAData.get();
        final Map<String, Integer> copies = copies(d);
        final List<Host> hs = new ArrayList<Host>();
        List<Runnable> parts = new ArrayList<Runnable>();
        for (final MarketAPI m : Misc.getPlayerMarkets(false)) parts.add(() -> {
            if (!m.isPlayerOwned() || !m.isInEconomy()) return;   // lost since the list was made
            computing = true;   // stepsFor gives none, as while updateNow runs
            try { CAMemo.scope(() -> { Host h = host(m, d, copies); if (h != null) hs.add(h); }); }
            catch (Throwable t) { CAStep.warn("special project supply step", "special project host check failed at " + m.getName(), t); }
            finally { computing = false; }
        });
        parts.add(() -> {
            boolean ok = false;
            computing = true;
            try { CAMemo.scope(() -> finishPlan(missing, shortGoods, hs, built, made, ships, s, sig, now)); ok = true; }
            catch (Throwable t) { CAStep.warn("special project supply step", "special project plan failed", t); }
            finally {
                computing = false;
                if (!ok) { STEPS.clear(); last = null; plannedAt = Float.NaN; }
            }
        });
        CAPass.parts("special project hosts (colony)", parts);
    }

    /** The plan from the hosts, its steps and its log lines. */
    static void finishPlan(List<String> missing, List<String> shortGoods, List<Host> hosts, Set<String> built, Map<String, Integer> made, int ships,
                           CASettings s, long sig, float now) {
            STEPS.clear();
            last = null;
            plannedSig = sig; plannedAt = now;
            last = plan(missing, shortGoods, hosts, built, made, ships);
            for (Plan pl : last.plans) {
                String forWhat = forWhat(pl.good);
                // a producer Auto doesn't build (not rated, or measured with measured buildings set to Ignore) would sit
                // first in the plan forever (0.2.38.0): it's yours to build instead
                if (!CADiagnostics.autopilotBuilds(pl.building) && !CAEngine.isSupported(pl.building)) {
                    if (CALog.once("yours:" + pl.good))   // 0.3.1.0: one key per good (it held per project and host before)
                        CALog.quiet(pl.hostName + ": " + buildingName(pl.building) + " would make " + name(pl.good) + " (" + forWhat + "). Autopilot does not build it.");   // 0.3.6.6: starsector.log only
                    continue;
                }
                if (s.projectSupplyMode == 0) {
                    List<CAPlan.Step> l = STEPS.get(pl.host);
                    if (l == null) { l = new ArrayList<CAPlan.Step>(); STEPS.put(pl.host, l); }
                    l.add(new CAPlan.Step(CAPlan.Kind.BUILD, pl.building, buildingName(pl.building) + " (" + name(pl.good) + " for " + forWhat + ")"));
                }
                if (CALog.once("proj:" + forWhat + ":" + pl.good + ":" + pl.host + ":" + pl.building))
                    CALog.think(pl.hostName + ": " + (s.projectSupplyMode == 0 ? "Planning " : "Build ") + buildingName(pl.building) + " for " + name(pl.good)
                            + " (" + forWhat + (pl.locked ? ", research first" : "") + ").");
            }
            for (String g : last.unresolved) if (CALog.once("yours:" + g))
                CALog.quiet(name(g) + " (" + forWhat(g) + "): no Auto colony can host " + hostText(g) + ".");   // 0.3.6.6: starsector.log only
            if (project != null && !other.isEmpty() && CALog.once("projo:" + project + ":" + other))
                CALog.quiet(project + " also needs " + CAContracts.join(other) + ".");   // 0.3.6.6: starsector.log only
    }

    /** plan 2026-11-30 (change 7): what the kept plan was made from (planSig), and the day of that full run (NaN: none). */
    static long plannedSig = 0L;
    static float plannedAt = Float.NaN;
    /** plan 2026-11-30 (change 7): days a plan stands while everything plan() reads stays the same. */
    static final float PLAN_DAYS = 7f;

    /** Pure: the kept plan stands: there is one, made less than PLAN_DAYS ago from the same signature. */
    static boolean planKept(boolean have, long sig, long sigWas, float at, float now) {
        return have && sig == sigWas && CATime.fresh(at, now, PLAN_DAYS);
    }

    /**
     * plan 2026-11-30 (change 7): everything plan() and the steps' labels read, as one number. The goods to plan for in
     * order (missing, then short), the buildings your colonies have, which goods they make at all, the ships they make,
     * what each good is planned for (the project, production orders, the hypershunt, your colonies' shortages) and the two
     * settings. For the hosts: the cache epoch, every colony's signature, each colony's ship output, how many techs are
     * researched and how many buildings are quarantined.
     */
    static long planSig(List<String> missing, List<String> shortGoods, Set<String> built, Map<String, Integer> made, Set<String> goods, int ships, CASettings s) {
        long h = 17L;
        for (String g : missing) h = CACache.mix(h, CACache.spread(g));
        h = CACache.mix(h, 31L);
        for (String g : shortGoods) h = CACache.mix(h, CACache.spread(g));
        h = CACache.mix(h, CACache.unordered(built));
        long makes = 0L;
        for (String g : goods) if (madeAny(made, g)) makes += CACache.spread(g);
        h = CACache.mix(h, makes);
        h = CACache.mix(h, ships);
        h = CACache.mix(h, CACache.spread(project));
        h = CACache.mix(h, CACache.unordered(left.keySet()));
        h = CACache.mix(h, CACache.unordered(orders.keySet()));
        h = CACache.mix(h, CACache.unordered(shunt.keySet()));
        h = CACache.mix(h, CACache.unordered(NEEDS));
        h = CACache.mix(h, s.projectSupplyMode * 8 + s.makeRoom);
        h = CACache.mix(h, CACache.epoch());
        h = CACache.mix(h, CAEngine.empireSig());
        long shipsAt = 0L;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) shipsAt += CACache.mix(CACache.spread(m.getId()), supply(m, "ships"));
        h = CACache.mix(h, shipsAt);
        h = CACache.mix(h, CAResearch.researchedNow());   // 0.3.46.0
        return CACache.mix(h, CADiagnostics.count(CADiagnostics.Level.QUARANTINED));
    }

    /** AotD's goods, which only its upgraded industries make; spending freely, every one gets a producer. */
    static final String[] AOTD_GOODS = {"refined_metal", "purified_rare_metal", "advanced_components", "domain_heavy_machinery"};

    /** What a good is needed for: the running special project, else AotD's wonders, gates and production (spending freely). */
    static String forWhat(String good) {
        if (project != null && left.containsKey(good)) return project;
        if (orders.containsKey(good)) return "production orders";
        if (shunt.containsKey(good)) return "the Coronal Hypershunt";   // 0.3.10.6
        if (NEEDS.contains(good)) return "short at your colonies";   // 0.3.24.0
        if (!Arrays.asList(AOTD_GOODS).contains(good)) return "every good made at home";   // 0.3.17.7
        return "AotD wonders and gates";
    }

    /**
     * 0.3.17.7: goods your colonies make none of that no colony can host a producer for today (no slot, no duplicate to
     * replace, no base to upgrade, or not buildable there). Auto-expansion reads it: a new colony is room for them.
     */
    public static List<String> unhosted() {
        Result r = last;
        return r == null ? Collections.<String>emptyList() : r.unresolved;
    }

    static String routeText(Plan pl) {
        Producer p = null;
        for (Producer x : PRODUCERS) if (x.id.equals(pl.building) && x.good.equals(pl.good)) p = x;
        String how = p == null || p.base == null ? "a new building" : pl.route == 2 ? "an upgrade of its " + buildingName(p.base)
                : pl.route == 1 ? "upgrading its " + buildingName(p.root) + " to " + buildingName(p.base) + " first" : "building " + buildingName(p.base) + " first";
        return how + (pl.locked ? " (needs research)" : "");
    }

    static String hostText(String good) {
        List<String> l = new ArrayList<String>();
        for (Producer p : producersOf(good)) l.add(buildingName(p.id) + (p.base == null ? "" : ", from " + buildingName(p.base)) + ", size " + p.minSize + "+");
        return l.isEmpty() ? "no building Autopilot knows makes it" : CAContracts.join(l);
    }

    // ---------------- panel ----------------

    public static void render(TooltipMakerAPI t, CASettings s) {
        Color hl = Misc.getHighlightColor(), gray = Misc.getGrayColor(), bad = Misc.getNegativeHighlightColor();
        // 0.3.0.0 (WS-F3 fix, research 04 section 7 #13): the mode as a readout, one short line and the plan rule on hover (was 70 words)
        CATheme.mode(t, CASettings.PROJECT_SUPPLY_NAMES[Math.max(0, Math.min(2, s.projectSupplyMode))]);
        t.addPara("Special projects take goods monthly, and a stage stops if one's missing.", 4f);
        // 0.3.0.0 (WS-F3 fix pass 2): the producers it plans are listed below
        if (project == null) {
            t.addPara("No special project is running.", gray, 4f);
            if (last != null && !last.plans.isEmpty()) {   // spending freely: AotD's goods for wonders, gates and production
                t.addPara("AotD goods (spending freely):", 4f);
                for (Plan pl : last.plans) t.addPara("    " + (buildingName(pl.building) + " at " + pl.hostName + " for " + name(pl.good) + ": " + routeText(pl)), gray, 2f);   // 0.3.8.6: no CALog.esc: plain addPara text and highlight values show as is
            }
            return;
        }
        t.addPara("Running: %s.", 6f, hl, project);
        for (Map.Entry<String, Integer> e : left.entrySet()) {
            String g = e.getKey();
            Integer y = yours.get(g), o = sector.get(g), mo = monthly.get(g);
            boolean none = y == null || y <= 0 || shortBy.containsKey(g);   // 0.3.11.9: short (none left for the project) shows red too
            t.addPara("%s: %s to deliver" + (mo != null ? ", %s this month" : "%s") + ". You make %s a month, others %s", 3f,
                    none ? bad : hl, name(g), "" + e.getValue(), mo != null ? "" + mo : "", "" + (y == null ? 0 : y), "" + (o == null ? 0 : o));
        }
        if (last != null) {
            for (Plan pl : last.plans) t.addPara("    " + (buildingName(pl.building) + " at " + pl.hostName + " for " + name(pl.good) + ": " + routeText(pl)), gray, 2f);   // 0.3.8.6: shown as is
            for (String g : last.unresolved) t.addPara("    " + (name(g) + ": no Approve or Auto colony can host it (" + hostText(g) + ")"), bad, 2f);   // 0.3.8.6: shown as is
        }
        if (!other.isEmpty()) t.addPara("Its stages also take " + CAContracts.join(other) + ".", gray, 4f);   // 0.3.8.6: shown as is; no "yours to find"
    }
}
