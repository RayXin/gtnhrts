package com.gtnhrts.features.survival;

import com.gtnhrts.production.execution.AreaHarvest;
import com.gtnhrts.features.mining.automation.MineProtection;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.MineBlockAction;
import com.gtnhrts.production.execution.actions.StorageFetchAction;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import java.util.ArrayDeque;
import java.util.Deque;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 顶层先挖、底层先填。整平不替换目标高度以下已有的实心方块。 */
public final class EarthworkAction implements FieldAction {
    private final Deque<BlockPos3> remaining = new ArrayDeque<>();
    private final ItemStack filler;
    private final int floor;
    private final WorkArea area;
    private ItemStack product;
    private Block resource;
    private int lastHeld, acquired, amount;
    private int excavated, filled, fetched;
    private IExecutionStep step;
    private String problem = "";

    public EarthworkAction(WorkArea area, int floor, ItemStack filler) {
        this.floor = floor;
        this.area = area;
        this.filler = filler;
        int layers = floor - area.origin().y + 1;
        if (layers < 0 || layers > area.height() || layers > 0 && !WorkSupplies.filler(filler))
            throw new IllegalArgumentException("floor");
        for (int i = area.height() - 1; i >= layers; i--) {
            var layer = area.layer(i);
            // 先瞄准每个 3×3 的中心，边角由单格工具清理。
            layer.sort(java.util.Comparator.comparing(p -> (p.x - area.origin().x) % 3 != 1
                    || (p.z - area.origin().z) % 3 != 1));
            remaining.addAll(layer);
        }
        for (int i = 0; i < layers; i++) remaining.addAll(area.layer(i));
    }

    /** 采料只挖能掉落目标物品的地形，按背包实际增加量停止。 */
    public static EarthworkAction gather(Minecraft mc, WorkArea area, ItemStack product, int amount) {
        var action = new EarthworkAction(area, area.origin().y - 1, null);
        action.product = product;
        action.amount = amount;
        action.lastHeld = FieldMaterials.count(mc, product);
        var item = product.getItem();
        action.resource = item == Items.clay_ball ? Blocks.clay
                : item == Item.getItemFromBlock(Blocks.cobblestone) ? Blocks.stone : Block.getBlockFromItem(item);
        if (!terrain(action.resource) || action.resource == Blocks.tallgrass || action.resource == Blocks.snow_layer
                || action.resource == Blocks.clay && item != Items.clay_ball
                || action.resource == Blocks.stone && item != Item.getItemFromBlock(Blocks.cobblestone))
            throw new IllegalArgumentException("resource");
        return action;
    }

    private boolean yields(Block block, int meta) {
        return block == resource && block.damageDropped(meta) == product.getItemDamage()
                || resource == Blocks.dirt && block == Blocks.grass && product.getItemDamage() == 0;
    }

    private static boolean terrain(Block b) {
        return b == Blocks.dirt || b == Blocks.grass || b == Blocks.stone || b == Blocks.gravel || b == Blocks.sand
                || b == Blocks.sandstone || b == Blocks.netherrack || b == Blocks.clay || b == Blocks.snow
                || b == Blocks.snow_layer || b == Blocks.tallgrass || b == Blocks.end_stone;
    }

    /** 卸到家里的材料也算本次采集成果。返程只继续收取剩下的份数。 */
    private void accountForDrops(Minecraft mc) {
        int held = FieldMaterials.count(mc, product);
        acquired += Math.max(0, held - lastHeld);
        lastHeld = held;
    }

    @Override public Status tick(Minecraft mc) {
        var w = mc.theWorld;
        if (product != null && step == null) {
            accountForDrops(mc);
            if (acquired >= amount) return Status.DONE;
            while (!remaining.isEmpty()) {
                var at = remaining.peek();
                if (!w.blockExists(at.x, at.y, at.z)) return blocked(at);
                if (yields(w.getBlock(at.x, at.y, at.z), w.getBlockMetadata(at.x, at.y, at.z))
                        && !at.equals(InputOverrideHandler.getPlayerFeet(mc.thePlayer).down())) break;
                remaining.remove();
            }
        }
        if (remaining.isEmpty()) return Status.DONE;
        var p = remaining.peek();
        boolean fill = p.y <= floor;
        if (!w.blockExists(p.x, p.y, p.z) || w.getTileEntity(p.x, p.y, p.z) != null
                || !StorageAccessConfig.get().allowsFieldChange(p)) return blocked(p);
        var block = w.getBlock(p.x, p.y, p.z);
        if (step == null && (fill ? block.isNormalCube() : block == Blocks.air)) {
            remaining.remove();
            return Status.RUNNING;
        }
        if (!fill && block != Blocks.air && (!terrain(block) || product != null && !yields(block, w.getBlockMetadata(p.x, p.y, p.z))
                || MineProtection.liquidRisk(w, p)
                || p.equals(InputOverrideHandler.getPlayerFeet(mc.thePlayer).down())
                || MineProtection.supportsLoad(w, p)))
            return blocked(p);
        if (step == null) {
            if (!fill) {
                var kind = block == Blocks.stone || block == Blocks.sandstone || block == Blocks.netherrack
                        || block == Blocks.end_stone ? AreaHarvest.Tool.HAMMER : AreaHarvest.Tool.EXCAVATOR;
                step = new MineBlockAction(p, true, true).preserveTerrain().inArea(new AreaHarvest.Scope(kind, n -> {
                    if (!area.includesColumn(n) || n.y <= floor || n.y > p.y) return false;
                    var other = w.getBlock(n.x, n.y, n.z);
                    return terrain(other) && (product == null || yields(other, w.getBlockMetadata(n.x, n.y, n.z)));
                }));
            } else if (block != Blocks.air || MineProtection.liquidRisk(w, p)) {
                return blocked(p);
            } else if (FieldMaterials.count(mc, filler) == 0) {
                step = FieldMaterials.fetch(mc, filler, remaining.size());
                if (step == null || ++fetched > 128) {
                    problem = zhEn("缺少填料 ", "Missing fill material ") + filler.getDisplayName();
                    return Status.FAILED;
                }
            } else {
                step = FieldMaterials.place(mc, p, filler);
            }
        }
        var result = step.tick(mc);
        if (result == Status.FAILED) {
            problem = step.getFailureReason();
            return Status.FAILED;
        }
        if (result == Status.DONE) {
            if (!(step instanceof StorageFetchAction)) {
                if (fill ? !w.getBlock(p.x, p.y, p.z).isNormalCube() : !w.isAirBlock(p.x, p.y, p.z)) return blocked(p);
                if (fill) filled++;
                else if (step instanceof MineBlockAction mine) {
                    for (var n : mine.targets()) if (w.isAirBlock(n.x, n.y, n.z)) excavated++;
                }
                remaining.remove();
            }
            step = null;
        }
        return Status.RUNNING;
    }

    private Status blocked(BlockPos3 pos) {
        problem = zhEn("无法安全施工，请检查 ", "Cannot safely work at ") + pos;
        return Status.FAILED;
    }

    @Override public WorkSupplies supplies() { return WorkSupplies.EARTHWORK; }
    @Override public BlockPos3 focus() { return remaining.peek(); }
    @Override public boolean betweenSteps() { return step == null; }
    @Override public boolean canPause() { return !(step instanceof StorageFetchAction); }
    @Override public void pause(Minecraft mc) {
        if (product != null && mc != null && mc.thePlayer != null) accountForDrops(mc);
        if (step != null) step.cancel(mc);
        step = null;
        NavigationEngine.get().cancel();
    }
    @Override public void cancel(Minecraft mc) { pause(mc); }
    @Override public String getStatusText() {
        if (product != null)
            return zhEn("采集 ", "Gathering ") + product.getDisplayName() + " " + acquired + "/" + amount;
        return zhEn("已挖 ", "Excavated ") + excavated + zhEn("，已填 ", ", filled ") + filled
                + (step == null ? "" : " " + step.getStatusText());
    }
    @Override public String getFailureReason() { return problem; }
}
