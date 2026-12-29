package com.gtnhrts.production.recipe;

import com.gtnhrts.production.recipe.BrowserRecipes.Formula;
import com.gtnhrts.production.recipe.ChemicalBalance.Run;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 这里的物料编号均出自同一版配方表，产量、电路、加工时间从对应配方读取。 */
public final class Refinery {
    private Refinery() {}

    private static final String GT = "f:gregtech:";
    public static final String PLASTIC = GT+"molten.plastic";
    public static final String ETHYLENE = GT+"ethylene";
    public static final String OXYGEN = GT+"oxygen";
    public static final String EMPTY = "i:IC2:itemCellEmpty:0";
    public static final String AIR = "i:IC2:itemCellEmpty:5";
    public static final String OXY = "i:gregtech:gt.metaitem.01:30013";
    public static final String GAS = GT+"gas_gas";
    public static final String CRACKED = GT+"severelysteamcracked.gas";
    public static final String LUBE = GT+"lubricant";
    public static final String CREOSOTE = "f:Railcraft:creosote";
    public static final String DIESEL = "f:BuildCraft|Energy:fuel";
    private static final String HEAVY = GT+"liquid_heavy_fuel", LIGHT = GT+"liquid_light_fuel";
    private static final String SOUR_HEAVY = GT+"liquid_sulfuricheavy_fuel";
    private static final String SOUR_LIGHT = GT+"liquid_sufluriclight_fuel";
    private static final String SOUR_GAS = GT+"gas_sulfuricgas";
    private static final String TOWER = "Distillation Tower", SMALL = "Chemical Reactor", LARGE = "Large Chemical Reactor";
    private static final BrowserRecipes LIB = BrowserRecipes.get();

    public static Formula formula(String station, String in, String out, int circuit) {
        return LIB.making(out).stream().filter(f -> f.machine().equals(station) && (circuit < 0 || circuit == f.circuit())
                && f.yieldOf(out)>0 && f.needs(1).containsKey(in)).findFirst().orElseThrow(
                        () -> new IllegalStateException("Missing "+station+" "+in+" to "+out));
    }

    public record Polymer(Formula recipe, String gas, int batches, long polyethylene, long extra, long ethylene,
                          long cells, long filling, long oxygen, int circulating, long prepTicks, long reactionTicks,
                          long energy, int unusedCells) {
        public long totalTicks() { return prepTicks+reactionTicks; }
    }

    public static List<Polymer> compare(int requested, int airCells, int oxygenCells) {
        var result = new ArrayList<Polymer>();
        for (var f : LIB.making(PLASTIC)) {
            if (!f.machine().equals(SMALL) || !f.needs(1).containsKey(ETHYLENE) || f.yieldOf(PLASTIC)<=0) continue;
            boolean air = f.needs(1).containsKey(AIR);
            String gas = air ? AIR : OXY;
            if (!f.needs(1).containsKey(gas)) continue;
            int batches = f.cycles(PLASTIC,requested);
            var charge = formula(air ? "Compressor" : "Canner",air?EMPTY:OXYGEN,gas,-1);
            var needs = f.needs(batches);
            long litres = (long)batches*f.yieldOf(PLASTIC);
            int onHand = Math.max(0,air?airCells:oxygenCells);
            long used = needs.getOrDefault(gas,0L);
            long remaining = Math.max(0,used-onHand);
            long prep = remaining*charge.ticks();
            long reaction = (long)batches*f.ticks();
            int bootstrap = batches==0?0:Math.toIntExact(Math.max(0,f.needs(1).get(gas)-onHand));
            result.add(new Polymer(f,gas,batches,litres,litres-requested,
                    needs.getOrDefault(ETHYLENE,0L),used,remaining,
                    charge.needs(remaining).getOrDefault(OXYGEN,0L),bootstrap,prep,reaction,
                    reaction*f.power()+prep*charge.power(),Math.max(0,onHand-Math.toIntExact(used))));
        }
        result.sort(Comparator.comparingLong(Polymer::totalTicks).thenComparingLong(Polymer::extra));
        return List.copyOf(result);
    }

    public record Goal(int fuel, int plastic, int lubricant) {
        public Goal {
            if (fuel<0 || plastic<0 || lubricant<0 || Math.max(fuel,Math.max(plastic,lubricant))>1_000_000)
                throw new IllegalArgumentException("Invalid fluid target");
        }
    }
    public record Route(String feed, int circuit, long crude, ChemicalBalance balance) {}

    /** 独立尝试各油种的蒸馏方式。重油、轻油和炼厂气同时产出，所需批数取三个缺口中的最大值。 */
    public static List<Route> compare(Goal goal, Polymer polymer, boolean towerCracking, boolean creosote) {
        var routes = new ArrayList<Route>();
        var diesel = formula(LARGE,LIGHT,DIESEL,24);
        var desulfurLight = formula(LARGE,SOUR_LIGHT,LIGHT,4);
        var desulfurHeavy = formula(LARGE,SOUR_HEAVY,HEAVY,4);
        var desulfurGas = formula(LARGE,SOUR_GAS,GAS,4);
        var steam = formula(SMALL,GAS,CRACKED,3);
        var distill = formula(towerCracking?TOWER:"Distillery",CRACKED,ETHYLENE,towerCracking?-1:3);
        var polyethylene = polymer.recipe;
        int mix = diesel.cycles(DIESEL,goal.fuel);
        int heavy = need(desulfurHeavy,diesel,mix,HEAVY);
        int light = need(desulfurLight,diesel,mix,LIGHT);
        int poly = polyethylene.cycles(PLASTIC,goal.plastic);
        int ethylene = need(distill,polyethylene,poly,ETHYLENE);
        int crack = need(steam,distill,ethylene,CRACKED);
        int gas = need(desulfurGas,steam,crack,GAS);
        var top = List.of(demand(desulfurHeavy,heavy,SOUR_HEAVY),demand(desulfurLight,light,SOUR_LIGHT),
                demand(desulfurGas,gas,SOUR_GAS));
        for (var crude : LIB.making(SOUR_GAS)) {
            if (!crude.machine().equals(TOWER) || crude.yieldOf(SOUR_HEAVY)<=0 || crude.yieldOf(SOUR_LIGHT)<=0) continue;
            var inputs = crude.needs(1);
            if (inputs.size()!=1) continue;
            String oil = inputs.keySet().iterator().next();
            if (!oil.startsWith("f:")) continue;
            int batches = top.stream().mapToInt(d -> crude.cycles(d.getKey(),d.getValue())).max().orElse(0);
            String lubricantSource = creosote?CREOSOTE:oil;
            var lube = formula(creosote?"Distillery":TOWER,lubricantSource,LUBE,creosote?24:2);
            int lubeCount = lube.cycles(LUBE,goal.lubricant);
            var runs = new ArrayList<Run>();
            add(runs,crude,batches);
            add(runs,desulfurLight,light);
            add(runs,desulfurHeavy,heavy);
            add(runs,diesel,mix);
            add(runs,desulfurGas,gas);
            add(runs,steam,crack);
            add(runs,distill,ethylene);
            add(runs,polyethylene,poly);
            add(runs,lube,lubeCount);
            var balance = ChemicalBalance.compute(runs);
            routes.add(new Route(oil,crude.circuit(),balance.start().getOrDefault(oil,0L),balance));
        }
        routes.sort(Comparator.comparingLong(Route::crude).thenComparingLong(r -> r.balance.energy()));
        return List.copyOf(routes);
    }

    private static void add(List<Run> steps, Formula recipe, int times) {
        if (times>0) steps.add(new Run(recipe,times));
    }

    private static int need(Formula supply, Formula demand,int batches,String id) {
        return supply.cycles(id,demand(demand,batches,id).getValue());
    }

    private static Map.Entry<String,Integer> demand(Formula recipe,int batches,String id) {
        return Map.entry(id,Math.toIntExact(recipe.needs(batches).getOrDefault(id,0L)));
    }
}
