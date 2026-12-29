package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AssistantActionTest {
    @Test void dispatchOnlyExplicitWholeRequests() {
        assertEquals(AssistantAction.SLIME, AssistantAction.match("帮我砍一下眼前的一批史莱姆树"));
        assertEquals(AssistantAction.BASE, AssistantAction.match("请帮我规划一下基地。"));
        assertEquals(AssistantAction.STORAGE, AssistantAction.match("整理附近的箱子"));
        for (String request : List.of("不要整理箱子", "怎么砍史莱姆树", "整理箱子？", "砍前面三棵史莱姆树",
                "先整理箱子再砍树", "规划一下基地但别挡住路", "砍史莱姆树并补种", "整理眼前的箱子", "整理这些箱子"))
            assertNull(AssistantAction.match(request), request);
    }

    @Test void showTheActualOutcomeAndReportTheTool() {
        var calls = new ArrayList<String>();
        var listener = new OpenAiCompatClient.TurnListener() {
            @Override public void onToolExecuted(OpenAiCompatClient.ExecutedTool tool) { calls.add(tool.name); }
        };
        var preview = AssistantAction.BASE.run((name, args) ->
                "{ok:true,awaitingConfirmation:true,notice:'预览 /rts confirm'}", listener);
        assertEquals("预览 /rts confirm", preview.reply);
        var denied = AssistantAction.SLIME.run((name, args) -> "{ok:false,error:'缺少伐木斧'}", listener);
        assertFalse(denied.success);
        assertEquals("缺少伐木斧", denied.error);
        assertEquals(List.of("plan_base", "harvest_slime_trees"), calls);
    }

    private static String response(String content) {
        var msg = AiToolSchema.messageObj("assistant", content);
        return "{choices:[{message:" + msg + ",finish_reason:'stop'}]}";
    }

    @Test void readsScalarAndNestedParametersWithoutConvertingStrings() {
        var reply = AiToolSchema.parseAssistantResponse(response("""
                <｜DSML｜function_calls>
                <｜DSML｜invoke name="run_plan">
                <｜DSML｜parameter name="jobs" string="false">[{"tool":"organize_storage","arguments":{"radius":12}}]</｜DSML｜parameter>
                </｜DSML｜invoke>
                <｜DSML｜invoke name="quest_status">
                <｜DSML｜parameter name="questId" string="true">0001</｜DSML｜parameter>
                </｜DSML｜invoke>
                </｜DSML｜function_calls>
                """));
        assertTrue(reply.content.isBlank());
        assertEquals(2, reply.toolCalls.size());
        assertEquals(12, AgentPlan.parse(reply.toolCalls.get(0).arguments).get(0).arguments().get("radius").getAsInt());
        assertEquals("0001", reply.toolCalls.get(1).arguments.get("questId").getAsString());
    }

    @Test void noPartialCallsAndNativeCallsTakePriority() {
        String call = "<||DSML||invoke name=\"plan_base\"></||DSML||invoke>";
        String open = "<||DSML||function_calls>" + call;
        String close = "</||DSML||function_calls>";
        for (String broken : List.of("<||DSML||>", open, open + "<||DSML||invoke" + close,
                open + call.replace("plan_base", "not_a_tool") + close, "```\n" + open + close + "\n```"))
            assertThrows(IllegalArgumentException.class, () -> AiToolSchema.parseAssistantResponse(response(broken)));
        var truncated = AiToolSchema.parseAssistantResponse(response(open).replace("'stop'", "'length'"));
        assertTrue(truncated.truncated);
        assertFalse(truncated.hasToolCalls());
        assertFalse(truncated.content.contains("DSML"));
        var nativeCall = AiToolSchema.parseAssistantResponse(response(open + close).replace("message:{",
                "message:{tool_calls:[{id:'fixed',function:{name:'get_status',arguments:'{}'}}],"));
        assertEquals(1, nativeCall.toolCalls.size());
        assertEquals("get_status", nativeCall.toolCalls.get(0).name);
        assertEquals("", nativeCall.content);
    }

    @Test void normalizeDsmlForTheNextTurnAndStopOnReceipt() throws Exception {
        var requests = new ArrayList<JsonObject>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        server.createContext("/chat/completions", exchange -> {
            var req = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new JsonParser().parse(req).getAsJsonObject());
            String tool = requests.size() == 1 ? "scan_stations" : "organize_storage";
            String arg = requests.size() == 1 ? "" : "<||DSML||parameter name=\"radius\" string=\"false\">10</||DSML||parameter>";
            byte[] bytes = response("<||DSML||function_calls><||DSML||invoke name=\"" + tool + "\">" + arg
                    + "</||DSML||invoke></||DSML||function_calls>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            var result = OpenAiCompatClient.runConversation("http://127.0.0.1:" + server.getAddress().getPort(),
                    "local", "model", "", List.of(), "先扫描，再整理十格内的箱子", 3, (name, args) ->
                            name.equals("scan_stations") ? "{ok:true}" : "{ok:true,started:true,notice:'整理中'}");
            assertTrue(result.success, result.error);
            assertFalse(result.reply.contains("DSML"));
            assertEquals(2, requests.size());
            assertEquals("{\"radius\":10}", result.executedTools.get(1).argumentsJson);
            var messages = requests.get(1).getAsJsonArray("messages");
            var assistant = messages.get(2).getAsJsonObject();
            assertFalse(assistant.toString().contains("DSML"));
            assertEquals(assistant.getAsJsonArray("tool_calls").get(0).getAsJsonObject().get("id"),
                    messages.get(3).getAsJsonObject().get("tool_call_id"));
        } finally {
            server.stop(0);
        }
    }
}
