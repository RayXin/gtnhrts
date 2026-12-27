package com.gtnhrts.production.execution.actions;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.recipe.InGameRecipeSource.WaterContainer;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.List;
import java.util.function.Predicate;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 生产中只给紧贴机器的公共小锅炉补一次燃料。不能递归合成，也不能用掉订单留用的材料。 */
final class BoilerRefillAction implements IExecutionStep {
    private static final List<WaterContainer> BUCKETS = List.of(WaterContainer.CLAY_BUCKET, WaterContainer.BUCKET, WaterContainer.CELL);
    private final BlockPos3 pos;
    private final TileEntity tile;
    private final Predicate<ItemStack> spare;
    private final BoilerStartAction inspection;
    private IExecutionStep step;
    private int visits;
    private boolean filled;
    private String error = "";

    private BoilerRefillAction(Minecraft mc, BlockPos3 pos, Predicate<ItemStack> spare) {
        this.pos = pos;
        this.tile = mc.theWorld.getTileEntity(pos.x, pos.y, pos.z);
        this.spare = spare;
        step = inspection = BoilerStartAction.inspect(pos);
    }

    static BoilerRefillAction adjacent(Minecraft mc, BlockPos3 machine, Predicate<ItemStack> spare) {
        for (var d : ForgeDirection.VALID_DIRECTIONS) {
            if (d.offsetY != 0) continue;
            var p = machine.offset(d.offsetX, 0, d.offsetZ);
            if (BoilerStartAction.available(mc, p)) return new BoilerRefillAction(mc, p, spare);
        }
        return null;
    }

    private static boolean fuel(ItemStack item) {
        return item != null && item.getItem() == Items.coal && item.getItemDamage() <= 1 && !item.hasTagCompound();
    }

    private static boolean bucket(ItemStack item) {
        for (var b : BUCKETS)
            if (ItemKeyAdapter.stackMatches(item, b.filled) || ItemKeyAdapter.stackMatches(item, b.empty)) return true;
        return false;
    }

    private Status fetch(Minecraft mc, Predicate<ItemStack> filter, String reason) {
        if (++visits > 3 || ProductionInventory.freeSlots(mc) <= 0)
            return fail(zhEn("请为锅炉补给留出背包空间和材料", "Make room for boiler supplies and provide spare materials"));
        step = new StorageSearch(filter, null).nearby(mc, pos, 1);
        return step == null ? fail(reason) : Status.RUNNING;
    }

    @Override public Status tick(Minecraft mc) {
        if (!RtsConfig.fullAccess || !BoilerStartAction.available(mc, pos)
                || tile != mc.theWorld.getTileEntity(pos.x, pos.y, pos.z))
            return fail(zhEn("锅炉或授权已改变", "Boiler or access changed"));
        var result = step.tick(mc);
        if (result == Status.FAILED) return fail(step.getFailureReason());
        if (result != Status.DONE) return result;
        if (step instanceof BoilerStartAction && (step != inspection || inspection.supply() == BoilerStartAction.Supply.NONE))
            return Status.DONE;
        var bag = ProductionInventory.slots(mc.thePlayer.inventory.mainInventory);
        var coal = bag.stream().filter(BoilerRefillAction::fuel).filter(spare).findFirst().orElse(null);
        if (coal == null)
            return fetch(mc, BoilerRefillAction::fuel, zhEn("锅炉缺少煤或木炭", "No spare coal or charcoal for the boiler"));
        ItemKey water = null;
        if (inspection.supply() == BoilerStartAction.Supply.WATER_AND_FUEL) {
            for (var container : BUCKETS) {
                if (bag.stream().anyMatch(s -> ItemKeyAdapter.stackMatches(s, container.filled) && spare.test(s))) {
                    water = container.filled;
                    break;
                }
            }
            if (water == null) {
                if (filled) return fail(zhEn("取水后未找到空闲水桶", "No spare water after filling"));
                for (var container : BUCKETS) {
                    if (bag.stream().anyMatch(s -> ItemKeyAdapter.stackMatches(s, container.empty) && spare.test(s))) {
                        filled = true;
                        step = new WaterFillAction(container.empty, container.filled);
                        return Status.RUNNING;
                    }
                }
                return fetch(mc, BoilerRefillAction::bucket, zhEn("锅炉缺少可用的水桶", "No spare water container for the boiler"));
            }
        }
        step = new BoilerStartAction(pos, water, ItemKeyAdapter.fromStack(coal), 1);
        return Status.RUNNING;
    }

    private Status fail(String message) { error = message; return Status.FAILED; }
    @Override public String getFailureReason() { return error; }
    @Override public String getStatusText() { return step == null ? error : step.getStatusText(); }
    @Override public void cancel(Minecraft mc) { if (step != null) step.cancel(mc); }
}
