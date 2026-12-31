package com.gtnhrts.production.execution;

import com.gtnhrts.interaction.window.HeadlessContainerHelper;
import com.gtnhrts.interaction.window.NativeGuiOpenAttempt;
import com.gtnhrts.production.execution.actions.CraftStationAction;
import com.gtnhrts.production.execution.actions.WalkAndOpenAction;
import com.gtnhrts.interaction.window.ChestWindowSync;
import com.gtnhrts.interaction.click.ClickReceipts;
import com.gtnhrts.production.recipe.IngredientSpec;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.RecipeStep;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tconstruct.tools.inventory.CraftingStationContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.gtnhrts.production.execution.actions.IExecutionStep.Status.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CraftStationReadbackTest {
    private final Minecraft mc = mock(Minecraft.class);
    private final TileEntity tile = mock(TileEntity.class);
    private final Item item = new Item() {{ setHasSubtypes(true); }};
    private final ItemStack file = new ItemStack(item, 1, 18), hammer = new ItemStack(item, 1, 12);
    private final ItemStack material = new ItemStack(item, 1, 1), shovel = new ItemStack(item, 1, 2);
    private final List<Integer> cleanup = new ArrayList<>();
    private int crafts, opens, syncWait;
    private short transaction;

    enum Scenario {
        NORMAL, STALE, CLEARS_AFTER_DELAY, LATE_DEPOSIT, PLAYER_TAKES_OVER, UNCONFIRMED, OTHER_WINDOW_TYPE,
        WRONG_TABLE, MISSING_SYNC, STILL_DUPLICATED, OTHER_SLOT_CHANGED, BAG_MOVED, CURSOR_OCCUPIED, CANCEL
    }

    @ParameterizedTest
    @EnumSource(value = Scenario.class, names = {"STALE", "LATE_DEPOSIT"})
    void aConfirmedFileInBothPlacesIsReadBackBeforeCollectingTheHammer(Scenario scenario) {
        runCraft(scenario);
        assertEquals(1, opens);
        assertTrue(syncWait >= 4);
        assertCompletedOnce();
    }

    @Test void cancelDuringSyncKeepsTheWindowWithThePlayerAndStopsAllClicks() {
        runCraft(Scenario.CANCEL);
        assertEquals(1, opens);
        assertEquals(1, crafts);
        assertEquals(List.of(1, 17), cleanup);
        assertTrue(HeadlessContainerHelper.isPlayerOwnedWindow(mc));
        verify(mc.thePlayer, times(1)).closeScreen();
    }

    @ParameterizedTest
    @EnumSource(value = Scenario.class, names = {"NORMAL", "CLEARS_AFTER_DELAY"})
    void normalAndBrieflyDelayedSlotUpdatesDoNotReopenTheTable(Scenario scenario) {
        runCraft(scenario);
        assertEquals(0, opens);
        verify(mc.thePlayer, never()).closeScreen();
        assertCompletedOnce();
    }

    private void assertCompletedOnce() {
        assertEquals(1, crafts);
        assertEquals(List.of(1, 17, 3, 18), cleanup);
        assertTrue(shovel.isItemEqual(mc.thePlayer.inventory.mainInventory[15]));
        assertTrue(file.isItemEqual(mc.thePlayer.inventory.mainInventory[16]));
        assertTrue(hammer.isItemEqual(mc.thePlayer.inventory.mainInventory[17]));
        assertNull(mc.thePlayer.inventory.getItemStack());
    }

    @ParameterizedTest
    @EnumSource(value = Scenario.class, names = {"PLAYER_TAKES_OVER", "UNCONFIRMED", "OTHER_WINDOW_TYPE"})
    void onlyAnOwnedPersistentWindowAndConfirmedDepositAllowClosing(Scenario scenario) {
        assertThrows(ClickReceipts.Hold.class, () -> runCraft(scenario));
        verify(mc.thePlayer, never()).closeScreen();
        assertEquals(0, opens);
        assertEquals(List.of(1, 17), cleanup);
    }

    @ParameterizedTest
    @EnumSource(value = Scenario.class, names = {"WRONG_TABLE", "MISSING_SYNC", "STILL_DUPLICATED",
            "OTHER_SLOT_CHANGED", "BAG_MOVED", "CURSOR_OCCUPIED"})
    void aConflictingReadbackNeverClicksAgain(Scenario scenario) {
        assertThrows(ClickReceipts.Hold.class, () -> runCraft(scenario));
        assertEquals(1, opens);
        assertEquals(1, crafts);
        assertEquals(List.of(1, 17), cleanup);
        if (scenario == Scenario.CURSOR_OCCUPIED) assertSame(material, mc.thePlayer.inventory.getItemStack());
    }

    private void runCraft(Scenario scenario) {
        mc.theWorld = mock(WorldClient.class);
        when(mc.theWorld.getTileEntity(1, 64, 3)).thenReturn(tile);
        mc.thePlayer = mock(EntityClientPlayerMP.class);
        var bag = mc.thePlayer.inventory = new InventoryPlayer(mc.thePlayer);
        for (int i = 9; i < 15; i++) bag.mainInventory[i] = new ItemStack(item, 64, 4);
        bag.mainInventory[15] = material.copy();
        bag.mainInventory[16] = file.copy();
        bag.mainInventory[17] = hammer.copy();
        mc.thePlayer.openContainer = scenario == Scenario.OTHER_WINDOW_TYPE
                ? new CraftingStationContainer(mc.thePlayer, tile, 66) {}
                : new CraftingStationContainer(mc.thePlayer, tile, 66);
        doAnswer(call -> mc.thePlayer.openContainer = mc.thePlayer.inventoryContainer).when(mc.thePlayer).closeScreen();
        var link = mock(NetHandlerPlayClient.class);
        when(mc.getNetHandler()).thenReturn(link);
        var receipts = ClickReceipts.live();
        mc.playerController = mock(PlayerControllerMP.class);
        when(mc.playerController.windowClick(anyInt(), anyInt(), anyInt(), anyInt(), same(mc.thePlayer)))
                .thenAnswer(call -> {
                    var window = mc.thePlayer.openContainer;
                    int n = call.getArgument(1), button = call.getArgument(2), mode = call.getArgument(3);
                    receipts.sent(link, window.windowId, n, button, mode, ++transaction);
                    if (n == 0) {
                        assertEquals(1, mode);
                        crafts++;
                        window.getSlot(2).putStack(null);
                        window.getSlot(0).putStack(null);
                        bag.mainInventory[15] = shovel.copy();
                        return shovel.copy();
                    }
                    if (crafts > 0) cleanup.add(n);
                    return window.slotClick(n, button, mode, mc.thePlayer);
                });

        var input = ItemKeyAdapter.fromStack(material);
        var pattern = List.of(IngredientSpec.tool(List.of(ItemKeyAdapter.fromStack(file)), "file"),
                IngredientSpec.consumed(input, 1), IngredientSpec.tool(List.of(ItemKeyAdapter.fromStack(hammer)), "hammer"));
        var grid = new ArrayList<>(pattern);
        while (grid.size() < 9) grid.add(null);
        var recipe = new RecipeStep("shovel", RecipeStep.Kind.CRAFTING_3X3, "vanilla:crafting_table", 0, -1, 1,
                pattern, grid, true, ItemKeyAdapter.fromStack(shovel), 1, List.of());
        var station = WorldStation.craftingStation(new BlockPos3(1, 64, 3), "Table");
        var stage = new ProductionPlan.PlannedStage(0, recipe, station, 1, 1, Map.of(input, 1), List.of());
        var craft = new CraftStationAction(stage, true, true);
        try (var ignored = mockConstruction(WalkAndOpenAction.class, (step, context) ->
                when(step.tick(mc)).thenAnswer(call -> {
                    assertEquals(station.pos, context.arguments().get(0));
                    assertEquals(1, ++opens);
                    @SuppressWarnings("unchecked")
                    var attempt = (NativeGuiOpenAttempt<Container>) context.arguments().get(3);
                    assertNull(mc.thePlayer.openContainer);
                    var fresh = new CraftingStationContainer(mc.thePlayer,
                            scenario == Scenario.WRONG_TABLE ? mock(TileEntity.class) : tile, 67);
                    attempt.beginUse();
                    attempt.endUse();
                    attempt.observe("CraftingStation", fresh, false);
                    mc.thePlayer.openContainer = fresh;
                    return DONE;
                }))) {
            var status = RUNNING;
            int depositWait = 0;
            for (int tick = 0; tick < 200 && status == RUNNING; tick++) {
                var open = mc.thePlayer.openContainer;
                if (scenario == Scenario.CANCEL && open != null && open.windowId == 67) {
                    assertNull(craft.resumeAfterPause());
                    craft.cancel(mc);
                    return;
                }
                if (open != null && open.windowId == 67 && ++syncWait == 4) {
                    open.getSlot(3).putStack(hammer.copy());
                    switch (scenario) {
                        case STILL_DUPLICATED -> open.getSlot(1).putStack(file.copy());
                        case OTHER_SLOT_CHANGED -> open.getSlot(3).putStack(material.copy());
                        case BAG_MOVED -> {
                            bag.mainInventory[20] = bag.mainInventory[16];
                            bag.mainInventory[16] = null;
                        }
                        case CURSOR_OCCUPIED -> bag.setItemStack(material);
                    }
                    if (scenario != Scenario.MISSING_SYNC)
                        ChestWindowSync.applied(open, 67, open.inventorySlots.size());
                }
                if (scenario == Scenario.CLEARS_AFTER_DELAY && cleanup.size() == 2 && ++syncWait == 3)
                    open.getSlot(1).putStack(null);
                if (scenario == Scenario.LATE_DEPOSIT && cleanup.size() == 2 && ++depositWait == 12)
                    bag.mainInventory[16] = file.copy();
                if (open != null && open.getSlot(2).getHasStack() && material.isItemEqual(open.getSlot(2).getStack()))
                    open.getSlot(0).putStack(shovel.copy());
                short start = transaction;
                ClickReceipts.enterDispatch();
                status = craft.tick(mc);
                ClickReceipts.leaveDispatch();
                if (transaction == start) continue;
                if (scenario != Scenario.UNCONFIRMED || cleanup.size() != 2) {
                    for (short id = (short) (start + 1); id <= transaction; id++) receipts.confirmed(link, open.windowId, id, true);
                    assertEquals(ClickReceipts.Outcome.CONFIRMED, receipts.poll(link, open, open.windowId));
                }
                receipts.reset();
                // 服务器接受回收，背包已经收到锉刀，旧合成站随后又显示了它。
                if (cleanup.size() == 2 && scenario != Scenario.NORMAL) {
                    open.getSlot(1).putStack(file.copy());
                    if (scenario == Scenario.LATE_DEPOSIT) bag.mainInventory[16] = null;
                    if (scenario == Scenario.PLAYER_TAKES_OVER) HeadlessContainerHelper.requestPlayerHandoff(mc);
                }
            }
            assertEquals(DONE, status, craft.diagnosticDetail());
            assertEquals(1, craft.confirmedOutput());
            assertTrue(craft.canHandOff(mc));
        } finally {
            ClickReceipts.leaveDispatch();
            receipts.reset();
        }
    }
}
