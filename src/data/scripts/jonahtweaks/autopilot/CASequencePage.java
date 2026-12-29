package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.loading.IndustrySpecAPI;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CutStyle;
import com.fs.starfarer.api.ui.LabelAPI;
import com.fs.starfarer.api.ui.TextFieldAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 0.3.80.0: the Sequence page of the Autopilot panel (CASequence): Steps (the list for the whole empire) and Colonies (every
 * colony with its queue, filters, and actions for all the selected ones), and the building picker both use. What's open,
 * the filters and the selection last until the game is closed; nothing here is saved.
 */
final class CASequencePage {
    static final String PAGE = "sequence", ID = "ca:seq";
    static final int STEPS_A_PAGE = 8, COLONIES_A_PAGE = 12, BUILDINGS_A_PAGE = 24;
    static final String[] SHOW = {"all", "short of a step", "with a queue", "left out"};
    static final String[] MODE_TEXT = {
            "Your steps wait. Queues still run.",
            "Your steps go up first, then Autopilot picks the rest.",
            "Autopilot builds your steps and queues and nothing else. Defenses still go up in a siege."};

    static boolean colonies = false;      // the Colonies view
    static boolean limits = false;        // 0.3.84.0: the Limits view (CALimits)
    static int limitPage = 0;
    static String picking = null;         // null, "step", "queue" or "limit": the building picker is open
    static String bulk = null;            // null, "goal" or "mode": the choice for the selected colonies
    static int stepPage = 0, colonyPage = 0, pickPage = 0;
    static int fGoal = -1, fSize = 0, fMode = -1, fShow = 0;
    static String search = "", pickSearch = "";
    static final Set<String> selected = new LinkedHashSet<String>();
    static String note = null;
    private static TextFieldAPI field;

    private CASequencePage() { }

    static void reset() {
        colonies = false; limits = false; limitPage = 0; picking = null; bulk = null; stepPage = 0; colonyPage = 0; pickPage = 0;
        fGoal = -1; fSize = 0; fMode = -1; fShow = 0; search = ""; pickSearch = ""; selected.clear(); note = null; field = null;
        pickable = null;
    }

    static String[] b(String action, String arg) { return new String[]{ID, action, arg}; }

    // ---------------- pure (JTSequenceCheck) ----------------

    static int pages(int rows, int each) { return Math.max(1, (rows + each - 1) / each); }

    static int clampPage(int page, int rows, int each) { return Math.max(0, Math.min(pages(rows, each) - 1, page)); }

    /** A row passes the filters: goal and mode by ordinal (-1 any), from a size, the Show choice, and the search in its name or system. */
    static boolean shows(int goal, int size, int mode, boolean isShort, boolean queued, boolean out, String name, String system,
                         int fGoal, int fSize, int fMode, int fShow, String search) {
        if (fGoal >= 0 && goal != fGoal) return false;
        if (size < fSize) return false;
        if (fMode >= 0 && mode != fMode) return false;
        if (fShow == 1 && !isShort || fShow == 2 && !queued || fShow == 3 && !out) return false;
        if (search == null || search.isEmpty()) return true;
        String q = search.toLowerCase(Locale.ROOT);
        return (name != null && name.toLowerCase(Locale.ROOT).contains(q)) || (system != null && system.toLowerCase(Locale.ROOT).contains(q));
    }

    static int cycle(int v, int from, int to) { return v >= to ? from : v + 1; }

    // ---------------- drawing ----------------

    static String name(String id) {
        IndustrySpecAPI sp = CAPlan.spec(id);
        return sp == null ? id : sp.getName();
    }

    static ButtonAPI[] row(TooltipMakerAPI t, String[][] labels, boolean[] on, float w, float h) {
        Color hl = Misc.getHighlightColor(), base = Misc.getBasePlayerColor(), dark = Misc.getDarkPlayerColor();
        ButtonAPI first = null, prev = null;
        for (int i = 0; i < labels.length; i++) {
            ButtonAPI x = t.addButton(labels[i][0], b(labels[i][1], labels[i].length > 2 ? labels[i][2] : ""), on != null && on[i] ? hl : base, dark,
                    Alignment.MID, CutStyle.TL_BR, w, h, first == null ? 6f : 0f);
            if (prev != null) x.getPosition().rightOfTop(prev, 4f);
            if (first == null) first = x;
            prev = x;
        }
        return new ButtonAPI[]{first, prev};
    }

    static void rowEnd(TooltipMakerAPI t, String[][] labels, boolean[] on, float w, float h) {
        ButtonAPI[] r = row(t, labels, on, w, h);
        if (r[0] != null) CALog.endRow(t, r[0], 4f);
    }

    static float w(float width, int n) { return (width - 4f * (n - 1)) / n; }

    static void render(TooltipMakerAPI t, CAData d, CASettings s, float width) {
        field = null;
        if (picking != null) { picker(t, width); return; }
        CATheme.heading(t, "Sequence", 0f);
        rowEnd(t, new String[][]{{"Steps", "view", "steps"}, {"Colonies", "view", "colonies"}, {"Limits", "view", "limits"}},
                new boolean[]{!colonies && !limits, colonies, limits}, w(width, 3), 24f);
        if (note != null) t.addPara(note, Misc.getHighlightColor(), 4f);
        if (limits) limits(t, d, width); else if (colonies) list(t, d, s, width); else steps(t, d, s, width);
    }

    /** 0.3.84.0: your building limits (CALimits): one line a building with the colonies that have it, and its limit. */
    static void limits(TooltipMakerAPI t, CAData d, float width) {
        Color hl = Misc.getHighlightColor(), gray = Misc.getGrayColor();
        t.addPara("Autopilot and your steps keep to these limits. Buildings that are already up stay, and you can still queue one at a colony.", gray, 4f);
        List<String> ids = new ArrayList<String>();
        if (d.limits != null) ids.addAll(d.limits.keySet());
        limitPage = clampPage(limitPage, ids.size(), STEPS_A_PAGE);
        if (ids.isEmpty()) t.addPara("Add a building here to keep it to one a star system, one in all, or none.", 8f);
        for (int i = limitPage * STEPS_A_PAGE; i < ids.size() && i < (limitPage + 1) * STEPS_A_PAGE; i++) {
            String id = ids.get(i);
            int v = CALimits.of(id);
            if (CAPlan.spec(id) == null) t.addPara("%s: the mod it comes from isn't installed.", 8f, hl, id);
            else {
                int n = CALimits.count(id);
                t.addPara("%s: %s " + (n == 1 ? "colony has it." : "colonies have it."), 8f, hl, name(id), String.valueOf(n));
            }
            rowEnd(t, new String[][]{{CALimits.NAMES[1], "lset", "1|" + id}, {CALimits.NAMES[2], "lset", "2|" + id}, {CALimits.NAMES[3], "lset", "3|" + id}, {"Remove", "lset", "0|" + id}},
                    new boolean[]{v == 1, v == 2, v == 3, false}, w(width, 4), 22f);
        }
        pager(t, limitPage, ids.size(), STEPS_A_PAGE, "lpage", width);
        rowEnd(t, new String[][]{{"Add building", "pick", "limit"}, {"Save with my list", "save", ""}}, null, w(width, 4), 24f);
    }

    static void steps(TooltipMakerAPI t, CAData d, CASettings s, float width) {
        Color hl = Misc.getHighlightColor(), gray = Misc.getGrayColor();
        rowEnd(t, new String[][]{{"Off", "mode", "0"}, {"First", "mode", "1"}, {"Only", "mode", "2"}},
                new boolean[]{s.sequence == 0, s.sequence == 1, s.sequence == 2}, w(width, 3), 24f);
        t.addPara(MODE_TEXT[Math.max(0, Math.min(2, s.sequence))], gray, 2f);
        List<CASequence.Step> steps = d.sequence();
        int[][] counts = CASequence.counts(mine());
        stepPage = clampPage(stepPage, steps.size(), STEPS_A_PAGE);
        if (steps.isEmpty()) t.addPara("Add a building here and every Approve and Auto colony puts it up in this order, once there's money for it.", 8f);
        for (int i = stepPage * STEPS_A_PAGE; i < steps.size() && i < (stepPage + 1) * STEPS_A_PAGE; i++) {
            CASequence.Step st = steps.get(i);
            int[] n = i < counts.length ? counts[i] : new int[4];
            String line = "%s. %s: " + (CAPlan.spec(st.id) == null ? "the mod it comes from isn't installed." : "%s of %s colonies have it, %s under way, %s can't yet.");
            if (CAPlan.spec(st.id) == null) t.addPara(line, 8f, hl, String.valueOf(i + 1), st.id);
            else t.addPara(line, 8f, hl, String.valueOf(i + 1), name(st.id), String.valueOf(n[0]), String.valueOf(n[3]), String.valueOf(n[1]), String.valueOf(n[2]));
            if (st.improve && s.storyPointRule == 0) t.addPara("Improvements wait: Story points is Yours only.", gray, 2f);
            String k = String.valueOf(i);
            rowEnd(t, new String[][]{
                    {st.size <= 3 ? "Any size" : "Size " + st.size + "+", "size", k},
                    {goalLabel(st.goal), "goal", k},
                    {st.build ? "Build" : "Don't build", "build", k},
                    {"Core: " + CASequence.CORE_NAMES[Math.max(0, Math.min(4, st.core))], "core", k},
                    {st.improve ? "Improve" : "Don't improve", "improve", k},
                    {"Up", "up", k}, {"Down", "down", k}, {"Remove", "remove", k}},
                    new boolean[]{st.size > 3, st.goal != null, st.build, st.core > 0, st.improve, false, false, false}, w(width, 8), 22f);
        }
        pager(t, stepPage, steps.size(), STEPS_A_PAGE, "spage", width);
        rowEnd(t, new String[][]{{"Add building", "pick", "step"}, {"Save list", "save", ""}, {"Load saved list", "load", ""},
                {"Sample list", "sample", ""}, {"Clear steps", "clear", ""}}, null, w(width, 5), 24f);   // 0.3.82.2: the sample list
        if (CASync.devMode()) rowEnd(t, new String[][]{{"Test list (dev mode)", "limits", ""}}, null, w(width, 5), 24f);
    }

    static String goalLabel(String g) {
        if (g == null) return "Any goal";
        try { return CAData.Profile.valueOf(g).label; } catch (Throwable t) { return g; }
    }

    /** Your colonies, resupply bases and hypershunts left out, biggest first. */
    static List<MarketAPI> mine() {
        List<MarketAPI> out = new ArrayList<MarketAPI>();
        for (MarketAPI m : Misc.getPlayerMarkets(false)) if (!CAEngine.isOutpost(m) && !CAHypershunt.is(m)) out.add(m);
        Collections.sort(out, new Comparator<MarketAPI>() {
            public int compare(MarketAPI a, MarketAPI b) {
                int c = Integer.compare(b.getSize(), a.getSize());
                return c != 0 ? c : String.valueOf(a.getName()).compareTo(String.valueOf(b.getName()));
            }
        });
        return out;
    }

    /** A step that's for this colony and isn't up there. */
    static boolean isShort(CAData d, CASettings s, MarketAPI m, CAData.Colony c) {
        if (!CASequence.runs(s, c)) return false;
        for (CASequence.Step st : d.sequence())
            if (st.build && CASequence.fits(st, m.getSize(), CASequence.goal(c)) && !CASequence.standing(m, st.id) && CALimits.why(m, st.id) == null) return true;
        return false;
    }

    static List<MarketAPI> filtered(CAData d, CASettings s) {
        List<MarketAPI> out = new ArrayList<MarketAPI>();
        for (MarketAPI m : mine()) {
            CAData.Colony c = d.colony(m.getId());
            String sys = null;
            try { sys = m.getStarSystem() == null ? null : m.getStarSystem().getBaseName(); } catch (Throwable ignored) { }
            if (shows(c.profile.ordinal(), m.getSize(), c.mode.ordinal(), fShow == 1 && isShort(d, s, m, c), CASequence.queues(c), c.seqSkip, m.getName(), sys,
                    fGoal, fSize, fMode, fShow, search)) out.add(m);
        }
        return out;
    }

    static void list(TooltipMakerAPI t, CAData d, CASettings s, float width) {
        Color hl = Misc.getHighlightColor(), gray = Misc.getGrayColor(), base = Misc.getBasePlayerColor(), dark = Misc.getDarkPlayerColor();
        rowEnd(t, new String[][]{
                {fGoal < 0 ? "Goal: any" : "Goal: " + CAData.Profile.values()[fGoal].label, "fgoal", ""},
                {fSize <= 3 ? "Size: any" : "Size: " + fSize + "+", "fsize", ""},
                {fMode < 0 ? "Mode: any" : "Mode: " + CAData.Mode.values()[fMode].label, "fmode", ""},
                {"Show: " + SHOW[fShow], "fshow", ""}},
                new boolean[]{fGoal >= 0, fSize > 3, fMode >= 0, fShow > 0}, w(width, 4), 22f);
        searchRow(t, search, "find", width);
        if (!selected.isEmpty()) {   // 0.3.82.0: a colony that's gone isn't selected any more
            Set<String> ids = new java.util.HashSet<String>();
            for (MarketAPI m : mine()) ids.add(m.getId());
            selected.retainAll(ids);
        }
        List<MarketAPI> ms = filtered(d, s);
        colonyPage = clampPage(colonyPage, ms.size(), COLONIES_A_PAGE);
        if (ms.isEmpty()) t.addPara("No colony matches.", gray, 6f);
        float bw = Math.min(280f, width * 0.4f);
        for (int i = colonyPage * COLONIES_A_PAGE; i < ms.size() && i < (colonyPage + 1) * COLONIES_A_PAGE; i++) {
            MarketAPI m = ms.get(i);
            CAData.Colony c = d.colony(m.getId());
            boolean on = selected.contains(m.getId());
            ButtonAPI x = t.addButton((on ? "[x] " : "[  ] ") + m.getName() + ", size " + m.getSize(), b("sel", m.getId()), on ? hl : base, dark,
                    Alignment.LMID, CutStyle.TL_BR, bw, 22f, 4f);
            LabelAPI l = t.addPara(status(d, s, m, c), gray, 0f);
            CALog.endRow(t, x, CALog.beside(t, x, l, 8f, bw, width));
        }
        pager(t, colonyPage, ms.size(), COLONIES_A_PAGE, "cpage", width);
        t.addPara("%s selected.", 6f, hl, String.valueOf(selected.size()));
        rowEnd(t, new String[][]{{"Select page", "selpage", ""}, {"Select all " + ms.size(), "selall", ""}, {"Select none", "selnone", ""}}, null, w(width, 3), 22f);
        if (selected.isEmpty()) return;
        rowEnd(t, new String[][]{{"Queue building", "pick", "queue"}, {"Clear queue", "qclear", ""}, {"Set goal", "bulk", "goal"}, {"Set mode", "bulk", "mode"},
                {"Leave out", "skip", "1"}, {"Put back in", "skip", "0"}, {"Copy to steps", "copy", ""}},
                new boolean[]{false, false, "goal".equals(bulk), "mode".equals(bulk), false, false, false}, w(width, 7), 22f);
        if ("goal".equals(bulk)) {
            CAData.Profile[] v = CAData.Profile.values();
            String[][] r = new String[v.length][];
            for (int i = 0; i < v.length; i++) r[i] = new String[]{v[i].label, "setgoal", v[i].name()};
            rowEnd(t, r, null, w(width, v.length), 22f);
        } else if ("mode".equals(bulk)) {
            CAData.Mode[] v = CAData.Mode.values();
            String[][] r = new String[v.length][];
            for (int i = 0; i < v.length; i++) r[i] = new String[]{v[i].label, "setmode", v[i].name()};
            rowEnd(t, r, null, w(width, v.length), 22f);
        }
    }

    /** One colony's line: its goal and mode, its queue, and its next step with why it waits. */
    static String status(CAData d, CASettings s, MarketAPI m, CAData.Colony c) {
        StringBuilder x = new StringBuilder(c.profile.label).append(", ").append(c.mode.label).append(".");
        if (c.queue != null && !c.queue.isEmpty()) {
            String q = c.queue.get(0), why = CASequence.why(m.getId(), q);
            x.append(" Queue: ").append(name(q)).append(why == null ? "" : " (" + why + ")");
            if (c.queue.size() > 1) x.append(" and ").append(c.queue.size() - 1).append(" more");
            x.append(".");
        }
        if (c.seqSkip) return x.append(" Left out of the steps.").toString();
        if (!CASequence.runs(s, c) || d.sequence().isEmpty()) return x.toString();
        for (CASequence.Step st : d.sequence()) {
            if (!st.build || !CASequence.fits(st, m.getSize(), CASequence.goal(c)) || CASequence.standing(m, st.id) || CALimits.why(m, st.id) != null) continue;
            String why = CASequence.why(m.getId(), st.id);
            return x.append(" Step: ").append(name(st.id)).append(why == null ? "" : " (" + why + ")").append(".").toString();
        }
        String core = CASequence.CORE_WHY.get(m.getId());
        return x.append(core == null ? " Every step is up." : " " + core + ".").toString();
    }

    static void searchRow(TooltipMakerAPI t, String text, String action, float width) {
        Color base = Misc.getBasePlayerColor(), dark = Misc.getDarkPlayerColor();
        field = t.addTextField(Math.max(120f, width - 220f), 22f, com.fs.starfarer.api.ui.Fonts.DEFAULT_SMALL, 4f);
        field.setText(text == null ? "" : text);
        ButtonAPI go = t.addButton("Search", b(action, "1"), base, dark, Alignment.MID, CutStyle.TL_BR, 104f, 22f, 0f);
        go.getPosition().rightOfTop(field, 4f);
        ButtonAPI no = t.addButton("Clear search", b(action, "0"), base, dark, Alignment.MID, CutStyle.TL_BR, 104f, 22f, 0f);
        no.getPosition().rightOfTop(go, 4f);
        CALog.endRow(t, field, 4f);
    }

    static void pager(TooltipMakerAPI t, int page, int rows, int each, String action, float width) {
        int n = pages(rows, each);
        if (n < 2) return;
        rowEnd(t, new String[][]{{"Previous", action, String.valueOf(page - 1)}, {"Page " + (page + 1) + " of " + n, action, String.valueOf(page)}, {"Next", action, String.valueOf(page + 1)}},
                null, w(width, 3), 22f);
    }

    // ---------------- the building picker ----------------

    private static List<IndustrySpecAPI> pickable;

    /** Every building a step or a queue can name, by name: what the build menu has, and what it upgrades into. */
    static List<IndustrySpecAPI> pickable() {
        if (pickable != null) return pickable;
        List<IndustrySpecAPI> out = new ArrayList<IndustrySpecAPI>();
        for (IndustrySpecAPI sp : Global.getSettings().getAllIndustrySpecs()) {
            try {
                if (sp.hasTag("parent_item") || sp.hasTag("population") || CASequence.base(sp.getId()) == null) continue;
                if (sp.getId().equals(CAWonders.SITE)) continue;
                out.add(sp);
            } catch (Throwable ignored) { }
        }
        Collections.sort(out, new Comparator<IndustrySpecAPI>() {
            public int compare(IndustrySpecAPI a, IndustrySpecAPI b) {
                int c = String.valueOf(a.getName()).compareToIgnoreCase(String.valueOf(b.getName()));
                return c != 0 ? c : a.getId().compareTo(b.getId());
            }
        });
        pickable = out;
        return out;
    }

    static void picker(TooltipMakerAPI t, float width) {
        boolean queue = "queue".equals(picking);
        CATheme.heading(t, "limit".equals(picking) ? "Limit a building" : queue ? "Queue a building at " + selected.size() + (selected.size() == 1 ? " colony" : " colonies") : "Add a building to the steps", 0f);
        searchRow(t, pickSearch, "pfind", width);
        String q = pickSearch.toLowerCase(Locale.ROOT);
        List<IndustrySpecAPI> l = new ArrayList<IndustrySpecAPI>();
        for (IndustrySpecAPI sp : pickable())
            if (q.isEmpty() || String.valueOf(sp.getName()).toLowerCase(Locale.ROOT).contains(q) || sp.getId().toLowerCase(Locale.ROOT).contains(q)) l.add(sp);
        pickPage = clampPage(pickPage, l.size(), BUILDINGS_A_PAGE);
        if (l.isEmpty()) t.addPara("No building matches.", Misc.getGrayColor(), 6f);
        for (int i = pickPage * BUILDINGS_A_PAGE; i < l.size() && i < (pickPage + 1) * BUILDINGS_A_PAGE; i += 2) {
            int n = Math.min(2, Math.min(l.size(), (pickPage + 1) * BUILDINGS_A_PAGE) - i);
            String[][] r = new String[n][];
            for (int k = 0; k < n; k++) r[k] = new String[]{l.get(i + k).getName() + "  (" + l.get(i + k).getId() + ")", "take", l.get(i + k).getId()};
            rowEnd(t, r, null, w(width, 2), 22f);
        }
        pager(t, pickPage, l.size(), BUILDINGS_A_PAGE, "ppage", width);
        rowEnd(t, new String[][]{{"Done", "unpick", ""}}, null, 140f, 24f);
        if (note != null) t.addPara(note, Misc.getHighlightColor(), 4f);
    }

    // ---------------- clicks ----------------

    static boolean needsConfirm(String action) { return "clear".equals(action) || "limits".equals(action) || ("load".equals(action) || "sample".equals(action)) && !CASequence.steps().isEmpty(); }

    static void confirmPrompt(TooltipMakerAPI t, String action) {
        t.addPara("clear".equals(action) ? "Every step goes. Queues and limits stay."
                : "limits".equals(action) ? "Every building in the menu becomes a step, with settings that clash. Use a save you can lose."
                : "sample".equals(action) ? "The sample list takes the place of the steps here." : "Your saved list takes the place of the steps and limits here.", 0f);
    }

    static void handle(String[] a, CAData d) {
        CASettings s = d.settings;
        String act = a[1], arg = a.length > 2 ? a[2] : "";
        note = null;
        List<CASequence.Step> steps = d.sequence();
        if (act.equals("view")) { colonies = arg.equals("colonies"); limits = arg.equals("limits"); bulk = null; return; }
        if (act.equals("lpage")) { limitPage = num(arg); return; }
        if (act.equals("lset")) { int at = arg.indexOf('|'); if (at > 0) CALimits.set(arg.substring(at + 1), num(arg.substring(0, at))); return; }
        if (act.equals("mode")) { s.sequence = num(arg); CASequence.changed(); CALunaSync.sync(); return; }
        if (act.equals("spage")) { stepPage = num(arg); return; }
        if (act.equals("cpage")) { colonyPage = num(arg); return; }
        if (act.equals("ppage")) { pickPage = num(arg); return; }
        if (act.equals("find")) { search = arg.equals("1") ? typed() : ""; colonyPage = 0; return; }
        if (act.equals("pfind")) { pickSearch = arg.equals("1") ? typed() : ""; pickPage = 0; return; }
        if (act.equals("pick")) { picking = arg; pickPage = 0; return; }
        if (act.equals("unpick")) { picking = null; return; }
        if (act.equals("take")) { take(d, arg); return; }
        if (act.equals("save")) { note = CASequence.save() ? steps.size() + " steps" + (CALimits.all() == null ? "" : " and " + CALimits.all().size() + (CALimits.all().size() == 1 ? " limit" : " limits")) + " saved. A new game can start with them." : "The list was not saved. See starsector.log."; return; }
        if (act.equals("limits") && !CASync.devMode()) return;
        if (act.equals("load") || act.equals("sample") || act.equals("limits")) {
            List<CASequence.Step> l = act.equals("load") ? CASequence.saved() : act.equals("sample") ? CASequenceLists.sample() : CASequenceLists.limits();
            int kept = act.equals("load") ? CALimits.load() : -1;   // 0.3.84.0: the limits saved with it
            if (l.isEmpty()) { note = kept > 0 ? kept + (kept == 1 ? " limit loaded." : " limits loaded.") : "No saved list."; return; }
            CASequence.replace(l);
            CALunaSync.sync();
            note = l.size() + " steps" + (kept > 0 ? " and " + kept + (kept == 1 ? " limit" : " limits") : "") + " loaded.";
            return;
        }
        if (act.equals("clear")) { steps.clear(); CASequence.changed(); return; }
        if (act.equals("fgoal")) { fGoal = cycle(fGoal, -1, CAData.Profile.values().length - 1); colonyPage = 0; return; }
        if (act.equals("fmode")) { fMode = cycle(fMode, -1, CAData.Mode.values().length - 1); colonyPage = 0; return; }
        if (act.equals("fsize")) { fSize = fSize < 4 ? 4 : fSize >= Math.max(6, biggest()) ? 0 : fSize + 1; colonyPage = 0; return; }
        if (act.equals("fshow")) { fShow = cycle(fShow, 0, SHOW.length - 1); colonyPage = 0; return; }
        if (act.equals("sel")) { if (!selected.remove(arg)) selected.add(arg); return; }
        if (act.equals("selnone")) { selected.clear(); bulk = null; return; }
        if (act.equals("selall") || act.equals("selpage")) {
            List<MarketAPI> ms = filtered(d, s);
            int from = act.equals("selall") ? 0 : colonyPage * COLONIES_A_PAGE, to = act.equals("selall") ? ms.size() : Math.min(ms.size(), from + COLONIES_A_PAGE);
            for (int i = from; i < to; i++) selected.add(ms.get(i).getId());
            return;
        }
        if (act.equals("bulk")) { bulk = arg.equals(bulk) ? null : arg; return; }
        if (act.equals("qclear") || act.equals("skip") || act.equals("setgoal") || act.equals("setmode") || act.equals("copy")) { bulk(d, act, arg); return; }
        int i = num(arg);
        if (i < 0 || i >= steps.size()) return;
        CASequence.Step st = steps.get(i);
        if (act.equals("size")) st.size = st.size < 4 ? 4 : st.size >= Math.max(6, biggest()) ? 0 : st.size + 1;
        else if (act.equals("goal")) {
            CAData.Profile[] v = CAData.Profile.values();
            int g = -1;
            for (int k = 0; k < v.length; k++) if (v[k].name().equals(st.goal)) g = k;
            g = cycle(g, -1, v.length - 1);
            st.goal = g < 0 ? null : v[g].name();
        }
        else if (act.equals("build")) st.build = !st.build;
        else if (act.equals("core")) st.core = cycle(st.core, 0, CASequence.CORE_NAMES.length - 1);
        else if (act.equals("improve")) st.improve = !st.improve;
        else if (act.equals("up") && i > 0) { Collections.swap(steps, i, i - 1); stepPage = (i - 1) / STEPS_A_PAGE; }
        else if (act.equals("down") && i < steps.size() - 1) { Collections.swap(steps, i, i + 1); stepPage = (i + 1) / STEPS_A_PAGE; }
        else if (act.equals("remove")) steps.remove(i);
        CASequence.changed();
    }

    static void take(CAData d, String id) {
        if ("limit".equals(picking)) {   // 0.3.84.0
            if (CALimits.of(id) == 0) CALimits.set(id, CALimits.SYSTEM);
            limitPage = pages(d.limits == null ? 0 : d.limits.size(), STEPS_A_PAGE) - 1;
            note = name(id) + ": " + CALimits.NAMES[CALimits.of(id)].toLowerCase(Locale.ROOT) + ".";
        } else if ("queue".equals(picking)) {
            int n = 0;
            for (MarketAPI m : chosen()) if (CASequence.queue(m, id)) n++;
            note = name(id) + " queued at " + n + (n == 1 ? " colony." : " colonies.");
        } else {
            int before = d.sequence().size();
            CASequence.addStep(id);
            CALunaSync.sync();
            stepPage = pages(d.sequence().size(), STEPS_A_PAGE) - 1;
            note = d.sequence().size() > before ? name(id) + " is step " + d.sequence().size() + "." : name(id) + " is in the steps already.";
        }
    }

    static List<MarketAPI> chosen() {
        List<MarketAPI> out = new ArrayList<MarketAPI>();
        for (MarketAPI m : mine()) if (selected.contains(m.getId())) out.add(m);
        return out;
    }

    static void bulk(CAData d, String act, String arg) {
        int n = 0;
        for (MarketAPI m : chosen()) {
            CAData.Colony c = d.colony(m.getId());
            if (act.equals("qclear")) { if (c.queue != null && !c.queue.isEmpty()) { c.queue.clear(); n++; } }
            else if (act.equals("skip")) { if (c.seqSkip != arg.equals("1")) { c.seqSkip = arg.equals("1"); n++; } }
            else if (act.equals("setgoal")) { c.profile = CAData.Profile.valueOf(arg); n++; }
            else if (act.equals("setmode")) { d.setMode(c, CAData.Mode.valueOf(arg)); n++; }
            else if (act.equals("copy")) { n += CASequence.copyFrom(m); }
        }
        if (act.equals("setmode") && n > 0) CAModeTable.firstSetup(d, CAData.Mode.valueOf(arg));   // 0.3.85.0 (H043)
        bulk = null;
        CASequence.changed();
        if (act.equals("copy")) { CALunaSync.sync(); note = n + (n == 1 ? " step added." : " steps added."); }
        else if (act.equals("setmode") && CASync.modeNote != null) note = CASync.modeNote;
        else note = n + (n == 1 ? " colony" : " colonies") + " changed.";
    }

    static int biggest() {
        int n = 6;
        for (MarketAPI m : Misc.getPlayerMarkets(false)) n = Math.max(n, m.getSize());
        return Math.min(10, n);
    }

    static String typed() { try { return field == null || field.getText() == null ? "" : field.getText().trim(); } catch (Throwable t) { return ""; } }

    static int num(String x) { try { return Integer.parseInt(x); } catch (Throwable t) { return 0; } }
}
