package com.gtnhrts.features.survival;

import com.gtnhrts.production.execution.AreaHarvest;
import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.execution.GtnhToolMatcher;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;

import java.util.Locale;
import java.util.function.Predicate;

import static com.gtnhrts.client.RtsI18n.zhEn;

public enum WorkSupplies {
    MINING, FORESTRY, FARM, RESIN, EARTHWORK;

    public enum Need {
        ROOM, TOOL, LIGHT, FILL, FOOD;

        String label() {
            return switch (this) {
                case ROOM -> zhEn("背包空间", "inventory space");
                case TOOL -> zhEn("可用工具或维修材料", "usable tool or repair material");
                case LIGHT -> zhEn("火把", "torches");
                case FILL -> zhEn("圆石、石头、泥土或地狱岩", "cobblestone, stone, dirt or netherrack");
                case FOOD -> zhEn("食物", "food");
            };
        }
    }

    public static boolean torch(ItemStack stack) {
        return stack != null && stack.getItem() instanceof ItemBlock block && (block.field_150939_a == Blocks.torch
                || "TConstruct:decoration.stonetorch".equals(ItemKeyAdapter.getCachedRegistryId(stack.getItem())));
    }

    public static boolean filler(ItemStack stack) {
        if (stack == null || stack.stackSize <= 0 || !(stack.getItem() instanceof ItemBlock item)) return false;
        var block = item.field_150939_a;
        if (block == Blocks.cobblestone || block == Blocks.stone || block == Blocks.dirt || block == Blocks.netherrack)
            return true;
        var id = ItemKeyAdapter.getCachedRegistryId(item);
        return stack.getItemDamage() == 0 && ("etfuturum:cobbled_deepslate".equals(id) || "etfuturum:tuff".equals(id));
    }

    public static int blocks(ItemStack[] bag) {
        int count = 0;
        for (var stack : ProductionInventory.slots(bag)) if (filler(stack)) count += stack.stackSize;
        return count;
    }

    public boolean tool(ItemStack stack) {
        if (stack == null || stack.getItem() == null || stack.stackSize < 1 || this == FARM) return false;
        String id = ItemKeyAdapter.getCachedRegistryId(stack.getItem()).toLowerCase(Locale.ROOT);
        if (this == RESIN) return id.equals("ic2:itemtreetap");
        if (this == FORESTRY)
            return id.contains("lumberaxe") || GtnhToolMatcher.collectToolClasses(stack).contains("axe");
        return AreaHarvest.kind(stack) == AreaHarvest.Tool.HAMMER
                || !GtnhToolMatcher.isAreaOfEffectTool(stack) && (id.contains("pickaxe")
                || GtnhToolMatcher.collectToolClasses(stack).contains("pickaxe"));
    }

    /** 矿脉工作面用大锤和开掘铲。保留单格镐处理不能整面破坏的边角。 */
    static Predicate<ItemStack> veinTool(GtnhToolMatcher.BlockRequirement block, ItemStack[] bag) {
        if (block != null && "shovel".equals(block.requiredToolClass))
            return stack -> AreaHarvest.kind(stack) == AreaHarvest.Tool.EXCAVATOR;
        int level = block != null && "pickaxe".equals(block.requiredToolClass) ? block.requiredHarvestLevel : -1;
        Predicate<ItemStack> hammer = stack -> AreaHarvest.kind(stack) == AreaHarvest.Tool.HAMMER
                && (level < 0 || GtnhToolMatcher.harvestLevel(stack, "pickaxe") >= level);
        if (level > 0 && find(bag, hammer) < 0) return MINING.requiredTool("", block, bag);
        return hammer;
    }

    Predicate<ItemStack> requiredTool(String id, GtnhToolMatcher.BlockRequirement block, ItemStack[] bag) {
        if (this == FARM) return null;
        if (this == EARTHWORK) {
            if (block == null) return null;
            if ("shovel".equals(block.requiredToolClass)) {
                Predicate<ItemStack> shovel = s -> AreaHarvest.kind(s) == AreaHarvest.Tool.EXCAVATOR
                        || s != null && !GtnhToolMatcher.isAreaOfEffectTool(s)
                        && GtnhToolMatcher.collectToolClasses(s).contains("shovel");
                return block.requiresToolToDrop || find(bag, shovel) >= 0 ? shovel : null;
            }
            if (!"pickaxe".equals(block.requiredToolClass) || !block.requiresToolToDrop && find(bag, this::tool) < 0)
                return null;
        }
        int minLevel = block != null && "pickaxe".equals(block.requiredToolClass) ? block.requiredHarvestLevel : -1;
        return stack -> tool(stack) && (id.isEmpty() || id.equals(ItemKeyAdapter.getCachedRegistryId(stack.getItem())))
                && (minLevel < 0 || GtnhToolMatcher.harvestLevel(stack, "pickaxe") >= minLevel);
    }

    Predicate<ItemStack> match(Need need, Predicate<ItemStack> required) {
        return switch (need) {
            case TOOL -> s -> required.test(s) && GtnhToolMatcher.readyForWork(s);
            case LIGHT -> WorkSupplies::torch;
            case FILL -> WorkSupplies::filler;
            case FOOD -> s -> AutoEat.edible(s) || AutoEat.healingAxe(s);
            case ROOM -> s -> s == null;
        };
    }

    public static int find(ItemStack[] bag, Predicate<ItemStack> predicate) {
        for (int i = 0, n = ProductionInventory.limit(bag); i < n; i++) if (predicate.test(bag[i])) return i;
        return -1;
    }

    Need missing(ItemStack[] bag, int hunger, Predicate<ItemStack> required) {
        if (find(bag, match(Need.ROOM, required)) < 0) return Need.ROOM;
        if (hunger <= 8 && find(bag, match(Need.FOOD, required)) < 0) return Need.FOOD;
        if (required != null && find(bag, match(Need.TOOL, required)) < 0) return Need.TOOL;
        if (this == MINING && find(bag, WorkSupplies::torch) < 0) return Need.LIGHT;
        if (this == MINING && find(bag, WorkSupplies::filler) < 0) return Need.FILL;
        return null;
    }

    /** 保留工具、随身物品和至少一组填料。只卸普通采集物。 */
    public boolean cargo(ItemStack[] bag, ItemStack stack) {
        if (stack == null || stack.getMaxStackSize() <= 1 || stack.hasTagCompound() || torch(stack)) return false;
        if (filler(stack)) {
            ItemStack reserve = null;
            for (var candidate : ProductionInventory.slots(bag)) {
                if (filler(candidate) && (reserve == null || candidate.stackSize > reserve.stackSize)) reserve = candidate;
            }
            return stack != reserve;
        }
        String id = ItemKeyAdapter.getCachedRegistryId(stack.getItem()).toLowerCase(Locale.ROOT);
        if (id.contains("seed") || id.contains("sapling")) return false;
        if (stack.getItem() instanceof ItemFood) return this == FARM && id.startsWith("harvestcraft:")
                && !id.contains("meal") && !id.contains("pizza");
        if (id.equals("ic2:itemharz") || id.equals("minecraft:coal") || id.equals("minecraft:quartz")
                || id.equals("minecraft:flint") || id.equals("minecraft:redstone")
                || id.equals("minecraft:gravel") || id.equals("minecraft:sand") || id.equals("minecraft:glowstone_dust"))
            return true;
        for (int i : OreDictionary.getOreIDs(stack)) {
            String name = OreDictionary.getOreName(i);
            if (name.startsWith("ore") || name.startsWith("rawOre") || name.startsWith("crushed") || name.startsWith("gem")
                    || name.startsWith("dustImpure") || name.startsWith("dustPure")
                    || name.equals("logWood") || name.startsWith("crop")) return true;
        }
        return id.startsWith("gregtech:gt.blockores") || id.endsWith("_ore") || id.equals("tconstruct:slime.gel");
    }
}
