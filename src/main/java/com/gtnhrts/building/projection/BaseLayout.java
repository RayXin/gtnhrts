package com.gtnhrts.building.projection;

import com.gtnhrts.building.projection.ProjectionMath.Facing;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.List;
import java.util.function.Predicate;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 入口正对三格宽的通道。两只大箱之间留一格，箱体外沿也留空，避免与已有箱子相连。 */
record BaseLayout(BlockPos3 entrance, Facing forward) {
    enum Part { CHEST, BENCH, FURNACE }
    record Placement(Part part, BlockPos3 pos) {}
    record Zone(String name, BlockPos3 a, BlockPos3 b) {}

    static BaseLayout find(Minecraft mc) {
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        return find(feet, mc.thePlayer.rotationYaw, p -> open(mc.theWorld, p));
    }

    static BaseLayout find(BlockPos3 feet, float yaw, Predicate<BlockPos3> open) {
        var facing = ProjectionMath.facingFromRotateSteps(2, yaw);
        var checked = new java.util.HashMap<BlockPos3,Boolean>();
        Predicate<BlockPos3> clear = p -> checked.computeIfAbsent(p,open::test);
        for (int turn : new int[]{0,1,3,2}) {
            var site = search(feet,ProjectionMath.rotateClockwise(facing,turn),clear);
            if (site!=null) return site;
        }
        return null;
    }

    private static BaseLayout search(BlockPos3 feet,Facing facing,Predicate<BlockPos3> open) {
        var start = new BaseLayout(feet, facing);
        for (int distance = 2; distance <= 18; distance++) {
            for (int offset : new int[] {0, -1, 1, -2, 2, -3, 3, -4, 4, -5, 5, -6, 6, -7, 7, -8, 8}) {
                if (Math.abs(offset) > distance) break;
                var site = new BaseLayout(start.at(offset, distance), facing);
                if (site.clear(open)) return site;
            }
        }
        return null;
    }

    private static boolean open(World w, BlockPos3 p) {
        if (p.y < 1 || p.y > 254 || !w.blockExists(p.x, p.y, p.z)
                || !w.isAirBlock(p.x, p.y, p.z) || !w.isAirBlock(p.x, p.y + 1, p.z)
                || !w.isSideSolid(p.x, p.y - 1, p.z, ForgeDirection.UP)
                || w.getTileEntity(p.x, p.y - 1, p.z) != null) return false;
        var access = StorageAccessConfig.get();
        return access.allowsFieldChange(p) && access.allowsFieldChange(p.down());
    }

    boolean clear(World w) { return clear(p -> open(w, p)); }

    boolean clear(Predicate<BlockPos3> open) {
        for (int depth = 0; depth < 9; depth++) for (int x = -3; x <= 3; x++)
            if (!open.test(at(x, depth))) return false;
        return true;
    }

    BlockPos3 at(int right, int depth) {
        return entrance.offset(forward.dx * depth - forward.dz * right, 0, forward.dz * depth + forward.dx * right);
    }

    List<Placement> placements() {
        return List.of(new Placement(Part.CHEST, at(-2, 1)), new Placement(Part.CHEST, at(-2, 2)),
                new Placement(Part.CHEST, at(-2, 4)), new Placement(Part.CHEST, at(-2, 5)),
                new Placement(Part.BENCH, at(2, 1)),
                new Placement(Part.FURNACE, at(2, 4)), new Placement(Part.FURNACE, at(2, 5)));
    }

    List<Zone> zones() {
        return List.of(new Zone(zhEn("仓储", "Storage"), at(-3, 0), at(-2, 5)),
                new Zone(zhEn("合成", "Crafting"), at(2, 0), at(3, 2)),
                new Zone(zhEn("熔炼", "Smelting"), at(2, 3), at(3, 5)),
                new Zone(zhEn("预留机位", "Expansion"), at(-3, 6), at(3, 8)));
    }

    String label() {
        return zhEn("起步基地 7×9，入口 ", "7×9 starter base, entrance ") + entrance
                + zhEn("。左侧两组大箱，右侧工作台和两台熔炉，后方预留 7×3 机位", ". Two double chests on the left, a bench and two furnaces on the right, 7×3 expansion at the back");
    }

    List<GhostProjection> ghosts(int dimension) {
        String name = zhEn("起步基地", "Starter base");
        return placements().stream().map(place -> {
            var block = switch (place.part) {
                case CHEST -> Blocks.chest;
                case BENCH -> Blocks.crafting_table;
                case FURNACE -> Blocks.furnace;
            };
            var stack = new ItemStack(block);
            return new GhostProjection(place.pos, ItemKeyAdapter.fromStack(stack), stack, ForgeDirection.UNKNOWN, name, dimension);
        }).toList();
    }
}
