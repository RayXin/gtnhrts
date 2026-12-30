package com.gtnhrts.ui.island;

import com.gtnhrts.production.execution.JobProgress;
import com.gtnhrts.production.execution.JobProgress.Machine;
import com.gtnhrts.production.execution.JobProgress.Stage;
import com.gtnhrts.production.execution.TaskReport;
import com.gtnhrts.ui.glass.CommanderSkin;
import com.gtnhrts.ui.glass.RtsIcons;
import com.gtnhrts.ui.glass.RtsTrueTypeFont;
import com.gtnhrts.ui.screen.OrderTiming;
import com.gtnhrts.ui.theme.RtsTheme;
import com.gtnhrts.ui.theme.RtsTheme.Palette;

import java.util.ArrayList;
import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.production.recipe.ProductionTimeline.State.*;
import static com.gtnhrts.ui.glass.RtsIcons.Icon.*;
import static com.gtnhrts.ui.island.TaskIslandPanel.HEADER;

/** 固定标题、页签和操作区。正文使用浮窗避让小地图等元素后剩下的空间。 */
final class ProductionPanel {
    static final int WIDTH = 368;
    static final int MAX_HEIGHT = 316;
    private static final int BODY = HEADER + 31, FOOTER = 25;
    private static final int STEP = 23, MACHINE_ROW = 52, LINE = 18, SECTION = 21, RUN = 35;
    static final int MIN_HEIGHT = BODY + MACHINE_ROW + FOOTER;
    private enum Tab { OVERVIEW, PLAN, MACHINES, DETAILS }

    private Tab tab = Tab.OVERVIEW;
    private int page, pages, perPage;
    private int nowHeight, runs, next;
    private boolean showOrder, dense;
    private TaskReport report;
    private TaskHudDetails details;
    private JobProgress job;
    private List<List<TaskPanelText.Line>> text = List.of();
    private double x, y, w, h;
    private int capacity;
    private RtsTrueTypeFont body, strong, small;

    void reset() {
        tab = Tab.OVERVIEW;
        page = 0;
        report = null;
        details = null;
        job = null;
        text = List.of();
    }

    String count(JobProgress progress, double width) {
        String n = progress.done() + "/" + progress.stages().size();
        String full = zhEn("完成 ", "Done ") + n;
        return width >= 265 && RtsTrueTypeFont.bold(10.5f).width(full) <= width * .24 ? full : n;
    }

    double prepare(TaskReport current, TaskHudDetails info, IslandLayout.Slot slot) {
        body = RtsTrueTypeFont.regular(11.5f);
        strong = RtsTrueTypeFont.bold(11.5f);
        small = RtsTrueTypeFont.bold(10.5f);
        int room = (int) Math.min(MAX_HEIGHT, slot.availableHeight()) - BODY - FOOTER;
        x = slot.x();
        y = slot.y();
        if (details != info || report != current || w != slot.width() || capacity != room) {
            report = current;
            details = info;
            job = info.production();
            w = slot.width();
            capacity = room;
            text = List.of();
        }
        pages = 1;
        if (tab == Tab.DETAILS && text.isEmpty()) {
            var extra = new ArrayList<>(info.lines());
            extra.add(0, new TaskPanelText.Line(TaskPanelText.Field.TARGET, report.task()));
            extra.add(new TaskPanelText.Line(TaskPanelText.Field.DETAIL, zhEn(
                    "预计时间只计算加工，不含走路、缺料和缺电等待。", "Estimates exclude travel, supply and power delays.")));
            if (small.width(info.action()) + small.width(info.pageKey()) > w - 30)
                extra.add(new TaskPanelText.Line(TaskPanelText.Field.KEYS, info.action()));
            text = TaskPanelText.pages(report, extra, room / LINE, w - 70, body::width);
        }
        int used = switch (tab) {
            case OVERVIEW -> overviewHeight();
            case PLAN -> rows(job.stages().size(), STEP);
            case MACHINES -> rows(job.machines().size(), MACHINE_ROW);
            case DETAILS -> {
                pages = text.size();
                yield text.get(Math.min(page, pages - 1)).size() * LINE;
            }
        };
        page = Math.min(page, pages - 1);
        h = BODY + Math.max(MACHINE_ROW, used) + FOOTER;
        return h;
    }

    private int rows(int count, int height) {
        perPage = capacity / height;
        pages = Math.max(1, (count + perPage - 1) / perPage);
        int start = Math.min(page, pages - 1) * perPage;
        return Math.min(perPage, count - start) * height;
    }

    private int overviewHeight() {
        dense = capacity < 2 * LINE + SECTION * 2 + RUN + STEP;
        if (dense) {
            nowHeight = report.alert() && capacity >= 2 * LINE + 2 * STEP ? 2 * LINE : STEP;
            runs = Math.min(job.machines().size(), Math.max(0, (capacity - nowHeight - STEP) / STEP));
            next = 1;
            showOrder = false;
            return nowHeight + (runs + next) * STEP;
        }
        nowHeight = 2 * LINE;
        int room = capacity - nowHeight;
        // 优先留出下一步，再分配并行机器与更多待办。
        int reserve = room >= SECTION + STEP ? SECTION + STEP : 0;
        runs = Math.min(Math.min(3, job.machines().size()), Math.max(0, (room - SECTION - reserve) / RUN));
        if (runs > 0) room -= SECTION + runs * RUN;
        showOrder = !details.nextOrder().isBlank() && room >= SECTION + STEP * (job.upcoming().isEmpty() ? 1 : 2);
        if (showOrder) room -= STEP;
        int candidates = job.upcoming().isEmpty() && !showOrder ? 1 : job.upcoming().size();
        next = Math.min(Math.min(2, candidates), Math.max(0, (room - SECTION) / STEP));
        if (next > 0 || showOrder) room -= SECTION + next * STEP;
        return capacity - room;
    }

    void advance() {
        if (++page < pages) return;
        page = 0;
        tab = switch (tab) {
            case OVERVIEW -> Tab.PLAN;
            case PLAN -> job.machines().isEmpty() ? Tab.DETAILS : Tab.MACHINES;
            case MACHINES -> Tab.DETAILS;
            case DETAILS -> Tab.OVERVIEW;
        };
    }

    private double navWidth() { return w < 250 ? 52 : 82; }
    private double tabWidth() { return (w - navWidth() - 14) / 4; }

    void click(double dx, double dy) {
        if (dy >= HEADER && dy < BODY && dx >= 7) {
            int index = (int) ((dx - 7) / tabWidth());
            if (index < 4) {
                tab = Tab.values()[index];
                page = 0;
            } else if (pages > 1) {
                page = Math.floorMod(page + (dx < w - 7 - navWidth() / 2 ? -1 : 1), pages);
            }
        } else if (tab == Tab.OVERVIEW && dy >= BODY + nowHeight && dy < h - FOOTER) {
            double machineHeight = dense ? runs * STEP : SECTION + runs * RUN;
            tab = runs > 0 && dy < BODY + nowHeight + machineHeight ? Tab.MACHINES : Tab.PLAN;
            page = 0;
        } else if (dy >= h - FOOTER || pages > 1) advance();
    }

    void draw(Palette p, String notice, String tone) {
        drawNavigation(p);
        double top = y + BODY;
        int start = page * perPage;
        switch (tab) {
            case OVERVIEW -> drawOverview(p, top);
            case PLAN -> {
                for (int i = start; i < Math.min(start + perPage, job.stages().size()); i++, top += STEP)
                    drawStage(p, job.stages().get(i), top);
            }
            case MACHINES -> {
                if (job.machines().isEmpty())
                    label(body, zhEn("当前没有机器在加工", "No machines assigned"), x + 12, top + 24, w - 24, p.muted);
                for (int i = start; i < Math.min(start + perPage, job.machines().size()); i++, top += MACHINE_ROW)
                    drawMachine(p, job.machines().get(i), top, true);
            }
            case DETAILS -> {
                for (var line : text.get(page)) {
                    int color = line.field() == TaskPanelText.Field.REASON && report.alert() ? warning(p)
                            : line.field() == TaskPanelText.Field.CHECK ? p.trmAccentText() : p.ink;
                    label(small, line.field().label(report.state()), x + 12, top + LINE / 2, 40, p.muted);
                    label(body, line.text(), x + 55, top + LINE / 2, w - 66, color);
                    top += LINE;
                }
            }
        }
        double fy = y + h - FOOTER;
        CommanderSkin.divider(p, x + 12, fy, w - 24, true);
        if (!notice.isBlank()) {
            label(small, notice, x + 12, fy + 12, w - 24, RtsDynamicIsland.toneColor(tone, p));
        } else {
            double left = right(small, details.pageKey(), fy + 12, w * .45, p.trmAccentText());
            String action = details.action();
            int stop = action.indexOf("   [Shift+");
            if (stop > 0 && small.width(action) > left - x - 18) action = action.substring(0, stop);
            label(small, action, x + 12, fy + 12, left - x - 18, p.muted);
        }
    }

    private void drawNavigation(Palette p) {
        double span = w - 22;
        int size = job.stages().size();
        if (span / size >= 7) {
            for (int i = 0; i < size; i++) {
                var step = job.stages().get(i);
                int color = switch (step.time().state()) {
                    case DONE -> p.trmOk();
                    case ACTIVE -> p.accent;
                    case PENDING -> step.number() == job.focus() ? p.accent : p.trmHairline();
                };
                CommanderSkin.badge(p, x + 12 + i * span / size, y + HEADER, span / size - 2, 3, color);
            }
        } else {
            CommanderSkin.progressBar(p, x + 12, y + HEADER, span - 2, 3, (double) job.done() / size, p.trmOk(), false);
        }
        double cy = y + HEADER + 16;
        int count = job.machines().size();
        String[] labels = {zhEn("概览", "Now"), w < 284 ? zhEn("工序", "Plan") : zhEn("全部工序", "All steps"),
                zhEn("机器", "Units") + (w < 250 ? "" : " " + count), zhEn("详情", "Info")};
        double tw = tabWidth();
        for (int i = 0; i < labels.length; i++) {
            boolean active = tab.ordinal() == i;
            double tx = x + 7 + i * tw;
            String text = small.trimLabel(labels[i], (float) tw - 2);
            label(small, text, tx + (tw - small.width(text)) / 2, cy, tw, active ? p.trmAccentText() : p.muted);
            if (active) CommanderSkin.badge(p, tx + 5, cy + 10, tw - 10, 2, p.accent);
        }
        CommanderSkin.divider(p, x + 10, y + BODY - 2, w - 20, true);
        if (pages > 1) {
            String n = (page + 1) + "/" + pages;
            double mid = x + w - 7 - navWidth() / 2;
            RtsIcons.draw(CHEVRON_LEFT, mid - navWidth() / 2 + 7, cy, 12, p.trmAccentText());
            RtsIcons.draw(CHEVRON_RIGHT, mid + navWidth() / 2 - 7, cy, 12, p.trmAccentText());
            String shortN = small.trimLabel(n, (float) navWidth() - 24);
            label(small, shortN, mid - small.width(shortN) / 2, cy, navWidth() - 20, p.ink);
        } else if (job.remainingTicks() > 0) {
            String estimate = job.overdue() && job.remainingTicks() <= 1 ? zhEn("待确认", "Checking")
                    : (w < 250 ? "~" : zhEn("剩余约 ", "Est. ")) + OrderTiming.duration(job.remainingTicks());
            right(small, estimate, cy, navWidth() - 4, p.muted);
        }
    }

    private int warning(Palette p) { return report.stopped() ? p.trmDanger() : p.trmWarn(); }

    private void drawOverview(Palette p, double top) {
        boolean alert = report.alert();
        String index = job.focus() > 0 ? "#" + job.focus() + "  " : "";
        String action = job.operation().isBlank() ? report.step() : index + job.operation();
        String reason = report.reason();
        String headline = (alert || action.isBlank()) && !reason.isBlank() ? reason : action;
        String detail = alert && !report.advice().isBlank() ? report.advice()
                : headline.equals(reason) ? action : reason;
        if (detail.isBlank() && !action.equals(report.step())) detail = report.step();
        if (alert && !headline.equals(action)) headline = index + headline;
        double cy = top + (nowHeight == STEP ? 11 : 10);
        label(small, alert ? zhEn("提示", "Note") : zhEn("当前", "Now"), x + 12, cy, 36, alert ? warning(p) : p.trmAccentText());
        label(strong, headline, x + 50, cy, w - 62, alert ? warning(p) : p.ink);
        if (nowHeight > STEP && !detail.equals(headline))
            label(body, detail, x + 50, cy + 16, w - 62, p.muted);
        top += nowHeight;

        if (dense) {
            for (int i = 0; i < runs; i++, top += STEP) {
                var machine = job.machines().get(i);
                var stage = machine.stage();
                double start = number(p, stage.number(), top + 11, p.trmAccentText());
                String progress = (machine.shared() ? zhEn("整组 ", "Group ") : "") + percent(stage);
                double end = right(small, progress, top + 11, w * .35, p.trmAccentText());
                label(body, machine.name() + " · " + stage.product(), start, top + 11, end - start - 6, p.ink);
            }
            String nextStep;
            if (job.dispatchPaused()) nextStep = zhEn("暂停派发", "On hold");
            else if (!job.upcoming().isEmpty()) {
                var stage = job.upcoming().get(0);
                nextStep = "#" + stage.number() + "  " + stage.output();
            } else nextStep = details.nextOrder().isBlank() ? zhEn("核对成品", "Verify output") : details.nextOrder();
            label(small, zhEn("后续", "Next"), x + 12, top + 11, 36, p.muted);
            label(body, nextStep, x + 50, top + 11, w - 62, p.ink);
            return;
        }
        if (runs > 0) {
            int more = job.machines().size() - runs;
            section(p, MACHINE, zhEn("机器进度", "Machines"), top, more > 0
                    ? zhEn("另有 " + more + " 台  ›", more + " more  ›") : zhEn("已收 / 目标", "Collected / Goal"));
            top += SECTION;
            for (int i = 0; i < runs; i++, top += RUN) drawMachine(p, job.machines().get(i), top, false);
        }
        if (next == 0 && !showOrder) return;
        section(p, LIST, zhEn("后续计划", "Up next"), top, job.dispatchPaused() ? zhEn("暂停派发", "On hold")
                : job.upcoming().isEmpty() ? "" : zhEn("预计顺序", "Estimated order"));
        top += SECTION;
        for (int i = 0; i < next; i++, top += STEP) {
            if (job.upcoming().isEmpty()) {
                String finish = job.machines().isEmpty() ? zhEn("完成当前工序后核对成品", "Finish and verify the order")
                        : zhEn("收齐机器产物，核对订单", "Collect outputs and verify the order");
                label(body, finish, x + 12, top + 11, w - 24, p.ink);
            } else drawStage(p, job.upcoming().get(i), top);
        }
        if (showOrder) {
            String prefix = zhEn("下一单", "Next order");
            label(small, prefix, x + 12, top + 11, 65, p.trmAccentText());
            label(body, details.nextOrder(), x + 22 + small.width(prefix), top + 11, w - 34 - small.width(prefix), p.ink);
        }
    }

    private void section(Palette p, RtsIcons.Icon icon, String name, double top, String hint) {
        CommanderSkin.badge(p, x + 7, top + 1, w - 14, SECTION - 2, RtsTheme.withAlpha(p.ink, .055f));
        RtsIcons.draw(icon, x + 19, top + 10, 13, p.muted);
        label(strong, name, x + 31, top + 10, w / 2 - 31, p.ink);
        right(small, hint, top + 10, w / 2 - 12, p.muted);
    }

    private static String percent(Stage stage) {
        return (stage.time().estimated() ? zhEn("约 ", "~") : "") + stage.time().percent() + "%";
    }

    private void drawStage(Palette p, Stage stage, double top) {
        double cy = top + STEP / 2;
        boolean focus = job.focus() == stage.number();
        var state = stage.time().state();
        boolean started = focus || state == ACTIVE;
        int color = state == DONE ? p.trmOk() : started ? p.trmAccentText() : p.muted;
        if (focus) CommanderSkin.badge(p, x + 7, top, w - 14, STEP - 1, RtsTheme.withAlpha(p.accent, .12f));
        String status;
        if (state == DONE) status = zhEn("已完成", "Done");
        else if (focus && stage.time().percent() == 0) status = zhEn("当前工序", "Current");
        else if (started) status = (focus ? zhEn("当前 ", "Now ") : "") + percent(stage);
        else if (!stage.dependencies().isEmpty()) status = zhEn("等 ", "Wait ") + stage.dependencies();
        else if (job.dispatchPaused()) status = zhEn("暂停派发", "On hold");
        else status = stage.startAfter() > 0 ? zhEn("等机器", "Queued") : zhEn("可安排", "Ready");
        double end = right(small, status, cy, w * .32, color);
        if (state == DONE && w > 280) {
            RtsIcons.draw(CHECK, end - 10, cy, 12, color);
            end -= 18;
        }
        double start = number(p, stage.number(), cy, color);
        String text = stage.output() + "  ·  " + stage.station();
        if (w < 265 && body.width(text) > end - start - 8) text = stage.output();
        label(body, text, start, cy, end - start - 8, state == DONE ? p.muted : p.ink);
    }

    private double number(Palette p, int n, double cy, int color) {
        String index = "#" + n;
        label(small, index, x + 12, cy, 46, color);
        return x + 12 + Math.max(29, small.width(index) + 7);
    }

    private void drawMachine(Palette p, Machine machine, double top, boolean expanded) {
        var stage = machine.stage();
        double cy = top + 10;
        boolean paused = report.state() == TaskReport.State.PAUSED;
        int color = paused ? p.muted : machine.active() ? p.trmOk() : p.trmWarn();
        String count = (machine.shared() ? zhEn("整组 ", "Group ") : expanded ? zhEn("已收 ", "Got ") : "")
                + stage.time().received() + "/" + stage.target() + (stage.fluid() ? " L" : "");
        double end = right(small, count, cy, w * .4, p.ink);
        double start = number(p, stage.number(), cy, p.trmAccentText());
        label(strong, machine.name() + "  ·  " + stage.product(), start, cy, end - start - 8, p.ink);
        if (expanded) {
            cy += 16;
            double locationEnd = x + w - 12;
            if (w > 255 && stage.time().remaining() > 1)
                locationEnd = right(small, zhEn("剩余约 ", "Est. ") + OrderTiming.duration(stage.time().remaining()),
                        cy, w * .38, p.muted);
            label(body, machine.position(), start, cy, locationEnd - start - 5, p.muted);
        }
        cy += 16;
        String state = paused ? zhEn("暂停更新", "Paused") : machine.status();
        double stateWidth = Math.min(w * .32, Math.max(46, small.width(state)));
        label(small, state, x + 12, cy, stateWidth, color);
        double bar = x + 22 + stateWidth;
        String value = percent(stage);
        double barEnd = right(small, value, cy, w * .25, p.ink);
        CommanderSkin.progressBar(p, bar, cy - 3, barEnd - bar - 9, 6, stage.time().percent() / 100.0,
                !paused && machine.active() ? p.accent : p.muted, false);
    }

    private double right(RtsTrueTypeFont font, String text, double cy, double room, int color) {
        String value = font.trimLabel(text, (float) room);
        double start = x + w - 12 - font.width(value);
        font.draw(value, start, cy - font.height() / 2, color);
        return start;
    }

    private static void label(RtsTrueTypeFont font, String text, double x, double cy, double room, int color) {
        if (room > 0 && !text.isBlank()) font.draw(font.trimLabel(text, (float) room), x, cy - font.height() / 2, color);
    }
}
