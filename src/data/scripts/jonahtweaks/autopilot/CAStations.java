package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.RepLevel;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.util.Misc;
import com.fs.starfarer.api.combat.ShipVariantAPI;
import com.fs.starfarer.api.loading.WeaponSpecAPI;
import org.json.JSONObject;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.loading.IndustrySpecAPI;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A station at every colony (0.2.42.0). A station fights next to your fleet and patrols, and a raid, bombardment or
 * invasion has to beat it first, so it's how a colony holds off fleets; ground defenses only matter once troops land.
 * The engine's money-weighted score left most colonies without one: on Balanced a 250,000 Orbital Station came to about
 * -2,000 a month (its price spread over three years outweighed its defense and fleet value), so only the Security goal,
 * a threat, a Fortress or Bastion plan or spending freely built one.
 *
 * Now every colony plans one once it's out of its fast buildout and has grown to size 4 (or is half a year old), and
 * bigger colonies plan the next tier: a Battlestation from size 6 (5 at the capital), a Star Fortress from size 8 (7 at
 * the capital). These steps earn their plan rank even when their upkeep outweighs what the goal's weights give them
 * (CAEngine.finish), and follow the station line under Settings, Building and planning. Setting: Station at every colony.
 */
public class CAStations {
    static final int TIER2_SIZE = 6, TIER3_SIZE = 8;
    static final float YOUNG_DAYS = 180f;

    static CAPlan.Step step(String id, String label) { return new CAPlan.Step(CAPlan.Kind.BUILD, id, label); }

    /** The colony's station steps, put in front of its own plan (CAPlan.build). */
    public static List<CAPlan.Step> stepsFor(MarketAPI m) {
        List<CAPlan.Step> out = new ArrayList<CAPlan.Step>();
        if (m == null || CAData.settings().noStationPlan || CAEngine.isOutpost(m) || CAHypershunt.is(m) || CAArkship.is(m) || m.hasTag("market_no_industries_allowed")) return out;
        if (CAData.get().colony(m.getId()).buildout) return out;   // a fast buildout makes money first
        int size = m.getSize();
        if (size < 4 && m.getDaysInExistence() < YOUNG_DAYS) return out;
        out.add(step("station", "Orbital station (every colony)"));
        boolean cap = CACapital.is(m);
        int tier = size >= TIER3_SIZE || (cap && size >= TIER3_SIZE - 1) ? 3 : size >= TIER2_SIZE || (cap && size >= TIER2_SIZE - 1) ? 2 : 1;
        for (int t = 2; t <= tier; t++) {
            String id = tierId(m, t);
            if (id != null) out.add(step(id, CAWorldPlanner.industryName(id) + " (size " + size + (cap ? ", capital" : "") + ")"));
        }
        return out;
    }

    /** The station of this tier in the colony's line: its own station's upgrades, or the line you picked (low tech by default). */
    static String tierId(MarketAPI m, int tier) {
        String id = null;
        for (Industry ind : m.getIndustries()) if (CAPlan.stationTier(ind.getSpec()) > 0) id = ind.getId();
        if (id == null) id = CASettings.stationStarter(CAData.settings().stationLine);
        if (id == null) id = "orbitalstation";
        for (int k = 0; k < 6 && id != null; k++) {
            IndustrySpecAPI sp = CAPlan.spec(id);
            if (sp == null) return null;
            int t = CAPlan.stationTier(sp);
            if (t == tier) return id;
            if (t > tier) return null;   // already past it
            id = next(id);   // 0.3.73.1
        }
        return null;
    }

    /**
     * 0.3.76.0: station lines their own mod only lets you build at a planet once its faction is Welcoming or you have the
     * blueprint: Diable Avionics (Diableavionics_orbitalStation.isAvailableToBuild) and Interstellar Imperium
     * (II_OrbitalStation; without Nexerelin, or in its Corvus mode, that one needs the blueprint whatever the relations).
     * Line, faction, "blueprint" for the second rule. A colony below that line was given a station of another line and
     * nothing said why; the relations agent (CASpies.relations) now goes to that faction first, and one line names it.
     */
    static final String[][] GATES = {{"diable", "diableavionics", ""}, {"imperium", "interstellarimperium", "blueprint"}};
    static final String HELD = "stline:held:";

    /** Pure: the faction whose relations open this line's stations at planets, or null. */
    static String gateFaction(String line, boolean blueprintOnly) {
        for (String[] g : GATES) if (g[0].equals(line) && !(blueprintOnly && "blueprint".equals(g[2]))) return g[1];
        return null;
    }

    /** Pure: the line is held by relations: a planet colony of yours, no blueprint, relations below Welcoming. */
    static boolean held(boolean planetColony, boolean blueprint, boolean welcoming) { return planetColony && !blueprint && !welcoming; }

    /** Pure: the one line that names it. */
    static String heldLine(String faction) { return "Stations: " + faction + " stations need Welcoming relations with " + faction + " at planets."; }

    /** Whether relations can't open the Imperium's stations: no Nexerelin, or its Corvus mode. */
    static boolean blueprintOnly() {
        try { return !Global.getSettings().getModManager().isModEnabled("nexerelin") || CASpies.corvus(); }
        catch (Throwable t) { return true; }
    }

    /** The faction to reach Welcoming with before the station line in Settings can be built at your planets, or null. */
    static String heldBy(CASettings s) {
        try {
            if (s == null || s.noStationPlan) return null;
            String starter = CASettings.stationStarter(s.stationLine), fid = gateFaction(s.stationLine, blueprintOnly());
            if (starter == null || fid == null || Global.getSector().getFaction(fid) == null) return null;
            FactionAPI pf = Global.getSector().getPlayerFaction();
            boolean planet = false;
            for (MarketAPI m : Misc.getPlayerMarkets(false)) if (m.getPlanetEntity() != null) planet = true;
            return held(planet, pf.knowsIndustry(starter), pf.getRelationshipLevel(fid).isAtWorst(RepLevel.WELCOMING)) ? fid : null;
        } catch (Throwable t) { return null; }
    }

    /** Daily (CAStationConvert.run): the line once for each time the station line is held. */
    static void adviseHeld(CASettings s) {
        String fid = heldBy(s);
        for (String k : CAMark.keys(HELD)) if (fid == null || !k.equals(HELD + fid)) CAMark.clear(k);
        if (fid == null || CAMark.at(HELD + fid) != null) return;
        CAMark.set(HELD + fid, CAMark.now());
        CALog.advise(heldLine(Global.getSector().getFaction(fid).getDisplayName()));
    }

    /**
     * 0.3.73.1: the station this one upgrades to. Building Menu Overhaul clears every building's upgrade link when a game
     * loads (its own menu reads the downgrade links), so with it the walk above ended at the first station: no Battlestation
     * or Star Fortress step, and a line that read as its Orbital Station alone. The link is then read back from the station
     * whose downgrade is this one.
     */
    static String next(String id) {
        IndustrySpecAPI sp = CAPlan.spec(id);
        if (sp == null) return null;
        String up = sp.getUpgrade();
        if (up != null) return up;
        String[] ids = CAPlan.upgradesFrom(id).toArray(new String[0]);
        int[] tiers = new int[ids.length];
        for (int i = 0; i < ids.length; i++) tiers[i] = CAPlan.stationTier(CAPlan.spec(ids[i]));
        int k = childPick(ids, tiers, CAPlan.stationTier(sp));
        return k < 0 ? null : ids[k];
    }

    /**
     * Pure: of the buildings whose downgrade is a station of this tier, the station of the next tier up; of two alike the
     * shorter id, then the first by id (Diable Avionics lists a second copy of each of its stations that can't be built).
     */
    static int childPick(String[] ids, int[] tiers, int tier) {
        int best = -1;
        for (int i = 0; i < ids.length; i++) {
            if (tiers[i] <= tier) continue;
            if (best < 0) { best = i; continue; }
            if (tiers[i] != tiers[best]) { if (tiers[i] < tiers[best]) best = i; continue; }
            if (ids[i].length() != ids[best].length()) { if (ids[i].length() < ids[best].length()) best = i; continue; }
            if (ids[i].compareTo(ids[best]) < 0) best = i;
        }
        return best;
    }

    // ---------------- 0.3.6.3: station strength ----------------

    /** The fleet value a low-tech station of each tier gets in CAEngine.effects (index = tier; 4 reads like 3). */
    static final float[] REF = {0f, 0.3f, 0.3f, 0.5f, 0.5f};
    static final String[] LOW = {null, "orbitalstation", "battlestation", "starfortress", "starfortress"};
    static final Map<String, Float> STRENGTH = new HashMap<String, Float>();
    /** 0.3.40.0: {durability, firepower} by station industry id. */
    static final Map<String, float[]> PARTS = new HashMap<String, float[]>();

    public static void reset() { STRENGTH.clear(); PARTS.clear(); }

    /** 0.3.40.0: the station's {durability, firepower}: hull, armor and shields; damage a second of its weapons and fighters. {0, 0} when unknown. */
    static float[] parts(String industryId) {
        float[] df = PARTS.get(industryId);
        if (df != null) return df;
        df = new float[2];
        try {
            IndustrySpecAPI sp = Global.getSettings().getIndustrySpec(industryId);
            String data = sp == null ? null : sp.getData();
            if (data != null && !data.trim().isEmpty()) {
                String vid = new JSONObject(data).optString("variant", null);
                if (vid != null) {
                    ShipVariantAPI var = Global.getSettings().getVariant(vid);
                    add(var, df);
                    if (var != null && var.getStationModules() != null)
                        for (String mv : var.getStationModules().values()) add(Global.getSettings().getVariant(mv), df);
                }
            }
        } catch (Throwable t) { df = new float[2]; }
        PARTS.put(industryId, df);
        return df;
    }

    public static float firepower(String industryId) { return parts(industryId)[1]; }
    public static float durability(String industryId) { return parts(industryId)[0]; }

    /** Pure (0.3.40.0): a weapon's damage a second: its damage over 30 seconds (ammo and reloads counted); 10 a second per ordnance point when the game gives none. */
    static float dps(float over30, float op) { return over30 > 0f ? over30 / 30f : Math.max(0f, op) * 10f; }

    static float weaponDps(WeaponSpecAPI w) {
        if (w == null) return 0f;
        float over = 0f;
        try { over = w.getDerivedStats().getDamageOver30Sec(); } catch (Throwable ignored) { }
        return dps(over, w.getOrdnancePointCost(null));
    }

    /**
     * The station's fleet: durability (hull and armor) and firepower (weapon OP, fighter bays) of its core and modules, from the
     * variant its industry's data names. 0 when unknown (no data, no variant).
     */
    public static float strength(String industryId) {
        Float c = STRENGTH.get(industryId);
        if (c != null) return c;
        float[] df = parts(industryId);
        float v = df[0] <= 0f && df[1] <= 0f ? 0f : pureStrength(df[0], df[1]);
        STRENGTH.put(industryId, v);
        return v;
    }

    /**
     * 0.3.6.6: durability is hull, armor x5 and shield (flux capacity over flux per damage); firepower is weapon OP plus each
     * fighter wing's OP twice (wings replace their losses). Armor counted x10 before, so armor plates outweighed guns and fighters.
     */
    static void add(ShipVariantAPI v, float[] df) {
        if (v == null || v.getHullSpec() == null) return;
        com.fs.starfarer.api.combat.ShipHullSpecAPI h = v.getHullSpec();
        df[0] += h.getHitpoints() + 5f * h.getArmorRating();
        try {
            com.fs.starfarer.api.combat.ShieldAPI.ShieldType st = h.getShieldType();
            if (st == com.fs.starfarer.api.combat.ShieldAPI.ShieldType.FRONT || st == com.fs.starfarer.api.combat.ShieldAPI.ShieldType.OMNI) {
                float per = h.getShieldSpec() == null ? 1f : h.getShieldSpec().getFluxPerDamageAbsorbed();
                df[0] += h.getFluxCapacity() / Math.max(0.1f, per);
            }
        } catch (Throwable ignored) { }
        // 0.3.40.0: firepower is damage a second (it was ordnance points): every fitted weapon, and each wing's fighters' weapons
        for (String slot : v.getFittedWeaponSlots()) {
            try { df[1] += weaponDps(Global.getSettings().getWeaponSpec(v.getWeaponId(slot))); } catch (Throwable ignored) { }
        }
        for (String wing : v.getFittedWings()) {
            try {
                com.fs.starfarer.api.loading.FighterWingSpecAPI ws = Global.getSettings().getFighterWingSpec(wing);
                ShipVariantAPI fv = ws.getVariant();
                float one = 0f;
                if (fv != null) for (String slot : fv.getFittedWeaponSlots()) one += weaponDps(Global.getSettings().getWeaponSpec(fv.getWeaponId(slot)));
                df[1] += one > 0f ? one * Math.max(1, ws.getNumFighters()) : dps(0f, 2f * ws.getOpCost(null));
            } catch (Throwable ignored) { }
        }
    }

    /** Pure (JTStationStrengthCheck): durability and firepower as one number, firepower weighted 2 to 1 (0.3.6.6; was their geometric mean). */
    static float pureStrength(float durability, float firepower) {
        // 0.3.40.0: firepower first, 3 to 1 (it was 2 to 1): what a station is for is the damage it deals to what's around it
        return durability <= 0f ? 0f : (float) (Math.pow(durability, 0.25) * Math.pow(Math.max(1f, firepower), 0.75));
    }

    /** Pure (JTStationCheck): strength against the low-tech station of the tier, 0.5 to 2.5; 1 when either is unknown. */
    static float ratio(float s, float base) {
        if (s <= 0f || base <= 0f) return 1f;
        return Math.max(0.5f, Math.min(2.5f, s / base));
    }

    /** Pure (JTStationCheck): the fleet value effects() already gave this station (vanilla and Imperium are written in). */
    static float already(String id, int tier) {
        if (id.startsWith("orbitalstation") || id.startsWith("battlestation") || id.startsWith("starfortress")) return REF[tier];
        if (id.startsWith("ii_")) return tier == 1 ? 0.3f : tier == 2 ? 0.6f : 1f;
        return 0f;
    }

    /** Scores a station build or upgrade by its fleet's strength (CAEngine, after the effects): the low-tech station's value times the ratio. */
    public static void fleetValue(String id, CAEngine.Pick p) {
        try {
            int tier = CAPlan.stationTier(CAPlan.spec(id));
            if (tier <= 0) return;
            float r = ratio(strength(id), strength(LOW[Math.min(4, tier)]));
            float adj = REF[Math.min(4, tier)] * r - already(id, Math.min(4, tier));
            if (adj == 0f) return;
            p.fx[4] += adj;
            p.lines.add("Station fleet: " + Math.round(r * 100f) + "% of the low-tech station's strength");
        } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "station strength failed for " + id, t); }
    }

    /** A station step here, or what leads to one (an Orbital Station on the way to a Battlestation). */
    public static boolean isStep(MarketAPI m, String id) {
        if (id == null || m == null) return false;
        IndustrySpecAPI sp = CAPlan.spec(id);
        if (sp == null || CAPlan.stationTier(sp) <= 0) return false;
        for (CAPlan.Step s : stepsFor(m)) if (s.id.equals(id) || s.id.equals("station") || CAPlan.leadsTo(id, s.id)) return true;
        return false;
    }
}
