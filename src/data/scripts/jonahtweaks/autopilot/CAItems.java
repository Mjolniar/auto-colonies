package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.CargoStackAPI;
import com.fs.starfarer.api.campaign.SpecialItemData;
import com.fs.starfarer.api.campaign.SpecialItemSpecAPI;
import com.fs.starfarer.api.campaign.comm.IntelInfoPlugin;
import com.fs.starfarer.api.campaign.econ.CommodityOnMarketAPI;
import com.fs.starfarer.api.campaign.econ.CommoditySpecAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.econ.MutableCommodityQuantity;
import com.fs.starfarer.api.characters.AdminData;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.impl.campaign.econ.impl.BaseIndustry;
import com.fs.starfarer.api.impl.campaign.econ.impl.InstallableItemEffect;
import com.fs.starfarer.api.impl.campaign.econ.impl.ItemEffectsRepo;
import com.fs.starfarer.api.impl.campaign.econ.impl.PopulationAndInfrastructure;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import com.fs.starfarer.api.impl.campaign.intel.PerseanLeagueMembership;
import com.fs.starfarer.api.impl.campaign.intel.events.HegemonyAICoresActivityCause;
import com.fs.starfarer.api.impl.campaign.intel.events.HegemonyHostileActivityFactor;
import com.fs.starfarer.api.impl.campaign.intel.events.HostileActivityEventIntel;
import com.fs.starfarer.api.impl.campaign.intel.inspection.HegemonyInspectionIntel;
import com.fs.starfarer.api.util.Misc;

import java.util.*;

/**
 * Places items from Autopilot Storage; places, upgrades, moves and pulls back AI cores by what they add against Hegemony
 * inspection risk; and places, moves and hires administrators where they earn their salary. Auto-mode colonies only.
 */
public class CAItems {
    static final float STANDARD_MOVE_FEE = CATuning.MOVE_FEE;   // 0.3.0.0 (A3): fees and day counts live in CATuning

    static final Map<String, Float> ITEM_VALUE = new HashMap<String, Float>();
    static {
        ITEM_VALUE.put("pristine_nanoforge", 100f); ITEM_VALUE.put("corrupted_nanoforge", 40f);
        ITEM_VALUE.put("synchrotron", 60f); ITEM_VALUE.put("catalytic_core", 50f);
        ITEM_VALUE.put("mantle_bore", 50f); ITEM_VALUE.put("plasma_dynamo", 50f);
        ITEM_VALUE.put("soil_nanites", 40f); ITEM_VALUE.put("biofactory_embryo", 40f);
        ITEM_VALUE.put("fullerene_spool", 40f);   // the Orbital Fusion Lamp is valued by what it changes (lampValue)
        ITEM_VALUE.put("coronal_portal", 80f); ITEM_VALUE.put("cryoarithmetic_engine", 70f);
        ITEM_VALUE.put("drone_replicator", 40f); ITEM_VALUE.put("dealmaker_holosuite", 60f);
        // Ashes of the Domain's Tenebrian items and Turing Engine (effects from VoK 5.0.7's code)
        ITEM_VALUE.put("aotd_shrouded_nanoforge", 160f);       // +6 output, +80% quality, no pollution
        ITEM_VALUE.put("aotd_shrouded_synchrotron", 120f);     // +6 fuel (+4 compound), no atmosphere needed
        ITEM_VALUE.put("aotd_atmospheric_driver", 70f);        // +3 food, suppresses extreme weather
        ITEM_VALUE.put("aotd_shrouded_catalytic_core", 50f);   // +3 metals, no atmosphere needed
        ITEM_VALUE.put("turing_engine", 110f);                 // +6 advanced components
        // United Aurora Federation 0.8.4c (uaf_specialItemEffectsRepo); Vaults of Knowledge adds its own buildings to their lists
        ITEM_VALUE.put("uaf_dimen_nanoforge", 100f);      // +2 every output, +50% ship and weapon quality, clears pollution on every update (0.3.38.0: a Pristine Nanoforge's quality value; its output counts by units)
        ITEM_VALUE.put("uaf_servosync_pump", 45f);        // +2 fuel, with or without an atmosphere (a Synchrotron's +3 needs none)
        ITEM_VALUE.put("uaf_modular_purifier", 35f);      // +2 metals and transplutonics, no requirement
        ITEM_VALUE.put("uaf_garrison_transmitter", 15f);  // spaceport or waystation: +10% accessibility; ground defenses x1.3 (itemScore by building)
        // never worth installing: Rice Cooker's +1 food comes with +5 heavy machinery and transplutonics demand (a shortage cuts
        // more than it adds); the Dimensional Stove only multiplies bonuses a bakery already has. 0.3.35.0: the Access Router's
        // tech_mining_mult is read by Tech-Mining (TechMining.getEffectivenessMult): valued in Tech-Mining only (CAModContent.routerScore)
        ITEM_VALUE.put("uaf_rice_cooker", 0f); ITEM_VALUE.put("uaf_dimen_microwave", 0f); ITEM_VALUE.put("uaf_access_router", 0f);
        // Vulpoids 0.10.3 (VulpoidModPlugin's item effects)
        ITEM_VALUE.put("midas_nanoforge", 90f);    // a pristine nanoforge's +3 output and +50% quality, eating ore instead of metals; pollutes like vanilla's
        ITEM_VALUE.put("lobster_bioforge", 40f);   // lobsters into the colony's storage every month; only in a Biotech Facility (itemScore)
        ITEM_VALUE.put("air_filter_core", 50f);    // Population & Infrastructure: suppresses pollution, extreme weather and toxic air (airFilterFits)
        ITEM_VALUE.put("vulpoid_biofactory_broken", 35f);   // 0.3.35.0: Mutated Bioforge, +2 organs (15 x 2 + 5), habitable worlds only
    }

    /**
     * Vulpoids' Nanofiltration Core: worth it only where it suppresses something (pollution, extreme weather, toxic air) and
     * the colony has the 4 volatiles and 4 transplutonics it needs on hand, since a shortage adds up to +50% hazard instead.
     */
    static boolean airFilterFits(MarketAPI m) {
        if (!m.hasCondition("pollution") && !m.hasCondition("extreme_weather") && !m.hasCondition("toxic_atmosphere")) return false;
        try { return m.getCommodityData("volatiles").getAvailable() >= 4 && m.getCommodityData("rare_metals").getAvailable() >= 4; }
        catch (Throwable t) { return false; }
    }

    /**
     * Never a polluting item in a forge on a habitable world (0.2.36.2), whatever the colony's goal, threat or the endgame:
     * vanilla's Heavy Industry (and every forge built on it) pollutes a habitable world the day such an item goes in, and
     * the pollution is permanent after 90 days (on a world already polluted, it makes that pollution permanent). Before,
     * this only cut the item's score by a quarter, and a War production goal doubled a nanoforge's, so it could happen.
     * Items tagged no_pollution (Ashes of the Domain's) and UAF's Dimensional Nanoforge (it clears pollution) are fine. Pure.
     */
    static boolean pollutesHabitable(boolean pollutingItem, boolean forge, boolean habitable) { return pollutingItem && forge && habitable; }

    static boolean wouldPollute(String itemId, MarketAPI m, Industry ind) {
        return pollutesHabitable(CAConditions.polluting(itemId), ind instanceof com.fs.starfarer.api.impl.campaign.econ.impl.HeavyIndustry,
                m != null && m.hasCondition("habitable"));
    }

    /** itemScore in a given building: UAF's Garrison Transmitter does a third as much in ground defenses as in a port; never a forge it would pollute. */
    static float itemScore(String id, MarketAPI m, CAData.Profile p, Industry ind) {
        if (ind != null && wouldPollute(id, m, ind)) return 0f;
        if (id.equals(CAModContent.ACCESS_ROUTER)) return CATech.blocksItem(id) ? 0f : CAModContent.routerScore(m, ind);   // 0.3.35.0: +35% Tech-Mining finds
        // Vulpoids: the Lobster Bioforge ends an Organ Farm's organs; a Biotech Facility keeps them (OrganFarm, 0.2.38.0)
        if (id.equals("lobster_bioforge") && (ind == null || !ind.getId().equals("biofacility"))) return 0f;
        float sc = itemScore(id, m, p);
        if (sc <= 0f || ind == null) return sc;
        if (id.equals("uaf_garrison_transmitter") && (ind.getId().equals("grounddefenses") || ind.getId().equals("heavybatteries"))) sc /= 3f;
        // 0.3.35.0: Industrial Evolution's Transmitter in a Military Base or High Command only unlocks its relays (both kinds, anywhere); it does its own work in an Interstellar Relay
        if (id.equals("IndEvo_transmitter") && !ind.getId().equals("IndEvo_IntArray")) return 0f;
        return sc;
    }
    /** Items this placer never installs: Ashes of the Domain blanks the Coronal Hypershunt Tap's buildings (it builds receivers),
     *  the AquaOrb has no effect so the game can't install it, and the Hyperdimensional Processor is for research. */
    static final Set<String> NEVER = new HashSet<String>(Arrays.asList("coronal_portal", "aotd_aquaorb", "omega_processor",
            "planetkiller", "jdp_lobster_eggs",   // JaydeePiracy: a story item, and +1 lobster for +8 Pather interest
            // Vulpoids' Vulpoid Bioforge starts its acceptance story: sector-wide vulpoid demand, then sanctions on the colony
            // holding it, a Knights of Ludd fleet and a saturation bombardment. Where it goes is your call (0.2.38.0)
            "vulpoid_biofactory",
            // 0.3.35.0: Industrial Evolution's Wormhole Anchor links the colony's Storage into one cargo with every Warphouse;
            // What We Left Behind's Overgrown Nanoforge cuts ship and fleet quality to a quarter and doubles faction fleet size
            "wormhole_anchor", "niko_MPC_overgrownNanoforgeItem",
            // 0.3.43.0: Industrial Evolution 5 lists these as installable. An ambassador goes in through CAIndEvo; a Forge Template
            // in a Hull Forge, Hull Deconstructor or Ancient Laboratory starts work on a ship, which is your call
            "IndEvo_amb", "IndEvo_ForgeTemplate", "IndEvo_EmptForgeTemplate", "IndEvo_DegForgeTemplate"));

    /** True when Autopilot Storage holds an Industrial Evolution VPC chip. */
    public static boolean storageHasVPC() {
        for (CAStores.Held h : CAStores.stacks()) {
            CargoStackAPI stack = h.stack;
            if (stack.isSpecialStack() && stack.getSpecialDataIfSpecial() != null && CAValue.isVpc(stack.getSpecialDataIfSpecial().getId())) return true;
        }
        return false;
    }

    public static List<MarketAPI> autoMarkets() {
        List<MarketAPI> out = new ArrayList<MarketAPI>();
        // 0.3.8.9: yours only: a Nexerelin-autonomous colony stays in your faction and keeps its mode
        for (MarketAPI m : Misc.getPlayerMarkets(false)) if (m.isPlayerOwned() && CAData.get().colony(m.getId()).mode == CAData.Mode.AUTO && !CAEngine.isOutpost(m)) out.add(m);
        return out;
    }

    public static void ensureStorageTabs() {
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (!CAStores.holds(m)) continue;   // 0.3.9.6 (C8): not at outposts or autonomous colonies, which Autopilot doesn't read
            try { if (!m.hasSubmarket(CAStoragePlugin.ID)) m.addSubmarket(CAStoragePlugin.ID); }
            catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "could not add Autopilot Storage at " + m.getName(), t); }
        }
    }

    static boolean canPay(CASettings s, float fee) {
        return fee <= 0f || (fee <= CABudget.available(s) && CABuild.credits() >= fee);
    }

    /**
     * 0.3.0.0 (B3 fix): canPay, and the move doesn't spend what the planner saves up for its earmarked pick (CAPlanner.setAside).
     * For CAItems' own paid moves (item installs and swaps, the Antimatter Stabilizer, core moves), which don't offer the planner
     * actions yet (0.3.0.x); canPay stays as it was for the other modules that call it.
     */
    static boolean canMove(CASettings s, float fee) {
        return canPay(s, fee) && (fee <= 0f || CAPlanner.setAside(fee, fee, 0f, null) == null);
    }

    /**
     * Value of an item with no entry above: any mod's item that registers an effect in the game's own item table (the
     * same table the install menu checks). An output booster is worth what its extra output suggests next to the vanilla
     * ones (Catalytic Core: +3 for 50); anything else gets a small value, so it's still used rather than left in storage.
     */
    static float modItemValue(String id) {
        InstallableItemEffect e = ItemEffectsRepo.ITEM_EFFECTS.get(id);
        if (e == null) return 0f;
        if (e instanceof com.fs.starfarer.api.impl.campaign.econ.impl.BoostIndustryInstallableItemEffect) {
            int up = ((com.fs.starfarer.api.impl.campaign.econ.impl.BoostIndustryInstallableItemEffect) e).getSupplyIncrease();
            if (up > 0) return 15f * up + 5f;
        }
        return 20f;
    }

    static float itemScore(String id, MarketAPI m, CAData.Profile p) {
        if (CATech.blocksItem(id)) return 0f;   // 0.3.36.0: Tech Luddic
        if (id.equals(LAMP)) {
            float lv = lampValue(m, p, false);
            if (lv <= 0f && m.hasCondition("hot") && planNeedsHeat(m, p)) lv = 1000f;   // its Extreme Heat opens a plan step
            return lv > 0f ? lv / 1000f : 0f;
        }
        if (id.equals("air_filter_core") && !airFilterFits(m)) return 0f;
        Float v = ITEM_VALUE.get(id);
        if (v == null) v = modItemValue(id);
        if (v <= 0f) return 0f;
        float mult = 1f;
        boolean war = p == CAData.Profile.WAR, sec = p == CAData.Profile.SECURITY, inc = p == CAData.Profile.INCOME;
        if (war && (id.endsWith("nanoforge") || id.equals("cryoarithmetic_engine"))) mult = 2f;
        if (sec && (id.equals("drone_replicator") || id.equals("cryoarithmetic_engine"))) mult = 1.5f;
        if (inc && (id.equals("dealmaker_holosuite") || id.equals("fullerene_spool"))) mult = 1.5f;
        if (CAEndgame.at(m)) {   // the endgame economy: ship production and defense first, income items count as usual
            mult = id.endsWith("nanoforge") || id.equals("cryoarithmetic_engine") ? 2f : id.equals("drone_replicator") ? 1.5f : 1f;
        }
        float extra = 0f;
        // 0.3.0.4: on 0.98.5a a Drone Replicator cancels Decivilized Subpopulation's -2 stability: 10 a stability point per size
        if (id.equals("drone_replicator")) for (String c : CASurvival.replicatorConditions()) if (m.hasCondition(c)) extra += 20f * m.getSize();
        return v * mult * m.getSize() + extra;
    }

    /** One placement per day at most, so each move is visible in the log. Only among the given Auto colonies (those not under siege). */
    public static void run(List<MarketAPI> markets) {
        Laps l = new Laps();   // 0.3.20.5
        // 0.3.33.1: colonies still yours only (a colony abandoned earlier in the pass is out of the economy)
        List<MarketAPI> mine = new ArrayList<MarketAPI>();
        for (MarketAPI m : markets) if (m != null && m.isPlayerOwned() && m.isInEconomy()) mine.add(m);
        if (CAPass.draining()) {   // 0.3.82.0: the items now, the cores and administrators as the pass's next task
            boolean did;
            try { did = itemParts(mine, l); }
            finally { try { l.done(); } catch (Throwable ignored) { } }
            if (did) return;
            List<Runnable> rest = new ArrayList<Runnable>();
            rest.add(() -> CAStep.guard("item, core or administrator placement", () -> {
                Laps r = new Laps();
                List<MarketAPI> now = new ArrayList<MarketAPI>();   // a frame or more later: only those still yours
                for (MarketAPI m : mine) if (m.isPlayerOwned() && m.isInEconomy()) now.add(m);
                try { coreParts(now, r); }
                finally { try { r.done(); } catch (Throwable ignored) { } }
            }));
            CAPass.next(rest);
            CAStep.more();
            return;
        }
        try { runParts(mine, l); }
        finally { try { l.done(); } catch (Throwable ignored) { } }
    }

    /** 0.3.20.5: the placement step over PART_LOG_MS writes one line with its parts, once a day at most. */
    static final float PART_LOG_MS = 20f;
    static int partLoggedDay = Integer.MIN_VALUE;

    /** 0.3.20.5: the time of each part of one placement step, and the part that acted. */
    static final class Laps {
        final long t0 = System.nanoTime();
        long at = t0;
        final StringBuilder parts = new StringBuilder();
        String acted;

        /** The time since the last lap goes to name (over 0.5 ms); did passes through. */
        boolean lap(String name, boolean did) {
            long now = System.nanoTime();
            float ms = (now - at) / 1000000f;
            at = now;
            if (ms >= 0.5f) parts.append(parts.length() > 0 ? ", " : "").append(name).append(' ').append(CAPerf.ms(ms)).append(" ms");
            if (did) acted = name;
            return did;
        }

        void done() {
            float ms = (System.nanoTime() - t0) / 1000000f;
            int day = CAEngine.today();
            if (ms <= PART_LOG_MS || day == partLoggedDay) return;
            partLoggedDay = day;
            CADiagnostics.LOG.info(CADiagnostics.TAG + "placement took " + CAPerf.ms(ms) + " ms: " + (parts.length() > 0 ? parts.toString() : "no part over 0.5 ms")
                    + (acted != null ? "; acted: " + acted : "; no action"));
        }
    }

    static void runParts(List<MarketAPI> markets, Laps l) { if (!itemParts(markets, l)) coreParts(markets, l); }

    /** The placement step up to the items: true when one of them acted (one placement a day). */
    static boolean itemParts(List<MarketAPI> markets, Laps l) {
        CAData d = CAData.get();
        CASettings s = d.settings;
        if (markets.isEmpty()) return true;
        // 0.3.9.6 (C3): over the colony limit, administrators first (every governed colony loses stability meanwhile)
        if (adminsNeededNow(d) > 0) {
            if (s.adminOptimal && l.lap("administrators", assignAdmin(d, markets))) return true;
            if (s.adminHiring && l.lap("hiring", hireAdmin(d, s, markets))) return true;
        }
        boolean items = CASync.has("items");   // 0.3.6.0 story mode: Colony items
        if (items && l.lap("lamp", pullLamp(d, markets))) return true;
        if (items && l.lap("polluting forge", pullPollutingForge(d, markets))) return true;
        return items && l.lap("items", placeItem(d, s, markets));
    }

    /** The rest of the placement step: the fuel conversion, the cores and the administrators. */
    static void coreParts(List<MarketAPI> markets, Laps l) {
        CAData d = CAData.get();
        CASettings s = d.settings;
        if (markets.isEmpty()) return;
        boolean items = CASync.has("items");
        if (items && !s.disableStabilizers && l.lap("fuel", convertFuel(d, s, removable(s, markets)))) return;   // replaces a building, so only with Allow removals (0.3.34.0: per colony)
        if (!s.useAICores) { alphaWant = 0f; alphaWantAt = null; }   // 0.3.51.0: the room noted for an Alpha is from the last placement pass
        if (s.useAICores) l.lap("cores for steps", CASequence.placeCores(d, s) > 0);   // 0.3.80.0: first, and the day's other placement goes on
        if (s.useAICores && l.lap("cores", placeCore(d, s, markets))) return;
        boolean quiet = CALowProfile.on();   // Low profile places no Omega or IX cores (0.2.43.0)
        boolean omega = CASync.has("omega");   // 0.3.6.0 story mode: Omega and IX cores
        if (omega && s.useAICores && !quiet && l.lap("Omega", CAOmega.run(d, s, markets))) return;   // Omega Core Everywhere / Astral Ascension Renewed (0.2.38.0)
        if (omega && s.useAICores && !quiet && l.lap("IX", CAPanopticon.run(d, s, markets))) return;   // Emergent Threats: IX Revival's Panopticon cores (0.2.39.3)
        if (s.adminOptimal && l.lap("administrators", CASpecialists.seat(d, markets) || assignAdmin(d, markets) || moveAdmin(markets))) return;
        if (s.adminHiring) l.lap("hiring", hireAdmin(d, s, markets));
        else if (adminsUncovered(d) > 0 && CALog.once("admin:need:off:" + adminsNeeded(d)))   // 0.3.0.0 (WS-D): not for an expedition's own administrator
            CALog.advise("Administrators: needed for " + limitText(adminsNeeded(d), expansionsComing(d)) + ". Administrator hiring: off. "
                    + "Hire one, or set Administrators to Hire and place.");   // 0.3.8.6: the Settings rows' names
    }

    /**
     * One item a day from any colony's Autopilot Storage into the Auto colony building where it scores best. At the colony
     * it's stored in, it goes straight in; anywhere else it's shipped there first (CAStores, a fee and travel time) and goes
     * in once it has arrived, so an item never jumps across the sector for free.
     */
    /** One way to use a waiting item: this stack's item into this free building. */
    static class Placement {
        final CAStores.Held held; final SpecialItemSpecAPI spec; final SpecialItemData data; final MarketAPI m; final Industry ind; final float score;
        Placement(CAStores.Held held, SpecialItemSpecAPI spec, SpecialItemData data, MarketAPI m, Industry ind, float score) {
            this.held = held; this.spec = spec; this.data = data; this.m = m; this.ind = ind; this.score = score;
        }
        boolean local() { return m == held.market; }
    }

    /**
     * Best first (0.2.39.0): every waiting item is matched with every free building it fits, and the best-scoring pairs go
     * first, each building to one item. Before, items went in storage order, each to its own best building, so a lesser
     * item took a building a better one was waiting for and got swapped out a week later (an Auroran Dimensional
     * Nanoforge in Heavy Industry, then the Tenebrian Nanoforge), and a second copy was shipped to a colony whose first copy
     * had arrived but wasn't in yet (two Orbital Fusion Lamps to Umuzi). A copy already at the colony wins a tie with one
     * that would have to be shipped there; a building with a copy on its way is left for it.
     */
    static final String PRISTINE = "pristine_nanoforge", DIMENSIONAL = "uaf_dimen_nanoforge";

    /** Pure (0.3.40.0): a score that sorts ahead of another item's for the same building. */
    static float aheadOf(float own, float other) { return Math.max(own, other + 1f); }

    static boolean waiting(String itemId) {
        for (CAStores.Held h : CAStores.stacks()) {
            CargoStackAPI st = h.stack;
            if (!st.isSpecialStack() || st.getSize() < 1f || st.getSpecialDataIfSpecial() == null || !itemId.equals(st.getSpecialDataIfSpecial().getId())) continue;
            // 0.3.45.0: only one the placer can use: not quarantined, and beyond what research gathers there for a tech (as placements())
            try { if (CADiagnostics.itemLevel(itemId) == CADiagnostics.Level.QUARANTINED || st.getSize() <= CAResearch.held(h.market, itemId)) continue; } catch (Throwable ignored) { }
            return true;
        }
        return false;
    }

    /** What a Pristine Nanoforge would score in this building (0 where it can't go). */
    static float pristineScore(MarketAPI m, Industry ind, CAData.Profile profile, Map<String, Integer> deficit) {
        try {
            InstallableItemEffect e = ItemEffectsRepo.ITEM_EFFECTS.get(PRISTINE);
            SpecialItemSpecAPI ps = Global.getSettings().getSpecialItemSpec(PRISTINE);
            if (e == null || ps == null || !targets(ps).contains(ind.getId()) || !e.getUnmetRequirements(ind).isEmpty()) return 0f;
            return CAValue.itemPlacement(m, ind, PRISTINE, e, itemScore(PRISTINE, m, profile, ind), profile, deficit);
        } catch (Throwable t) { return 0f; }
    }

    static List<Placement> placements(CAData d, List<MarketAPI> markets, List<CAStores.Held> unplaced, Map<String, Integer> deficit) {
        List<Placement> out = new ArrayList<Placement>();
        // 0.3.40.0: with both waiting, UAF's Dimensional Nanoforge takes the forge first. Same +50% quality, and the Pristine
        // one has other uses (research that takes one, special projects, trade), so it's the one left over
        boolean pristineWaits = waiting(PRISTINE);
        Map<String, Float> kept = new HashMap<String, Float>();   // 0.3.82.0: two stores' stacks of one item score the same at a building
        for (CAStores.Held held : CAStores.stacks()) {
            CargoStackAPI stack = held.stack;
            if (!stack.isSpecialStack() || stack.getSize() < 1f) continue;
            SpecialItemSpecAPI spec = stack.getSpecialItemSpecIfSpecial();
            SpecialItemData data = stack.getSpecialDataIfSpecial();
            if (spec == null || data == null || NEVER.contains(spec.getId())) continue;
            if (CAValue.isVpc(spec.getId())) continue;   // 0.3.43.0: Industrial Evolution 5 lists its chips as colony items; CAIndEvo places them, under their own settings
            if (CADiagnostics.itemLevel(spec.getId()) == CADiagnostics.Level.QUARANTINED) continue;   // its code failed before
            if (stack.getSize() <= CAResearch.held(held.market, spec.getId())) continue;   // 0.3.17.7: research gathers it there for a tech
            InstallableItemEffect effect = ItemEffectsRepo.ITEM_EFFECTS.get(spec.getId());   // any mod's item, if it registers an effect
            String params = spec.getParams();
            if (effect == null || params == null) continue;
            Set<String> targets = targets(spec);
            int minSize = CABrewery.minSize(data);   // Substance.Abuse's Recipe Book makes nothing below its recipe count
            if (minSize < 0) continue;
            boolean any = false;
            int pather = CALowProfile.itemInterest(spec);
            for (MarketAPI m : markets) {
                if (CAHypershunt.is(m) || m.getSize() < minSize) continue;   // hypershunt: no buildings allowed, so an extra slot or output is wasted
                if (!CAMods.itemFits(spec.getId(), m)) continue;   // VIC's nanites: vanilla farmland and genetech only
                if (CALowProfile.pathBlocked(m, pather)) continue;   // Low profile: never to a Pather cell's 7 interest (0.2.43.0)
                if (CAModContent.ruralCounts(spec.getTags()) && CAModContent.ruralPolity(m)) continue;   // 0.3.46.0: 1 stability an item under Rural Polity
                CAData.Colony c = d.colony(m.getId());
                for (Industry ind : m.getIndustries()) {
                    if (!targets.contains(ind.getId()) || ind.getSpecialItem() != null || !ind.isFunctional() || ind.isHidden()) continue;
                    if (c.locks.contains(ind.getId()) || CAMods.leftToYou(ind.getId()) != null) continue;   // left to you: never touched (0.2.45.0)
                    if (CAGarden.leaving(m, ind)) continue;   // 0.3.33.1: the Garden of Elysium replaces it in days
                    String slot = spec.getId() + "|" + m.getId() + "|" + ind.getId();
                    Float had = kept.get(slot);
                    if (had != null) {
                        if (had > 0f) { out.add(new Placement(held, spec, data, m, ind, had)); any = true; }
                        continue;
                    }
                    kept.put(slot, 0f);
                    try {
                        if (!effect.getUnmetRequirements(ind).isEmpty()) continue;
                    } catch (Throwable t) { CADiagnostics.quarantine(ind.getId(), "item requirement check", t); continue; }
                    float sc = CAValue.itemPlacement(m, ind, spec.getId(), effect, itemScore(spec.getId(), m, c.profile, ind), c.profile, deficit);   // 0.3.0.0 (B1 fix, 02 section 9): credits a month, what its units really add here
                    if (sc > 0f) sc -= CAModContent.itemCrisisCost(m, ind);   // 0.3.35.0: Domain Phase Lab's mercenary crisis
                    if (sc > 0f && "roider_charter".equals(spec.getId())) sc += CAModContent.charterExtra(m, ind, c.profile);   // 0.3.39.0
                    if (sc > 0f && pristineWaits && DIMENSIONAL.equals(spec.getId())) sc = aheadOf(sc, pristineScore(m, ind, c.profile, deficit));   // 0.3.40.0
                    if (sc <= 0f) continue;
                    kept.put(slot, sc);
                    out.add(new Placement(held, spec, data, m, ind, sc));
                    any = true;
                }
            }
            if (!any && unplaced != null) unplaced.add(held);
        }
        Collections.sort(out, ORDER);
        return out;
    }

    /** Best score first; on a tie, the copy already at that colony. */
    static final Comparator<Placement> ORDER = new Comparator<Placement>() {
        public int compare(Placement a, Placement b) {
            int c = Float.compare(b.score, a.score);
            return c != 0 ? c : Boolean.compare(b.local(), a.local());
        }
    };

    /**
     * From placements in ORDER: each building goes to the first (best) item that wants it, and each stack fills as many
     * buildings as it has copies. A building whose item still has to be shipped is held for it.
     */
    static List<Placement> assign(List<Placement> sorted) {
        List<Placement> out = new ArrayList<Placement>();
        Set<String> taken = new HashSet<String>();
        Map<CargoStackAPI, Integer> left = new IdentityHashMap<CargoStackAPI, Integer>();   // two stores' stacks of one item are equal()
        for (Placement p : sorted) {
            String key = p.m.getId() + ":" + p.ind.getId();
            if (taken.contains(key)) continue;
            Integer n = left.get(p.held.stack);
            if (n == null) n = (int) p.held.stack.getSize();
            if (n <= 0) continue;   // every copy in this stack already has a building
            taken.add(key);
            left.put(p.held.stack, n - 1);
            out.add(p);
        }
        return out;
    }

    static Set<String> targets(SpecialItemSpecAPI spec) {
        Set<String> targets = new HashSet<String>();
        if (spec.getParams() != null) for (String p : spec.getParams().split(",")) targets.add(p.trim());
        return targets;
    }

    static boolean placeItem(CAData d, CASettings s, List<MarketAPI> markets) {
        Map<String, Integer> deficit = CAEngine.empireDeficits();   // 0.3.0.0 (B1 fix): read once a run
        List<CAStores.Held> unplaced = new ArrayList<CAStores.Held>();
        for (Placement p : assign(placements(d, markets, unplaced, deficit))) {
            if (CAUndo.undoes(p.m, "item", true, target(p.ind.getId(), p.spec.getId()))) continue;   // 0.3.22.0: taken out of there within the year
            if (!p.local()) {   // somewhere else: shipped there first, unless one is already on its way
                if (CAStores.inTransit(p.spec.getId(), p.m.getId()) > 0) continue;
                if (CAStores.ship(p.held.market, p.m, null, p.data, 1, "for " + p.ind.getCurrentName())) return true;
                continue;
            }
            float fee = CABudget.fee(s, STANDARD_MOVE_FEE);
            if (!canMove(s, fee)) return false;
            boolean took = false;   // 0.3.85.0 (H125): which steps ran, a spare copy in the store can't tell
            try {
                // the stack's own object: some mods keep state in a SpecialItemData subclass (a copy of Substance.Abuse's
                // Recipe Book loses its recipes and crashes the colony on every update)
                p.ind.setSpecialItem(p.data);
                if (p.ind.getSpecialItem() == null) throw new IllegalStateException("the building did not take the item");   // 0.3.9.7 (C10)
                CAStores.of(p.m).removeItems(CargoAPI.CargoItemType.SPECIAL, p.data, 1f);
                took = true;
                p.m.reapplyIndustries();   // the item's effect otherwise waits for the next economy update
                CABudget.charge(s, 0f, fee, 0f);
                idleAt = -99f;
                CAUndo.did(p.m, "item", true, target(p.ind.getId(), p.spec.getId()));   // 0.3.22.0
                CALog.did(p.m.getName() + ": " + p.spec.getName() + " installed in " + p.ind.getCurrentName()
                        + (fee > 0 ? " (" + Misc.getDGSCredits(fee) + " fee)" : "") + CAStores.from(p.m, p.data.getId()) + ".");
                return true;
            } catch (Throwable t) {
                // 0.3.9.7 (C10): the item stays in Autopilot Storage only, not in the building too
                boolean cleared = false;
                try { if (p.ind.getSpecialItem() != null) p.ind.setSpecialItem(null); cleared = p.ind.getSpecialItem() == null; }
                catch (Throwable ignored) { }
                try { if (took && cleared) CAStores.of(p.m).addSpecial(p.data, 1f); }   // 0.3.85.0 (H125): the copy taken from the store goes back
                catch (Throwable ignored) { }
                CADiagnostics.quarantine(p.ind.getId(), "installing " + p.spec.getId(), t);
                return false;
            }
        }
        // items with no free building anywhere: swapped in for a lesser one
        for (CAStores.Held held : unplaced) {
            SpecialItemSpecAPI spec = held.stack.getSpecialItemSpecIfSpecial();
            SpecialItemData data = held.stack.getSpecialDataIfSpecial();
            InstallableItemEffect effect = ItemEffectsRepo.ITEM_EFFECTS.get(spec.getId());
            if (swapItem(d, s, markets, held.market, spec, data, effect, targets(spec), deficit)) return true;
        }
        return false;
    }

    /** 0.3.20.6: days an item swapped out of a building stays out of that building. */
    static final float SWAP_HOLD_DAYS = 365f;

    /** 0.3.20.6: CAData.swapAt key of an item taken out of a building. Pure. 0.3.22.0: CAUndo's key, "marketId:item:-industryId/itemId". */
    static String holdKey(String marketId, String indId, String itemId) { return CAUndo.key(marketId, "item", false, target(indId, itemId)); }

    /** 0.3.22.0: the loop guard's target for an item in a building. Pure. */
    static String target(String indId, String itemId) { return indId + "/" + itemId; }

    /** 0.3.20.6: this item came out of this building less than SWAP_HOLD_DAYS ago. 0.3.22.0: the loop guard (CAUndo), installs and pulls included. */
    static boolean swapHeld(CAData d, MarketAPI m, Industry ind, String itemId) {
        if (CAUndo.undoes(m, "item", true, target(ind.getId(), itemId))) return true;
        Long at = d.swapAt().get(m.getId() + ":item:" + ind.getId() + ":" + itemId);   // a 0.3.20.6 stamp
        return at != null && Global.getSector().getClock().getElapsedDaysSince(at) < SWAP_HOLD_DAYS;
    }

    /** Worth swapping: the waiting item scores at least a quarter more than the known item installed. */
    static boolean better(float waiting, float installed) { return installed > 0f && waiting >= installed * 1.25f; }

    /**
     * With no free building for it, swaps a waiting item in for a lesser one in the same kind of building (a Pristine
     * Nanoforge for a Corrupted one); the old one goes back to Autopilot Storage. Never the Orbital Fusion Lamp (pullLamp
     * handles it), an item Autopilot can't value, or a building that uses its item up.
     */
    static boolean swapItem(CAData d, CASettings s, List<MarketAPI> markets, MarketAPI holder, SpecialItemSpecAPI spec, SpecialItemData data,
                            InstallableItemEffect effect, Set<String> targets, Map<String, Integer> deficit) {
        Industry best = null; MarketAPI bestM = null; float bestGain = 0f;
        if (PRISTINE.equals(spec.getId()) && waiting(DIMENSIONAL)) return false;   // 0.3.40.0: the Dimensional one goes first
        for (MarketAPI m : markets) {
            if (CAHypershunt.is(m) || !CAMods.itemFits(spec.getId(), m)) continue;
            CAData.Colony c = d.colony(m.getId());
            for (Industry ind : m.getIndustries()) {
                SpecialItemData old = ind.getSpecialItem();
                if (old == null || !targets.contains(ind.getId()) || old.getId().equals(spec.getId()) || LAMP.equals(old.getId())) continue;
                if (!ind.isFunctional() || ind.isHidden() || c.locks.contains(ind.getId()) || ind.getSpec().hasTag("consumes")) continue;
                if (CAMods.leftToYou(ind.getId()) != null) continue;   // left to you: its item stays (0.2.45.0)
                if (CAGarden.leaving(m, ind)) continue;   // 0.3.32.0
                if (swapHeld(d, m, ind, spec.getId())) continue;   // 0.3.20.6: swapped out of here within the year
                if (PRISTINE.equals(spec.getId()) && DIMENSIONAL.equals(old.getId())) continue;   // 0.3.40.0: same quality; the Pristine one keeps its other uses
                try { if (!effect.getUnmetRequirements(ind).isEmpty()) continue; } catch (Throwable t) { continue; }
                if (CALowProfile.pathBlocked(m, CALowProfile.itemInterest(spec) - CALowProfile.itemInterest(old.getId()))) continue;
                float flatNow = itemScore(old.getId(), m, c.profile, ind), flatThen = itemScore(spec.getId(), m, c.profile, ind);
                if (flatNow <= 0f || flatThen <= 0f) continue;   // one it can't value stays; one that can't go there never does (as before)
                InstallableItemEffect oldEffect = ItemEffectsRepo.ITEM_EFFECTS.get(old.getId());
                float[] sc = CAValue.swapScores(m, ind, spec.getId(), effect, flatThen, old.getId(), oldEffect, flatNow, c.profile, deficit);   // 0.3.20.6
                float now = sc[0], then = sc[1];
                if ((now > 0f ? better(then, now) : then > 0f) && then - now > bestGain) { bestGain = then - now; best = ind; bestM = m; }
            }
        }
        if (best == null) return false;
        if (bestM != holder) {   // shipped to that colony first; the swap happens once it's there
            // one on its way, or one already there waiting for its turn (it swaps itself in): no second copy (0.2.39.0)
            if (CAStores.inTransit(spec.getId(), bestM.getId()) > 0
                    || CAStores.of(bestM).getQuantity(CargoAPI.CargoItemType.SPECIAL, data) >= 1f) return false;
            return CAStores.ship(holder, bestM, null, data, 1, "to replace the " + name(best.getSpecialItem().getId()) + " in " + best.getCurrentName());
        }
        float fee = CABudget.fee(s, STANDARD_MOVE_FEE);
        if (!canMove(s, fee)) return false;
        SpecialItemData old = best.getSpecialItem();
        String oldName = name(old.getId());
        CargoAPI st = CAStores.of(bestM);
        boolean tookNew = false, storedOld = false;   // 0.3.85.0 (H125)
        try {
            best.setSpecialItem(data);
            st.removeItems(CargoAPI.CargoItemType.SPECIAL, data, 1f);
            tookNew = true;
            st.addSpecial(old, 1f);
            storedOld = true;
            bestM.reapplyIndustries();
            CABudget.charge(s, 0f, fee, 0f);
            idleAt = -99f;
            CAUndo.did(bestM, "item", false, target(best.getId(), old.getId()));   // 0.3.20.6; 0.3.22.0: through the loop guard
            CAUndo.did(bestM, "item", true, target(best.getId(), spec.getId()));
            CALog.did(bestM.getName() + ": Swapped " + spec.getName() + " into " + best.getCurrentName() + (fee > 0 ? " (" + Misc.getDGSCredits(fee) + " fee)" : "")
                    + CAStores.from(bestM, data.getId()) + ". " + oldName + " moved to Autopilot Storage.");
            return true;
        } catch (Throwable t) {
            // 0.3.9.7 (C10): the old item back in the building, the new one in Autopilot Storage, as before the swap
            try {
                if (storedOld) st.removeItems(CargoAPI.CargoItemType.SPECIAL, old, 1f);   // 0.3.85.0 (H125): only the steps that ran
                if (tookNew) st.addSpecial(data, 1f);
                best.setSpecialItem(old);
            } catch (Throwable ignored) { }
            CADiagnostics.quarantine(best.getId(), "swapping in " + spec.getId(), t);
            return false;
        }
    }

    static String name(String itemId) {
        try { return Global.getSettings().getSpecialItemSpec(itemId).getName(); } catch (Throwable t) { return itemId; }
    }

    // ---------------- waiting items ----------------

    /** A colony item in Autopilot Storage and the buildings it goes in. */
    public static class Idle {
        public SpecialItemData data;
        public SpecialItemSpecAPI spec;
        public InstallableItemEffect effect;
        public Set<String> targets = new HashSet<String>();
    }

    /** Credits a month per point of itemScore, at the default unit value: a Catalytic Core's 50 x size 6 comes to about +3 metals. */
    static final float POINT_CREDITS = 30f;

    static List<Idle> idle;
    static float idleAt = -99f;

    /** An Auto colony's building this item would go in right now (its kind, no item yet, requirements met), or null. */
    static Industry emptyTarget(Idle it, MarketAPI m) {
        CAData.Colony c = CAData.get().colony(m.getId());
        for (Industry ind : m.getIndustries()) {
            if (!it.targets.contains(ind.getId()) || ind.getSpecialItem() != null || !ind.isFunctional() || ind.isHidden() || c.locks.contains(ind.getId())) continue;
            if (CAMods.leftToYou(ind.getId()) != null) continue;   // left to you (0.2.45.0)
            if (CAGarden.leaving(m, ind)) continue;   // 0.3.32.0: the Garden of Elysium replaces it in days
            if (wouldPollute(it.spec.getId(), m, ind)) continue;   // a forge on a habitable world is no home for a polluting item
            try { if (it.effect.getUnmetRequirements(ind).isEmpty()) return ind; } catch (Throwable ignored) { }
        }
        return null;
    }

    /**
     * Colony items in Autopilot Storage that no Auto colony has a building for: a new building that would take one is
     * worth that much more (idleBonus). Industrial Evolution's VPC chips have their own placer. Refreshed daily.
     */
    public static List<Idle> idleItems() {
        float now = CADay.now();
        if (idle != null && CATime.fresh(idleAt, now, 1f)) return idle;   // 0.3.0.0 (A1 fix): idleAt = -99 after an install read as fresh on the game's negative clock, for the session
        idleAt = now;
        List<Idle> out = new ArrayList<Idle>();
        List<MarketAPI> auto = autoMarkets();
        for (CAStores.Store st : CAStores.all()) idleOf(st, auto, out);
        idle = out;
        return out;
    }

    /** 0.3.82.0: idleItems as the daily pass's tasks, one Autopilot Storage each; none when today's list is there. */
    static List<Runnable> idleParts() {
        List<Runnable> parts = new ArrayList<Runnable>();
        if (idle != null && CATime.fresh(idleAt, CADay.now(), 1f)) return parts;
        final List<Idle> out = new ArrayList<Idle>();
        final List<MarketAPI> auto = autoMarkets();
        for (final CAStores.Store st : CAStores.all()) if (!st.cargo.isEmpty()) parts.add(() -> idleOf(st, auto, out));
        parts.add(() -> { idle = out; idleAt = CADay.now(); });
        return parts;
    }

    /** One Autopilot Storage's waiting items, added to out. */
    static void idleOf(CAStores.Store st, List<MarketAPI> auto, List<Idle> out) {
        for (CargoStackAPI stack : st.cargo.getStacksCopy()) {
            if (!stack.isSpecialStack() || stack.getSize() < 1f) continue;
            SpecialItemSpecAPI spec = stack.getSpecialItemSpecIfSpecial();
            SpecialItemData data = stack.getSpecialDataIfSpecial();
            if (spec == null || data == null || NEVER.contains(spec.getId()) || LAMP.equals(spec.getId()) || CAValue.isVpc(spec.getId())) continue;
            if (CADiagnostics.itemLevel(spec.getId()) == CADiagnostics.Level.QUARANTINED) continue;
            InstallableItemEffect effect = ItemEffectsRepo.ITEM_EFFECTS.get(spec.getId());
            if (effect == null || spec.getParams() == null || CABrewery.minSize(data) < 0) continue;
            Idle it = new Idle();
            it.data = data; it.spec = spec; it.effect = effect;
            for (String p : spec.getParams().split(",")) it.targets.add(p.trim());
            boolean home = false;
            for (MarketAPI m : auto) if (!CAHypershunt.is(m) && CAMods.itemFits(spec.getId(), m) && emptyTarget(it, m) != null) { home = true; break; }
            if (!home) out.add(it);
        }
    }

    /** The building a waiting item would go in at this colony: one it has, or one it could build now; null if neither. */
    public static String fitsAt(Idle it, MarketAPI m) {
        if (!CAMods.itemFits(it.spec.getId(), m)) return null;
        Industry has = emptyTarget(it, m);
        if (has != null) return has.getId();
        boolean free = CABuild.freeSlots(m) > 0;
        for (String id : it.targets) {
            try {
                com.fs.starfarer.api.loading.IndustrySpecAPI sp = Global.getSettings().getIndustrySpec(id);
                if (sp == null || m.hasIndustry(id) || CAPlan.hasOrBetter(m, id)) continue;
                Industry inst = sp.getNewPluginInstance(m);
                if (!inst.isAvailableToBuild() || (inst.isIndustry() && !free)) continue;
                if (wouldPollute(it.spec.getId(), m, inst)) continue;
                if (CAAotD.enabled() && !CAAotD.allows(id, m)) continue;
                if (it.effect.getUnmetRequirements(inst).isEmpty()) return id;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    /** What a waiting item adds a month in a building of the pick's kind: its extra output, else its value next to the vanilla items. */
    static float itemWorth(Idle it, MarketAPI m, CAEngine.Pick p, CAData.Profile prof) {
        if (it.effect instanceof com.fs.starfarer.api.impl.campaign.econ.impl.BoostIndustryInstallableItemEffect) {
            int up = ((com.fs.starfarer.api.impl.campaign.econ.impl.BoostIndustryInstallableItemEffect) it.effect).getSupplyIncrease();
            float v = 0f;
            Map<String, Integer> deficit = CAEngine.empireDeficits();
            for (Map.Entry<String, Integer> e : p.supplied.entrySet()) {
                try { v += CAValue.boostLine(m, null, e.getValue(), e.getKey(), up, deficit); } catch (Throwable ignored) { }   // 0.3.0.0 (B1, 02 section 9): netted, by share
            }
            if (!p.supplied.isEmpty()) return Math.max(0f, v);   // a boost that adds nothing netted is worth nothing, not the flat item points
        }
        return itemScore(it.spec.getId(), m, prof) * POINT_CREDITS * CAEngine.unitValue / 100f;
    }

    /** A new building that would take a waiting item (one no colony has a building for) is worth what the item adds there. */
    public static void idleBonus(MarketAPI m, Industry inst, CAEngine.Pick p, CAData.Profile prof) {
        if (p.upgrade) return;
        Idle best = null; float bestV = 0f;
        for (Idle it : idleItems()) {
            if (!it.targets.contains(p.id) || !CAMods.itemFits(it.spec.getId(), m)) continue;
            if (CATech.blocksItem(it.spec.getId())) continue;   // 0.3.40.0: Tech Luddic never installs it
            if (wouldPollute(it.spec.getId(), m, inst)) continue;   // never goes in there, so no reason to build for it
            if (CALowProfile.pathBlocked(m, CALowProfile.itemInterest(it.spec))) continue;   // nor past Low profile's Pather line
            try { if (!it.effect.getUnmetRequirements(inst).isEmpty()) continue; } catch (Throwable t) { continue; }
            float v = itemWorth(it, m, p, prof);
            if (v > bestV) { bestV = v; best = it; }
        }
        if (best == null) return;
        p.fx[0] += bestV;
        p.lines.add("Uses the " + best.spec.getName() + " waiting in Autopilot Storage: about " + Misc.getDGSCredits(bestV) + " per month");
    }

    // ---------------- polluting forges ----------------

    /**
     * Vanilla's Heavy Industry (HeavyIndustry.updatePollutionStatus) adds pollution to a habitable world the day a polluting
     * item goes in (addedPollution), makes it permanent after DAYS_BEFORE_POLLUTION_PERMANENT (90) days (permaPollution), and
     * takes it away again if the item comes out before then. So at an Auto colony, a polluting item whose pollution is still
     * reversible goes back to Autopilot Storage (0.2.36.2): older versions could put one there. A locked building keeps it, as
     * does pollution that was already permanent or there before the item. One a day, like placements.
     */
    static boolean pullPollutingForge(CAData d, List<MarketAPI> markets) {
        for (MarketAPI m : markets) {
            if (!m.hasCondition("habitable")) continue;
            CAData.Colony c = d.colony(m.getId());
            for (Industry ind : m.getIndustries()) {
                if (!(ind instanceof com.fs.starfarer.api.impl.campaign.econ.impl.HeavyIndustry) || c.locks.contains(ind.getId())) continue;
                SpecialItemData item = ind.getSpecialItem();
                if (item == null || !CAConditions.polluting(item)) continue;
                com.fs.starfarer.api.impl.campaign.econ.impl.HeavyIndustry hi = (com.fs.starfarer.api.impl.campaign.econ.impl.HeavyIndustry) ind;
                if (!hi.isAddedPollution() || hi.isPermaPollution()) continue;
                int left = Math.max(0, Math.round(com.fs.starfarer.api.impl.campaign.econ.impl.HeavyIndustry.DAYS_BEFORE_POLLUTION_PERMANENT - hi.getDaysWithNanoforge()));
                try {
                    ind.setSpecialItem(null);
                    CAStores.of(m).addSpecial(item, 1f);
                    m.reapplyIndustries();
                    idleAt = -99f;
                    CAUndo.did(m, "item", false, target(ind.getId(), item.getId()));   // 0.3.22.0
                    CALog.did(m.getName() + ": " + name(item.getId()) + " moved from " + ind.getCurrentName() + " to Autopilot Storage. Pollution permanent in "
                            + left + " days. Lock the building to keep it there.", true);
                    return true;
                } catch (Throwable t) {
                    CADiagnostics.quarantine(item.getId(), "taking a polluting item out at " + m.getName(), t);
                    return false;
                }
            }
        }
        return false;
    }

    // ---------------- Orbital Fusion Lamp ----------------
    // In Population & Infrastructure (ItemEffectsRepo, PopulationAndInfrastructure.setSpecialItem) it cancels Cold, Very
    // Cold, Poor Light and Dark and always needs 10 volatiles (a shortage adds up to +50% hazard). On a world that isn't
    // cold it adds heat: Hot, or Extreme Heat in place of Hot; taking it out puts the old heat back. So it pays on a cold
    // or dark world, or where the colony's plan needs Extreme Heat (Terraforming Made Easy's ore projects take it in place
    // of extreme tectonic activity). Anywhere else it's only hazard: higher upkeep and slower growth.

    static final String LAMP = "orbital_fusion_lamp";
    static final String[] LAMP_CANCELS = {"cold", "very_cold", "poor_light", "dark"};
    static final int LAMP_VOLATILES = 10;

    /**
     * What the lamp is worth a month at this colony (CAConditions values): the conditions it cancels, less the heat it
     * adds and its volatiles at their base price. With the lamp in, the heat it added is already there, so a world that
     * isn't cold counts as having gone from Hot to Extreme Heat.
     */
    static float lampValue(MarketAPI m, CAData.Profile p, boolean installed) {
        float v = 0f;
        boolean cold = m.hasCondition("cold") || m.hasCondition("very_cold");
        for (String c : LAMP_CANCELS) if (m.hasCondition(c)) v -= CAConditions.value(m, c, p);
        if (!cold) {
            if (installed || m.hasCondition("hot")) v += CAConditions.value(m, "very_hot", p) - CAConditions.value(m, "hot", p);
            else if (!m.hasCondition("very_hot")) v += CAConditions.value(m, "hot", p);
        }
        try { v -= LAMP_VOLATILES * Global.getSettings().getCommoditySpec("volatiles").getBasePrice(); } catch (Throwable ignored) { }
        return v;
    }

    /** True when an open step of the colony's plan needs Extreme Heat and nothing here stands in for it (extreme tectonic activity). */
    static boolean planNeedsHeat(MarketAPI m, CAData.Profile p) {
        if (m.hasCondition("extreme_tectonic_activity")) return false;
        try {
            for (CAPlan.Step s : CAPlan.build(m, p).steps) {
                if (s.kind != CAPlan.Kind.COND || s.done(m)) continue;
                if (s.id.equals("very_hot")) return true;
                CAWorldPlanner.Row r = CAWorldPlanner.rows().get(s.id);
                if (r != null && CAWorldPlanner.idsOf(r.liked).contains("very_hot")) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /**
     * Takes an Orbital Fusion Lamp back to Autopilot Storage from an Auto colony where it costs more than it gives,
     * unless the colony's plan needs its Extreme Heat. The game puts the colony's old heat back. One a day, like placements.
     */
    static boolean pullLamp(CAData d, List<MarketAPI> markets) {
        if (CADiagnostics.itemLevel(LAMP) == CADiagnostics.Level.QUARANTINED) return false;
        for (MarketAPI m : markets) {
            CAData.Colony c = d.colony(m.getId());
            for (Industry ind : m.getIndustries()) {
                SpecialItemData item = ind.getSpecialItem();
                if (item == null || !LAMP.equals(item.getId()) || c.locks.contains(ind.getId())) continue;
                if (planNeedsHeat(m, c.profile) || lampValue(m, c.profile, true) > 0f) continue;
                try {
                    ind.setSpecialItem(null);
                    CAStores.of(m).addSpecial(item, 1f);
                    m.reapplyConditions();
                    m.reapplyIndustries();
                    CAUndo.did(m, "item", false, target(ind.getId(), LAMP));   // 0.3.22.0
                    CALog.did(m.getName() + ": Orbital Fusion Lamp moved from " + ind.getCurrentName() + " to Autopilot Storage.");   // 0.3.1.0: the reason is gone
                    return true;
                } catch (Throwable t) {
                    CADiagnostics.quarantine(LAMP, "taking out the Orbital Fusion Lamp at " + m.getName(), t);
                    return false;
                }
            }
        }
        return false;
    }

    // ---------------- Antimatter Stabilizer (Emergent Threats) ----------------

    /**
     * Replaces Fuel Production with Advanced Fuel Production using a stabilizer from Autopilot Storage, the same way
     * Emergent Threats' portmaster does it: the AI core, colony item and improvement carry over.
     */
    /** 0.3.34.0: the colonies whose Take down buildings allows removals (CAConquered). */
    static List<MarketAPI> removable(CASettings s, List<MarketAPI> markets) {
        List<MarketAPI> out = new ArrayList<MarketAPI>();
        for (MarketAPI m : markets) if (CAConquered.allowRemovals(s, m)) out.add(m);
        return out;
    }

    static boolean convertFuel(CAData d, CASettings s, List<MarketAPI> markets) {
        if (CAStores.count("ix_antimatter_stabilizer") < 1f) return false;
        if (CACompat.industry("ix_fuel_production") == null) return false;
        MarketAPI best = null; int bestSize = -1;
        for (MarketAPI m : markets) {
            Industry fuel = m.getIndustry("fuelprod");
            if (fuel == null || !fuel.isFunctional() || fuel.isBuilding() || fuel.isUpgrading() || m.hasIndustry("ix_fuel_production")) continue;
            if (d.colony(m.getId()).locks.contains("fuelprod") || CASequence.keeps(m, d.colony(m.getId()), fuel)) continue;   // 0.3.80.0: one of your steps
            if (CARogue.keepReason(m, fuel, true) != null) continue;   // 0.3.2.1: replacing a running reactor's Fuel Production melts it down
            if (CAPlan.build(m, d.colony(m.getId()).profile).exact.contains("fuelprod")) continue;   // the Unification Center needs vanilla Fuel Production
            int score = m.getSize() * 10 + (fuel.getSpecialItem() != null ? 5 : 0) + (fuel.getAICoreId() != null ? 3 : 0);
            if (score > bestSize) { bestSize = score; best = m; }
        }
        if (best == null) return false;
        CargoAPI st = CAStores.of(best);
        if (st.getCommodityQuantity("ix_antimatter_stabilizer") < 1f) {   // stored at another colony: shipped here first
            if (CAStores.inTransit("ix_antimatter_stabilizer", best.getId()) > 0) return false;
            MarketAPI holder = CAStores.nearestHolding("ix_antimatter_stabilizer", best);
            return holder != null && CAStores.ship(holder, best, "ix_antimatter_stabilizer", null, 1, "to upgrade Fuel Production");
        }
        float fee = CABudget.fee(s, STANDARD_MOVE_FEE);
        if (!canMove(s, fee)) return false;
        Industry fuel = best.getIndustry("fuelprod");
        boolean improved = fuel.isImproved();
        String core = fuel.getAICoreId();
        SpecialItemData had = fuel.getSpecialItem();
        String item = had == null ? null : had.getId();
        try {
            if (item == null) best.addIndustry("ix_fuel_production");
            else best.addIndustry("ix_fuel_production", new ArrayList<String>(Arrays.asList(item)));
            Industry adv = best.getIndustry("ix_fuel_production");
            if (core != null) adv.setAICoreId(core);
            adv.setImproved(improved);
            // 0.3.6.2: an item that only fits vanilla Fuel Production (Shrouded or Pristine Synchrotron, Servosync Pump) isn't
            // taken by Advanced Fuel Production; it goes back to this colony's Autopilot Storage, never deleted
            boolean back = item != null && (adv.getSpecialItem() == null || !item.equals(adv.getSpecialItem().getId()));
            fuel.setAICoreId(null);
            fuel.setSpecialItem(null);
            best.removeIndustry("fuelprod", null, false);
            if (back) {   // 0.3.82.0: once the old building is gone
                st.addSpecial(new SpecialItemData(item, null), 1f);
                had = null;   // stored: an error after this doesn't store it again
                CALog.did(best.getName() + ": " + name(item) + " moved to Autopilot Storage.");
            }
            CAManual.started(best, "ix_fuel_production");   // 0.3.19.0: Autopilot's replacement, not yours
            CAManual.removed(best, "fuelprod");
            st.removeCommodity("ix_antimatter_stabilizer", 1f);
            CABudget.charge(s, 0f, fee, 0f);
            CALog.did(best.getName() + ": Fuel Production upgraded to Advanced Fuel Production. 1 Antimatter Stabilizer used"
                    + CAStores.from(best, "ix_antimatter_stabilizer") + ".");
            return true;
        } catch (Throwable t) {
            undoFuel(best, core, had);
            CADiagnostics.quarantine("ix_fuel_production", "Antimatter Stabilizer conversion at " + best.getName(), t);
            return false;
        }
    }

    /** 0.3.82.0: a conversion that failed with both buildings up: the new one comes off, and Fuel Production has its core and item again. */
    static void undoFuel(MarketAPI m, String core, SpecialItemData item) {
        try {
            Industry old = m.getIndustry("fuelprod"), adv = m.getIndustry("ix_fuel_production");
            if (old == null) {   // it went before the error: an item the new building doesn't have goes to storage
                SpecialItemData in = adv == null ? null : adv.getSpecialItem();
                if (item != null && (in == null || !item.getId().equals(in.getId()))) CAStores.of(m).addSpecial(item, 1f);
                return;
            }
            if (adv != null) {
                adv.setAICoreId(null);
                adv.setSpecialItem(null);
                m.removeIndustry("ix_fuel_production", null, false);
            }
            if (core != null && old.getAICoreId() == null) old.setAICoreId(core);
            if (item != null && old.getSpecialItem() == null) old.setSpecialItem(item);
        } catch (Throwable t) { CAStep.warn("item, core or administrator placement", "fuel conversion not undone at " + m.getName(), t); }
    }

    // ---------------- AI cores ----------------
    // A core is worth what it does in that building, valued with the colony's goal weights the way buildings are
    // (CAEngine.WEIGHTS): vanilla's BaseIndustry gives every core -1 demand, Alpha and Beta -25% upkeep, and an Alpha +1 to
    // each output, or in a structure its own bonus instead (fleet size, station strength, ground defense, accessibility,
    // income, growth), less the colony crisis progress it adds (CACrisis): the Hegemony counts every core at a colony
    // above size 3, and a colony of size 4 or more with 7 Pather interest gets a Pather cell, whose interest then counts
    // too. A core that pays less than that stays in storage. The Hegemony only inspects a colony holding more than an
    // Alpha, a Beta and a Gamma's points (HegemonyHostileActivityFactor.pickTargetMarket), so that's every colony's limit
    // unless the risk setting allows more; Small colonies only keeps cores out of colonies above size 3 altogether.

    static final String[] CORES = {"alpha_core", "beta_core", "gamma_core"};
    static final String[] POINT_KEYS = {"hegemonyPointsAlpha", "hegemonyPointsBeta", "hegemonyPointsGamma"};
    static final int[] DEFAULT_POINTS = {4, 2, 1};
    /** A core moves to another building only for this much more a month, so cores don't shuffle. */
    static final float CORE_MOVE_MARGIN = 3000f;
    /** How much stronger than the next inspection a colony's defenses must be to hold more; the second while its threat is high. */
    static final float DEFENSE_MARGIN = 1.5f, DEFENSE_MARGIN_THREAT = 2f;

    static int points(int k) {
        try { return Math.round(Global.getSettings().getFloat(POINT_KEYS[k])); } catch (Throwable t) { return DEFAULT_POINTS[k]; }
    }

    /**
     * 0.3.30.0 (plan 2026-11-25, batch 7): what an Alpha Core would add a month at the best colony with room for one while
     * none is in Autopilot Storage, and where (placeCore). CAItemOrders orders one from AotD production when it pays back.
     */
    static float alphaWant = 0f;
    static String alphaWantAt = null;

    static int tier(String coreId) {
        for (int k = 0; k < CORES.length; k++) if (CORES[k].equals(coreId)) return k;
        return -1;
    }

    /** Inspection points the Hegemony counts at m: 10 for an AI core administrator, then 4, 2 and 1 for each core. */
    public static int aiPoints(MarketAPI m) {
        try { return Math.round(HegemonyAICoresActivityCause.getAICorePoints(m)); } catch (Throwable ignored) { }
        int total = m.getAdmin() != null && m.getAdmin().isAICore() ? 10 : 0;
        for (Industry ind : m.getIndustries()) { int k = tier(ind.getAICoreId()); if (k >= 0) total += points(k); }
        return total;
    }

    /** The most points a colony can hold and never be picked for an inspection. */
    public static int safePoints() { return points(0) + points(1) + points(2); }

    public static float nextInspectionFP() {
        int defeated = 0;
        try { defeated = HegemonyHostileActivityFactor.getInspectionsDefeated(); } catch (Throwable ignored) { }
        return defeated <= 0 ? 150f : defeated == 1 ? 600f : 1400f;
    }

    public static boolean hegemonyDone() {
        try { return HegemonyHostileActivityFactor.isPlayerDefeatedHegemony(); } catch (Throwable t) { return false; }
    }

    /** Why no inspection can come now, or null when one can. Persean League members get none: the Hegemony's progress is negated, and an event is only picked from progress. */
    public static String noInspections() {
        if (hegemonyDone()) return "Hegemony inspections defeated";
        try { if (PerseanLeagueMembership.isLeagueMember()) return "Persean League member"; } catch (Throwable ignored) { }
        for (MarketAPI o : Global.getSector().getEconomy().getMarketsCopy()) if (Factions.HEGEMONY.equals(o.getFactionId())) return null;
        return "Hegemony holds no colonies";
    }

    /**
     * Colonies an inspection is planned against or on its way to. Their cores stay as they are: the inspectors expect what
     * they saw, and finding less disrupts every building there (HIActionStage), while adding more only adds to what's taken.
     */
    public static Set<MarketAPI> inspected() {
        Set<MarketAPI> out = new HashSet<MarketAPI>();
        try {
            HostileActivityEventIntel ha = HostileActivityEventIntel.get();
            HostileActivityEventIntel.HAERandomEventData r = ha == null ? null : ha.getRollDataForEvent();
            if (r != null && r.factor instanceof HegemonyHostileActivityFactor && r.custom instanceof MarketAPI) out.add((MarketAPI) r.custom);
        } catch (Throwable ignored) { }
        try {
            for (IntelInfoPlugin i : Global.getSector().getIntelManager().getIntel(HegemonyInspectionIntel.class)) {
                if (i.isEnded() || i.isEnding()) continue;
                MarketAPI target = ((HegemonyInspectionIntel) i).getTarget();
                if (target != null) out.add(target);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** Station fleet points by CAPlan.stationTier: orbital station, battlestation, star fortress, Stella Castellum or Star Citadel. */
    static final float[] STATION_FP = {0f, 120f, 300f, 600f, 900f};

    /** Rough defense estimate in fleet points: station plus patrol fleets, scaled by fleet size. Disrupted ones don't count. */
    public static float defenseFP(MarketAPI m) {
        float station = 0f, patrol = 0f;
        for (Industry ind : m.getIndustries()) {
            if (!ind.isFunctional()) continue;
            String id = ind.getId();
            int tier = CAPlan.stationTier(ind.getSpec());   // any mod's station by its tags (Imperium's, Knights of Ludd's, AotD's citadels)
            if (tier > 0) station = Math.max(station, STATION_FP[tier]);
            else if (id.equals("highcommand")) patrol = Math.max(patrol, 300f);
            else if (id.equals("militarybase")) patrol = Math.max(patrol, 180f);
            else if (id.equals("patrolhq")) patrol = Math.max(patrol, 80f);
        }
        float fleetMult = 1f;
        try { fleetMult = Math.max(1f, m.getStats().getDynamic().getMod(Stats.COMBAT_FLEET_SIZE_MULT).computeEffective(0f)); }
        catch (Throwable ignored) { }
        return station + patrol * fleetMult;
    }

    /** Whether m's defenses beat the next inspection by DEFENSE_MARGIN, or DEFENSE_MARGIN_THREAT while its threat is high. */
    public static boolean defended(MarketAPI m) {
        float margin = CAData.get().colony(m.getId()).threatHigh ? DEFENSE_MARGIN_THREAT : DEFENSE_MARGIN;
        return defenseFP(m) >= margin * nextInspectionFP();
    }

    /**
     * The most inspection points Autopilot fills m to: no limit when no inspection can come, with No limit, or with More
     * where defended at a defended colony; none above size 3 with Small colonies only; and while a Pather attack is coming
     * for m, few enough that its Pather interest falls under 7.
     */
    public static int coreLimit(CASettings s, MarketAPI m, String noInspections) {
        int lim = hegemonyLimit(s, m, noInspections), relief = pathRelief(m), low = CALowProfile.coreLimit(m);
        if (low >= 0) lim = Math.min(lim, low);   // Low profile: none above size 3, and under the Pather line (0.2.43.0)
        return relief >= 0 ? Math.min(lim, relief) : lim;
    }

    static int hegemonyLimit(CASettings s, MarketAPI m, String noInspections) {
        if (noInspections != null || s.coreRisk == 2) return Integer.MAX_VALUE;
        if (s.coreRisk == 0 && defended(m)) return Integer.MAX_VALUE;
        if (s.coreRisk == 3 && m.getSize() > HegemonyAICoresActivityCause.IGNORE_COLONY_THRESHOLD && CACrisis.hegemonyCounts()) return 0;
        return safePoints();
    }

    static int pathRelief(MarketAPI m) {
        try { return CACrisis.pathReliefLimit(m); } catch (Throwable t) { return -1; }
    }

    /** Why m's core limit is what it is, for the panels and the log. */
    public static String limitWhy(CASettings s, MarketAPI m, String none, int lim) {
        // 0.3.1.0: facts only (THE FORMAT), for "N inspection points, <this>" in log lines and both panels
        if (lim == pathRelief(m)) return "limit " + lim + " during the Pather attack (Pather interest under 7)";
        String low = CALowProfile.limitWhy(m, lim);
        if (low != null) return low;
        if (lim == 0) return "limit 0 above size " + HegemonyAICoresActivityCause.IGNORE_COLONY_THRESHOLD + " (AI cores: Small colonies only)";
        if (lim != Integer.MAX_VALUE) return "limit " + lim + ", safe from Hegemony inspections";
        if (none != null) return "no limit: " + none;
        if (s.coreRisk == 2) return "no limit (Inspection risk: No limit)";
        return "no limit, defenses about " + (int) defenseFP(m) + " fleet points, next inspection " + (int) nextInspectionFP();
    }

    /** An Alpha core only goes where it can be taken out cleanly: vanilla buildings, never Population & Infrastructure or mod code. */
    /**
     * 0.3.9.7 (C5): takes the AI core out of ind unless that leaves m under the stability floor. A core lowers its building's
     * demand by 1, so Population and Infrastructure can lose its goods-met bonuses: the change is measured and put back.
     */
    static boolean pullCore(MarketAPI m, Industry ind) {
        String was = ind.getAICoreId();
        float before = CAStability.now(m);
        ind.setAICoreId(null);
        try { m.reapplyIndustries(); } catch (Throwable ignored) { }
        float after = CAStability.now(m);
        if (after < before && after < CAStability.floor(m)) {
            ind.setAICoreId(was);
            try { m.reapplyIndustries(); } catch (Throwable ignored) { }
            if (CALog.once("cores:keep:" + m.getId() + ":" + ind.getId()))
                CALog.quiet(m.getName() + ": the AI core stays in " + ind.getCurrentName() + "; without it stability would be " + Math.round(after));
            return false;
        }
        return true;
    }

    static boolean alphaRemovable(Industry ind) {
        if (research(ind)) return true;   // VoK recomputes its research costs from whatever core is in
        if (CARatHub.is(ind)) return true;   // 0.3.10.0: the Expedition Hub reads its core only when a fleet leaves
        return ind.getSpec().getSourceMod() == null && CAEngine.isSupportedVanilla(ind.getId()) && !ind.getSpec().hasTag("population");
    }

    // ---------------- research buildings ----------------
    // Vaults of Knowledge's Research Facility and Black Site (ResearchFacility/BlackSite.apply): a core doesn't speed research.
    // It cuts the building's own costs, the research cost (10,000 x the running tech's tier), the 10,000 maintenance and a
    // Black Site's cover-up (20,000 per point of stability under 10), by half for an Alpha, a quarter for a Beta and a tenth
    // for a Gamma. An Alpha also adds a research databank a month on a world with a pre-collapse facility.

    static final float[] RESEARCH_CUT = {0.5f, 0.25f, 0.1f};
    /** Alpha cores: research buildings first. An Alpha there counts this much more, so it beats any other placement. */
    static final float RESEARCH_FIRST = 1e7f;

    static boolean research(Industry ind) { return ind.getId().equals("aotd_research_facility") || ind.getId().equals("aotd_blacksite"); }

    /** Credits a month core k saves in a research building whose research costs are `costs` now, with core `cur` in it (-1: none). */
    static float researchSaving(float costs, int cur, int k) {
        float now = cur >= 0 ? 1f - RESEARCH_CUT[cur] : 1f;
        return costs / now * RESEARCH_CUT[k];
    }

    /** The part of a research building's upkeep that its core cuts (VoK's aotd_research flat mods), at the colony's upkeep modifiers. */
    static float researchUpkeep(Industry ind) {
        com.fs.starfarer.api.combat.MutableStat up = ind.getUpkeep();
        float flats = 0f, costs = 0f;
        for (Map.Entry<String, com.fs.starfarer.api.combat.MutableStat.StatMod> e : up.getFlatMods().entrySet()) {
            flats += e.getValue().getValue();
            if (e.getKey().startsWith("aotd_research")) costs += e.getValue().getValue();
        }
        float raw = up.getBaseValue() + flats;
        return raw <= 0f || costs <= 0f ? 0f : up.getModifiedValue() * costs / raw;
    }

    /** Core priority by building type; matches the vanilla id, or the type tag Ashes of the Domain puts on its own versions. */
    static int industryPriority(Industry ind) {
        String id = ind.getId();
        if (id.equals("orbitalworks") || is(ind, "heavyindustry")) return 0;
        if (is(ind, "refining") || is(ind, "fuelprod") || is(ind, "mining")) return 1;
        if (is(ind, "lightindustry") || is(ind, "farming") || is(ind, "aquaculture") || is(ind, "commerce")) return 2;
        if (id.equals("highcommand") || id.equals("militarybase") || CAPlan.stationTier(ind.getSpec()) >= 2) return 3;
        return 4;
    }

    static boolean is(Industry ind, String type) {
        return ind.getId().equals(type) || ind.getSpec().hasTag(type) || ind.getSpec().hasTag("aotd_" + type);
    }

    /** What an Alpha does in vanilla's structures instead of +1 output, or null for a building that makes things. */
    static String structure(Industry ind) {
        String id = ind.getId();
        if (id.equals("patrolhq") || id.equals("militarybase") || id.equals("highcommand")) return "fleet";
        if (CAPlan.stationTier(ind.getSpec()) > 0) return "station";
        if (id.equals("grounddefenses") || id.equals("heavybatteries") || id.equals("planetaryshield")) return "ground";
        if (id.equals("spaceport") || id.equals("megaport")) return "port";
        if (is(ind, "commerce")) return "commerce";
        if (id.equals("cryorevival")) return "growth";
        if (id.equals("waystation") || id.equals("techmining")) return "other";
        return null;
    }

    /** Defensive structures: the only buildings a colony under a high threat gets new cores in. */
    static boolean defensive(Industry ind) {
        String st = structure(ind);
        return "fleet".equals(st) || "station".equals(st) || "ground".equals(st);
    }

    /** A building Autopilot may put a core in or take one out of: working, unlocked, supported and taking cores, with no core or a vanilla one. */
    static boolean coreSlot(CAData.Colony c, Industry ind) {
        if (!ind.isFunctional() || ind.isHidden() || c.locks.contains(ind.getId())) return false;
        if ("IndEvo_embassy".equals(ind.getId())) return false;   // 0.3.85.0 (H023): Industrial Evolution takes 20 relations for a core pulled from it
        if (CAGarden.leaving(ind.getMarket(), ind)) return false;   // 0.3.32.0: the Garden of Elysium replaces it in days (Omega cores use this too)
        if (CAMods.leftToYou(ind.getId()) != null) return false;   // 0.3.10.8: left to you (the capital's Bazaar and Reverse Engineering Hub): its core stays as you set it
        if (CADiagnostics.industryLevel(ind.getId()) != CADiagnostics.Level.SUPPORTED && !ind.getSpec().hasTag("population") && !research(ind)) return false;
        if (ind.getAICoreId() != null && tier(ind.getAICoreId()) < 0) return false;
        try { return ind.canInstallAICores(); } catch (Throwable t) { return false; }
    }

    /** The colony's goal weights: fast buildout's money-only ones, else its goal's, or Security while its threat is high. */
    static float[] coreWeights(MarketAPI m, CAData.Colony c) {
        if (c.buildout) return CAValue.atStability(CAEngine.PROFIT, m);   // 0.3.0.9: stability counts more below 3 (CAValue.stabilityScale)
        float[] w = CAEngine.goalWeights(CAThreat.effective(m, c.profile));
        return CAValue.atStability(CAEndgame.at(m) ? CAEndgame.weights(w) : w, m);   // the endgame economy: money counts 5%, fleets and defense more
    }

    /** Credits a month core k adds in ind with goal weights w, less the Hegemony and Pather crisis progress it adds (crisis null: none counted). */
    public static float coreValue(MarketAPI m, Industry ind, int k, float[] w, Map<String, Integer> deficit, CACrisis.Base crisis) {
        float[] fx = new float[7];
        boolean rs = research(ind);
        if (rs) {   // VoK's own cut instead of vanilla's x0.75, for all three cores; an Alpha also adds a databank on a pre-collapse facility world
            fx[0] += researchSaving(researchUpkeep(ind), tier(ind.getAICoreId()), k);
            if (k == 0 && m.hasCondition("pre_collapse_facility")) fx[0] += CAResearch.DATABANK_VALUE;
        }
        if (CAExomatter.is(ind)) fx[0] += CAExomatter.coreGain(ind, k);   // 0.3.18.5: Exomatter Processing: Beta or Alpha batches in 15 days, an Alpha makes 2 cells
        if (k <= 1 && !rs) {   // Alpha and Beta: upkeep x0.75
            float up = ind.getUpkeep().getModifiedValue();
            if (tier(ind.getAICoreId()) == 0 || tier(ind.getAICoreId()) == 1) up /= BaseIndustry.UPKEEP_MULT;
            fx[0] += up * (1f - BaseIndustry.UPKEEP_MULT);
        }
        // 0.3.10.0: Random Assortment's Expedition Hub never runs the game's supply and demand modifiers, so a core changes
        // neither; it adds reach (any core) and burn (Alpha, Beta) to its expeditions (CARatHub.coreGain, can be below 0)
        boolean hub = CARatHub.is(ind);
        if (hub) fx[0] += CARatHub.coreGain(m, ind, k, deficit);
        // -1 demand matters where an input is short; a core already in there has taken its unit off.
        // 0.3.0.4: on 0.98.5a a Waystation's cores raise stockpiles and cut no demand (CASurvival).
        boolean cutsDemand = !hub && !(ind.getId().equals("waystation") && CASurvival.waystationStockpileCores());
        int back = ind.getAICoreId() != null && cutsDemand ? BaseIndustry.DEMAND_REDUCTION : 0;
        boolean shortInput = false;
        if (cutsDemand) for (MutableCommodityQuantity q : ind.getAllDemand()) {
            int dem = q.getQuantity().getModifiedInt() + back;
            CommodityOnMarketAPI com = m.getCommodityData(q.getCommodityId());
            if (dem <= 0 || com == null || com.getCommodity() == null || dem <= com.getAvailable()) continue;
            shortInput = true;
            fx[0] += com.getCommodity().getBasePrice() * CATuning.SHORT_INPUT_PRICE;   // as CAEngine.demand counts an input your colonies lack
        }
        // output: a short input cuts it unit for unit, and an Alpha adds +1 outside structures
        String st = structure(ind);
        int more = hub ? 0 : (shortInput ? 1 : 0) + (k == 0 && st == null ? BaseIndustry.SUPPLY_BONUS : 0);
        if (more > 0) {
            for (MutableCommodityQuantity q : ind.getAllSupply()) {
                CommoditySpecAPI spec = Global.getSettings().getCommoditySpec(q.getCommodityId());
                if (spec == null || q.getQuantity().getModifiedInt() <= 0) continue;
                fx[0] += CAValue.boost(m, ind, q.getCommodityId(), more, deficit);   // 0.3.0.0 (B1, 02 section 9): only what it adds above the colony's other sources, by market share
            }
        }
        if (k == 0 && st != null) {
            if (st.equals("fleet")) fx[4] += 0.15f;           // fleet size x1.25 (MilitaryBase)
            else if (st.equals("station")) fx[4] += 0.15f;    // station combat effectiveness
            else if (st.equals("ground")) fx[3] += 0.5f;      // ground defense x1.5
            else if (st.equals("port")) fx[2] += 0.2f;        // +20% accessibility (Spaceport)
            else if (st.equals("growth")) fx[6] += CAEngine.full(m) ? 0f : 1f;        // more immigration (Cryorevival). 0.3.84.0: none at the size limit
            // 0.3.84.0: with Industrial Evolution's Commerce Adjustments it takes 25% off the colony's tariff and adds no income
            else if (st.equals("commerce") && !CAEstimates.commerceTariff()) {                 // +25% to the colony's income multiplier (TradeCenter)
                float income = 0f;
                for (Industry o : m.getIndustries()) income += Math.max(0f, o.getIncome().getModifiedValue());
                fx[0] += 0.25f * income;
            }
        }
        // Station Augments' AI Fighter Uplink makes this core the captain of every fighter a carrier station launches
        if ("station".equals(st) && Global.getSettings().getModManager().isModEnabled(CAAugments.MOD) && CAAugments.has(m, "SA_aiFighterUplink")) {
            try { fx[4] += CAAugmentModel.uplinkCoreFx(CAStationKit.of(m), k); } catch (Throwable ignored) { }
        }
        float v = 0f;
        for (int i = 0; i < 7; i++) v += w[i] * fx[i];
        if (crisis == null) return v;
        int without = tier(ind.getAICoreId()) >= 0 ? points(tier(ind.getAICoreId())) : 0;   // priced from the colony without this building's core
        return v - CACrisis.hegemonyCost(crisis, m, points(k), without) - CACrisis.pathCost(crisis, m, points(k), without);
    }

    /** A building that can take a core, with what each core is worth there. */
    static class CoreSlot {
        MarketAPI m; Industry ind; int cur; boolean threat;
        boolean first;   // a research building that gets Alpha cores before anything else
        float[] net = new float[3];
        /** What core k counts for when ranking placements: what it adds, plus RESEARCH_FIRST for an Alpha in a research building first in line. */
        float rank(int k) { return net[k] + (k == 0 && first ? RESEARCH_FIRST : 0f); }
    }

    /** Pure (0.3.73.0): a building that would take core k: it pays there, into an empty building or over a lesser core. */
    static boolean wantsCore(int cur, float net, int k) { return net > 0f && (cur < 0 || k < cur); }

    static String coreName(int k) {
        try { return Global.getSettings().getCommoditySpec(CORES[k]).getName(); } catch (Throwable t) { return CORES[k]; }
    }

    /**
     * One change a day. A colony over its limit sends its least useful core back to storage first. Otherwise the best of:
     * a core from storage into a building where it adds more than it costs, a better core replacing a lesser one (which
     * goes back to storage), or a core moved to a building where it adds at least CORE_MOVE_MARGIN more. Colonies an
     * inspection is coming for are left as they are.
     */
    static boolean placeCore(CAData d, CASettings s, List<MarketAPI> markets) {
        String none = noInspections();
        Set<MarketAPI> frozen = inspected();
        Map<String, Integer> deficit = CANeeds.withGaps(CAEngine.empireDeficits());   // 0.3.30.0: goods the ledger has short count as relief
        CACrisis.Base crisis = CACrisis.base();
        List<CoreSlot> slots = new ArrayList<CoreSlot>(), asked = new ArrayList<CoreSlot>();   // asked: a step of your sequence decides their core (0.3.80.0)
        Map<MarketAPI, Integer> points = new HashMap<MarketAPI, Integer>(), limit = new HashMap<MarketAPI, Integer>();
        for (MarketAPI m : markets) {
            if (frozen.contains(m)) continue;
            if (CARogue.noCores(m)) continue;   // 0.3.2.1: Pilgrim World: one AI core turns its bonus into a penalty; cores you put there stay
            CAData.Colony c = d.colony(m.getId());
            float[] w = coreWeights(m, c);   // first: it updates the threat state the limit reads
            points.put(m, aiPoints(m));
            limit.put(m, coreLimit(s, m, none));
            for (Industry ind : m.getIndustries()) {
                if (!coreSlot(c, ind)) continue;
                CoreSlot x = new CoreSlot();
                x.m = m; x.ind = ind; x.cur = tier(ind.getAICoreId()); x.threat = c.threatHigh;
                x.first = !s.researchCoresByValue && research(ind);
                for (int k = 0; k < CORES.length; k++) x.net[k] = coreValue(m, ind, k, w, deficit, crisis);
                (CASequence.core(m, c, ind) != CASequence.NO_CORE ? asked : slots).add(x);
            }
        }

        // over the limit: the core that adds least per point goes back to storage
        for (MarketAPI m : points.keySet()) {
            int pts = points.get(m), lim = limit.get(m);
            if (pts <= lim) continue;
            CoreSlot worst = null;
            int movable = 0;
            for (CoreSlot x : slots) {
                if (x.m != m || x.cur < 0 || (x.cur == 0 && s.alphaMode == 0 && !alphaRemovable(x.ind))) continue;
                movable += points(x.cur);
                if (worst == null || x.rank(x.cur) / points(x.cur) < worst.rank(worst.cur) / points(worst.cur)) worst = x;
            }
            CoreSlot own = null;
            for (CoreSlot x : asked) {   // 0.3.80.0: a step's core goes back only when no other one can
                if (x.m != m || x.cur < 0 || (x.cur == 0 && s.alphaMode == 0 && !alphaRemovable(x.ind))) continue;
                movable += points(x.cur);
                if (own == null || x.rank(x.cur) / points(x.cur) < own.rank(own.cur) / points(own.cur)) own = x;
            }
            if (worst == null) worst = own;
            if (worst == null || pts - movable > lim) {   // an AI core administrator or locked buildings keep it over anyway
                // 0.3.0.9: kept, starsector.log only; once per colony (the points and limit were in the key)
                if (CALog.once("cores:fixed:" + m.getId()))
                    CALog.quiet(m.getName() + ": " + pts + " inspection points (" + limitWhy(s, m, none, lim) + ") from cores Autopilot doesn't move "
                            + "(an AI core administrator, or locked buildings), so no more cores go there");
                continue;
            }
            if (!pullCore(m, worst.ind)) continue;   // 0.3.9.7 (C5)
            CAStores.of(m).addCommodity(CORES[worst.cur], 1f);
            CALog.did(m.getName() + ": " + coreName(worst.cur) + " moved from " + worst.ind.getCurrentName() + " to Autopilot Storage. "
                    + pts + " inspection points, " + limitWhy(s, m, none, lim) + "."
                    + (s.coreRisk == 0 && lim == safePoints() ? " Defenses do not beat the next inspection." : ""));
            return true;
        }

        // cores in any colony's Autopilot Storage: one at the colony goes straight in, one elsewhere is shipped there first (0.2.37.0)
        int[] have = new int[CORES.length];
        for (int k = 0; k < CORES.length; k++) have[k] = Math.max(0, (int) CAStores.count(CORES[k]) - CASequence.wanted(k) - CASpecialists.wanted(CORES[k], null));   // 0.3.80.0: less what your steps still wait for; 0.3.83.0: and a specialist's skill
        // 0.3.8.9: CASync.reserve is removed (it kept no cores since 0.3.7.5)
        if (s.alphaMode != 2 && makeRoom(slots, points, limit, have[0] > 0, s, none)) return true;
        CoreSlot bestTo = null, bestFrom = null;
        int bestK = -1;
        float bestGain = 0f;
        Set<String> incoming = new HashSet<String>();   // colonies a core is already on its way to: one at a time
        Set<String> comingTier = new HashSet<String>();   // 0.3.17.7: "marketId|tier" of each core on its way
        for (CAStores.Shipment sh : d.shipments()) if (sh.commodity != null && tier(sh.commodity) >= 0) { incoming.add(sh.to); comingTier.add(sh.to + "|" + tier(sh.commodity)); }
        float want = 0f;   // 0.3.30.0: the best room for an Alpha while none is stored (CAItemOrders' core orders)
        String wantAt = null;
        for (CoreSlot to : slots) {
            if (to.threat && !defensive(to.ind)) continue;   // a threatened colony only gets cores in its defenses
            // 0.3.46.0: a core in one more building costs 1 stability under Rural Polity. 0.3.49.0: a move between two buildings
            // of the same colony adds none there and is allowed
            boolean ruralEmpty = to.cur < 0 && CAModContent.ruralPolity(to.m);
            if (incoming.contains(to.m.getId()) && CAStores.of(to.m).getCommodityQuantity(CORES[0]) + CAStores.of(to.m).getCommodityQuantity(CORES[1])
                    + CAStores.of(to.m).getCommodityQuantity(CORES[2]) < 1f) continue;
            int room = limit.get(to.m) - points.get(to.m);
            for (int k = 0; k < CORES.length; k++) {
                if (k == 0 && (s.alphaMode == 2 || (s.alphaMode == 0 && !alphaRemovable(to.ind)))) continue;
                if (to.cur >= 0 && k >= to.cur) continue;   // into an empty building, or replacing a lesser core
                if (to.net[k] <= 0f) continue;
                // 0.3.17.7: a core of this tier on its way and none here yet: it goes in when it arrives. Holding another tier
                // let one more be shipped every day: 8 Alpha Cores went to Bristol for one Refining
                if (comingSkip(comingTier.contains(to.m.getId() + "|" + k), CAStores.of(to.m).getCommodityQuantity(CORES[k]))) continue;
                int extra = points(k) - (to.cur >= 0 ? points(to.cur) : 0);
                float gain = to.rank(k) - (to.cur >= 0 ? to.rank(to.cur) : 0f);
                float worth = to.net[k] - (to.cur >= 0 ? to.net[to.cur] : 0f);   // 0.3.30.1: credits a month, without rank's research-first bonus
                if (!ruralEmpty && k == 0 && have[0] == 0 && extra <= room && worth > want) { want = worth; wantAt = to.m.getName() + "'s " + to.ind.getCurrentName(); }
                if (have[k] > 0 && !ruralEmpty) {   // 0.3.52.0: under Rural Polity the stored core isn't used, and the move inside the colony below is still looked at
                    if (extra <= room && gain > bestGain) { bestGain = gain; bestTo = to; bestFrom = null; bestK = k; }
                    continue;
                }
                for (CoreSlot from : slots) {   // none in storage: the same kind from where it adds least
                    if (from.cur != k || from == to || (ruralEmpty && from.m != to.m) || (k == 0 && s.alphaMode == 0 && !alphaRemovable(from.ind))) continue;
                    if ((from.m == to.m ? extra - points(k) : extra) > room) continue;
                    float g = gain - from.rank(k);
                    if (g > CORE_MOVE_MARGIN && g > bestGain) { bestGain = g; bestTo = to; bestFrom = from; bestK = k; }
                }
            }
        }
        alphaWant = want; alphaWantAt = wantAt;
        if (bestTo == null) return false;
        String coreId = CORES[bestK];
        CargoAPI here = CAStores.of(bestTo.m);
        // not at that colony yet: ship it there (out of the other colony's building or Autopilot Storage); it goes in once it arrives
        if (bestFrom != null ? bestFrom.m != bestTo.m : here.getCommodityQuantity(coreId) < 1f) {
            String why = coreName(bestK) + " for " + bestTo.ind.getCurrentName();
            if (bestFrom != null) {
                CargoAPI there = CAStores.of(bestFrom.m);
                if (!pullCore(bestFrom.m, bestFrom.ind)) return false;   // 0.3.9.7 (C5)
                there.addCommodity(coreId, 1f);
                if (CAStores.ship(bestFrom.m, bestTo.m, coreId, null, 1, why)) return true;
                there.removeCommodity(coreId, 1f);   // couldn't pay for the shipping: it stays where it was
                bestFrom.ind.setAICoreId(coreId);
                return false;
            }
            // 0.3.73.0: a colony with a building of its own this core pays in keeps its stored one while another colony holds one
            Set<String> own = new HashSet<String>();
            for (CoreSlot x : slots) if (x.m != bestTo.m && wantsCore(x.cur, x.net[bestK], bestK)) own.add(x.m.getId());
            MarketAPI holder = CAStores.nearestHolding(coreId, bestTo.m, own);
            return holder != null && CAStores.ship(holder, bestTo.m, coreId, null, 1, why);
        }
        float fee = CABudget.fee(s, STANDARD_MOVE_FEE);
        if (!canMove(s, fee)) return false;
        int old = bestTo.cur;
        // what the change adds, without research buildings' place in line
        float real = bestTo.net[bestK] - (old >= 0 ? bestTo.net[old] : 0f) - (bestFrom != null ? bestFrom.net[bestK] : 0f);
        boolean first = bestK == 0 && bestTo.first && (bestFrom == null || !bestFrom.first);
        if (bestFrom != null) { if (!pullCore(bestFrom.m, bestFrom.ind)) return false; }   // 0.3.9.7 (C5)
        else here.removeCommodity(coreId, 1f);
        bestTo.ind.setAICoreId(coreId);
        if (old >= 0) here.addCommodity(CORES[old], 1f);
        CABudget.charge(s, 0f, fee, 0f);
        int lim = limit.get(bestTo.m);
        String where = bestTo.m.getName() + ": ";
        String what = bestFrom != null
                ? coreName(bestK) + " moved from " + (bestFrom.m == bestTo.m ? "" : bestFrom.m.getName() + "'s ") + bestFrom.ind.getCurrentName() + " to " + bestTo.ind.getCurrentName()
                : coreName(bestK) + " into " + bestTo.ind.getCurrentName();
        String gainText = first ? " (-" + Misc.getDGSCredits(bestTo.net[0]) + "/month, research buildings first)" : " (+" + Misc.getDGSCredits(real) + "/month)";
        // 0.3.1.0: one line for a core move: where it came from and the shipping are here, the shipping and arrival lines are thinking
        CALog.digest("AI cores", CANeeds.name(coreId) + " placed", where + what + gainText + (bestFrom == null ? CAStores.from(bestTo.m, coreId) : "") + "."
                + (bestFrom == null && old >= 0 ? " " + coreName(old) + " to Autopilot Storage." : ""));   // 0.3.27.0: a monthly summary unless Every move
        CALog.quiet(where + aiPoints(bestTo.m) + " inspection points" + (lim == Integer.MAX_VALUE ? "" : " of " + lim));   // 0.3.0.9: no ping, the move line is on screen
        return true;
    }

    /** Pure (0.3.17.7): a slot waits for the core of its tier on its way when none is at the colony yet. */
    static boolean comingSkip(boolean onItsWay, float atColony) { return onItsWay && atColony < 1f; }

    /**
     * Alpha cores: research buildings first. A research building waiting for an Alpha its colony has no inspection points
     * left for gets them: the colony's least useful other core goes back to storage, one a day, until the Alpha fits. Only
     * while an Alpha is to be had (in storage, or in another colony's ordinary building), only where that core's removal is
     * enough together with the others, and never under a high threat (research isn't a defense). Returns whether it acted.
     */
    static boolean makeRoom(List<CoreSlot> slots, Map<MarketAPI, Integer> points, Map<MarketAPI, Integer> limit, boolean alphaStored,
                            CASettings s, String none) {
        for (CoreSlot to : slots) {
            if (!to.first || to.cur == 0 || to.threat || to.net[0] <= 0f) continue;
            if (to.cur < 0 && CAModContent.ruralPolity(to.m)) continue;   // 0.3.49.0: no core goes into an empty building under Rural Polity, so no room is made for one
            int room = limit.get(to.m) - points.get(to.m);
            int extra = points(0) - (to.cur >= 0 ? points(to.cur) : 0);
            if (extra <= room) continue;   // it fits: the ordinary pass puts it in
            boolean alpha = alphaStored;
            for (CoreSlot x : slots) if (x.cur == 0 && !x.first && x.m != to.m && (s.alphaMode != 0 || alphaRemovable(x.ind))) alpha = true;
            if (!alpha) continue;
            CoreSlot worst = null;
            int freeable = 0;
            for (CoreSlot x : slots) {
                if (x.m != to.m || x == to || x.cur < 0 || (x.cur == 0 && x.first)) continue;
                if (x.cur == 0 && s.alphaMode == 0 && !alphaRemovable(x.ind)) continue;
                freeable += points(x.cur);
                if (worst == null || x.net[x.cur] / points(x.cur) < worst.net[worst.cur] / points(worst.cur)) worst = x;
            }
            if (worst == null || room + freeable < extra) {
                // 0.3.0.9: over a cap, starsector.log only; once per colony and building (the points were in the key)
                if (CALog.once("cores:room:" + to.m.getId() + ":" + to.ind.getId()))
                    CALog.quiet(to.m.getName() + ": " + to.ind.getCurrentName() + " should get an Alpha core first, but even without the colony's "
                            + "other movable cores it's over its inspection limit (" + limitWhy(s, to.m, none, limit.get(to.m)) + ")");
                continue;
            }
            if (!pullCore(worst.m, worst.ind)) continue;   // 0.3.9.7 (C5)
            CAStores.of(to.m).addCommodity(CORES[worst.cur], 1f);
            CALog.did(to.m.getName() + ": " + coreName(worst.cur) + " moved from " + worst.ind.getCurrentName() + " to Autopilot Storage. "
                    + "Inspection room for an Alpha core in " + to.ind.getCurrentName() + ".");
            return true;
        }
        return false;
    }

    // ---------------- administrators ----------------
    // An administrator is worth what a colony gains from them rather than from you governing it: their skills against yours,
    // and the colony limit (vanilla PopulationAndInfrastructure: each colony you govern past your limit costs every colony you
    // govern 2 stability, and each free place under it adds 2). Stability is only money below 5, where each point is 20% of
    // the colony's income (getIncomeStabilityMult); from 5 up it's counted at OTHER_STAB for fleets, ship quality and unrest.
    // That worth is set against vanilla's salaries (2,500 a month unskilled, 20,000 with a skill; 10% while unassigned).

    /** Credits a month for a point of stability at 5 or more, where it no longer changes income. */
    static final float OTHER_STAB = 1000f;
    /** A move must gain this much a month (or a quarter of the salary, if more), so administrators don't shuffle. */
    static final float MOVE_MARGIN = 5000f;

    static boolean governedByYou(MarketAPI m) {
        if (CARogue.adminLocked(m)) return false;   // 0.3.2.1: Rogue Planets' Trash King governs it; nobody is seated there
        return m.getAdmin() == null || m.getAdmin().isPlayer();
    }

    /** The hired administrator governing m, or null. */
    static AdminData adminAt(MarketAPI m) {
        for (AdminData a : Global.getSector().getCharacterData().getAdmins()) if (a.getMarket() == m) return a;
        return null;
    }

    static float idleSalaryMult() {
        try { return Global.getSettings().getFloat("idleAdminSalaryMult"); } catch (Throwable t) { return 0.1f; }
    }

    /** How many colonies you can govern yourself before the mismanagement penalty starts. */
    static int maxGoverned() { return Global.getSector().getPlayerStats().getOutpostNumber().getModifiedInt(); }

    /** How many more colonies you govern yourself than your limit, counted as vanilla does (PopulationAndInfrastructure.getMismanagementPenalty); 0 or less within it. */
    static int overLimit() {
        int n = 0;
        for (MarketAPI m : Global.getSector().getEconomy().getMarketsCopy()) if (m.isPlayerOwned() && governedByYou(m)) n++;
        return n - maxGoverned();
    }

    /**
     * Administrators the colony limit still needs: the colonies you govern past it, each costing every colony you govern 2
     * stability, plus colonies Autopilot made autonomous (Nexerelin), which come back once there's room for them. These
     * are placed or hired even when the money they add doesn't cover the salary: stability matters most in a new colony.
     */
    static int adminsNeeded(CAData d) {
        // 0.3.0.0 (WS-D): Auto-expansion's colonies under way count too: each lands governed by you, and the administrator for one
        // past the limit is hired when the expedition leaves, so it arrives with the colony (CAExpansion.launch)
        return Math.max(0, overLimit() + comingBack(d) + expansionsComing(d));
    }

    /** 0.3.0.0 (WS-D): adminsNeeded without Auto-expansion's colonies under way: what the colonies you have now need. */
    static int adminsNeededNow(CAData d) {
        return Math.max(0, overLimit() + comingBack(d));
    }

    /** 0.3.0.0 (WS-D): colonies Autopilot made autonomous (Nexerelin) that come back once there's room (split out of adminsNeeded). */
    static int comingBack(CAData d) {
        int back = 0;
        for (String id : d.autonomous().keySet()) {
            MarketAPI m = Global.getSector().getEconomy().getMarket(id);
            if (m != null && !m.isPlayerOwned()) back++;
        }
        return back;
    }

    /** 0.3.0.0 (WS-D): Auto-expansion's expeditions under way (Autopilot crews and Nexerelin colony fleets). */
    static int expansionsComing(CAData d) {
        try { return d.expandOrders().size(); } catch (Throwable t) { return 0; }
    }

    /**
     * 0.3.0.0 (WS-D): administrators the colony limit needs that aren't idle or on the way. An expedition hires its own when it
     * leaves, so with that one on the way this is 0 and the hiring and "needed" lines stay quiet.
     */
    static int adminsUncovered(CAData d) {
        int need = adminsNeeded(d);
        if (need <= 0) return 0;
        int idleOrComing = 0;
        try { for (AdminData a : Global.getSector().getCharacterData().getAdmins()) if (a.getMarket() == null) idleOrComing++; }
        catch (Throwable t) { return need; }
        return adminsNeededNow(d) > 0 ? need : Math.max(0, need - idleOrComing);
    }

    /** "1 more colony than your colony limit (...)" or, when it's colonies waiting to come back from autonomy, that. */
    static String limitText(int need) { return limitText(need, 0); }

    /**
     * As limitText(need), with `coming` Auto-expansion colonies under way (0.3.0.0, WS-D): the part of the need they make is
     * named as new colonies on the way. With none coming the text is the same as before.
     */
    static String limitText(int need, int coming) {
        int over = Math.max(0, Math.min(need, overLimit()));
        int rest = need - over;
        int fromExpansion = Math.max(0, Math.min(rest, coming));
        int back = rest - fromExpansion;
        // 0.3.1.0: facts only (THE FORMAT): "1 colony over the colony limit (-2 stability per colony you govern), 1 autonomous colony to take back"
        String s = over > 0 ? over + " " + (over == 1 ? "colony" : "colonies") + " over the colony limit (-"
                + Math.round(Misc.getOutpostPenalty()) + " stability per colony you govern)" : "";
        if (back > 0) s += (s.isEmpty() ? "" : ", ") + back + " autonomous " + (back == 1 ? "colony" : "colonies") + " to take back";
        if (fromExpansion > 0) s += (s.isEmpty() ? "" : ", ") + fromExpansion + " new " + (fromExpansion == 1 ? "colony" : "colonies")
                + " from Auto-expansion over the colony limit";
        return s;
    }

    /** Credits a month that changing m's stability by delta is worth, from raw (unclamped) stability. */
    static float stabilityWorth(MarketAPI m, float raw, float delta) {
        float cur = Math.max(0f, Math.min(10f, raw)), next = Math.max(0f, Math.min(10f, raw + delta));
        return fullIncome(m) * (Math.min(next, 5f) - Math.min(cur, 5f)) / 5f + OTHER_STAB * (next - cur);
    }

    /** m's gross income without the stability cut, which only applies below 5. */
    static float fullIncome(MarketAPI m) {
        float mult = PopulationAndInfrastructure.getIncomeStabilityMult(m.getPrevStability());
        return Math.max(0f, m.getGrossIncome()) / Math.max(0.2f, mult);
    }

    /** What p's skills add at m: Industrial Planning's +1 to every commodity the colony's industries make, and a specialist's skills (CASpecialists). Other mods' admin skills count as nothing. */
    static float skillWorth(MarketAPI m, PersonAPI p) {
        if (p == null || p.getStats() == null) return 0f;
        // Vulpoids' Profecto administrators: their own skill gives +1 stability and +20% accessibility (VulpoidBrain); they
        // learn Industrial Planning after a year, which the line below then counts
        float vulp = p.getStats().getSkillLevel("vulpoid_brain") > 0f ? stabilityWorth(m, m.getStability().getModifiedValue(), 1f) + 0.2f * ACCESS_WORTH : 0f;
        // 0.3.7.9: Hypercognition (AI administrators, the Autarch administrator): +1 stability and +10% accessibility
        if (p.getStats().getSkillLevel("hypercognition") > 0f) vulp += stabilityWorth(m, m.getStability().getModifiedValue(), 1f) + 0.1f * ACCESS_WORTH;
        if (p.getStats().getSkillLevel(CAAutarchSkill.ID) > 0f) vulp += autarchyWorth(m);   // 0.3.8.0
        vulp += CASpecialists.worth(m, p);   // 0.3.83.0: Specialist Proficiencies
        if (p.getStats().getSkillLevel("industrial_planning") <= 0f) return vulp;
        return vulp + planningWorth(m);
    }

    /**
     * 0.3.8.0: Autarchy at m: 20% of its upkeep, +1 stability, and its extra industry at half of what an industry there earns
     * on average (gross income over the industries).
     */
    static float autarchyWorth(MarketAPI m) {
        float upkeep = 0f;
        int n = 0;
        for (Industry ind : m.getIndustries()) {
            try { upkeep += ind.getUpkeep().getModifiedValue(); if (ind.isIndustry()) n++; } catch (Throwable ignored) { }
        }
        float slot = 0.5f * Math.max(0f, m.getGrossIncome()) / Math.max(1, n);
        return (1f - CAAutarchSkill.UPKEEP_MULT) * upkeep + stabilityWorth(m, m.getStability().getModifiedValue(), CAAutarchSkill.STABILITY) + slot;
    }

    /** Credits a month for +100% accessibility, at the Balanced goal's weight (CAEngine.WEIGHTS). */
    static final float ACCESS_WORTH = 20000f;

    static float planningWorth(MarketAPI m) {
        Set<String> made = new HashSet<String>();
        for (Industry ind : m.getIndustries()) {
            if (ind.isHidden() || !ind.isFunctional()) continue;
            for (MutableCommodityQuantity q : ind.getAllSupply()) if (q.getQuantity().getModifiedInt() > 0) made.add(q.getCommodityId());
        }
        float v = 0f;
        for (String c : made) {
            CommoditySpecAPI spec = Global.getSettings().getCommoditySpec(c);
            if (spec != null) v += spec.getBasePrice() * CAEngine.unitValue;
        }
        return v;
    }

    /**
     * Credits a month m gains from being governed by admin rather than by you: skills, and the colony limit's stability on m
     * and on every other colony you govern. A big, productive colony gains far more than a small one.
     */
    static float adminWorth(MarketAPI m, PersonAPI admin) {
        float v = skillWorth(m, admin) - skillWorth(m, Global.getSector().getPlayerPerson());
        boolean youNow = governedByYou(m);
        float per = Misc.getOutpostPenalty();
        List<MarketAPI> yours = new ArrayList<MarketAPI>();
        for (MarketAPI o : Misc.getPlayerMarkets(false)) if (o != m && governedByYou(o)) yours.add(o);
        int over = yours.size() + 1 - maxGoverned();   // with m governed by you
        // stabilities as they'd be with m governed by you, then the change an administrator makes
        v += stabilityWorth(m, m.getStability().getModifiedValue() - (youNow ? 0f : per * over), per * over);
        for (MarketAPI o : yours) v += stabilityWorth(o, o.getStability().getModifiedValue() - (youNow ? 0f : per), per);
        v += CARuins.historianWorth(m, admin);   // 0.3.10.7: a Galactic Historian where ruins can be restored, or a restoration runs
        return v;
    }

    /** An administrator who has arrived (past the hiring delay) and governs nothing, or null. 0.3.83.0: a specialist only when there is no other. */
    static AdminData idleAdmin(CAData d) {
        AdminData spec = null;
        for (AdminData a : Global.getSector().getCharacterData().getAdmins()) {
            if (!arrived(d, a)) continue;   // 0.3.8.9: one test with assignAdmin
            if (!CASpecialists.guarded(a.getPerson())) return a;
            if (spec == null) spec = a;
        }
        return spec;
    }

    /** 0.3.8.9: a hired administrator who governs nothing and has arrived (past the hiring delay): idleAdmin and assignAdmin. */
    static boolean arrived(CAData d, AdminData a) {
        if (a.getMarket() != null || a.getPerson() == null || a.getPerson().isAICore()) return false;
        Long hired = d.adminTransit().get(a.getPerson().getId());
        return hired == null || !(Global.getSector().getClock().getElapsedDaysSince(hired) < CATuning.TRAVEL_DAYS);   // still travelling: false
    }

    /**
     * Places an idle administrator where they add the most, if that beats the 90% of salary that starts with the post, or
     * anyway while the colony limit needs one (adminsNeeded).
     */
    static boolean assignAdmin(CAData d, List<MarketAPI> markets) {
        List<AdminData> idle = new ArrayList<AdminData>();
        for (AdminData a : Global.getSector().getCharacterData().getAdmins()) {
            if (!arrived(d, a)) continue;   // 0.3.8.9: one test with idleAdmin
            d.adminTransit().remove(a.getPerson().getId());
            idle.add(a);
        }
        if (idle.isEmpty()) return false;
        List<MarketAPI> open = selfGoverned(markets);
        if (open.isEmpty()) return false;
        float idleMult = idleSalaryMult();
        // 0.3.0.0 (WS-D): only what the colonies you have now need. An administrator hired for an Auto-expansion colony under
        // way stays unassigned until it's founded; CAExpansion then seats them on it
        int need = adminsNeededNow(d);
        float penalty = CAStability.governedPenalty();
        AdminData bestA = null;
        MarketAPI bestM = null;
        float bestNet = need > 0 ? -Float.MAX_VALUE : 0f, bestWorth = 0f;
        boolean held = false;
        for (AdminData a : idle) {
            float cost = Misc.getAdminSalary(a.getPerson()) * (1f - idleMult);
            for (MarketAPI m : open) {
                // 0.3.0.0: under the colony limit, a colony you govern gets the "Management bonus"; an administrator ends it there,
                // so never where that takes the colony under the stability floor (CAStability; past the limit it only helps)
                if (!CAStability.canLose(m, CAStability.adminArrives(CAStability.adminOwn(a.getPerson()), penalty), null)) { held = true; continue; }
                float w = adminWorth(m, a.getPerson());
                if (w - cost > bestNet) { bestNet = w - cost; bestWorth = w; bestA = a; bestM = m; }
            }
        }
        if (bestA == null) {
            if (expansionsComing(d) > 0 && adminsNeeded(d) > 0) return false;   // 0.3.0.0 (WS-D): kept for the colony on the way, no "stays unassigned" line
            for (AdminData a : idle) {
                float salary = Misc.getAdminSalary(a.getPerson());
                if (CALog.once("admin:idle:" + a.getPerson().getId()))   // 0.3.0.9: starsector.log only
                    CALog.quiet("Administrator " + a.getPerson().getNameString() + " stays unassigned: no Auto colony you govern gains more than their "
                            + Misc.getDGSCredits(salary) + " a month" + (held ? " (or the colony would lose its management bonus and end under "
                            + Math.round(CAStability.floor()) + " stability)" : "") + ". Unassigned they cost " + Misc.getDGSCredits(salary * idleMult)
                            + "; dismissing them is up to you");
            }
            return false;
        }
        try {
            bestM.setAdmin(bestA.getPerson());
            bestA.setMarket(bestM);
            CASpecialists.seated(bestA.getPerson());
            CALog.forget("admin:idle:" + bestA.getPerson().getId());
            CALog.forget("admin:need");
            CALog.did(bestM.getName() + ": Administrator " + bestA.getPerson().getNameString() + " assigned. " + (need > 0 ? "Needed for " + limitText(need) + ". "
                    : "") + "Adds about " + Misc.getDGSCredits(bestWorth) + " a month. Salary " + Misc.getDGSCredits(Misc.getAdminSalary(bestA.getPerson())) + ".");
            return true;
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "admin assignment failed at " + bestM.getName(), t);
            return false;
        }
    }

    /**
     * Moves an administrator between Auto colonies when a colony you govern yourself gains clearly more from them. 0.3.0.0: never
     * when either colony would end under the stability floor (CAStability): the one left behind loses what the administrator
     * brings and takes the colony limit's penalty (07 M4: a Vulpoid administrator alone is +1), and the one they go to loses
     * the limit's "Management bonus" when you're under it.
     */
    static boolean moveAdmin(List<MarketAPI> markets) {
        List<MarketAPI> open = selfGoverned(markets);
        if (open.isEmpty()) return false;
        float penalty = CAStability.governedPenalty();   // a move doesn't change how many colonies you govern
        AdminData bestA = null;
        MarketAPI bestM = null;
        float bestGain = 0f;
        for (MarketAPI from : markets) {
            AdminData a = adminAt(from);
            if (a == null || a.getPerson() == null || a.getPerson().isAICore()) continue;
            if (CARuins.restoring(from) && CARuins.historian(a.getPerson())) continue;   // 0.3.10.7: a restoration halts without them
            if (CASpecialists.stays(from, a.getPerson())) continue;   // 0.3.83.0
            float own = CAStability.adminOwn(a.getPerson());
            if (!CAStability.canLose(from, CAStability.adminLeaves(own, penalty), null)) continue;
            float here = adminWorth(from, a.getPerson());
            float margin = Math.max(MOVE_MARGIN, 0.25f * Misc.getAdminSalary(a.getPerson()));
            for (MarketAPI to : open) {
                if (!CAStability.canLose(to, CAStability.adminArrives(own, penalty), null)) continue;
                float gain = adminWorth(to, a.getPerson()) - here;
                if (gain > margin && gain > bestGain) { bestGain = gain; bestA = a; bestM = to; }
            }
        }
        if (bestA == null) return false;
        MarketAPI from = bestA.getMarket();
        try {
            from.setAdmin(Global.getSector().getPlayerPerson());
            bestM.setAdmin(bestA.getPerson());
            bestA.setMarket(bestM);
            CASpecialists.seated(bestA.getPerson());
            CALog.did("Administrator " + bestA.getPerson().getNameString() + ": moved from " + from.getName() + " to " + bestM.getName() + " (+" + Misc.getDGSCredits(bestGain) + "/month).");
            return true;
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "admin move to " + bestM.getName() + " failed", t);
            return false;
        }
    }

    static final float HIRE_FEE = CATuning.HIRE_FEE;
    /** 0.2.41.2: days the colony limit can go short of administrators with none on offer before a recruiter finds one. */
    static final float RECRUIT_DAYS = CATuning.ADMIN_RECRUIT_DAYS;
    /** What the recruiter charges on top of the usual hiring bonus and fee; a price, not a service fee, so the fee level never waives it. */
    static final float RECRUITER_PRICE = CATuning.RECRUITER_PRICE;

    /**
     * Pure (0.3.0.9, JTAdminCheck): how many times longer the recruiter's wait and how many times higher its price are when the
     * game offers this share of administrators (CASurvival.adminAvailableFraction: 0.1 in survival mode, 1 otherwise): the
     * square root of how much rarer they are, on each, so wait and price together follow the game's 10 times. At most 10 each;
     * 1 for a share of 1 or more, 0 or less, or NaN.
     */
    static float recruitScale(float availableFraction) {
        if (!(availableFraction > 0f) || availableFraction >= 1f) return 1f;
        return (float) Math.min(10.0, Math.sqrt(1.0 / availableFraction));
    }

    /** 0.3.0.9: days the colony limit waits before a recruiter finds an administrator: RECRUIT_DAYS, longer in survival mode (recruitScale). */
    static float recruitDays() { return RECRUIT_DAYS * recruitScale(CASurvival.adminAvailableFraction()); }

    /** 0.3.0.9: the recruiter's price on top of the hiring bonus: RECRUITER_PRICE, higher in survival mode (recruitScale), to the nearest 1,000. */
    static float recruiterPrice() { return recruiterPrice(recruitScale(CASurvival.adminAvailableFraction())); }

    /** Pure (0.3.0.9, JTAdminCheck): RECRUITER_PRICE times scale, to the nearest 1,000. */
    static float recruiterPrice(float scale) { return Math.round(RECRUITER_PRICE * scale / 1000f) * 1000f; }

    /** Colonies the player still governs personally (no administrator). */
    static List<MarketAPI> selfGoverned(List<MarketAPI> markets) {
        List<MarketAPI> out = new ArrayList<MarketAPI>();
        for (MarketAPI m : markets) if (governedByYou(m)) out.add(m);
        return out;
    }

    /** 0.3.8.9: an administrator on offer at a comm board: the person, the game's offer, its event and the market. Not saved. */
    static final class Offer {
        final PersonAPI person;
        final com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent ev;
        final com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent.AvailableOfficer ao;
        final MarketAPI at;
        Offer(PersonAPI person, com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent ev,
              com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent.AvailableOfficer ao, MarketAPI at) {
            this.person = person; this.ev = ev; this.ao = ao; this.at = at;
        }
    }

    /** 0.3.8.9: every administrator on offer at a market that is not hostile to you (hireAdmin and expansionHire). */
    static List<Offer> offers() {
        List<Offer> out = new ArrayList<Offer>();
        for (MarketAPI src : Global.getSector().getEconomy().getMarketsCopy()) {
            if (src.getFaction() == null || src.getFaction().isHostileTo(Factions.PLAYER) || src.getCommDirectory() == null) continue;
            for (com.fs.starfarer.api.campaign.CommDirectoryEntryAPI e : src.getCommDirectory().getEntriesCopy()) {
                if (!(e.getEntryData() instanceof PersonAPI)) continue;
                PersonAPI p = (PersonAPI) e.getEntryData();
                Object ref = p.getMemoryWithoutUpdate().get("$ome_eventRef");
                if (!(ref instanceof com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent)) continue;
                com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent ev = (com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent) ref;
                com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent.AvailableOfficer ao = ev.getAdmin(p.getId());
                if (ao != null) out.add(new Offer(p, ev, ao, src));
            }
        }
        return out;
    }

    /**
     * Hires an administrator on offer at a non-hostile market, the way the vanilla hire dialog does, when an Auto colony you
     * govern yourself would gain more from them than their salary plus the hiring cost spread over three years, and no idle
     * administrator is available or on the way; or, while the colony limit needs administrators (adminsNeeded) and not
     * enough are idle or on the way, whatever the money says, past the monthly budget if need be but never below the credit
     * reserve. Picks the candidate and colony that come out furthest ahead. Optional 30-day arrival delay.
     * The game only puts administrators up for hire at a market when you dock there (OfficerManagerEvent), so when the
     * colony limit has gone RECRUIT_DAYS with none on offer anywhere, a recruiter finds one instead (recruitAdmin, 0.2.41.2).
     */
    static boolean hireAdmin(CAData d, CASettings s, List<MarketAPI> markets) {
        List<MarketAPI> open = selfGoverned(markets);
        int need = adminsNeeded(d);
        // 0.3.0.0 (WS-D): what the colonies you have now need, without Auto-expansion's colonies under way; each expedition
        // hires its own administrator when it leaves (CAExpansion.launch), who goes to the new colony when it's founded
        int needNow = adminsNeededNow(d), coming = expansionsComing(d);
        if (need <= 0) d.adminNeedSince = 0L;
        if (open.isEmpty()) {
            if (needNow > 0 && CALog.once("admin:need:none:" + need))
                CALog.advise("Administrators: needed for " + limitText(need, coming) + ". No Auto colony is governed by you. "
                        + "Put one on a colony yourself, or switch a colony you govern to Auto.");
            return false;
        }
        int idleOrComing = 0;
        for (AdminData a : Global.getSector().getCharacterData().getAdmins()) if (a.getMarket() == null) idleOrComing++;
        if (idleOrComing >= (need > 0 ? Math.min(needNow, open.size()) + (need - needNow) : open.size())) {
            if (need > 0) d.adminNeedSince = 0L;   // enough are idle or on the way
            return false;
        }
        int max = adminMax();
        // 0.3.80.0: over the colony limit the game's number of administrators no longer stops a hire; one hired only for what it adds keeps to it.
        // 0.3.82.0: nor for a colony under way that needs one when it lands (its crew turned back after 30 days)
        if (need <= 0 && Global.getSector().getCharacterData().getAdmins().size() >= max) return false;
        float fee = CABudget.fee(s, HIRE_FEE);
        com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent.AvailableOfficer best = null;
        com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent bestEvent = null;
        MarketAPI bestAt = null, bestFor = null;
        float bestNet = -Float.MAX_VALUE, bestWorth = 0f;
        for (Offer o : offers()) {   // 0.3.8.9: one comm board scan with expansionHire
            for (MarketAPI m : open) {
                float w = adminWorth(m, o.person);
                float net = w - o.ao.salary - (o.ao.hiringBonus + fee) / 36f;   // hiring cost spread over three years, like a build
                if (net > bestNet) { bestNet = net; bestWorth = w; best = o.ao; bestEvent = o.ev; bestAt = o.at; bestFor = m; }
            }
        }
        if (best == null) {
            if (need <= 0) return false;
            if (d.adminNeedSince == 0L) d.adminNeedSince = Global.getSector().getClock().getTimestamp();
            float waited = Global.getSector().getClock().getElapsedDaysSince(d.adminNeedSince);
            float recruitDays = recruitDays();   // 0.3.0.9: longer in survival mode, where the game offers a tenth as many
            if (waited >= recruitDays) return recruitAdmin(d, s, open, need, waited);
            // 0.3.0.9: waiting, starsector.log only; one key (the month was in it, so the line came back each month). Assigning
            // or recruiting one forgets it
            if (CALog.once("admin:need"))
                CALog.quiet("Administrators needed: " + limitText(need, coming) + ". None is for hire: the game only offers one at a market you dock at, "
                        + "now and then. If none turns up in " + Math.max(1, Math.round(recruitDays - waited)) + " days, a recruiter finds one for "
                        + Misc.getDGSCredits(recruiterPrice()) + " more than a normal hire");
            return false;
        }
        if (bestNet <= 0f && need <= 0) {
            if (CALog.once("admin:skip:" + best.person.getId()))   // 0.3.0.9: declined, starsector.log only
                CALog.quiet("Not hiring an administrator: the best on offer (" + best.person.getNameString() + " at " + bestAt.getName() + ", salary "
                        + Misc.getDGSCredits(best.salary) + " a month) would add about " + Misc.getDGSCredits(bestWorth) + " a month at " + bestFor.getName()
                        + ", less than they cost");
            return false;
        }
        float total = best.hiringBonus + fee;
        // 0.3.0.0 (B3 fix): a hire the colony limit doesn't need keeps to what the planner saves up and keeps (CAPlanner.setAside)
        String held = need > 0 ? null : CAPlanner.setAside(total, total, best.salary, bestFor);
        if (need > 0 ? CABuild.credits() - s.reserve < total : total > CABudget.available(s) || CABuild.credits() < total || held != null) {
            if (CALog.once("admin:" + best.person.getId()))
                CALog.think("Administrators: one for hire at " + bestAt.getName() + " (" + Misc.getDGSCredits(best.hiringBonus) + " + fee). "
                        + (held != null ? "Waiting: " + held : "Waiting for budget") + ".");
            return false;
        }
        try {
            best.person.setPostId(com.fs.starfarer.api.impl.campaign.ids.Ranks.POST_ADMINISTRATOR);
            bestEvent.removeAvailable(best);
            Global.getSector().getCharacterData().addAdmin(best.person);
            CABudget.pay(s, null, best.hiringBonus, fee, best.salary);
            d.adminTransit().put(best.person.getId(), Global.getSector().getClock().getTimestamp());
            CALog.did("Administrators: " + best.person.getNameString() + " hired at " + bestAt.getName() + " for " + Misc.getDGSCredits(best.hiringBonus)
                    + (fee > 0 ? " + " + Misc.getDGSCredits(fee) + " fee" : "") + ", salary " + Misc.getDGSCredits(best.salary) + "/month. For "
                    + bestFor.getName() + (need > 0 ? ": " + limitText(need, coming) : ", adds about " + Misc.getDGSCredits(bestWorth) + " a month")
                    + ". Arrives in 30 days.");
            return true;
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "administrator hire failed", t);
            return false;
        }
    }

    /**
     * 0.3.0.2: the game's non-duplicate portrait pick in whichever form this game version has: (faction, gender, random)
     * since Starsector 0.98.5a, (faction, gender) before. A direct call to either form fails on the other version with
     * NoSuchMethodError. Null when neither is there: the portrait createAdmin gave stays.
     */
    static String pickPortrait(com.fs.starfarer.api.campaign.FactionAPI f, com.fs.starfarer.api.characters.FullName.Gender g) {
        Class<?> ev = com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent.class;
        java.lang.invoke.MethodHandles.Lookup lk = java.lang.invoke.MethodHandles.publicLookup();
        Class<?> fac = com.fs.starfarer.api.campaign.FactionAPI.class, gen = com.fs.starfarer.api.characters.FullName.Gender.class;
        try {
            return (String) lk.findStatic(ev, "pickPortraitPreferNonDuplicate", java.lang.invoke.MethodType.methodType(String.class, fac, gen, java.util.Random.class))
                    .invoke(f, g, new java.util.Random());
        } catch (NoSuchMethodException e) {
            // 0.98a: the two-argument form below
        } catch (Throwable t) { return null; }
        try {
            return (String) lk.findStatic(ev, "pickPortraitPreferNonDuplicate", java.lang.invoke.MethodType.methodType(String.class, fac, gen)).invoke(f, g);
        } catch (Throwable t) { return null; }
    }

    /**
     * 0.2.41.2: a recruiter finds an administrator when the colony limit has needed one for RECRUIT_DAYS and the game offered
     * none (it only rolls for one when you dock at a market: 5% a visit, plus 5% per size over 3). A basic administrator, no
     * skills, like the game's cheaper tier, for RECRUITER_PRICE on top of that tier's hiring bonus and the usual fee; arrives
     * in 30 days like any remote hire. Past the monthly budget if need be, never below the credit reserve. Keeps going one a
     * day until enough are on the way. 0.3.0.9: in survival mode the wait is longer and the price higher (recruitDays,
     * recruiterPrice); the game offers a tenth as many administrators there. 0.3.8.9: the pass-through recruitAdmin0 is merged in.
     */
    static boolean recruitAdmin(CAData d, CASettings s, List<MarketAPI> open, int need, float waited) {
        int bonus = 5000;
        try { bonus = Global.getSettings().getInt("adminHireTier0"); } catch (Throwable t) { }
        float fee = CABudget.fee(s, HIRE_FEE), price = recruiterPrice() + bonus;   // 0.3.0.9: higher in survival mode (recruitScale)
        if (CABuild.credits() - s.reserve < price + fee) {
            if (CALog.once("admin:recruit"))   // 0.3.0.9: one key (the month was in it); a "waiting" line, starsector.log only (CALogFilter)
                CALog.think("Administrators: needed for " + limitText(need, expansionsComing(d)) + ". Recruiter: " + Misc.getDGSCredits(price + fee)
                        + ". Waiting for that much above the credit reserve.");
            return false;
        }
        PersonAPI p;
        try {
            com.fs.starfarer.api.campaign.FactionAPI indie = Global.getSector().getFaction(com.fs.starfarer.api.impl.campaign.ids.Factions.INDEPENDENT);
            p = com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent.createAdmin(indie, 0, new java.util.Random());
            p.setFaction(com.fs.starfarer.api.impl.campaign.ids.Factions.INDEPENDENT);
            { String port = pickPortrait(indie, p.getGender()); if (port != null) p.setPortraitSprite(port); }
            p.setPostId(com.fs.starfarer.api.impl.campaign.ids.Ranks.POST_ADMINISTRATOR);
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "recruiting an administrator failed", t);
            return false;
        }
        MarketAPI bestFor = open.get(0);
        float bestWorth = -Float.MAX_VALUE;
        for (MarketAPI m : open) {
            float w = adminWorth(m, p);
            if (w > bestWorth) { bestWorth = w; bestFor = m; }
        }
        float salary = Misc.getAdminSalary(p);
        try {
            Global.getSector().getCharacterData().addAdmin(p);
            // 0.3.0.0 (C4, research 03 F13): the recruiter's price is an obligation the colony limit needs; it does not use up the month's build budget
            CABudget.take(price);
            CABudget.charge(s, 0f, fee, salary);
            CALog.spent(null, price, 0f, 0f);
            d.adminTransit().put(p.getId(), Global.getSector().getClock().getTimestamp());
            CALog.forget("admin:need"); CALog.forget("admin:recruit");
            CALog.did("Administrators: " + p.getNameString() + " hired through a recruiter for " + Misc.getDGSCredits(price)
                    + (fee > 0 ? " + " + Misc.getDGSCredits(fee) + " fee" : "") + ", salary " + Misc.getDGSCredits(salary) + "/month. For "
                    + bestFor.getName() + ": " + limitText(need, expansionsComing(d)) + ". None on offer for " + Math.round(waited) + " days. Arrives in 30 days.");
            return true;
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "recruited administrator hire failed", t);
            return false;
        }
    }

    // ---------------- 0.3.0.0 (WS-D): administrators for Auto-expansion (research 05 sections 6.2, 6.5, 6.6) ----------------
    // A new colony that would go past the colony limit gets its administrator when the expedition leaves: one on offer at a
    // market that isn't hostile (the cheapest over three years), else a recruiter at the same price as recruitAdmin but
    // without its 90-day wait. Paid from the expedition's money (the money ladder's Expansion rung), never below the credit
    // reserve (CAExpansion checks). The administrator arrives in 30 days like any remote hire and waits for the colony;
    // CAExpansion seats them on it once it's founded (seatForExpansion).

    /** Administrators you employ now (hired people; AI core administrators sit on colonies, not in this list). */
    static int adminsEmployed() {
        try { return Global.getSector().getCharacterData().getAdmins().size(); } catch (Throwable t) { return 0; }
    }

    /** How many administrators you can employ (playerStats.getAdminNumber, plus Nexerelin's bonus by total colony size). */
    static int adminMax() {
        try { return (int) Global.getSector().getPlayerStats().getAdminNumber().getModifiedValue(); } catch (Throwable t) { return 0; }
    }

    /** Administrators who govern nothing: idle, or still on their way after a hire. */
    static int idleAdmins() {
        int n = 0;
        try {
            for (AdminData a : Global.getSector().getCharacterData().getAdmins())
                if (a.getMarket() == null && a.getPerson() != null && !a.getPerson().isAICore()) n++;
        } catch (Throwable ignored) { }
        return n;
    }

    /** An administrator Auto-expansion can hire now, with the price, the fee and the monthly salary. Not saved. */
    static final class ExpansionHire {
        float price, fee, salary;
        com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent event;
        com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent.AvailableOfficer offer;   // null: a recruiter
        MarketAPI at;
    }

    /**
     * What hiring an administrator for a new colony costs now: the cheapest on offer at a market that isn't hostile
     * (hiring bonus plus three years of salary), else a recruiter (RECRUITER_PRICE plus the basic tier's hiring bonus).
     * 0.3.80.0: also past the game's number of administrators (the user's decision: no upper limit for Auto).
     */
    static ExpansionHire expansionHire(CASettings s) {
        ExpansionHire h = new ExpansionHire();
        h.fee = CABudget.fee(s, HIRE_FEE);
        float bestCost = Float.MAX_VALUE;
        try {
            for (Offer o : offers()) {   // 0.3.8.9: one comm board scan with hireAdmin
                float c = o.ao.hiringBonus + 36f * o.ao.salary;
                if (c < bestCost) { bestCost = c; h.event = o.ev; h.offer = o.ao; h.at = o.at; }
            }
        } catch (Throwable t) { h.offer = null; h.event = null; h.at = null; }
        if (h.offer != null) { h.price = h.offer.hiringBonus; h.salary = h.offer.salary; return h; }
        int bonus = 5000, salary = 2500;
        try { bonus = Global.getSettings().getInt("adminHireTier0"); } catch (Throwable t) { }
        try { salary = Global.getSettings().getInt("adminSalaryTier0"); } catch (Throwable t) { }
        h.price = recruiterPrice() + bonus;   // 0.3.0.9: as recruitAdmin's, higher in survival mode
        h.salary = salary;
        return h;
    }

    /**
     * Hires that administrator now for the new colony at `forName`, paid from the money ladder's Expansion rung
     * (CABudget.payFromPool). The caller has checked the money. Returns whether one was hired.
     */
    static boolean hireForExpansion(CAData d, CASettings s, ExpansionHire h, String forName) {
        if (h == null) return false;
        PersonAPI p;
        String how;
        try {
            if (h.offer != null) {
                p = h.offer.person;
                p.setPostId(com.fs.starfarer.api.impl.campaign.ids.Ranks.POST_ADMINISTRATOR);
                h.event.removeAvailable(h.offer);
                how = "from " + h.at.getName();
            } else {
                com.fs.starfarer.api.campaign.FactionAPI indie = Global.getSector().getFaction(Factions.INDEPENDENT);
                p = com.fs.starfarer.api.impl.campaign.events.OfficerManagerEvent.createAdmin(indie, 0, new java.util.Random());
                p.setFaction(Factions.INDEPENDENT);
                { String port = pickPortrait(indie, p.getGender()); if (port != null) p.setPortraitSprite(port); }
                p.setPostId(com.fs.starfarer.api.impl.campaign.ids.Ranks.POST_ADMINISTRATOR);
                how = "through a recruiter";
            }
            Global.getSector().getCharacterData().addAdmin(p);
            CABudget.payFromPool(s, CAExpansion.RUNG, null, h.price, h.fee);
            d.adminTransit().put(p.getId(), Global.getSector().getClock().getTimestamp());
            CALog.did("Administrators: " + p.getNameString() + " hired " + how + " for " + Misc.getDGSCredits(h.price)
                    + (h.fee > 0f ? " + " + Misc.getDGSCredits(h.fee) + " fee" : "") + ", salary " + Misc.getDGSCredits(h.salary)
                    + "/month. For the new colony at " + forName + ". Arrives in 30 days.");
            return true;
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "administrator hire for Auto-expansion failed", t);
            return false;
        }
    }

    /**
     * Puts an administrator who has arrived and governs nothing on a colony Auto-expansion founded, when the colony limit
     * or the stability floor needs one there. Never when that takes the colony under the floor (it loses the colony limit's
     * management bonus under the limit). Returns whether one was seated.
     */
    static boolean seatForExpansion(CAData d, MarketAPI m) {
        if (m == null || !governedByYou(m)) return false;
        AdminData a = idleAdmin(d);
        if (a == null) return false;
        if (!CAStability.canLose(m, CAStability.adminArrives(CAStability.adminOwn(a.getPerson()), CAStability.governedPenalty()), null)) return false;
        try {
            m.setAdmin(a.getPerson());
            a.setMarket(m);
            d.adminTransit().remove(a.getPerson().getId());
            CALog.forget("admin:idle:" + a.getPerson().getId());
            CALog.did(m.getName() + ": Administrator " + a.getPerson().getNameString() + " assigned. New colony from Auto-expansion. Salary "
                    + Misc.getDGSCredits(Misc.getAdminSalary(a.getPerson())) + "/month.");
            return true;
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "administrator for the new colony " + m.getName() + " failed", t);
            return false;
        }
    }
}
