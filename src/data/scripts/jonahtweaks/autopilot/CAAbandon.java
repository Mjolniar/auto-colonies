package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CargoAPI;
import com.fs.starfarer.api.campaign.GenericPluginManagerAPI;
import com.fs.starfarer.api.campaign.GenericPluginManagerAPI.GenericPlugin;
import com.fs.starfarer.api.campaign.SectorEntityToken;
import com.fs.starfarer.api.campaign.econ.AbandonMarketPlugin;
import com.fs.starfarer.api.campaign.econ.MarketAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;

/**
 * 0.3.74.0: a colony you abandon yourself keeps what's in it. The game's Abandon takes the colony's buildings and storage
 * tabs down with everything installed and stored (its prompt: "All items in storage and in use by industries will be
 * lost"), and Autopilot moved only its own Autopilot Storage, up to a week later (CATidy). Only its own relocation
 * (CARelocate) evacuated a colony first.
 * The game asks one AbandonMarketPlugin for the Abandon button, its prompt and the abandoning itself: the registered one
 * with the highest priority. This one sits one above the plugin the game would otherwise pick (the game's, or a mod's:
 * Nexerelin's) and passes every call on to it. On the confirmation it first runs CARelocate's evacuation: AI cores and
 * colony items out of the buildings, Autopilot Storage, Storage and the other free-transfer tabs (ships too) and an AI
 * core administrator, sent to the capital's Storage after the shipping time, no fee (the game's abandon cost is the
 * evacuation). Then the wrapped plugin abandons the colony as before. The prompt gets one line saying so.
 * It steps aside (-1: the game picks the other plugin, nothing changes) for a colony that's Off, a market that isn't
 * yours, and when no other colony of yours can take the storage. Transient: added on each load (JTModPlugin).
 */
public final class CAAbandon implements AbandonMarketPlugin {
    static final String STEP = "abandoned colony";
    /** Under the game's "All items in storage and in use by industries will be lost." Short: the mod's UI word budget (JTScreenButtonCheck). */
    static final String PROMPT = "Auto Colonies ships them to %s (%s days).";
    /** Set while the other plugins are asked for their priority, so one that asks back gets no answer. */
    static boolean asking;

    public static void register() {
        GenericPluginManagerAPI g = Global.getSector().getGenericPlugins();
        if (!g.hasPlugin(CAAbandon.class)) g.addPlugin(new CAAbandon(), true);
    }

    /** Pure: one above the plugin it wraps; aside when that one doesn't handle the colony, or nothing is above it. */
    static int priority(int inner) { return inner < 0 || inner == Integer.MAX_VALUE ? -1 : inner + 1; }

    /** Pure: the log line. */
    static String line(String colony, String to, float days) {
        return colony + ": Storage, AI cores and colony items sent to " + to + "'s Storage, " + Math.round(days) + " days.";
    }

    /** The plugin the game would pick without this one. */
    static AbandonMarketPlugin inner(Object params) {
        if (asking) return null;
        AbandonMarketPlugin best = null;
        int bestP = -1;
        asking = true;
        try {
            for (GenericPlugin g : Global.getSector().getGenericPlugins().getPluginsOfClass(AbandonMarketPlugin.class)) {
                if (g instanceof CAAbandon || !(g instanceof AbandonMarketPlugin)) continue;
                int p = g.getHandlingPriority(params);
                if (p > bestP) { bestP = p; best = (AbandonMarketPlugin) g; }
            }
        } catch (Throwable t) { best = null; }
        finally { asking = false; }
        return best;
    }

    /** A colony of yours that isn't Off, with another colony to take its storage. */
    static boolean serves(MarketAPI m) {
        if (m == null || !m.isPlayerOwned()) return false;
        if (CAData.get().colony(m.getId()).mode == CAData.Mode.OFF) return false;
        return CARelocate.destination(m) != null;
    }

    public int getHandlingPriority(Object params) {
        try {
            if (CARemoval.off || !(params instanceof MarketAPI) || !serves((MarketAPI) params)) return -1;
            AbandonMarketPlugin in = inner(params);
            return in == null ? -1 : priority(in.getHandlingPriority(params));
        } catch (Throwable t) { return -1; }
    }

    public boolean canAbandon(MarketAPI market) {
        AbandonMarketPlugin in = inner(market);
        return in != null && in.canAbandon(market);
    }

    public void createAbandonButtonTooltip(TooltipMakerAPI info, float width, boolean expanded, MarketAPI market) {
        AbandonMarketPlugin in = inner(market);
        if (in != null) in.createAbandonButtonTooltip(info, width, expanded, market);
    }

    public boolean abandonButtonHasTooltip(MarketAPI market) {
        AbandonMarketPlugin in = inner(market);
        return in != null && in.abandonButtonHasTooltip(market);
    }

    public boolean isAbandonButtonTooltipExpandable(MarketAPI market) {
        AbandonMarketPlugin in = inner(market);
        return in != null && in.isAbandonButtonTooltipExpandable(market);
    }

    public float getConfirmationPromptWidth(MarketAPI market) {
        AbandonMarketPlugin in = inner(market);
        return in == null ? 550f : in.getConfirmationPromptWidth(market);
    }

    public void createConfirmationPrompt(MarketAPI market, TooltipMakerAPI prompt) {
        AbandonMarketPlugin in = inner(market);
        if (in != null) in.createConfirmationPrompt(market, prompt);
        try {
            MarketAPI to = CARelocate.destination(market);
            if (to == null) return;
            float days = CAStores.days(CAStores.ly(market.getPrimaryEntity(), to.getPrimaryEntity()));
            prompt.addPara(PROMPT, 10f, Misc.getHighlightColor(), to.getName(), "" + Math.round(days));
        } catch (Throwable t) { CAStep.warn(STEP, "the prompt line failed at " + market.getName(), t); }
    }

    public boolean isConfirmEnabled(MarketAPI market) {
        AbandonMarketPlugin in = inner(market);
        return in != null && in.isConfirmEnabled(market);
    }

    /** The evacuation, then the wrapped plugin's abandoning. A colony that's still yours afterwards gets it all back in Storage. */
    public void abandonConfirmed(MarketAPI market) {
        AbandonMarketPlugin in = inner(market);
        if (in == null) return;
        String name = market.getName();
        SectorEntityToken at = market.getPrimaryEntity();
        MarketAPI to = null;
        CargoAPI cargo = null;
        try {
            to = CARelocate.destination(market);
            if (to != null) {
                cargo = CARelocate.crate();
                CARelocate.evacuate(CAData.get(), market, cargo);
            }
        } catch (Throwable t) { CAStep.warn(STEP, "the evacuation failed at " + name, t); }
        in.abandonConfirmed(market);
        if (cargo == null) return;
        try {
            if ("player".equals(market.getFactionId()) && Misc.getStorageCargo(market) != null) {   // the plugin didn't abandon it
                CARelocate.take(cargo, Misc.getStorageCargo(market));
                return;
            }
            float days = CARelocate.send(CAData.get(), name, at, to, cargo);
            if (days >= 0f) CALog.did(line(name, to.getName(), days), true);
        } catch (Throwable t) { CAStep.warn(STEP, "sending the storage of " + name + " failed", t); }
    }
}
