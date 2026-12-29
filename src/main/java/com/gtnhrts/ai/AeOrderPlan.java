package com.gtnhrts.ai;

import com.gtnhrts.production.recipe.ItemKey;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 用户看到的 ME 计算结果。相同物品的不同标签单独核对，共用物品级的预留。 */
record AeOrderPlan(List<Line> lines, long bytes, boolean simulation) {
    record Line(ItemKey item,String nbt,long take,long craft,long missing) {}

    AeOrderPlan {
        lines=List.copyOf(lines);
    }

    /** AE2 的确认窗初始就是 simulation=true、bytes=0，缺料要等实际清单。 */
    boolean synchronizedResult(long requested,long planned) {
        if (lines.isEmpty()) return false;
        if (simulation) return lines.stream().anyMatch(line -> line.missing>0);
        return bytes>0 && planned>=requested;
    }

    static Map<ItemKey,Integer> usableInNetwork(Map<ItemKey,Integer> network,Map<ItemKey,Integer> unreserved) {
        var usable=new LinkedHashMap<ItemKey,Integer>();
        network.forEach((item,n)->usable.put(item,Math.min(n,unreserved.getOrDefault(item,0))));
        return usable;
    }

    String blocked(Map<ItemKey,Integer> available) {
        if (simulation || lines.stream().anyMatch(l->l.missing>0)) return "缺料";
        var required=new LinkedHashMap<ItemKey,Long>();
        for (var line:lines) {
            if (line.take<=0) continue;
            long total=required.merge(line.item,line.take,Math::addExact);
            if (total>available.getOrDefault(line.item,0)) return "库存或预留不足 "+line.item.displayName;
        }
        return "";
    }

    record Delivery(long before,long requested) {
        long delta(long now) { return now-before; }
        boolean reached(long now) { return delta(now)>=requested; }
    }
}
