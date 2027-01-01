package com.gtnhrts.navigation.command;

import com.gtnhrts.world.BlockPos3;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.navigation.command.ScoutRequest.Kind;

/** A live client scan. Never reads a server chunk provider or treats the client's blank chunk as explored. */
public final class ScoutScan {
    record Hit(BlockPos3 pos, String name, int meta, int machine, Entity entity, double distanceSq) {
        BlockPos3 current() { return entity == null ? pos : position(entity); }

        boolean valid(World world) {
            if (entity != null) return entity.isEntityAlive() && world.getEntityByID(entity.getEntityId()) == entity;
            Chunk chunk = world.getChunkFromChunkCoords(pos.x >> 4, pos.z >> 4);
            return loaded(chunk) && equals(blockAt(chunk, pos, distanceSq));
        }

        String label() {
            if (entity != null) return name;
            if (machine >= 0) return "GT #" + machine;
            if (meta == 1 && (name.equals("etfuturum:cave_vine") || name.equals("etfuturum:cave_vine_plant")))
                return zhEn("发光浆果", "Glow berries");
            return name.substring(name.indexOf(':') + 1) + "@" + meta;
        }

        String details() {
            if (entity != null) return name;
            return name + "@" + meta + (machine >= 0 ? "  GT #" + machine : "");
        }
    }

    private record Column(int x, int z, long distanceSq) {}
    private static final Comparator<Hit> NEAREST = Comparator.comparingDouble(Hit::distanceSq)
            .thenComparingInt(h -> h.pos.x).thenComparingInt(h -> h.pos.y).thenComparingInt(h -> h.pos.z);
    private static final int LIMIT = 8;
    private final PriorityQueue<Hit> hits = new PriorityQueue<>(LIMIT, NEAREST.reversed());
    private final Map<Block, Set<Integer>> blocks = new IdentityHashMap<>();
    private final Set<Integer> machines = new HashSet<>();
    private final List<Column> columns = new ArrayList<>();
    private final ScoutRequest request;
    private java.util.function.BiPredicate<Block, Integer> extra;
    private java.util.function.Predicate<BlockPos3> accept;
    private final Map<Block, Map<Integer, Boolean>> matches = new IdentityHashMap<>();

    public static ScoutScan mining(List<String> names, BlockPos3 feet, java.util.function.BiPredicate<Block, Integer> ores,
                                   java.util.function.Predicate<BlockPos3> accept) {
        var scan = new ScoutScan(new ScoutRequest(ScoutRequest.Action.FIND, Kind.BLOCK, names, 128, null, 0), feet);
        scan.extra = ores;
        scan.accept = accept;
        return scan;
    }

    public List<BlockPos3> candidates() { return results().stream().map(Hit::pos).toList(); }

    public boolean matches(Block block, int meta) {
        var metas = blocks.get(block);
        if (metas != null && (metas.contains(-1) || metas.contains(meta))) return true;
        return extra != null && matches.computeIfAbsent(block, ignored -> new java.util.HashMap<>())
                .computeIfAbsent(meta, m -> extra.test(block, m));
    }

    private final BlockPos3 origin;
    private int index, section, loaded;
    private BlockPos3 nearest;

    ScoutScan(ScoutRequest request, BlockPos3 origin) {
        this.request = request;
        this.origin = origin;
        this.nearest = origin;
        if (request.kind() == Kind.BLOCK) for (String name : request.names()) addBlock(name);
        if (request.kind() == Kind.MACHINE) for (String n : request.names()) machines.add(Integer.valueOf(n));
        if (entities()) return;
        int r = request.radius();
        for (int x = (origin.x-r) >> 4; x <= (origin.x+r) >> 4; x++) {
            for (int z = (origin.z-r) >> 4; z <= (origin.z+r) >> 4; z++) {
                int dx = Math.max(0, Math.max(16*x-origin.x, origin.x-16*x-15));
                int dz = Math.max(0, Math.max(16*z-origin.z, origin.z-16*z-15));
                if (dx*dx + dz*dz <= r*r) columns.add(new Column(x, z, dx*dx + dz*dz));
            }
        }
        columns.sort(Comparator.comparingLong(Column::distanceSq));
    }

    private void addBlock(String name) {
        if (name.equals("发光浆果") || name.equalsIgnoreCase("glow_berries") || name.equalsIgnoreCase("etfuturum:glow_berries_item")) {
            addBlock("etfuturum:cave_vine@1");
            addBlock("etfuturum:cave_vine_plant@1");
            return;
        }
        int at = name.lastIndexOf('@');
        int meta = at < 0 ? -1 : ScoutRequest.nonNegative(name.substring(at+1), 65535);
        String id = at < 0 ? name : name.substring(0,at);
        if (id.isBlank()) throw unknown(name);
        Block block = null;
        for (Object key : Block.blockRegistry.getKeys()) {
            String full = key.toString();
            if (full.equalsIgnoreCase(id) || full.equalsIgnoreCase("minecraft:" + id)) {
                block = (Block)Block.blockRegistry.getObject(full);
                break;
            }
        }
        if (block == null) {
            for (Object key : Block.blockRegistry.getKeys()) {
                String full = key.toString();
                var b = (Block)Block.blockRegistry.getObject(full);
                if (full.substring(full.indexOf(':') + 1).equalsIgnoreCase(id) || localized(b, id)) {
                    if (block != null && block != b) throw new IllegalArgumentException(
                            zhEn("存在同名方块，请用 Tab 选择完整注册名 ", "Ambiguous block. Use Tab for the full ID ") + id);
                    block = b;
                }
            }
        }
        if (block == null || Block.getIdFromBlock(block) == 0) throw unknown(name);
        blocks.computeIfAbsent(block, k -> new HashSet<>()).add(meta);
    }

    private static boolean localized(Block block, String id) {
        try { return id.equalsIgnoreCase(block.getLocalizedName()); }
        catch (RuntimeException | LinkageError e) { return false; }
    }

    private static IllegalArgumentException unknown(String name) {
        return new IllegalArgumentException(zhEn("未识别方块，请用 Tab 选择注册名 ", "Unknown block. Use Tab to select an ID ") + name);
    }

    boolean entities() { return request.kind() != Kind.BLOCK && request.kind() != Kind.MACHINE; }
    public boolean complete() { return index == columns.size(); }
    int loadedCount() { return loaded; }
    int missingCount() { return columns.size() - loaded; }
    int scannedCount() { return index; }
    int columnCount() { return columns.size(); }

    public void restart(BlockPos3 feet) {
        hits.clear();
        index = section = loaded = 0;
        nearest = feet;
    }

    List<Hit> results() { return hits.stream().sorted(NEAREST).toList(); }

    static boolean loaded(Chunk c) { return c != null && c.isChunkLoaded && !(c instanceof EmptyChunk) && !c.isEmpty(); }

    // ChunkProviderClient.chunkExists returns true even for its shared EmptyChunk.
    public void advance(World world, Entity self) {
        if (entities()) {
            for (Entity e : world.loadedEntityList) {
                if (e == null || e == self || !e.isEntityAlive()) continue;
                BlockPos3 p = position(e);
                if (!within(p.x, p.z) || !matches(e)) continue;
                String label = e instanceof EntityItem drop ? drop.getEntityItem().getDisplayName() : e.getCommandSenderName();
                offer(new Hit(p, label, -1, -1, e, nearest.distSq(p)));
            }
            return;
        }
        long until = System.nanoTime() + 2_000_000L;
        for (int n = 0; n < 160 && !complete(); n++) {
            Column col = columns.get(index);
            // 采矿只需要下一批最近的目标。后续列即使在同一高度也进不了前八时结束本轮。
            if (accept != null && section == 0 && hits.size() == LIMIT
                    && Math.sqrt(col.distanceSq) > Math.sqrt(hits.peek().distanceSq) + origin.dist(nearest)) {
                index = columns.size();
                break;
            }
            Chunk chunk = world.getChunkFromChunkCoords(col.x, col.z);
            if (!loaded(chunk)) {
                index++;
                section = 0;
            } else if (!machines.isEmpty()) {
                for (var entry : chunk.chunkTileEntityMap.entrySet()) {
                    if (!(entry.getValue() instanceof IGregTechTileEntity gt) || !machines.contains(gt.getMetaTileID())) continue;
                    ChunkPosition p = entry.getKey();
                    int x = 16*col.x + p.chunkPosX, z = 16*col.z + p.chunkPosZ;
                    if (within(x,z)) blockHit(chunk, x, p.chunkPosY, z);
                }
                loaded++;
                index++;
            } else {
                var sections = chunk.getBlockStorageArray();
                var slice = sections[section++];
                if (slice != null && !slice.isEmpty()) scanSection(chunk, slice);
                if (section == sections.length) {
                    index++;
                    loaded++;
                    section = 0;
                }
            }
            if (System.nanoTime() >= until) break;
        }
    }

    private void scanSection(Chunk chunk, ExtendedBlockStorage slice) {
        int baseX = chunk.xPosition << 4, baseZ = chunk.zPosition << 4;
        for (int z=0; z<16; z++) for (int x=0; x<16; x++) {
            if (!within(baseX+x, baseZ+z)) continue;
            for (int y=0; y<16; y++) {
                var block = slice.getBlockByExtId(x,y,z);
                if ((extra != null || blocks.containsKey(block)) && matches(block, slice.getExtBlockMetadata(x,y,z)))
                    blockHit(chunk, baseX+x, slice.getYLocation()+y, baseZ+z);
            }
        }
    }

    boolean within(int x, int z) {
        long dx = (long)x-origin.x, dz = (long)z-origin.z;
        return dx*dx + dz*dz <= request.radius()*request.radius();
    }

    private void blockHit(Chunk chunk, int x, int y, int z) {
        double dx = nearest.x-x, dy = nearest.y-y, dz = nearest.z-z;
        double d = dx*dx + dy*dy + dz*dz;
        if (hits.size() == LIMIT && hits.peek().distanceSq < d) return;
        BlockPos3 p = new BlockPos3(x,y,z);
        if (accept == null || accept.test(p)) offer(blockAt(chunk, p, d));
    }

    private static Hit blockAt(Chunk c, BlockPos3 p, double distanceSq) {
        int x = p.x & 15, z = p.z & 15;
        var block = c.getBlock(x,p.y,z);
        int meta = c.getBlockMetadata(x,p.y,z);
        int machine = c.chunkTileEntityMap.get(new ChunkPosition(x,p.y,z)) instanceof IGregTechTileEntity gt
                ? gt.getMetaTileID() : -1;
        return new Hit(p, Block.blockRegistry.getNameForObject(block), meta, machine, null, distanceSq);
    }

    private void offer(Hit h) {
        hits.offer(h);
        if (hits.size() > LIMIT) hits.poll();
    }

    static BlockPos3 position(Entity e) {
        return new BlockPos3((int)Math.floor(e.posX), (int)Math.floor(e.boundingBox.minY), (int)Math.floor(e.posZ));
    }

    private boolean matches(Entity e) {
        if (request.kind() == Kind.PLAYER && !(e instanceof EntityPlayer)) return false;
        if (request.kind() == Kind.ITEM && !(e instanceof EntityItem)) return false;
        String id = EntityList.getEntityString(e);
        for (String name : request.names()) {
            if (name.equals("*")) return true;
            if (request.kind() == Kind.ITEM) {
                var stack = ((EntityItem)e).getEntityItem();
                String item = Item.itemRegistry.getNameForObject(stack.getItem());
                if (name.equalsIgnoreCase(item) || ("minecraft:"+name).equalsIgnoreCase(item)
                        || name.equalsIgnoreCase(item+"@"+stack.getItemDamage())
                        || ("minecraft:"+name).equalsIgnoreCase(item+"@"+stack.getItemDamage())
                        || name.equalsIgnoreCase(stack.getDisplayName())) return true;
            } else if (name.equalsIgnoreCase(e.getCommandSenderName())) return true;
            else if (request.kind() == Kind.ENTITY) {
                String key = name.toLowerCase(Locale.ROOT);
                if (key.startsWith("minecraft:")) key = key.substring(10);
                if (id != null && (id.equalsIgnoreCase(key) || id.toLowerCase(Locale.ROOT).endsWith("."+key))
                        || e.getClass().getSimpleName().equalsIgnoreCase("Entity"+key)) return true;
            }
        }
        return false;
    }
}
