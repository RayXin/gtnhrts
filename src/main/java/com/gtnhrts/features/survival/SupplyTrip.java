package com.gtnhrts.features.survival;

import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.FailureLog;
import com.gtnhrts.RtsConfig;
import com.gtnhrts.compat.tinkers.TinkersUpgrade;
import com.gtnhrts.features.mining.automation.MineProtection;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.navigation.world.ToolSet1710;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.StorageFetchAction;
import com.gtnhrts.production.execution.actions.TinkersCraftAction;
import com.gtnhrts.production.execution.actions.WarehouseAction;
import com.gtnhrts.production.execution.actions.StorageSearch;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import java.util.function.Predicate;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.features.survival.WorkSupplies.Need;

/** 回家、卸货、维修补给、返回原维度原落点。移动和容器操作互斥。 */
public final class SupplyTrip implements IExecutionStep {
    public interface PositionSync { int gtnhrts$positionsReceived(); }

    private enum Phase { PREPARE, HOME, SERVICE, BACK, FINISHED }

    private final WorkSupplies work;
    private final Predicate<ItemStack> required;
    private final int siteDimension;
    private final BlockPos3 site;
    private final String siteCommand;
    private boolean evacuate, triedCover, stayHome;
    private String retreatReason = zhEn("附近有敌对生物或生命值过低", "Hostiles or low health");
    private int minimumBlocks;
    private MineProtection cover;
    private int homeDimension, attempts, settle, elapsed, cooldown, repairs, fetches;
    private boolean sent, unloaded, commencing;
    private int positionsBefore;
    private Phase phase = Phase.HOME;
    private IExecutionStep step;
    private StorageSearch tools;
    private String text = zhEn("停下准备回家", "Stopping before returning home"), error = "";

    SupplyTrip(Minecraft mc, WorkSupplies work, Predicate<ItemStack> required, boolean evacuate) {
        this(mc, work, required, evacuate, mc.thePlayer.dimension, InputOverrideHandler.getPlayerFeet(mc.thePlayer),
                RtsConfig.backCommand);
    }

    private SupplyTrip(Minecraft mc, WorkSupplies work, Predicate<ItemStack> required, boolean evacuate,
                       int dimension, BlockPos3 site, String siteCommand) {
        this.work = work;
        this.required = required;
        this.evacuate = evacuate;
        siteDimension = dimension;
        this.site = site;
        this.siteCommand = siteCommand;
        NavigationEngine.get().cancel();
        NavigationEngine.get().input().stopAll(mc);
        mc.playerController.resetBlockRemoving();
    }

    static SupplyTrip retreat(Minecraft mc, String reason) {
        var trip = new SupplyTrip(mc, WorkSupplies.MINING, s -> false, true);
        trip.retreatReason = reason;
        return trip;
    }

    public static SupplyTrip visitHome(Minecraft mc, String name, int dimension, BlockPos3 site) {
        var trip = new SupplyTrip(mc, WorkSupplies.MINING, s -> false, false, dimension, site, "/home " + name);
        trip.phase = Phase.BACK;
        trip.text = zhEn("准备前往作业点 ", "Travelling to ") + name;
        return trip;
    }

    /** 从基地派单时先备好矿用物资。矿点的采掘等级在落地看到矿石后再核对。 */
    public static SupplyTrip departForMine(Minecraft mc, String name, int dimension, BlockPos3 site) {
        var trip = new SupplyTrip(mc, WorkSupplies.MINING, WorkSupplies.MINING::tool, false,
                dimension, site, "/home " + name);
        trip.phase = Phase.PREPARE;
        trip.homeDimension = mc.thePlayer.dimension;
        trip.text = zhEn("检查采矿物资", "Checking mining supplies");
        return trip;
    }

    public static SupplyTrip returnHome(Minecraft mc, boolean unload) {
        var trip = new SupplyTrip(mc, WorkSupplies.MINING, s -> false, false);
        trip.stayHome = true;
        trip.unloaded = !unload;
        return trip;
    }

    static SupplyTrip restockBlocks(Minecraft mc, Predicate<ItemStack> required, int count) {
        var trip = new SupplyTrip(mc, WorkSupplies.MINING, required, false);
        trip.minimumBlocks = count;
        return trip;
    }

    public void onMessage(String line) {
        if (!sent || phase != Phase.HOME && phase != Phase.BACK) return;
        if (TeleportRules.commencing(line)) commencing = true;
        int seconds = TeleportRules.delay(line);
        if (TeleportRules.denied(line) || seconds > 1800 || seconds > 0 && attempts >= 3)
            error = zhEn("传送被拒绝，请检查服务器规则", "Teleport denied. Check server rules");
        else if (seconds > 0) {
            cooldown = (seconds + 1) * 20;
            sent = false;
        }
    }

    @Override public Status tick(Minecraft mc) {
        if (!error.isEmpty()) return Status.FAILED;
        if (mc.thePlayer.isDead) return fail(zhEn("角色已死亡", "Player died"));
        if (phase == Phase.FINISHED) return Status.DONE;
        if (phase != Phase.SERVICE && phase != Phase.PREPARE) return teleport(mc);
        if (mc.thePlayer.dimension != homeDimension) return fail(zhEn("补给时维度改变", "Dimension changed during resupply"));
        if (step != null) {
            var state = step.tick(mc);
            text = step.getStatusText();
            if (state == Status.FAILED) return fail(step.getFailureReason());
            if (state == Status.DONE) {
                FailureLog.event(text);
                step = null;
            }
            return Status.RUNNING;
        }
        var bag = mc.thePlayer.inventory.mainInventory;
        if (!unloaded && (phase != Phase.PREPARE || ProductionInventory.freeSlots(mc) == 0)) {
            unloaded = true;
            step = new WarehouseAction(16, s -> work.cargo(bag, s));
            return Status.RUNNING;
        }
        if (stayHome) {
            phase = Phase.FINISHED;
            text = zhEn("已返回基地", "Returned home");
            return Status.DONE;
        }
        Need need = work.missing(bag, mc.thePlayer.getFoodStats().getFoodLevel(), required);
        if (need == null && WorkSupplies.blocks(bag) < minimumBlocks) need = Need.FILL;
        if (need == null) {
            phase = Phase.BACK;
            return Status.RUNNING;
        }
        if (need == Need.TOOL) {
            if (repair(mc, bag)) return Status.RUNNING;
            if (tools == null) tools = StorageSearch.forTool(required);
            if (fetch(mc, tools, 1)) return Status.RUNNING;
        } else if (need != Need.ROOM && fetch(mc, work.match(need, required), switch (need) {
            case FILL -> 48;
            case LIGHT -> 32;
            case FOOD -> 8;
            default -> 1;
        })) return Status.RUNNING;
        return fail(zhEn("已留在家中，缺少", "Staying at home. Missing ") + need.label());
    }

    private Status teleport(Minecraft mc) {
        var p = mc.thePlayer;
        NavigationEngine.get().input().stopAll(mc);
        boolean back = phase == Phase.BACK;
        if (!back && !sent && p.dimension != siteDimension)
            return fail(zhEn("传送前维度已改变", "Dimension changed before teleport"));
        if (!back && !triedCover && p.dimension == siteDimension && site.distSq(InputOverrideHandler.getPlayerFeet(p)) < 4) {
            var mob = FieldCare.hostile(mc);
            if (mob != null) {
                evacuate = triedCover = true;
                if (work == WorkSupplies.MINING) cover = MineProtection.barricade(mc, mob);
            }
        }
        if (cover != null) {
            if (p.dimension == siteDimension && site.distSq(InputOverrideHandler.getPlayerFeet(p)) < 4
                    && cover.tick(mc) == Status.RUNNING) {
                text = zhEn("封住通道，准备撤离", "Blocking the tunnel before retreat");
                return Status.RUNNING;
            }
            cover.cancel(mc);
            cover = null;
        }
        String command = back ? siteCommand : RtsConfig.homeCommand;
        if (!TeleportRules.valid(command)) return fail(zhEn("请检查传送指令", "Check teleport command"));
        if (!sent) {
            if (p.inventory.getItemStack() != null) return fail(zhEn("请先清空光标", "Clear the cursor first"));
            if (cooldown > 0) {
                text = zhEn("等待传送冷却 ", "Waiting for teleport cooldown ") + (cooldown-- + 19) / 20 + "s";
                return Status.RUNNING;
            }
            if (HeadlessContainerHelper.isServerContainerOpen(mc)) {
                HeadlessContainerHelper.closeServerContainerSafely(mc);
                if (++elapsed > 40) return fail(zhEn("容器未关闭", "Container still open"));
                return Status.RUNNING;
            }
            if (!HeadlessContainerHelper.canUsePlayerInventory(mc)) {
                text = zhEn("等待玩家完成操作", "Waiting for the player");
                return Status.RUNNING;
            }
            if (!p.onGround || p.isUsingItem() || Math.abs(p.motionX) + Math.abs(p.motionZ) > .045) {
                if (++elapsed > 120) return fail(zhEn("无法站稳传送", "Cannot stand still for teleport"));
                return Status.RUNNING;
            }
            attempts++;
            sent = true;
            commencing = false;
            positionsBefore = positions(mc);
            elapsed = settle = 0;
            text = back ? zhEn("等待返回作业点", "Returning to work site") : zhEn("等待回家", "Returning home");
            p.sendChatMessage(command);
            FailureLog.event(text + " " + InputOverrideHandler.getPlayerFeet(p));
            return Status.RUNNING;
        }
        var here = InputOverrideHandler.getPlayerFeet(p);
        boolean relocated = positions(mc) != positionsBefore;
        boolean arrived = back ? relocated && TeleportRules.returned(siteDimension, site, p.dimension, here)
                : siteDimension != p.dimension || relocated && (here.distSq(site) >= 9 || commencing);
        if (back && arrived && FieldCare.emergency(mc)) {
            phase = Phase.HOME;
            evacuate = true;
            sent = triedCover = false;
            attempts = elapsed = settle = 0;
            text = zhEn("返程落点有危险，立即撤回", "Unsafe return point. Retreating");
            FailureLog.event(text);
            return Status.RUNNING;
        }
        if (++elapsed > 600) return fail(zhEn("未确认传送落点，已停止", "Teleport destination unconfirmed. Stopped"));
        if (!arrived || !p.onGround || p.isInWater() || p.isBurning()
                || !mc.theWorld.blockExists(here.x, here.y, here.z)) {
            settle = 0;
            return Status.RUNNING;
        }
        if (++settle < 12) return Status.RUNNING;
        sent = false;
        attempts = elapsed = settle = 0;
        if (back) {
            phase = Phase.FINISHED;
            text = zhEn("已返回作业点 ", "Returned to work site ") + site;
            FailureLog.event(text);
            return Status.DONE;
        }
        if (evacuate) return fail(retreatReason + zhEn("，已撤回家中", ". Retreated home"));
        homeDimension = p.dimension;
        phase = Phase.SERVICE;
        FailureLog.event(zhEn("已回家 ", "Arrived home ") + here);
        return Status.RUNNING;
    }

    private static int positions(Minecraft mc) {
        return ((PositionSync) mc.getNetHandler()).gtnhrts$positionsReceived();
    }

    private boolean repair(Minecraft mc, ItemStack[] bag) {
        if (repairs >= 24) return false;
        int slot = WorkSupplies.find(bag, s -> required.test(s) && s.hasTagCompound()
                && s.getTagCompound().hasKey("InfiTool") && ToolSet1710.isBrokenOrNearBreaking(s));
        if (slot < 0) return false;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var station = StationRegistry.get().getStationsSortedByDistance(feet).stream()
                .filter(s -> s.type == StationType.TIC_TOOL_STATION || s.type == StationType.TIC_TOOL_FORGE)
                .filter(s -> s.pos.distSq(feet) <= 256 && StorageAccessConfig.get().isPublicStationPermitted(s, feet))
                .findFirst().orElse(null);
        if (station == null) return false;
        for (ItemStack material : ProductionInventory.slots(bag)) {
            var preview = TinkersUpgrade.repair(bag[slot], slot, material);
            if (preview == null) continue;
            step = TinkersCraftAction.repair(station, preview);
            repairs++;
            return true;
        }
        return fetch(mc, s -> TinkersUpgrade.repair(bag[slot], slot, s) != null, 1);
    }

    private boolean fetch(Minecraft mc, Predicate<ItemStack> accepts, int amount) {
        return fetch(mc, new StorageSearch(accepts, null), amount);
    }

    private boolean fetch(Minecraft mc, StorageSearch search, int amount) {
        if (fetches >= 32) return false;
        step = phase == Phase.PREPARE ? search.inWorkspace(mc, amount)
                : search.nearby(mc, InputOverrideHandler.getPlayerFeet(mc.thePlayer), amount);
        if (step == null) return false;
        fetches++;
        return true;
    }

    static StorageFetchAction fetchNearby(Minecraft mc, Predicate<ItemStack> accepts, int amount) {
        return new StorageSearch(accepts, null).nearby(mc, InputOverrideHandler.getPlayerFeet(mc.thePlayer), amount);
    }

    private Status fail(String why) { error = why; return Status.FAILED; }
    @Override public String getStatusText() { return text; }
    @Override public String getFailureReason() { return error; }
    @Override public void cancel(Minecraft mc) {
        if (cover != null) cover.cancel(mc);
        if (step != null) step.cancel(mc);
    }
}
