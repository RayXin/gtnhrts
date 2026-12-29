package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.MaterialReserves;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import cpw.mods.fml.common.Loader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityChest;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TransferReplayTest {
    private static ItemStack tool(Item item,int material,int damage) {
        var stack=new ItemStack(item,1,damage);
        var parts=new NBTTagCompound();
        parts.setInteger("Head",material);
        parts.setInteger("Handle",1);
        stack.setTagCompound(new NBTTagCompound());
        stack.getTagCompound().setTag("InfiTool",parts);
        return stack;
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void transferMatchesActualWearAndPartsAndHonoursPartReservation(boolean protectedTool,@TempDir Path dir) {
        var mc=mock(Minecraft.class);
        var player=mc.thePlayer=mock(EntityClientPlayerMP.class);
        var bag=player.inventory=new InventoryPlayer(player);
        var chest=new InventoryBasic("tools",false,9);
        var window=new ContainerChest(bag,chest);
        player.openContainer=window;
        window.windowId=22;
        var item=new Item();
        var wanted=tool(item,3,7);
        var key=ItemKeyAdapter.fromStack(wanted);
        assertTrue(key.registryId.endsWith("#tic=3,1"));
        var physical=ItemKey.of(ItemKeyAdapter.getCachedRegistryId(item),7);
        chest.setInventorySlotContents(0,tool(item,2,7));
        chest.setInventorySlotContents(1,tool(item,3,9));
        chest.setInventorySlotContents(2,wanted.copy());
        var pos=new BlockPos3(4,65,3);
        var tile=mock(TileEntityChest.class);
        var world=mc.theWorld=mock(WorldClient.class);
        when(world.blockExists(4,65,3)).thenReturn(true);
        when(world.getTileEntity(4,65,3)).thenReturn(tile);
        var access=mock(StorageAccessConfig.class);
        when(access.allowsFieldChange(pos)).thenReturn(true);
        when(access.isStorageReadable(eq(pos),any(),any())).thenReturn(true);
        var stock=mock(StationRegistry.class);
        when(stock.recordInspectedInventory(pos,window)).thenReturn(true);
        when(stock.collectAvailableStock(player)).thenReturn(Map.of(key,2));
        var reserves=MaterialReserves.get();
        reserves.useWorld(dir.resolve("reserved.json").toFile());
        var receipts=ClickReceipts.live();
        var link=mock(NetHandlerPlayClient.class);
        when(mc.getNetHandler()).thenReturn(link);
        var clicks=new AtomicInteger();
        mc.playerController=mock(PlayerControllerMP.class);
        when(mc.playerController.windowClick(eq(22),anyInt(),anyInt(),anyInt(),same(player))).thenAnswer(call->{
            int index=call.getArgument(1),button=call.getArgument(2),kind=call.getArgument(3);
            var result=window.slotClick(index,button,kind,player);
            short id=(short)clicks.incrementAndGet();
            receipts.sent(link,22,index,button,kind,id);
            receipts.confirmed(link,22,id,true);
            return result;
        });
        receipts.reset();
        try (var games=mockStatic(Minecraft.class); var loading=mockStatic(Loader.class);
             var registry=mockStatic(StationRegistry.class); var permissions=mockStatic(StorageAccessConfig.class);
             var visit=mockConstruction(WalkAndOpenAction.class,(v,c)->when(v.tick(mc)).thenReturn(IExecutionStep.Status.DONE))) {
            games.when(Minecraft::getMinecraft).thenReturn(mc);
            permissions.when(StorageAccessConfig::get).thenReturn(access);
            registry.when(StationRegistry::get).thenReturn(stock);
            assertTrue(reserves.lock(key,protectedTool?2:1));
            var action=new TransferAction(mc,pos,physical,wanted.getTagCompound().toString(),1,false);
            var status=IExecutionStep.Status.RUNNING;
            ChestWindowSync.applied(window,22,window.inventorySlots.size());
            for (int i=0;i<60 && status==IExecutionStep.Status.RUNNING;i++) {
                var state=receipts.poll(link,window,22);
                assertTrue(state==ClickReceipts.Outcome.NOT_SENT || state==ClickReceipts.Outcome.CONFIRMED);
                receipts.reset();
                ClickReceipts.enterDispatch();
                try { status=action.tick(mc); } finally { ClickReceipts.leaveDispatch(); }
            }
            assertEquals(protectedTool?IExecutionStep.Status.FAILED:IExecutionStep.Status.DONE,status,action.getFailureReason());
            assertEquals(protectedTool?0:1,action.received());
            assertEquals(protectedTool?0:2,clicks.get());
            assertEquals(protectedTool?0:1,Arrays.stream(bag.mainInventory).filter(s->ItemStack.areItemStacksEqual(s,wanted)).count());
            assertNotNull(chest.getStackInSlot(0));
            assertNotNull(chest.getStackInSlot(1));
            assertEquals(protectedTool,chest.getStackInSlot(2)!=null);
            assertNull(bag.getItemStack());
        } finally {
            reserves.useWorld(null);
            receipts.reset();
        }
    }
}
