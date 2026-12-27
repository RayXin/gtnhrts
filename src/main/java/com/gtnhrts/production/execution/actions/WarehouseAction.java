package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.compat.StorageDrawerBridge;
import com.gtnhrts.compat.UnifiedStorageBridge;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 一次只中转一组，取出、放回分别核对背包净变化。专用仓储只接收匹配的物品。 */
public final class WarehouseAction implements IExecutionStep {
    private final int radius;
    private final Predicate<ItemStack> unload;
    private final Map<BlockPos3, TileEntity> hosts = new LinkedHashMap<>();
    private final Map<BlockPos3, ChestSortAction> chests = new LinkedHashMap<>();
    private final List<BlockPos3> faces = new ArrayList<>();
    private final ArrayDeque<BlockPos3> visits = new ArrayDeque<>();
    private final Set<BlockPos3> changed = new LinkedHashSet<>();
    private BlockPos3 origin;
    private BlockPos3 visiting;
    private IExecutionStep step;
    private Move move;
    private int dimension, before, moved, skipped;
    private boolean finishing;
    private String noSpace;
    private String lastSkipped;
    private String text = zhEn("查找仓储", "Locating storage"), error = "";

    private record Move(BlockPos3 source, BlockPos3 target, ItemKey item, int amount, int slot) {}

    public WarehouseAction(int radius) { this(radius, null); }

    /** 回家卸货时只移动选中的背包物品，不合并其他箱子之间的库存。 */
    public WarehouseAction(int radius, Predicate<ItemStack> unload) {
        if (radius < 1 || radius > 256) throw new IllegalArgumentException("radius");
        this.radius = radius;
        this.unload = unload;
    }

    private static TileEntity tile(Minecraft mc, BlockPos3 pos) {
        return mc.theWorld.getTileEntity(pos.x, pos.y, pos.z);
    }

    private boolean allowed(Minecraft mc, BlockPos3 pos) {
        var registry = StationRegistry.get();
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        return hosts.get(pos) != null && hosts.get(pos) == tile(mc, pos) && !hosts.get(pos).isInvalid()
                && StorageAccessConfig.get().isStorageReadable(pos, feet) && registry.acceptsTerminalDeposit(pos, feet)
                && !registry.isAutomationBufferStorage(mc.theWorld, pos);
    }

    private void scan(Minecraft mc) {
        var registry = StationRegistry.get();
        dimension = mc.thePlayer.dimension;
        origin = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        registry.scanAroundPlayer();
        var seen = new LinkedHashSet<BlockPos3>();
        var positions = registry.getStationsOfType(StationType.STORAGE).stream()
                .map(s -> s.pos).filter(p -> !WorldStation.isZeroWalkVirtualStorage(p) && p.distSq(origin) <= radius * radius)
                .sorted(Comparator.comparingDouble(p -> p.distSq(origin))).toList();
        for (var pos : positions) {
            if (!seen.add(pos)) continue;
            var host = tile(mc, pos);
            if (host == null) continue;
            var pair = StationRegistry.findPairedDoubleChestPos(mc.theWorld, pos);
            if (pair != null) {
                seen.add(pair);
                if (pair.distSq(origin) > radius * radius || !StorageAccessConfig.get().isStorageReadable(pair, origin)
                        || !registry.acceptsTerminalDeposit(pair, origin)) continue;
            }
            hosts.put(pos, host);
            if (!allowed(mc, pos)) continue;
            if (StorageDrawerBridge.hasItemFace(host)) {
                registry.refreshClientSyncedStorageAt(mc.theWorld, pos);
                faces.add(pos);
            } else if (!UnifiedStorageBridge.isRestrictedNonDepositTile(host)
                    && !UnifiedStorageBridge.isAe2TerminalOrChest(host)
                    && StationRegistry.StorageTilePolicy.isGenericStorageClassName(host.getClass().getName())) {
                visits.add(pos);
            }
        }
    }

    @Override public Status tick(Minecraft mc) {
        if (origin == null) scan(mc);
        if (dimension != mc.thePlayer.dimension || mc.thePlayer.capabilities.isCreativeMode)
            return fail(mc, zhEn("请在原维度生存模式下操作", "Use survival mode in the original dimension"));
        if (step != null) return advance(mc);
        if (!visits.isEmpty()) {
            visiting = visits.removeFirst();
            if (!allowed(mc, visiting)) {
                skipped++;
                return Status.RUNNING;
            }
            // 补给返程只整理此次收货的箱子，不动其他箱子的摆放顺序。
            step = new ChestSortAction(visiting, hosts.get(visiting), unload == null || finishing);
            return Status.RUNNING;
        }
        if (chests.isEmpty() && faces.isEmpty())
            return fail(mc, zhEn("附近没有可整理的仓储，请检查范围和权限", "No accessible storage nearby. Check range and access"));
        if (!finishing) {
            move = unload == null ? consolidate(mc) : unloadNext(mc);
            if (move != null) {
                before = StorageFetchAction.countInPlayerMainInv(mc, move.item);
                if (move.source == null) {
                    var stack = mc.thePlayer.inventory.mainInventory[move.slot].copy();
                    stack.stackSize = move.amount;
                    step = new PutItemAction(move.target, move.item, stack, move.slot);
                } else {
                    if (ProductionInventory.freeSlots(mc) == 0)
                        return fail(mc, zhEn("跨箱整理需要一个背包空格", "Free one inventory slot for transfers"));
                    var sample = chests.get(move.source).samples.get(move.item);
                    step = new StorageFetchAction(move.source, Map.of(move.item, move.amount), move.target)
                            .onlyMatching(stack -> PutItemAction.sameKind(sample, stack));
                }
                return Status.RUNNING;
            }
            finishing = true;
            if (!changed.isEmpty()) {
                visits.addAll(changed);
                return Status.RUNNING;
            }
        }
        if (skipped > 0 && chests.isEmpty() && lastSkipped != null) return fail(mc, lastSkipped);
        if (noSpace != null) return fail(mc, zhEn("仓储没有可用位置，请给以下物品腾出空间 ", "Free storage space for ") + noSpace);
        text = zhEn("整理完成 · 箱子 ", "Organized · Chests ") + chests.size()
                + zhEn(" · 抽屉和桶 ", " · Drawers and barrels ") + faces.size()
                + zhEn(" · 转入 ", " · Moved ") + moved + (skipped == 0 ? "" : zhEn(" · 跳过 ", " · Skipped ") + skipped);
        return Status.DONE;
    }

    private Status advance(Minecraft mc) {
        if (move != null ? !allowed(mc, move.target) || move.source != null && !allowed(mc, move.source) : !allowed(mc, visiting))
            return fail(mc, zhEn("仓储或权限已变化，请核对物品", "Storage or access changed. Check inventory"));
        var result = step.tick(mc);
        text = step.getStatusText();
        if (result == Status.RUNNING) return result;
        if (step instanceof ChestSortAction sort) {
            if (result == Status.FAILED) {
                skipped++;
                lastSkipped = sort.getFailureReason() + " " + visiting;
                com.gtnhrts.FailureLog.event("跳过仓储 " + lastSkipped);
                chests.remove(visiting);
            } else chests.put(visiting, sort);
        } else {
            int current = StorageFetchAction.countInPlayerMainInv(mc, move.item);
            boolean fetch = step instanceof StorageFetchAction;
            int expected = before + (fetch ? move.amount : -move.amount);
            if (current != expected || result == Status.FAILED)
                return fail(mc, zhEn("转移未完成，请核对背包和仓储 ", "Transfer incomplete. Check inventory and storage ")
                        + (fetch ? move.source : move.target) + " " + step.getFailureReason());
            if (fetch) {
                before = current;
                step = PutItemAction.transfer(move.target, move.item, chests.get(move.source).samples.get(move.item), move.amount);
                return Status.RUNNING;
            }
            var src = chests.get(move.source);
            if (src != null) {
                int left = src.stock.merge(move.item, -move.amount, Integer::sum);
                int limit = src.samples.get(move.item).getMaxStackSize();
                if (left == 0 || (left - 1) / limit != (left + move.amount - 1) / limit) src.empty++;
                changed.add(move.source);
            }
            var dst = chests.get(move.target);
            if (dst != null) {
                int n = dst.stock.getOrDefault(move.item, 0);
                int max = ItemKeyAdapter.toStack(move.item).getMaxStackSize();
                if (n == 0 || (n - 1) / max != (n + move.amount - 1) / max) dst.empty--;
                dst.stock.merge(move.item, move.amount, Integer::sum);
                changed.add(move.target);
            }
            moved += move.amount;
            move = null;
        }
        step = null;
        return Status.RUNNING;
    }

    private Move consolidate(Minecraft mc) {
        for (var entry : chests.entrySet()) {
            var source = entry.getKey();
            for (var s : entry.getValue().stock.entrySet()) {
                if (s.getValue() <= 0) continue;
                var key = s.getKey();
                var sample = entry.getValue().samples.get(key);
                if (sample == null || !StorageAccessConfig.get().isStorageReadable(source, origin, key)) continue;
                var batch = sample.copy();
                batch.stackSize = Math.min(batch.getMaxStackSize(), s.getValue());
                var dest = destination(mc, batch, key, source, -1);
                if (dest != null) return dest;
            }
        }
        return null;
    }

    private Move unloadNext(Minecraft mc) {
        noSpace = null;
        for (int i = 0; i < 36; i++) {
            var stack = mc.thePlayer.inventory.mainInventory[i];
            if (stack == null || !unload.test(stack)) continue;
            var key = ItemKeyAdapter.fromStack(stack);
            if (key == null || key.isFluid()) continue;
            var dest = destination(mc, stack, key, null, i);
            if (dest != null) return dest;
            if (noSpace == null) noSpace = stack.getDisplayName();
        }
        return null;
    }

    private Move destination(Minecraft mc, ItemStack stack, ItemKey key, BlockPos3 source, int playerSlot) {
        for (var pos : faces) {
            if (!allowed(mc, pos)) continue;
            var slot = StorageDrawerBridge.destination(hosts.get(pos), stack);
            if (slot != null && slot.matches(stack)) return new Move(source, pos, key, stack.stackSize, playerSlot);
        }
        // 同类优先集中到数量最多的箱子；相等时按第一次盘点顺序，不让两箱来回搬。
        var sourceBox = chests.get(source);
        int largest = sourceBox == null ? -1 : sourceBox.stock.getOrDefault(key, 0);
        boolean earlier = sourceBox != null;
        Move best = null;
        for (var entry : chests.entrySet()) {
            if (entry.getKey().equals(source)) { earlier = false; continue; }
            var box = entry.getValue();
            int stored = box.stock.getOrDefault(key, 0);
            if (stored < largest || stored == largest && (!earlier || best != null)) continue;
            int limit = stack.getMaxStackSize();
            int merge = (limit - stored % limit) % limit;
            int amount = box.empty > 0 ? stack.stackSize : Math.min(stack.stackSize, merge);
            if (amount <= 0 || !allowed(mc, entry.getKey())) continue;
            largest = stored;
            best = new Move(source, entry.getKey(), key, amount, playerSlot);
        }
        return best;
    }

    private Status fail(Minecraft mc, String reason) {
        error = reason;
        if (mc.thePlayer.inventory.getItemStack() != null) throw new ClickReceipts.Hold(reason);
        return Status.FAILED;
    }

    @Override public String getStatusText() { return text; }
    @Override public String getFailureReason() { return error; }
    @Override public void cancel(Minecraft mc) {
        if (step != null) step.cancel(mc);
        NavigationEngine.get().cancel();
        if (mc != null && mc.thePlayer != null && mc.thePlayer.inventory.getItemStack() == null)
            HeadlessContainerHelper.closeServerContainerSafely(mc);
    }
}
