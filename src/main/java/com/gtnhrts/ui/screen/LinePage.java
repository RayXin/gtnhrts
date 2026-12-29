package com.gtnhrts.ui.screen;

import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.api.ui.CraftingUiApi;
import com.gtnhrts.client.RtsI18n;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.TrialBatch;
import com.gtnhrts.production.execution.ParallelOrder;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.LineSizing;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.ProductionQueue;
import com.gtnhrts.production.recipe.WorkshopPlan;
import com.gtnhrts.production.recipe.WorkshopStock;
import com.gtnhrts.ui.glass.RtsIcons.Icon;
import com.gtnhrts.ui.screen.LiquidWidgets.MenuOption;
import com.gtnhrts.ui.screen.PlanningDesk.Row;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.ui.screen.CommanderWidgets.Style;
import static com.gtnhrts.ui.screen.PlanningDesk.*;

final class LinePage {
    static final class Draft {
        final ArrayList<WorkshopPlan.Order> orders = new ArrayList<>();
        int minutes = 1;
        int page;
        boolean queued;
        WorkshopPlan plan;
        CompletableFuture<WorkshopPlan> pending;
        String issue = "";
    }

    private final PlanningDesk desk;
    private final Draft draft;
    private LiquidWidgets.TextInput item, count, minutes;
    private String query = "";
    private List<CraftingUiApi.ItemSearchResult> matches = List.of();
    private long after;
    private record View(List<WorkshopPlan.Order> orders, int page, boolean busy, String query,
                        WorkshopPlan plan, boolean pending, String issue, boolean queued, TrialBatch.Result test, String note) {}

    LinePage(PlanningDesk desk) {
        this.desk = desk;
        draft = desk.session.line;
    }

    void registerInputs() {
        item = desk.ui.registerInput("line_item","",zhEn("搜索产物","Find output"),80);
        count = desk.ui.registerInput("line_count","1",zhEn("产量","Count"),8);
        minutes = desk.ui.registerInput("line_period",String.valueOf(draft.minutes),zhEn("分钟","Minutes"),4);
        count.imeEnabled = minutes.imeEnabled = false;
        item.onEnter = count.onEnter = () -> {
            if (!matches.isEmpty()) add(matches.get(0).key);
        };
        minutes.onEnter = this::calculate;
        minutes.onChange = () -> { if (number(minutes.value,1440) != draft.minutes) reset(); };
    }

    Object prepare() {
        if (draft.pending != null && draft.pending.isDone()) {
            if (draft.pending.isCompletedExceptionally())
                draft.issue = zhEn("计算中断，请刷新库存后重算","Calculation interrupted. Check stock and retry.");
            else draft.plan = draft.pending.join();
            draft.pending = null;
        }
        String q = item.value.trim();
        long now = Minecraft.getSystemTime();
        if (!query.equals(q) || !q.isBlank() && matches.isEmpty() && now > after) {
            matches = q.isBlank() ? List.of() : CraftingUiApi.get().searchItems(q,65);
            query = q;
            after = now + 2000;
            desk.ui.setScrollOffset("line_find",0);
        }
        var tasks = TaskManager.get();
        boolean busy = tasks.terminalBusy() || tasks.hasRecoverableJob() || GoalRunner.active();
        return new View(List.copyOf(draft.orders),draft.page,busy,query,draft.plan,draft.pending != null,
                draft.issue,draft.queued,TrialBatch.receipt(),tasks.getLastNotice());
    }

    private void reset() {
        if (draft.pending != null) draft.pending.cancel(false);
        draft.pending = null;
        draft.plan = null;
        draft.issue = "";
    }

    void request(ItemKey key,int n) {
        value(count,String.valueOf(n));
        desk.show(PlanningDesk.Tab.LINE);
        add(key);
    }

    private void add(ItemKey key) {
        int max = ProductionQueue.QueueEntry.maxAllowedCount(key);
        int n = number(count.value,max);
        int index = -1;
        for (int i=0;i<draft.orders.size();i++) if (draft.orders.get(i).key().equals(key)) { index=i; break; }
        int prev = index < 0 ? 0 : draft.orders.get(index).count();
        if (n < 0 || prev+n>max) {
            desk.owner.showToast(zhEn("每项产量范围 1 至 ","Quantity per item must be 1 to ")+max);
            return;
        }
        if (index < 0) draft.orders.add(WorkshopPlan.Order.of(key,n));
        else {
            var order = draft.orders.get(index);
            draft.orders.set(index,new WorkshopPlan.Order(key,prev+n,order.pins()));
        }
        draft.queued = false;
        value(item,"");
        calculate();
    }

    void fromQuests() {
        desk.quests.prepare();
        var live = WorkshopStock.current(Minecraft.getMinecraft());
        var amounts = WorkshopPlan.requests(desk.quests.required(),live.running());
        var orders = new ArrayList<WorkshopPlan.Order>();
        for (var e : amounts.entrySet()) {
            int left = e.getValue();
            int max = ProductionQueue.QueueEntry.maxAllowedCount(e.getKey());
            while (left>0) {
                int n = Math.min(left,max);
                orders.add(WorkshopPlan.Order.of(e.getKey(),n));
                left -= n;
            }
        }
        replace(orders,false,zhEn("当前路线暂时没有要补的材料","No outstanding material needs on this route"));
    }

    private void fromQueue() {
        var queue = ProductionQueue.get();
        var orders = new ArrayList<WorkshopPlan.Order>();
        for (var e : queue.getEntries()) {
            if (!e.isToolUpgrade() && !TaskManager.get().isExecutingEntry(e))
                orders.add(new WorkshopPlan.Order(e.target,e.getCount(),queue.getEffectivePinnedRecipes(e)));
        }
        replace(orders,true,zhEn("没有待排产的普通订单","No waiting production orders"));
    }

    private void replace(List<WorkshopPlan.Order> orders, boolean queued, String message) {
        if (orders.isEmpty()) {
            desk.owner.showToast(message);
            return;
        }
        Runnable apply = () -> {
            draft.orders.clear();
            draft.orders.addAll(orders);
            draft.queued = queued;
            value(item,"");
            desk.show(PlanningDesk.Tab.LINE);
            calculate();
        };
        if (draft.orders.isEmpty()) apply.run();
        else desk.confirm(zhEn("重新生成备料单？","Replace this worksheet?"),
                zhEn("将替换这张草稿，生产队列不变","This replaces the draft. The queue stays unchanged."),
                zhEn("替换","Replace"),apply);
    }

    private void calculate() {
        reset();
        int n = number(minutes.value,1440);
        if (n < 0) {
            draft.issue = zhEn("周期请输入 1 至 1440 分钟","Enter 1 to 1440 minutes");
        } else if (!draft.orders.isEmpty()) {
            draft.minutes = n;
            draft.pending = WorkshopPlan.submit(draft.orders,n);
        }
        desk.changed();
    }

    WorkshopPlan plan() { return draft.plan; }


    void build(CommanderWidgets k,CommanderBounds b) {
        int left = Math.max(182,b.w()*36/100);
        var list = b.left(left);
        var right = b.after(left+8);
        var top = list.top(30);
        desk.input(k,top.before(72),item,Icon.SEARCH);
        desk.input(k,top.right(66),count,Icon.PLUS);
        var strip = list.below(36).top(28);
        k.button(strip.cell(0,2,5),zhEn("任务缺料","Quest needs"),Style.OUTLINE,this::fromQuests);
        k.button(strip.cell(1,2,5),zhEn("读取队列","Read queue"),Style.OUTLINE,this::fromQueue);
        var box = list.below(70).above(36);
        k.section(box);
        var rows = new ArrayList<Row>();
        if (!query.isEmpty()) {
            for (var e : matches) rows.add(new Row(e.key,e.displayName,
                    zhEn("可用 ","Stock ")+e.stock+zhEn(" · 点击添加"," · Add"),false,() -> add(e.key)));
            desk.rows(k,"line_find",box.inset(5),rows,zhEn("没有找到物品","No matches"));
        } else {
            for (var order : draft.orders) {
                int n = order.count();
                String unit = order.key().isFluid() ? " mB" : "";
                String rate = String.format(java.util.Locale.ROOT,"%.2f",(double)n/draft.minutes)+unit+zhEn(" / 分钟"," / min");
                rows.add(new Row(order.key(),quantity(order.key(),n),rate,false,() -> orderActions(k,order)));
            }
            desk.rows(k,"line_orders",box.inset(5),rows,zhEn("在上面搜索产物或读取任务缺料","Search or load quest needs"));
        }
        var tools = list.bottom(30);
        note(k,tools.left(67),zhEn("周期 / 分","Minutes"));
        desk.input(k,tools.after(66).before(92),minutes,Icon.CLOCK);
        k.button(tools.right(86),draft.pending == null ? zhEn("重算","Compute") : zhEn("取消","Cancel"),Style.OUTLINE,
                draft.pending == null ? draft.orders.isEmpty()?null:this::calculate : () -> { reset(); desk.changed(); });
        k.tabs(right.top(30),new String[]{zhEn("工序","Steps"),zhEn("产能","Capacity"),zhEn("用料","Inputs"),zhEn("余料","Surplus")},
                draft.page,i -> { draft.page=i; desk.changed(); });
        k.section(right.below(36));
        var main = right.below(36).inset(8);
        var plan = draft.plan;
        var tasks = TaskManager.get();
        var receipt = TrialBatch.receipt();
        String status = !draft.issue.isEmpty() ? draft.issue : draft.pending!=null ? zhEn("正在按现有机器展开配方","Matching installed machines")
                : plan==null ? zhEn("按整批计算 · 流体单位 mB","Whole batches · Fluids in mB")
                : (plan.ready()?zhEn("可生产","Ready"):zhEn("部分工序待补齐","Incomplete"))
                + "   " + OrderTiming.duration(plan.ticks())+zhEn(" 加工"," processing")
                + zhEn("   峰值约 ","   Peak ~")+plan.peakPower()+" EU/t"
                +(plan.steam()>0?"  "+plan.steam()+" L/t":"");
        note(k,main.top(23),status);
        var content = main.below(27).above(receipt==null ? 65 : 108);
        if (plan != null) {
            var details = new ArrayList<Row>();
            switch (draft.page) {
                case 0 -> steps(k,plan,details);
                case 1 -> loads(plan,details);
                case 2 -> plan.supplied().forEach((key,n) -> details.add(new Row(key,quantity(key,n),zhEn("从库存备料","Use stock"))));
                case 3 -> plan.spare().forEach((key,n) -> details.add(new Row(key,quantity(key,n),
                        zhEn("整批余量 · 实收后可用","Batch surplus · available on receipt"))));
            }
            if (draft.page!=0) for (var p : plan.plans()) if (!p.success) gaps(p,details);
            desk.rows(k,"line_page_"+draft.page,content,details,draft.page==3 ? zhEn("没有预计余料","No surplus expected")
                    : draft.page==1 ? zhEn("本单没有可估算的机器工序","No machine steps to size") : zhEn("没有额外用料","No additional inputs"));
        } else if (draft.pending == null) {
            empty(k,content,draft.orders.isEmpty() ? zhEn("添加产物后查看工序、台数和备料","Add a product to inspect the line")
                    : zhEn("点重算查看方案","Compute to preview this plan"));
        }
        if (receipt!=null) {
            String line = quantity(receipt.product(),receipt.delivered()) + "  ·  " + receipt.message();
            String time = zhEn("实测含走路 ","Actual incl. travel ")+OrderTiming.duration(receipt.ticks())
                    +zhEn("   配方 ","   Recipe ")+OrderTiming.duration(receipt.estimate())+"   "+receipt.position();
            note(k,main.bottom(108).top(21),line);
            note(k,main.bottom(87).top(21),time);
        }
        String hint = tasks.terminalBusy()?tasks.getLastNotice()
                : draft.page==1 ? zhEn("先补最上面的工位 · 缓存按 30 秒产量","Highest load first · 30 s buffer")
                : draft.page==0 ? zhEn("点击机器工序可查看工位或只试一批","Select a machine step to inspect or run one batch")
                : zhEn("未开工的下一单可接着用上单余料","The next order can reuse surplus");
        note(k,main.bottom(61).top(23),hint);
        var buttons = main.bottom(31);
        boolean canRun = !tasks.terminalBusy() && !tasks.hasRecoverableJob() && !GoalRunner.active();
        boolean resume = receipt!=null && receipt.verified() && receipt.remaining()>0;
        k.button(buttons.cell(0,2,6),resume ? zhEn("继续生产 ","Finish ")+receipt.remaining()
                        : zhEn("试产一批","Run trial"),Style.OUTLINE,
                !canRun?null:resume?() -> finish(receipt):plan==null?null:() -> trials(k,plan));
        k.button(buttons.cell(1,2,6),draft.queued?zhEn("已在队列","In queue"):zhEn("加入队列","Add to queue"),Style.PRIMARY,
                plan==null || !plan.ready() || draft.queued || !canRun ? null : () -> queue(plan));
    }

    private void gaps(ProductionPlan p,List<Row> details) {
        for (var gap : p.missing) {
            String title = gap.item == null ? p.target.displayName : quantity(gap.item,Math.max(1,gap.missingCount));
            details.add(new Row(gap.item, (gap.stationMissing?zhEn("缺机器 · ","Station · "):zhEn("待补 · ","Missing · "))+title,gap.reason));
        }
        if (p.missing.isEmpty()) details.add(new Row(p.target,quantity(p.target,p.targetCount),p.availabilitySummary()));
    }

    private void steps(CommanderWidgets k, WorkshopPlan plan, List<Row> details) {
        for (var p : plan.plans()) {
            if (!p.success) { gaps(p,details); continue; }
            for (var s : p.stages) {
                var r = s.recipe;
                String machine = RtsI18n.machineName(r.machineId) + (r.requiredCircuit<0?"":zhEn(" · 电路 "," · Circuit ")+r.requiredCircuit);
                String info = machine + "   × " + s.batches + "   " + OrderTiming.duration(s.estimatedDurationTicks());
                details.add(new Row(r.primaryOutput,quantity(r.primaryOutput,s.expectedOutputCount),info,false,
                        () -> stepActions(k,p,s)));
            }
        }
    }

    private void loads(WorkshopPlan plan,List<Row> rows) {
        for (LineSizing.Load c : plan.capacity()) {
            String hint = zhEn("需 ","Need ")+c.required()+zhEn(" 台 · 可用 "," · Reuse ")+c.matched().size()
                    + (c.add()>0 ? zhEn(" · 补 "," · Add ")+c.add() : "") + zhEn(" · 缓存 "," · Buffer ")+c.buffer()
                    + (c.recipe().primaryOutput.isFluid() ? " mB" : "");
            var item = c.recipe().primaryOutput;
            String title = RtsI18n.machineName(c.recipe().machineId)+" · "+item.displayName
                    +(c.provisional()?zhEn(" · 估算"," · Estimate"):"");
            rows.add(new Row(item,title,hint,c.add()>0,c.matched().isEmpty()?null:() -> desk.machines.focus(c.matched().get(0))));
        }
    }

    private void orderActions(CommanderWidgets k,WorkshopPlan.Order order) {
        desk.menu(k,"line_entry",quantity(order.key(),order.count()),List.of(
                MenuOption.item(zhEn("查看配方","Recipes"),false,() -> desk.showItem(order.key(),0)),
                MenuOption.item(zhEn("按输入数量更新","Apply quantity field"),false,() -> {
                    int n = number(count.value,ProductionQueue.QueueEntry.maxAllowedCount(order.key()));
                    if (n < 0) { desk.owner.showToast(zhEn("请输入有效的产量","Enter a valid quantity")); return; }
                    int i = draft.orders.indexOf(order);
                    if (i < 0) return;
                    draft.orders.set(i,new WorkshopPlan.Order(order.key(),n,order.pins()));
                    draft.queued = false;
                    calculate();
                }),
                MenuOption.item(zhEn("从草稿移除","Remove from draft"),false,() -> { draft.orders.remove(order); calculate(); }),
                MenuOption.item(zhEn("清空草稿","Clear draft"),false,() -> {
                    reset();
                    draft.orders.clear();
                    draft.queued = false;
                    desk.changed();
                })));
    }


    private void stepActions(CommanderWidgets k,ProductionPlan p, ProductionPlan.PlannedStage stage) {
        var options = new ArrayList<MenuOption>();
        var r = stage.recipe;
        if (stage.station != null && r.isMachineRecipe()) options.add(MenuOption.item(
                zhEn("查看机器 ","Machine ")+stage.station.pos,false,() -> desk.machines.focus(stage.station.pos)));
        if (TaskManager.get().getActiveJob() != null && ParallelOrder.eligible(stage))
            options.add(MenuOption.item(zhEn("等待时加急制作","Make while waiting"),false,() -> desk.confirm(
                    zhEn("并行制作？","Run in parallel?"),quantity(r.primaryOutput,stage.expectedOutputCount)
                            +"  "+(stage.station == null ? zhEn("背包","Inventory") : stage.station.displayName+" "+stage.station.pos)
                            +"\n"+zhEn("只做这一步。按现有原料和回程时间复查。","This step only. Recheck stock and travel time."),
                    zhEn("加急","Start"),() -> desk.feedback(ParallelOrder.start(stage)))));
        if (TrialBatch.eligible(stage)) options.add(MenuOption.item(zhEn("试产一批","Test one batch"),false,() -> trial(p,stage)));
        options.add(MenuOption.item(zhEn("查看配方","Recipes"),false,() -> desk.showItem(r.primaryOutput,0)));
        stage.consumedInputs.forEach((key,n) -> options.add(MenuOption.item(zhEn("投入 ","In ")+quantity(key,n),false,() -> desk.showItem(key,0))));
        for (var extra : stage.actualExtraOutputs()) options.add(MenuOption.item(zhEn("另出 ","Return ")+quantity(extra.item,extra.count),
                false,() -> desk.showItem(extra.item,0)));
        desk.menu(k,"line_step",quantity(r.primaryOutput,stage.expectedOutputCount),options);
    }

    private void trials(CommanderWidgets k,WorkshopPlan plan) {
        var options = new ArrayList<MenuOption>();
        for (var p : plan.plans()) {
            if (!p.success) continue;
            for (var s : p.stages) if (TrialBatch.eligible(s)) options.add(MenuOption.item(
                    quantity(s.recipe.primaryOutput,s.recipe.primaryOutputCount)+"  "+s.station.pos,false,() -> trial(p,s)));
        }
        if (options.isEmpty()) desk.owner.showToast(zhEn("需要一条原料齐全、产量固定的机器工序","Pick a ready deterministic machine step"));
        else if (options.size()==1) options.get(0).onSelect.run();
        else desk.menu(k,"line_trials",zhEn("选择试产工序","Choose a trial"),options);
    }

    private void trial(ProductionPlan plan, ProductionPlan.PlannedStage s) {
        var r = s.recipe;
        int total = r.primaryOutput.matches(plan.target) ? plan.targetCount : s.expectedOutputCount;
        var lines = new ArrayList<String>();
        lines.add(s.station.displayName+" "+s.station.pos+"   "+OrderTiming.duration(
                com.gtnhrts.world.WorldStation.estimateDurationTicksOn(s.station,r,1)));
        lines.add(zhEn("只投一批，收齐后再确认余量","Run one batch. Review the receipt before continuing."));
        desk.confirm(zhEn("试产 ","Trial ")+quantity(r.primaryOutput,r.primaryOutputCount),
                String.join("\n",lines),zhEn("试产","Start"),() -> desk.feedback(TrialBatch.start(s,total)));
    }

    private void finish(TrialBatch.Result receipt) {
        desk.confirm(zhEn("继续这道工序？","Continue this step?"),
                quantity(receipt.product(),receipt.remaining())+"  "+receipt.position(),
                zhEn("生产余量","Produce the rest"),() -> desk.feedback(TrialBatch.finish(receipt)));
    }

    private void queue(WorkshopPlan plan) {
        int lines = plan.plans().size();
        String message = zhEn("将添加 ","Add ")+lines+zhEn(" 项，开工前按实物重新计算。"," orders. Stock is rechecked at dispatch.");
        if (TrialBatch.receipt()!=null) message += zhEn("此次为整单数量，包含已试产的部分。","These full quantities include trial units.");
        desk.confirm(zhEn("加入生产队列？","Add to production queue?"),message,zhEn("加入队列","Queue"),() -> {
            if (draft.plan != plan || draft.queued || TaskManager.get().terminalBusy()) return;
            var queue = ProductionQueue.get();
            for (var order : draft.orders) {
                var pin = ProductionQueue.lookupPinnedValue(order.pins(),order.key());
                queue.addNewEntryWithPinnedRecipe(order.key(),ItemKeyAdapter.toStack(order.key()),order.count(),pin);
            }
            queue.flushQueue();
            draft.queued = true;
            desk.owner.showToast(zhEn("已加入队列 ","Queued ")+lines);
            desk.changed();
        });
    }
}
