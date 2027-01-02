package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 从西北角向东按三格宽的巷道往返。每次仅保留当前三格高的采面。 */
final class VeinLayerCursor {
    final MiningArea bounds;
    private MiningArea face;
    private final Deque<BlockPos3> pending = new ArrayDeque<>();
    private final Deque<BlockPos3> deferred = new ArrayDeque<>();
    private List<BlockPos3> route;
    // 断面中心优先用范围锤。复查和残留边角不能越过本排。
    private final Set<BlockPos3> centers = new HashSet<>();
    int approachSide() {
        var p = current();
        if (retrying || !centers.contains(p) || returning != null && returning.contains(p.x,p.y,p.z)) return 0;
        return ((p.z - bounds.north()) / 3 & 1) == 0 ? -1 : 1;
    }

    // 在行尾把仍有方块的格子按回程顺序插到下一排前面，每排最多一次。
    private MiningArea returning;
    void finishRow(MiningArea row, java.util.function.Predicate<BlockPos3> remaining) {
        if (retrying || row.equals(returning) || row.top() != face.top()) return;
        returning = row;
        boolean eastward = ((row.north() - face.north()) / 3 & 1) == 0;
        for (int i=0; i<row.east()-row.west(); i++) {
            int x = eastward ? row.west()+i : row.east()-1-i;
            for (int y=row.bottom(); y<=row.top(); y++) for (int z=row.north(); z<row.south(); z++) {
                var p = new BlockPos3(x,y,z);
                if (!skipped.contains(p) && remaining.test(p)) pending.addFirst(p);
            }
        }
    }

    private final Set<BlockPos3> skipped = new HashSet<>();
    void skip() {
        skipped.add(current());
        advance(false);
    }
    private boolean retrying;
    private boolean changed;
    private BlockPos3 blocked;

    VeinLayerCursor(MiningArea bounds) {
        this.bounds = bounds;
        openLayer(bounds.top());
    }

    BlockPos3 current() { return pending.peekFirst(); }
    BlockPos3 blocked() { return blocked; }
    MiningArea face() { return face; }
    boolean rechecking() { return retrying; }
    MiningArea row() {
        var p = current();
        if (p == null) return null;
        int north = face.north() + (p.z - face.north()) / 3 * 3;
        return new MiningArea(face.west(),face.east(),north,Math.min(north+3,face.south()),face.bottom(),face.top());
    }

    boolean allowed(BlockPos3 p) {
        return face.contains(p.x, p.y, p.z);
    }

    private void openLayer(int top) {
        int bottom = Math.max(bounds.bottom(), top - 2);
        int middle = (top + bottom) / 2;
        var order = new LinkedHashSet<BlockPos3>();
        centers.clear();
        face = bounds.withHeights(bottom,top);
        boolean eastward = true;
        int depth = bounds.south() - bounds.north();
        for (int row = 0; row < depth; row += 3) {
            int size = Math.min(3, depth - row);
            int z = bounds.north() + row + size / 2;
            for (int i = 0; i < bounds.east() - bounds.west(); i++) {
                int x = eastward ? bounds.west() + i : bounds.east() - 1 - i;
                addFace(order, new BlockPos3(x, middle, z), bottom, top);
            }
            eastward = !eastward;
        }
        route = List.copyOf(order);
        pending.addAll(route);
        retrying = false;
    }

    private void addFace(LinkedHashSet<BlockPos3> order, BlockPos3 center, int bottom, int top) {
        centers.add(center);
        order.add(center);
        for (int y = top; y >= bottom; y--) for (int across = -1; across <= 1; across++) {
            var p = center.offset(0, y - center.y, across);
            if (bounds.contains(p.x, p.y, p.z)) order.add(p);
        }
    }

    void defer() {
        deferred.addLast(current());
        advance(false);
    }

    void advance(boolean mined) {
        pending.removeFirst();
        changed |= mined;
        if (!pending.isEmpty()) return;
        if (changed) {
            // 沙砾可能回填已挖过的位置，换层前复查同层所有计划格。
            for (int i = route.size() - 1; i >= 0; i--)
                if (!skipped.contains(route.get(i))) pending.addLast(route.get(i));
            deferred.clear();
            retrying = true;
            if (pending.isEmpty() && face.bottom() > bounds.bottom()) openLayer(face.bottom() - 1);
        } else if (deferred.isEmpty()) {
            if (face.bottom() > bounds.bottom()) openLayer(face.bottom() - 1);
        } else if (retrying) {
            blocked = deferred.getFirst();
        } else {
            while (!deferred.isEmpty()) pending.addLast(deferred.removeLast());
            retrying = true;
        }
        changed = false;
    }
}
