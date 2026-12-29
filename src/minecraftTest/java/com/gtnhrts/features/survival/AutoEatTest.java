package com.gtnhrts.features.survival;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.client.AutoInputGuard;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.inventory.Container;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.FoodStats;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AutoEatTest {
    @Test void noTaskNoTakeoverAndPlayerSelectionWinsDuringWork() {
        var mc = mock(Minecraft.class);
        mc.thePlayer = mock(EntityClientPlayerMP.class);
        mc.playerController = mock(PlayerControllerMP.class);
        mc.gameSettings = mock(GameSettings.class);
        mc.gameSettings.keyBindsHotbar = new net.minecraft.client.settings.KeyBinding[9];
        var player = mc.thePlayer;
        var bag = player.inventory = new InventoryPlayer(player);
        player.openContainer = player.inventoryContainer = mock(Container.class);
        player.capabilities = new PlayerCapabilities();
        player.onGround = true;
        var food = new FoodStats();
        food.setFoodLevel(5);
        when(player.getFoodStats()).thenReturn(food);
        var axe = new Item();
        bag.mainInventory[4] = new ItemStack(axe);
        bag.currentItem = 1;
        var eat = AutoEat.get();
        boolean enabled = RtsConfig.autoEat;
        try (var ids = mockStatic(ItemKeyAdapter.class); var hazards = mockStatic(FieldCare.class);
             var input = mockStatic(AutoInputGuard.class)) {
            ids.when(() -> ItemKeyAdapter.getCachedRegistryId(axe)).thenReturn("ExtraUtilities:defoliageAxe");
            RtsConfig.autoEat = true;
            assertFalse(eat.tick(mc, false));
            assertFalse(eat.busy());
            verifyNoInteractions(mc.playerController);
            assertTrue(eat.tick(mc, true));
            assertEquals(4, bag.currentItem);
            assertFalse(eat.tick(mc, false));
            assertEquals(1, bag.currentItem);
            assertTrue(eat.tick(mc, true));
            bag.currentItem = 7;
            assertFalse(eat.tick(mc, true));
            assertEquals(7, bag.currentItem);
            assertFalse(eat.busy());
            mc.currentScreen = mock(GuiInventory.class);
            for (int i = 0; i < 30; i++) assertFalse(eat.tick(mc, true));
            mc.currentScreen = null;
            input.when(() -> AutoInputGuard.movementKeysDown(mc)).thenReturn(true);
            for (int i = 0; i < 30; i++) assertFalse(eat.tick(mc, true));
            assertEquals(7, bag.currentItem);
        } finally {
            eat.cancel(mc);
            RtsConfig.autoEat = enabled;
        }
    }
}
