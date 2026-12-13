package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.RepLevel;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.impl.campaign.ids.Factions;
import com.fs.starfarer.api.util.Misc;
import exerelin.campaign.AllianceManager;
import exerelin.campaign.PlayerFactionStore;
import exerelin.campaign.alliances.Alliance;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 0.3.75.0: the Ally goal ends in an alliance. Until now Ally raised relations and never attacked, and an alliance was
 * left to you (one log line for an offer in the intel). Now, once a faction on Ally meets the terms Nexerelin's own dialog
 * has for it, Autopilot asks first (a decision, kind "alliance", held 180 days after a rejection). On your approval an
 * envoy goes to the faction's nearest market, the days a shipment takes there. On arrival the terms are checked again and
 * the alliance is made through Nexerelin, as its dialog option does:
 *   FORM    neither of you is in an alliance, relations Friendly or better: a new alliance of the two.
 *   JOIN    it is in an alliance and you aren't; no member is hostile to you and the members' relations with you average
 *           Welcoming or better: your faction joins.
 *   INVITE  you are in an alliance and it isn't; the same test for it against your alliance, and its alignment fits:
 *           it joins yours.
 * Two different alliances (a switch or a merger) stay your call. Only for your own faction (no commission).
 * Saved state: one CAMark stamp per envoy on its way (ENVOY + faction id). Nexerelin only (CADiplomacy.run).
 */
public final class CAAlliance {
    private CAAlliance() { }

    static final int NONE = 0, FORM = 1, JOIN = 2, INVITE = 3;
    static final String KIND = "alliance", KEY = "alliance:", ENVOY = "ally:envoy:";

    /** Pure: which of Nexerelin's alliance options is open. trusted: its test for the one joining against the alliance joined. */
    static int option(boolean youIn, boolean theyIn, boolean same, boolean friendly, boolean trusted, boolean fits) {
        if (same) return NONE;
        if (!youIn && !theyIn) return friendly ? FORM : NONE;
        if (!youIn) return trusted ? JOIN : NONE;
        if (!theyIn) return trusted && fits ? INVITE : NONE;
        return NONE;
    }

    /** Pure: Nexerelin's test for joining an alliance (Nex_Alliance.enoughRepToJoin): no member hostile, the average at its line or better. */
    static boolean enough(boolean anyHostile, float average, float line) { return !anyHostile && average >= line; }

    /** Pure: "A", "A and B", "A, B and C"; past four names the rest are counted. */
    static String list(List<String> names) {
        int n = names.size();
        if (n == 0) return "";
        if (n == 1) return names.get(0);
        int shown = Math.min(n, 4);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < shown; i++) {
            if (i > 0) b.append(i == shown - 1 && shown == n ? " and " : ", ");
            b.append(names.get(i));
        }
        if (shown < n) b.append(" and ").append(n - shown).append(" more");
        return b.toString();
    }

    /** Pure: the decision's title. */
    static String title(int option, String faction, String alliance) {
        if (option == FORM) return "Form an alliance with " + faction;
        if (option == JOIN) return "Join " + faction + "'s alliance, " + alliance;
        return "Invite " + faction + " into your alliance, " + alliance;
    }

    /** Pure: what the envoy does, for the decision. */
    static String what(int option, String faction, String market, String alliance, int days) {
        String does = option == FORM ? "form a new alliance with " + faction
                : option == JOIN ? "bring your faction into " + alliance : "invite " + faction + " into " + alliance;
        return "An envoy will travel to " + market + " and " + does + ". The trip takes " + days + " days.";
    }

    /** Pure: the wars an alliance can bring: the factions its members fight that you don't. */
    static String wars(String who, List<String> enemies) {
        if (enemies.isEmpty()) return "Allies vote on joining each other's wars. " + who + " has no war that isn't yours already.";
        return "Allies vote on joining each other's wars, and " + who + " is at war with " + list(enemies) + ".";
    }

    /** Pure: the log line when the alliance is made. */
    static String done(int option, String faction, String alliance) {
        if (option == FORM) return faction + ": Alliance formed, " + alliance + ".";
        if (option == JOIN) return faction + ": Your faction joined its alliance, " + alliance + ".";
        return faction + ": Joined your alliance, " + alliance + ".";
    }

    static boolean enough(String factionId, Alliance al) {
        FactionAPI f = Global.getSector().getFaction(factionId);
        boolean hostile = false;
        for (String member : al.getMembersCopy()) if (f.isHostileTo(member)) hostile = true;
        return enough(hostile, al.getAverageRelationshipWithFaction(factionId), AllianceManager.MIN_RELATIONSHIP_TO_STAY);
    }

    /** The option open with this faction now. */
    static int option(FactionAPI f, String pid) {
        String fid = f.getId();
        if (AllianceManager.INVALID_FACTIONS.contains(fid) || Misc.getFactionMarkets(f).isEmpty()) return NONE;
        Alliance pa = AllianceManager.getFactionAlliance(pid), fa = AllianceManager.getFactionAlliance(fid);
        boolean youIn = pa != null, theyIn = fa != null;
        boolean friendly = Global.getSector().getFaction(pid).getRelationshipLevel(fid).isAtWorst(RepLevel.FRIENDLY);
        boolean trusted = !youIn && theyIn ? enough(pid, fa) : youIn && !theyIn && enough(fid, pa);
        boolean fits = youIn && !theyIn && AllianceManager.isAlignmentCompatible(fid, pa);
        return option(youIn, theyIn, youIn && theyIn && pa == fa, friendly, trusted, fits);
    }

    /** Where the envoy goes: the faction's market nearest your capital. */
    static MarketAPI market(FactionAPI f) { return CASpies.nearest(Misc.getFactionMarkets(f), CACapital.capital()); }

    static int days(MarketAPI to) { return Math.round(CAStores.days(CAStores.ly(CACapital.capital(), to))); }

    /** The factions this one (or its alliance, or yours for an invitation) fights that you don't. */
    static List<String> enemies(int option, FactionAPI f, String pid) {
        List<String> out = new ArrayList<String>();
        Set<String> side = new java.util.LinkedHashSet<String>();
        Alliance fa = AllianceManager.getFactionAlliance(f.getId());
        if (fa != null) side.addAll(fa.getMembersCopy());
        side.add(f.getId());
        FactionAPI you = Global.getSector().getFaction(pid);
        for (FactionAPI o : Global.getSector().getAllFactions()) {
            if (o.isPlayerFaction() || side.contains(o.getId()) || !o.isShowInIntelTab() || Misc.getFactionMarkets(o).isEmpty()) continue;
            if (o.isHostileTo(you)) continue;
            boolean fights = false;
            for (String m : side) if (o.isHostileTo(m)) fights = true;
            if (fights) out.add(o.getDisplayName());
        }
        return out;
    }

    static String allianceName(int option, FactionAPI f, String pid) {
        Alliance a = option == JOIN ? AllianceManager.getFactionAlliance(f.getId()) : option == INVITE ? AllianceManager.getFactionAlliance(pid) : null;
        return a == null ? "" : a.getName();
    }

    /** Daily (CADiplomacy.run): envoys that have arrived, then the asks. */
    public static void run(CAData d, CASettings s) {
        if (CALog.whatIf()) return;
        String pid = PlayerFactionStore.getPlayerFactionId();
        boolean own = Factions.PLAYER.equals(pid) && Misc.getCommissionFactionId() == null;
        long now = CAMark.now();
        for (String k : CAMark.keys(ENVOY)) {
            String fid = k.substring(ENVOY.length());
            FactionAPI f = null;
            try { f = Global.getSector().getFaction(fid); } catch (Throwable ignored) { }
            if (f == null || !own || s.stanceOf(fid) != CAStance.ALLY) {   // no longer your goal: the envoy comes home
                CAMark.clear(k);
                if (f != null) CALog.did(f.getDisplayName() + ": The alliance envoy was recalled.");
                continue;
            }
            MarketAPI to = market(f);
            Long at = CAMark.at(k);
            if (to != null && at != null && CAMark.days(at, now) < days(to)) continue;
            CAMark.clear(k);
            int opt = to == null ? NONE : option(f, pid);
            String made = null;
            try { made = opt == NONE ? null : make(opt, pid, f); }
            catch (Throwable t) { CAStep.warn("alliances", "making the alliance with " + fid + " failed", t); }
            CALog.did(made != null ? made : f.getDisplayName() + ": The envoy came back without an alliance. Nexerelin's terms for one are no longer met.", true);
            if (made == null) CAMark.set("askno:" + KEY + fid, now);   // 0.3.79.7: held like a rejection, so the ask doesn't come back the next day
        }
        if (!own) return;
        for (FactionAPI f : Global.getSector().getAllFactions()) {
            final String fid = f.getId();
            if (f.isPlayerFaction() || s.stanceOf(fid) != CAStance.ALLY || CAMark.at(ENVOY + fid) != null) continue;
            try {
                int opt = option(f, pid);
                MarketAPI to = opt == NONE ? null : market(f);
                if (to == null) continue;
                String name = f.getDisplayName(), al = allianceName(opt, f, pid);
                String who = opt == JOIN ? al : name;
                CAApprovals.offer(KEY + fid, KIND, null, title(opt, name, al), 0f, 0f, null, () -> approve(fid),
                        what(opt, name, to.getName(), al, days(to)), wars(who, enemies(opt, f, pid)));
            } catch (Throwable t) { CAStep.warn("alliances", "the alliance check for " + fid + " failed", t); }
        }
    }

    /** Your approval: the terms again, then the envoy leaves. Null when sent, else why not. */
    static String approve(String fid) {
        FactionAPI f = Global.getSector().getFaction(fid);
        String pid = PlayerFactionStore.getPlayerFactionId();
        if (!Factions.PLAYER.equals(pid) || Misc.getCommissionFactionId() != null) return "Not sent: your faction is under a commission";
        if (CAData.get().settings.stanceOf(fid) != CAStance.ALLY) return "Not sent: " + f.getDisplayName() + " is no longer on Ally";
        MarketAPI to = option(f, pid) == NONE ? null : market(f);
        if (to == null) return "Not sent: " + f.getDisplayName() + " no longer meets Nexerelin's terms for an alliance";
        CAMark.set(ENVOY + fid, CAMark.now());
        CALog.did(f.getDisplayName() + ": Alliance envoy sent to " + to.getName() + ", " + days(to) + " days.", true);
        return null;
    }

    /** The alliance, made as Nexerelin's dialog option makes it (Nex_Alliance form, join, invite). Null when Nexerelin made none. */
    static String make(int opt, String pid, FactionAPI f) {
        String fid = f.getId();
        if (opt == FORM) {
            Alliance a = AllianceManager.createAlliance(pid, fid, AllianceManager.getBestAlignment(pid, fid));
            return a == null ? null : done(FORM, f.getDisplayName(), a.getName());
        }
        Alliance a = AllianceManager.getFactionAlliance(opt == JOIN ? fid : pid);
        if (a == null) return null;
        AllianceManager.joinAllianceStatic(opt == JOIN ? pid : fid, a);
        return done(opt, f.getDisplayName(), a.getName());
    }
}
