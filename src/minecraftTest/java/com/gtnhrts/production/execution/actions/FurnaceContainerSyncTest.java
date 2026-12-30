package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.execution.gui.GuiClickDriver;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ContainerFurnace;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityFurnace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FurnaceContainerSyncTest {
    @ParameterizedTest @CsvSource({"19,7", "64,3", "7,7", "10,6", "32,1"})
    void ignitionGetsOneFuelDepositAndLeavesNoCursorStack(int available, int needed) {
        var mc = mock(Minecraft.class);
        var player = mc.thePlayer = mock(EntityClientPlayerMP.class);
        var bag = player.inventory = new InventoryPlayer(player);
        var furnace = new TileEntityFurnace();
        furnace.setInventorySlotContents(0, new ItemStack(new Item(), 22));
        var window = new ContainerFurnace(bag, furnace);
        player.openContainer = window;
        window.windowId = 5;
        var station = WorldStation.vanillaFurnace(new BlockPos3(5, 64, 5));
        var slots = ContainerSlotAdapter.inspect(window, station, furnace);
        var source = slots.playerSlots.get(0);
        var fuel = new Item();
        source.putStack(new ItemStack(fuel, available));
        mc.playerController = mock(PlayerControllerMP.class);
        when(mc.playerController.windowClick(eq(5), anyInt(), anyInt(), eq(0), same(player))).thenAnswer(call ->
                window.slotClick(call.getArgument(1), call.getArgument(2), 0, player));
        var clicks = new GuiClickDriver();
        for (int i = 0; i < 2 && !slots.fuelSlot.getHasStack(); i++) {
            var move = FurnaceWindow.read(slots, furnace, false).nextFuelMove(slots, player, source, needed);
            clicks.enqueueMoveExact(window, move.source(), move.target(), move.amount());
            for (int t = 0; t < 100 && !clicks.isIdle(); t++) clicks.tick(mc);
            assertTrue(clicks.isIdle());
            assertNull(bag.getItemStack());
        }
        assertEquals(needed, slots.fuelSlot.getStack().stackSize);
        assertEquals(available - needed, slots.playerSlots.stream().filter(s -> s.getHasStack())
                .mapToInt(s -> s.getStack().stackSize).sum());
        assertEquals(available - needed, source.getHasStack() ? source.getStack().stackSize : 0);
        verify(mc.playerController, times(1)).windowClick(eq(5), eq(1), anyInt(), eq(0), same(player));
    }

    @Test
    void noEmptyBagSlotUsesOneIgniterOrAnExistingExactStack() {
        var player = mock(EntityClientPlayerMP.class);
        var bag = player.inventory = new InventoryPlayer(player);
        var furnace = new TileEntityFurnace();
        furnace.setInventorySlotContents(0, new ItemStack(new Item(), 22));
        var window = new ContainerFurnace(bag, furnace);
        var slots = ContainerSlotAdapter.inspect(window, WorldStation.vanillaFurnace(new BlockPos3(5, 64, 5)), furnace);
        var coal = new Item();
        for (var slot : slots.playerSlots) slot.putStack(new ItemStack(coal, 64));
        var source = slots.playerSlots.get(0);
        var unlit = FurnaceWindow.read(slots, furnace, false);
        assertEquals(new FurnaceWindow.FuelMove(source, slots.fuelSlot, 1),
                unlit.nextFuelMove(slots, player, source, 3));
        var exact = slots.playerSlots.get(12);
        exact.putStack(new ItemStack(coal, 3));
        assertEquals(new FurnaceWindow.FuelMove(exact, slots.fuelSlot, 3),
                unlit.nextFuelMove(slots, player, source, 3));
    }

    @Test
    void actualWindowInventoryAndProgressOverrideStaleWorldTile() {
        TileEntityFurnace stale = new TileEntityFurnace();
        stale.furnaceBurnTime = 500;
        TileEntityFurnace opened = new TileEntityFurnace();
        opened.setInventorySlotContents(0, new ItemStack(new Item(), 2));
        ContainerFurnace window = new ContainerFurnace(new InventoryPlayer(null), opened);
        WorldStation station = WorldStation.vanillaFurnace(new BlockPos3(5, 64, 5));
        ContainerSlotAdapter slots = ContainerSlotAdapter.inspect(window, station, stale);
        FurnaceWindow unlit = FurnaceWindow.read(slots, stale, false);
        assertEquals(2, unlit.inputs());
        assertTrue(unlit.needsFuel());
        assertEquals(400, unlit.fuelDeficit(2, 200, 0));

        window.updateProgressBar(0, 100);
        window.updateProgressBar(1, 300);
        FurnaceWindow lit = FurnaceWindow.read(slots, stale, false);
        assertTrue(lit.cooking());
        assertEquals(0, lit.fuelDeficit(2, 200, 0));
        opened.setInventorySlotContents(0, null);
        assertFalse(FurnaceWindow.read(slots, stale, true).cooking());
    }
}
