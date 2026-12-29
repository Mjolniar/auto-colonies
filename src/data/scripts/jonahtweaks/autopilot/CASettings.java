package data.scripts.jonahtweaks.autopilot;

import java.util.ArrayList;
import java.util.List;

/** Global Colony Autopilot settings and this month's spending. Defaults are the doc's recommendations. */
public class CASettings {
    public boolean setupDone = false;

    // budget
    public boolean budgetPercentMode = true;
    // Automatic budget (recommended): budgetPercent of net income plus savingsShare of the credits above the reserve at the
    // start of the month (monthCredits), so a young colony that loses money still gets built and spending tapers as savings
    // fall. Overrides budgetPercentMode; off in older saves until setup or "Use recommended settings" turns it on.
    public boolean budgetAuto = false;
    public float savingsShare = 0.15f;
    public float monthCredits = -1f;
    public float budgetPercent = 0.5f;
    public float budgetFixed = 1000000f;
    public float perProjectCap = 2000000f;
    public float reserve = 500000f;
    // most of the monthly budget terraforming may use (colony_autopilot.json's terraformShare); fixNulls keeps it within 0-1
    public float terraformShare = 0.4f;
    // 0.3.0.0 (A3, 07 L3): the stability floor the manager never builds below (colony_autopilot.json's minStability). It lived in
    // CAData before 0.3.0; a save from before 0.3.0 loads 0 here and CAData.get() brings that one over, once
    public float minStability = CATuning.MIN_STABILITY;
    public float newUpkeepCap = 50000f;   // the Fixed cap; the Automatic one follows net income (CABudget.upkeepCap)
    // new upkeep cap: Automatic (the Spending preset's share of colony net, CABudget.upkeepCap) unless set to Fixed. upkeepCapChecked
    // is false loading a save from before 0.2.24.0, whose fixed cap (set once at setup) becomes Automatic once
    public boolean upkeepCapAuto = true, upkeepCapChecked = true;
    public boolean pauseOnLoss = true;
    // surplus investment (CASurplus): credits over the line go into one focus world; index into SURPLUS_LINES (0 off).
    // surplusChecked is false loading a save from before 0.2.21.0, which gets the recommended line once.
    public int surplusLine = 2;
    // past CASurplus.RICH over the line every Approve/Auto colony spends from the surplus (false, also older saves); true: the focus world only
    public boolean surplusFocusOnly = false;
    // 0.3.0.0 (A3): richIncomeRef (the old pause's reference, unused since 0.2.34.1) is gone; CAXStream drops it from older saves
    /** 0.3.40.0: false (also older saves): Auto colonies' Vulpoid workforces are assigned (CAVulpoids). */
    public boolean noWorkforces = false;
    public boolean noWonders = false;  // false (also older saves): spending freely builds the Daedalus Array and Bifrost gates (CAWonders)
    /** Announcement voice (0.2.41.0): 0 Machine (default, also older saves), 1 Plain. */
    public int voice = 0;
    public static final String[] VOICE_NAMES = {"Machine", "Plain"};
    public int screenLog = 0;          // log entries on screen: 0 every entry (default, also older saves), 1 important only, 2 off
    public boolean noFleetLimit = false;   // 0.3.16.5: Fleet limit per system (CAFleetLimit) is on by default, also in older saves
    public boolean logisticsAll = false;   // 0.3.16.8: Gather everything at the capital (CALogistics.gatherAll), off by default
    public boolean techFindsKeep = false;   // 0.3.16.7: Tech-Mining's colony items go to Autopilot Storage (CATechMining.Finds) by default, also in older saves
    public boolean surplusChecked = true;
    public String focusId;        // the focus world you picked (null: Autopilot picks)
    public String focusAuto;      // the one Autopilot picked last, kept unless another beats it clearly
    public static final float[] SURPLUS_LINES = {0f, 1000000f, 3000000f, 5000000f, 10000000f};
    public static final String[] SURPLUS_NAMES = {"Off", "Over 1,000,000", "Over 3,000,000", "Over 5,000,000", "Over 10,000,000"};
    // surplus terraforming (CATerraformSurplus, with Terraforming Made Easy): what's left of the surplus goes into terraforming
    // at every Auto colony. 0 Max output (also what older saves load as), 1 Pays back in 10 years, 2 Off
    public int surplusTerraform = 0;
    public static final String[] SURPLUS_TF_NAMES = {"Max output", "Pays back in 10 years", "Off"};
    // surplus research (CASurplusResearch, with Vaults of Knowledge): more Research Facilities from the surplus, up to the 8 VoK
    // counts. False (on) is also what older saves load as
    public boolean noSurplusResearch = false;
    // endgame economy (CAEndgame): 0 from 1M a month (also what older saves load as), 1 from 2M, 2 from 500k, 3 off; names in
    // CAEndgame.NAMES. endgameNoReplace false (default): it may replace industries. The rest is its state: whether it's on,
    // the net income when it started (it keeps a third of it), and the income its changes gave up this month
    public int endgameMode = 0;
    public boolean endgameNoReplace = false;
    public boolean endgameOn = false;
    public float endgameRefNet = 0f, endgameLoss = 0f;

    // services
    public int feeLevel = 2;              // 0 off, 1 low, 2 standard, 3 high
    /** 0.3.14.0: Balance (CABalance): 0 Hard, as every save before it, 1 Normal, 2 Easy. */
    public int balance = 0;
    /** 0.3.36.0: Tech (CATech): 0 Mixed, as every save before it, 1 High tech, 2 Luddic. */
    public int tech = 0;
    /** 0.3.40.0: AI cores were Off when Tech went to Luddic, so leaving Luddic leaves them Off. */
    public boolean techCoresOff = false;
    public String stationLine = "score";  // score, low, mid, high
    public boolean useAICores = false;
    public int alphaMode = 0;             // 0 only where removable (default), 1 anywhere, 2 never
    public boolean researchCoresByValue = false;   // false (default, and older saves): Alpha cores go into research buildings first
    // special project supply (CAProjects, Vaults of Knowledge): 0 Auto (also older saves), 1 Warn only, 2 Off
    public int projectSupplyMode = 0;
    public static final String[] PROJECT_SUPPLY_NAMES = {"Auto", "Warn only", "Off"};
    // 0.3.0.0 (A3): storageCheat (moved to Easy Sector in 0.2.37.0) is gone; CAXStream drops it from older saves
    public int coreRisk = 1;              // 0 more where defenses beat the next inspection, 1 never inspected (default for new saves), 2 no limit, 3 small colonies only
    public int inspectionMode = 0;        // Hegemony inspections of Auto colonies: 0 advise (so older saves load as advise), 1 resist where defended, 2 off
    public boolean allowRemovals = false;
    public int storyPointRule = 0;        // 0 player only, 1 one per colony, 2 monthly cap
    public int storyPointMonthlyCap = 2;
    public boolean adminHiring = false;
    public boolean adminOptimal = true;
    // 0.3.0.0 (A3, 07 L2): adminDelay is gone: nothing read it, and hired administrators and ambassadors always travel
    // CATuning.TRAVEL_DAYS (fair play). CAXStream drops it from older saves
    // ambassadors: focus 0 worst relations, 1 strongest factions, 2 nearest neighbors, 3 priority list only
    public int ambassadorFocus = 0;
    public int ambassadorStopAt = 2;   // index into STOP_NAMES/STOP_VALUES
    public java.util.Map<String, Integer> factionPriority;   // faction id -> 0 ignore, 1 normal (default), 2 high
    public static final String[] FOCUS_NAMES = {"Worst relations first", "Strongest factions", "Nearest neighbors", "Priority list only"};
    public static final String[] STOP_NAMES = {"Welcoming", "Friendly", "Cooperative", "Never stop"};
    public static final float[] STOP_VALUES = {0.25f, 0.5f, 0.75f, 2f};
    public static final String[] PRIORITY_NAMES = {"Ignore", "Normal", "High"};

    /** 0.3.0.0 (WS-E): the ambassador priority from the stance table (CAStance); factionPriority stays so old saves load. */
    public int priorityOf(String factionId) {
        return CAStance.ambassadorPriority(stanceOf(factionId));
    }

    public int hazardPayMode = 0, freePortMode = 0;   // 0 auto, 1 don't touch
    public float hazardPayColonyShare = CATuning.HAZARD_COLONY_SHARE, hazardPayEmpireShare = CATuning.HAZARD_EMPIRE_SHARE;
    public boolean hazardLimitChecked = true;   // false in saves from before 0.2.20.0, whose old 10% default CAPolicies raises once
    public static final String[] POLICY_NAMES = {"Auto", "Don't touch"};
    // Industrial Evolution automation (stored inverted so older saves default to on)
    public boolean disableAmbassadors = false, disableVPC = false, disableForgeVPC = false, disableEdicts = false, disableShipping = false, disableSpecialties = false, disableStabilizers = false, disableDefenseFleets = false;
    /** 0.3.11.5: off stops feeding RePA's Reverse Engineering Storage from your Storage (CARepa). */
    public boolean disableRepa = false;
    // Random Assortment of Things settlement: 0 Advisor (so older saves load as Advisor), 1 Approve, 2 Auto, 3 Off
    public int settlementMode = 0;
    public float settlementMinIncome = 20000f;
    public static final String[] SETTLE_NAMES = {"Advisor", "Approve", "Auto", "Off"};
    // mod buildings scored from probe-colony measurements: 0 build like any other (default), 1 recommend only, 2 ignore
    public int measuredMode = 0;
    public static final String[] MEASURED_NAMES = {"Build when best", "Recommend only", "Ignore"};
    // 0.3.79.0: augmentMode and stationRefit are gone with station refitting; CAXStream drops them from older saves
    public static final String[] AUGMENT_NAMES = {"Follow colony mode", "Recommend only", "Off"};
    /**
     * 0.3.24.0 (plan 2026-11-25, batch 3): Production line (PRODUCTION_LINE_NAMES): colony net a month from which goods your
     * colonies are short of get producers (CANeeds into CAProjects), even ones that don't pay for themselves, and Make room may
     * replace a duplicate industry for them. 0 is From 500,000/month in every save.
     */
    public int productionLine = 0;
    public static final String[] PRODUCTION_LINE_NAMES = {"From 500,000/month", "From 1,000,000/month", "From 2,000,000/month", "From 250,000/month", "Off"};
    public static final float[] PRODUCTION_LINE_NET = {500000f, 1000000f, 2000000f, 250000f, 0f};
    /**
     * 0.3.27.0: Moves on screen (MOVE_LINE_NAMES): 0 Monthly summary (storage logistics and AI core moves go to starsector.log,
     * and one line each at the month's end, CALog.digest), 1 Every move. 0 in every save.
     */
    public int moveLines = 0;
    /**
     * 0.3.28.0 (plan 2026-11-25, batch 5): Special projects (PROJECT_ASK_NAMES): 0 Ask first (CABlackSite proposes a Black Site
     * project and starts its stages once you approve it), 1 Off. 0 in every save.
     */
    public int projectAsks = 0;
    /**
     * 0.3.31.0 (plan 2026-11-25, batch 6): Development plan (DEV_PLAN_NAMES): 0 By plan (an expedition's colony with no
     * farming or mining in its plan starts as a Centralized Urban Core, CADevelopment.atFounding), 1 Off. 0 in every save.
     */
    public int devPlan = 0;
    public static final String[] DEV_PLAN_NAMES = {"By plan", "Off"};
    public static final String[] PROJECT_ASK_NAMES = {"On", "Off"};   // 0.3.71.0: "Ask first" until then; a stored "Ask first" reads as On (index 0)
    public static final String[] MOVE_LINE_NAMES = {"Monthly summary", "Every move"};
    public boolean moveLinesEach() { return moveLines == 1; }
    /** 0.3.24.0: the Production line's colony net a month; 0 Off. */
    public float productionLineNet() { return PRODUCTION_LINE_NET[Math.max(0, Math.min(PRODUCTION_LINE_NET.length - 1, productionLine))]; }
    // Ashes of the Domain trade contracts: 0 Advisor (default), 1 Auto, 2 Off
    public int contractMode = 0;
    public static final String[] CONTRACT_NAMES = {"Advisor", "Auto", "Off"};
    // Ashes of the Domain Coronal Hypershunt range and restoration: same choices as station augments
    public int hypershuntMode = 0;
    // Ashes of the Domain research: 0 Advisor (default), 1 Auto, 2 Off (names as CONTRACT_NAMES)
    public int researchMode = 0;
    // Nexerelin agents (CASpies): 0 off (default), 1 defense, 2 defense and offense; hiring on unless spyNoHiring; agents to keep, 0 = auto
    public int spyMode = 0;
    // 0.2.42.2: false in saves from before it (the field is missing, so it loads false): Agents go to Defense once, since with
    // them off nothing stops a Pather cell. New saves start true and get Defense from the recommended settings
    public boolean spyChecked = true;
    public boolean spyNoHiring = false;
    /** 0.3.65.0: "Use your agents" off: agents you hired yourself are left alone unless you hand one over (on by default). */
    public boolean spyLeaveYours = false;
    public int spyKeep = 0;
    public static final String[] SPY_NAMES = {"Off", "Defense", "Defense and offense"};
    // whom the offense agent sabotages (0.2.37.0): null whoever attacks you, else Nexerelin's pick; "random" a random enemy; or a faction id
    public String spyTarget = null;
    // research spends colony items (CAResearch, Vaults of Knowledge), only while credits are over the surplus line: 0 off
    // (default, also older saves), 1 from storage (Autopilot Storage and colonies' Storage tabs), 2 also out of buildings
    public int researchItemMode = 0;
    public static final String[] RESEARCH_ITEM_NAMES = {"Off", "From storage", "From storage and buildings"};
    // Nexerelin emergency autonomy (CAAutonomy): 0 off (default, so older saves load as off), 1 recommend. Autonomy is your
    // call: 2 (the old Auto) now only recommends too.
    public int autonomyMode = 0;
    public static final String[] AUTONOMY_NAMES = {"Off", "Recommend", "Auto"};
    // war fleets (CAWar, Nexerelin): 0 protect and strike back (default, so older saves get it), 1 protect only, 2 off.
    // The names live here so the settings screen loads without Nexerelin.
    public int warMode = 0;
    public static final String[] WAR_NAMES = {"Protect and strike back", "Protect", "Off"};
    // the Colony Autopilot button on your colony's screen (CAScreenButton); on unless this is set
    public boolean noScreenButton = false;
    // 0.3.0.0 (A3): haFleetCap and nexAttackGap (the Derelict Empire "Attacks on your colonies" settings, in Easy Sector
    // since 0.2.37.0) are gone; CAXStream drops them from older saves

    // this month
    public int month = -1;
    public float spent = 0f, fees = 0f, upkeepAdded = 0f, terraSpent = 0f;
    public float budgetCarry = 0f;   // 0.2.39.0: unspent budget saved up from earlier months (CABudget.rollMonth), up to 6 months' worth
    // 0.2.39.0 storage logistics (CALogistics): 0 off (default), 1 on; refit hub market id (null: the production gathering
    // point), sell hub market id (null: none); ships and supplies/fuel/crew/marines go to the refit hub too
    public int logisticsMode = 0;
    /** Stable locations (0.2.40.0, CAObjectives): 0 Auto (also what older saves get), 1 Recommend only, 2 Off. */
    public int objectiveMode = 0;
    /** Terraforming & Station Construction's stations (0.2.40.1, CATascStations): 0 Recommend only (also older saves), 1 Auto, 2 Off. */
    public int stationMode = 0;
    public static final String[] TASC_STATION_NAMES = {"Recommend only", "Auto", "Off"};
    /** 0.3.84.0 (CALimits): terraforming projects of Terraforming Made Easy and TASC: 0 Auto (also older saves), 1 Ask first, 2 Off. */
    public int terraformMode = 0;
    public static final String[] TERRAFORM_NAMES = {"Auto", "Ask first", "Off"};
    /** 0.3.84.0 (CATasc): TASC projects that turn a planet into another type: 0 Ask first (also older saves), 1 Auto, 2 Never. */
    public int tascTypes = 0;
    public static final String[] TASC_TYPE_NAMES = {"Ask first", "Auto", "Never"};
    public static final String[] OBJECTIVE_NAMES = {"Auto", "Recommend only", "Off"};
    public String logisticsHub, logisticsSellHub;
    // 0.2.42.0 the capital (CACapital): mode 0 deliveries and commerce (default, also older saves), 1 deliveries only, 2 off;
    // when commerce starts (index into CACapital.START_NAMES, 0 recommended); your pick (null: Autopilot's, kept in
    // capitalAuto); the gathering point Autopilot last set, to tell when you moved it yourself; whether the commerce build-up
    // has started; and two inverted switches so older saves get them on: gather Storage there, take down an industry for room
    public int capitalMode = 0, capitalStart = 0;
    public String capitalId, capitalAuto, capitalGatherSet;
    public boolean capitalStarted = false, capitalNoGather = false, capitalNoRoom = false;
    // 0.2.42.0 a station at every colony (CAStations); inverted so older saves get it
    public boolean noStationPlan = false;
    // 0.2.42.0 an Auto colony over its industry limit takes down its weakest industry (CAOverLimit); inverted so older saves get it
    public boolean noOverLimitFix = false;
    // 0.2.43.0 Low profile (CALowProfile): grow while drawing as little attention as possible; off (Full expansion) for older saves,
    // picked when your first colony is founded
    public boolean lowProfile = false;
    // 0.2.44.0 exports valued by what they add to your share of each sector market (CAMarket); inverted so older saves get it
    public boolean noMarketModel = false;
    // 0.2.44.1 an Auto colony takes down an industry that stopped paying for 30 days (CAPrune); inverted so older saves get it
    public boolean noPrune = false;
    public boolean logisticsShips = true, logisticsSupplies = true;
    public int spMonth = 0;   // story points spent this month (counted improvements before 0.2.20.1)
    public float lastNet = 0f;
    public boolean lastNetKnown = false;

    // ---------------- 0.3.0.0 (A0): every new setting of the 0.3.0 workstreams, added at once (plans/cm-3.0 FIELDS.md) ----------------
    // XStream skips constructors, so an older save loads a missing field as 0, false or null: "on by default" switches are
    // inverted (noX), numbers that must not be 0 get their default in fixNulls, and CAMigrate.to3 translates the rest once.
    /** Settings layout version: CAMigrate.SCHEMA (6) for new saves; every save from before 0.3.0 loads 0, so CAMigrate.to3 runs once. 0.3.8.7: corrected. */
    public int settingsVersion = CAMigrate.SCHEMA;
    /** B (hidden): the 0.2.45 build engine instead of the 0.3.0 planner, kept for 0.3.0.x in case the planner misbehaves. */
    public boolean legacyPlanner = false;
    /** B: payback horizon in months; the planner slides it up to CATuning.HORIZON_MAX as money piles up. Older saves: fixNulls. */
    public int horizonMonths = 36;
    /** C: "Surplus: what to buy" preset (index into RICH_PRESET_NAMES), 0 Balanced. */
    public int richPreset = 0;
    public static final String[] RICH_PRESET_NAMES = {"Balanced", "Fleet", "Expansion", "Economy", "Save"};
    /**
     * 0.3.25.0 (plan 2026-11-25, batch 4): Rich cap (RICH_CAP_NAMES): the free cash the money tier Rich needs is 15 months of
     * colony net, at most this (never under the Idle money line). 0 is 30,000,000 in every save.
     */
    public int richCap = 0;
    public static final String[] RICH_CAP_NAMES = {"30,000,000", "50,000,000", "20,000,000", "None"};
    public static final float[] RICH_CAP = {30000000f, 50000000f, 20000000f, Float.MAX_VALUE};
    /** 0.3.25.0: the Rich cap in credits; Float.MAX_VALUE for None. */
    public float richCapCredits() { return RICH_CAP[Math.max(0, Math.min(RICH_CAP.length - 1, richCap))]; }
    /** C: per rung (CARich.RUNGS order): 0 Off, 1 On, 2 Recommend only. Shipyard and Expansion start on Recommend only. */
    public int[] rungMode = defaultRungs();
    public static final String[] RUNG_MODE_NAMES = {"Off", "On", "Recommend only"};
    static final int[] RUNG_DEFAULTS = {1, 1, 1, 1, 2, 2, 1, 1};
    public static int[] defaultRungs() { return RUNG_DEFAULTS.clone(); }
    /** C: the shipyard stops ordering at this many unclaimed hulls it ordered in the capital's Storage (DECISIONS 8). */
    public int shipyardStop = 6;
    /** C: convenience fee on remote ship orders, a share of their price (DECISIONS 9). */
    public float shipyardFee = 0.02f;
    /** C/F: the automatic upkeep cap's share of net income (0.2.24.0's 10%), set by the Spending preset. */
    public float upkeepShare = CATuning.UPKEEP_SHARE;
    /** D: Auto-expansion (EXPAND_NAMES), 0 Off for every save (DECISIONS 5). */
    public int expandMode = 0;
    /** F (WS-F1 fix, DECISIONS 13): true: the per-project cap is the Fixed number in perProjectCap. false: Automatic, it follows net income and Spending (CAPresets.projectCap). A save from before 0.3.0 loads false and CAMigrate.to3 sets true when its cap differs from the Automatic one. A new CASettings is Fixed until first-time setup (CASetupUI.applyRecommended) sets Automatic. */
    public boolean projectCapFixed = true;
    /** F (WS-F1 fix): Capital does (0 or 1) in effect before the Capital row went to None; leaving None restores it. Older saves load 0 (Deliveries and commerce, as 0.2.45.1 left Off). */
    public int capitalModeBeforeNone = 0;
    public static final String[] EXPAND_NAMES = {"Off", "Ask first", "Auto"};
    /** 0.3.19.2: Relocate weak colonies (CARelocate.NAMES), 0 Off for every save. */
    public int abandonMode = 0;
    public static final String[] ABANDON_NAMES = CARelocate.NAMES;
    /** 0.3.20.0: Materials colonies (CAMaterials.NAMES), 0 Off for every save. */
    public int materialsMode = 0;
    public static final String[] MATERIALS_NAMES = CAMaterials.NAMES;
    /** 0.3.80.0: the sequence (CASequence): 0 Off, 1 First (the steps, then Autopilot's own picks), 2 Only. 0 for every save. */
    public int sequence = 0;
    public static final String[] SEQUENCE_NAMES = {"Off", "First", "Only"};
    /** D: indices into the names below; 0 is the recommended choice for each. */
    public int expandLine = 0, expandScope = 0, expandGoal = 0, expandMethod = 0, expandMax = 0;
    public static final String[] EXPAND_LINE_NAMES = {"Money ladder (Idle money and up)", "Over 5,000,000", "Over 25,000,000", "Over 50,000,000"};
    public static final float[] EXPAND_LINES = {0f, 5000000f, 25000000f, 50000000f};   // 0: the money ladder decides (CARich)
    public static final String[] EXPAND_SCOPE_NAMES = {"Systems you hold", "Those first, then nearby systems", "Within 15 ly of the capital", "Anywhere surveyed"};
    public static final String[] EXPAND_METHOD_NAMES = {"Nexerelin colony fleet when possible", "Autopilot crew only"};
    public static final int[] EXPAND_MAX = {0, 5, 10, 15, 20};   // 0: no limit (0.3.80.0); past the colony limit each colony gets a hired administrator
    public static final String[] EXPAND_MAX_NAMES = {"No limit", "5 colonies", "10 colonies", "15 colonies", "20 colonies"};
    /** D: inverted so every save has them on: fast buildout on a new colony, and an administrator hired for it past the limit. */
    public boolean noExpandBuildout = false, noExpandAdmins = false;
    /** D: the first-time Auto-expansion dialog has been shown. */
    public boolean expandConfirmed = false;
    /** E: War level (CAWarPolicy.LEVEL_NAMES), 2 Retaliate = 0.2.45's "Protect and strike back". Older saves: CAMigrate from warMode. */
    public int warLevel = 2;
    public static final String[] WAR_LEVEL_NAMES = CAWarPolicy.LEVEL_NAMES;
    /** E: false in saves from before 0.3.0 (missing field), so CAMigrate sets warLevel from warMode once. */
    public boolean warLevelChecked = true;
    /** E: inverted: retake your own lost colonies at Retaliate and up (DECISIONS 3). CAMigrate turns it off for older saves. */
    public boolean noWarRetake = false;
    /** E: treat the top-threat hostile Auto faction as Rival; a coalition against you is acceptable; saturation bombardment authorized. */
    public boolean warAutoRivals = false, warCoalitionOK = false, warScorchedOK = false;
    /** E: mode a conquered colony gets (CONQUERED_NAMES); what Scorched bombards (SCORCHED_TARGET_NAMES). */
    public int conqueredMode = 0, scorchedTargets = 0;
    /** 0.3.34.0 (GitHub #2): Take down buildings and Colony policies for conquered colonies (CAConquered); 0 = same as other colonies. */
    public int conqTakeDown = 0, conqPolicies = 0;
    public static final String[] CONQUERED_NAMES = {"Auto", "Approve", "Advisor"};
    public static final String[] SCORCHED_TARGET_NAMES = {"Capitals only", "Capitals and small colonies"};
    /** E: faction id -> stance (CAStance, -3 Ally .. +3 Destroy). A missing entry is Auto (0). Older saves: CAMigrate from factionPriority. */
    public java.util.Map<String, Integer> factionStance;

    public java.util.Map<String, Integer> factionStance() {
        if (factionStance == null) factionStance = new java.util.HashMap<String, Integer>();
        return factionStance;
    }

    /** A faction's stance, Auto (0) when none is set. */
    public int stanceOf(String factionId) {
        if (factionStance == null || factionId == null) return 0;
        Integer v = factionStance.get(factionId);
        return v == null ? 0 : v;
    }

    // ---------------- 0.3.1.0: enforcer patrols (CAEnforcers) ----------------
    // Every field loads as 0 or false from an older save, and 0 or false is the cautious choice for each: the feature off,
    // every fleet type off, cost Reputation, every gate on (the ...OK fields are inverted), Auto colonies' systems only,
    // no intercept orders, nothing owed.
    /** 0.3.1.0: master switch. */
    public boolean enfOn = false;
    /** 0.3.1.0: one switch per fleet type (CAEnforcers kind order, ENF_KIND_NAMES). */
    public boolean enfInvestigators = false, enfInspections = false, enfLeague = false, enfProtectors = false, enfRaiders = false, enfPolice = false;
    /** 0.3.1.0: cost mode, index into ENF_COST_NAMES; 0 Reputation. */
    public int enfCost = 0;
    public static final String[] ENF_COST_NAMES = {"Reputation", "Credits", "Both", "None"};
    public static final int ENF_REP = 0, ENF_CREDITS = 1, ENF_BOTH = 2, ENF_NONE = 3;
    /** 0.3.1.0: fleet types, CAEnforcers kind order. Police is Nexerelin's. */
    public static final String[] ENF_KIND_NAMES = {"Hegemony investigators", "Hegemony AI inspections", "Persean League enforcers",
            "Luddic sacred protectors", "Tri-Tachyon commerce raiders", "Nexerelin police"};
    /** 0.3.1.0: gates, inverted so false keeps the gate on: your commissioner, allies, ceasefires, Low profile, your fleet's system. */
    /** 0.3.6.6: enfNearYouOK is true by default (patrols attack while your fleet is in the system); CAMigrate.to6 sets it once in older saves. */
    public boolean enfCommissionOK = false, enfAlliesOK = false, enfCeasefireOK = false, enfLowProfileOK = false, enfNearYouOK = true;
    /** 0.3.1.0: false: systems with Auto colonies only; true: systems with any colony of yours. */
    public boolean enfAllColonies = false;
    /** 0.3.1.0: colony patrols in the system get an intercept order. */
    public boolean enfIntercept = false;
    /** 0.3.1.0: credits owed for defeated fleets that could not be paid above the reserve; paid first, no new attacks until then. */
    public float enfOwed = 0f;
    /**
     * 0.3.8.6: colony patrols attack Sindrian Diktat raiders (CAEnforcers.DIKTAT) unless this is true. Inverted, so the
     * default and an older save (false) have it on. It works with Enforcer patrols off.
     */
    public boolean enfDiktatOff = false;
    public static final String ENF_DIKTAT_NAME = "Sindrian Diktat raiders";
    /**
     * 0.3.9.5: kills by Auto colony patrols and stations count toward the colony crisis and Tri-Tachyon commerce raiding
     * (CAPatrolKills) unless this is true. Inverted, so the default and an older save (false) have it on.
     */
    public boolean crisisKillsOff = false;
    public static final String CRISIS_KILLS_NAME = "Patrol kills count for crises";
    public static final String[] ENF_WHERE_NAMES = {"Systems with Auto colonies", "Systems with any colony"};

    /** 0.3.1.0: whether one fleet type is on (CAEnforcers kind index); false for an unknown index. */
    public boolean enfKind(int kind) {
        switch (kind) {
            case 0: return enfInvestigators;
            case 1: return enfInspections;
            case 2: return enfLeague;
            case 3: return enfProtectors;
            case 4: return enfRaiders;
            case 5: return enfPolice;
            case 6: return !enfDiktatOff;   // 0.3.8.6: Sindrian Diktat raiders, on by default
            default: return false;
        }
    }

    /** 0.3.1.0: sets one fleet type on or off (CAEnforcers kind index). */
    public void setEnfKind(int kind, boolean on) {
        switch (kind) {
            case 0: enfInvestigators = on; break;
            case 1: enfInspections = on; break;
            case 2: enfLeague = on; break;
            case 3: enfProtectors = on; break;
            case 4: enfRaiders = on; break;
            case 5: enfPolice = on; break;
            case 6: enfDiktatOff = !on; break;   // 0.3.8.6
            default: break;
        }
    }

    // ---------------- 0.3.2.0: production priorities (CAFloors, CAMoneyCurve, diversity) ----------------
    // An older save loads every field below as 0, false or null. productionChecked is false then, and fixNulls fills them
    // with productionDefaults() once (CAMigrate.to4 logs it). A field you set later is never filled again.
    /** 0.3.2.0: the production fields below hold a value you or the defaults set (false: an older save, filled by fixNulls). */
    public boolean productionChecked = true;
    /** 0.3.2.0: Production preset: CATuning.PROD_OFF (the 0.3.1.0 picks), PROD_LIGHT (default), PROD_FULL. */
    public int productionMode = CATuning.PROD_LIGHT;
    public static final String[] PRODUCTION_NAMES = {"Off", "Light", "Full"};
    /** 0.3.2.0: floor 1, ship producers wanted (0 to 3); floor 2, capacity a month; floor 3, months for AoTD order goods. */
    public int floorHullSources = CATuning.FLOOR_HULLS_LIGHT;
    public float floorCapacity = CATuning.FLOOR_CAPACITY_LIGHT;
    public int floorOrderMonths = CATuning.FLOOR_ORDER_MONTHS;
    /** 0.3.2.0: floor 4, production quality; floor 6, parts kept on top of the fleet's repair need. */
    public float floorQuality = CATuning.FLOOR_QUALITY_LIGHT;
    public int floorPartsReserve = CATuning.FLOOR_PARTS_RESERVE;
    /** 0.3.2.0: floors 7 and 8 (FLOOR_GOODS_NAMES). */
    public int floorSupplies = CATuning.FLOOR_GOODS_SHORTAGE, floorFuel = CATuning.FLOOR_GOODS_SHORTAGE;
    public static final String[] FLOOR_GOODS_NAMES = {"Off", "No shortage", "Fleet use"};
    /** 0.3.2.0: floors also apply at Money-goal colonies (off by default). */
    public boolean floorMoneyGoal = false;
    /** 0.3.2.0: floor values a month (CATuning.FLOOR_VAL_*): hull source, per capacity credit, per 1.0 quality, per part, order factor, goods factor. */
    public float floorValHull = CATuning.FLOOR_VAL_HULL, floorValCapacity = CATuning.FLOOR_VAL_CAPACITY, floorValQuality = CATuning.FLOOR_VAL_QUALITY,
            floorValPart = CATuning.FLOOR_VAL_PART, floorValOrders = CATuning.FLOOR_VAL_ORDERS, floorValGoods = CATuning.FLOOR_VAL_GOODS;
    /** 0.3.2.0: floor actions rank ahead of other actions in the planner. */
    public boolean needsFirst = true;
    /** 0.3.2.0: a floor producer may replace the weakest income industry: CATuning.MAKE_ROOM_OFF, MAKE_ROOM_ASK (default), MAKE_ROOM_AUTO. */
    public int makeRoom = CATuning.MAKE_ROOM_ASK;
    public static final String[] MAKE_ROOM_NAMES = {"Off", "Ask first", "Auto"};
    /** 0.3.2.0: money taper (CATuning.TAPER_*): Off, Gentle (default), Strong; its two lines for Gentle. */
    public int moneyTaper = CATuning.TAPER_GENTLE;
    public static final String[] TAPER_NAMES = {"Off", "Gentle", "Strong"};
    public float taperLow = CATuning.TAPER_LOW, taperHigh = CATuning.TAPER_HIGH;
    /** 0.3.2.0: diversity: copies of a building family before the next counts less (0: off), and that share per extra copy. */
    public int diversityCopies = CATuning.DIVERSITY_COPIES;
    public float diversityShare = CATuning.DIVERSITY_SHARE;
    /** 0.3.2.0: goal weights: 0 the 0.3.2 table (default), 1 the 0.3.0 table. */
    public int goalWeights = 0;
    public static final String[] GOAL_WEIGHT_NAMES = {"0.3.2 table", "0.3.0 table"};
    /** 0.3.2.0: trade contracts leave floor goods alone while their floor is open (CAContracts). */
    public boolean keepProductionGoods = true;
    /** 0.3.2.0: storage logistics brings Domain-grade Parts from Local Resources to the capital's Storage weekly (off by default). */
    public boolean partsToCapital = false;
    /** 0.3.2.0: the Shipyard rung opens at Surplus (else Idle money) while production floors are on. */
    public boolean shipyardFromSurplus = true;
    /** 0.3.2.0: the Log page shows its Thinking list (CAData.thinkingShown before 0.3.2.0; CAMigrate.to4 copies it). */
    public boolean showThinking = false;

    // ---------------- 0.3.3.0: modes rework (plans/2026-11-13-modes-rework.md) ----------------
    // An older save loads these as null or 0: CAMigrate.to5 sets empireMode and playerSet; fixNulls gives approvalDays 60.
    /** 0.3.3.0: days between approval summaries (CAApprovalDialog); -1 Off. 0 (an older save) reads as 60. */
    public int approvalDays = 60;
    /** 0.3.3.0: build menu hints (CABuildHints): 0 Advisor colonies, 1 every colony not Off, 2 Off. */
    public int buildHints = 0;
    public static final String[] HINT_NAMES = {"Advisor colonies", "Every colony not Off", "Off"};
    /** 0.3.3.0: score an out-of-date colony once a day when its build menu opens (off by default). */
    public boolean hintScoreOnOpen = false;
    /** 0.3.3.0: the mode empire-wide settings follow (CAModeTable). New saves Advisor; older saves CAMigrate.to5. */
    public CAData.Mode empireMode = CAData.Mode.ADVISOR;
    /** 0.3.3.0: fields you changed (CAModeTable.track); they keep their value through empire mode changes. Reset clears it. */
    public java.util.Set<String> playerSet = new java.util.HashSet<String>();
    /** 0.3.3.0: settings rows you changed, for the "set by you" marker. */
    public java.util.Set<String> playerRows = new java.util.HashSet<String>();

    public java.util.Set<String> playerSet() { if (playerSet == null) playerSet = new java.util.HashSet<String>(); return playerSet; }
    public java.util.Set<String> playerRows() { if (playerRows == null) playerRows = new java.util.HashSet<String>(); return playerRows; }
    /** The empire mode, Advisor when none is set yet. */
    public CAData.Mode empire() { return empireMode == null ? CAData.Mode.ADVISOR : empireMode; }

    /** 0.3.2.0: every production field at its default (the Light preset). Reset to recommended and older saves use it. */
    public void productionDefaults() {
        productionMode = CATuning.PROD_LIGHT;
        floorHullSources = CATuning.FLOOR_HULLS_LIGHT;
        floorCapacity = CATuning.FLOOR_CAPACITY_LIGHT;
        floorOrderMonths = CATuning.FLOOR_ORDER_MONTHS;
        floorQuality = CATuning.FLOOR_QUALITY_LIGHT;
        floorPartsReserve = CATuning.FLOOR_PARTS_RESERVE;
        floorSupplies = CATuning.FLOOR_GOODS_SHORTAGE;
        floorFuel = CATuning.FLOOR_GOODS_SHORTAGE;
        floorMoneyGoal = false;
        floorValHull = CATuning.FLOOR_VAL_HULL; floorValCapacity = CATuning.FLOOR_VAL_CAPACITY; floorValQuality = CATuning.FLOOR_VAL_QUALITY;
        floorValPart = CATuning.FLOOR_VAL_PART; floorValOrders = CATuning.FLOOR_VAL_ORDERS; floorValGoods = CATuning.FLOOR_VAL_GOODS;
        needsFirst = true;
        makeRoom = CATuning.MAKE_ROOM_ASK;
        moneyTaper = CATuning.TAPER_GENTLE;
        taperLow = CATuning.TAPER_LOW; taperHigh = CATuning.TAPER_HIGH;
        diversityCopies = CATuning.DIVERSITY_COPIES;
        diversityShare = CATuning.DIVERSITY_SHARE;
        goalWeights = 0;
        keepProductionGoods = true;
        partsToCapital = false;
        shipyardFromSurplus = true;
        productionChecked = true;
    }

    /** 0.3.2.0: production floors and the rest of the 0.3.2.0 production rules are on (not the Off preset). */
    public boolean productionOn() { return productionMode == CATuning.PROD_LIGHT || productionMode == CATuning.PROD_FULL; }

    public boolean expandBuildout() { return !noExpandBuildout; }
    public boolean expandAdmins() { return !noExpandAdmins; }
    public boolean warRetake() { return !noWarRetake; }

    /** A rung's mode (RUNG_MODE_NAMES); the default when the saved list is shorter. */
    public int rungMode(int rung) {
        if (rung < 0 || rung >= RUNG_DEFAULTS.length) return 0;
        return rungMode != null && rung < rungMode.length ? rungMode[rung] : RUNG_DEFAULTS[rung];
    }

    public List<String> log = new ArrayList<String>();

    public static final String[] FEE_NAMES = {"Off", "Low", "Standard", "High"};
    public static final float[] FEE_MULT = {0f, 0.5f, 1f, 2f};
    public static final String[] SP_NAMES = {"Player only", "One per colony", "Monthly cap"};
    public static final String[] ALPHA_NAMES = {"Only where removable", "Anywhere", "Never"};
    public static final String[] CORE_RISK_NAMES = {"More where defended", "Never inspected", "No limit", "Small colonies only"};
    public static final String[] INSPECTION_NAMES = {"Advise", "Resist where defended", "Off"};
    public static final String[] STATION_IDS = {"score", "low", "mid", "high", "imperium", "diable", "roider", "phaselab"};
    public static final String[] STATION_NAMES = {"Pick by score", "Low tech", "Midline", "High tech", "Imperium", "Diable Avionics", "Roider Union", "Phase Lab"};
    /** The first station of each line; a line whose station the game doesn't have (its mod is off) isn't offered and counts as Pick by score. */
    public static final String[] STATION_STARTERS = {null, "orbitalstation", "orbitalstation_mid", "orbitalstation_high", "ii_orbitalstation",
            "diableavionics_orbitalstation", "roider_orbitalstation",   // 0.3.6.3: Diable Avionics and Roider Union
            "dpl_orbitalstation"};   // 0.3.40.0: Domain Phase Lab (buildable after its deal with Ross Higgs)

    /** The station the line starts with, or null for Pick by score (also when that station's mod isn't enabled). */
    public static String stationStarter(String line) {
        for (int i = 0; i < STATION_IDS.length; i++) {
            if (!STATION_IDS[i].equals(line) || STATION_STARTERS[i] == null) continue;
            try { if (com.fs.starfarer.api.Global.getSettings().getIndustrySpec(STATION_STARTERS[i]) != null) return STATION_STARTERS[i]; }
            catch (Throwable ignored) { }
        }
        return null;
    }

    void fixNulls() {
        if (log == null) log = new ArrayList<String>();
        if (stationLine == null) stationLine = "score";
        if (hazardPayColonyShare <= 0f) hazardPayColonyShare = CATuning.HAZARD_COLONY_SHARE;   // older saves load these as 0
        if (hazardPayEmpireShare <= 0f) hazardPayEmpireShare = CATuning.HAZARD_EMPIRE_SHARE;
        if (settlementMinIncome <= 0f) settlementMinIncome = 20000f;
        if (reserve > CATuning.RESERVE_MAX) reserve = CATuning.RESERVE_MAX;   // 0.3.15.4: the cap, also for older saves
        if (reserve < 0f || Float.isNaN(reserve)) reserve = 0f;   // 0.3.85.0 (H045): a hand-edited config file
        // 0.3.0.0 (A3, 07 L3): the floor is never 0 (as CAData's was: 0 meant the default), and terraforming never gets more than
        // the whole budget or less than none (a broken json value can only make it spend less, never more)
        if (!(minStability > 0f)) minStability = CATuning.MIN_STABILITY;
        if (!(terraformShare >= 0f)) terraformShare = 0f;
        if (terraformShare > 1f) terraformShare = 1f;
        // 0.3.0.0: new numbers older saves load as 0 (and a rung list from before a rung was added) get their defaults
        if (horizonMonths <= 0) horizonMonths = 36;
        if (shipyardStop <= 0) shipyardStop = 6;
        if (shipyardFee <= 0f) shipyardFee = 0.02f;
        if (upkeepShare <= 0f) upkeepShare = CATuning.UPKEEP_SHARE;
        if (rungMode == null || rungMode.length < RUNG_DEFAULTS.length) {
            int[] r = defaultRungs();
            if (rungMode != null) System.arraycopy(rungMode, 0, r, 0, rungMode.length);
            rungMode = r;
        }
        // 0.3.1.0: a cost mode out of range reads as Reputation; owed credits are never below 0 or NaN
        if (enfCost < 0 || enfCost >= ENF_COST_NAMES.length) enfCost = ENF_REP;
        if (!(enfOwed > 0f)) enfOwed = 0f;
        // 0.3.2.0: an older save loads the production fields as 0 and productionChecked false: the defaults (Light), once
        if (!productionChecked) { productionDefaults(); productionFilled = true; }
        // 0.3.2.0: values out of range (a broken settings file) read as the nearest allowed one
        if (productionMode < CATuning.PROD_OFF || productionMode > CATuning.PROD_FULL) productionMode = CATuning.PROD_LIGHT;
        floorHullSources = Math.max(0, Math.min(3, floorHullSources));
        if (!(floorCapacity >= 0f)) floorCapacity = CATuning.FLOOR_CAPACITY_LIGHT;
        floorOrderMonths = Math.max(3, Math.min(24, floorOrderMonths));
        if (!(floorQuality >= 0.5f) || floorQuality > 1.2f) floorQuality = CATuning.FLOOR_QUALITY_LIGHT;
        floorPartsReserve = Math.max(0, Math.min(1000, floorPartsReserve));
        if (floorSupplies < 0 || floorSupplies > 2) floorSupplies = CATuning.FLOOR_GOODS_SHORTAGE;
        if (floorFuel < 0 || floorFuel > 2) floorFuel = CATuning.FLOOR_GOODS_SHORTAGE;
        if (makeRoom < 0 || makeRoom > 2) makeRoom = CATuning.MAKE_ROOM_ASK;
        if (moneyTaper < 0 || moneyTaper > 2) moneyTaper = CATuning.TAPER_GENTLE;
        if (!(taperLow > 0f)) taperLow = CATuning.TAPER_LOW;
        if (!(taperHigh > taperLow)) taperHigh = Math.max(taperLow + 1f, CATuning.TAPER_HIGH);
        diversityCopies = Math.max(0, Math.min(6, diversityCopies));
        if (!(diversityShare >= 0.5f) || diversityShare > 1f) diversityShare = CATuning.DIVERSITY_SHARE;
        if (goalWeights < 0 || goalWeights > 1) goalWeights = 0;
        if (!(floorValHull >= 0f)) floorValHull = CATuning.FLOOR_VAL_HULL;
        if (!(floorValCapacity >= 0f)) floorValCapacity = CATuning.FLOOR_VAL_CAPACITY;
        if (!(floorValQuality >= 0f)) floorValQuality = CATuning.FLOOR_VAL_QUALITY;
        if (!(floorValPart >= 0f)) floorValPart = CATuning.FLOOR_VAL_PART;
        if (!(floorValOrders >= 0f)) floorValOrders = CATuning.FLOOR_VAL_ORDERS;
        if (!(floorValGoods >= 0f)) floorValGoods = CATuning.FLOOR_VAL_GOODS;
        // 0.3.3.0: an older save loads approvalDays 0: the default; -1 is Off; never over a year
        if (approvalDays == 0) approvalDays = CAApprovalDialog.DEFAULT_DAYS;
        if (approvalDays < 0) approvalDays = -1;
        if (approvalDays > 365) approvalDays = 365;
        if (buildHints < 0 || buildHints > 2) buildHints = 0;
    }

    /** 0.3.2.0: fixNulls filled the production fields this session (an older save); CAMigrate.to4 logs it once. Not saved. */
    transient boolean productionFilled;
}
