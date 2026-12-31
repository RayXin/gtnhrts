package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 首层先打探巷，再按三格宽的巷道往返。每次仅保留当前三格高的采面。 */
final class VeinLayerCursor {
    private final VeinOutline outline;
    final MiningArea bounds;
    private MiningArea face;
    private final Deque<BlockPos3> pending = new ArrayDeque<>();
    private final Deque<BlockPos3> deferred = new ArrayDeque<>();
    private final Set<BlockPos3> pilot = new HashSet<>();
    private List<BlockPos3> route;
    private final Set<BlockPos3> skipped = new java.util.HashSet<>();
    void skip() {
        skipped.add(current());
        advance(false);
    }
    private boolean retrying;
    private boolean changed;
    private BlockPos3 blocked;

    VeinLayerCursor(VeinOutline outline, BlockPos3 feet) {
        this.outline = outline;
        bounds = outline.ore();
        openLayer(bounds.top(), feet);
    }

    BlockPos3 current() { return pending.peekFirst(); }
    BlockPos3 blocked() { return blocked; }
    MiningArea face() { return face; }

    boolean allowed(BlockPos3 p) {
        return face.contains(p.x, p.y, p.z) && (bounds.contains(p.x, p.y, p.z) || pilot.contains(p));
    }

    private void openLayer(int top, BlockPos3 feet) {
        int bottom = Math.max(bounds.bottom(), top - 2);
        int middle = (top + bottom) / 2;
        var order = new LinkedHashSet<BlockPos3>();
        int west = bounds.west(), east = bounds.east(), north = bounds.north(), south = bounds.south();
        pilot.clear();
        if (top == bounds.top()) {
            for (var p : outline.pilot()) {
                addFace(order, p.center(), p.alongX(), bottom, top, true);
                feet = p.center();
            }
            pilot.addAll(order);
            for (var p : order) {
                west = Math.min(west, p.x);
                east = Math.max(east, p.x + 1);
                north = Math.min(north, p.z);
                south = Math.max(south, p.z + 1);
            }
        }
        face = new MiningArea(west, east, north, south, bottom, top);
        boolean eastward = feet.x - bounds.west() < bounds.east() - feet.x;
        boolean southward = feet.z - bounds.north() < bounds.south() - feet.z;
        int depth = bounds.south() - bounds.north();
        for (int row = 0; row < depth; row += 3) {
            int size = Math.min(3, depth - row);
            int z = southward ? bounds.north() + row + size / 2 : bounds.south() - 1 - row - size / 2;
            for (int i = 0; i < bounds.east() - bounds.west(); i++) {
                int x = eastward ? bounds.west() + i : bounds.east() - 1 - i;
                addFace(order, new BlockPos3(x, middle, z), true, bottom, top, false);
            }
            eastward = !eastward;
        }
        route = List.copyOf(order);
        pending.addAll(route);
        retrying = false;
    }

    private void addFace(LinkedHashSet<BlockPos3> order, BlockPos3 center, boolean alongX, int bottom, int top, boolean probe) {
        order.add(center);
        for (int y = top; y >= bottom; y--) for (int across = -1; across <= 1; across++) {
            var p = center.offset(alongX ? 0 : across, y - center.y, alongX ? across : 0);
            if (probe || bounds.contains(p.x, p.y, p.z)) order.add(p);
        }
    }

    void defer() {
        deferred.addLast(current());
        advance(false);
    }

    void advance(boolean mined) {
        BlockPos3 last = pending.removeFirst();
        changed |= mined;
        if (!pending.isEmpty()) return;
        if (changed) {
            // 沙砾可能回填已挖过的位置，换层前复查同层所有计划格。
            for (int i = route.size() - 1; i >= 0; i--)
                if (!skipped.contains(route.get(i))) pending.addLast(route.get(i));
            deferred.clear();
            retrying = true;
            if (pending.isEmpty() && face.bottom() > bounds.bottom()) openLayer(face.bottom() - 1, last);
        } else if (deferred.isEmpty()) {
            if (face.bottom() > bounds.bottom()) openLayer(face.bottom() - 1, last);
        } else if (retrying) {
            blocked = deferred.getFirst();
        } else {
            while (!deferred.isEmpty()) pending.addLast(deferred.removeLast());
            retrying = true;
        }
        changed = false;
    }
}
