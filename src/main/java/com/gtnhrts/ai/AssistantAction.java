package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.List;
import java.util.regex.Pattern;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 无参数的整句命令直接交给客户端。带条件、数量、否定或多个目标的请求仍由模型理解。 */
enum AssistantAction {
    SLIME("harvest_slime_trees", "(?:砍|砍掉|砍伐|收割|采收)(?:一下|下)?(?:眼前|面前|前面|前方)?的?(?:这批|这一批|一批|这些|所有)?史莱姆树"),
    BASE("plan_base", "(?:规划|布局|设计)(?:一下|下)?(?:我的|一个)?基地"),
    STORAGE("organize_storage", "(?:整理|收拾|归类)(?:一下|下)?(?:(?:附近|周围)的?)?(?:箱子|仓库)");

    private final String tool;
    private final Pattern command;

    AssistantAction(String tool, String phrase) {
        this.tool = tool;
        command = Pattern.compile("(?:麻烦|请)?(?:你)?(?:帮我|给我)?" + phrase + "吧?[。！!]*");
    }

    static AssistantAction match(String prompt) {
        String text = prompt.strip().replace(" ", "");
        for (var action : values()) if (action.command.matcher(text).matches()) return action;
        return null;
    }

    OpenAiCompatClient.ChatOutcome run(OpenAiCompatClient.ToolHandler handler, OpenAiCompatClient.TurnListener listener) {
        String response = handler.execute(tool, new JsonObject());
        var call = new OpenAiCompatClient.ExecutedTool(tool, "{}", response);
        listener.onToolExecuted(call);
        String receipt = OpenAiCompatClient.executionReceipt(response);
        if (receipt != null) return new OpenAiCompatClient.ChatOutcome(true, receipt, "", List.of(call));
        var result = new JsonParser().parse(response).getAsJsonObject();
        String error = result.has("error") ? result.get("error").getAsString()
                : zhEn("未能启动，请用 /rts status 查看当前任务", "Could not start. Use /rts status to check your task");
        return new OpenAiCompatClient.ChatOutcome(false, "", error, List.of(call));
    }
}
