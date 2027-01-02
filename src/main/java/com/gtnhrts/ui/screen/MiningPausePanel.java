package com.gtnhrts.ui.screen;

import com.gtnhrts.production.execution.TaskReport;
import com.gtnhrts.ui.glass.RtsIcons.Icon;
import com.gtnhrts.ui.glass.RtsTrueTypeFont;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.ui.screen.CommanderWidgets.*;

/** 暂停时保留采面进度和处理建议。关闭详情不改变作业。 */
record MiningPausePanel(TaskReport report, Runnable accept) implements LiquidOverlays.Decision {
    public CommanderBounds bounds(int w, int h) {
        int width = Math.min(480, w - 16), height = Math.min(212, h - 16);
        return new CommanderBounds((w - width) / 2, (h - height) / 2, width, height);
    }

    public void build(CommanderWidgets k, Runnable cancel, Runnable proceed) {
        k.dialog(false);
        var header = k.header.inset(k.pad, 0);
        k.title(header.before(32), report.task() + zhEn(" · 已暂停", " · Paused"), Icon.PAUSE);
        k.icon(header.right(28), Icon.CLOSE, zhEn("关闭", "Close"), cancel);
        var content = k.body.above(36).inset(6, 0);
        var reason = RtsTrueTypeFont.bold(14).wrap(report.reason(), content.w(), 2);
        var advice = RtsTrueTypeFont.regular(13).wrap(report.advice(), content.w(), 2);
        k.paint(content, (w,h,over) -> {
            int y = 0;
            for (var line : reason) {
                strong(line, 0, y, w, 20, 14, k.colors.trmWarn());
                y += 20;
            }
            for (var line : advice) {
                text(line, 0, y + 4, w, 18, 13, k.colors.ink);
                y += 18;
            }
            if (h >= y + 22) text(report.detail(), 0, h - 18, w, 18, 12, k.colors.muted);
            if (over) k.tooltip(report.reason() + "\n" + report.advice() + "\n" + report.detail());
        });
        var actions = k.body.bottom(30);
        k.button(actions.cell(0,2,8), zhEn("返回", "Back"), Style.OUTLINE, cancel);
        k.button(actions.cell(1,2,8), zhEn("继续采矿", "Resume mining"), Style.PRIMARY, proceed);
    }
}
