package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.StarSystemAPI;
import org.lwjgl.util.vector.Vector2f;

import java.util.*;

/**
 * 0.3.63.0: Theory of Toolbox 2's System Structures. Reflection only.
 *
 * Toolbox 2 builds what stands at a stable location from its Star Systems tab: each structure has a credit price paid at
 * the start, a build time, and goods a contract takes from your production (aotd_stable_structures.csv). Its stable
 * locations no longer offer the game's own build, and Vaults of Knowledge 6 builds Bifrost gates and Hypershunt
 * Receivers the same way. Toolbox 1.x has none of these classes.
 * - present(): Toolbox is enabled and this version has System Structures.
 * - link(): every member used here was found. A missing one turns this off for the session with one log line, and
 *   CAObjectives then leaves stable locations alone.
 * - spec(id): the structure's price, days and goods.
 * - canStart / start: Toolbox's own checks and its own start, with what its location dialog passes for a stable
 *   location (the structure, the system, the stable location, its position).
 * - building(system): the structures going up there.
 * 0.3.64.0: a structure's special items (a receiver's Coronal Hypershunt Tap) are listed apart from its goods, and a
 * structure can be started on an orbit (a Bifrost gate): the body it circles and the point on that orbit.
 */
public class CASystemStructures {
    public static final String MOD = CAContracts.MOD;
    static final String PKG = "data.kaysaar.aotd.tot.stablestructures.";
    static final String SPECS = PKG + "AoTDStableStructureSpecManager", SPEC = PKG + "AoTDStableStructureSpec", IMPL = PKG + "AoTDStableStructureImpl",
            BUILD = PKG + "AoTDStableStructureConstruction", SCRIPT = PKG + "AoTDStableStructureAdvanceScript";

    static Object getSpec, credits, days, goods, instance, base, canStart, start, structures, fId, fBuilding;
    static boolean linked = false, broken = false;
    /** null: not looked for yet this session. */
    static Boolean there = null;

    /** A structure's price as Toolbox has it. */
    public static class Spec {
        public String id;
        public float credits, days;
        public Map<String, Integer> goods = new LinkedHashMap<String, Integer>();
        /** 0.3.64.0: special items it also takes (a Coronal Hypershunt Tap); Toolbox takes them from Storage at a colony of yours in the system. */
        public Map<String, Integer> items = new LinkedHashMap<String, Integer>();
    }

    /** A commodity; anything else in a structure's list is a special item. */
    static boolean commodity(String id) {
        try { return Global.getSettings().getCommoditySpec(id) != null; } catch (Throwable t) { return false; }
    }

    /** 0.3.64.0: Toolbox has a structure of that id. */
    static boolean has(String id) { return present() && spec(id) != null; }

    /** Toolbox is enabled and has System Structures (2.0 and later). Kept for the session: the installed mods don't change while the game runs. */
    static boolean present() {
        Boolean t = there;
        if (t != null) return t;
        boolean found = false;
        try {
            if (Global.getSettings().getModManager().isModEnabled(MOD)) { CARefl.type(BUILD); found = true; }
        } catch (Throwable e) { found = false; }   // Toolbox 1.x has no such class
        there = found;
        return found;
    }

    static synchronized boolean link() {
        if (linked || broken) return linked;
        if (!present()) return false;
        try {
            Class<?> specs = CARefl.type(SPECS), spec = CARefl.type(SPEC), impl = CARefl.type(IMPL), build = CARefl.type(BUILD), script = CARefl.type(SCRIPT);
            getSpec = CARefl.method(specs, "getSpec", String.class);
            credits = CARefl.method(spec, "getCreditCost"); days = CARefl.method(spec, "getDaysToBuild");
            goods = CARefl.method(spec, "getTotalResourcesNeeded"); instance = CARefl.method(spec, "getImplClassInstance");
            base = CARefl.method(build, "getBaseStructure", impl);
            canStart = CARefl.method(build, "canStart", impl, impl, StarSystemAPI.class, SectorEntityToken.class, Vector2f.class);
            start = CARefl.method(build, "start", impl, StarSystemAPI.class, SectorEntityToken.class, Vector2f.class);
            structures = CARefl.method(script, "getStructures", StarSystemAPI.class);
            fId = CARefl.field(impl, "id"); fBuilding = CARefl.field(impl, "isBuilding");
            linked = true;
        } catch (Throwable t) {
            broken = true;
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "Theory of Toolbox's System Structures can't be read; stable locations are left alone this session", t);
        }
        return linked;
    }

    /** The structure's price, days and goods; null when Toolbox has no structure of that id or can't be read. */
    @SuppressWarnings("unchecked")
    static Spec spec(String id) {
        if (!link()) return null;
        try {
            Object sp = CARefl.invoke(getSpec, null, id);
            if (sp == null) return null;
            Spec out = new Spec();
            out.id = id;
            out.credits = ((Number) CARefl.invoke(credits, sp)).floatValue();
            out.days = ((Number) CARefl.invoke(days, sp)).floatValue();
            Object g = CARefl.invoke(goods, sp);
            if (g instanceof Map) for (Map.Entry<Object, Object> e : ((Map<Object, Object>) g).entrySet()) {
                if (!(e.getValue() instanceof Number) || ((Number) e.getValue()).intValue() <= 0) continue;
                String res = String.valueOf(e.getKey());
                (commodity(res) ? out.goods : out.items).put(res, ((Number) e.getValue()).intValue());
            }
            return out;
        } catch (Throwable t) { fail("reading the structure " + id, t); return null; }
    }

    /** A new structure of that id, as Toolbox's dialog makes one; null when there is none. */
    static Object make(String id) throws Exception {
        Object sp = CARefl.invoke(getSpec, null, id);
        return sp == null ? null : CARefl.invoke(instance, sp);
    }

    /** Toolbox's own test for starting the structure at this stable location: your system, a free slot, the price in hand, the research. */
    static boolean canStart(String id, StarSystemAPI sys, SectorEntityToken spot) {
        return spot != null && canStart(id, sys, spot, new Vector2f(spot.getLocation()));
    }

    /** 0.3.64.0: as canStart, on an orbit: the body the structure circles and the point on that orbit (what Toolbox's orbit picker passes). */
    static boolean canStart(String id, StarSystemAPI sys, SectorEntityToken at, Vector2f point) {
        if (sys == null || at == null || point == null || !link()) return false;
        try {
            Object impl = make(id);
            if (impl == null) return false;
            return Boolean.TRUE.equals(CARefl.invoke(canStart, null, impl, CARefl.invoke(base, null, impl), sys, at, point));
        } catch (Throwable t) { fail("checking the structure " + id, t); return false; }
    }

    /** Toolbox's own start: it takes the price from your credits and opens the contract for the goods. True when it started. */
    static boolean start(String id, StarSystemAPI sys, SectorEntityToken spot) {
        return spot != null && start(id, sys, spot, new Vector2f(spot.getLocation()));
    }

    /** 0.3.64.0: as start, on an orbit (see canStart). */
    static boolean start(String id, StarSystemAPI sys, SectorEntityToken at, Vector2f point) {
        if (sys == null || at == null || point == null || !link()) return false;
        try {
            Object impl = make(id);
            return impl != null && CARefl.invoke(start, null, impl, sys, at, point) != null;
        } catch (Throwable t) { fail("starting the structure " + id, t); return false; }
    }

    /** The ids of the structures going up in the system (a scaffold holds the structure it becomes). */
    static Set<String> building(StarSystemAPI sys) {
        Set<String> out = new LinkedHashSet<String>();
        if (sys == null || !link()) return out;
        try {
            Object all = CARefl.invoke(structures, null, sys);
            if (all instanceof Collection) for (Object impl : (Collection<?>) all) {
                if (impl == null || !CARefl.getBoolean(fBuilding, impl)) continue;
                Object id = CARefl.get(fId, impl);
                if (id != null) out.add(String.valueOf(id));
            }
        } catch (Throwable t) { fail("reading the structures in " + sys.getBaseName(), t); }
        return out;
    }

    /** 0.3.67.0: the structure of this id in the system, going up or finished, or null. */
    static Object find(StarSystemAPI sys, String id) {
        if (sys == null || id == null || !link()) return null;
        try {
            Object all = CARefl.invoke(structures, null, sys);
            if (all instanceof Collection) for (Object impl : (Collection<?>) all)
                if (impl != null && id.equals(String.valueOf(CARefl.get(fId, impl)))) return impl;
        } catch (Throwable t) { fail("reading the structures in " + sys.getBaseName(), t); }
        return null;
    }

    /** 0.3.67.0: true while the structure is still going up (and when that can't be read). */
    static boolean isBuilding(Object impl) {
        try { return CARefl.getBoolean(fBuilding, impl); } catch (Throwable t) { return true; }
    }

    /** A lookup that fails turns this off for the session; anything else is a warning in the log. */
    static void fail(String what, Throwable t) {
        boolean lookup = t instanceof ClassNotFoundException || t instanceof NoSuchMethodException || t instanceof NoSuchFieldException || t instanceof LinkageError;
        if (lookup) { linked = false; broken = true; }
        CADiagnostics.LOG.warn(CADiagnostics.TAG + "System Structures: " + what + " failed" + (lookup ? "; stable locations are left alone this session" : ""), t);
    }

    /** Pure: "80 Spaceframe Modules and 15 Metals" from the goods and their names (a good with no name shows its id). */
    static String goodsText(Map<String, Integer> goods, Map<String, String> names) {
        List<String> parts = new ArrayList<String>();
        if (goods != null) for (Map.Entry<String, Integer> e : goods.entrySet()) {
            String n = names == null ? null : names.get(e.getKey());
            parts.add(count(e.getValue()) + " " + (n == null ? e.getKey() : n));
        }
        if (parts.isEmpty()) return "";
        if (parts.size() == 1) return parts.get(0);
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
    }

    /** Pure: 12,345 (the game's Misc needs its settings loaded; the checks run without them). */
    static String count(int n) { return String.format(Locale.US, "%,d", n); }

    static String goodsText(Map<String, Integer> goods) {
        Map<String, String> names = new HashMap<String, String>();
        if (goods != null) for (String g : goods.keySet()) names.put(g, CAResearch.commodityName(g));
        return goodsText(goods, names);
    }
}
