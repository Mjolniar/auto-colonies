package data.scripts.jonahtweaks.autopilot;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CustomPanelAPI;
import com.fs.starfarer.api.ui.CutStyle;
import com.fs.starfarer.api.ui.LabelAPI;
import com.fs.starfarer.api.ui.PositionAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.ui.UIComponentAPI;
import com.fs.starfarer.api.util.Misc;

import java.awt.Color;
import java.util.List;

/**
 * 0.3.6.0: the Story page, first in the empire panel in story mode (and the only one besides Diagnostics while the Autopilot
 * is dormant): the core, its processing power, feeding cores, managed colonies, every ability with its On/Off button, the
 * story so far, and in dev mode the test tools.
 */
public class CASyncPage {

    static ButtonAPI button(TooltipMakerAPI t, String label, String id, boolean on, float w, float pad) {
        Color c = on ? Misc.getBasePlayerColor() : Misc.getGrayColor();
        return t.addButton(label, CASync.PREFIX + id, c, Misc.getDarkPlayerColor(), Alignment.MID, CutStyle.ALL, w, 22f, pad);
    }

    /** A button with its text to the right. 0.3.9.10: the text wraps inside the page and the next row starts under it. */
    static void row(TooltipMakerAPI t, String label, String id, boolean on, float w, String text, Color tc, String... hl) {
        ButtonAPI b = button(t, label, id, on, w, 4f);
        float h = t.getHeightSoFar();
        LabelAPI l = t.addPara(CALog.esc(text), 0f, tc, Misc.getHighlightColor(), hl);
        float extra = CALog.beside(t, b, l, 12f, w, pageWidth);
        t.setHeightSoFar(h + extra);   // 0.3.72.1: the text sits beside the button, so it adds only what it is taller by
        CALog.endRow(t, b, extra);
    }

    /**
     * 0.3.72.1: puts `second` on `first`'s row, to its right, and ends the row. The game counts the height of every element
     * a column is given, so a row of two left its second button's height as empty space under the columns. The row counts once.
     */
    static void sameRow(TooltipMakerAPI t, UIComponentAPI first, UIComponentAPI second, float gap) {
        second.getPosition().rightOfTop(first, gap);
        t.setHeightSoFar(t.getHeightSoFar() - second.getPosition().getHeight());
        CALog.endRow(t, first);
    }

    /** 0.3.82.1: +1, up to five at once (n of them now) and -1, in one row of the column. */
    static void countRow(TooltipMakerAPI t, String key, int n, boolean any, float w) {
        float bw = Math.min(120f, (w - 12f) / 3f);
        ButtonAPI one = button(t, "+1 colony", key + "+", n > 0, bw, 4f);
        ButtonAPI five = button(t, "+" + (n > 1 ? n : 5) + " colonies", key + "+5", n > 1, bw, 0f);
        sameRow(t, one, five, 6f);
        ButtonAPI less = button(t, "-1 colony", key + "-", any, bw, 0f);
        sameRow(t, one, less, 12f + bw);
    }

    /** 0.3.71.0: one kind's feed buttons: one core, and up to five at once (n of them for +five). */
    static void feedRow(TooltipMakerAPI L, String key, String kind, int one, int five, int have, int n, float fw, float pad) {
        ButtonAPI a = button(L, feedLabel(key + "1", "1 " + kind + " (+" + one + ")", one), "feed:" + key + "1", have > 0, fw, pad);
        ButtonAPI b = button(L, feedLabel(key + "5", n + " " + kind + " (+" + five + ")", five), "feed:" + key + "5", have > 1, fw, 0f);
        sameRow(L, a, b, 6f);
    }

    static String feedLabel(String id, String label, int pts) { return CASync.isArmed("feed:" + id) ? "Confirm: +" + pts + " bandwidth" : label; }

    /** 0.3.10.2: the page's width, set by render, for row's wrap (CAReset clears it). */
    static float pageWidth = 0f;

    public static void render(TooltipMakerAPI t, float width) {
        pageWidth = width;
        Color hl = Misc.getHighlightColor(), gray = Misc.getGrayColor(), bad = Misc.getNegativeHighlightColor();
        // 0.3.15.2: two columns: the core and its bandwidth on the left, managed colonies and the Autarch administrator on the right
        float colGap = 12f, colW = (width - colGap) / 2f;
        TooltipMakerAPI L = t.beginSubTooltip(colW);
        L.addSectionHeading("The Autarch AI Core", Alignment.MID, 0f);
        if (CASync.notice != null) L.addPara(CASync.notice, hl, 6f);   // 0.3.8.6: no CALog.esc: plain addPara text and highlight values show as is

        // the core
        boolean awake = !CASync.dormant();
        String ph = CASync.phase();
        if (awake) L.addPara("The Autarch AI Core is online, and it runs the abilities you switch on below using its bandwidth.", hl, 6f);
        else if (CASync.pulled()) L.addPara("The Autarch AI Core is out of its cradle, so the Colony Autopilot is dormant. Once the core's back in, you get every ability and all of its bandwidth again.", bad, 6f);
        else if ("breaking".equals(ph)) L.addPara("The Colony Autopilot is dormant while Engineering breaks the Autarch AI Core down.", hl, 6f);
        else if (!ph.isEmpty()) L.addPara("You don't have an Autarch AI Core, so your TriPad's Colony Autopilot is dormant.", gray, 6f);
        else if (CASync.seen(CATriPad.FOUND)) L.addPara("The Colony Autopilot on your TriPad is dormant. It needs an %s to run, and until then your colonies won't run on their own.", 6f, hl, "Autarch-class AI core");
        else L.addPara("The Colony Autopilot on your TriPad is dormant.", gray, 6f);

        if (CASync.dormant() && CAAutarch.inCargo() > 0)
            row(L, CASync.pulled() ? "Reseat the core" : "Decide on the core", "core", true, 200f, "Your TriPad asks once you close this screen.", gray);
        else if (CASync.dormant() && CAAutarch.inCargo() == 0 && ph.isEmpty() && !CAAutarch.anywhere()) {   // 0.3.8.9: not while it sits in a storage tab
            String area = CAAutarch.area();
            L.addPara(area != null && CASync.seen(CATriPad.FOUND) ? "Your TriPad points to a derelict research station somewhere in the " + area + "."
                    : "You haven't found it yet.", gray, 4f);
        }
        if (awake && CASync.cradle()) row(L, "Pull the core", "pull", true, 200f, "This takes the cradled core out, so the Colony Autopilot goes dormant.", gray);

        // processing power
        if (CASync.installed()) {   // 0.3.8.9: the unused fed() read is removed
            L.addSectionHeading("Bandwidth", Alignment.MID, 12f);
            L.addPara("The core has %s bandwidth. Your abilities use %s, and %s are free.", 6f, hl, "" + CASync.total(), "" + CASync.spent(), "" + Math.max(0, CASync.free()));
            float mult = CASync.costMult(), share = CASync.falloffNow();   // 0.3.10.4
            if (mult > 1f) L.addPara("Your mods hand out a lot of AI cores, so new purchases cost %s more.", 3f, hl, Math.round((mult - 1f) * 100f) + "%");
            if (share < 1f) L.addPara("Alpha, Beta and Gamma cores you feed now give %s of their bandwidth.", 3f, hl, Math.round(share * 100f) + "%");
            int[] h = CASync.onHand();   // 0.3.7.2: the buttons are the core slots; no counts or explanations
            if (awake) {
                int pa = CASync.gainNow(0, 0, 1), pb = CASync.gainNow(0, 1, 0), pg = CASync.gainNow(1, 0, 0);   // 0.3.10.4: falloff
                float fw = (colW - 6f) / 2f;   // 0.3.15.2: two to a row, so they fit the column
                // 0.3.71.0: one core or up to five of a kind. An Omega core is 50 bandwidth whatever was fed
                int ho = CASync.omegaOnHand(), fo = CASync.fedOmega();
                boolean omega = CAOmega.enabled() || ho > 0 || fo > 0;
                int na = CASync.fiveOf(h[2]), nb = CASync.fiveOf(h[1]), ng = CASync.fiveOf(h[0]), no = CASync.fiveOf(ho);
                feedRow(L, "a", "Alpha", pa, CASync.gainNow(0, 0, na), h[2], na, fw, 6f);
                feedRow(L, "b", "Beta", pb, CASync.gainNow(0, nb, 0), h[1], nb, fw, 4f);
                feedRow(L, "g", "Gamma", pg, CASync.gainNow(ng, 0, 0), h[0], ng, fw, 4f);
                if (omega) feedRow(L, "o", "Omega", CASync.omegaGain(1), CASync.omegaGain(no), ho, no, fw, 4f);
                int all = CASync.gainNow(h[0], h[1], h[2]);
                int[] f = CASync.fed();   // 0.3.14.0: the refund gives back exactly these
                boolean anyFed = f[0] + f[1] + f[2] + fo > 0;
                // 0.3.72.1: the grid's last row: every Alpha, Beta and Gamma at once, and the refund beside it
                ButtonAPI x = button(L, feedLabel("all", (omega ? "All but Omega (+" : "All of them (+") + all + ")", all), "feed:all", all > 0, fw, 4f);
                if (anyFed) sameRow(L, x, button(L, CASync.isArmed("refund") ? "Click again to take them back" : "Give back fed cores", "refund", true, fw, 0f), 6f);
                // the counts, a line each in the same order (0.3.7.5: on hand is cargo and Autopilot Storage)
                if (omega) {
                    L.addPara("On hand: %s Omega, %s Alpha, %s Beta, %s Gamma.", 6f, gray, hl, "" + ho, "" + h[2], "" + h[1], "" + h[0]);
                    if (anyFed) L.addPara("Fed: %s Omega, %s Alpha, %s Beta, %s Gamma.", 2f, gray, hl, "" + fo, "" + f[2], "" + f[1], "" + f[0]);
                } else {
                    L.addPara("On hand: %s Alpha, %s Beta, %s Gamma.", 6f, gray, hl, "" + h[2], "" + h[1], "" + h[0]);
                    if (anyFed) L.addPara("Fed: %s Alpha, %s Beta, %s Gamma.", 2f, gray, hl, "" + f[2], "" + f[1], "" + f[0]);
                }
            }
        }

        if (!CALunaSync.active()) settingsRow(L);   // 0.3.6.2: switch back from here while dormant, without LunaLib
        t.endSubTooltip();
        TooltipMakerAPI R = t.beginSubTooltip(colW);
        if (awake) {
        // managed colonies (0.3.7.2: with Approve mode bought)
        if (CASync.has("approve")) {
            R.addSectionHeading("Managed colonies", Alignment.MID, 12f);
            // 0.3.19.4: what it manages now and the whole colony limit (it said only what the managed colonies added)
            R.addPara("It's managing %s of %s colonies, and the next one costs %s bandwidth.", 6f, hl,
                    "" + CAStoryLimit.managed(), "" + CASync.managedCap(), "" + CASync.colonyCost());
            R.addPara("You hold %s colonies, and your colony limit is %s.", 3f, hl, "" + CAExpansion.colonies().size(), "" + CAStoryLimit.total());
            countRow(R, "col", CASync.coloniesNow(), CASync.extraColonies() > 0, colW);
        }
        // 0.3.8.0: the Autarch administrator's colonies
        if (CASync.has("autarchAdmin")) {
            R.addSectionHeading("Autarch administrator", Alignment.MID, 12f);
            R.addPara("It's governing %s of %s colonies, and the next one costs %s bandwidth.", 6f, hl,   // 0.3.19.4: current of total
                    "" + CAAutarchAdmin.count(), "" + CASync.seats(), "" + CASync.seatCost());
            countRow(R, "seat", CASync.seatsNow(), CASync.extraSeats() > 0, colW);
        }

        }
        t.endSubTooltip();
        float h0 = t.getHeightSoFar();
        UIComponentAPI lc = t.addCustom(L, 0f), rc = t.addCustom(R, 0f);
        rc.getPosition().rightOfTop(lc, colGap);
        CALog.endRow(t, L.getHeightSoFar() >= R.getHeightSoFar() ? lc : rc, 4f);
        t.setHeightSoFar(h0 + Math.max(L.getHeightSoFar(), R.getHeightSoFar()) + 4f);   // 0.3.15.2: no empty scroll below the page
        if (!awake) { story(t); devTools(t); return; }

        // abilities
        // 0.3.7.3: by tier. Open tiers list their abilities; the next tier shows what opens it; later tiers don't show
        int open = CASync.openTier(), running = CASync.runningTier();   // 0.3.13.1: tiers above running are paused
        for (int ti = 0; ti < CASyncCatalog.TIERS.length; ti++) {
            List<CASyncCatalog.Pack> list = CASyncCatalog.inTier(ti);
            if (list.isEmpty()) continue;
            if (ti > open) {
                int[] pr = CASync.tierProgress(open);
                t.addSectionHeading(CASyncCatalog.TIERS[ti], Alignment.MID, 12f);
                t.addPara("It opens with %s of the " + CASyncCatalog.TIERS[open] + " abilities (you have %s).", 6f, gray, hl, "" + pr[1], "" + pr[0]);
                break;
            }
            t.addSectionHeading(CASyncCatalog.TIERS[ti], Alignment.MID, 12f);
            boolean paused = ti > running;
            if (paused) {
                int[] pr = CASync.tierProgress(running);
                t.addPara("Paused until " + CASyncCatalog.TIERS[running] + " has %s packages on (it has %s).", 6f, gray, hl, "" + pr[1], "" + pr[0]);
            }
            tileGrid(t, list, paused);   // 0.3.13.1: picture tiles for everyone
        }
        if (CATierFive.open()) tierFive(t);   // 0.3.15.0: hidden until everything below is bought and running

        story(t);
        devTools(t);
    }

    /** 0.3.15.0: Tier V, in red: any three picks, free, with the lock-in and spin-up rules. */
    static void tierFive(TooltipMakerAPI t) {
        Color red = Misc.getNegativeHighlightColor(), gray = Misc.getGrayColor(), hl = Misc.getHighlightColor();
        t.addSectionHeading("Tier V", red, new Color(70, 15, 15), Alignment.MID, 12f);
        t.addPara("Pick any three for free. Each one after costs %s bandwidth, then %s more each time. A pick stays %s days, and a new one comes online after %s.", 6f, gray, hl,
                "" + CASync.scaled(CATierFive.EXTRA_PP, CASync.costMult()), "" + CASync.scaled(CATierFive.EXTRA_STEP, CASync.costMult()), "" + (int) CATierFive.LOCK_DAYS, "" + (int) CATierFive.SPINUP_DAYS);
        int next = CATierFive.nextCostNow();   // 0.3.72.0
        float width = Math.max(400f, (pageWidth > 0f ? pageWidth : 790f) - CALog.SCROLL_ROOM);
        int cols = columns(width);
        float tileW = (width - TILE_GAP * (cols - 1)) / cols;
        int used = CATierFive.picks().size();
        List<Integer> shown = CATierFive.shown();   // 0.3.71.0: the Omega printer shows with an Omega core mod
        for (int start = 0; start < shown.size(); start += cols) {
            List<CustomPanelAPI> panels = new java.util.ArrayList<CustomPanelAPI>();
            UIComponentAPI first = null, prev = null;
            float rowH = 0f, h0 = t.getHeightSoFar();   // 0.3.15.2
            for (int k = start; k < Math.min(shown.size(), start + cols); k++) {
                int i = shown.get(k);
                String id = CATierFive.IDS[i];
                boolean picked = CATierFive.picked(id), on = CATierFive.online(id), built = CATierFive.built(id);
                boolean can = picked ? CATierFive.canDrop(id) : built && next <= CASync.free();   // 0.3.16.1: cancel while spinning up; 0.3.72.0: past three, bandwidth
                CustomPanelAPI panel = Global.getSettings().createCustom(tileW, 100f, new Tile(sprite(CATierFive.ART[i]), on, !can && !picked));
                UIComponentAPI c = t.addCustom(panel, first == null ? 8f : 0f);
                if (prev != null) c.getPosition().rightOfTop(prev, TILE_GAP);
                if (first == null) first = c;
                prev = c;
                panels.add(panel);
                float inner = tileW - TILE_PAD;
                LabelAPI name = t.addPara(CATierFive.NAMES[i], on ? hl : picked ? Misc.getTextColor() : gray, 0f);
                name.autoSizeToWidth(inner - IMG_W - 2f * TILE_PAD);
                name.getPosition().rightOfTop(c, -(tileW - IMG_W - 2f * TILE_PAD)).setYAlignOffset(-TILE_PAD);
                String state = !built ? "Later version" : on ? "Online" : picked ? "Online in " + CATierFive.spinupLeft(id) + " days" : next > 0 ? next + " bandwidth" : "Free";
                if (picked && !CATierFive.spinning(id) && CATierFive.lockLeft(id) > 0) state += ", locked " + CATierFive.lockLeft(id) + " days";
                LabelAPI st = t.addPara(state, gray, 0f);
                st.autoSizeToWidth(inner - IMG_W - 2f * TILE_PAD);
                st.getPosition().rightOfTop(c, -(tileW - IMG_W - 2f * TILE_PAD)).setYAlignOffset(-(TILE_PAD + name.getPosition().getHeight() + 2f));
                LabelAPI desc = t.addPara(CATierFive.DESC[i], on ? Misc.getTextColor() : gray, 0f);
                desc.autoSizeToWidth(inner - TILE_PAD);
                float descTop = TILE_PAD + Math.max(IMG_H, name.getPosition().getHeight() + 2f + st.getPosition().getHeight()) + 6f;
                desc.getPosition().rightOfTop(c, -(tileW - TILE_PAD)).setYAlignOffset(-descTop);
                float btnTop = descTop + desc.getPosition().getHeight() + 6f;
                ButtonAPI b = button(t, picked ? "On" : "Off", "t5:" + id, can, TILE_BTN_W, 0f);
                b.getPosition().rightOfTop(c, -(tileW - TILE_PAD)).setYAlignOffset(-btnTop);
                rowH = Math.max(rowH, btnTop + TILE_BTN_H + TILE_PAD);
            }
            for (CustomPanelAPI panel : panels) panel.getPosition().setSize(tileW, rowH);
            CALog.endRow(t, first, TILE_GAP);
            t.setHeightSoFar(h0 + 8f + rowH + TILE_GAP);   // 0.3.15.2: the moved labels don't add empty scroll
        }
    }

    // ---------------- picture tiles (0.3.13.1: for everyone) ----------------

    static final float TILE_PAD = 8f, TILE_GAP = 8f, IMG_W = 96f, IMG_H = 48f, TILE_BTN_W = 70f, TILE_BTN_H = 22f;

    /** A picture for each package: i: an industry's image, c: a commodity's icon, s: a special item's icon (the game's own art). */
    static final String[][] ART = {
            {"modes", "i:population"}, {"upkeep", "i:orbitalstation"}, {"supply", "i:waystation"}, {"staff", "c:beta_core"},
            {"economy", "i:commerce"}, {"security", "i:patrolhq"}, {"projects", "i:lightindustry"}, {"growth", "i:farming"},
            {"industry", "i:heavyindustry"}, {"frontier", "i:spaceport"}, {"warfare", "i:militarybase"}, {"megaprojects", "i:orbitalworks"},
            {"dominion", "i:megaport"}, {"warlord", "i:highcommand"}, {"parallel", "i:refining"}, {"instant", "s:pristine_nanoforge"},
            {"terraforming", "s:soil_nanites"}, {"autarch", "c:alpha_core"}, {"historian", "i:techmining"},
            {"fastResearch", "s:synchrotron"}, {"repairs", "s:fullerene_spool"}, {"outfitting", "i:starfortress"}};

    /** Pure: the art key for a package, or null. */
    static String artOf(String packId) {
        for (String[] a : ART) if (a[0].equals(packId)) return a[1];
        return null;
    }

    /** The sprite path for an art key, read from the game's specs (so art mods change it too), or null. */
    static String sprite(String key) {
        if (key == null || key.length() < 3) return null;
        String id = key.substring(2);
        String path = null;
        try {
            if (key.startsWith("i:")) path = Global.getSettings().getIndustrySpec(id).getImageName();
            else if (key.startsWith("c:")) path = Global.getSettings().getCommoditySpec(id).getIconName();
            else if (key.startsWith("s:")) path = Global.getSettings().getSpecialItemSpec(id).getIconName();
        } catch (Throwable ignored) { }
        return loaded(path);
    }

    /**
     * 0.3.19.3: the game loads some pictures only when it first shows them (a building no colony of yours has, such as the
     * Megaport), and an unloaded one drew as a gray box. Loads it first; null when it can't be loaded.
     */
    static String loaded(String path) {
        if (path == null) return null;
        try {
            if (Global.getSettings().getSprite(path).getTextureId() == 0) Global.getSettings().loadTexture(path);
            return Global.getSettings().getSprite(path).getTextureId() == 0 ? null : path;
        } catch (Throwable t) { return null; }
    }

    /** Pure: tiles to a row on a page this wide: three from 760 px, else two. */
    static int columns(float width) { return width >= 760f ? 3 : 2; }

    /** One tier's packages as picture tiles, in rows of columns(pageWidth). */
    static void tileGrid(TooltipMakerAPI t, List<CASyncCatalog.Pack> list, boolean paused) {
        float width = Math.max(400f, (pageWidth > 0f ? pageWidth : 790f) - CALog.SCROLL_ROOM);
        int cols = columns(width);
        float tileW = (width - TILE_GAP * (cols - 1)) / cols;
        for (int start = 0; start < list.size(); start += cols) {
            List<CASyncCatalog.Pack> row = list.subList(start, Math.min(list.size(), start + cols));
            List<CustomPanelAPI> panels = new java.util.ArrayList<CustomPanelAPI>();
            UIComponentAPI first = null, prev = null;
            float rowH = 0f, h0 = t.getHeightSoFar();   // 0.3.15.2
            for (CASyncCatalog.Pack p : row) {
                boolean ticked = CASync.ticked(p.id), needs = p.requires != null && !CASync.ticked(p.requires);
                boolean on = ticked && !paused;   // 0.3.13.1: a paused tier's packages stay bought but don't run
                int cost = ticked ? CASync.paidFor(p) : CASync.price(p);
                boolean afford = CASync.free() >= cost, can = ticked || (!needs && afford && !paused);
                CustomPanelAPI panel = Global.getSettings().createCustom(tileW, 100f, new Tile(sprite(artOf(p.id)), on, !can || paused));
                UIComponentAPI c = t.addCustom(panel, first == null ? 8f : 0f);
                if (prev != null) c.getPosition().rightOfTop(prev, TILE_GAP);
                if (first == null) first = c;
                prev = c;
                panels.add(panel);
                float inner = tileW - TILE_PAD;   // from the tile's left edge to the text's right edge, less the pad
                // name and cost beside the picture
                LabelAPI name = t.addPara(p.name, on ? Misc.getHighlightColor() : can ? Misc.getTextColor() : Misc.getGrayColor(), 0f);
                name.autoSizeToWidth(inner - IMG_W - 2f * TILE_PAD);
                name.getPosition().rightOfTop(c, -(tileW - IMG_W - 2f * TILE_PAD)).setYAlignOffset(-TILE_PAD);
                String state = paused && ticked ? "Paused, " + cost + " bandwidth"
                        : needs && !ticked ? "Needs " + CASyncCatalog.pack(p.requires).name : cost + " bandwidth" + (!ticked && !afford ? ", " + Math.max(0, CASync.free()) + " free" : "");
                LabelAPI cl = t.addPara(state, on ? Misc.getTextColor() : Misc.getGrayColor(), 0f);
                cl.autoSizeToWidth(inner - IMG_W - 2f * TILE_PAD);
                cl.getPosition().rightOfTop(c, -(tileW - IMG_W - 2f * TILE_PAD)).setYAlignOffset(-(TILE_PAD + name.getPosition().getHeight() + 2f));
                // what it does, under the picture
                LabelAPI desc = t.addPara(p.desc, on ? Misc.getTextColor() : Misc.getGrayColor(), 0f);
                desc.autoSizeToWidth(inner - TILE_PAD);
                float descTop = TILE_PAD + Math.max(IMG_H, name.getPosition().getHeight() + 2f + cl.getPosition().getHeight()) + 6f;
                desc.getPosition().rightOfTop(c, -(tileW - TILE_PAD)).setYAlignOffset(-descTop);
                float btnTop = descTop + desc.getPosition().getHeight() + 6f;
                ButtonAPI b = button(t, ticked ? "On" : "Off", "tick:" + p.id, can, TILE_BTN_W, 0f);
                b.getPosition().rightOfTop(c, -(tileW - TILE_PAD)).setYAlignOffset(-btnTop);
                rowH = Math.max(rowH, btnTop + TILE_BTN_H + TILE_PAD);
            }
            for (CustomPanelAPI panel : panels) panel.getPosition().setSize(tileW, rowH);
            CALog.endRow(t, first, TILE_GAP);
            t.setHeightSoFar(h0 + 8f + rowH + TILE_GAP);   // 0.3.15.2: the moved labels don't add empty scroll
        }
    }

    /** A tile's background, border and picture: lit when the package is on, dim and gray when it's off, darker when it can't be had now. */
    static final class Tile extends BaseCustomUIPanelPlugin {
        final String sprite; final boolean on, locked;
        PositionAPI pos;

        Tile(String sprite, boolean on, boolean locked) { this.sprite = sprite; this.on = on; this.locked = locked; }

        @Override public void positionChanged(PositionAPI position) { pos = position; }

        @Override public void renderBelow(float alpha) {
            if (pos == null) return;
            float x = pos.getX(), y = pos.getY(), w = pos.getWidth(), h = pos.getHeight();
            Misc.renderQuadAlpha(x, y, w, h, on ? Misc.getDarkPlayerColor() : new Color(18, 18, 18), alpha * (on ? 0.6f : 0.85f));
            Color edge = on ? Misc.getBasePlayerColor() : locked ? new Color(55, 55, 55) : Misc.getGrayColor();
            float e = on ? 2f : 1f;
            Misc.renderQuadAlpha(x, y, w, e, edge, alpha);
            Misc.renderQuadAlpha(x, y + h - e, w, e, edge, alpha);
            Misc.renderQuadAlpha(x, y, e, h, edge, alpha);
            Misc.renderQuadAlpha(x + w - e, y, e, h, edge, alpha);
        }

        @Override public void render(float alpha) {
            if (pos == null || sprite == null) return;
            try {
                SpriteAPI s = Global.getSettings().getSprite(sprite);
                float sw = s.getWidth(), sh = s.getHeight();
                if (sw <= 0f || sh <= 0f) return;
                float k = Math.min(IMG_W / sw, IMG_H / sh), dw = sw * k, dh = sh * k;
                float bx = pos.getX() + TILE_PAD, by = pos.getY() + pos.getHeight() - TILE_PAD - IMG_H;
                s.setSize(dw, dh);
                s.setColor(on ? Color.WHITE : locked ? new Color(70, 70, 70) : new Color(125, 125, 125));
                s.setAlphaMult(alpha * (on ? 1f : 0.75f));
                s.render(bx + (IMG_W - dw) / 2f, by + (IMG_H - dh) / 2f);
            } catch (Throwable ignored) { }
        }
    }

    static void story(TooltipMakerAPI t) {
        List<String> read = CASync.readable();
        if (read.isEmpty()) return;
        t.addSectionHeading("The story so far", Alignment.MID, 14f);
        for (String b : read) row(t, "Read again", "read:" + b, true, 120f, beatTitle(b), Misc.getGrayColor());
    }

    /** Test tools, in dev mode only. */
    static void devTools(TooltipMakerAPI t) {
        if (!CASync.devMode()) return;
        t.addSectionHeading("Test tools (dev mode)", Alignment.MID, 14f);
        ButtonAPI a = button(t, "5 of each core", "beta:cores", true, 140f, 6f);
        ButtonAPI b = button(t, "Autarch AI Core", "beta:core", true, 140f, 0f); b.getPosition().rightOfTop(a, 6f);
        ButtonAPI c = button(t, "+100 bandwidth", "beta:pp", true, 140f, 0f); c.getPosition().rightOfTop(b, 6f);
        ButtonAPI d = button(t, "A year passes", "beta:year", true, 140f, 0f); d.getPosition().rightOfTop(c, 6f);
        CALog.endRow(t, a);
        ButtonAPI e = button(t, "Story beats again", "beta:beats", true, 160f, 6f);
        ButtonAPI f = button(t, "Clear story state", "beta:reset", true, 160f, 0f); f.getPosition().rightOfTop(e, 6f);
        CALog.endRow(t, e);
    }

    static String beatTitle(String b) {
        if (CATriPad.FOUND.equals(b)) return "Dormant firmware";
        if (CATriPad.INSTALL.equals(b)) return "Autarch AI Core online";
        if (CATriPad.FEED.equals(b)) return "Integrating";
        if (CATriPad.TIER2.equals(b)) return "The partition";   // 0.3.8.3
        if (CATriPad.TIER3.equals(b)) return "Procurement records";
        if (CATriPad.TIER4.equals(b)) return "Transfer order";
        if (CATriPad.RECORD.equals(b)) return "The journal";
        if (CATriPad.PULL.equals(b)) return "Pulling the core";
        if (CATriPad.BROKEN.equals(b)) return "Broken down";
        if (CATriPad.RETURN.equals(b)) return "Another signature";
        return b;
    }

    /** The empire panel's list entry for this page. */
    public static String navLabel() { return "Story"; }   // 0.3.7.4: the bandwidth is on the page; the longer label ran past the button

    /** The Story mode line, first on the intel Settings page while LunaLib is off. Its button is CASync's (handle: "storymode"). */
    public static void settingsRow(TooltipMakerAPI t) {
        ButtonAPI b = t.addButton("CYCLE", CASync.PREFIX + "storymode", Misc.getBasePlayerColor(), Misc.getDarkPlayerColor(), Alignment.MID,
                CutStyle.TL_BR, 86f, 20f, 4f);
        LabelAPI l = t.addPara("%s: %s.", 0f, Misc.getHighlightColor(), "Story mode", CASync.on() ? "On" : "Off");
        l.getPosition().rightOfMid(b, 12f);
        CALog.endRow(t, b);
        t.addPara("When it's On, the Colony Autopilot starts dormant and the story unlocks it. Switching back keeps your story progress.", Misc.getGrayColor(), 2f);
    }

    /** The colony panel's Fast buildout section while the ability is off. */
    public static void buildoutOff(TooltipMakerAPI t, com.fs.starfarer.api.campaign.econ.MarketAPI m) {
        t.addPara("It's losing %s a month, and fast buildout needs %s on the Story page.", 6f, Misc.getNegativeHighlightColor(),
                Misc.getDGSCredits(-m.getNetIncome()), CASyncCatalog.buy("buildout"));
    }

    // 0.3.7.1: renderDormantColony is gone: the dormant colony panel shows this page and Diagnostics (CAColonyDialog.pages)
}
