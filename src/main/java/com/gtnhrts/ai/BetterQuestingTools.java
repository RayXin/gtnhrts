package com.gtnhrts.ai;

import betterquesting.api.api.QuestingAPI;
import betterquesting.api.properties.NativeProps;
import betterquesting.api.questing.IQuest;
import betterquesting.api.questing.IQuestLine;
import betterquesting.api.questing.tasks.ITask;
import betterquesting.api.utils.BigItemStack;
import betterquesting.api2.storage.DBEntry;
import betterquesting.network.handlers.NetQuestAction;
import betterquesting.questing.QuestDatabase;
import betterquesting.questing.QuestLineDatabase;
import bq_standard.network.handlers.NetTaskCheckbox;
import bq_standard.tasks.ITaskItemInput;
import bq_standard.tasks.TaskCheckbox;
import bq_standard.tasks.TaskCrafting;
import bq_standard.tasks.TaskFluid;
import bq_standard.tasks.TaskLocation;
import bq_standard.tasks.TaskRetrieval;
import bq_standard.tasks.TaskXP;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnhrts.RtsConfig;
import com.gtnhrts.client.RtsI18n;
import com.gtnhrts.production.execution.TaskManager;
import cpw.mods.fml.common.registry.GameData;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;

import java.util.Collections;
import java.util.Map;
import java.util.List;
import java.util.UUID;

/** 在客户端线程读取当前玩家的任务副本，操作由 BetterQuesting 服务端验收。 */
final class BetterQuestingTools {
    private BetterQuestingTools() {}

    static JsonObject execute(EntityPlayer player, String tool, JsonObject args) {
        return execute(player, tool, args, RtsConfig.fullAccess);
    }

    private static JsonObject execute(EntityPlayer player, String tool, JsonObject args, boolean approved) {
        UUID user = QuestingAPI.getQuestingUUID(player);
        JsonObject result = new JsonObject();
        result.addProperty("ok", true);
        if ("quest_route".equals(tool)) return route(user, args);
        if ("quest_status".equals(tool) && !args.has("questId")) {
            if (args.has("chapterId")) {
                UUID id = UUID.fromString(args.get("chapterId").getAsString());
                IQuestLine line = QuestLineDatabase.INSTANCE.get(id);
                if (line == null) return error("章节不存在");
                JsonArray quests = new JsonArray();
                for (UUID questId : line.keySet()) {
                    IQuest quest = QuestDatabase.INSTANCE.get(questId);
                    if (quest != null) quests.add(summary(questId, quest, user));
                }
                result.add("quests", quests);
            } else {
                JsonArray chapters = new JsonArray();
                for (Map.Entry<UUID, IQuestLine> entry : QuestLineDatabase.INSTANCE.getOrderedEntries()) {
                    JsonObject chapter = new JsonObject();
                    chapter.addProperty("chapterId", entry.getKey().toString());
                    chapter.addProperty("name", entry.getValue().getProperty(NativeProps.NAME));
                    chapters.add(chapter);
                }
                result.add("chapters", chapters);
            }
            return result;
        }

        if (!args.has("questId")) return error("需要 questId");
        UUID id = UUID.fromString(args.get("questId").getAsString());
        IQuest quest = QuestDatabase.INSTANCE.get(id);
        if (quest == null) return error("任务不存在");
        if ("quest_status".equals(tool)) {
            result.add("quest", summary(id, quest, user));
            JsonArray tasks = new JsonArray();
            for (DBEntry<ITask> entry : quest.getTasks().getEntries()) {
                tasks.add(taskStatus(entry, user));
            }
            result.add("tasks", tasks);
            return result;
        }
        if (quest.isComplete(user)) return error("任务已完成");
        if (!quest.isUnlocked(user)) return error("任务未解锁");
        if ("quest_checkbox".equals(tool)) {
            if (!args.has("taskId")) return error("需要复选框的 taskId");
            int taskId = Integer.parseInt(args.get("taskId").getAsString());
            ITask task = quest.getTasks().getValue(taskId);
            if (!(task instanceof TaskCheckbox)) return error("指定的子任务不是复选框");
            if (task.isComplete(user)) return error("复选框已勾选");
            if (!approved) return review(quest, tool, args, RtsI18n.zhEn("勾选任务 ", "Check the box for "));
            NetTaskCheckbox.requestClick(id, taskId);
            result.addProperty("taskId", taskId);
        } else {
            boolean pendingConsumption = quest.getTasks().getEntries().stream()
                    .map(DBEntry::getValue).anyMatch(task -> !task.isComplete(user) && consumes(task));
            if (pendingConsumption && "quest_detect".equals(tool)) return error("检测会提交材料，请使用 quest_submit");
            if (!pendingConsumption && "quest_submit".equals(tool)) return error("没有待提交的消耗项，请使用 quest_detect");
            if (pendingConsumption && !approved)
                return review(quest, tool, args, RtsI18n.zhEn("按任务书消耗材料 ", "Submit quest materials for "));
            NetQuestAction.requestDetect(Collections.singletonList(id));
        }
        result.addProperty("questId", id.toString());
        result.addProperty("sent", true);
        return result;
    }

    private static JsonObject review(IQuest quest, String tool, JsonObject args, String action) {
        String label = action + quest.getProperty(NativeProps.NAME);
        if (!GoalRunner.review(Minecraft.getMinecraft(), label, (mc, runner) -> {
            var reply = execute(mc.thePlayer, tool, args, true);
            runner.finish(reply.has("error") ? reply.get("error").getAsString()
                    : RtsI18n.zhEn("已发送任务请求，请查收进度", "Request sent. Check the quest book for progress"));
        })) return error(RtsI18n.zhEn("请先完成当前任务", "Finish the active task first"));
        var response = new JsonObject();
        response.addProperty("ok", true);
        response.addProperty("awaitingConfirmation", true);
        response.addProperty("notice", TaskManager.get().getLastNotice());
        return response;
    }

    private static boolean consumes(ITask task) {
        return (task instanceof TaskRetrieval && ((TaskRetrieval) task).consume)
                || (task instanceof TaskFluid && ((TaskFluid) task).consume)
                || (task instanceof TaskXP && ((TaskXP) task).consume);
    }

    private static JsonObject summary(UUID id, IQuest quest, UUID user) {
        JsonObject out = new JsonObject();
        out.addProperty("questId", id.toString());
        out.addProperty("name", quest.getProperty(NativeProps.NAME));
        out.addProperty("unlocked", quest.isUnlocked(user));
        out.addProperty("complete", quest.isComplete(user));
        out.addProperty("taskLogic", quest.getProperty(NativeProps.LOGIC_TASK).name());
        out.addProperty("claimed", quest.isComplete(user) && quest.hasClaimed(user));
        return out;
    }

    private static JsonObject taskStatus(DBEntry<ITask> entry, UUID user) {
        ITask task = entry.getValue();
        JsonObject out = new JsonObject();
        out.addProperty("taskId", entry.getID());
        out.addProperty("type", task.getFactoryID().toString());
        out.addProperty("complete", task.isComplete(user));
        out.addProperty("optional", task.ignored(user));
        if (task instanceof TaskLocation location && TechnologyGoal.dimensionOnly(location))
            out.addProperty("dimension", location.dim);
        if (task instanceof TaskRetrieval r) out.addProperty("requireOnlyOneItem", r.requireOnlyOneItem);
        out.addProperty("consumes", consumes(task));
        if (task instanceof ITaskItemInput) {
            int[] progress = null;
            if (task instanceof TaskRetrieval) progress = ((TaskRetrieval) task).getUsersProgress(user);
            if (task instanceof TaskCrafting) progress = ((TaskCrafting) task).getUsersProgress(user);
            JsonArray items = new JsonArray();
            for (BigItemStack requirement : ((ITaskItemInput) task).getItemInputs()) {
                JsonObject item = new JsonObject();
                ItemStack stack = requirement.getBaseStack();
                if (stack != null && stack.getItem() != null) {
                    item.addProperty("registryId", GameData.getItemRegistry().getNameForObject(stack.getItem()));
                    item.addProperty("meta", stack.getItemDamage());
                }
                item.addProperty("oreDict", requirement.getOreDict());
                item.addProperty("required", requirement.stackSize);
                if (progress != null && items.size() < progress.length) item.addProperty("progress", progress[items.size()]);
                items.add(item);
            }
            out.add("items", items);
        }
        return out;
    }

    private static JsonObject route(UUID user, JsonObject args) {
        if (!args.has("questId")) return error("需要目标任务编号");
        var target = LiveQuestBook.id(args.get("questId").getAsString());
        if (!QuestDatabase.INSTANCE.containsKey(target)) return error("找不到目标任务");
        var path = LiveQuestBook.route(List.of(target), Map.of(), user);
        var result = new JsonObject();
        result.addProperty("ok", true);
        result.addProperty("remaining", path.steps().size());
        result.addProperty("completed", QuestDatabase.INSTANCE.values().stream().filter(q -> q.isComplete(user)).count());
        result.addProperty("total", QuestDatabase.INSTANCE.size());
        var steps = new JsonArray();
        for (var node : path.steps()) {
            var quest = QuestDatabase.INSTANCE.get(node.id());
            var item = summary(node.id(), quest, user);
            item.addProperty("name", LiveQuestBook.title(node.id(), quest));
            item.addProperty("number", LiveQuestBook.number(node.id()));
            item.addProperty("url", com.gtnhrts.production.recipe.BrowserRecipes.quest(node.id()).toASCIIString());
            item.addProperty("automatic", node.automatic());
            item.addProperty("manualBranch", path.blocked().contains(node.id()));
            if (path.branches().containsKey(node.id()))
                item.addProperty("selectedPrerequisite", path.branches().get(node.id()).toString());
            steps.add(item);
        }
        result.add("steps", steps);
        return result;
    }

    private static JsonObject error(String message) {
        JsonObject out = new JsonObject();
        out.addProperty("ok", false);
        out.addProperty("error", message);
        return out;
    }
}
