package com.gtnhrts.ai;

import com.gtnhrts.world.BlockPos3;

import java.util.*;
import java.util.function.ToIntFunction;

/** 到达方向决定下一步是否转弯。首尾是端口，造价只统计两者之间的线。 */
record CableRoute(List<BlockPos3> blocks,int cost,int bends,int crossings) {
    private record Edge(BlockPos3 pos,int direction) {}
    private record Step(Edge edge,Step before,int cost,int score) {}

    static final int[][] SIDES = {{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
    static BlockPos3 next(BlockPos3 p,int[] delta) { return p.offset(delta[0],delta[1],delta[2]); }
    private static boolean crossing(BlockPos3 a,BlockPos3 b) { return a.x>>4!=b.x>>4 || a.z>>4!=b.z>>4; }

    static CableRoute plan(BlockPos3 start,BlockPos3 end,ToIntFunction<BlockPos3> penalty) {
        if (start.equals(end) || start.manhattan(end)>160) throw new IllegalArgumentException("线路两端，距离应在 1 到 160 格内");
        var queue = new PriorityQueue<>(Comparator.comparingInt(Step::score).thenComparingInt(s -> -s.cost));
        var costs = new HashMap<Edge,Integer>();
        queue.add(new Step(new Edge(start,-1),null,0,0));
        var cells = new HashMap<BlockPos3,Integer>();
        while (!queue.isEmpty() && costs.size()<=48000) {
            var current = queue.remove();
            var p = current.edge.pos;
            if (end.equals(p)) return unwind(current);
            if (current.cost>costs.getOrDefault(current.edge,Integer.MAX_VALUE)) continue;
            for (int i=0;i<SIDES.length;i++) {
                var q = next(p,SIDES[i]);
                if (q.equals(start) || q.y<1 || q.y>254 || current.before!=null && current.before.edge.pos.equals(q)) continue;
                int extra = q.equals(end)?0:cells.computeIfAbsent(q,penalty::applyAsInt);
                if (extra<0) continue;
                int turn = current.before==null || current.edge.direction==i?0:6;
                int cost = current.cost+10+extra+turn+(i>=4?5:0)+(crossing(p,q)?14:0);
                var edge = new Edge(q,i);
                if (cost>=costs.getOrDefault(edge,Integer.MAX_VALUE)) continue;
                costs.put(edge,cost);
                queue.add(new Step(edge,current,cost,cost+q.manhattan(end)*10));
            }
        }
        return null;
    }

    private static CableRoute unwind(Step last) {
        int bends=0, chunks=0;
        var path = new ArrayList<BlockPos3>();
        for (var s=last;s.before!=null;s=s.before) {
            if (s!=last) path.add(s.edge.pos);
            if (crossing(s.edge.pos,s.before.edge.pos)) chunks++;
            if (s.before.before!=null && s.edge.direction!=s.before.edge.direction) bends++;
        }
        Collections.reverse(path);
        return new CableRoute(path,last.cost,bends,chunks);
    }
}
