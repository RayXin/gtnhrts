package com.gtnhrts.ui.screen;

import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.api.ui.ProductionLineUiApi;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.actions.ConfigureMachines;
import com.gtnhrts.production.execution.actions.MachineVisitAction;
import com.gtnhrts.production.lines.ProductionLine;
import com.gtnhrts.production.lines.ProductionLineStore;
import com.gtnhrts.ui.glass.RtsIcons.Icon;
import com.gtnhrts.ui.screen.PlanningDesk.Row;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.GtMachineInspector;
import com.gtnhrts.world.MachineSurvey;
import com.gtnhrts.world.MachineSurvey.Change;
import com.gtnhrts.world.MachineSurvey.Reading;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.world.StorageAccessConfig.Access;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.ui.screen.CommanderWidgets.*;
import static com.gtnhrts.ui.screen.MachineNotes.*;

final class MachinePage {
    private final PlanningDesk desk;
    private LiquidWidgets.TextInput search;
    private BlockPos3 focus;
    private final Set<BlockPos3> selected = new LinkedHashSet<>();
    private Reading source;
    private long refresh;
    private View view;

    private record Machine(WorldStation station, Access access, Reading reading, boolean running, String line) {}
    private record View(List<Machine> machines, Machine current, String query, boolean busy, String notice) {}

    MachinePage(PlanningDesk desk) {
        this.desk = desk;
        focus = desk.session.machine;
    }

    void registerInputs() {
        search = desk.ui.registerInput("plan_machine", "", zhEn("搜索机器、坐标或编号", "Machine, position or ID"), 80);
        refresh = 0;
    }

    private void changed() { refresh = 0; desk.changed(); }

    void focus(BlockPos3 position) {
        focus = desk.session.machine = position;
        search.value = "";
        search.syncCaret();
        refresh = 0;
        desk.show(PlanningDesk.Tab.MACHINES);
    }

    Object prepare() {
        var mc = Minecraft.getMinecraft();
        var q = search.value.trim().toLowerCase(Locale.ROOT);
        boolean same = view != null && view.query.equals(q);
        if (same && Minecraft.getSystemTime() < refresh) return view;
        if (!same) desk.ui.setScrollOffset("planner_machines", 0);
        refresh = Minecraft.getSystemTime() + 650;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var access = StorageAccessConfig.get();
        var machines = new ArrayList<Machine>();
        Machine current = null;
        for (var s : StationRegistry.get().getWorkspaceDevices(feet)) {
            if (!MachineVisitAction.inspectable(s)) continue;
            if (!q.isEmpty() && !(s.displayName + " " + s.machineId + " " + s.metaTileId + " " + s.pos
                    + " " + s.pos.x + " " + s.pos.y + " " + s.pos.z).toLowerCase(Locale.ROOT).contains(q)) continue;
            var p = s.pos;
            var line = ProductionLineStore.get().machineLineForEditing(p);
            boolean loaded = mc.theWorld.blockExists(p.x,p.y,p.z);
            var m = new Machine(s,loaded ? access.stationAccess(s,feet) : Access.OUT_OF_RANGE, MachineSurvey.last(s),
                    loaded && GtMachineInspector.isMachineActive(mc.theWorld.getTileEntity(p.x,p.y,p.z)),line == null ? "" : line.name);
            if (p.equals(focus)) current = m;
            machines.add(m);
        }
        if (current == null && !machines.isEmpty()) current = machines.get(0);
        var tasks = TaskManager.get();
        view = new View(machines,current,q,GoalRunner.active() || tasks.terminalBusy(),tasks.getLastNotice());
        return view;
    }

    void build(CommanderWidgets k, CommanderBounds bounds) {
        var mc = Minecraft.getMinecraft();
        var list = view.machines;
        int width = bounds.w() * 37 / 100;
        var left = bounds.left(width);
        var right = bounds.after(width+8);
        k.content(left.top(30).before(35),(x,y,w,h,mx,my) -> desk.ui.drawTextInputWithIcon(search,x,y,w,h,Icon.SEARCH));
        k.icon(left.top(30).right(30),Icon.REFRESH,zhEn("扫描附近机器","Scan nearby"),() -> {
            StationRegistry.get().scanAroundPlayer();
            changed();
        });
        k.section(left.below(36));
        var options = new ArrayList<Row>();
        for (var m : list) {
            var s = m.station;
            boolean marked = selected.contains(s.pos);
            String state = m.access != Access.ALLOWED ? WorkAreaPage.accessLabel(m.access) : m.running ? zhEn("加工中","Running")
                    : !m.line.isEmpty() ? m.line : m.reading == null ? zhEn("尚未读取","Unread")
                    : m.reading.settings() == null ? zhEn("已读取","Read") : circuit(m.reading.settings().setup().circuit);
            options.add(new Row(null,(marked ? "✓  " : "") + s.displayName,s.pos + "  ·  " + state,
                    m == view.current,() -> {
                focus = desk.session.machine = s.pos;
                desk.ui.setScrollOffset("machine_values",0);
                changed();
            }));
        }
        desk.rows(k,"planner_machines",left.below(40).inset(4,2).above(39),options,zhEn("没有匹配的机器","No machines found"));
        var bottom = left.inset(5).bottom(29);
        var readable = list.stream().filter(m -> m.access == Access.ALLOWED).map(Machine::station).toList();
        k.button(bottom,zhEn("读取列表中的公用机","Inspect available machines") + "  " + readable.size(),
                Icon.SCAN_STORAGE,Style.OUTLINE,zhEn("走到每台已获准的机器前，读取界面，不取料","Visit allowed machines without moving items"),
                view.busy || readable.isEmpty() ? null : () -> desk.start(new MachineVisitAction(readable)));
        if (view.current == null) {
            PlanningDesk.empty(k,right,zhEn("请调整搜索条件或扫描基地","Try another search or scan nearby"));
            return;
        }
        var m = view.current;
        var s = m.station;
        var read = m.reading;
        var top = right.top(30);
        k.title(top.before(133),s.displayName + " " + s.pos,Icon.SETTINGS);
        if (m.access == Access.NOT_LISTED) {
            k.button(top.right(128),zhEn("允许使用","Allow use"),Style.PRIMARY,view.busy ? null : () -> allow(s));
        } else {
            k.button(top.right(128),zhEn("读取这台","Inspect"),Icon.REFRESH,Style.PRIMARY,WorkAreaPage.accessLabel(m.access),
                    view.busy || m.access != Access.ALLOWED ? null : () -> desk.start(new MachineVisitAction(List.of(s))));
        }
        var base = right.below(36);
        k.section(base);
        var inner = base.inset(8);
        var rows = details(m,mc);
        var toolbar = inner.top(29);
        boolean editable = !view.busy && m.access == Access.ALLOWED && !m.running && m.line.isEmpty();
        boolean settings = read != null && read.settings() != null;
        boolean sameType = source != null && source.meta() == s.metaTileId && !source.pos().equals(s.pos);
        k.button(toolbar.cell(0,3,5),source != null && source.pos().equals(s.pos) ? zhEn("取消样机","Clear source")
                        : zhEn("作为样机","Set source"),Icon.COPY,Style.OUTLINE,zhEn("使用上次读到的配置","Copy the last verified settings"),
                !settings ? null : () -> {
            source = source != null && source.pos().equals(s.pos) ? null : read;
            selected.clear();
            changed();
        });
        k.button(toolbar.cell(1,3,5),selected.contains(s.pos) ? zhEn("移出批次","Deselect") : zhEn("加入批次","Select"),
                null,Style.OUTLINE,zhEn("请先选样机，再选择已读取的同型号机器","Choose a source and read a matching machine"),
                !sameType || !editable || !settings ? null : () -> {
            if (!selected.add(s.pos)) selected.remove(s.pos);
            changed();
        });
        k.button(toolbar.cell(2,3,5),zhEn("写入配置","Apply") + "  " + selected.size(),Style.PRIMARY,
                view.busy || selected.isEmpty() ? null : this::apply);
        String context = source == null ? WorkAreaPage.accessLabel(m.access) + (m.line.isEmpty() ? "" : " · " + m.line)
                : zhEn("样机 ","Source ") + source.pos() + " · " + circuit(source.settings().setup().circuit)
                + (sameType ? "" : source.pos().equals(s.pos) ? zhEn(" · 请选择目标"," · Select targets") : zhEn(" · 型号不同"," · Different model"));
        PlanningDesk.note(k,inner.below(32).top(22),context);
        desk.rows(k,"machine_values",inner.below(57).above(61),rows,zhEn("读取后查看配置和槽位","Inspect to see slots and settings"));
        var buttons = inner.bottom(28);
        var undo = MachineSurvey.undo(s);
        k.button(buttons.cell(0,3,5),zhEn("改电路","Set circuit"),Style.OUTLINE,
                !settings || !editable || !s.supportsCircuit(1) ? null : () -> circuits(k,s,read));
        k.button(buttons.cell(1,3,5),zhEn("固定工位","Lock recipe"),null,Style.OUTLINE,
                zhEn("排产时只在这里使用当前电路号，可在产线中解除","Reserve this machine for its circuit. Manage it in Lines."),
                !editable || !settings || read.settings().setup().circuit < 1 ? null : () -> reserve(s,read));
        k.button(buttons.cell(2,3,5),zhEn("恢复配置","Restore"),null,Style.OUTLINE,
                zhEn("还原本次连接中上次更改的设置，不恢复耗材","Revert the last settings change in this session. Materials stay spent."),
                undo == null || !settings || !editable ? null : () -> confirm(List.of(new Change(s,read.settings(),undo.after()))));
        var label = view.notice;
        if (label == null || label.isBlank()) label = zhEn("出料按上次读取显示，取出前会重新核对","Last inspection. Outputs are rechecked before collection.");
        PlanningDesk.note(k,inner.above(33).bottom(24),label);
    }


    private List<Row> details(Machine record, Minecraft mc) {
        var s = record.station;
        var reading = record.reading;
        var rows = new ArrayList<Row>();
        if (record.access != Access.ALLOWED) {
            rows.add(new Row(WorkAreaPage.accessLabel(record.access),record.access == Access.NOT_LISTED
                    ? zhEn("允许后才能读取和安排生产","Allow use to inspect and schedule")
                    : zhEn("请在工作区检查范围和机器权限","Review range and permissions in Work area")));
            return rows;
        }
        if (reading == null) {
            rows.add(new Row(record.running ? zhEn("加工中","Running") : zhEn("还没有读取槽位","Slots not yet read"),
                    zhEn("点击右上角读取这台机器","Use Inspect to read this machine")));
            return rows;
        }
        var settings = reading.settings();
        if (settings != null && source != null && s.metaTileId == source.meta() && !source.pos().equals(s.pos)) {
            var differences = differences(settings,source.settings());
            if (differences.isEmpty()) rows.add(new Row(zhEn("与样机一致","Matches source"),source.pos().toString()));
            else {
                var reason = ConfigureMachines.conflict(new Change(s,settings,source.settings()),reading);
                if (!reason.isEmpty()) rows.add(new Row(zhEn("暂不能复制","Cannot apply yet"),reason));
                for (var line : differences) rows.add(new Row(zhEn("待修改","Change"),line));
            }
        }
        int age = (int)Math.max(0,(Minecraft.getSystemTime()-reading.time())/1000);
        rows.add(new Row((record.running ? zhEn("加工中","Running") : zhEn("未见运行信号","No active signal"))
                + " · " + zhEn("上次读取 ","Read ") + age + zhEn(" 秒前"," s ago"),
                zhEn("输入 ","Inputs ") + reading.inputs().size() + zhEn(" 种 · 输出 "," · Outputs ")
                        + reading.outputs().size() + zhEn(" 种 · 液槽 "," · Tanks ") + reading.tanks().size()));
        if (settings != null) {
            var cfg = settings.setup();
            rows.add(new Row(circuit(cfg.circuit) + "  ·  " + face(settings),switches(settings)));
            for (var c : cfg.covers) rows.add(new Row(c.key,zhEn("覆盖板","Cover"),cover(c)));
        }
        if (s.isBronzeSteam() || s.isHighPressureSteam()) {
            var tile = mc.theWorld.getTileEntity(s.pos.x,s.pos.y,s.pos.z);
            if (tile instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt) {
                var side = gt.getFrontFacing();
                var p = s.pos.offset(side.offsetX,side.offsetY,side.offsetZ);
                var w = mc.theWorld;
                boolean blocked = w.getBlock(p.x,p.y,p.z).getCollisionBoundingBoxFromPool(w,p.x,p.y,p.z) != null
                        || gt.getCoverAtSide(side).isValid();
                rows.add(new Row(zhEn("排汽面 ","Exhaust ") + MachineNotes.side(side) + " " + p,blocked ?
                        zhEn("有方块或覆盖板，请留空","Obstructed. Clear the exhaust") : zhEn("排汽面通畅","Exhaust clear")));
            }
        }
        reading.outputs().forEach((item,count) -> {
            boolean canPick = !view.busy && record.line.isEmpty() && MachineVisitAction.allowed(mc,s,true);
            rows.add(new Row(item, PlanningDesk.quantity(item,count),canPick ? zhEn("出料 · 点击取回","Output · Collect")
                    : zhEn("出料 · 先结束当前操作或检查工位","Output · Check station and current job"),false,
                    canPick ? () -> desk.start(new MachineVisitAction(List.of(s),item,count)) : null));
        });
        reading.inputs().forEach((item,count) -> rows.add(new Row(item,PlanningDesk.quantity(item,count),
                zhEn("已投料 · 换线前请核对","Input · Check before changeover"))));
        for (var t : reading.tanks()) {
            String side = t.input()?zhEn("输入槽","Input tank"):t.drainable()?zhEn("输出槽","Output tank"):zhEn("液槽","Tank");
            rows.add(new Row(t.fluid(),side + "  ·  " + (t.fluid()==null?zhEn("空","Empty"):t.fluid().displayName),
                    t.amount() + " / " + (t.capacity()>0?t.capacity():"?") + " mB"));
        }
        return rows;
    }

    private void allow(WorldStation s) {
        desk.confirm(zhEn("允许公用这台机器？","Allow shared use?"),
                s.displayName + " " + s.pos + zhEn(" · 之后排产可以使用并调整这台机器"," · Production may use and adjust this machine"),
                zhEn("允许使用","Allow"),() -> {
            var mc = Minecraft.getMinecraft();
            var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
            var machine = StationRegistry.get().reinspectMachine(mc.theWorld,s.pos,feet);
            boolean ok = machine != null && machine.type == s.type && machine.metaTileId == s.metaTileId
                    && machine.machineId.equals(s.machineId) && DeviceAccess.allow(StorageAccessConfig.get(),machine,feet);
            if (ok) StationRegistry.get().scanAroundPlayer();
            desk.owner.showToast(ok ? zhEn("已允许这台机器","Machine allowed") : zhEn("机器或权限已变化，请重新扫描","Machine or access changed. Scan again."));
            changed();
        });
    }

    private void reserve(WorldStation s, Reading read) {
        int n = read.settings().setup().circuit;
        desk.confirm(zhEn("固定这台机器的电路？","Reserve this circuit?"),
                s.pos + " · " + circuit(n) + zhEn(" · 其他电路的配方会改用别的机器"," · Other recipes will use another machine"),
                zhEn("固定工位","Reserve"), () -> {
            var api = ProductionLineUiApi.get();
            if (MachineSurvey.last(s) != read || !MachineVisitAction.allowed(Minecraft.getMinecraft(),s,true)) {
                desk.owner.showToast(zhEn("工位已变化，请重新读取","Station changed. Inspect it again"));
                return;
            }
            var setup = new ProductionLine.Setup(List.of(),List.of(),n);
            var id = api.nextUniqueId("station");
            var line = new ProductionLine(id,s.displayName + " · " + circuit(n),ProductionLine.Mode.SINGLE_MACHINE_PROXY,
                    null,s.pos,List.of(),List.of(),List.of(),List.of(),true,setup);
            desk.feedback(api.putLine(line));
            refresh = 0;
        });
    }

    private void circuits(CommanderWidgets k, WorldStation s, Reading read) {
        var options = new ArrayList<LiquidWidgets.MenuOption>();
        for (int i=0;i<=24;i++) {
            int n = i == 0 ? -1 : i;
            options.add(LiquidWidgets.MenuOption.item(circuit(n),read.settings().setup().circuit == n,
                    () -> confirm(List.of(new Change(s,read.settings(),MachineSurvey.withCircuit(read.settings(),n))))));
        }
        desk.menu(k,"machine_circuit",zhEn("选择电路","Choose circuit"),options);
    }

    private void apply() {
        var changes = new ArrayList<Change>();
        for (var p : selected) {
            var station = StationRegistry.get().discoveredAt(p);
            var current = MachineSurvey.last(station);
            if (current == null || current.settings() == null || current.meta() != source.meta()) {
                desk.owner.showToast(zhEn("请重新读取 ","Inspect again ") + p);
                return;
            }
            changes.add(new Change(station,current.settings(),source.settings()));
        }
        confirm(changes);
    }

    private void confirm(List<Change> changes) {
        var lines = new ArrayList<String>();
        for (var change : changes) {
            if (!change.needed()) continue;
            var reason = ConfigureMachines.conflict(change,MachineSurvey.last(change.machine()));
            if (!reason.isEmpty()) {
                desk.owner.showToast(change.machine().pos + "  " + reason);
                return;
            }
            lines.add(change.machine().pos + "  " + String.join(" · ", differences(change.before(),change.after())));
        }
        if (lines.isEmpty()) { desk.owner.showToast(zhEn("配置相同，无需修改","Settings already match")); return; }
        desk.confirm(zhEn("确认修改机器 ","Change machines ") + lines.size(),
                String.join("\n",lines),zhEn("逐台写入","Apply"), () -> {
                    if (desk.start(new ConfigureMachines(changes))) selected.clear();
                });
    }
}
