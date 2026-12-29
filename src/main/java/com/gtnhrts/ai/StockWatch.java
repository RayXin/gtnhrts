package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.FailureLog;
import com.gtnhrts.building.projection.BuildReview;
import com.gtnhrts.client.lifecycle.ClientWarmupManager;
import com.gtnhrts.features.survival.AutoEat;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ProductionQueue;
import com.gtnhrts.production.recipe.WorkshopStock;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;

import java.util.*;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

/** 补货只在玩家启用的本次连接和工作地点有效。任务异常后不循环重试。 */
public final class StockWatch {
    private StockWatch() {}
    private static final Map<ItemKey,Rule> rules=new LinkedHashMap<>();
    private static int generation,dimension,wait;
    private static class Rule {
        final ItemKey item;
        final int low,high,reserve;
        final BlockPos3 origin,output;
        final List<BlockPos3> chain;
        String state="等待检查";
        int orderedAt=-1;
        boolean held;

        Rule(ItemKey item,JsonObject a,BlockPos3 origin) {
            this.item=item;
            this.origin=origin;
            low=getInt(a,"min",0);
            high=getInt(a,"max",0);
            reserve=getInt(a,"reserveEu",0);
            output=a.has("output")?AgentPlan.position(a.getAsJsonObject("output")):null;
            chain=array(a,"chain").stream().map(AgentPlan::position).toList();
            if (high<low || high>ProductionQueue.QueueEntry.maxAllowedCount(item)) throw new IllegalArgumentException("补货上限");
        }
    }

    static int gap(int low,int high,WorkshopStock.Counts counts) {
        long sum=(long)counts.held()+counts.stored()+counts.output()+counts.running();
        return sum>=low ? 0 : (int)Math.max(0,high-sum);
    }

    public static void clear() { rules.clear(); wait=0; }

    private static void session(Minecraft mc) {
        int world=ClientWarmupManager.currentSessionGeneration();
        if (world!=generation || dimension!=mc.thePlayer.dimension) clear();
        generation=world;
        dimension=mc.thePlayer.dimension;
    }

    static String execute(Minecraft mc,String name,JsonObject a) {
        session(mc);
        if (name.equals("set_stock_watch")) {
            var item=key(a);
            if (getInt(a,"min",0)==0) rules.remove(item);
            else {
                if (rules.size()>=16 && !rules.containsKey(item)) return errJson("一次最多监看 16 种物品");
                rules.put(item,new Rule(item,a,InputOverrideHandler.getPlayerFeet(mc.thePlayer)));
                wait=20;
            }
        }
        var live=WorkshopStock.current(mc);
        return ok("rules",rules.values().stream().map(r -> {
            var amounts=live.amounts(r.item::matches);
            return row("item",r.item,"min",r.low,"max",r.high,"counts",amounts,"gap",gap(r.low,r.high,amounts),
                    "reserveEu",r.reserve,"output",r.output,"chain",r.chain,"origin",r.origin,"state",r.state,"held",r.held);
        }).toList());
    }

    public static void tick(Minecraft mc) {
        if (rules.isEmpty()) return;
        session(mc);
        var tm=TaskManager.get();
        if (mc.thePlayer.isDead || mc.thePlayer.getHealth()<=0) { clear(); return; }
        if (rules.isEmpty() || tm.terminalBusy() || GoalRunner.active() || BuildReview.waiting() || AutoEat.manualInput(mc)
                || mc.thePlayer.inventory.getItemStack()!=null || tm.hasRecoverableJob() || !ProductionQueue.get().isEmpty()) {
            wait=60;
            return;
        }
        if (--wait>0) return;
        wait=100;
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var registry=StationRegistry.get();
        var live=WorkshopStock.current(mc);
        for (var r:rules.values()) {
            if (r.held) continue;
            var amounts=live.amounts(r.item::matches);
            int available=amounts.held()+amounts.stored();
            if (r.orderedAt>=0 && available<=r.orderedAt && amounts.running()==0 && amounts.output()==0) {
                r.state="上次补货未见新增库存，请先核对";
                r.held=true;
                continue;
            }
            r.orderedAt=-1;
            int shortage=gap(r.low,r.high,amounts);
            if (shortage==0) { r.state="已有或在途数量充足"; continue; }
            if (feet.distSq(r.origin)>16*16) { r.state="等待回到补货地点"; continue; }
            if (r.chain.stream().anyMatch(p -> StationRegistry.loadedStorageChunk(mc.theWorld,p.x,p.y,p.z)==null)) {
                r.state="沿线区块未加载"; continue;
            }
            if (r.reserve>0) {
                registry.scanAroundPlayer();
                var power=registry.getLastPowerBudget();
                if (power==null || power.totalStoredEu<r.reserve) { r.state="储能不足或未读到电量"; continue; }
            }
            if (r.output!=null && (StationRegistry.loadedStorageChunk(mc.theWorld,r.output.x,r.output.y,r.output.z)==null
                    || registry.needsStorageInspection(r.output) || registry.getKnownFreeSlots(r.output)<1
                    || !registry.acceptsTerminalDeposit(r.output,feet))) {
                r.state="出料箱已满、未巡查或不可用"; continue;
            }
            if (ProductionInventory.freeSlots(mc)<2) { r.state="请留出两个背包空格"; continue; }
            if (amounts.output()>0) { r.state="请先收取机器出料"; continue; }
            if (tm.startProduction(r.item,shortage)) {
                r.orderedAt=available;
                r.state="已安排补货 ×"+shortage;
                FailureLog.event(r.item.displayName+" "+r.state);
            } else {
                r.held=true;
                r.state=tm.getLastNotice();
            }
            break;
        }
    }
}
