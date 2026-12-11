package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.SpecialItemData;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.loading.IndustrySpecAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 0.3.73.0: stations follow the station line you picked. A colony's station kept its own line (CAStations.tierId), so a
 * line picked after the first stations went up only reached new colonies. Now, with a line picked by you (the Stations
 * row as your choice, not a mode's or a preset's), each Auto colony's station of another line is converted to the picked
 * line's station of the same tier for COST. The old station stays in place and working for DAYS, then the new one takes its
 * place the same day, with its AI core, colony item and improvement, so the colony is never without a station. One
 * conversion runs at a time. With Instant construction online a conversion is done the day it's paid, for its price again
 * at Instant construction's rate, one a day.
 * A conversion never starts or finishes while the colony is under siege or its station is in a battle, never below the
 * credit reserve, and waits while the station is being upgraded or is disrupted. Saved state: one CAMark stamp per running
 * conversion (MARK + market id).
 */
public final class CAStationConvert {
    private CAStationConvert() { }

    static final float COST = 200000f, DAYS = 90f;
    static final String MARK = "stconv:";
    static final int NOTHING = 0, START = 1, FINISH = 2;

    /** Pure: the entry of a line (its stations' tiers in upgrade order) for a station of this tier: the same tier, else the highest below it; -1 with none. */
    static int pick(int[] tiers, int tier) {
        int best = -1;
        for (int i = 0; i < tiers.length; i++) {
            if (tiers[i] <= 0 || tiers[i] > tier) continue;
            if (best < 0 || tiers[i] > tiers[best]) best = i;
        }
        return best;
    }

    /** Pure: what a colony's conversion does today. marked: it's paid and running; days: since it started; others: another colony's runs. */
    static int phase(boolean marked, float days, boolean instant, boolean others) {
        if (marked) return instant || days >= DAYS ? FINISH : NOTHING;
        return instant || !others ? START : NOTHING;
    }

    /** Pure: what starting one costs: COST, plus Instant construction's price for finishing it the same day. */
    static float startCost(boolean instant) { return instant ? COST + CATierFive.instantCost(COST, false, 0f) : COST; }

    /** Pure: the log line. cost 0: a conversion that ran its days. */
    static String line(String colony, String from, String to, int phase, boolean instant, String cost) {
        if (phase == START && !instant) return colony + ": Converting " + from + " to " + to + " (" + cost + ", " + Math.round(DAYS) + " days). " + from + " stays in service until then.";
        return colony + ": " + from + " converted to " + to + (cost == null ? "." : " at once for " + cost + " (Instant construction).");
    }

    /** The picked line's stations in upgrade order, starter first. */
    static List<String> chain(String starter) {
        List<String> out = new ArrayList<String>();
        String id = starter;
        for (int k = 0; k < 6 && id != null; k++) {
            IndustrySpecAPI sp = CAPlan.spec(id);
            if (sp == null || CAPlan.stationTier(sp) <= 0 || out.contains(id)) break;
            out.add(id);
            id = sp.getUpgrade();
        }
        return out;
    }

    static Industry station(MarketAPI m) {
        Industry st = null;
        for (Industry ind : m.getIndustries()) if (CAPlan.stationTier(ind.getSpec()) > 0) st = ind;
        return st;
    }

    /** The line's station this one becomes, or null when the line has none at or under its tier. */
    static String target(Industry st, List<String> chain) {
        int[] tiers = new int[chain.size()];
        for (int i = 0; i < tiers.length; i++) tiers[i] = CAPlan.stationTier(CAPlan.spec(chain.get(i)));
        int k = pick(tiers, CAPlan.stationTier(st.getSpec()));
        return k < 0 ? null : chain.get(k);
    }

    /** The colony is under siege, or its station is fighting. */
    static boolean unsafe(MarketAPI m) {
        try {
            if (CASiege.held(m)) return true;
            com.fs.starfarer.api.campaign.CampaignFleetAPI f = Misc.getStationFleet(m);
            return f != null && f.getBattle() != null;
        } catch (Throwable t) { return true; }
    }

    /** The picked line's starter when the Stations row is your own choice of a line, else null. */
    static String starter(CASettings s) {
        if (s == null || !s.playerSet().contains("stationLine")) return null;
        return CASettings.stationStarter(s.stationLine);
    }

    /** Daily (CAAuto). One start or finish a day. */
    public static void run(CAData d, CASettings s) {
        String starter = starter(s);
        List<String> marks = CAMark.keys(MARK);
        if (starter == null) {   // no line of yours: nothing runs. A paid conversion is dropped with the line it was for
            for (String k : marks) CAMark.clear(k);
            return;
        }
        List<String> chain = chain(starter);
        if (chain.isEmpty()) return;
        long now = CAMark.now();
        boolean instant = CATierFive.online(CATierFive.INSTANT);
        Set<String> running = new HashSet<String>();
        for (String k : marks) {
            MarketAPI m = Global.getSector().getEconomy().getMarket(k.substring(MARK.length()));
            Industry st = m == null || !m.isPlayerOwned() ? null : station(m);
            if (st == null || chain.contains(st.getId())) CAMark.clear(k);   // the colony or its station is gone, or it's on the line now
            else running.add(m.getId());
        }
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (d.colony(m.getId()).mode != CAData.Mode.AUTO) continue;
            Industry st = station(m);
            if (st == null || chain.contains(st.getId()) || st.isBuilding() || st.isDisrupted()) continue;
            String to = target(st, chain);
            if (to == null) continue;
            String key = MARK + m.getId();
            Long at = CAMark.at(key);
            boolean others = !running.isEmpty() && !running.contains(m.getId());
            int ph = phase(at != null, at == null ? 0f : CAMark.days(at, now), instant, others);
            if (ph == NOTHING || unsafe(m)) continue;
            // a running one that Instant construction ends early pays that part; one that ran its days pays nothing more
            boolean early = ph == FINISH && at != null && CAMark.days(at, now) < DAYS;
            float cost = ph == START ? startCost(instant) : early ? CATierFive.instantCost(COST, false, 0f) : 0f;
            if (cost > 0f && CABuild.credits() - cost < s.reserve) continue;
            String from = st.getCurrentName();
            if (ph == START && !instant) {
                CABudget.pay(s, m.getId(), cost, 0f, 0f);
                CAMark.set(key, now);
                CALog.did(line(m.getName(), from, CAWorldPlanner.industryName(to), START, false, Misc.getDGSCredits(cost)));
                return;
            }
            if (!swap(m, st, to)) continue;
            if (cost > 0f) CABudget.pay(s, m.getId(), cost, 0f, 0f);
            CAMark.clear(key);
            CALog.did(line(m.getName(), from, CAWorldPlanner.industryName(to), FINISH, cost > 0f, cost > 0f ? Misc.getDGSCredits(cost) : null));
            CACache.bump("station converted");
            return;
        }
    }

    /**
     * The new station in the old one's place, the same day, with its AI core, colony item and improvement. The core and
     * item are taken off the old one first, so the game doesn't also drop them into storage. False when the new station
     * couldn't be added: the old one is put back as it was.
     */
    static boolean swap(MarketAPI m, Industry st, String to) {
        String old = st.getId(), core = st.getAICoreId();
        SpecialItemData item = st.getSpecialItem();
        boolean improved = st.isImproved();
        try {
            st.setAICoreId(null);
            st.setSpecialItem(null);
            m.removeIndustry(old, null, false);
            m.addIndustry(to);
            Industry n = m.getIndustry(to);
            if (n == null) {
                m.addIndustry(old);
                n = m.getIndustry(old);
                if (n == null) return false;
                dress(m, n, core, item, improved);
                return false;
            }
            dress(m, n, core, item, improved);
            m.reapplyIndustries();
            return true;
        } catch (Throwable t) {
            CAStep.warn("station line conversion", "swap failed at " + m.getName(), t);
            return false;
        }
    }

    static void dress(MarketAPI m, Industry n, String core, SpecialItemData item, boolean improved) {
        if (core != null) n.setAICoreId(core);
        if (improved) n.setImproved(true);
        if (item != null) {
            boolean takes = false;
            try { takes = n.wantsToUseSpecialItem(item); } catch (Throwable ignored) { }
            if (takes) n.setSpecialItem(item);
            else CAStores.of(m).addSpecial(item, 1f);
        }
    }
}
