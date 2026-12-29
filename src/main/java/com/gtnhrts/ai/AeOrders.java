package com.gtnhrts.ai;

import appeng.api.config.CraftingMode;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.client.gui.implementations.GuiCraftAmount;
import appeng.client.gui.implementations.GuiCraftConfirm;
import appeng.client.gui.implementations.GuiMEMonitorable;
import appeng.client.gui.slots.VirtualMESlotSingle;
import appeng.container.implementations.ContainerCraftAmount;
import appeng.container.implementations.ContainerCraftConfirm;
import appeng.container.implementations.ContainerMEMonitorable;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.PacketCraftRequest;
import appeng.core.sync.packets.PacketMonitorableAction;
import appeng.core.sync.packets.PacketValueConfig;
import appeng.crafting.v2.CraftingJobV2;
import appeng.helpers.MonitorableAction;
import com.google.gson.JsonObject;
import com.gtnhrts.client.lifecycle.ClientWarmupManager;
import com.gtnhrts.compat.Ae2Repository;
import com.gtnhrts.compat.UnifiedStorageBridge;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.BrowserRecipes;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.MaterialReserves;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.GtMachineInspector;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.inventory.Container;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.*;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

/** 在玩家指定的已打开 ME 终端，按原生数量框、计算、确认三个阶段处理一次请求。 */
final class AeOrders {
    private record Terminal(ContainerMEMonitorable window,BlockPos3 pos,List<IAEStack<?>> entries) {}
    private record Shipment(BlockPos3 pos,WeakReference<Object> host,IAEStack<?> target,AeOrderPlan.Delivery counts) {}
    private record Submission(Shipment order,WeakReference<Container> confirmation) {}
    private static final Map<String,Submission> sent=new LinkedHashMap<>();
    private static AeOrders reviewed;
    private final int session=ClientWarmupManager.currentSessionGeneration();
    private final String quote=UUID.randomUUID().toString();
    private final Shipment order;
    private final Map<ItemKey,Integer> stock;
    private WeakReference<Container> window;
    private AeOrderPlan plan;
    private int started;
    private boolean calculating;

    private AeOrders(Terminal terminal,IAEStack<?> target,int amount,Map<ItemKey,Integer> stock,int started) {
        window=new WeakReference<>(terminal.window);
        order=new Shipment(terminal.pos,new WeakReference<>(terminal.window.getTarget()),target.copy(),
                new AeOrderPlan.Delivery(target.getStackSize(),amount));
        this.stock=stock;
        this.started=started;
    }

    static void cancel() { reviewed=null; }
    static void disconnect() { cancel(); sent.clear(); }
    static void windowChanged(Container current) {
        if (reviewed!=null && reviewed.window.get()!=current) cancel();
    }

    private static void access(Minecraft mc,BlockPos3 pos,boolean write) {
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var policy=StorageAccessConfig.get();
        if (pos==null || !policy.isStorageReadable(pos,feet) || write && !policy.isStorageWritable(pos,feet))
            throw new IllegalArgumentException("请检查 ME 终端的工作区、读写权限和专线设置");
    }

    private static Terminal terminal(Minecraft mc,boolean write) throws IllegalAccessException {
        if (!(mc.thePlayer.openContainer instanceof ContainerMEMonitorable open)
                || !(mc.currentScreen instanceof GuiMEMonitorable gui) || gui.inventorySlots!=open)
            throw new IllegalArgumentException("请打开 ME 终端");
        var pos=UnifiedStorageBridge.openedTerminal(mc,open,null);
        access(mc,pos,write);
        return new Terminal(open,pos,Ae2Repository.orderable(mc,open));
    }

    private static ItemKey item(IAEStack<?> stack) {
        if (stack instanceof IAEItemStack solid) return ItemKeyAdapter.fromStack(solid.getItemStack());
        if (stack instanceof IAEFluidStack fluid && fluid.getFluid()!=null) return ItemKey.fluid(fluid.getFluid().getName());
        return null;
    }

    private static String tag(IAEStack<?> stack) {
        var nbt=stack instanceof IAEItemStack solid?solid.getItemStack().getTagCompound():
                stack instanceof IAEFluidStack fluid?fluid.getFluidStack().tag:null;
        return nbt==null?"":nbt.toString();
    }

    // 终端按注册名和实际 meta 查找。物品键上的工具、种子等标签单独由 nbt 核对。
    private static String goods(ItemKey key) {
        if (key.isFluid()) return BrowserRecipes.get().goods(key);
        int suffix=key.registryId.indexOf('#');
        return "i:"+(suffix<0?key.registryId:key.registryId.substring(0,suffix))+":"+key.meta;
    }

    private static String stock(Terminal terminal,JsonObject args) {
        var filter=getString(args,"query","").toLowerCase(Locale.ROOT);
        boolean detail=getBool(args,"detail",false);
        var rows=new ArrayList<JsonObject>();
        for (var stack:terminal.entries) {
            if (args.has("craftable") && args.get("craftable").getAsBoolean()!=stack.isCraftable()) continue;
            var key=item(stack);
            if (key==null) continue;
            var goods=goods(key);
            if (!(key.displayName+" "+key.registryId+" "+goods).toLowerCase(Locale.ROOT).contains(filter)) continue;
            var info=row("goods",goods,"name",key.displayName,"stored",stack.getStackSize(),"craftable",stack.isCraftable());
            var tag=tag(stack);
            if (!tag.isEmpty()) {
                if (detail) info.addProperty("nbt",tag);
                else info.addProperty("tagged",true);
            }
            rows.add(info);
        }
        return page(args,rows,row("pos",terminal.pos));
    }

    static String start(Minecraft mc,String id,JsonObject args,TaskReceipts tasks) {
        var result=row("ok",true,"action","ae_quote","goods",args.get("goods"),"requested",args.get("count"));
        try {
            if (mc.thePlayer.isDead || mc.thePlayer.getHealth()<=0) throw new IllegalArgumentException("请先重生");
            var terminal=terminal(mc,true);
            var goods=args.get("goods").getAsString();
            var tag=getString(args,"nbt","");
            var stock=new LinkedHashMap<ItemKey,Integer>();
            IAEStack<?> target=null;
            for (var stack:terminal.entries) {
                var key=item(stack);
                if (key==null) continue;
                if (stack.getStackSize()>0) stock.merge(key,(int)Math.min(Integer.MAX_VALUE,stack.getStackSize()),
                        (a,b)->(int)Math.min(Integer.MAX_VALUE,(long)a+b));
                if (!stack.isCraftable() || !goods.equals(goods(key)) || !tag.equals(tag(stack))) continue;
                if (target!=null) throw new IllegalArgumentException("此 ID 对应多个样板，无法唯一确定物品");
                target=stack;
            }
            if (target==null) throw new IllegalArgumentException("未找到匹配的可合成项，请查 ae_stock 的 goods 和 NBT");
            var request=new AeOrders(terminal,target,args.get("count").getAsInt(),stock,mc.thePlayer.ticksExisted);
            cancel();
            terminal.window.setTargetStack(request.order.target.copy());
            if (!request.order.target.equals(terminal.window.getTargetStack())) throw new IllegalArgumentException("ME 目标未同步");
            NetworkHandler.instance.sendToServer(new PacketMonitorableAction(MonitorableAction.AUTO_CRAFT,-1));
            DeviceWindow.expect(terminal.window,ContainerCraftAmount.class);
            return tasks.begin(id,"ae_quote",args,request,result).toString();
        } catch (IllegalAccessException | RuntimeException | LinkageError failure) {
            return tasks.begin(id,"ae_quote",args,null,TaskReceipts.error("ae_quote",explain(failure))).toString();
        }
    }

    private static String explain(Throwable failure) {
        return failure instanceof IllegalArgumentException && failure.getMessage()!=null?failure.getMessage():
                "AE 终端状态未核实，请检查当前窗口和网络";
    }

    private static Object field(Object source,String name) throws IllegalAccessException {
        var field=GtMachineInspector.ReflectionCache.findField(source.getClass(),name);
        if (field==null) throw new IllegalAccessException(name);
        return field.get(source);
    }

    private void check(Minecraft mc) {
        if (session!=ClientWarmupManager.currentSessionGeneration() || mc.thePlayer.inventory.getItemStack()!=null
                || mc.thePlayer.isDead || mc.thePlayer.getHealth()<=0 || order.host.get()==null)
            throw new IllegalArgumentException("连接、玩家或终端已变化");
        access(mc,order.pos,true);
    }

    void observe(Minecraft mc,TaskReceipts tasks) {
        try {
            check(mc);
            if (mc.thePlayer.ticksExisted-started>1200) throw new IllegalArgumentException("等待 AE 计算超时，未提交");
            var open=mc.thePlayer.openContainer;
            if (open==window.get() && !(open instanceof ContainerCraftConfirm)) return;
            if (!calculating && open instanceof ContainerCraftAmount amount && amount.getTarget()==order.host.get()
                    && mc.currentScreen instanceof GuiCraftAmount gui && gui.inventorySlots==open) {
                var slot=(VirtualMESlotSingle)field(gui,"slot");
                if (slot==null || slot.getAEStack()==null) return;
                if (!order.target.equals(slot.getAEStack())) throw new IllegalArgumentException("数量窗口物品已变化");
                NetworkHandler.instance.sendToServer(new PacketCraftRequest(order.counts.requested(),false,false,CraftingMode.STANDARD,false));
                DeviceWindow.expect(open,ContainerCraftConfirm.class);
                window=new WeakReference<>(open);
                calculating=true;
                started=mc.thePlayer.ticksExisted;
                tasks.update("running","等待 AE 返回用料","");
                return;
            }
            if (!calculating) throw new IllegalArgumentException("数量窗口已关闭或被接管");
            if (!(window.get() instanceof ContainerCraftConfirm)) window=new WeakReference<>(open);
            var gui=confirm(mc);
            var view=read(gui);
            // 计算树、用料和 CPU 状态由不同的包发送。等到相邻 tick 的用料一致。
            if (view==null || !view.equals(plan)) { plan=view; return; }
            var c=(ContainerCraftConfirm)open;
            var cpu=c.cpuTable.getSelectedCPU();
            if (!view.simulation() && !c.hasNoCPU() && cpu!=null && c.cpuMatches(cpu)
                    && (!(field(gui,"start") instanceof GuiButton button) || !button.enabled)) return;
            var receipt=tasks.current();
            receipt.addProperty("quote",quote);
            receipt.addProperty("before",order.counts.before());
            addSummary(mc,gui,receipt);
            reviewed=this;
            tasks.finish(this,true,-1,"仅完成 AE 计算，未提交");
        } catch (IllegalAccessException | RuntimeException | LinkageError failure) {
            tasks.finish(this,false,-1,explain(failure));
        }
    }

    private GuiCraftConfirm confirm(Minecraft mc) {
        if (!(mc.currentScreen instanceof GuiCraftConfirm gui) || gui.inventorySlots!=window.get()
                || !(mc.thePlayer.openContainer instanceof ContainerCraftConfirm c) || c!=gui.inventorySlots
                || c.getTarget()!=order.host.get() || c.isAutoStart() || c.isAutoStartAndFollow())
            throw new IllegalArgumentException("AE 确认窗口已关闭或发生变化");
        if (c.getErrorMessage()!=null && !c.getErrorMessage().isBlank()) throw new IllegalArgumentException(c.getErrorMessage());
        return gui;
    }

    private static long quantity(IItemList<IAEStack<?>> list,IAEStack<?> stack) {
        var found=list.findPrecise(stack);
        return found==null?0:found.getStackSize();
    }

    @SuppressWarnings("unchecked")
    private AeOrderPlan read(GuiCraftConfirm gui) throws IllegalAccessException {
        var c=(ContainerCraftConfirm)gui.inventorySlots;
        var tree=(CraftingJobV2<?>)field(gui,"jobTree");
        if (tree==null || tree.getOutput()==null) return null;
        if (!order.target.equals(tree.getOutput()) || order.counts.requested()!=tree.getOutput().getStackSize())
            throw new IllegalArgumentException("AE 返回的物品或数量不一致");
        var storage=(IItemList<IAEStack<?>>)field(gui,"storage");
        var pending=(IItemList<IAEStack<?>>)field(gui,"pending");
        var missing=(IItemList<IAEStack<?>>)field(gui,"missing");
        var lines=new ArrayList<AeOrderPlan.Line>();
        for (var stack:(List<IAEStack<?>>)field(gui,"visual")) {
            var key=item(stack);
            if (key==null) throw new IllegalArgumentException("AE 用料含未识别的物品");
            lines.add(new AeOrderPlan.Line(key,tag(stack),quantity(storage,stack),quantity(pending,stack),quantity(missing,stack)));
        }
        var result=new AeOrderPlan(lines,c.bytesUsed,c.isSimulation());
        return result.synchronizedResult(order.counts.requested(),quantity(pending,order.target))?result:null;
    }

    private String addSummary(Minecraft mc,GuiCraftConfirm gui,JsonObject out) throws IllegalAccessException {
        var c=(ContainerCraftConfirm)gui.inventorySlots;
        // 背包里的现货也可满足预留，但 AE 下单只能扣除终端里的材料。
        var all=new LinkedHashMap<>(stock);
        for (var entry:StationRegistry.get().collectPlayerInventoryStock(mc.thePlayer).entrySet())
            ItemKey.mergeStock(all,entry.getKey(),entry.getValue());
        var usable=AeOrderPlan.usableInNetwork(stock,MaterialReserves.get().available(mc,all));
        var blocked=plan.blocked(usable);
        if (blocked.isEmpty() && c.hasNoCPU()) blocked="没有可用的合成 CPU";
        if (blocked.isEmpty() && (!(field(gui,"start") instanceof GuiButton start) || !start.enabled || !start.visible))
            blocked="等待 AE 允许启动";
        out.addProperty("bytes",plan.bytes());
        out.addProperty("cpu",c.getSelectedCpu());
        out.addProperty("ready",blocked.isEmpty());
        if (!blocked.isEmpty()) out.addProperty("blocked",blocked);
        return blocked;
    }

    static String execute(Minecraft mc,String name,JsonObject args) {
        try {
            if (name.equals("ae_stock")) return stock(terminal(mc,false),args);
            var id=args.get("quote").getAsString();
            if (name.equals("ae_delivery")) return delivery(mc,id);
            if (reviewed==null || !reviewed.quote.equals(id)) return errJson("计算结果已失效、已提交或已取消");
            return reviewed.review(mc,args,name.equals("ae_submit"));
        } catch (IllegalAccessException | RuntimeException | LinkageError failure) {
            return errJson(explain(failure));
        }
    }

    private String review(Minecraft mc,JsonObject args,boolean submit) throws IllegalAccessException {
        check(mc);
        var gui=confirm(mc);
        var current=read(gui);
        if (current==null || !plan.equals(current)) return errJson("计算结果已变化，请重新核对用料");
        var summary=row("quote",quote,"requested",order.counts.requested());
        String blocked=addSummary(mc,gui,summary);
        if (!submit) return page(args,plan.lines().stream().map(l->row("goods",goods(l.item()),
                "name",l.item().displayName,"take",l.take(),"craft",l.craft(),"missing",l.missing(),"tagged",!l.nbt().isEmpty())).toList(),summary);
        if (!blocked.isEmpty()) return errJson(blocked);
        if (TaskManager.get().terminalBusy()) return errJson("已有其他任务");
        try {
            var packet=new PacketValueConfig("Terminal.Start","Start");
            // 先消耗核对号。发送期间丢连接也不能重复启动 CPU。
            reviewed=null;
            sent.put(quote,new Submission(order,window));
            if (sent.size()>256) sent.remove(sent.keySet().iterator().next());
            NetworkHandler.instance.sendToServer(packet);
            DeviceWindow.expect(gui.inventorySlots,ContainerMEMonitorable.class);
            return ok("sent",true,"quote",quote,"requested",order.counts.requested(),"next","ae_delivery");
        } catch (IOException | RuntimeException | LinkageError failure) {
            return row("ok",false,"phase","unknown","quote",quote,"next","先查 ae_delivery 和 CPU，不要重复下单").toString();
        }
    }

    private static String delivery(Minecraft mc,String id) throws IllegalAccessException {
        var submission=sent.get(id);
        if (submission==null) return errJson("本次连接没有此 AE 下单记录");
        if (submission.confirmation.get()==mc.thePlayer.openContainer)
            return ok("pending",true,"next","等待 AE 返回原终端");
        var s=submission.order;
        var open=mc.thePlayer.openContainer;
        if (!(open instanceof ContainerMEMonitorable monitor) || monitor.getTarget()!=s.host.get()
                || !(mc.currentScreen instanceof GuiMEMonitorable gui) || gui.inventorySlots!=open
                || !s.pos.equals(UnifiedStorageBridge.openedTerminal(mc,open,null))) return errJson("请回到原 ME 终端");
        access(mc,s.pos,false);
        // 确认页切回终端时，窗口、供电标记和仓库内容分包到达。旧库存不能用于验收。
        var snapshot=UnifiedStorageBridge.readAe2Snapshot(mc,open);
        if (!snapshot.available()) return ok("pending",true,"state",snapshot.status(),"next","等待 ME 终端同步和供电");
        for (var stack:Ae2Repository.orderable(mc,monitor)) if (s.target.equals(stack)) {
            long now=stack.getStackSize();
            return ok("quote",id,"before",s.counts.before(),"stored",now,"delta",s.counts.delta(now),
                    "requested",s.counts.requested(),"reached",s.counts.reached(now));
        }
        return ok("pending",true,"next","等待同一物品同步，检查终端筛选和样板");
    }
}
