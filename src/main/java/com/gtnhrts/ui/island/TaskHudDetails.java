package com.gtnhrts.ui.island;

import com.gtnhrts.api.ui.ProjectionUiApi.ProjectionStatusSnapshot;
import com.gtnhrts.client.AutoInputGuard;
import com.gtnhrts.client.RtsKeyHandler;
import com.gtnhrts.features.mining.MiningManager;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.production.execution.JobProgress;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.TaskReport;
import com.gtnhrts.ui.island.MuoniumIslandBridge.RtsSummarySnapshot;
import com.gtnhrts.ui.island.TaskPanelText.Field;
import com.gtnhrts.ui.island.TaskPanelText.Line;
import com.gtnhrts.ui.screen.OrderTiming;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** Extra facts from the former HUD, sampled together with the report, never drawn separately. */
record TaskHudDetails(String action, List<Line> lines, Inspection inspection, JobProgress production,
                      String nextOrder, String pageKey) {
    record Inspection(String name, String location, String skip, String exclude) {}
    TaskHudDetails(String action, List<Line> lines, Inspection inspection) {
        this(action, lines, inspection, null, "", "");
    }
    TaskHudDetails(String action, List<Line> lines) { this(action, lines, null); }
    static final TaskHudDetails EMPTY = new TaskHudDetails("", List.of());

    static TaskHudDetails capture(Minecraft mc, RtsSummarySnapshot summary, ProjectionStatusSnapshot builds) {
        if (summary.report == null) return EMPTY;
        if (summary.modeId == RtsSummarySnapshot.MODE_PUZZLE) {
            return new TaskHudDetails("[" + RtsKeyHandler.keyLabel(RtsKeyHandler.KEY_PRODUCE_HOVER, "K")
                    + zhEn("] 停止   [", "] Stop   [") + RtsKeyHandler.keyLabel(RtsKeyHandler.KEY_PUZZLE_HINTS, "L")
                    + zhEn("] 棋盘提示", "] Board hints"), List.of());
        }
        var lines = new ArrayList<Line>();
        var tm = TaskManager.get();
        if (tm.manualInspection() && summary.report.state() == TaskReport.State.WAITING) {
            var pos = tm.inspectionHighlight(false);
            if (pos != null) {
                var station = com.gtnhrts.world.StationRegistry.get().discoveredAt(pos);
                var label = station == null ? zhEn("高亮的容器", "Highlighted container") : station.displayName;
                String unbound = zhEn("未绑定", "Unbound");
                return new TaskHudDetails(RtsKeyHandler.inspectionKeys(), List.of(), new Inspection(label, pos.toString(),
                        RtsKeyHandler.keyLabel(RtsKeyHandler.KEY_SKIP_STORAGE, unbound),
                        RtsKeyHandler.keyLabel(RtsKeyHandler.KEY_EXCLUDE_STORAGE, unbound)));
            }
        }
        var projection = tm.getActiveProjection();
        if (projection != null && projection.itemKey != null) {
            lines.add(new Line(Field.TARGET, projection.itemKey.displayName + " " + projection.pos));
        }
        var demolition = tm.getActiveDemolition();
        if (demolition != null) lines.add(new Line(Field.TARGET, demolition.label + " " + demolition.pos));
        if (builds != null) {
            if (summary.modeId != RtsSummarySnapshot.MODE_PROJECTION && builds.pendingOrActiveCount > 0)
                lines.add(new Line(Field.QUEUE, zhEn("待建 ", "Pending builds ") + builds.pendingOrActiveCount));
            if (builds.failedCount > 0)
                lines.add(new Line(Field.DETAIL, zhEn("建造失败 ", "Failed builds ") + builds.failedCount));
        }
        var nav = NavigationEngine.get();
        if (nav.isBusy()) {
            var path = nav.getCurrentPath();
            if (path != null) lines.add(new Line(Field.DETAIL, zhEn("路线 ", "Path ")
                    + nav.getCurrentPathIndex() + "/" + path.length()));
            var miner = MiningManager.get().getMiner();
            if (miner.isActive() && summary.modeId != RtsSummarySnapshot.MODE_MINING)
                lines.add(new Line(Field.DETAIL, zhEn("已挖矿石 ", "Mined ") + miner.getMinedCount()));
        }
        var job = tm.getActiveJob();
        JobProgress production = null;
        if (summary.modeId == RtsSummarySnapshot.MODE_CRAFTING && job != null && !job.getPlan().stages.isEmpty()) {
            var plan = job.getPlan();
            production = job.progress();
            String bottleneck = OrderTiming.bottleneck(plan, job.timeline());
            if (!bottleneck.isBlank()) lines.add(new Line(Field.RUN, bottleneck));
            if (plan.baseResourcesUsed != null) {
                int stock = 0;
                for (var entry : plan.baseResourcesUsed.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0) continue;
                    lines.add(new Line(Field.STOCK, TaskReport.amount(entry.getKey(), entry.getValue())));
                    if (++stock == 3) break;
                }
            }
        }
        String panel = "[" + RtsKeyHandler.openRtsKeyLabel() + "] " + zhEn("主面板", "Main panel");
        String key = RtsKeyHandler.stopAllKeyLabel();
        String action = switch (summary.report.state()) {
            case PAUSED -> job == null ? "[" + RtsKeyHandler.builderKeyLabel() + "] " + zhEn("建造", "Build")
                    : "[" + key + "] " + zhEn("继续", "Resume");
            case HELD -> job == null ? panel + zhEn(" · 检查队列", " · Review queue")
                    : "[" + key + "] " + zhEn("处理后继续", "Fix and resume");
            case FAILED -> panel;
            default -> {
                if (job != null && job.isFurnaceSuspended()) yield "[" + key + "] " + zhEn("继续", "Resume");
                if (job != null) yield "[" + key + "] " + zhEn("暂停", "Pause");
                if (tm.isAutoControlActive() || summary.modeId == RtsSummarySnapshot.MODE_PROJECTION)
                    yield "[" + key + "] " + zhEn("停止", "Stop");
                yield panel;
            }
        };
        if (AutoInputGuard.isMouseLocked(mc)) action = zhEn("鼠标已锁定 · ", "Mouse locked · ") + action;
        if (job != null) action += "   [Shift+" + key + "] " + zhEn("停止", "Stop");
        lines.add(new Line(Field.KEYS, panel + "   [" + RtsKeyHandler.builderKeyLabel() + "] "
                + zhEn("建造", "Build") + "   [" + RtsKeyHandler.openOreSimKeyLabel() + "] "
                + zhEn("探索", "Explore") + "   [" + RtsKeyHandler.toggleHudKeyLabel() + "] "
                + zhEn("隐藏浮窗", "Hide HUD")));
        if (production == null) return new TaskHudDetails(action, List.copyOf(lines));
        String next = tm.nextOrderLabel();
        if (!next.isEmpty()) lines.add(new Line(Field.QUEUE, next));
        return new TaskHudDetails(action, List.copyOf(lines), null, production, next,
                "[Shift+" + RtsKeyHandler.toggleHudKeyLabel() + "] " + zhEn("翻页", "Next"));
    }
}
