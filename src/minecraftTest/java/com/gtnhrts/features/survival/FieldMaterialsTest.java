package com.gtnhrts.features.survival;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FieldMaterialsTest {
    @Test void countsOnlyExactPlantingStockAcrossEmptySlots() {
        var seed = new Item();
        var sample = new ItemStack(seed, 1, 2);
        ItemStack[] inventory = new ItemStack[37];
        inventory[3] = new ItemStack(seed, 5, 2);
        inventory[4] = new ItemStack(seed, 12, 1);
        inventory[6] = new ItemStack(new Item(), 12, 2);
        inventory[13] = new ItemStack(seed, 6, 2);
        inventory[14] = new ItemStack(seed, 3, 2);
        inventory[14].setTagCompound(new NBTTagCompound());
        inventory[36] = new ItemStack(seed, 8, 2);
        assertEquals(11, FieldMaterials.count(inventory, sample));
        assertFalse(FieldMaterials.matches(null, sample));
        assertEquals(3, WorkSupplies.find(inventory, s -> FieldMaterials.matches(s, sample)));
        assertEquals(-1, WorkSupplies.find(inventory, s -> s == inventory[36]));
    }
}
