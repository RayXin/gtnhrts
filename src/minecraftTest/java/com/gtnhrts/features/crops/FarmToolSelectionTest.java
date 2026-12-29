package com.gtnhrts.features.crops;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.production.execution.GtnhToolMatcher;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.item.Item;
import net.minecraft.item.ItemHoe;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FarmToolSelectionTest {
    @Test void prefersUsableToolsInTheMainInventoryOnly() {
        var bag = new ItemStack[37];
        var axe = new Item();
        bag[0] = new ItemStack(axe);
        bag[1] = tinkers(new Item(), 25);
        bag[10] = tinkers(axe, RtsConfig.toolMinDurability);
        bag[26] = tinkers(axe, 50);
        bag[36] = tinkers(axe, 100);
        assertEquals(26, GtnhToolMatcher.preferredToolSlot(bag, s -> s.getItem() == axe));
        bag[26].getTagCompound().getCompoundTag("InfiTool").setBoolean("Broken", true);
        assertEquals(0, GtnhToolMatcher.preferredToolSlot(bag, s -> s.getItem() == axe));
        bag[0] = null;
        assertEquals(-1, GtnhToolMatcher.preferredToolSlot(bag, s -> s.getItem() == axe));
    }

    @Test void selectsMattockAndPickaxeAcrossChestsAndIgnoresUnrelatedTools() {
        var hoe = ItemKey.of("minecraft:wooden_hoe");
        var drill = ItemKey.of("IC2:itemToolDrill");
        var mattock = ItemKey.of("TConstruct:mattock#tic=14,201,14");
        var pick = ItemKey.of("TConstruct:pickaxe#tic=16,201,201");
        var nearby = Map.entry(new BlockPos3(1, 1, 1), Map.of(hoe, 1, drill, 1));
        var other = Map.entry(new BlockPos3(2, 1, 1), Map.of(mattock, 1, pick, 1));
        var misc = Map.entry(new BlockPos3(3, 1, 1), Map.of(ItemKey.of("TConstruct:shovel#tic=14,201"), 1,
                ItemKey.of("cropsnh:spade"), 1, ItemKey.of("TConstruct:mattockHead"), 1, mattock, 0));
        assertEquals(mattock, CropsFarmBuilderAction.findStoredHoe(List.of(nearby, other)));
        assertEquals(pick, CropsFarmBuilderAction.findStoredPickaxe(List.of(nearby, other)));
        assertEquals(hoe, CropsFarmBuilderAction.findStoredHoe(List.of(misc, nearby)));
        assertEquals(drill, CropsFarmBuilderAction.findStoredPickaxe(List.of(misc, nearby)));
        assertNull(CropsFarmBuilderAction.findStoredHoe(List.of(misc)));
        assertTrue(GtnhToolMatcher.isMattockId("TConstruct:mattock"));
        assertTrue(GtnhToolMatcher.isTillingTool(new ItemStack(new ItemHoe(Item.ToolMaterial.WOOD))));
        assertFalse(GtnhToolMatcher.isTillingTool(tinkers(new Item(), 50)));
    }

    private static ItemStack tinkers(Item item, int remaining) {
        var stack = new ItemStack(item);
        var tool = new NBTTagCompound();
        tool.setInteger("TotalDurability", 120);
        tool.setInteger("Damage", 120 - remaining);
        stack.setTagCompound(new NBTTagCompound());
        stack.getTagCompound().setTag("InfiTool", tool);
        return stack;
    }
}
