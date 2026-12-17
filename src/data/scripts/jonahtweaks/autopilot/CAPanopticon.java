package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.*;

/**
 * Emergent Threats: IX Revival's Panopticon cores (0.2.39.3). They're AI cores with one home: its Surveillance Center. A
 * Panopticon Instance works there like an Alpha core and, by the mod's own description, projects Panopticon Monitoring
 * across the system; a Panopticon Core works like a Beta core and raises the center's stability bonus from 2 to 3. The
 * Hegemony counts neither for inspections (only alpha, beta and gamma cores, HegemonyAICoresActivityCause).
 * Autopilot Storage takes them (CAStoragePlugin.allowedCommodity), and once a day one goes into an Auto colony's
 * Surveillance Center that has nothing better: an Instance before a Core, the colony with the most of your colonies in
 * its system first. One stored at another colony is shipped there first (a fee and travel time) like any item. A regular
 * core it replaces goes back to that colony's Autopilot Storage. The AI core placer never touches a building holding a
 * Panopticon core (CAItems.coreSlot skips cores it doesn't know). Only ids are used, so nothing here needs the mod.
 * 0.3.84.0 (forum): one Instance a star system. It monitors every colony of yours there, and two of them in one system clear
 * each other's monitoring (PanopticonStructureUtil: the hidden core and node structures unapply themselves). A colony that
 * is monitored gets no stability from its own center (IXSurveillanceCenter.getBaseStabilityMod), so no Core goes there
 * either. A second Instance at an Auto colony's center goes back to Autopilot Storage, one a day.
 */
public class CAPanopticon {
    public static final String INSTANCE = "ix_panopticon_instance", CORE = "ix_panopticon_core", CENTER = "ix_surveillance_center";

    /** The Panopticon cores, best first. */
    static final String[] BEST_FIRST = {INSTANCE, CORE};

    /** The buildings IX Revival lets hold an Instance (PanopticonStructureUtil.STRUCTURE_LIST). */
    static final String[] HOLDERS = {CENTER, "ix_embassy_player", "tw_cloudburst_academy", "tw_fleet_embassy"};

    /** The building at m that holds an Instance, or null. */
    static Industry holding(MarketAPI m) {
        for (String b : HOLDERS) {
            Industry ind = m.getIndustry(b);
            if (ind != null && INSTANCE.equals(ind.getAICoreId())) return ind;
        }
        return null;
    }

    /** Another colony of yours in m's system holds an Instance, or one is on its way there. */
    static boolean covered(MarketAPI m) {
        for (MarketAPI o : Misc.getPlayerMarkets(false)) {
            if (o == m || !CALimits.sameSystem(o, m)) continue;
            if (holding(o) != null || CAStores.inTransit(INSTANCE, o.getId()) > 0) return true;
        }
        return false;
    }

    /** The colony is monitored, or will be: a Surveillance Center there adds no stability. */
    static boolean watched(MarketAPI m) {
        try { return m.hasCondition("ix_monitored") || m.hasCondition("ix_monitored_player") || covered(m); } catch (Throwable t) { return false; }
    }

    /** Pure: which of a system's Instances goes back to storage: the one at the smallest colony that may lose it, or -1. One always stays. */
    static int spare(int[] size, boolean[] may) {
        if (size.length < 2) return -1;
        int at = -1;
        for (int i = 0; i < size.length; i++) if (may[i] && (at < 0 || size[i] < size[at])) at = i;
        return at;
    }

    /** A second Instance in a star system goes back to Autopilot Storage from an Auto colony's center. One a day; whether one went. */
    static boolean pullSpare(CAData d, CASettings s, List<MarketAPI> markets) {
        Map<Object, List<MarketAPI>> at = new LinkedHashMap<Object, List<MarketAPI>>();
        for (MarketAPI m : Misc.getPlayerMarkets(false)) {
            if (m.getContainingLocation() == null || m.getContainingLocation().isHyperspace() || holding(m) == null) continue;
            List<MarketAPI> l = at.get(m.getContainingLocation());
            if (l == null) at.put(m.getContainingLocation(), l = new ArrayList<MarketAPI>());
            l.add(m);
        }
        for (List<MarketAPI> l : at.values()) {
            int[] size = new int[l.size()];
            boolean[] may = new boolean[l.size()];
            for (int i = 0; i < size.length; i++) {
                MarketAPI m = l.get(i);
                size[i] = m.getSize();
                may[i] = markets.contains(m) && CENTER.equals(holding(m).getId()) && !d.colony(m.getId()).locks.contains(CENTER);
            }
            int k = spare(size, may);
            if (k < 0) continue;
            MarketAPI m = l.get(k);
            float fee = CABudget.fee(s, CAItems.STANDARD_MOVE_FEE);
            if (!CAItems.canPay(s, fee)) return false;
            Industry ind = holding(m);
            ind.setAICoreId(null);
            CAStores.of(m).addCommodity(INSTANCE, 1f);
            for (MarketAPI o : l) o.reapplyIndustries();   // the one that stays sets its monitoring up again
            CABudget.charge(s, 0f, fee, 0f);
            CALog.did(m.getName() + ": " + name(INSTANCE) + " moved from " + ind.getCurrentName() + " to Autopilot Storage. Another one already monitors this star system.");
            return true;
        }
        return false;
    }

    public static boolean isCore(String id) { return INSTANCE.equals(id) || CORE.equals(id); }

    /** 2 for an Instance, 1 for a Core, 0 for anything else (a regular core or none). Pure. */
    static int rank(String coreId) { return INSTANCE.equals(coreId) ? 2 : CORE.equals(coreId) ? 1 : 0; }

    static boolean enabled() {
        try { return Global.getSettings().getIndustrySpec(CENTER) != null; } catch (Throwable t) { return false; }
    }

    static String name(String id) {
        try { return Global.getSettings().getCommoditySpec(id).getName(); } catch (Throwable t) { return id; }
    }

    /** Your colonies in the market's star system (a Panopticon Instance covers the whole system). */
    static int coloniesInSystem(MarketAPI m) {
        if (m.getStarSystem() == null) return 1;
        int n = 0;
        for (MarketAPI o : Misc.getPlayerMarkets(false)) if (o.getStarSystem() == m.getStarSystem()) n++;
        return n;
    }

    /** One Panopticon core a day into a Surveillance Center. Returns whether it acted. */
    public static boolean run(CAData d, CASettings s, List<MarketAPI> markets) {
        if (!enabled()) return false;
        if (pullSpare(d, s, markets)) return true;   // 0.3.84.0
        boolean any = false;
        for (String id : BEST_FIRST) if (CAStores.count(id) >= 1f) any = true;
        if (!any) return false;
        List<MarketAPI> centers = new ArrayList<MarketAPI>();
        for (MarketAPI m : markets) {
            Industry ind = m.getIndustry(CENTER);
            if (ind == null || !ind.isFunctional() || ind.isHidden() || d.colony(m.getId()).locks.contains(CENTER)) continue;
            if (rank(ind.getAICoreId()) >= 2) continue;   // holds an Instance already
            if (holding(m) != null || covered(m)) continue;   // 0.3.84.0: the system has its Instance
            centers.add(m);
        }
        final Map<MarketAPI, Integer> sys = new HashMap<MarketAPI, Integer>();
        for (MarketAPI m : centers) sys.put(m, coloniesInSystem(m));
        Collections.sort(centers, new Comparator<MarketAPI>() {
            public int compare(MarketAPI a, MarketAPI b) {
                int c = Integer.compare(sys.get(b), sys.get(a));
                return c != 0 ? c : Integer.compare(b.getSize(), a.getSize());
            }
        });
        for (MarketAPI m : centers) {
            Industry ind = m.getIndustry(CENTER);
            if (ind.getAICoreId() == null && CAModContent.ruralPolity(m)) continue;   // 0.3.49.0: 1 stability a core under Industrial Evolution's Rural Polity
            int have = rank(ind.getAICoreId());
            CargoAPI here = CAStores.of(m);
            for (String id : BEST_FIRST) {   // one already stored here goes straight in
                if (rank(id) <= have) break;
                if (here.getCommodityQuantity(id) >= 1f) return install(s, m, ind, id, here);
            }
            boolean coming = false;
            for (String id : BEST_FIRST) if (rank(id) > have && CAStores.inTransit(id, m.getId()) > 0) coming = true;
            if (coming) continue;   // it goes in once it's here
            for (String id : BEST_FIRST) {   // stored at another colony: shipped here first
                if (rank(id) <= have) break;
                MarketAPI holder = CAStores.nearestHolding(id, m);
                if (holder == null || holder == m) continue;
                return CAStores.ship(holder, m, id, null, 1, "for " + ind.getCurrentName());
            }
        }
        return false;
    }

    static boolean install(CASettings s, MarketAPI m, Industry ind, String id, CargoAPI here) {
        float fee = CABudget.fee(s, CAItems.STANDARD_MOVE_FEE);
        if (!CAItems.canPay(s, fee)) return false;
        String old = ind.getAICoreId();
        try {
            ind.setAICoreId(id);
            here.removeCommodity(id, 1f);
            if (old != null) here.addCommodity(old, 1f);
            m.reapplyIndustries();
            CABudget.charge(s, 0f, fee, 0f);
            CALog.did(m.getName() + ": " + name(id) + " into " + ind.getCurrentName() + (fee > 0 ? " (" + Misc.getDGSCredits(fee) + " fee)" : "")
                    + CAStores.from(m, id) + "." + (old != null ? " " + name(old) + " to Autopilot Storage." : ""));
            return true;
        } catch (Throwable t) {
            CADiagnostics.quarantine(CENTER, "installing " + id, t);
            return false;
        }
    }
}
