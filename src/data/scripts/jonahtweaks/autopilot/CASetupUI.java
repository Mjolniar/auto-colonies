package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CutStyle;
import com.fs.starfarer.api.ui.LabelAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;

import java.awt.Color;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The settings screen (empire panel, Settings page) and the first-time setup rows.
 * 0.3.0.0 (WS-F1, research 04 sections 3 and 6-7): 20 main rows in 6 groups (Playstyle, Money, Building, Items and people,
 * Security and diplomacy, Interface), a collapsed Advanced group with one subgroup open at a time, and a link to the
 * Factions page. Preset rows (CAPresets) write the old fields; every old field keeps a row in Advanced or a page. Each main
 * row has one gray line of 20 words or fewer; longer explanations are hover text on the row and its line. The gray lines
 * and hover text are in the DESC and HOVER tables, and the screen opens with a 5-line glossary. JTMenuTextCheck checks the
 * row count, the keys and the word budgets; JTPresetsCheck the presets and Reset to recommended.
 */
public class CASetupUI {
    public static final String PREFIX = "ca:set:";
    /** Recommended surplus line: over 3,000,000. */
    static final int REC_SURPLUS = 2;
    /** 0.3.0.0 (WS-F1): the empire panel page the Faction stances link opens (CANav id; the page is CAFactionsPage, WS-F2). */
    public static final String FACTIONS_PAGE = "factions";
    static final float TIP_W = 420f;

    static float round(float v, float step) { return Math.max(step, Math.round(v / step) * step); }

    /**
     * The recommended values (first-time setup, Reset to recommended, fast buildout). 0.3.3.0: a write the mod makes itself
     * (CAModeTable.system), so nothing it changes counts as set by you; callers then apply the empire mode's column.
     */
    public static void applyRecommended(final CASettings s) {
        CAModeTable.system(s, new Runnable() { public void run() { recommended(s); } });
    }

    /**
     * The recommended settings: what a player who only switches colonies to Auto should get. Everything that pays for
     * itself and can't hurt is on; choices that are hard to undo or are really the player's (removing buildings, story
     * points, offense) stay off. Scaled to the empire's income and credits now. Lands every CAPresets row on its
     * recommended value (JTPresetsCheck).
     */
    static void recommended(CASettings s) {
        float net, credits;
        try { net = Math.max(0f, CABudget.netIncome(s)); credits = CABuild.credits(); }
        catch (Throwable t) { net = 0f; credits = 0f; }   // 0.3.3.0: no sector (the migration's baseline offline): the floors below
        // budget: half of net income plus 15% of savings above the reserve each month. A young colony that loses money
        // still gets built (share-of-income alone is 0 then), and spending slows as savings run down.
        s.budgetAuto = true;
        s.budgetPercentMode = true;
        s.budgetPercent = 0.5f;
        s.savingsShare = 0.15f;
        s.pauseOnLoss = false;   // the Automatic budget already tapers; pausing would stop every early colony
        s.reserve = Math.min(500000f, round(Math.max(50000f, credits * 0.25f), 50000f));   // a quarter of what you have, 50k-500k
        s.perProjectCap = Math.min(5000000f, round(Math.max(1000000f, net), 250000f));
        s.projectCapFixed = false;   // 0.3.0.0 (WS-F1 fix, DECISIONS 13): the cap in effect follows net income (CAPresets.projectCap)
        s.newUpkeepCap = round(Math.max(20000f, net * 0.1f), 10000f);   // only used if you switch to Fixed
        s.upkeepCapAuto = true;    // follows net income: 10% of last month's, at least 20,000
        s.upkeepCapChecked = true;
        s.upkeepShare = CATuning.UPKEEP_SHARE;   // 0.3.0.0 (WS-F1): the Spending preset Normal (10%)
        s.surplusLine = REC_SURPLUS;   // credits over 3,000,000 go into one focus world
        s.surplusChecked = true;
        s.surplusTerraform = 0;        // what the focus world leaves of it goes into terraforming, as much output as it buys
        s.noSurplusResearch = false;   // and into more Research Facilities while research left is worth the speed
        s.surplusFocusOnly = false;    // past 10,000,000 over the line, every colony spends it
        s.noWonders = false;           // and builds the Daedalus Array and Bifrost gates once their goods are made
        s.endgameMode = 0;             // from 1,000,000 a month while spending freely, money stops being the goal
        s.endgameNoReplace = false;    // and weak industries make way for production chains, fleets and defense
        // 0.3.0.0 (WS-F1): the money ladder's recommended order and rung modes (Shipyard and Expansion Recommend only, DECISIONS)
        s.richPreset = 0;
        s.rungMode = CASettings.defaultRungs();
        s.shipyardStop = 6;
        s.monthCredits = credits;
        s.feeLevel = CABalance.FEE[CABalance.of(s)];   // 0.3.14.0: Standard on Hard, Low on Normal and Easy
        s.stationLine = "score";
        s.measuredMode = 0;
        s.allowRemovals = false;   // removing buildings is the player's call
        s.storyPointRule = 0;      // story points too
        // items and people: only items you put in Autopilot Storage are used; cores are kept within inspection limits
        s.useAICores = true;
        s.alphaMode = 0;
        s.researchCoresByValue = false;   // Alpha cores halve research buildings' costs: they go there first
        s.projectSupplyMode = 0;   // the goods a special project takes that no colony makes get a producer
        s.coreRisk = 1;           // Never inspected: More where defended only pays if inspections are resisted, which means war with the Hegemony
        s.inspectionMode = 0;      // Advise: resisting turns the Hegemony hostile, so that's your call
        s.disableStabilizers = false;
        s.adminHiring = true;
        s.adminOptimal = true;
        s.disableAmbassadors = false;
        // policies and mod automation: each one only acts when it pays
        s.hazardPayMode = 0;
        s.freePortMode = 0;
        s.hazardPayColonyShare = CATuning.HAZARD_COLONY_SHARE;   // hazard pay where it speeds growth up by at least 25%
        s.hazardPayEmpireShare = CATuning.HAZARD_EMPIRE_SHARE;   // all of it within 30% of empire net income: the more you earn, the more colonies get it
        s.disableEdicts = false;
        s.disableDefenseFleets = false;
        s.warMode = 0;          // protect and strike back: security only, never invasions
        s.warLevel = CAWarPolicy.RETALIATE;   // 0.3.0.0 (WS-E): the War level that matches warMode 0
        s.disableSpecialties = false;
        s.disableVPC = false;
        s.disableForgeVPC = false;
        s.disableShipping = false;
        s.disableRepa = false;
        s.settlementMode = 2;   // Auto: founds RAT's settlement only once a site clears the income threshold
        s.objectiveMode = 0;    // Auto: comm relays, nav buoys and sensor arrays at stable locations (0.2.40.0)
        s.contractMode = 1;     // Auto: only contracts with 15% to spare that beat exporting
        s.researchMode = 1;     // Auto: databank-only techs, ranked by what they unlock
        s.hypershuntMode = 0;
        s.spyMode = 1;          // Defense: one agent on security (Pather cells, rebellions, pirate bases), an idle one of yours or a recruit
        s.spyChecked = true;
        s.spyNoHiring = false;
        s.spyLeaveYours = false;
        s.spyKeep = 0;
        s.autonomyMode = 1;     // Recommend: autonomy is your call; Autopilot only says which colony would help in a money emergency
        s.noScreenButton = false;
        s.screenLog = 0;           // every log entry on screen, as one short line
        s.voice = 0;               // in the machine voice (0.2.41.0)
        s.capitalMode = 0;         // the capital gets your deliveries and, once colonies ramp up, its trade buildings (0.2.42.0)
        s.capitalStart = 0;        // from 100,000 a month of net income
        s.capitalNoGather = false;
        s.capitalNoRoom = false;
        s.noStationPlan = false;   // a station at every colony (0.2.42.0)
        s.noMarketModel = false;   // exports valued by your share of each sector market (0.2.44.0)
        s.noOverLimitFix = false;  // and a colony over its industry limit takes down its weakest industry
        s.noPrune = false;         // and an industry that stopped paying for 30 days (0.2.44.1)
        s.productionDefaults();    // 0.3.2.0: production Light, its floors, taper, diversity and the rest at their defaults
        s.showThinking = false;    // 0.3.2.0: the Log page's Thinking list collapsed
        s.approvalDays = CAApprovalDialog.DEFAULT_DAYS;   // 0.3.3.0: the approval summary every 60 days
        s.buildHints = 0;          // 0.3.3.0: build menu hints at Advisor colonies
        s.hintScoreOnOpen = false;
        // 0.3.9.6 (F2): the one-value settings with a row not set above go to their defaults (each row's recommendation), so
        // Reset to recommended leaves none that differs from its recommendation without a Set by you mark
        CAModeTable.resetDefaults(s);
        // 0.3.14.0: the first setup keeps the Profile picked in the new-game pop-up (CAStoryPrompt); Reset to recommended doesn't
        if (!s.setupDone) {
            int pick = -1;
            try { pick = CASync.num("profilePick") - 1; } catch (Throwable ignored) { }   // no game (offline checks): none
            if (pick >= 0) CAProfile.apply(s, pick);
        }
    }



    /**
     * 0.3.0.0 (WS-F1, research 04 section 5 item 6): the Reset to recommended button. applyRecommended, except that Expansion
     * style, the War level, New colonies (Auto-expansion and its settings, TASC stations), faction stances, the Capital row
     * (the pick, and None), Capital does and the focus world stay as they are. Make room for trade buildings is part of
     * Take down buildings and is reset with it.
     */
    public static void resetToRecommended(CASettings s) {
        // 0.3.3.0: what you set is cleared, then the recommended values and the empire mode's column (CAModeTable.reset);
        // Expansion style, faction stances, the capital pick and the focus world are choices with no default and stay
        CAModeTable.reset(s);
    }

    // ---------------- text (JTMenuTextCheck: a gray line is 20 words or fewer, a paragraph 40 or fewer) ----------------

    /** The gray line under each main row, by row key. */
    static final Map<String, String> DESC = new LinkedHashMap<String, String>();
    /** Hover text by row key: on the row's label and its gray line. */
    static final Map<String, String[]> HOVER = new LinkedHashMap<String, String[]>();
    static {
        DESC.put("balance", "How expensive the autopilot is.");
        DESC.put("profile", "How the empire grows.");
        DESC.put("tech", "Stations and AI cores.");   // 0.3.36.0: 4 words, cut from Take down, Stations and Faction stances (UI word budget)
        DESC.put("p_spend", "Normal allocates 50% of net income and 15% of savings.");
        DESC.put("p_extras", "Governs mod buildings and features.");
        DESC.put("p_newcol", "Idle capital converted into new charters.");
        DESC.put("p_war", "War fleet authority, capped by faction goals.");
        DESC.put("reserve", "Anything below this is retained.");
        DESC.put("surplus", "Credits above this line directed into one focus world.");
        DESC.put("richpreset", "Purchase priority for idle capital.");
        DESC.put("endgame", "Endgame directives begin at this income.");
        DESC.put("p_story", "Story point expenditure ceiling for improvements.");
        DESC.put("sequence", "Your build list: ahead of Autopilot's picks, or in place of them.");
        DESC.put("p_station", "From size 4, upgraded with growth.");
        DESC.put("p_takedown", "Unprofitable industries taken down.");
        DESC.put("p_policy", "Hazard pay, free port and edicts where profitable.");
        DESC.put("p_cores", "AI cores drawn from Autopilot Storage.");
        DESC.put("p_admins", "Administrators hired and placed.");
        DESC.put("capid", "Deliveries and Storage gathered here.");
        DESC.put("empire", "Empire-wide directives follow this setting.");
        DESC.put("spy", "Security and relations, with sabotage on offense.");
        DESC.put("amb", "Ally and Befriend factions served first.");
        DESC.put("stances", "One goal per faction, then agents, ambassadors, ceasefires and war fleets.");
        DESC.put("screenlog", "Short-form notices displayed on screen.");
        // 0.3.16.9: the quick Settings page's own rows (CAQuickSettings)
        DESC.put("fleetlimit", "Over 30 fleets in a system, small neutral fleets go home.");
        DESC.put("logiall", "Every Storage ships everything to the capital weekly, for a fee.");
        DESC.put("techfinds", "Tech-Mining's colony items go to Autopilot Storage.");

        HOVER.put("empire", new String[]{"Off takes no action, Advisor recommends, Approve awaits consent and Auto executes."});
        HOVER.put("profile", new String[]{"Low profile founds no colonies, Normal expands into held systems and High profile expands everywhere it can."});
        HOVER.put("p_spend", new String[]{"Thrifty allocates 30% and 5%, Normal 50% and 15%, Lavish 80% and 30%. The per-project cap is half, all or twice net income. Surplus terraforming requires a 10-year payback on Thrifty."});
        HOVER.put("p_war", new String[]{"Defend sends relief, Retaliate raids attackers and retakes lost colonies, Hold them down raids Hold down and up, Conquer invades and Scorched bombards."});
        // Advanced
        HOVER.put("fees", new String[]{"Applied to remote construction, shipping and orders."});
        HOVER.put("rung", new String[]{"When off, its share passes to the next rung."});
        HOVER.put("warcoal", new String[]{"When off, offensives halt before a coalition forms."});
        // 0.3.1.0: enforcer patrols (CAEnforcers)
        HOVER.put("enf", new String[]{"Colony patrols engage the fleet types set to On.",
                "One charge per fleet your forces defeat. Engaging one yourself incurs the game's penalty."});
        HOVER.put("enfcost", new String[]{"Reputation costs the game's penalty, -3, and nothing for commerce raiders and police.",
                "Credits costs fleet points times Nexerelin's request price, 400 without it, above the reserve."});
        HOVER.put("enfhere", new String[]{"Marked fleets become hostile to you as well."});
        HOVER.put("enfint", new String[]{"Colony patrols in the system are ordered to intercept."});
        HOVER.put("enfdiktat", new String[]{"Colony patrols engage them free of cost."});   // 0.3.8.6: short for the UI word budget
        HOVER.put("crisiskills", new String[]{"Their kills count toward crises like yours."});   // 0.3.9.5 (CAPatrolKills)
    }

    /** The glossary at the top of the Settings page: term, then its line. */
    static final String[][] GLOSSARY = {
            {"Budget", "what Autopilot can spend each month."},
            {"Reserve", "money Autopilot won't touch."},
            {"Surplus", "what's over the surplus line."},
            {"Endgame", "building for production and defense at high income."},
            {"Inspection points", "from AI cores (the Hegemony inspects over the line)."}};
    /** The box on the Settings page for 30 days after a save moves to 0.3.0 (WS-F4). */
    static final String[] WHATS_NEW = {
            "Older settings retained under Advanced.",
            "No administrator value changed.",
            "War level, faction goals, New colonies and What to buy are new."};
    static final float WHATS_NEW_DAYS = 30f;
    static final String SETUP_REST = "Everything else is recommended.";
    static final String RESET_NOTE = "It sets the empire mode's defaults and keeps goals and picks.";
    /** 0.3.9.3: the Reset to recommended button's id; it asks first (CAIntel.doesButtonHaveConfirmDialog). */
    static final String RESET = PREFIX + "recommend:x";

    /** 0.3.9.3: the question above Confirm and Cancel for Reset to recommended. */
    static void confirmPrompt(TooltipMakerAPI t, CASettings s) {
        t.addPara("Reset to recommended clears %s set-by-you marks.", 0f, Misc.getHighlightColor(), String.valueOf(s.playerSet().size()));
    }

    /** The main rows' keys, in menu order (20 with every supported mod; JTMenuTextCheck). */
    static final String[] MAIN_KEYS = {"empire", "balance", "profile", "tech", "p_spend", "p_extras", "p_newcol", "p_war", "reserve", "surplus", "richpreset", "endgame",
            "p_story", "sequence", "p_takedown", "p_policy", "p_cores", "p_admins", "capid", "spy", "amb", "screenlog"};
    /** Preset row keys to their CAPresets row. */
    static final Map<String, String> PRESET_KEYS = new LinkedHashMap<String, String>();
    static {
        PRESET_KEYS.put("p_spend", CAPresets.SPENDING);
        PRESET_KEYS.put("p_extras", CAPresets.EXTRAS);
        PRESET_KEYS.put("p_newcol", CAPresets.NEW_COLONIES);
        PRESET_KEYS.put("p_war", CAPresets.WAR);
        PRESET_KEYS.put("p_story", CAPresets.STORY);
        PRESET_KEYS.put("p_station", CAPresets.STATIONS);
        PRESET_KEYS.put("p_takedown", CAPresets.TAKE_DOWN);
        PRESET_KEYS.put("p_policy", CAPresets.POLICIES);
        PRESET_KEYS.put("p_cores", CAPresets.AI_CORES);
        PRESET_KEYS.put("p_admins", CAPresets.ADMINS);
        PRESET_KEYS.put("p_prod", CAPresets.PRODUCTION);   // 0.3.2.0: in Advanced, Production
    }
    /** Advanced subgroups: id, title. */
    static final String[][] ADVANCED = {
            {"adv_budget", "Budget"}, {"adv_rich", "Surplus and money ladder"}, {"adv_build", "Building"}, {"adv_cores", "AI cores and items"},
            {"adv_policy", "Colony policies"}, {"adv_people", "People and diplomacy"}, {"adv_war", "War"}, {"adv_capital", "Capital and storage"},
            {"adv_extras", "Extras"}, {"adv_expand", "New colonies"}, {"adv_prod", "Production"}, {"adv_ui", "Interface"}};

    // ---------------- groups ----------------

    /** Which groups are open (UI state only, not saved): one main group, or Advanced and one of its subgroups. */
    static final Set<String> open = new HashSet<String>(Arrays.asList("playstyle"));

    /** "budget" is what the first colony's setup page opened before 0.3.0; it opens Playstyle. */
    static boolean isOpen(String id) { return open.contains(id) || ("playstyle".equals(id) && open.contains("budget")); }

    static boolean group(TooltipMakerAPI t, String id, String title, String summary) {
        boolean isOpen = isOpen(id);
        ButtonAPI b = t.addButton((isOpen ? "[-]  " : "[+]  ") + title.toUpperCase(Locale.ROOT), PREFIX + "group:" + id,
                isOpen ? Misc.getHighlightColor() : Misc.getBasePlayerColor(), Misc.getDarkPlayerColor(), Alignment.LMID, CutStyle.TL_BR, 300f, 24f, 10f);
        LabelAPI l = t.addPara(summary.isEmpty() ? "" : Character.toUpperCase(summary.charAt(0)) + summary.substring(1) + ".", Misc.getGrayColor(), 0f);   // 0.3.5.0: a sentence
        l.getPosition().rightOfMid(b, 12f);
        CALog.endRow(t, b);
        return isOpen;
    }

    /** An Advanced subgroup's button, smaller than a group's (one subgroup open at a time). */
    static boolean subgroup(TooltipMakerAPI t, String id, String title) {
        boolean isOpen = open.contains(id);
        t.addButton((isOpen ? "   [-]  " : "   [+]  ") + title.toUpperCase(Locale.ROOT), PREFIX + "group:" + id,
                isOpen ? Misc.getHighlightColor() : Misc.getBasePlayerColor(), Misc.getDarkPlayerColor(), Alignment.LMID, CutStyle.TL_BR, 260f, 20f, 6f);
        return isOpen;
    }

    static String onOff(boolean on) { return on ? "On" : "Off"; }

    static String lower(String v) { return v == null ? "" : v.toLowerCase(Locale.ROOT); }

    static boolean mod(String id) {
        try { return Global.getSettings().getModManager().isModEnabled(id); } catch (Throwable t) { return false; }
    }

    static boolean nex() { return mod(CASpies.MOD); }

    /** Total cost of each colony's next station step under the chosen station line (new station or next upgrade). */
    public static float stationLineItem(CASettings s) {
        float total = 0f;
        String starter = CASettings.stationStarter(s.stationLine);
        if (starter == null) starter = "orbitalstation";
        for (com.fs.starfarer.api.campaign.econ.MarketAPI m : Misc.getPlayerMarkets(false)) {
            try {
                com.fs.starfarer.api.campaign.econ.Industry station = null;
                for (com.fs.starfarer.api.campaign.econ.Industry i : m.getIndustries()) if (i.getSpec().hasTag("station")) station = i;
                String next = station == null ? starter : station.getSpec().getUpgrade();
                if (next == null) continue;
                total += Global.getSettings().getIndustrySpec(next).getNewPluginInstance(m).getBuildCost();
            } catch (Throwable ignored) { }
        }
        return total;
    }

    // ---------------- the Settings page ----------------

    /** 0.3.10.2: the page's width, set by render and renderFirstTime, for row's wrap (CAReset clears it). */
    static float pageWidth = 0f;

    public static void render(TooltipMakerAPI t, CASettings s, float width) {
        pageWidth = width;
        if (CALunaSync.active()) { renderLuna(t, s); return; }   // 0.3.4.0: the settings are in LunaLib's menu
        Color gray = Misc.getGrayColor(), hl = Misc.getHighlightColor();
        marked.clear();
        try { marked.addAll(markedRows(s)); } catch (Throwable e) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "set-by-you markers failed", e); }
        whatsNew(t);
        CASyncPage.settingsRow(t);   // 0.3.6.0: story mode, here while LunaLib is off (LunaLib's menu has it otherwise)
        for (String[] g : GLOSSARY) t.addPara("%s: " + CALog.esc(g[1]), 2f, hl, g[0]);
        boolean nex = nex(), indevo = mod(CAPresets.INDEVO);

        if (group(t, "playstyle", "Playstyle", (s.lowProfile ? "low profile" : "full expansion") + ", "
                + lower(CAPresets.name(s, CAPresets.SPENDING)) + " spending")) {
            row(t, "Empire mode", s.empire().label, null, "empire", true);
            desc(t, "empire");
            row(t, "Balance", CABalance.name(s), null, "balance", true);   // 0.3.14.0
            desc(t, "balance");
            row(t, "Profile", CAProfile.name(s), null, "profile", true);
            desc(t, "profile");
            row(t, "Tech", CATech.label(s), null, "tech", true);   // 0.3.36.0
            desc(t, "tech");
            preset(t, s, "Spending", "p_spend");
            preset(t, s, "Extras", "p_extras");
            newColonies(t, s);
            war(t, s);   // 0.3.13.0: Defend works without Nexerelin (CAOwnWar)
        }
        if (group(t, "money", "Money", "reserve " + Misc.getDGSCredits(s.reserve) + ", surplus " + lower(CASurplus.lineName(s)))) {
            reserve(t, s);
            row(t, "Surplus investment", CASurplus.lineName(s), modeName("surplusLine", CASettings.SURPLUS_NAMES), "surplus", true);
            desc(t, "surplus");
            row(t, "What to buy", CASettings.RICH_PRESET_NAMES[clamp(s.richPreset, CASettings.RICH_PRESET_NAMES.length)],
                    CASettings.RICH_PRESET_NAMES[0], "richpreset", true, richTip());
            desc(t, "richpreset", richTip());
            row(t, "Endgame", CAEndgame.NAMES[clamp(s.endgameMode, CAEndgame.NAMES.length)], modeName("endgameMode", CAEndgame.NAMES), "endgame", true);
            desc(t, "endgame");
            preset(t, s, "Story points", "p_story");
        }
        if (group(t, "building", "Building", lower(CAPresets.name(s, CAPresets.TAKE_DOWN)) + ", policies " + lower(CAPresets.name(s, CAPresets.POLICIES)))) {
            row(t, "Sequence", CASettings.SEQUENCE_NAMES[clamp(s.sequence, 3)], null, "sequence", true);   // 0.3.80.0
            preset(t, s, "Take down buildings", "p_takedown");
            preset(t, s, "Colony policies", "p_policy");
        }
        if (group(t, "people", "Items and people", "cores " + lower(CAPresets.name(s, CAPresets.AI_CORES)) + ", admins " + adminShort(s))) {
            preset(t, s, "AI cores", "p_cores");
            if (CAPresets.match(s, CAPresets.AI_CORES) == CAPresets.CORES_DEFENDED)
                t.addPara("Defended makes the Hegemony hostile.", Misc.getNegativeHighlightColor(), 2f);
            preset(t, s, "Administrators", "p_admins");
            if (CACapital.on(s)) row(t, "Capital", CACapital.name(s), "Autopilot picks", "capid", true);
            else row(t, "Capital", "None", "Autopilot picks", "capid", true);
            desc(t, "capid");
        }
        if (group(t, "security", "Security and diplomacy", (nex ? "agents " + lower(CASettings.SPY_NAMES[clamp(s.spyMode, 3)]) + ", " : "")
                + lower(stanceSummary(s)))) {
            if (nex) {
                row(t, "Agents", CASettings.SPY_NAMES[clamp(s.spyMode, 3)] + (s.spyMode == 2 && s.lowProfile ? " (Low profile: defense only)" : ""),
                        modeName("spyMode", CASettings.SPY_NAMES), "spy", true);
                desc(t, "spy");
            }
            if (indevo) {
                row(t, "Ambassadors", s.disableAmbassadors ? "Off" : "Hire and install", "Hire and install", "amb", true);
                desc(t, "amb");
            }
            stancesLink(t, s);
        }
        if (group(t, "interface", "Interface", "log " + lower(CALog.SCREEN_NAMES[clamp(s.screenLog, 3)]))) {
            row(t, "On-screen log", CALog.SCREEN_NAMES[clamp(s.screenLog, 3)], "Every entry", "screenlog", true);
            desc(t, "screenlog");
        }
        if (group(t, "advanced", "Advanced", "each setting on its own")) {
            // 0.3.1.0: War shows without Nexerelin too (enforcer patrols); its Nexerelin rows stay hidden then
            for (String[] sub : ADVANCED) if (subgroup(t, sub[0], sub[1])) advanced(t, s, sub[0]);
        }
        t.addButton("Reset to recommended", RESET, Misc.getBasePlayerColor(), Misc.getDarkPlayerColor(),
                Alignment.MID, CutStyle.TL_BR, 260f, 24f, 14f);
        t.addPara(RESET_NOTE, gray, 4f);   // 0.3.8.6: no CALog.esc: plain addPara text and highlight values show as is
    }

    /** The Faction stances row: OPEN goes to the War page, or to the Factions page without Nexerelin (0.3.58.0). */
    static void stancesLink(TooltipMakerAPI t, CASettings s) {
        ButtonAPI b = t.addButton("OPEN", CANav.PREFIX + CAFactionsPage.stancePage(), Misc.getBasePlayerColor(), Misc.getDarkPlayerColor(),
                Alignment.MID, CutStyle.TL_BR, 86f, 20f, 4f);
        LabelAPI l = t.addPara("%s: %s.", 0f, Misc.getHighlightColor(), "Faction goals", stanceSummary(s));
        l.getPosition().rightOfMid(b, 12f);
        CALog.endRow(t, b);
        desc(t, "stances");
    }

    /**
     * 0.3.4.0: the Settings page while LunaLib holds the settings (CALunaSync): one line saying where they are, then what
     * LunaLib can't hold because it is global: this save's picks (capital, refit hub, sell hub, offense target) and the
     * faction stances.
     */
    static void renderLuna(TooltipMakerAPI t, CASettings s) {
        CAQuickSettings.render(t, s, pageWidth);   // 0.3.16.9: the quick settings on one screen, this save's picks among them
    }

    /**
     * 0.3.0.0 (WS-F1, DECISIONS 17): the first-time setup's rows: Spending, Extras, New colonies, War (Nexerelin) and the Credit
     * reserve, then one line that everything else is recommended. Expansion style was asked when the first colony was founded.
     */
    public static void renderFirstTime(TooltipMakerAPI t, CASettings s, float width) {
        pageWidth = width;
        preset(t, s, "Spending", "p_spend");
        preset(t, s, "Extras", "p_extras");
        newColonies(t, s);
        war(t, s);   // 0.3.13.0: Defend works without Nexerelin (CAOwnWar)
        reserve(t, s);
        t.addPara(SETUP_REST, Misc.getGrayColor(), 10f);   // 0.3.8.6: shown as is
    }

    /** The box for 30 days after a save moved to 0.3.0 (CAData.migratedAt; new 0.3.0 saves never show it). */
    static void whatsNew(TooltipMakerAPI t) {
        try {
            long at = CAData.get().migratedAt;
            if (at == 0L || Global.getSector().getClock().getElapsedDaysSince(at) >= WHATS_NEW_DAYS) return;
        } catch (Throwable e) { return; }
        CATheme.heading(t, "What's new in 0.3.0", 6f);
        for (String p : WHATS_NEW) t.addPara(p, Misc.getGrayColor(), 4f);   // 0.3.8.6: shown as is
        CATheme.heading(t, "Settings", 10f);
    }

    static void preset(TooltipMakerAPI t, CASettings s, String label, String key) {
        String row = PRESET_KEYS.get(key);
        row(t, label, CAPresets.name(s, row), CAPresets.recName(row), key, true);
        desc(t, key);
    }

    static void newColonies(TooltipMakerAPI t, CASettings s) {
        String v = CAPresets.name(s, CAPresets.NEW_COLONIES);
        int m = CAPresets.match(s, CAPresets.NEW_COLONIES);
        // the money ladder's Expansion rung on Recommend only makes Auto ask first (CAExpansion.mode)
        if (m == 2 && CAExpansion.mode(s.expandMode, CAExpansion.lineIndex(s), s.rungMode(CARich.EXPANSION)) == 1) v += " (asks first: Expansion rung)";
        else if (m > 0 && CAExpansion.mode(s.expandMode, CAExpansion.lineIndex(s), s.rungMode(CARich.EXPANSION)) == 0) v += " (Expansion rung is Off)";
        row(t, "New colonies", v, CAPresets.recName(CAPresets.NEW_COLONIES), "p_newcol", true);
        desc(t, "p_newcol");
    }

    static void war(TooltipMakerAPI t, CASettings s) {
        String v = CAPresets.name(s, CAPresets.WAR);
        if (s.lowProfile && CAWarPolicy.clamp(s.warLevel) > CAWarPolicy.DEFEND) v += " (Low profile: Defend)";
        row(t, "War", v, CAPresets.recName(CAPresets.WAR), "p_war", true);
        desc(t, "p_war");
    }

    static void reserve(TooltipMakerAPI t, CASettings s) {
        row(t, "Credit reserve", Misc.getDGSCredits(s.reserve), "a quarter of your credits, 50,000-500,000", "reserve", false);
        desc(t, "reserve");
    }

    // ---------------- Advanced ----------------

    static void advanced(TooltipMakerAPI t, CASettings s, String id) {
        boolean vok = mod(CAPresets.VOK), indevo = mod(CAPresets.INDEVO), nex = nex();
        String on = "On", off = "Off", yes = "Yes";
        if ("adv_budget".equals(id)) {
            String auto = "Automatic";
            String type = s.budgetAuto ? auto : s.budgetPercentMode ? "Share of net income" : "Fixed amount";
            row(t, "Budget type", type, auto, "type", true);
            if (s.budgetAuto) {
                row(t, "From net income", Math.round(s.budgetPercent * 100f) + "%", "50%", "budget", false);
                row(t, "From savings", Math.round((s.savingsShare > 0f ? s.savingsShare : 0.15f) * 100f) + "% ("
                        + Misc.getDGSCredits(CABudget.fromSavings(s)) + " now)", "15%", "savings", false);
            } else if (s.budgetPercentMode) row(t, "From net income", Math.round(s.budgetPercent * 100f) + "% ("
                    + Misc.getDGSCredits(CABudget.limit(s)) + " now)", null, "budget", false);
            else row(t, "Monthly budget", Misc.getDGSCredits(s.budgetFixed), null, "budget", false);
            // 0.3.0.0 (WS-F1 fix, DECISIONS 13): the per-project cap is Automatic (follows net income and Spending) or Fixed
            row(t, "Per-project cap", s.projectCapFixed ? "Fixed" : auto + " (" + Misc.getDGSCredits(CAPresets.projectCap(s)) + " now)",
                    auto, "captype", true);
            if (s.projectCapFixed) row(t, "Fixed cap", Misc.getDGSCredits(s.perProjectCap), null, "cap", false);
            row(t, "New upkeep per month", s.upkeepCapAuto ? auto + ", " + Math.round(CAPresets.upkeepShare(s) * 100f) + "% ("
                    + Misc.getDGSCredits(CABudget.upkeepCap(s)) + " now)" : "Fixed", auto, "upkeeptype", true);
            if (!s.upkeepCapAuto) row(t, "Fixed upkeep", Misc.getDGSCredits(s.newUpkeepCap), null, "upkeep", false);
            row(t, "Pause on loss", onOff(s.pauseOnLoss), off, "pause", true);
            row(t, "Convenience fees", CASettings.FEE_NAMES[clamp(s.feeLevel, CASettings.FEE_NAMES.length)], CASettings.FEE_NAMES[2], "fees", true);
        } else if ("adv_rich".equals(id)) {
            String every = "Every colony";
            row(t, "Over " + Misc.getDGSCredits(CASurplus.RICH) + " of surplus", s.surplusFocusOnly ? "Focus world only" : every, every, "surplusrich", true);
            if (vok) row(t, "Wonders and gates", onOff(!s.noWonders), on, "wonders", true);
            if (mod("terraformingmadeeasy"))
                row(t, "Surplus terraforming", CASettings.SURPLUS_TF_NAMES[clamp(s.surplusTerraform, 3)], CASettings.SURPLUS_TF_NAMES[0], "surplustf", true);
            if (vok) row(t, "Surplus research", onOff(!s.noSurplusResearch), on, "surplusres", true);
            for (int r = CARich.STOCKPILES; r < CARich.RUNGS.length; r++)
                row(t, CARich.RUNGS[r] + " rung", CASettings.RUNG_MODE_NAMES[clamp(s.rungMode(r), 3)],
                        modeName("rungMode[" + r + "]", CASettings.RUNG_MODE_NAMES), "rung_" + r, true, HOVER.get("rung"));
            row(t, "Shipyard stops at", s.shipyardStop + " unclaimed hulls", "6", "shipyardstop", false);
        } else if ("adv_build".equals(id)) {
            String[] st = stationTip(s);   // 0.3.36.0: Stations moved here; Tech on the main page sets the station line
            row(t, "Stations", CAPresets.name(s, CAPresets.STATIONS), CAPresets.recName(CAPresets.STATIONS), "p_station", true, st);
            desc(t, "p_station", st);
            row(t, "Over-limit fix", onOff(!s.noOverLimitFix), on, "overlimit", true);
            row(t, "Exports valued by market share", onOff(!s.noMarketModel), on, "marketmodel", true);
            row(t, "Take down unpaying industries", onOff(!s.noPrune), on, "prune", true);
            row(t, "Endgame replaces industries", onOff(!s.endgameNoReplace), on, "endgamerep", true);
            row(t, "Allow removals", onOff(s.allowRemovals), off, "removals", true);
            if (s.storyPointRule == 2) row(t, "Story points a month", "" + s.storyPointMonthlyCap, "2", "spcap", false);
        } else if ("adv_cores".equals(id)) {
            row(t, "Use AI cores", onOff(s.useAICores), on, "cores", true);
            row(t, "Alpha cores", CASettings.ALPHA_NAMES[clamp(s.alphaMode, 3)], CASettings.ALPHA_NAMES[0], "alpha", true);
            row(t, "Inspection risk", CASettings.CORE_RISK_NAMES[clamp(s.coreRisk, 4)], CASettings.CORE_RISK_NAMES[1], "corerisk", true);
            row(t, "Hegemony inspections", CASettings.INSPECTION_NAMES[clamp(s.inspectionMode, 3)], CASettings.INSPECTION_NAMES[0], "inspect", true);
            if (vok) {
                row(t, "Alphas in research buildings", s.researchCoresByValue ? "By value" : "First", "First", "researchcores", true);
                row(t, "Research uses colony items", CASettings.RESEARCH_ITEM_NAMES[clamp(s.researchItemMode, 3)], CASettings.RESEARCH_ITEM_NAMES[0], "resitems", true);
            }
        } else if ("adv_policy".equals(id)) {
            String auto = CASettings.POLICY_NAMES[0];
            row(t, "Hazard pay", CASettings.POLICY_NAMES[clamp(s.hazardPayMode, 2)], auto, "hazard", true);
            if (s.hazardPayMode == 0) {
                row(t, "Hazard pay growth threshold", Math.round(s.hazardPayColonyShare * 100f) + "%", "25%", "hpcol", false);
                row(t, "Hazard pay budget", Math.round(s.hazardPayEmpireShare * 100f) + "% of net income", "30%", "hpemp", false);
            }
            row(t, "Free port", CASettings.POLICY_NAMES[clamp(s.freePortMode, 2)], auto, "freeport", true);
            if (indevo) row(t, "Senate edicts", onOff(!s.disableEdicts), on, "edicts", true);
        } else if ("adv_people".equals(id)) {
            row(t, "Administrator hiring", onOff(s.adminHiring), on, "admin", true);
            row(t, "Assign administrators optimally", onOff(s.adminOptimal), on, "adminopt", true);
            if (indevo || nex) {
                row(t, "Among equal goals, first", CASettings.FOCUS_NAMES[clamp(s.ambassadorFocus, 4)], CASettings.FOCUS_NAMES[0], "ambfocus", true);
                row(t, "Stop raising relations at", CASettings.STOP_NAMES[clamp(s.ambassadorStopAt, 4)], CASettings.STOP_NAMES[2], "ambstop", true);
            }
            if (nex) {
                row(t, "Recruit agents", onOff(!s.spyNoHiring), on, "spyhire", true);
                row(t, "Use your agents", onOff(!s.spyLeaveYours), on, "spyyours", true);   // 0.3.65.0
                row(t, "Agents to keep", s.spyKeep == 0 ? "Auto" : "" + s.spyKeep, "Auto", "spykeep", true);
                if (s.spyMode == 2) row(t, "Offense target", spyTargetName(s.spyTarget), spyTargetName(null), "spytarget", true);
                row(t, "Autonomy", CASettings.AUTONOMY_NAMES[clamp(s.autonomyMode, 3)], modeName("autonomyMode", CASettings.AUTONOMY_NAMES), "autonomy", true);
            }
        } else if ("adv_war".equals(id)) {
            row(t, "Emergency defense fleets", onOff(!s.disableDefenseFleets), on, "defense", true);   // 0.3.13.0: own fleets without Nexerelin
            if (nex) {
                row(t, "Retake your lost colonies", onOff(!s.noWarRetake), on, "warretake", true);
                row(t, "Pick a rival for me", onOff(s.warAutoRivals), off, "warrivals", true);
                row(t, "Conquered colonies start in", CASettings.CONQUERED_NAMES[clamp(s.conqueredMode, CASettings.CONQUERED_NAMES.length)],
                        CASettings.CONQUERED_NAMES[0], "warconq", true);
                row(t, "Conquered: Take down buildings", CAConquered.TAKE_DOWN_NAMES[clamp(s.conqTakeDown, CAConquered.TAKE_DOWN_NAMES.length)],
                        CAConquered.TAKE_DOWN_NAMES[0], "conqtd", true);   // 0.3.34.0 (GitHub #2)
                row(t, "Conquered: Policies", CAConquered.POLICY_NAMES[clamp(s.conqPolicies, CAConquered.POLICY_NAMES.length)],
                        CAConquered.POLICY_NAMES[0], "conqpol", true);
                row(t, "Bombardment targets", CASettings.SCORCHED_TARGET_NAMES[clamp(s.scorchedTargets, CASettings.SCORCHED_TARGET_NAMES.length)],
                        CASettings.SCORCHED_TARGET_NAMES[0], "warscorch", true);
                row(t, "Coalition risk allowed", onOff(s.warCoalitionOK), off, "warcoal", true);
            }
            enforcers(t, s, nex);
        } else if ("adv_capital".equals(id)) {
            if (CACapital.on(s)) {
                row(t, "Capital does", CACapital.MODE_NAMES[clamp(s.capitalMode, 2)], modeName("capitalMode", CACapital.MODE_NAMES), "capmode", true);
                if (s.capitalMode == 0) {
                    row(t, "Trade hub starts at", CACapital.START_NAMES[clamp(s.capitalStart, CACapital.START_NAMES.length)], CACapital.START_NAMES[0], "capstart", true);
                    row(t, "Make room for trade buildings", onOff(!s.capitalNoRoom), on, "caproom", true);
                }
                row(t, "Gather Storage at the capital", onOff(!s.capitalNoGather), on, "capgather", true);
            }
            row(t, "Storage logistics", s.logisticsMode == 1 ? "On" : "Off", modeName("logisticsMode", new String[]{"Off", "On"}), "logi", true);
            row(t, "Refit hub", CALogistics.hubName(s.logisticsHub, true), null, "logihub", true);
            row(t, "Sell hub", CALogistics.hubName(s.logisticsSellHub, false), null, "logisell", true);
            row(t, "Ships to the refit hub", s.logisticsShips ? yes : "No", yes, "logiships", true);
            row(t, "Supplies, fuel, crew, marines too", s.logisticsSupplies ? yes : "No", yes, "logigoods", true);
        } else if ("adv_extras".equals(id)) {
            row(t, "Stable locations", CASettings.OBJECTIVE_NAMES[clamp(s.objectiveMode, 3)], modeName("objectiveMode", CASettings.OBJECTIVE_NAMES), "objectives", true);
            if (mod("terraformingmadeeasy") || CATasc.enabled())   // 0.3.84.0
                row(t, "Terraforming", CASettings.TERRAFORM_NAMES[CALimits.terraform()], CASettings.TERRAFORM_NAMES[0], "terraform", true);
            if (CATasc.enabled()) row(t, "Planet type changes", CASettings.TASC_TYPE_NAMES[clamp(s.tascTypes, 3)], CASettings.TASC_TYPE_NAMES[0], "tasctypes", true);
            row(t, "Measured mod buildings", CASettings.MEASURED_NAMES[clamp(s.measuredMode, 3)], CASettings.MEASURED_NAMES[0], "measured", true);
            if (mod(CAPresets.TOT)) row(t, "Trade contracts", CASettings.CONTRACT_NAMES[clamp(s.contractMode, 3)], modeName("contractMode", CASettings.CONTRACT_NAMES), "contract", true);
            if (vok) {
                row(t, "Research", CASettings.CONTRACT_NAMES[clamp(s.researchMode, 3)], modeName("researchMode", CASettings.CONTRACT_NAMES), "research", true);
                row(t, "Special project supply", CASettings.PROJECT_SUPPLY_NAMES[clamp(s.projectSupplyMode, 3)], modeName("projectSupplyMode", CASettings.PROJECT_SUPPLY_NAMES), "projsupply", true);
                row(t, "Megastructures", CASettings.AUGMENT_NAMES[clamp(s.hypershuntMode, 3)], CASettings.AUGMENT_NAMES[0], "hs", true);
            }
            if (mod(CAPresets.RAT)) {
                row(t, "RAT settlement", CASettings.SETTLE_NAMES[clamp(s.settlementMode, 4)], modeName("settlementMode", CASettings.SETTLE_NAMES), "settle", true);
                row(t, "Found when a site earns", Misc.getDGSCredits(s.settlementMinIncome), "20,000", "settleinc", false);
            }
            if (indevo) {
                row(t, "IndEvo specialties", onOff(!s.disableSpecialties), on, "spec", true);
                row(t, "VPC chips", onOff(!s.disableVPC), on, "vpc", true);
                row(t, "Forge may use up chips", s.disableForgeVPC ? "No" : yes, yes, "forge", true);
                row(t, "Courier shipping", onOff(!s.disableShipping), on, "ship", true);
            }
            if (mod(CAPresets.IX)) row(t, "Antimatter Stabilizers", onOff(!s.disableStabilizers), on, "stab", true);
            if (mod(CAVulpoids.MOD)) row(t, "Vulpoid workforces", onOff(!s.noWorkforces), on, "workforces", true);   // 0.3.40.0
            if (mod(CAOddisz.ARSENAL_MOD)) row(t, "Reverse engineering", onOff(!s.disableRepa), on, "repa", true);   // 0.3.11.5
        } else if ("adv_expand".equals(id)) {
            row(t, "Money for new colonies", CASettings.EXPAND_LINE_NAMES[clamp(s.expandLine, CASettings.EXPAND_LINE_NAMES.length)],
                    CASettings.EXPAND_LINE_NAMES[0], "expline", true);
            row(t, "Where", CASettings.EXPAND_SCOPE_NAMES[clamp(s.expandScope, CASettings.EXPAND_SCOPE_NAMES.length)]
                    + (s.lowProfile && s.expandScope > 0 ? " (Low profile: systems you hold)" : ""), CASettings.EXPAND_SCOPE_NAMES[0], "expscope", true);
            row(t, "Goal of a new colony", goalName(s.expandGoal), goalName(0), "expgoal", true);
            if (nex) row(t, "Method", CASettings.EXPAND_METHOD_NAMES[clamp(s.expandMethod, CASettings.EXPAND_METHOD_NAMES.length)],
                    CASettings.EXPAND_METHOD_NAMES[0], "expmethod", true);
            row(t, "Most colonies", CASettings.EXPAND_MAX_NAMES[clamp(s.expandMax, CASettings.EXPAND_MAX_NAMES.length)],
                    CASettings.EXPAND_MAX_NAMES[0], "expmax", true);
            row(t, "Fast buildout", onOff(s.expandBuildout()), on, "expbuildout", true);
            row(t, "Administrator past the limit", onOff(s.expandAdmins()), on, "expadmins", true);
            // 0.3.0.0 (WS-F1 fix): Auto stations only recommend while New colonies on Auto asks first (CAPresets.tascMode)
            if (CATasc.enabled()) row(t, "TASC stations", CASettings.TASC_STATION_NAMES[clamp(s.stationMode, 3)]
                    + (CAPresets.tascMode(s) != clamp(s.stationMode, 3) ? " (recommends: Expansion rung)" : ""), modeName("stationMode", CASettings.TASC_STATION_NAMES), "tascst", true);
        } else if ("adv_prod".equals(id)) {
            production(t, s);
        } else if ("adv_ui".equals(id)) {
            row(t, "Announcement voice", CASettings.VOICE_NAMES[clamp(s.voice, 2)], CASettings.VOICE_NAMES[0], "voice", true);
            row(t, "Button on the colony screen", onOff(!s.noScreenButton), on, "screenbtn", true);
            row(t, "Thinking list", s.showThinking ? "Show" : "Hide", "Hide", "thinking", true);   // 0.3.2.0: the Log page's list
            row(t, "Approval summary", CAApprovalDialog.daysName(s.approvalDays), CAApprovalDialog.daysName(CAApprovalDialog.DEFAULT_DAYS), "approvaldays", true);
            row(t, "Build menu hints", CASettings.HINT_NAMES[clamp(s.buildHints, 3)], CASettings.HINT_NAMES[0], "hints", true);
            row(t, "Score on open", onOff(s.hintScoreOnOpen), off, "hintscore", true);
        }
    }

    /**
     * 0.3.2.0: the Production subgroup: the preset, then each floor, the planner rules, the taper, diversity, goal weights,
     * contracts, parts and the Shipyard rung. Every recommendation is the plan's default (CASettings.productionDefaults).
     */
    static void production(TooltipMakerAPI t, CASettings s) {
        String on = "On", off = "Off";
        row(t, "Production", CAPresets.name(s, CAPresets.PRODUCTION), CAPresets.recName(CAPresets.PRODUCTION), "p_prod", true);
        row(t, "Hull sources", String.valueOf(s.floorHullSources), "1", "fhulls", false);
        row(t, "Hull capacity a month", Misc.getDGSCredits(s.floorCapacity), Misc.getDGSCredits(CATuning.FLOOR_CAPACITY_LIGHT), "fcap", false);
        row(t, "Order goods within", s.floorOrderMonths + " months", CATuning.FLOOR_ORDER_MONTHS + " months", "fmonths", false);
        row(t, "Production quality", String.format(Locale.ROOT, "%.1f", s.floorQuality), "0.8", "fqual", false);
        row(t, "Parts reserve", String.valueOf(s.floorPartsReserve), String.valueOf(CATuning.FLOOR_PARTS_RESERVE), "fparts", false);
        row(t, "Supplies floor", CASettings.FLOOR_GOODS_NAMES[clamp(s.floorSupplies, 3)], CASettings.FLOOR_GOODS_NAMES[1], "fsup", true);
        row(t, "Fuel floor", CASettings.FLOOR_GOODS_NAMES[clamp(s.floorFuel, 3)], CASettings.FLOOR_GOODS_NAMES[1], "ffuel", true);
        row(t, "Floors at Money colonies", onOff(s.floorMoneyGoal), off, "fmoney", true);
        row(t, "Floor builds first", onOff(s.needsFirst), on, "fneeds", true);
        row(t, "Make room", CASettings.MAKE_ROOM_NAMES[clamp(s.makeRoom, 3)], modeName("makeRoom", CASettings.MAKE_ROOM_NAMES), "froom", true);
        row(t, "Money taper", CASettings.TAPER_NAMES[clamp(s.moneyTaper, 3)], CASettings.TAPER_NAMES[1], "ftaper", true);
        if (s.moneyTaper == CATuning.TAPER_GENTLE) {
            row(t, "Taper from", Misc.getDGSCredits(s.taperLow), Misc.getDGSCredits(CATuning.TAPER_LOW), "ftlow", false);
            row(t, "Taper top from", Misc.getDGSCredits(s.taperHigh), Misc.getDGSCredits(CATuning.TAPER_HIGH), "fthigh", false);
        }
        row(t, "Same building copies", s.diversityCopies == 0 ? off : String.valueOf(s.diversityCopies), String.valueOf(CATuning.DIVERSITY_COPIES), "fdivn", false);
        row(t, "Next copy counts", Math.round(s.diversityShare * 100f) + "%", Math.round(CATuning.DIVERSITY_SHARE * 100f) + "%", "fdivd", false);
        row(t, "Goal weights", CASettings.GOAL_WEIGHT_NAMES[clamp(s.goalWeights, 2)], CASettings.GOAL_WEIGHT_NAMES[0], "fweights", true);
        row(t, "Contracts keep floor goods", onOff(s.keepProductionGoods), on, "fkeep", true);
        row(t, "Parts to the capital", onOff(s.partsToCapital), off, "fpartscap", true);
        row(t, "Shipyard from Surplus", onOff(s.shipyardFromSurplus), on, "fshipyard", true);
        row(t, "Value: hull source", Misc.getDGSCredits(s.floorValHull), Misc.getDGSCredits(CATuning.FLOOR_VAL_HULL), "fvhull", false);
        row(t, "Value: capacity credit", String.format(Locale.ROOT, "%.1f", s.floorValCapacity), "0.5", "fvcap", false);
        row(t, "Value: 1.0 quality", Misc.getDGSCredits(s.floorValQuality), Misc.getDGSCredits(CATuning.FLOOR_VAL_QUALITY), "fvqual", false);
        row(t, "Value: a part", Misc.getDGSCredits(s.floorValPart), Misc.getDGSCredits(CATuning.FLOOR_VAL_PART), "fvpart", false);
        row(t, "Value: order goods", "x" + String.format(Locale.ROOT, "%.1f", s.floorValOrders), "x3.0", "fvorder", false);
        row(t, "Value: goods", "x" + String.format(Locale.ROOT, "%.1f", s.floorValGoods), "x2.0", "fvgoods", false);
    }

    /**
     * 0.3.1.0: the enforcer patrol rows (CAEnforcers), at the end of Advanced, War: the switch, then with it On one row per fleet
     * type (Nexerelin police with Nexerelin), the cost, where, the gates (ceasefires with Nexerelin) and intercept orders. Every
     * recommendation is the cautious value, which is also the default.
     */
    static void enforcers(TooltipMakerAPI t, CASettings s, boolean nex) {
        String on = "On", off = "Off";
        row(t, CASettings.CRISIS_KILLS_NAME, onOff(!s.crisisKillsOff), on, "crisiskills", true);   // 0.3.9.5 (CAPatrolKills)
        row(t, CASettings.ENF_DIKTAT_NAME, onOff(s.enfKind(CAEnforcers.DIKTAT)), on, "enfdiktat", true);   // 0.3.8.6: works with Enforcer patrols off
        row(t, "Enforcer patrols", onOff(s.enfOn), off, "enf", true);
        if (!s.enfOn) return;
        for (int k = 0; k < CASettings.ENF_KIND_NAMES.length; k++)
            if (k != CAEnforcers.POLICE || nex) row(t, CASettings.ENF_KIND_NAMES[k], onOff(s.enfKind(k)), off, "enfk_" + k, true);
        row(t, "Enforcer cost", CASettings.ENF_COST_NAMES[clamp(s.enfCost, CASettings.ENF_COST_NAMES.length)], CASettings.ENF_COST_NAMES[0], "enfcost", true);
        row(t, "Enforcer patrols in", CASettings.ENF_WHERE_NAMES[s.enfAllColonies ? 1 : 0], CASettings.ENF_WHERE_NAMES[0], "enfwhere", true);
        row(t, "Skip your commissioner", onOff(!s.enfCommissionOK), on, "enfcomm", true);
        row(t, "Skip allies and League membership", onOff(!s.enfAlliesOK), on, "enfally", true);
        if (nex) row(t, "Skip ceasefires", onOff(!s.enfCeasefireOK), on, "enfcease", true);
        row(t, "Off in Low profile", onOff(!s.enfLowProfileOK), on, "enflow", true);
        row(t, "Attack in your fleet's system", onOff(s.enfNearYouOK), on, "enfhere", true);
        row(t, "Patrols intercept", onOff(s.enfIntercept), off, "enfint", true);
    }

    // ---------------- hover text built from the game's state ----------------

    /** What to buy: each preset's rung order (CARich.ORDERS) and where what's left goes. */
    static String[] richTip() {
        String[] out = new String[CASettings.RICH_PRESET_NAMES.length + 1];
        for (int p = 0; p < CASettings.RICH_PRESET_NAMES.length; p++) {
            StringBuilder b = new StringBuilder(CASettings.RICH_PRESET_NAMES[p]).append(": ");
            int[] order = CARich.order(p);
            for (int i = 0; i < order.length; i++) b.append(i > 0 ? ", " : "").append(CARich.RUNGS[order[i]]);
            int rest = CARich.rest(p);
            b.append(". Left over: ").append(rest >= 0 ? CARich.RUNGS[rest] : "stays in your account").append('.');
            out[p] = b.toString();
        }
        out[out.length - 1] = "Each rung's under Advanced, Surplus and money ladder.";
        return out;
    }

    static String[] stationTip(CASettings s) {
        return new String[]{"Battlestations go up from size 6 and Star Fortresses from 8 (a size sooner at the capital), where they pay.",
                "Next tier everywhere costs about " + Misc.getDGSCredits(stationLineItem(s)) + "."};
    }

    static String goalName(int goal) {
        CAData.Profile[] all = CAData.Profile.values();
        return goal >= 1 && goal <= all.length ? all[goal - 1].label : "Fits its plan";
    }

    static String adminShort(CASettings s) {
        int v = CAPresets.match(s, CAPresets.ADMINS);
        return v == 2 ? "on" : v == 1 ? "place only" : v == 0 ? "off" : "custom";
    }

    /** "2 Friendly, 1 Enemy", or "All Auto". */
    static String stanceSummary(CASettings s) {
        int[] n = new int[CAStance.NAMES.length];
        int set = 0;
        if (s.factionStance != null) for (Integer v : s.factionStance.values()) {
            if (v == null || v == CAStance.AUTO) continue;
            n[CAStance.clamp(v) + 3]++;
            set++;
        }
        if (set == 0) return "All Strike back";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length; i++) if (n[i] > 0) b.append(b.length() > 0 ? ", " : "").append(n[i]).append(' ').append(CAStance.NAMES[i]);
        return b.toString();
    }

    static int clamp(int v, int n) { return Math.max(0, Math.min(n - 1, v)); }

    // ---- offense target (agents): Whoever attacks you (null), a random enemy, or one faction at war with you

    static String spyTargetName(String t) {
        if (t == null || t.isEmpty()) return "Whoever attacks you";
        if ("random".equals(t)) return "A random enemy";
        com.fs.starfarer.api.campaign.FactionAPI f = Global.getSector().getFaction(t);
        return f == null ? "Whoever attacks you" : f.getDisplayName() + (f.isHostileTo("player") ? "" : " (not at war with you: none)");
    }

    /** Cycles Whoever attacks you, A random enemy, then each faction now at war with you (vanilla API only: this loads without Nexerelin). */
    static String nextSpyTarget(String cur) {
        java.util.List<String> order = new java.util.ArrayList<String>();
        order.add(null);
        order.add("random");
        for (com.fs.starfarer.api.campaign.FactionAPI f : Global.getSector().getAllFactions())
            if (!f.isPlayerFaction() && f.isShowInIntelTab() && f.isHostileTo("player")) order.add(f.getId());
        int i = order.indexOf(cur);
        return order.get((i + 1) % order.size());
    }

    // ---------------- 0.3.3.0: mode defaults and the "set by you" marker ----------------

    /** The active empire mode's value of an Empire field, as a name (the row's recommendation), or null. */
    static String modeName(String field, String[] names) {
        try {
            Object v = CAModeTable.value(field, CAData.settings().empire());
            if (!(v instanceof Integer)) return null;
            int i = (Integer) v;
            return i >= 0 && i < names.length ? names[i] : null;
        } catch (Throwable t) { return null; }
    }

    /** The settings row key a button id names, or null (groups and Reset aren't rows). */
    /** 0.3.15.7: a reserve click's change: "-" and "+" move 50,000, "--" and "++" (the main page) 500,000. 0.3.72.3: "---" and "+++" 5,000,000. Pure. */
    static float reserveStep(String op) {
        float step = "---".equals(op) || "+++".equals(op) ? 5000000f : "--".equals(op) || "++".equals(op) ? 500000f : 50000f;
        return op != null && op.startsWith("-") ? -step : step;
    }

    static String rowKey(Object id) {
        if (!(id instanceof String) || !((String) id).startsWith(PREFIX)) return null;
        String k = ((String) id).substring(PREFIX.length()).split(":")[0];
        return k.isEmpty() || "group".equals(k) || "recommend".equals(k) ? null : k;
    }

    /** Main rows that aren't presets, to the field each one sets. */
    static final Map<String, String> ROW_FIELD = new LinkedHashMap<String, String>();
    static {
        String[][] m = {{"surplus", "surplusLine"}, {"richpreset", "richPreset"}, {"endgame", "endgameMode"}, {"spy", "spyMode"},
                {"amb", "disableAmbassadors"}, {"screenlog", "screenLog"}, {"reserve", "reserve"}, {"logi", "logisticsMode"}};
        for (String[] x : m) ROW_FIELD.put(x[0], x[1]);
    }

    /** Rows drawn with "set by you" this draw (render fills it). */
    static final Set<String> marked = new HashSet<String>();

    /** 0.3.9.6 (F6): the value is the recommendation, alone or followed by a note ("15% (120,000 now)", "6 unclaimed hulls"). Pure. */
    static boolean sameAsRec(String value, String rec) {
        if (value == null || rec == null) return false;
        if (value.equalsIgnoreCase(rec)) return true;
        if (value.length() <= rec.length() || !value.regionMatches(true, 0, rec, 0, rec.length())) return false;
        return !Character.isLetterOrDigit(value.charAt(rec.length()));
    }

    /** The rows you set: every row you changed, and every row with a field you set (presets by their fields). */
    static Set<String> markedRows(CASettings s) {
        Set<String> out = new HashSet<String>(s.playerRows());
        Set<String> mine = s.playerSet();
        for (Map.Entry<String, String> e : PRESET_KEYS.entrySet())
            for (String f : CAPresets.fields(e.getValue())) if (mine.contains(f) || (f.equals("rungMode") && hasRung(mine))) out.add(e.getKey());
        for (Map.Entry<String, String> e : ROW_FIELD.entrySet()) if (mine.contains(e.getValue())) out.add(e.getKey());
        for (int r = 0; r < CARich.RUNGS.length; r++) if (mine.contains(CAModeTable.RUNG + "[" + r + "]")) out.add("rung_" + r);
        return out;
    }

    static boolean hasRung(Set<String> mine) {
        for (String f : mine) if (f.startsWith(CAModeTable.RUNG)) return true;
        return false;
    }

    // ---------------- rows ----------------

    /** One compact line: the buttons on the left, then "Label: value.", and "Recommended: X." only when the value differs. 0.3.5.0: sentences. */
    static ButtonAPI row(TooltipMakerAPI t, String label, String value, String rec, String key, boolean toggle) {
        return row(t, label, value, rec, key, toggle, HOVER.get(key));
    }

    static ButtonAPI row(TooltipMakerAPI t, String label, String value, String rec, String key, boolean toggle, String[] tip) {
        Color base = Misc.getBasePlayerColor(), dark = Misc.getDarkPlayerColor();
        ButtonAPI first, last;
        String lock = CASync.rowLock(key, CAData.settings());   // 0.3.6.0 story mode: what the abilities that are off hold back
        boolean held = lock != null && CASync.rowWhole(key);
        if (held) {
            first = last = t.addButton("LOCKED", CASync.PREFIX + "none", Misc.getGrayColor(), dark, Alignment.MID, CutStyle.TL_BR, 86f, 20f, 4f);
        } else if (toggle) {
            first = last = t.addButton("CYCLE", PREFIX + key + ":next", base, dark, Alignment.MID, CutStyle.TL_BR, 86f, 20f, 4f);
        } else {
            first = t.addButton("-", PREFIX + key + ":-", base, dark, Alignment.MID, CutStyle.TL_BR, 40f, 20f, 4f);
            last = t.addButton("+", PREFIX + key + ":+", base, dark, Alignment.MID, CutStyle.TL_BR, 40f, 20f, 0f);
            last.getPosition().rightOfTop(first, 6f);
        }
        // 0.3.0.0 (WS-F1, research 04 section 3): the recommendation shows only when the value differs from it
        boolean showRec = !held && rec != null && !rec.isEmpty() && !sameAsRec(value, rec);   // 0.3.9.6 (F6): a note after the value
        boolean mine = marked.contains(key);   // 0.3.3.0: a row you set keeps its value through empire mode changes
        LabelAPI l = t.addPara("%s: %s." + (showRec ? " Recommended: " + CALog.esc(rec) + "." : "") + (mine ? " Set by you." : "")
                + (lock != null ? " " + CALog.esc(lock) : ""), 0f, Misc.getHighlightColor(),   // story mode: what the abilities that are off hold back
                label, value);
        float extra = CALog.beside(t, last, l, 12f, 86f, pageWidth);   // 0.3.9.10: wraps inside the page (the buttons take 86 either way)
        if (tip != null) t.addTooltipToPrevious(tip(tip), TooltipMakerAPI.TooltipLocation.BELOW);
        CALog.endRow(t, first, extra);
        return first;
    }

    /** The main row's gray line, with the row's hover text. */
    static void desc(TooltipMakerAPI t, String key) { desc(t, key, HOVER.get(key)); }

    static void desc(TooltipMakerAPI t, String key, String[] tip) {
        String d = DESC.get(key);
        if (d == null) return;
        t.addPara(d, Misc.getGrayColor(), 2f);   // 0.3.8.6: shown as is
        if (tip != null) t.addTooltipToPrevious(tip(tip), TooltipMakerAPI.TooltipLocation.BELOW);
    }

    static TooltipMakerAPI.TooltipCreator tip(final String[] lines) { return CATheme.tip(CATheme.hoverLines(lines), TIP_W); }   // 0.3.8.7: CATheme's box

    // ---------------- buttons ----------------

    /**
     * Handles a settings button; returns true if the id was a settings button. Story mode: a click on a row that lands on a
     * value an ability that's off holds back moves on (up to 6 times), what you picked replaces what a hold remembered, and
     * the holds apply (CASync.enforce).
     */
    public static boolean handle(Object id, CASettings s) {
        if (!(id instanceof String) || !((String) id).startsWith(PREFIX)) return false;
        String key = ((String) id).substring(PREFIX.length()).split(":")[0];
        if (key.equals("group")) return handleSetting(id, s);
        int[] before = CASync.snapshot(s);
        boolean heldBefore = CASync.anyLocked(s);
        boolean r = handleSetting(id, s);
        if (!heldBefore && CASync.cycles(key)) for (int guard = 0; guard < 6 && CASync.anyLocked(s); guard++) handleSetting(id, s);
        CASync.forgetChanged(before, s);
        CASync.enforce(s);
        return r;
    }

    static boolean handleSetting(Object id, CASettings s) {
        if (!(id instanceof String) || !((String) id).startsWith(PREFIX)) return false;
        String[] a = ((String) id).substring(PREFIX.length()).split(":");
        String k = a[0], op = a.length > 1 ? a[1] : "next";
        float dir = "-".equals(op) ? -1f : 1f;
        if (k.equals("group")) {
            String g = a.length > 1 ? a[1] : "";
            if (g.startsWith("adv_")) {   // 0.3.0.0 (WS-F1): one Advanced subgroup open at a time, inside Advanced
                boolean was = open.contains(g);
                open.clear();
                open.add("advanced");
                if (!was) open.add(g);
            } else {   // one group open at a time, so the list stays short
                boolean was = isOpen(g);
                open.clear();
                if (!was) open.add(g);
            }
            return true;
        }
        CACache.bump("settings");   // 0.3.0.0 (A4): kept plans, evaluations and build menus are worked out again after a settings change
        if (k.equals("recommend")) resetToRecommended(s);   // 0.3.0.0 (WS-F1): Reset to recommended
        else if (PRESET_KEYS.containsKey(k)) applyPreset(s, PRESET_KEYS.get(k), CAPresets.next(s, PRESET_KEYS.get(k)));
        else if (k.equals("type")) {   // Automatic -> Share of net income -> Fixed amount -> Automatic
            if (s.budgetAuto) { s.budgetAuto = false; s.budgetPercentMode = true; }
            else if (s.budgetPercentMode) s.budgetPercentMode = false;
            else s.budgetAuto = true;
        }
        else if (k.equals("budget")) {
            if (s.budgetAuto || s.budgetPercentMode) s.budgetPercent = Math.max(0.1f, Math.min(1f, s.budgetPercent + 0.1f * dir));
            else s.budgetFixed = Math.max(0f, s.budgetFixed + 250000f * dir);
        }
        else if (k.equals("savings")) s.savingsShare = Math.max(0.05f, Math.min(0.5f, (s.savingsShare > 0f ? s.savingsShare : 0.15f) + 0.05f * dir));
        else if (k.equals("cap")) {   // 0.3.0.0 (WS-F1 fix): a number you set makes the cap Fixed, starting from the cap in effect
            if (!s.projectCapFixed) { s.perProjectCap = CAPresets.projectCap(s); s.projectCapFixed = true; }
            s.perProjectCap = Math.max(250000f, s.perProjectCap + 500000f * dir);
        }
        else if (k.equals("captype")) {   // 0.3.0.0 (WS-F1 fix): Automatic <-> Fixed; Fixed starts from the cap in effect now
            if (!s.projectCapFixed) s.perProjectCap = CAPresets.projectCap(s);
            s.projectCapFixed = !s.projectCapFixed;
        }
        else if (k.equals("reserve")) s.reserve = Math.max(0f, Math.min(CATuning.RESERVE_MAX, s.reserve + reserveStep(op)));   // 0.3.72.3: any amount (0.3.15.4 stopped at 3,000,000)
        else if (k.equals("upkeep")) s.newUpkeepCap = Math.max(0f, s.newUpkeepCap + 10000f * dir);
        else if (k.equals("upkeeptype")) {   // Automatic <-> Fixed; Fixed starts from today's automatic amount, not a stale one
            if (s.upkeepCapAuto) s.newUpkeepCap = round(CABudget.upkeepCap(s), 10000f);
            s.upkeepCapAuto = !s.upkeepCapAuto;
            s.upkeepCapChecked = true;
        }
        else if (k.equals("pause")) s.pauseOnLoss = !s.pauseOnLoss;
        else if (k.equals("surplus")) { s.surplusLine = (Math.max(0, s.surplusLine) + 1) % CASettings.SURPLUS_LINES.length; s.surplusChecked = true; }
        else if (k.equals("surplustf")) { s.surplusTerraform = (Math.max(0, s.surplusTerraform) + 1) % CASettings.SURPLUS_TF_NAMES.length; CATerraSim.reset(); }
        else if (k.equals("fees")) s.feeLevel = (s.feeLevel + 1) % 4;
        else if (k.equals("cores")) s.useAICores = !s.useAICores;
        else if (k.equals("removals")) s.allowRemovals = !s.allowRemovals;
        else if (k.equals("alpha")) s.alphaMode = (Math.max(0, Math.min(2, s.alphaMode)) + 1) % 3;
        else if (k.equals("researchcores")) s.researchCoresByValue = !s.researchCoresByValue;
        else if (k.equals("projsupply")) { s.projectSupplyMode = (Math.max(0, Math.min(2, s.projectSupplyMode)) + 1) % 3; CAProjects.computedAt = -99f; }
        else if (k.equals("surplusres")) s.noSurplusResearch = !s.noSurplusResearch;
        else if (k.equals("surplusrich")) s.surplusFocusOnly = !s.surplusFocusOnly;
        else if (k.equals("wonders")) s.noWonders = !s.noWonders;
        else if (k.equals("endgame")) s.endgameMode = (Math.max(0, Math.min(CAEndgame.NAMES.length - 1, s.endgameMode)) + 1) % CAEndgame.NAMES.length;
        else if (k.equals("endgamerep")) s.endgameNoReplace = !s.endgameNoReplace;
        else if (k.equals("inspect")) s.inspectionMode = (Math.max(0, Math.min(2, s.inspectionMode)) + 1) % 3;
        else if (k.equals("corerisk")) s.coreRisk = (Math.max(0, Math.min(3, s.coreRisk)) + 1) % 4;
        else if (k.equals("spcap")) s.storyPointMonthlyCap = Math.max(0, s.storyPointMonthlyCap + (int) dir);
        else if (k.equals("admin")) s.adminHiring = !s.adminHiring;
        else if (k.equals("adminopt")) s.adminOptimal = !s.adminOptimal;
        else if (k.equals("amb")) s.disableAmbassadors = !s.disableAmbassadors;
        else if (k.equals("vpc")) s.disableVPC = !s.disableVPC;
        else if (k.equals("forge")) s.disableForgeVPC = !s.disableForgeVPC;
        else if (k.equals("edicts")) s.disableEdicts = !s.disableEdicts;
        else if (k.equals("ship")) s.disableShipping = !s.disableShipping;
        else if (k.equals("spec")) s.disableSpecialties = !s.disableSpecialties;
        else if (k.equals("stab")) s.disableStabilizers = !s.disableStabilizers;
        else if (k.equals("workforces")) s.noWorkforces = !s.noWorkforces;   // 0.3.40.0
        else if (k.equals("repa")) s.disableRepa = !s.disableRepa;
        else if (k.equals("defense")) s.disableDefenseFleets = !s.disableDefenseFleets;
        else if (k.equals("war")) s.warLevel = (CAWarPolicy.clamp(s.warLevel) + 1) % CAWarPolicy.LEVEL_NAMES.length;   // 0.3.0.0 (WS-E): War level
        else if (k.equals("warretake")) s.noWarRetake = !s.noWarRetake;
        else if (k.equals("warrivals")) s.warAutoRivals = !s.warAutoRivals;
        else if (k.equals("warconq")) s.conqueredMode = (Math.max(0, Math.min(CASettings.CONQUERED_NAMES.length - 1, s.conqueredMode)) + 1) % CASettings.CONQUERED_NAMES.length;
        else if (k.equals("conqtd")) s.conqTakeDown = (Math.max(0, Math.min(CAConquered.TAKE_DOWN_NAMES.length - 1, s.conqTakeDown)) + 1) % CAConquered.TAKE_DOWN_NAMES.length;   // 0.3.34.0
        else if (k.equals("conqpol")) s.conqPolicies = (Math.max(0, Math.min(CAConquered.POLICY_NAMES.length - 1, s.conqPolicies)) + 1) % CAConquered.POLICY_NAMES.length;
        else if (k.equals("warscorch")) s.scorchedTargets = (Math.max(0, Math.min(CASettings.SCORCHED_TARGET_NAMES.length - 1, s.scorchedTargets)) + 1) % CASettings.SCORCHED_TARGET_NAMES.length;
        else if (k.equals("warcoal")) s.warCoalitionOK = !s.warCoalitionOK;
        // 0.3.1.0: enforcer patrols (CAEnforcers)
        else if (k.equals("enf")) s.enfOn = !s.enfOn;
        else if (k.startsWith("enfk_")) {
            int kind = -1;
            try { kind = Integer.parseInt(k.substring("enfk_".length())); } catch (NumberFormatException ignored) { }
            s.setEnfKind(kind, !s.enfKind(kind));
        }
        else if (k.equals("enfcost")) s.enfCost = (clamp(s.enfCost, CASettings.ENF_COST_NAMES.length) + 1) % CASettings.ENF_COST_NAMES.length;
        else if (k.equals("enfwhere")) s.enfAllColonies = !s.enfAllColonies;
        else if (k.equals("enfcomm")) s.enfCommissionOK = !s.enfCommissionOK;
        else if (k.equals("enfally")) s.enfAlliesOK = !s.enfAlliesOK;
        else if (k.equals("enfcease")) s.enfCeasefireOK = !s.enfCeasefireOK;
        else if (k.equals("enflow")) s.enfLowProfileOK = !s.enfLowProfileOK;
        else if (k.equals("enfhere")) s.enfNearYouOK = !s.enfNearYouOK;
        else if (k.equals("enfint")) s.enfIntercept = !s.enfIntercept;
        else if (k.equals("enfdiktat")) s.enfDiktatOff = !s.enfDiktatOff;   // 0.3.8.6
        else if (k.equals("crisiskills")) s.crisisKillsOff = !s.crisisKillsOff;   // 0.3.9.5
        else if (k.equals("ambfocus")) s.ambassadorFocus = (Math.max(0, Math.min(3, s.ambassadorFocus)) + 1) % 4;
        else if (k.equals("ambstop")) s.ambassadorStopAt = (Math.max(0, Math.min(3, s.ambassadorStopAt)) + 1) % 4;
        // 0.3.8.7: the old stance table's ids and the 0.2.45 station, stationplan and sp rows are gone: no button makes them
        else if (k.equals("hazard")) s.hazardPayMode = s.hazardPayMode == 0 ? 1 : 0;
        else if (k.equals("hpcol")) s.hazardPayColonyShare = Math.max(0.05f, Math.min(1f, s.hazardPayColonyShare + 0.05f * dir));
        else if (k.equals("hpemp")) s.hazardPayEmpireShare = Math.max(0.01f, Math.min(1f, s.hazardPayEmpireShare + 0.01f * dir));
        else if (k.equals("freeport")) s.freePortMode = s.freePortMode == 0 ? 1 : 0;
        else if (k.equals("settle")) s.settlementMode = (Math.max(0, Math.min(3, s.settlementMode)) + 1) % 4;
        else if (k.equals("measured")) s.measuredMode = (Math.max(0, Math.min(2, s.measuredMode)) + 1) % 3;
        else if (k.equals("contract")) s.contractMode = (Math.max(0, Math.min(2, s.contractMode)) + 1) % 3;
        else if (k.equals("hs")) s.hypershuntMode = (Math.max(0, Math.min(2, s.hypershuntMode)) + 1) % 3;
        else if (k.equals("research")) s.researchMode = (Math.max(0, Math.min(2, s.researchMode)) + 1) % 3;
        else if (k.equals("resitems")) { s.researchItemMode = (Math.max(0, Math.min(2, s.researchItemMode)) + 1) % 3; CAResearch.updateItemMode(s); CAResearch.cached = null; }
        else if (k.equals("screenbtn")) s.noScreenButton = !s.noScreenButton;
        else if (k.equals("screenlog")) s.screenLog = (Math.max(0, Math.min(2, s.screenLog)) + 1) % 3;
        else if (k.equals("voice")) s.voice = s.voice == 0 ? 1 : 0;
        else if (k.equals("spy")) s.spyMode = (Math.max(0, Math.min(2, s.spyMode)) + 1) % 3;
        else if (k.equals("spyhire")) s.spyNoHiring = !s.spyNoHiring;
        else if (k.equals("spyyours")) s.spyLeaveYours = !s.spyLeaveYours;
        else if (k.equals("autonomy")) s.autonomyMode = (Math.max(0, Math.min(2, s.autonomyMode)) + 1) % 3;
        else if (k.equals("spykeep")) s.spyKeep = (Math.max(0, Math.min(4, s.spyKeep)) + 1) % 5;
        else if (k.equals("spytarget")) s.spyTarget = nextSpyTarget(s.spyTarget);
        else if (k.equals("logi")) s.logisticsMode = s.logisticsMode == 1 ? 0 : 1;
        else if (k.equals("empire")) {   // 0.3.3.0: Off, Advisor, Approve, Auto; the column goes into every field you never changed
            CAData.Mode[] all = CAData.Mode.values();
            CAModeTable.setEmpire(s, all[(s.empire().ordinal() + 1) % all.length]);
        }
        else if (k.equals("approvaldays")) s.approvalDays = CAApprovalDialog.nextDays(s.approvalDays);
        else if (k.equals("hints")) s.buildHints = (Math.max(0, Math.min(2, s.buildHints)) + 1) % 3;
        else if (k.equals("hintscore")) s.hintScoreOnOpen = !s.hintScoreOnOpen;
        else if (k.equals("objectives")) s.objectiveMode = (Math.max(0, Math.min(2, s.objectiveMode)) + 1) % 3;
        else if (k.equals("terraform")) { s.terraformMode = (CALimits.terraform() + 1) % 3; CATerraSim.reset(); CATasc.forget(); CALimits.changed(); }   // 0.3.84.0
        else if (k.equals("tasctypes")) { s.tascTypes = (clamp(s.tascTypes, 3) + 1) % 3; CATasc.forget(); CALimits.changed(); }
        else if (k.equals("tascst")) s.stationMode = (Math.max(0, Math.min(2, s.stationMode)) + 1) % 3;
        else if (k.equals("logihub")) s.logisticsHub = CALogistics.next(s.logisticsHub);
        else if (k.equals("logisell")) s.logisticsSellHub = CALogistics.next(s.logisticsSellHub);
        else if (k.equals("logiships")) s.logisticsShips = !s.logisticsShips;
        else if (k.equals("logigoods")) s.logisticsSupplies = !s.logisticsSupplies;
        else if (k.equals("logiall")) s.logisticsAll = !s.logisticsAll;   // 0.3.16.9: the quick page's rows
        else if (k.equals("techfinds")) s.techFindsKeep = !s.techFindsKeep;
        else if (k.equals("fleetlimit")) s.noFleetLimit = !s.noFleetLimit;
        else if (k.equals("capid")) {   // 0.3.0.0 (WS-F1): Autopilot picks, each colony, then None (capitalMode 2), then Autopilot picks
            // 0.3.0.0 (WS-F1 fix): leaving None restores the Capital does in effect before it (an older save's None: Deliveries and commerce)
            if (s.capitalMode == 2) { s.capitalMode = s.capitalModeBeforeNone == 1 ? 1 : 0; s.capitalId = null; }
            else {
                String next = CACapital.next(s.capitalId);
                if (next == null) { s.capitalModeBeforeNone = s.capitalMode; s.capitalId = null; s.capitalMode = 2; }
                else { s.capitalId = next; s.capitalAuto = next; }
            }
            CACapital.reset();
        }
        else if (k.equals("capmode")) { if (s.capitalMode != 2) s.capitalMode = s.capitalMode == 0 ? 1 : 0; CACapital.reset(); }   // None is on the Capital row
        else if (k.equals("capstart")) s.capitalStart = (Math.max(0, Math.min(CACapital.START_NAMES.length - 1, s.capitalStart)) + 1) % CACapital.START_NAMES.length;
        else if (k.equals("caproom")) s.capitalNoRoom = !s.capitalNoRoom;
        else if (k.equals("marketmodel")) { s.noMarketModel = !s.noMarketModel; CAMarket.invalidate(); CAAuto.nextPass.clear(); }
        else if (k.equals("overlimit")) s.noOverLimitFix = !s.noOverLimitFix;
        else if (k.equals("prune")) s.noPrune = !s.noPrune;
        else if (k.equals("lowprofile")) CALowProfile.set(s, !s.lowProfile, "Settings");
        else if (k.equals("balance")) CABalance.cycle(s);   // 0.3.14.0
        else if (k.equals("profile")) CAProfile.cycle(s);
        else if (k.equals("tech")) CATech.cycle(s);   // 0.3.36.0
        else if (k.equals("capgather")) s.capitalNoGather = !s.capitalNoGather;
        else if (k.equals("settleinc")) s.settlementMinIncome = Math.max(5000f, s.settlementMinIncome + 5000f * dir);
        // 0.3.0.0 (WS-F1): the 0.3.0 settings that had no row yet (money ladder, Auto-expansion)
        else if (k.equals("richpreset")) s.richPreset = (clamp(s.richPreset, CASettings.RICH_PRESET_NAMES.length) + 1) % CASettings.RICH_PRESET_NAMES.length;
        else if (k.startsWith("rung_")) {
            int r = -1;
            try { r = Integer.parseInt(k.substring("rung_".length())); } catch (NumberFormatException ignored) { }
            if (r > CARich.OBLIGATIONS && r < CARich.RUNGS.length) {
                if (s.rungMode == null || s.rungMode.length < CARich.RUNGS.length) s.fixNulls();
                s.rungMode[r] = (clamp(s.rungMode(r), CASettings.RUNG_MODE_NAMES.length) + 1) % CASettings.RUNG_MODE_NAMES.length;
            }
        }
        else if (k.equals("shipyardstop")) s.shipyardStop = Math.max(1, Math.min(30, s.shipyardStop + (int) dir));
        else if (k.equals("expline")) s.expandLine = (clamp(s.expandLine, CASettings.EXPAND_LINE_NAMES.length) + 1) % CASettings.EXPAND_LINE_NAMES.length;
        else if (k.equals("expscope")) s.expandScope = (clamp(s.expandScope, CASettings.EXPAND_SCOPE_NAMES.length) + 1) % CASettings.EXPAND_SCOPE_NAMES.length;
        else if (k.equals("expgoal")) s.expandGoal = (clamp(s.expandGoal, CAData.Profile.values().length + 1) + 1) % (CAData.Profile.values().length + 1);
        else if (k.equals("expmethod")) s.expandMethod = (clamp(s.expandMethod, CASettings.EXPAND_METHOD_NAMES.length) + 1) % CASettings.EXPAND_METHOD_NAMES.length;
        else if (k.equals("expmax")) s.expandMax = (clamp(s.expandMax, CASettings.EXPAND_MAX_NAMES.length) + 1) % CASettings.EXPAND_MAX_NAMES.length;
        else if (k.equals("expbuildout")) s.noExpandBuildout = !s.noExpandBuildout;
        // 0.3.2.0: production floors (Advanced, Production) and the Thinking list (Advanced, Interface)
        else if (k.equals("fhulls")) s.floorHullSources = Math.max(0, Math.min(3, s.floorHullSources + (int) dir));
        else if (k.equals("fcap")) s.floorCapacity = Math.max(0f, Math.min(1000000f, s.floorCapacity + 50000f * dir));
        else if (k.equals("fmonths")) s.floorOrderMonths = Math.max(3, Math.min(24, s.floorOrderMonths + (int) dir));
        else if (k.equals("fqual")) s.floorQuality = Math.round(Math.max(0.5f, Math.min(1.2f, s.floorQuality + 0.1f * dir)) * 10f) / 10f;
        else if (k.equals("fparts")) s.floorPartsReserve = Math.max(0, Math.min(1000, s.floorPartsReserve + 50 * (int) dir));
        else if (k.equals("fsup")) s.floorSupplies = (clamp(s.floorSupplies, 3) + 1) % 3;
        else if (k.equals("ffuel")) s.floorFuel = (clamp(s.floorFuel, 3) + 1) % 3;
        else if (k.equals("fmoney")) s.floorMoneyGoal = !s.floorMoneyGoal;
        else if (k.equals("fneeds")) s.needsFirst = !s.needsFirst;
        else if (k.equals("sequence")) { s.sequence = (clamp(s.sequence, 3) + 1) % 3; CASequence.changed(); }   // 0.3.80.0
        else if (k.equals("froom")) s.makeRoom = (clamp(s.makeRoom, 3) + 1) % 3;
        else if (k.equals("ftaper")) s.moneyTaper = (clamp(s.moneyTaper, 3) + 1) % 3;
        else if (k.equals("ftlow")) s.taperLow = Math.max(100000f, Math.min(s.taperHigh - 100000f, s.taperLow + 100000f * dir));
        else if (k.equals("fthigh")) s.taperHigh = Math.max(s.taperLow + 100000f, Math.min(10000000f, s.taperHigh + 100000f * dir));
        else if (k.equals("fdivn")) s.diversityCopies = Math.max(0, Math.min(6, s.diversityCopies + (int) dir));
        else if (k.equals("fdivd")) s.diversityShare = Math.round(Math.max(0.5f, Math.min(1f, s.diversityShare + 0.05f * dir)) * 100f) / 100f;
        else if (k.equals("fweights")) s.goalWeights = (clamp(s.goalWeights, 2) + 1) % 2;
        else if (k.equals("fkeep")) s.keepProductionGoods = !s.keepProductionGoods;
        else if (k.equals("fpartscap")) s.partsToCapital = !s.partsToCapital;
        else if (k.equals("fshipyard")) s.shipyardFromSurplus = !s.shipyardFromSurplus;
        else if (k.equals("fvhull")) s.floorValHull = Math.max(0f, s.floorValHull + 10000f * dir);
        else if (k.equals("fvcap")) s.floorValCapacity = Math.round(Math.max(0f, s.floorValCapacity + 0.1f * dir) * 10f) / 10f;
        else if (k.equals("fvqual")) s.floorValQuality = Math.max(0f, s.floorValQuality + 10000f * dir);
        else if (k.equals("fvpart")) s.floorValPart = Math.max(0f, s.floorValPart + 50f * dir);
        else if (k.equals("fvorder")) s.floorValOrders = Math.round(Math.max(0f, s.floorValOrders + 0.5f * dir) * 10f) / 10f;
        else if (k.equals("fvgoods")) s.floorValGoods = Math.round(Math.max(0f, s.floorValGoods + 0.5f * dir) * 10f) / 10f;
        else if (k.equals("thinking")) s.showThinking = !s.showThinking;
        else if (k.equals("expadmins")) s.noExpandAdmins = !s.noExpandAdmins;
        return true;
    }

    /** 0.3.0.0 (WS-F1): a preset row's click: CAPresets writes the fields, then the caches those fields feed are dropped. */
    static void applyPreset(CASettings s, String row, int value) {
        CAPresets.apply(s, row, value);
        if (CAPresets.SPENDING.equals(row)) CATerraSim.reset();                // surplus terraforming may have changed
        else if (CAPresets.EXTRAS.equals(row)) CAProjects.computedAt = -99f;   // special project supply may have changed
    }
}
