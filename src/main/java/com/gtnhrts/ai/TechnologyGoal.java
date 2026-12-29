package com.gtnhrts.ai;

import betterquesting.api.api.QuestingAPI;
import betterquesting.api.enums.EnumLogic;
import betterquesting.api.properties.NativeProps;
import betterquesting.api.questing.IQuest;
import betterquesting.api.questing.tasks.ITask;
import betterquesting.network.handlers.NetQuestAction;
import betterquesting.questing.QuestDatabase;
import betterquesting.questing.QuestLineDatabase;
import bq_standard.network.handlers.NetRewardChoice;
import bq_standard.network.handlers.NetTaskCheckbox;
import bq_standard.rewards.RewardChoice;
import bq_standard.tasks.TaskCheckbox;
import bq_standard.tasks.TaskCrafting;
import bq_standard.tasks.TaskLocation;
import bq_standard.tasks.TaskRetrieval;
import com.gtnhrts.RtsConfig;
import com.gtnhrts.features.survival.FieldCare;
import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.recipe.InGameRecipeSource;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.RecipeStep.ItemAmount;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 读取客户端任务副本，用 BQ 原有的检测与提交请求推进，完成状态始终等服务器同步。 */
final class TechnologyGoal implements GoalRunner.Goal {
    private final UUID target, chapter;
    private final QuestWorkshop workshop = new QuestWorkshop();
    private final int limit;
    private final boolean stepAllowsRewards;
    private final Map<UUID, UUID> branches;
    private final Map<UUID, Integer> groupsByQuest;
    private UUID current;
    private String name;
    private Submission request;
    private int completed, checks, claimWait;
    private QuestRewards reward;
    private boolean claimSent;
    private final Set<UUID> deferred = new HashSet<>();
    private final Set<Integer> skipped = new HashSet<>();
    private int selected = -1;
    private boolean hasAlternative, visited;
    private String shortage;

    private record Submission(UUID quest, int checkbox, List<GoalRunner.Need> needs) {}

    TechnologyGoal(UUID target, UUID chapter, int limit, boolean stepAllowsRewards) {
        this(target, chapter, limit, stepAllowsRewards, Map.of(), Map.of());
    }

    TechnologyGoal(UUID target, UUID chapter, int limit, boolean stepAllowsRewards, Map<UUID, UUID> branches,
                   Map<UUID, Integer> groups) {
        this.groupsByQuest = Map.copyOf(groups);
        this.branches = Map.copyOf(branches);
        this.target = target;
        this.chapter = chapter;
        this.limit = limit;
        this.stepAllowsRewards = stepAllowsRewards;
        if (limit < 1 || limit > 100 || target != null && QuestDatabase.INSTANCE.get(target) == null
                || target == null && QuestLineDatabase.INSTANCE.get(chapter) == null)
            throw new IllegalArgumentException("quest");
    }

    private UUID next(Minecraft mc, UUID user) {
        if (target != null) return QuestWorkshop.first(mc,LiveQuestBook.route(List.of(target),branches,user),deferred);
        return QuestLineDatabase.INSTANCE.get(chapter).keySet().stream().filter(id -> {
            var q = QuestDatabase.INSTANCE.get(id);
            return !deferred.contains(id) && q != null && q.isUnlocked(user) && !q.isComplete(user) && supported(q, user);
        }).min(Comparator.<UUID, Boolean>comparing(id -> !QuestDatabase.INSTANCE.get(id).getProperty(NativeProps.MAIN))
                .thenComparing(UUID::compareTo)).orElse(null);
    }

    /** 暂缺材料时，先做同一目标的其他前置。完成后奖励和库存会变化，再检查一遍。 */
    @Override public void shortage(GoalRunner runner, String reason) {
        if (selected >= 0 && hasAlternative) {
            skipped.add(selected);
            selected = -1;
            request = null;
            runner.progressed();
            return;
        }
        if (current == null || current.equals(target)) {
            runner.finish(reason);
            return;
        }
        deferred.add(current);
        if (shortage == null) shortage = name + " · " + reason;
        runner.progressed();
        resetQuest();
    }

    void pendingOrder(Minecraft mc, String id) {
        if (current == null || id == null) return;
        var tasks = com.gtnhrts.production.execution.TaskManager.get();
        var user = QuestingAPI.getQuestingUUID(mc.thePlayer);
        boolean changed = QuestDatabase.INSTANCE.get(current).isComplete(user)
                || target != null && QuestDatabase.INSTANCE.get(target).isComplete(user);
        if (changed) {
            if (tasks.cancelUnstarted(id)) tasks.setNotice(zhEn("任务已完成，撤回未开工的订单","Quest complete. Removed the unstarted order."));
        } else if (target != null && completed+1 < limit && tasks.waitingOrder() != null) {
            workshop.poll(mc,target,current,branches,deferred);
        }
    }

    private void resetQuest() {
        workshop.clear();
        current = null;
        request = null;
        checks = 0;
        reward = null;
        claimSent = false;
        claimWait = 0;
        selected = -1;
        skipped.clear();
        hasAlternative = visited = false;
    }

    static boolean supported(IQuest quest, UUID user) {
        var logic = quest.getProperty(NativeProps.LOGIC_TASK);
        if (logic != EnumLogic.AND && logic != EnumLogic.OR) return false;
        for (var entry : quest.getTasks().getEntries()) {
            var t = entry.getValue();
            if (t.isComplete(user) || t.ignored(user)) continue;
            if (logic == EnumLogic.OR) {
                // BQ 的检测请求针对整项任务，无法单独指定会扣料的分支。
                if (!(t instanceof TaskCrafting || t instanceof TaskRetrieval r && !r.consume)) return false;
            } else if (t instanceof TaskLocation location) {
                if (!dimensionOnly(location)) return false;
            } else if (!(t instanceof TaskCheckbox || t instanceof TaskCrafting || t instanceof TaskRetrieval)) return false;
        }
        return true;
    }

    static boolean dimensionOnly(TaskLocation location) {
        return !location.invert && !location.hideInfo && location.biome < 0 && location.range < 0
                && (location.structure == null || location.structure.isEmpty());
    }

    private void visit(Minecraft mc, GoalRunner runner, TaskLocation location, UUID user) {
        if (!visited && runner.visitDimension(mc, location.dim, new IExecutionStep() {
            private int ticks;
            @Override public Status tick(Minecraft game) {
                // 纯维度目标由任务书每 100 tick 检测一次。超时或遇险先回基地。
                return location.isComplete(user) || FieldCare.emergency(game) || ++ticks >= 160 ? Status.DONE : Status.RUNNING;
            }
            @Override public String getStatusText() { return zhEn("等待到访确认 ", "Checking dimension visit ") + name; }
        })) {
            visited = true;
        } else {
            shortage(runner, name + zhEn(" 需要到访维度 ", " requires visiting dimension ") + location.dim);
        }
    }

    @Override public void advance(Minecraft mc, GoalRunner runner) {
        var user = QuestingAPI.getQuestingUUID(mc.thePlayer);
        if (target != null && QuestDatabase.INSTANCE.get(target).isComplete(user)
                && (current == null || !QuestDatabase.INSTANCE.get(current).isComplete(user))) {
            if (current != null) {
                runner.progressed();
                resetQuest();
            }
            current = target;
        }
        if (current != null && QuestDatabase.INSTANCE.get(current).isComplete(user)) {
            var quest = QuestDatabase.INSTANCE.get(current);
            name = LiveQuestBook.title(current, quest);
            if ((claimSent || canClaimRewards(stepAllowsRewards)) && !quest.hasClaimed(user)
                    && awaitingReward(mc, runner, quest, user)) return;
            runner.progressed();
            completed++;
            if (current.equals(target) || target == null && completed >= limit) {
                String claimed = claimSent ? zhEn("，已领取 ", ", claimed ") + reward.label() : "";
                runner.complete(zhEn("已完成任务 ", "Completed quests ") + completed + " · " + name + claimed);
                return;
            }
            if (completed >= limit) {
                runner.finish(zhEn("已达任务上限，目标尚未完成 ", "Quest limit reached before target ") + completed);
                return;
            }
            resetQuest();
            deferred.clear();
            shortage = null;
        }
        if (current == null) {
            current = next(mc,user);
            if (current == null) {
                if (target != null && QuestDatabase.INSTANCE.get(target).isComplete(user))
                    runner.complete(zhEn("目标任务已完成", "Target quest already complete"));
                else if (shortage != null)
                    runner.finish(zhEn("已完成任务 ", "Completed quests ") + completed + " · " + shortage);
                else if (target == null && completed > 0)
                    runner.complete(zhEn("已完成任务 ", "Completed quests ") + completed);
                else runner.finish(zhEn("没有可自动推进的任务", "No supported quests available"));
                return;
            }
        }
        IQuest quest = QuestDatabase.INSTANCE.get(current);
        name = LiveQuestBook.title(current, quest);
        if (!quest.isUnlocked(user) || !supported(quest, user)) {
            shortage(runner, zhEn("请在任务书中检查 ", "Check this quest in the quest book ") + name);
            return;
        }
        boolean any = quest.getProperty(NativeProps.LOGIC_TASK) == EnumLogic.OR;
        var groups = new java.util.LinkedHashMap<Integer, List<GoalRunner.Need>>();
        List<GoalRunner.Need> items = new ArrayList<>();
        List<String> consumed = new ArrayList<>();
        int checkbox = -1;
        for (var entry : quest.getTasks().getEntries()) {
            var task = entry.getValue();
            if (task.ignored(user)) continue;
            if (task.isComplete(user)) {
                // OR 分支与整项任务分开同步，不能在间隙里又做一套材料。
                if (any) {
                    awaitCompletion(runner);
                    return;
                }
                continue;
            }
            if (task instanceof TaskCheckbox) { checkbox = entry.getID(); continue; }
            if (task instanceof TaskLocation location) {
                if (mc.thePlayer.dimension == location.dim) continue;
                visit(mc, runner, location, user);
                return;
            }
            if (skipped.contains(entry.getID())) continue;
            var candidates = itemNeeds(task, user);
            if (candidates == null) { runner.finish(zhEn("无法识别任务物品 ", "Unrecognized item in ") + name); return; }
            var retrieval = task instanceof TaskRetrieval r ? r : null;
            if (retrieval != null && retrieval.requireOnlyOneItem && candidates.size() > 1)
                candidates = List.of(runner.choose(mc, candidates));
            if (retrieval != null && retrieval.consume)
                for (var need : candidates) consumed.add(need.key().displayName + " × " + need.amount());
            if (any) groups.put(entry.getID(), candidates);
            else items.addAll(candidates);
        }
        if (!groups.isEmpty()) {
            var forced = groupsByQuest.get(current);
            if (forced != null) {
                if (!groups.containsKey(forced)) {
                    runner.finish(zhEn("所选分组已变化，请重新选择 ", "Selected option changed in ") + name);
                    return;
                }
                selected = forced;
            } else if (!groups.containsKey(selected)) {
                if (groups.size() > 1 && runner.checkingStorage()) return;
                int index = runner.chooseGroup(mc, List.copyOf(groups.values()));
                selected = List.copyOf(groups.keySet()).get(index);
            }
            hasAlternative = forced == null && groups.size() > 1;
            items.addAll(groups.get(selected));
        }
        var signature = new Submission(current, checkbox, items);
        if (runner.awaitingCraftCredit(mc, items)) {
            request = signature;
            checks = 0;
        }
        if (signature.equals(request)) {
            // 物品、子任务与任务完成分别同步。只读进度，避免延迟时重复交料。
            awaitCompletion(runner);
            return;
        }
        if (!consumed.isEmpty() && !runner.consent(mc, zhEn("任务将消耗 ", "Quest will consume ")
                + String.join(", ", consumed) + " · " + name)) return;
        for (var need : items) if (!runner.supply(mc, need)) return;
        if (checkbox >= 0) {
            if (!runner.consent(mc, zhEn("勾选任务 ", "Check the box for ") + name)) return;
            NetTaskCheckbox.requestClick(current, checkbox);
        } else {
            NetQuestAction.requestDetect(List.of(current));
        }
        request = signature;
        checks = 0;
        runner.waitForServer(zhEn("等待任务书确认 ", "Waiting for quest confirmation ") + name);
    }

    private void awaitCompletion(GoalRunner runner) {
        if (++checks < 8) runner.waitForServer(zhEn("等待任务书确认 ", "Waiting for quest confirmation ") + name);
        else runner.finish(zhEn("服务器尚未确认，已暂停提交 ", "Quest not confirmed. Submission paused for ") + name);
    }

    private static List<GoalRunner.Need> itemNeeds(ITask task, UUID user) {
        var craft = task instanceof TaskCrafting c ? c : null;
        var retrieval = task instanceof TaskRetrieval r ? r : null;
        var needs = craft != null ? craft.requiredItems : retrieval.requiredItems;
        boolean ignoreNBT = craft != null ? craft.ignoreNBT : retrieval.ignoreNBT;
        int[] progress = craft != null ? craft.getUsersProgress(user) : retrieval.getUsersProgress(user);
        List<GoalRunner.Need> candidates = new ArrayList<>();
        for (int i = 0; i < needs.size(); i++) {
            var required = needs.get(i);
            int done = progress != null && i < progress.length ? progress[i] : 0;
            if (done >= required.stackSize) continue;
            var key = ItemKeyAdapter.fromStack(required.getBaseStack());
            if (key == null) return null;
            int amount = required.stackSize - (craft != null || retrieval.consume ? done : 0);
            candidates.add(new GoalRunner.Need(key, required.getOreDict(), amount, craft != null, ignoreNBT));
        }
        return candidates;
    }

    private static List<GoalRunner.Need> rewardNeeds(UUID questId, UUID user) {
        var quest = questId == null ? null : QuestDatabase.INSTANCE.get(questId);
        var needs = new ArrayList<GoalRunner.Need>();
        if (quest == null || quest.isComplete(user) || quest.getProperty(NativeProps.LOGIC_TASK) != EnumLogic.AND)
            return needs;
        for (var entry : quest.getTasks().getEntries()) {
            var task = entry.getValue();
            if (task.isComplete(user) || task.ignored(user)) continue;
            if (!(task instanceof TaskCrafting || task instanceof TaskRetrieval r && !r.requireOnlyOneItem)) continue;
            var required = itemNeeds(task, user);
            if (required != null) needs.addAll(required);
        }
        return needs;
    }

    static boolean canClaimRewards(boolean allowedByStep) {
        return allowedByStep && RtsConfig.autoClaimBestRewards;
    }

    private QuestRewards planRewards(Minecraft mc, IQuest quest, UUID user) {
        return QuestRewards.plan(quest.getRewards().getEntries(), (choices, fixed) -> {
            var options = new ArrayList<ItemAmount>();
            for (var item : choices) {
                var key = ItemKeyAdapter.fromStack(item.getBaseStack());
                if (key == null || item.stackSize <= 0) return -1;
                options.add(new ItemAmount(key, item.stackSize));
            }
            var nextId = next(mc,user);
            var needs = rewardNeeds(nextId, user);
            if (target != null && !target.equals(nextId))
                needs.addAll(rewardNeeds(target, user));
            if (needs.isEmpty()) return -1;
            var stock = StationRegistry.get().collectAvailableStock(mc.thePlayer);
            for (var item : fixed) {
                var key = ItemKeyAdapter.fromStack(item.getBaseStack());
                if (key == null) return -1;
                stock.merge(key, item.stackSize, Integer::sum);
            }
            var recipes = InGameRecipeSource.get();
            return QuestRewards.best(options, needs, stock,
                    recipes.isIndexed() ? recipes : key -> List.of());
        });
    }

    private boolean awaitingReward(Minecraft mc, GoalRunner runner, IQuest quest, UUID user) {
        if (claimSent) {
            if (++claimWait > 8) runner.finish(zhEn("未收到领奖确认，请核对任务书 ", "Check reward status in the quest book for ") + name);
            else runner.waitForServer(zhEn("等待领取 ", "Waiting for reward ") + reward.label());
            return true;
        }
        if (reward == null) {
            if (!quest.canClaimBasically(mc.thePlayer)) return false;
            reward = planRewards(mc, quest, user);
        }
        if (reward == null) return false;
        int selected = -1;
        if (reward.choiceId() >= 0) {
            var entry = quest.getRewards().getValue(reward.choiceId());
            if (!(entry instanceof RewardChoice choice)) return false;
            selected = choice.getSelecton(user);
        }
        // 选择和领取是两个独立请求。只认服务器回传的选项，不使用随机领奖。
        var action = reward.action(ProductionInventory.freeSlots(mc), selected, claimWait);
        if (action == QuestRewards.Action.SKIP) return false;
        if (action != QuestRewards.Action.CLAIM) {
            if (action == QuestRewards.Action.SELECT)
                NetRewardChoice.requestChoice(current, reward.choiceId(), reward.selection());
            claimWait++;
            runner.waitForServer(zhEn("等待确认奖励选项 ", "Waiting for reward selection ") + name);
            return true;
        }
        if (!quest.canClaim(mc.thePlayer)) return false;
        NetQuestAction.requestClaim(List.of(current));
        claimSent = true;
        claimWait = 1;
        runner.waitForServer(zhEn("等待领取 ", "Waiting for reward ") + reward.label());
        return true;
    }
}
