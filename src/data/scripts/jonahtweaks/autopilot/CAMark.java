package data.scripts.jonahtweaks.autopilot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 0.3.0.0 (WS-B5, research 01 sections 3, 5, 12 and 13): small saved stamps for decisions that have to hold across a load:
 * a free port waiting to reopen, a world plan money already went into, contracts signed before Theory of Toolbox counts
 * them. Kept in CAData.notedAt under CALog.KEEP ("keep:") keys, which never expire and are never tidied away, so they
 * need no new saved field: a key is ids and numbers, its value a game timestamp (save safety, plans/cm-3.0 FIELDS.md).
 * Nothing is written while a what-if valuation runs (CALog.whatIf); with no save (offline checks) every read is empty.
 * No state of its own, so CAReset has nothing to clear here.
 */
final class CAMark {
    private CAMark() { }

    static final float DAY_MS = 86_400_000f;

    /** The save's once-keys, or null with no save. */
    static Map<String, Long> map() {
        try { return CALog.notedMap(); } catch (Throwable t) {
            if (!mapFailed) { mapFailed = true; CADiagnostics.LOG.warn(CADiagnostics.TAG + "saved marks could not be read", t); }   // 0.3.79.4
            return null;
        }
    }
    static boolean mapFailed;

    /** When this mark was set (a game timestamp), or null. key is without the keep: prefix. */
    static Long at(String key) {
        Map<String, Long> m = map();
        return m == null ? null : m.get(CALog.KEEP + key);
    }

    /** Sets the mark to this time (replacing any). */
    static void set(String key, long ts) {
        if (CALog.whatIf()) return;
        Map<String, Long> m = map();
        if (m != null) { m.put(CALog.KEEP + key, ts); version++; }
    }

    /** 0.3.79.6: goes up on every set and clear, so a reader can keep what it read from the marks until they change. */
    static int version;

    /** Sets the mark now unless it's set already; returns when it was set (now when it wasn't, or with no save). */
    static long since(String key, long now) {
        Long t = at(key);
        if (t != null) return t;
        set(key, now);
        return now;
    }

    /** Clears the mark. */
    static void clear(String key) {
        if (CALog.whatIf()) return;
        Map<String, Long> m = map();
        if (m != null && m.remove(CALog.KEEP + key) != null) version++;
    }

    /** The marks under this prefix, without the keep: part (a copy, so the caller may clear them as it goes). */
    static List<String> keys(String prefix) {
        List<String> out = new ArrayList<String>();
        Map<String, Long> m = map();
        if (m == null) return out;
        String p = CALog.KEEP + prefix;
        for (String k : m.keySet()) if (k != null && k.startsWith(p)) out.add(k.substring(CALog.KEEP.length()));
        return out;
    }

    /**
     * The per-colony marks ("<prefix><marketId>" or "<prefix><marketId>|..."): a free port waiting to reopen (CAPolicies),
     * a world commitment and its conditions (CAPlan), a rejected stockpile proposal (CAStockpile, "stockno:<marketId>|<commodity>"),
     * a rejected military proposal (CAMilitary, "milno:<marketId>|<building id>"), an upgrade the Military rung started
     * (CAMilitary, "milup:<marketId>|<building now>|<building it started from>") and an unused surplus terraforming structure
     * (CATerraformSurplus, "tfnew:<marketId>|<structure>"). 0.3.3.0: a rejected build proposal (CAAuto, "buildno:<marketId>|<pick id>").
     * 0.3.8.5: a refit crew booked for augments you approved (CAAugments, "augok:<marketId>").
     * 0.3.9.3: the day you removed an augment (CAAugments, "augskip:<marketId>|<augment id>").
     */
    static final String[] PER_COLONY = {"fpok:", "world:", "worldcond:", "stockno:", "milno:", "milup:", "tfnew:", "buildno:", "augok:", "augskip:", "conqchk:", "conqauto:", "conqat:", "conqprof:", "wondersite:",
            "vwf:", "vwfswap:", "vwfhold:", "edictlabour:", "edictlabourhold:", "tribute:",   // 0.3.40.0
            "gardensite:", "gardenok:", "roiderdiff:", "nexusrise:",
            "acstart:", "acremoved:", "autolock:", "materials:c:", "stallp:", "stallm:", "stconv:",
            "tascend:", "tascno:"};   // 0.3.84.0: a TASC project's end day, and one you stopped (CATasc)   // 0.3.79.4: kept for colonies that were gone   // 0.3.51.0: CAGarden's site and approval marks were never dropped for a colony that's gone

    /** For CATidy.forget: drops the per-colony marks of colonies that are gone. Returns how many went. */
    static int forgetMarkets(java.util.Set<String> gone) {
        if (gone == null || gone.isEmpty()) return 0;
        int n = 0;
        for (String p : PER_COLONY) {
            for (String k : keys(p)) {
                if (gone.contains(owner(k, p))) { clear(k); n++; }
            }
        }
        return n;
    }

    /** 0.3.9.6 (D7): drops the marks under prefix set more than days ago. Returns how many went. */
    static int forgetOld(String prefix, float days) {
        int n = 0;
        long now = now();
        for (String k : keys(prefix)) {
            Long at = at(k);
            if (at == null || days(at, now) > days) { clear(k); n++; }
        }
        return n;
    }

    /** Pure: the market id of a per-colony mark under prefix p. */
    static String owner(String key, String p) {
        String rest = key.substring(p.length());
        int bar = rest.indexOf('|');
        return bar < 0 ? rest : rest.substring(0, bar);
    }

    /** Pure: days from a mark to now (0 when the clock reads earlier than the mark). */
    static float days(long at, long now) { return now <= at ? 0f : (now - at) / DAY_MS; }

    /** The game clock's timestamp (0 with no sector). */
    static long now() { return CALog.clock(); }
}
