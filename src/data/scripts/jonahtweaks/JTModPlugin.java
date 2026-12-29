package data.scripts.jonahtweaks;

import com.fs.starfarer.api.BaseModPlugin;
import com.fs.starfarer.api.Global;
import com.thoughtworks.xstream.XStream;

/**
 * Starts Colony Autopilot on every save load. Each step is its own try (0.2.37.0), so one failing (the diagnostics scan,
 * say) can't stop the daily script or the colony screen button from starting; failures go to starsector.log.
 */
public class JTModPlugin extends BaseModPlugin {

    /**
     * 0.3.62.2: the plugin object that runs. With two copies of the mod enabled (one under the mod id before) the game
     * makes one per copy from the same class; the second does nothing, so the mod runs once. Log line only.
     */
    private static JTModPlugin first;

    private boolean second() {
        if (!twoCopies()) return false;   // one copy: every plugin object runs, as before
        if (first == null) first = this;
        return first != this;
    }

    /** Both mod ids are enabled. */
    private static boolean twoCopies() {
        try {
            com.fs.starfarer.api.ModManagerAPI mm = Global.getSettings().getModManager();
            return mm.isModEnabled(data.scripts.jonahtweaks.autopilot.CASync.MOD_ID) && mm.isModEnabled(data.scripts.jonahtweaks.autopilot.CASync.OLD_MOD_ID);
        } catch (Throwable t) { return false; }
    }

    /** Counts Mjolniar's mods' warnings and errors from the start, for the Diagnostics page (CALogWatch.MODS). */
    public void onApplicationLoad() {
        if (second()) {
            Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] two copies of Auto Colonies are enabled; the mod runs once");
            return;
        }
        try { data.scripts.jonahtweaks.autopilot.CALogWatch.install(); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] log watch failed", t); }
        // 0.3.4.0: saves in LunaLib's settings menu reach the loaded game (only with LunaLib enabled)
        try { data.scripts.jonahtweaks.autopilot.CALunaSync.register(); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] LunaLib listener failed", t); }
    }

    /** 0.3.4.0: LunaLib's settings get what changed in the game since the last sync. */
    public void beforeGameSave() {
        if (second()) return;
        // 0.3.9.9: Rapid research's change to Vaults of Knowledge's research speed never goes into a save (afterGameSave puts it back)
        try { data.scripts.jonahtweaks.autopilot.CARapidResearch.remove(); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] rapid research before save failed", t); }
        // 0.3.10.3: the managed colonies' colony limit never goes into a save either
        try { data.scripts.jonahtweaks.autopilot.CAStoryLimit.remove(); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] story colony limit before save failed", t); }
        if (data.scripts.jonahtweaks.autopilot.CARemoval.off) return;   // 0.3.9.4: a save prepared for removal syncs nothing
        try { data.scripts.jonahtweaks.autopilot.CALunaSync.sync(); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] LunaLib settings write failed", t); }
    }

    /** 0.3.9.9: Rapid research back on after the save (beforeGameSave took it off). */
    public void afterGameSave() {
        if (second()) return;
        try { data.scripts.jonahtweaks.autopilot.CARapidResearch.sync(); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] rapid research after save failed", t); }
        try { data.scripts.jonahtweaks.autopilot.CAStoryLimit.sync(); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] story colony limit after save failed", t); }
    }

    /** 0.3.85.0 (H114): a save that failed never reaches afterGameSave; the same two values go back on. */
    public void onGameSaveFailed() { afterGameSave(); }

    /**
     * 0.3.0.0: short stable names for the classes Auto Colonies keeps in the save, and retired fields dropped (CAXStream),
     * so 0.3.0 can move classes without breaking saves. Never throws: a failure here would stop every save from loading.
     */
    public void configureXStream(XStream x) {
        try { data.scripts.jonahtweaks.autopilot.CAXStream.configure(x); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] save names failed", t); }
    }

    static void step(String what, Runnable r) {
        try { r.run(); }
        catch (Throwable t) { Global.getLogger(JTModPlugin.class).warn("[ColonyAutopilot] startup step failed: " + what, t); }
    }

    public void onGameLoad(boolean newGame) {
        if (second()) return;
        // 0.3.9.4: a save prepared for removal (CARemoval): nothing starts, and nothing is written into it
        step("removal state", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CARemoval.onGameLoad(); } });
        if (data.scripts.jonahtweaks.autopilot.CARemoval.off) {
            step("reset", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAReset.onLoad(); } });   // 0.3.9.6 (A5): the last save's statics go
            step("removal", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CARemoval.onLoadDormant(); } });
            return;
        }
        start(newGame);
    }

    /** 0.3.9.4: the startup steps of a load; also CARemoval.resume when Prepare for removal is turned off again. */
    public static void start(boolean newGame) {
        step("log watch", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CALogWatch.install(); } });
        step("retired condition", new Runnable() { public void run() { JTCampaignScript.removeRetired(); } });   // nothing adds it any more
        // 0.3.0.0: every cache and timer from the last save cleared before this one's data is read (CAReset, A1)
        step("reset", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAReset.onLoad(); } });
        step("saved data", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAData.get(); } });   // also moves a pre-0.3.0 save forward (CAMigrate)
        // 0.3.0.0 (WS-E fix): the war listener is transient, so a load drops it; added here (ensure does nothing when it is there)
        step("war listener", new Runnable() { public void run() {
            if (Global.getSettings().getModManager().isModEnabled("nexerelin") && data.scripts.jonahtweaks.autopilot.CACompat.linked("CAWarListener"))
                data.scripts.jonahtweaks.autopilot.CAWarListener.ensure();
        } });
        // 0.3.1.0: enforcer patrols (CAEnforcers): a transient script and battle listener, so a load drops them; added here
        step("enforcer patrols", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAEnforcers.ensure(); } });
        step("calibration", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CACalibrate.migrate(); } });
        // 0.3.6.0: story mode: the costs, and in story mode the core, the holds, the Story tab and the TriPad
        step("story mode", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CASync.onLoad(); } });
        // 0.3.6.0: a new game asks Normal or Story mode once. 0.3.8.9: before the LunaLib step, so LunaLib's Story mode
        // setting places no core station before the answer (CASync.switchOn waits while the question is open)
        if (newGame) step("story mode pop-up", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAStoryPrompt.ask(); } });
        // 0.3.4.0: the first save after the update seeds LunaLib's settings; later loads read them into this save (LunaLib only).
        // 0.3.6.0: the save switches to LunaLib's Story mode setting first
        step("LunaLib settings", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CALunaSync.onLoad(); } });
        // 0.3.8.7: the script is added in its own step, so a throw in these resets cannot stop the daily pass
        step("daily pass caches", new Runnable() { public void run() {
            data.scripts.jonahtweaks.autopilot.CAAuto.reset();
            data.scripts.jonahtweaks.autopilot.CASurplus.reset();
            data.scripts.jonahtweaks.autopilot.CACapital.reset();
            data.scripts.jonahtweaks.autopilot.CATerraSim.reset();
        } });
        step("daily script", new Runnable() { public void run() {
            Global.getSector().addTransientScript(new data.scripts.jonahtweaks.autopilot.CAScript());
        } });
        step("colony screen button", new Runnable() { public void run() {
            Global.getSector().addTransientScript(new data.scripts.jonahtweaks.autopilot.CAScreenButton());
        } });
        // 0.3.3.0: Autopilot's ranking beside the game's build menu (Advisor colonies by default)
        step("build menu hints", new Runnable() { public void run() {
            Global.getSector().addTransientScript(new data.scripts.jonahtweaks.autopilot.CABuildHints());
        } });
        step("colony menu option", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAOptionProvider.register(); } });
        // 0.3.74.0: a colony you abandon yourself is evacuated first
        step("abandon evacuation", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAAbandon.register(); } });
        step("intel panel", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAIntel.ensure(); } });
        step("storage tabs", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAItems.ensureStorageTabs(); } });
        step("diagnostics scan", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CADiagnostics.runScan(); } });
        step("rapid research", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CARapidResearch.sync(); } });   // 0.3.9.9: never saved, so set on every load
        step("story colony limit", new Runnable() { public void run() { data.scripts.jonahtweaks.autopilot.CAStoryLimit.sync(); } });   // 0.3.10.3: never saved
    }
}
