package com.gtnhrts.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 部分接口把 DeepSeek 的工具调用直接放进 content。只有完整的一组调用才能交给执行器。 */
final class DsmlCalls {
    private static final Pattern TOKEN = Pattern.compile("(?<=<|</)[｜|]{1,2}DSML[｜|]{1,2}");
    private static final Pattern WRAPPER = Pattern.compile("<@(function_calls|tool_calls)>\\s*");
    private static final Pattern INVOKE = Pattern.compile("<@invoke\\s+name=\"(\\w+)\">\\s*");
    private static final Pattern PARAM = Pattern.compile(
            "<@parameter\\s+name=\"(\\w+)\"\\s+string=\"(true|false)\">(.*?)</@parameter>\\s*",
            Pattern.DOTALL);
    private static final Pattern END = Pattern.compile("</@invoke>\\s*");

    private DsmlCalls() {}

    static boolean present(String text) {
        return TOKEN.matcher(text).find();
    }

    static JsonArray read(String text) {
        String body = TOKEN.matcher(text.strip()).replaceAll("@");
        var wrapper = WRAPPER.matcher(body);
        if (!wrapper.lookingAt()) throw new IllegalArgumentException("function_calls");
        var tools = AiToolSchema.buildOpenAiToolsJson();
        var calls = new JsonArray();
        int cursor = wrapper.end();
        var invoke = INVOKE.matcher(body);
        while (invoke.region(cursor, body.length()).lookingAt()) {
            String name = invoke.group(1);
            JsonObject schema = parameters(tools, name);
            var args = new JsonObject();
            cursor = invoke.end();
            var param = PARAM.matcher(body);
            while (param.region(cursor, body.length()).lookingAt()) {
                String key = param.group(1), value = param.group(3);
                if (args.has(key) || !schema.getAsJsonObject("properties").has(key)
                        || value.contains("<@") || value.contains("</@")) throw new IllegalArgumentException("parameter");
                if ("true".equals(param.group(2))) {
                    args.addProperty(key, value);
                } else {
                    var parsed = new JsonParser().parse(value);
                    if (parsed.isJsonNull() || parsed.isJsonPrimitive() && parsed.getAsJsonPrimitive().isString())
                        throw new IllegalArgumentException("value");
                    args.add(key, parsed);
                }
                cursor = param.end();
            }
            if (schema.has("required")) for (var key : schema.getAsJsonArray("required"))
                if (!args.has(key.getAsString())) throw new IllegalArgumentException("required");
            Matcher end = END.matcher(body).region(cursor, body.length());
            if (!end.lookingAt()) throw new IllegalArgumentException("invoke");
            cursor = end.end();
            var fn = new JsonObject();
            fn.addProperty("name", name);
            fn.addProperty("arguments", args.toString());
            var call = new JsonObject();
            call.addProperty("id", "call_" + calls.size());
            call.addProperty("type", "function");
            call.add("function", fn);
            calls.add(call);
        }
        if (calls.size() == 0 || !body.substring(cursor).equals("</@" + wrapper.group(1) + ">"))
            throw new IllegalArgumentException("incomplete calls");
        return calls;
    }

    private static JsonObject parameters(JsonArray tools, String name) {
        for (var tool : tools) {
            var fn = tool.getAsJsonObject().getAsJsonObject("function");
            if (name.equals(fn.get("name").getAsString())) return fn.getAsJsonObject("parameters");
        }
        throw new IllegalArgumentException("unknown tool");
    }
}
