package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.NativeGuiOpenAttempt;
import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.GtMachineInspector;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;

import static com.gtnhrts.production.execution.actions.CraftStationAction.unconfirmedReclaim;

/** 匠魂合成站把九宫格保存在方块内。只重读这张台子的完整窗口，不重发取物点击。 */
final class TinkersGridReadback {
    private final BlockPos3 pos;
    private final TileEntity tile;
    private final NativeGuiOpenAttempt<Container> request;
    private final WalkAndOpenAction open;
    private Container received;
    private int waitTicks;

    private TinkersGridReadback(WorldStation station, BlockPos3 next, TileEntity tile, Container previous) {
        pos = station.pos;
        this.tile = tile;
        request = new NativeGuiOpenAttempt<>((gui, window) -> window != previous && belongsTo(window, tile));
        open = new WalkAndOpenAction(pos, station.displayName, next, request);
    }

    static TinkersGridReadback start(Minecraft mc, WorldStation station, BlockPos3 next, Container previous) {
        if (station == null || HeadlessContainerHelper.isPlayerOwnedWindow(mc)
                || HeadlessContainerHelper.getOpenServerContainer(mc) != previous
                || mc.thePlayer.inventory.getItemStack() != null || ClickReceipts.live().unsettled()) return null;
        var pos = station.pos;
        TileEntity tile = mc.theWorld.getTileEntity(pos.x, pos.y, pos.z);
        if (tile == null || tile.isInvalid() || !belongsTo(previous, tile)) return null;
        HeadlessContainerHelper.closeServerContainerSafely(mc);
        if (HeadlessContainerHelper.isServerContainerOpen(mc)) throw unconfirmedReclaim();
        return new TinkersGridReadback(station, next, tile, previous);
    }

    private static boolean belongsTo(Container window, TileEntity tile) {
        if (window == null || !window.getClass().getName().equals("tconstruct.tools.inventory.CraftingStationContainer"))
            return false;
        try {
            var logic = GtMachineInspector.ReflectionCache.findField(window.getClass(), "logic");
            return logic != null && logic.get(window) == tile;
        } catch (IllegalAccessException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    Container tick(Minecraft mc) {
        Container current = HeadlessContainerHelper.getOpenServerContainer(mc);
        if (mc.thePlayer.inventory.getItemStack() != null || HeadlessContainerHelper.isPlayerOwnedWindow(mc)
                || tile.isInvalid() || mc.theWorld.getTileEntity(pos.x, pos.y, pos.z) != tile
                || current != null && !request.accepted(current)) throw unconfirmedReclaim();
        if (received == null) {
            switch (open.tick(mc)) {
                case RUNNING -> { return null; }
                case FAILED -> throw unconfirmedReclaim();
                case DONE -> {
                    current = HeadlessContainerHelper.getOpenServerContainer(mc);
                    if (!request.accepted(current)) throw unconfirmedReclaim();
                    received = current;
                }
            }
        }
        if (current != received) throw unconfirmedReclaim();
        // 空窗口刚构造时也有九个空格，必须等这次 S30 更新完所有槽位。
        if (ChestWindowSync.received(current)) return current;
        if (++waitTicks >= HeadlessContainerHelper.MACHINE_OPEN_TICKS) throw unconfirmedReclaim();
        return null;
    }

    void cancel(Minecraft mc) {
        if (!HeadlessContainerHelper.isServerContainerOpen(mc)) open.cancel(mc);
        else if (request.accepted(HeadlessContainerHelper.getOpenServerContainer(mc)))
            HeadlessContainerHelper.requestPlayerHandoff(mc);
    }

    String detail() {
        return received == null ? open.diagnosticDetail()
                : "window=" + received.windowId + " wait=" + waitTicks + " synced=" + ChestWindowSync.received(received);
    }
}
