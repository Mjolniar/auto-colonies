package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.campaign.econ.MarketAPI;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Estimated effects for mod buildings whose code isn't simulated. Every line they produce is marked "(estimated)".
 * Effects: fx[0] credits/month, [1] stability, [2] accessibility, [3] defense, [4] fleet, [5] quality, [6] growth.
 */
public class CAEstimates {
    static final Set<String> IDS = new HashSet<String>(Arrays.asList(
            "commerce", "ii_orbitalstation", "ii_battlestation", "ii_starfortress", "ii_stellacastellum",
            "IndEvo_AdInfra", "IndEvo_ComArray", "IndEvo_IntArray", "IndEvo_senate", "IndEvo_embassy", "IndEvo_Academy",
            "IndEvo_dryDock", "IndEvo_EngHub", "IndEvo_ReqCenter", "IndEvo_PrivatePort", "IndEvo_Museum", "IndEvo_PetStore",
            "IndEvo_Warehouse", "IndEvo_ScrapYard", "IndEvo_SupCom", "IndEvo_AdAssem", "IndEvo_AdManuf", "IndEvo_ComForge",
            "IndEvo_LightPalace", "IndEvo_DarkPalace", "IndEvo_Memorial", "IndEvo_LeisureOrbitals", "IndEvo_Megachurch",
            "IndEvo_IcePalace", "IndEvo_LavaFortress", "IndEvo_CloudPainter", "IndEvo_LifeTree",
            "ix_surveillance_center", "tw_tributary_port",
            "tme_agricultural_laboratory", "tme_atmosphere_regulator", "tme_element_synthesizer", "tme_geomorphology_station",
            "tme_mineral_replicator", "tme_terrestrial_engine", "tme_unification_center",
            "aotd_monoculture_plots", "aotd_extractive_operation", "aotd_smelting", "aotd_light_production", "aotd_trade_outpost",
            "aotd_research_facility", "aotd_bfc_ind"));

    public static boolean has(String id) { return IDS.contains(id); }

    /** The colony has a Heavy Industry or Orbital Works (the game's HeavyIndustry class, as Industrial Evolution's Salvage Yards ask). */
    static boolean hasForge(MarketAPI m) {
        try {
            for (com.fs.starfarer.api.campaign.econ.Industry i : m.getIndustries())
                if (i instanceof com.fs.starfarer.api.impl.campaign.econ.impl.HeavyIndustry) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    /** Industrial Evolution's Centralization Bureau list (bureau_industry_whitelist.csv, as the mod reads it), or null when it can't be read. */
    @SuppressWarnings("unchecked")
    static Set<String> bureauList() {
        try {
            Object path = CARefl.get(CARefl.field(CARefl.type("indevo.ids.Ids"), "BUREAU_LIST"), null);
            Object set = CARefl.invoke(CARefl.method(CARefl.type("indevo.utils.helper.MiscIE"), "getCSVSetFromMemory", String.class), null, path);
            return set instanceof Set ? (Set<String>) set : null;
        } catch (Throwable t) { return null; }
    }

    /** Pure (0.3.43.0): the building the Bureau counts id as: the first of its upgrade chain that's on the list (down: a building's downgrade, or null). */
    static String bureauFamily(String id, Set<String> list, java.util.Map<String, String> down) {
        Set<String> seen = new HashSet<String>();
        String cur = id;
        while (cur != null && seen.add(cur)) {
            String d = down == null ? null : down.get(cur);
            if (d == null || list == null || !list.contains(d)) break;
            cur = d;
        }
        return cur;
    }

    static String bureauFamily(String id, Set<String> list) {
        if (list == null || id == null) return id;
        java.util.Map<String, String> down = new java.util.HashMap<String, String>();
        Set<String> seen = new HashSet<String>();
        for (String cur = id; cur != null && seen.add(cur); cur = down.get(cur)) {
            try { down.put(cur, com.fs.starfarer.api.Global.getSettings().getIndustrySpec(cur).getDowngrade()); } catch (Throwable t) { break; }
        }
        return bureauFamily(id, list, down);
    }

    /**
     * Vaults of Knowledge's Research Facility: research only runs while you own one, and it costs 10,000 a month. With
     * none, it's worth half of what your colonies' plans wait on in research (CAResearch.needs, from the last ranking),
     * or 5,000 a month with research but no plan need; a second one only adds 10% speed, so it's worth nothing.
     */
    static void researchFacility(CAEngine.Pick p) {
        boolean have = false;
        for (MarketAPI o : com.fs.starfarer.api.util.Misc.getPlayerMarkets(false))
            if (o.hasIndustry("aotd_research_facility") || o.hasIndustry("aotd_blacksite")) have = true;
        p.fx[0] -= 10000f;
        if (have) { note(p, "You have one already; another adds only 10% research speed, for 10,000 a month (surplus research builds more when it pays)"); return; }
        float waiting = 0f;
        int steps = 0;
        if (com.fs.starfarer.api.Global.getSettings().getModManager().isModEnabled(CAResearch.MOD))
            for (CAResearch.Need n : CAResearch.needs) { waiting += n.value; steps++; }
        // research's own ranking only runs once there's a facility (or with surplus research on), so with none it knew of no
        // plan step waiting and the first facility was never worth building (0.2.38.0): count the research-locked steps directly
        int locked = steps > 0 ? 0 : CAPlan.lockedSteps();
        float v = steps > 0 ? 0.5f * waiting : locked > 0 ? 10000f * Math.min(5, locked) : 5000f;
        p.fx[0] += v;
        note(p, steps > 0 ? "Research needs one: " + steps + " plan steps at your colonies wait on research (" + CAEngine.credits(v) + "), 10,000 a month"
                : locked > 0 ? "Research needs one: " + locked + " plan steps at your colonies are locked by research; 10,000 a month"
                : "Research needs one, though no plan step waits on it now; 10,000 a month");
    }

    static int tariffDay = Integer.MIN_VALUE;
    static boolean tariffOn = false;

    /** 0.3.84.0: Industrial Evolution's Commerce Adjustments are on (CommerceBalancePatch, 5.1.c): an Alpha core in Commerce cuts your tariff and adds no income. */
    static boolean commerceTariff() {
        int day = CAEngine.today();
        if (day >= 0 && day == tariffDay) return tariffOn;   // asked once a game day
        boolean on = false;
        try {
            if (com.fs.starfarer.api.Global.getSettings().getModManager().isModEnabled("IndEvo"))
                on = Boolean.TRUE.equals(CARefl.invoke(CARefl.method(CARefl.type("indevo.industries.patches.CommerceBalancePatch"), "isActive"), null));
        } catch (Throwable ignored) { }   // an older version without it
        tariffDay = day; tariffOn = on;
        return on;
    }

    /** Industrial Evolution's world wonders (industries.csv, indevo.industries.worldwonder). */
    static final String[] WONDERS = {"IndEvo_LightPalace", "IndEvo_DarkPalace", "IndEvo_Memorial", "IndEvo_LeisureOrbitals", "IndEvo_Megachurch", "IndEvo_IcePalace",
            "IndEvo_LavaFortress", "IndEvo_CloudPainter", "IndEvo_LifeTree"};

    /** 0.3.84.0: a colony of yours in m's star system (m counts too) that has one of these buildings, under construction included, or null. */
    static MarketAPI inSystem(MarketAPI m, String... ids) {
        try {
            for (MarketAPI o : com.fs.starfarer.api.util.Misc.getPlayerMarkets(false)) {
                if (o != m && !CALimits.sameSystem(o, m)) continue;
                for (String id : ids) if (o.hasIndustry(id) || CABuild.queued(o, id)) return o;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    static void note(CAEngine.Pick p, String text) { p.lines.add(text + " (estimated)"); }

    /** Pure (0.3.40.0): the Supercomputer's income bonus by the planet's cold. */
    static float supComBonus(boolean cold, boolean veryCold) { return veryCold ? 0.20f : cold ? 0.15f : 0.05f; }

    /** Pure (0.3.40.0): the Supercomputer's worth a month: its bonus on the system's income, less a Gamma core about every 93 days. */
    static float supComValue(float bonus, float systemIncome, float gammaPrice) { return bonus * Math.max(0f, systemIncome) - Math.max(0f, gammaPrice) * 30f / 93f; }

    /** Pure (0.3.35.0): the Tributary Port's income and accessibility bonus at this relation with Trinity Worlds (0 below 0.25). */
    static float tributeBonus(float rel) { return rel >= 0.75f ? 0.15f : rel >= 0.5f ? 0.10f : rel >= 0.25f ? 0.05f : 0f; }

    static boolean anyCond(MarketAPI m, String... ids) { for (String id : ids) if (m.hasCondition(id)) return true; return false; }
    // 0.3.8.8: count(MarketAPI, String) removed: nothing called it

    public static void apply(MarketAPI m, String id, CAEngine.Pick p, java.util.Map<String, Integer> deficit) {
        float gross = Math.max(0f, CAMemo.gross(m));   // 0.3.20.1: kept inside a look
        int s = m.getSize();
        if (id.startsWith("aotd_")) { aotd(m, id, p, deficit, gross, s); return; }
        if (id.equals("commerce")) {
            p.fx[0] += 0.25f * gross; p.fx[1] -= 3f;   // 0.3.11.2: the game's Commerce costs 3 stability
            note(p, "Income about +25% (" + CAEngine.credits(0.25f * gross) + "), some stability lost");
        } else if (id.equals("ii_orbitalstation")) {
            // 0.3.35.0: stability +1 per tier, and each upgrade's ground defense is its step over the last tier, as vanilla's lines
            p.fx[1] += 1f; p.fx[3] += 0.5f; p.fx[4] += 0.3f; note(p, "Imperium station: stability +1, ground defense x1.5 and a station fleet");
        } else if (id.equals("ii_battlestation")) {
            p.fx[1] += 1f; p.fx[3] += 0.5f; p.fx[4] += 0.6f; note(p, "Imperium battlestation: stability +2, ground defense x2 and a strong station fleet");
        } else if (id.equals("ii_starfortress")) {
            p.fx[1] += 1f; p.fx[3] += 1f; p.fx[4] += 1f; note(p, "Imperium fortress: stability +3, ground defense x3 and the strongest station fleet");
        } else if (id.equals("ii_stellacastellum")) {
            p.fx[1] += 1f; p.fx[3] += 1f; p.fx[4] += 1f; note(p, "Stella Castellum: stability +4, ground defense x4 and a station fleet");
        } else if (id.equals("IndEvo_AdAssem") || id.equals("IndEvo_AdManuf") || id.equals("IndEvo_ComForge")) {
            float per = id.equals("IndEvo_AdAssem") ? 900f : id.equals("IndEvo_AdManuf") ? 1500f : 2200f;
            float share = CAValue.vpcShare(m, s);   // 0.3.0.0 (B1, 02 section 9): only the part above what the colony already makes of the chip's good
            p.fx[0] += per * s * share;
            note(p, "Produces the commodity of a VPC chip from Autopilot Storage" + (share < 1f ? " (" + Math.round(share * 100f) + "% above what the colony makes already)" : ""));
        } else if (id.equals("IndEvo_AdInfra")) {
            // 0.3.40.0 (CentralizationBureau): with a Gamma core, +1 on every line of each industry here that another colony of
            // yours in the system also has. Nothing without a core, or with no industry shared.
            // 0.3.43.0 (5.1.a getBonus, getFamilyId): only the buildings on the mod's list count, an upgrade counts as what it
            // was built from (Orbital Works as Heavy Industry, High Command as Military Base), and one that isn't working gets nothing
            float v = 0f;
            try {
                Set<String> list = bureauList();
                Set<String> elsewhere = new HashSet<String>();
                for (MarketAPI o : com.fs.starfarer.api.util.Misc.getMarketsInLocation(m.getContainingLocation(), m.getFactionId())) {
                    if (o == m) continue;
                    for (com.fs.starfarer.api.campaign.econ.Industry oi : o.getIndustries())
                        if (list == null || list.contains(oi.getId())) elsewhere.add(bureauFamily(oi.getId(), list));
                }
                for (com.fs.starfarer.api.campaign.econ.Industry ind : m.getIndustries()) {
                    if (ind.isHidden() || !ind.isFunctional()) continue;
                    if (list == null ? !ind.isIndustry() : !list.contains(ind.getId())) continue;
                    if (!elsewhere.contains(bureauFamily(ind.getId(), list))) continue;
                    for (com.fs.starfarer.api.campaign.econ.MutableCommodityQuantity q : ind.getAllSupply())
                        if (q.getQuantity().getModifiedInt() > 0) v += com.fs.starfarer.api.Global.getSettings().getCommoditySpec(q.getCommodityId()).getBasePrice() * CAEngine.unitValue;
                }
            } catch (Throwable ignored) { }
            boolean cores = false;   // no bonus without an AI core in it
            try { cores = CAData.settings().useAICores && (m.hasIndustry("IndEvo_AdInfra") || CAStores.count("gamma_core") + CAStores.count("beta_core") + CAStores.count("alpha_core") > 0f); } catch (Throwable ignored) { }
            if (!cores) v = 0f;
            p.fx[0] += v;
            note(p, v > 0f ? "Centralization Bureau: +1 on the lines of industries your other colonies here share. Needs an AI core"
                    : !cores ? "Centralization Bureau: no AI core is on hand for it" : "No industry here is shared with another colony of yours in the system");
        } else if (id.equals("IndEvo_ComArray")) {
            p.fx[4] += 0.25f; note(p, "Larger local fleets, shared across relays in the system");
        } else if (id.equals("IndEvo_IntArray")) {
            // 0.3.84.0: one links the whole star system (RelayNetworkBrain groups by system): a second one there adds nothing
            boolean linked = !m.hasIndustry(id) && inSystem(m, id) != null;
            if (!linked) p.fx[4] += 0.35f;
            note(p, linked ? "Another Interstellar Relay already links this star system" : "Shares fleet size between allied star systems");
        } else if (id.equals("IndEvo_senate")) {
            p.fx[1] += 1f; note(p, "Unlocks edicts for this system; you choose them");
        } else if (id.equals("IndEvo_embassy")) {
            p.fx[0] += 1000f; note(p, "Improves relations with a faction you pick");
        } else if (id.equals("IndEvo_Academy")) {
            p.fx[0] += 2000f; note(p, "Trains officers and administrators");
        } else if (id.equals("IndEvo_PrivatePort")) {
            p.fx[2] += 0.05f; note(p, "Ships cargo anywhere for a fee");
        } else if (id.equals("IndEvo_ScrapYard")) {
            // 0.3.44.0 (SalvageYards.applySupDemProfiles): ship quality -20%, and only at a colony with no Heavy Industry or Orbital Works
            boolean forge = hasForge(m);
            p.fx[0] += 1200f * s; if (!forge) p.fx[5] -= 0.2f;
            note(p, forge ? "More production from salvaged hulls" : "More production from salvaged hulls, lower ship quality with no Heavy Industry here");
        } else if (id.equals("IndEvo_SupCom")) {
            // 0.3.40.0 (Supercomputer.getCurrentIncrease): income +5% (+15% cold, +20% very cold) at every colony of yours in the
            // system while it has an AI core to burn (a Gamma core lasts about 93 days)
            float b = supComBonus(m.hasCondition("cold"), m.hasCondition("very_cold")), sys = 0f, core = 0f;
            try { for (MarketAPI o : com.fs.starfarer.api.util.Misc.getMarketsInLocation(m.getContainingLocation(), m.getFactionId())) sys += Math.max(0f, CAMemo.gross(o)); } catch (Throwable ignored) { sys = gross; }
            try { core = com.fs.starfarer.api.Global.getSettings().getCommoditySpec("gamma_core").getBasePrice(); } catch (Throwable ignored) { }
            // it burns cores from its own shared storage, which Autopilot doesn't stock: a new one counts nothing, one that runs keeps its worth
            if (m.hasIndustry("IndEvo_SupCom")) p.fx[0] += supComValue(b, sys, core);
            note(p, "Supercomputer: income +" + Math.round(b * 100f) + "% at your colonies in the system while you stock its AI cores");
        } else if (id.equals("IndEvo_pirateHaven")) {
            // 0.3.37.0 (PirateSubpopulationCondition): the base cancels its subpopulation's -2; +2 with pirates at Neutral or better
            boolean friendly = false;
            try { friendly = com.fs.starfarer.api.Global.getSector().getPlayerFaction().isAtWorst("pirates", com.fs.starfarer.api.campaign.RepLevel.NEUTRAL); } catch (Throwable ignored) { }
            // 0.3.44.0: it takes two industry slots (the game's count shows both since 5.1.a): the second slot's worth comes off.
            // 0.3.47.0: in credits (slotPrice is in base-price units, as CAExpansion multiplies it)
            p.fx[0] += 1500f * s - CAExpansion.slotPrice(s) * CAEngine.unitValue; if (friendly) p.fx[1] += 2f;
            note(p, "Privateer income; takes two industry slots and adds a lawless subpopulation" + (friendly ? ", +2 stability while pirates are Neutral" : ""));
        } else if (id.startsWith("IndEvo_") && (id.endsWith("Palace") || id.equals("IndEvo_Memorial") || id.equals("IndEvo_LeisureOrbitals")
                || id.equals("IndEvo_Megachurch") || id.equals("IndEvo_LavaFortress") || id.equals("IndEvo_CloudPainter")
                || id.equals("IndEvo_LifeTree"))) {   // 0.3.44.0: the World Tree is a world wonder too; its code needs a star system, so it could not be probed
            // 0.3.84.0 (WorldWonderCondition): +1 stability at every colony of yours in the star system, once however many stand there
            boolean second = !m.hasIndustry(id) && inSystem(m, WONDERS) != null;
            if (!second) p.fx[1] += 1f;
            p.fx[6] += 0.5f; note(p, second ? "World symbol: prestige. Another one already gives this star system its stability" : "World symbol: stability and prestige");
        } else if (id.startsWith("IndEvo_")) {
            p.fx[0] += 500f; note(p, "Utility building for you, little effect on the colony itself");
        } else if (id.equals("ix_surveillance_center")) {
            // 0.3.35.0 (IXSurveillanceCenter): stability +2 without a core, no ground defense; supplies, crew and marines at the colony's size
            // 0.3.84.0: none of it at a colony a Panopticon Instance monitors already. One that stands keeps its worth
            boolean watched = !m.hasIndustry(id) && CAPanopticon.watched(m);
            if (!watched) p.fx[1] += 2f;
            CAEngine.demand(p, "supplies", s, deficit); CAEngine.demand(p, "crew", s, deficit); CAEngine.demand(p, "marines", s, deficit);
            note(p, watched ? "Surveillance: no stability, a Panopticon Instance already monitors this colony" : "Surveillance: stability +2, Pather cells removed");
        } else if (id.equals("tw_tributary_port")) {
            // 0.3.35.0 (IXMarzannaBase, tribute branch): works from 0.25 relations with Trinity Worlds; income and accessibility
            // +5%, +10%, +15% and one light, medium or heavy patrol at 0.25, 0.50, 0.75
            float rel = 0f;
            try { rel = com.fs.starfarer.api.Global.getSector().getPlayerFaction().getRelationship("ix_trinity"); } catch (Throwable ignored) { }
            float b = tributeBonus(rel);
            if (b <= 0f) { note(p, "Works only at Welcoming relations with Trinity Worlds or better"); return; }
            p.fx[0] += b * gross; p.fx[2] += b; p.fx[4] += b;
            CAEngine.demand(p, "supplies", s, deficit); CAEngine.demand(p, "fuel", s - 1, deficit);
            note(p, "Tributary Port: income and accessibility +" + Math.round(b * 100f) + "%, a Trinity Worlds patrol");
        } else if (id.equals("tme_mineral_replicator")) {
            float v = (m.hasIndustry("mining") ? 3000f : 800f) * Math.max(1, s - 2);
            p.fx[0] += v; note(p, "Lets you add or enrich ore and organics deposits here");
        } else if (id.equals("tme_element_synthesizer")) {
            float v = (m.hasIndustry("mining") ? 3000f : 800f) * Math.max(1, s - 2);
            p.fx[0] += v; note(p, "Lets you add or enrich volatiles and transplutonic ore deposits");
        } else if (id.equals("tme_agricultural_laboratory")) {
            float v = m.hasCondition("habitable") ? (m.hasIndustry("farming") ? 2500f : 1000f) * Math.max(1, s - 2) : 0f;
            p.fx[0] += v; note(p, v > 0 ? "Lets you improve farmland" : "Needs a habitable world to do anything");
        } else if (id.equals("tme_atmosphere_regulator")) {
            int bad = (anyCond(m, "no_atmosphere", "toxic_atmosphere", "dense_atmosphere") ? 2 : 0) + (m.hasCondition("thin_atmosphere") ? 1 : 0);
            p.fx[0] += 1500f * bad * Math.max(1, s - 2); note(p, bad > 0 ? "Can remove a hazardous atmosphere" : "Atmosphere is already fine");
        } else if (id.equals("tme_terrestrial_engine")) {
            int bad = (anyCond(m, "high_gravity", "extreme_tectonic_activity") ? 2 : 0) + (anyCond(m, "low_gravity", "tectonic_activity") ? 1 : 0);
            p.fx[0] += 1500f * bad * Math.max(1, s - 2); note(p, bad > 0 ? "Can remove gravity or tectonic hazards" : "No gravity or tectonic hazards to fix");
        } else if (id.equals("tme_geomorphology_station")) {
            int bad = (anyCond(m, "irradiated") ? 2 : 0) + (anyCond(m, "pollution", "inimical_biosphere", "decivilized") ? 1 : 0);
            p.fx[0] += 1500f * bad * Math.max(1, s - 2) + 500f; note(p, bad > 0 ? "Can remove radiation, pollution or a hostile biosphere" : "Can add water or lobster pens on suitable worlds");
        } else if (id.equals("tme_unification_center")) {
            p.fx[0] += 2000f; note(p, "Turns a qualifying colony into a special world type");
        }
    }

    /**
     * Ashes of the Domain starter buildings, read from their apply() code: smaller versions of the vanilla buildings
     * they upgrade into (Monoculture Plots -> Farming, Extractive Operation -> Mining, Smelting -> Refining,
     * Light Production -> Light Industry, Trade Outpost -> Commerce).
     */
    static void aotd(MarketAPI m, String id, CAEngine.Pick p, java.util.Map<String, Integer> deficit, float gross, int s) {
        if (id.equals("aotd_research_facility")) { researchFacility(p); return; }
        // the Bifrost Control Center does nothing on its own: it's built as the wonders plan step (CAWonders.stepsFor), which
        // gives it its priority. Before 0.2.38.0 its spec's hide_in_codex tag kept it from being rated at all, so that step
        // could never be built and the Bifrost plan waited forever
        if (id.equals(CAWonders.BFC)) { note(p, "Lets Bifrost Gates be built; only while it's the wonders plan's step"); return; }
        if (id.equals("aotd_monoculture_plots")) {
            int mod = 0;
            for (com.fs.starfarer.api.campaign.econ.MarketConditionAPI c : m.getConditions())
                if ("food".equals(CAEngine.DEPOSIT.get(c.getId()))) mod = CAEngine.DEPOSIT_MOD.get(c.getId());
            CAEngine.supply(p, "food", Math.max(1, 2 + mod), deficit);
            CAEngine.demand(p, "heavy_machinery", 2, deficit);
        } else if (id.equals("aotd_extractive_operation")) {
            for (com.fs.starfarer.api.campaign.econ.MarketConditionAPI c : m.getConditions()) {
                String com = CAEngine.DEPOSIT.get(c.getId());
                if (com == null || com.equals("food")) continue;
                CAEngine.supply(p, com, s - 2 + CAEngine.BASE_MOD.get(com) + CAEngine.DEPOSIT_MOD.get(c.getId()), deficit);
            }
            CAEngine.demand(p, "heavy_machinery", s - 2, deficit);
            CAEngine.demand(p, "drugs", s - 2, deficit);
        } else if (id.equals("aotd_smelting")) {
            CAEngine.supply(p, "metals", s - 2, deficit);
            CAEngine.demand(p, "ore", s - 2, deficit);
            CAEngine.demand(p, "heavy_machinery", s - 2, deficit);
        } else if (id.equals("aotd_light_production")) {
            CAEngine.supply(p, "domestic_goods", s - 1, deficit);
            CAEngine.demand(p, "organics", s - 1, deficit);
        } else if (id.equals("aotd_trade_outpost")) {
            p.fx[0] += 0.1f * gross;
            note(p, "Income about +10% (" + CAEngine.credits(0.1f * gross) + ")");
            return;
        }
        note(p, "Ashes of the Domain starter building: less output than the vanilla building it upgrades into");
    }
}
