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
 * 0.3.73.1: the line's stations are read with CAStations.next (Building Menu Overhaul clears the upgrade links, and every
 * conversion ended at the line's first station). The new station is Autopilot's (CAManual), so it isn't locked as one you
 * built. A station you locked is left alone, and so is a colony where the line's station can't be built (a mod's
 * reputation or blueprint rule, research). repair() mends what 0.3.73.0 did.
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
            id = CAStations.next(id);   // 0.3.73.1
        }
        return out;
    }

    static Industry station(MarketAPI m) {
        Industry st = null;
        if (CAArkship.is(m)) return null;   // 0.3.81.0: its station is the ship
        for (Industry ind : m.getIndustries()) if (CAPlan.stationTier(ind.getSpec()) > 0) st = ind;
        return st;
    }

    /**
     * Pure, 0.3.79.1: a conversion never lowers a station's tier. A Stella Castellum or Star Citadel (tier 4) stays where
     * the line stops at a star fortress: converting it gave CAStationTier4 a tier 3 station to upgrade again, a loop of
     * 2,550,000 credits a round.
     */
    static boolean lowers(int fromTier, int toTier) { return toTier < fromTier; }

    static boolean lowers(Industry st, List<String> chain) {
        String to = target(CAPlan.stationTier(st.getSpec()), chain);
        return to != null && lowers(CAPlan.stationTier(st.getSpec()), CAPlan.stationTier(CAPlan.spec(to)));
    }

    /** The line's station a station of this tier becomes, or null when the line has none at or under the tier. */
    static String target(int tier, List<String> chain) {
        int[] tiers = new int[chain.size()];
        for (int i = 0; i < tiers.length; i++) tiers[i] = CAPlan.stationTier(CAPlan.spec(chain.get(i)));
        int k = pick(tiers, tier);
        return k < 0 ? null : chain.get(k);
    }

    /** 0.3.73.1: the colony can build this station: the station's own rule (a spaceport, a mod's reputation or blueprint), research, the story's Stations. */
    static boolean open(MarketAPI m, String id) {
        try {
            IndustrySpecAPI sp = CAPlan.spec(id);
            if (sp == null || !CASync.mayBuild(id)) return false;
            if (CAAotD.enabled() && !CAAotD.allows(id, m)) return false;
            return sp.getNewPluginInstance(m).isAvailableToBuild();
        } catch (Throwable t) { return false; }
    }

    static final String FIXED = "fix:stconv0373";
    static final long DAY = 86400000L;

    /** Pure: two stamps made in the same look at a colony (CAManual): within two days. */
    static boolean together(long a, long b) { return Math.abs(a - b) <= 2L * DAY; }

    /**
     * 0.3.73.1, once per save. 0.3.73.0 ended every conversion at the line's first station whatever the tier (see next), and
     * the new station was taken for one you built: locked, with a removal mark on the old one. Each such colony (its
     * station locked and the old station's mark made in the same look) has the lock and the mark taken off and its station
     * raised to the old one's tier on the line at no charge: the conversion was paid. Where the line's station can't be
     * built there, the line is no longer your pick, or the old station was one you had locked, the old station is put back
     * and the conversion's price returned. A colony under siege waits, and the repair with it.
     */
    static void repair(CAData d, CASettings s) {
        if (CAMark.at(FIXED) != null) return;
        String starter = starter(s);
        List<String> chain = starter == null ? new ArrayList<String>() : chain(starter);
        boolean waiting = false;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            try {
                Industry st = station(m);
                if (st == null) continue;
                CAData.Colony c = d.colony(m.getId());
                String auto = CAManual.AUTO + m.getId() + "|" + st.getId();
                Long locked = CAMark.at(auto);
                if (locked == null || !c.locks.contains(st.getId())) continue;
                CATombstone.Mark old = null;
                for (CATombstone.Mark t : d.tombstones()) {
                    if (!m.getId().equals(t.market) || !CATombstone.YOU.equals(t.why) || st.getId().equals(t.id)) continue;
                    if (CAPlan.stationTier(CAPlan.spec(t.id)) <= 0) continue;
                    if (together(locked, t.until - Math.round(CATombstone.DAYS * (double) CATombstone.DAY_MS))) old = t;
                }
                if (old == null) continue;
                if (st.isBuilding() || st.isDisrupted() || unsafe(m)) { waiting = true; continue; }
                c.locks.remove(st.getId());
                CAMark.clear(auto);
                d.tombstones().remove(old);
                CAManual.started(m, st.getId());
                String from = st.getCurrentName(), was = CAWorldPlanner.industryName(old.id);
                String to = chain.contains(st.getId()) && !c.locks.contains(old.id) ? target(CAPlan.stationTier(CAPlan.spec(old.id)), chain) : null;
                if (to != null && open(m, to)) {
                    if (!to.equals(st.getId()) && swap(m, st, to))
                        CALog.did(m.getName() + ": " + from + " raised to " + CAWorldPlanner.industryName(to) + ", the tier of the " + was + " it replaced.");
                } else if (swap(m, st, old.id)) {
                    float back = startCost(CATierFive.online(CATierFive.INSTANT));
                    CABudget.refund(s, m.getId(), back);
                    CALog.did(m.getName() + ": " + was + " put back in place of " + from + ", " + Misc.getDGSCredits(back) + " returned.");
                }
                CACache.bump("station conversion repaired");
            } catch (Throwable t) { CAStep.warn("station line conversion", "repair failed at " + m.getName(), t); }
        }
        if (!waiting) CAMark.set(FIXED, CAMark.now());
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

    /** Not on Auto, or a station you locked (0.3.73.1), or one of your steps or queue (0.3.82.0): it keeps its line. */
    static boolean yours(CAData d, MarketAPI m, Industry st) {
        CAData.Colony c = d.colony(m.getId());
        return c.mode != CAData.Mode.AUTO || c.locks.contains(st.getId()) || CASequence.keeps(m, c, st);
    }

    /** Daily (CAAuto). One start or finish a day. */
    public static void run(CAData d, CASettings s) {
        if (CALog.whatIf()) return;
        repair(d, s);
        CAStations.adviseHeld(s);   // 0.3.76.0
        String starter = starter(s);
        List<String> marks = CAMark.keys(MARK);
        if (starter == null) {   // no line of yours: nothing runs. 0.3.82.0: a paid conversion's price comes back, as a cancelled build's
            for (String k : marks) {
                MarketAPI m = Global.getSector().getEconomy().getMarket(k.substring(MARK.length()));
                CAMark.clear(k);
                if (m != null && m.isPlayerOwned()) CABudget.refund(s, m.getId(), COST);
            }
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
            if (st == null || chain.contains(st.getId())) {   // the colony or its station is gone, or it's on the line now
                CAMark.clear(k);
                if (m != null && m.isPlayerOwned()) {   // 0.3.85.0 (H046): the conversion was paid and never done
                    CABudget.refund(s, m.getId(), COST);
                    CALog.did(m.getName() + ": Station conversion called off, " + Misc.getDGSCredits(COST) + " returned.");
                }
            }
            else if (lowers(st, chain)) { CAMark.clear(k); CABudget.refund(s, m.getId(), COST); }   // 0.3.79.1: a paid one that would lower the tier is called off, its price returned
            else if (yours(d, m, st)) { CAMark.clear(k); CABudget.refund(s, m.getId(), COST); }   // 0.3.82.0: so is one that can't finish: it held up every other one
            else {
                String to = target(CAPlan.stationTier(st.getSpec()), chain);
                if (to == null) { CAMark.clear(k); CABudget.refund(s, m.getId(), COST); }   // 0.3.82.0: your line has no station for its tier
                else if (open(m, to)) running.add(m.getId());   // 0.3.82.0: one whose new station can't be built for now waits alone
            }
        }
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            Industry st = station(m);
            if (st == null || chain.contains(st.getId()) || st.isBuilding() || st.isDisrupted()) continue;
            if (yours(d, m, st)) continue;
            String key = MARK + m.getId();
            Long at = CAMark.at(key);
            boolean others = !running.isEmpty() && !running.contains(m.getId());
            int ph = phase(at != null, at == null ? 0f : CAMark.days(at, now), instant, others);
            if (ph == NOTHING) continue;   // 0.3.79.5: before the build check, which makes a new building each time
            String to = target(CAPlan.stationTier(st.getSpec()), chain);
            if (to == null || !open(m, to)) continue;   // 0.3.73.1
            if (lowers(st, chain)) continue;   // 0.3.79.1
            if (unsafe(m)) continue;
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
        if (CAPlan.spec(to) == null || to.equals(old)) return false;   // 0.3.73.1: a station the game doesn't have never takes the old one down
        boolean stripped = false, dressed = false;   // 0.3.85.0 (H126)
        try {
            st.setAICoreId(null);
            st.setSpecialItem(null);
            stripped = true;
            m.removeIndustry(old, null, false);
            Industry n = null;
            try {
                m.addIndustry(to);
                n = m.getIndustry(to);
            } catch (Throwable t) { CAStep.warn("station line conversion", "adding " + to + " failed at " + m.getName(), t); }   // 0.3.73.1: the old one goes back below
            if (n == null) {
                m.addIndustry(old);
                n = m.getIndustry(old);
                if (n == null) { stash(m, core, item); return false; }   // 0.3.85.0 (H126): no station left, core and item to Autopilot Storage
                dress(m, n, core, item, improved);
                dressed = true;
                return false;
            }
            dress(m, n, core, item, improved);
            dressed = true;
            m.reapplyIndustries();
            CAManual.removed(m, old);   // 0.3.73.1: Autopilot replaced it: no removal mark on the old station,
            CAManual.started(m, to);    // and the new one is Autopilot's, not one you built (which locked it)
            return true;
        } catch (Throwable t) {
            CAStep.warn("station line conversion", "swap failed at " + m.getName(), t);
            // 0.3.85.0 (H126): taken off the old station and not put on a station yet: back on the one that stands, else stored
            if (stripped && !dressed) try {
                Industry left = m.getIndustry(old) != null ? m.getIndustry(old) : m.getIndustry(to);
                if (left != null) dress(m, left, core, item, improved);
                else stash(m, core, item);
            } catch (Throwable ignored) { }
            return false;
        }
    }

    /** 0.3.85.0 (H126): a station's core and item into the colony's Autopilot Storage. */
    static void stash(MarketAPI m, String core, SpecialItemData item) {
        try { if (core != null) CAStores.of(m).addCommodity(core, 1f); } catch (Throwable ignored) { }
        try { if (item != null) CAStores.of(m).addSpecial(item, 1f); } catch (Throwable ignored) { }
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
