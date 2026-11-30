package data.scripts.jonahtweaks.autopilot;

import java.util.*;

/**
 * 0.3.0.0 (WS-A4, research 07 section 2 item 8): how long each step of the daily pass takes, measured instead of guessed.
 * CAStep times every step into record(); the engine adds its own lines (an evaluation, a plan, a probe measurement); the
 * daily pass reports its total through pass(). Per name: runs, last, a rolling average and the slowest, in milliseconds.
 * Shown on the Diagnostics page; a pass over SLOW_PASS_MS writes one quiet line to starsector.log (never on screen), at most
 * once a week (0.3.8.7).
 * Nothing here is saved; reset() on every load.
 */
public final class CAPerf {
    private CAPerf() { }

    /** A daily pass slower than this gets one log line (07 section 2: a month-start pass with 6 colonies took about 75 ms). */
    public static final float SLOW_PASS_MS = 50f;
    /** Weight of the newest run in the rolling average. */
    static final float AVG_WEIGHT = 0.1f;
    /** The whole daily pass, as pass() records it. */
    public static final String PASS = "daily pass (total)";

    public static final class Stat {
        public final String name;
        public long runs;
        public float last, avg, max, total;
        Stat(String name) { this.name = name; }
    }

    static final Map<String, Stat> STATS = new LinkedHashMap<String, Stat>();
    /** The game day of the last slow-pass log line, so a long slow stretch writes one line a week at most (0.3.8.7: was a day). */
    static int slowLoggedDay = Integer.MIN_VALUE;
    /**
     * 0.3.8.7: days between slow-pass lines. Since 0.3.6.9 the pass runs over frames and its total is the CPU of every step, so
     * a larger empire passes SLOW_PASS_MS on most days while no frame is slow.
     */
    static final int SLOW_LOG_DAYS = 7;

    /** One run of a step, in nanoseconds (System.nanoTime() after minus before). */
    public static void record(String name, long nanos) { recordMs(name, nanos / 1000000f); }

    /** One run of a step, in milliseconds. */
    public static void recordMs(String name, float ms) {
        if (name == null || ms < 0f || Float.isNaN(ms)) return;
        Stat s = STATS.get(name);
        if (s == null) { s = new Stat(name); STATS.put(name, s); }
        s.runs++;
        s.last = ms;
        s.total += ms;
        s.avg = s.runs == 1 ? ms : s.avg + AVG_WEIGHT * (ms - s.avg);
        if (ms > s.max) s.max = ms;
        // plan 2026-11-30: this pass's runs and the month's largest run, for the pass line and the monthly line
        float[] r = passRuns.get(name);
        if (r == null) { r = new float[3]; passRuns.put(name, r); }
        if (ms > r[0]) r[0] = ms;
        r[1]++; r[2] += ms;
        Float mm = monthMax.get(name);
        if (mm == null || ms > mm) monthMax.put(name, ms);
        if (name.startsWith(EVALUATE)) count(name);   // evaluations by kind (CAEngine.evaluate's timer names)
    }

    // ---------------- plan 2026-11-30: measurements (log lines only) ----------------

    /** CAEngine.evaluate's timer names start with this ("evaluate", "evaluate (panel scores)", "evaluate (research what-if)"). */
    static final String EVALUATE = "evaluate";
    /** Counter names (count): colony looks that ran, looks not due, colonies scored again before a start. */
    public static final String LOOKS_DUE = "looks due", LOOKS_SKIPPED = "looks skipped", RESCORED = "re-scored colonies";
    /** Looks an idle colony got before its date because what its last look was read from changed (CAPlanner, change 3). */
    public static final String LOOKS_WOKEN = "idle looks woken";
    /** Campaign steps a pass ran by the catch-up rule, after its own game day was over (CAPass.catchUp). */
    public static final String CATCH_UP = "catch-up steps";
    /** A pass that starts this many game days after its day began is late (the pass before outlasted its day). */
    static final float LATE_DAYS = 0.05f;

    /** This pass, by timer name: {the largest run in ms, runs, ms in all}. Emptied when a pass starts (passStart). */
    static final Map<String, float[]> passRuns = new LinkedHashMap<String, float[]>();
    /** This month, by timer name: the largest single run in ms. */
    static final Map<String, Float> monthMax = new LinkedHashMap<String, Float>();
    /** Counters by name: {this pass, this month}. */
    static final Map<String, int[]> counts = new LinkedHashMap<String, int[]>();
    /** The pass that just ended, from CAPass (wall): wall time, the longest rendered frame's task time, rendered frames, campaign steps. */
    static long wallNanos = 0L, longestRenderedNanos = 0L;
    static int renderedFrames = 0, passSteps = 0;
    /** When this pass and the one before started: System.nanoTime() (0: none) and the game day (NaN: none). */
    static long startNanos = 0L, prevStartNanos = 0L;
    static float startDay = Float.NaN, prevStartDay = Float.NaN;
    /** Game days this pass started after its day began (CAScript's day count past 1). */
    static float lateDays = 0f;
    /** This month: passes, late passes, day lengths measured; task ms, wall ms, rendered frames, steps, the longest rendered frame, day seconds, days dropped. */
    static int monthPasses = 0, monthLate = 0, monthDayN = 0;
    static float monthMs = 0f, monthWallMs = 0f, monthRendered = 0f, monthSteps = 0f, monthLongestMs = 0f, monthDaySec = 0f, monthDropped = 0f;
    /** This month: every CAScript.advance call, and the calls that began a rendered frame (campaign steps per rendered frame). */
    static long calls = 0L, frameCalls = 0L;
    /** The game day of the last planner parts line (plannerParts). */
    static int plannerLoggedDay = Integer.MIN_VALUE;

    /** One CAScript.advance call; newFrame: it began a rendered frame (fast-forward runs several campaign steps a frame). */
    public static void tick(boolean newFrame) { calls++; if (newFrame) frameCalls++; }

    /** Adds one to a counter of this pass and this month. */
    public static void count(String name) {
        if (name == null) return;
        int[] c = counts.get(name);
        if (c == null) { c = new int[2]; counts.put(name, c); }
        c[0]++; c[1]++;
    }

    /**
     * A pass starts (CAScript): the month's lines are written first when the month changed, so they hold whole passes; then
     * this pass's runs and counters start empty. gameDay: CATime.now(); acc: CAScript's day count, 1 when the pass starts on time.
     */
    public static void passStart(float gameDay, float acc) {
        monthly();
        passRuns.clear();
        for (int[] c : counts.values()) c[0] = 0;
        prevStartNanos = startNanos; prevStartDay = startDay;
        startNanos = System.nanoTime(); startDay = gameDay;
        wallNanos = 0L; longestRenderedNanos = 0L; renderedFrames = 0; passSteps = 0;
        lateDays = acc > 1f ? acc - 1f : 0f;
        if (lateDays >= LATE_DAYS) { monthLate++; monthDropped += lateDays; }
    }

    /** The pass just ended (CAPass.drain, before pass): its wall time, rendered frames, the longest one's task time, and campaign steps. */
    public static void wall(long nanos, int rendered, long longestRendered, int steps) {
        wallNanos = nanos; renderedFrames = rendered; longestRenderedNanos = longestRendered; passSteps = steps;
    }

    /** Pure: real seconds per game day from two pass starts, or NaN when there is no pass before, or the days between them are not 0 to 5. */
    static float dayLength(long start, long prevStart, float day, float prevDay) {
        if (start == 0L || prevStart == 0L || Float.isNaN(day) || Float.isNaN(prevDay)) return Float.NaN;
        float days = day - prevDay;
        if (!(days > 0.01f) || days > 5f || start <= prevStart) return Float.NaN;
        return (start - prevStart) / 1e9f / days;
    }

    /** "planner actions 37 ms, evaluate 3.1 ms (13 runs, 33 ms)": this pass's largest single runs, at most n. */
    static String largest(int n) {
        List<Map.Entry<String, float[]>> l = new ArrayList<Map.Entry<String, float[]>>();
        for (Map.Entry<String, float[]> e : passRuns.entrySet()) if (!PASS.equals(e.getKey()) && !FRAME.equals(e.getKey())) l.add(e);
        Collections.sort(l, new Comparator<Map.Entry<String, float[]>>() {
            public int compare(Map.Entry<String, float[]> a, Map.Entry<String, float[]> b) { return Float.compare(b.getValue()[0], a.getValue()[0]); }
        });
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size() && i < n; i++) {
            float[] r = l.get(i).getValue();
            if (b.length() > 0) b.append(", ");
            b.append(l.get(i).getKey()).append(' ').append(ms(r[0])).append(" ms");
            if (r[1] > 1f) b.append(" (").append((int) r[1]).append(" runs, ").append(ms(r[2])).append(" ms)");
        }
        return b.length() == 0 ? "none timed" : b.toString();
    }

    /** "evaluate 10, looks due 10, looks skipped 3": this pass's counters (month false), or the month's per pass (month true). */
    static String counted(boolean month) {
        StringBuilder b = new StringBuilder();
        int n = Math.max(1, monthPasses);
        for (Map.Entry<String, int[]> e : counts.entrySet()) {
            int v = e.getValue()[month ? 1 : 0];
            if (v <= 0) continue;
            if (b.length() > 0) b.append(", ");
            b.append(e.getKey()).append(' ').append(month ? one(v / (float) n) : String.valueOf(v));
        }
        return b.length() == 0 ? "nothing counted" : b.toString();
    }

    /** One decimal. */
    static String one(float v) { return String.format(Locale.ROOT, "%.1f", v); }

    /** Adds this pass's timers whose names start with one of the prefixes to `into`: "name" or "name x13" to their ms in all. */
    public static void addRuns(Map<String, Float> into, String... prefixes) {
        for (String p : prefixes) for (Map.Entry<String, float[]> e : passRuns.entrySet()) {
            if (!e.getKey().startsWith(p)) continue;
            float[] r = e.getValue();
            into.put(r[1] > 1f ? e.getKey() + " x" + (int) r[1] : e.getKey(), r[2]);
        }
    }

    /** The month's second line: passes, their size by task time, wall time and rendered frame, day length, counters per pass, late passes, the largest runs. */
    static String monthText() {
        int n = Math.max(1, monthPasses);
        StringBuilder b = new StringBuilder("daily passes this month: ").append(monthPasses)
                .append(", average ").append(ms(monthMs / n)).append(" ms over ").append(one(monthSteps / n)).append(" campaign steps in ")
                .append(one(monthRendered / n)).append(" rendered frames, ").append(Math.round(monthWallMs / n)).append(" ms wall, longest rendered frame ")
                .append(ms(monthLongestMs)).append(" ms");
        if (monthDayN > 0) b.append(", day length ").append(one(monthDaySec / monthDayN)).append(" s");
        if (frameCalls != 0L) b.append(", ").append(one(calls / (float) frameCalls)).append(" campaign steps per rendered frame");
        b.append("; per pass: ").append(counted(true));
        b.append("; late passes ").append(monthLate).append(" (").append(one(monthDropped)).append(" days dropped)");
        List<Map.Entry<String, Float>> l = new ArrayList<Map.Entry<String, Float>>();
        for (Map.Entry<String, Float> e : monthMax.entrySet()) if (!PASS.equals(e.getKey()) && !FRAME.equals(e.getKey())) l.add(e);
        Collections.sort(l, new Comparator<Map.Entry<String, Float>>() {
            public int compare(Map.Entry<String, Float> a, Map.Entry<String, Float> c) { return Float.compare(c.getValue(), a.getValue()); }
        });
        b.append("; largest runs: ");
        for (int i = 0; i < l.size() && i < 5; i++) b.append(i > 0 ? ", " : "").append(l.get(i).getKey()).append(' ').append(ms(l.get(i).getValue())).append(" ms");
        if (l.isEmpty()) b.append("none timed");
        return b.toString();
    }

    /** The month's measurements start again (monthly). */
    static void clearMonth() {
        monthMax.clear();
        for (int[] c : counts.values()) c[1] = 0;
        monthPasses = 0; monthLate = 0; monthDayN = 0;
        monthMs = 0f; monthWallMs = 0f; monthRendered = 0f; monthSteps = 0f; monthLongestMs = 0f; monthDaySec = 0f; monthDropped = 0f;
        calls = 0L; frameCalls = 0L;
    }

    /**
     * The planner's parts of one pass (CAPlanner.finish): one line when they took over FRAME_LOG_MS in all, on the next day
     * for a part over HITCH_MS, else once every SLOW_LOG_DAYS (frameLogDue). parts: name to ms, in the order they ran.
     */
    public static void plannerParts(Map<String, Float> parts, String note) {
        if (parts == null || parts.isEmpty()) return;
        float sum = 0f, top = 0f;
        for (Float v : parts.values()) { sum += v; top = Math.max(top, v); }
        if (sum <= FRAME_LOG_MS) return;
        int day = CAEngine.today();
        if (!frameLogDue(top, day, plannerLoggedDay)) return;
        plannerLoggedDay = day;
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Float> e : parts.entrySet()) {
            if (e.getValue() < 0.05f) continue;
            if (b.length() > 0) b.append(", ");
            b.append(e.getKey()).append(' ').append(ms(e.getValue())).append(" ms");
        }
        try { CADiagnostics.LOG.info(CADiagnostics.TAG + "planner actions took " + ms(sum) + " ms: " + b + (note == null || note.isEmpty() ? "" : " (" + note + ")")); }
        catch (Throwable ignored) { }
    }

    /** 0.3.6.9: the longest frame a daily pass used (CAPass spreads the pass over frames). */
    public static final String FRAME = "daily pass (longest frame)";

    /** The whole daily pass in one call (no frames): as pass(nanos, 1, nanos). */
    public static void pass(long nanos) { pass(nanos, 1, nanos); }

    /**
     * The whole daily pass: its steps' time recorded under PASS, its longest frame under FRAME, and one quiet log line when
     * the steps took over SLOW_PASS_MS in all. 0.3.6.9: the pass runs over several frames (CAPass).
     */
    public static void pass(long nanos, int frames, long longestNanos) {
        float ms = nanos / 1000000f, frame = longestNanos / 1000000f;
        recordMs(PASS, ms);
        recordMs(FRAME, frame);
        monthly();   // 0.3.20.1
        // plan 2026-11-30: the pass by wall clock and rendered frame (CAPass.wall), kept for the month's second line
        float wallMs = wallNanos / 1000000f, renderedMs = longestRenderedNanos / 1000000f;
        float daySec = dayLength(startNanos, prevStartNanos, startDay, prevStartDay);
        monthPasses++; monthMs += ms; monthWallMs += wallMs; monthRendered += renderedFrames; monthSteps += passSteps;
        if (renderedMs > monthLongestMs) monthLongestMs = renderedMs;
        if (!Float.isNaN(daySec)) { monthDaySec += daySec; monthDayN++; }
        int day = CAEngine.today();
        // 0.3.20.1: a line when a frame went over FRAME_LOG_MS (a visible hitch), once a day at most; before, a slow total, weekly
        // 0.3.33.0: frames up to HITCH_MS once a week, with how many passes went over since the last line
        // plan 2026-11-30: the line also carries the pass by wall clock and rendered frame; what decides whether it is written is
        // still the longest drain, which the rendered-frame count (read from the game's fast-forward mark) cannot upset
        if (frame <= FRAME_LOG_MS) return;
        if (!frameLogDue(frame, day, slowLoggedDay)) { slowSkipped++; return; }
        slowLoggedDay = day;
        String more = slowSkipped > 0 ? "; " + slowSkipped + " more " + (slowSkipped == 1 ? "pass" : "passes") + " with a frame over "
                + Math.round(FRAME_LOG_MS) + " ms since the last line" : "";
        slowSkipped = 0;
        try {
            String top = summary(3);
            boolean storySlow = false;   // 0.3.33.1: by the step's name ("empire panel: story" is another timer)
            for (Stat st : top(3)) if (STORY.equals(st.name)) storySlow = true;
            String story = storySlow && !parts(3).isEmpty() ? "; story parts: " + parts(3) : "";
            String byWall = renderedFrames <= 0 ? "" : " (" + passSteps + " campaign steps, " + renderedFrames + " rendered frames, " + Math.round(wallMs)
                    + " ms wall, longest rendered frame " + ms(renderedMs) + " ms" + (Float.isNaN(daySec) ? "" : ", day length " + one(daySec) + " s")
                    + (lateDays >= LATE_DAYS ? ", started " + one(lateDays) + " days late" : "") + ")";
            CADiagnostics.LOG.info(CADiagnostics.TAG + "daily pass took " + Math.round(ms) + " ms over " + frames + " frames, longest frame "
                    + ms(frame) + " ms" + byWall + "; largest runs: " + largest(3) + "; counted: " + counted(false) + "; slowest steps: " + top + story + more);
        } catch (Throwable ignored) { }
    }

    /** 0.3.33.0: a frame over this gets its line on the day; shorter ones once every SLOW_LOG_DAYS. */
    public static final float HITCH_MS = 50f;
    /** 0.3.33.0: passes with a frame over FRAME_LOG_MS that got no line since the last one. */
    static int slowSkipped = 0;

    /** 0.3.33.0: whether a pass whose longest frame is over FRAME_LOG_MS gets a line today. Pure. */
    static boolean frameLogDue(float frame, int day, int last) {
        if (day == last) return false;
        return frame > HITCH_MS || logDue(day, last);
    }

    // ---------------- 0.3.33.0: the story step's parts ----------------

    /** The story step's CAStep name. */
    static final String STORY = "story";
    /** The story step's parts by name (not in top(): the step itself is there). */
    static final Map<String, Stat> PARTS = new LinkedHashMap<String, Stat>();
    static long partAt = 0L;

    /** The story step starts: its parts are timed from here. */
    public static void partsStart() {
        partAt = System.nanoTime();
        for (Stat s : PARTS.values()) s.last = -1f;   // 0.3.33.1: a part that doesn't run this time isn't listed with an old time
    }

    /** The part just done, timed since the last part (or partsStart). */
    public static void part(String name) {
        long now = System.nanoTime();
        if (partAt != 0L && name != null) {
            float ms = (now - partAt) / 1000000f;
            Stat s = PARTS.get(name);
            if (s == null) { s = new Stat(name); PARTS.put(name, s); }
            s.runs++; s.last = ms; s.total += ms;
            s.avg = s.runs == 1 ? ms : s.avg + AVG_WEIGHT * (ms - s.avg);
            if (ms > s.max) s.max = ms;
        }
        partAt = now;
    }

    /** "core timers 9.1 ms, story entry 1.2 ms": the parts of the last run, slowest first, at most n. */
    static String parts(int n) {
        List<Stat> l = new ArrayList<Stat>(PARTS.values());
        Collections.sort(l, new Comparator<Stat>() { public int compare(Stat a, Stat b) { return Float.compare(b.last, a.last); } });
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size() && i < n; i++) {
            if (l.get(i).last < 0f) continue;
            if (b.length() > 0) b.append(", ");
            b.append(l.get(i).name).append(' ').append(ms(l.get(i).last)).append(" ms");
        }
        return b.toString();
    }

    /** The parts' rolling averages, for the report. */
    public static Map<String, Float> partAverages() {
        Map<String, Float> out = new LinkedHashMap<String, Float>();
        for (Stat s : PARTS.values()) out.put(s.name, s.avg);
        return out;
    }

    /** Over the slow-pass line. */
    static boolean slow(float ms) { return ms > SLOW_PASS_MS; }

    /** 0.3.8.7: whether a slow-pass line may be written today: never written, a day before the last (a load), or SLOW_LOG_DAYS on. Pure. */
    static boolean logDue(int day, int last) {
        return last == Integer.MIN_VALUE || day < last || (long) day - last >= SLOW_LOG_DAYS;
    }

    public static Stat get(String name) { return STATS.get(name); }

    /** The steps by rolling average, slowest first (the pass total left out), at most n. */
    public static List<Stat> top(int n) {
        List<Stat> l = new ArrayList<Stat>();
        for (Stat s : STATS.values()) if (!PASS.equals(s.name) && !FRAME.equals(s.name)) l.add(s);
        Collections.sort(l, new Comparator<Stat>() { public int compare(Stat a, Stat b) { return Float.compare(b.avg, a.avg); } });
        return l.size() > n ? new ArrayList<Stat>(l.subList(0, n)) : l;
    }

    /** "name 4.1 ms, name 2.0 ms" for the log line. */
    static String summary(int n) {
        StringBuilder b = new StringBuilder();
        for (Stat s : top(n)) { if (b.length() > 0) b.append(", "); b.append(s.name).append(' ').append(ms(s.last)).append(" ms"); }
        return b.length() == 0 ? "none timed" : b.toString();
    }

    /** One decimal under 10 ms, whole numbers above. */
    public static String ms(float v) {
        return v < 10f ? String.format(Locale.ROOT, "%.1f", v) : String.valueOf(Math.round(v));
    }

    // ---------------- 0.3.20.1: daily pass frames ----------------

    /** Frame lines (ms): FRAMES counts frames up to each, and over the last. */
    static final float[] FRAME_LINES = {4f, 8f, 16f, 50f};
    /** Daily pass frames since the last monthly summary: up to 4, 8, 16, 50 ms, and over 50. */
    static final int[] FRAMES = new int[5];
    /** A pass whose longest frame is over this gets a log line. */
    public static final float FRAME_LOG_MS = 8f;
    /** The month of the last summary line; -1 none this session. */
    static int summaryMonth = -1;

    /** Pure: the histogram slot for a frame of this many ms. */
    static int slot(float ms) {
        for (int i = 0; i < FRAME_LINES.length; i++) if (ms <= FRAME_LINES[i]) return i;
        return FRAME_LINES.length;
    }

    /** One daily pass frame (CAPass.drain). */
    static void frame(long nanos) { FRAMES[slot(nanos / 1000000f)]++; }

    /** "120 up to 4 ms, 3 up to 8 ms, ..." */
    static String frames() {
        String[] n = {"up to 4 ms", "up to 8 ms", "up to 16 ms", "up to 50 ms", "over 50 ms"};
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < FRAMES.length; i++) { if (b.length() > 0) b.append(", "); b.append(FRAMES[i]).append(' ').append(n[i]); }
        return b.toString();
    }

    /** Once a month: the frame histogram and the slowest steps, then the histogram starts again. */
    static void monthly() {
        int month;
        try { month = com.fs.starfarer.api.Global.getSector().getClock().getMonth(); } catch (Throwable t) { return; }
        if (summaryMonth == month) return;
        if (summaryMonth >= 0) {
            try { CADiagnostics.LOG.info(CADiagnostics.TAG + "daily pass frames this month: " + frames() + "; slowest steps: " + summary(5)); } catch (Throwable ignored) { }
            if (monthPasses > 0) try { CADiagnostics.LOG.info(CADiagnostics.TAG + monthText()); } catch (Throwable ignored) { }   // plan 2026-11-30
        }
        summaryMonth = month;
        java.util.Arrays.fill(FRAMES, 0);
        clearMonth();
    }

    /** Called on every load (CAReset). */
    public static void reset() {
        STATS.clear(); slowLoggedDay = Integer.MIN_VALUE; java.util.Arrays.fill(FRAMES, 0); summaryMonth = -1;
        PARTS.clear(); partAt = 0L; slowSkipped = 0;   // 0.3.33.0
        // plan 2026-11-30: the measurements
        passRuns.clear(); counts.clear(); clearMonth();
        wallNanos = 0L; longestRenderedNanos = 0L; renderedFrames = 0; passSteps = 0;
        startNanos = 0L; prevStartNanos = 0L; startDay = Float.NaN; prevStartDay = Float.NaN; lateDays = 0f;
        plannerLoggedDay = Integer.MIN_VALUE;
    }
}
