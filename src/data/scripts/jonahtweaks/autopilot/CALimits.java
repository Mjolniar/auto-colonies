package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 0.3.84.0 (forum: "could you add more options to limit xtras like surveillance centers and TASC terraforming").
 * - Building limits: Never, One a star system or One in all for any building, set on the Sequence page (CAData.limits). They
 *   hold Autopilot's own picks, plans and production floors, the sequence's steps and every module that builds
 *   (CABuild.start). A building that stands is left alone. A colony's queue and your own Build click are your order for that
 *   colony and go past them.
 * - Terraforming (CASettings.terraformMode): Auto, Ask first or Off, for Terraforming Made Easy and Terraforming and Station
 *   Construction. Off also keeps the terraforming structures and the special-world plans out.
 */
final class CALimits {
    private CALimits() { }

    static final int NEVER = 1, SYSTEM = 2, ONE = 3;
    static final String[] NAMES = {"No limit", "Never", "One a star system", "One in all"};

    // ---------------- building limits ----------------

    /** The save's limits, null with none (or with no save). */
    static Map<String, Integer> all() {
        try { Map<String, Integer> l = CAData.get().limits; return l == null || l.isEmpty() ? null : l; } catch (Throwable t) { return null; }
    }

    static int of(String id) {
        Map<String, Integer> l = all();
        Integer v = l == null || id == null ? null : l.get(id);
        return v == null ? 0 : clamp(v);
    }

    static int clamp(int v) { return v < 0 || v > ONE ? 0 : v; }

    /** Pure: why a limit holds a building back: holder is the colony that has it (null: none has). Null when it may go up. */
    static String reason(int limit, String holder) {
        if (limit == NEVER) return "you limited it to Never";
        if (limit == 0 || holder == null) return null;
        return (limit == SYSTEM ? "you limited it to one a star system, and " : "you limited it to one in all, and ") + holder + " has it";
    }

    /** Why your limit holds this building (or upgrade) back at m, or null. One under construction or in the game's queue counts. */
    static String why(MarketAPI m, String id) {
        int v = m == null ? 0 : of(id);
        return v == 0 ? null : reason(v, v == NEVER ? null : holder(m, id, v == SYSTEM));
    }

    /** As why, by market id (CAFloors.host). */
    static String whyAt(String marketId, String id) {
        if (of(id) == 0) return null;
        try { return why(Global.getSector().getEconomy().getMarket(marketId), id); } catch (Throwable t) { return null; }
    }

    /** Another colony of yours with this building or what it was upgraded into, in m's system or anywhere; its name, or null. */
    static String holder(MarketAPI m, String id, boolean system) {
        for (MarketAPI o : Misc.getPlayerMarkets(false)) {
            if (o == m || o.getId().equals(m.getId()) || system && !sameSystem(o, m)) continue;
            if (CASequence.has(o, id) || CABuild.queued(o, id)) return o.getName();
        }
        return null;
    }

    static boolean sameSystem(MarketAPI a, MarketAPI b) {
        try { return a.getContainingLocation() != null && a.getContainingLocation() == b.getContainingLocation() && !a.getContainingLocation().isHyperspace(); }
        catch (Throwable t) { return false; }
    }

    /** The plan without the open steps your limits or the Terraforming setting hold back (CARogue.planFilter, every plan's last step). */
    static List<CAPlan.Step> filter(MarketAPI m, List<CAPlan.Step> steps) {
        if (steps == null || m == null) return steps;
        boolean off = terraOff();
        if (all() == null && !off) return steps;
        List<CAPlan.Step> out = new ArrayList<CAPlan.Step>(steps.size());
        for (CAPlan.Step s : steps) {
            if (s.kind != CAPlan.Kind.BUILD) { if (!off || s.done(m)) out.add(s); continue; }
            if (!s.done(m) && (off && structure(s.id) || why(m, s.id) != null)) continue;
            out.add(s);
        }
        return out;
    }

    /** A building this plan still needs is held back by a limit: a special world that can't form isn't worked toward. */
    static boolean holdsPlan(MarketAPI m, CAPlan.Plan p) {
        if (p == null || all() == null) return false;
        for (CAPlan.Step s : p.steps) if (s.kind == CAPlan.Kind.BUILD && !s.done(m) && why(m, s.id) != null) return true;
        return false;
    }

    /** Why Autopilot's own picks leave this building out at m: your limit, or a terraforming structure with Terraforming Off. */
    static boolean leavesOut(MarketAPI m, String id, boolean off, boolean any) {
        return off && structure(id) || any && why(m, id) != null;
    }

    // ---------------- editing (the Sequence page) ----------------

    static void set(String id, int v) {
        CAData d = CAData.get();
        if (d.limits == null) d.limits = new LinkedHashMap<String, Integer>();
        if (clamp(v) == 0) d.limits.remove(id); else d.limits.put(id, v);
        changed();
    }

    /** Plans, picks and the page's counts are worked out again. */
    static void changed() {
        CASequence.changed();
        try { CACache.bump("building limits"); } catch (Throwable ignored) { }
    }

    /** Your colonies that have the building, under construction included. */
    static int count(String id) {
        int n = 0;
        for (MarketAPI o : Misc.getPlayerMarkets(false)) if (CASequence.has(o, id)) n++;
        return n;
    }

    // ---------------- the saved list (CASequence.FILE) ----------------

    static org.json.JSONObject toJson(Map<String, Integer> l) throws Exception {
        org.json.JSONObject o = new org.json.JSONObject();
        if (l != null) for (Map.Entry<String, Integer> e : l.entrySet()) if (clamp(e.getValue()) > 0) o.put(e.getKey(), e.getValue());
        return o;
    }

    /** The saved list's limits; null for a file from before 0.3.84.0, which has none to load. */
    static Map<String, Integer> fromText(String text) throws Exception {
        if (text == null || text.trim().isEmpty()) return null;
        org.json.JSONObject o = new org.json.JSONObject(text).optJSONObject("limits");
        if (o == null) return null;
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        for (Iterator<?> it = o.keys(); it.hasNext(); ) {
            String id = String.valueOf(it.next());
            int v = clamp(o.optInt(id, 0));
            if (v > 0) out.put(id, v);
        }
        return out;
    }

    /** The saved list's limits take the place of the save's. How many there are, or -1 when the file has none. */
    static int load() {
        try {
            if (!Global.getSettings().fileExistsInCommon(CASequence.FILE)) return -1;
            Map<String, Integer> l = fromText(Global.getSettings().readTextFileFromCommon(CASequence.FILE));
            if (l == null) return -1;
            CAData.get().limits = new LinkedHashMap<String, Integer>(l);
            changed();
            return l.size();
        } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "saved building limits not read", t); return -1; }
    }

    // ---------------- Terraforming: Auto, Ask first, Off ----------------

    static final int AUTO = 0, ASK = 1, OFF = 2;

    static int terraform() {
        try { return Math.max(0, Math.min(OFF, CAData.settings().terraformMode)); } catch (Throwable t) { return AUTO; }
    }

    static boolean terraOff() { return terraform() == OFF; }

    static boolean terraAsk() { return terraform() == ASK; }

    /** A building that is only there to terraform: Terraforming Made Easy's structures and TASC's Atmosphere Processor. */
    static boolean structure(String id) {
        if (id == null) return false;
        if (CATasc.PROCESSOR.equals(id)) return true;
        return id.startsWith("tme_") && !id.equals("tme_construction_grid") && !id.equals("tme_planetary_hologram");
    }

    /** Pure: the approval key of a Terraforming Made Easy project ("tf:<market>:<s or p>:<structure>:<+ or -><condition>"). */
    static String key(String marketId, boolean surplus, String structure, boolean add, String cond) {
        return "tf:" + marketId + (surplus ? ":s:" : ":p:") + structure + ":" + (add ? "+" : "-") + cond;
    }
}
