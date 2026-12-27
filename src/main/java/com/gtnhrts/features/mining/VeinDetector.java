package com.gtnhrts.features.mining;

import com.gtnhrts.client.RtsI18n;
import com.gtnhrts.compat.JourneyMapMarkers;
import com.gtnhrts.compat.VisualProspectingBridge;
import com.gtnhrts.features.mining.math.GtnhOreSimMath;
import com.gtnhrts.features.mining.VeinSurvey.Cell;
import com.gtnhrts.features.mining.VeinSurvey.Column;
import com.gtnhrts.features.mining.VeinSurvey.Deposit;
import com.gtnhrts.features.mining.VeinSurvey.Layer;
import com.gtnhrts.features.mining.VeinSurvey.MapPeak;
import com.gtnhrts.features.mining.VeinSurvey.Ore;
import com.gtnhrts.features.mining.seedcracker.WorldFeatureScanner;
import com.gtnhrts.world.BlockPos3;
import gregtech.common.ores.OreManager;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 世界只在客户端线程按区段读取。后台只接收矿层样本，不持有区块或世界。 */
public final class VeinDetector {
    private static final Ore NONE = new Ore(-1, "", "", 0);
    private static final class Visit {
        final Cell cell;
        final Chunk chunk;
        int scanned = -1;

        Visit(Cell cell, Chunk chunk) { this.cell = cell; this.chunk = chunk; }
    }

    private World world;
    private String language;
    private final Map<Block, Map<Integer, Ore>> materials = new IdentityHashMap<>();
    private final Map<Cell, Visit> loaded = new HashMap<>();
    private final Map<Cell, List<Layer>> samples = new HashMap<>();
    private final ArrayDeque<Visit> queue = new ArrayDeque<>();
    private Visit scanning;
    private Column column;
    private int section, tick, lastBuild;
    private boolean changed;
    private Cell player;
    private CompletableFuture<List<Deposit>> pending;
    private List<Deposit> deposits = List.of();
    private List<Deposit> visible = List.of();
    private String query = "";
    private BlockPos3 focus;
    private Runnable refreshMap = () -> {};

    public void onMapChanged(Runnable listener) { refreshMap = listener; }

    public boolean current(World view) { return view != null && view == world && MiningConfig.detectVeins; }
    public List<Deposit> visible() { return visible; }
    public boolean showHistory(MapPeak peak) {
        return !hasFocus() && !scanned(Cell.at(peak.point.x, peak.point.z)) && peak.matches(query);
    }
    public int loadedCount() { return loaded.size(); }
    public int scannedCount() { return (int) loaded.values().stream().filter(c -> c.scanned >= 0).count(); }
    public boolean scanned(Cell cell) {
        var visit = loaded.get(cell);
        return visit != null && visit.scanned >= 0;
    }
    public boolean hasFocus() { return focus != null; }
    public boolean focused(Deposit d) {
        return focus != null && d.peaks().containsKey(Cell.at(focus.x, focus.z))
                && focus.y >= d.low() && focus.y <= d.top().y;
    }
    public void toggleFocus(Deposit d) {
        focus = d == null || focused(d) ? null : d.top();
        refreshMap.run();
    }

    /** 地图每区块只有一个色块。悬停时显示该矿脉，否则显示此区块最高的一层。 */
    public Map<Cell, Deposit> markers(Deposit hover) {
        return markers(visible, hover, hasFocus());
    }

    private Map<Cell, Deposit> markers(List<Deposit> rows, Deposit hover, boolean isolate) {
        var markers = new HashMap<Cell, Deposit>();
        for (var d : rows) {
            if (isolate && !focused(d) && d != hover) continue;
            for (var cell : d.peaks().keySet()) {
                var old = markers.get(cell);
                if (old == null || d == hover || old != hover && d.peaks().get(cell).y > old.peaks().get(cell).y)
                    markers.put(cell, d);
            }
        }
        return markers;
    }
    public String save(Deposit d) {
        if (!current(Minecraft.getMinecraft().theWorld) || !visible.contains(d))
            return zhEn("矿点已变化，请重新选择", "Vein changed. Select again");
        var p = d.top();
        return JourneyMapMarkers.save(world.provider.dimensionId, d.name() + " Y " + p.y, p.x, p.y, p.z, d.color());
    }

    public String enable(boolean on) {
        MiningConfig.detectVeins = on;
        if (!on) reset();
        else refreshMap.run();
        MiningConfig.save();
        return on ? zhEn("已开启矿脉探测", "Vein detector on") : zhEn("已关闭矿脉探测", "Vein detector off");
    }

    void reset() {
        if (pending != null) pending.cancel(false);
        pending = null;
        world = null;
        player = null;
        focus = null;
        loaded.clear();
        samples.clear();
        queue.clear();
        materials.clear();
        scanning = null;
        column = null;
        deposits = visible = List.of();
        changed = false;
        tick = lastBuild = 0;
        refreshMap.run();
    }

    public void filter(String text) {
        if (text.equals(query)) return;
        query = text;
        focus = null;
        sort(Minecraft.getMinecraft());
        refreshMap.run();
    }

    private void sort(Minecraft mc) {
        if (mc.thePlayer == null || player == null) return;
        var p = mc.thePlayer;
        visible = deposits.stream().filter(d -> d.matches(query))
                .sorted(Comparator.<Deposit, Boolean>comparing(d -> !d.peaks().containsKey(player))
                        .thenComparingDouble(d -> d.distanceSq(p.posX, p.posZ))).toList();
        if (focus != null && visible.stream().noneMatch(this::focused)) focus = null;
    }

    void tick(Minecraft mc, String dimensionName, WorldFeatureScanner history) {
        var lang = RtsI18n.activeLanguageCode();
        if (mc.theWorld != world || !lang.equals(language)) {
            reset();
            world = mc.theWorld;
            language = lang;
            query = MiningConfig.exploration().veins();
        }
        tick++;
        var here = Cell.at((int) Math.floor(mc.thePlayer.posX), (int) Math.floor(mc.thePlayer.posZ));
        boolean moved = !here.equals(player);
        player = here;
        if (moved || tick % 10 == 0) refresh(mc);
        long deadline = System.nanoTime() + 1_250_000L;
        for (int i = 0; i < 32; i++) {
            if (!scanSection(history, dimensionName) || System.nanoTime() >= deadline) break;
        }

        if (pending != null && pending.isDone()) {
            deposits = pending.join();
            pending = null;
            // 搜索和图钉仅影响显示，不能用筛选后的结果改写历史最高点。
            markers(deposits, null, false).forEach((cell, d) -> {
                if (samples.containsKey(cell)) history.rememberPeak(cell, new MapPeak(cell, d));
            });
            sort(mc);
            refreshMap.run();
        } else if (moved || tick % 10 == 0) sort(mc);
        if (changed && pending == null && (lastBuild == 0 || tick - lastBuild >= 4)) {
            var snapshot = Map.copyOf(samples);
            var pool = GtnhOreSimulator.getDimensionPool(world, dimensionName);
            pending = CompletableFuture.supplyAsync(() -> VeinSurvey.locate(snapshot, pool.veins, pool.respectsHeights));
            lastBuild = tick;
            changed = false;
        }
    }

    private void refresh(Minecraft mc) {
        int radius = Math.max(10, Math.min(32, mc.gameSettings.renderDistanceChunks + 1));
        loaded.entrySet().removeIf(entry -> {
            var c = entry.getKey();
            if (Math.abs(c.x() - player.x()) <= radius && Math.abs(c.z() - player.z()) <= radius
                    && GtnhOreSimulator.loadedChunk(world, c.x(), c.z()) == entry.getValue().chunk) return false;
            changed |= samples.remove(c) != null;
            return true;
        });
        if (scanning != null && !loaded.containsKey(scanning.cell)) scanning = null;
        queue.clear();
        var repeat = new ArrayList<Visit>();
        // 脚下优先。远处已经扫过的区块按上次查看时间轮换，避免长时间停留时反复扫描整圈。
        for (int r = 0; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                var cell = new Cell(player.x() + dx, player.z() + dz);
                var visit = loaded.get(cell);
                if (visit == null) {
                    Chunk chunk = GtnhOreSimulator.loadedChunk(world, cell.x(), cell.z());
                    if (chunk == null) continue;
                    visit = new Visit(cell, chunk);
                    loaded.put(cell, visit);
                }
                if (visit == scanning) continue;
                if (visit.scanned < 0 || r == 0 && tick - visit.scanned >= 9) queue.add(visit);
                else if (tick - visit.scanned >= (r <= 1 ? 30 : 300)) repeat.add(visit);
            }
        }
        repeat.sort(Comparator.comparingInt(v -> v.scanned));
        queue.addAll(repeat);
    }

    private boolean scanSection(WorldFeatureScanner history, String dimensionName) {
        if (scanning == null) {
            scanning = queue.poll();
            if (scanning == null) return false;
            section = 0;
            column = new Column();
        }
        var cell = scanning.cell;
        Chunk chunk = scanning.chunk;
        if (GtnhOreSimulator.loadedChunk(world, cell.x(), cell.z()) != chunk) {
            scanning = null;
            return true;
        }
        var sections = chunk.getBlockStorageArray();
        while (section < sections.length && (sections[section] == null || sections[section].isEmpty())) section++;
        if (section < sections.length) {
            int bottom = section++ << 4;
            for (int y = bottom; y < bottom + 16; y++)
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    Block block = chunk.getBlock(x, y, z);
                    if (block == null || block == Blocks.stone || block == Blocks.air || block == Blocks.netherrack
                            || block == Blocks.end_stone || block == Blocks.bedrock) continue;
                    int meta = chunk.getBlockMetadata(x, y, z);
                    var cache = materials.computeIfAbsent(block, k -> new HashMap<>());
                    var ore = cache.get(meta);
                    if (ore == null) {
                        ore = identify(block, meta);
                        cache.put(meta, ore);
                    }
                    if (ore != NONE) column.add(ore, (cell.x() << 4) + x, y, (cell.z() << 4) + z);
                }
            return true;
        }
        var data = column.finish();
        if (data.isEmpty()) {
            changed |= samples.remove(cell) != null;
            changed |= history.rememberPeak(cell, null);
        } else {
            changed |= !data.equals(samples.put(cell, data));
            if (GtnhOreSimMath.isOreChunk(cell.x(), cell.z(), GtnhOreSimulator.getActiveOregenMode())) {
                var pool = GtnhOreSimulator.getDimensionPool(world, dimensionName);
                String name = VeinSurvey.confirmedType(data, pool.veins, pool.respectsHeights);
                if (name != null) VisualProspectingBridge.discover(world, cell.x(), cell.z(), name);
            }
        }
        scanning.scanned = tick;
        scanning = null;
        column = null;
        return true;
    }

    private static Ore identify(Block block, int meta) {
        try (var info = OreManager.getOreInfo(block, meta)) {
            if (info == null || info.material == null || info.isSmall || !info.isNatural) return NONE;
            var m = info.material;
            return new Ore(m.getId(), m.getInternalName(), GtnhOreSimulator.materialDisplayName(m),
                    GtnhOreSimulator.materialColorRgb(m, 0x48DEC4));
        } catch (RuntimeException incompatible) {
            return NONE;
        }
    }
}
