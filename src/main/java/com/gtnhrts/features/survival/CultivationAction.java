package com.gtnhrts.features.survival;

import com.gtnhrts.production.execution.AreaHarvest;
import com.gtnhrts.production.execution.GtnhToolMatcher;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.navigation.world.ToolSet1710;
import com.gtnhrts.production.execution.actions.CollectDropsAction;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.MineBlockAction;
import com.gtnhrts.production.execution.actions.StorageFetchAction;
import com.gtnhrts.production.execution.actions.StorageSearch;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.IPlantable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Set;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 每轮先记录树根。范围工具一次砍倒多棵树时，原来的树位仍要逐个补种。 */
public final class CultivationAction implements FieldAction {
    private enum Phase { SCAN, TILL, HARVEST, PRUNE, FELL, PLANT, COLLECT, FETCH, LEAVE }

    private final WorkArea area;
    private final WorkSupplies work;
    private final int passes;
    private final ItemStack seed;
    private final String tool, log;
    private final Deque<BlockPos3> cells = new ArrayDeque<>();
    private final Set<BlockPos3> roots = new LinkedHashSet<>();
    private Phase phase = Phase.SCAN;
    private IExecutionStep step;
    private StorageSearch hoes;
    private BlockPos3 at;
    private BlockPos3 trimming;
    private int rounds, planted, harvested, wait, attempts, original = -1;
    private String problem = "";
    private java.util.function.BooleanSupplier quota;
    private boolean planting;

    public CultivationAction until(java.util.function.BooleanSupplier enough) {
        quota=enough;
        return this;
    }

    public CultivationAction(WorkArea area, int passes, ItemStack seed, String tool, String log) {
        this(area, passes, seed, tool, log, tool.isEmpty() ? WorkSupplies.FARM : WorkSupplies.FORESTRY);
    }

    public static CultivationAction resin(WorkArea area, int passes) {
        return new CultivationAction(area, passes, null, "IC2:itemTreetap", "", WorkSupplies.RESIN);
    }

    private CultivationAction(WorkArea area, int passes, ItemStack seed, String tool, String log, WorkSupplies work) {
        this.work = work;
        this.area = area;
        this.passes = passes;
        this.seed = seed;
        this.tool = tool;
        this.log = log;
        if (passes < 0 || passes > 1000 || (work == WorkSupplies.RESIN ? area.height() > 5 : area.height() != 1) || (forest()
                ? seed == null || !(seed.getItem() instanceof ItemBlock)
                : seed != null && !(seed.getItem() instanceof IPlantable))) throw new IllegalArgumentException("plant");
    }

    private boolean forest() { return work == WorkSupplies.FORESTRY; }
    @Override public String toolId() { return tool; }
    @Override public WorkSupplies supplies() { return work; }
    @Override public BlockPos3 focus() { return at; }
    @Override public boolean betweenSteps() { return step == null; }
    @Override public boolean canPause() { return !(step instanceof StorageFetchAction); }

    private boolean trunk(World w, BlockPos3 p) {
        Block b = w.getBlock(p.x, p.y, p.z);
        if (!b.isWood(w, p.x, p.y, p.z) || w.getTileEntity(p.x, p.y, p.z) != null) return false;
        String id = Block.blockRegistry.getNameForObject(b);
        int meta = w.getBlockMetadata(p.x, p.y, p.z);
        if (!log.isEmpty()) return log.equals(id);
        String sapling = ItemKeyAdapter.getCachedRegistryId(seed.getItem());
        if ("TConstruct:slime.sapling".equals(sapling)) return "TConstruct:slime.gel".equals(id) && meta == 1;
        return "minecraft:sapling".equals(sapling)
                && (b == Blocks.log || b == Blocks.log2) && (meta & 3) + (b == Blocks.log2 ? 4 : 0) == seed.getItemDamage();
    }

    private boolean canopy(World world, BlockPos3 pos) {
        int height = 1;
        while (height <= 32 && trunk(world, pos.up(height))) height++;
        if (height < 2 || height > 32) return false;
        int leaves = 0;
        for (int y = height - 1; y <= height + 1; y++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var p = pos.offset(dx, y, dz);
            if (world.getBlock(p.x, p.y, p.z).isLeaves(world, p.x, p.y, p.z) && ++leaves >= 3) return true;
        }
        return false;
    }

    private static boolean branchCutter(ItemStack stack) {
        return stack != null && stack.getItemDamage() == 30
                && "gregtech:gt.metatool.01".equals(ItemKeyAdapter.getCachedRegistryId(stack.getItem()))
                && !ToolSet1710.isBrokenOrNearBreaking(stack);
    }

    private boolean naturalLeaves(World w, BlockPos3 p) {
        var b = w.getBlock(p.x, p.y, p.z);
        if (b != Blocks.leaves && b != Blocks.leaves2) return false;
        int meta = w.getBlockMetadata(p.x, p.y, p.z);
        return (meta & 4) == 0 && (meta & 3) + (b == Blocks.leaves2 ? 4 : 0) == seed.getItemDamage();
    }

    // 只剪选区内自然长出的同种下层树叶，保留用来确认树冠的顶部三层。
    private BlockPos3 lowerLeaves(Minecraft mc) {
        var w = mc.theWorld;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        BlockPos3 best = null;
        for (var root : roots) {
            int height = 0;
            while (height <= 32 && trunk(w, root.up(height))) height++;
            for (int y = 1; y < Math.min(height - 1, 5); y++) {
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                    var p = root.offset(x, y, z);
                    if (!area.includesColumn(p) || best != null && feet.distSq(p) >= feet.distSq(best)
                            || !StorageAccessConfig.get().allowsFieldChange(p)) continue;
                    if (naturalLeaves(w, p)) best = p;
                }
            }
        }
        return best;
    }

    private boolean contained(World w) {
        Deque<BlockPos3> check = new ArrayDeque<>(roots);
        Set<BlockPos3> checked = new LinkedHashSet<>(roots);
        while (!check.isEmpty()) {
            var center = check.remove();
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = -1; y <= 1; y++) {
                var p = center.offset(x, y, z);
                if (p.y < area.origin().y || !checked.add(p)) continue;
                if (!w.blockExists(p.x, p.y, p.z)) return false;
                if (!w.getBlock(p.x, p.y, p.z).isWood(w, p.x, p.y, p.z)) continue;
                if (!area.includesColumn(p) || !trunk(w, p) || !StorageAccessConfig.get().allowsFieldChange(p)
                        || p.y > area.origin().y + 32
                        || p.y == area.origin().y && !roots.contains(p) || checked.size() > 32768) return false;
                check.add(p);
            }
        }
        return true;
    }

    private boolean soil(World world, BlockPos3 pos) {
        Block below = world.getBlock(pos.x, pos.y - 1, pos.z);
        if (forest()) return below == Blocks.dirt || below == Blocks.grass
                || "TConstruct:slime.grass".equals(Block.blockRegistry.getNameForObject(below));
        if (seed == null) return false;
        return plant(world, pos) == Blocks.nether_wart ? below == Blocks.soul_sand : below == Blocks.farmland;
    }

    private Block plant(World world, BlockPos3 pos) {
        if (forest()) return ((ItemBlock) seed.getItem()).field_150939_a;
        return ((IPlantable) seed.getItem()).getPlant(world, pos.x, pos.y, pos.z);
    }

    @Override public Status tick(Minecraft mc) {
        if (original < 0) original = mc.thePlayer.inventory.currentItem;
        if (wait > 0) { wait--; return Status.RUNNING; }
        if (step != null) return advance(mc);
        // 必须完成本次砍伐的补种再停，不能让下一棵树抢在核对产量之前开工。
        if (quota!=null && !planting && quota.getAsBoolean()) {
            cancel(mc);
            return Status.DONE;
        }
        var w = mc.theWorld;
        if (cells.isEmpty()) {
            if ((forest() || work == WorkSupplies.RESIN) && rounds > 0) {
                var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
                if (area.columnDistance(feet) < 3 || phase == Phase.LEAVE) return leaveGrove(mc, feet);
            }
            if (passes > 0 && rounds >= passes) { cancel(mc); return Status.DONE; }
            rounds++;
            roots.clear();
            for (int layer = 0; layer < area.height(); layer++) {
                for (var pos : area.layer(layer)) {
                    if (!w.blockExists(pos.x, pos.y, pos.z)) return fail(zhEn("地块未加载 ", "Area not loaded at ") + pos);
                    if (work == WorkSupplies.RESIN && !TendCropAction.wet(w, pos)) continue;
                    if (forest() && soil(w, pos) && trunk(w, pos) && canopy(w, pos)) roots.add(pos);
                    cells.add(pos);
                }
            }
            if (forest() && !contained(w)) return fail(zhEn("树干与选区外的木材相连，请调整林场范围", "Connected wood crosses the grove boundary"));
            if (rounds > 1) { wait = 200; return Status.RUNNING; }
            if (cells.isEmpty()) return Status.RUNNING;
        }
        at = cells.peek();
        if (!w.blockExists(at.x, at.y, at.z)) return fail(zhEn("地块未加载 ", "Area not loaded at ") + at);
        if (!StorageAccessConfig.get().allowsFieldChange(at) || !StorageAccessConfig.get().allowsFieldChange(at.down()))
            return fail(zhEn("地块受保护 ", "Protected plot at ") + at);
        Block current = w.getBlock(at.x, at.y, at.z);
        int meta = w.getBlockMetadata(at.x, at.y, at.z);
        if (work == WorkSupplies.RESIN)
            return TendCropAction.wet(w, at) ? start(Phase.HARVEST, TendCropAction.tap(at, current, meta)) : next();
        if (!forest() && TendCropAction.mature(current, meta))
            return start(Phase.HARVEST, new TendCropAction(at, null, current));
        if (forest() && roots.contains(at) && trunk(w, at)) {
            if (!canopy(w, at) || !contained(w)) return fail(zhEn("树木结构已改变 ", "Tree changed at ") + at);
            int missing = roots.size() - FieldMaterials.count(mc, seed);
            if (missing > 0) return fetch(mc, missing);
            return start(Phase.FELL, new MineBlockAction(at, false, true).preserveTerrain()
                    .inArea(new AreaHarvest.Scope(AreaHarvest.Tool.LUMBER_AXE, p ->
                            area.includesColumn(p) && p.y >= at.y && p.y <= at.y + 32 && trunk(w, p)
                                    && (p.y > at.y || roots.contains(p))))
                    .withTool(WorkSupplies.FORESTRY.requiredTool(tool, null, mc.thePlayer.inventory.mainInventory), tool));
        }
        if (current == Blocks.air && seed != null) {
            var below = w.getBlock(at.x, at.y - 1, at.z);
            if (!forest() && (below == Blocks.dirt || below == Blocks.grass) && plant(w, at) != Blocks.nether_wart) {
                int slot = GtnhToolMatcher.preferredToolSlot(mc.thePlayer.inventory.mainInventory,
                        GtnhToolMatcher::isTillingTool);
                if (slot < 0) {
                    if (hoes == null) hoes = StorageSearch.forTool(GtnhToolMatcher::isTillingTool);
                    var replacement = hoes.inWorkspace(mc, 1);
                    if (replacement == null) return fail(zhEn("需要一把锄头 ", "Need a hoe at ") + at);
                    return start(Phase.FETCH, replacement);
                }
                hoes = null;
                return start(Phase.TILL, new TendCropAction(at.down(), mc.thePlayer.inventory.mainInventory[slot].copy(), Blocks.farmland));
            }
            if (soil(w, at)) {
                if (FieldMaterials.count(mc, seed) <= 0) return fetch(mc, cells.size());
                var crop = plant(w, at);
                if (crop == null || crop == Blocks.air || !crop.canPlaceBlockAt(w, at.x, at.y, at.z))
                    return fail(zhEn("这里无法种植 ", "Cannot plant at ") + at);
                return start(Phase.PLANT, forest() ? FieldMaterials.place(mc, at, seed) : new TendCropAction(at, seed, crop));
            }
        }
        return next();
    }

    // 树苗可能在等待下一轮或离线时长大，停在树冠下会被方块挤出。
    private Status leaveGrove(Minecraft mc, BlockPos3 feet) {
        var engine = NavigationEngine.get();
        if (phase == Phase.LEAVE) {
            if (engine.isBusy()) return Status.RUNNING;
            if (area.columnDistance(feet) < 3)
                return fail(zhEn("没有走出林场，请移到树冠外", "Move outside the canopy before waiting"));
            phase = Phase.SCAN;
            return Status.RUNNING;
        }
        var exits = new java.util.ArrayList<BlockPos3>();
        var w = mc.theWorld;
        for (int x = -4; x < area.width() + 4; x++) for (int z = -4; z < area.length() + 4; z++) {
            var p = area.origin().offset(x, 0, z);
            if (area.columnDistance(p) < 3 || !InputOverrideHandler.isStandableTile(w, p.x, p.y, p.z)
                    || !w.isAirBlock(p.x, p.y, p.z) || !w.isAirBlock(p.x, p.y + 1, p.z)
                    || !w.isAirBlock(p.x, p.y + 2, p.z)) continue;
            exits.add(p);
        }
        if (exits.isEmpty()) return fail(zhEn("请在林场外留一条平坦通道", "Leave a clear path outside the grove"));
        exits.sort(java.util.Comparator.comparingDouble(feet::distSq));
        phase = Phase.LEAVE;
        at = null;
        engine.setGoalAndPath(Goals.composite(exits.stream().limit(40).map(Goals::block).toList()), false, false, false);
        return Status.RUNNING;
    }

    private Status next() {
        roots.remove(at);
        cells.remove();
        attempts = 0;
        return Status.RUNNING;
    }

    private Status fetch(Minecraft mc, int amount) {
        var action = FieldMaterials.fetch(mc, seed, amount);
        if (action == null && forest() && !roots.isEmpty() && seed.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.sapling)) {
            if (WorkSupplies.find(mc.thePlayer.inventory.mainInventory, CultivationAction::branchCutter) < 0)
                action = SupplyTrip.fetchNearby(mc, CultivationAction::branchCutter, 1);
            else if ((trimming = lowerLeaves(mc)) != null)
                return start(Phase.PRUNE, new MineBlockAction(trimming, false, true).preserveTerrain()
                        .withTool(CultivationAction::branchCutter, zhEn("剪枝器", "Branch Cutter")));
        }
        if (action == null || ++attempts > 64) return fail(zhEn("缺少补种材料 ", "Missing planting stock ") + seed.getDisplayName());
        return start(Phase.FETCH, action);
    }

    private Status start(Phase state, IExecutionStep action) {
        phase = state;
        step = action;
        return Status.RUNNING;
    }

    private Status advance(Minecraft mc) {
        if (phase == Phase.PRUNE && (!StorageAccessConfig.get().allowsFieldChange(trimming)
                || !mc.theWorld.blockExists(trimming.x, trimming.y, trimming.z)
                || !mc.theWorld.isAirBlock(trimming.x, trimming.y, trimming.z) && !naturalLeaves(mc.theWorld, trimming)))
            return fail(zhEn("树叶已变化或受保护 ", "Leaves changed or protected at ") + trimming);
        if (phase == Phase.FELL && (!StorageAccessConfig.get().allowsFieldChange(at)
                || !mc.theWorld.blockExists(at.x, at.y, at.z)
                || !mc.theWorld.isAirBlock(at.x, at.y, at.z) && !trunk(mc.theWorld, at)))
            return fail(zhEn("树干已变化或受保护 ", "Tree changed or protected at ") + at);
        var result = step.tick(mc);
        if (result == Status.FAILED) return fail(step.getFailureReason());
        if (result != Status.DONE) return result;
        step = null;
        var finished = phase;
        phase = Phase.SCAN;
        if (finished == Phase.PRUNE) {
            wait = 8;
            return start(Phase.COLLECT, new CollectDropsAction(new BlockPos3(trimming.x, at.y, trimming.z), 3));
        }
        if (finished == Phase.FELL) {
            planting=true;
            harvested++;
            wait = 15;
            return start(Phase.COLLECT, new CollectDropsAction(at, 4));
        }
        if (finished == Phase.HARVEST) harvested++;
        if (finished == Phase.PLANT) {
            planting=false;
            if (mc.theWorld.getBlock(at.x, at.y, at.z) != plant(mc.theWorld, at))
                return fail(zhEn("补种未确认 ", "Replant not confirmed at ") + at);
            planted++;
            return next();
        }
        return Status.RUNNING;
    }

    @Override public void pause(Minecraft mc) {
        if (step != null) step.cancel(mc);
        step = null;
        phase = Phase.SCAN;
        NavigationEngine.get().cancel();
    }

    @Override public void cancel(Minecraft mc) {
        pause(mc);
        if (mc != null && mc.thePlayer != null && mc.playerController != null && original >= 0) {
            mc.thePlayer.inventory.currentItem = original;
            mc.playerController.updateController();
        }
    }
    private Status fail(String why) { problem = why; return Status.FAILED; }
    @Override public String getFailureReason() { return problem; }
    @Override public String getStatusText() {
        if (phase == Phase.LEAVE) return zhEn("离开林场，避开新长出的树冠", "Moving clear of the new canopy");
        return zhEn("第 ", "Round ") + rounds + zhEn(" 轮，收获 ", ", harvested ") + harvested
                + zhEn("，种植 ", ", planted ") + planted + (step == null ? "" : " " + step.getStatusText());
    }
}
