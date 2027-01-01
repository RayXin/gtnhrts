package com.gtnhrts.production.execution;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhrts.ai.AiAgentController;
import com.gtnhrts.ai.AiLocalApiServer;
import com.gtnhrts.ai.AiToolExecutor;
import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.ai.Harness;
import com.gtnhrts.interaction.click.ClickReceipts;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.StationRegistry;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.registry.GameData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 仅用本测试创建的回环端口。以真实的背包 slotClick 和交易回执驱动本地 CLI。 */
class HarnessIntegrationTest {
    @Test void topUpReusesAssembledTinkersToolWithoutRequestingMoreStock() {
        var mc=mock(Minecraft.class);
        mc.theWorld=mock(WorldClient.class);
        var player=mc.thePlayer=mock(EntityClientPlayerMP.class);
        player.inventory=new InventoryPlayer(player);
        player.openContainer=player.inventoryContainer=mock(Container.class);
        when(player.getHealth()).thenReturn(20f);
        var tool=new Item();
        var used=new ItemStack(tool,1,7);
        var parts=new NBTTagCompound();
        parts.setInteger("Head",2);
        parts.setInteger("Handle",1);
        used.setTagCompound(new NBTTagCompound());
        used.getTagCompound().setTag("InfiTool",parts);
        player.inventory.mainInventory[10]=used;
        var stock=mock(StationRegistry.class);
        try (var games=mockStatic(Minecraft.class); var stations=mockStatic(StationRegistry.class);
             var loader=mockStatic(cpw.mods.fml.common.Loader.class);
             var data=mockStatic(GameData.class,RETURNS_DEEP_STUBS)) {
            games.when(Minecraft::getMinecraft).thenReturn(mc);
            stations.when(StationRegistry::get).thenReturn(stock);
            var items=GameData.getItemRegistry();
            when(items.getObject("TConstruct:pickaxe")).thenReturn(tool);
            when(items.getNameForObject(tool)).thenReturn("TConstruct:pickaxe");
            var key=ItemKeyAdapter.fromStack(used);
            assertEquals("TConstruct:pickaxe#tic=2,1",key.registryId);
            when(stock.collectPlayerInventoryStock(player)).thenReturn(Map.of(key,1));
            var request=new JsonParser().parse("{name:'ensure_item',id:'tool-1',arguments:{registryId:'TConstruct:pickaxe',count:1}}").getAsJsonObject();
            var initial=AiToolExecutor.executeOnClientThread("harness",request);
            assertTrue(initial.contains("started"),initial);
            GoalRunner.tick(mc);
            var result=new JsonParser().parse(AiToolExecutor.executeOnClientThread("harness",request)).getAsJsonObject();
            assertEquals("completed",result.get("phase").getAsString(),result.toString());
            assertEquals(1,result.get("held").getAsInt());
            verify(stock,never()).scanAroundPlayer();
            assertNull(TaskManager.get().harnessOwner());
            assertSame(used,player.inventory.mainInventory[10]);
        } finally {
            GoalRunner.cancel();
            Harness.disconnected();
        }
    }

    @ParameterizedTest @ValueSource(strings={"normal","missing","refused","takeover","disconnect"})
    @EnabledIfEnvironmentVariable(named="GTNH_TEST_NODE", matches=".+")
    void splitAndReplayThroughCli(String modeName) throws Exception {
        var mc=mock(Minecraft.class);
        mc.theWorld=mock(WorldClient.class);
        mc.gameSettings=mock(net.minecraft.client.settings.GameSettings.class);
        mc.thePlayer=mock(EntityClientPlayerMP.class);
        when(mc.thePlayer.getHealth()).thenReturn(20f);
        var player=mc.thePlayer;
        when(player.getFoodStats()).thenReturn(new net.minecraft.util.FoodStats());
        var inv=player.inventory=new InventoryPlayer(player);
        inv.mainInventory[11]=new ItemStack(new Item(),6,0);
        String registry=ItemKeyAdapter.getCachedRegistryId(inv.mainInventory[11].getItem());
        var window=player.openContainer=player.inventoryContainer=new Container() {
            { for (int i=35;i>=0;i--) addSlotToContainer(new Slot(inv,i,0,0)); }
            @Override public boolean canInteractWith(EntityPlayer player) { return true; }
        };
        var link=mock(NetHandlerPlayClient.class);
        when(mc.getNetHandler()).thenReturn(link);
        var receipts=ClickReceipts.live();
        var clicks=new AtomicInteger();
        mc.playerController=mock(PlayerControllerMP.class);
        when(mc.playerController.windowClick(eq(0),anyInt(),anyInt(),anyInt(),same(player))).thenAnswer(call->{
            int n=call.getArgument(1), b=call.getArgument(2), mode=call.getArgument(3);
            var stack=window.slotClick(n,b,mode,player);
            short action=(short)clicks.incrementAndGet();
            receipts.sent(link,0,n,b,mode,action);
            if (!(modeName.equals("missing") && action==4 || modeName.equals("refused") && action==3))
                receipts.confirmed(link,0,action,true);
            return stack;
        });
        var controller=AiAgentController.get();
        var server=new AiLocalApiServer(new AiLocalApiServer.Backend() {
            public String getModVersion() { return "offline"; }
            public boolean isInWorld() { return true; }
            public String executeTool(String name,JsonObject args) { return controller.executeToolOnClientThread(name,args); }
            public JsonObject handleChat(String message) { throw new AssertionError(); }
        });
        server.start(0,"offline-test");
        var cmd=new ProcessBuilder(System.getenv("GTNH_TEST_NODE"),"plugins/dsh-gtnhrts/cli.js","run");
        cmd.environment().put("GTNH_RTS_PORT",Integer.toString(server.getBoundPort()));
        cmd.environment().put("GTNH_RTS_TOKEN","offline-test");
        var child=cmd.redirectErrorStream(true).start();
        try (var games=mockStatic(Minecraft.class)) {
            games.when(Minecraft::getMinecraft).thenReturn(mc);
            var move="{\"name\":\"move_stack\",\"id\":\"split-1\",\"arguments\":{\"from\":11,\"to\":12,\"count\":2,\"registryId\":\""
                    +registry+"\"},\"waitSeconds\":5}";
            if (!modeName.equals("normal")) move=move.replace("split-1","split-"+modeName);
            try (var input=child.getOutputStream()) {
                input.write(("["+move+","+move+",{\"name\":\"observe\",\"arguments\":{\"view\":\"bag\"}}]").getBytes(StandardCharsets.UTF_8));
            }
            var end=new TickEvent.ClientTickEvent(TickEvent.Phase.END);
            var manager=TaskManager.get();
            boolean interrupted=false;
            for (int i=0;i<800 && child.isAlive();i++) {
                controller.onClientTick(end);
                if (manager.harnessOwner()!=null) {
                    if (!interrupted && clicks.get()==1 && (modeName.equals("takeover") || modeName.equals("disconnect"))) {
                        interrupted=true;
                        if (modeName.equals("takeover")) manager.takeOverHarness(mc);
                        else {
                            Harness.disconnected();
                            manager.stopAll(false);
                        }
                        continue;
                    }
                    if (!interrupted && (modeName.equals("missing") && clicks.get()==4 || modeName.equals("refused") && clicks.get()==3)) {
                        interrupted=true;
                        if (modeName.equals("refused")) {
                            receipts.confirmed(link,0,(short)3,false);
                            // 第 2 件被退回，S30 和光标包只承认已有 1 件落入目标格。
                            inv.mainInventory[12].stackSize=1;
                            inv.getItemStack().stackSize=5;
                        }
                        receipts.windowApplied(link,window,0);
                        receipts.cursorApplied(link,window);
                    }
                    var state=receipts.poll(link,window,0);
                    if (state==ClickReceipts.Outcome.UNKNOWN) {
                        assertEquals("missing",modeName);
                        manager.onClientTick(new TickEvent.ClientTickEvent(TickEvent.Phase.START));
                        assertNull(manager.harnessOwner());
                        continue;
                    }
                    if (state==ClickReceipts.Outcome.REJECTED) {
                        assertTrue(manager.recoverHeldItem(mc,receipts,"refused"));
                        continue;
                    }
                    if (state!=ClickReceipts.Outcome.PENDING) {
                        assertTrue(state==ClickReceipts.Outcome.NOT_SENT || state==ClickReceipts.Outcome.CONFIRMED || state==ClickReceipts.Outcome.RESYNCED);
                        receipts.reset();
                        ClickReceipts.enterDispatch();
                        try { manager.tickOperation(mc); }
                        finally { ClickReceipts.leaveDispatch(); }
                    }
                }
                Thread.sleep(10);
            }
            assertTrue(child.waitFor(1, TimeUnit.SECONDS));
            String output=new String(child.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
            System.out.println(output);
            var results=new JsonParser().parse(output).getAsJsonObject().getAsJsonArray("results");
            if (modeName.equals("missing")) {
                // 整窗和光标同步不能替代最后一笔交易回执，重复请求不得再次搬运。
                assertEquals(1,child.exitValue(),output);
                assertEquals(1,results.size(),output);
                assertEquals("interrupted",results.get(0).getAsJsonObject().get("code").getAsString(),output);
                assertEquals(4,inv.mainInventory[11].stackSize);
                assertEquals(2,inv.mainInventory[12].stackSize);
                assertNull(inv.getItemStack());
                assertEquals(4,clicks.get());
                return;
            }
            if (modeName.equals("refused")) {
                assertEquals(1,child.exitValue(),output);
                assertEquals(1,results.size());
                assertEquals("partial",results.get(0).getAsJsonObject().get("phase").getAsString());
                assertEquals(1,results.get(0).getAsJsonObject().get("received").getAsInt());
                assertEquals(5,inv.mainInventory[11].stackSize);
                assertEquals(1,inv.mainInventory[12].stackSize);
                assertNull(inv.getItemStack());
                assertEquals(4,clicks.get());
                return;
            }
            if (modeName.equals("takeover") || modeName.equals("disconnect")) {
                assertEquals(1,results.size());
                assertEquals(modeName.equals("takeover")?"stopped":"disconnected",results.get(0).getAsJsonObject().get("code").getAsString());
                assertNull(inv.mainInventory[12]);
                assertEquals(1,clicks.get());
                return;
            }
            assertEquals(0,child.exitValue(),output);
            assertEquals(3,results.size());
            assertEquals("completed",results.get(0).getAsJsonObject().get("phase").getAsString());
            assertEquals(2,results.get(0).getAsJsonObject().get("received").getAsInt());
            assertEquals(results.get(0),results.get(1));
            assertEquals(4,inv.mainInventory[11].stackSize);
            assertEquals(2,inv.mainInventory[12].stackSize);
            assertNull(inv.getItemStack());
            assertEquals(4,clicks.get());

            // 同一套背包，回到 6 件的起点，用逐步工具调用取得相同证据。
            inv.mainInventory[11].stackSize=6;
            inv.mainInventory[12]=null;
            var request=new JsonParser().parse(move).getAsJsonObject();
            var start=controller.executeToolOnClientThread("move_stack",request.getAsJsonObject("arguments"));
            assertTrue(new JsonParser().parse(start).getAsJsonObject().get("started").getAsBoolean());
            for (int i=0;i<80 && manager.harnessOwner()!=null;i++) {
                assertNotEquals(ClickReceipts.Outcome.UNKNOWN,receipts.poll(link,window,0));
                receipts.reset();
                ClickReceipts.enterDispatch();
                try { manager.tickOperation(mc); }
                finally { ClickReceipts.leaveDispatch(); }
            }
            assertNull(manager.harnessOwner());
            var status=controller.executeToolOnClientThread("get_status",new JsonObject());
            assertTrue(new JsonParser().parse(status).getAsJsonObject().has("autoActive"),status);
            var read=controller.executeToolOnClientThread("observe",new JsonParser().parse("{view:'bag'}").getAsJsonObject());
            assertEquals(results.get(2),new JsonParser().parse(read));
            assertEquals(4,inv.mainInventory[11].stackSize);
            assertEquals(2,inv.mainInventory[12].stackSize);
            assertEquals(8,clicks.get());
            assertNull(inv.getItemStack());
            String stepwise=start+status+read;
            String receipt=results.get(0).toString();
            assertTrue(receipt.length()<stepwise.length());
            System.out.printf("stepwise chars=%d bytes=%d rounds=3 status=%d; wait chars=%d bytes=%d rounds=1%n",
                    stepwise.codePointCount(0,stepwise.length()),stepwise.getBytes(StandardCharsets.UTF_8).length,status.length(),
                    receipt.codePointCount(0,receipt.length()),receipt.getBytes(StandardCharsets.UTF_8).length);
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor();
            receipts.reset();
            Harness.disconnected();
            server.stop();
        }
    }
}
