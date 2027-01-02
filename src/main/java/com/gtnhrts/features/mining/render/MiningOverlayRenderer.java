package com.gtnhrts.features.mining.render;

import com.gtnhrts.features.mining.GtnhOreSimulator.PredictedOilField;
import com.gtnhrts.features.mining.MinedOreTracker;
import com.gtnhrts.features.mining.MiningConfig.EspStyle;
import com.gtnhrts.features.mining.MiningConfig;
import com.gtnhrts.features.mining.MiningManager;
import com.gtnhrts.features.mining.VeinDetector;
import com.gtnhrts.features.mining.VeinSurvey.Cell;
import com.gtnhrts.features.mining.VeinSurvey.Deposit;
import com.gtnhrts.features.mining.automation.OreMiningController;
import com.gtnhrts.features.mining.math.GtnhOreSimMath.PredictedOre;
import com.gtnhrts.features.mining.math.GtnhOreSimMath.VeinRoll;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.world.BlockPos3;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.culling.Frustrum;
import net.minecraft.entity.EntityLivingBase;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import org.lwjgl.opengl.GL11;

import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/**
 * 兼容 Angelica 渲染器的 GTNH OreSim 3D 世界透视（ESP）叠加渲染器（直接调用 Tessellator，零显示列表）。
 *
 * <p>支持 {@code OUTLINES}（线框）、{@code BOXES}（半透明方块）与 {@code VEINS}（矿脉包围盒）三种样式，
 * 以及矿脉中心光柱、地下油气田柱状指示器和当前自动挖矿目标高亮框。
 */
public final class MiningOverlayRenderer {
    private static final int MINING_RADIUS = 4;
    private static final int MAX_BLOCK_BOXES_PER_FRAME = 2500;

    @SubscribeEvent
    public void onRenderWorldLast(RenderWorldLastEvent event) {
        MiningManager mgr = MiningManager.get();
        OreMiningController miner = mgr.getMiner();
        var radar = mgr.radar();
        boolean markers = radar.destination() != null || !radar.pins().isEmpty();
        boolean showOres = mgr.hasSeed() && (MiningConfig.espEnabled || miner.isActive());
        Minecraft mc = Minecraft.getMinecraft();
        var detector = mgr.detector();
        boolean detecting = detector.current(mc.theWorld);
        boolean observed = detecting && !mc.gameSettings.hideGUI && !detector.visible().isEmpty();
        var mine = TaskManager.get().mining();
        var bounds = mine == null || mc.gameSettings.hideGUI ? null : mine.bounds();
        if (!showOres && !markers && !observed && bounds == null) return;

        EntityLivingBase view = mc.renderViewEntity;
        if (view == null || mc.theWorld == null) return;

        double camX = view.lastTickPosX + (view.posX - view.lastTickPosX) * event.partialTicks;
        double camY = view.lastTickPosY + (view.posY - view.lastTickPosY) * event.partialTicks;
        double camZ = view.lastTickPosZ + (view.posZ - view.lastTickPosZ) * event.partialTicks;

        Frustrum frustum = new Frustrum();
        frustum.setPosition(camX, camY, camZ);

        int dimId = mc.theWorld.provider != null ? mc.theWorld.provider.dimensionId : 0;
        int range = MiningConfig.espRangeBlocks;
        double rangeSq = (double) range * range;
        int chunkRadius = Math.max(2, Math.min(8, (range + 15) >> 4));
        int pcx = ((int) Math.floor(view.posX)) >> 4;
        int pcz = ((int) Math.floor(view.posZ)) >> 4;

        BlockPos3 focus = miner.getOverlayFocus();
        if (focus != null) {
            pcx = focus.x >> 4;
            pcz = focus.z >> 4;
            chunkRadius = 1;
        }
        String activeMinerVein = (miner.isActive() && miner.getActiveVein() != null)
                ? miner.getActiveVein().vein.internalName : null;

        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_LINE_BIT | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT);
        GL11.glPushMatrix();
        GL11.glTranslated(-camX, -camY, -camZ);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glLineWidth(MiningConfig.lineWidth);

        Tessellator t = Tessellator.instance;
        MinedOreTracker tracker = mgr.getTracker();
        EspStyle style = MiningConfig.espStyle;

        // 1. 预测矿石方块（仅 OUTLINES 和 BOXES 模式）
        // 从玩家所在区块 (pcx, pcz) 由近及远按同心环 r = 0 .. chunkRadius 遍历区块并配合视锥剔除（Frustrum culling），
        // 确保镜头正前方的可见矿石绝不会被镜头背后的 -X 区块挤占配额！
        if (markers) {
            t.startDrawing(GL11.GL_LINES);
            for (var pin : radar.pins()) {
                drawPin(t, pin, radar.markerY(pin), pin.sampled() ? 0x44DAAB : 0xFFB948);
            }
            if (radar.destination() != null) drawPin(t, radar.destination(), radar.markerY(radar.destination()), 0x45AAFF);
            t.draw();
        }

        if (showOres && MiningConfig.espEnabled) {
            boolean predict = !detecting || miner.isActive();

            // BOXES 模式下可选的半透明方块面填充
            if (predict && style == EspStyle.BOXES) {
                t.startDrawing(GL11.GL_QUADS);
                float alpha = MiningConfig.fillAlpha;
                int fillCount = 0;
                for (int r = 0; r <= chunkRadius && fillCount < MAX_BLOCK_BOXES_PER_FRAME; r++) {
                    for (int dxRing = -r; dxRing <= r && fillCount < MAX_BLOCK_BOXES_PER_FRAME; dxRing++) {
                        for (int dzRing = -r; dzRing <= r && fillCount < MAX_BLOCK_BOXES_PER_FRAME; dzRing++) {
                            if (Math.max(Math.abs(dxRing), Math.abs(dzRing)) != r) continue;
                            int cx = pcx + dxRing;
                            int cz = pcz + dzRing;
                            List<PredictedOre> ores = mgr.getCachedChunkOres(cx, cz);
                            if (ores.isEmpty()) continue;
                            double cMinX = (cx << 4);
                            double cMinZ = (cz << 4);
                            if (!frustum.isBoxInFrustum(cMinX, 0.0D, cMinZ, cMinX + 18.0D, 256.0D, cMinZ + 18.0D)) {
                                continue;
                            }
                            for (int i = 0, n = ores.size(); i < n && fillCount < MAX_BLOCK_BOXES_PER_FRAME; i++) {
                                PredictedOre po = ores.get(i);
                                if (!shouldDrawOre(po, focus, activeMinerVein)) continue;
                                if (tracker.isResolved(dimId, po.packPos())) continue;
                                double dx = po.x + 0.5 - camX;
                                double dy = po.y + 0.5 - camY;
                                double dz = po.z + 0.5 - camZ;
                                if (dx * dx + dy * dy + dz * dz > rangeSq) continue;
                                if (!frustum.isBoxInFrustum(po.x, po.y, po.z, po.x + 1.0D, po.y + 1.0D, po.z + 1.0D)) {
                                    continue;
                                }
                                addFilledBox(t, po.x + 0.02, po.y + 0.02, po.z + 0.02,
                                        po.x + 0.98, po.y + 0.98, po.z + 0.98, po.colorRgb, alpha);
                                fillCount++;
                            }
                        }
                    }
                }
                t.draw();
            }

            // 预测矿石方块的清晰线框轮廓
            int drawn = 0;
            t.startDrawing(GL11.GL_LINES);
            for (int r = 0; predict && style != EspStyle.VEINS && r <= chunkRadius && drawn < MAX_BLOCK_BOXES_PER_FRAME; r++) {
                for (int dxRing = -r; dxRing <= r && drawn < MAX_BLOCK_BOXES_PER_FRAME; dxRing++) {
                    for (int dzRing = -r; dzRing <= r && drawn < MAX_BLOCK_BOXES_PER_FRAME; dzRing++) {
                        if (Math.max(Math.abs(dxRing), Math.abs(dzRing)) != r) continue;
                        int cx = pcx + dxRing;
                        int cz = pcz + dzRing;
                        List<PredictedOre> ores = mgr.getCachedChunkOres(cx, cz);
                        if (ores.isEmpty()) continue;
                        double cMinX = (cx << 4);
                        double cMinZ = (cz << 4);
                        if (!frustum.isBoxInFrustum(cMinX, 0.0D, cMinZ, cMinX + 18.0D, 256.0D, cMinZ + 18.0D)) {
                            continue;
                        }
                        for (int i = 0, n = ores.size(); i < n && drawn < MAX_BLOCK_BOXES_PER_FRAME; i++) {
                            PredictedOre po = ores.get(i);
                            if (!shouldDrawOre(po, focus, activeMinerVein)) continue;
                            if (tracker.isResolved(dimId, po.packPos())) continue;
                            double dx = po.x + 0.5 - camX;
                            double dy = po.y + 0.5 - camY;
                            double dz = po.z + 0.5 - camZ;
                            if (dx * dx + dy * dy + dz * dz > rangeSq) continue;
                            if (!frustum.isBoxInFrustum(po.x, po.y, po.z, po.x + 1.0D, po.y + 1.0D, po.z + 1.0D)) {
                                continue;
                            }
                            addWireBox(t, po.x + 0.01, po.y + 0.01, po.z + 0.01,
                                    po.x + 0.99, po.y + 0.99, po.z + 0.99, po.colorRgb, 0.52F);
                            drawn++;
                        }
                    }
                }
            }

            // 2. 矿脉整体包围盒与中心信标光柱（VEINS 模式或开启 showVeinCenters 时）
            if (predict && (style == EspStyle.VEINS || !miner.isActive() && MiningConfig.showVeinCenters)) {
                List<VeinRoll> veins = mgr.getNearbyVeinsSnapshot();
                for (int i = 0, n = veins.size(); i < n; i++) {
                    VeinRoll roll = veins.get(i);
                    if (miner.isActive() ? !roll.vein.internalName.equals(activeMinerVein)
                            : !MiningConfig.isVeinEspEnabled(roll.vein.internalName)) continue;
                    int col = roll.vein.primaryColor;
                    if (style == EspStyle.VEINS
                            && frustum.isBoxInFrustum(roll.veinWestX, roll.veinMinY - 1, roll.veinNorthZ,
                                    roll.veinEastX, roll.veinMinY + 8, roll.veinSouthZ)) {
                        addWireBox(t, roll.veinWestX, roll.veinMinY - 1, roll.veinNorthZ,
                                roll.veinEastX, roll.veinMinY + 8, roll.veinSouthZ, col, 0.58F);
                    }
                    if (!MiningConfig.showVeinCenters) continue;
                    // 位于矿脉区块精确中心 (x+8, z+8) 的垂直信标光柱
                    double bx = roll.centerBlockX() + 0.5;
                    double bz = roll.centerBlockZ() + 0.5;
                    int yLo = Math.max(2, roll.veinMinY - 1);
                    int yHi = Math.min(240, Math.max(roll.veinMinY + 12, (int) camY + 12));
                    if (frustum.isBoxInFrustum(bx - 0.6D, yLo, bz - 0.6D, bx + 0.6D, yHi, bz + 0.6D)) {
                        setColor(t, col, 0.85F);
                        t.addVertex(bx, yLo, bz);
                        t.addVertex(bx, yHi, bz);
                        addWireBox(t, bx - 0.6, roll.centerBlockY() - 0.6, bz - 0.6,
                                bx + 0.6, roll.centerBlockY() + 0.6, bz + 0.6, col, 0.95F);
                    }
                }
            }

            // 3. 地下石油/天然气储层峰值柱状标示
            if (!miner.isActive() && MiningConfig.showFluidFields) {
                List<PredictedOilField> oils = mgr.getNearbyOilFieldsSnapshot();
                double pillarMaxY = Math.min(180.0D, camY + 24.0D);
                for (int i = 0, n = oils.size(); i < n; i++) {
                    PredictedOilField f = oils.get(i);
                    double ox = f.centerBlockX() + 0.5;
                    double oz = f.centerBlockZ() + 0.5;
                    if (frustum.isBoxInFrustum(ox - 1.5D, 4.0D, oz - 1.5D, ox + 1.5D, pillarMaxY, oz + 1.5D)) {
                        addWireBox(t, ox - 1.5, 4, oz - 1.5, ox + 1.5, pillarMaxY, oz + 1.5,
                                f.colorRgb, 0.65F);
                    }
                }
            }

            t.draw();
        }

        if (bounds != null) {
            GL11.glLineWidth(2F);
            t.startDrawing(GL11.GL_LINES);
            addWireBox(t, bounds.west(), bounds.bottom(), bounds.north(), bounds.east(), bounds.top() + 1,
                    bounds.south(), 0x44DAAB, .95F);
            var row = mine.currentRow();
            if (row != null) addWireBox(t, row.west(), row.bottom(), row.north(), row.east(), row.top() + 1,
                    row.south(), 0xFFBC50, .78F);
            t.draw();
        }

        // 4. 当前活跃自动挖矿目标高亮框（亮金色描边）
        BlockPos3 mineTarget = bounds == null ? miner.getMiningTarget() : mine.focus();
        if (mineTarget == null && miner.getState() == OreMiningController.State.PATHING_TO_ORE) mineTarget = focus;
        if (mineTarget != null
                && frustum.isBoxInFrustum(mineTarget.x - 0.02D, mineTarget.y - 0.02D, mineTarget.z - 0.02D,
                        mineTarget.x + 1.02D, mineTarget.y + 1.02D, mineTarget.z + 1.02D)) {
            GL11.glLineWidth(3.5F);
            t.startDrawing(GL11.GL_LINES);
            addWireBox(t, mineTarget.x - 0.02, mineTarget.y - 0.02, mineTarget.z - 0.02,
                    mineTarget.x + 1.02, mineTarget.y + 1.02, mineTarget.z + 1.02, 0xFFD840, 1.0F);
            t.draw();
        }

        if (observed) drawSurvey(mc, t, detector, frustum, camX, camY, camZ, rangeSq);
        GL11.glDepthMask(true);
        GL11.glPopMatrix();
        GL11.glPopAttrib();
    }

    private static void drawSurvey(Minecraft mc, Tessellator t, VeinDetector detector, Frustrum frustum,
                                   double x, double y, double z, double rangeSq) {
        var here = Cell.at((int) Math.floor(x), (int) Math.floor(z));
        GL11.glLineWidth(MiningConfig.lineWidth);
        t.startDrawing(GL11.GL_LINES);
        for (var d : detector.visible()) {
            boolean focus = detector.focused(d);
            boolean local = d.peaks().containsKey(here);
            if (detector.hasFocus() && !focus || !local && !focus && d.distanceSq(x, z) > rangeSq) continue;
            var p = d.top();
            int color = d.color();
            if (focus || local) for (var entry : d.peaks().entrySet()) {
                int west = entry.getKey().x() << 4, north = entry.getKey().z() << 4;
                double h = entry.getValue().y + 1.02;
                addWireBox(t, west + .05, h - .04, north + .05, west + 15.95, h, north + 15.95, color, .33f);
            }
            addWireBox(t, p.x - .02, p.y - .02, p.z - .02, p.x + 1.02, p.y + 1.02, p.z + 1.02, color, 1);
            setColor(t, color, focus || local ? .94f : .56f);
            t.addVertex(p.x + .5, p.y + 1, p.z + .5);
            t.addVertex(p.x + .5, tagHeight(p, y), p.z + .5);
        }
        t.draw();

        // 同一视线仅显示最近的名称，远处矿点保留标线。
        var directions = new double[4];
        int count = 0;
        for (var d : detector.visible()) {
            if (detector.hasFocus() && !detector.focused(d)
                    || !detector.hasFocus() && !d.peaks().containsKey(here) && d.distanceSq(x, z) > rangeSq) continue;
            var p = d.top();
            double h = tagHeight(p, y);
            if (!frustum.isBoxInFrustum(p.x, h - 1, p.z, p.x + 1, h + 1, p.z + 1)) continue;
            double angle = Math.atan2(p.z + .5 - z, p.x + .5 - x);
            boolean overlaps = false;
            for (int i = 0; i < count; i++) if (Math.cos(directions[i] - angle) > .965) overlaps = true;
            if (overlaps) continue;
            directions[count++] = angle;
            drawName(mc, d, h, Math.sqrt(d.distanceSq(x, z)));
            if (count == directions.length) break;
        }
    }

    private static double tagHeight(BlockPos3 p, double eye) {
        return Math.max(p.y + 1.7, eye + 2.4);
    }

    private static void drawName(Minecraft mc, Deposit d, double height, double distance) {
        var camera = RenderManager.instance;
        var font = mc.fontRenderer;
        var p = d.top();
        String line = d.name() + "  §eY " + p.y;
        String location = zhEn("区块 ", "Chunk ") + (p.x >> 4) + ", " + (p.z >> 4) + "  ·  " + Math.round(distance) + " m";
        int width = Math.max(font.getStringWidth(line), font.getStringWidth(location)) / 2 + 4;
        double scale = Math.max(.018, distance * .0025);
        GL11.glPushMatrix();
        GL11.glTranslated(p.x + .5, height, p.z + .5);
        GL11.glRotatef(-camera.playerViewY, 0, 1, 0);
        GL11.glRotatef(camera.playerViewX, 1, 0, 0);
        GL11.glScaled(-scale, -scale, scale);
        Gui.drawRect(-width, -font.FONT_HEIGHT * 2 - 7, width, 0, 0xD5101823);
        Gui.drawRect(-width, 0, width, 1, 0xFF000000 | d.color());
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        font.drawString(line, -font.getStringWidth(line) / 2, -font.FONT_HEIGHT * 2 - 4, 0xFFFFFFFF);
        font.drawString(location, -font.getStringWidth(location) / 2, -font.FONT_HEIGHT - 2, 0xFFCCDBE3);
        GL11.glPopMatrix();
    }

    /** 站在矿顶正上方时，世界标牌通常已移出视野。 */
    public static void drawUnderfoot(Minecraft mc) {
        var detector = MiningManager.get().detector();
        if (!detector.current(mc.theWorld)) return;
        var here = Cell.at((int) Math.floor(mc.thePlayer.posX), (int) Math.floor(mc.thePlayer.posZ));
        Deposit best = null;
        int local = -1;
        for (var d : detector.visible()) {
            var p = d.peaks().get(here);
            if (p == null || p.y <= local || detector.hasFocus() && !detector.focused(d)) continue;
            best = d;
            local = p.y;
        }
        if (best == null) return;
        var screen = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        String label = best.name() + "   " + zhEn("区块 ", "Chunk ") + here.x() + ", " + here.z()
                + zhEn("   本区最高 Y ", "   Local Y ") + local;
        if (best.top().y != local) label += zhEn("   矿脉最高 Y ", "   Vein Y ") + best.top().y;
        var font = mc.fontRenderer;
        int x = (screen.getScaledWidth() - font.getStringWidth(label)) / 2;
        font.drawStringWithShadow(label, Math.max(2, x), screen.getScaledHeight() - 79, 0xFFE4FFF7);
    }

    private static void drawPin(Tessellator t, com.gtnhrts.features.mining.ExplorationIndex.Point point, int y, int color) {
        double x = point.x() + 0.5, z = point.z() + 0.5;
        if (y >= 0) {
            addWireBox(t, x - 0.55, y - 0.05, z - 0.55, x + 0.55, y + 1.05, z + 0.55, color, 1f);
            return;
        }
        // 未知高度只标水平位置。
        addWireBox(t, x - 0.5, 2, z - 0.5, x + 0.5, 254, z + 0.5, color, 0.8f);
    }

    private static boolean shouldDrawOre(PredictedOre ore, BlockPos3 focus, String activeMinerVein) {
        if (focus == null) return MiningConfig.isVeinEspEnabled(ore.veinName);
        int dx = ore.x - focus.x, dy = ore.y - focus.y, dz = ore.z - focus.z;
        return activeMinerVein != null && activeMinerVein.equals(ore.veinName) && dx * dx + dy * dy + dz * dz <= MINING_RADIUS * MINING_RADIUS;
    }

    private static void setColor(Tessellator t, int rgb, float alpha) {
        float r = ((rgb >> 16) & 0xFF) / 255.0F;
        float g = ((rgb >> 8) & 0xFF) / 255.0F;
        float b = (rgb & 0xFF) / 255.0F;
        t.setColorRGBA_F(r, g, b, alpha);
    }

    private static void addWireBox(Tessellator t, double x0, double y0, double z0,
                                   double x1, double y1, double z1, int rgb, float alpha) {
        setColor(t, rgb, alpha);
        // 底面框
        t.addVertex(x0, y0, z0); t.addVertex(x1, y0, z0);
        t.addVertex(x1, y0, z0); t.addVertex(x1, y0, z1);
        t.addVertex(x1, y0, z1); t.addVertex(x0, y0, z1);
        t.addVertex(x0, y0, z1); t.addVertex(x0, y0, z0);
        // Top
        t.addVertex(x0, y1, z0); t.addVertex(x1, y1, z0);
        t.addVertex(x1, y1, z0); t.addVertex(x1, y1, z1);
        t.addVertex(x1, y1, z1); t.addVertex(x0, y1, z1);
        t.addVertex(x0, y1, z1); t.addVertex(x0, y1, z0);
        // 四条垂直棱线
        t.addVertex(x0, y0, z0); t.addVertex(x0, y1, z0);
        t.addVertex(x1, y0, z0); t.addVertex(x1, y1, z0);
        t.addVertex(x1, y0, z1); t.addVertex(x1, y1, z1);
        t.addVertex(x0, y0, z1); t.addVertex(x0, y1, z1);
    }

    private static void addFilledBox(Tessellator t, double x0, double y0, double z0,
                                     double x1, double y1, double z1, int rgb, float alpha) {
        setColor(t, rgb, alpha);
        // 底面（y0，外法线 -Y）
        t.addVertex(x0, y0, z0); t.addVertex(x0, y0, z1); t.addVertex(x1, y0, z1); t.addVertex(x1, y0, z0);
        // Top (y1)
        t.addVertex(x0, y1, z1); t.addVertex(x1, y1, z1); t.addVertex(x1, y1, z0); t.addVertex(x0, y1, z0);
        // 北面（z0）
        t.addVertex(x0, y0, z0); t.addVertex(x0, y1, z0); t.addVertex(x1, y1, z0); t.addVertex(x1, y0, z0);
        // 南面（z1）
        t.addVertex(x1, y0, z1); t.addVertex(x1, y1, z1); t.addVertex(x0, y1, z1); t.addVertex(x0, y0, z1);
        // 西面（x0）
        t.addVertex(x0, y0, z1); t.addVertex(x0, y1, z1); t.addVertex(x0, y1, z0); t.addVertex(x0, y0, z0);
        // 东面（x1）
        t.addVertex(x1, y0, z0); t.addVertex(x1, y1, z0); t.addVertex(x1, y1, z1); t.addVertex(x1, y0, z1);
    }
}
