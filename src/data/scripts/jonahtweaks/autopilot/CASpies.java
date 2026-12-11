package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.RepLevel;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.impl.campaign.ids.Conditions;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.impl.campaign.ids.Industries;
import com.fs.starfarer.api.impl.campaign.ids.Ranks;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;
import exerelin.campaign.AllianceManager;
import exerelin.campaign.CovertOpsManager;
import exerelin.campaign.DiplomacyManager;
import exerelin.campaign.diplomacy.DiplomacyBrain;
import exerelin.campaign.fleets.InvasionFleetManager;
import exerelin.campaign.intel.agents.AgentIntel;
import exerelin.campaign.intel.agents.CounterInsurgency;
import exerelin.campaign.intel.agents.CovertActionIntel;
import exerelin.campaign.intel.agents.FindPirateBase;
import exerelin.campaign.intel.agents.InfiltrateCell;
import exerelin.campaign.intel.agents.InstigateRebellion;
import exerelin.campaign.intel.agents.LowerRelations;
import exerelin.campaign.intel.agents.RaiseRelations;
import exerelin.campaign.intel.agents.SabotageIndustry;
import exerelin.campaign.intel.fleets.OffensiveFleetIntel;
import exerelin.campaign.intel.rebellion.RebellionIntel;
import exerelin.utilities.NexConfig;
import exerelin.utilities.NexFactionConfig;

import java.util.*;

/**
 * Nexerelin agents (setting "Agents", off before setup). Only agents Autopilot recruited, or ones you hand over on the
 * empire panel's Mod features page, are given orders; the rest are left alone, and you can take any of them back. Each
 * agent has a role, the way a player sets theirs up (0.2.37.0):
 * - Security (the first): Nexerelin's own defensive operations, in the order its Internal security mode runs them:
 *   Counter-Insurgency on a rebellion, Infiltrate Cell on an active Pather cell, Find Pirate Base for a hidden base.
 * - Relations (the second, recruited once the budget allows): Raise Relations with your preferred factions, picked like
 *   ambassadors (Administrators and ambassadors: High priority first, then the ambassador focus, up to "Stop raising a
 *   faction at"), never one at war with you.
 * - Offense (only with "Defense and offense"): Sabotage Industry on a military industry of the faction set under "Offense
 *   target" (whoever attacks you, a random enemy, or one you pick), only factions already hostile to you, never allies, a
 *   ceasefire or your commissioner, at 60% estimated success or better, alert 0.2 or lower, one operation per faction.
 * An agent only gets operations its type can run (Nexerelin's agentConfig). Recruiting one costs Nexerelin's 12,000 plus
 * the convenience fee and takes RECRUIT_DAYS before the agent reports for duty; it never appears from nothing (before 0.2.37.0
 * one was created on the spot, the way Nexerelin's console command does). Operation costs and recruiting come out of the
 * monthly budget, never the credit reserve; Nexerelin pays salaries. Enemy operations the game doesn't show you are neither
 * shown nor used (they were before 0.2.37.0). Only person ids are saved, so the save loads without Nexerelin.
 * 0.3.0.0 (WS-E): relations follow the faction stances (CAStance; Ally, Friendly and Neutral also while hostile); sabotage
 * needs the War level and stance to allow it (CAWarPolicy.sabotageOk); the offense agent also instigates a rebellion at
 * the next Destroy invasion target and lowers relations between an Enemy or Destroy faction and its best friend; any
 * agent puts counter-insurgency at a conquered colony with strong rebels first.
 * 0.3.9.0: with Nexerelin's agent types the Saboteur can run neither of those two; the relations agent (a Negotiator) runs
 * them when offense is on and it has no faction to raise relations with.
 */
public class CASpies {
    public static final String MOD = "nexerelin";
    static final int HIRE_FEE = CATuning.AGENT_HIRE_FEE;   // 0.3.0.0 (A3): fee and days in CATuning
    static final float RECRUIT_DAYS = CATuning.AGENT_RECRUIT_DAYS;
    static final String SECURITY = "security", RELATIONS = "relations", OFFENSE = "offense";
    static final float MIN_SUCCESS = 60f, MAX_ALERT = 0.2f;
    static final String[] MILITARY = {Industries.HIGHCOMMAND, Industries.MILITARYBASE, Industries.PATROLHQ, Industries.HEAVYBATTERIES,
            Industries.GROUNDDEFENSES, Industries.MEGAPORT, Industries.SPACEPORT};

    public static boolean enabled() { return Global.getSettings().getModManager().isModEnabled(MOD); }

    /** 0.3.76.0: Nexerelin's Corvus mode (CAStations.blueprintOnly). */
    static boolean corvus() { return exerelin.campaign.SectorManager.getCorvusMode(); }

    /**
     * Pure (0.3.76.0): the order for raising relations: the stance first (Ally, Friendly, Neutral, Auto), then the faction
     * whose relations hold your station line (CAStations.heldBy), then the focus. Two Ally factions were served worst
     * relations first, so Diable Avionics, the station line, got no mission in two years next to a faction at war.
     */
    static float pickScore(int rank, float focus, boolean holdsLine) { return 100000f * rank + (holdsLine ? 50000f : 0f) + focus; }

    /** Daily, from CAAuto. */
    public static void run(CAData d, CASettings s) {
        if (!s.spyChecked) {   // 0.2.42.2: saves set up before Defense was recommended had agents off, so Pather cells went unanswered
            s.spyChecked = true;
            if (s.spyMode == 0) {
                s.spyMode = 1;
                CALog.did("Agents: set to Defense. One agent works security at your colonies: Pather cells, rebellions, "
                        + "hidden pirate bases. An idle agent of yours goes on it, or one is recruited. Setting: Settings, Security and diplomacy, Agents.", true);
            }
        }
        if (s.spyMode == 0 || Misc.getPlayerMarkets(false).isEmpty()) return;
        CovertOpsManager mgr = CovertOpsManager.getManager();
        if (mgr == null) return;
        adopt(d, s, mgr);   // 0.3.65.0
        List<AgentIntel> mine = managed(d, mgr);
        try { recall(d, s, mgr, mine); } catch (Throwable t) { CAStep.warn("agents", "recalling an agent failed", t); }
        arrive(d, mgr, mine);
        hire(d, s, mgr, mine);
        // 0.3.0.0 (WS-E, 06 section 4.9): a conquered colony where the rebels hold half or more gets counter-insurgency before other work
        List<MarketAPI> rebels = new ArrayList<MarketAPI>();
        try { rebels = CAConquest.rebelling(d); } catch (Throwable ignored) { }
        for (AgentIntel a : mine) {
            if (busy(mgr, a)) continue;
            String role = role(d, s, a);
            if (!rebels.isEmpty() && !SECURITY.equals(role)
                    && local(s, a, new CounterInsurgency(a, null, Global.getSector().getPlayerFaction(), null, true, null), rebels, "counterInsurgency", "counter-insurgency")) continue;
            if (SECURITY.equals(role)) defend(s, mgr, a);
            else if (RELATIONS.equals(role)) {
                // 0.3.9.0: with Nexerelin's agent types (on by default) only a Negotiator instigates a rebellion and only a
                // Negotiator or Hybrid lowers relations; the offense agent is a Saboteur. The relations agent runs both when
                // offense is on and it has no faction to raise relations with
                if (!relations(s, a) && offense(s) && !prepare(d, s, mgr, a)) isolate(d, s, mgr, a, mine);
            } else if (OFFENSE.equals(role)) {
                // 0.3.0.0 (WS-E, 06 section 4.10): rebellion at the next Destroy invasion target, sabotage, then isolating an Enemy or Destroy faction
                if (offense(s) && !prepare(d, s, mgr, a) && !attack(s, mgr, a, mine)) isolate(d, s, mgr, a, mine);
            }
        }
    }

    /**
     * 0.3.57.0: an agent of Auto Colonies' that is raising relations with a faction it would no longer be sent to is
     * recalled (CAStance.recallRaise). One save sent an agent to Hegemony 18 days before the player set Hegemony to Enemy
     * and declared war. The operation ran on, finished three months into the war, raised relations by 15 and ended the war.
     */
    static void recall(CAData d, CASettings s, CovertOpsManager mgr, List<AgentIntel> mine) {
        for (CovertActionIntel op : new ArrayList<CovertActionIntel>(mgr.getOngoingCovertActionsOfType(CovertActionIntel.class))) {
            if (!(op instanceof RaiseRelations) || op.isEnded() || op.isEnding() || op.getResult() != null || !mine.contains(op.getAgent())) continue;
            FactionAPI f = op.getTargetFaction();
            if (f == null || f.isPlayerFaction()) f = op.getThirdFaction();
            if (f == null || f.isPlayerFaction()) continue;
            int stance = s.stanceOf(f.getId());
            boolean hostile = f.isHostileTo(Factions.PLAYER);
            if (!CAStance.recallRaise(stance, hostile, CAStance.fromOldPriority(s, d, f.getId())) || !op.canAbort()) continue;
            op.abort();
            CALog.did("Agents: " + name(op.getAgent()) + " recalled from raising relations with " + f.getDisplayName()
                    + " (" + (CAStance.raiseRank(stance) < 0 ? CAStance.name(stance) : "at war") + ").", true);
        }
    }

    // ---- roles

    /** The role an agent has, giving it the first one free that its type can run: security, relations, then offense. */
    static String role(CAData d, CASettings s, AgentIntel a) {
        String id = a.getAgent().getId();
        String r = d.spyRoles().get(id);
        if (r != null) return r;
        Set<String> held = new HashSet<String>(d.spyRoles().values());
        if (!held.contains(SECURITY)) r = SECURITY;
        else if (!held.contains(RELATIONS) && canDo(a, "raiseRelations")) r = RELATIONS;
        else if (offense(s) && !held.contains(OFFENSE) && canDo(a, "sabotageIndustry")) r = OFFENSE;
        else r = canDo(a, "raiseRelations") ? RELATIONS : SECURITY;
        d.spyRoles().put(id, r);
        CALog.quiet("Agent " + name(a) + " (" + types(a) + ") takes the " + r + " role");   // 0.3.0.9: status, starsector.log only
        return r;
    }

    static String roleName(String r) {
        return SECURITY.equals(r) ? "security" : RELATIONS.equals(r) ? "relations" : OFFENSE.equals(r) ? "offense" : r;   // 0.3.0.0 (WS-F3 fix pass 2): the role's name
    }

    /** Every agent you have that still serves, whoever hired it. */
    static List<AgentIntel> agents(CovertOpsManager mgr) {
        List<AgentIntel> out = new ArrayList<AgentIntel>();
        for (AgentIntel a : mgr.getAgents()) if (!a.isDeadOrDismissed() && a.getAgent() != null) out.add(a);
        return out;
    }

    /** Pure (0.3.65.0): Autopilot takes an agent on: "Use your agents" is on, it isn't Autopilot's yet, and you didn't take it back. */
    static boolean adopts(boolean leaveYours, boolean autopilots, boolean takenBack) { return !leaveYours && !autopilots && !takenBack; }

    /**
     * 0.3.65.0: with "Use your agents" on, every agent you have is given orders: one you started with or hired yourself is
     * taken on the day it is seen. One you took back on the empire panel stays yours. An agent in the middle of an
     * operation finishes it first (busy agents get no orders).
     */
    static void adopt(CAData d, CASettings s, CovertOpsManager mgr) {
        Set<String> alive = new HashSet<String>();
        for (AgentIntel a : agents(mgr)) {
            String id = a.getAgent().getId();
            alive.add(id);
            if (!adopts(s.spyLeaveYours, d.spyAgents().contains(id), d.spyYours().contains(id))) continue;
            d.spyAgents().add(id);
            CALog.forget("spy:yours");
            CALog.did("Agents: " + name(a) + " (" + types(a) + ") taken on by Autopilot. Orders start when it is idle.");
        }
        d.spyYours().retainAll(alive);
    }

    /** The agents Autopilot gives orders to (hired by it or handed over); drops the ids of dismissed ones. */
    static List<AgentIntel> managed(CAData d, CovertOpsManager mgr) {
        List<AgentIntel> out = new ArrayList<AgentIntel>();
        Set<String> alive = new HashSet<String>();
        for (AgentIntel a : agents(mgr)) {
            if (d.spyAgents().contains(a.getAgent().getId())) { out.add(a); alive.add(a.getAgent().getId()); }
        }
        d.spyAgents().retainAll(alive);
        d.spyRoles().keySet().retainAll(alive);
        return out;
    }

    /** The agent's types as Nexerelin names them ("Negotiator", "Saboteur/Hybrid"), or "agent" without specializations. */
    static String types(AgentIntel a) {
        List<String> n = a.getSpecializationNames();
        return n == null || n.isEmpty() ? "agent" : String.join("/", n);
    }

    /** Empire panel buttons: "use" hands one of your agents to Autopilot, "back" takes one back. */
    static void handle(CAData d, String action, String personId) {
        CovertOpsManager mgr = CovertOpsManager.getManager();
        if (mgr == null) return;
        for (AgentIntel a : agents(mgr)) {
            if (!a.getAgent().getId().equals(personId)) continue;
            if ("use".equals(action)) {
                d.spyAgents().add(personId);
                d.spyYours().remove(personId);   // 0.3.65.0
                CALog.forget("spy:yours");
                CALog.did("Agents: " + name(a) + " (" + types(a) + ") handed to Autopilot. Orders start when it is idle.");
            } else {
                d.spyAgents().remove(personId);
                d.spyRoles().remove(personId);
                d.spyYours().add(personId);   // 0.3.65.0: "Use your agents" leaves it with you
                CALog.quiet("Agent " + name(a) + " is yours again; Autopilot won't give it orders");   // 0.3.0.9: left alone, starsector.log only
            }
        }
    }

    /** True while the agent is travelling, injured or running an operation. */
    static boolean busy(CovertOpsManager mgr, AgentIntel a) {
        if (a.getMarket() == null) return true;
        for (CovertActionIntel op : mgr.getOngoingCovertActionsOfType(CovertActionIntel.class))
            if (op.getAgent() == a && !op.isEnded() && !op.isEnding() && op.getResult() == null) return true;
        return false;
    }

    static boolean canDo(AgentIntel a, String defId) {
        CovertOpsManager.CovertActionDef def = CovertOpsManager.getDef(defId);
        return def != null && (!NexConfig.useAgentSpecializations || def.canAgentExecute(a));
    }

    static String name(AgentIntel a) { return a.getAgent().getNameString(); }

    // ---- defense

    static boolean defend(CASettings s, CovertOpsManager mgr, AgentIntel a) {
        FactionAPI pf = Global.getSector().getPlayerFaction();
        List<MarketAPI> mine = Misc.getPlayerMarkets(false);
        if (local(s, a, new CounterInsurgency(a, null, pf, null, true, null), mine, "counterInsurgency", "counter-insurgency")) return true;
        if (local(s, a, new InfiltrateCell(a, null, pf, null, true, null), mine, "infiltrateCell", "infiltrating the Pather cell")) return true;
        return local(s, a, new FindPirateBase(a, null, pf, true, null), mine, "findPirateBase", "finding the pirate base");
    }

    /** One of Nexerelin's own defensive orders at the closest colony that needs it, if the budget allows. */
    static boolean local(CASettings s, AgentIntel a, CovertActionIntel template, List<MarketAPI> mine, String defId, String what) {
        if (!canDo(a, defId)) return false;
        List<MarketAPI> list = new ArrayList<MarketAPI>(mine);
        list.removeAll(a.getOtherAgentActionTargets(template.getClass()));
        MarketAPI target = a.getClosestMarketForAction(list, template);
        if (target == null) return false;
        template.setMarket(target);
        template.setTargetFaction(target.getFaction());
        int cost = template.getCost();
        String key = "spy:" + defId + ":" + target.getId();
        if (cost > CABudget.available(s)) {
            if (CALog.once(key)) CALog.think(target.getName() + ": Agents: " + name(a) + " waits for budget for " + what + " (" + Misc.getDGSCredits(cost) + ").");
            return false;
        }
        if (template instanceof CounterInsurgency) a.issueCOINOrder(target);
        else if (template instanceof InfiltrateCell) a.issueCellKillOrder(target);
        else a.issueBaseFindOrder(target);   // these charge the credits themselves
        CABudget.charge(s, cost, 0f, 0f);
        CALog.forget(key);
        CALog.did(target.getName() + ": Agents: " + name(a) + " sent for " + what + (cost > 0 ? " (" + Misc.getDGSCredits(cost) + ")" : "") + ".");
        return true;
    }

    /**
     * Raise Relations with your preferred faction, picked as ambassadors are (CAIndEvo): High priority first, Ignore never,
     * Priority list only if that's the focus, else by the focus (worst relations, strongest, nearest), never at war with you
     * and never past "Stop raising a faction at".
     * 0.3.0.0 (WS-E, 06 sections 4.3 and 4.10): picked by stance (CAStance): Ally first (never stops), then Friendly (up to the
     * stop line), then Neutral (only while below 0), then Auto by the focus as before; Rival, Enemy and Destroy never. Ally,
     * Friendly and Neutral are raised also while hostile: the paid way out of a war (CAStance.raiseWhileHostile), except a
     * stance from a 0.2.45 priority you haven't set since (0.3.0.0 fix, CAStance.fromOldPriority).
     */
    static boolean relations(CASettings s, AgentIntel a) {
        if (!canDo(a, "raiseRelations")) return false;
        FactionAPI pf = Global.getSector().getPlayerFaction();
        float stopAt = CASettings.STOP_VALUES[Math.max(0, Math.min(3, s.ambassadorStopAt))];
        Map<String, Float> strength = new HashMap<String, Float>(), near = new HashMap<String, Float>();
        List<MarketAPI> mine = Misc.getPlayerMarkets(false);
        for (MarketAPI o : Global.getSector().getEconomy().getMarketsCopy()) {
            if (o.isPlayerOwned() || o.getFaction() == null || o.isHidden()) continue;
            String fid = o.getFactionId();
            strength.put(fid, (strength.containsKey(fid) ? strength.get(fid) : 0f) + o.getSize());
            for (MarketAPI pm : mine) {
                if (pm.getPrimaryEntity() == null || o.getPrimaryEntity() == null) continue;
                if (Misc.getDistanceLY(pm.getPrimaryEntity(), o.getPrimaryEntity()) <= 10f) { near.put(fid, (near.containsKey(fid) ? near.get(fid) : 0f) + 1f); break; }
            }
        }
        FactionAPI best = null; float bestScore = -1e9f;
        String line = CAStations.heldBy(s);   // 0.3.76.0
        for (String fid : strength.keySet()) {
            FactionAPI f = Global.getSector().getFaction(fid);
            if (f == null || f.isPlayerFaction()) continue;
            int stance = s.stanceOf(fid);
            // at war is your call, unless Ally, Friendly or Neutral; 0.3.0.0 (fix): a stance from a 0.2.45 priority you haven't set
            // since keeps 0.2.45's rule (never while hostile)
            if (f.isHostileTo(Factions.PLAYER) && !CAStance.raiseWhileHostile(stance, CAStance.fromOldPriority(s, CAData.get(), fid))) continue;
            int rank = CAStance.raiseRank(stance);
            if (rank < 0 || (s.ambassadorFocus == 3 && rank < 1)) continue;   // Priority list only: the stances you set
            float rel = pf.getRelationship(fid);
            if (rel >= CAStance.raiseUntil(stance, stopAt) || !RaiseRelations.canModifyRelations(f, a)) continue;
            float score = s.ambassadorFocus == 1 ? strength.get(fid) : s.ambassadorFocus == 2 ? (near.containsKey(fid) ? near.get(fid) : 0f) : -rel * 100f;
            score = pickScore(rank, score, fid.equals(line));   // Ally, then Friendly, then Neutral, then Auto
            if (score > bestScore) { bestScore = score; best = f; }
        }
        if (best == null) return false;
        MarketAPI target = nearest(Misc.getFactionMarkets(best), a.getMarket());
        if (target == null) return false;
        RaiseRelations op = new RaiseRelations(a, target, pf, best, pf, true, new HashMap<String, Object>());
        int cost = op.getCost();
        String key = "spy:rel:" + best.getId();
        if (cost > CABudget.available(s)) {
            if (CALog.once(key)) CALog.think("Agents: " + name(a) + " waits for budget to raise relations with " + best.getDisplayName() + " (" + Misc.getDGSCredits(cost) + ").");
            return false;
        }
        order(a, op, target, cost);
        CABudget.pay(s, null, cost, 0f, 0f);   // 0.3.0.0 (C12 fix): the cost leaves the credits here, once
        CALog.forget(key);
        CALog.did("Agents: " + name(a) + " sent to " + target.getName() + " to raise relations with " + best.getDisplayName() + " (" + Misc.getDGSCredits(cost) + ")."
                + (best.getId().equals(line) ? " Its stations need Welcoming relations at planets." : ""));
        return true;
    }

    /** A remote order the way Nexerelin queues one: travel there, then the operation starts on arrival. 0.3.0.0 (C12 fix): the caller pays the cost with CABudget.pay. */
    static void order(AgentIntel a, CovertActionIntel op, MarketAPI target, int cost) {
        a.issueTravelOrderIfNeeded(target);
        op.init();
        a.addAction(op);
        if (target == a.getMarket()) op.activate();
    }

    static MarketAPI nearest(List<MarketAPI> markets, MarketAPI from) {
        MarketAPI best = null; float bestD = Float.MAX_VALUE;
        for (MarketAPI m : markets) {
            if (m.isHidden() || !m.isInEconomy() || m.getPrimaryEntity() == null) continue;
            float dist = from == null ? 0f : Misc.getDistanceLY(m.getLocationInHyperspace(), from.getLocationInHyperspace());
            if (dist < bestD) { bestD = dist; best = m; }
        }
        return best;
    }

    // ---- offense

    /**
     * A faction operations may target: hostile to you, not allied, no ceasefire, not your commissioner, allows agent actions.
     * 0.3.0.0 (WS-E, 06 section 5 step 11): and the War level and its stance allow sabotage (CAWarPolicy.sabotageOk): an Auto
     * faction from Retaliate (0.2.45's offense), Rival and up from Hold them down; never Ally, Friendly or Neutral.
     */
    static boolean allowed(FactionAPI f) {
        if (f == null || f.isPlayerFaction() || !f.isHostileTo(Factions.PLAYER)) return false;
        NexFactionConfig conf = NexConfig.getFactionConfig(f.getId());
        if (conf != null && !conf.allowAgentActions) return false;
        FactionAPI comm = Misc.getCommissionFaction();
        if (comm != null && (comm == f || !f.isHostileTo(comm))) return false;   // operations resolve as your commissioner
        if (AllianceManager.areFactionsAllied(f.getId(), Factions.PLAYER)) return false;
        DiplomacyManager dm = DiplomacyManager.getManager();
        DiplomacyBrain brain = dm == null ? null : dm.getDiplomacyBrain(f.getId());
        if (brain != null && brain.hasCeasefireWith(Factions.PLAYER)) return false;
        CAData d = CAData.get();
        String rival = rival(d, d.settings);
        return CAWarPolicy.sabotageOk(CAWar.effective(d, d.settings, f, rival), CAWar.stance(d.settings, f.getId(), rival));
    }

    /**
     * 0.3.0.9: CAWar.autoRival kept for the game day (it reads every market against every colony of yours), and the day it was
     * worked out. CAReset.onLoad clears both.
     */
    static String rivalCache;
    static int rivalDay = Integer.MIN_VALUE;

    /**
     * 0.3.0.9: CAWar.autoRival once a game day, for allowed() and atWar(), which run for every faction and market an agent
     * looks at. With "Pick rivals automatically" off there is none and nothing is kept.
     */
    static String rival(CAData d, CASettings s) {
        if (s == null || !s.warAutoRivals) return null;
        int today = CATime.today();
        if (today != rivalDay) { rivalCache = CAWar.autoRival(d, s); rivalDay = today; }
        return rivalCache;
    }

    /** Enemy and Destroy factions that operations may target (isolation, rebellion), from War level Hold them down. */
    static boolean atWar(CAData d, CASettings s, FactionAPI f) {
        if (!allowed(f)) return false;
        String rival = rival(d, s);
        return CAStance.wantsWar(CAWar.stance(s, f.getId(), rival)) && CAWar.effective(d, s, f, rival) >= CAWarPolicy.HOLD;
    }

    /** Whether one of your agents already works on this faction (one operation per faction). */
    static boolean working(CovertOpsManager mgr, List<AgentIntel> mine, FactionAPI f) {
        for (CovertActionIntel op : mgr.getOngoingCovertActionsOfType(CovertActionIntel.class)) {
            if (op.isPlayerInvolved() && !op.isEnded() && mine.contains(op.getAgent()) && op.getTargetFaction() == f
                    && !(op instanceof exerelin.campaign.intel.agents.Travel)) return true;
        }
        return false;
    }

    /**
     * 0.3.0.0 (WS-E, 06 section 4.10): Instigate Rebellion at the market Auto Colonies would invade next of a Destroy faction
     * (CAConquest.nextDestroyTarget), before the fleets arrive. Offense role, never in Low profile, paid from the budget.
     */
    static boolean prepare(CAData d, CASettings s, CovertOpsManager mgr, AgentIntel a) {
        if (!canDo(a, "instigateRebellion")) return false;
        MarketAPI m;
        try { m = CAConquest.nextDestroyTarget(d, s, rival(d, s)); } catch (Throwable t) { return false; }   // 0.3.9.0: the day's kept rival
        if (m == null || !atWar(d, s, m.getFaction()) || RebellionIntel.isOngoing(m)) return false;
        if (m.getStabilityValue() > InstigateRebellion.MAX_STABILITY) return false;   // Nexerelin's dialog allows it only up to stability 6
        if (working(mgr, managed(d, mgr), m.getFaction())) return false;
        FactionAPI pf = Global.getSector().getPlayerFaction();
        InstigateRebellion op = new InstigateRebellion(a, m, pf, m.getFaction(), true, new HashMap<String, Object>());
        if (success(op, m) < MIN_SUCCESS) return false;
        int cost = op.getCost();
        String key = "spy:rebellion:" + m.getId();
        if (cost > CABudget.available(s)) {
            if (CALog.once(key)) CALog.think("Agents: " + name(a) + " waits for budget to instigate a rebellion at " + m.getName() + " (" + Misc.getDGSCredits(cost) + ").");
            return false;
        }
        order(a, op, m, cost);
        CABudget.pay(s, null, cost, 0f, 0f);   // 0.3.0.0 (C12 fix): the cost leaves the credits here, once
        CALog.forget(key);
        CALog.did("Agents: " + name(a) + " sent to instigate a rebellion at " + m.getName() + " (" + Misc.getDGSCredits(cost) + "). "
                + m.getFaction().getDisplayName() + ", Obliterate. Next invasion target.");
        return true;
    }

    /**
     * 0.3.0.0 (WS-E, 06 section 4.10): isolating an Enemy or Destroy faction: Lower Relations between it and its best friend
     * (the highest relation among factions not allied with it), never with a faction you have as Ally or Friendly. Offense
     * role, never in Low profile, paid from the budget.
     */
    static boolean isolate(CAData d, CASettings s, CovertOpsManager mgr, AgentIntel a, List<AgentIntel> mine) {
        if (!canDo(a, "lowerRelations")) return false;
        FactionAPI pf = Global.getSector().getPlayerFaction();
        for (FactionAPI f : Global.getSector().getAllFactions()) {
            if (!atWar(d, s, f) || working(mgr, mine, f)) continue;
            FactionAPI friend = null; float best = -2f;
            for (FactionAPI o : Global.getSector().getAllFactions()) {
                if (o == f || o.isPlayerFaction() || o.isNeutralFaction() || !o.isShowInIntelTab() || Misc.getFactionMarkets(o).isEmpty()) continue;
                if (CAStance.friendly(s.stanceOf(o.getId())) || AllianceManager.areFactionsAllied(o.getId(), f.getId())) continue;
                // 0.3.9.7 (E4): a failed operation lowers your relations with the third faction
                if (s.stanceOf(o.getId()) <= CAStance.NEUTRAL || CAWar.allied(o) || o == Misc.getCommissionFaction()) continue;
                float rel = f.getRelationship(o.getId());
                if (rel > best) { best = rel; friend = o; }
            }
            if (friend == null || best <= 0f) continue;   // no friend to turn against it
            MarketAPI m = nearest(Misc.getFactionMarkets(f), a.getMarket());
            if (m == null) continue;
            LowerRelations op = new LowerRelations(a, m, pf, f, friend, true, new HashMap<String, Object>());
            int cost = op.getCost();
            String key = "spy:isolate:" + f.getId();
            if (cost > CABudget.available(s)) {
                if (CALog.once(key)) CALog.think("Agents: " + name(a) + " waits for budget to turn " + friend.getDisplayName() + " against " + f.getDisplayName() + " (" + Misc.getDGSCredits(cost) + ").");
                return false;
            }
            order(a, op, m, cost);
            CABudget.pay(s, null, cost, 0f, 0f);   // 0.3.0.0 (C12 fix): the cost leaves the credits here, once
            CALog.forget(key);
            CALog.did("Agents: " + name(a) + " sent to " + m.getName() + " to turn " + friend.getDisplayName() + " against " + f.getDisplayName()
                    + " (" + CAStance.name(s.stanceOf(f.getId())) + ", " + Misc.getDGSCredits(cost) + ").");
            return true;
        }
        return false;
    }

    static boolean allowed(MarketAPI m) { return m != null && !m.isHidden() && m.isInEconomy() && allowed(m.getFaction()); }

    static Industry military(MarketAPI m) {
        for (String id : MILITARY) {
            Industry ind = m.getIndustry(id);
            if (ind != null && ind.isFunctional() && ind.canBeDisrupted() && !ind.getSpec().hasTag(Industries.TAG_STATION)) return ind;
        }
        return null;
    }

    /**
     * What to sabotage, by the "Offense target" setting: a faction you picked (its military nearest your agents), a random
     * enemy faction, or (the default) the military of a market whose raid or invasion against you is on its way, else
     * Nexerelin's own military pick. Only factions offense may target (allowed). Null if nothing qualifies.
     */
    static Industry target(CovertOpsManager mgr, CASettings s) {
        if (s.spyTarget != null && !s.spyTarget.isEmpty() && !RANDOM.equals(s.spyTarget)) {
            FactionAPI f = Global.getSector().getFaction(s.spyTarget);
            return allowed(f) ? militaryOf(f) : null;
        }
        if (RANDOM.equals(s.spyTarget)) {
            List<FactionAPI> enemies = new ArrayList<FactionAPI>();
            for (FactionAPI f : Global.getSector().getAllFactions()) if (allowed(f)) enemies.add(f);
            Collections.shuffle(enemies);
            for (FactionAPI f : enemies) { Industry ind = militaryOf(f); if (ind != null) return ind; }
            return null;
        }
        InvasionFleetManager inv = InvasionFleetManager.getManager();
        if (inv != null) {
            for (OffensiveFleetIntel o : inv.getActiveIntelCopy()) {
                if (o.isEnded() || o.isEnding() || o.getTarget() == null || !o.getTarget().isPlayerOwned()) continue;
                MarketAPI from = o.getMarketFrom();
                if (!allowed(from)) continue;
                Industry ind = military(from);
                if (ind != null) return ind;
            }
        }
        Industry ind = mgr.pickMilitarySabotageTarget(Global.getSector().getPlayerFaction());
        return ind != null && allowed(ind.getMarket()) ? ind : null;
    }

    static final String RANDOM = "random";

    /** The biggest market of a faction with a military industry to sabotage, or null. */
    static Industry militaryOf(FactionAPI f) {
        Industry best = null; int bestSize = -1;
        for (MarketAPI m : Misc.getFactionMarkets(f)) {
            if (!allowed(m)) continue;
            Industry ind = military(m);
            if (ind != null && m.getSize() > bestSize) { bestSize = m.getSize(); best = ind; }
        }
        return best;
    }

    /** Estimated success in percent, as Nexerelin computes it (its own method is protected). */
    static float success(CovertActionIntel op, MarketAPI m) {
        CovertOpsManager.CovertActionDef def = op.getDef();
        int level = op.getLevel();
        float base = def.successChance * 100f;
        if (base <= 0f) return 0f;
        float chance = base + (100f - base) * 0.15f * (level - 1), mult = 1f;
        if (def.useIndustrySecurity) for (Industry ind : m.getIndustries()) mult *= CovertOpsManager.getIndustrySuccessMult(ind);
        if (def.useAlertLevel) mult *= Math.max(0f, 1f - CovertOpsManager.getAlertLevel(m));
        if (def.useIndustrySecurity && m.getAdmin() != null && m.getAdmin().isAICore()) mult *= 0.75f;
        return chance * mult;
    }

    static boolean attack(CASettings s, CovertOpsManager mgr, AgentIntel a, List<AgentIntel> mine) {
        if (!canDo(a, "sabotageIndustry")) return false;
        Industry ind = target(mgr, s);
        if (ind == null) return false;
        MarketAPI m = ind.getMarket();
        if (working(mgr, mine, m.getFaction())) return false;   // one operation per enemy faction (0.3.9.0: working(), the same test)
        if (CovertOpsManager.getAlertLevel(m) > MAX_ALERT) return false;
        FactionAPI pf = Global.getSector().getPlayerFaction();
        SabotageIndustry op = new SabotageIndustry(a, m, ind, pf, m.getFaction(), true, new HashMap<String, Object>());
        if (success(op, m) < MIN_SUCCESS) return false;
        int cost = op.getCost();
        String key = "spy:sabotage:" + m.getId();
        if (cost > CABudget.available(s)) {
            if (CALog.once(key)) CALog.think("Agents: " + name(a) + " waits for budget to sabotage " + ind.getCurrentName() + " at " + m.getName() + " (" + Misc.getDGSCredits(cost) + ").");
            return false;
        }
        order(a, op, m, cost);
        CABudget.pay(s, null, cost, 0f, 0f);   // 0.3.0.0 (C12 fix): the cost leaves the credits here, once
        CALog.forget(key);
        CALog.did("Agents: " + name(a) + " sent to sabotage " + ind.getCurrentName() + " at " + m.getName() + " (" + m.getFaction().getDisplayName()
                + ", " + Misc.getDGSCredits(cost) + "). About " + Math.round(success(op, m)) + " percent success.");
        return true;
    }

    // ---- recruiting

    /** Agents to keep: your setting, or Auto: security and relations, plus offense with "Defense and offense". */
    static int keep(CASettings s) { return s.spyKeep > 0 ? s.spyKeep : (offense(s) ? 3 : 2); }

    /** Defense and offense, unless Low profile is on: sabotage draws the faction it hits (0.2.43.0). */
    static boolean offense(CASettings s) { return s.spyMode == 2 && !CALowProfile.on(); }

    /** The roles to fill, in order: security, relations, then offense (only with offense on), up to keep(). */
    static List<String> wanted(CASettings s) {
        List<String> out = new ArrayList<String>();
        out.add(SECURITY);
        out.add(RELATIONS);
        if (offense(s)) out.add(OFFENSE);
        while (out.size() > keep(s)) out.remove(out.size() - 1);
        return out;
    }

    /** Recruits whose RECRUIT_DAYS are up report for duty. */
    static void arrive(CAData d, CovertOpsManager mgr, List<AgentIntel> mine) {
        Iterator<Map.Entry<String, Long>> it = d.spyRecruits().entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> e = it.next();
            if (Global.getSector().getClock().getElapsedDaysSince(e.getValue()) < RECRUIT_DAYS) continue;
            MarketAPI home = null;
            for (MarketAPI m : Misc.getPlayerMarkets(false)) if (!CAEngine.isOutpost(m) && (home == null || m.getSize() > home.getSize())) home = m;
            if (home == null) continue;   // no colony to report to yet
            String role = e.getKey();
            AgentIntel.Specialization spec = SECURITY.equals(role) ? AgentIntel.Specialization.HYBRID
                    : RELATIONS.equals(role) ? AgentIntel.Specialization.NEGOTIATOR : AgentIntel.Specialization.SABOTEUR;
            FactionAPI pf = Global.getSector().getPlayerFaction();
            PersonAPI p = pf.createRandomPerson();
            p.setRankId(Ranks.AGENT);
            p.setPostId(Ranks.POST_AGENT);
            AgentIntel a = new AgentIntel(p, pf, 1);
            if (NexConfig.useAgentSpecializations) a.addSpecialization(spec);
            a.setMarket(home);
            a.init();
            a.setImportant(true);
            d.spyAgents().add(p.getId());
            d.spyRoles().put(p.getId(), role);
            mine.add(a);
            it.remove();
            CALog.did("Agents: " + p.getNameString() + " (" + spec.getName() + ", level 1) reported for duty at " + home.getName() + ". Role: " + roleName(role)
                    + ". Salary " + Misc.getDGSCredits(AgentIntel.getSalary(1)) + " a month, paid by Nexerelin.", true);
        }
    }

    /**
     * Recruits for the first role in wanted() nobody holds or is being recruited for: security as soon as you have a colony,
     * the others once the month's budget has twice the cost to spare. Pays now; the agent reports RECRUIT_DAYS later.
     */
    static void hire(CAData d, CASettings s, CovertOpsManager mgr, List<AgentIntel> mine) {
        if (s.spyNoHiring) return;
        Set<String> held = new HashSet<String>();
        for (AgentIntel a : mine) { String r = d.spyRoles().get(a.getAgent().getId()); if (r != null) held.add(r); }
        held.addAll(d.spyRecruits().keySet());
        String role = null;
        for (String r : wanted(s)) if (!held.contains(r)) { role = r; break; }
        if (role == null || mine.size() + d.spyRecruits().size() >= keep(s)) return;
        // one of your own idle agents could take it. Security (0.2.42.2): Autopilot takes it over, since an unanswered Pather cell
        // wrecks a colony; you can take it back on the Mod features page. Other roles: don't pay for another, say how to hand it over
        for (AgentIntel a : agents(mgr)) {
            if (mine.contains(a) || busy(mgr, a)) continue;
            if (SECURITY.equals(role) && canDo(a, "infiltrateCell")) {
                d.spyAgents().add(a.getAgent().getId());
                d.spyRoles().put(a.getAgent().getId(), SECURITY);
                mine.add(a);
                CALog.did("Agents: your idle agent " + name(a) + " (" + types(a) + ") assigned to " + roleName(SECURITY)
                        + ". Take it back in the Autopilot panel: Empire, Mod features, Agents.", true);
                return;
            }
            if (CALog.once("spy:yours")) CALog.advise("Agents: your agent " + name(a) + " (" + types(a) + ") is idle. "   // 0.3.8.6: advice only
                    + "To hand it over: Let Autopilot use it, in the Autopilot panel: Empire, Mod features, Agents.");
            return;
        }
        if (mgr.getAgents().size() + d.spyRecruits().size() >= mgr.getMaxAgents().getModifiedInt()) {
            if (CALog.once("spy:max")) CALog.quiet("Agents: Nexerelin's agent limit is reached, so no agent was recruited (Officer Training and Officer Management raise it)");
            return;
        }
        float fee = CABudget.fee(s, HIRE_FEE * 0.1f), total = HIRE_FEE + fee;
        float room = CABudget.available(s);
        if (SECURITY.equals(role) ? total > room : 2f * total > room) {
            if (CALog.once("spy:hirebudget:" + role)) CALog.think("Agents: recruiting for " + roleName(role) + " waits for budget (" + Misc.getDGSCredits(total) + ").");
            return;
        }
        if (CABuild.credits() - total < s.reserve) return;
        // the hire cost and the fee in one payment (0.2.45.1: the fee was taken twice)
        CABudget.pay(s, null, HIRE_FEE, fee, 0f);
        d.spyRecruits().put(role, Global.getSector().getClock().getTimestamp());
        CALog.forget("spy:max"); CALog.forget("spy:yours");
        CALog.did("Agents: recruiting one for " + roleName(role) + " (" + Misc.getDGSCredits(total) + "). Reports for duty in " + Math.round(RECRUIT_DAYS) + " days.");
    }

    // ---- empire panel

    /** The Agents section of the empire panel's Mod features page: every agent you have, by type, with who gives it orders, and enemy operations. */
    static void render(TooltipMakerAPI t, CAData d, CASettings s) {
        java.awt.Color hl = Misc.getHighlightColor(), gray = Misc.getGrayColor();
        java.awt.Color base = Misc.getBasePlayerColor(), dark = Misc.getDarkPlayerColor();
        CATheme.heading(t, "Agents (Nexerelin)", 0f);
        CovertOpsManager mgr = CovertOpsManager.getManager();
        if (mgr == null) { t.addPara("Agents aren't running in this save.", gray, 6f); return; }
        if (s.spyMode == 0) t.addPara("Agents are off (Settings, Agents).", gray, 6f);
        else {   // 0.3.0.0 (WS-F3 fix): the mode as a readout under the heading
            CATheme.mode(t, CASettings.SPY_NAMES[Math.max(0, Math.min(2, s.spyMode))]);
            t.addPara("Recruiting: %s, keeping %s.", 4f, hl, s.spyNoHiring ? "off" : "on", "" + keep(s));
        }
        for (Map.Entry<String, Long> e : d.spyRecruits().entrySet()) {
            float left = Math.max(0f, RECRUIT_DAYS - Global.getSector().getClock().getElapsedDaysSince(e.getValue()));
            t.addPara("Recruiting for %s: %s days left.", 4f, hl, roleName(e.getKey()), "" + (int) Math.ceil(left));
        }
        // 0.3.0.0 (WS-F3 fix, research 04 section 7 #7): one line, the roles on hover (two paragraphs of 37 and 69 words)
        t.addPara("Roles in order: security, relations, then sabotage (with offense).", gray, 4f);
        CATheme.hover(t, "A recruit costs 12,000 plus the fee and takes " + Math.round(RECRUIT_DAYS) + " days.");
        List<AgentIntel> all = agents(mgr), mine = managed(d, mgr);
        if (all.isEmpty()) t.addPara(s.spyMode != 0 && !s.spyNoHiring ? "No agents. Autopilot hires one when there's work." : "No agents.", gray, 6f);
        for (AgentIntel a : all) {
            boolean auto = mine.contains(a);
            String role = auto ? d.spyRoles().get(a.getAgent().getId()) : null;
            String doing = !auto || s.spyMode == 0 ? "idle" : SECURITY.equals(role) ? "idle: nothing to secure"
                    : RELATIONS.equals(role) ? "idle: no faction to raise (or no budget)"
                    : OFFENSE.equals(role) ? "idle: no target at 60% or better" : "idle";
            for (CovertActionIntel op : mgr.getOngoingCovertActionsOfType(CovertActionIntel.class)) {
                if (op.getAgent() == a && !op.isEnded() && !op.isEnding() && op.getResult() == null) {
                    doing = op.getActionName(false) + (op.getMarket() != null ? " at " + op.getMarket().getName() : "");
                    break;
                }
            }
            t.addPara("%s, level %s %s: " + CALog.esc(doing) + (a.getMarket() != null ? " (at " + CALog.esc(a.getMarket().getName()) + ")" : "")
                    + ". %s", 8f, new java.awt.Color[]{hl, hl, hl, auto ? hl : gray},
                    name(a), "" + a.getLevel(), types(a), auto ? "Autopilot's" + (role != null ? ", " + roleName(role) : "") : "Yours");   // 0.3.8.6: no CALog.esc: plain addPara text and highlight values show as is
            t.addButton(auto ? "Take it back" : "Let Autopilot use it", new String[]{"agent", auto ? "back" : "use", a.getAgent().getId()},
                    base, dark, Alignment.MID, com.fs.starfarer.api.ui.CutStyle.TL_BR, 180f, 22f, 4f);
        }
    }
}
