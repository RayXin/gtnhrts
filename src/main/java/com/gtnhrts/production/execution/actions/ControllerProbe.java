package com.gtnhrts.production.execution.actions;

import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.NativeGuiOpenAttempt;
import com.gtnhrts.world.GtMachineInspector;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.world.WorldStation;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;

/** 只读控制器的本轮同步结果，不触碰槽位和工作开关。 */
public final class ControllerProbe implements IExecutionStep {
    private final WorldStation station;
    private final TileEntity tile;
    private final WalkAndOpenAction visit;
    private final NativeGuiOpenAttempt<Container> attempt;
    private Container window;
    private long since;
    private int ticks;
    private Boolean formed;
    private String failure="";

    public static boolean allowed(Minecraft mc,WorldStation station) {
        if (station==null || station.type!=StationType.GT_MULTIBLOCK) return false;
        var p=station.pos;
        var world=mc.theWorld;
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        return StorageAccessConfig.get().isPublicStationPermitted(station,feet) && world.blockExists(p.x,p.y,p.z)
                && world.getTileEntity(p.x,p.y,p.z) instanceof IGregTechTileEntity gt
                && gt.getMetaTileID()==station.metaTileId && gt.getMetaTileEntity() instanceof MTEMultiBlockBase;
    }

    public ControllerProbe(Minecraft mc,WorldStation station) {
        if (!allowed(mc,station)) throw new IllegalArgumentException("请核对控制器、机器名单和仓室权限");
        this.station=station;
        var p=station.pos;
        tile=mc.theWorld.getTileEntity(p.x,p.y,p.z);
        attempt=new NativeGuiOpenAttempt<>((gui,c) -> c instanceof ModularContainer mui
                && mui.getGuiData() instanceof PosGuiData data && !(data instanceof gregtech.api.modularui2.CoverGuiData)
                && data.getTileEntity()==tile);
        visit=new WalkAndOpenAction(p,"检查控制器",null,attempt);
    }

    @Override public Status tick(Minecraft mc) {
        var p=station.pos;
        if (!allowed(mc,station) || tile.isInvalid() || mc.theWorld.getTileEntity(p.x,p.y,p.z)!=tile)
            return fail("控制器或访问权限已改变");
        if (window==null) {
            if (since==0) since=System.nanoTime();
            var state=visit.tick(mc);
            if (state==Status.FAILED) return fail(visit.getFailureReason());
            if (state!=Status.DONE) return Status.RUNNING;
            window=HeadlessContainerHelper.getOpenServerContainer(mc);
        }
        if (!attempt.accepted(window) || HeadlessContainerHelper.getOpenServerContainer(mc)!=window
                || HeadlessContainerHelper.isPlayerOwnedWindow(mc)) return fail("未收到指定控制器窗口");
        formed=GtMachineInspector.confirmedStructure(mc.theWorld,p,since);
        if (!Boolean.TRUE.equals(formed) && ++ticks<80) return Status.RUNNING;
        if (formed==null) return fail("未收到结构状态，停止投料");
        HeadlessContainerHelper.closeServerContainerSafely(mc);
        return formed?Status.DONE:fail("控制器报告结构未成形，请用 check_structure 检查");
    }

    public Boolean formed() { return formed; }
    private Status fail(String reason) { failure=reason; return Status.FAILED; }
    @Override public String getFailureReason() { return failure; }
    @Override public String getStatusText() { return Boolean.TRUE.equals(formed)?"控制器确认结构成形":"等待控制器同步"; }
    @Override public void cancel(Minecraft mc) {
        if (window==null) visit.cancel(mc);
        else if (attempt.accepted(window) && HeadlessContainerHelper.getOpenServerContainer(mc)==window)
            HeadlessContainerHelper.closeServerContainerSafely(mc);
    }
}
