package com.gtnhrts.ui.screen;

import com.gtnhrts.features.mining.MiningManager;
import com.gtnhrts.features.mining.VeinDetector;
import com.gtnhrts.features.mining.VeinSurvey.Cell;
import com.gtnhrts.features.mining.VeinSurvey.Deposit;
import com.gtnhrts.ui.glass.CommanderSkin;
import com.gtnhrts.ui.glass.LiquidGlassRenderer;
import com.gtnhrts.ui.glass.RtsIcons.Icon;
import com.gtnhrts.ui.glass.RtsTrueTypeFont;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

import static com.gtnhrts.client.RtsI18n.zhEn;

final class VeinSurveyPage {
    private static final String LIST = "survey_results";
    private String previous = "";

    void draw(LiquidWidgets ui, LiquidWidgets.TextInput search, int x, int y, int w, int h,
              int mx, int my, Consumer<String> toast) {
        var mc = Minecraft.getMinecraft();
        var detector = MiningManager.get().detector();
        var pal = CommanderSkin.palette();
        var small = RtsTrueTypeFont.regular(11);
        var title = RtsTrueTypeFont.bold(13);
        boolean clear = !search.value.isEmpty();
        ui.drawTextInputWithIcon(search, x, y, clear ? w - 38 : w, 30, Icon.SEARCH);
        if (clear) ui.icon(x + w - 32, y, 30, Icon.CLOSE, "text", zhEn("清空搜索", "Clear search"), mx, my,
                () -> search.commitEdit(LiquidWidgets.TextEditPolicy.clear()));
        if (mc.thePlayer == null || !detector.current(mc.theWorld)) {
            small.drawCentered(zhEn("正在读取区块…", "Reading chunks…"), x + w / 2, y + 46, pal.muted);
            return;
        }
        String query = search.value.trim();
        if (!previous.equals(query)) {
            previous = query;
            ui.setScrollOffset(LIST, 0);
        }
        detector.filter(query);
        var player = mc.thePlayer;
        var here = Cell.at((int) Math.floor(player.posX), (int) Math.floor(player.posZ));
        var rows = detector.visible();
        var status = zhEn("脚下区块 ", "Chunk ") + coords(here) + "    "
                + zhEn("已扫 ", "Scanned ") + detector.scannedCount() + "/" + detector.loadedCount()
                + "  ·  " + rows.size() + zhEn(" 处", " veins");
        int statusW = detector.hasFocus() ? w - 102 : w;
        small.draw(small.trim(status, statusW), x + 3, y + 39, pal.muted);
        if (detector.hasFocus()) ui.drawIconTextButton(x + w - 98, y + 33, 98, 25, Icon.CLOSE,
                zhEn("显示全部", "Show all"), "text", mx, my, () -> detector.toggleFocus(null), null);
        int top = y + 61, height = h - 61;
        int map = Math.min(285, Math.min(height - 24, w - 328));
        if (map < 158) map = 0;
        int width = map > 0 ? w - map - 16 : w;
        int step = 60;
        int visible = Math.max(1, height / step);
        int offset = ui.registerScrollRegion(LIST, x, top, width, height, rows.size(), visible);
        int rowW = width - 8;
        Deposit hovered = null;
        for (int i = offset; i < Math.min(rows.size(), offset + visible); i++) {
            var d = rows.get(i);
            int ry = top + (i - offset) * step;
            boolean selected = detector.focused(d);
            boolean hover = !ui.isPopupOpen() && mx >= x && mx < x + rowW - 68 && my >= ry && my < ry + 56;
            ui.drawRow(x, ry, rowW, 56, selected, hover);
            LiquidGlassRenderer.drawCircle(x + 11, ry + 13, 3.5, 0xFF000000 | d.color());
            int left = x + 22;
            int available = Math.max(64, rowW - 94);
            String distance = d.peaks().containsKey(here) ? zhEn("脚下", "Here")
                    : Math.round(Math.sqrt(d.distanceSq(player.posX, player.posZ))) + " m";
            title.draw(title.trim(d.name(), available - small.width(distance) - 8), left, ry + 3, pal.ink);
            small.draw(distance, left + available - small.width(distance), ry + 5,
                    d.peaks().containsKey(here) ? pal.trmOk() : pal.muted);
            String high = zhEn("最高 Y ", "Top Y ") + d.top().y;
            String chunk = zhEn("区块 ", "Chunk ") + coords(d.cell());
            small.draw(high, left, ry + 22, pal.trmAccentText());
            float gap = small.width(high) + 12;
            small.draw(small.trim(chunk, available - gap), left + gap, ry + 22, pal.ink);
            String point = "X " + d.top().x + "   Z " + d.top().z;
            small.draw(small.trim(point + "   ·   " + d.materials(), available), left, ry + 38, pal.muted);
            if (hover) {
                hovered = d;
                ui.deferTooltip(d.name() + "   Y " + d.low() + "–" + d.top().y + "   ·   " + d.blocks() + zhEn(" 块矿石", " ores"),
                        d.materials() + "   ·   " + d.peaks().size() + zhEn(" 个区块", " chunks"), mx, my);
            }
            ui.addHit(x, ry, rowW - 68, 56, () -> detector.toggleFocus(d));
            ui.icon(x + rowW - 66, ry + 13, 30, Icon.PIN, selected ? "primary" : "text",
                    selected ? zhEn("显示全部矿脉", "Show all veins") : zhEn("只标这一处", "Isolate this vein"),
                    mx, my, () -> detector.toggleFocus(d));
            ui.icon(x + rowW - 33, ry + 13, 30, Icon.SAVE, "text",
                    zhEn("保存最高点到 JourneyMap", "Save highest ore to JourneyMap"),
                    mx, my, () -> toast.accept(detector.save(d)));
        }
        ui.drawThinScrollBar(x + width - 5, top, height, offset, visible, rows.size());
        if (rows.isEmpty()) {
            String hint = detector.scannedCount() < detector.loadedCount() ? zhEn("正在探测附近区块…", "Scanning nearby chunks…")
                    : clear ? zhEn("没有匹配的矿石，试试清空搜索", "No matches. Clear the search.")
                    : zhEn("暂未发现天然大矿，可向外探索", "No large ores seen. Explore farther.");
            small.drawCentered(small.trim(hint, width - 10), x + width / 2, top + 26, pal.muted);
        }
        if (map > 0) drawMap(ui, detector, here, hovered, x + w - map, top, map, mx, my);
    }

    private static String coords(Cell c) { return c.x() + ", " + c.z(); }

    private static void drawMap(LiquidWidgets ui, VeinDetector detector, Cell here, Deposit hover,
                                int x, int y, int size, int mx, int my) {
        var pal = CommanderSkin.palette();
        var small = RtsTrueTypeFont.regular(11);
        var markers = detector.markers(hover);
        int side = 13;
        int step = size / side;
        int start = x + (size - side * step) / 2;
        small.drawCentered(zhEn("北 ↑   ·   中心是脚下区块", "North ↑   ·   You are at center"), x + size / 2, y + 1, pal.muted);
        y += 23;
        for (int i = 0; i < side; i++) for (int j = 0; j < side; j++) {
            var c = new Cell(here.x() + i - side / 2, here.z() + j - side / 2);
            int cx = start + i * step, cy = y + j * step;
            boolean over = !ui.isPopupOpen() && mx >= cx && mx < cx + step && my >= cy && my < cy + step;
            var d = markers.get(c);
            int color = d == null ? (detector.scanned(c) ? pal.trmLine() : pal.trmHairline())
                    : ((hover == null || d == hover ? 0xED000000 : 0x55000000) | d.color());
            LiquidGlassRenderer.drawRoundedRect(cx + 1, cy + 1, step - 2, step - 2, 2, color);
            if (here.equals(c) || over) LiquidGlassRenderer.drawRoundedOutline(cx, cy, step, step, 2, 1.5f,
                    over ? pal.trmFocusLine() : pal.ink);
            if (d != null && d.cell().equals(c)) {
                LiquidGlassRenderer.drawCircle(cx + step / 2d, cy + step / 2d, 3.7, 0xDD172636);
                LiquidGlassRenderer.drawCircle(cx + step / 2d, cy + step / 2d, 2, 0xFFFFFFFF);
            }
            if (!over) continue;
            String pos = zhEn("区块 ", "Chunk ") + coords(c);
            if (d == null) ui.deferTooltip(pos, detector.scanned(c) ? zhEn("未标记矿石", "No marked ore")
                    : zhEn("暂未扫描", "Not scanned"), mx, my);
            else {
                var point = d.peaks().get(c);
                ui.deferTooltip(d.name() + "  ·  " + pos,
                        zhEn("本区最高 ", "Chunk top ") + "X " + point.x + "   Y " + point.y + "   Z " + point.z, mx, my);
                ui.addHit(cx, cy, step, step, () -> detector.toggleFocus(d));
            }
        }
    }

}
