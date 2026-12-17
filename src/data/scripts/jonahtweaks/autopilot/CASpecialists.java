package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoStackAPI;
import com.fs.starfarer.api.campaign.PlanetAPI;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.campaign.econ.MutableCommodityQuantity;
import com.fs.starfarer.api.characters.AdminData;
import com.fs.starfarer.api.characters.MarketSkillEffect;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.characters.SkillSpecAPI;
import com.fs.starfarer.api.combat.MutableStat;
import com.fs.starfarer.api.impl.campaign.econ.RecentUnrest;
import com.fs.starfarer.api.util.Misc;

import java.util.*;

/**
 * 0.3.83.0: specialist administrators: the Proficiencies library by Jaydee8652 (mod id JaydeeProficiencies; read at 2.1.0) and
 * the types other mods register with it, such as JaydeePiracy's Terraformer and Instrument (6.1.0). A specialist is a hired
 * administrator with a level and a tree of skills; one with Mentorship takes another administrator as an apprentice.
 * - Recognized: a specialist or apprentice who governs is not replaced by the Autarch AI Core, the Historian AI Core or an
 *   Omega core (guarded), and the steps that take any idle administrator take one who isn't a specialist first.
 * - Valued: each skill's worth at each colony goes into CAItems.skillWorth, so hiring, placement and moves count it (value).
 *   JaydeePiracy's skills are worked out from its formulas; another mod's skill is measured on a probe (CASimulator.measureSkill).
 * - Permanent changes: the mod's own lists of what a skill adds and removes are read (procs). A gain counts for GAIN_MONTHS,
 *   a loss for LOSS_MONTHS, at the rate the skill makes them; one that undoes the colony's plan counts as a loss.
 * - Placed: CAItems.assignAdmin and moveAdmin, and a swap with a hired administrator (seat). Placed ones stay STAY_DAYS, unless
 *   a skill harms the colony they are at. Never off a colony with a Makeshift Solar Array they hold up (holds).
 * - Skills: a free point goes to the skill worth the most where they govern (pick), by the library's rules for sections. A skill
 *   Auto picked comes off when it harms the colony, as the library's screen allows; yours stay. Elite skills (a story point),
 *   skills that take anything but a commodity, and Counternarrative are left to you.
 * - Apprentices: the data calls the library's screen makes (createApprentice, setMentee, setMentor), only for an administrator
 *   who never was one, so nothing is reset. The screen's own method redraws an open screen, so it is not called.
 * All through CARefl; with the library off nothing here runs. Its files are not changed. Checked offline by JTSpecialistsCheck.
 */
public final class CASpecialists {
    private CASpecialists() { }

    public static final String MOD = "JaydeeProficiencies";
    static final String DATA = "$jdp_specialist_data", NOBODY = "jdp_default_specialist", DUMMY = "jdp_dummy", ROOT = "root", ADMIN = "admin";

    static final String MENTORSHIP = "jdp_mentorship", TECH = "jdp_techmortician", ATOMIC = "jdp_atomicextraction",
            ATMOSPHERE = "jdp_atmosphagedispersal", ACCELERATOR = "jdp_acceleratortechnician", ECOSPHERE = "jdp_ecospheremanagement",
            SOLAR = "jdp_solar", COINTEL = "jdp_cullingTheFlock", RECIV = "jdp_recivilizationprogrammes",
            CONSTRAINED = "jdp_constrainedIntelligences", RADICAL = "jdp_radicalOpportunism",
            ATROCITY = "jdp_counternarrativeConstruction", HACKING = "jdp_legacyAuthkeys", MARINES = "jdp_marinetraining";
    static final String PLANNING = "industrial_planning", HYPER = "hypercognition";
    static final String ARRAY = "jdp_makeshiftSolarArray", WATER = "jdp_waterIceImport", MINORITY = "jdp_recivilizedMinority", SUBPOP = "decivilized_subpop";

    /** Skills CAItems.skillWorth counts itself. */
    static final Set<String> COUNTED = new HashSet<String>(Arrays.asList(PLANNING, HYPER, "vulpoid_brain", CAAutarchSkill.ID));
    /** Average days one permanent change of a skill takes (the mod's minimum plus half its spread). */
    static final Map<String, Float> DAYS = new HashMap<String, Float>();
    static {
        DAYS.put(ATOMIC, 147f); DAYS.put(ATMOSPHERE, 87f); DAYS.put(ECOSPHERE, 117f); DAYS.put(SOLAR, 147f); DAYS.put(RECIV, 5f);
    }
    static final float DAYS_UNKNOWN = 120f;

    /** A permanent gain counts a year, a permanent loss three. */
    static final float GAIN_MONTHS = 12f, LOSS_MONTHS = 36f;
    /** Days a placed specialist stays, and days a skill Auto took off is not picked again. */
    static final float STAY_DAYS = 120f;
    /** A skill worth less than this a month is picked only where it opens a section (pick). */
    static final float PICK_MIN = 500f;
    /** How many changes ahead a skill with one way to go is looked at (an atmosphere thins over several). */
    static final int LOOK = 3;
    /** What a change the colony's plan wants or keeps counts for, before the months. */
    static final float PLAN_HELP = CATuning.PLAN_COND_REMOVE / 12f, PLAN_UNDO = CATuning.PLAN_COND_ADD / 9f;
    /** Share of a colony's full income a Pather cell's sabotage is taken to cost. */
    static final float CELL_SHARE = 0.05f;
    static final int VALUE_DAYS = 7;

    // ---------------- the library ----------------

    static Boolean on;
    static boolean warned;

    public static boolean on() {
        if (on == null) {
            try { on = Global.getSettings().getModManager().isModEnabled(MOD); } catch (Throwable t) { return false; }
        }
        return on;
    }

    static void failed(String what, Throwable t) {
        if (warned) return;
        warned = true;
        CADiagnostics.LOG.warn(CADiagnostics.TAG + "specialists: " + what + " failed. Specialist administrators count as plain ones while it fails", t);
    }

    static Object call(Object o, String name) throws Exception { return CARefl.call(o, name); }

    /** The library's saved data, or null: only read, so a save without it stays without it. */
    static Object data() {
        try { return Global.getSector().getMemoryWithoutUpdate().get(DATA); } catch (Throwable t) { return null; }
    }

    /** CACompat: the classes and methods this reads are there. */
    static boolean link() throws Exception {
        String pkg = "Jaydee8652.JaydeeProficiencies.specialists.";
        Class<?> sp = CARefl.type(pkg + "data.jdp_Specialist"), dt = CARefl.type(pkg + "data.jdp_SpecialistData"),
                sec = CARefl.type(pkg + "data.SpecialistSkillSection"), pl = CARefl.type(pkg + "plugins.jdp_BaseProficiencyPlugin");
        for (String n : new String[]{"getHired", "getLevel", "getMaxLevel", "getActiveSkills", "getMentor", "getMentee", "getProficiencySpecId",
                "getProficiencySpec", "getProficiencyPlugin"}) CARefl.method(sp, n);
        CARefl.method(sp, "addSkill", String.class, float.class);
        CARefl.method(sp, "removeSkill", String.class);
        CARefl.method(sp, "setMentor", String.class);
        CARefl.method(sp, "setMentee", String.class);
        CARefl.method(dt, "getSpecialist", String.class);
        CARefl.method(dt, "createApprentice", PersonAPI.class);
        for (String n : new String[]{"getPreviousSkillsRequirement", "getSectionId", "isMutuallyExclusive", "getSkills", "getSkillItemMap"}) CARefl.method(sec, n);
        CARefl.method(pl, "getSections", Boolean.class);
        return true;
    }

    static Object found(String personId) throws Exception {
        Object data = data();
        return data == null || personId == null ? null : CARefl.invoke(CARefl.method(data.getClass(), "getSpecialist", String.class), data, personId);
    }

    /** p's record in the library when they are a hired specialist or somebody's apprentice, else null. */
    static Object record(PersonAPI p) {
        if (!on() || p == null) return null;
        try {
            if (p.isPlayer() || p.isAICore()) return null;
            Object sp = found(p.getId());
            if (sp == null || !Boolean.TRUE.equals(call(sp, "getHired"))) return null;
            return plain(sp) && NOBODY.equals(call(sp, "getMentor")) ? null : sp;   // an apprentice whose mentor was taken away: their skills are off
        } catch (Throwable t) { failed("reading an administrator", t); return null; }
    }

    /** Whether this record is an apprentice's (or was one's): no proficiency of their own. */
    static boolean plain(Object sp) throws Exception { return DUMMY.equals(call(sp, "getProficiencySpecId")); }

    /** A specialist or apprentice: other administrators and cores do not take their place. */
    public static boolean guarded(PersonAPI p) { return record(p) != null; }

    @SuppressWarnings("unchecked")
    static Map<String, Float> skills(Object sp) throws Exception {
        Map<String, Float> l = (Map<String, Float>) call(sp, "getActiveSkills");
        return l == null ? new LinkedHashMap<String, Float>() : new LinkedHashMap<String, Float>(l);
    }

    // ---------------- the skill tree ----------------

    /** One section of a tree. need: skills held in the sections before it. items: what a skill takes ("" when it isn't a commodity). */
    static final class Sect {
        int need;
        boolean root, exclusive;
        final Set<String> skills = new TreeSet<String>();
        final Map<String, String> items = new HashMap<String, String>();
        final Map<String, Integer> counts = new HashMap<String, Integer>();
    }

    @SuppressWarnings("unchecked")
    static List<Sect> tree(Object sp) throws Exception {
        Object plugin = call(sp, "getProficiencyPlugin");
        List<Object> raw = (List<Object>) CARefl.invoke(CARefl.method(plugin.getClass(), "getSections", Boolean.class), plugin, !plain(sp));
        List<Sect> out = new ArrayList<Sect>();
        for (Object r : raw) {
            Sect s = new Sect();
            s.need = ((Number) call(r, "getPreviousSkillsRequirement")).intValue();
            s.root = ROOT.equals(call(r, "getSectionId"));
            s.exclusive = Boolean.TRUE.equals(call(r, "isMutuallyExclusive"));
            s.skills.addAll(((Map<String, Float>) call(r, "getSkills")).keySet());
            Map<String, CargoStackAPI> items = (Map<String, CargoStackAPI>) call(r, "getSkillItemMap");
            if (items != null) for (Map.Entry<String, CargoStackAPI> e : items.entrySet()) {
                CargoStackAPI st = e.getValue();
                if (st == null) continue;
                s.items.put(e.getKey(), st.isCommodityStack() && st.getCommodityId() != null ? st.getCommodityId() : "");
                s.counts.put(e.getKey(), Math.max(1, Math.round(st.getSize())));
            }
            out.add(s);
        }
        return out;
    }

    /** Pure: skills held in the sections before number i. */
    static int before(List<Sect> tree, int i, Set<String> held) {
        Set<String> n = new HashSet<String>();
        for (int k = 0; k < i; k++) for (String id : tree.get(k).skills) if (held.contains(id)) n.add(id);
        return n.size();
    }

    static boolean any(Set<String> a, Set<String> b) {
        for (String s : a) if (b.contains(s)) return true;
        return false;
    }

    /**
     * Pure: the skill a free point goes to, or null. worth: credits a month by skill; a skill that isn't in it is left to you.
     * The best one worth PICK_MIN or more; failing that, one that costs nothing (0 or more), when a section still closed has one
     * worth it and the levels reach it. One skill of an exclusive section, never a second.
     */
    static String pick(List<Sect> tree, Set<String> held, int level, int max, Map<String, Float> worth) {
        if (level - held.size() <= 0) return null;
        String best = null, filler = null;
        float bestV = 0f, fillV = 0f;
        boolean later = false;
        for (int i = 0; i < tree.size(); i++) {
            Sect s = tree.get(i);
            if (s.root || (s.exclusive && any(s.skills, held))) continue;
            boolean open = before(tree, i, held) >= s.need;
            for (String id : s.skills) {
                Float v = worth.get(id);
                if (held.contains(id) || v == null) continue;
                if (!open) { if (v >= PICK_MIN && s.need < max) later = true; continue; }
                if (v >= PICK_MIN) { if (best == null || v > bestV) { best = id; bestV = v; } }
                else if (v >= 0f && (filler == null || v > fillV)) { filler = id; fillV = v; }
            }
        }
        return best != null ? best : later ? filler : null;
    }

    /** Pure: whether the library lets this skill be taken off: not a root one, and no later section in use needs its count. */
    static boolean removable(List<Sect> tree, Set<String> held, String id) {
        if (!held.contains(id)) return false;
        Set<String> rest = new HashSet<String>(held);
        rest.remove(id);
        for (int i = 0; i < tree.size(); i++) {
            Sect s = tree.get(i);
            if (s.root && s.skills.contains(id)) return false;
            if (any(s.skills, rest) && before(tree, i, rest) < s.need) return false;
        }
        return true;
    }

    // ---------------- permanent changes ----------------

    /** One change from the library's lists: reagent goes, product comes. weight: null for the skill's own changes, else a side effect's chance. */
    static final class Proc {
        String product, reagent, side;
        Float weight;
        Collection<String> black, white;
        boolean allowed(Set<String> now) {
            if (black != null) for (String c : black) if (now.contains(c)) return false;
            if (white != null) for (String c : white) if (!now.contains(c)) return false;
            return (reagent == null || now.contains(reagent)) && (product == null || !now.contains(product));
        }
        Set<String> after(Set<String> now) {
            Set<String> a = new HashSet<String>(now);
            if (product != null) a.add(product);
            if (reagent != null) a.remove(reagent);
            if (side != null) a.remove(side);
            return a;
        }
    }

    static final Map<String, List<Proc>> PROCS = new HashMap<String, List<Proc>>();

    /** The class a skill's colony effect is written in (the outer one), or null. */
    static Class<?> home(String skill) {
        try {
            SkillSpecAPI spec = Global.getSettings().getSkillSpec(skill);
            for (SkillSpecAPI.SkillEffectSpecAPI ef : spec.getEffectsAPI()) {
                MarketSkillEffect x;
                try { x = ef.getAsMarketEffect(); } catch (Throwable t) { continue; }
                if (x == null) continue;
                String n = x.getClass().getName();
                int in = n.indexOf('$');
                return in < 0 ? x.getClass() : CARefl.type(n.substring(0, in));
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** What a skill changes for good, from its class's terraformingProcessMap; empty when it has none. */
    @SuppressWarnings("unchecked")
    static List<Proc> procs(String skill) {
        List<Proc> out = PROCS.get(skill);
        if (out != null) return out;
        out = new ArrayList<Proc>();
        try {
            Class<?> c = home(skill);
            Object f = c == null ? null : CARefl.declared(c, "terraformingProcessMap");
            Object l = f == null ? null : CARefl.get(f, null);
            if (l instanceof Collection) for (Object r : (Collection<Object>) l) {
                Proc p = new Proc();
                p.product = (String) call(r, "getProduct");
                p.reagent = (String) call(r, "getReagent");
                p.side = (String) call(r, "getSideEffect");
                p.weight = (Float) call(r, "getWeight");
                Object b = CARefl.declared(r.getClass(), "blacklist"), w = CARefl.declared(r.getClass(), "whitelist");
                p.black = b == null ? null : (Collection<String>) CARefl.get(b, r);
                p.white = w == null ? null : (Collection<String>) CARefl.get(w, r);
                out.add(p);
            }
        } catch (Throwable t) { failed("reading what " + skill + " changes", t); out.clear(); }
        PROCS.put(skill, out);
        return out;
    }

    /** A number from the skill's class, so the mod's own changes to it count; fallback: as read at 6.1.0. */
    static float num(String skill, String field, float fallback) {
        try {
            Class<?> c = home(skill);
            Object f = c == null ? null : CARefl.declared(c, field), v = f == null ? null : CARefl.get(f, null);
            return v instanceof Number ? ((Number) v).floatValue() : fallback;
        } catch (Throwable t) { return fallback; }
    }

    interface Judge { float of(Set<String> after); }

    static List<Proc> open(List<Proc> all, Set<String> now) {
        List<Proc> out = new ArrayList<Proc>();
        for (Proc p : all) if (p.weight == null && p.allowed(now)) out.add(p);
        return out;
    }

    /**
     * Pure: what one change of the skill is worth a month from then on: the average of the ones it can make (the mod picks one at
     * random), and the side effects by their chances. With one way to go, what it leads to counts as well: the best average
     * over the next LOOK changes. made: the changes made so far; the library adds them to every side effect's chance.
     */
    static float perStep(List<Proc> all, Set<String> now, float made, Judge j) {
        List<Proc> open = open(all, now);
        if (open.isEmpty()) return 0f;
        float v = 0f;
        for (Proc p : open) v += j.of(p.after(now));
        v /= open.size();
        if (open.size() == 1) {
            Set<String> at = open.get(0).after(now);
            for (int n = 2; n <= LOOK; n++) {
                List<Proc> next = open(all, at);
                if (next.size() != 1) break;
                at = next.get(0).after(at);
                v = Math.max(v, j.of(at) / n);
            }
        }
        float side = 0f, weights = 0f;
        for (Proc p : all) if (p.weight != null && p.allowed(now)) {
            weights += p.weight + made;
            if (p.product != null || p.reagent != null) side += (p.weight + made) * j.of(p.after(now));
        }
        return v + (weights > 0f ? side / weights : 0f);
    }

    /** Pure: credits a month for a change worth this much a month, made every `days` days (one a stay at most). */
    static float monthly(float perStep, float days) {
        return perStep * (perStep > 0f ? GAIN_MONTHS : LOSS_MONTHS) * 30f / Math.max(STAY_DAYS, days);
    }

    /** {m's plan, what terraforming keeps there, what it keeps off}, read once a day for all of a colony's skills. */
    static Object[] plan(MarketAPI m, CAData.Profile prof, Set<String> now) {
        int day = CATime.today();
        if (day != planDay) { PLANS.clear(); planDay = day; }
        String key = m.getId() + "@" + prof + now.hashCode();
        Object[] k = PLANS.get(key);
        if (k != null) return k;
        k = new Object[]{null, Collections.<String>emptySet(), Collections.<String>emptySet()};
        try {
            CAPlan.Plan plan = CAPlan.build(m, prof);
            Set<String>[] ka = CATerraform.keepAvoid(m, plan, now);
            k = new Object[]{plan, ka[0], ka[1]};
        } catch (Throwable t) { CAStep.warn("specialists", "plan of " + m.getName() + " could not be read", t); }
        PLANS.put(key, k);
        return k;
    }

    /** 0.3.84.0: one of these changes the planet itself, and not only who lives on it. */
    static boolean terraforms(Collection<Proc> open, Set<String> now) {
        for (Proc p : open) {
            Set<String> after = p.after(now);
            for (String c : after) if (!now.contains(c) && !c.equals(MINORITY) && !c.equals(SUBPOP)) return true;
            for (String c : now) if (!after.contains(c) && !c.equals(MINORITY) && !c.equals(SUBPOP)) return true;
        }
        return false;
    }

    static final Map<String, Object[]> PLANS = new HashMap<String, Object[]>();
    static int planDay = Integer.MIN_VALUE;

    @SuppressWarnings("unchecked")
    static float steps(String skill, final MarketAPI m, final CAData.Profile prof) {
        List<Proc> all = procs(skill);
        if (all.isEmpty()) return 0f;
        final Set<String> now = CATerraform.conditions(m);
        if (open(all, now).isEmpty()) return 0f;
        if (CALimits.terraOff() && terraforms(open(all, now), now)) return -PLAN_UNDO;   // 0.3.84.0: no skill that changes the planet
        Object[] kept = plan(m, prof, now);
        final CAPlan.Plan pl = (CAPlan.Plan) kept[0];
        final Set<String> keep = (Set<String>) kept[1], avoid = (Set<String>) kept[2];
        String made = "$" + skill + "_GO_0_depletions";
        float v = perStep(all, now, m.getMemoryWithoutUpdate().contains(made) ? m.getMemoryWithoutUpdate().getFloat(made) : 0f, new Judge() {
            public float of(Set<String> after) {
                float x = CAConditions.changeUsed(m, after, prof, pl) + CAEconomy.hazardPaySaved(m, after);
                if (now.contains(SUBPOP) && !after.contains(SUBPOP) && after.contains(MINORITY))   // 2 stability for 1
                    x += CAItems.stabilityWorth(m, m.getStability().getModifiedValue(), 1f);
                if (!CATerraSim.valid(now, after, keep, avoid)) return x - PLAN_UNDO;
                if (pl != null) for (CAPlan.Step st : pl.steps) {
                    if (st.kind == CAPlan.Kind.COND && !now.contains(st.id) && after.contains(st.id)) x += PLAN_HELP;
                    else if (st.kind == CAPlan.Kind.NOCOND && now.contains(st.id) && !after.contains(st.id)) x += PLAN_HELP;
                }
                return x;
            }
        });
        return monthly(v, DAYS.containsKey(skill) ? DAYS.get(skill) : DAYS_UNKNOWN);
    }

    // ---------------- what a skill is worth at a colony ----------------

    static final class Kept { Float v; int day, conds; }
    static final Map<String, Kept> VALUES = new HashMap<String, Kept>();
    static int unrestDay = Integer.MIN_VALUE, unrest;

    /** What p's specialist skills add at m a month, without the ones CAItems.skillWorth counts. 0 for anybody else. */
    static float worth(MarketAPI m, PersonAPI p) {
        Object sp = m == null ? null : record(p);
        if (sp == null) return 0f;
        float v = 0f;
        try {
            for (String id : skills(sp).keySet()) {
                Float x = COUNTED.contains(id) ? null : value(id, m);
                if (x != null) v += x;
            }
            int day = CATime.today();
            if (day != spareDay) { SPARE.clear(); spareDay = day; }
            String key = p.getId() + "@" + m.getId();
            Float free = SPARE.get(key);
            if (free == null) {
                free = unused(m, p, sp);
                if (!CAEngine.noProbe) SPARE.put(key, free);
            }
            v += free;
        } catch (Throwable t) { failed("valuing an administrator", t); }
        return v;
    }

    /** unused by "person@colony", for the day: it reads the whole skill tree. */
    static final Map<String, Float> SPARE = new HashMap<String, Float>();
    static int spareDay = Integer.MIN_VALUE;

    /** What the skills Auto would pick with p's free points add at m: run picks them once they govern it. 0 where the picks are yours. */
    static float unused(MarketAPI m, PersonAPI p, Object sp) throws Exception {
        CASettings s = CAData.settings();
        Set<String> held = new HashSet<String>(skills(sp).keySet());
        int level = ((Number) call(sp, "getLevel")).intValue(), max = ((Number) call(sp, "getMaxLevel")).intValue();
        if (level <= held.size() || !s.adminOptimal || CAData.get().colony(m.getId()).mode != CAData.Mode.AUTO) return 0f;
        List<Sect> tree = tree(sp);
        Map<String, Float> worth = worths(s, m, p, tree, held);
        float v = 0f;
        for (String id = pick(tree, held, level, max, worth); id != null; id = pick(tree, held, level, max, worth)) { held.add(id); v += worth.get(id); }
        return v;
    }

    /** Credits a month by skill, for the ones Auto may pick at m (choice). */
    static Map<String, Float> worths(CASettings s, MarketAPI m, PersonAPI p, List<Sect> tree, Set<String> held) throws Exception {
        Map<String, Float> worth = new HashMap<String, Float>();
        for (Sect t : tree) for (String id : t.skills) {
            Float v = held.contains(id) ? null : choice(s, m, p, id, t);
            if (v != null) worth.put(id, v);
        }
        return worth;
    }

    /** Credits a month of one skill at m; null: left to you. Kept VALUE_DAYS, and worked out again once a condition changes. */
    static Float value(final String skill, final MarketAPI m) {
        int conds = CATerraform.conditions(m).hashCode() * 31 + m.getSize(), day = CATime.today();
        String key = skill + "@" + m.getId();
        Kept k = VALUES.get(key);
        if (k != null && k.conds == conds && day >= k.day && day - k.day < VALUE_DAYS + (key.hashCode() & 3)) return k.v;
        final Kept n = new Kept();
        n.day = day; n.conds = conds;
        CAMemo.scope(new Runnable() { public void run() {
            try { n.v = compute(skill, m, CAData.get().colony(m.getId()).profile); }
            catch (Throwable t) { n.v = 0f; failed("valuing " + skill + " at " + m.getName(), t); }
        } });
        if (!CAEngine.noProbe) VALUES.put(key, n);   // not from research's what-if
        return n.v;
    }

    static float unit(String com) { return Global.getSettings().getCommoditySpec(com).getBasePrice() * CAEngine.unitValue; }

    /** What an input costs a month: the planner's rule (CAEngine.demand): counted while your colonies lack it. */
    static float input(String com, float units) {
        Integer lack = CAEngine.empireDeficits().get(com);
        return lack == null || lack <= 0 ? 0f : Global.getSettings().getCommoditySpec(com).getBasePrice() * CATuning.SHORT_INPUT_PRICE * units;
    }

    /** A change in m's hazard rating (0.25: +25%) in credits a month: upkeep follows it, and growth slows with it. */
    static float hazard(MarketAPI m, float delta, CAData.Profile prof) {
        float upkeep = Math.max(0f, m.getGrossIncome() - m.getNetIncome());
        return -delta * (upkeep / Math.max(0.5f, m.getHazardValue()) + 10f * CAEngine.goalWeights(prof)[6] / 2f);
    }

    /** m's working building with this tag, as the mod looks for it; null when there is none. */
    static Industry tagged(MarketAPI m, String tag) {
        for (Industry i : m.getIndustries()) {
            try { if (i.getSpec().hasTag(tag)) return i.isFunctional() ? i : null; } catch (Throwable ignored) { }
        }
        return null;
    }

    static boolean solid(MarketAPI m) { PlanetAPI p = m.getPlanetEntity(); return p != null && !p.isGasGiant(); }

    static boolean farms(MarketAPI m) { return m.getIndustry("farming") != null || m.getIndustry("aquaculture") != null || tagged(m, "farming") != null; }

    /** A building's output in credits a month, these goods only (null: all), without this skill's own multiplier. */
    static float output(Industry i, String skill, Collection<String> only) {
        float v = 0f;
        for (MutableCommodityQuantity q : i.getAllSupply()) {
            if (only != null && !only.contains(q.getCommodityId())) continue;
            v += without(q.getQuantity(), skill) * unit(q.getCommodityId());
        }
        return v;
    }

    /** Pure: a stat without the multipliers this skill put on it. */
    static float without(MutableStat s, String skill) {
        float v = s.getModifiedValue();
        for (Map.Entry<String, MutableStat.StatMod> e : s.getMultMods().entrySet())
            if (e.getKey() != null && e.getKey().startsWith(skill) && e.getValue().getValue() > 0f) v /= e.getValue().getValue();
        return Math.max(0f, v);
    }

    /** The Pather interest of m's buildings without the skill: the library multiplies each one's by a stat of the colony. */
    static float interest(MarketAPI m) {
        MutableStat mult = m.getStats().getDynamic().getStat("jdp_patherInterestMult");
        Map<String, MutableStat.StatMod> off = new HashMap<String, MutableStat.StatMod>();
        for (Map.Entry<String, MutableStat.StatMod> e : mult.getMultMods().entrySet()) if (e.getKey() != null && e.getKey().startsWith(COINTEL)) off.put(e.getKey(), e.getValue());
        float v = 0f;
        try {
            for (String k : off.keySet()) mult.unmodifyMult(k);
            for (Industry i : m.getIndustries()) try { v += i.getPatherInterest(); } catch (Throwable ignored) { }
        } finally {
            for (Map.Entry<String, MutableStat.StatMod> e : off.entrySet()) mult.modifyMult(e.getKey(), e.getValue().getValue(), e.getValue().getDesc());
        }
        return v;
    }

    static Float compute(String skill, MarketAPI m, CAData.Profile prof) {
        if (ATROCITY.equals(skill)) return null;   // claims and saturation bombardment are yours to decide
        if (MENTORSHIP.equals(skill) || HACKING.equals(skill) || MARINES.equals(skill)) return 0f;   // nothing at the colony itself
        if (TECH.equals(skill)) {
            boolean mines = false;
            for (Industry i : m.getIndustries()) if ("techmining".equals(i.getId()) || CAPlan.leadsTo("techmining", i.getId())) mines = true;
            return mines ? num(TECH, "TECH_BONUS", 1f) * CAEngine.techMiningMonthly(m) : 0f;
        }
        if (ATOMIC.equals(skill)) {
            Industry mine = tagged(m, "mining");
            if (mine == null || !solid(m)) return 0f;
            return (num(ATOMIC, "MINING_BONUS", 2f) - 1f) * output(mine, ATOMIC, Arrays.asList("ore", "rare_ore", "organics", "volatiles"))
                    - input("fuel", m.getSize()) + steps(ATOMIC, m, prof);
        }
        if (ACCELERATOR.equals(skill)) {
            if (tagged(m, "spaceport") == null) return 0f;
            float hz = num(ACCELERATOR, "HAZARD", 0.15f);
            float v = num(ACCELERATOR, "ACCESS", 0.25f) * CAItems.ACCESS_WORTH + hazard(m, hz, prof) + input("fuel", Math.max(1, m.getSize() - 2));
            boolean ice = m.getPlanetEntity() != null && iceWorld(m.getPlanetEntity().getTypeId());
            for (MarketAPI o : Misc.getPlayerMarkets(false)) {   // the hazard goes to every colony of the system, the ice to the others
                if (o == m || o.getStarSystem() == null || o.getStarSystem() != m.getStarSystem()) continue;
                v += hazard(o, hz, prof);
                if (ice && farms(o)) v += num(ACCELERATOR, "FARMING_BONUS", 1f) * unit("food");
            }
            return v;
        }
        if (ATMOSPHERE.equals(skill)) return solid(m) ? steps(ATMOSPHERE, m, prof) - input("food", num(ATMOSPHERE, "FOOD_COST", 2f)) : 0f;
        if (ECOSPHERE.equals(skill)) {
            float mult = num(ECOSPHERE, "HAZARD", 0.85f);
            if (m.hasCondition(WATER)) mult -= num(ECOSPHERE, "WATER_BONUS", 0.1f);
            return hazard(m, -(1f - mult) * without(m.getHazard(), ECOSPHERE), prof) - input("volatiles", m.getSize()) + steps(ECOSPHERE, m, prof);
        }
        if (SOLAR.equals(skill)) {
            if (m.hasCondition("solar_array")) return steps(SOLAR, m, prof);
            float v = farms(m) ? 2f * unit("food") : 0f;
            for (String c : new String[]{"hot", "poor_light"}) if (m.hasCondition(c)) v += hazard(m, -0.25f, prof);
            if (m.hasCondition(ARRAY)) return v + steps(SOLAR, m, prof);
            Industry forge = tagged(m, "heavyindustry");
            PlanetAPI pl = m.getPlanetEntity();
            if (forge == null || pl == null || pl.getOrbitFocus() == null) return 0f;
            float goods = 0f;   // while it is built: half of the building's supply bonus (cores, improvements, the administrator), not of its output
            for (MutableCommodityQuantity q : forge.getAllSupply()) if (q.getQuantity().getModifiedInt() > 0) goods += unit(q.getCommodityId());
            return v - (1f - num(SOLAR, "INDUSTRY_COST", 0.5f)) * without(forge.getSupplyBonus(), SOLAR) * goods * (117f / 30f) / GAIN_MONTHS;
        }
        if (COINTEL.equals(skill)) {
            if (m.getSize() < 4 || interest(m) < CALowProfile.cellLine()) return 0f;
            return CELL_SHARE * CAItems.fullIncome(m) + CAItems.stabilityWorth(m, m.getStability().getModifiedValue(), 1f);
        }
        if (RECIV.equals(skill)) return steps(RECIV, m, prof);
        if (RADICAL.equals(skill))
            return num(RADICAL, "BONUS", 3f) / 100f * unrest() * CAItems.fullIncome(m) / Math.max(1f, m.getIncomeMult().getModifiedValue());
        if (CONSTRAINED.equals(skill)) {
            float v = 0f;
            for (Industry i : m.getIndustries()) {
                if (i.getAICoreId() == null) continue;
                if (alphaBonus(i)) { v = 0f; continue; }   // the skill's code takes its bonus off the buildings before this one
                if (!i.isFunctional()) continue;
                for (MutableCommodityQuantity q : i.getAllSupply()) if (q.getQuantity().getModifiedInt() > 0) v += unit(q.getCommodityId());
            }
            return v;
        }
        return measured(skill, m, prof);
    }

    static boolean iceWorld(String type) {
        try {
            Class<?> c = home(ACCELERATOR);
            Object f = c == null ? null : CARefl.declared(c, "JDP_WATER"), v = f == null ? null : CARefl.get(f, null);
            if (v instanceof Collection) return ((Collection<?>) v).contains(type);
        } catch (Throwable ignored) { }
        return Arrays.asList("jdp_glassed", "frozen", "cryovolcanic", "rocky_ice", "ice_giant").contains(type);
    }

    /** The core already raises this building's output, so Constrained Intelligences adds nothing to it. */
    static boolean alphaBonus(Industry i) {
        for (MutableStat.StatMod x : i.getSupplyBonus().getFlatMods().values())
            if (x != null && x.desc != null && x.desc.startsWith("Alpha core")) return true;
        return false;
    }

    /** Recent unrest over every colony of the sector, read once a day. */
    static int unrest() {
        int day = CATime.today();
        if (day == unrestDay) return unrest;
        int n = 0;
        for (MarketAPI m : Global.getSector().getEconomy().getMarketsCopy()) n += RecentUnrest.getPenalty(m);
        unrestDay = day; unrest = n;
        return n;
    }

    /** Another mod's skill, from its effect on a probe colony like m. One that can't be measured counts as nothing. */
    static float measured(String skill, MarketAPI m, CAData.Profile prof) {
        CASimulator.Effects e = CASimulator.measureSkill(m, skill);
        if (e == null || e.error != null) return 0f;
        float[] w = CAEngine.goalWeights(prof);
        float v = CAItems.stabilityWorth(m, m.getStability().getModifiedValue(), e.stability) + e.access * CAItems.ACCESS_WORTH
                + e.ground * w[3] + e.fleet * w[4] + e.quality * w[5] + e.incomeMult * CAItems.fullIncome(m) + hazard(m, e.hazard, prof)
                - e.upkeepMult * Math.max(0f, m.getGrossIncome() - m.getNetIncome()) + steps(skill, m, prof);
        for (Map.Entry<String, Integer> s : e.supply.entrySet()) v += s.getValue() * unit(s.getKey());
        return v;
    }

    // ---------------- where they govern ----------------

    /** A skill the specialist has works against m: its permanent changes or its costs outweigh what it adds. */
    static boolean harmed(MarketAPI m, Object sp) {
        try {
            for (String id : skills(sp).keySet()) {
                Float v = COUNTED.contains(id) ? null : value(id, m);
                if (v != null && v < 0f) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /** A Makeshift Solar Array falls within the day once its specialist leaves: 3 unrest and every industry disrupted. One being built is given up. */
    static boolean holds(MarketAPI m, PersonAPI p) {
        try { return (m.hasCondition(ARRAY) || m.hasTag(SOLAR + "_GO_0_panels")) && !m.hasCondition("solar_array") && p.getStats().getSkillLevel(SOLAR) > 0f; } catch (Throwable t) { return false; }
    }

    /** Whether p stays at m for now: CAItems.moveAdmin and seat. False for an administrator who isn't a specialist. */
    static boolean stays(MarketAPI m, PersonAPI p) {
        Object sp = record(p);
        if (sp == null) return false;
        if (holds(m, p)) return true;
        Long at = CAMark.at("specseat:" + p.getId());
        return at != null && CAMark.days(at, CAMark.now()) < STAY_DAYS && !harmed(m, sp);
    }

    /** Auto placed p: the days they stay start. Nothing for an administrator who isn't a specialist. */
    static void seated(PersonAPI p) { if (record(p) != null) CAMark.set("specseat:" + p.getId(), CAMark.now()); }

    /** Pure: what a swap adds a month. here and there: the specialist at the two colonies; other: the plain administrator. */
    static float swapGain(float specThere, float specHere, float otherThere, float otherHere) { return specThere - otherThere + otherHere - specHere; }

    /**
     * A specialist takes a colony from a hired administrator who isn't one, when their skills add clearly more there; the other
     * goes to the colony the specialist leaves, or is free. The colony limit does not change: both were governed already.
     */
    static boolean seat(CAData d, List<MarketAPI> markets) {
        if (!on() || data() == null) return false;
        AdminData bestS = null, bestO = null;
        float bestGain = 0f;
        List<AdminData> all = Global.getSector().getCharacterData().getAdmins();
        for (AdminData a : all) {
            PersonAPI p = a.getPerson();
            MarketAPI from = a.getMarket();
            if (record(p) == null || (from == null ? !CAItems.arrived(d, a) : !markets.contains(from) || stays(from, p))) continue;
            float ownS = CAStability.adminOwn(p), salary = Misc.getAdminSalary(p), here = from == null ? 0f : CAItems.adminWorth(from, p);
            for (AdminData b : all) {
                PersonAPI o = b.getPerson();
                MarketAPI to = b.getMarket();
                if (b == a || o == null || to == null || to == from || o.isAICore() || record(o) != null || CARuins.historian(o)) continue;
                if (!markets.contains(to) || CARogue.adminLocked(to)) continue;
                float own = CAStability.adminOwn(o);
                float gain = swapGain(CAItems.adminWorth(to, p), here, CAItems.adminWorth(to, o), from == null ? 0f : CAItems.adminWorth(from, o));
                if (from == null) gain -= (salary - Misc.getAdminSalary(o)) * (1f - CAItems.idleSalaryMult());
                if (gain <= Math.max(CAItems.MOVE_MARGIN, 0.25f * salary) || gain <= bestGain) continue;
                if (!CAStability.canLose(to, ownS - own, null) || (from != null && !CAStability.canLose(from, own - ownS, null))) continue;
                bestGain = gain; bestS = a; bestO = b;
            }
        }
        if (bestS == null) return false;
        MarketAPI from = bestS.getMarket(), to = bestO.getMarket();
        PersonAPI p = bestS.getPerson(), o = bestO.getPerson();
        try {
            to.setAdmin(p);
            if (from != null) from.setAdmin(o);
            bestS.setMarket(to);
            bestO.setMarket(from);
            d.adminTransit().remove(p.getId());
            seated(p);
            CALog.did(to.getName() + ": Administrator " + p.getNameString() + " took over from " + o.getNameString() + " (+" + Misc.getDGSCredits(bestGain)
                    + " a month). " + (from != null ? o.getNameString() + " governs " + from.getName() + " now." : o.getNameString() + " is free."));
            return true;
        } catch (Throwable t) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "specialist placement at " + to.getName() + " failed", t);
            return false;
        }
    }

    /**
     * CAUndo.tfHeld: the governor's skill takes this change back: it removes what a project would add, or adds what one would
     * remove. Such a project waits while they govern.
     */
    static boolean undoes(MarketAPI m, String cond, boolean adding) {
        if (!on() || m == null || cond == null) return false;
        Object sp = record(m.getAdmin());
        if (sp == null) return false;
        try {
            Set<String> after = new HashSet<String>(CATerraform.conditions(m));
            if (adding) after.add(cond); else after.remove(cond);
            for (String id : skills(sp).keySet()) {
                if (COUNTED.contains(id) || (ATOMIC.equals(id) && tagged(m, "mining") == null) || ((ATOMIC.equals(id) || ATMOSPHERE.equals(id)) && !solid(m))) continue;
                for (Proc p : procs(id)) if (p.weight == null && cond.equals(adding ? p.reagent : p.product) && p.allowed(after)) return true;
            }
        } catch (Throwable t) { failed("reading a governor's skills", t); }
        return false;
    }

    // ---------------- skills and apprentices ----------------

    /** Daily: each specialist at a colony on Auto or Approve gets one step: a harmful skill off, a skill, or an apprentice. */
    static void run(CAData d, CASettings s, List<MarketAPI> managed) {
        if (!on() || !s.adminOptimal || data() == null) return;
        for (AdminData a : new ArrayList<AdminData>(Global.getSector().getCharacterData().getAdmins())) {
            try { one(d, s, a, managed); }
            catch (Throwable t) { failed("the skills of " + (a.getPerson() == null ? "an administrator" : a.getPerson().getNameString()), t); }
        }
    }

    static void one(CAData d, final CASettings s, AdminData a, List<MarketAPI> managed) throws Exception {
        final PersonAPI p = a.getPerson();
        final MarketAPI m = a.getMarket();
        if (p == null || m == null || !managed.contains(m) || CASiege.free(Collections.singletonList(m)).isEmpty()) return;
        final Object sp = record(p);
        if (sp == null) return;
        CAData.Mode mode = d.colony(m.getId()).mode;
        boolean auto = mode == CAData.Mode.AUTO;
        if (!auto && mode != CAData.Mode.APPROVE) return;
        final List<Sect> tree = tree(sp);
        Map<String, Float> held = skills(sp);
        for (String k : CAMark.keys("specpick:" + p.getId() + "|")) if (!held.containsKey(k.substring(k.indexOf('|') + 1))) CAMark.clear(k);   // taken off on the library's screen: picked again there, it is yours
        if (auto) for (String id : held.keySet()) {
            Float v = CAMark.at("specpick:" + p.getId() + "|" + id) == null || COUNTED.contains(id) || held.get(id) > 1f ? null : value(id, m);   // one you made elite stays
            if (v != null && v < 0f && !holds(m, p) && !locked(m, id) && removable(tree, held.keySet(), id)) { drop(m, p, sp, section(tree, id), id); return; }
        }
        int level = ((Number) call(sp, "getLevel")).intValue(), max = ((Number) call(sp, "getMaxLevel")).intValue();
        if (waiting(s, m, p, sp, tree, held.keySet(), level, max)) return;
        Map<String, Float> worth = worths(s, m, p, tree, held.keySet());
        for (String id = pick(tree, held.keySet(), level, max, worth); id != null; id = pick(tree, held.keySet(), level, max, worth)) {
            if (auto) { give(s, m, p, sp, section(tree, id), id, false); return; }
            if (offer(m, p, sp, section(tree, id), id, worth.get(id))) return;
            worth.remove(id);   // you rejected it: the next best one is offered
        }
        if (held.containsKey(MENTORSHIP) && !plain(sp) && NOBODY.equals(call(sp, "getMentee"))) apprentice(s, m, p, sp, managed, auto);
    }

    /** Approve: one skill to the approvals. False while your rejection of it holds. */
    static boolean offer(final MarketAPI m, final PersonAPI p, final Object sp, final Sect sect, final String id, float v) {
        String item = sect.items.get(id);
        return CAApprovals.offer("specskill:" + p.getId() + "|" + id, "specialist", m, "New skill for " + p.getNameString() + ": " + name(id), 0f, 0f, null,
                new CAApprovals.Act() { public String run() { return give(CAData.settings(), m, p, sp, sect, id, true); } },
                v >= PICK_MIN ? "It adds about " + Misc.getDGSCredits(v) + " a month at " + m.getName() + "." : "It opens the next skills of their proficiency.",
                item != null ? "It uses up " + sect.counts.get(id) + " " + commodity(item) + " from Autopilot Storage." : null,
                procs(id).isEmpty() ? null : "It will slowly change the planet, and the changes are permanent.") != null;
    }

    /**
     * An item give() shipped for a skill, mark "specitem:person|skill|colony|item|count": true while it is on its way, and on
     * the day it is there and the skill is given, so no other skill takes the point and an approved one is not asked twice.
     */
    static boolean waiting(CASettings s, MarketAPI m, PersonAPI p, Object sp, List<Sect> tree, Set<String> held, int level, int max) {
        for (String k : CAMark.keys("specitem:" + p.getId() + "|")) {
            String[] x = k.split("\\|");
            Sect t = x.length == 5 && x[2].equals(m.getId()) ? section(tree, x[1]) : null;
            boolean open = t != null && x[1].equals(pick(tree, held, level, max, Collections.singletonMap(x[1], PICK_MIN)));
            int n = open ? t.counts.get(x[1]) : 0;
            if (open && CAStores.inTransit(x[3], m.getId()) >= n) return true;
            CAMark.clear(k);
            if (open && CAStores.of(m).getCommodityQuantity(x[3]) >= n && give(s, m, p, sp, t, x[1], true) == null) return true;
        }
        return false;
    }

    /** How many of an item are at a colony for a skill there, but's own aside: not for a building (CAItems) or another specialist. */
    static int wanted(String item, PersonAPI but) {
        if (!on()) return 0;
        int n = 0;
        for (String k : CAMark.keys("specitem:")) {
            String[] x = k.split("\\|");
            if (x.length != 5 || !item.equals(x[3]) || (but != null && x[0].equals("specitem:" + but.getId()))) continue;
            if (CAMark.days(CAMark.at(k), CAMark.now()) > STAY_DAYS) { CAMark.clear(k); continue; }
            MarketAPI m = Global.getSector().getEconomy().getMarket(x[2]);
            if (m != null) n += Math.min(Integer.parseInt(x[4]), (int) CAStores.count(CAStores.of(m), item));
        }
        return n;
    }

    /** A permanent change past its point of no return is finished with or without the skill (the library's script decides when). */
    static boolean locked(MarketAPI m, String skill) {
        String id = skill + "_GO_0";
        if (!m.hasTag(id)) return false;
        try {
            for (com.fs.starfarer.api.EveryFrameScript x : Global.getSector().getScripts())
                for (Class<?> c = x.getClass(); c != null; c = c.getSuperclass()) {
                    if (!c.getName().endsWith(".jdp_DelayedDepletionScript")) continue;
                    if (CARefl.get(CARefl.declared(c, "market"), x) == m && id.equals(CARefl.get(CARefl.declared(c, "id"), x)))
                        return Boolean.TRUE.equals(CARefl.get(CARefl.declared(c, "locked"), x));
                    break;
                }
        } catch (Throwable t) { failed("reading a change under way", t); }
        return false;
    }

    static Sect section(List<Sect> tree, String id) {
        for (Sect s : tree) if (s.skills.contains(id)) return s;
        return null;
    }

    static String name(String skill) { try { return Global.getSettings().getSkillSpec(skill).getName(); } catch (Throwable t) { return skill; } }

    static String commodity(String id) { try { return Global.getSettings().getCommoditySpec(id).getName(); } catch (Throwable t) { return id; } }

    /** What picking this skill is worth at m; null when it is left to you, its item isn't there, or Auto took it off lately. */
    static Float choice(CASettings s, MarketAPI m, PersonAPI p, String id, Sect t) throws Exception {
        String mark = "specoff:" + p.getId() + "|" + id;
        Long off = CAMark.at(mark);
        if (off != null) {
            if (CAMark.days(off, CAMark.now()) < STAY_DAYS) return null;
            CAMark.clear(mark);
        }
        String item = t.items.get(id);
        if (item != null && !itemReady(s, item, t.counts.get(id), m, p)) return null;
        if (PLANNING.equals(id)) return CAItems.planningWorth(m);
        if (HYPER.equals(id)) return CAItems.stabilityWorth(m, m.getStability().getModifiedValue(), 1f) + 0.1f * CAItems.ACCESS_WORTH;
        if (MENTORSHIP.equals(id)) return mentorWorth(p, CAData.get().colony(m.getId()).mode == CAData.Mode.AUTO);
        return value(id, m);
    }

    /** A commodity in Autopilot Storage, in any colony's, or on its way to m: the core placement runs first, so a core still there is spare. AI cores follow their settings. */
    static boolean itemReady(CASettings s, String item, int n, MarketAPI m, PersonAPI p) {
        if (item.isEmpty()) return false;
        if (CAItems.tier(item) >= 0 && (!s.useAICores || ("alpha_core".equals(item) && s.alphaMode == 2))) return false;
        return CAStores.count(item) - wanted(item, p) + CAStores.inTransit(item, m.getId()) >= n;
    }

    /** Takes the item, if the skill has one, and gives the skill. null when done, else why not. */
    static String give(CASettings s, MarketAPI m, PersonAPI p, Object sp, Sect t, String id, boolean approved) {
        String item = t.items.get(id);
        int n = item == null ? 0 : t.counts.get(id);
        try {
            if (skills(sp).containsKey(id)) return null;
            if (((Number) call(sp, "getLevel")).intValue() <= skills(sp).size()) return p.getNameString() + " has no free skill point.";
            if (item != null) {
                if (!itemReady(s, item, n, m, p)) return "Autopilot Storage has no " + commodity(item) + ".";
                if (CAStores.of(m).getCommodityQuantity(item) < n) {   // at another colony: shipped here first, as cores are
                    for (CAStores.Shipment sh : CAData.get().shipments()) if (item.equals(sh.commodity) && m.getId().equals(sh.to)) return commodity(item) + " is on its way.";
                    MarketAPI holder = CAStores.nearestHolding(item, m);
                    if (holder != null && CAStores.ship(holder, m, item, null, n, name(id) + " for " + p.getNameString())) {
                        CAMark.set("specitem:" + p.getId() + "|" + id + "|" + m.getId() + "|" + item + "|" + n, CAMark.now());   // waiting: given once it is here
                        return null;
                    }
                    return commodity(item) + " could not be shipped.";
                }
                CAStores.of(m).removeCommodity(item, n);
            }
            try { CARefl.invoke(CARefl.method(sp.getClass(), "addSkill", String.class, float.class), sp, id, 1f); }
            catch (Throwable x) { if (item != null) CAStores.of(m).addCommodity(item, n); throw x; }
            CAMark.set("specpick:" + p.getId() + "|" + id, CAMark.now());
            applied(m, p);
            CALog.did(m.getName() + ": Administrator " + p.getNameString() + " learned " + name(id) + "." + (item == null ? "" : " It took " + n + " "
                    + commodity(item) + " from Autopilot Storage."));
            return null;
        } catch (Throwable x) {
            failed("giving " + id, x);
            return "Failed. See starsector.log";
        }
    }

    /** A skill Auto picked that now harms the colony comes off; its point is free again and its item is back, as on the library's screen. */
    static void drop(MarketAPI m, PersonAPI p, Object sp, Sect t, String id) throws Exception {
        CARefl.invoke(CARefl.method(sp.getClass(), "removeSkill", String.class), sp, id);
        String item = t.items.get(id);
        boolean back = item != null && !item.isEmpty();
        if (back) CAStores.of(m).addCommodity(item, t.counts.get(id));
        CAMark.clear("specpick:" + p.getId() + "|" + id);
        CAMark.set("specoff:" + p.getId() + "|" + id, CAMark.now());
        applied(m, p);
        CALog.did(m.getName() + ": Administrator " + p.getNameString() + " stopped using " + name(id) + ". It would cost the colony more than it adds."
                + (back ? " Its " + commodity(item) + " is back in Autopilot Storage." : ""));
    }

    /** The colony applies its governor's skills again (the game's own refresh takes every one off first), and values are read again. */
    static void applied(MarketAPI m, PersonAPI p) {
        VALUES.clear();
        SPARE.clear();
        if (m.getAdmin() != p) return;
        try { p.getStats().refreshGovernedOutpostEffects(m); m.reapplyConditions(); m.reapplyIndustries(); }
        catch (Throwable t) { CAStep.warn("specialists", "skills could not be applied again at " + m.getName(), t); }
    }

    /** Hired administrators who could be an apprentice: never a specialist or apprentice, at a colony on Auto, or on Approve for an ask. */
    static List<AdminData> free(Collection<MarketAPI> managed, boolean auto) throws Exception {
        List<AdminData> out = new ArrayList<AdminData>();
        for (AdminData a : Global.getSector().getCharacterData().getAdmins()) {
            PersonAPI p = a.getPerson();
            if (p == null || p.isAICore() || a.getMarket() == null || CARuins.historian(p) || found(p.getId()) != null) continue;
            CAData.Mode mode = CAData.get().colony(a.getMarket().getId()).mode;
            if (mode != CAData.Mode.AUTO && (auto || mode != CAData.Mode.APPROVE)) continue;
            if (managed == null ? a.getMarket().isPlayerOwned() : managed.contains(a.getMarket())) out.add(a);
        }
        return out;
    }

    /** The best first skill an apprentice of sp's kind could use at b's colony, a month. */
    static float apprenticeWorth(List<Sect> tree, AdminData b) {
        float v = 0f;
        for (int i = 0; i < tree.size(); i++) if (tree.get(i).need <= 0) for (String id : tree.get(i).skills) {
            Float x = COUNTED.contains(id) || tree.get(i).items.containsKey(id) ? null : value(id, b.getMarket());
            if (x != null) v = Math.max(v, x);
        }
        return v;
    }

    @SuppressWarnings("unchecked")
    static List<Sect> apprenticeTree(Object sp) throws Exception {
        Object plugin = call(sp, "getProficiencyPlugin");
        List<Object> raw = (List<Object>) CARefl.invoke(CARefl.method(plugin.getClass(), "getSections", Boolean.class), plugin, false);
        List<Sect> out = new ArrayList<Sect>();
        for (Object r : raw) {
            Sect s = new Sect();
            s.need = ((Number) call(r, "getPreviousSkillsRequirement")).intValue();
            s.skills.addAll(((Map<String, Float>) call(r, "getSkills")).keySet());
            for (Object k : ((Map<Object, Object>) call(r, "getSkillItemMap")).keySet()) s.items.put(String.valueOf(k), "");
            out.add(s);
        }
        return out;
    }

    /** Mentorship: half of what the best apprentice's first skill would add, since it is learned over months. 0 with nobody to teach. */
    static float mentorWorth(PersonAPI p, boolean auto) throws Exception {
        Object sp = record(p);
        if (sp == null || !teaches(sp)) return 0f;
        float v = 0f;
        List<Sect> tree = apprenticeTree(sp);
        for (AdminData b : free(null, auto)) v = Math.max(v, apprenticeWorth(tree, b));
        return 0.5f * v;
    }

    /** The proficiency takes administrators as apprentices (the registry's mentor column). */
    static boolean teaches(Object sp) throws Exception {
        Object l = call(call(sp, "getProficiencySpec"), "getMentor");
        return l instanceof Collection && ((Collection<?>) l).contains(ADMIN);
    }

    static void apprentice(CASettings s, final MarketAPI m, final PersonAPI p, final Object sp, List<MarketAPI> managed, boolean auto) throws Exception {
        if (!teaches(sp)) return;
        List<Sect> tree = apprenticeTree(sp);
        AdminData best = null;
        float bestV = 0f;   // one who would learn nothing of use where they govern is left as they are
        for (AdminData b : free(managed, auto)) {
            float v = apprenticeWorth(tree, b);
            if (v > bestV) { bestV = v; best = b; }
        }
        if (best == null) return;
        final PersonAPI o = best.getPerson();
        if (auto) { teach(m, p, sp, o); return; }
        CAApprovals.offer("specapp:" + p.getId(), "specialist", m, o.getNameString() + " becomes the apprentice of " + p.getNameString(), 0f, 0f, null,
                new CAApprovals.Act() { public String run() { return teach(m, p, sp, o); } },
                "They keep governing " + best.getMarket().getName() + " and learn skills of the " + proficiency(sp) + " proficiency.");
    }

    static String proficiency(Object sp) { try { return String.valueOf(call(call(sp, "getProficiencySpec"), "getName")); } catch (Throwable t) { return "same"; } }

    /** The library's own data calls, in its screen's order, for a mentor with no apprentice and a person with no record. */
    static String teach(MarketAPI m, PersonAPI p, Object sp, PersonAPI o) {
        try {
            if (!NOBODY.equals(call(sp, "getMentee"))) return p.getNameString() + " has an apprentice already.";
            if (found(o.getId()) != null) return o.getNameString() + " was an apprentice already.";
            Object data = data();
            CARefl.invoke(CARefl.method(data.getClass(), "createApprentice", PersonAPI.class), data, o);
            Object rec = found(o.getId());
            if (rec == null) return "Failed. See starsector.log";
            CARefl.invoke(CARefl.method(sp.getClass(), "setMentee", String.class), sp, o.getId());
            CARefl.invoke(CARefl.method(rec.getClass(), "setMentor", String.class), rec, p.getId());
            CALog.did(m.getName() + ": " + o.getNameString() + " is the apprentice of Administrator " + p.getNameString() + " now.");
            return null;
        } catch (Throwable t) {
            failed("assigning an apprentice", t);
            return "Failed. See starsector.log";
        }
    }

    /** CAReset, on every load. */
    static void reset() {
        on = null;
        warned = false;
        PROCS.clear();
        VALUES.clear();
        PLANS.clear();
        planDay = Integer.MIN_VALUE;
        SPARE.clear();
        spareDay = Integer.MIN_VALUE;
        unrestDay = Integer.MIN_VALUE;
        unrest = 0;
    }
}
