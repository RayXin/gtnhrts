package com.gtnhrts.features.mining;

import com.gtnhrts.features.mining.math.GtnhOreSimMath.VeinDef;
import com.gtnhrts.world.BlockPos3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 按实际收到的矿石合并矿层。GT 的九层分布只用于区分矿种，绝不用于补全未见的坐标。 */
public final class VeinSurvey {
    private VeinSurvey() {}

    public record Cell(int x, int z) {
        public static Cell at(int blockX, int blockZ) { return new Cell(blockX >> 4, blockZ >> 4); }
    }

    record Ore(int id, String key, String name, int rgb) {}
    record Layer(Ore ore, BlockPos3 point, int count) {}

    /** 每区块每种矿每个 Y 只留一块实物。优先取靠近区块中心的那块，方便从地表定位。 */
    static final class Column {
        private final Map<Long, Layer> layers = new LinkedHashMap<>();

        void add(Ore ore, int x, int y, int z) {
            long key = ((long) ore.id << 8) | y;
            Layer old = layers.get(key);
            var point = old == null || centerDistance(x, z) < centerDistance(old.point.x, old.point.z)
                    ? new BlockPos3(x, y, z) : old.point;
            layers.put(key, new Layer(ore, point, old == null ? 1 : old.count + 1));
        }

        private static int centerDistance(int x, int z) {
            int dx = (x & 15) * 2 - 15, dz = (z & 15) * 2 - 15;
            return dx * dx + dz * dz;
        }

        List<Layer> finish() { return List.copyOf(layers.values()); }
    }

    public record Deposit(String name, String materials, String search, int color, int blocks, int low,
                          BlockPos3 top, Map<Cell, BlockPos3> peaks) {
        public Cell cell() { return Cell.at(top.x, top.z); }
        public boolean matches(String query) { return match(search, query); }

        public double distanceSq(double x, double z) {
            double dx = top.x + .5 - x, dz = top.z + .5 - z;
            return dx * dx + dz * dz;
        }
    }

    /** 离开区块后，地图只保留当地最高点和筛选信息。整条矿脉只在最高点标名称。 */
    public static final class MapPeak {
        public final BlockPos3 point;
        public final String label;
        public final int color;
        private final String search;

        public MapPeak(Cell cell, Deposit d) {
            point = d.peaks.get(cell);
            label = d.cell().equals(cell) ? d.name : "";
            color = d.color;
            search = d.search;
        }
        public boolean valid() {
            return point != null && point.y >= 0 && point.y <= 255 && label != null && search != null;
        }
        public boolean matches(String query) { return match(search, query); }
        public boolean sameAs(MapPeak other) {
            return other != null && point.equals(other.point) && label.equals(other.label)
                    && color == other.color && search.equals(other.search);
        }
    }

    private static boolean match(String search, String query) {
        if (query.isBlank()) return true;
        for (String word : query.toLowerCase(Locale.ROOT).split("\\s+"))
            if (!search.contains(word)) return false;
        return true;
    }

    private record Band(VeinDef definition, int bottom, int material) {
        boolean contains(Layer row) {
            int level = row.point.y - bottom;
            if (level < 0 || level > 8) return false;
            int id = row.ore.id;
            if (definition == null) return material == id;
            return id == definition.sporadicId || id == definition.primaryId && level >= 5
                    || id == definition.secondaryId && level <= 3
                    || id == definition.betweenId && level >= 3 && level <= 6;
        }
    }

    /** 从最密的矿层向相邻区块扩张。只在同一高度带内合并，中间缺区块时分别标记。 */
    static List<Deposit> locate(Map<Cell, List<Layer>> columns, List<VeinDef> types, boolean heightLimits) {
        List<Layer> rows = new ArrayList<>();
        columns.values().forEach(rows::addAll);
        rows.sort(Comparator.comparingInt(Layer::count).reversed().thenComparingInt(l -> l.point.x)
                .thenComparingInt(l -> l.point.z).thenComparingInt(l -> l.point.y));
        Set<Layer> used = new HashSet<>();
        List<Deposit> deposits = new ArrayList<>();
        for (Layer seed : rows) {
            if (used.contains(seed)) continue;
            var cell = Cell.at(seed.point.x, seed.point.z);
            var neighbors = new ArrayList<Layer>();
            for (var other : adjacent(cell)) {
                var column = columns.get(other);
                if (column != null) for (Layer row : column)
                    if (!used.contains(row) && Math.abs(seed.point.y - row.point.y) <= 8) neighbors.add(row);
            }
            var bands = classify(seed, neighbors, types, heightLimits);
            var pending = new ArrayDeque<Cell>();
            var visited = new HashSet<Cell>();
            var peaks = new LinkedHashMap<Cell, BlockPos3>();
            var totals = new HashMap<Ore, Integer>();
            int low = 256, count = 0;
            BlockPos3 top = seed.point;
            pending.add(cell);
            while (!pending.isEmpty()) {
                Cell next = pending.remove();
                if (!visited.add(next)) continue;
                var column = columns.get(next);
                if (column == null) continue;
                for (Layer row : column) {
                    if (used.contains(row) || !includes(bands, row)) continue;
                    used.add(row);
                    totals.merge(row.ore, row.count, Integer::sum);
                    count += row.count;
                    low = Math.min(low, row.point.y);
                    if (row.point.y > top.y) top = row.point;
                    peaks.merge(next, row.point, (a, b) -> a.y >= b.y ? a : b);
                }
                if (peaks.containsKey(next)) pending.addAll(adjacent(next));
            }
            var band = bands.get(0);
            var ores = new ArrayList<>(totals.keySet());
            ores.sort(Comparator.<Ore>comparingInt(totals::get).reversed().thenComparing(Ore::key));
            String names = String.join(" / ", ores.stream().map(Ore::name).toList());
            String name = band.definition == null ? names : band.definition.displayName;
            int rgb = band.definition == null ? ores.get(0).rgb : band.definition.primaryColor;
            String keys = String.join(" ", ores.stream().map(Ore::key).toList());
            String search = name + " " + names + " " + keys + (band.definition == null ? "" : " " + band.definition.internalName);
            deposits.add(new Deposit(name, names, search.toLowerCase(Locale.ROOT), rgb, count, low, top, Map.copyOf(peaks)));
        }
        return List.copyOf(deposits);
    }

    /** 永久标记只认矿脉中心区块内同一组上下矿层，边缘和重叠矿点留作本地显示。 */
    static String confirmedType(List<Layer> rows, List<VeinDef> types, boolean heightLimits) {
        if (rows.size() < 4) return null;
        Layer seed = rows.stream().max(Comparator.comparingInt(Layer::count)).orElseThrow();
        for (Band band : classify(seed, rows, types, heightLimits)) {
            var v = band.definition;
            if (v == null || v.internalName.isBlank()) return null;
            int upper = 0, lower = 0, matched = 0, unrelated = 0;
            for (var row : rows) {
                // 同一区块常有零散绿宝石、钴或下界石英，不能把它们并入矿脉。
                if (!band.contains(row)) {
                    unrelated += row.count;
                    continue;
                }
                matched += row.count;
                int y = row.point.y - band.bottom;
                if (y >= 5 && row.ore.id == v.primaryId) upper += row.count;
                if (y <= 3 && row.ore.id == v.secondaryId) lower += row.count;
            }
            if (upper >= 4 && lower >= 4 && matched >= 4 * unrelated) return v.internalName;
        }
        return null;
    }

    private static List<Cell> adjacent(Cell cell) {
        var cells = new ArrayList<Cell>(9);
        for (int x = cell.x - 1; x <= cell.x + 1; x++)
            for (int z = cell.z - 1; z <= cell.z + 1; z++) cells.add(new Cell(x, z));
        return cells;
    }

    // 稀疏边缘可能只看到两三层。在读到更远的矿石前，不要随意固定矿脉底部。
    private static boolean includes(List<Band> bands, Layer row) {
        if (bands.size() == 1) return bands.get(0).contains(row);
        for (var band : bands) if (band.contains(row)) {
            bands.removeIf(candidate -> !candidate.contains(row));
            return true;
        }
        return false;
    }

    private static List<Band> classify(Layer seed, Collection<Layer> local, List<VeinDef> types, boolean heightLimits) {
        int bestScore = 0, bestSingle = 0;
        var best = new ArrayList<Band>();
        var single = new ArrayList<Band>();
        boolean tied = false;
        for (int bottom = seed.point.y - 8; bottom <= seed.point.y; bottom++) {
            var one = new Band(null, bottom, seed.ore.id);
            int amount = 0;
            for (var r : local) if (one.contains(r)) amount += r.count;
            if (amount > bestSingle) {
                single.clear();
                bestSingle = amount;
            }
            if (amount == bestSingle) single.add(one);
            for (var v : types) {
                if (heightLimits && (bottom < v.minY - 1 || bottom > v.maxY - 7)) continue;
                var band = new Band(v, bottom, seed.ore.id);
                if (!band.contains(seed)) continue;
                int score = 0;
                boolean mixed = false;
                for (var row : local) {
                    if (!band.contains(row)) continue;
                    score += row.count;
                    if (row.ore.id != seed.ore.id) mixed = true;
                }
                if (!mixed && (different(v.primaryId, seed) || different(v.secondaryId, seed)
                        || different(v.betweenId, seed) || different(v.sporadicId, seed))) continue;
                if (score > bestScore) {
                    best.clear();
                    bestScore = score;
                    tied = false;
                }
                if (score == bestScore) {
                    if (best.isEmpty() || best.get(0).definition == v) best.add(band);
                    else tied = true;
                }
            }
        }
        // 单一矿种和同分候选只报实测材料，不能凭注册顺序给矿脉命名。
        return best.isEmpty() || tied || bestScore < bestSingle ? single : best;
    }

    /** 按矿点附近的实物判定同脉矿种，沿用地图对重叠矿层的分类。 */
    public static java.util.function.Predicate<BlockPos3> family(net.minecraft.world.World world, BlockPos3 start) {
        var block = world.getBlock(start.x, start.y, start.z);
        int meta = world.getBlockMetadata(start.x, start.y, start.z);
        var ore = VeinDetector.identify(block, meta);
        if (ore == VeinDetector.NONE)
            return p -> world.getBlock(p.x,p.y,p.z) == block && world.getBlockMetadata(p.x,p.y,p.z) == meta;
        var column = new Column();
        var cache = new java.util.IdentityHashMap<net.minecraft.block.Block, Map<Integer, Ore>>();
        java.util.function.Function<BlockPos3, Ore> read = p -> {
            var b = world.getBlock(p.x,p.y,p.z);
            return cache.computeIfAbsent(b, key -> new HashMap<>()).computeIfAbsent(
                    world.getBlockMetadata(p.x,p.y,p.z), m -> VeinDetector.identify(b, m));
        };
        for (int x = start.x - 8; x <= start.x + 8; x++) for (int z = start.z - 8; z <= start.z + 8; z++) {
            if (!GtnhOreSimulator.isSurveyChunkLoaded(world,x,z)) continue;
            for (int y = Math.max(1,start.y - 8); y <= Math.min(254,start.y + 8); y++) {
                var sample = read.apply(new BlockPos3(x,y,z));
                if (sample != VeinDetector.NONE) column.add(sample,x,y,z);
            }
        }
        var pool = GtnhOreSimulator.getDimensionPool(world, GtnhOreSimulator.getDimensionName(world));
        var bands = classify(new Layer(ore,start,1), column.finish(), pool.veins, pool.respectsHeights);
        return p -> {
            var sample = read.apply(p);
            if (sample == VeinDetector.NONE) return false;
            return includes(bands, new Layer(sample,p,1));
        };
    }

    private static boolean different(int id, Layer seed) { return id >= 0 && id != seed.ore.id; }
}
