package com.gtnhrts.features.survival;

import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.navigation.world.ToolSet1710;
import com.gtnhrts.production.execution.AreaHarvest;
import com.gtnhrts.production.execution.actions.CollectDropsAction;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.MineBlockAction;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 开工前固定树干坐标，走动、转头和附近树苗长大都不会扩大这次砍伐范围。 */
public final class SlimeTreeHarvest implements FieldAction {
    private static final int RANGE = 16;
    private final ArrayDeque<Tree> trees;
    private final Set<BlockPos3> selected = new HashSet<>();
    private final int total, original;
    private IExecutionStep step;
    private int wait;
    private String error = "";

    record Tree(BlockPos3 root, int height) {}

    private SlimeTreeHarvest(List<Tree> batch, int original) {
        trees = new ArrayDeque<>(batch);
        total = batch.size();
        this.original = original;
        for (var tree : batch) for (int i = 0; i < tree.height; i++) selected.add(tree.root.up(i));
    }

    public static SlimeTreeHarvest ahead(Minecraft mc) {
        var w = mc.theWorld;
        var player = mc.thePlayer;
        var feet = InputOverrideHandler.getPlayerFeet(player);
        var access = StorageAccessConfig.get();
        var batch = survey(feet, player.rotationYaw, p -> trunk(w, p) && access.allowsFieldChange(p),
                p -> soil(w, p) && access.allowsFieldChange(p),
                p -> w.blockExists(p.x, p.y, p.z) && "TConstruct:slime.leaves".equals(id(w, p)),
                p -> {
                    var hit = w.rayTraceBlocks(InputOverrideHandler.getEyePosition(player),
                            Vec3.createVectorHelper(p.x + .5, p.y + .5, p.z + .5));
                    return hit != null && hit.blockX == p.x && hit.blockY == p.y && hit.blockZ == p.z;
                });
        if (batch.isEmpty()) throw new IllegalArgumentException(zhEn("前方 16 格内没找到可砍的史莱姆树。请靠近并面朝长有树冠的树干。",
                "No harvestable slime trees within 16 blocks ahead. Move closer and face a mature trunk."));
        if (player.capabilities.isCreativeMode || WorkSupplies.find(player.inventory.mainInventory,
                s -> AreaHarvest.kind(s) == AreaHarvest.Tool.LUMBER_AXE && !ToolSet1710.isBrokenOrNearBreaking(s)) < 0)
            throw new IllegalArgumentException(zhEn("找到 " + batch.size() + " 棵史莱姆树。请在生存模式带上耐久充足的匠魂伐木斧。",
                    "Found " + batch.size() + " slime trees. Bring a usable Tinkers' Lumber Axe in survival mode."));
        return new SlimeTreeHarvest(batch, player.inventory.currentItem);
    }

    private static String id(World w, BlockPos3 p) {
        return Block.blockRegistry.getNameForObject(w.getBlock(p.x, p.y, p.z));
    }

    private static boolean soil(World w, BlockPos3 p) {
        if (!w.blockExists(p.x, p.y, p.z) || w.getTileEntity(p.x, p.y, p.z) != null) return false;
        var b = w.getBlock(p.x, p.y, p.z);
        return b == Blocks.dirt || b == Blocks.grass || "TConstruct:slime.grass".equals(id(w, p))
                || "TConstruct:CraftedSoil".equals(id(w, p));
    }

    private static boolean trunk(World w, BlockPos3 p) {
        return w.blockExists(p.x, p.y, p.z) && w.getBlockMetadata(p.x, p.y, p.z) == 1
                && "TConstruct:slime.gel".equals(id(w, p)) && w.getTileEntity(p.x, p.y, p.z) == null;
    }

    static List<Tree> survey(BlockPos3 feet, float yaw, Predicate<BlockPos3> trunk, Predicate<BlockPos3> soil,
                             Predicate<BlockPos3> leaf, Predicate<BlockPos3> visible) {
        var batch = new ArrayList<Tree>();
        double fx = -Math.sin(Math.toRadians(yaw)), fz = Math.cos(Math.toRadians(yaw));
        for (int x = -RANGE; x <= RANGE; x++) for (int z = -RANGE; z <= RANGE; z++) {
            double forward = fx * x + fz * z;
            if (forward <= 0 || forward < Math.abs(fz * x - fx * z) || x * x + z * z > RANGE * RANGE) continue;
            for (int y = -4; y <= 4; y++) {
                var p = feet.offset(x, y, z);
                if (p.y < 1 || !trunk.test(p) || !soil.test(p.down())) continue;
                int height = 1;
                while (height <= 8 && trunk.test(p.up(height))) height++;
                if (height < 5 || height > 8) continue;
                int leaves = 0;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    for (int dy = height - 2; dy <= height; dy++)
                        if (leaf.test(p.offset(dx, dy, dz))) leaves++;
                if (leaves >= 5 && (visible.test(p.up()) || visible.test(p) || visible.test(p.up(2))))
                    batch.add(new Tree(p, height));
            }
        }
        batch.sort(Comparator.comparingDouble(t -> feet.distSq(t.root)));
        return batch;
    }

    @Override public Status tick(Minecraft mc) {
        var tree = trees.getFirst();
        var root = tree.root;
        var w = mc.theWorld;
        if (!w.blockExists(root.x, root.y, root.z)) return fail(zhEn("树木所在区块未加载 ", "Unloaded tree at ") + root);
        if (step == null) {
            if (w.isAirBlock(root.x, root.y, root.z)) {
                // 同一斧可能连带砍倒几棵。确认整根树干已消失，再分别检查掉落物。
                for (int i = 1; i < tree.height; i++) if (trunk(w, root.up(i))) {
                    if (++wait < 80) return Status.RUNNING;
                    return fail(zhEn("树干未完全砍倒，请检查伐木斧和领地权限 ", "Trunk remains. Check axe and build access at ") + root);
                }
                step = new CollectDropsAction(root, 4);
            } else {
                step = new MineBlockAction(root, false, true).preserveTerrain()
                        .inArea(new AreaHarvest.Scope(AreaHarvest.Tool.LUMBER_AXE, p -> selected.contains(p) && trunk(w, p)))
                        .withTool(s -> AreaHarvest.kind(s) == AreaHarvest.Tool.LUMBER_AXE,
                                zhEn("匠魂伐木斧，请检查耐久和相连的木材", "Tinkers' Lumber Axe. Check durability and adjoining wood"));
            }
        }
        if (step instanceof MineBlockAction && (!StorageAccessConfig.get().allowsFieldChange(root)
                || !w.isAirBlock(root.x, root.y, root.z) && !trunk(w, root)))
            return fail(zhEn("树干已变化或受保护 ", "Trunk changed or protected at ") + root);
        var result = step.tick(mc);
        if (result == Status.FAILED) return fail(step.getFailureReason());
        if (result == Status.RUNNING) return result;
        boolean collected = step instanceof CollectDropsAction;
        step = null;
        if (collected) {
            trees.remove();
            wait = 0;
            if (trees.isEmpty()) { cancel(mc); return Status.DONE; }
        } else if (!w.isAirBlock(root.x, root.y, root.z)) {
            return fail(zhEn("树根仍在，请检查领地权限 ", "Tree remains. Check access at ") + root);
        }
        return Status.RUNNING;
    }

    @Override public WorkSupplies supplies() { return WorkSupplies.FORESTRY; }
    @Override public String toolId() { return "TConstruct:lumberaxe"; }
    @Override public BlockPos3 focus() { return trees.isEmpty() ? null : trees.getFirst().root; }
    @Override public boolean betweenSteps() { return step == null; }
    @Override public void pause(Minecraft mc) {
        if (step != null) step.cancel(mc);
        step = null;
        NavigationEngine.get().cancel();
    }
    @Override public void cancel(Minecraft mc) {
        pause(mc);
        if (mc != null && mc.thePlayer != null && mc.playerController != null) {
            mc.thePlayer.inventory.currentItem = original;
            mc.playerController.updateController();
        }
    }
    @Override public String getStatusText() {
        return zhEn("采收史莱姆树 ", "Harvest slime trees ") + (total - trees.size()) + "/" + total
                + (step == null ? "" : " · " + step.getStatusText());
    }
    @Override public String getFailureReason() { return error; }
    private Status fail(String reason) { error = reason; return Status.FAILED; }
}
