package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.features.mining.MiningManager;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.JobRecoveryManager;
import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.execution.actions.StorageFetchAction;
import com.gtnhrts.production.recipe.*;
import com.gtnhrts.world.*;

import net.minecraft.client.Minecraft;

import java.util.*;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

final class LogisticsTools {
    private LogisticsTools() {}

    static String execute(Minecraft mc,String name,JsonObject a) {
        return switch(name) {
            case "recovery_check" -> recovery(mc);
            case "gather_to_stock" -> gather(mc,a);
            default -> supplies(mc,a);
        };
    }

    private static String supplies(Minecraft mc,JsonObject a) {
        var registry=StationRegistry.get();
        registry.scanAroundPlayer();
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var detector=MiningManager.get().detector();
        String query=getString(a,"query","");
        var veins=detector.current(mc.theWorld)?detector.visible().stream().filter(d -> query.isEmpty() || d.matches(query))
                .sorted(Comparator.comparingDouble(d -> d.top().distSq(feet))).limit(getInt(a,"limit",16))
                .map(d -> row("name",d.name(),"ores",d.materials(),"top",d.top(),"lowY",d.low(),"observed",d.blocks(),
                        "distance",Math.round(Math.sqrt(d.top().distSq(feet))))).toList():List.of();
        var inventory=mc.thePlayer.inventory;
        var bag=new ArrayList<JsonObject>();
        for (int i=0;i<inventory.getSizeInventory();i++) {
            var s=inventory.getStackInSlot(i);
            if (s==null) continue;
            var key=ItemKeyAdapter.fromStack(s);
            if (key==null) continue;
            bag.add(row("slot",i,"equipped",i>=36,"name",s.getDisplayName(),"registryId",key.registryId,
                    "meta",key.meta,"count",s.stackSize,"durability",s.isItemStackDamageable()?s.getMaxDamage()-s.getItemDamage():null));
        }
        var power=registry.getLastPowerBudget();
        return ok("position",feet,"dimension",mc.thePlayer.dimension,"inventory",bag,"freeSlots",ProductionInventory.freeSlots(mc),
                "veins",veins,"surveyEnabled",detector.current(mc.theWorld),"power",power==null?null:
                        row("storedEu",power.totalStoredEu,"ratedEuPerTick",power.ratedEuGenPerTick,"demand",power.ratedEuDemandPerTick,
                                "liveSteam",power.activeSteamGenLt,"ratedSteam",power.ratedSteamGenLt,"unpressurized",power.unpressurizedSteamMachines));
    }

    private static String recovery(Minecraft mc) {
        var snap=JobRecoveryManager.get().load(mc);
        if (snap==null) return ok("recoverable",false);
        var rows=new ArrayList<JsonObject>();
        boolean loaded=true;
        for (var p:snap.inFlightMachines) {
            boolean here=StationRegistry.loadedStorageChunk(mc.theWorld,p.x,p.y,p.z)!=null;
            loaded&=here;
            var station=here?StationRegistry.get().getRecoveryStation(p):null;
            var last=station==null?null:MachineSurvey.last(station);
            rows.add(row("pos",p,"loaded",here,"machine",station==null?null:station.displayName,
                    "running",station==null?null:GtMachineInspector.isMachineActive(mc.theWorld.getTileEntity(p.x,p.y,p.z)),
                    "lastOutput",last==null?null:items(last.outputs()),"lastTanks",last==null?null:last.tanks(),
                    "ageSeconds",last==null?null:Math.max(0,Minecraft.getSystemTime()-last.time())/1000));
        }
        int count=JobRecoveryManager.countTargetInInventory(mc,snap.target);
        return ok("recoverable",true,"target",snap.target,"ordered",snap.originalCount,"baseline",snap.baselineInvCount,
                "held",count,"remainingBeforeCollection",snap.computeRemaining(count),"allLoaded",loaded,"machines",rows,
                "fluids",snap.fluidBalances,"saved",snap.savedAtMs);
    }

    private static String gather(Minecraft mc,JsonObject a) {
        var item=key(a);
        var amounts=WorkshopStock.current(mc).amounts(item::matches);
        int target=a.get("count").getAsInt();
        int gap=StockWatch.gap(target,target,amounts);
        if (gap==0) return ok("started",false,"stock",amounts,"notice","现有、在制和待取数量已够，先取回产物");
        var args=new JsonObject();
        a.getAsJsonObject("origin").entrySet().forEach(e -> args.add(e.getKey(),e.getValue()));
        for (var field:List.of("mode","width","height","length","seed","tool","log"))
            if (a.has(field)) args.add(field,a.get(field));
        args.addProperty("meta",getInt(a,"seedMeta",0));
        var mode=getString(a,"mode","");
        if (mode.equals("resin") && !item.registryId.equals("IC2:itemHarz")) return errJson("树脂采集目标应为 IC2:itemHarz");
        int start=StorageFetchAction.countInPlayerMainInv(mc,item);
        var action=cultivation(mc,args).until(() -> StorageFetchAction.countInPlayerMainInv(mc,item)-start>=gap);
        return startOperation("按需采集 "+item.displayName+" ×"+gap,action);
    }
}
