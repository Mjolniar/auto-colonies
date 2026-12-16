package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.EveryFrameScript;
import com.fs.starfarer.api.Global;

/**
 * Runs the Approve/Auto pass once per in-game day; each colony is actually re-planned every 7 days or when a build finishes.
 * 0.3.6.9: the pass is queued (CAPass.start) and its steps run over the next frames, CATuning.PASS_FRAME_MS a frame, so
 * no single frame waits for the whole pass. A new day's pass waits until the last one is done.
 * plan 2026-11-30 (change 1): the share is by wall clock (CAPass.frame): one share per 16.7 ms of real time, whatever the
 * game speed. Before, every campaign step ran a share, and fast-forward runs several steps in one rendered frame.
 * A pass still queued when its own game day is over (CAPass.behind) runs a full share on every campaign step until it
 * is done (CAPass.catchUp), as every pass did up to 0.3.40.0. The next day's pass then starts as soon as it did there,
 * so at any game speed every daily step, the safety steps too, runs once per game day.
 * Every task of a pass reads the day the pass started on (CAPass.clock, through CADay.now).
 */
public class CAScript implements EveryFrameScript {
    private float acc = 0f;

    public boolean isDone() { return false; }
    public boolean runWhilePaused() { return false; }

    public void advance(float amount) {
        // 0.3.8.7: both run once a second; CAStep.warn logs a failure's trace once, then one line a week
        try { CABuildout.checkOffer(amount); }
        catch (Throwable t) {
            CAStep.warn("fast buildout offer", "fast buildout offer failed", t);
            try { CAData.get().buildoutOffered = true; } catch (Throwable ignored) { }   // never let the handler itself throw into the game
        }
        try { CAApprovalDialog.check(amount); }   // 0.3.3.0: the approval summary, at a safe moment once per interval
        catch (Throwable t) { CAStep.warn("approval summary", "approval summary check failed", t); }
        acc += Global.getSector().getClock().convertToDays(amount);
        boolean newFrame = newFrame();
        try { CAPerf.tick(newFrame); } catch (Throwable ignored) { }   // plan 2026-11-30: campaign steps per rendered frame, for the monthly line
        // 0.3.6.9: a pass in progress gets this frame's share. ToT's economy threads reading markets skip the frame (up to
        // CATuning.PASS_MAX_WAIT frames in a row), as the start below waits for them
        // plan 2026-11-30 (change 1): the share is by wall clock (CAPass.frame), one per rendered frame. Fast-forward runs
        // several campaign steps a frame, and each of them ran a share before
        // plan 2026-11-30 (review): the wall-clock share holds while the pass is inside its own game day. Past it (acc at 1
        // or more) the pass catches up with a full share on every campaign step, as 0.3.40.0 ran it
        if (CAPass.running()) {
            try {
                if (CAPass.behind(acc)) CAPass.catchUp(System.nanoTime(), CATuning.PASS_FRAME_MS, newFrame, contractsBusy(), CATuning.PASS_MAX_WAIT);
                else CAPass.frame(System.nanoTime(), CATuning.PASS_FRAME_MS, newFrame, contractsBusy(), CATuning.PASS_MAX_WAIT, acc);
            }
            catch (Throwable t) { CAStep.warn("daily pass", "daily pass failed", t); CAPass.stop(); }
            return;
        }
        if (acc < 1f) return;
        if (acc < 2f && contractsBusy()) return;   // ToT's economy threads are reading markets; try again next frame, but never wait past a day
        try { CAPerf.passStart(CATime.now(), acc); } catch (Throwable ignored) { }   // plan 2026-11-30: acc past 1 is how late this pass starts
        acc = 0f;
        // 0.3.0.0 (A1): the pass runs on the game's own clock (CATime), not on days counted since this session started, so
        // weekly steps keep their rhythm across loads (07 H2); a failure is logged once with its trace, then quietly (CAStep);
        // the whole pass is timed for Diagnostics, with one quiet log line when it's slow (CAPerf.pass, from CAPass, A4)
        final float now = CATime.now();
        try {
            CAPass.start(() -> CAAuto.runPass(now));
            CAPass.clock(now);   // plan 2026-11-30 (review): every task of this pass reads this day (CADay.now)
            CAPass.frame(System.nanoTime(), CATuning.PASS_FRAME_MS, newFrame, false, 0, acc);   // the first share this frame
        } catch (Throwable t) { CAStep.warn("daily pass", "daily pass failed", t); CAPass.stop(); }
    }

    /**
     * plan 2026-11-30: whether this campaign step begins a rendered frame. Fast-forward runs round(campaignSpeedupMult)
     * campaign steps in one rendered frame and marks the repeats (SectorAPI.isFastForwardIteration). Used to count rendered
     * frames for the log lines; the pass's share itself is by wall clock.
     */
    static boolean newFrame() {
        try { return !Global.getSector().isFastForwardIteration(); } catch (Throwable t) { return true; }
    }

    static boolean contractsBusy() {
        try { return CAContracts.busy(); } catch (Throwable t) { return false; }
    }
}
