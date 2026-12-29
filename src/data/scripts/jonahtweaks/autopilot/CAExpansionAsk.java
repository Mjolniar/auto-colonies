package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.EveryFrameScript;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.InteractionDialogImageVisual;
import com.fs.starfarer.api.campaign.CampaignUIAPI;
import com.fs.starfarer.api.campaign.InteractionDialogAPI;
import com.fs.starfarer.api.campaign.InteractionDialogPlugin;
import com.fs.starfarer.api.campaign.OptionPanelAPI;
import com.fs.starfarer.api.campaign.TextPanelAPI;
import com.fs.starfarer.api.campaign.rules.MemoryAPI;
import com.fs.starfarer.api.combat.EngagementResultAPI;
import com.fs.starfarer.api.util.Misc;
import org.lwjgl.input.Keyboard;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 0.3.62.0: the next colony, asked when New colonies is on Ask first (Low profile and Normal). When Auto-expansion would
 * send an expedition, this pop-up lists the best three candidates (CAExpansion.top) with what each costs to found and to
 * terraform (CAExpansion.project). A pick sends the expedition (CAExpansion.handle "found"). The other two answers put
 * the question off for 90 days or a year. Escape is 90 days.
 */
public class CAExpansionAsk implements InteractionDialogPlugin {
    static final int OPTIONS = 3;
    static final float SNOOZE_SHORT = 90f, SNOOZE_LONG = 365f, FAILED_DAYS = 30f;
    /** CAMark key: its stamp is the day the question comes back. */
    static final String SNOOZE = "expand:snooze";
    /** The two put-off answers (option data; a planet id is any other text). */
    static final String SHORT = "ask:short", LONG = "ask:long";
    /** The planets on offer (planet ids), from the daily pass. Session only. */
    static final List<String> offered = new ArrayList<String>();
    static boolean answered = true;
    InteractionDialogAPI dialog;

    public static void reset() { offered.clear(); answered = true; }

    /** Pure: put off while the day it comes back is still ahead (0: never put off). */
    static boolean snoozed(long until, long now) { return until != 0L && now < until; }

    static boolean snoozed() {
        Long until = CAMark.at(SNOOZE);
        return until != null && snoozed(until, CAMark.now());
    }

    /** Pure: the day the question comes back. */
    static long until(long now, float days) { return now + (long) (Math.max(0f, days) * CAMark.DAY_MS); }

    /** Daily (CAExpansion.run, Ask first): these candidates are on offer; the pop-up shows once no dialog or menu is open. */
    static void offer(List<CAExpansion.Prospect> top) {
        offered.clear();
        for (CAExpansion.Prospect p : top) offered.add(p.planetId);
        if (offered.isEmpty()) return;
        answered = false;
        if (!Global.getSector().hasTransientScript(Watch.class)) Global.getSector().addTransientScript(new Watch());
    }

    /** The offered planets' scores from the kept scan, in the offered order. */
    static List<CAExpansion.Prospect> prospects() {
        List<CAExpansion.Prospect> out = new ArrayList<CAExpansion.Prospect>();
        List<CAExpansion.Prospect> scan = CAExpansion.cached();
        if (scan == null) return out;
        for (String id : offered) for (CAExpansion.Prospect p : scan) if (id.equals(p.planetId)) { out.add(p); break; }
        return out;
    }

    /** Pure: one candidate's lines: where and what it is, then the founding price and the terraforming projection. */
    static String line(String plan, String goal, String reason, String founding, int fixes, String fixCost, int fixDays, String worth) {
        String s = plan + ", goal " + goal + ". " + reason + ". Founding costs " + founding + ". ";
        if (fixes <= 0) return s + "It is worth about " + worth + " a month.";
        return s + "Terraforming " + fixes + (fixes == 1 ? " hazard" : " hazards") + " away costs " + fixCost + " over " + fixDays + " days. After that it is worth about "
                + worth + " a month.";
    }

    /** 0.3.85.0 (H017): the founding price each offered planet was shown with. */
    final Map<String, Float> shown = new java.util.HashMap<String, Float>();

    public void init(InteractionDialogAPI dialog) {
        this.dialog = dialog;
        dialog.setPromptText("Colony Autopilot");
        OptionPanelAPI o = dialog.getOptionPanel();
        try {
            try { dialog.getVisualPanel().showImageVisual(new InteractionDialogImageVisual("illustrations", "vacuum_colony", 640, 400)); }
            catch (Throwable ignored) { }
            TextPanelAPI t = dialog.getTextPanel();
            t.addPara("The Autopilot can found a new colony. These are its best candidates.");
            CAData d0 = CAData.get();
            for (CAExpansion.Prospect p : prospects()) {
                // 0.3.85.0 (H017): the price as it is charged today (the method and an administrator's hire can differ from the kept scan)
                float total = p.total();
                boolean hire = false;
                try {
                    CAExpansion.ExpansionCost c = CAExpansion.costFor(d0, d0.settings, p);
                    if (c != null && c.why == null && c.total > 0f) { total = c.total; hire = c.hire != null; }
                } catch (Throwable ignored) { }
                shown.put(p.planetId, total);
                String body = ", " + p.systemName + ": " + line(p.plan, CAExpansion.goalLabel(p.goal), p.reason,
                        Misc.getDGSCredits(total) + (hire ? " with a hired administrator" : ""), p.fixes,
                        Misc.getDGSCredits(p.fixCost), Math.round(p.fixDays), Misc.getDGSCredits(Math.max(p.value, p.valueAfter)));
                t.addPara("%s" + CALog.esc(body), Misc.getHighlightColor(), p.planetName);
                o.addOption("Found a colony on " + p.planetName, p.planetId);
            }
        } catch (Throwable e) {
            CADiagnostics.LOG.warn(CADiagnostics.TAG + "new colony pop-up failed", e);
            o.clearOptions();
        }
        o.addOption("Ask again in " + Math.round(SNOOZE_SHORT) + " days", SHORT);
        o.addOption("Ask again in a year", LONG);
        o.setShortcut(SHORT, Keyboard.KEY_ESCAPE, false, false, false, true);
    }

    public void optionSelected(String text, Object data) {
        try {
            CAData d = CAData.get();
            if (SHORT.equals(data) || LONG.equals(data)) {
                float days = LONG.equals(data) ? SNOOZE_LONG : SNOOZE_SHORT;
                CAMark.set(SNOOZE, until(CAMark.now(), days));
                CALog.think("Auto-expansion: next colony put off for " + (days >= SNOOZE_LONG ? "a year" : Math.round(days) + " days") + ".");   // your click; Thinking list
            } else if (data instanceof String) {
                String id = (String) data, name = text == null ? id : text.replace("Found a colony on ", "");
                String err = null;
                Float was = shown.get(id);
                if (was != null) try {   // 0.3.85.0 (H017): not sent at a price over the one shown
                    for (CAExpansion.Prospect p : prospects()) {
                        if (!id.equals(p.planetId)) continue;
                        CAExpansion.ExpansionCost c = CAExpansion.costFor(d, d.settings, p);
                        if (c != null && c.why == null && CAExpansion.priceRose(was, c.total)) err = "The price went up to " + Misc.getDGSCredits(c.total) + ".";
                    }
                } catch (Throwable ignored) { }
                if (err == null) err = CAExpansion.handle("found", id, d, d.settings);
                if (err != null) {   // not sent: this planet waits, the others are offered again
                    CAExpansion.skip(d, id, FAILED_DAYS);
                    CAExpansion.SCAN.list = null;
                    CALog.advise(name + ": Colony expedition not sent. " + err);
                }
            }
        } catch (Throwable t) { CADiagnostics.LOG.warn(CADiagnostics.TAG + "new colony choice failed", t); }
        answered = true;
        offered.clear();
        dialog.dismiss();
    }

    public void optionMousedOver(String text, Object data) { }
    public void advance(float amount) { }
    public void backFromEngagement(EngagementResultAPI result) { }
    public Object getContext() { return null; }
    public Map<String, MemoryAPI> getMemoryMap() { return null; }

    /** Shows the pop-up when no dialog, menu or screen is open; done once answered. */
    public static class Watch implements EveryFrameScript {
        float timer = 2f;
        boolean done = false;

        public boolean isDone() { return done; }
        public boolean runWhilePaused() { return true; }

        public void advance(float amount) {
            timer -= amount;
            if (timer > 0f) return;
            timer = 0.5f;
            try {
                if (answered || offered.isEmpty()) { done = true; return; }
                if (Global.getSector().isInNewGameAdvance() || Global.getSector().getPlayerFleet() == null) return;
                CampaignUIAPI ui = Global.getSector().getCampaignUI();
                if (ui.isShowingDialog() || ui.isShowingMenu() || ui.getCurrentCoreTab() != null) return;
                if (prospects().isEmpty()) { answered = true; done = true; return; }   // the scan was dropped: the daily pass offers again
                if (ui.showInteractionDialog(new CAExpansionAsk(), Global.getSector().getPlayerFleet())) done = true;
            } catch (Throwable t) {
                CADiagnostics.LOG.warn(CADiagnostics.TAG + "new colony pop-up failed", t);
                timer = 30f;
            }
        }
    }
}
