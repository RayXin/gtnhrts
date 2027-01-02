package com.gtnhrts.features.mining.automation;

import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.actions.CollectDropsAction;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.execution.actions.IExecutionStep.Status;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.util.AxisAlignedBB;

import java.util.HashSet;
import java.util.Set;

/** 行进时只记路线。换行时回捡地面上剩余的物品，单点采矿则在换目标时收尾。 */
final class MiningDrops {
    private MiningArea row;
    private BlockPos3 end;
    private boolean walkingToEnd;
    private final Set<BlockPos3> approach = new HashSet<>();
    private CollectDropsAction collect;

    MiningArea row() { return row; }
    boolean pending() { return row != null || !approach.isEmpty(); }
    boolean collecting() { return collect != null || walkingToEnd; }

    void broken(BlockPos3 pos, MiningArea current) {
        row = current;
        if (row == null || !row.contains(pos.x,pos.y,pos.z)) approach.add(pos);
        else end = new BlockPos3(pos.x,row.bottom(),(row.north()+row.south()) >> 1);
    }

    boolean due(MiningArea next) {
        return pending() && (row == null || !row.equals(next));
    }

    boolean onPath(BlockPos3 pos) {
        if (row != null && row.contains(pos.x,pos.y,pos.z)) return true;
        for (var p : approach) if (p.distSq(pos) <= 9) return true;
        return false;
    }

    static boolean wanted(EntityItem drop) {
        var stack = drop.getEntityItem();
        if (stack == null || stack.getItem() == null) return false;
        return switch (ItemKeyAdapter.getCachedRegistryId(stack.getItem())) {
            case "minecraft:netherrack", "minecraft:cobblestone", "minecraft:stone" -> false;
            default -> true;
        };
    }

    // 最后一锤往往还隔着几格。走到行尾的过程中自然吸取刚掉下来的物品。
    boolean approachingEnd(Minecraft mc) {
        if (end != null) {
            var at = end;
            end = null;
            if (!at.equals(InputOverrideHandler.getPlayerFeet(mc.thePlayer))
                    && InputOverrideHandler.isStandableTile(mc.theWorld,at.x,at.y,at.z)) {
                NavigationEngine.get().setGoalAndPath(Goals.block(at),false,false,false);
                walkingToEnd = true;
            }
        }
        if (walkingToEnd && NavigationEngine.get().isBusy()) return true;
        walkingToEnd = false;
        return false;
    }

    Status sweep(Minecraft mc) {
        if (collect == null) {
            var bounds = row == null ? null : AxisAlignedBB.getBoundingBox(
                    row.west(),row.bottom(),row.north(),row.east(),row.top()+1,row.south());
            for (var p : approach) {
                var box = AxisAlignedBB.getBoundingBox(p.x-3,p.y-3,p.z-3,p.x+4,p.y+4,p.z+4);
                bounds = bounds == null ? box : bounds.func_111270_a(box);
            }
            if (bounds == null) return Status.DONE;
            collect = CollectDropsAction.onPath(bounds, (drop,at) -> onPath(at) && wanted(drop));
        }
        if (collect.tick(mc) == Status.RUNNING) return Status.RUNNING;
        collect = null;
        row = null;
        approach.clear();
        return Status.DONE;
    }

    void pause(Minecraft mc) {
        walkingToEnd = false;
        if (collect != null) collect.cancel(mc);
        collect = null;
    }
}
