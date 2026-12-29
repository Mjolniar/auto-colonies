package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.CargoStackAPI;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.SpecialItemData;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.econ.MarketConditionAPI;
import com.fs.starfarer.api.campaign.econ.SubmarketAPI;
import com.fs.starfarer.api.characters.MarketConditionSpecAPI;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.util.Misc;
import indevo.industries.embassy.AmbassadorItemHelper;
import indevo.industries.embassy.listeners.AmbassadorItemTrackerPlugin;
import indevo.industries.embassy.listeners.AmbassadorPersonManager;
import indevo.industries.senate.conditions.EdictAPI;

import java.util.*;

/**
 * Industrial Evolution automation for Auto colonies: ambassadors (hire and install), VPC chips, and Senate edicts.
 * Only loaded when Industrial Evolution is enabled; every call into its code is guarded.
 * 0.3.43.0: written for 5.1.a, and 4.1.b still works. Only classes and members both versions have are linked; what differs
 * is reached by name (CARefl):
 * - Ambassadors: the item is a plain SpecialItemData holding the person's id (AmbassadorItemHelper.createItem); 4.1.b's was
 *   AmbassadorItemData, a class 5.1.a no longer has. One hire per faction at a time, as 5.1.a's own dialog.
 * - Specialties: Mining and Refining keep their own building (indevo.industries.changeling.industry.Specialization, the pick
 *   in market memory), output by percent; 4.1.b's were the Specialized Mining and Refining buildings (SwitchableIndustryAPI).
 * - VPC chips: IndEvo_vpc, IndEvo_vpc_rare and IndEvo_vpc_ultra, the goods in the item's data ("tier|good,good"); 4.1.b's
 *   were one id per good (IndEvo_vpc_supplies). CAValue.isVpc matches both.
 * - Edicts: getUnavailableReason is gone; the first unmet requirement is read (getRequirements).
 */
public class CAIndEvo {
    static final String AMB = "IndEvo_amb";
    /** 0.3.85.0 (H026): a hired ambassador's wait in Storage; under Industrial Evolution's notice at its day count of 31. */
    static final float AMB_HOLD_DAYS = 28f;
    static final float HIRE_FEE = CATuning.HIRE_FEE, MOVE_FEE = CATuning.MOVE_FEE;   // 0.3.0.0 (A3): the same fees as CAItems', in CATuning
    static final java.util.Map<String, Float> edictHeld = new java.util.HashMap<String, Float>();   // 0.3.0.0: edicts held for stability, retried after 30 days (session only)
    /** Industrial Evolution's classes reached by name: 5.1.a's specializations and research gate, 4.1.b's specialty buildings and ambassador item. */
    static final String SPEC_CLS = "indevo.industries.changeling.industry.Specialization", DATA_CLS = "indevo.industries.changeling.industry.SubIndustryData",
            SUB_CLS = "indevo.industries.changeling.industry.SubIndustryAPI", SWITCH_CLS = "indevo.industries.changeling.industry.SwitchableIndustryAPI",
            AOTD_CLS = "indevo.industries.compatibility.AotdManager", OLD_ITEM_CLS = "indevo.items.specialitemdata.AmbassadorItemData",
            SETTINGS_CLS = "indevo.utils.helper.Settings";

    /** One of Industrial Evolution's on/off settings by its key (indevo.utils.helper.Settings, in 4.1.b and 5.1.a). On when it can't be read. */
    static boolean setting(String key) {
        try { return Boolean.TRUE.equals(CARefl.invoke(CARefl.method(CARefl.type(SETTINGS_CLS), "getBoolean", String.class), null, key)); }
        catch (Throwable t) { return true; }
    }

    public static void run(List<MarketAPI> markets) {
        CASettings s = CAData.settings();
        try { if (!s.disableAmbassadors && dismissAmbassador(s, markets)) return; } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "ambassador dismissal failed", t); }
        try { if (!s.disableAmbassadors && installAmbassador(s, markets)) return; } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "ambassador install failed", t); }
        try { if (!s.disableAmbassadors && hireAmbassador(s, markets)) return; } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "ambassador hire failed", t); }
        try { if (!s.disableVPC && installVPC(s, markets)) return; } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "VPC install failed", t); }
        try { if (!s.disableSpecialties && specialize(s, markets)) return; } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "specialty step failed", t); }
        try {   // 0.3.34.0: conquered colonies may have their own Colony policies
            List<MarketAPI> em = new ArrayList<MarketAPI>();
            for (MarketAPI m : markets) if (!CAConquered.disableEdicts(s, m)) em.add(m);
            if (!em.isEmpty() && liftLabour(em)) return;   // 0.3.40.0
            if (!em.isEmpty()) applyEdict(s, em);
        } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "edict step failed", t); }
    }

    static CargoAPI storageOf(MarketAPI m) {
        SubmarketAPI sub = m.getSubmarket("storage");
        return sub == null ? null : sub.getCargo();
    }

    static Industry emptyEmbassy(MarketAPI m) {
        Industry e = m.getIndustry("IndEvo_embassy");
        if (e == null || !e.isFunctional() || e.getSpecialItem() != null) return null;
        if (CAData.get().colony(m.getId()).locks.contains("IndEvo_embassy")) return null;
        return e;
    }

    static Set<String> embassyFactions() {
        Set<String> out = new HashSet<String>();
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            Industry e = m.getIndustry("IndEvo_embassy");
            if (e == null || e.getSpecialItem() == null) continue;
            FactionAPI f = factionOf(e.getSpecialItem());
            if (f != null) out.add(f.getId());
        }
        return out;
    }

    /** The ambassador an item stands for, or null (5.1.a throws for an item whose person is gone; 4.1.b answers null). */
    static PersonAPI personOf(SpecialItemData data) {
        try { return AmbassadorItemHelper.getPersonForItem(data); } catch (Throwable t) { return null; }
    }

    static FactionAPI factionOf(SpecialItemData data) {
        PersonAPI p = personOf(data);
        return p == null ? null : p.getFaction();
    }

    /** An ambassador's item: 5.1.a's AmbassadorItemHelper.createItem (the person's id as its data), or 4.1.b's AmbassadorItemData. */
    static SpecialItemData ambassadorItem(PersonAPI person) throws Exception {
        Object create;
        try { create = CARefl.method(AmbassadorItemHelper.class, "createItem", PersonAPI.class); }
        catch (NoSuchMethodException old) {
            return (SpecialItemData) CARefl.construct(CARefl.type(OLD_ITEM_CLS), new Class<?>[]{String.class, String.class, PersonAPI.class}, AMB, null, person);
        }
        return (SpecialItemData) CARefl.invoke(create, null, person);
    }

    /** Industrial Evolution's tracker for a hired ambassador. Its constructor takes the item as SpecialItemData in 5.1.a, AmbassadorItemData in 4.1.b. */
    static Object tracker(PersonAPI person, SpecialItemData data) throws Exception {
        try { return CARefl.construct(AmbassadorItemTrackerPlugin.class, new Class<?>[]{PersonAPI.class, SpecialItemData.class}, person, data); }
        catch (NoSuchMethodException old) {
            return CARefl.construct(AmbassadorItemTrackerPlugin.class, new Class<?>[]{PersonAPI.class, CARefl.type(OLD_ITEM_CLS)}, person, data);
        }
    }

    /** Industrial Evolution's trackers: one for each hired ambassador that hasn't taken office (yours and Autopilot's). */
    static List<AmbassadorItemTrackerPlugin> trackers() {
        try { return Global.getSector().getListenerManager().getListeners(AmbassadorItemTrackerPlugin.class); }
        catch (Throwable t) { return new ArrayList<AmbassadorItemTrackerPlugin>(); }
    }

    /** Pure (0.3.43.0): a hire needs an empty Embassy beyond the ambassadors waiting in Storage and beyond the ones still on their way (5.1.a's own rule). */
    static boolean roomToHire(int emptyEmbassies, int waiting, int tracked) { return emptyEmbassies > Math.max(waiting, tracked); }

    /**
     * 0.3.57.0: an ambassador in office at one of these colonies whose faction the War page has at Rival, Enemy or Destroy
     * goes home (relations with those are not raised, CAStance). An Embassy adds 10 relations a month up to 40. This is
     * Industrial Evolution's own step for an ambassador whose faction goes to war with you (returnToHome): no relations change.
     */
    static boolean dismissAmbassador(CASettings s, List<MarketAPI> markets) {
        for (MarketAPI m : markets) {
            if (m.getIndustry("IndEvo_embassy") == null || !AmbassadorPersonManager.hasAmbassador(m)) continue;
            PersonAPI p = AmbassadorPersonManager.getAmbassador(m);
            FactionAPI f = p == null ? null : p.getFaction();
            if (f == null || f.isPlayerFaction()) continue;
            int stance = s.stanceOf(f.getId());
            if (CAStance.raiseRank(stance) >= 0) continue;
            if (AmbassadorPersonManager.getOriginalMarket(p) == null) {   // 0.3.85.0 (H024): returnToHome throws without a home market
                AmbassadorPersonManager.deleteAmbassador(m);
                Industry emb = m.getIndustry("IndEvo_embassy");
                if (emb != null) emb.setSpecialItem(null);
            }
            else AmbassadorPersonManager.returnToHome(p, m);
            CALog.did(m.getName() + ": the " + f.getDisplayName() + " ambassador was sent home (" + CAStance.name(stance) + ").");
            return true;
        }
        return false;
    }

    /** Installs an ambassador waiting in a colony's normal Storage (Industrial Evolution only tracks them there). */
    static boolean installAmbassador(CASettings s, List<MarketAPI> markets) {
        CAData d = CAData.get();

        for (MarketAPI src : Misc.getPlayerMarkets(false)) {
            CargoAPI st = storageOf(src);
            if (st == null) continue;
            for (CargoStackAPI stack : st.getStacksCopy()) {
                if (!stack.isSpecialStack() || stack.getSpecialDataIfSpecial() == null || !AMB.equals(stack.getSpecialDataIfSpecial().getId())) continue;
                SpecialItemData data = stack.getSpecialDataIfSpecial();
                PersonAPI p = personOf(data);
                Long hired = p == null ? null : d.ambTransit().get(p.getId());
                if (hired != null && Global.getSector().getClock().getElapsedDaysSince(hired) < AMB_HOLD_DAYS) continue;
                Industry target = src.isPlayerOwned() && markets.contains(src) ? emptyEmbassy(src) : null;
                MarketAPI tm = src;
                if (target == null) for (MarketAPI m : markets) { target = emptyEmbassy(m); tm = m; if (target != null) break; }
                if (target == null || !target.wantsToUseSpecialItem(data)) continue;
                float fee = tm == src ? 0f : CABudget.fee(s, MOVE_FEE);
                if (fee > 0 && !CAItems.canPay(s, fee)) return false;
                target.setSpecialItem(data);
                st.removeItems(CargoAPI.CargoItemType.SPECIAL, data, 1f);
                if (p != null) d.ambTransit().remove(p.getId());
                CABudget.charge(s, 0f, fee, 0f);
                FactionAPI f = factionOf(data);
                CALog.did(tm.getName() + ": " + (f == null ? "" : f.getDisplayName() + " ") + "ambassador installed in the Embassy.");
                return true;
            }
        }
        return false;
    }

    static int waitingAmbassadors() {
        int n = 0;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            CargoAPI st = storageOf(m);
            if (st == null) continue;
            for (CargoStackAPI stack : st.getStacksCopy())
                if (stack.isSpecialStack() && stack.getSpecialDataIfSpecial() != null && AMB.equals(stack.getSpecialDataIfSpecial().getId())) n += (int) stack.getSize();
        }
        return n;
    }

    /** Hires an ambassador remotely, the way Industrial Evolution's own dialog does, for an empty Embassy. */
    static boolean hireAmbassador(CASettings s, List<MarketAPI> markets) throws Exception {
        MarketAPI target = null; Industry emb = null;
        int empty = 0;
        for (MarketAPI m : markets) { Industry e = emptyEmbassy(m); if (e != null) { empty++; if (target == null) { target = m; emb = e; } } }
        List<AmbassadorItemTrackerPlugin> tracked = trackers();
        if (target == null || !roomToHire(empty, waitingAmbassadors(), tracked.size())) return false;
        Set<String> taken = embassyFactions();
        // 0.3.43.0: one ambassador per faction at a time (5.1.a): a faction with one hired and not in office isn't hired from again
        for (AmbassadorItemTrackerPlugin t : tracked) if (t != null && t.faction != null) taken.add(t.faction.getId());
        Set<String> allowed = AmbassadorItemHelper.getAllowedFactionID();
        FactionAPI player = Global.getSector().getPlayerFaction();
        float stopAt = CASettings.STOP_VALUES[Math.max(0, Math.min(3, s.ambassadorStopAt))];
        // faction strength (total market size) and nearness (markets within 10 ly of a player colony)
        Map<String, Float> strength = new HashMap<String, Float>(), near = new HashMap<String, Float>();
        List<MarketAPI> mine = Misc.getPlayerMarkets(false);
        for (MarketAPI o : Global.getSector().getEconomy().getMarketsCopy()) {
            if (o.isPlayerOwned() || o.getFaction() == null) continue;
            String fid = o.getFactionId();
            strength.put(fid, (strength.containsKey(fid) ? strength.get(fid) : 0f) + o.getSize());
            for (MarketAPI pm : mine) {
                if (pm.getPrimaryEntity() == null || o.getPrimaryEntity() == null) continue;
                if (Misc.getDistanceLY(pm.getPrimaryEntity(), o.getPrimaryEntity()) <= 10f) { near.put(fid, (near.containsKey(fid) ? near.get(fid) : 0f) + 1f); break; }
            }
        }
        MarketAPI src = null; float bestScore = -1e9f;
        for (MarketAPI m : Global.getSector().getEconomy().getMarketsCopy()) {
            if (m.isPlayerOwned() || m.getFaction() == null) continue;
            String fid = m.getFactionId();
            if (taken.contains(fid) || (allowed != null && !allowed.contains(fid)) || m.getFaction().isHostileTo(Factions.PLAYER)) continue;
            // 0.3.0.0 (WS-E, 06 section 4.3): priority and stop line from the faction stance table (CAStance): Ally and Friendly
            // High, Neutral and Auto Normal, Rival, Enemy and Destroy Ignore; Ally never stops, Neutral stops at 0
            int stance = s.stanceOf(fid);
            int prio = CAStance.ambassadorPriority(stance);
            if (prio == 0) continue;                                   // Ignore
            if (s.ambassadorFocus == 3 && prio != 2) continue;          // Priority list only
            float rel = player.getRelationship(fid);
            if (rel >= CAStance.raiseUntil(stance, stopAt)) continue;  // already high enough
            if (!AmbassadorPersonManager.hasAmbassador(m)) continue;
            float score;
            if (s.ambassadorFocus == 1) score = strength.containsKey(fid) ? strength.get(fid) : 0f;
            else if (s.ambassadorFocus == 2) score = near.containsKey(fid) ? near.get(fid) : 0f;
            else score = -rel * 100f;
            if (prio == 2) score += 100000f;                           // High always wins
            if (score > bestScore) { bestScore = score; src = m; }
        }
        if (src == null) return false;
        float fee = CABudget.fee(s, HIRE_FEE);
        if (!CAItems.canPay(s, fee)) return false;
        PersonAPI person = AmbassadorPersonManager.getAmbassador(src);
        if (person == null) return false;
        SpecialItemData data = ambassadorItem(person);
        Global.getSector().getListenerManager().addListener(tracker(person, data));
        AmbassadorPersonManager.removeAmbassadorFromMarket(src);
        CABudget.charge(s, 0f, fee, 0f);
        String who = src.getFaction().getDisplayName() + " ambassador " + person.getNameString();
        // always travels (0.2.37.0): a hire made from afar arrives after AMB_HOLD_DAYS, never on the spot. 0.3.9.1 (H C1): the unreachable branch removed
        CargoAPI st = storageOf(target);
        if (st == null) { emb.setSpecialItem(data); CALog.did(target.getName() + ": Hired and installed the " + who + "."); return true; }
        st.addSpecial(data, 1f);
        CAData.get().ambTransit().put(person.getId(), Global.getSector().getClock().getTimestamp());
        CALog.did(target.getName() + ": Hired the " + who + " from " + src.getName()
                + (fee > 0 ? " (" + Misc.getDGSCredits(fee) + " fee)" : "") + ". Arrives in " + Math.round(AMB_HOLD_DAYS) + " days.");
        return true;
    }

    static final String[] VPC_TARGETS = {"IndEvo_AdManuf", "IndEvo_AdAssem", "IndEvo_ComForge"};

    /**
     * One chip a day into a free VPC building, building by building (0.2.39.0). A chip already in that colony's Autopilot
     * Storage goes in first; while one it can use is on its way there, nothing else is shipped for it; otherwise one is
     * shipped from another colony. Before, chips went in storage order, so one that had arrived kept losing its turn to the
     * next chip at Hot Springs, which shipped another, a different kind each day: every kind twice for one Commodity Forge.
     */
    static boolean installVPC(CASettings s, List<MarketAPI> markets) {
        for (String tid : VPC_TARGETS) {
            if (tid.equals("IndEvo_ComForge") && s.disableForgeVPC) continue;
            for (MarketAPI m : markets) {
                Industry ind = m.getIndustry(tid);
                if (ind == null || !ind.isFunctional() || ind.getSpecialItem() != null) continue;
                if (CAData.get().colony(m.getId()).locks.contains(tid)) continue;
                CargoAPI here = CAStores.of(m);
                for (CargoStackAPI stack : here.getStacksCopy()) {   // one that's already here
                    SpecialItemData data = chip(stack);
                    if (data == null || !ind.wantsToUseSpecialItem(data) || chipBlocked(m, data)) continue;
                    float fee = CABudget.fee(s, MOVE_FEE);
                    if (!CAItems.canPay(s, fee)) return false;
                    ind.setSpecialItem(new SpecialItemData(data.getId(), data.getData()));
                    here.removeItems(CargoAPI.CargoItemType.SPECIAL, data, 1f);
                    CABudget.charge(s, 0f, fee, 0f);
                    CALog.did(m.getName() + ": " + stack.getDisplayName() + " installed in " + ind.getCurrentName() + "."
                            + (tid.equals("IndEvo_ComForge") ? " The forge uses it up after three production cycles." : ""));
                    return true;
                }
                if (chipComing(m, ind)) continue;   // it goes in once it's here
                for (CAStores.Held held : CAStores.stacks()) {   // stored at another colony: shipped here first (0.2.37.0)
                    if (held.market == m) continue;
                    SpecialItemData data = chip(held.stack);
                    if (data == null || !ind.wantsToUseSpecialItem(data) || chipBlocked(m, data)) continue;
                    if (CAStores.ship(held.market, m, null, data, 1, "for " + ind.getCurrentName())) return true;
                    break;   // couldn't pay for shipping today
                }
            }
        }
        return false;
    }

    static SpecialItemData chip(CargoStackAPI stack) {
        SpecialItemData data = stack.isSpecialStack() && stack.getSize() >= 1f ? stack.getSpecialDataIfSpecial() : null;
        return data != null && CAValue.isVpc(data.getId()) ? data : null;
    }

    /** Pure (0.3.43.0): the Pather interest a 5.1.a chip adds to its building (VPCItemPlugin.Tier, the part of the item's data before the bar). 0 for a 4.1.b chip. */
    static float chipInterest(String data) {
        int bar = data == null ? -1 : data.indexOf('|');
        if (bar <= 0) return 0f;
        String tier = data.substring(0, bar).trim().toLowerCase(java.util.Locale.ROOT);
        return tier.equals("common") ? 1f : tier.equals("uncommon") ? 2f : tier.equals("rare") ? 4f : tier.equals("ultra") ? 6f : 0f;
    }

    /** A chip that adds Pather interest isn't installed under Tech Luddic, or past Low profile's Pather line (as any colony item, CAItems). */
    static boolean chipBlocked(MarketAPI m, SpecialItemData data) {
        if (CAModContent.ruralPolity(m)) return true;   // 0.3.46.0: a chip is an item without the rural tag: 1 stability under Rural Polity
        float add = chipInterest(data.getData());
        return add > 0f && (CATech.luddic() || CALowProfile.pathBlocked(m, add));
    }

    /** A chip this building can use is on its way to the colony. */
    static boolean chipComing(MarketAPI m, Industry ind) {
        for (CAStores.Shipment sh : CAData.get().shipments()) {
            if (sh.special == null || !m.getId().equals(sh.to) || !CAValue.isVpc(sh.special.getId())) continue;
            try { if (ind.wantsToUseSpecialItem(sh.special)) return true; } catch (Throwable t) { return true; }
        }
        return false;
    }

    // ---------------- edicts ----------------

    static boolean hasEdict(MarketAPI m) {
        for (MarketConditionAPI c : m.getConditions()) if (c.getId().startsWith("IndEvo_edict")) return true;
        return false;
    }

    static final String INCENTIVES = "IndEvo_edict_ind_incent", RELOCATION = "IndEvo_edict_forced_reloc";
    static final String LABOUR = "IndEvo_edict_labour_rest", LABOUR_MARK = "edictlabour:", LABOUR_HOLD = "edictlabourhold:";

    static boolean labourHeld(MarketAPI m) {
        Long at = CAMark.at(LABOUR_HOLD + m.getId());
        return at != null && CAMark.days(at, CAMark.now()) < CATuning.ASK_HOLD_DAYS;
    }
    /** Edict_LabourRestrictions.stabBonus. */
    static final float LABOUR_STABILITY = 4f;

    /** Pure (0.3.40.0): Labour Restrictions comes off once its minimum time has run and the colony holds its floor without it. */
    static boolean liftNow(int remainingDays, float stability, float floor) { return remainingDays <= 0 && stability - LABOUR_STABILITY >= floor; }

    /** The edict's own requirements hold at m (a bare instance, as applyEdict asks it). False when they can't be read. */
    static boolean allowed(String id, MarketAPI m) {
        try {
            Object o = Global.getSettings().getInstanceOfScript(Global.getSettings().getMarketConditionSpec(id).getScriptClass());
            return o instanceof EdictAPI && ((EdictAPI) o).isPresenceConditionMet(m);
        } catch (Throwable t) { return false; }
    }

    /** Lifts a Labour Restrictions edict Autopilot enacted, free of IndEvo's early-removal unrest (its minimum time has run). */
    static boolean liftLabour(List<MarketAPI> markets) {
        for (MarketAPI m : markets) {
            if (CAMark.at(LABOUR_MARK + m.getId()) == null) continue;
            MarketConditionAPI mc = m.getCondition(LABOUR);
            if (mc == null || !(mc.getPlugin() instanceof EdictAPI)) {   // gone: you lifted it, so it isn't enacted again for the hold
                CAMark.clear(LABOUR_MARK + m.getId());
                // 0.3.45.0: Industrial Evolution ends an edict itself when its requirements fail (the Senate in range is disrupted
                // or gone, the colony is a free port). Only one that could still stand was lifted by you
                if (allowed(LABOUR, m)) CAMark.set(LABOUR_HOLD + m.getId(), CAMark.now());
                continue;
            }
            EdictAPI e = (EdictAPI) mc.getPlugin();
            if (!liftNow(e.getRemainingDays(), CAStability.now(m), CAStability.floor(m))) continue;
            String name = mc.getName();
            e.removeWithoutPenalty();
            m.reapplyConditions();
            CAMark.clear(LABOUR_MARK + m.getId());
            CALog.did(m.getName() + ": Lifted " + name + ".");
            return true;
        }
        return false;
    }
    /** Edict_ForcedRelocation: stability at every colony of the faction in the system. */
    static final float RELOCATION_STABILITY = -3f;

    /** Pure (0.3.37.0): Industrial Incentives' monthly net: the extra output's worth less the upkeep it adds (the industries' upkeep again). */
    static float incentivesNet(float outputWorth, float upkeep) { return outputWorth - upkeep; }

    /** Industrial Incentives at m: +1 on each industry's output lines at the unit value, against those industries' upkeep. */
    static float incentivesNet(MarketAPI m) {
        float worth = 0f, upkeep = 0f;
        for (Industry ind : m.getIndustries()) {
            if (!ind.isIndustry() || ind.isHidden()) continue;
            try { upkeep += ind.getUpkeep().getModifiedValue(); } catch (Throwable ignored) { }
            for (com.fs.starfarer.api.campaign.econ.MutableCommodityQuantity q : ind.getAllSupply()) {
                if (q.getQuantity().getModifiedInt() <= 0) continue;
                try { worth += Global.getSettings().getCommoditySpec(q.getCommodityId()).getBasePrice() * CAEngine.unitValue; } catch (Throwable ignored) { }
            }
        }
        return incentivesNet(worth, upkeep);
    }

    /** Every other colony of yours in m's system can take the stability change. */
    static boolean systemCanLose(MarketAPI m, float delta, String why) {
        if (m.getStarSystem() == null) return true;
        for (MarketAPI o : Misc.getMarketsInLocation(m.getStarSystem(), m.getFactionId()))
            if (o != m && !CAStability.canLose(o, delta, why)) return false;
        return true;
    }

    /** Why an edict can't be enacted here: 4.1.b's getUnavailableReason, or the first unmet requirement of 5.1.a's getRequirements. */
    static String unavailableReason(EdictAPI e, MarketAPI m) {
        try { return (String) CARefl.invoke(CARefl.method(EdictAPI.class, "getUnavailableReason", MarketAPI.class), e, m); } catch (Throwable ignored) { }
        try {
            for (Object r : (List<?>) CARefl.invoke(CARefl.method(EdictAPI.class, "getRequirements", MarketAPI.class), e, m))
                if (!CARefl.getBoolean(CARefl.field(r.getClass(), "met"), r)) return String.valueOf(CARefl.get(CARefl.field(r.getClass(), "text"), r));
        } catch (Throwable ignored) { }
        return null;
    }

    /**
     * The edict this colony should run, or null. Harsh edicts (forced labour, cleansing, single-child) are never automated; Labour
     * Restrictions only as a stability fix (0.3.40.0). 0.3.43.0: nor Forced Relocation: it takes growth from the colony that
     * enacts it (-10 a size) and gives it to your others in the system, with -3 stability at each. It was listed for Growth
     * colonies under size 5, and never passed its own check (which reads the enacted condition).
     */
    static String wantedEdict(MarketAPI m, CAData.Profile prof) {
        // 0.3.38.0: Lockdown cuts output to 30% for 93 days, so only while the colony is under siege or invasion
        if (CAThreat.isHigh(m) && (CASiege.held(m) || (m.getStarSystem() != null && CASiege.incoming(m.getStarSystem()) != null))) return "IndEvo_edict_lockdown";
        // 0.3.40.0: Labour Restrictions (+4 stability, -1 on every industry line) while the colony is under its stability floor
        if (CAStability.below(m) && !m.isFreePort() && !labourHeld(m)) return LABOUR;
        if (prof == CAData.Profile.WAR) return "IndEvo_edict_deadlines";
        if (prof == CAData.Profile.INCOME || prof == CAData.Profile.BALANCED || prof == CAData.Profile.SELF || prof == CAData.Profile.MATERIALS) return "IndEvo_edict_ind_incent";
        return null;
    }

    static boolean applyEdict(CASettings s, List<MarketAPI> markets) {
        for (MarketAPI m : markets) {
            if (hasEdict(m)) continue;
            String id = wantedEdict(m, CAData.get().colony(m.getId()).profile);
            if (id == null) continue;
            String key = m.getId() + ":" + id;
            try {
                MarketConditionSpecAPI spec = Global.getSettings().getMarketConditionSpec(id);
                if (spec == null) continue;
                Object o = Global.getSettings().getInstanceOfScript(spec.getScriptClass());
                if (!(o instanceof EdictAPI)) continue;
                EdictAPI e = (EdictAPI) o;
                boolean met;   // 0.3.9.7 (G2): IndEvo's Senate menu offers an edict when isPresenceConditionMet; getUnavailableReason is its tooltip
                try { met = e.isPresenceConditionMet(m); } catch (Throwable t) { met = false; }   // an edict that reads its own condition throws on a bare instance
                if (!met) {
                    String reason = unavailableReason(e, m);
                    if (CALog.once(key)) CALog.quiet(m.getName() + ": " + spec.getName() + " unavailable: " + reason);   // 0.3.0.9: starsector.log only
                    continue;
                }
                Float held = edictHeld.get(key);
                if (held != null && CADay.now() - held < 30f && CADay.now() >= held) continue;
                // 0.3.37.0 (Edict_Incentives): +1 on every output line of every industry for twice their upkeep
                if (INCENTIVES.equals(id) && incentivesNet(m) <= 0f) {
                    if (CALog.once(key + ":net")) CALog.quiet(m.getName() + ": " + spec.getName() + " not enacted: the doubled upkeep is more than the extra output");
                    continue;
                }
                // 0.3.37.0 (Edict_ForcedRelocation): -3 stability at every colony of yours in the system
                if (RELOCATION.equals(id) && !systemCanLose(m, RELOCATION_STABILITY, "enacting " + spec.getName())) continue;
                float before = CAStability.now(m);
                m.addCondition(id);
                m.reapplyConditions();
                // 0.3.0.0 (WS-A2): an edict's stability effect is measured; one that leaves the colony under the floor is lifted again without IndEvo's early-removal penalty
                if (!CAStability.canKeep(m, before, "enacting " + spec.getName())) {
                    try { MarketConditionAPI mc = m.getCondition(id); if (mc != null && mc.getPlugin() instanceof EdictAPI) ((EdictAPI) mc.getPlugin()).removeWithoutPenalty(); } catch (Throwable ignored) { }
                    if (m.hasCondition(id)) m.removeCondition(id);
                    m.reapplyConditions();
                    edictHeld.put(key, CADay.now());
                    continue;
                }
                CALog.forget(key);
                if (LABOUR.equals(id)) CAMark.set(LABOUR_MARK + m.getId(), CAMark.now());   // 0.3.40.0: Autopilot's own, lifted by liftLabour
                CALog.did(m.getName() + ": Enacted " + spec.getName() + ".");   // 0.3.8.6: the action only
                return true;
            } catch (Throwable t) {
                if (CALog.once(key)) CADiagnostics.LOG.warn(CADiagnostics.TAG + "edict check failed for " + id + " at " + m.getName(), t);
            }
        }
        return false;
    }

    // ---------------- specialties (Specialized Mining / Refining) ----------------

    /** Monthly value of a commodity this colony could output, using deposits and empire shortages. */
    static float commodityValue(MarketAPI m, String com, java.util.Map<String, Integer> deficit) {
        int units;
        if (com.equals("metals")) units = m.getSize();
        else if (com.equals("rare_metals")) units = m.getSize() - 2;
        else {
            int mod = -99;
            for (MarketConditionAPI c : m.getConditions())
                if (com.equals(CAEngine.DEPOSIT.get(c.getId()))) mod = CAEngine.DEPOSIT_MOD.get(c.getId());
            if (mod == -99) return 0f;
            units = m.getSize() + CAEngine.BASE_MOD.get(com) + mod;
        }
        if (units <= 0) return 0f;
        Integer d = deficit.get(com);
        float need = (d != null && d > 0) ? 1.5f : 1f;
        return Global.getSettings().getCommoditySpec(com).getBasePrice() * CAEngine.unitValue * units * need;
    }

    static final String[] MINED = {"ore", "rare_ore", "volatiles", "organics"}, REFINED = {"metals", "rare_metals"};

    /** Pure: the commodity a specialty is for, or null (the base type, or an id that isn't known). */
    static String focusOf(String sub) {
        return sub == null ? null : sub.equals("ore_mining") ? "ore" : sub.equals("rare_mining") ? "rare_ore" : sub.equals("volatile_mining") ? "volatiles"
                : sub.equals("organics_mining") ? "organics" : sub.equals("ore_refining") ? "metals" : sub.equals("rare_refining") ? "rare_metals" : null;
    }

    /**
     * Pure (0.3.43.0): the share of its normal output a line keeps under a 5.1.a specialty (MiningSpecializations,
     * RefiningSpecializations): the focus +40%, the others -50%; -40% under Ore Mining and in a refinery. 1 for the base type.
     */
    static float focusShare(String sub, String com) {
        String focus = focusOf(sub);
        if (focus == null) return 1f;
        if (focus.equals(com)) return 1.4f;
        return "ore_mining".equals(sub) || sub.endsWith("_refining") ? 0.6f : 0.5f;
    }

    /** Estimated value of a 4.1.b specialty (flat +2 on its line, -2 or -3 on the others): the specialised commodity at about 1.5x, or everything at 1x for the base type. */
    static float specialtyValue(MarketAPI m, String sub, java.util.Map<String, Integer> deficit) {
        if (sub.equals("base_mining"))
            return commodityValue(m, "ore", deficit) + commodityValue(m, "rare_ore", deficit) + commodityValue(m, "volatiles", deficit) + commodityValue(m, "organics", deficit);
        if (sub.equals("base_refining")) return commodityValue(m, "metals", deficit) + commodityValue(m, "rare_metals", deficit);
        String com = focusOf(sub);
        return com == null ? 0f : 1.5f * commodityValue(m, com, deficit);
    }

    /** 0.3.43.0: estimated value of a specialty: 5.1.a's by percent (every line at its focusShare), or 4.1.b's. */
    static float specialtyValue(MarketAPI m, String sub, java.util.Map<String, Integer> deficit, boolean percent) {
        if (!percent) return specialtyValue(m, sub, deficit);
        float v = 0f;
        for (String com : sub.endsWith("_refining") ? REFINED : MINED) v += commodityValue(m, com, deficit) * focusShare(sub, com);
        return v;
    }

    /** 0.3.9.1 (H M6): days a switched specialty is kept before Auto looks at it again (a switch costs about 50,000). */
    static final float SWITCH_HOLD_DAYS = 90f;
    /** 0.3.43.0: months a switch has to pay its cost back in (10,000 to 50,000 by specialty). */
    static final float SWITCH_PAYBACK_MONTHS = 36f;

    /** Pure (0.3.43.0): a switch is worth its cost: the gain a month pays it back within SWITCH_PAYBACK_MONTHS. */
    static boolean switchPays(float gainMonthly, float cost) { return gainMonthly > 0f && gainMonthly * SWITCH_PAYBACK_MONTHS >= cost; }

    static boolean specialize(CASettings s, List<MarketAPI> markets) throws Exception {
        Class<?> spec;
        try { spec = CARefl.type(SPEC_CLS); } catch (ClassNotFoundException old) { return specializeOld(s, markets); }
        return specializeNew(s, markets, spec);
    }

    /** The specialty kinds: 5.1.a's Specialization field, and the id both versions use for the setting (4.1.b's building id, the mark's key). */
    static final String[][] SPECIALTIES = {{"MINING", "IndEvo_SwitchableMining"}, {"REFINING", "IndEvo_SwitchableRefining"}};

    static boolean held(String mark, long now) {
        Long at = CAMark.at(mark);
        return at != null && now >= at && CAMark.days(at, now) < SWITCH_HOLD_DAYS;   // 0.3.9.1 (H M6): no switching back and forth
    }

    static String switched(MarketAPI m, Industry ind, String name, float cost, float bestV, float current) {
        return m.getName() + ": Switched " + ind.getCurrentName() + " to " + name + " for " + Misc.getDGSCredits(cost)
                + ". Estimated " + CAEngine.credits(bestV) + "/month, current " + CAEngine.credits(current) + ".";
    }

    /**
     * 0.3.43.0, Industrial Evolution 5.1.a: a colony's Mining and Refining (the vanilla buildings and Ashes of the Domain's
     * tiers, by tag) take a specialty kept in the market's memory. The switch is at once and costs the specialty's price, as
     * the mod's own dialog charges it (ChangelingIndustryDialogueDelegate); the dialog also asks the research gate
     * (AotdManager.getMissingResearchReason) and the specialty itself (isAvailableToBuild).
     */
    static boolean specializeNew(CASettings s, List<MarketAPI> markets, Class<?> spec) throws Exception {
        Class<?> dataCls = CARefl.type(DATA_CLS), subCls = CARefl.type(SUB_CLS);
        Object idF = CARefl.field(dataCls, "id"), costF = CARefl.field(dataCls, "cost"), nameF = CARefl.field(dataCls, "name");
        java.util.Map<String, Integer> deficit = CAEngine.empireDeficits();
        long now = CAMark.now();
        for (int k = 0; k < SPECIALTIES.length; k++) {   // by index: ids, read by no text call
            String[] kind = SPECIALTIES[k];
            if (!setting(kind[1])) continue;   // the mod's own switch for it (Setting.SWITCHABLEMINING, SWITCHABLEREFINING)
            Object sp = CARefl.get(CARefl.field(spec, kind[0]), null);
            if (sp == null) continue;
            List<?> list = (List<?>) CARefl.get(CARefl.field(spec, "list"), sp);
            for (MarketAPI m : markets) {
                Industry ind = null;
                for (Industry i : m.getIndustries())
                    if (Boolean.TRUE.equals(CARefl.invoke(CARefl.method(spec, "appliesTo", Industry.class), sp, i))) { ind = i; break; }
                if (ind == null || !ind.isFunctional() || ind.isBuilding() || ind.isUpgrading()) continue;
                if (CAData.get().colony(m.getId()).locks.contains(ind.getId())) continue;
                String mark = "specialty:" + m.getId() + ":" + kind[1];
                if (held(mark, now)) continue;
                String cur = (String) CARefl.invoke(CARefl.method(spec, "getCurrentId", MarketAPI.class), sp, m);
                if (cur == null) continue;
                float current = specialtyValue(m, cur, deficit, true);
                Object best = null; float bestV = current * 1.15f;
                for (Object data : list) {
                    String id = (String) CARefl.get(idF, data);
                    if (id == null || id.equals(cur)) continue;
                    try {
                        Object why = CARefl.invoke(CARefl.method(CARefl.type(AOTD_CLS), "getMissingResearchReason", String.class, MarketAPI.class), null,
                                CARefl.invoke(CARefl.method(dataCls, "getUnlockId"), data), m);
                        if (why != null) continue;   // Ashes of the Domain research not done
                    } catch (ClassNotFoundException | NoSuchMethodException ignored) { }
                    Object inst = CARefl.invoke(CARefl.method(dataCls, "newInstance"), data);
                    CARefl.invoke(CARefl.method(subCls, "init", Industry.class), inst, ind);
                    if (!Boolean.TRUE.equals(CARefl.invoke(CARefl.method(subCls, "isAvailableToBuild"), inst))) continue;
                    float v = specialtyValue(m, id, deficit, true);
                    if (v > bestV) { bestV = v; best = data; }
                }
                if (best == null) continue;
                float cost = CARefl.getFloat(costF, best);
                if (!switchPays(bestV - current, cost)) continue;
                float fee = CABudget.constructionFee(s, cost);
                if (cost + fee > CABudget.available(s) || CABuild.credits() < cost + fee) return false;
                CARefl.invoke(CARefl.method(spec, "setCurrent", MarketAPI.class, dataCls), sp, m, best);
                CABudget.pay(s, null, cost, fee, 0f);
                CAMark.set(mark, now);   // 0.3.9.1 (H M6)
                CALog.did(switched(m, ind, String.valueOf(CARefl.get(nameF, best)), cost, bestV, current));
                return true;
            }
        }
        return false;
    }

    /** Industrial Evolution 4.1.b: Specialized Mining and Refining are their own buildings (SwitchableIndustryAPI), reached by name since 0.3.43.0. */
    static boolean specializeOld(CASettings s, List<MarketAPI> markets) throws Exception {
        Class<?> api;
        try { api = CARefl.type(SWITCH_CLS); } catch (ClassNotFoundException none) { return false; }
        Class<?> dataCls = CARefl.type(DATA_CLS), subCls = CARefl.type(SUB_CLS);
        Object idF = CARefl.field(dataCls, "id"), costF = CARefl.field(dataCls, "cost"), nameF = CARefl.field(dataCls, "name");
        java.util.Map<String, Integer> deficit = CAEngine.empireDeficits();
        long now = CAMark.now();
        for (MarketAPI m : markets) {
            for (int k = 0; k < SPECIALTIES.length; k++) {   // by index: ids, read by no text call
                String[] kind = SPECIALTIES[k];
                String id = kind[1];
                Industry ind = m.getIndustry(id);
                if (ind == null || !api.isInstance(ind) || !ind.isFunctional() || ind.isBuilding() || ind.isUpgrading()) continue;
                if (CAData.get().colony(m.getId()).locks.contains(id)) continue;
                String mark = "specialty:" + m.getId() + ":" + id;
                if (held(mark, now)) continue;
                Object curSub = CARefl.invoke(CARefl.method(api, "getCurrent"), ind);
                if (curSub == null || !Boolean.TRUE.equals(CARefl.invoke(CARefl.method(api, "canChange"), ind))) continue;
                String cur = (String) CARefl.invoke(CARefl.method(subCls, "getId"), curSub);
                float current = specialtyValue(m, cur, deficit, false);
                Object best = null; float bestV = current * 1.15f;
                for (Object data : (List<?>) CARefl.invoke(CARefl.method(api, "getIndustryList"), ind)) {
                    String did = (String) CARefl.get(idF, data);
                    if (did == null || did.equals(cur)) continue;
                    Object inst = CARefl.invoke(CARefl.method(dataCls, "newInstance"), data);
                    CARefl.invoke(CARefl.method(subCls, "init", Industry.class), inst, ind);
                    if (!Boolean.TRUE.equals(CARefl.invoke(CARefl.method(subCls, "isAvailableToBuild"), inst))) continue;
                    float v = specialtyValue(m, did, deficit, false);
                    if (v > bestV) { bestV = v; best = data; }
                }
                if (best == null) continue;
                float cost = CARefl.getFloat(costF, best);
                if (!switchPays(bestV - current, cost)) continue;
                float fee = CABudget.constructionFee(s, cost);
                if (cost + fee > CABudget.available(s) || CABuild.credits() < cost + fee) return false;
                CARefl.invoke(CARefl.method(api, "setCurrent", subCls, boolean.class), ind, CARefl.invoke(CARefl.method(dataCls, "newInstance"), best), false);
                CABudget.pay(s, null, cost, fee, 0f);
                CAMark.set(mark, now);   // 0.3.9.1 (H M6)
                CALog.did(switched(m, ind, String.valueOf(CARefl.get(nameF, best)), cost, bestV, current));
                return true;
            }
        }
        return false;
    }
}
