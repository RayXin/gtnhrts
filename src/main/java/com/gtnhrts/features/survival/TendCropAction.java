package com.gtnhrts.features.survival;

import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.navigation.world.ToolSet1710;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.CollectDropsAction;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.block.BlockCrops;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 部分 Pam 作物在收获成功时仍返回 false。以世界里生长阶段的变化作为确认。 */
final class TendCropAction implements IExecutionStep {
    private final BlockPos3 pos;
    private final ItemStack held;
    private final Block expected;
    private final boolean harvest;
    private final ForgeDirection resinSide;
    private int elapsed, wait;
    private boolean walking;
    private CollectDropsAction drops;
    private String problem = "";

    TendCropAction(BlockPos3 pos, ItemStack held, Block expected) {
        this(pos, held, expected, null);
    }

    private TendCropAction(BlockPos3 pos, ItemStack held, Block expected, ForgeDirection resinSide) {
        this.pos = pos;
        this.held = held;
        this.expected = expected;
        this.harvest = held == null;
        this.resinSide = resinSide;
    }

    static TendCropAction tap(BlockPos3 pos, Block log, int meta) {
        return new TendCropAction(pos, null, log, ForgeDirection.getOrientation(meta));
    }

    // IC2 用水平面的编号表示有胶的孔，采过后编号加 6。再次点击干孔可能永久毁掉胶口。
    static boolean wet(World w, BlockPos3 pos) {
        var block = w.getBlock(pos.x, pos.y, pos.z);
        int meta = w.getBlockMetadata(pos.x, pos.y, pos.z);
        if (meta < 2 || meta > 5 || !"IC2:blockRubWood".equals(Block.blockRegistry.getNameForObject(block))) return false;
        var face = ForgeDirection.getOrientation(meta);
        // 被树叶或相邻树干封住的孔留到后续轮次，避免对遮挡方块使用木龙头。
        return w.isAirBlock(pos.x + face.offsetX, pos.y, pos.z + face.offsetZ);
    }

    static boolean mature(Block crop, int stage) {
        if (crop instanceof BlockCrops) return stage == 7;
        if (crop == Blocks.nether_wart) return stage == 3;
        // Natura 的大麦和棉花共用一个方块，只有第 8 阶段可以右键采棉。
        if (crop.getClass().getName().equals("mods.natura.blocks.crops.CropBlock")) return stage == 8;
        return crop.getClass().getName().equals("com.pam.harvestcraft.BlockPamFruit") && stage == 2;
    }

    @Override public Status tick(Minecraft mc) {
        if (drops != null) return drops.tick(mc);
        var world = mc.theWorld;
        var block = world.getBlock(pos.x, pos.y, pos.z);
        int meta = world.getBlockMetadata(pos.x, pos.y, pos.z);
        boolean ready = harvest && block == expected && (resinSide == null ? mature(block, meta) : meta == resinSide.ordinal());
        if (wait > 0) {
            if (++wait < 7) return Status.RUNNING;
            boolean collected = resinSide == null ? !ready && (block == expected || block == Blocks.air)
                    : block == expected && meta == resinSide.ordinal() + 6;
            if (harvest && collected) {
                // 胶口可比脚下高四格，树脂还会弹到几格外。以地面为中心找落地的物品。
                var ground = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
                drops = new CollectDropsAction(new BlockPos3(pos.x, ground.y, pos.z), resinSide == null ? 2 : 4);
                return Status.RUNNING;
            }
            if (!harvest && block == expected) return Status.DONE;
            if (wait < 40) return Status.RUNNING;
            return fail(zhEn("服务器未确认农田变化 ", "Farm change unconfirmed at ") + pos);
        }
        if (++elapsed > 300 || (harvest ? !ready : expected == Blocks.farmland
                ? block != Blocks.dirt && block != Blocks.grass : block != Blocks.air))
            return fail(zhEn("作物或土壤发生变化 ", "Crop or soil changed at ") + pos);
        var engine = NavigationEngine.get();
        var target = harvest || expected == Blocks.farmland ? pos : pos.down();
        var side = resinSide != null ? resinSide : harvest ? ForgeDirection.UNKNOWN : ForgeDirection.UP;
        var aim = side == ForgeDirection.UNKNOWN ? InputOverrideHandler.findReachableBlockHit(mc, target)
                : InputOverrideHandler.findReachableBlockSideHit(mc, target, side, false);
        if (aim == null) {
            if (!walking || !engine.isBusy()) {
                var stand = InputOverrideHandler.findBestLineOfSightStandPosForSide(mc, target, side, false, true);
                if (stand == null || walking) return fail(zhEn("无法接近农田 ", "Cannot reach farmland at ") + target);
                engine.setGoalAndPath(Goals.block(stand), false, false, false);
                walking = true;
            }
            return Status.RUNNING;
        }
        if (walking) {
            engine.cancel();
            walking = false;
        }
        var inv = mc.thePlayer.inventory;
        int slot = WorkSupplies.find(inv.mainInventory, stack -> resinSide != null
                ? WorkSupplies.RESIN.tool(stack) && !ToolSet1710.isBrokenOrNearBreaking(stack)
                : harvest ? stack == null : FieldMaterials.matches(stack, held));
        if (slot < 0) return fail(zhEn("缺少种植材料或空位", "Missing planting supplies or inventory space"));
        if (slot >= 9) {
            if (!HeadlessContainerHelper.swapMainInventoryToHotbar(mc, slot, 8))
                return fail(zhEn("无法切换快捷栏", "Cannot switch hotbar slot"));
            return Status.RUNNING;
        }
        if (!StorageAccessConfig.get().allowsFieldChange(target))
            return fail(zhEn("地块受保护 ", "Protected plot at ") + target);
        inv.currentItem = slot;
        mc.playerController.updateController();
        engine.input().rightClickBlockNow(mc, aim);
        wait = 1;
        return Status.RUNNING;
    }

    @Override public String getStatusText() {
        if (resinSide != null) return zhEn("采集树脂 ", "Tapping resin at ") + pos;
        return harvest ? zhEn("收获 ", "Harvesting ") + pos : expected == Blocks.farmland
                ? zhEn("耕地 ", "Tilling ") + pos : zhEn("播种 ", "Planting ") + pos;
    }
    private Status fail(String why) { problem = why; return Status.FAILED; }
    @Override public String getFailureReason() { return problem; }
    @Override public void cancel(Minecraft mc) { NavigationEngine.get().cancel(); }
}
