package com.gtnhrts.production.recipe;

import net.minecraft.item.ItemStack;

/** GT 将同一产物分摊到多个输出槽，只有必出的同种物品才共享一次配方产量。 */
public final class GtOutputStacks {
    private GtOutputStacks() {}

    private static boolean guaranteed(int[] chances, int i) {
        return chances == null || i >= chances.length || chances[i] >= 10000;
    }

    public static int yieldAt(ItemStack[] outputs, int[] chances, int index) {
        return yieldAt(outputs, chances, index, outputs.length);
    }

    static int[] splitYield(ItemStack[] outputs, int[] chances, int index, int total) {
        if (index < 0 || outputs == null || index >= outputs.length || total <= outputs[index].stackSize) return null;
        int[] counts = new int[outputs.length];
        for (int i = index; i < counts.length; i++) counts[i] = yieldAt(outputs, chances, index, i + 1);
        return counts;
    }

    private static int yieldAt(ItemStack[] outputs, int[] chances, int index, int slots) {
        var target = outputs[index];
        if (target == null || target.stackSize <= 0) return 0;
        if (!guaranteed(chances, index)) return target.stackSize;
        int total = 0;
        for (int i = 0; i < slots; i++) {
            var stack = outputs[i];
            if (stack == null || stack.stackSize <= 0 || !guaranteed(chances, i)
                    || !target.isItemEqual(stack) || !ItemStack.areItemStackTagsEqual(target, stack)) continue;
            if (i < index) return 0;
            total = Math.addExact(total, stack.stackSize);
        }
        return total;
    }
}
