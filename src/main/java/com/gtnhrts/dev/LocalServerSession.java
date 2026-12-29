package com.gtnhrts.dev;

import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.io.File;

/** 独立测试实例通过主菜单的 Forge 连接流程进入本机测试服。 */
public final class LocalServerSession {
    private final ServerData server;
    private final File stop;
    private boolean joined;
    private int ticks;

    private LocalServerSession(int port) {
        server = new ServerData("Harness", "127.0.0.1:" + port, false);
        stop = new File(Minecraft.getMinecraft().mcDataDir, "gtnhrts-e2e.stop");
    }

    static void start(String value) {
        int port;
        try { port = Integer.parseInt(value.trim()); }
        catch (NumberFormatException invalid) { return; }
        if (port > 0 && port <= 65535)
            FMLCommonHandler.instance().bus().register(new LocalServerSession(port));
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ++ticks % 20 != 0) return;
        var mc = Minecraft.getMinecraft();
        if (mc.theWorld!=null && (mc.func_147104_D()==null || !server.serverIP.equals(mc.func_147104_D().serverIP))) return;
        if (stop.delete()) {
            if (mc.theWorld != null) mc.theWorld.sendQuittingDisconnectingPacket();
            mc.shutdown();
        } else if (mc.currentScreen instanceof net.minecraft.client.gui.inventory.GuiContainer
                && new File(mc.mcDataDir,"gtnhrts-e2e.takeover").delete()) {
            com.gtnhrts.ai.Harness.manualWindowInput();
        } else if (mc.theWorld!=null && mc.thePlayer!=null && mc.currentScreen instanceof net.minecraft.client.gui.GuiGameOver
                && mc.thePlayer.getHealth()<=0 && new File(mc.mcDataDir,"gtnhrts-e2e.respawn").delete()) {
            mc.thePlayer.respawnPlayer();
            mc.displayGuiScreen(null);
        } else if (mc.theWorld==null && mc.currentScreen!=null
                && (!joined || new File(mc.mcDataDir,"gtnhrts-e2e.reconnect").delete())) {
            joined = true;
            var handler = FMLClientHandler.instance();
            // Forge 1.7.10 通常在打开多人游戏界面时初始化服务器列表和握手状态。
            handler.setupServerList();
            handler.connectToServer(mc.currentScreen, server);
        }
    }
}
