package com.gtnhrts.ai;

import com.gtnhrts.features.survival.CultivationAction;
import com.gtnhrts.features.survival.WorkArea;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import cpw.mods.fml.common.registry.GameData;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** GTNH 2.9.3 的 Hunger No More 任务要求六种大餐各 20 份。 */
final class MealGoal implements GoalRunner.Goal {
    static final List<String> MEALS = List.of("delightedmealItem", "heartybreakfastItem", "rainbowcurryItem",
            "supremepizzaItem", "sausageinbreadItem", "beefwellingtonItem");
    private final int amount;
    private WorkArea field;

    MealGoal(int amount, WorkArea field) {
        if (amount < 1 || amount > 64) throw new IllegalArgumentException("amount");
        this.amount = amount;
        this.field = field;
    }

    @Override public void advance(Minecraft mc, GoalRunner runner) {
        if (field != null) {
            var harvest = new CultivationAction(field, 1, null, "", "");
            if (!TaskManager.get().startOperation(zhEn("收获食材", "Harvest ingredients"), harvest))
                runner.finish(zhEn("无法开始收获，请检查田地", "Cannot start harvesting. Check the field"));
            field = null;
            return;
        }
        for (var id : MEALS) {
            var item = GameData.getItemRegistry().getObject("harvestcraft:" + id);
            if (item == null) { runner.finish(zhEn("找不到食物 ", "Food not found ") + id); return; }
            var key = ItemKeyAdapter.fromStack(new ItemStack(item));
            if (!runner.supply(mc, new GoalRunner.Need(key, "", amount, false))) return;
        }
        runner.complete(zhEn("已备齐六种大餐，每种 ", "Six meals ready, each × ") + amount);
    }
}
