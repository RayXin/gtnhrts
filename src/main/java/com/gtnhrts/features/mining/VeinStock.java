package com.gtnhrts.features.mining;

import com.gtnhrts.features.mining.VeinSurvey.Cell;
import com.gtnhrts.features.mining.VeinSurvey.Ore;
import com.gtnhrts.features.mining.automation.MiningArea;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.block.Block;
import net.minecraft.world.World;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 每刻轮扫一个区块，落锤后优先刷新采面。离开视距时保留上次实测值。 */
public final class VeinStock {
    public record Snapshot(Map<String,Integer> ores, int sampled, int total, boolean cached) {
        public boolean partial() { return sampled < total; }
    }

    private final MiningArea area;
    private final int columns, total;
    private final Map<Block, Map<Integer,Ore>> materials = new IdentityHashMap<>();
    private final Map<Cell,Map<String,Integer>> chunks = new HashMap<>();
    private final Set<Cell> unloaded = new HashSet<>();
    private final Map<String,Integer> counts = new TreeMap<>();
    private int cursor;
    private Snapshot snapshot;

    public VeinStock(MiningArea area) {
        this.area = area;
        columns = ((area.east()-1) >> 4) - (area.west() >> 4) + 1;
        total = columns * (((area.south()-1) >> 4) - (area.north() >> 4) + 1);
        snapshot = new Snapshot(Map.of(),0,total,false);
    }

    public Snapshot snapshot() { return snapshot; }

    public void sample(World world, BlockPos3 broken) {
        int index = cursor;
        cursor = (cursor + 1) % total;
        var cell = new Cell((area.west() >> 4) + index % columns, (area.north() >> 4) + index / columns);
        refresh(world,cell);
        if (broken != null && area.contains(broken.x,broken.y,broken.z)) {
            var hit = Cell.at(broken.x,broken.z);
            if (!hit.equals(cell)) refresh(world,hit);
        }
    }

    private void refresh(World world, Cell cell) {
        var chunk = GtnhOreSimulator.loadedChunk(world,cell.x(),cell.z());
        if (chunk == null) {
            if (chunks.containsKey(cell) && unloaded.add(cell)) publish();
            return;
        }
        int x0 = cell.x() << 4, z0 = cell.z() << 4;
        var found = new HashMap<String,Integer>();
        for (int y = area.bottom(); y <= area.top(); y++)
            for (int z = Math.max(z0,area.north()); z < Math.min(z0+16,area.south()); z++)
                for (int x = Math.max(x0,area.west()); x < Math.min(x0+16,area.east()); x++) {
                    var ore = VeinDetector.oreAt(chunk,x-x0,y,z-z0,materials);
                    if (ore != VeinDetector.NONE) found.merge(ore.name(),1,Integer::sum);
                }
        var old = chunks.put(cell,found);
        boolean reloaded = unloaded.remove(cell);
        if (!reloaded && found.equals(old)) return;
        if (old != null) old.forEach((name,n) -> counts.merge(name,-n,Integer::sum));
        found.forEach((name,n) -> counts.merge(name,n,Integer::sum));
        publish();
    }

    private void publish() {
        snapshot = new Snapshot(Collections.unmodifiableMap(new TreeMap<>(counts)),chunks.size(),total,!unloaded.isEmpty());
    }
}
