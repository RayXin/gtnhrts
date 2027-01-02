package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.building.projection.BuildReview;
import com.gtnhrts.features.mining.automation.MiningAction;
import com.gtnhrts.navigation.command.MiningRequest;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.TaskReport;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.Locale;

import static com.gtnhrts.ai.WorkshopTools.add;
import static com.gtnhrts.ai.WorkshopTools.row;
import static com.gtnhrts.client.RtsI18n.zhEn;

/** 客户端命令、工具调用与回执共享同一次采矿。断开连接时丢弃未完成的路线。 */
public final class MiningTools {
    private MiningTools() {}
    private static MiningAction last;
    private static int run;

    private static void start(Minecraft mc, MiningRequest request) {
        var tm = TaskManager.get();
        if (tm.terminalBusy() || Harness.active() && !GoalRunner.active() || BuildReview.waiting() || BuildReview.building()
                || (request == null && GoalRunner.active()))
            throw new IllegalArgumentException(zhEn("请先结束当前任务", "Finish the current task first"));
        if (mc.thePlayer.isDead || mc.thePlayer.inventory.getItemStack() != null)
            throw new IllegalArgumentException(zhEn("请先重生或放下光标上的物品", "Respawn or clear the cursor first"));
        var action = request == null ? last : new MiningAction(mc,request);
        if (action == null || request == null && !action.paused()) throw new IllegalArgumentException(zhEn("没有暂停的采矿任务", "No paused mine"));
        if (request == null) action.resume(mc);
        if (!tm.startOperation(zhEn("采矿", "Mining"),action))
            throw new IllegalArgumentException(zhEn("请先放下光标上的物品", "Clear the cursor first"));
        last = action;
        run = MiningEvents.start();
    }

    public static String command(Minecraft mc, String line) {
        if (GoalRunner.active()) throw new IllegalArgumentException(zhEn("请先结束当前任务", "Finish the current task first"));
        start(mc,MiningRequest.parse(line));
        return last.getStatusText();
    }

    public static TaskReport pauseReport() {
        return last == null ? null : last.pauseReport();
    }

    public static String resume(Minecraft mc, TaskReport report) {
        if (report == null || report != pauseReport())
            throw new IllegalArgumentException(zhEn("采矿状态已变化，请重新查看", "Mining status changed. Open it again."));
        start(mc,null);
        return last.getStatusText();
    }

    public static String control(Minecraft mc, String line) {
        var tm = TaskManager.get();
        if (last == null || tm.mining() != last && !last.paused()) return null;
        switch (line.toLowerCase(Locale.ROOT)) {
            case "#status": return last.getStatusText();
            case "#stop", "#cancel":
                if (tm.mining() == last) tm.stopAll(true);
                last = null;
                return zhEn("采矿已停止", "Mining stopped");
            case "#pause":
                if (!last.paused()) last.requestPause();
                return zhEn("暂停采矿，输入 #resume 继续", "Mining paused. Use #resume");
            case "#resume":
                if (last.paused()) start(mc,null);
                return last.getStatusText();
            default: return null;
        }
    }

    static MiningRequest request(String name, JsonObject a) {
        boolean vein = name.equals("mine_vein");
        var names = a.has("query") ? List.of(AgentPlan.text(a,"query").strip().split("\\s+")) : List.<String>of();
        var p = a.has("x") || a.has("y") || a.has("z") ? AgentPlan.position(a) : null;
        return new MiningRequest(vein,names,p,AiToolExecutor.getInt(a,"limit",Integer.MAX_VALUE),
                vein || AiToolExecutor.getBool(a,"torch",false));
    }

    static String execute(Minecraft mc, String name, JsonObject args) {
        try {
            WorkshopSchema.validateCall(name,args);
            int waitSeconds = AiToolExecutor.getInt(args,"waitSeconds",0);
            if (waitSeconds < 0 || waitSeconds > 3600) throw new IllegalArgumentException("waitSeconds");
            if (name.equals("mining_status"))
                return last == null ? WorkshopTools.ok("phase","idle") : report(last).toString();
            start(mc,name.equals("mining_resume") ? null : request(name,args));
            var result = report(last);
            result.addProperty("started",true);
            return result.toString();
        } catch (IllegalArgumentException e) {
            return AiToolExecutor.errJson(e.getMessage());
        }
    }

    static JsonObject report(MiningAction action) {
        boolean active = action.code().isEmpty();
        var result = row("ok",active || action.code().equals("completed"),"miningRun",run,
                "mode",action.vein() ? "mine_vein" : "mine","torch",action.torch(),
                "phase",active ? "running" : action.paused() ? "deferred" : action.code().equals("completed") ? "completed" : "failed",
                "detail",action.getStatusText(),"mined",action.mined(),"cleared",action.cleared(),"areaStrikes",action.strikes(),
                "torches",action.torches(),"sealed",action.sealed(),
                "skipped",action.skipped().size());
        if (!active) result.addProperty("code",action.code());
        if (action.focus()!=null) add(result,"target",action.focus());
        if (action.bounds()!=null) add(result,"bounds",action.bounds(),"predicted",action.predicted());
        if (action.paused()) add(result,"returnTo",action.stopPosition(),"reason",action.pauseReport().reason(),
                "next",action.pauseReport().advice() + " · mining_resume");
        if (action.stock() != null) add(result,"remainingOres",action.stock());
        if (!action.skipped().isEmpty()) add(result,"skippedBlocks",action.skipped().entrySet().stream().limit(24)
                .map(e -> row("pos",e.getKey(),"reason",e.getValue())).toList());
        return result;
    }

    public static void finished(MiningAction mine) {
        if (mine == last) MiningEvents.finish(report(mine).toString());
    }

    public static void disconnected() { last = null; }
}
