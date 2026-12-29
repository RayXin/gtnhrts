package com.gtnhrts.ui.screen;

import com.gtnhrts.api.ui.UiActionResult;
import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.ui.glass.RtsIcons.Icon;
import com.gtnhrts.compat.nei.NeiBridge;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;

import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.ui.screen.CommanderWidgets.*;

final class PlanningDesk {
    final LiquidCommanderScreen owner;
    final LiquidWidgets ui;
    enum Tab {
        QUESTS("任务", "Quests"), LINE("产线","Lines"), MACHINES("机器", "Machines"), CHEM("化工","Chem");

        final String zh, en;
        Tab(String zh, String en) { this.zh = zh; this.en = en; }
        String label() { return zhEn(zh, en); }
    }

    static final class Session {
        final int generation = com.gtnhrts.client.lifecycle.ClientWarmupManager.currentSessionGeneration();
        Tab tab = Tab.QUESTS;
        final QuestPage.Selection goals = new QuestPage.Selection();
        final LinePage.Draft line = new LinePage.Draft();
        final ChemistryPage.Goals chemical = new ChemistryPage.Goals();
        com.gtnhrts.world.BlockPos3 machine;
    }

    private static Session last;
    private static Session current() {
        if (last == null || last.generation != com.gtnhrts.client.lifecycle.ClientWarmupManager.currentSessionGeneration())
            last = new Session();
        return last;
    }

    final Session session = current();
    private Tab tab = session.tab;
    final QuestPage quests = new QuestPage(this);
    final MachinePage machines = new MachinePage(this);
    final LinePage lines = new LinePage(this);
    final ChemistryPage chemistry = new ChemistryPage(this);

    PlanningDesk(LiquidCommanderScreen owner, LiquidWidgets ui) {
        this.owner = owner;
        this.ui = ui;
    }

    void registerInputs() {
        quests.registerInputs();
        machines.registerInputs();
        lines.registerInputs();
        chemistry.registerInputs();
    }

    private record View(Tab tab, Object body) {}

    Object prepare() {
        return new View(tab, switch (tab) {
            case QUESTS -> quests.prepare();
            case MACHINES -> machines.prepare();
            case LINE -> lines.prepare();
            case CHEM -> chemistry.prepare();
        });
    }

    void show(Tab next) {
        tab = session.tab = next;
        changed();
    }

    void build(CommanderWidgets k) {
        var labels = java.util.Arrays.stream(Tab.values()).map(Tab::label).toArray(String[]::new);
        k.tabs(k.body.top(30), labels, tab.ordinal(), i -> show(Tab.values()[i]));
        var body = k.body.below(38);
        switch (tab) {
            case QUESTS -> quests.build(k, body);
            case MACHINES -> machines.build(k, body);
            case LINE -> lines.build(k,body);
            case CHEM -> chemistry.build(k,body);
        }
    }

    boolean start(IExecutionStep action) {
        if (GoalRunner.active() || !TaskManager.get().startOperation(action.getStatusText(), action)) {
            owner.showToast(zhEn("请先结束当前操作并清空光标", "Finish the current action and clear the cursor"));
            return false;
        }
        owner.showToast(action.getStatusText());
        changed();
        return true;
    }

    void confirm(String title, String message, String label, Runnable run) {
        owner.confirm(new ActionConfirmation(title, message, label, false, run));
    }

    record Row(ItemKey key, String title, String description, boolean selected, Runnable action) {
        Row(String title, String description) { this(null, title, description, false, null); }
        Row(ItemKey key, String title, String description) { this(key, title, description, false, null); }
    }

    void rows(CommanderWidgets k, String id, CommanderBounds bounds, List<Row> rows, String noContent) {
        if (rows.isEmpty()) { empty(k, bounds, noContent); return; }
        var p = k.colors;
        k.virtualList(id, bounds, rows.size(), 44, i -> rows.get(i).key(), (i,w,h,o) -> {
            var row = rows.get(i);
            boolean interactive = row.action != null || row.key != null;
            if (row.selected || o && interactive) rect(0,1,w,h-2,4,row.selected?p.accentSoft():p.hover);
            int x = row.key == null ? 7 : 44;
            strong(row.title,x,1,w-x-6,21,12,row.selected?p.accent:p.ink);
            text(row.description,x,21,w-x-6,20,11,p.muted);
            if (o) k.tooltip(row.title + "\n" + row.description);
        },(i,b) -> {
            var row = rows.get(i);
            if (row.action != null && b == 0) row.action.run();
            else if (row.key != null) showItem(row.key,b);
        });
    }

    static void note(CommanderWidgets k, CommanderBounds b, String label) {
        k.paint(b, (w,h,o) -> {
            text(label,0,0,w,h,11,k.colors.muted);
            if (o) k.tooltip(label);
        });
    }

    static String quantity(ItemKey item, long amount) {
        return item.displayName + " × " + amount + (item.isFluid() ? " mB" : "");
    }

    void changed() {
        ui.setFocusedInputId(null);
        owner.refreshView();
    }

    void menu(CommanderWidgets k, String id, String title, List<LiquidWidgets.MenuOption> options) {
        var ctx = k.root.getContext();
        ui.openContextMenu(id, ctx.getAbsMouseX(), ctx.getAbsMouseY(), title, options);
    }

    void input(CommanderWidgets k,CommanderBounds b,LiquidWidgets.TextInput input,Icon icon) {
        k.content(b,(x,y,w,h,mx,my) -> ui.drawTextInputWithIcon(input,x,y,w,h,icon));
    }

    static int number(String value, int limit) {
        try {
            int n = Integer.parseInt(value.trim());
            return n > 0 && n <= limit ? n : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    static void value(LiquidWidgets.TextInput field, String text) {
        field.value = text;
        field.syncCaret();
    }

    void reference(java.net.URI url) {
        if (url != null) SettingsServices.open(url.toASCIIString(), owner::showToast);
    }

    void showItem(ItemKey key, int button) {
        if (key == null) return;
        var stack = ItemKeyAdapter.toStack(key);
        if (button == 0) NeiBridge.openRecipesFor(key, stack);
        else if (button == 1) owner.openQuantityPicker(key, stack);
    }

    void feedback(UiActionResult result) {
        owner.showResult(result);
        owner.refreshView();
    }

    static void empty(CommanderWidgets k, CommanderBounds body, String message) {
        k.paint(body, (w,h,o) -> center(message, 6, 0, w - 12, h, 13, k.colors.muted));
    }
}
