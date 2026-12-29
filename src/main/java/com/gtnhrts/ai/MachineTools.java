package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.client.lifecycle.ClientWarmupManager;
import com.gtnhrts.building.projection.BlueprintSetup;
import net.minecraftforge.common.util.ForgeDirection;
import com.gtnhrts.compat.GtnhPlannerCompat;
import com.gtnhrts.compat.PlannerDraft;
import com.gtnhrts.production.lines.ProductionLineStore;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.actions.ConfigureMachines;
import com.gtnhrts.production.execution.actions.ControllerProbe;
import com.gtnhrts.production.execution.MachinePorts;
import com.gtnhrts.production.execution.TrialBatch;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.MaterialReserves;
import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import com.gtnhrts.production.execution.actions.MachineVisitAction;
import com.gtnhrts.world.*;
import com.gtnhrts.world.MachineSurvey.Change;
import com.gtnhrts.world.MachineSurvey.Settings;
import net.minecraft.client.Minecraft;

import java.util.*;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

final class MachineTools {
    private record Preview(int world,String id,List<Change> changes) {}
    private static Preview pending;
    private MachineTools() {}

    static String execute(Minecraft mc,String name,JsonObject a) {
        if (name.equals("planner_requirements")) return planner(mc,a);
        if (name.equals("machine_list")) return machines(mc,a);
        if (name.equals("steam_ore")) return steam(mc,getInt(a,"radius",32));
        if (name.equals("machine_status") || name.equals("probe_controller")) {
            var p=SceneTools.target(mc,a);
            var registry=StationRegistry.get();
            registry.scanAroundPlayer();
            var machine=registry.discoveredAt(p);
            if (name.equals("probe_controller"))
                return startOperation("核对结构",new ControllerProbe(mc,machine));
            return ok("device",device(mc,p,machine));
        }
        if (name.equals("configure_machines")) {
            if (pending==null || pending.world!=ClientWarmupManager.currentSessionGeneration()
                    || !pending.id.equals(a.get("preview").getAsString())) return errJson("请按当前设置重新核对配置差异");
            var op = new ConfigureMachines(pending.changes);
            pending=null;
            return startOperation("修改并复查机器",op);
        }
        // 新放置的设备可能还没有进入周期扫描的工位表。
        StationRegistry.get().scanAroundPlayer();
        boolean collect = name.equals("collect_output");
        var route = new ArrayList<WorldStation>();
        var seen = new HashSet<BlockPos3>();
        for (var point : array(a,"positions")) {
            var pos = AgentPlan.position(point);
            var s = StationRegistry.get().getStationAt(pos);
            if (!seen.add(pos) || s==null || !MachineVisitAction.allowed(mc,s,!name.equals("machine_visit")))
                return errJson("工位重复、未加载、专用或不可操作 "+pos);
            route.add(s);
        }
        if (name.equals("machine_diff")) return diff(mc,a,route);
        return collect ? startOperation("收取机器出料",new MachineVisitAction(route,key(a),a.get("count").getAsInt()))
                : startOperation("巡查机器",new MachineVisitAction(route));
    }

    static JsonObject coverSettings(net.minecraft.nbt.NBTTagCompound config) {
        if (config==null || config.hasNoTags()) return null;
        var fields=new JsonObject();
        for (String k:List.of("filter","fluid","direction","mode","condition","block","item"))
            if (config.hasKey(k)) fields.addProperty(k,config.getString(k));
        for (String k:List.of("tick","meta","internal","external"))
            if (config.hasKey(k)) fields.addProperty(k,config.getInteger(k));
        for (String k:List.of("safe","export"))
            if (config.hasKey(k)) fields.addProperty(k,config.getBoolean(k));
        return fields;
    }

    private static JsonObject settings(Settings settings) {
        if (settings==null) return null;
        var cfg = settings.setup();
        return row("front",settings.front(),"circuit",cfg.circuit,"output",cfg.outputFacing,"autoItems",cfg.items,
                "autoFluids",cfg.fluids,"working",cfg.working,"muffled",cfg.muffled,"sides",cfg.sides,
                "disabledInputs",cfg.disabledInputs,"covers",cfg.covers.stream().map(c -> row("side",c.side,
                        "item",c.key,"configuration",coverSettings(c.config))).toList());
    }

    private static String planner(Minecraft mc,JsonObject a) {
        if (!GtnhPlannerCompat.isLoaded()) return errJson("请先安装 GTNH Planner");
        int index=getInt(a,"graphIndex",-1), radius=getInt(a,"radius",24);
        boolean preset=getBool(a,"polyethylene",false);
        if (preset && index>=0 || index>=GtnhPlannerCompat.listPlanNames().size()) return errJson("请选择一张现有图纸或聚乙烯样例");
        GtnhPlannerCompat.PlannerLineSnapshot plan;
        try {
            GtnhPlannerCompat.invalidateCache();
            plan=preset ? PlannerDraft.create("LV 聚乙烯",PlannerDraft.polyethylene()) : GtnhPlannerCompat.readProductionLine(index);
        } catch (ReflectiveOperationException | LinkageError e) {
            return errJson("无法读取图纸，请核对 Planner 机器和配方");
        }
        if (plan==null || plan.isEmpty() || index>=0 && index!=plan.graphIndex) return errJson("这张图纸没有可识别的工位");
        var registry=StationRegistry.get();
        registry.scanAroundPlayer();
        var start=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var available=registry.getWorkspaceDevices(start).stream()
                .filter(s -> s.type==StationType.GT_SINGLEBLOCK || s.type==StationType.GT_MULTIBLOCK)
                .filter(s -> s.pos.distSq(start)<=radius*radius && StorageAccessConfig.get().isPublicStationPermitted(s,start)
                        && ProductionLineStore.get().machineLine(s.pos)==null
                        && StationRegistry.loadedStorageChunk(mc.theWorld,s.pos.x,s.pos.y,s.pos.z)!=null)
                .filter(s -> {
                    var te=mc.theWorld.getTileEntity(s.pos.x,s.pos.y,s.pos.z);
                    return te instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt && gt.getMetaTileID()==s.metaTileId
                            && !GtMachineInspector.isMachineActive(te);
                }).sorted(Comparator.comparingDouble(s -> s.pos.distSq(start))).toList();
        var used=new HashSet<BlockPos3>();
        var capacity=new ArrayList<JsonObject>();
        for (var m:plan.layout) {
            if (m.itemKey==null || !"gregtech:gt.blockmachines".equals(m.itemKey.registryId))
                return errJson("请先单独核实非 GT 工位 "+m.displayName);
            var reuse=new ArrayList<BlockPos3>();
            var visit=new ArrayList<BlockPos3>();
            for (var s:available) {
                if (reuse.size()==m.requiredCount) break;
                if (s.metaTileId!=m.itemKey.meta || used.contains(s.pos)) continue;
                var reading=MachineSurvey.last(s);
                if (m.circuitNumber>0 && (reading==null || reading.settings()==null)) {
                    if (MachineVisitAction.allowed(mc,s,false)) visit.add(s.pos);
                    continue;
                }
                if (reading!=null && reading.settings()!=null) {
                    var cfg=reading.settings().setup();
                    if (Boolean.FALSE.equals(cfg.working) || m.circuitNumber>0 && cfg.circuit!=m.circuitNumber) continue;
                }
                used.add(s.pos);
                reuse.add(s.pos);
            }
            capacity.add(row("machine",m.displayName,"tier",m.tier,"model",m.itemKey.meta,"circuit",m.circuitNumber,
                    "required",m.requiredCount,"add",m.requiredCount-reuse.size(),"reuse",reuse,
                    "visit",reuse.size()<m.requiredCount?visit:List.of(),"layoutX",m.layoutX,"layoutY",m.layoutY));
        }
        return ok("graphIndex",plan.graphIndex,"graph",plan.planName,"capacity",capacity,"origin",start,"radius",radius);
    }

    private static JsonObject device(Minecraft mc,BlockPos3 p,WorldStation s) {
        var world=mc.theWorld;
        var tile=world.getTileEntity(p.x,p.y,p.z);
        if (tile==null || tile.isInvalid() || s==null || !(tile instanceof IGregTechTileEntity gt)
                || s.metaTileId!=gt.getMetaTileID() || s.inspectionFailed()
                || s.type!=StationType.GT_SINGLEBLOCK && s.type!=StationType.GT_MULTIBLOCK)
            return row("pos",p,"discovered",tile!=null,"readable",false,"controllable",false,"next","observe");
        boolean multi=s.type==StationType.GT_MULTIBLOCK;
        boolean readable=multi?ControllerProbe.allowed(mc,s):MachineVisitAction.allowed(mc,s,false);
        var ports=MachinePorts.inspect(world,s);
        var trial=TrialBatch.receipt();
        Boolean formed=multi?GtMachineInspector.confirmedStructure(world,p,System.nanoTime()-5_000_000_000L):null;
        boolean control=readable && ports.connected() && StorageAccessConfig.get().canOperateDirectly(s)
                && ProductionLineStore.get().machineLine(p)==null;
        var access=StorageAccessConfig.get().stationAccess(s,InputOverrideHandler.getPlayerFeet(mc.thePlayer));
        String next=!readable?(access==StorageAccessConfig.Access.NOT_LISTED?"请玩家确认该机器可公用并加入机器白名单":"检查工作区和机器权限"):!control?"核对仓室和专用产线":
                multi && formed==null?"probe_controller":Boolean.FALSE.equals(formed)?"check_structure":
                gt.isActive()?"等待当前批次":s.isUnderpowered()?"检查供能":multi?"trial_batch":"machine_visit";
        var result=row("pos",p,"ref",SiteMap.remember(mc,p),"name",s.displayName,"map",s.machineId,"meta",s.metaTileId,"tier",s.tier,
                "discovered",true,"access",access,"readable",readable,"controllable",control,"formed",formed,"active",gt.isActive(),
                "lastTrialVerified",trial!=null && p.equals(trial.position())?trial.verified():null,
                "circuit",s.configuredCircuit,"outputSlots",s.getItemOutputSlots(),"underpowered",s.isUnderpowered()?true:null,
                "inputBuses",s.inputBuses,"outputBuses",s.outputBuses,"inputHatches",s.inputHatches,"outputHatches",s.outputHatches,
                "ports",ports,"next",next);
        facing(result,gt);
        var view=MachineSurvey.last(s);
        if (view!=null && readable) result.add("lastReading",row("ageSeconds",Math.max(0,Minecraft.getSystemTime()-view.time())/1000,
                "running",view.running(),"inputs",items(view.inputs()),"outputs",items(view.outputs()),"tanks",view.tanks(),"settings",settings(view.settings())));
        return result;
    }

    private static void facing(JsonObject data,IGregTechTileEntity gt) {
        if (gt.getMetaTileEntity() instanceof MTEBasicMachine machine) {
            var main=machine.mMainFacing;
            if (main!=null && main!=ForgeDirection.UNKNOWN) data.addProperty("front",main.name());
            data.addProperty("outputFacing",gt.getFrontFacing().name());
            if (main!=null && main!=ForgeDirection.UNKNOWN && machine.isEnetInput()) {
                var faces=new ArrayList<String>();
                for (ForgeDirection side:ForgeDirection.VALID_DIRECTIONS)
                    if (machine.isInputFacing(side)) faces.add(side.name());
                WorkshopTools.add(data,"euInputFaces",faces);
            }
            if (machine.isStuttering()) data.addProperty("stuttering",true);
            if (gt.getMaxProgress()>0)
                WorkshopTools.add(data,"lastProgress",row("ticks",gt.getProgress(),"total",gt.getMaxProgress()));
        } else data.addProperty("front",gt.getFrontFacing().name());
    }

    static String steamRole(String type) {
        return switch(type) {
            case "MTESteamMacerator" -> "macerate";
            case "MTESteamWasher" -> "wash";
            case "MTESteamCentrifuge" -> "centrifuge";
            case "MTESteamForgeHammer" -> "hammer";
            case "MTESteamFurnaceMulti" -> "smelt";
            case "MTESteamWaterPump" -> "water";
            default -> "";
        };
    }

    private static String steam(Minecraft mc,int radius) {
        var registry=StationRegistry.get();
        registry.scanAroundPlayer();
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var stock=registry.collectAvailableStock(mc.thePlayer);
        var available=MaterialReserves.get().available(mc,stock);
        var seen=new LinkedHashMap<Integer,List<JsonObject>>();
        for (Object raw:mc.theWorld.loadedTileEntityList) {
            if (!(raw instanceof net.minecraft.tileentity.TileEntity te) || !(te instanceof IGregTechTileEntity gt)
                    || te.isInvalid() || gt.getMetaTileEntity()==null || steamRole(gt.getMetaTileEntity().getClass().getSimpleName()).isEmpty()) continue;
            var p=new BlockPos3(te.xCoord,te.yCoord,te.zCoord);
            if (p.distSq(feet)<=radius*radius)
                seen.computeIfAbsent((int)gt.getMetaTileID(),ignored->new ArrayList<>()).add(device(mc,p,registry.discoveredAt(p)));
        }
        var models=new ArrayList<JsonObject>();
        for (int i=1;i<GregTechAPI.METATILEENTITIES.length;i++) {
            var machine=GregTechAPI.METATILEENTITIES[i];
            if (machine==null) continue;
            String role=steamRole(machine.getClass().getSimpleName());
            if (role.isEmpty()) continue;
            var item=ItemKey.of("gregtech:gt.blockmachines",i);
            models.add(row("role",role,"model",i,"name",machine.getLocalName(),"available",available.getOrDefault(item,0),
                    "existing",seen.getOrDefault(i,List.of())));
        }
        var power=registry.getLastPowerBudget();
        return ok("models",models,"power",power==null?null:power.formatSummary(),
                "rawOresProtected",MaterialReserves.get().protectsOres());
    }

    private static String machines(Minecraft mc,JsonObject a) {
        var registry = StationRegistry.get();
        registry.scanAroundPlayer();
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var query = getString(a,"query","").toLowerCase(Locale.ROOT);
        boolean detail=getBool(a,"detail",false);
        int radius=getInt(a,"radius",0);
        var list = registry.getWorkspaceDevices(feet).stream()
                .filter(s -> s.type!=StationType.STORAGE && s.type!=StationType.WATER_SOURCE)
                .filter(s -> radius==0 || s.pos.distSq(feet)<=radius*radius).filter(s ->
                (s.displayName+" "+s.machineId).toLowerCase(Locale.ROOT).contains(query))
                .sorted(Comparator.comparingDouble(s -> s.pos.distSq(feet))).toList();
        int offset = getInt(a,"offset",0), limit = getInt(a,"limit",16);
        var rows = new ArrayList<JsonObject>();
        var world = mc.theWorld;
        for (var s : list.stream().skip(offset).limit(limit).toList()) {
            var p = s.pos;
            boolean loaded = StationRegistry.loadedStorageChunk(world,p.x,p.y,p.z)!=null;
            var te = loaded ? world.getTileEntity(p.x,p.y,p.z) : null;
            boolean multi=s.type==StationType.GT_MULTIBLOCK;
            boolean readable=multi?ControllerProbe.allowed(mc,s):MachineVisitAction.allowed(mc,s,false);
            var r = detail && readable ? MachineSurvey.last(s) : null;
            var data = row("pos",p,"ref",te==null?null:SiteMap.remember(mc,p),"name",s.displayName,"machine",s.machineId,"tier",s.tier,"meta",s.metaTileId,
                    "loaded",loaded,"readable",readable,"public",multi?readable && ProductionLineStore.get().machineLine(s.pos)==null:MachineVisitAction.allowed(mc,s,true),
                    "access",StorageAccessConfig.get().stationAccess(s,feet),
                    "active",te==null?null:GtMachineInspector.isMachineActive(te));
            if (detail) {
                if (te instanceof IGregTechTileEntity gt) facing(data,gt);
                WorkshopTools.add(data,"redstone",loaded?world.isBlockIndirectlyGettingPowered(p.x,p.y,p.z):null,
                        "canRestore",MachineSurvey.undo(s)!=null,"inputBuses",s.inputBuses,"outputBuses",s.outputBuses,
                        "inputHatches",s.inputHatches,"outputHatches",s.outputHatches);
            }
            if (r!=null) data.add("lastReading",row("ageSeconds",Math.max(0,Minecraft.getSystemTime()-r.time())/1000,
                    "inputs",items(r.inputs()),"outputs",items(r.outputs()),"tanks",r.tanks(),"settings",settings(r.settings())));
            if (te instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt && (s.isBronzeSteam() || s.isHighPressureSteam())) {
                var face = gt.getFrontFacing();
                var vent = p.offset(face.offsetX,face.offsetY,face.offsetZ);
                data.add("vent",row("pos",vent,"face",face,"blocked",gt.getCoverAtSide(face).isValid()
                        || world.getBlock(vent.x,vent.y,vent.z).getCollisionBoundingBoxFromPool(world,vent.x,vent.y,vent.z)!=null));
            }
            rows.add(data);
        }
        var budget = registry.getLastPowerBudget();
        return ok("total",list.size(),"rows",rows,"nextOffset",offset+limit<list.size()?offset+limit:null,
                "power",detail && budget!=null?budget.formatSummary():null);
    }

    private static Settings edited(Settings settings,JsonObject args) {
        if (args.has("circuit")) settings=MachineSurvey.withCircuit(settings,args.get("circuit").getAsInt());
        var old=settings.setup();
        var face=old.outputFacing;
        if (args.has("output")) {
            face=ForgeDirection.valueOf(args.get("output").getAsString().toUpperCase(Locale.ROOT));
            if (face==ForgeDirection.UNKNOWN || face==settings.front()) throw new IllegalArgumentException("输出面须与正面分开");
        }
        if (old.outputFacing==ForgeDirection.UNKNOWN && (args.has("output") || args.has("autoItems") || args.has("autoFluids")))
            throw new IllegalArgumentException("该工位不支持设置输出");
        Boolean working=old.working;
        if (args.has("working")) {
            if (working==null) throw new IllegalArgumentException("未能核实工作开关");
            working=args.get("working").getAsBoolean();
        }
        var setup=new BlueprintSetup(old.circuit,getBool(args,"autoFluids",old.fluids),getBool(args,"autoItems",old.items),
                working,old.muffled,face,old.sides,old.covers,old.disabledInputs);
        return new Settings(settings.front(),setup);
    }

    private static String diff(Minecraft mc,JsonObject a,List<WorldStation> route) {
        pending = null;
        boolean restore = getBool(a,"restore",false);
        boolean edit=List.of("circuit","working","autoItems","autoFluids","output").stream().anyMatch(a::has);
        if ((restore?1:0)+(a.has("source")?1:0)+(edit?1:0)!=1)
            return errJson("请选择复制来源、恢复上次配置或直接指定设置");
        MachineSurvey.Reading source = null;
        if (a.has("source")) {
            var s = StationRegistry.get().getStationAt(AgentPlan.position(a.getAsJsonObject("source")));
            if (s==null || !MachineVisitAction.allowed(mc,s,false) || (source=MachineSurvey.last(s))==null || source.settings()==null)
                return errJson("请先巡查来源工位");
        }
        var rows = new ArrayList<JsonObject>();
        var changes = new ArrayList<Change>();
        boolean safe = true;
        for (var s : route) {
            var r = MachineSurvey.last(s);
            if (r==null || r.settings()==null) return errJson("请先巡查机器并核实它支持复制配置 "+s.pos);
            if (source!=null && source.meta()!=r.meta()) return errJson("只能向同型号机器复制配置 "+s.pos);
            var c = restore ? MachineSurvey.undo(s) : new Change(s,r.settings(),source!=null?source.settings():
                    edited(r.settings(),a));
            if (c==null) return errJson("没有该工位的备份 "+s.pos);
            if (!c.needed()) continue;
            String conflict = ConfigureMachines.conflict(c,r);
            var before = settings(c.before());
            var after = settings(c.after());
            var fields = new JsonObject();
            for (var entry : after.entrySet()) {
                var k = entry.getKey();
                if (!Objects.equals(before.get(k),entry.getValue()))
                    fields.add(k,row("from",before.get(k),"to",entry.getValue()));
            }
            rows.add(row("pos",s.pos,"changes",fields,"conflict",conflict));
            safe &= conflict.isEmpty();
            changes.add(c);
        }
        if (safe && !changes.isEmpty()) pending = new Preview(ClientWarmupManager.currentSessionGeneration(),
                UUID.randomUUID().toString(),List.copyOf(changes));
        return ok("machines",rows,"preview",pending==null?null:pending.id);
    }
}
