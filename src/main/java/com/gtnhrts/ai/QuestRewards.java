package com.gtnhrts.ai;

import betterquesting.api.questing.rewards.IReward;
import betterquesting.api.utils.BigItemStack;
import betterquesting.api2.storage.DBEntry;
import bq_standard.rewards.RewardChoice;
import bq_standard.rewards.RewardItem;
import bq_standard.rewards.RewardXP;
import com.gtnhrts.production.recipe.IRecipeSource;
import com.gtnhrts.production.recipe.IngredientSpec;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.RecipeStep;
import com.gtnhrts.production.recipe.RecipeStep.ItemAmount;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntBiFunction;

/** BetterQuesting 按整项任务发奖。选项未确定时，固定部分也不能单独领取。 */
record QuestRewards(int choiceId, int selection, int slots, String label) {
    enum Action { SELECT, WAIT, CLAIM, SKIP }

    Action action(int freeSlots, int selected, int waits) {
        if (freeSlots < slots) return Action.SKIP;
        if (choiceId < 0 || selected == selection) return Action.CLAIM;
        if (selected != -1 || waits >= 8) return Action.SKIP;
        return waits == 0 ? Action.SELECT : Action.WAIT;
    }

    static QuestRewards plan(List<DBEntry<IReward>> entries,
                             ToIntBiFunction<List<BigItemStack>, List<BigItemStack>> choose) {
        var items = new ArrayList<BigItemStack>();
        RewardChoice choice = null;
        int id = -1, selected = -1;
        for (var entry : entries) {
            var reward = entry.getValue();
            if (reward.getClass() == RewardItem.class) items.addAll(((RewardItem) reward).items);
            else if (reward.getClass() == RewardChoice.class && choice == null) {
                choice = (RewardChoice) reward;
                id = entry.getID();
            } else if (reward.getClass() != RewardXP.class || ((RewardXP) reward).amount < 0) return null;
        }
        if (choice != null) {
            selected = choose.applyAsInt(choice.choices, items);
            if (selected < 0 || selected >= choice.choices.size()) return null;
            items.add(choice.choices.get(selected));
        }
        if (items.isEmpty()) return null;
        int slots = 0;
        var labels = new ArrayList<String>();
        for (var item : items) {
            var stack = item.getBaseStack();
            if (stack == null || stack.getItem() == null || item.stackSize <= 0 || stack.getMaxStackSize() <= 0)
                return null;
            slots += (item.stackSize - 1) / stack.getMaxStackSize() + 1;
            labels.add(stack.getDisplayName() + " × " + item.stackSize);
        }
        return new QuestRewards(id, selected, slots, String.join(", ", labels));
    }

    /** 先比较能补齐多少检测缺口，再比较工作台耗材。领成品不会增加制作任务的进度。 */
    static int best(List<ItemAmount> choices, List<GoalRunner.Need> needs, Map<ItemKey, Integer> stock,
                    IRecipeSource recipes) {
        int[] direct = new int[choices.size()];
        int[] parts = new int[choices.size()];
        for (var need : needs) {
            int missing = need.amount() - (need.craft() ? 0 : need.count(stock));
            if (missing <= 0) continue;
            if (!need.craft()) {
                for (int i = 0; i < choices.size(); i++) {
                    var option = choices.get(i);
                    if (need.matches(option.item)) direct[i] = Math.max(direct[i], Math.min(option.count, missing));
                }
                continue;
            }
            var crafting = recipes.enabledProductionRecipes(need.key()).stream()
                    .filter(r -> r.isCraftingRecipe() && !r.isRecycle && need.matches(r.primaryOutput)
                            && r.primaryOutputCount > 0).toList();
            for (int i = 0; i < choices.size() && !crafting.isEmpty(); i++) {
                var choice = choices.get(i);
                // 只为各候选做法共同短缺的原料做选择，避免为了另一条做法花掉奖励。
                int gap = choice.count;
                for (var recipe : crafting) {
                    gap = Math.min(gap, ingredientGap(recipe, missing, choice.item, stock));
                    if (gap == 0) break;
                }
                parts[i] = Math.max(parts[i], gap);
            }
        }
        int[] scores = Arrays.stream(direct).anyMatch(n -> n > 0) ? direct : parts;
        int highest = Arrays.stream(scores).max().orElse(0);
        if (highest == 0) return -1;
        int selected = -1;
        for (int i = 0; i < scores.length; i++) {
            if (scores[i] != highest) continue;
            if (selected != -1) return -1;
            selected = i;
        }
        return selected;
    }

    private static int ingredientGap(RecipeStep recipe, int missing, ItemKey item, Map<ItemKey, Integer> stock) {
        var inputs = recipe.inputs.stream().filter(input -> !input.nonConsumed && !input.isProgrammedCircuit
                && input.accepts(item)).toList();
        if (inputs.isEmpty()) return 0;
        int batches = 1 + (missing - 1) / recipe.primaryOutputCount;
        long required = inputs.stream().mapToLong(input -> (long) input.count * batches).sum();
        long available = 0;
        for (var entry : stock.entrySet()) {
            for (IngredientSpec input : inputs) {
                if (input.accepts(entry.getKey())) {
                    available += entry.getValue();
                    break;
                }
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, required - available));
    }
}
