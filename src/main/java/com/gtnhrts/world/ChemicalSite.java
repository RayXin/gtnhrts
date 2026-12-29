package com.gtnhrts.world;

import com.gtnhrts.ai.LiveQuestBook;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.actions.MachineVisitAction;
import com.gtnhrts.production.recipe.BrowserRecipes;
import com.gtnhrts.production.recipe.ChemicalBalance.Tank;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.WorkshopStock;
import cpw.mods.fml.common.Loader;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.gtnhrts.production.recipe.Refinery.*;

public record ChemicalSite(List<WorldStation> visit, List<MachineSurvey.Reading> seen, List<Tank> ethylene,
                           List<Tank> product, int polymerInTanks, int cellTarget, int targetMb,
                           int air, int oxygen, int free, int charging, int returned, int moving,
                           int polymerStock, int ethyleneStock, int oxygenStock) {
    private static final Set<String> MAPS = Set.of("gt.recipe.chemicalreactor","gt.recipe.compressor",
            "gt.recipe.canner","gt.recipe.distillery","gt.recipe.electrolyzer","gt.recipe.centrifuge");

    public static ChemicalSite inspect(Minecraft mc) {
        var index = BrowserRecipes.get();
        var registry = StationRegistry.get();
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var stations = registry.getWorkspaceDevices(feet).stream().filter(s -> MAPS.contains(s.machineId))
                .filter(s -> MachineVisitAction.allowed(mc,s,false)).toList();
        var seen = new ArrayList<MachineSurvey.Reading>();
        var ethylene = new ArrayList<Tank>();
        var outputs = new ArrayList<Tank>();
        int polymer = 0, charging = 0, returned = 0, moving = 0;
        for (var s : stations) {
            var r = MachineSurvey.last(s);
            if (r==null) continue;
            seen.add(r);
            charging += count(r.inputs(),EMPTY);
            returned += count(r.outputs(),EMPTY);
            if (!s.machineId.equals("gt.recipe.chemicalreactor")) continue;
            for (var t : r.tanks()) {
                String fluid = t.fluid()==null ? null : index.goods(t.fluid());
                var tank = new Tank(r.pos(),fluid,t.amount(),t.capacity());
                if (t.input() && ETHYLENE.equals(fluid)) ethylene.add(tank);
                if (!t.input() && t.drainable()) {
                    outputs.add(tank);
                    if (PLASTIC.equals(fluid)) polymer += t.amount();
                }
            }
        }
        var job = TaskManager.get().getActiveJob();
        if (job != null) for (var run : job.getRunningRunsSnapshot()) moving += count(run.remainingItemsToLoad,EMPTY);
        var stock = registry.collectAvailableStock(mc.thePlayer);
        int cellTarget = -1, remaining = -1;
        if (Loader.isModLoaded("betterquesting")) {
            var q = new LiveQuestBook(mc).detail(new UUID(0,759),stock);
            if (q != null) for (var r : q.requirements()) {
                if (r.key()==null || r.optional() || !"i:gregtech:gt.metaitem.99:874".equals(index.goods(r.key()))) continue;
                cellTarget = q.quest().complete()?0:r.missing();
                int unit = ItemKeyAdapter.getContainedFluidAmountSafe(r.key(),0);
                if (unit <= 0) unit = Math.toIntExact(formula("Canner",PLASTIC,index.goods(r.key()),-1).needs(1).get(PLASTIC));
                remaining = Math.multiplyExact(cellTarget,unit);
            }
        }
        return new ChemicalSite(stations,List.copyOf(seen),List.copyOf(ethylene),List.copyOf(outputs),polymer,cellTarget,remaining,
                count(stock,AIR),count(stock,OXY),count(stock,EMPTY),charging,returned,moving,
                count(stock,PLASTIC),count(stock,ETHYLENE),count(stock,OXYGEN));
    }

    private static int count(Map<ItemKey,Integer> map,String id) {
        return WorkshopStock.count(map,k -> id.equals(BrowserRecipes.get().goods(k)));
    }
}
