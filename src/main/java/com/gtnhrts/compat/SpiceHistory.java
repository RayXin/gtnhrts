package com.gtnhrts.compat;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;

/** Spice of Life 2.2.13-carrot。读取永久记录，不使用最近几餐或饱食度推算积分。 */
public final class SpiceHistory {
    public record Score(int foods,int points) {}
    private final Object history;
    private final Method eaten, full, progress, valid, edible, counts;
    private final Field points;

    public SpiceHistory(EntityPlayer player) {
        try {
            var type=Class.forName("squeek.spiceoflife.foodtracker.FoodHistory");
            var helper=Class.forName("squeek.spiceoflife.helpers.FoodHelper");
            history=type.getMethod("get",EntityPlayer.class).invoke(null,player);
            if (history==null) throw new IllegalArgumentException("食物记录尚未同步");
            eaten=type.getMethod("hasEverEaten",ItemStack.class);
            full=type.getMethod("getFullHistory");
            progress=type.getMethod("getProgressInfo");
            points=progress.getReturnType().getField("foodsPointsEaten");
            counts=progress.getReturnType().getMethod("shouldCount",ItemStack.class);
            valid=helper.getMethod("isValidFood",ItemStack.class);
            edible=helper.getMethod("isDirectlyEdible",ItemStack.class);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            throw new IllegalArgumentException("请确认 Spice of Life 已加载并同步食物记录",unavailable);
        }
    }

    public Score score() {
        try {
            return new Score(((Set<?>)full.invoke(history)).size(),points.getInt(progress.invoke(history)));
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            throw new IllegalArgumentException("无法读取尝鲜积分",unavailable);
        }
    }

    public boolean eaten(ItemStack stack) {
        try { return (boolean)eaten.invoke(history,stack); }
        catch (ReflectiveOperationException | LinkageError e) { throw new IllegalArgumentException("无法读取尝鲜记录",e); }
    }

    public boolean eligible(ItemStack stack) {
        try {
            return (boolean)valid.invoke(null,stack) && (boolean)edible.invoke(null,stack)
                    && (boolean)counts.invoke(null,stack) && !eaten(stack);
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalArgumentException("无法核对食物",e);
        }
    }
}
