package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.comm.IntelInfoPlugin;
import com.fs.starfarer.api.campaign.econ.Industry;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.util.Misc;

import java.util.ArrayList;
import java.util.List;

/**
 * 0.3.40.0: Nexerelin's tribute demands (exerelin.campaign.intel.diplomacy.TributeIntel), reached by name through CARefl; no
 * class of Nexerelin is linked. A faction that claims a system demands tribute from a colony of yours there instead of
 * sending a punitive expedition. Paying: income x0.85, growth x0.5 and none at size 5. Refusing (or not answering in 14 to
 * 21 days): reputation -5 per colony size above 1, and the next territorial expedition comes for the colony.
 * - Only on the High profile (CAProfile.match), at Auto colonies. On every other profile the demand stays Nexerelin's own
 *   prompt, yours to answer.
 * - A colony with a working station while War is Defend or higher refuses. A colony without one pays, and the tribute is
 *   ended the day its station works: it never stands undefended against the expedition and never pays longer than that.
 */
public final class CATribute {
    private CATribute() { }

    static final String CLS = "exerelin.campaign.intel.diplomacy.TributeIntel";

    /** CAMark: a tribute Autopilot accepted (MARK + colony). One you accepted is never ended. */
    static final String MARK = "tribute:";

    /** Pure: 1 accept, -1 refuse (or end the tribute), 0 nothing. state: Nexerelin's 0 pending, 1 paying, -1 over. own: Autopilot accepted it. */
    static int decide(int state, boolean defended, boolean own) {
        if (state == 0) return defended ? -1 : 1;
        if (state == 1) return defended && own ? -1 : 0;
        return 0;
    }

    static boolean defended(MarketAPI m, CASettings s) {
        Industry st = Misc.getStationIndustry(m);
        return st != null && st.isFunctional() && CAWarPolicy.clamp(s.warLevel) >= CAWarPolicy.DEFEND;
    }

    static void run(List<MarketAPI> auto) throws Exception {
        CASettings s = CAData.settings();
        if (auto == null || auto.isEmpty() || CALog.whatIf() || CAProfile.match(s) != CAProfile.HIGH) return;
        Class<?> c = CARefl.type(CLS);
        Object market = CARefl.declared(c, "market");
        if (market == null) return;
        List<IntelInfoPlugin> all = new ArrayList<IntelInfoPlugin>(Global.getSector().getIntelManager().getIntel(c));
        try { all.addAll(Global.getSector().getIntelManager().getCommQueue(c)); } catch (Throwable ignored) { }   // 0.3.42.0: a demand still in the comm queue
        for (IntelInfoPlugin i : all) {
            if (i == null || i.isEnding() || i.isEnded()) continue;
            Object mo = CARefl.get(market, i);
            if (!(mo instanceof MarketAPI) || !auto.contains(mo)) continue;
            MarketAPI m = (MarketAPI) mo;
            int state = ((Number) CARefl.call(i, "getState")).intValue();
            boolean own = CAMark.at(MARK + m.getId()) != null;
            int act = decide(state, defended(m, s), own);
            if (act == 0) continue;
            String who = "the claiming faction";
            try { Object f = CARefl.call(i, "getFactionForUIColors"); if (f instanceof FactionAPI) who = ((FactionAPI) f).getDisplayNameWithArticle(); } catch (Throwable ignored) { }
            CARefl.call(i, act > 0 ? "accept" : "reject");
            if (act > 0) CAMark.set(MARK + m.getId(), CAMark.now()); else CAMark.clear(MARK + m.getId());
            CALog.did(m.getName() + (act > 0 ? ": Pays tribute to " + who + " until its station works."
                    : state == 1 ? ": Ended the tribute to " + who + ". Its station works." : ": Refused tribute to " + who + "."), true);
            return;   // one a day
        }
    }
}
