package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FleetAssignment;
import com.fs.starfarer.api.campaign.LocationAPI;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.combat.StatBonus;
import com.fs.starfarer.api.impl.campaign.econ.impl.ItemEffectsRepo;
import com.fs.starfarer.api.impl.campaign.fleets.FleetFactoryV3;
import com.fs.starfarer.api.impl.campaign.fleets.FleetParamsV3;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.impl.campaign.ids.FleetTypes;
import com.fs.starfarer.api.impl.campaign.ids.Industries;
import com.fs.starfarer.api.impl.campaign.ids.Items;
import com.fs.starfarer.api.impl.campaign.ids.Stats;
import com.fs.starfarer.api.impl.campaign.intel.events.HostileActivityEventIntel;
import com.fs.starfarer.api.util.Misc;

import java.util.ArrayList;
import java.util.List;

/**
 * 0.3.15.0: Tier V (story mode). It stays hidden until every available Tier I to IV package is bought and running; then the
 * Story page shows it in red. Any three of its picks, free (no bandwidth), switched at will within two rules: a pick stays
 * LOCK_DAYS before it can be dropped, and a new pick comes online SPINUP_DAYS after it's picked. Every pick pauses while
 * Tier V isn't open (a lower tier falls short). State in the story state: "t5:<id>" = when it was picked (0 = not picked),
 * "t5drop:<id>" = when it was dropped (for the penalties), "t5print" = the Core printer's last core. Vanilla only.
 * Built: Instant construction, Iron stability, Core printer; 0.3.16.0 Domain forge and Autarch armada; 0.3.16.1 Autarch
 * ascendant and Planet forging.
 */
public final class CATierFive {
    private CATierFive() { }

    public static final String INSTANT = "instant5", FORGE = "forge5", ASCENDANT = "ascendant5", PRINTER = "printer5",
            FORGING = "forging5", ARMADA = "armada5", IRON = "iron5", TRADE = "trade5", BASTION = "bastion5", OMEGA = "omega5";
    public static final String[] IDS = {INSTANT, FORGE, ASCENDANT, PRINTER, FORGING, ARMADA, IRON, TRADE, BASTION, OMEGA};
    public static final String[] NAMES = {"Instant construction", "Domain forge", "Autarch ascendant", "Core printer", "Planet forging",
            "Autarch armada", "Iron stability", "Trade nexus", "Bastion protocol", "Omega printer"};
    /** One sentence each, for the tiles. */
    public static final String[] DESC = {
            "Builds and upgrades at managed colonies finish the next day for 50% more.",
            "Every industry at managed colonies makes 1 more and heavy industry 2 more with better ship quality, for 10,000 credits a colony monthly.",
            "The Autarch governs every managed colony, each with two more industry slots and 40% less upkeep.",
            "The Autarch makes one Alpha Core every 30 days for 60,000 credits.",
            "Twice a year each managed colony maxes a used resource or loses a bad condition, for 400,000 credits.",
            "A fleet of 600 to 900 points patrols your systems, answers sieges and refits every 60 days for 60,000 credits a month.",
            "Managed colonies never drop below stability 8 and colony crises build at half speed, for 4,000 credits a colony each month.",
            "Managed colonies get 30% more accessibility for 5,000 credits a colony each month.",
            "Managed colonies field 50% larger patrol fleets and double their ground defenses for 5,000 credits a colony each month.",
            "The Autarch makes one Omega Core every 180 days for 100,000 credits a month."};
    static final String[] ART = {"i:orbitalworks", "s:pristine_nanoforge", "c:alpha_core", "c:alpha_core", "s:soil_nanites",
            "i:highcommand", "i:patrolhq", "i:megaport", "i:heavybatteries", "c:omega_core"};
    /** The picks built so far; the rest show as coming later. */
    static final String[] BUILT = {INSTANT, PRINTER, IRON, FORGE, ARMADA, ASCENDANT, FORGING, TRADE, BASTION, OMEGA};
    /** 0.3.71.0: Omega printer: one Omega Core every OMEGA_DAYS, with an Omega core mod in the game (CAOmega.enabled). 0.3.72.0: OMEGA_UPKEEP credits a month while online (was 600,000 a core). */
    static final float OMEGA_DAYS = 180f, OMEGA_UPKEEP = 100000f;
    /** 0.3.72.0: the first MAX picks are free. Each one after costs bandwidth: EXTRA_PP for the first, EXTRA_STEP more each time. */
    public static final int EXTRA_PP = 100, EXTRA_STEP = 50;

    /** Pure: the bandwidth the next pick costs when `picks` are picked: 0 for the first three, then 100, 150, 200. */
    public static int nextCost(int picks) { return picks < MAX ? 0 : EXTRA_PP + EXTRA_STEP * (picks - MAX); }

    /** Pure: the bandwidth `picks` picks use in all at a price multiplier: 0 up to three, 100 for four, 250 for five at 1. */
    public static int extraCost(int picks, float mult) {
        int n = 0;
        for (int k = MAX; k < picks; k++) n += CASync.scaled(nextCost(k), mult);
        return n;
    }

    /** The next pick's price now, with the mods' share and Balance on it, like colonies and seats (CASync.costMult). */
    public static int nextCostNow() {
        try { return CASync.scaled(nextCost(picks().size()), CASync.costMult()); } catch (Throwable t) { return 0; }
    }

    /** The bandwidth the picks in use take (CASync.spent). */
    public static int spentOnPicks() {
        try { return extraCost(picks().size(), CASync.costMult()); } catch (Throwable t) { return 0; }
    }

    /** 0.3.72.0: the newest pick past the three free ones is switched off (CASync.fit, when bandwidth no longer covers it). False with none. */
    static boolean dropNewestExtra() {
        List<String> p = picks();
        if (p.size() <= MAX) return false;
        String newest = null;
        for (String id : p) if (newest == null || pickedAt(id) > pickedAt(newest)) newest = id;
        boolean early = spinning(newest);
        CASync.stamp("t5:" + newest, 0L);
        if (!early) CASync.stamp("t5drop:" + newest, CASync.now());
        if (PRINTER.equals(newest)) CASync.stamp("t5print", 0L);
        if (OMEGA.equals(newest)) CASync.stamp("t5omega", 0L);
        CALog.did("Autopilot: " + NAMES[index(newest)] + " is off. Bandwidth no longer covers it.", true);
        return true;
    }

    /** Pure: the Omega printer is a pick only with an Omega core mod; every other pick always is. */
    static boolean shown(String id, boolean omegaMod) { return !OMEGA.equals(id) || omegaMod; }

    public static boolean shown(String id) {
        boolean mod = false;
        try { mod = CAOmega.enabled(); } catch (Throwable ignored) { }
        return shown(id, mod);
    }

    /** The picks the page shows, as indexes into IDS. */
    public static List<Integer> shown() {
        List<Integer> out = new ArrayList<Integer>();
        for (int i = 0; i < IDS.length; i++) if (shown(IDS[i])) out.add(i);
        return out;
    }

    /** Pure: a core is due this many days after the last one. */
    static boolean omegaDue(float daysSince) { return daysSince >= OMEGA_DAYS; }
    public static final int MAX = 3;
    public static final float LOCK_DAYS = 90f, SPINUP_DAYS = 30f;
    /** 0.3.60.0: costs cut (printer 250,000 a core every 60 days, iron 10,000, forge 25,000, armada 200,000, forging 1,500,000 a year, instant double). */
    static final float PRINT_DAYS = 30f, PRINT_COST = 60000f, IRON_FLOOR = 8f, IRON_UPKEEP = 4000f, IRON_DROP = 2f, IRON_DROP_DAYS = 30f;
    static final String IRON_MOD = "ca_t5_iron", IRON_DROP_MOD = "ca_t5_iron_drop";
    /** 0.3.16.0: Domain forge: the monthly price per colony it works at, and how long it fades after a drop. */
    static final float FORGE_UPKEEP = 10000f, FORGE_FADE_DAYS = 30f, INSTANT_MULT = 0.5f;
    /** 0.3.60.0: Domain forge adds this much output to every industry, and to heavy industry on top of its own item. */
    static final int FORGE_ALL = 1, FORGE_HEAVY = 2;
    static final String FORGE_MOD = "ca_t5_forge", FORGE_DESC = "Domain forge (Autarch AI Core)";
    /** 0.3.16.0: Autarch armada: its size, monthly price, days before a lost one is raised again, and each duty's length. */
    static final float ARMADA_FP = 600f, ARMADA_UPKEEP = 60000f, ARMADA_REBUILD_DAYS = 30f, ARMADA_DUTY_DAYS = 30f;
    static final String ARMADA_MEM = "$ca_t5armada", ARMADA_NAME = "Autarch Armada";
    /**
     * 0.3.54.0: the armada refits. Every ARMADA_REFIT_DAYS it returns to its home colony and is rebuilt there from your
     * faction's doctrine and known ships as they are that day, at full strength. Its size follows your best managed
     * colony's fleet size up to ARMADA_MAX_MULT, and its ship quality is your best managed colony's.
     */
    static final float ARMADA_REFIT_DAYS = 60f, ARMADA_MAX_MULT = 1.5f, ARMADA_REFIT_RANGE = 1500f;
    /** 0.3.62.0: the game keeps an AI fleet to 30 ships (maxShipsInAIFleet), which cut the armada to about 240 points. One ship allowed per this many points. */
    static final float ARMADA_SHIP_FP = 5f;

    /** Pure: the ships the armada may hold for these points, never under the game's 30. */
    static int armadaShips(float fp) { return Math.max(30, (int) Math.ceil(Math.max(0f, fp) / ARMADA_SHIP_FP)); }

    /** Pure: the armada's fleet points for a fleet size (1 = 100%): 600 at 100% or less, 900 from 150%. */
    static float armadaFp(float sizeMult) {
        float k = Float.isNaN(sizeMult) ? 1f : Math.max(1f, Math.min(ARMADA_MAX_MULT, sizeMult));
        return ARMADA_FP * k;
    }

    /** Pure: a refit is due this many days after the armada was raised or last refitted. No stamp (0.3.54.0 and older): due. */
    static boolean refitDue(long stamp, float daysSince) { return stamp == 0L || daysSince >= ARMADA_REFIT_DAYS; }

    /** The best fleet size (1 = 100%) and ship quality among your managed colonies; quality -1 with none read. */
    static float[] armadaStrength() {
        float size = 1f, q = -1f;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (m.getPrimaryEntity() == null || !CASync.manages(m)) continue;
            size = Math.max(size, m.getStats().getDynamic().getMod(com.fs.starfarer.api.impl.campaign.ids.Stats.COMBAT_FLEET_SIZE_MULT).computeEffective(0f));
            q = Math.max(q, Misc.getShipQuality(m));
        }
        return new float[]{size, q};
    }
    /** 0.3.16.1: Autarch ascendant: industry slots, upkeep multiplier, and the stability drop after it's dropped. */
    static final float ASC_SLOTS = 2f, ASC_UPKEEP = 0.6f, ASC_DROP = 3f, ASC_DROP_DAYS = 60f;
    static final String ASC_MOD = "ca_t5_ascendant", ASC_DROP_MOD = "ca_t5_ascendant_drop", ASC_DESC = "Autarch ascendant (Autarch AI Core)";
    /** 0.3.16.1: Planet forging: days between rounds and the price of each change. */
    static final float FORGING_DAYS = 180f, FORGING_COST = 400000f;
    /** 0.3.61.0: Trade nexus (accessibility, flat) and Bastion protocol (patrol fleet size and ground defenses, multiplied), paid per managed colony each month. */
    static final float TRADE_ACCESS = 0.3f, TRADE_UPKEEP = 5000f, BASTION_FLEET = 1.5f, BASTION_GROUND = 2f, BASTION_UPKEEP = 5000f;
    static final String TRADE_MOD = "ca_t5_trade", TRADE_DESC = "Trade nexus (Autarch AI Core)", BASTION_MOD = "ca_t5_bastion", BASTION_DESC = "Bastion protocol (Autarch AI Core)";

    static int index(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return i;
        return -1;
    }

    static boolean built(String id) {
        for (String b : BUILT) if (b.equals(id)) return true;
        return false;
    }

    /** Every available Tier I to IV package is bought, and all four tiers run. */
    public static boolean open() {
        try {
            if (!CASync.on() || CASync.dormant()) return false;
            int last = CASyncCatalog.TIERS.length - 1;
            if (CASync.runningTier() < last) return false;
            for (int t = 0; t <= last; t++) for (CASyncCatalog.Pack p : CASyncCatalog.inTier(t)) if (!CASync.ticked(p.id)) return false;
            return true;
        } catch (Throwable t) { return false; }
    }

    static long pickedAt(String id) { return CASync.stamp("t5:" + id); }

    public static boolean picked(String id) { return pickedAt(id) != 0L; }

    public static List<String> picks() {
        List<String> out = new ArrayList<String>();
        for (String id : IDS) if (picked(id)) out.add(id);
        return out;
    }

    /** The pick is open, picked and past its spin-up. */
    public static boolean online(String id) {
        return open() && picked(id) && CASync.daysSince(pickedAt(id)) >= SPINUP_DAYS;
    }

    /** Days until a picked pick comes online (0 when it is). */
    public static int spinupLeft(String id) {
        return picked(id) ? (int) Math.ceil(Math.max(0f, SPINUP_DAYS - CASync.daysSince(pickedAt(id)))) : 0;
    }

    /** 0.3.16.1: picked and not online yet: it can be cancelled at once, with no penalty; picking it again starts the spin-up over. */
    public static boolean spinning(String id) { return spinupLeft(id) > 0; }

    /** 0.3.16.1: a picked pick can be dropped: still spinning up, or past its lock-in. */
    public static boolean canDrop(String id) { return picked(id) && (spinning(id) || lockLeft(id) == 0); }

    /** Days a picked pick is still locked in (0 when it can be dropped). */
    public static int lockLeft(String id) {
        return picked(id) ? (int) Math.ceil(Math.max(0f, LOCK_DAYS - CASync.daysSince(pickedAt(id)))) : 0;
    }

    /** Picks or drops one. Null on success, else why not. */
    public static String toggle(String id) {
        int i = index(id);
        if (i < 0) return "That isn't a Tier V pick.";
        if (!open()) return "Tier V isn't open.";
        if (picked(id)) {
            boolean early = spinning(id);   // 0.3.16.1: cancelled before it came online: no lock-in, no drop penalties
            int left = lockLeft(id);
            if (!early && left > 0) return NAMES[i] + " is locked in for " + left + " more days.";
            CASync.stamp("t5:" + id, 0L);
            if (!early) CASync.stamp("t5drop:" + id, CASync.now());
            if (PRINTER.equals(id)) CASync.stamp("t5print", 0L);
            if (OMEGA.equals(id)) CASync.stamp("t5omega", 0L);
            CALog.did("Autopilot: " + NAMES[i] + (early ? " cancelled before it came online." : " is off."), true);
            return null;
        }
        if (!built(id)) return NAMES[i] + " comes in a later version.";
        if (!shown(id)) return "That isn't a Tier V pick.";
        int cost = nextCostNow();   // 0.3.72.0: past the three free picks each costs bandwidth
        if (cost > CASync.free()) return NAMES[i] + " needs " + cost + " bandwidth (" + Math.max(0, CASync.free()) + " free).";
        CASync.stamp("t5:" + id, CASync.now());
        CALog.did("Autopilot: " + NAMES[i] + " picked. It comes online in " + (int) SPINUP_DAYS + " days.", true);
        return null;
    }

    // ---------------- daily effects ----------------

    /** 0.3.85.0 (H129): story state key with the running costs not paid yet, in credits. */
    static final String OWED = "t5owed";

    /** 0.3.85.0 (H129): a month's running cost: added to what is owed, then paid as far as the credit reserve allows. */
    static void upkeep(CASettings s, float cost) {
        if (!(cost > 0f)) return;
        CASync.num(OWED, Math.max(0, CASync.num(OWED)) + Math.round(cost));
        settle(s);
    }

    /** 0.3.85.0 (H129): pays what is owed from the credits above the reserve; the rest waits for a later day. */
    static void settle(CASettings s) {
        int owed = CASync.num(OWED);
        if (owed <= 0) return;
        int pay = (int) Math.min((float) owed, Math.max(0f, CABuild.credits() - s.reserve));
        if (pay <= 0) return;
        CABudget.pay(s, null, pay, 0f, 0f);
        CASync.num(OWED, owed - pay);
    }

    /** Daily, from CASync.daily, with story mode on or off: the online picks' effects, and the penalties after a drop. */
    public static void daily() {
        try { repairForged(); }
        catch (Throwable t) { CAStep.warn("Tier V", "marking forged resources as surveyed failed", t); }
        CASettings s = CAData.settings();
        try { settle(s); }   // 0.3.85.0 (H129): running costs owed from earlier months
        catch (Throwable t) { CAStep.warn("Tier V", "paying owed running costs failed", t); }
        final boolean iron = online(IRON);
        final float dropAge = CASync.stamp("t5drop:" + IRON) != 0L ? CASync.daysSince(CASync.stamp("t5drop:" + IRON)) : Float.MAX_VALUE;
        boolean newMonth = newMonth(), quick = online(INSTANT);
        List<Runnable> finishes = new ArrayList<Runnable>();   // 0.3.82.0: one colony a task right after this step
        for (final MarketAPI m : Misc.getPlayerMarkets(false)) {
            final boolean managed = CASync.on() && CASync.manages(m);
            if (quick && managed && building(m)) finishes.add(() -> {
                if (!m.isPlayerOwned()) return;
                try { instant(m, s); }
                catch (Throwable t) { CAStep.warn("Tier V", "instant construction failed at " + m.getName(), t); }
                try { ironStability(m, iron && managed, dropAge < IRON_DROP_DAYS && managed); }   // what it finished can cost stability; 0.3.85.0 (H063)
                catch (Throwable t) { CAStep.warn("Tier V", "iron stability failed at " + m.getName(), t); }
            });
            try { ironStability(m, iron && managed, dropAge < IRON_DROP_DAYS && managed); }   // 0.3.85.0 (H063)
            catch (Throwable t) { CAStep.warn("Tier V", "iron stability failed at " + m.getName(), t); }
        }
        if (!finishes.isEmpty()) CAPass.parts("instant construction (colony)", finishes);
        try { ironCrisis(iron); }   // 0.3.16.4: colony crises at half speed
        catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "iron stability crisis factor failed", t); }
        if (iron && newMonth) {
            int n = 0;
            for (MarketAPI m : Misc.getPlayerMarkets(false)) if (CASync.manages(m)) n++;
            if (n > 0) upkeep(s, n * IRON_UPKEEP);
        }
        // 0.3.16.0: Domain forge, full while online, fading over FORGE_FADE_DAYS after a drop
        boolean forgeOn = online(FORGE);
        float forgeDrop = dropAge(FORGE), fade = forgeOn ? 1f : forgeDrop < FORGE_FADE_DAYS ? 1f - forgeDrop / FORGE_FADE_DAYS : 0f;
        int forged = 0;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            boolean managed = CASync.on() && CASync.manages(m);
            try { if (forge(m, managed ? fade : 0f) && forgeOn) forged++; }
            catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "domain forge failed at " + m.getName(), t); }
        }
        if (forgeOn && newMonth && forged > 0) upkeep(s, forged * FORGE_UPKEEP);
        try { armada(s, newMonth); }
        catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "autarch armada failed", t); }
        // 0.3.16.1: Autarch ascendant at every managed colony; -ASC_DROP stability for ASC_DROP_DAYS after a drop
        boolean asc = online(ASCENDANT), ascDropped = dropAge(ASCENDANT) < ASC_DROP_DAYS;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            boolean managed = CASync.on() && CASync.manages(m);
            try { ascendant(m, asc && managed, ascDropped && managed); }
            catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "autarch ascendant failed at " + m.getName(), t); }
        }
        // 0.3.61.0: Trade nexus and Bastion protocol at every managed colony, off at every other market (a lost colony too)
        boolean trade = online(TRADE), bastion = online(BASTION);
        java.util.Set<MarketAPI> mine = new java.util.HashSet<MarketAPI>(Misc.getPlayerMarkets(false));
        int held = 0;
        for (MarketAPI m : Global.getSector().getEconomy().getMarketsCopy()) {
            boolean managed = mine.contains(m) && CASync.on() && CASync.manages(m);
            if (managed) held++;
            if (!mine.contains(m)) {   // 0.3.85.0 (H061): Iron stability, Domain forge and Autarch ascendant off at a colony that is lost
                try { ironStability(m, false, false); forge(m, 0f); ascendant(m, false, false); }
                catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "tier V clear failed at " + m.getName(), t); }
            }
            try { tradeNexus(m, trade && managed); bastionProtocol(m, bastion && managed); }
            catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "trade nexus or bastion protocol failed at " + m.getName(), t); }
        }
        if (newMonth && upkeep61(held, trade, bastion) > 0f) upkeep(s, upkeep61(held, trade, bastion));
        try { forging(s); }
        catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "planet forging failed", t); }
        try { if (online(PRINTER)) printer(s); }
        catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "core printer failed", t); }
        try {
            // 0.3.71.0: picked in a game that no longer has an Omega core mod: the pick is given back, so it doesn't hold one of the three
            if (picked(OMEGA) && !shown(OMEGA)) { CASync.stamp("t5:" + OMEGA, 0L); CASync.stamp("t5omega", 0L); }
            else if (online(OMEGA)) {
                if (newMonth) upkeep(s, OMEGA_UPKEEP);   // 0.3.72.0: its running cost
                omegaPrinter(s);
            }
        } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "omega printer failed", t); }
    }

    /** Days since the pick was dropped, or the largest float when it never was. */
    static float dropAge(String id) {
        long at = CASync.stamp("t5drop:" + id);
        return at != 0L ? CASync.daysSince(at) : Float.MAX_VALUE;
    }

    /** True once a month (the game's month changed since the last look). */
    static boolean newMonth() {
        try {
            int month = Global.getSector().getClock().getMonth(), last = CASync.num("t5month");
            if (month == last) return false;
            CASync.num("t5month", month);
            return last != 0;
        } catch (Throwable t) { return false; }
    }

    /**
     * Pure (0.3.69.0): what Instant construction charges: half the price of what it finishes. For a Terraforming Made Easy
     * structure with a project running that is the project (the price its start paid, CATerraform.projectCost), which TME
     * shows as the structure upgrading. One save finished a 6,000,000 credit, 360 day project for half the structure's 500,000.
     */
    static float instantCost(float buildCost, boolean project, float projectCost) {
        return Math.max(0f, project ? projectCost : buildCost) * INSTANT_MULT;
    }

    /** 0.3.82.0: what the building under way cost to start. An upgrade is the new building's price: the game gives the old one's until it's done. */
    static float price(MarketAPI m, Industry ind) {
        if (!ind.isUpgrading()) return ind.getBuildCost();
        String to = CAData.get().upgradeTargets().get(m.getId() + "|" + ind.getId());
        if (to == null) to = ind.getSpec().getUpgrade();
        com.fs.starfarer.api.loading.IndustrySpecAPI sp = to == null ? null : CAPlan.spec(to);
        if (sp == null) return ind.getBuildCost();
        try { return sp.getNewPluginInstance(m).getBuildCost(); } catch (Throwable t) { return sp.getCost(); }
    }

    /** Something is under way here. */
    static boolean building(MarketAPI m) {
        for (Industry ind : m.getIndustries()) if (ind.isBuilding()) return true;
        return false;
    }

    /** Instant construction: a building or upgrading industry finishes now, for its price again, above the credit reserve. */
    static void instant(MarketAPI m, CASettings s) {
        for (Industry ind : new ArrayList<Industry>(m.getIndustries())) {
            if (!ind.isBuilding() || ind.isDisrupted()) continue;
            // 0.3.16.2: the population building can read as building (mods); finishing it did nothing and repeated every day
            if (ind.getSpec() != null && ind.getSpec().hasTag(Industries.TAG_POPULATION)) continue;
            // 0.3.69.0: a TME structure with a project running: the project is what finishes, at half the project's price
            boolean running = CATme.isDevelopment(ind) && CATme.ongoing(ind);
            CATme.Proj proj = running ? CATme.project(ind) : null;
            if (running && proj == null) continue;   // its project can't be read: left to run its days
            float cost = instantCost(price(m, ind), proj != null, proj == null ? 0f : CATerraform.projectCost(m, proj));   // 0.3.60.0: half the price again (was the whole price)
            if (CABuild.credits() - cost < s.reserve) continue;
            // 0.3.82.0: paid once it's done: a mod's error took the credits and left the project, and the colony's other buildings waited
            try { ind.finishBuildingOrUpgrading(); }
            catch (Throwable t) {
                CAStep.warn("Tier V", "instant construction failed at " + m.getName(), t);
                if (proj != null ? CATme.ongoing(ind) : ind.isBuilding()) continue;
            }
            CABudget.pay(s, m.getId(), cost, 0f, 0f);
            CALog.did(m.getName() + ": " + ind.getCurrentName() + (proj != null ? "'s project (" + proj.name + ")" : "") + " finished at once for "
                    + Misc.getDGSCredits(cost) + " (Instant construction).", true);
        }
    }

    /** Iron stability: tops stability up to IRON_FLOOR; after a drop, -IRON_DROP for IRON_DROP_DAYS. Clears both otherwise. */
    static void ironStability(MarketAPI m, boolean on, boolean dropped) {
        m.getStability().unmodifyFlat(IRON_MOD);
        if (on) {
            float now = CAStability.now(m);   // 0.3.85.0 (H060): the sum of the modifiers, the game's value stops at 0
            if (now < IRON_FLOOR) m.getStability().modifyFlat(IRON_MOD, IRON_FLOOR - now, "Iron stability (Autarch AI Core)");
        }
        if (dropped && !on) m.getStability().modifyFlat(IRON_DROP_MOD, -IRON_DROP, "Iron stability withdrawn");
        else m.getStability().unmodifyFlat(IRON_DROP_MOD);
    }

    /** 0.3.16.4: Iron stability's factor on the game's crisis meter (CAIronCrisisFactor): on while online, off otherwise. */
    static void ironCrisis(boolean on) {
        HostileActivityEventIntel ha = CACrisis.event();
        if (ha == null) return;
        boolean has = ha.getFactorOfClass(CAIronCrisisFactor.class) != null;
        if (on && !has) ha.addFactor(new CAIronCrisisFactor());
        else if (!on && has) ha.removeFactorOfClass(CAIronCrisisFactor.class);
    }

    /** Core printer: one Alpha Core every PRINT_DAYS, paid above the credit reserve. */
    static void printer(CASettings s) {
        long last = CASync.stamp("t5print");
        if (last == 0L) { CASync.stamp("t5print", CASync.now()); return; }
        if (CASync.daysSince(last) < PRINT_DAYS) return;
        if (CABuild.credits() - PRINT_COST < s.reserve) return;   // waits for the money
        CABudget.pay(s, null, PRINT_COST, 0f, 0f);
        // 0.3.17.0: into the capital's Autopilot Storage (your fleet's cargo without a capital), where the core placement finds it
        MarketAPI cap = CACapital.capital();
        String where;
        if (cap != null && CAStores.holds(cap)) { CAStores.of(cap).addCommodity(CASyncCatalog.ALPHA, 1); where = cap.getName() + "'s Autopilot Storage"; }
        else { Global.getSector().getPlayerFleet().getCargo().addCommodity(CASyncCatalog.ALPHA, 1); where = "your fleet's cargo"; }
        CASync.stamp("t5print", CASync.now());
        CALog.did("Autopilot: the Core printer made an Alpha Core for " + Misc.getDGSCredits(PRINT_COST) + ". It's in " + where + ".", true);
    }

    /** 0.3.71.0: Omega printer: one Omega Core every OMEGA_DAYS, into the capital's Autopilot Storage. 0.3.72.0: paid by the month (daily). */
    static void omegaPrinter(CASettings s) {
        long last = CASync.stamp("t5omega");
        if (last == 0L) { CASync.stamp("t5omega", CASync.now()); return; }
        if (!omegaDue(CASync.daysSince(last))) return;
        MarketAPI cap = CACapital.capital();
        String where;
        if (cap != null && CAStores.holds(cap)) { CAStores.of(cap).addCommodity(CAOmega.CORE, 1); where = cap.getName() + "'s Autopilot Storage"; }
        else { Global.getSector().getPlayerFleet().getCargo().addCommodity(CAOmega.CORE, 1); where = "your fleet's cargo"; }
        CASync.stamp("t5omega", CASync.now());
        CALog.did("Autopilot: the Omega printer made an Omega Core. It's in " + where + ".", true);
    }

    // ---------------- 0.3.16.0: Domain forge ----------------

    /** The colony's heavy industry (Heavy Industry, Orbital Works, or a mod's with the heavy industry tag), or null. */
    static Industry heavy(MarketAPI m) {
        for (Industry i : m.getIndustries()) {
            if (i.getSpec() == null) continue;
            if (Industries.HEAVYINDUSTRY.equals(i.getId()) || Industries.ORBITALWORKS.equals(i.getId()) || i.getSpec().hasTag(Industries.TAG_HEAVYINDUSTRY)) return i;
        }
        return null;
    }

    /** Pure: the ship quality a Pristine Nanoforge adds over the nanoforge installed (none, corrupted or pristine), times the fade. */
    static float forgeQuality(String item, float fade) {
        // 0.3.60.0: on top of the installed item. Less what a nanoforge gave, it did nothing next to a Pristine Nanoforge or a mod's better item
        return ItemEffectsRepo.PRISTINE_NANOFORGE_QUALITY_BONUS * Math.max(0f, Math.min(1f, fade));
    }

    /** Pure: the same for output. */
    static int forgeOutput(String item, float fade) {
        return Math.round(FORGE_HEAVY * Math.max(0f, Math.min(1f, fade)));   // 0.3.60.0: on top of the installed item
    }

    /**
     * Gives the colony's heavy industry a Pristine Nanoforge's output and the colony its ship quality, less what an installed
     * nanoforge already gives, times the fade (0 takes it off). The output is the industry's transient bonus from others,
     * so it's put back every day. True when it works here.
     */
    static boolean forge(MarketAPI m, float fade) {
        Industry h = fade > 0f ? heavy(m) : null;
        // 0.3.60.0: every other industry makes FORGE_ALL more (not the population building)
        int all = Math.round(FORGE_ALL * Math.max(0f, Math.min(1f, fade)));
        for (Industry i : m.getIndustries()) {
            if (i == h) continue;
            boolean pop = i.getSpec() != null && i.getSpec().hasTag(Industries.TAG_POPULATION);
            if (all > 0 && !pop) i.getSupplyBonusFromOther().modifyFlat(FORGE_MOD, all, FORGE_DESC);
            else i.getSupplyBonusFromOther().unmodifyFlat(FORGE_MOD);
        }
        StatBonus quality = m.getStats().getDynamic().getMod(Stats.PRODUCTION_QUALITY_MOD);
        if (h == null) { quality.unmodifyFlat(FORGE_MOD); return fade > 0f; }
        String item = h.getSpecialItem() == null ? null : h.getSpecialItem().getId();
        float q = forgeQuality(item, fade);
        int out = forgeOutput(item, fade);
        if (out > 0) h.getSupplyBonusFromOther().modifyFlat(FORGE_MOD, out, FORGE_DESC);
        else h.getSupplyBonusFromOther().unmodifyFlat(FORGE_MOD);
        if (q > 0f) quality.modifyFlat(FORGE_MOD, q, FORGE_DESC);
        else quality.unmodifyFlat(FORGE_MOD);
        return true;
    }

    // ---------------- 0.3.16.0: Autarch armada ----------------

    /** The armada on duty (the fleet with ARMADA_MEM), or null. */
    static CampaignFleetAPI armadaFleet() {
        for (LocationAPI l : Global.getSector().getAllLocations())
            for (CampaignFleetAPI f : l.getFleets()) if (f.isAlive() && f.getMemoryWithoutUpdate().getBoolean(ARMADA_MEM)) return f;
        return null;
    }

    /** Where the armada is raised: your largest managed colony with a working spaceport. */
    static MarketAPI armadaHome() {
        MarketAPI best = null;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (m.getPrimaryEntity() == null || !CASync.manages(m) || !CAOwnWar.spaceport(m)) continue;
            if (best == null || m.getSize() > best.getSize()) best = m;
        }
        return best;
    }

    static CampaignFleetAPI raiseArmada(MarketAPI home) {
        float[] st = armadaStrength();
        FleetParamsV3 p = new FleetParamsV3(home, home.getLocationInHyperspace(), Factions.PLAYER, null, FleetTypes.PATROL_LARGE,
                armadaFp(st[0]), 0f, 0f, 0f, 0f, 0f, 0f);
        p.ignoreMarketFleetSizeMult = true;
        p.maxNumShips = armadaShips(armadaFp(st[0]));
        if (st[1] >= 0f) p.qualityOverride = st[1];
        CampaignFleetAPI f = FleetFactoryV3.createFleet(p);
        if (f == null || f.getFleetData() == null || f.getFleetData().getNumMembers() <= 0) return null;
        f.setName(ARMADA_NAME);
        f.getMemoryWithoutUpdate().set(ARMADA_MEM, true);
        SectorEntityToken at = home.getPrimaryEntity();
        at.getContainingLocation().addEntity(f);
        f.setLocation(at.getLocation().x, at.getLocation().y);
        return f;
    }

    /** Sends the armada to a colony: there, then DEFEND_LOCATION for a duty. */
    static void order(CampaignFleetAPI f, MarketAPI m, String what) {
        SectorEntityToken dest = m.getPrimaryEntity();
        f.clearAssignments();
        if (f.getContainingLocation() != dest.getContainingLocation())
            f.addAssignment(FleetAssignment.GO_TO_LOCATION, dest, 1000f, "travelling to " + m.getName());
        f.addAssignment(FleetAssignment.DEFEND_LOCATION, dest, ARMADA_DUTY_DAYS, what + m.getName());
        CASync.text("t5armadaAt", m.getId());
    }

    /** The armada leaves: home to the nearest colony of yours and despawns there (or at once without one). */
    static void dismiss(CampaignFleetAPI f) {
        f.getMemoryWithoutUpdate().unset(ARMADA_MEM);
        f.clearAssignments();
        MarketAPI home = null;
        float best = Float.MAX_VALUE;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (m.getPrimaryEntity() == null) continue;
            float d = Misc.getDistanceLY(f, m.getPrimaryEntity());
            if (d < best) { best = d; home = m; }
        }
        if (home == null) { f.despawn(); return; }
        f.addAssignment(FleetAssignment.GO_TO_LOCATION_AND_DESPAWN, home.getPrimaryEntity(), 1000f, "returning to " + home.getName());
    }

    /**
     * Daily: while online the armada is kept (raised at armadaHome, again ARMADA_REBUILD_DAYS after it's lost), sent to a
     * colony that hostiles or a raid really target (CAOwnWar.realThreat), and otherwise moved to the next system with a
     * managed colony after each duty. Paid monthly. Offline (dropped, or Tier V paused), it leaves.
     */
    static void armada(CASettings s, boolean newMonth) {
        CampaignFleetAPI f = armadaFleet();
        if (!online(ARMADA)) {
            if (f != null) { dismiss(f); CALog.did("Autopilot: the " + ARMADA_NAME + " is leaving.", true); }
            CASync.flag("t5armadaUp", false);
            CASync.text("t5armadaAt", null);
            return;
        }
        if (f == null && CASync.flag("t5armadaUp")) {   // it was out and is gone: lost in battle
            CASync.flag("t5armadaUp", false);
            CASync.stamp("t5armadaLost", CASync.now());
            CALog.did("Autopilot: the " + ARMADA_NAME + " was lost. A new one is raised in " + (int) ARMADA_REBUILD_DAYS + " days.", true);
        }
        if (f == null) {
            long lost = CASync.stamp("t5armadaLost");
            if (lost != 0L && CASync.daysSince(lost) < ARMADA_REBUILD_DAYS) return;
            MarketAPI home = armadaHome();
            if (home == null) return;   // no managed colony with a spaceport: it waits
            f = raiseArmada(home);
            if (f == null) return;
            CASync.flag("t5armadaUp", true);
            CASync.stamp("t5armadaLost", 0L);
            CASync.stamp("t5armadaFit", CASync.now());
            CASync.text("t5armadaAt", null);
            CALog.did("Autopilot: the " + ARMADA_NAME + " is raised at " + home.getName() + ".", true);
        }
        if (newMonth) upkeep(s, ARMADA_UPKEEP);
        List<MarketAPI> managed = new ArrayList<MarketAPI>();
        for (MarketAPI m : Misc.getPlayerMarkets(false)) if (m.getPrimaryEntity() != null && CASync.manages(m)) managed.add(m);
        if (managed.isEmpty()) return;
        String at = CASync.text("t5armadaAt");
        for (MarketAPI m : managed) {
            if (!CAOwnWar.realThreat(m)) continue;
            if (!m.getId().equals(at)) {
                order(f, m, "answering the siege at ");
                CALog.did("Autopilot: the " + ARMADA_NAME + " is answering the siege at " + m.getName() + ".", true);
            }
            return;
        }
        // 0.3.54.0: every ARMADA_REFIT_DAYS it returns to its home colony and is rebuilt there
        MarketAPI refitAt = armadaHome();
        long fit = CASync.stamp("t5armadaFit");
        if (refitAt != null && f.getBattle() == null && refitDue(fit, fit == 0L ? 0f : CASync.daysSince(fit))) {
            SectorEntityToken he = refitAt.getPrimaryEntity();
            if (f.getContainingLocation() == he.getContainingLocation() && Misc.getDistance(f, he) <= ARMADA_REFIT_RANGE) {
                CampaignFleetAPI nf = raiseArmada(refitAt);
                if (nf == null) return;
                nf.setLocation(f.getLocation().x, f.getLocation().y);
                f.getMemoryWithoutUpdate().unset(ARMADA_MEM);
                f.despawn();
                CASync.stamp("t5armadaFit", CASync.now());
                CASync.text("t5armadaAt", null);
                CALog.did("Autopilot: the " + ARMADA_NAME + " refitted at " + refitAt.getName() + " (" + nf.getFleetPoints() + " fleet points).", true);
                return;
            }
            if (!refitAt.getId().equals(at) || f.getCurrentAssignment() == null) order(f, refitAt, "refitting at ");
            return;
        }
        if (f.getCurrentAssignment() != null) return;
        // the next system with a managed colony, in turn
        List<MarketAPI> stops = new ArrayList<MarketAPI>();
        java.util.Set<LocationAPI> seen = new java.util.HashSet<LocationAPI>();
        for (MarketAPI m : managed) if (seen.add(m.getPrimaryEntity().getContainingLocation())) stops.add(m);
        int next = Math.floorMod(CASync.num("t5armadaNext"), stops.size());
        CASync.num("t5armadaNext", next + 1);
        order(f, stops.get(next), "patrolling ");
    }

    // ---------------- 0.3.16.1: Autarch ascendant ----------------

    /** Seats for the Autarch administrator: every managed colony while Autarch ascendant is online, else the bought ones. */
    public static int seats(int bought) { return bought > 0 && online(ASCENDANT) ? Math.max(bought, 10000) : bought; }

    /** Two more industry slots and 40% less upkeep while on; the stability drop after a drop. Clears both otherwise. */
    static void ascendant(MarketAPI m, boolean on, boolean dropped) {
        StatBonus slots = m.getStats().getDynamic().getMod(Stats.MAX_INDUSTRIES);
        if (on) {
            slots.modifyFlat(ASC_MOD, ASC_SLOTS, ASC_DESC);
            m.getUpkeepMult().modifyMult(ASC_MOD, ASC_UPKEEP, ASC_DESC);
        } else {
            slots.unmodifyFlat(ASC_MOD);
            m.getUpkeepMult().unmodifyMult(ASC_MOD);
        }
        if (dropped && !on) m.getStability().modifyFlat(ASC_DROP_MOD, -ASC_DROP, "Autarch ascendant withdrawn");
        else m.getStability().unmodifyFlat(ASC_DROP_MOD);
    }

    // ---------------- 0.3.61.0: Trade nexus, Bastion protocol ----------------

    /** Pure: the month's bill for the two, for this many managed colonies. */
    static float upkeep61(int colonies, boolean trade, boolean bastion) {
        return Math.max(0, colonies) * ((trade ? TRADE_UPKEEP : 0f) + (bastion ? BASTION_UPKEEP : 0f));
    }

    /** Trade nexus: TRADE_ACCESS more accessibility. Off: the bonus is taken away. */
    static void tradeNexus(MarketAPI m, boolean on) {
        if (on) m.getAccessibilityMod().modifyFlat(TRADE_MOD, TRADE_ACCESS, TRADE_DESC);
        else m.getAccessibilityMod().unmodifyFlat(TRADE_MOD);
    }

    /** Bastion protocol: patrol fleets BASTION_FLEET times as large, ground defenses BASTION_GROUND times as strong. Off: both taken away. */
    static void bastionProtocol(MarketAPI m, boolean on) {
        StatBonus fleets = m.getStats().getDynamic().getMod(Stats.COMBAT_FLEET_SIZE_MULT), ground = m.getStats().getDynamic().getMod(Stats.GROUND_DEFENSES_MOD);
        if (on) { fleets.modifyMult(BASTION_MOD, BASTION_FLEET, BASTION_DESC); ground.modifyMult(BASTION_MOD, BASTION_GROUND, BASTION_DESC); }
        else { fleets.unmodifyMult(BASTION_MOD); ground.unmodifyMult(BASTION_MOD); }
    }

    // ---------------- 0.3.16.1: Planet forging ----------------

    /** Bad conditions, worst first, each to what it becomes (null: gone). */
    static final String[][] BAD = {
            {"very_hot", "hot"}, {"very_cold", "cold"}, {"extreme_tectonic_activity", "tectonic_activity"}, {"toxic_atmosphere", null},
            {"irradiated", null}, {"dense_atmosphere", null}, {"high_gravity", null}, {"meteor_impacts", null}, {"no_atmosphere", null},
            {"extreme_weather", null}, {"inimical_biosphere", null}, {"hot", null}, {"cold", null}, {"tectonic_activity", null},
            {"thin_atmosphere", null}, {"low_gravity", null}, {"pollution", null}, {"dark", "poor_light"}, {"poor_light", null}};
    /** Resource tiers, poorest first; the industry that uses each. */
    static final String[][] RICHER = {
            {"farmland_poor", "farmland_adequate", "farmland_rich", "farmland_bountiful"},
            {"ore_sparse", "ore_moderate", "ore_abundant", "ore_rich", "ore_ultrarich"},
            {"rare_ore_sparse", "rare_ore_moderate", "rare_ore_abundant", "rare_ore_rich", "rare_ore_ultrarich"},
            {"volatiles_trace", "volatiles_diffuse", "volatiles_abundant", "volatiles_plentiful"},
            {"organics_trace", "organics_common", "organics_abundant", "organics_plentiful"}};
    static final String[] RICHER_USER = {Industries.FARMING, Industries.MINING, Industries.MINING, Industries.MINING, Industries.MINING};

    /** Pure: the change for these conditions, {from, to} (to null: removed), or null. A bad condition first, then a resource a working industry uses, then any. */
    static String[] forgingStep(java.util.Collection<String> has, java.util.Collection<String> industries) {
        return forgingStep(has, industries, java.util.Collections.<String>emptySet(), true);
    }

    /**
     * Pure (0.3.60.0). A resource a working industry uses goes to its richest tier (it rose one tier a year for the full
     * price); then a bad condition, the worst first; then any resource. keep: conditions a world plan paid for, never
     * touched. conds false (the colony's plan ends in a special world): no condition is removed.
     */
    static String[] forgingStep(java.util.Collection<String> has, java.util.Collection<String> industries, java.util.Collection<String> keep, boolean conds) {
        for (int pass = 0; pass < 3; pass++) {
            if (pass == 1) {
                if (conds) for (String[] b : BAD) if (has.contains(b[0]) && !keep.contains(b[0])) return new String[]{b[0], b[1]};
                continue;
            }
            for (int r = 0; r < RICHER.length; r++) {
                if (pass == 0 && !industries.contains(RICHER_USER[r])) continue;
                String[] tiers = RICHER[r];
                for (int i = 0; i < tiers.length - 1; i++)
                    if (has.contains(tiers[i]) && !keep.contains(tiers[i])) return new String[]{tiers[i], tiers[tiers.length - 1]};
            }
        }
        return null;
    }

    /**
     * 0.3.84.1: The game adds farmland and deposits as not surveyed (Market.addCondition), and reapplyConditions skips
     * those, so they give nothing. True when it was marked surveyed here.
     */
    static boolean surveyed(MarketAPI m, String id) {
        boolean set = false;
        for (com.fs.starfarer.api.campaign.econ.MarketConditionAPI c : m.getConditions())
            if (id.equals(c.getId()) && !c.isSurveyed()) { c.setSurveyed(true); set = true; }
        if (set) m.reapplyConditions();
        return set;
    }

    /** 0.3.84.1: Resources forged before 0.3.84.1 are marked surveyed (only the richest tiers, the ones forging gives). */
    static void repairForged() {
        for (MarketAPI m : Misc.getPlayerMarkets(false))
            for (String[] tiers : RICHER)
                if (surveyed(m, tiers[tiers.length - 1]))
                    CALog.quiet(m.getName() + ": " + Global.getSettings().getMarketConditionSpec(tiers[tiers.length - 1]).getName() + " marked as surveyed.");
    }

    /** Makes the change at a colony. Its text, or null when there's nothing to change. */
    static String forgePlanet(MarketAPI m) {
        List<String> has = new ArrayList<String>(), inds = new ArrayList<String>();
        for (com.fs.starfarer.api.campaign.econ.MarketConditionAPI c : m.getConditions()) if (c.getId() != null) has.add(c.getId());
        for (Industry i : m.getIndustries()) if (i.isFunctional()) inds.add(i.getId());
        // 0.3.60.0: what the colony's plan needs stays (CAPlan.protectedConds; a plan that ends in a special world keeps every condition)
        java.util.Set<String> keep = new java.util.HashSet<String>();
        boolean conds = true;
        try { java.util.Set<String>[] held = CAPlan.protectedConds(m); if (held != null && held[0] != null) keep.addAll(held[0]); }
        catch (Throwable t) { conds = false; }
        try { CAPlan.Plan plan = CAPlan.build(m, CAData.get().colony(m.getId()).profile); if (plan != null && plan.world != null) conds = false; }
        catch (Throwable t) { conds = false; }
        try { keep.addAll(CAConditions.needs(m, null)[0]); } catch (Throwable ignored) { }   // 0.3.84.0: what its items and Aquaculture need
        String[] step = forgingStep(has, inds, keep, conds);
        if (step == null) return null;
        String from = Global.getSettings().getMarketConditionSpec(step[0]).getName();
        m.removeCondition(step[0]);
        if (step[1] == null) return from + " removed";
        m.addCondition(step[1]);
        surveyed(m, step[1]);
        return from + " became " + Global.getSettings().getMarketConditionSpec(step[1]).getName();
    }

    /**
     * Daily: FORGING_DAYS after it comes online, a round starts: every managed colony in turn, one a day, each change paid
     * above the credit reserve (a colony waits for the money). Offline, the timer resets.
     */
    static void forging(CASettings s) {
        if (!online(FORGING)) { CASync.stamp("t5forgingAt", 0L); CASync.text("t5forgingQueue", null); return; }
        long at = CASync.stamp("t5forgingAt");
        if (at == 0L) { CASync.stamp("t5forgingAt", CASync.now()); return; }
        String q = CASync.text("t5forgingQueue");
        if (q == null) {
            if (CASync.daysSince(at) < FORGING_DAYS) return;
            StringBuilder sb = new StringBuilder();
            for (MarketAPI m : Misc.getPlayerMarkets(false)) if (CASync.manages(m)) sb.append(m.getId()).append(',');
            CASync.stamp("t5forgingAt", CASync.now());
            if (sb.length() == 0) return;
            q = sb.toString();
        }
        int comma = q.indexOf(',');
        String id = comma < 0 ? q : q.substring(0, comma), rest = comma < 0 ? "" : q.substring(comma + 1);
        MarketAPI m = Global.getSector().getEconomy().getMarket(id);
        if (m != null && m.isPlayerOwned() && CASync.manages(m)) {
            if (CABuild.credits() - FORGING_COST < s.reserve) { CASync.text("t5forgingQueue", q); return; }   // waits for the money
            String did = forgePlanet(m);
            if (did != null) {
                CABudget.pay(s, m.getId(), FORGING_COST, 0f, 0f);
                CALog.did(m.getName() + ": Planet forging: " + did + ", for " + Misc.getDGSCredits(FORGING_COST) + ".", true);
            }
        }
        CASync.text("t5forgingQueue", rest.isEmpty() ? null : rest);
    }

    /** Prepare for removal: the forge's and ascendant's bonuses off and the armada gone. */
    static void removeAll() {
        for (MarketAPI m : Global.getSector().getEconomy().getMarketsCopy()) {
            m.getStats().getDynamic().getMod(Stats.MAX_INDUSTRIES).unmodifyFlat(ASC_MOD);
            m.getUpkeepMult().unmodifyMult(ASC_MOD);
            m.getStability().unmodifyFlat(ASC_DROP_MOD);
            m.getStats().getDynamic().getMod(Stats.PRODUCTION_QUALITY_MOD).unmodifyFlat(FORGE_MOD);
            for (Industry i : m.getIndustries()) i.getSupplyBonusFromOther().unmodifyFlat(FORGE_MOD);
            m.getAccessibilityMod().unmodifyFlat(TRADE_MOD);   // 0.3.61.0
            m.getStats().getDynamic().getMod(Stats.COMBAT_FLEET_SIZE_MULT).unmodifyMult(BASTION_MOD);
            m.getStats().getDynamic().getMod(Stats.GROUND_DEFENSES_MOD).unmodifyMult(BASTION_MOD);
        }
        for (LocationAPI l : Global.getSector().getAllLocations())
            for (CampaignFleetAPI f : new ArrayList<CampaignFleetAPI>(l.getFleets())) if (f.getMemoryWithoutUpdate().getBoolean(ARMADA_MEM)) f.despawn();
        HostileActivityEventIntel ha = CACrisis.event();   // 0.3.16.4: Iron stability's crisis factor
        if (ha != null) ha.removeFactorOfClass(CAIronCrisisFactor.class);
    }
}
