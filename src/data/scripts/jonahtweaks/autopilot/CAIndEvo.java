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
import indevo.industries.changeling.industry.SubIndustryAPI;
import indevo.industries.changeling.industry.SubIndustryData;
import indevo.industries.changeling.industry.SwitchableIndustryAPI;
import indevo.industries.embassy.AmbassadorItemHelper;
import indevo.industries.embassy.listeners.AmbassadorItemTrackerPlugin;
import indevo.industries.embassy.listeners.AmbassadorPersonManager;
import indevo.industries.senate.conditions.EdictAPI;
import indevo.items.specialitemdata.AmbassadorItemData;

import java.util.*;

/**
 * Industrial Evolution automation for Auto colonies: ambassadors (hire and install), VPC chips, and Senate edicts.
 * Only loaded when Industrial Evolution is enabled; every call into its code is guarded.
 */
public class CAIndEvo {
    static final String AMB = "IndEvo_amb";
    static final float HIRE_FEE = CATuning.HIRE_FEE, MOVE_FEE = CATuning.MOVE_FEE;   // 0.3.0.0 (A3): the same fees as CAItems', in CATuning
    static final java.util.Map<String, Float> edictHeld = new java.util.HashMap<String, Float>();   // 0.3.0.0: edicts held for stability, retried after 30 days (session only)

    public static void run(List<MarketAPI> markets) {
        CASettings s = CAData.settings();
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
            FactionAPI f = AmbassadorItemHelper.getFactionForItem(e.getSpecialItem());
            if (f != null) out.add(f.getId());
        }
        return out;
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
                PersonAPI p = data instanceof AmbassadorItemData ? ((AmbassadorItemData) data).getPerson() : null;
                Long hired = p == null ? null : d.ambTransit().get(p.getId());
                if (hired != null && Global.getSector().getClock().getElapsedDaysSince(hired) < CATuning.TRAVEL_DAYS) continue;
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
                FactionAPI f = AmbassadorItemHelper.getFactionForItem(data);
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
    static boolean hireAmbassador(CASettings s, List<MarketAPI> markets) {
        MarketAPI target = null; Industry emb = null;
        int empty = 0;
        for (MarketAPI m : markets) { Industry e = emptyEmbassy(m); if (e != null) { empty++; if (target == null) { target = m; emb = e; } } }
        if (target == null || empty <= waitingAmbassadors()) return false;
        Set<String> taken = embassyFactions();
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
        AmbassadorItemData data = new AmbassadorItemData(AMB, null, person);
        Global.getSector().getListenerManager().addListener(new AmbassadorItemTrackerPlugin(person, data));
        AmbassadorPersonManager.removeAmbassadorFromMarket(src);
        CABudget.charge(s, 0f, fee, 0f);
        String who = src.getFaction().getDisplayName() + " ambassador " + person.getNameString();
        // always travels (0.2.37.0): a hire made from afar arrives in 30 days, never on the spot. 0.3.9.1 (H C1): the unreachable branch removed
        CargoAPI st = storageOf(target);
        if (st == null) { emb.setSpecialItem(data); CALog.did(target.getName() + ": Hired and installed the " + who + "."); return true; }
        st.addSpecial(data, 1f);
        CAData.get().ambTransit().put(person.getId(), Global.getSector().getClock().getTimestamp());
        CALog.did(target.getName() + ": Hired the " + who + " from " + src.getName()
                + (fee > 0 ? " (" + Misc.getDGSCredits(fee) + " fee)" : "") + ". Arrives in 30 days.");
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
                    if (data == null || !ind.wantsToUseSpecialItem(data)) continue;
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
                    if (data == null || !ind.wantsToUseSpecialItem(data)) continue;
                    if (CAStores.ship(held.market, m, null, data, 1, "for " + ind.getCurrentName())) return true;
                    break;   // couldn't pay for shipping today
                }
            }
        }
        return false;
    }

    static SpecialItemData chip(CargoStackAPI stack) {
        SpecialItemData data = stack.isSpecialStack() && stack.getSize() >= 1f ? stack.getSpecialDataIfSpecial() : null;
        return data != null && data.getId().startsWith("IndEvo_vpc_") ? data : null;
    }

    /** A chip this building can use is on its way to the colony. */
    static boolean chipComing(MarketAPI m, Industry ind) {
        for (CAStores.Shipment sh : CAData.get().shipments()) {
            if (sh.special == null || !m.getId().equals(sh.to) || !sh.special.getId().startsWith("IndEvo_vpc_")) continue;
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

    /** Lifts a Labour Restrictions edict Autopilot enacted, free of IndEvo's early-removal unrest (its minimum time has run). */
    static boolean liftLabour(List<MarketAPI> markets) {
        for (MarketAPI m : markets) {
            if (CAMark.at(LABOUR_MARK + m.getId()) == null) continue;
            MarketConditionAPI mc = m.getCondition(LABOUR);
            if (mc == null || !(mc.getPlugin() instanceof EdictAPI)) {   // gone: you lifted it, so it isn't enacted again for the hold
                CAMark.clear(LABOUR_MARK + m.getId());
                CAMark.set(LABOUR_HOLD + m.getId(), CAMark.now());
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

    /** The edict this colony should run, or null. Harsh edicts (forced labour, cleansing, single-child) are never automated; Labour Restrictions only as a stability fix (0.3.40.0). */
    static String wantedEdict(MarketAPI m, CAData.Profile prof) {
        // 0.3.38.0: Lockdown cuts output to 30% for 93 days, so only while the colony is under siege or invasion
        if (CAThreat.isHigh(m) && (CASiege.held(m) || (m.getStarSystem() != null && CASiege.incoming(m.getStarSystem()) != null))) return "IndEvo_edict_lockdown";
        // 0.3.40.0: Labour Restrictions (+4 stability, -1 on every industry line) while the colony is under its stability floor
        if (CAStability.below(m) && !m.isFreePort() && !labourHeld(m)) return LABOUR;
        if (prof == CAData.Profile.WAR) return "IndEvo_edict_deadlines";
        if (prof == CAData.Profile.GROWTH && m.getSize() < 5) return "IndEvo_edict_forced_reloc";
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
                    String reason = null;
                    try { reason = e.getUnavailableReason(m); } catch (Throwable ignored) { }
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

    /** Estimated value of a specialty: the specialised commodity at about 1.5x, or everything at 1x for the base type. */
    static float specialtyValue(MarketAPI m, String sub, java.util.Map<String, Integer> deficit) {
        if (sub.equals("base_mining"))
            return commodityValue(m, "ore", deficit) + commodityValue(m, "rare_ore", deficit) + commodityValue(m, "volatiles", deficit) + commodityValue(m, "organics", deficit);
        if (sub.equals("base_refining")) return commodityValue(m, "metals", deficit) + commodityValue(m, "rare_metals", deficit);
        String com = sub.equals("ore_mining") ? "ore" : sub.equals("rare_mining") ? "rare_ore" : sub.equals("volatile_mining") ? "volatiles"
                : sub.equals("organics_mining") ? "organics" : sub.equals("ore_refining") ? "metals" : sub.equals("rare_refining") ? "rare_metals" : null;
        return com == null ? 0f : 1.5f * commodityValue(m, com, deficit);
    }

    /** 0.3.9.1 (H M6): days a switched specialty is kept before Auto looks at it again (a switch costs about 50,000). */
    static final float SWITCH_HOLD_DAYS = 90f;

    static boolean specialize(CASettings s, List<MarketAPI> markets) {
        java.util.Map<String, Integer> deficit = CAEngine.empireDeficits();
        long now = CAMark.now();
        for (MarketAPI m : markets) {
            for (String id : new String[]{"IndEvo_SwitchableMining", "IndEvo_SwitchableRefining"}) {
                Industry ind = m.getIndustry(id);
                if (!(ind instanceof SwitchableIndustryAPI) || !ind.isFunctional() || ind.isBuilding() || ind.isUpgrading()) continue;
                if (CAData.get().colony(m.getId()).locks.contains(id)) continue;
                String mark = "specialty:" + m.getId() + ":" + id;   // 0.3.9.1 (H M6): no switching back and forth
                Long at = CAMark.at(mark);
                if (at != null && now >= at && CAMark.days(at, now) < SWITCH_HOLD_DAYS) continue;
                SwitchableIndustryAPI sw = (SwitchableIndustryAPI) ind;
                if (!sw.canChange() || sw.getCurrent() == null) continue;
                float current = specialtyValue(m, sw.getCurrent().getId(), deficit);
                SubIndustryData best = null; float bestV = current * 1.15f;
                for (SubIndustryData data : sw.getIndustryList()) {
                    if (data.id.equals(sw.getCurrent().getId())) continue;
                    SubIndustryAPI inst = data.newInstance();
                    inst.init(ind);
                    if (!inst.isAvailableToBuild()) continue;
                    float v = specialtyValue(m, data.id, deficit);
                    if (v > bestV) { bestV = v; best = data; }
                }
                if (best == null) continue;
                float fee = CABudget.constructionFee(s, best.cost);
                if (best.cost + fee > CABudget.available(s) || CABuild.credits() < best.cost + fee) return false;
                sw.setCurrent(best.newInstance(), false);
                CABudget.pay(s, null, best.cost, fee, 0f);
                CAMark.set(mark, now);   // 0.3.9.1 (H M6)
                CALog.did(m.getName() + ": Switched " + ind.getCurrentName() + " to " + best.name + " for " + Misc.getDGSCredits(best.cost)
                        + ". Estimated " + CAEngine.credits(bestV) + "/month, current " + CAEngine.credits(current) + ".");
                return true;
            }
        }
        return false;
    }
}