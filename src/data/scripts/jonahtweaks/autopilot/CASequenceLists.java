package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.loading.IndustrySpecAPI;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 0.3.82.2: the lists that come with the Sequence page. sample(): a list for a whole empire that uses every choice a step has.
 * limits(): the dev mode test list, every building of the build menu with settings that clash.
 */
final class CASequenceLists {
    private CASequenceLists() { }

    private static final int NONE = CASequence.NO_CORE, BEST = CASequence.BEST, ALPHA = CASequence.ALPHA, BETA = CASequence.BETA, GAMMA = CASequence.GAMMA;

    /**
     * The sample list. Structures go up at every colony; the buildings that take an industry slot are split by goal, so no
     * colony gets more of them than its size has slots for (1 at size 3, 2 at 4, 3 at 5, 4 at 6). Cores go where the game
     * gives the most for them: Alpha for Commerce (income), the Megaport (accessibility), the Military Base and the relay
     * (fleet size), Beta where it lowers demand and upkeep, Gamma for the rest. Improvements go to the Megaport, Orbital
     * Works, High Command, the Star Fortress (stability) and Tech-Mining. The Interstellar Relay is ahead of the Military
     * Relays so the bigger colonies get its Alpha. Buildings that aren't installed are left out.
     */
    static List<CASequence.Step> sample() {
        List<CASequence.Step> out = new ArrayList<CASequence.Step>();
        long now = CATombstone.now();
        String self = CAData.Profile.SELF.name(), money = CAData.Profile.INCOME.name(), security = CAData.Profile.SECURITY.name();
        step(out, now, "spaceport", 0, null, true, NONE, false);
        step(out, now, "grounddefenses", 0, null, true, NONE, false);
        step(out, now, "patrolhq", 0, null, true, NONE, false);
        step(out, now, "farming", 0, self, true, BETA, false);
        step(out, now, "mining", 0, CAData.Profile.BALANCED.name(), true, GAMMA, false);
        step(out, now, "lightindustry", 0, money, true, BETA, false);
        step(out, now, "heavyindustry", 0, CAData.Profile.WAR.name(), true, NONE, false);
        step(out, now, "waystation", 4, null, true, GAMMA, false);
        step(out, now, "orbitalstation", 4, null, true, NONE, false);
        step(out, now, "refining", 4, CAData.Profile.MATERIALS.name(), true, BETA, false);
        step(out, now, "commerce", 4, money, true, ALPHA, false);
        step(out, now, "militarybase", 4, security, true, ALPHA, false);
        step(out, now, "IndEvo_IntArray", 5, null, true, ALPHA, false);
        step(out, now, "IndEvo_ComArray", 4, null, true, GAMMA, false);
        step(out, now, "heavybatteries", 5, null, true, NONE, false);
        step(out, now, "megaport", 5, null, true, ALPHA, true);
        step(out, now, "fuelprod", 5, self, true, BEST, false);
        step(out, now, "orbitalworks", 5, CAData.Profile.WAR.name(), true, BEST, true);
        step(out, now, "cryorevival", 5, CAData.Profile.GROWTH.name(), true, NONE, false);
        step(out, now, "highcommand", 6, security, true, NONE, true);
        step(out, now, "planetaryshield", 6, null, true, NONE, false);
        step(out, now, "starfortress", 6, null, true, NONE, true);
        step(out, now, "techmining", 0, null, false, GAMMA, true);
        return out;
    }

    /**
     * The test list (dev mode): first the cases that should each be told apart (a building of no installed mod, one no menu has,
     * a chain listed backwards, three station lines, a size no colony has, a water world's farming twice, one building in two
     * steps, a step that does nothing, more industries than slots with an Alpha for each), then every other building of the
     * build menu with the choices going round.
     */
    static List<CASequence.Step> limits() {
        List<CASequence.Step> out = new ArrayList<CASequence.Step>();
        long now = CATombstone.now();
        raw(out, now, "ac_test_missing_mod", 0, null, true, ALPHA, true);
        step(out, now, "station_base", 0, null, true, NONE, false);
        step(out, now, "population", 0, null, true, ALPHA, true);
        step(out, now, "highcommand", 0, null, true, ALPHA, true);
        step(out, now, "militarybase", 0, null, true, BETA, false);
        step(out, now, "patrolhq", 0, null, true, GAMMA, false);
        step(out, now, "starfortress_high", 0, null, true, BEST, true);
        step(out, now, "starfortress_mid", 0, null, true, BEST, true);
        step(out, now, "starfortress", 0, null, true, BEST, true);
        step(out, now, "megaport", 99, null, true, ALPHA, true);
        step(out, now, "farming", 0, null, true, GAMMA, false);
        step(out, now, "aquaculture", 0, null, true, ALPHA, false);
        step(out, now, "grounddefenses", 0, CAData.Profile.SECURITY.name(), true, ALPHA, true);
        step(out, now, "grounddefenses", 0, null, true, BETA, false);
        step(out, now, "waystation", 0, null, false, NONE, false);
        for (String id : new String[]{"mining", "refining", "lightindustry", "heavyindustry", "fuelprod", "commerce", "techmining"})
            step(out, now, id, 0, null, true, ALPHA, true);
        Set<String> in = new HashSet<String>();
        for (CASequence.Step s : out) in.add(s.id);
        CAData.Profile[] goals = CAData.Profile.values();
        int[] sizes = {0, 4, 5, 6, 8};
        int i = 0;
        for (IndustrySpecAPI spec : CAEngine.buildable()) {
            if (!in.add(spec.getId())) continue;
            int g = i % (goals.length + 1);
            step(out, now, spec.getId(), sizes[i % sizes.length], g == 0 ? null : goals[g - 1].name(), i % 6 != 5, (i / sizes.length) % 5, i % 3 == 0);
            i++;
        }
        return out;
    }

    private static void step(List<CASequence.Step> out, long now, String id, int size, String goal, boolean build, int core, boolean improve) {
        if (CAPlan.spec(id) != null) raw(out, now, id, size, goal, build, core, improve);
    }

    private static void raw(List<CASequence.Step> out, long now, String id, int size, String goal, boolean build, int core, boolean improve) {
        CASequence.Step s = new CASequence.Step();
        s.id = id; s.size = size; s.goal = goal; s.build = build; s.core = core; s.improve = improve; s.added = now;
        out.add(s);
    }
}
