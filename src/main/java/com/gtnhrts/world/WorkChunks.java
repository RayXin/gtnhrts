package com.gtnhrts.world;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/** 当前世界和维度的工作范围。固定范围只包含客户端已加载的区块，框选基地还要逐方块核对边界。 */
public final class WorkChunks {
    public record Cell(int x, int z) {
        public static final int LIMIT = 30_000_000 >> 4;
        public static Cell at(BlockPos3 p) { return new Cell(p.x >> 4, p.z >> 4); }
        public int blockX() { return x << 4; }
        public int blockZ() { return z << 4; }
        public boolean valid() { return x >= -LIMIT && x < LIMIT && z >= -LIMIT && z < LIMIT; }
    }

    private final WorkRange follow;
    private final BlockPos3 origin;
    private final Set<Cell> fixed;
    private final List<PassiveBlacklistStore.Region> bases;
    private final List<Cell> ordered;

    private WorkChunks(WorkRange follow, BlockPos3 origin, Collection<Cell> cells, List<PassiveBlacklistStore.Region> bases) {
        this.follow = Objects.requireNonNull(follow);
        this.origin = origin;
        this.bases = bases;
        fixed = cells == null ? null : Set.copyOf(cells);
        ordered = fixed == null ? List.of() : fixed.stream()
                .sorted(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z)).toList();
    }

    public static WorkChunks following(WorkRange follow) { return new WorkChunks(follow, null, null, null); }

    static WorkChunks forSession(WorkRange follow, boolean requireClaims) {
        return new WorkChunks(follow, null, requireClaims ? Set.of() : null, null);
    }

    static WorkChunks forBases(WorkRange follow, List<StorageAccessConfig.WorkArea> areas) {
        return new WorkChunks(follow, null, Set.of(), areas.stream().filter(StorageAccessConfig.WorkArea::enabled)
                .map(StorageAccessConfig.WorkArea::region).toList());
    }

    /** 先裁到客户端视距，再查询已加载区块。两个远隔的基地之间不做扫描。 */
    WorkChunks loadedBases(Cell center, int distance, Predicate<Cell> loaded) {
        if (!usesBases()) return this;
        var cells = new HashSet<Cell>();
        for (var box : bases) {
            int minX = Math.max(box.minX >> 4, center.x - distance);
            int maxX = Math.min(box.maxX >> 4, center.x + distance);
            int minZ = Math.max(box.minZ >> 4, center.z - distance);
            int maxZ = Math.min(box.maxZ >> 4, center.z + distance);
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    var cell = new Cell(x, z);
                    if (cell.valid()) cells.add(cell);
                }
            }
        }
        cells.removeIf(loaded.negate());
        return cells.equals(fixed) ? this : new WorkChunks(follow, null, cells, bases);
    }

    /** 固定本轮生产的扫描中心。null 的查询只核对静态限制，不能因生产中的走位改变语义。 */
    WorkChunks duringProduction(BlockPos3 start) {
        return isFixed() || origin != null ? this : new WorkChunks(follow, Objects.requireNonNull(start), null, null);
    }

    WorkChunks afterProduction() { return origin == null ? this : following(follow); }
    WorkChunks resized(WorkRange range) { return isFixed() ? this : new WorkChunks(range, origin, null, null); }
    public BlockPos3 productionOrigin() { return origin; }
    public BlockPos3 center(BlockPos3 feet) { return feet == null || origin == null ? feet : origin; }

    /** 零个已确认的认领区块就是空范围。不能退回到附近扫描。 */
    public WorkChunks withClaims(Set<Cell> cells) {
        if (usesBases()) return this;
        if (cells.stream().anyMatch(c -> !c.valid())) throw new IllegalArgumentException("Invalid claim");
        return cells.equals(fixed) ? this : new WorkChunks(follow, null, cells, null);
    }

    public boolean isFixed() { return fixed != null; }
    public boolean usesClaims() { return isFixed() && !usesBases(); }
    public boolean usesBases() { return bases != null; }
    public boolean hasEnabledBase() { return usesBases() && !bases.isEmpty(); }
    public int size() { return isFixed() ? ordered.size() : follow.side * follow.side; }
    public WorkRange followRange() { return follow; }

    public boolean includesChunk(int x, int z) {
        return !isFixed() || fixed.contains(new Cell(x, z));
    }

    public boolean contains(BlockPos3 feet, BlockPos3 pos) {
        if (!isFixed()) return follow.contains(center(feet), pos);
        return pos != null && fixed.contains(Cell.at(pos)) && insideBaseBounds(pos.x, pos.y, pos.z);
    }

    /** 方块扫描已限定到已加载区块，这里只检查区块内的精确边界。 */
    boolean insideBaseBounds(int x, int y, int z) {
        if (!usesBases()) return true;
        for (var box : bases) if (box.contains(x, y, z)) return true;
        return false;
    }

    int scanMinY(BlockPos3 feet) {
        return usesBases() ? Math.max(0, bases.stream().mapToInt(box -> box.minY).min().orElse(0))
                : Math.max(1, center(feet).y - 10);
    }

    int scanMaxY(BlockPos3 feet) {
        return usesBases() ? Math.min(255, bases.stream().mapToInt(box -> box.maxY).max().orElse(0))
                : Math.min(254, center(feet).y + 10);
    }

    /** 直接枚举区块。相隔很远的领地不会触发中间空白区域的扫描。 */
    public List<Cell> cells(BlockPos3 feet) {
        if (isFixed()) return ordered;
        var result = new ArrayList<Cell>(size());
        BlockPos3 center = center(feet);
        int startX = follow.firstBlock(center.x) >> 4;
        int startZ = follow.firstBlock(center.z) >> 4;
        for (int x = startX; x < startX + follow.side; x++) {
            for (int z = startZ; z < startZ + follow.side; z++) {
                var cell = new Cell(x, z);
                if (cell.valid()) result.add(cell);
            }
        }
        return List.copyOf(result);
    }
}
