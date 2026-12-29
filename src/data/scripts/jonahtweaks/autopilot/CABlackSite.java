package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.*;

/**
 * 0.3.28.0 (plan 2026-11-25, batch 5, part 2): Black Site special projects, ask first (Settings, Special projects). With a
 * working Black Site, no project running and colony net at the Production line, one discovered project that was never done
 * is proposed (Approvals, kind "project"): projects whose first stage has its credits, items and ships ready and whose goods
 * your colonies make, the ones with no short goods first, then the cheapest. 0.3.71.0: a project that makes a thing (a ship,
 * a weapon, an item, goods, an AI core) is left to you; the ones that unlock a technology or give a lasting bonus are taken,
 * the Shroud ones too, and with Research on Auto one starts without asking. Approving it starts the project and its first stage the way the Black Site's screen
 * does; after that Autopilot starts each next stage when the last one is done and its credits fit the budget, one stage at a
 * time. A stage you pause, or a project you stop, is left to you. Needs Vaults of Knowledge.
 */
public final class CABlackSite {
    private CABlackSite() { }

    static final String PROJECT = "data.kaysaar.aotd.vok.scripts.specialprojects.models.AoTDSpecialProject";
    static final String DANGEROUS = "dangerous";
    /** CAMark: a project Autopilot started after your approval, and a stage it started. */
    static final String STARTED = "bsproj:", STAGE = "bsstage:";

    static boolean broken = false;

    static void reset() { broken = false; needDay = Integer.MIN_VALUE; NEED_STEPS.clear(); }

    // ---------------- pure ----------------

    /** Pure: months a stage's goods are spread over (VoK: days left / 30, at least 1). */
    static int monthsOf(float days) { return Math.max(1, Math.round(days / 30f)); }

    /** Pure: a month's share of what a stage still takes. */
    static int monthly(int total, int months) { return total <= 0 ? 0 : (int) Math.ceil(total / (double) Math.max(1, months)); }

    /** Pure: what a new commitment can take of a good a month without leaving your colonies or other commitments short. */
    static int spare(int supply, int demand, int commitments) { return Math.max(0, supply - demand - commitments); }

    /** 0.3.71.0: the tags and reward types of a project that makes a thing (Vaults of Knowledge 6: 9 ships, the Shadowlance, the nanoforge). */
    static final List<String> THING_TAGS = java.util.Arrays.asList("ship", "weapon"),
            THING_REWARDS = java.util.Arrays.asList("SHIP", "WEAPON", "FIGHTER", "ITEM", "COMMODITY", "AICORE");

    /**
     * Pure (0.3.71.0): the project makes a thing, so it is left to you. Rewards that can't be read (null) count as a thing.
     * The rest unlock a technology or give a lasting bonus (their reward is Vaults of Knowledge's own code, type CUSTOM).
     */
    static boolean makesThing(Collection<String> tags, Collection<String> rewardTypes) {
        if (rewardTypes == null) return true;
        if (tags != null) for (String t : THING_TAGS) if (tags.contains(t)) return true;
        for (String r : rewardTypes) if (THING_REWARDS.contains(r)) return true;
        return false;
    }

    /** Pure (0.3.71.0): with Research on Auto (CASettings.CONTRACT_NAMES index 1) a research project starts without asking. */
    static boolean autoStart(int researchMode) { return researchMode == 1; }

    /** Pure: a project Autopilot may propose or start. */
    static boolean askable(Collection<String> tags, Collection<String> rewardTypes, boolean discovered, boolean canDo, int completions, boolean startedBefore) {
        return discovered && canDo && completions == 0 && !startedBefore && !makesThing(tags, rewardTypes);
    }

    /** Pure: the better of two proposals: no short goods first, then the cheaper first stage. */
    static boolean better(int shortA, float costA, int shortB, float costB) {
        if ((shortA == 0) != (shortB == 0)) return shortA == 0;
        return costA < costB;
    }

    // ---------------- the game ----------------

    static Class<?> cls(String name) throws Exception { return CARefl.type(name); }

    static Object mgr() throws Exception { return CARefl.invoke(CARefl.method(cls(CAProjects.MGR), "getInstance"), null); }

    /** Pure (0.3.78.0): a selected project nobody started: Autopilot has no mark on it, and no stage is running, done, paid for or under way. */
    static boolean unstarted(boolean marked, int attempted, boolean anyDone, boolean anyPaid, boolean anyProgress) {
        return !marked && attempted == 0 && !anyDone && !anyPaid && !anyProgress;
    }

    static boolean unstarted(Object p) throws Exception {
        Object att = CARefl.call(p, "getCurrentlyAttemptedStages");
        boolean anyDone = false, paid = false, progress = false;
        for (Object st : stages(p)) {
            anyDone |= done(st);
            paid |= Boolean.TRUE.equals(CARefl.call(st, "isPaidForStage"));
            progress |= ((Number) CARefl.call(st, "getProgress")).floatValue() > 0f;
        }
        return unstarted(CAMark.at(STARTED + projectId(p)) != null, att instanceof Collection ? ((Collection<?>) att).size() : 0, anyDone, paid, progress);
    }

    // ---------------- 0.3.78.0: a building a project needs before it can start ----------------

    /** Project, building: Vaults of Knowledge starts Exotic-Mass Repolarisation only with a Fuel Refinery under your control (CompoundSpecialProject.canDoProject). */
    static final String[][] NEEDS = {{"aotd_compound_project", "aotd_fuel_refinery"}};
    static int needDay = Integer.MIN_VALUE;
    static final Map<String, List<CAPlan.Step>> NEED_STEPS = new HashMap<String, List<CAPlan.Step>>();

    /** Pure: the colony that gets the building: one with the building it upgrades from, then one with a free industry slot, then the biggest, then by name. */
    static int host(boolean[] hasBase, boolean[] freeSlot, int[] size, String[] name) {
        int best = -1;
        for (int i = 0; i < size.length; i++) {
            if (best < 0) { best = i; continue; }
            if (hasBase[i] != hasBase[best]) { if (hasBase[i]) best = i; continue; }
            if (freeSlot[i] != freeSlot[best]) { if (freeSlot[i]) best = i; continue; }
            if (size[i] != size[best]) { if (size[i] > size[best]) best = i; continue; }
            if (name[i].compareTo(name[best]) < 0) best = i;
        }
        return best;
    }

    /** The colony's step for a building a discovered project needs and you don't have (CAPlan.build). Worked out once a day. */
    static List<CAPlan.Step> stepsFor(MarketAPI m) {
        if (m == null || broken) return Collections.emptyList();
        int today = CATime.today();
        if (today != needDay) {
            needDay = today;
            NEED_STEPS.clear();
            try { needs(); }
            catch (Throwable t) { NEED_STEPS.clear(); CADiagnostics.LOG.warn(CADiagnostics.TAG + "special project buildings not planned today", t); }
        }
        List<CAPlan.Step> l = NEED_STEPS.get(m.getId());
        return l == null ? Collections.<CAPlan.Step>emptyList() : l;
    }

    static void needs() throws Exception {
        if (CAData.settings().projectAsks != 0 || !Global.getSettings().getModManager().isModEnabled(CAHypershunt.MOD)) return;
        Object mgr = mgr();
        if (mgr == null) return;
        List<MarketAPI> mine = new ArrayList<MarketAPI>();
        for (MarketAPI m : Misc.getPlayerMarkets(false)) if (CAStores.holds(m) && CAData.get().colony(m.getId()).mode != CAData.Mode.OFF) mine.add(m);
        if (mine.isEmpty()) return;
        for (String[] need : NEEDS) {
            com.fs.starfarer.api.loading.IndustrySpecAPI sp = CAPlan.spec(need[1]);
            Object p = CARefl.invoke(CARefl.method(cls(CAProjects.MGR), "getProject", String.class), mgr, need[0]);
            if (sp == null || p == null || !Boolean.TRUE.equals(CARefl.call(p, "wasEverDiscovered"))
                    || ((Number) CARefl.call(p, "getCountOfCompletion")).intValue() > 0) continue;
            boolean have = false;
            for (MarketAPI m : Misc.getPlayerMarkets(false)) if (m.hasIndustry(need[1])) have = true;
            if (have) continue;
            String base = sp.getDowngrade();
            int n = mine.size();
            boolean[] hasBase = new boolean[n], free = new boolean[n];
            int[] size = new int[n];
            String[] name = new String[n];
            for (int i = 0; i < n; i++) {
                MarketAPI m = mine.get(i);
                hasBase[i] = base != null && m.hasIndustry(base);
                free[i] = CABuild.freeSlots(m) > 0;
                size[i] = m.getSize();
                name[i] = String.valueOf(m.getName());
            }
            MarketAPI h = mine.get(host(hasBase, free, size, name));
            List<CAPlan.Step> l = NEED_STEPS.get(h.getId());
            if (l == null) { l = new ArrayList<CAPlan.Step>(); NEED_STEPS.put(h.getId(), l); }
            l.add(new CAPlan.Step(CAPlan.Kind.BUILD, need[1], CAWorldPlanner.industryName(need[1]) + " (the " + projectName(p) + " project needs one)"));
        }
    }

    /** 0.3.78.0: a commodity in a colony's normal Storage. The cores sat there and no stage counted them. 0.3.83.0: or a colony item. */
    static int stored(MarketAPI m, String id) {
        try { return (int) CAStores.count(Misc.getStorageCargo(m), id); }
        catch (Throwable t) { return 0; }
    }

    static int storedElsewhere(MarketAPI not, String id) {
        int n = 0;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) if (m != not) n += stored(m, id);
        return n;
    }

    /** Pure: {from Autopilot Storage, from normal Storage} for n taken, Autopilot Storage first. */
    static int[] split(int n, int autopilot) { int a = Math.max(0, Math.min(n, autopilot)); return new int[]{a, Math.max(0, n - a)}; }

    /** A colony with a working Black Site, or null. */
    static MarketAPI blackSite() {
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            Industry b = m.getIndustry(CASurplusResearch.BLACK_SITE);
            if (b != null && b.isFunctional()) return m;
        }
        return null;
    }

    /** A stage that can start now: its credits (0 when paid), goods a month, and its place in the project. */
    static final class Stage {
        Object raw;
        String id, name;
        int index;
        int items = MET;   // 0.3.72.2: MET, READY or WAIT
        float credits;
        final Map<String, Integer> goods = new LinkedHashMap<String, Integer>();
    }

    static String projectId(Object p) throws Exception { return String.valueOf(CARefl.call(CARefl.call(p, "getProjectSpec"), "getId")); }

    static String projectName(Object p) throws Exception {
        Object nm = CARefl.call(p, "getNameOverride");
        return nm instanceof String && !((String) nm).isEmpty() ? (String) nm : String.valueOf(CARefl.call(CARefl.call(p, "getProjectSpec"), "getName"));
    }

    @SuppressWarnings("unchecked")
    static List<Object> stages(Object p) throws Exception {
        Object l = CARefl.call(p, "getStages");
        return l instanceof List ? (List<Object>) l : Collections.<Object>emptyList();
    }

    static String stageId(Object st) throws Exception { return String.valueOf(CARefl.call(CARefl.call(st, "getSpec"), "getId")); }

    static boolean done(Object st) throws Exception { return Boolean.TRUE.equals(CARefl.call(st, "isCompleted")); }

    /** The first stage VoK lets start now with its credits, items and ships ready, or null. */
    @SuppressWarnings("unchecked")
    // ---------------- 0.3.72.2: a stage's AI cores, 0.3.83.0: and colony items ----------------
    // Vaults of Knowledge takes a stage's other costs from your colonies' Research Facility tabs (BlackSiteProjectManager.marketId,
    // "researchfacil"). Cores in Autopilot Storage were not counted, so a project with its cores on hand never started. Colony
    // items (Shrouded Substrate) were not either until 0.3.83.0.

    /** Pure (0.3.83.0): costs Autopilot moves into the tab. Ships, weapons and fighters are only taken from the tab. */
    static boolean movable(String type) { return "COMMODITY".equals(type) || "ITEM".equals(type); }

    /**
     * Stage.items and supply(): Vaults of Knowledge has everything (MET); the stage can start once what is at the facility's
     * colony is moved into the tab (READY); some is shipped first or is on its way (WAIT); your colonies don't hold it (NO).
     */
    static final int MET = 2, READY = 1, WAIT = 0, NO = -1;

    /**
     * Pure: one commodity or item a stage takes. {moved into the tab now from the facility colony's Autopilot Storage, shipped from
     * other colonies, 1 when the stage can start after the move}, or null when your colonies don't hold enough. What is on
     * its way counts, and nothing is moved in before all of it is at the facility's colony.
     */
    static int[] supplyPlan(int need, int inTabs, int here, int elsewhere, int coming) {
        int shortBy = need - Math.max(0, inTabs);
        if (shortBy <= 0) return new int[]{0, 0, 1};
        if (here >= shortBy) return new int[]{shortBy, 0, 1};
        int rest = shortBy - Math.max(0, here) - Math.max(0, coming);
        if (rest <= 0) return new int[]{0, 0, 0};
        return elsewhere >= rest ? new int[]{0, rest, 0} : null;
    }

    /** How many of a commodity or item your colonies' Research Facility tabs hold: what Vaults of Knowledge counts. */
    static int inTabs(String id) {
        float n = 0f;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            com.fs.starfarer.api.campaign.econ.SubmarketAPI sm = m.getSubmarket(CAResearch.SUBMARKET);
            if (sm != null && sm.getCargo() != null) n += CAStores.count(sm.getCargo(), id);
        }
        return (int) n;
    }

    /** 0.3.83.0: n of a commodity or item out of a cargo, or into one. Vaults of Knowledge counts items with no data of their own, as CAStores.count does. */
    static void take(com.fs.starfarer.api.campaign.CargoAPI c, String id, int n) {
        if (CAStores.isCommodity(id)) c.removeCommodity(id, n);
        else c.removeItems(com.fs.starfarer.api.campaign.CargoAPI.CargoItemType.SPECIAL, new com.fs.starfarer.api.campaign.SpecialItemData(id, null), n);
    }

    static String itemName(String id) {
        try { return CAStores.isCommodity(id) ? Global.getSettings().getCommoditySpec(id).getName() : CAItems.name(id); } catch (Throwable t) { return id; }
    }

    static void put(com.fs.starfarer.api.campaign.CargoAPI c, String id, int n) {
        if (CAStores.isCommodity(id)) c.addCommodity(id, n);
        else c.addSpecial(new com.fs.starfarer.api.campaign.SpecialItemData(id, null), n);
    }

    /**
     * 0.3.83.0: how many of an item the project selected at the Black Site still takes, past what the tabs hold: Exomatter
     * Processing leaves them in Autopilot Storage (CAExomatter). 0 with no project selected or Special projects off.
     */
    @SuppressWarnings("unchecked")
    static int reserved(String id) {
        if (broken || CAData.settings().projectAsks != 0) return 0;
        try {
            Object mgr = mgr(), p = mgr == null ? null : CARefl.call(mgr, "getCurrentlyOnGoingProject");
            if (p == null) return 0;
            int n = 0;
            for (Object st : stages(p)) {
                if (done(st) || Boolean.TRUE.equals(CARefl.call(st, "isPaidForStage"))) continue;
                Object l = CARefl.call(CARefl.call(st, "getSpec"), "getOtherCosts");
                if (l instanceof List) for (Object o : (List<Object>) l)
                    if (id.equals(CARefl.call(o, "getId")) && movable(String.valueOf(CARefl.call(o, "getCostType")))) n += Math.max(0, ((Number) CARefl.call(o, "getAmount")).intValue());
            }
            return Math.max(0, n - inTabs(id));
        } catch (Throwable t) { return 0; }
    }

    /**
     * A stage's other costs. what 0: looks only. 1: moves the commodities and items at the facility's colony from its Autopilot
     * Storage and Storage into the Research Facility tab. 2: also ships what other colonies hold to that colony, for the fee
     * and the days any shipment takes. Ships, weapons and fighters are yours to put in a Research Facility tab.
     * Nothing moves unless every cost is covered.
     */
    @SuppressWarnings("unchecked")
    static int supply(Object rawStage, int what, String why) throws Exception {
        Object l = CARefl.call(CARefl.call(rawStage, "getSpec"), "getOtherCosts");
        if (!(l instanceof List)) return READY;
        com.fs.starfarer.api.campaign.econ.SubmarketAPI tab = CAResearch.facilityTab();
        List<String> ids = new ArrayList<String>();
        List<int[]> plans = new ArrayList<int[]>();
        boolean ready = true;
        for (Object o : (List<Object>) l) {
            Object type = CARefl.call(o, "getCostType");
            String id = String.valueOf(CARefl.call(o, "getId"));
            int amount = ((Number) CARefl.call(o, "getAmount")).intValue();
            if (amount <= 0) continue;
            if (!movable(String.valueOf(type))) {
                Object met = CARefl.invoke(CARefl.method(cls(CAProjects.MGR), "haveMetReqForItem", String.class, float.class, ((Enum<?>) type).getDeclaringClass()),
                        null, id, (float) amount, type);
                if (!Boolean.TRUE.equals(met)) return NO;
                continue;
            }
            int in = inTabs(id);
            if (in >= amount) continue;
            if (tab == null || tab.getCargo() == null) return NO;
            int own = (int) CAStores.count(CAStores.of(tab.getMarket()), id);
            int here = own + stored(tab.getMarket(), id);   // 0.3.78.0: normal Storage too, here and at the other colonies
            int[] p = supplyPlan(amount, in, here, (int) CAStores.count(id) - own + storedElsewhere(tab.getMarket(), id), CAStores.inTransit(id, tab.getMarket().getId()));
            if (p == null) return NO;
            ids.add(id); plans.add(p);
            ready &= p[2] == 1;
        }
        if (ready) {
            if (what >= 1) for (int i = 0; i < ids.size(); i++) {
                int n = plans.get(i)[0];
                if (n <= 0) continue;
                int[] from = split(n, (int) CAStores.count(CAStores.of(tab.getMarket()), ids.get(i)));
                if (from[0] > 0) take(CAStores.of(tab.getMarket()), ids.get(i), from[0]);
                if (from[1] > 0) take(Misc.getStorageCargo(tab.getMarket()), ids.get(i), from[1]);
                put(tab.getCargo(), ids.get(i), n);
                CALog.quiet(tab.getMarket().getName() + ": " + n + " " + itemName(ids.get(i)) + " moved to the Research Facility tab for " + why);
            }
            return READY;
        }
        if (what >= 2) for (int i = 0; i < ids.size(); i++) shipTo(tab.getMarket(), ids.get(i), plans.get(i)[1], why);
        return WAIT;
    }

    /** Ships n of a commodity or item to the facility's colony from the other colonies' Autopilot Storage, the nearest first. */
    static void shipTo(MarketAPI to, String id, int n, String why) {
        String com = CAStores.isCommodity(id) ? id : null;
        com.fs.starfarer.api.campaign.SpecialItemData item = com != null ? null : new com.fs.starfarer.api.campaign.SpecialItemData(id, null);
        for (CAStores.Store st : CAStores.nearest(to)) {
            if (n <= 0) break;
            if (st.market == null || st.market.getId().equals(to.getId())) continue;
            int k = Math.min(n, (int) CAStores.count(st.cargo, id));
            if (k > 0 && CAStores.ship(st.market, to, com, item, k, why)) n -= k;
        }
        for (MarketAPI m : CAStores.byDistance(Misc.getPlayerMarkets(false), to)) {   // 0.3.78.0: then their normal Storage
            if (n <= 0) break;
            if (m == to || m.getPrimaryEntity() == null) continue;
            int k = Math.min(n, stored(m, id));
            if (k > 0 && CAStores.ship(Misc.getStorageCargo(m), m.getPrimaryEntity(), m.getId(), m.getName() + "'s Storage", to, com, item, k, why)) n -= k;
        }
    }

    static Stage nextStage(Object p) throws Exception {
        Object canAttempt = CARefl.method(cls(PROJECT), "canAttemptStage", String.class);
        int i = 0;
        for (Object st : stages(p)) {
            i++;
            if (done(st)) continue;
            String sid = stageId(st);
            if (!Boolean.TRUE.equals(CARefl.invoke(canAttempt, p, sid))) continue;
            Object spec = CARefl.call(st, "getSpec");
            int items = MET;
            if (!Boolean.TRUE.equals(CARefl.call(st, "haveMetCriteriaToStartOrResumeStage"))) {
                // 0.3.72.2: you have the credits and Autopilot Storage has the cores and items: they can be moved in
                if (CABuild.credits() < ((Number) CARefl.call(spec, "getCreditCosts")).floatValue()) continue;
                items = supply(st, 0, null);
                if (items == NO) continue;
            }
            Stage s = new Stage();
            s.raw = st; s.id = sid; s.index = i; s.items = items;
            s.name = String.valueOf(CARefl.call(spec, "getName"));
            s.credits = Boolean.TRUE.equals(CARefl.call(st, "isPaidForStage")) ? 0f : ((Number) CARefl.call(spec, "getCreditCosts")).floatValue();
            int months = monthsOf(((Number) CARefl.call(st, "getDaysLeft")).floatValue());
            Object rem = CARefl.call(st, "getTotalGPCostFromStageAfterDelivery");
            if (rem instanceof Map) for (Map.Entry<String, Integer> e : ((Map<String, Integer>) rem).entrySet())
                if (e.getValue() != null && e.getValue() > 0) s.goods.put(e.getKey(), monthly(e.getValue(), months));
            return s;
        }
        return null;
    }

    /** Credits of the stages after the first, paid as each starts. */
    static float laterCredits(Object p, String firstId) throws Exception {
        float n = 0f;
        for (Object st : stages(p)) {
            if (done(st) || Boolean.TRUE.equals(CARefl.call(st, "isPaidForStage")) || stageId(st).equals(firstId)) continue;
            n += ((Number) CARefl.call(CARefl.call(st, "getSpec"), "getCreditCosts")).floatValue();
        }
        return n;
    }

    /** Pure (0.3.83.0): the other costs and where they are taken from: "2 Alpha Core from ..., and 1 Radiant from a Research Facility tab". "" for none. */
    static String costText(List<String> moved, List<String> tabOnly) {
        String a = moved.isEmpty() ? "" : CAContracts.join(moved) + " from a Research Facility tab, Autopilot Storage or Storage";
        String b = tabOnly.isEmpty() ? "" : CAContracts.join(tabOnly) + " from a Research Facility tab";
        return a.isEmpty() ? b : b.isEmpty() ? a : a + ", and " + b;
    }

    static String costText(Object p) { return costText(otherCosts(p, true), otherCosts(p, false)); }

    /** 0.3.33.1: what the stages not done or paid take besides credits (Vaults of Knowledge's other costs), as "2 Paragon". 0.3.83.0: the ones Autopilot moves, or the others. */
    @SuppressWarnings("unchecked")
    static List<String> otherCosts(Object p, boolean moved) {
        Map<String, Integer> n = new LinkedHashMap<String, Integer>();
        try {
            for (Object st : stages(p)) {
                if (done(st) || Boolean.TRUE.equals(CARefl.call(st, "isPaidForStage"))) continue;
                Object l = CARefl.call(CARefl.call(st, "getSpec"), "getOtherCosts");
                if (!(l instanceof List)) continue;
                for (Object o : (List<Object>) l) {
                    String type = String.valueOf(CARefl.call(o, "getCostType")), id = String.valueOf(CARefl.call(o, "getId"));
                    int amount = ((Number) CARefl.call(o, "getAmount")).intValue();
                    if (amount <= 0 || movable(type) != moved) continue;
                    String name = id;
                    try {
                        if ("SHIP".equals(type)) name = Global.getSettings().getHullSpec(id).getHullName();
                        else if ("WEAPON".equals(type)) name = Global.getSettings().getWeaponSpec(id).getWeaponName();
                        else if ("FIGHTER".equals(type)) name = Global.getSettings().getFighterWingSpec(id).getWingName();
                        else if ("ITEM".equals(type)) name = Global.getSettings().getSpecialItemSpec(id).getName();
                        else if ("COMMODITY".equals(type)) name = Global.getSettings().getCommoditySpec(id).getName();
                    } catch (Throwable ignored) { }
                    Integer was = n.get(name);
                    n.put(name, was == null ? amount : was + amount);
                }
            }
        } catch (Throwable ignored) { }
        List<String> out = new ArrayList<String>();
        for (Map.Entry<String, Integer> e : n.entrySet()) out.add(Misc.getWithDGS(e.getValue()) + " " + e.getKey());
        return out;
    }

    /** 0.3.71.0: the types of the project's rewards (SHIP, WEAPON, ITEM, CUSTOM, ...), or null when they can't be read. */
    @SuppressWarnings("unchecked")
    static List<String> rewardTypes(Object p) {
        try {
            List<String> out = new ArrayList<String>();
            Object l = CARefl.call(CARefl.call(p, "getProjectSpec"), "getRewards");
            if (l instanceof List) for (Object r : (List<Object>) l) out.add(String.valueOf(CARefl.get(CARefl.field(r.getClass(), "type"), r)));
            return out;
        } catch (Throwable t) { return null; }
    }

    /** The reward in words: ships, weapons, items and commodities by name. Custom rewards have no name here. */
    @SuppressWarnings("unchecked")
    static List<String> rewards(Object p) {
        List<String> out = new ArrayList<String>();
        try {
            Object l = CARefl.call(CARefl.call(p, "getProjectSpec"), "getRewards");
            if (l instanceof List) for (Object r : (List<Object>) l) {
                String type = String.valueOf(CARefl.get(CARefl.field(r.getClass(), "type"), r)), id = String.valueOf(CARefl.get(CARefl.field(r.getClass(), "id"), r));
                String n = null;
                try {
                    if ("SHIP".equals(type)) n = "the " + Global.getSettings().getHullSpec(id).getHullName();
                    else if ("WEAPON".equals(type)) n = "the " + Global.getSettings().getWeaponSpec(id).getWeaponName();
                    else if ("ITEM".equals(type)) n = "a " + Global.getSettings().getSpecialItemSpec(id).getName();
                    else if ("COMMODITY".equals(type) || "AICORE".equals(type)) n = Global.getSettings().getCommoditySpec(id).getName();
                } catch (Throwable ignored) { }
                if (n != null) out.add(n);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** Daily (after the stalled restorations step). */
    public static void run() {
        CASettings s = CAData.settings();
        if (broken || CALog.whatIf() || s.projectAsks != 0 || !Global.getSettings().getModManager().isModEnabled(CAHypershunt.MOD)) return;
        try { step(s); }
        catch (Throwable t) {
            boolean lookup = t instanceof ClassNotFoundException || t instanceof NoSuchMethodException || t instanceof NoSuchFieldException || t instanceof LinkageError;
            if (lookup) { broken = true; CADiagnostics.LOG.warn(CADiagnostics.TAG + "can't read Vaults of Knowledge's special projects; none are proposed", t); }
            else CAStep.warn("special projects", "special projects failed today", t);
        }
    }

    @SuppressWarnings("unchecked")
    static void step(CASettings s) throws Exception {
        MarketAPI site = blackSite();
        if (site == null) return;
        Object mgr = mgr();
        if (mgr == null) return;
        Object cur = CARefl.call(mgr, "getCurrentlyOnGoingProject");
        // 0.3.78.0: a project picked on the Black Site's screen whose first stage never started ran nothing and held every
        // other project (AI Algorithm Analysis, selected for two years). It is picked up like one that was never selected
        boolean takeOver = cur != null && unstarted(cur);
        if (cur != null && !takeOver) { CAApprovals.dropLive("project:", null); next(s, mgr, cur, site); return; }
        if (!CANeeds.lineMet(s) || CANeeds.get() == null) return;
        Object best = null;
        Stage bestStage = null;
        List<String> bestShort = null;
        Object projects = CARefl.call(mgr, "getProjects");
        if (!(projects instanceof Map)) return;
        for (Object p : ((Map<String, Object>) projects).values()) {
            Object spec = CARefl.call(p, "getProjectSpec");
            if (spec == null) continue;
            String id = projectId(p);
            if (CAApprovals.held("project:" + id, "project")) continue;   // 0.3.33.1: a project you rejected doesn't win the pick over the others
            Object tags = CARefl.call(spec, "getTags");
            if (!askable(tags instanceof Collection ? (Collection<String>) tags : null, rewardTypes(p), Boolean.TRUE.equals(CARefl.call(p, "wasEverDiscovered")),
                    Boolean.TRUE.equals(CARefl.call(p, "canDoProject")), ((Number) CARefl.call(p, "getCountOfCompletion")).intValue(), CAMark.at(STARTED + id) != null)) continue;
            Stage st = nextStage(p);
            if (st == null) {
                if (CALog.once("bsproj:wait:" + id)) {
                    String other = costText(p);
                    CADiagnostics.LOG.info(CADiagnostics.TAG + "special project " + projectName(p) + " waits: no stage can start. Its stages take credits"
                            + (other.isEmpty() ? "" : ", " + other));
                }
                continue;
            }
            List<String> unmade = new ArrayList<String>(), shortGoods = new ArrayList<String>();
            for (Map.Entry<String, Integer> e : st.goods.entrySet()) {
                CANeeds.Good g = CANeeds.get().get(e.getKey());
                if (g == null || g.supply <= 0) unmade.add(CANeeds.name(e.getKey()));
                else if (spare(g.supply, g.demand, g.commitments()) < e.getValue()) shortGoods.add(CANeeds.name(e.getKey()));
            }
            if (!unmade.isEmpty()) {
                if (CALog.once("bsproj:unmade:" + id)) CADiagnostics.LOG.info(CADiagnostics.TAG + "special project " + projectName(p) + " not proposed: your colonies make no " + CAContracts.join(unmade));
                continue;
            }
            if (CAApprovals.reserveGate(st.credits) != null || !CAItems.canMove(s, st.credits)) continue;
            if (best == null || p == cur || (best != cur && better(shortGoods.size(), st.credits, bestShort.size(), bestStage.credits))) { best = p; bestStage = st; bestShort = shortGoods; }   // 0.3.78.0: the one selected there first
        }
        if (best == null) return;
        if (autoStart(s.researchMode)) {   // 0.3.71.0: Research on Auto: it starts, the way research does
            String id = projectId(best);
            CAApprovals.dropLive("project:", null);
            String err = start(id);
            if (err != null && CALog.once("bsproj:auto:" + id + ":" + Global.getSector().getClock().getMonth()))
                CADiagnostics.LOG.info(CADiagnostics.TAG + "special project " + projectName(best) + " not started: " + err);
        } else offer(best, bestStage, bestShort, site);
    }

    static String goodsText(Map<String, Integer> goods) {
        List<String> l = new ArrayList<String>();
        for (Map.Entry<String, Integer> e : goods.entrySet()) l.add(Misc.getWithDGS(e.getValue()) + " " + CANeeds.name(e.getKey()));
        return CAContracts.join(l);
    }

    static void offer(Object p, Stage st, List<String> shortGoods, MarketAPI site) throws Exception {
        final String id = projectId(p);
        String name = projectName(p);
        int count = stages(p).size();
        float later = laterCredits(p, st.id);
        List<String> d = new ArrayList<String>();
        d.add("The Black Site at " + site.getName() + " will start " + name + ", which has " + count + (count == 1 ? " stage" : " stages") + ".");
        d.add("Stage " + st.index + " costs " + Misc.getDGSCredits(st.credits) + " now" + (st.goods.isEmpty() ? "." : ", then " + goodsText(st.goods) + " a month from your exports until it's done."));
        if (later > 0f) d.add("The other stages cost " + Misc.getDGSCredits(later) + " in all, paid as each one starts, and each one starts once the last is done.");
        String other = costText(p);   // 0.3.33.1: Vaults of Knowledge takes these from your colonies' storage as each stage starts
        if (!other.isEmpty()) d.add("The stages also take " + other + ". Each part is taken as its stage starts.");
        if (st.items == WAIT) d.add("What stage " + st.index + " takes is shipped to the Research Facility first.");   // 0.3.83.0
        List<String> r = rewards(p);
        if (!r.isEmpty()) d.add("When it's done you get " + CAContracts.join(r) + ".");
        if (!shortGoods.isEmpty()) d.add(CAContracts.join(shortGoods) + (shortGoods.size() == 1 ? " is" : " are") + " short at your colonies, so it'll go slower until there's more of it.");
        d.add("If you reject it, it won't be offered again for " + CAApprovals.holdText("project") + ".");
        CAApprovals.dropLive("project:", "project:" + id);
        CAApprovals.offer("project:" + id, "project", site, "Start the " + name + " special project", st.credits, 0f, null, () -> start(id, true), d.toArray(new String[0]));
    }

    static String start(String id) { return start(id, false); }

    /**
     * The approval, or Research on Auto: the project, then its first stage that can start. 0.3.83.0: one you approved whose
     * items are shipped first is selected now, and next() starts its stage once they are at the facility.
     */
    static String start(String id, boolean approved) {
        try {
            Object mgr = mgr();
            MarketAPI site = blackSite();
            if (mgr == null || site == null) return "There's no working Black Site";
            Object cur = CARefl.call(mgr, "getCurrentlyOnGoingProject");
            if (cur != null && !unstarted(cur)) return "A project is already running at the Black Site";   // 0.3.78.0
            Object p = CARefl.invoke(CARefl.method(cls(CAProjects.MGR), "getProject", String.class), mgr, id);
            if (p == null) return "That project is gone";
            Stage st = nextStage(p);
            if (st == null) return "No stage can start now: credits, items or ships are missing";
            // 0.3.72.2: its cores and items go into the Research Facility tab; from another colony they are shipped first
            if (st.items != MET && supply(st.raw, 2, "special project " + projectName(p)) != READY) {
                if (!approved) return "Its items are on their way to the Research Facility";
                CARefl.invoke(CARefl.method(cls(CAProjects.MGR), "setCurrentlyOnGoingProject", cls(PROJECT)), mgr, p);
                CAMark.set(STARTED + id, CAMark.now());
                CALog.did("Black Site: " + projectName(p) + " selected. Stage " + st.index + " (" + st.name + ") starts when its items reach the Research Facility.", true);
                return null;
            }
            CARefl.invoke(CARefl.method(cls(CAProjects.MGR), "setCurrentlyOnGoingProject", cls(PROJECT)), mgr, p);
            CAMark.set(STARTED + id, CAMark.now());
            startStage(CAData.settings(), mgr, p, id, st, site);
            CALog.did("Black Site: " + projectName(p) + " started, stage " + st.index + " (" + st.name + ", " + Misc.getDGSCredits(st.credits) + ").", true);
            return null;
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "starting special project " + id + " failed", t);
            return "That failed; see starsector.log";
        }
    }

    /** A stage, the way the Black Site's screen starts one (SpecialProjectStageWindow, start_stage). */
    @SuppressWarnings("unchecked")
    static void startStage(CASettings s, Object mgr, Object p, String projectId, Stage st, MarketAPI site) throws Exception {
        CARefl.call(st.raw, "payForStage");
        // 0.3.85.0 (H121): booked at once, the credits have left your fleet whatever the calls below do
        CAMark.set(STAGE + projectId + ":" + st.id, CAMark.now());
        CABudget.charge(s, site.getId(), st.credits, 0f, 0f);   // VoK takes the credits from your fleet; booked on the month's budget
        ((List<String>) CARefl.call(p, "getCurrentlyAttemptedStages")).add(st.id);
        Object contract = CARefl.call(mgr, "getContract");
        if (contract != null) {
            CARefl.call(contract, "reApplyChanges");
            if (CAContracts.link()) {
                Object active = CARefl.invoke(CAContracts.activeMap, CAContracts.mgr());
                String cid = String.valueOf(CARefl.invoke(CAContracts.cId, contract));
                if (active instanceof Map && !((Map<String, Object>) active).containsKey(cid)) CARefl.invoke(CAContracts.addContract, CAContracts.mgr(), contract);
            }
        }
    }

    /** A project Autopilot started: the next stage once none is running, unless you paused one of its stages. */
    @SuppressWarnings("unchecked")
    static void next(CASettings s, Object mgr, Object p, MarketAPI site) throws Exception {
        String id = projectId(p);
        if (CAMark.at(STARTED + id) == null) return;   // a project you started is yours
        List<String> attempted = (List<String>) CARefl.call(p, "getCurrentlyAttemptedStages");
        for (Object st : stages(p)) {
            if (done(st)) continue;
            String sid = stageId(st);
            if (attempted.contains(sid)) return;   // one is running
            if (CAMark.at(STAGE + id + ":" + sid) != null) {   // one Autopilot started is paused: you paused it
                if (CALog.once("bsproj:paused:" + id)) CADiagnostics.LOG.info(CADiagnostics.TAG + "special project " + projectName(p) + ": a stage was paused, so its next stages are left to you");
                return;
            }
        }
        Stage st = nextStage(p);
        boolean wait = st == null || CAApprovals.reserveGate(st.credits) != null || !CAItems.canMove(s, st.credits);
        if (!wait && st.items != MET) wait = supply(st.raw, 2, "special project " + projectName(p)) != READY;   // 0.3.72.2
        if (wait) {
            if (CALog.once("bsproj:next:" + id + ":" + Global.getSector().getClock().getMonth()))
                CADiagnostics.LOG.info(CADiagnostics.TAG + "special project " + projectName(p) + ": the next stage waits for its credits, items or ships");
            return;
        }
        startStage(s, mgr, p, id, st, site);
        CALog.did("Black Site: " + projectName(p) + " stage " + st.index + " (" + st.name + ") started, " + Misc.getDGSCredits(st.credits) + ".");
    }
}
