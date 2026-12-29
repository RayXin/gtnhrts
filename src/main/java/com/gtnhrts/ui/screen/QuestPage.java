package com.gtnhrts.ui.screen;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.ai.LiveQuestBook;
import com.gtnhrts.ai.LiveQuestBook.Entry;
import com.gtnhrts.ai.QuestRoute;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.BrowserRecipes;
import com.gtnhrts.production.recipe.WorkshopStock;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.ui.glass.RtsIcons.Icon;
import cpw.mods.fml.common.Loader;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.HashMap;
import com.gtnhrts.ui.screen.LiquidWidgets.MenuOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.ui.screen.CommanderWidgets.*;

final class QuestPage {
    private static final int[] MILESTONES = {88, 77, 103, 2994, 759, 178, 1292, 1331, 1315, 1327, 816};
    private final PlanningDesk desk;
    static final class Selection {
        final Map<UUID,UUID> choices = new HashMap<>();
        final Map<UUID,Integer> groups = new HashMap<>();
        final java.util.LinkedHashSet<UUID> otherTargets = new java.util.LinkedHashSet<>();
        UUID target;
        UUID selected;
    }
    private final Map<UUID, UUID> choices;
    private final Map<UUID,Integer> groups;
    private final java.util.LinkedHashSet<UUID> otherTargets;
    private WorkshopStock inventory;
    private boolean follow;
    private LiquidWidgets.TextInput search;
    private LiveQuestBook book;
    private List<Entry> all = List.of();
    private List<Entry> results = List.of();
    private List<Entry> steps = List.of();
    private QuestRoute route;
    private LiveQuestBook.Detail detail;
    private Entry target;
    private UUID selected;
    private String query = "";
    private long checkAt;
    private int completed;

    QuestPage(PlanningDesk desk) {
        this.desk = desk;
        var saved = desk.session.goals;
        choices = saved.choices;
        groups = saved.groups;
        otherTargets = saved.otherTargets;
        selected = saved.selected;
    }

    void registerInputs() {
        search = desk.ui.registerInput("plan_quest", "", zhEn("搜索名称或任务号", "Quest name or ID"), 96);
        search.onEnter = () -> {
            if (!results.isEmpty()) target(results.get(0).id());
        };
        all = List.of();
        checkAt = 0;
    }

    private void target(UUID id) {
        var e = book.find(id);
        if (e == null) return;
        if (target != null && !e.id().equals(target.id()) && otherTargets.isEmpty()) { choices.clear(); groups.clear(); }
        otherTargets.remove(id);
        target = e;
        search.value = "";
        search.syncCaret();
        selected = null;
        follow = true;
        desk.ui.setScrollOffset("quest_steps", 0);
        refresh();
    }

    private void refresh() {
        checkAt = 0;
        desk.ui.setScrollOffset("quest_items", 0);
        desk.changed();
    }

    private List<UUID> targets() {
        var list = new ArrayList<UUID>();
        list.add(target.id());
        list.addAll(otherTargets);
        return list;
    }

    private record View(QuestRoute route, Entry target, LiveQuestBook.Detail detail, int done,
                        int goalCount, int group, String notice, WorkshopStock stock,
                        String search, boolean active, boolean approval, boolean rewards) {}

    Object prepare() {
        var mc = Minecraft.getMinecraft();
        if (!Loader.isModLoaded("betterquesting") || mc.thePlayer == null) return null;
        long now = Minecraft.getSystemTime();
        boolean update = now >= checkAt;
        if (update) {
            checkAt = now + 1000;
            book = new LiveQuestBook(mc);
            if (book.size() == 0) {
                target = null;
                all = List.of();
                return null;
            }
            if (all.size() != book.size()) all = book.entries();
            completed = book.completed();
            if (target == null && desk.session.goals.target != null) target = book.find(desk.session.goals.target);
            if (target != null) target = book.find(target.id());
            if (target == null) {
                for (int id : MILESTONES) {
                    var e = book.find(new UUID(0, id));
                    if (e != null && !e.complete()) { target = e; break; }
                }
                if (target == null) target = all.stream().filter(e -> !e.complete()).findFirst().orElse(all.get(0));
            }
            otherTargets.removeIf(id -> book.find(id) == null || book.find(id).complete());
            route = book.route(targets(), choices);
            steps = route.steps().stream().map(n -> book.find(n.id())).toList();
            if (selected == null || book.find(selected) == null || follow && book.find(selected).complete()) {
                selected = steps.isEmpty() ? target.id() : steps.get(0).id();
                follow = true;
            }
            desk.session.goals.target = target.id();
            desk.session.goals.selected = selected;
            inventory = WorkshopStock.current(mc);
            detail = book.detail(selected, inventory.available());
        }
        String q = search.value.trim().toLowerCase(Locale.ROOT);
        if (!q.equals(query) || update && !q.isBlank()) {
            if (!q.equals(query)) desk.ui.setScrollOffset("quest_search", 0);
            query = q;
            results = q.isEmpty() ? List.of() : all.stream().filter(e -> e.matches(q)).toList();
        }
        return new View(route, target, detail, completed, otherTargets.size(), groups.getOrDefault(selected,-1),
                TaskManager.get().getLastNotice(),inventory,q,GoalRunner.active(), GoalRunner.waiting(), RtsConfig.autoClaimBestRewards);
    }

    void build(CommanderWidgets k, CommanderBounds bounds) {
        if (target == null || detail == null) {
            PlanningDesk.empty(k, bounds, Loader.isModLoaded("betterquesting")
                    ? zhEn("正在等待任务书同步", "Waiting for the quest book")
                    : zhEn("当前整合包没有加载 BetterQuesting", "BetterQuesting is not loaded"));
            return;
        }
        var p = k.colors;
        var top = bounds.top(30);
        var list = bounds.below(37);
        int leftWidth = Math.min(bounds.w() / 2, Math.max(192, bounds.w() * 38 / 100));
        var left = list.left(leftWidth);
        var right = list.after(leftWidth + 8);
        k.content(top.left(leftWidth), (x,y,w,h,mx,my) -> desk.ui.drawTextInputWithIcon(search,x,y,w,h,Icon.SEARCH));
        k.button(top.after(leftWidth + 8).before(71), caption(target) + (otherTargets.isEmpty() ? "" : "  +" + otherTargets.size()), Icon.TARGET, Style.OUTLINE,
                zhEn("切换常用科技目标", "Choose a milestone"), () -> milestones(k));
        k.icon(top.before(36).right(30), Icon.MORE, zhEn("多目标、分组、配方站", "Goals, alternatives and recipe browser"),
                () -> actions(k));
        k.icon(top.right(30), Icon.REFRESH, zhEn("重新读取当前进度", "Read current progress"), () -> {
            all = List.of();
            refresh();
        });
        k.section(left);
        k.section(right);
        boolean searching = !query.isEmpty();
        var displayed = searching ? results : steps;
        var heading = left.inset(8, 2).top(39);
        k.paint(heading, (w,h,o) -> {
            strong(searching ? zhEn("选择目标", "Choose target") + " · " + results.size()
                    : zhEn("待办 ", "Remaining ") + steps.size() + zhEn(" 项", "") + "   ·   "
                    + zhEn("可开始 ", "Ready ") + route.steps().stream().filter(QuestRoute.Node::ready).count(),
                    0,0,w,21,13,p.ink);
            text(zhEn("任务书已完成 ", "Completed ") + completed + " / " + all.size(),0,21,w,17,11,p.muted);
        });
        var rows = left.below(44).inset(4,2);
        if (displayed.isEmpty()) PlanningDesk.empty(k,rows,searching ? zhEn("未找到任务", "No matches") : zhEn("目标已完成", "Target complete"));
        k.virtualList(searching ? "quest_search" : "quest_steps",rows,displayed.size(),40,null,(i,w,h,over) -> {
            var e = displayed.get(i);
            boolean active = e.id().equals(selected);
            if (over || active) rect(0,1,w,h-2,4,active?p.accentSoft():p.hover);
            var step = searching ? null : route.steps().get(i);
            String status = searching ? zhEn("设为目标", "Set as goal")
                    : route.blocked().contains(e.id()) ? zhEn("请核对前置", "Check prerequisites")
                    : step.ready() && book.manualVisit(e.id(),Minecraft.getMinecraft().thePlayer.dimension) ? zhEn("前往其他维度","Travel required")
                    : step.ready() ? step.automatic() ? zhEn("可开始", "Ready") : zhEn("手动完成", "Manual")
                    : route.branches().containsKey(e.id()) ? zhEn("可更换分支", "Switch branch") : zhEn("等待前置", "Locked");
            strong(caption(e),7,0,w-14,21,12,active?p.accent:p.ink);
            text(status,7,20,w-14,17,11,step!=null&&step.ready()?p.accent:p.muted);
            if (over) k.tooltip(e.title() + " · " + e.original() + "\n" +
                    zhEn("右键添加或移出共同目标","Right-click to toggle a shared goal"));
        },(i,b) -> {
            var e = displayed.get(i);
            if (b == 1 && !e.id().equals(target.id())) {
                if (!otherTargets.add(e.id())) otherTargets.remove(e.id());
                search.value = "";
                search.syncCaret();
                refresh();
            } else if (searching) target(e.id());
            else { selected = e.id(); follow = !e.complete(); refresh(); }
        });

        var content = right.inset(8);
        var title = content.top(26);
        k.title(title.before(112), caption(detail.quest()), Icon.TASK);
        k.button(title.right(108),zhEn("配方站","Browser"),Icon.SEND,Style.TEXT,
                zhEn("打开 2.9.3 原任务或配方，只带编号","Open the 2.9.3 quest or recipe by ID"), () -> browser(k));
        k.paint(content.below(27).top(21),(w,h,over) -> {
            String mode = detail.quest().complete() ? zhEn("已完成", "Done")
                    : detail.alternative() ? zhEn("下面各组任选一组", "Complete any one group")
                    : zhEn("完成全部必选项", "Complete all required tasks");
            if (detail.alternative() && groups.containsKey(selected))
                mode = zhEn("固定第 ", "Locked group ") + (groups.get(selected)+1) + zhEn(" 组", "");
            if (detail.quest().complete()) mode += detail.claimed() ? zhEn(" · 已领取"," · Claimed") : zhEn(" · 未领取"," · Unclaimed");
            text(mode + "  ·  " + (RtsConfig.autoClaimBestRewards ? zhEn("主动领奖开", "Auto-claim on")
                    : zhEn("主动领奖关", "Auto-claim off")),0,0,w,h,11,p.muted);
        });
        var nav = content.below(53).top(26);
        int buttonsCount = detail.alternative() ? 3 : 2;
        k.button(nav.cell(0,buttonsCount,6),zhEn("前置 ", "Requires ") + detail.prerequisites().size(),Icon.TREE,Style.OUTLINE,
                zhEn("查看前置，或切换任选分支", "Inspect prerequisites or choose a branch"),
                detail.prerequisites().isEmpty() ? null : () -> prerequisites(k));
        if (detail.alternative()) k.button(nav.cell(1,3,6),zhEn("选择分组","Options"),Style.OUTLINE,() -> selectGroup(k));
        k.button(nav.cell(buttonsCount-1,buttonsCount,6),selected.equals(target.id())?zhEn("回到下一项","Next step"):zhEn("查看目标","View goal"),
                Style.OUTLINE,() -> {
            selected = selected.equals(target.id()) ? null : target.id();
            follow = selected == null;
            refresh();
        });
        var req = detail.requirements();
        var items = content.below(84).above(65);
        k.virtualList("quest_items",items,req.size(),60,42,i -> req.get(i).key(),null,(i,w,h,over)->{
            var r = req.get(i);
            boolean highlight = groups.getOrDefault(selected,-1) == r.group();
            if (over || highlight) rect(0,1,w,h-2,4,highlight?p.accentSoft():p.hover);
            int start = r.key() == null ? 4 : 46;
            String suffix = r.key() != null && r.key().isFluid() ? " mB" : "";
            String name = r.key() == null ? r.action() : r.description() + " × " + r.amount() + suffix;
            String mode = r.done() ? zhEn("已满足","Done") : r.action();
            String line = (r.optional() ? zhEn("可选 · ","Optional · ") : "")
                    + (detail.alternative() ? zhEn("组 ","Group ") + (r.group()+1) + " · " : "")
                    + (r.oneOf() ? zhEn("任选 · ","Any · ") : "") + mode
                    + (r.key()==null?"":"  "+r.progress()+"/"+r.amount()+zhEn("   可用 ","   Stock ")+r.stock()+suffix);
            strong(name,start,1,w-start-4,22,12,p.ink);
            text(line,start,23,w-start-4,19,11,r.done()?p.accent:p.muted);
            if (r.key()!=null) {
                var stock = inventory.amounts(r::matches);
                String count = zhEn("背包 ","Bag ") + stock.held() + zhEn("   仓库 ","   Storage ") + stock.stored()
                        + zhEn("   在制 ","   In flight ") + stock.running() + zhEn("   已查出料 ","   Observed output ") + stock.output();
                text(count,start,41,w-start-4,17,11,p.muted);
                if (over) k.tooltip(name+"\n"+line+"\n"+count+zhEn("\n左键查看配方，右键下单","\nLeft: recipes, right: order"));
            } else if (over) k.tooltip(name);
        },(i,b)->desk.showItem(req.get(i).key(),b));
        var actions = content.bottom(61);
        k.paint(actions.top(24),(w,h,o)->{
            String note = GoalRunner.active() ? TaskManager.get().getLastNotice()
                    : zhEn("可用量按已查库存计算，不计未领奖励","Available stock excludes unclaimed rewards");
            text(note,0,0,w,h,11,p.muted);
            if (o) k.tooltip(note);
        });
        var buttons = actions.bottom(30);
        if (GoalRunner.active()) {
            k.button(buttons.cell(0,2,6),zhEn("停止", "Stop"),Style.OUTLINE,()->TaskManager.get().stopAll(true));
            k.button(buttons.cell(1,2,6),GoalRunner.waiting()?zhEn("确认", "Confirm"):zhEn("推进中", "In progress"),
                    Style.PRIMARY,GoalRunner.waiting()?this::approve:null);
        } else {
            k.button(buttons.cell(0,2,6),zhEn("推进所选","Do selected"),Style.OUTLINE,
                    detail.quest().complete() ? null : ()->start(selected));
            k.button(buttons.cell(1,2,6),otherTargets.isEmpty()?zhEn("推进至目标","Pursue goal"):zhEn("一并推进","Pursue all"),Style.PRIMARY,
                    target.complete() && otherTargets.isEmpty()?null:()->start(null));
        }
    }

    private void start(UUID id) {
        follow = true;
        desk.feedback(book.start(Minecraft.getMinecraft(),id == null ? targets() : List.of(id),choices,groups));
        refresh();
    }

    private void milestones(CommanderWidgets k) {
        var options = new ArrayList<LiquidWidgets.MenuOption>();
        for (int id : MILESTONES) {
            var item = book.find(new UUID(0, id));
            if (item != null) options.add(LiquidWidgets.MenuOption.item(caption(item),
                    target.id().equals(item.id()), () -> target(item.id())));
        }
        if (options.isEmpty()) desk.ui.setFocusedInputId(search.id);
        else desk.menu(k,"quest_goals",zhEn("常用目标","Milestones"),options);
    }

    private void approve() {
        String pending = GoalRunner.pendingAction();
        if (pending.isBlank()) return;
        desk.confirm(zhEn("确认执行下一步？","Continue with the next step?"),pending,zhEn("继续","Continue"),() -> {
            if (pending.equals(GoalRunner.pendingAction())) desk.owner.showToast(GoalRunner.approve());
            else desk.owner.showToast(zhEn("任务已变化，请重新核对","Quest changed. Review it again."));
        });
    }

    private void actions(CommanderWidgets k) {
        var options = new ArrayList<MenuOption>();
        var task = selected;
        if (!task.equals(target.id())) {
            boolean added = otherTargets.contains(task);
            options.add(MenuOption.item(added ? zhEn("移出共同目标","Remove shared goal") :
                    zhEn("加入共同目标","Add shared goal"),added,() -> {
                if (added) otherTargets.remove(task); else otherTargets.add(task);
                refresh();
            }));
        }
        var reserves = com.gtnhrts.production.recipe.MaterialReserves.get();
        if (!detail.quest().complete() && detail.requirements().stream().anyMatch(r ->
                r.kind()==LiveQuestBook.Kind.DETECT && !r.done() && !r.optional())) {
            boolean held = reserves.watching(task);
            options.add(MenuOption.item(held ? zhEn("解除本次任务预留","Release task reserve") :
                    zhEn("本次连接预留检测材料","Hold detection items this session"),held,() -> {
                reserves.watch(task,groups.getOrDefault(task,-1),!held);
                refresh();
            }));
        }
        options.add(MenuOption.item(zhEn("带入产线备料","Plan production"),false,() -> desk.lines.fromQuests()));
        options.add(MenuOption.item(zhEn("查看路线和缺料","Route and shortages"),false,() -> materials(k)));
        options.add(MenuOption.item(zhEn("按章节选任务","Browse chapters"),false,() -> {
            var chapters = new ArrayList<MenuOption>();
            for (var c : book.chapters()) {
                if (!c.ids().isEmpty()) chapters.add(MenuOption.item(c.title()+"  "+c.done()+"/"+c.ids().size(),
                        c.ids().contains(target.id()),() -> {
                    var items = new ArrayList<MenuOption>();
                    for (var id : c.ids()) {
                        var quest = book.find(id);
                        if (quest != null) items.add(MenuOption.item(caption(quest),quest.complete(),() -> target(id)));
                    }
                    desk.menu(k,"chapter_goals",c.title(),items);
                }));
            }
            desk.menu(k,"quest_chapters",zhEn("章节进度","Chapters"),chapters);
        }));
        if (!otherTargets.isEmpty()) {
            options.add(MenuOption.item(zhEn("只保留主目标","Keep main goal"),false,() -> {
                otherTargets.clear();
                refresh();
            }));
            for (var id : otherTargets) {
                var e = book.find(id);
                if (e != null) options.add(MenuOption.item(caption(e),selected.equals(id),() -> {
                    selected = id;
                    follow = false;
                    refresh();
                }));
            }
        }
        desk.menu(k,"quest_actions",zhEn("目标管理","Goals"),options);
    }

    List<LiveQuestBook.Requirement> required() {
        if (book == null || route == null || inventory == null) return List.of();
        var result = new ArrayList<LiveQuestBook.Requirement>();
        for (var step : route.steps()) {
            var d = book.detail(step.id(),inventory.available());
            if (d != null) result.addAll(LiveQuestBook.required(d,LiveQuestBook.preferred(d,groups)));
        }
        return result;
    }

    private void materials(CommanderWidgets k) {
        var options = new ArrayList<MenuOption>();
        var cost = book.cost(route,groups,inventory.available());
        if (!cost.dimensions().isEmpty()) options.add(MenuOption.item(zhEn("需到访维度 ","Visit dimensions ")+cost.dimensions(),false,null));
        for (var name : cost.machines()) options.add(MenuOption.item(com.gtnhrts.client.RtsI18n.machineName(name),false,null));
        for (var r : required()) {
            if (r.key() == null || r.missing() <= 0) continue;
            options.add(new MenuOption(PlanningDesk.quantity(r.key(),r.missing()),r.action(),null,false,false,false,
                    () -> desk.showItem(r.key(),0)));
        }
        if (options.isEmpty()) options.add(MenuOption.item(zhEn("暂无已知缺料","No known shortages"),true,null));
        desk.menu(k,"quest_needs",zhEn("待办 ","Steps ")+cost.quests()+zhEn(" · 缺料项 "," · Gaps ")+cost.missing(),options);
    }

    private void browser(CommanderWidgets k) {
        var options = new ArrayList<MenuOption>();
        var task = selected;
        options.add(MenuOption.item(caption(detail.quest()),false,() -> desk.reference(BrowserRecipes.quest(task))));
        var index = BrowserRecipes.get();
        var seen = new java.util.HashSet<java.net.URI>();
        for (var r : detail.requirements()) {
            if (r.key() == null) continue;
            var url = index.link(r.key());
            if (url == null || !seen.add(url)) continue;
            int count = index.making(index.goods(r.key())).size();
            String suffix = count == 0 ? "" : zhEn(" · 本地配方 "," · Indexed ")+count;
            options.add(MenuOption.item(r.description()+suffix,false,() -> desk.reference(url)));
        }
        desk.menu(k,"quest_recipes",zhEn("打开配方站 · 2.9.3","Recipe Browser · 2.9.3"),options);
    }

    private void selectGroup(CommanderWidgets k) {
        var options = new ArrayList<MenuOption>();
        var task = selected;
        var power = StationRegistry.get().getLastPowerBudget();
        boolean steam = power != null && power.boilerCount > 0;
        options.add(MenuOption.item(zhEn("按背包和库存自动选","Use available stock"),!groups.containsKey(task),() -> {
            groups.remove(task);
            var reserves = com.gtnhrts.production.recipe.MaterialReserves.get();
            if (reserves.watching(task)) reserves.watch(task,-1,true);
            refresh();
        }));
        for (int id : detail.requirements().stream().filter(r -> !r.optional()).map(LiveQuestBook.Requirement::group).distinct().sorted().toList()) {
            var candidates = LiveQuestBook.required(detail,id);
            if (candidates.isEmpty()) continue;
            var first = candidates.get(0);
            String name = first.key() == null ? first.action() : first.description();
            long count = candidates.stream().filter(r -> r.missing()>0).count();
            String hint = zhEn("缺料项 ","Gaps ")+count;
            if (steam && first.key()!=null && first.key().registryId.equals("gregtech:gt.blockmachines") && first.key().meta == 1120)
                hint += zhEn(" · 附近已有锅炉"," · Boiler nearby");
            options.add(new MenuOption((id+1)+"  "+name,hint,null,groups.getOrDefault(task,-1)==id,false,false,() -> {
                groups.put(task,id);
                var reserves = com.gtnhrts.production.recipe.MaterialReserves.get();
                if (reserves.watching(task)) reserves.watch(task,id,true);
                refresh();
            }));
        }
        desk.menu(k,"quest_alternatives",zhEn("固定任务分组","Lock quest option"),options);
    }

    private void prerequisites(CommanderWidgets k) {
        var options = new ArrayList<LiquidWidgets.MenuOption>();
        var task = selected;
        boolean branch = route.branches().containsKey(task);
        for (var id : detail.prerequisites()) {
            var item = book.find(id);
            if (item == null) continue;
            String hint = "";
            if (branch && !item.complete()) {
                var cost = book.cost(book.route(List.of(id),choices),groups,inventory.available());
                hint = zhEn("任务 ","Steps ")+cost.quests()+zhEn(" · 缺料项 "," · Gaps ")+cost.missing()
                        +zhEn(" · 机器 "," · Machines ")+cost.machines().size()
                        +(cost.dimensions().isEmpty() ? "" : zhEn(" · 维度 "," · Dim ")+cost.dimensions());
            }
            options.add(new MenuOption(caption(item),hint,null,branch ? id.equals(route.branches().get(task)) : item.complete(),false,false,()->{
                if (branch) choices.put(task,id);
                selected = id;
                follow = false;
                refresh();
            }));
        }
        desk.menu(k,"quest_prerequisites",branch?zhEn("选择路线","Choose route"):zhEn("查看前置","Prerequisites"),options);
    }

    private static String caption(Entry item) {
        var number = LiveQuestBook.number(item.id());
        return (number.length()<12 ? "#" + number + "  " : "") + item.title();
    }
}
