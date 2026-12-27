package com.gtnhrts.ai;

import betterquesting.api.api.QuestingAPI;
import betterquesting.api.enums.EnumLogic;
import betterquesting.api.properties.NativeProps;
import betterquesting.api.questing.IQuest;
import betterquesting.network.handlers.NetQuestAction;
import betterquesting.questing.QuestDatabase;
import betterquesting.questing.QuestLineDatabase;
import bq_standard.network.handlers.NetTaskCheckbox;
import bq_standard.rewards.RewardItem;
import bq_standard.tasks.TaskCheckbox;
import bq_standard.tasks.TaskCrafting;
import bq_standard.tasks.TaskLocation;
import bq_standard.tasks.TaskRetrieval;
import com.gtnhrts.features.survival.FieldCare;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.util.EnumChatFormatting;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 读取客户端任务副本，用 BQ 原有的检测与提交请求推进，完成状态始终等服务器同步。 */
final class TechnologyGoal implements GoalRunner.Goal {
    private final UUID target, chapter;
    private final int limit;
    private final boolean claim;
    private UUID current;
    private String name;
    private Submission request;
    private int completed, checks, claimWait;
    private String reward = "";
    private final Set<UUID> deferred = new HashSet<>();
    private final Set<Integer> skipped = new HashSet<>();
    private int selected = -1;
    private boolean hasAlternative, visited;
    private String shortage;

    private record Submission(UUID quest, int checkbox, List<GoalRunner.Need> needs) {}

    TechnologyGoal(UUID target, UUID chapter, int limit, boolean claim) {
        this.target = target;
        this.chapter = chapter;
        this.limit = limit;
        this.claim = claim;
        if (limit < 1 || limit > 100 || target != null && QuestDatabase.INSTANCE.get(target) == null
                || target == null && QuestLineDatabase.INSTANCE.get(chapter) == null)
            throw new IllegalArgumentException("quest");
    }

    private UUID prerequisite(UUID id, UUID user, Set<UUID> visited) {
        if (deferred.contains(id) || !visited.add(id)) return null;
        var quest = QuestDatabase.INSTANCE.get(id);
        if (quest == null || quest.isComplete(user)) return null;
        if (quest.isUnlocked(user)) return id;
        for (var dependency : quest.getRequirements().stream().sorted().toList()) {
            UUID available = prerequisite(dependency, user, visited);
            if (available != null) return available;
        }
        return null;
    }

    private UUID next(UUID user) {
        if (target != null) return prerequisite(target, user, new HashSet<>());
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

    private void resetQuest() {
        current = null;
        request = null;
        checks = 0;
        selected = -1;
        skipped.clear();
        hasAlternative = visited = false;
    }

    private static boolean supported(IQuest quest, UUID user) {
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
        if (current == null && target != null && QuestDatabase.INSTANCE.get(target).isComplete(user)) current = target;
        if (current != null && QuestDatabase.INSTANCE.get(current).isComplete(user)) {
            var quest = QuestDatabase.INSTANCE.get(current);
            name = EnumChatFormatting.getTextWithoutFormattingCodes(quest.getProperty(NativeProps.NAME));
            if (claim && !quest.hasClaimed(user) && awaitingReward(mc, runner, quest)) return;
            runner.progressed();
            completed++;
            if (current.equals(target) || target == null && completed >= limit) {
                String claimed = reward.isEmpty() ? "" : zhEn("，已领取 ", ", claimed ") + reward;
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
            reward = "";
            claimWait = 0;
        }
        if (current == null) {
            current = next(user);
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
        name = EnumChatFormatting.getTextWithoutFormattingCodes(quest.getProperty(NativeProps.NAME));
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
            boolean crafting = task instanceof TaskCrafting;
            var retrieval = task instanceof TaskRetrieval r ? r : null;
            var needs = crafting ? ((TaskCrafting) task).requiredItems : retrieval.requiredItems;
            boolean ignoreNBT = crafting ? ((TaskCrafting) task).ignoreNBT : retrieval.ignoreNBT;
            List<GoalRunner.Need> candidates = new ArrayList<>();
            int[] progress = crafting ? ((TaskCrafting) task).getUsersProgress(user) : retrieval.getUsersProgress(user);
            for (int i = 0; i < needs.size(); i++) {
                var required = needs.get(i);
                int done = progress != null && i < progress.length ? progress[i] : 0;
                if (done >= required.stackSize) continue;
                var key = ItemKeyAdapter.fromStack(required.getBaseStack());
                if (key == null) { runner.finish(zhEn("无法识别任务物品 ", "Unrecognized item in ") + name); return; }
                boolean consumes = !crafting && retrieval.consume;
                int amount = required.stackSize - (crafting || consumes ? done : 0);
                candidates.add(new GoalRunner.Need(key, required.getOreDict(), amount, crafting, ignoreNBT));
            }
            if (!crafting && retrieval.requireOnlyOneItem && candidates.size() > 1)
                candidates = List.of(runner.choose(mc, candidates));
            if (!crafting && retrieval.consume)
                for (var need : candidates) consumed.add(need.key().displayName + " × " + need.amount());
            if (any) groups.put(entry.getID(), candidates);
            else items.addAll(candidates);
        }
        if (!groups.isEmpty()) {
            if (!groups.containsKey(selected)) {
                if (groups.size() > 1 && runner.checkingStorage()) return;
                int index = runner.chooseGroup(mc, List.copyOf(groups.values()));
                selected = List.copyOf(groups.keySet()).get(index);
            }
            hasAlternative = groups.size() > 1;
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

    /** 只领取内容固定且背包放得下的物品奖励。选择奖励、指令和其他效果留给玩家。 */
    private boolean awaitingReward(Minecraft mc, GoalRunner runner, IQuest quest) {
        if (claimWait > 0) {
            if (++claimWait > 8) runner.finish(zhEn("任务已完成，请在任务书核对奖励 ", "Quest complete. Check rewards for ") + name);
            else runner.waitForServer(zhEn("等待领取 ", "Waiting for reward ") + reward);
            return true;
        }
        int slots = 0;
        var items = new ArrayList<String>();
        for (var entry : quest.getRewards().getEntries()) {
            if (entry.getValue().getClass() != RewardItem.class) return false;
            for (var stack : ((RewardItem) entry.getValue()).items) {
                var item = stack.getBaseStack();
                if (item == null || stack.stackSize <= 0 || item.getMaxStackSize() <= 0) return false;
                slots += (stack.stackSize - 1) / item.getMaxStackSize() + 1;
                items.add(item.getDisplayName() + " × " + stack.stackSize);
            }
        }
        if (items.isEmpty() || !quest.canClaim(mc.thePlayer)) return false;
        var label = String.join(", ", items);
        if (!runner.consent(mc, zhEn("领取任务奖励 ", "Claim quest reward ") + label + " · " + name)) return true;
        if (!runner.makeRoom(mc, slots)) return true;
        reward = label;
        claimWait = 1;
        NetQuestAction.requestClaim(List.of(current));
        runner.waitForServer(zhEn("等待领取 ", "Waiting for reward ") + reward);
        return true;
    }
}
