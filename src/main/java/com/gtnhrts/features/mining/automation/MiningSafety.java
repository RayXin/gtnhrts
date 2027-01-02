package com.gtnhrts.features.mining.automation;

import com.gtnhrts.features.mining.GtnhOreSimulator;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRailBase;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.tileentity.TileEntityMobSpawner;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 记录本次实际打开的空间。放置、封口及照明均在下一次挥锤或走动之前处理。 */
final class MiningSafety {
    final Set<BlockPos3> walls = new HashSet<>();
    final Set<BlockPos3> bypass = new HashSet<>();
    private final Set<BlockPos3> passage = new HashSet<>();
    private final Set<BlockPos3> floor = new LinkedHashSet<>();
    private final Set<BlockPos3> holes = new LinkedHashSet<>();
    final Set<BlockPos3> spawners = new HashSet<>();
    private final Set<BlockPos3> inset = new HashSet<>();
    private final Set<BlockPos3> walked = new HashSet<>();
    private BlockPos3 lastFeet;
    private MiningArea knownRow;
    private boolean changed;
    private final boolean light;
    private BlockPos3 lamp;
    private final Set<BlockPos3> missedLights = new HashSet<>();
    int torches, sealed;

    MiningSafety(boolean light) { this.light = light; }

    private record Tunnel(World world, Set<BlockPos3> path, MiningArea row) implements TunnelSafety.Terrain {
        // 洞穿过本排时封外壁。把洞口堵在断面内会挡住下一锤和回捡路线。
        public boolean passage(BlockPos3 p) {
            return path.contains(p) || row != null && row.contains(p.x,p.y,p.z);
        }
        public boolean air(BlockPos3 p) {
            return loaded(world,p) && world.isAirBlock(p.x,p.y,p.z) && !world.canBlockSeeTheSky(p.x,p.y,p.z);
        }
        public boolean solid(BlockPos3 p) {
            return loaded(world,p) && world.getBlock(p.x,p.y,p.z).isNormalCube();
        }
        public boolean structure(BlockPos3 p) {
            return structureBlock(world.getBlock(p.x,p.y,p.z));
        }
        public boolean torch(BlockPos3 p) {
            var b = world.getBlock(p.x,p.y,p.z);
            return b == Blocks.torch || "TConstruct:decoration.stonetorch".equals(Block.blockRegistry.getNameForObject(b));
        }
    }

    void restoreRow(World world, MiningArea row) {
        if (row.equals(knownRow)) return;
        knownRow = row;
        passage.addAll(TunnelSafety.litPassage(new Tunnel(world,passage,row),row));
    }

    static boolean loaded(World w, BlockPos3 p) {
        return p.y >= 0 && p.y < 256 && GtnhOreSimulator.isSurveyChunkLoaded(w,p.x,p.z);
    }

    private static boolean structureBlock(Block b) {
        return b == Blocks.mob_spawner || b instanceof BlockRailBase || b == Blocks.web || b == Blocks.fence
                || b == Blocks.planks || b == Blocks.ladder || b == Blocks.mossy_cobblestone;
    }

    void observe(World world, BlockPos3 feet) {
        if (feet.equals(lastFeet)) return;
        missedLights.clear();
        changed = true;
        lastFeet = feet;
        walked.add(feet);
        walked.add(feet.up());
        passage.add(feet);
        passage.add(feet.up());
        if (world.isAirBlock(feet.x,feet.y+2,feet.z)) passage.add(feet.up(2));
        if (knownRow != null && knownRow.contains(feet.x,feet.y,feet.z) && !floor.contains(feet))
            opened(world,List.of(feet));
        // 刷怪笼能隔墙刷怪。提前保留笼子周围的岩层，同时让寻路绕行。
        for (Object tile : world.loadedTileEntityList) {
            if (tile instanceof TileEntityMobSpawner cage && !cage.isInvalid())
                spawners.add(new BlockPos3(cage.xCoord,cage.yCoord,cage.zCoord));
        }
    }

    static boolean nearSpawner(Set<BlockPos3> spawners, int x, int y, int z) {
        for (var s : spawners)
            if (Math.abs(s.x-x) <= 5 && Math.abs(s.z-z) <= 5 && Math.abs(s.y-y) <= 3) return true;
        return false;
    }

    boolean protectedAt(World w, BlockPos3 p) {
        if (walls.contains(p) || bypass.contains(p) || !loaded(w,p) || !StorageAccessConfig.get().allowsFieldChange(p)
                || w.getTileEntity(p.x,p.y,p.z) != null || MineProtection.liquidRisk(w,p)
                || w.getTileEntity(p.x,p.y+1,p.z) != null) return true;
        if (nearSpawner(spawners,p.x,p.y,p.z)) return true;
        for (var d : ForgeDirection.VALID_DIRECTIONS) {
            var n = p.offset(d.offsetX,d.offsetY,d.offsetZ);
            if (!loaded(w,n) || structureBlock(w.getBlock(n.x,n.y,n.z))) return true;
        }
        return false;
    }

    // 只包含落锤前经过检查的实心方块，排除原有洞穴。
    void reserve(List<BlockPos3> face) {
        passage.addAll(face);
        holes.removeAll(face);
    }

    void opened(World w, List<BlockPos3> cleared) {
        var terrain = new Tunnel(w,passage,knownRow);
        if (knownRow != null) cleared = TunnelSafety.includeOpenCells(terrain,knownRow,cleared);
        passage.addAll(cleared);
        floor.addAll(cleared);
        for (var p : cleared) {
            for (var d : ForgeDirection.VALID_DIRECTIONS) {
                var neighbor = p.offset(d.offsetX,d.offsetY,d.offsetZ);
                if (walked.contains(neighbor)) floor.add(neighbor);
            }
        }
        holes.addAll(TunnelSafety.openings(terrain,cleared));
        changed = true;
    }

    boolean breached() { return !holes.isEmpty(); }

    // 洞口和内侧都无支撑时留出一格隔离带，寻路和范围锤都不能进入。
    void bypassOpening(BlockPos3 mouth) {
        holes.remove(mouth);
        bypass.add(mouth);
        for (var side : ForgeDirection.VALID_DIRECTIONS)
            bypass.add(mouth.offset(side.offsetX,side.offsetY,side.offsetZ));
        changed = true;
    }

    // 外侧没有可点击的支撑面时，只回填紧贴洞口、本次新挖且没走过的方块。
    boolean insetSeal(World world, BlockPos3 mouth) {
        if (mouth == null || inset.contains(mouth) || !holes.contains(mouth)) return false;
        var inner = new LinkedHashSet<BlockPos3>();
        for (var d : ForgeDirection.VALID_DIRECTIONS) {
            var p = mouth.offset(d.offsetX,d.offsetY,d.offsetZ);
            if (!passage.contains(p) || !world.isAirBlock(p.x,p.y,p.z)) continue;
            if (walked.contains(p) || !floor.contains(p) || !StorageAccessConfig.get().allowsFieldChange(p)) return false;
            inner.add(p);
        }
        if (inner.isEmpty()) return false;
        holes.remove(mouth);
        for (var p : inner) {
            passage.remove(p);
            inset.add(p);
            holes.add(p);
        }
        changed = true;
        return true;
    }

    void sealed(BlockPos3 pos) {
        if (holes.remove(pos) && walls.add(pos)) sealed++;
    }

    private static MineProtection.Floor floor(World w) {
        return new MineProtection.Floor(w,Block.getBlockFromName("TConstruct:decoration.stonetorch"));
    }

    private boolean canLight(Minecraft mc, BlockPos3 p) {
        var w = mc.theWorld;
        return !missedLights.contains(p) && !holes.contains(p) && !bypass.contains(p)
                && w.isAirBlock(p.x,p.y,p.z) && w.getBlock(p.x,p.y-1,p.z).isNormalCube()
                && w.getTileEntity(p.x,p.y-1,p.z) == null && StorageAccessConfig.get().allowsFieldChange(p)
                && InputOverrideHandler.findReachableBlockSideHit(mc,p.down(),ForgeDirection.UP,true) != null;
    }

    MineProtection inspect(Minecraft mc, BlockPos3 feet, BlockPos3 next) {
        if (!changed || floor.isEmpty()) return null;
        changed = false;
        var w = mc.theWorld;
        var terrain = new Tunnel(w,passage,knownRow);
        if ((floor.contains(feet) || floor.contains(feet.up())) && !w.canBlockSeeTheSky(feet.x,feet.y,feet.z)) {
            holes.addAll(TunnelSafety.breach(terrain,feet,next));
            for (var dir : ForgeDirection.VALID_DIRECTIONS) {
                if (dir.offsetY != 0) continue;
                var mouth = feet.offset(dir.offsetX,0,dir.offsetZ);
                if (terrain.passage(mouth) || !terrain.open(mouth)) continue;
                for (int i = 2; i <= 5; i++) {
                    var at = feet.offset(i*dir.offsetX,0,i*dir.offsetZ);
                    if (terrain.structure(at) || terrain.structure(at.up()) || terrain.structure(at.down())) {
                        holes.add(mouth.up());
                        holes.add(mouth);
                        break;
                    }
                    if (!terrain.open(at) || passage.contains(at)) break;
                }
            }
        }
        holes.removeIf(p -> passage.contains(p) || bypass.contains(p) || !w.isAirBlock(p.x,p.y,p.z));
        if (!holes.isEmpty()) return MineProtection.seal(mc,List.copyOf(holes));
        if (!light) return null;
        var view = floor(w);
        var site = MineLighting.choose(view,feet,p -> canLight(mc,p),floor::contains);
        if (site != null) {
            lamp = site;
            return MineProtection.light(mc,site);
        }
        return null;
    }

    void moveLight(BlockPos3 failed) {
        missedLights.add(failed);
        lamp = null;
        changed = true;
    }

    void placed() {
        if (lamp != null) {
            torches++;
            lamp = null;
        }
        changed = true;
    }

    void retry() { changed = true; lamp = null; lastFeet = null; }

    BlockPos3 darkFloor(World w) {
        if (!light) return null;
        var view = floor(w);
        for (var p : floor) {
            if (!loaded(w,p)) return p;
            if (view.support(p.down()) && view.clear(p) && view.clear(p.up()) && view.spawnable(p)
                    && view.light(p) < MineLighting.SAFE_LIGHT) return p;
        }
        return null;
    }
}
