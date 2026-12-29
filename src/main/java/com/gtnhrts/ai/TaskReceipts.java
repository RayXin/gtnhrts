package com.gtnhrts.ai;

import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.gtnhrts.ai.WorkshopTools.row;

/** 客户端线程独占。保留最近的结果，更早的任务号仍不能重复执行。 */
final class TaskReceipts {
    private record Request(String name, JsonObject params, JsonObject result) {}
    private final Map<String, Request> history = new LinkedHashMap<>();
    private final Set<String> expired = new HashSet<>();
    private Request active;
    private Object owner;

    JsonObject lookup(String id, String name, JsonObject args) {
        var previous = history.get(id);
        if (previous == null) {
            if (expired.contains(id)) return error("expired", "回执已过期，请核对现场");
            return null;
        }
        if (name != null && (!name.equals(previous.name) || !args.equals(previous.params)))
            return error("conflict", "任务号已用于其他参数");
        return previous.result;
    }

    static JsonObject error(String code, String message) {
        return row("ok",false,"phase","failed","code",code,"error",message);
    }

    JsonObject begin(String id, String name, JsonObject args, Object owner, JsonObject result) {
        if (active != null && owner != null || history.containsKey(id) || expired.contains(id)) throw new IllegalStateException(id);
        if (history.size() >= 256) {
            var first = history.entrySet().stream().filter(e -> e.getValue()!=active).findFirst().orElseThrow().getKey();
            expired.add(first);
            history.remove(first);
        }
        result.addProperty("task",id);
        var request = new Request(name,args,result);
        history.put(id,request);
        if (owner != null) {
            this.owner = owner;
            active = request;
            update("started","","");
        }
        return result;
    }

    JsonObject current() { return active == null ? null : active.result; }
    void transfer(Object next) { owner = Objects.requireNonNull(next); }
    Object owner() { return owner; }
    boolean owns(Object key) { return key != null && Objects.equals(key,owner); }
    String name() { return active == null ? "" : active.name; }

    // 恢复前已交付的数量只算订单进度，不能再次从背包入库。
    int recoveryReceived(int accounted) {
        var receipt=current();
        receipt.addProperty("accounted",accounted);
        if (!receipt.has("heldAfter")) return 0;
        int delta=receipt.get("heldAfter").getAsInt()-receipt.get("heldBefore").getAsInt();
        return Math.max(0,Math.min(delta,Math.min(accounted,receipt.get("due").getAsInt())));
    }

    void update(String phase, String detail, String next) {
        if (active == null) return;
        var out = current();
        out.addProperty("phase",phase);
        out.remove("detail");
        out.remove("next");
        if (detail != null && !detail.isBlank()) out.addProperty("detail",detail);
        if (next != null && !next.isBlank()) out.addProperty("next",next);
    }

    void finish(Object key, boolean success, int received, String detail) {
        if (!owns(key)) return;
        var out = current();
        if (received >= 0) out.addProperty("received",received);
        boolean partial=false;
        if (!success) {
            for (String keyName:java.util.List.of("received","stored","eaten","done","generations")) {
                if (out.has(keyName) && out.get(keyName).getAsInt()>0) { partial=true; break; }
            }
        }
        out.addProperty("ok",success);
        update(success ? "completed" : partial ? "partial" : "failed",detail,
                success ? "" : "核对实收和剩余物品，勿重发");
        active = null;
        owner = null;
    }

    void defer(Object key, String detail, String next) {
        if (!owns(key)) return;
        current().addProperty("ok",false);
        update("deferred",detail,next);
        active=null;
        owner=null;
    }

    void interrupt(String code, String detail) {
        if (active == null) return;
        current().addProperty("code",code);
        finish(owner,false,-1,detail);
    }
}
