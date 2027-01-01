package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** MCP 可以等到采矿交还角色。只在 HTTP 线程等待，保留其他工作线程处理查询和急停。 */
final class MiningEvents {
    private record Run(int id, CompletableFuture<String> result) {}
    private static volatile Run current = new Run(0,new CompletableFuture<>());
    private static final Semaphore listener = new Semaphore(1);

    static int start() {
        current = new Run(current.id+1,new CompletableFuture<>());
        return current.id;
    }

    static void finish(String result) { current.result.complete(result); }

    static String waitFor(String response, JsonObject args) {
        if (!args.has("waitSeconds")) return response;
        var run = current;
        var reply = new JsonParser().parse(response).getAsJsonObject();
        if (!reply.has("miningRun") || reply.get("miningRun").getAsInt() != run.id) return response;
        int seconds = args.get("waitSeconds").getAsInt();
        if (seconds < 1 || seconds > 3600 || !listener.tryAcquire()) return response;
        try {
            return run.result.get(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ignored) {
            // 请求超时不取消仍由游戏持有的作业。
        } finally {
            listener.release();
        }
        return response;
    }
}
