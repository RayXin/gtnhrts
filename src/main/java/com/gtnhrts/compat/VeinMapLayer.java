package com.gtnhrts.compat;

import com.gtnhrts.GtnhRtsMod;
import com.gtnhrts.features.mining.MiningConfig;
import com.gtnhrts.features.mining.MiningManager;
import com.gtnhrts.features.mining.VeinSurvey.Cell;
import com.gtnhrts.world.BlockPos3;
import com.gtnewhorizons.navigator.api.NavigatorApi;
import com.gtnewhorizons.navigator.api.model.SupportedMods;
import com.gtnewhorizons.navigator.api.model.buttons.ButtonManager;
import com.gtnewhorizons.navigator.api.model.layers.LayerManager;
import com.gtnewhorizons.navigator.api.model.layers.LayerRenderer;
import com.gtnewhorizons.navigator.api.model.layers.UniversalLayerRenderer;
import com.gtnewhorizons.navigator.api.model.locations.ILocationProvider;
import com.gtnewhorizons.navigator.api.model.steps.UniversalRenderStep;
import com.gtnewhorizons.navigator.api.util.DrawUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** Navigator 的临时图层。只在加载了 JourneyMap 和 Navigator 的客户端上注册。 */
public final class VeinMapLayer extends LayerManager {
    private static final ResourceLocation ICON = new ResourceLocation(GtnhRtsMod.MODID,
            "textures/gui/pixel_icons/nav_oresim.png");

    public static void register() {
        var button = new Button();
        var layer = new VeinMapLayer(button);
        NavigatorApi.registerLayerManager(layer);
        var detector = MiningManager.get().detector();
        button.setOnToggle(on -> {
            if (on && !MiningConfig.detectVeins) detector.enable(true);
        });
        detector.onMapChanged(() -> {
            button.sync();
            layer.clearFullCache();
        });
    }

    private VeinMapLayer(Button button) { super(button); }

    private static final class Button extends ButtonManager {
        private boolean detecting;

        Button() { sync(); }

        void sync() {
            // ButtonManager.activate() 会关掉其他模组的图层。只在探测开关变化时更新自己的状态。
            if (detecting != MiningConfig.detectVeins) isActive = detecting = MiningConfig.detectVeins;
        }
        @Override public ResourceLocation getIcon(SupportedMods mod, String theme) { return ICON; }
        @Override public String getButtonText() { return zhEn("矿脉探测", "Vein detector"); }
    }

    private record Marker(int dimension, Cell cell, int color, BlockPos3 ore, String label, boolean history) implements ILocationProvider {
        @Override public int getDimensionId() { return dimension; }
        @Override public double getBlockX() { return cell.x() * 16 + 8; }
        @Override public double getBlockZ() { return cell.z() * 16 + 8; }
    }

    @Override protected LayerRenderer addLayerRenderer(LayerManager layer, SupportedMods mod) {
        return mod == SupportedMods.JourneyMap
                ? new UniversalLayerRenderer(layer).withRenderStep(location -> new Step((Marker) location)) : null;
    }

    @Override protected Collection<? extends ILocationProvider> generateVisibleLocations(
            int x1, int z1, int x2, int z2, int dimension) {
        var manager = MiningManager.get();
        var detector = manager.detector();
        if (dimension != manager.dimensionId() || !detector.current(Minecraft.getMinecraft().theWorld)) return List.of();
        var result = new ArrayList<Marker>();
        detector.markers(null).forEach((cell, deposit) -> {
            var peak = deposit.peaks().get(cell);
            if (peak.x < x1 || peak.x > x2 || peak.z < z1 || peak.z > z2) return;
            result.add(new Marker(dimension, cell, deposit.color(), peak, cell.equals(deposit.cell()) ? deposit.name() : "", false));
        });
        if (!detector.hasFocus()) for (var peak : manager.getSeedCracker().getScanner().mapPeaks(x1, z1, x2, z2)) {
            if (detector.showHistory(peak))
                result.add(new Marker(dimension, Cell.at(peak.point.x, peak.point.z), peak.color, peak.point, peak.label, true));
        }
        return result;
    }

    private static final class Step extends UniversalRenderStep<Marker> {
        Step(Marker marker) { super(marker); }

        @Override public void draw(double x, double y, float scale, double zoom) {
            if (!MiningConfig.detectVeins || location.dimension != MiningManager.get().dimensionId()) return;
            double half = 8 * blockSize;
            DrawUtils.drawRect(x - half, y - half, half * 2, half * 2, location.color, location.history ? 22 : 60);
            DrawUtils.drawHollowRect(x - half, y - half, half * 2, half * 2, location.color, location.history ? 72 : 145);
            if (location.label.isEmpty()) return;
            var p = location.ore;
            double px = x + (p.x + .5 - location.getBlockX()) * blockSize;
            double py = y + (p.z + .5 - location.getBlockZ()) * blockSize;
            DrawUtils.drawRect(px - 3, py - 3, 6, 6, 0x132531, 235);
            DrawUtils.drawRect(px - 2, py - 2, 4, 4, 0xFFFFFF, location.history ? 135 : 255);
            if (!isMinimap()) {
                String label = (blockSize >= 2 ? location.label + "  " : "")
                        + (location.history ? zhEn("上次 Y ", "Last Y ") : "Y ") + p.y;
                DrawUtils.drawLabel(label, px, py + 5, 0xFFFFFF, 0x102430, true);
            }
        }
    }
}
