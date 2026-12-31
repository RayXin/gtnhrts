package com.gtnhrts.production.execution.actions;

import com.gtnhrts.interaction.click.ClickReceipts;
import com.gtnhrts.production.recipe.IngredientSpec;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.RecipeStep;
import com.gtnhrts.ui.planner.RtsDummyContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.gtnhrts.production.execution.actions.IExecutionStep.Status.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InventoryToolCraftTest {
    @Test void confirmedSawReturnCompletesOneBatchOfButtons() {
        craftButtons(0, 3200, 1);
    }

    @Test void oneTickLateToolUpdateDoesNotLeaveTheSawInTwoSlots() {
        craftButtons(1, 3600, 1);
    }

    @Test void toolUpdateAfterMultipleTicksDoesNotRequireManuallyClearingTheGrid() {
        craftButtons(4, 3600, 5);
    }

    @Test void wearOnlyChangesOnceDespiteSlowAcknowledgement() {
        craftButtons(0, 3600, 5);
    }

    @Test void conflictingSlotsDuringToolReturnStillRequireReconciliation() {
        assertThrows(ClickReceipts.Hold.class, () -> craftButtons(7, 3600, 5));
    }

    private void craftButtons(int echoTicks, long damage, int latency) {
        var mc = mock(Minecraft.class);
        var player = mc.thePlayer = mock(EntityClientPlayerMP.class);
        mc.theWorld = mock(WorldClient.class);
        var bag = player.inventory = new InventoryPlayer(player);
        var grid = new ContainerPlayer(bag, false, player) {
            @Override public void onCraftMatrixChanged(IInventory inventory) {}
        };
        player.inventoryContainer = grid;
        player.openContainer = new RtsDummyContainer();
        var saw = new ItemStack(new CraftStationReceiptTest.HammerItem() {
            @Override public boolean doesContainerItemLeaveCraftingGrid(ItemStack stack) { return false; }
        }, 1, 10);
        var stats = new NBTTagCompound();
        stats.setString("PrimaryMaterial", "Iron");
        stats.setLong("MaxDamage", 64000);
        stats.setLong("Damage", 3200);
        saw.setTagCompound(new NBTTagCompound());
        saw.getTagCompound().setTag("GT.ToolStats", stats);
        var item = new Item() {{ setHasSubtypes(true); }};
        var plate = new ItemStack(item, 2, 70);
        var buttons = new ItemStack(item, 2, 77);
        bag.mainInventory[9] = new ItemStack(item, 1, 1);
        bag.mainInventory[10] = new ItemStack(item, 1, 2);
        bag.mainInventory[11] = saw;
        bag.mainInventory[16] = plate;
        var tool = IngredientSpec.tool(List.of(ItemKeyAdapter.fromStack(saw)), "Saw");
        var material = IngredientSpec.consumed(ItemKeyAdapter.fromStack(plate), 1);
        var recipe = new RecipeStep("buttons", RecipeStep.Kind.CRAFTING_2X2, "vanilla:crafting_table", 0, -1, 1,
                List.of(tool, material), List.of(tool, material), false, ItemKeyAdapter.fromStack(buttons), 2, List.of());
        var order = new CraftStationAction(new ProductionPlan.PlannedStage(0, recipe, null, 1, 2, Map.of(), List.of()));
        var receipts = ClickReceipts.live();
        var clicks = new ArrayList<Integer>();
        mc.playerController = mock(PlayerControllerMP.class);
        when(mc.playerController.windowClick(eq(0), anyInt(), anyInt(), anyInt(), same(player))).thenAnswer(call -> {
            int slot = call.getArgument(1), button = call.getArgument(2), mode = call.getArgument(3);
            assertSame(grid, player.openContainer);
            clicks.add(slot);
            ItemStack result;
            if (slot == 0) {
                assertEquals(1, mode);
                result = grid.getSlot(0).decrStackSize(2);
                grid.getSlot(2).decrStackSize(1);
                grid.getSlot(1).getStack().getTagCompound().getCompoundTag("GT.ToolStats").setLong("Damage", damage);
                bag.mainInventory[32] = result.copy();
            } else {
                result = grid.slotClick(slot, button, mode, player);
            }
            receipts.sent(null, 0, slot, button, mode, (short) clicks.size());
            return result;
        });
        ClickReceipts.enterDispatch();
        try {
            var state = RUNNING;
            int updateAt = -1;
            ItemStack toolUpdate = null;
            int pending = 0, confirmed = 0;
            for (int tick = 0; tick < 120 && state == RUNNING; tick++) {
                player.ticksExisted++;
                if (tick == updateAt) grid.putStackInSlot(1, toolUpdate);
                if (receipts.unsettled()) {
                    if (++pending < latency) continue;
                    pending = 0;
                    while (confirmed < clicks.size()) receipts.confirmed(null, 0, (short) ++confirmed, true);
                    assertEquals(ClickReceipts.Outcome.CONFIRMED, receipts.poll(null, grid, 0), clicks.toString());
                    receipts.reset();
                    if (clicks.get(clicks.size() - 1) == 0 && echoTicks > 0) {
                        toolUpdate = grid.getSlot(1).getStack().copy();
                        updateAt = tick + echoTicks;
                    }
                }
                if (grid.getSlot(1).getHasStack() && grid.getSlot(2).getHasStack())
                    grid.getSlot(0).putStack(buttons.copy());
                state = order.tick(mc);
            }
            assertEquals(DONE, state, order.getFailureReason() + " " + order.diagnosticDetail() + clicks);
            assertEquals(List.of(11, 1, 16, 2, 0, 1, 11), clicks);
            assertNull(bag.getItemStack());
            assertFalse(grid.getSlot(1).getHasStack());
            assertEquals(damage, bag.mainInventory[11].getTagCompound().getCompoundTag("GT.ToolStats").getLong("Damage"));
            assertEquals(1, bag.mainInventory[16].stackSize);
            assertEquals(2, order.confirmedOutput());
        } finally {
            ClickReceipts.leaveDispatch();
            receipts.reset();
        }
    }
}
