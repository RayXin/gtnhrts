package com.gtnhrts.features.mining.automation;

import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import gregtech.api.enums.OrePrefixes;
import gregtech.api.interfaces.IOreMaterial;
import gregtech.common.ores.OreInfo;
import gregtech.common.ores.OreManager;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.FurnaceRecipes;
import net.minecraft.world.World;

/** 补料只认已捡到的数量。中途卸货会减少背包数量，不抹掉上次已送回的收获。 */
final class OreQuota {
    private final ItemKey requested;
    private final boolean smelt;
    private final int required;
    private int previous = -1;
    private long gathered;

    OreQuota(ItemKey requested, boolean smelt, int required) {
        this.requested = requested;
        this.smelt = smelt;
        this.required = required;
    }

    boolean enough(ItemStack[] bag) {
        int held = 0;
        for (var stack : ProductionInventory.slots(bag))
            if (stack != null) held += stack.stackSize * yieldPerItem(stack);
        return observe(held);
    }

    boolean observe(int held) {
        if (previous >= 0 && held > previous) gathered += held - previous;
        previous = held;
        return gathered >= required;
    }

    private int yieldPerItem(ItemStack stack) {
        if (stack == null) return 0;
        if (!smelt) return ItemKeyAdapter.stackMatches(stack, requested) ? 1 : 0;
        var result = FurnaceRecipes.smelting().getSmeltingResult(stack);
        return ItemKeyAdapter.stackMatches(result, requested) ? result.stackSize : 0;
    }

    boolean matches(World world, BlockPos3 pos) {
        try (OreInfo<IOreMaterial> info = OreManager.getOreInfo(world, pos.x, pos.y, pos.z)) {
            if (info != null && info.material != null)
                return !info.isSmall && yieldPerItem(info.material.getPart(OrePrefixes.rawOre, 1)) > 0;
        }
        var item = Item.getItemFromBlock(world.getBlock(pos.x, pos.y, pos.z));
        return item != null && yieldPerItem(new ItemStack(item, 1, world.getBlockMetadata(pos.x, pos.y, pos.z))) > 0;
    }
}
