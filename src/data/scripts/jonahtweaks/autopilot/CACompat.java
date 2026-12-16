package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModSpecAPI;

import java.util.*;
import java.util.concurrent.Callable;

/**
 * Load-time health check of every mod integration, so a mod update that renames something shows up in Diagnostics
 * instead of silently doing nothing. Each integration lists the mod it serves, the version it was written against,
 * the ids it relies on (buildings, conditions, items, commodities) and, for the reflection-based ones, the check that
 * every reflected name still resolves. Status:
 * - OK: the version it was written against, everything found.
 * - Newer: another version, but every id and name still found; it keeps working, and its estimates are trusted a
 *   little less (CAEngine confidence) until they're calibrated against your colonies.
 * - Partly off: some ids are gone; those parts can't act (the game has no such building or item), the rest works.
 * - Off: its reflected names can't be read; it does nothing.
 * Only reflection-only classes are linked here, so this never loads a class that needs an absent mod.
 * 0.3.0.0 (research 07 M9): the mods Auto Colonies is compiled against (Nexerelin, Industrial Evolution, Random Assortment of
 * Things, Station Augments, Terraforming Made Easy) are checked too: CALinkScan reads the CM classes that call them and looks
 * up every class, method and field they use, without loading CM's own class or running anything. What the mod no longer has
 * is listed in Diagnostics and the integration shows Partly off.
 * 0.3.0.0 (fix): a CM class with some calls gone keeps running, as in 0.2.45.1: the JVM links each call when it's first made, so
 * only the paths that use what's gone fail, and the step's own breaker (CAStep) catches those. Only a class whose every call
 * into the mod is gone is skipped for the session (linked(cmClass) false), and the integration is Off when that's true of all
 * its classes. A class named only in a signature is listed but never counted against anything.
 */
public class CACompat {
    public enum Status { OK, NEWER, PARTIAL, OFF, ABSENT }

    public static class Entry {
        public final String mod, name, tested;
        final String[] industries, conditions, items, commodities;
        final Callable<Boolean> link;
        /** 0.3.0.0: CM classes compiled against this mod, and the mod's package prefixes (internal names) they reach into. */
        String[] scan, packages;
        public Status status = Status.ABSENT;
        public String version = "";
        public List<String> missing = new ArrayList<String>();
        /** 0.3.0.0: how many of the mod's classes and members the scan looked up (0: none scanned). */
        public int linkChecked;

        Entry(String mod, String name, String tested, String[] ind, String[] cond, String[] items, String[] com, Callable<Boolean> link) {
            this.mod = mod; this.name = name; this.tested = tested; this.industries = ind; this.conditions = cond; this.items = items; this.commodities = com; this.link = link;
        }

        /** 0.3.0.0: this mod is compiled into these CM classes; check what they call (CALinkScan). */
        Entry scans(String[] cmClasses, String... packages) { this.scan = cmClasses; this.packages = packages; return this; }
    }

    /**
     * 0.3.0.0: CM classes with anything missing from a directly linked mod at the load-time scan, with what's missing (cleared
     * and filled by every check(); CAReset clears it on load). For Diagnostics: these keep running unless their list is off.
     */
    static final Map<String, List<String>> brokenClasses = new LinkedHashMap<String, List<String>>();

    /** 0.3.18.3: integration lines written this game start (the installed mods don't change between loads). */
    static final java.util.Set<String> loggedLines = new java.util.HashSet<String>();

    /**
     * 0.3.0.0 (fix): what's missing for one CM class, and whether every call it makes into the mod is gone (off: skipped for the
     * session). Kept in brokenClasses itself, so CAReset's clear on load un-skips it too.
     */
    static final class Missing extends ArrayList<String> {
        final boolean off;
        Missing(List<String> what, boolean off) { super(what); this.off = off; }
    }

    /** 0.3.0.0 (fix): whether this CM class is skipped for the session (every call into its mod gone). */
    static boolean off(String cmClass) {
        List<String> l = brokenClasses.get(cmClass);
        return l instanceof Missing && ((Missing) l).off;
    }

    /**
     * False only when every call this CM class (simple name, e.g. "CAWar") makes into its mod is gone; true otherwise, before
     * the first check and after a load clears the scan (0.3.0.0 fix: one missing member no longer turns a whole step off).
     */
    public static boolean linked(String cmClass) { return !off(cmClass); }

    // 0.3.9.2 (J L14): brokenFor is gone (no caller)

    /**
     * 0.3.9.2 (J L11): each CM class's link scan by "class|mod id", kept for the session: the class files and the mods' jars
     * don't change while the game runs, so a load judges the kept results again (brokenClasses is rebuilt each check()).
     */
    static final Map<String, CALinkScan.Result> scans = new HashMap<String, CALinkScan.Result>();

    static final String[] NONE = new String[0];
    static String[] a(String... s) { return s; }

    static final List<Entry> ENTRIES = new ArrayList<Entry>();
    static {
        ENTRIES.add(new Entry("bmo", "Building Menu Overhaul", "2.1.0|2.2.1", NONE, NONE, NONE, NONE, () -> CAAotD.link()));
        ENTRIES.add(new Entry("aotd_vok", "Ashes of the Domain: Vaults of Knowledge", "5.0.7|6.0.1",
                a("pluto_station", "nidavelir_complex", "aotd_coronal_control"), a("aotd_coronal_market_cond", "aotd_colony_development_cond"),
                a("aotd_shrouded_nanoforge", "turing_engine"), a("purified_rare_metal", "domain_heavy_machinery"),
                () -> CASynergies.link() && CAHypershunt.link() && CAMegastructures.link() && CAResearch.link() && CADevelopment.link()));
        ENTRIES.add(new Entry("aotd_theory_of_toolbox", "Ashes of the Domain: Theory of Toolbox", "1.0.13|2.0.1|2.0.2", NONE, NONE, NONE, NONE, () -> CAContracts.link()));
        // 0.3.0.0 (07 M9): the five mods CM is compiled against get their calls checked by CALinkScan (.scans): the CM classes
        // that import them, and the mod's packages. Nexerelin also puts rule commands under the game's package (Nex_*).
        ENTRIES.add(new Entry("terraformingmadeeasy", "Terraforming Made Easy", "2.10.6|2.10.15",
                a("tme_atmosphere_regulator", "tme_geomorphology_station", "tme_terrestrial_engine", "tme_mineral_replicator", "tme_element_synthesizer",
                        "tme_agricultural_laboratory", "tme_unification_center"), NONE, NONE, NONE, null)
                .scans(a("CATerraform", "CATerraformSurplus"), "terraformingmadeeasy/"));
        ENTRIES.add(new Entry("IndEvo", "Industrial Evolution", "5.1.a|5.1.c",
                a("IndEvo_embassy", "IndEvo_PrivatePort", "IndEvo_AdAssem", "IndEvo_AdManuf", "IndEvo_ComForge", "IndEvo_AdInfra"), NONE, NONE, NONE, null)
                .scans(a("CAIndEvo", "CACourier"), "indevo/"));
        ENTRIES.add(new Entry("nexerelin", "Nexerelin", "0.12.3b|0.12.3c|0.12.3d", NONE, NONE, NONE, NONE, null)
                .scans(a("CADefense", "CASpies", "CAWar", "CAAutonomy", "CAWarListener", "CADiplomacy", "CAAlliance", "CAConquest", "CAScorched", "CAExpansionNex",
                        "CAExpansion", "CAStance", "CAWarPolicy", "CAWarPage"),   // the 0.3.0 war and expansion classes too: scanning one that calls nothing costs nothing
                        "exerelin/", "com/fs/starfarer/api/impl/campaign/rulecmd/Nex_"));
        ENTRIES.add(new Entry("assortment_of_things", "Random Assortment of Things", "3.5.0", NONE, NONE, NONE, NONE, null)
                .scans(a("CASettlement"), "assortment_of_things/"));
        ENTRIES.add(new Entry("niko_stationAugments", "Station Augments", "2.4.3", NONE, NONE, NONE, NONE, null)
                .scans(a("CAAugments"), "niko_SA/"));
        ENTRIES.add(new Entry("EmergentThreats_IX_Revival", "Emergent Threats: IX Revival", "1.5.1", a("ix_fuel_production"), NONE, NONE, a("ix_antimatter_stabilizer"), null));
        // 0.3.0.0 (07 M9): the station builder's handles (CATascStations) count too, not only the terraforming ones
        ENTRIES.add(new Entry("Terraforming & Station Construction", "Terraforming & Station Construction", "10.0.9",
                a(CATasc.PROCESSOR, CATasc.REFLECTOR, "BOGGLED_DOMED_CITIES", "BOGGLED_GENELAB", "BOGGLED_CHAMELEON", "BOGGLED_MESOZOIC_PARK", "BOGGLED_KLETKA_SIMULATOR"),
                a("terraforming_controller"), NONE, a("domain_artifacts"), () -> CATasc.link() && CATascStations.link()));
        ENTRIES.add(new Entry("GrandColonies", "Grand.Colonies", "2.1.c", NONE, a("GrandColonies_CrampedCondition"), NONE, NONE, () -> CAGrand.link()));
        ENTRIES.add(new Entry("alcoholism", "Substance.Abuse", "1.1.d", a("alcohol_brewery"), NONE, a("alcoholism_recipe_book", "alcoholism_stout_item"), a("alcoholism_stout_c"), null));
        ENTRIES.add(new Entry("vic", "Volkov Industrial Conglomerate", "1.6.3a", a("vic_antiEVCt1", "vic_antiEVCt2", "vic_antiEVCt3"), a("VIC_VBomb_scar"),
                a("vic_soil_nanites2"), a("vic_genetech"), null));
        ENTRIES.add(new Entry("roider", "Roider Union", "2.3.2", a("roider_dives", "roider_union_hq"), NONE, a(CAMods.CHARTER), NONE, null));
        // 0.2.38.0
        ENTRIES.add(new Entry("omega_core_everywhere", "Omega Core Everywhere", "1.3.1|1.3.2", NONE, NONE, NONE, a(CAOmega.CORE), () -> CAOmega.linkOce()));
        // 0.3.18.3: renamed Colonial Hypergrowth (same id and package). It registers its Omega admin plugin in its own onGameLoad,
        // which runs after Auto Colonies' under the new name, so the link is its plugin class (or the plugin once registered)
        ENTRIES.add(new Entry("astral_ascension_renewed", "Colonial Hypergrowth", "1.2.1|1.2.2", NONE,
                a("population_11", "aar_arcology_world", "aar_ecumenopolis", "aar_crowned_world"), NONE, a(CAOmega.CORE), () -> CAOmega.adminPlugin() != null || CAOmega.aarLoaded()));
        ENTRIES.add(new Entry("niko_scavengableindustries", "Niko's Scavengable Industries", "1.0.1",
                a("NSI_blastCoreMining", "NSI_SpyBureau", "NSI_SpyOutpost", "NSI_cryosanctum", "NSI_outpostDefense", "NSI_ASBUplink", "NSI_expertDockworks", CANebula.ID), NONE, NONE, NONE, null));
        ENTRIES.add(new Entry("JYD", "Junk Yard Dogs", "3.7.1|3.7.2", a("JYD_forge", "JYD_scrap"), NONE, NONE, NONE, null));
        ENTRIES.add(new Entry("CFT", "Carter's Freetraders", "3.3.3", a("CFT_biolab", "CFT_greyindustry"), NONE, NONE, NONE, null));
        ENTRIES.add(new Entry("vulpoids", "Vulpoids", "0.10.3", a("organfarms", "biofacility", "vulpoidagency"), NONE,
                a("vulpoid_biofactory", "lobster_bioforge", "midas_nanoforge", "air_filter_core"), a("vulpoids"), null));
        ENTRIES.add(new Entry("yunruindustries", "Yunru Industries", "2025-03-30", a(CAMods.DRYDOCK, CAMods.BAZAAR, "yunru_advent"), NONE, NONE, NONE, null));
        ENTRIES.add(new Entry("SBTM", "Slightly Better Tech-Mining", "2025-03-29", a("techmining"), NONE, NONE, NONE, () -> CAMods.sbtm()));
        ENTRIES.add(new Entry("yunruworlds", "Yunru's Worlds", "2025-07-06", NONE, a("yunru_gaia", "yunru_hephaestus", "yunru_crashedcryo"), NONE, NONE, null));
        ENTRIES.add(new Entry("wyv_planetaryShieldAccessControl", "Planetary Shield: Access Control", "1.7", a("planetaryshield"), NONE, NONE, NONE, () -> CAMods.psac()));
        ENTRIES.add(new Entry("US", "Unknown Skies", "3.0.3", NONE, a("US_fluorescent"), NONE, NONE, null));
        ENTRIES.add(new Entry("niko_morePlanetaryConditions", "What We Left Behind", "4.5.3", NONE, a("MPC_fracturedWorld"), NONE, NONE, null));
        ENTRIES.add(new Entry("Planetace_AstralAscension", "Astral Ascension", "1.2.8", NONE, NONE, NONE, NONE, null));
        // 0.2.45.0: Oddisz's colony mods (CAOddisz); the pack carries Cloning and the Private Arsenal under the same ids
        ENTRIES.add(new Entry(CAOddisz.CLONING_MOD, "Cloning", "0.2.1", CAOddisz.CLONING, NONE, NONE, NONE, null));
        ENTRIES.add(new Entry(CAOddisz.ARSENAL_MOD, "Reverse Engineered Private Arsenal", "1.5.0|1.5.1", CAOddisz.HUB, NONE, NONE, NONE, null));
        ENTRIES.add(new Entry(CAOddisz.PACK, "Coalesced Little Mods", "0.4.0", CAOddisz.packIndustries(), NONE, NONE, NONE, null));
        ENTRIES.add(new Entry(CAOddisz.CURVES_MOD, "Toolbox Economy Curves", "1.1.1|1.1.3", NONE, NONE, NONE, NONE, null));
        ENTRIES.add(new Entry(CAOddisz.SOL_MOD, "Sol Renewed", "1.0.1", NONE, NONE, NONE, NONE, () -> CAOddisz.solLink()));
        // 0.3.2.1: Rogue Planets, by condition ids and its condition classes' names (CARogue)
        ENTRIES.add(new Entry(CARogue.MOD, "Rogue Planets", "1.0.0", NONE, CARogue.ids(), NONE, NONE, () -> CARogue.link()));
        // 0.3.3.1: Kadur Remnant, by condition ids (CAKadur)
        ENTRIES.add(new Entry(CAKadur.MOD, "Kadur Remnant", "3.2.4support3", NONE, a(CAKadur.MAJORITY, CAKadur.VIRUS), NONE, NONE, null));
        // 0.3.3.2: Mod Index batch 1, by ids and setting names (CAIndexMods)
        ENTRIES.add(new Entry(CAIndexMods.JDP, "JaydeePiracy", "6.1.0", a(CAIndexMods.PLANETKILLER_SITE),
                a(CAIndexMods.QUARRY, CAIndexMods.MESHUGATRON, CAIndexMods.EUTROPHIC), a(CAIndexMods.PLANETKILLER), NONE, null));
        ENTRIES.add(new Entry(CASpecialists.MOD, "JaydeeProficiencies", "2.1.0", NONE, NONE, NONE, NONE, () -> CASpecialists.link()));   // 0.3.83.0
        ENTRIES.add(new Entry(CAIndexMods.CORRUPT, "Corrupt.Officials", "1.0.b", NONE, a(CAIndexMods.CORRUPT_COND), NONE, NONE, null));
        ENTRIES.add(new Entry(CAIndexMods.TAHLAN, "Tahlan Shipworks", "1.4", NONE, a(CAIndexMods.KASSADARI), NONE, NONE, null));
        ENTRIES.add(new Entry(CAIndexMods.GLADIATOR, "Gladiator Society", "1.6.8", NONE, a(CAIndexMods.GULF), NONE, NONE, null));
        ENTRIES.add(new Entry(CAIndexMods.SCY, "Scy Nation", "1.11.1", a(CAIndexMods.SCY_INCOM), NONE, NONE, NONE, null));
        ENTRIES.add(new Entry(CAArkship.MOD, "Arthr's Ships n Shit", "0.100-dev", a(CAArkship.BASE, CAArkship.MINING, CAArkship.UPGRADES[0], CAArkship.UPGRADES[1], CAArkship.UPGRADES[2]),
                a(CAArkship.CONDITION, CAArkship.THREAT), NONE, NONE, null));   // 0.3.81.0
        ENTRIES.add(new Entry(CAIndexMods.RETROFITS, "AI-Retrofits", "0.10.1", a(CAIndexMods.RETROFITS_PURGE), NONE, NONE, NONE, null));
    }

    static final Map<String, Entry> BY_MOD = new HashMap<String, Entry>();
    static { for (Entry e : ENTRIES) BY_MOD.put(e.mod, e); }

    /** Runs every check; called with each Diagnostics scan (every load). */
    public static void check() {
        brokenClasses.clear();
        for (Entry e : ENTRIES) {
            e.missing.clear();
            e.linkChecked = 0;
            if (!Global.getSettings().getModManager().isModEnabled(e.mod)) { e.status = Status.ABSENT; e.version = ""; continue; }
            ModSpecAPI spec = Global.getSettings().getModManager().getModSpec(e.mod);
            e.version = spec == null || spec.getVersion() == null ? "?" : spec.getVersion().trim();
            boolean linked = true;
            if (e.link != null) {
                try { linked = Boolean.TRUE.equals(e.link.call()); } catch (Throwable t) { linked = false; }
            }
            int scanned = 0, off = 0;
            if (e.scan != null) {
                for (String cm : e.scan) {
                    String key = cm + "|" + e.mod;   // 0.3.9.2 (J L11)
                    CALinkScan.Result r = scans.get(key);
                    if (r == null) {
                        try { r = CALinkScan.scan(CACompat.class.getClassLoader(), cm, e.packages); }
                        catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "link scan of " + cm + " failed; not judged", t); continue; }
                        scans.put(key, r);
                    }
                    if (!r.read) { CADiagnostics.LOG.info(CADiagnostics.TAG + "link scan: couldn't read " + cm + "'s class file; not judged"); continue; }
                    int j = judge(e, cm, r);
                    if (j > 0) scanned++;
                    if (j > 1) off++;
                }
            }
            if (scanned > 0 && off == scanned) linked = false;   // 0.3.0.0 (fix): off only when every class that uses the mod lost every call
            for (String id : e.industries) if (spec(() -> Global.getSettings().getIndustrySpec(id)) == null) e.missing.add("building " + id);
            for (String id : e.conditions) if (spec(() -> Global.getSettings().getMarketConditionSpec(id)) == null) e.missing.add("condition " + id);
            for (String id : e.items) if (spec(() -> Global.getSettings().getSpecialItemSpec(id)) == null) e.missing.add("item " + id);
            for (String id : e.commodities) if (spec(() -> Global.getSettings().getCommoditySpec(id)) == null) e.missing.add("commodity " + id);
            e.status = status(linked, e.missing.isEmpty(), sameVersion(e.version, e.tested));
            String line = e.name + " " + e.version + ": " + describe(e) + (e.linkChecked > 0 ? " (" + e.linkChecked + " linked names checked)" : "");
            if (!loggedLines.add(line)) continue;   // 0.3.18.3: each line once a game start (every load wrote them all again)
            if (e.status == Status.OK) CADiagnostics.LOG.info(CADiagnostics.TAG + "integration " + line);
            else CADiagnostics.LOG.warn(CADiagnostics.TAG + "integration " + line);
        }
        for (Map.Entry<String, List<String>> b : brokenClasses.entrySet())
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "link check: " + b.getKey() + (off(b.getKey())
                    ? " is skipped this session: none of what it calls in its mod is there any more: "
                    : " keeps running; only what uses these fails, and its step stops itself if that keeps happening: ")
                    + String.join("; ", b.getValue()));
    }

    /**
     * 0.3.0.0 (fix): one CM class's scan into its entry: what's missing goes to Diagnostics (descriptor-only class names too),
     * and the class is skipped only when every call it makes into the mod is gone. Returns 0 when it calls nothing of the
     * mod's (not judged), 1 when it was scanned and keeps running, 2 when it's off.
     */
    static int judge(Entry e, String cm, CALinkScan.Result r) {
        e.linkChecked += r.checked + r.descChecked;
        List<String> all = r.all();
        boolean off = r.off();   // every call gone (a signature alone never counts: off needs something looked up)
        if (!all.isEmpty()) {
            brokenClasses.put(cm, new Missing(all, off));
            e.missing.addAll(all);
        }
        if (r.checked == 0) return 0;   // calls nothing of this mod (yet): a signature alone is no use of it
        return off ? 2 : 1;
    }

    /** An installed integration's status: off when its code can't be read, partly off with anything missing, else by version. Pure. */
    static Status status(boolean linked, boolean nothingMissing, boolean sameVersion) {
        return !linked ? Status.OFF : !nothingMissing ? Status.PARTIAL : sameVersion ? Status.OK : Status.NEWER;
    }

    static Object spec(Callable<Object> c) {
        try { return c.call(); } catch (Throwable t) { return null; }
    }

    /** 0.3.71.0: an industry another mod adds, or null without that mod, whatever the game does with an id it doesn't know. */
    static com.fs.starfarer.api.loading.IndustrySpecAPI industry(String id) {
        try { return Global.getSettings().getIndustrySpec(id); } catch (Throwable t) { return null; }
    }

    /** 0.3.71.0: a commodity another mod adds, or null without that mod. */
    static com.fs.starfarer.api.campaign.econ.CommoditySpecAPI commodity(String id) {
        try { return Global.getSettings().getCommoditySpec(id); } catch (Throwable t) { return null; }
    }

    /** 0.3.9.2 (J L7): equal once spaces, quotes and a leading "v" are gone; "2.1.7" or "11.7" is not "1.7". */
    static boolean sameVersion(String have, String tested) {
        // 0.3.63.0: a mod with two supported major versions lists both, split by | ("5.0.7|6.0.1")
        for (String t : String.valueOf(tested).split("\\|")) if (bare(have).equalsIgnoreCase(bare(t))) return true;
        return false;
    }

    /** 0.3.9.2 (J L7): a version string with only letters, digits and dots, and no leading "v" before a digit. */
    static String bare(String v) {
        String s = v == null ? "" : v.replaceAll("[^0-9A-Za-z.]", "");
        return s.length() > 1 && (s.charAt(0) == 'v' || s.charAt(0) == 'V') && Character.isDigit(s.charAt(1)) ? s.substring(1) : s;
    }

    public static String describe(Entry e) {
        switch (e.status) {
            case OK: return "OK";
            case NEWER: return "written for " + e.tested.replace("|", " and ") + ". Every id and name found. Estimates count a little less";
            case PARTIAL: return "partly off. Missing: " + String.join(", ", e.missing) + ". The rest works";
            case OFF: return "off. Its code can't be read, likely renamed in an update";
            default: return "not installed";
        }
    }

    /** True when the integration for this mod runs on a version it wasn't written for, or with parts missing. */
    public static boolean untested(String mod) {
        Entry e = BY_MOD.get(mod);
        return e != null && (e.status == Status.NEWER || e.status == Status.PARTIAL);
    }

    public static List<Entry> installed() {
        List<Entry> out = new ArrayList<Entry>();
        for (Entry e : ENTRIES) if (e.status != Status.ABSENT) out.add(e);
        return out;
    }

    /** 0.3.0.0: every installed integration for the Diagnostics report: status, version, what's missing, names the link scan checked. */
    public static org.json.JSONArray json() {
        org.json.JSONArray a = new org.json.JSONArray();
        for (Entry e : installed()) {
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("mod", e.mod); o.put("version", e.version); o.put("tested", e.tested); o.put("status", e.status.name());
                if (e.linkChecked > 0) o.put("linkChecked", e.linkChecked);
                if (!e.missing.isEmpty()) o.put("missing", new org.json.JSONArray(e.missing));
                a.put(o);
            } catch (Throwable ignored) { }
        }
        // 0.3.0.0 (fix): skipped classes (every call gone) apart from the ones that keep running with something missing
        List<String> skipped = new ArrayList<String>(), running = new ArrayList<String>();
        for (String cm : brokenClasses.keySet()) (off(cm) ? skipped : running).add(cm);
        if (!skipped.isEmpty()) {
            try { a.put(new org.json.JSONObject().put("skippedClasses", new org.json.JSONArray(skipped))); } catch (Throwable ignored) { }
        }
        if (!running.isEmpty()) {
            try { a.put(new org.json.JSONObject().put("runningWithCallsMissing", new org.json.JSONArray(running))); } catch (Throwable ignored) { }
        }
        return a;
    }
}
