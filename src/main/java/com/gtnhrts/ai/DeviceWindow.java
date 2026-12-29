package com.gtnhrts.ai;

import appeng.api.parts.IPartHost;
import appeng.container.AEBaseContainer;
import appeng.container.implementations.ContainerMEMonitorable;
import appeng.parts.reporting.AbstractPartTerminal;
import com.google.gson.JsonObject;
import com.gtnhrts.compat.UnifiedStorageBridge;
import com.gtnhrts.features.thaumcraft.Tc4ResearchAutoController;
import com.gtnhrts.features.bees.BeeBreedingAutoController;
import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.actions.ApproachFace;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.WalkAndOpenAction;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.Locale;

import static com.gtnhrts.ai.WorkshopTools.*;

/** 原生多页窗口由原模组同步。只保留本次打开的窗口和明确请求的下一页。 */
final class DeviceWindow {
    private static DeviceWindow owned;
    private final BlockPos3 pos;
    private final Object device;
    private final TileEntity tile;
    private final ApproachFace approach;
    private final String task;
    private int waiting;
    private boolean apiary;
    private Container window;
    private Class<? extends Container> next;

    private DeviceWindow(Minecraft mc,JsonObject args,String task) {
        this.task=task;
        pos=SceneTools.target(mc,args);
        tile=mc.theWorld.getTileEntity(pos.x,pos.y,pos.z);
        var face=ForgeDirection.valueOf(AiToolExecutor.getString(args,"face","UNKNOWN").toUpperCase(Locale.ROOT));
        if (tile instanceof IPartHost bus) {
            AbstractPartTerminal terminal=null;
            for (var side:ForgeDirection.VALID_DIRECTIONS) {
                if (face!=ForgeDirection.UNKNOWN && face!=side) continue;
                if (!(bus.getPart(side) instanceof AbstractPartTerminal candidate)) continue;
                if (terminal!=null) throw new IllegalArgumentException("请用 face 选择要操作的终端");
                terminal=candidate;
            }
            if (terminal==null) throw new IllegalArgumentException("此面没有 ME 终端");
            device=terminal;
            face=terminal.getSide();
        } else if (tile!=null && tile.getClass().getName().equals("thaumcraft.common.tiles.TileResearchTable")) {
            device=tile;
        } else if (tile!=null && BeeBreedingAutoController.findNearbyApiaries(mc.theWorld,pos,0).contains(pos)) {
            device=tile;
            apiary=true;
        } else throw new IllegalArgumentException("请指定 ME 终端、蜂箱或神秘研究台");
        approach=new ApproachFace(mc,pos,face);
        access(mc);
    }

    private void access(Minecraft mc) {
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var policy=StorageAccessConfig.get();
        if (device==tile?!policy.isStationPermitted(pos,feet):!policy.isStorageReadable(pos,feet))
            throw new IllegalArgumentException("设备不在允许使用的工作区内");
    }

    static String start(Minecraft mc,JsonObject args,String id,TaskReceipts tasks) {
        if (!HeadlessContainerHelper.canUsePlayerInventory(mc) || mc.currentScreen!=null || mc.thePlayer.isDead)
            return TaskReceipts.error("player","请先结束当前窗口操作").toString();
        var request=new DeviceWindow(mc,args,id);
        return tasks.begin(id,"open_device",args,request,row("ok",true,"action","open_device","pos",request.pos)).toString();
    }

    private void interact(Minecraft mc) {
        access(mc);
        var aim=approach.aim();
        if (tile instanceof IPartHost bus) {
            var part=bus.selectPart(aim.hit.hitVec.addVector(-pos.x,-pos.y,-pos.z));
            if (part==null || part.part!=device) throw new IllegalArgumentException("瞄准点没有命中所选 ME 终端");
        }
        var bag=mc.thePlayer.inventory;
        int before=bag.currentItem;
        int slot=WalkAndOpenAction.safeHotbarSlot(mc);
        if (slot<0) throw new IllegalArgumentException("请腾出一个能安全打开设备的快捷栏格");
        try {
            bag.currentItem=slot;
            mc.playerController.updateController();
            NavigationEngine.get().input().rightClickBlockNow(mc,aim);
        } finally {
            bag.currentItem=before;
            mc.playerController.updateController();
        }
    }

    void tick(Minecraft mc,TaskReceipts tasks) {
        try {
            if (!approach.unchanged(mc) || mc.thePlayer.isDead) throw new IllegalArgumentException("设备或玩家状态已变化");
            if (waiting==0) {
                if (mc.currentScreen!=null || !HeadlessContainerHelper.canUsePlayerInventory(mc))
                    throw new IllegalArgumentException("玩家已接管");
                var phase=approach.tick(mc);
                if (phase==IExecutionStep.Status.FAILED) throw new IllegalArgumentException(approach.getFailureReason());
                if (phase==IExecutionStep.Status.RUNNING) { tasks.update("running",approach.getStatusText(),""); return; }
                interact(mc);
                waiting++;
                tasks.update("running","等待设备窗口","");
                return;
            }
            if (++waiting>HeadlessContainerHelper.MACHINE_OPEN_TICKS) throw new IllegalArgumentException("设备窗口未同步，未再次点击");
            if (mc.currentScreen==null) return;
            var open=mc.thePlayer.openContainer;
            if (!(mc.currentScreen instanceof GuiContainer gui) || gui.inventorySlots!=open)
                throw new IllegalArgumentException("其他界面已打开");
            if (open.windowId<=0) return;
            if (apiary) {
                var hive=BeeBreedingAutoController.housing(open);
                if (hive==null || hive.tile()!=tile) throw new IllegalArgumentException("打开的蜂箱与目标不一致");
                if (!ChestWindowSync.received(open)) return;
                add(tasks.current(),"housing",FieldTools.housing(mc));
            } else if (device==tile ? !Tc4ResearchAutoController.get().showing(mc,tile) :
                    !(open instanceof ContainerMEMonitorable terminal) || terminal.getTarget()!=device ||
                            !pos.equals(UnifiedStorageBridge.openedTerminal(mc,open,null)))
                throw new IllegalArgumentException("已打开其他窗口，请核对设备");
            if (device==tile && !ChestWindowSync.received(open)) return;
            if (open instanceof ContainerMEMonitorable && !UnifiedStorageBridge.readAe2Snapshot(mc,open).available()) {
                tasks.update("running","等待 ME 终端库存和供电同步","");
                return;
            }
            window=open;
            owned=this;
            add(tasks.current(),"window",open.windowId,"type",open.getClass().getSimpleName(),"openedBy",task);
            tasks.finish(this,true,-1,"设备窗口已核实");
        } catch (RuntimeException | LinkageError failure) {
            approach.cancel(mc);
            tasks.finish(this,false,-1,failure instanceof IllegalArgumentException?failure.getMessage():"设备窗口无法核实");
        }
    }

    static void expect(Container from,Class<? extends Container> to) {
        if (owned!=null && owned.window==from) owned.next=to;
    }

    static void update(Minecraft mc) {
        if (owned==null) return;
        if (mc==null || mc.thePlayer==null || !(mc.currentScreen instanceof GuiContainer gui)
                || gui.inventorySlots!=mc.thePlayer.openContainer) { release(); return; }
        var open=gui.inventorySlots;
        if (open==owned.window) return;
        if (owned.next!=null && owned.next.isInstance(open) && open instanceof AEBaseContainer ae
                && ae.getTarget()==owned.device) {
            owned.window=open;
            owned.next=null;
        } else release();
    }

    static void release() { owned=null; }

    static String owner(Container window) { return owned!=null && owned.window==window ? owned.task : null; }

    static String close(Minecraft mc,JsonObject args) {
        update(mc);
        String task=args.get("openedBy").getAsString();
        if (owned==null || !task.equals(owned.task)) return AiToolExecutor.errJson("当前窗口不属于这次打开操作");
        if (mc.thePlayer.inventory.getItemStack()!=null || owned.next!=null)
            return AiToolExecutor.errJson("窗口仍在切换或光标持有物品");
        var before=owned.window;
        release();
        mc.thePlayer.closeScreen();
        return mc.thePlayer.openContainer!=before ? ok("closed",true) : AiToolExecutor.errJson("窗口关闭未确认");
    }
}
