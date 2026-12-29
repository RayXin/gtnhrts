package com.gtnhrts.ui.screen;

import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.actions.MachineVisitAction;
import com.gtnhrts.production.recipe.BrowserRecipes;
import com.gtnhrts.production.recipe.BrowserRecipes.Formula;
import com.gtnhrts.production.recipe.BrowserRecipes.Part;
import com.gtnhrts.production.recipe.ChemicalBalance;
import com.gtnhrts.production.recipe.ChemicalBalance.Run;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.Refinery;
import com.gtnhrts.production.recipe.Refinery.Polymer;
import com.gtnhrts.ui.glass.RtsIcons.Icon;
import com.gtnhrts.ui.screen.LiquidWidgets.MenuOption;
import com.gtnhrts.ui.screen.PlanningDesk.Row;
import com.gtnhrts.world.ChemicalSite;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.production.recipe.Refinery.*;
import static com.gtnhrts.ui.screen.CommanderWidgets.Style;
import static com.gtnhrts.ui.screen.OrderTiming.duration;
import static com.gtnhrts.ui.screen.PlanningDesk.*;

final class ChemistryPage {
    static final class Goals {
        int page;
        String gas = AIR;
        int circuit = 1;
        int volume = -1;
        int fuel = 6000;
        int lubricant = 1000;
        boolean deduct, useTower, creosote = true;
        String feed;
        int setting;
        final List<Run> cycle = new ArrayList<>();
    }

    private final PlanningDesk desk;
    private final Goals g;
    private final Map<String,ItemKey> icons = new LinkedHashMap<>();
    private ChemicalSite site;
    private LiquidWidgets.TextInput total, fuel, lubricant, cycles, find;
    private long next;
    private List<Polymer> modes = List.of();
    private Polymer active;
    private List<Refinery.Route> routes = List.of();
    private Refinery.Route route;
    private View previous;
    private String filter = "";
    private List<com.gtnhrts.api.ui.CraftingUiApi.ItemSearchResult> matches = List.of();
    private record View(ChemicalSite site, int amount, int fuel, int lube, int page, boolean tower,
                        boolean creosote, boolean deduct, int circuit, String gas, String feed, int setting, boolean busy,
                        String query, List<Run> cycle) {}

    ChemistryPage(PlanningDesk desk) {
        this.desk = desk;
        g = desk.session.chemical;
    }

    void registerInputs() {
        total = desk.ui.registerInput("chem_pe",g.volume<0?"":""+g.volume,zhEn("聚乙烯 mB","Polymer mB"),8);
        fuel = desk.ui.registerInput("chem_fuel",""+g.fuel,zhEn("柴油 mB","Diesel mB"),8);
        lubricant = desk.ui.registerInput("chem_lube",""+g.lubricant,zhEn("润滑油 mB","Lube mB"),8);
        find = desk.ui.registerInput("chem_cycle","",zhEn("按产物找循环配方","Find recipes by product"),64);
        cycles = desk.ui.registerInput("chem_runs","1",zhEn("批数","Batches"),7);
        total.imeEnabled = fuel.imeEnabled = lubricant.imeEnabled = cycles.imeEnabled = false;
        total.onChange = () -> g.volume = read(total);
        fuel.onChange = () -> g.fuel = read(fuel);
        lubricant.onChange = () -> g.lubricant = read(lubricant);
        next = 0;
    }

    private static int read(LiquidWidgets.TextInput input) {
        return "0".equals(input.value.trim()) ? 0 : number(input.value,1_000_000);
    }

    private void change() { previous = null; desk.changed(); }

    Object prepare() {
        long time = Minecraft.getSystemTime();
        boolean busy = TaskManager.get().terminalBusy();
        if (site==null || time>=next) {
            next = time+800;
            site = ChemicalSite.inspect(Minecraft.getMinecraft());
            if (g.volume<0 && total.value.isEmpty() && previous==null && site.targetMb()>0) {
                g.volume = site.targetMb();
                value(total,""+g.volume);
            }
        }
        if (!find.value.trim().equals(filter)) {
            filter = find.value.trim();
            desk.ui.setScrollOffset("chem_lookup",0);
            matches = filter.isEmpty()?List.of():com.gtnhrts.api.ui.CraftingUiApi.get().searchItems(filter,35);
        }
        var view = new View(site,read(total),read(fuel),read(lubricant),g.page,g.useTower,g.creosote,g.deduct,
                g.circuit,g.gas,g.feed,g.setting,busy,filter,List.copyOf(g.cycle));
        if (!view.equals(previous)) {
            previous = view;
            int needed = Math.max(0,view.amount-(g.deduct?site.polymerInTanks():0));
            modes = compare(needed,site.air(),site.oxygen());
            active = modes.stream().filter(r -> r.gas().equals(g.gas)&&r.recipe().circuit()==g.circuit).findFirst().orElse(modes.get(0));
            if (g.page==2 && view.fuel>=0 && view.lube>=0 && view.amount>=0) {
                routes = compare(new Refinery.Goal(view.fuel,needed,view.lube),active,g.useTower,g.creosote);
                route = routes.stream().filter(r -> r.feed().equals(g.feed) && r.circuit()==g.setting).findFirst().orElse(routes.get(0));
            } else route=null;
        }
        return view;
    }

    void build(CommanderWidgets k,CommanderBounds b) {
        k.tabs(b.top(29),new String[]{zhEn("聚乙烯","Polymer"),zhEn("槽位与回收","Tanks"),zhEn("炼厂","Refinery"),zhEn("循环","Cycles")},
                g.page,i -> {g.page=i;change();});
        var body = b.below(36);
        if (g.page==3) { cycle(k,body); return; }
        var top = body.top(30);
        if (g.page==2) {
            field(k,top.cell(0,3,7),total,zhEn("塑料 mB","PE mB"));
            field(k,top.cell(1,3,7),fuel,zhEn("柴油 mB","Fuel mB"));
            field(k,top.cell(2,3,7),lubricant,zhEn("润滑油 mB","Lube mB"));
        } else {
            field(k,top.left(top.w()/3),total,zhEn("塑料 mB","PE mB"));
            var buttons=top.after(top.w()/3+6);
            k.button(buttons.cell(0,3,5),"#759",Icon.TASK,Style.OUTLINE,
                    zhEn("从任务书重新读取缺口","Read from the quest book"),site.targetMb()<0?null:() -> {
                g.volume=site.targetMb();
                value(total,""+g.volume);
                change();
            });
            k.button(buttons.cell(1,3,5),g.deduct?zhEn("已扣出料","Deducted"):zhEn("扣除出料","Use tanks"),
                    g.deduct?Style.PRIMARY:Style.OUTLINE,() -> {g.deduct=!g.deduct;change();});
            k.button(buttons.cell(2,3,5),zhEn("读槽 ","Read ")+site.seen().size()+"/"+site.visit().size(),
                    Style.OUTLINE,previous.busy?null:this::visit);
        }
        if (read(total)<0 || g.page==2 && route==null) {
            empty(k,body.below(35),zhEn("产量范围 0 至 1,000,000 mB","Enter 0 to 1,000,000 mB"));
            return;
        }
        int width = body.w()*41/100;
        var left = body.below(38).left(width);
        var right = body.below(38).after(width+8);
        k.section(left);
        k.section(right);
        switch (g.page) {
            case 0 -> polymer(k,left.inset(8),right.inset(8));
            case 1 -> tanks(k,left.inset(8),right.inset(8));
            case 2 -> refinery(k,left.inset(8),right.inset(8));
        }
    }

    private void field(CommanderWidgets k,CommanderBounds b,LiquidWidgets.TextInput input,String name) {
        note(k,b.left(69),name);
        desk.input(k,b.after(70),input,Icon.FLUID);
    }

    private void visit() {
        if (site.visit().isEmpty()) {
            desk.show(PlanningDesk.Tab.MACHINES);
            desk.owner.showToast(zhEn("请先允许检查反应釜或气源设备","Allow access to a reactor or gas supply machine"));
        } else if (desk.start(new MachineVisitAction(site.visit()))) next=0;
    }

    private static String mode(Polymer r) {
        return (r.gas().equals(AIR)?zhEn("空气","Air"):zhEn("氧气","Oxygen"))+zhEn(" · 电路 "," · Circuit ")+r.recipe().circuit();
    }

    private ItemKey key(String id) {
        return icons.computeIfAbsent(id,x -> {
            var simple = new Part(x,1,10000).key();
            if (simple == null) return null;
            if (simple.isFluid()) {
                var fs = ItemKeyAdapter.toFluidStack(simple,1);
                return fs==null ? simple : ItemKeyAdapter.fromFluid(fs);
            }
            var stack = ItemKeyAdapter.toStack(simple);
            return stack==null ? simple : ItemKeyAdapter.fromStack(stack);
        });
    }

    private Row amount(String id,long n,String subtitle) {
        var key = key(id);
        return new Row(key,key==null ? id.substring(2)+" × "+n : quantity(key,n),subtitle);
    }

    private void polymer(CommanderWidgets k, CommanderBounds a, CommanderBounds b) {
        k.title(a.top(25),zhEn("比较做法","Compare"),Icon.FLUID);
        note(k,a.below(26).top(21),zhEn("按备气和反应串行用时排序","Sorted by combined time"));
        var choices = new ArrayList<Row>();
        for (var r : modes) {
            String time = duration(r.totalTicks());
            choices.add(new Row(key(r.gas()),mode(r)+"   "+time,zhEn("乙烯 ","Ethylene ")+r.ethylene()
                    +zhEn(" · 额外 "," · Extra ")+r.extra()+" mB",r==active,() -> {
                g.gas=r.gas(); g.circuit=r.recipe().circuit(); change();
            }));
        }
        desk.rows(k,"pe_options",a.below(50).above(55),choices,"");
        note(k,a.bottom(49).top(22),zhEn("任务缺 ","Quest needs ")+(site.cellTarget()<0?"—":site.cellTarget())+
                zhEn(" 个单元 · 仓库及背包 "," cells · Stock ")+site.polymerStock()+" mB");
        note(k,a.bottom(25),zhEn("已查出料 ","Observed output ")+site.polymerInTanks()+" mB");
        k.title(b.top(25),mode(active)+"   × "+active.batches());
        var rows = new ArrayList<Row>();
        rows.add(amount(PLASTIC,active.polyethylene(),zhEn("整批多做 ","Overrun ")+active.extra()+" mB"));
        var split = ChemicalBalance.split(site.ethylene(),ETHYLENE,Math.toIntExact(active.recipe().needs(1).get(ETHYLENE)));
        rows.add(amount(ETHYLENE,active.ethylene(),zhEn("可取 ","Available ")+site.ethyleneStock()+zhEn(" · 各输入槽合计 "," · Tank total ")+split.total()+" mB"));
        rows.add(amount(active.gas(),active.cells(),zhEn("还要灌装 ","Fill ")+active.filling()
                +zhEn(" 个 · 首批需空单元 "," · Empty cells to start ")+active.circulating()));
        if (active.gas().equals(OXY)) rows.add(amount(OXYGEN,active.oxygen(),zhEn("仓库及背包 ","Available ")+site.oxygenStock()+" mB"));
        rows.add(new Row(zhEn("备气 ","Fill ")+duration(active.prepTicks())+zhEn(" · 反应 "," · React ")+duration(active.reactionTicks()),
                (active.gas().equals(AIR)?zhEn("压缩机","Compressor"):zhEn("装罐机","Canner"))
                        +zhEn("和反应釜共 "," + reactor ")+active.energy()+" EU"));
        rows.add(new Row(zhEn("气源与反应釜并行","Parallel operation"),
                zhEn("理论下限 ","Lower bound ")+duration(Math.max(active.prepTicks(),active.reactionTicks()))
                        +zhEn(" · 不含走路与取料"," · Excludes transfers")));
        desk.rows(k,"pe_inputs",b.below(32).above(40),rows,"");
        var buttons=b.bottom(30);
        k.button(buttons.cell(0,2,6),zhEn("带入循环","Add to cycle"),Style.OUTLINE,active.batches()==0?null:() -> {
            g.cycle.add(new Run(active.recipe(),active.batches()));
            g.page=3;
            change();
        });
        k.button(buttons.cell(1,2,6),zhEn("带入产线","Plan line"),Style.PRIMARY,active.batches()==0 || active.polyethylene()>1_000_000?null:() ->
            desk.lines.request(key(PLASTIC),(int)active.polyethylene()));
    }


    private void tanks(CommanderWidgets k,CommanderBounds a,CommanderBounds b) {
        int unit = Math.toIntExact(active.recipe().needs(1).get(ETHYLENE));
        var split = ChemicalBalance.split(site.ethylene(),ETHYLENE,unit);
        k.title(a.top(25),zhEn("乙烯 ","Ethylene ")+split.total()+" mB");
        note(k,a.below(26).top(22),zhEn("分槽 ","Separate ")+split.separate()+zhEn(" 批 · 合并 "," · Pooled ")+split.pooled()+zhEn(" 批",""));
        var tanks = new ArrayList<Row>();
        for (var tank : site.ethylene()) {
            boolean preferred = !split.byTopUp().isEmpty() && tank==split.byTopUp().get(0);
            tanks.add(new Row(key(ETHYLENE),tank.amount()+" mB   "+tank.pos(),tank.cycles(unit)+zhEn(" 批 · 再补 "," batches · Add ")
                    +tank.extra(unit)+" mB",preferred,() -> desk.machines.focus(tank.pos())));
        }
        for (var r : site.seen()) {
            if (r.settings()==null || r.fluid("ethylene",true)==0) continue;
            int circuit = r.settings().setup().circuit;
            if (circuit!=active.recipe().circuit()) tanks.add(new Row(null,r.pos()+zhEn(" · 电路不符"," · Circuit mismatch"),
                    MachineNotes.circuit(circuit)+" → "+MachineNotes.circuit(active.recipe().circuit()),false,() -> desk.machines.focus(r.pos())));
        }
        desk.rows(k,"chemical_inputs",a.below(51).above(38),tanks,zhEn("尚未读到乙烯","No ethylene observed"));
        k.button(a.bottom(30),mode(active),Style.OUTLINE,() -> { g.page=0;change(); });
        k.title(b.top(25),zhEn("回收与停料","Returns and limits"),Icon.CLOCK);
        var rows = new ArrayList<Row>();
        rows.add(amount(EMPTY,site.free(),zhEn("灌装中 ","Filling ")+site.charging()+zhEn(" · 运输待投 "," · Pending ")+site.moving()
                +zhEn(" · 出料待取 "," · Return ")+site.returned()));
        int missing = Math.max(0,active.circulating()-site.free());
        int recover = Math.min(missing,site.returned());
        if (recover>0) rows.add(new Row(key(EMPTY),zhEn("还缺 ","Need ")+recover+zhEn(" 个，先回收"," · Recover first"),
                zhEn("按输出槽可取数量核对","Review actual pickup amount"),false,() -> collect(recover)));
        if (missing>recover) rows.add(new Row(key(EMPTY),zhEn("收回后仍缺 ","Remaining gap ")+(missing-recover),
                zhEn("点击加入产线草稿","Add to worksheet"),false,() -> desk.lines.request(key(EMPTY),missing-recover)));
        var watch = new ArrayList<ChemicalBalance.Limit>();
        for (var tank : site.product()) {
            if (tank.capacity()<=0) continue;
            if (tank.fluid()!=null && !PLASTIC.equals(tank.fluid()) && tank.amount()>0) {
                rows.add(new Row(key(tank.fluid()),tank.pos()+zhEn(" · 先排出残液"," · Drain first"),tank.amount()+" mB",true,
                        () -> desk.machines.focus(tank.pos())));
                continue;
            }
            watch.addAll(ChemicalBalance.limits(active.recipe(),List.of(tank)));
        }
        watch.sort(java.util.Comparator.comparingLong(ChemicalBalance.Limit::ticksLeft));
        for (var limit : watch) {
            var t = limit.tank();
            if (t.pos()==null) continue;
            rows.add(new Row(key(PLASTIC),t.pos()+"   "+t.amount()+"/"+t.capacity()+" mB",
                    limit.safeBatches()==0?zhEn("放不下下一批，请先排出","Drain before the next batch"):
                    zhEn("满载还能做 ","At load ")+limit.safeBatches()+zhEn(" 批 · "," batches · ")+duration(limit.ticksLeft()),
                    limit.safeBatches()<active.batches(),() -> desk.machines.focus(t.pos())));
        }
        desk.rows(k,"chemical_limits",b.below(33).above(29),rows,"");
        note(k,b.bottom(24),zhEn("按上次读取和单机连续运转估算","Last observation · one machine at full load"));
    }

    private void collect(int n) {
        var empty = key(EMPTY);
        var mc = Minecraft.getMinecraft();
        var counts = new LinkedHashMap<com.gtnhrts.world.WorldStation,Integer>();
        for (var s : site.visit()) {
            var read = com.gtnhrts.world.MachineSurvey.last(s);
            if (read==null || !MachineVisitAction.allowed(mc,s,true)) continue;
            int amount = read.outputs().getOrDefault(empty,0);
            if (amount>0) counts.put(s,amount);
        }
        var route = new ArrayList<com.gtnhrts.world.WorldStation>();
        int take = 0;
        while (take<n && !counts.isEmpty()) {
            int need=n-take;
            var pick=counts.entrySet().stream().min(java.util.Comparator.comparingInt(e ->
                    Math.abs(need-e.getValue()))).orElseThrow();
            route.add(pick.getKey());
            int full=counts.remove(pick.getKey());
            take+=need<=(full+1)/2?(full+1)/2:full;
        }
        if (route.isEmpty()) {
            desk.owner.showToast(zhEn("请先检查出料口和工位权限","Check outputs and station access"));
            return;
        }
        int requested=take;
        String details=quantity(empty,take)+"   ·   "+zhEn("缺口 ","Need ")+n;
        if (take>n) details+="\n"+zhEn("按输出槽拆分，多取 ","Output stack split adds ")+(take-n)+zhEn(" 个留在背包"," to your inventory");
        details+="\n"+String.join("  ",route.stream().map(s -> s.pos.toString()).toList());
        desk.confirm(zhEn("收回空单元？","Recover empty cells?"),details,zhEn("收取","Collect"),
                () -> desk.start(new MachineVisitAction(route,empty,requested)));
    }

    private void refinery(CommanderWidgets k,CommanderBounds a,CommanderBounds b) {
        var switches=a.top(28);
        k.button(switches.cell(0,2,4),g.useTower ? zhEn("气体进塔","Gas tower") : zhEn("小型蒸馏","Distillery"),
                Style.OUTLINE,() -> {g.useTower=!g.useTower;change();});
        k.button(switches.cell(1,2,4),g.creosote?zhEn("杂酚油制润滑油","Creosote"):zhEn("原油制润滑油","Oil to lube"),
                Style.OUTLINE,() -> {g.creosote=!g.creosote;change();});
        var choices = new ArrayList<Row>();
        for (var r : routes) choices.add(new Row(key(r.feed()),key(r.feed()).displayName+zhEn(" · 电路 "," · Circuit ")+r.circuit(),
                r.crude()+" mB   "+duration(r.balance().ticks()),r==route,() -> {g.feed=r.feed();g.setting=r.circuit();change();}));
        desk.rows(k,"refinery_options",a.below(36).above(52),choices,zhEn("没有匹配的原油配方","No matching crude"));
        note(k,a.bottom(46).top(21),zhEn("耗油升序 · 各步串行","By oil input · serial time"));
        note(k,a.bottom(24),mode(active)+(g.deduct?zhEn(" · 已扣出料"," · Tank credit"):""));
        var flow = route.balance();
        k.title(b.top(25),zhEn("整厂物料平衡","Refinery balance"),Icon.FLUID);
        note(k,b.below(26).top(21),flow.energy()+" EU   ·   "+zhEn("从原油到成品，气体按满单元供给","Full gas cells supplied"));
        var rows = new ArrayList<Row>();
        var goals = Map.of(PLASTIC,(long)read(total)-(g.deduct?Math.min(read(total),site.polymerInTanks()):0),
                DIESEL,(long)read(fuel),LUBE,(long)read(lubricant));
        for (var id : List.of(DIESEL,PLASTIC,LUBE)) {
            long n = flow.net().getOrDefault(id,0L);
            rows.add(amount(id,n,zhEn("多出 ","Overrun ")+(n-goals.get(id))+" mB"));
        }
        flow.start().forEach((id,n) -> rows.add(amount(id,n,zhEn("开工前备齐","Initial supply"))));
        flow.net().forEach((id,n) -> {
            if (n>0 && !goals.containsKey(id)) rows.add(amount(id,n,zhEn("剩余副产 · 预留出口","Surplus · reserve an outlet")));
        });
        desk.rows(k,"refinery_flow",b.below(51).above(36),rows,"");
        k.button(b.bottom(30),zhEn("逐步核对这条路线","Review this sequence"),Style.OUTLINE,flow.sequence().isEmpty()?null:() -> {
            Runnable apply = () -> {
                g.cycle.clear();
                g.cycle.addAll(flow.sequence());
                g.page=3;
                change();
            };
            if (g.cycle.isEmpty()) apply.run();
            else desk.confirm(zhEn("替换当前循环？","Replace current cycle?"),
                    zhEn("炼厂工序会替换当前循环草稿","Use the refinery sequence as your cycle draft."),zhEn("替换","Replace"),apply);
        });
    }

    private void cycle(CommanderWidgets k,CommanderBounds b) {
        int w=b.w()*43/100;
        var a = b.left(w);
        var right=b.after(w+8);
        var top=a.top(30);
        desk.input(k,top.before(92),find,Icon.SEARCH);
        note(k,top.before(57).right(31),zhEn("批","Runs"));
        desk.input(k,top.right(55),cycles,null);
        k.section(a.below(36));
        var area = a.below(36).inset(7);
        var rows = new ArrayList<Row>();
        if (!filter.isEmpty()) {
            for (var result : matches) {
                var id = BrowserRecipes.get().goods(result.key);
                if (id==null || BrowserRecipes.get().making(id).stream().noneMatch(f -> f.ticks()>0)) continue;
                rows.add(new Row(result.key,result.displayName,zhEn("选择加工配方","Choose recipe"),false,() -> formulaMenu(k,result.key,id)));
            }
            desk.rows(k,"chem_lookup",area,rows,zhEn("离线表里没有这种加工配方","No processing recipe indexed"));
        } else {
            for (int i=0;i<g.cycle.size();i++) {
                int index=i;
                var run = g.cycle.get(i);
                var recipe = run.formula();
                var out = recipe.outputs().get(0);
                String primary = key(out.id())==null ? out.ore() : key(out.id()).displayName;
                rows.add(new Row(key(out.id()),(i+1)+"   "+primary+" × "+run.batches()*out.amount(),
                        machine(recipe)+" · "+run.batches()+zhEn(" 批"," batches"),false,() -> editRun(k,index)));
            }
            desk.rows(k,"chem_runs_list",area.above(35),rows,zhEn("搜索产物或带入炼厂工序","Find a product or load a refinery route"));
            k.button(area.bottom(28),zhEn("清空循环","Clear cycle"),Style.OUTLINE,rows.isEmpty()?null:() -> {
                g.cycle.clear();change();
            });
        }
        k.section(right);
        var inner=right.inset(8);
        var math=ChemicalBalance.compute(g.cycle);
        k.title(inner.top(24),zhEn("开机与每轮净耗","Start and net per cycle"),Icon.CLOCK);
        note(k,inner.below(25).top(22),duration(math.ticks())+"   ·   "+math.energy()+" EU  ·  "+
                zhEn("概率产出不抵扣","No credit for chance output"));
        var flow = new ArrayList<Row>();
        math.start().forEach((id,n) -> flow.add(amount(id,n,zhEn("启动料 · 净耗 ","Initial · net use ")
                +Math.max(0,-math.net().getOrDefault(id,0L))+zhEn(" · 回用 "," · Reuse ")+math.returned().getOrDefault(id,0L))));
        math.net().forEach((id,n) -> {if(n>0) flow.add(amount(id,n,zhEn("每轮产出","Net output per cycle")));});
        math.returned().forEach((id,n) -> {
            if (!math.start().containsKey(id)) flow.add(amount(id,n,zhEn("本轮中间产物已回用","Reused intermediate")));
        });
        desk.rows(k,"chem_flow",inner.below(51),flow,zhEn("添加配方后计算","Add steps to calculate"));
    }

    private String machine(Formula f) {
        String machine = switch (f.machine()) {
            case "Chemical Reactor" -> zhEn("化学反应釜","Reactor");
            case "Large Chemical Reactor" -> zhEn("大型化学反应釜","LCR");
            case "Distillation Tower" -> zhEn("蒸馏塔","Tower");
            case "Distillery" -> zhEn("蒸馏室","Distillery");
            default -> f.machine();
        };
        return machine+(f.circuit()<0?"":zhEn(" · 电路 "," · Circuit ")+f.circuit());
    }

    private void formulaMenu(CommanderWidgets k,ItemKey product,String id) {
        int batches=number(cycles.value,1_000_000);
        if (batches<1) { desk.owner.showToast(zhEn("请输入批数 1 至 1,000,000","Enter 1 to 1,000,000 batches")); return; }
        var options=new ArrayList<MenuOption>();
        for (var f : BrowserRecipes.get().making(id)) {
            if (f.ticks()<=0 || f.yieldOf(id)<=0) continue;
            var in = new ArrayList<String>();
            f.needs(1).forEach((s,n) -> in.add((key(s)==null?s.substring(2):key(s).displayName)+" × "+n));
            options.add(new MenuOption(machine(f)+" × "+f.yieldOf(id),String.join(" + ",in),null,false,false,false,() -> {
                g.cycle.add(new Run(f,batches));
                value(find,"");
                change();
            }));
        }
        if (options.isEmpty()) desk.owner.showToast(zhEn("没有确定产出的配方","No guaranteed output"));
        else desk.menu(k,"chem_formulas",product.displayName,options);
    }

    private void editRun(CommanderWidgets k,int i) {
        var run = g.cycle.get(i);
        var options = new ArrayList<MenuOption>();
        if (i>0) options.add(MenuOption.item(zhEn("上移","Move up"),false,() -> {
            java.util.Collections.swap(g.cycle,i,i-1); change();
        }));
        if (i+1<g.cycle.size()) options.add(MenuOption.item(zhEn("下移","Move down"),false,() -> {
            java.util.Collections.swap(g.cycle,i,i+1); change();
        }));
        int times = number(cycles.value,1_000_000);
        if (times>0) options.add(MenuOption.item(zhEn("改为 ","Set to ")+times+zhEn(" 批"," batches"),false,() -> {
            g.cycle.set(i,new Run(run.formula(),times)); change();
        }));
        options.add(MenuOption.item(zhEn("移除","Remove"),false,() -> { g.cycle.remove(i);change(); }));
        var f=run.formula();
        for (var p : f.inputs()) if (p.circuit()<0) options.add(part(p,p.consumed()?zhEn("投入 ","In "):zhEn("常驻 ","Retained ")));
        for (var p : f.outputs()) options.add(part(p,zhEn("产出 ","Out ")));
        desk.menu(k,"chem_edit",machine(f)+" · "+f.power()+" EU/t",options);
    }

    private MenuOption part(Part p,String label) {
        var k = key(p.id());
        String name = k==null ? p.id().substring(2) : k.displayName;
        String suffix = p.chance()<10000 ? " · "+String.format(Locale.ROOT,"%.2f%%",p.chance()/100d) : "";
        return MenuOption.item(label+name+" × "+Math.max(1,p.amount())+(p.fluid()?" mB":"")+suffix,false,
                k==null ? null : () -> desk.showItem(k,0));
    }
}
