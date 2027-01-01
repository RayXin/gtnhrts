package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhrts.building.projection.BuildReview;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.interaction.window.HeadlessContainerHelper;
import com.gtnhrts.production.execution.JobRecoveryManager;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.TaskReport;
import com.gtnhrts.production.execution.TrialBatch;
import com.gtnhrts.production.execution.actions.DirectFetchAction;
import com.gtnhrts.production.execution.actions.DropPickup;
import com.gtnhrts.production.execution.actions.MoveStackAction;
import com.gtnhrts.production.execution.actions.ControllerProbe;
import com.gtnhrts.production.execution.actions.OvenCookAction;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.MachineVisitAction;
import com.gtnhrts.production.execution.actions.StorageDepositAction;
import com.gtnhrts.interaction.click.ClickReceipts;
import com.gtnhrts.production.recipe.ProductionQueue;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.execution.HotItemSafetyHelper;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.actions.TransferAction;
import com.gtnhrts.client.lifecycle.ClientWarmupManager;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.Set;

import static com.gtnhrts.ai.TaskReceipts.error;
import static com.gtnhrts.ai.WorkshopTools.row;

/** 取用已有动作的执行结果。HTTP 请求、回执和游戏 tick 均在同一客户端线程串行处理。 */
public final class Harness {
    private Harness() {}
    private static final TaskReceipts tasks = new TaskReceipts();
    private static final Object BUILD = new Object(), WALK = new Object();
    private static final Set<String> LAYOUTS = Set.of("preview_layout","plan_base","place_projection","place_block","plan_line");
    private static List<String> orders = List.of();

    public static boolean active() { return tasks.owner() != null; }
    public static void stopped() {
        DeviceWindow.release();
        AeOrders.cancel();
        tasks.interrupt("stopped","任务已停止");
    }
    public static void disconnected() {
        DeviceWindow.release();
        AeOrders.disconnect();
        tasks.interrupt("disconnected","连接已断开，请重新检查库存和机器");
    }

    /** 玩家在原生设备窗口内操作时，保留当前窗口，撤销待执行的交互。 */
    public static void manualWindowInput() {
        DeviceWindow.release();
        AeOrders.cancel();
        if (tasks.owner() instanceof AeOrders || tasks.owner() instanceof DeviceWindow) {
            tasks.interrupt("player","玩家已接手设备窗口");
        } else if (tasks.name().equals("tc4_solve_research")) {
            com.gtnhrts.features.thaumcraft.Tc4ResearchAutoController.get().cancelPackets();
            tasks.interrupt("player","玩家已接手研究台");
        }
    }

    static String call(Minecraft mc, JsonObject body) {
        try {
            for (var entry : body.entrySet()) {
                if (!Set.of("name","arguments","id","query","storeAt").contains(entry.getKey()))
                    throw new IllegalArgumentException(entry.getKey());
            }
            String id = body.has("id") ? AgentPlan.text(body,"id") : "";
            if (!id.isEmpty() && !id.matches("[a-zA-Z0-9_.:-]{1,96}")) throw new IllegalArgumentException("id");
            if (!body.has("name")) {
                if (body.has("query") || body.has("arguments") || body.has("storeAt")) throw new IllegalArgumentException("name");
                if (id.isEmpty() && inWorld(mc) && (mc.thePlayer.isDead || mc.thePlayer.getHealth()<=0
                        || mc.currentScreen instanceof net.minecraft.client.gui.GuiGameOver)) return summary(mc).toString();
                var result = id.isEmpty() ? tasks.current() : tasks.lookup(id,null,null);
                if (result != null) return result.toString();
                if (!id.isEmpty()) return error("unknown","没有此任务的回执，请核对现场").toString();
                if (!inWorld(mc)) return error("disconnected","未进入世界").toString();
                return summary(mc).toString();
            }
            String name = AgentPlan.text(body,"name");
            if (body.has("arguments") && !body.get("arguments").isJsonObject()) throw new IllegalArgumentException("arguments");
            var args = body.has("arguments") ? body.getAsJsonObject("arguments") : new JsonObject();
            boolean query = WorkshopSchema.query(name);
            if (body.has("query") && (!body.get("query").isJsonPrimitive() || !body.getAsJsonPrimitive("query").isBoolean()
                    || body.get("query").getAsBoolean() != query)) throw new IllegalArgumentException("query");
            if (!query && id.isEmpty()) throw new IllegalArgumentException("id");
            boolean deliver=body.has("storeAt");
            if (deliver && (!body.get("storeAt").isJsonObject() || !Set.of("trial_batch","finish_trial","resume_interrupted_job").contains(name)))
                throw new IllegalArgumentException("storeAt");
            var signature=deliver?row("arguments",args,"storeAt",body.get("storeAt")):args;
            if (!query) {
                var prior = tasks.lookup(id,name,signature);
                if (prior != null) return prior.toString();
            }
            if (!inWorld(mc)) return error("disconnected","未进入世界").toString();
            WorkshopSchema.validateCall(name,args);
            if (query) return AiToolExecutor.executeOnClientThread(name,args);
            var tm = TaskManager.get();
            boolean stop = name.equals("stop_all");
            boolean resume = name.equals("resume_interrupted_job");
            boolean rush = name.equals("rush_order") && tm.waitingOrder() != null;
            if (resume && tm.getActiveJob()!=null && tm.getActiveJob().isUserPaused())
                return error("player","已交给玩家，等待玩家核对后在游戏内继续").toString();
            boolean fieldControl=controlsField(name,args);
            if (!stop && !rush && !fieldControl && (active() || GoalRunner.active() || BuildReview.waiting() || BuildReview.building()
                    || tm.terminalBusy() && !(resume && tm.hasPausedOrSuspendedJob())))
                return error("busy","已有任务，先查 status").toString();
            if (!stop && (mc.isGamePaused() || ClickReceipts.live().unsettled() || mc.thePlayer.inventory.getItemStack()!=null
                    || !name.startsWith("pattern_") && !name.equals("tc4_solve_research") && !name.equals("ae_quote")
                       && !name.equals("ae_submit") && !name.equals("close_device") && HeadlessContainerHelper.isPlayerOwnedWindow(mc)))
                return error("player","等待玩家关闭窗口、放下物品或解除暂停").toString();
            if (name.equals("open_device") || name.equals("ae_quote")) {
                WorkshopSchema.validate(name,args);
                return name.equals("open_device")?DeviceWindow.start(mc,args,id,tasks):AeOrders.start(mc,id,args,tasks);
            }
            BlockPos3 box=null;
            if (deliver) {
                if (!resume) {
                    var product=OrderTools.deliveryProduct(name,args);
                    if (product!=null && !canStore(product))
                        return error("storage","该工序的产物无法按件入箱，请核对流体或容器").toString();
                }
                var at=body.getAsJsonObject("storeAt");
                WorkshopSchema.validate("store_output",row("task",id,"pos",at));
                box=AgentPlan.position(at);
                var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
                var policy=StorageAccessConfig.get();
                if (!(mc.theWorld.getTileEntity(box.x,box.y,box.z) instanceof net.minecraft.tileentity.TileEntityChest)
                        || !policy.isStorageReadable(box,feet) || !policy.isStorageWritable(box,feet))
                    return error("storage","请选择已加载且允许存取的箱子").toString();
            }
            int held=-1, due=0;
            if (resume && !tm.hasPausedOrSuspendedJob()) {
                var snap=JobRecoveryManager.get().load(mc);
                if (snap==null) return error("recovery","没有可恢复的订单").toString();
                for (var p:snap.inFlightMachines)
                    if (StationRegistry.loadedStorageChunk(mc.theWorld,p.x,p.y,p.z)==null)
                        return error("recovery","待回收的机器区块尚未加载 "+p).toString();
                held=JobRecoveryManager.countTargetInInventory(mc,snap.target);
                due=snap.computeRemaining(held);
                if (deliver && !canStore(snap.target))
                    return error("storage","请指定件数固定的物品入库").toString();
                if (due>0 && !snap.target.isFluid() && !HotItemSafetyHelper.canCarryProduct(mc.thePlayer,snap.target))
                    return error("protection","请穿戴防护装备后回收 "+snap.target.displayName).toString();
            } else if (resume && deliver) {
                return error("recovery","暂停中的作业请先核实背包，再继续").toString();
            }
            var result = new JsonParser().parse(AiToolExecutor.executeOnClientThread(name,args)).getAsJsonObject();

            if (!flag(result,"ok")) {
                if (!result.has("phase")) result.addProperty("phase","failed");
                return tasks.begin(id,name,signature,null,result).toString();
            }
            if (rush) {
                result.addProperty("phase","acknowledged");
                return tasks.begin(id,name,signature,null,result).toString();
            }
            if (stop) stopped();
            if (fieldControl) tasks.interrupt("stopped","已暂停或停止作业");
            Object owner = FieldTools.watch(mc,name);
            if (name.equals("walk_to")) owner = WALK;
            else if (LAYOUTS.contains(name) && (BuildReview.waiting() || BuildReview.building() || GoalRunner.active())) owner = BUILD;
            else if (GoalRunner.active()) owner = GoalRunner.current();
            else if (!stop && owner==null) owner = tm.harnessOwner();
            if (owner == null) {
                result.addProperty("phase", flag(result,"started") || flag(result,"sent") || flag(result,"pending")
                        ? "unverified" : "acknowledged");
                return tasks.begin(id,name,signature,null,result).toString();
            }
            orders = name.equals("produce_orders") ? ProductionQueue.get().getEntries().stream().map(e -> e.entryId).toList() : List.of();
            var receipt = tasks.begin(id,name,signature,owner,row("ok",true,"action",name));
            if (held>=0) WorkshopTools.add(receipt,"heldBefore",held,"due",due);
            if (box!=null) WorkshopTools.add(receipt,"storeAt",box,"session",ClientWarmupManager.currentSessionGeneration(),
                    "dimension",mc.thePlayer.dimension);
            if (name.equals("transfer") || name.equals("collect_output") || name.equals("move_stack")) receipt.add("requested",args.get("count"));
            if (owner instanceof DropPickup pickup) receipt.addProperty("requested",pickup.requested());
            if (result.has("count")) receipt.add("requested",result.get("count"));
            if (BuildReview.waiting() || GoalRunner.waiting()) confirmation();
            return receipt.toString();
        } catch (IllegalArgumentException e) {
            return error("invalid","请检查参数 "+e.getMessage()).toString();
        }
    }

    static boolean controlsField(String name,JsonObject args) {
        if (!(tasks.owner() instanceof FieldTools.Activity watch) || !watch.name.equals(name)) return false;
        String action=AiToolExecutor.getString(args,"action","");
        return action.equals("stop") || name.equals("crops_control") && action.equals("pause");
    }

    private static boolean inWorld(Minecraft mc) { return mc != null && mc.thePlayer != null && mc.theWorld != null; }
    private static boolean flag(JsonObject o,String key) { return o.has(key) && o.get(key).getAsBoolean(); }

    private static JsonObject summary(Minecraft mc) {
        if (mc.thePlayer.isDead || mc.thePlayer.getHealth()<=0 || mc.currentScreen instanceof net.minecraft.client.gui.GuiGameOver)
            return row("ok",true,"phase","needs_attention","needsRespawn",true,"next","先重生，再核实背包、墓碑和机器余料");
        var hazard=HotItemSafetyHelper.findAllUnprotectedHotItemsInInventory(mc);
        if (!hazard.isEmpty()) return row("ok",true,"phase","needs_attention","hazard",hazard,
                "health",mc.thePlayer.getHealth(),"next","立即存入安全箱或穿戴防护装备");
        var tm = TaskManager.get();
        if (GoalRunner.waiting() || BuildReview.waiting()) return row("ok",true,"phase","awaiting_player","next","/rts confirm 或 /rts cancel");
        if (mc.isGamePaused() || tm.getActiveJob()!=null && tm.getActiveJob().isUserPaused())
            return row("ok",true,"phase","paused","next","等待玩家继续");
        if (tm.terminalBusy() || GoalRunner.active() || BuildReview.building())
            return row("ok",true,"phase","running","detail",tm.getLastNotice());
        if (HeadlessContainerHelper.isPlayerOwnedWindow(mc) && DeviceWindow.owner(mc.thePlayer.openContainer)==null)
            return row("ok",true,"phase","awaiting_player","next","等待玩家关闭窗口");
        return row("ok",true,"phase","idle","recoverable",tm.hasRecoverableJob());
    }

    private static void confirmation() {
        tasks.update("awaiting_player",GoalRunner.waiting()?GoalRunner.pendingAction():BuildReview.prompt(),"/rts confirm 或 /rts cancel");
    }

    static void tick(Minecraft mc) {
        DeviceWindow.update(mc);
        if (inWorld(mc)) AeOrders.windowChanged(mc.thePlayer.openContainer);
        if (!active()) return;
        if (!inWorld(mc)) {
            if (mc == null || !TaskManager.get().travellingForSupplies()) disconnected();
            return;
        }
        var tm = TaskManager.get();
        if (BuildReview.waiting() || GoalRunner.waiting()) { confirmation(); return; }
        if (mc.isGamePaused() || tm.getActiveJob()!=null && tm.getActiveJob().isUserPaused()) {
            tasks.update("paused",tm.getLastNotice(),"等待玩家继续");
            return;
        }
        // 生产完成时队列还在收尾。下一刻由同一个任务执行入库，即使调用进程已退出也会继续。
        if (tasks.owner() instanceof BlockPos3 box) {
            var task=tasks.current();
            if (HeadlessContainerHelper.isPlayerOwnedWindow(mc)) {
                tasks.defer(box,"玩家已接管，产物尚未入库","核实背包和箱子");
                return;
            }
            try {
                tasks.transfer(startDelivery(mc,task,box));
                tasks.update("running","正在入库","");
            } catch (IllegalArgumentException e) {
                tasks.finish(box,false,task.get("received").getAsInt(),e.getMessage());
            }
            return;
        }
        if (tasks.owner() instanceof DeviceWindow opening) { opening.tick(mc,tasks); return; }
        if (tasks.owner() instanceof AeOrders quote) { quote.observe(mc,tasks); return; }
        if (tasks.owner() instanceof FieldTools.Activity watch) { watch.observe(mc,tasks); return; }
        if (tasks.owns(WALK)) {
            var nav = NavigationEngine.get();
            if (nav.getState()==NavigationEngine.State.ARRIVED) { tasks.finish(WALK,true,-1,"已到达"); return; }
            if (!nav.isBusy()) { tasks.finish(WALK,false,-1,nav.getLastFailureReason()); return; }
        } else if (tasks.owns(BUILD) ? !BuildReview.building() && !GoalRunner.active() && !tm.terminalBusy()
                : !tasks.owns(GoalRunner.current()) && !tasks.owns(tm.harnessOwner())) {
            tasks.interrupt("interrupted",tm.getLastNotice());
            return;
        }
        var report = tm.taskReport();
        if (report != null && (report.state()==TaskReport.State.WAITING || report.state()==TaskReport.State.PAUSED
                || report.state()==TaskReport.State.HELD)) {
            tasks.update("paused",report.reason(),report.advice());
        } else tasks.update("running",report != null && !report.stopped() ? report.step() : tm.getLastNotice(),"");
    }

    static void held(GoalRunner runner,int count) {
        if (tasks.owns(runner)) tasks.current().addProperty("held",count);
    }

    static void full(GoalRunner runner,int remaining) {
        if (!tasks.owns(runner)) return;
        tasks.current().addProperty("remaining",remaining);
        tasks.defer(runner,"已吃饱，已交还控制权","food_status 的 canEat 为 true 后用新任务号继续剩余份数");
    }

    static void tasting(GoalRunner runner,int eaten,int points) {
        if (!tasks.owns(runner)) return;
        tasks.current().addProperty("eaten",eaten);
        tasks.current().addProperty("pointsGained",points);
    }

    static void progress(Object owner, int count) {
        if (tasks.owns(owner)) tasks.current().addProperty("done",count);
    }

    public static void built(IExecutionStep trial) {
        if (!tasks.owns(BUILD)) return;
        if (trial == null) tasks.finish(BUILD,true,-1,"已核对建造结果");
        else tasks.transfer(trial);
    }

    static void goal(Object owner, boolean success, String message) {
        tasks.finish(owner,success,-1,message);
    }

    public static void step(IExecutionStep action, IExecutionStep.Status state) {
        if (!tasks.owns(action) || state == IExecutionStep.Status.RUNNING) return;
        if (action instanceof com.gtnhrts.features.mining.automation.MiningAction mine) {
            var report = MiningTools.report(mine);
            for (var entry : report.entrySet()) tasks.current().add(entry.getKey(),entry.getValue());
            if (mine.paused()) tasks.defer(mine,mine.getStatusText(),report.get("next").getAsString());
            else tasks.finish(mine,state == IExecutionStep.Status.DONE,mine.received(),mine.getStatusText());
            return;
        }
        int count = action instanceof DirectFetchAction f ? Math.toIntExact(f.received())
                : action instanceof DropPickup pickup ? pickup.received()
                : action instanceof MachineVisitAction v ? v.received()
                : action instanceof MoveStackAction m ? m.received()
                : action instanceof OvenCookAction o ? o.received()
                : action instanceof TransferAction t ? t.received() : -1;
        if (action instanceof MachineVisitAction visit && count<0) {
            progress(action,visit.visited());
            if (visit.withoutSettings()>0) tasks.current().addProperty("settingsUnavailable",visit.withoutSettings());
        }
        if (action instanceof StorageDepositAction d) tasks.current().addProperty("moves",d.getDepositedCount());
        if (action instanceof ControllerProbe probe)
            tasks.current().addProperty("formed",probe.formed());
        boolean done = state == IExecutionStep.Status.DONE;
        if (action instanceof TransferAction && tasks.current().has("storeAt")) {
            tasks.current().addProperty("stored",count);
            done=done && count==tasks.current().get("received").getAsInt();
            count=tasks.current().get("received").getAsInt();
        }
        if (count >= 0 && tasks.current().has("requested") && count < tasks.current().get("requested").getAsInt()) done = false;
        tasks.finish(action,done,count,state == IExecutionStep.Status.DONE ? action.getStatusText() : action.getFailureReason());
    }

    public static void indexed(Object index, int read, int skipped, String message) {
        if (!tasks.owns(index)) return;
        progress(index,read);
        tasks.current().addProperty("skipped",skipped);
        tasks.finish(index,skipped==0,-1,message);
    }

    static String store(Minecraft mc,JsonObject args) {
        var receipt=tasks.lookup(AgentPlan.text(args,"task"),null,null);
        if (receipt==null || !receipt.get("phase").getAsString().equals("completed"))
            return AiToolExecutor.errJson("请先核对已完成的生产回执");
        try {
            startDelivery(mc,receipt,SceneTools.target(mc,args));
            return WorkshopTools.ok("started",true,"count",receipt.get("received"));
        } catch (IllegalArgumentException failure) {
            return AiToolExecutor.errJson(failure.getMessage());
        }
    }

    private static TransferAction startDelivery(Minecraft mc,JsonObject receipt,BlockPos3 pos) {
        if (!receipt.has("product") || !receipt.has("received") || receipt.get("received").getAsInt()<=0
                || receipt.has("storeStarted")
                || receipt.get("session").getAsInt()!=ClientWarmupManager.currentSessionGeneration()
                || receipt.get("dimension").getAsInt()!=mc.thePlayer.dimension)
            throw new IllegalArgumentException("请核对同一世界中尚未入库的生产回执");
        var product=WorkshopTools.key(receipt.getAsJsonObject("product"));
        int n=receipt.get("received").getAsInt();
        String nbt="";
        if (product.registryId.contains("#fluid=")) {
            var cell=ItemKeyAdapter.toStack(product);
            if (cell==null || !product.equals(ItemKeyAdapter.fromStack(cell)))
                throw new IllegalArgumentException("请核实流体单元种类和容量");
            product=ItemKey.of(ItemKeyAdapter.getCachedRegistryId(cell.getItem()),cell.getItemDamage());
            if (cell.hasTagCompound()) nbt=cell.getTagCompound().toString();
        }
        var op=new TransferAction(mc,pos,product,nbt,n,true);
        if (!TaskManager.get().startOperation("产物入库",op)) throw new IllegalArgumentException("已有操作，请先核对状态");
        receipt.addProperty("storeStarted",true);
        return op;
    }

    private static boolean canStore(ItemKey key) {
        return !key.isFluid() && (!key.registryId.contains("#")
                || key.registryId.contains("#fluid=") && !ItemKeyAdapter.isVariableCapacityFluidCarrierKey(key));
    }

    public static void product(String id,ItemKey key, int dimension) {
        if (!tasks.owns(id)) return;
        var out=tasks.current();
        if (out.has("heldBefore")) {
            int now=JobRecoveryManager.countTargetInInventory(Minecraft.getMinecraft(),key);
            out.addProperty("heldAfter",now);
        }
        if (!canStore(key) ||
                !Set.of("start_craft","cast_ore","trial_batch","finish_trial","resume_interrupted_job").contains(tasks.name())) return;
        tasks.current().add("product",row("registryId",key.registryId,"meta",key.meta));
        tasks.current().addProperty("session",ClientWarmupManager.currentSessionGeneration());
        tasks.current().addProperty("dimension",dimension);
    }

    public static void order(String id, boolean ok, int count, String message, TrialBatch.Result trial) {
        if (!tasks.owns(id)) return;
        var receiptData=tasks.current();
        if (receiptData.has("heldBefore")) {
            count=tasks.recoveryReceived(count);
            if (ok && count<receiptData.get("due").getAsInt()) {
                ok=false;
                message="已核对订单进度，背包实收不足，请检查转存和余料";
            }
        }
        if (tasks.name().equals("trial_batch")) {
            // 试产回执已扣除本批投入的同种原料，并核对返还物。只用此订单的回执。
            ok = trial!=null && trial.verified();
            count = trial==null ? -1 : trial.delivered();
            var out=tasks.current();
            out.addProperty("verified",ok);
            if (trial!=null) {
                message=trial.message();
                WorkshopTools.add(out,"remaining",trial.remaining(),"position",trial.position(),"ticks",trial.ticks());
                String receipt=OrderTools.receiptToken(trial);
                if (receipt!=null) out.addProperty("receipt",receipt);
            }
        }
        if (count>=0 && tasks.current().has("requested") && count<tasks.current().get("requested").getAsInt()) ok=false;
        if (!orders.isEmpty() && ok) {
            int done = orders.indexOf(id)+1;
            progress(id,done);
            if (done>0 && done<orders.size()) {
                tasks.transfer(orders.get(done));
                return;
            }
        }
        if (ok && count>0 && tasks.current().has("storeAt")) {
            tasks.current().addProperty("received",count);
            tasks.transfer(AgentPlan.position(tasks.current().getAsJsonObject("storeAt")));
            tasks.update("running","已核实到货，准备入库","");
            return;
        }
        tasks.finish(id,ok,count,message);
    }
}
