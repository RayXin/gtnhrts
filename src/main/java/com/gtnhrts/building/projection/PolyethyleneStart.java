package com.gtnhrts.building.projection;

import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.WalkAndOpenAction;
import com.gtnhrts.production.execution.actions.WrenchConnectAction;
import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.execution.gui.FluidGuiHelper;
import com.gtnhrts.production.execution.gui.GuiClickDriver;
import com.gtnhrts.production.execution.gui.MachineBattery;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.StorageAccessConfig;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.recipe.RecipeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 只给刚刚建成的这两台设备投料一次。压缩机自动输出空气单元，试产结束后产物留在反应釜。 */
final class PolyethyleneStart implements IExecutionStep {
    private enum Phase { REACTOR, COMPRESSOR, OUTPUT }
    private final GhostProjection compressor, reactor;
    private final Map<GhostProjection, TileEntity> installed = new IdentityHashMap<>();
    private final int batches, target;
    private Phase phase = Phase.REACTOR;
    private WalkAndOpenAction walk;
    private Container window;
    private GuiClickDriver clicks;
    private MachineBattery battery;
    private Slot source;
    private int before, delay, wait, produced, moved, portion;
    private boolean checked, powered, poured;
    private String error = "";

    PolyethyleneStart(List<GhostProjection> blocks, int batches) {
        compressor = blocks.get(0);
        reactor = blocks.get(1);
        this.batches = batches;
        target = batches * 144;
    }

    void installed(GhostProjection block, World world) {
        if (block == compressor || block == reactor)
            installed.put(block, world.getTileEntity(block.pos.x, block.pos.y, block.pos.z));
    }

    List<GoalRunner.Supply> supplies() {
        return List.of(
                new GoalRunner.Supply(zhEn("GT 扳手", "GT wrench"),
                        stack -> WrenchConnectAction.matchesTool(stack, false), stack -> WrenchConnectAction.matchesTool(stack, false), 1),
                new GoalRunner.Supply(zhEn("已充电的 LV 电池", "Charged LV battery"),
                        stack -> MachineBattery.compatible(stack, 1), this::enoughPower, 2),
                new GoalRunner.Supply(zhEn("乙烯单元，至少 ", "Ethylene cell with at least ") + target + " mB",
                        this::ethylene, this::ethylene, 1),
                new GoalRunner.Supply(zhEn("空单元", "Empty cell"), this::cells, null, batches));
    }

    private boolean enoughPower(ItemStack stack) {
        return MachineBattery.charged(stack, 1, requiredPower());
    }

    private int requiredPower() {
        // 反应釜每批 160 tick × 30 EU，另留出机器内部储能和放电损耗。
        return 1000 + batches * 6000;
    }

    private boolean ownMachine(World world, GhostProjection block, String map) {
        var p = block.pos;
        var access = StorageAccessConfig.get();
        var tile = installed.get(block);
        return tile instanceof IGregTechTileEntity gt && !tile.isInvalid() && world.getTileEntity(p.x, p.y, p.z) == tile
                && gt.getMetaTileID() == block.itemKey.meta && gt.getMetaTileEntity() instanceof MTEBasicMachine machine
                && machine.mTier == 1 && machine.getRecipeMap() == RecipeMap.ALL_RECIPE_MAPS.get(map)
                && machine.mMainFacing == block.getDesiredFacing() && gt.getFrontFacing() == block.setup.outputFacing
                && access.machineRule(p) == StorageAccessConfig.MachineRule.BLACKLIST && !access.isManuallyBlocked(p);
    }

    @Override public Status tick(Minecraft mc) {
        if (!ownMachine(mc.theWorld, compressor, "gt.recipe.compressor")
                || !ownMachine(mc.theWorld, reactor, "gt.recipe.chemicalreactor"))
            return fail(zhEn("请核对新产线的位置、朝向和专用设置", "Check position, facing and reservation of the new line"));
        if (delay > 0) { delay--; return Status.RUNNING; }
        if (!checked) {
            int batteries = 0;
            boolean ethylene = false;
            int cells = 0;
            for (ItemStack stack : ProductionInventory.slots(mc.thePlayer.inventory.mainInventory)) {
                if (stack == null) continue;
                if (enoughPower(stack)) batteries++;
                if (ethylene(stack)) ethylene = true;
                if (cells(stack)) cells += stack.stackSize;
            }
            if (batteries < 2 || !ethylene || cells < batches)
                return fail(zhEn("请准备两枚带电 LV 电池、空单元和一罐乙烯，至少需要 ",
                        "Requires two charged LV batteries, empty cells and one container of ethylene with at least ") + target + " mB");
            checked = true;
        }
        var block = phase == Phase.COMPRESSOR ? compressor : reactor;
        if (walk == null) {
            walk = WalkAndOpenAction.blueprintMachine(block.pos, block.itemKey.displayName);
            clicks = new GuiClickDriver();
            battery = new MachineBattery();
        }
        if (window == null) {
            var status = walk.tick(mc);
            if (status == Status.FAILED) return fail(walk.getFailureReason());
            if (status != Status.DONE) return status;
            window = HeadlessContainerHelper.getOpenServerContainer(mc);
        }
        if (window == null || window != HeadlessContainerHelper.getOpenServerContainer(mc)
                || HeadlessContainerHelper.isPlayerOwnedWindow(mc))
            return fail(zhEn("机器窗口已变化，请核对投料", "Machine window changed. Check inputs"));
        var tile = installed.get(block);
        try {
            BlueprintMachineConfig.applyGui(tile, window, block.setup, true);
        } catch (IllegalStateException e) {
            return fail(e.getMessage());
        }
        if (phase == Phase.OUTPUT) return monitor(mc);
        var slots = ContainerSlotAdapter.inspect(window, null, tile);
        if (!powered) {
            if (slots.machineInputSlots.stream().anyMatch(Slot::getHasStack)
                    || slots.machineOutputSlots.stream().anyMatch(Slot::getHasStack)
                    || FluidGuiHelper.findAnyNonEmptyInputTank(window) != null
                    || FluidGuiHelper.findSingleblockOutputTankWith(window, null) != null)
                return fail(zhEn("新机器中已有原料或成品，请检查", "Check existing contents of the new machine"));
            var result = battery.install(mc, window, slots, clicks, 1, requiredPower());
            if (result == Status.FAILED) return fail(battery.error());
            if (result != Status.DONE) return result;
            powered = true;
        }
        if (!clicks.isIdle()) { clicks.tick(mc); return Status.RUNNING; }
        if (++wait > 100) return fail(zhEn("未确认投料结果，请核对机器", "Check materials in the machine"));
        return phase == Phase.REACTOR ? fuel(mc, slots) : compress(mc, slots);
    }

    private boolean ethylene(ItemStack stack) {
        if (stack == null || stack.stackSize != 1) return false;
        var fluid = ItemKeyAdapter.getContainedFluid(stack);
        return fluid != null && fluid.getFluid() != null && "ethylene".equals(fluid.getFluid().getName())
                && fluid.amount >= target && fluid.amount <= 1000;
    }

    private boolean cells(ItemStack stack) {
        return stack != null && stack.stackSize > 0 && stack.getItemDamage() == 0
                && "IC2:itemCellEmpty".equals(ItemKeyAdapter.getCachedRegistryId(stack.getItem()));
    }

    private Status fuel(Minecraft mc, ContainerSlotAdapter slots) {
        if (source == null) {
            source = slots.playerSlots.stream().filter(s -> ethylene(s.getStack()) && s.canTakeStack(mc.thePlayer))
                    .findFirst().orElse(null);
            if (source == null) return fail(zhEn("缺少乙烯单元", "Missing ethylene cell"));
            clicks.enqueueLeftClick(window, source.slotNumber);
            return Status.RUNNING;
        }
        var tank = FluidGuiHelper.findInputTankFor(window, "ethylene");
        var cursor = mc.thePlayer.inventory.getItemStack();
        if (!poured) {
            if (!ethylene(cursor) || !FluidGuiHelper.canPourFrom(tank, cursor, "ethylene")) return Status.RUNNING;
            poured = FluidGuiHelper.clickFluidSlot(tank, false);
            if (!poured) return fail(zhEn("请检查反应釜的乙烯入口", "Check reactor ethylene input"));
            return Status.RUNNING;
        }
        if (FluidGuiHelper.getFluidAmountInTank(tank, "ethylene") < target || ethylene(cursor)) return Status.RUNNING;
        if (!clicks.ensureCursorEmpty(mc, window)) return Status.RUNNING;
        return next(mc, Phase.COMPRESSOR);
    }

    private Status compress(Minecraft mc, ContainerSlotAdapter slots) {
        if (source == null) {
            source = slots.playerSlots.stream().filter(s -> cells(s.getStack()) && s.canTakeStack(mc.thePlayer))
                    .findFirst().orElse(null);
            if (source == null) return fail(zhEn("缺少空单元", "Missing empty cells"));
            var input = slots.machineInputSlots.stream().filter(s -> (!s.getHasStack() || cells(s.getStack())) && s.isItemValid(source.getStack()))
                    .findFirst().orElse(null);
            if (input == null) return fail(zhEn("请检查压缩机输入槽", "Check compressor input"));
            before = source.getStack().stackSize;
            portion = Math.min(before, batches - moved);
            clicks.enqueueMoveExact(window, source, input, portion);
            return Status.RUNNING;
        }
        if (wait < 6 || mc.thePlayer.inventory.getItemStack() != null
                || before - (source.getHasStack() ? source.getStack().stackSize : 0) != portion) return Status.RUNNING;
        moved += portion;
        if (moved < batches) {
            source = null;
            wait = 0;
            return Status.RUNNING;
        }
        return next(mc, Phase.OUTPUT);
    }

    private Status next(Minecraft mc, Phase next) {
        HeadlessContainerHelper.closeServerContainerSafely(mc);
        window = null;
        walk = null;
        source = null;
        powered = false;
        wait = 0;
        delay = 6;
        phase = next;
        return Status.RUNNING;
    }

    private Status monitor(Minecraft mc) {
        var tank = FluidGuiHelper.findSingleblockOutputTankWith(window, "molten.plastic");
        produced = FluidGuiHelper.getFluidAmountInTank(tank, "molten.plastic");
        if (produced >= target) {
            HeadlessContainerHelper.closeServerContainerSafely(mc);
            return Status.DONE;
        }
        if (++wait > 20 * (35 + batches * 23))
            return fail(zhEn("请检查电量和压缩空气供应，聚乙烯产量 ", "Check power and air cells. Polyethylene output ") + produced + " mB");
        return Status.RUNNING;
    }

    @Override public String getStatusText() {
        return switch (phase) {
            case REACTOR -> zhEn("给新反应釜装电池、注入乙烯", "Powering and filling the new reactor");
            case COMPRESSOR -> zhEn("给新压缩机供电、放入空单元", "Powering and loading the new compressor");
            case OUTPUT -> zhEn("熔融聚乙烯 ", "Molten polyethylene ") + produced + "/" + target + " mB";
        };
    }

    private Status fail(String reason) { error = reason; return Status.FAILED; }
    @Override public String getFailureReason() { return error; }
    @Override public void cancel(Minecraft mc) {
        if (clicks != null) clicks.clear();
        if (walk != null) walk.cancel(mc);
        if (mc != null && mc.thePlayer != null && window != null && window == HeadlessContainerHelper.getOpenServerContainer(mc)
                && !HeadlessContainerHelper.isPlayerOwnedWindow(mc)) HeadlessContainerHelper.closeServerContainerSafely(mc);
    }
}
