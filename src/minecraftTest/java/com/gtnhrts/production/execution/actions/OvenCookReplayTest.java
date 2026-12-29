package com.gtnhrts.production.execution.actions;

import com.gtnhrts.compat.Kitchen;
import com.gtnhrts.production.execution.NativeGuiOpenAttempt;
import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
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
import net.minecraft.tileentity.TileEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OvenCookReplayTest {
    @Test void onlyKnownKitchenWindowsAndSlotsAreAddressable() {
        String prefix="net.blay09.mods.cookingforblockheads.";
        assertEquals("fridge",Kitchen.kind(prefix+"tile.TileFridge"));
        assertEquals("rack",Kitchen.kind(prefix+"tile.TileToolRack"));
        assertFalse(Kitchen.storage(Kitchen.kind(prefix+"tile.TileOven")));
        assertEquals("input",Kitchen.role(prefix+"container.slot.SlotOvenInput"));
        assertEquals("unknown",Kitchen.role("other.container.slot.SlotOvenInput"));
        assertEquals("",Kitchen.kind("other.TileFridge"));
        assertEquals(0,HandAction.rackHalf(2,.75,.25));
        assertEquals(1,HandAction.rackHalf(3,.75,.25));
        assertEquals(0,HandAction.rackHalf(4,.75,.25));
        assertEquals(1,HandAction.rackHalf(5,.75,.25));
    }

    @ParameterizedTest @ValueSource(strings={"cooked","occupied","wrong","unsynced"})
    void ovenMovesOneIngredientThroughTheWorkSlot(String mode) {
        var mc=mock(Minecraft.class);
        var player=mc.thePlayer=mock(EntityClientPlayerMP.class);
        var bag=player.inventory=new InventoryPlayer(player);
        var oven=new InventoryBasic("oven",false,5);
        var window=new ContainerChest(bag,oven) {
            { for (int i=0;i<5;i++) addSlotToContainer(new net.minecraft.inventory.Slot(oven,i,0,0)); }
        };
        player.openContainer=window;
        window.windowId=17;
        var pos=new BlockPos3(0,65,0);
        var tile=mock(TileEntity.class);
        var world=mc.theWorld=mock(WorldClient.class);
        when(world.blockExists(0,65,0)).thenReturn(true);
        when(world.getTileEntity(0,65,0)).thenReturn(tile);
        var raw=new Item();
        var fuel=new Item();
        var cooked=new ItemStack(new Item(),1,0);
        bag.mainInventory[10]=new ItemStack(raw,3,0);
        bag.mainInventory[12]=new ItemStack(fuel,2,0);
        if (mode.equals("occupied")) oven.setInventorySlotContents(2,cooked.copy());
        var access=mock(StorageAccessConfig.class);
        when(access.allowsDirectTarget(world,pos)).thenReturn(true);
        when(access.isStorageReadable(eq(pos),any())).thenReturn(true);
        when(access.isStorageWritable(eq(pos),any())).thenReturn(true);
        var stock=mock(StationRegistry.class);
        var key=ItemKey.of("test:ingredient");
        when(stock.collectAvailableStock(player)).thenReturn(Map.of(key,5));
        var receipts=ClickReceipts.live();
        var link=mock(NetHandlerPlayClient.class);
        when(mc.getNetHandler()).thenReturn(link);
        var clicks=new AtomicInteger();
        mc.playerController=mock(PlayerControllerMP.class);
        when(mc.playerController.windowClick(eq(17),anyInt(),anyInt(),anyInt(),same(player))).thenAnswer(call->{
            int index=call.getArgument(1), button=call.getArgument(2), kind=call.getArgument(3);
            var result=window.slotClick(index,button,kind,player);
            short id=(short)clicks.incrementAndGet();
            receipts.sent(link,17,index,button,kind,id);
            receipts.confirmed(link,17,id,true);
            return result;
        });
        receipts.reset();
        try (var games=mockStatic(Minecraft.class); var loading=mockStatic(Loader.class);
             var registry=mockStatic(StationRegistry.class); var permissions=mockStatic(StorageAccessConfig.class);
             var kitchen=mockStatic(Kitchen.class); var keys=mockStatic(ItemKeyAdapter.class);
             var visit=mockConstruction(WalkAndOpenAction.class,(v,c)->when(v.tick(mc)).thenReturn(IExecutionStep.Status.DONE));
             var attempt=mockConstruction(NativeGuiOpenAttempt.class,(v,c)->when(v.accepted(window)).thenReturn(true))) {
            games.when(Minecraft::getMinecraft).thenReturn(mc);
            permissions.when(StorageAccessConfig::get).thenReturn(access);
            registry.when(StationRegistry::get).thenReturn(stock);
            kitchen.when(()->Kitchen.position(tile)).thenReturn(pos);
            kitchen.when(()->Kitchen.matches(tile,window)).thenReturn(true);
            kitchen.when(()->Kitchen.result(eq(tile),any())).thenReturn(cooked);
            for (var slot:window.inventorySlots) if (slot.inventory==oven)
                kitchen.when(()->Kitchen.role(slot)).thenReturn(List.of("input","fuel","result","cooking","tool").get(slot.getSlotIndex()));
            keys.when(()->ItemKeyAdapter.fromStack(any())).thenReturn(key);
            var action=new OvenCookAction(mc,tile,10,12);
            var status=IExecutionStep.Status.RUNNING;
            int batches=0;
            for (int tick=0;tick<200 && status==IExecutionStep.Status.RUNNING;tick++) {
                if (tick==6 && !mode.equals("unsynced")) ChestWindowSync.applied(window,17,window.inventorySlots.size());
                var state=receipts.poll(link,window,17);
                assertTrue(state==ClickReceipts.Outcome.NOT_SENT || state==ClickReceipts.Outcome.CONFIRMED);
                receipts.reset();
                ClickReceipts.enterDispatch();
                try { status=action.tick(mc); } finally { ClickReceipts.leaveDispatch(); }
                if (oven.getStackInSlot(0)!=null) {
                    oven.setInventorySlotContents(3,oven.getStackInSlot(0));
                    oven.setInventorySlotContents(0,null);
                    batches++;
                }
                if (oven.getStackInSlot(1)!=null && oven.getStackInSlot(3)!=null) {
                    oven.setInventorySlotContents(1,null);
                    oven.setInventorySlotContents(3,null);
                    oven.setInventorySlotContents(2,mode.equals("wrong")?new ItemStack(new Item()):cooked.copy());
                }
            }
            if (mode.equals("unsynced") || mode.equals("occupied")) {
                assertEquals(0,clicks.get());
                assertEquals(IExecutionStep.Status.FAILED,status);
                return;
            }
            assertEquals(1,batches,action.getFailureReason());
            assertEquals(2,bag.mainInventory[10].stackSize);
            assertEquals(1,bag.mainInventory[12].stackSize);
            assertNull(bag.getItemStack());
            if (mode.equals("wrong")) {
                assertEquals(IExecutionStep.Status.FAILED,status);
                assertNotNull(oven.getStackInSlot(2));
                assertEquals(0,action.received());
            } else {
                assertEquals(IExecutionStep.Status.DONE,status,action.getFailureReason());
                assertEquals(1,action.received());
                assertNull(oven.getStackInSlot(2));
            }
        } finally { receipts.reset(); }
    }
}
