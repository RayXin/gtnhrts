package com.gtnhrts.ui.island;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.production.execution.JobProgress;
import com.gtnhrts.production.execution.JobProgress.Machine;
import com.gtnhrts.production.execution.JobProgress.Stage;
import com.gtnhrts.production.recipe.ProductionTimeline;
import com.gtnhrts.ui.island.MuoniumIslandBridge.RtsSummarySnapshot;

import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.production.recipe.ProductionTimeline.State.*;

/** Render the real task panel locally, without publishing a notification or touching the active job. */
public final class TaskHudPreview {
    private final TaskIslandPanel panel = new TaskIslandPanel();
    final RtsSummarySnapshot sample = new RtsSummarySnapshot(
            zhEn("LV 初级电路 ×64", "LV Basic Circuit ×64"), zhEn("前往原料箱", "Walking to storage"),
            "", "", RtsSummarySnapshot.MODE_CRAFTING, true, 2.0 / 7);
    final TaskHudDetails details = example();

    private static TaskHudDetails example() {
        var stages = List.of(
                step(1, zhEn("卷板机", "Bender"), zhEn("铜板", "Copper plate"), 32, 32, 100, ""),
                step(2, zhEn("合金炉", "Alloy smelter"), zhEn("红色合金锭", "Red alloy"), 32, 32, 100, ""),
                step(3, zhEn("线材轧机", "Wiremill"), zhEn("细铜线", "Fine copper wire"), 128, 72, 68, ""),
                step(4, zhEn("组装机", "Assembler"), zhEn("电路板", "Circuit board"), 64, 16, 38, ""),
                step(5, zhEn("切割机", "Cutter"), zhEn("玻璃管", "Glass tube"), 32, 0, 0, ""),
                step(6, zhEn("组装机", "Assembler"), zhEn("真空管", "Vacuum tube"), 64, 0, 0, "#3, #5"),
                step(7, zhEn("电路组装机", "Circuit assembler"), zhEn("初级电路", "Basic circuit"), 64, 0, 0, "#4, #6"));
        var machines = List.of(machine(stages.get(2), "(124, 65, -38)"), machine(stages.get(3), "(127, 65, -38)"));
        var job = new JobProgress(2, 5, zhEn("取料 · 玻璃 ×32", "Fetch · Glass ×32"),
                stages, stages.subList(5, 7), machines, 3000, false, false);
        return new TaskHudDetails(zhEn("示例任务", "Preview"), List.of(), null, job,
                zhEn("LV 电动马达 ×8", "LV Electric Motor ×8"), "");
    }

    private static Stage step(int n, String station, String product, int qty, int received, int percent, String deps) {
        var state = received == qty ? DONE : deps.isEmpty() ? ACTIVE : PENDING;
        var time = new ProductionTimeline.Step(state, percent * 10L, 1000, (100 - percent) * 10L,
                percent, percent > 0 && percent < 100, received);
        return new Stage(n, station, product, qty, false, time, deps, 0);
    }

    private static Machine machine(Stage stage, String pos) {
        return new Machine(stage, stage.station(), pos, zhEn("加工中", "Running"), true, false);
    }

    public int height() {
        return (RtsConfig.uiIslandStyle == RtsDynamicIsland.STYLE_COMPACT ? 38
                : (int) panel.prepare(sample, details,
                        new IslandLayout.Slot(0, 0, ProductionPanel.WIDTH, ProductionPanel.MAX_HEIGHT), "", "info")) + 8;
    }

    public void draw(int w, int h) {
        int width = Math.min(ProductionPanel.WIDTH, w - 8);
        panel.prepare(sample, details, new IslandLayout.Slot((w - width) / 2, 4, width, h - 8), "", "info");
        panel.draw(sample);
    }
}
