package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;

/**
 * Game days since the clock's epoch, for "once a day" caches. Don't use getElapsedDaysSince(0L): the game reads a 0
 * timestamp as "never" and returns Float.MAX_VALUE, which before 0.2.30.0 froze every daily cache for the whole session
 * (surplus terraforming's plans, research ranking, the focus world, siege and crisis checks).
 */
public final class CADay {
    private CADay() { }

    /** The game clock's timestamp is in milliseconds (CampaignClock.getElapsedDaysSince divides by 86,400,000). */
    static float of(long timestamp) { return (float) (timestamp / 86400000.0); }

    /**
     * plan 2026-11-30 (review): inside a daily pass every task reads the day the pass started on (CAPass.clock); the game
     * clock at any other time. CATime.now and the classes' own now() all come through here.
     */
    public static float now() { return CAPass.day(CAPass.clock(), game()); }

    /** The game clock's own day (0 with no sector). */
    static float game() {
        try { return of(Global.getSector().getClock().getTimestamp()); } catch (Throwable t) { return 0f; }
    }
}
