package com.gtnhrts.features.mining.automation;

import com.gtnhrts.interaction.click.ClickPrediction;
import com.gtnhrts.production.execution.actions.CollectDropsAction;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

/** 在连续的几锤之间共享一次拾取检查。按物品种类和数量核对，实体合并或消失不算入包。 */
final class MiningDrops {
    static final class Stack {
        final ItemStack sample;
        int held, live, expected, received, collected;
        BlockPos3 at;

        Stack(ItemStack sample, int held) {
            this.sample = sample;
            this.held = held;
        }

        void observe(int count, int onGround) {
            received += Math.max(0,count-held);
            // 两次扫描之间，原来在地上的物品可能已拾取，甚至同一帧又掉落了一堆。
            expected += Math.max(0,onGround + collected - live);
            collected = 0;
            held = count;
            live = onGround;
        }
        int missing() { return Math.max(live,expected-received); }
    }

    private final List<Stack> stacks = new ArrayList<>();
    private final List<BlockPos3> sources = new ArrayList<>();
    private final Set<Integer> tracked = new HashSet<>();
    private ItemStack[] before;
    private CollectDropsAction collect;
    private int quiet, attempts, age, delivered;

    boolean pending() { return !sources.isEmpty(); }
    boolean collecting() { return collect != null; }
    int received() {
        int n = delivered;
        for (var item : stacks) n += Math.min(item.expected,item.received);
        return n;
    }
    int missing() { return stacks.stream().mapToInt(Stack::missing).sum(); }
    BlockPos3 first() {
        for (var item : stacks) if (item.missing() > 0) return item.at;
        return pending() ? sources.get(0) : null;
    }

    private static int count(ItemStack[] inventory, ItemStack sample) {
        int n = 0;
        for (var held : inventory) if (ClickPrediction.sameKind(sample,held)) n += held.stackSize;
        return n;
    }

    void begin(Minecraft mc, BlockPos3 target) {
        if (!pending()) snapshot(mc);
        sources.add(target);
        age = quiet = 0;
    }

    void broken() { age = quiet = 0; }

    void snapshot(Minecraft mc) {
        var inventory = mc.thePlayer.inventory.mainInventory;
        before = new ItemStack[inventory.length];
        for (int i = 0; i < before.length; i++) if (inventory[i] != null) before[i] = inventory[i].copy();
        for (var item : stacks) item.held = count(before,item.sample);
    }

    private Stack track(EntityItem drop) {
        var at = new BlockPos3((int)Math.floor(drop.posX),(int)Math.floor(drop.posY),(int)Math.floor(drop.posZ));
        if (!tracked.contains(drop.getEntityId()) && sources.stream().noneMatch(p -> p.distSq(at) <= 16)) return null;
        var stack = drop.getEntityItem();
        if (stack == null || stack.stackSize < 1) return null;
        tracked.add(drop.getEntityId());
        for (var item : stacks) if (ClickPrediction.sameKind(item.sample,stack)) {
            item.at = at;
            return item;
        }
        var item = new Stack(stack.copy(),count(before,stack));
        item.at = at;
        stacks.add(item);
        return item;
    }

    void pickup(EntityItem drop) {
        if (!pending()) return;
        Stack item = track(drop);
        if (item != null) item.collected += drop.getEntityItem().stackSize;
    }

    void observe(Minecraft mc) {
        if (!pending()) return;
        age++;
        var origin = sources.get(0);
        var box = AxisAlignedBB.getBoundingBox(origin.x-10,origin.y-8,origin.z-10,origin.x+11,origin.y+8,origin.z+11);
        var counts = new java.util.HashMap<Stack,Integer>();
        for (Object obj : mc.theWorld.getEntitiesWithinAABB(EntityItem.class,box)) {
            var drop = (EntityItem)obj;
            if (drop.isDead || drop.func_145798_i() != null && !drop.func_145798_i().equals(mc.thePlayer.getCommandSenderName())) continue;
            var item = track(drop);
            if (item != null) counts.merge(item,drop.getEntityItem().stackSize,Integer::sum);
        }
        for (var item : stacks) item.observe(count(mc.thePlayer.inventory.mainInventory,item.sample),counts.getOrDefault(item,0));
    }

    boolean due(BlockPos3 next) {
        return pending() && (next == null || collecting() || sources.size() >= 5 || sources.get(0).distSq(next) > 16);
    }

    IExecutionStep.Status sweep(Minecraft mc, boolean finishing) {
        if (missing() == 0) {
            if (age < (finishing ? 10 : 5)) return IExecutionStep.Status.RUNNING;
            if (collect != null) collect.cancel(mc);
            delivered = received();
            tracked.clear();
            stacks.clear();
            sources.clear();
            before = null;
            collect = null;
            attempts = quiet = 0;
            return IExecutionStep.Status.DONE;
        }
        if (collect == null) {
            if (stacks.stream().noneMatch(it -> it.live > 0)) {
                return ++quiet > 20 ? IExecutionStep.Status.FAILED : IExecutionStep.Status.RUNNING;
            }
            if (++attempts > 2) return IExecutionStep.Status.FAILED;
            collect = CollectDropsAction.atMine(first(),5).only(tracked);
        }
        if (collect.tick(mc) != IExecutionStep.Status.RUNNING) collect = null;
        return IExecutionStep.Status.RUNNING;
    }

    void pause(Minecraft mc) {
        if (collect != null) collect.cancel(mc);
        collect = null;
        attempts = quiet = 0;
    }
}
