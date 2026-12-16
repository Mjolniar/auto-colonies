package data.scripts.jonahtweaks.autopilot;

import java.util.LinkedList;
import java.util.List;

/**
 * 0.3.6.9: the daily pass spread over frames. CAScript starts a pass with start(): CAAuto.runPass runs once to queue its
 * steps (CAStep.run and CAStep.guard queue while building() is true, and later() queues plain code), then drain() runs
 * queued steps each frame until the frame's share (CATuning.PASS_FRAME_MS) is used, at least one step a frame. The
 * planner queues one task per colony look (CAPlanner.run while draining()), so no frame waits for every colony.
 * plan 2026-11-30 (change 1): CAScript calls frame() on every campaign step, and frame() calls drain() only while the pass
 * has allowance. The allowance fills by wall clock, one share per 16.7 ms, so fast-forward (several campaign steps in one
 * rendered frame) no longer gives the pass a share per step. That holds while the pass is inside its own game day. A
 * pass still queued when its day is over is behind (behind) and runs a full share on every campaign step (catchUp), as
 * every pass did up to 0.3.40.0, so no daily step falls behind the game clock at any speed.
 * Every task of a pass reads one day value (clock): CADay.now returns it while the pass's code runs.
 * Code outside a pass (tests, a direct call) runs at once as before: building() is false there.
 * Transient: a save in the middle of a pass drops the rest of it, CAReset clears the queue on load, and the next day's
 * pass starts fresh (the planner's looks and offers are cleared on load too).
 */
public final class CAPass {
    private CAPass() { }

    static final LinkedList<Runnable> queue = new LinkedList<Runnable>();
    static boolean building = false, draining = false;
    /** The pass in progress: CPU time of its steps, frames used, the longest frame's share. */
    static long total = 0L, longest = 0L;
    static int frames = 0;
    /** Frames skipped while Theory of Toolbox's economy threads read markets (CAScript.contractsBusy). */
    static int waited = 0;

    // ---------------- plan 2026-11-30, measurements: the pass by wall clock and by rendered frame ----------------

    /** When the pass started (System.nanoTime), its task time in the rendered frame under way, the longest rendered frame, and the last drain's time. */
    static long wallStart = 0L, renderedUsed = 0L, longestRendered = 0L, lastUsed = 0L;
    /** Rendered frames the pass ran tasks in, and campaign steps it was queued for (frame calls). */
    static int rendered = 0, steps = 0;
    /** Passes that ran to their end this session (CAApprovalDialog reads it: asks are added by a pass). */
    static int ended = 0;

    // ---------------- plan 2026-11-30, change 1: the pass's share by wall clock ----------------

    /** One frame at 60 a second, in nanoseconds: the pass gets one share (CATuning.PASS_FRAME_MS) per this much wall time. */
    static final long FRAME_NANOS = 16_700_000L;
    /** The most unpaid time the pass carries after a task that ran over its share, in shares. */
    static final int MAX_DEBT = 8;
    /**
     * Tasks run only with at least share / MIN_PART of allowance. With less, the steps of one rendered frame could each run
     * a task as soon as the allowance crept over zero, and one rendered frame would hold two shares or more.
     */
    static final int MIN_PART = 2;
    /** The pass's allowance in nanoseconds (below zero after a task that ran over), and the time of the last frame call (0: none yet). */
    static long allow = 0L, lastTick = 0L;

    /**
     * Pure: the allowance after `elapsed` nanoseconds of wall time. It fills at one share per FRAME_NANOS and never holds more
     * than one share. Fast-forward runs several campaign steps inside one rendered frame; the steps after the first come
     * with little elapsed time and add little, so the pass's cost per real second stays at share / FRAME_NANOS at any speed.
     */
    static long refill(long allow, long elapsed, long share) {
        if (share < 1L) return 0L;
        if (elapsed < 1L) return Math.min(allow, share);
        double v = allow + (double) elapsed * share / FRAME_NANOS;
        return v >= share ? share : (long) v;
    }

    /** Pure: the allowance after a drain that used `used` nanoseconds. The debt never passes MAX_DEBT shares. */
    static long charge(long allow, long used, long share) {
        long v = allow - Math.max(0L, used), floor = -MAX_DEBT * Math.max(0L, share);
        return v < floor ? floor : v;
    }

    /**
     * One campaign step's part of the pass (CAScript.advance, every call while a pass is queued). `now`: System.nanoTime();
     * `shareMs`: CATuning.PASS_FRAME_MS; `newFrame`: this step begins a rendered frame. With half a share or more of
     * allowance, tasks run until it is used (drain: at least one) and their time is charged to it; with less this step runs
     * no task. Returns true when the pass just finished. CAScript calls it while the pass is inside its own game day,
     * and catchUp after that.
     */
    public static boolean frame(long now, float shareMs, boolean newFrame, boolean busy, int maxWait) { return frame(now, shareMs, newFrame, busy, maxWait, 1f); }

    /**
     * Pure (0.3.82.0): the shares one rendered frame may hold, by how much of its game day the pass has used. Fast-forward's
     * rendered frames are 60 to 70 ms long, so the wall clock gave each one 4 shares and more (17 to 38 ms in one log). A
     * pass that isn't done by then gets more, so it still ends inside its day.
     */
    static int perRendered(float acc) { return acc < 0.5f ? 1 : acc < 0.75f ? 2 : Integer.MAX_VALUE; }

    public static boolean frame(long now, float shareMs, boolean newFrame, boolean busy, int maxWait, float acc) {
        long share = (long) (shareMs * 1000000f);
        allow = lastTick == 0L ? share : refill(allow, now - lastTick, share);
        lastTick = now;
        if (newFrame) closeRendered();
        if (queue.isEmpty()) return false;
        steps++;
        if (allow < share / MIN_PART) return false;   // under half a share left: no task this step
        long room = allow;
        int most = perRendered(acc);
        if (most != Integer.MAX_VALUE) {
            room = Math.min(allow, most * share - renderedUsed);
            if (room < share / MIN_PART) return false;   // 0.3.82.0: this rendered frame has had its shares
        }
        boolean done = drain(room / 1000000f, busy, maxWait);
        allow = charge(allow, lastUsed, share);
        return done;
    }

    /** The rendered frame under way ends: counted when the pass ran a task in it, with the pass's time in it (for the log lines). */
    static void closeRendered() {
        if (renderedUsed < 1L) return;
        rendered++;
        if (renderedUsed > longestRendered) longestRendered = renderedUsed;
        renderedUsed = 0L;
    }

    // ---------------- plan 2026-11-30 (change 1, review): a pass that outlasts its game day ----------------

    /**
     * Pure: a pass still queued when its game day is over is behind. `acc`: game days since the pass started (CAScript).
     * At about x41 a 117 ms pass by the wall-clock share covers 2 game days, and with no catch-up every step of the pass,
     * the safety steps too, ran once per that many days.
     */
    static boolean behind(float acc) { return acc >= 1f; }

    /**
     * One campaign step of a pass that is behind: a full share (`shareMs`) on this step, whatever the allowance holds, as
     * CAScript drained every pass up to 0.3.40.0. The allowance keeps filling by wall clock and is not charged, so the
     * next day's pass starts with what it holds. Returns true when the pass just finished.
     */
    public static boolean catchUp(long now, float shareMs, boolean newFrame, boolean busy, int maxWait) {
        long share = (long) (shareMs * 1000000f);
        allow = lastTick == 0L ? share : refill(allow, now - lastTick, share);
        lastTick = now;
        if (newFrame) closeRendered();
        if (queue.isEmpty()) return false;
        steps++;
        try { CAPerf.count(CAPerf.CATCH_UP); } catch (Throwable ignored) { }   // for the pass line
        return drain(shareMs, busy, maxWait);
    }

    // ---------------- plan 2026-11-30 (review): one day value per pass ----------------

    /**
     * The game day this pass runs on (CAScript reads it when the pass starts; NaN: none set, the tasks read the game
     * clock). The game day is a float, and at the game's dates its step is 1/16 day. The share by wall clock moves a
     * task's place in the pass by many campaign steps from one day to the next, so a task that read the clock itself
     * could find its own stamp of the day before under a day old and sit a day out, and a 7-day keep ran on day 8.
     * With one value per pass, two passes' values are a day apart or more, as the passes are.
     */
    static float clock = Float.NaN;

    /** Sets the day every task of the pass just started reads (CAScript, right after start). */
    public static void clock(float day) { clock = day; }

    /** The pass's day while its own code runs (building or draining); NaN at any other time. */
    public static float clock() { return building || draining ? clock : Float.NaN; }

    /** Pure: the day CADay.now returns. `passDay`: clock(); `gameDay`: the game clock's own day. */
    static float day(float passDay, float gameDay) { return Float.isNaN(passDay) ? gameDay : passDay; }

    /** True while runPass queues its steps. */
    public static boolean building() { return building; }

    /** True while queued steps run (the planner then queues its colony looks). */
    public static boolean draining() { return draining; }

    /** A pass is queued or in progress. */
    public static boolean running() { return !queue.isEmpty(); }

    /** Queues a pass: runs `queue` once with building() true (runPass), then nothing until drain(). */
    public static void start(Runnable queue) {
        clear();
        wallStart = System.nanoTime();
        building = true;
        long t0 = System.nanoTime();
        try { queue.run(); }
        finally { building = false; }
        total += System.nanoTime() - t0;
    }

    /** Queues code while a pass is being built; runs it now otherwise (so the same runPass also works in one call). */
    public static void later(Runnable r) {
        if (building) queue.add(r);
        else r.run();
    }

    /** Queues a step (CAStep.run while building). */
    static void add(Runnable r) { queue.add(r); }

    /** Runs `l` right after the step that's running, in order (the planner's colony looks). Runs it now outside a pass. */
    public static void next(List<Runnable> l) {
        if (!draining) { for (Runnable r : l) r.run(); return; }
        for (int i = l.size() - 1; i >= 0; i--) queue.addFirst(l.get(i));
    }

    /** 0.3.20.1: a step's parts as their own tasks right after the running step, in order, each timed under name (CAPerf). At once outside a pass. */
    public static void parts(final String name, List<Runnable> parts) {
        List<Runnable> timed = new java.util.ArrayList<Runnable>();
        for (final Runnable r : parts) timed.add(() -> {
            long t0 = System.nanoTime();
            try { r.run(); } finally { try { CAPerf.record(name, System.nanoTime() - t0); } catch (Throwable ignored) { } }
        });
        next(timed);
    }

    /** Drops the rest of the pass (story mode's Autopilot went dormant). */
    public static void stop() { queue.clear(); }

    /**
     * One frame's share: runs queued steps until `budgetMs` is used (at least one). `busy`: another mod's threads are
     * reading markets, so the frame is skipped, up to `maxWait` frames in a row. Returns true when the pass just finished.
     */
    public static boolean drain(float budgetMs, boolean busy, int maxWait) {
        lastUsed = 0L;
        if (queue.isEmpty()) return false;
        if (busy && waited < maxWait) { waited++; return false; }
        waited = 0;
        long start = System.nanoTime(), budget = (long) (budgetMs * 1000000f);
        draining = true;
        try {
            do {
                Runnable r = queue.poll();
                try { r.run(); }
                catch (Throwable t) { CAStep.warn("daily pass task", "daily pass task failed", t); }   // CAStep catches step failures; this is the queue's own code. 0.3.8.7: deduplicated
            } while (!queue.isEmpty() && System.nanoTime() - start < budget);
        } finally { draining = false; }
        long used = System.nanoTime() - start;
        lastUsed = used;
        total += used;
        frames++;
        renderedUsed += used;   // plan 2026-11-30: the pass's time in the rendered frame under way (closeRendered)
        try { CAPerf.frame(used); } catch (Throwable ignored) { }   // 0.3.20.1: the frame histogram (one entry per drain)
        if (used > longest) longest = used;
        if (!queue.isEmpty()) return false;
        closeRendered();
        ended++;
        try { CAPerf.wall(System.nanoTime() - wallStart, rendered, longestRendered, steps); } catch (Throwable ignored) { }
        try { CAPerf.pass(total, frames, longest); } catch (Throwable ignored) { }
        return true;
    }

    /** Pure: how many frames a pass of `taskMs` steps takes at `budgetMs` a frame (each frame runs at least one step). For the checks. */
    static int framesFor(float[] taskMs, float budgetMs) {
        int f = 0, i = 0;
        while (i < taskMs.length) {
            float used = 0f;
            do { used += taskMs[i++]; } while (i < taskMs.length && used < budgetMs);
            f++;
        }
        return f;
    }

    /** The pass's own state: the queue and what is measured per pass. The allowance stays: it is per wall time. */
    static void clear() {
        queue.clear();
        building = false; draining = false;
        total = 0L; longest = 0L; frames = 0; waited = 0;
        wallStart = 0L; renderedUsed = 0L; longestRendered = 0L; lastUsed = 0L; rendered = 0; steps = 0;
        clock = Float.NaN;
    }

    public static void reset() {
        clear();
        allow = 0L; lastTick = 0L; ended = 0;
    }
}
