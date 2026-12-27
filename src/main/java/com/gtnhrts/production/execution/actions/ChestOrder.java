package com.gtnhrts.production.execution.actions;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 先合并同种物品，再从左上角开始排列。每一步都用上一次操作确认后的槽位。 */
final class ChestOrder {
    private ChestOrder() {}

    record Stack(String key, int count, int limit) {}
    record Move(int from, int to, int count, boolean swap) {}

    static Move next(List<Stack> slots) {
        Map<String, Integer> partial = new HashMap<>();
        for (int i = 0; i < slots.size(); i++) {
            Stack s = slots.get(i);
            if (s == null) continue;
            Integer target = partial.get(s.key);
            if (target != null) {
                Stack dest = slots.get(target);
                return new Move(i, target, Math.min(s.count, dest.limit - dest.count), false);
            }
            if (s.count < s.limit) partial.put(s.key, i);
        }
        var order = Comparator.nullsLast(Comparator.comparing(Stack::key)
                .thenComparing(Comparator.comparingInt(Stack::count).reversed()));
        for (int i = 1; i < slots.size(); i++) {
            if (order.compare(slots.get(i - 1), slots.get(i)) <= 0) continue;
            int first = i - 1;
            while (first > 0 && order.compare(slots.get(first - 1), slots.get(i)) > 0) first--;
            int best = i;
            for (int j = i + 1; j < slots.size(); j++)
                if (order.compare(slots.get(j), slots.get(best)) < 0) best = j;
            while (first > 0 && order.compare(slots.get(first - 1), slots.get(best)) > 0) first--;
            return new Move(best, first, slots.get(best).count, slots.get(first) != null);
        }
        return null;
    }
}
