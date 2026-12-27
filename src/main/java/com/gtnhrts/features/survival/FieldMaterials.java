package com.gtnhrts.features.survival;

import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.building.projection.GhostProjection;
import com.gtnhrts.production.execution.actions.BlockPlaceAction;
import com.gtnhrts.production.execution.actions.StorageFetchAction;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

final class FieldMaterials {
    private FieldMaterials() {}

    static int count(Minecraft mc, ItemStack sample) {
        return count(mc.thePlayer.inventory.mainInventory, sample);
    }

    static int count(ItemStack[] inventory, ItemStack sample) {
        int count = 0;
        for (var item : ProductionInventory.slots(inventory)) if (matches(item, sample)) count += item.stackSize;
        return count;
    }

    static boolean matches(ItemStack item, ItemStack sample) {
        return item != null && sample.isItemEqual(item) && ItemStack.areItemStackTagsEqual(sample, item);
    }

    static StorageFetchAction fetch(Minecraft mc, ItemStack sample, int amount) {
        return SupplyTrip.fetchNearby(mc, s -> matches(s, sample),
                Math.min(amount, sample.getMaxStackSize()));
    }

    static BlockPlaceAction place(Minecraft mc, BlockPos3 pos, ItemStack stack) {
        return new BlockPlaceAction(new GhostProjection(pos, ItemKeyAdapter.fromStack(stack), stack, null, "",
                mc.thePlayer.dimension));
    }
}
