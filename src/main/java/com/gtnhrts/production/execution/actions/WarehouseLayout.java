package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.world.BlockPos3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 按实际占用格分箱。一次任务固定每个箱子的用途，避免物品搬到一半后改变目标。 */
public record WarehouseLayout(Map<BlockPos3, Group> assignments, int extraChests) {
    public enum Group { ORE, DUST, METAL, PART, ELECTRIC, MACHINE, WOOD, STONE, FARM, FOOD, TOOL, OTHER }

    public static Group group(ItemKey item) {
        String id = item.registryId.toLowerCase(Locale.ROOT);
        if (id.startsWith("gregtech:gt.metatool") || id.contains("pickaxe")) return Group.TOOL;
        if (id.contains("redstone") || id.endsWith(":repeater") || id.endsWith(":comparator")) return Group.ELECTRIC;
        if (id.startsWith("gregtech:gt.blockmachines") || id.contains("machinecasing")) return Group.MACHINE;
        if (id.endsWith("_ore") || id.startsWith("gregtech:gt.blockores")) return Group.ORE;
        if (id.endsWith(":stick") || id.endsWith(":wooden_slab")) return Group.WOOD;
        for (String tag : item.oreTags) {
            if (tag.startsWith("ore") || tag.startsWith("rawOre") || tag.startsWith("crushed")) return Group.ORE;
            if (tag.startsWith("dust")) return Group.DUST;
            if (tag.startsWith("ingot") || tag.startsWith("nugget") || tag.startsWith("gem")) return Group.METAL;
            if (tag.startsWith("circuit") || tag.startsWith("wire") || tag.startsWith("cable")
                    || tag.startsWith("battery")) return Group.ELECTRIC;
            if (tag.startsWith("plate") || tag.startsWith("gear") || tag.startsWith("stick")
                    || tag.startsWith("screw") || tag.startsWith("bolt") || tag.startsWith("pipe")) return Group.PART;
            if (tag.endsWith("Wood") || tag.startsWith("tree")) return Group.WOOD;
            if (tag.startsWith("crop") || tag.startsWith("seed") || tag.startsWith("plant")) return Group.FARM;
            if (tag.startsWith("food")) return Group.FOOD;
        }
        if (id.endsWith("_ingot") || id.endsWith("_nugget")) return Group.METAL;
        if (id.startsWith("minecraft:log") || id.contains("plank") || id.contains("sapling")) return Group.WOOD;
        if (id.contains("seed") || id.contains("wheat")) return Group.FARM;
        if (id.startsWith("harvestcraft:")) return Group.FOOD;
        if (id.contains("stone") || id.contains("gravel") || id.contains("sand") || id.endsWith(":dirt")
                || id.contains("brick") || id.contains("glass") || id.endsWith(":netherrack")) return Group.STONE;
        return Group.OTHER;
    }

    public record Box(BlockPos3 pos, int capacity, Map<Group, Integer> used) {}

    public static WarehouseLayout arrange(List<Box> boxes) {
        var demand = new EnumMap<Group, Integer>(Group.class);
        for (var box : boxes) box.used.forEach((group, slots) -> demand.merge(group, slots, Integer::sum));
        return arrange(boxes,demand);
    }

    public static WarehouseLayout arrange(List<Box> boxes,Map<Group,Integer> demand) {
        var remaining = new ArrayList<>(boxes);
        remaining.removeIf(box -> box.capacity <= 0);
        var assignments = new LinkedHashMap<BlockPos3, Group>();
        int extra = 0;
        for (var group : demand.keySet().stream().sorted(Comparator.comparingInt(demand::get).reversed()).toList()) {
            int need = demand.get(group);
            var selected = new ArrayList<BlockPos3>();
            while (need > 0 && !remaining.isEmpty()) {
                int slots = need;
                // 能容纳时优先保留原有分类。必须拆箱时先用大箱，续箱尽量挨着已有位置。
                var best = remaining.stream().min(Comparator.<Box>comparingInt(b -> Math.max(0, slots - b.capacity))
                        .thenComparingInt(b -> selected.stream().mapToInt(b.pos::manhattan).min().orElse(0))
                        .thenComparingInt(b -> -b.used.getOrDefault(group, 0))
                        .thenComparingInt(Box::capacity)).orElseThrow();
                assignments.put(best.pos, group);
                remaining.remove(best);
                selected.add(best.pos);
                need -= best.capacity;
            }
            if (need > 0) extra += (need + 26) / 27;
        }
        return new WarehouseLayout(Map.copyOf(assignments), extra);
    }
}
