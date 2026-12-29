package com.gtnhrts.production.recipe;

import com.gtnhrts.production.recipe.BrowserRecipes.Formula;
import com.gtnhrts.production.recipe.BrowserRecipes.Part;
import com.gtnhrts.production.recipe.ChemicalBalance.Run;
import com.gtnhrts.production.recipe.ChemicalBalance.Tank;
import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;

import static com.gtnhrts.production.recipe.Refinery.*;
import static org.junit.jupiter.api.Assertions.*;

class ChemicalBalanceTest {
    private static Part item(String id,int n) { return new Part(id,n,10000); }

    @Test void theLocalTwoReactorCaseCannotPoolResidualInputs() {
        var one = new Tank(new BlockPos3(81,170,51),ETHYLENE,568,16_000);
        var two = new Tank(new BlockPos3(87,170,51),ETHYLENE,136,16_000);
        var split = ChemicalBalance.split(List.of(one,two,new Tank(null,"other",1000,16000)),ETHYLENE,144);
        assertEquals(3,split.separate());
        assertEquals(4,split.pooled());
        assertEquals(704,split.total());
        assertEquals(two,split.byTopUp().get(0));
        assertEquals(8,two.extra(144));
        assertEquals(8,one.extra(144));
    }

    @Test void inputCostFillingAndOverrunUseActualPackRecipes() {
        var routes = compare(124*144-1296,0,0);
        assertEquals(4,routes.size());
        var air = routes.stream().filter(r -> r.gas().equals(AIR) && r.recipe().circuit()==1).findFirst().orElseThrow();
        assertEquals(115,air.batches());
        assertEquals(115*300,air.prepTicks());
        assertEquals(115*144,air.ethylene());
        assertEquals(1,air.circulating());
        assertEquals(115*(300*2+160*30),air.energy());
        var oxy = routes.stream().filter(r -> r.gas().equals(OXY) && r.recipe().circuit()==9).findFirst().orElseThrow();
        assertEquals(10,oxy.batches());
        assertEquals(720,oxy.extra());
        assertEquals(80_000,oxy.oxygen());
        assertEquals(8,oxy.circulating());
        assertEquals(1120*10,oxy.reactionTicks());
        assertTrue(compare(8,9,9).stream().allMatch(r -> r.filling()==0 && r.circulating()==0));
        assertTrue(new Part(OXY,1,10000).accepts(ItemKey.of("gregtech:gt.metaitem.01#fluid=oxygen",30013)));
    }

    @Test void allRefineryRoutesSupplyAllThreeGoalsWithoutCountingUnreceivedReturns() {
        var goal = new Goal(10_000,17_856,8_000);
        for (boolean tower : List.of(true,false)) for (boolean creosote : List.of(true,false)) {
            var routes = compare(goal,compare(goal.plastic(),0,0).get(0),tower,creosote);
            assertTrue(routes.size()>=4);
            for (var r : routes) {
                var net = r.balance().net();
                assertTrue(net.get(PLASTIC)>=goal.plastic());
                assertTrue(net.get(DIESEL)>=goal.fuel());
                assertTrue(net.get(LUBE)>=goal.lubricant());
                assertTrue(net.getOrDefault(GAS,0L)>=0);
                assertTrue(net.getOrDefault(CRACKED,0L)>=0);
                assertTrue(net.getOrDefault(ETHYLENE,0L)>=0);
                assertTrue(r.crude()>0);
                assertEquals(r.crude(),-net.get(r.feed()));
                assertEquals(creosote,net.containsKey(CREOSOTE));
            }
        }
    }

    @Test void startupNeedsAFullChargeEvenInAnOtherwiseClosedLoop() {
        var f = new Formula("react",30,1,200,List.of(item("catalyst",0),item("A",10),item("B",2)),
                List.of(item("A",7),item("C",1),new Part("rare",1,1000)));
        var g = new Formula("recover",15,1,20,List.of(item("C",1)),List.of(item("B",2)));
        var test = ChemicalBalance.compute(List.of(new Run(f,4),new Run(g,4)));
        assertEquals(Map.of("A",19L,"B",8L,"catalyst",1L),test.start());
        assertEquals(Map.of("A",-12L),test.net());
        assertEquals(28L,test.returned().get("A"));
        assertEquals(8L,test.returned().get("B"));
        assertEquals(0L,test.missing("B",8));
        assertEquals(880,test.ticks());
    }

    @Test void pauseForTheFirstFullByproductEvenIfItIsChanced() {
        var f = new Formula("process",30,1,200,List.of(item("input",1)),
                List.of(item(PLASTIC,144),new Part(GAS,400,1000)));
        var limits = ChemicalBalance.limits(f,List.of(new Tank(null,PLASTIC,0,16000),new Tank(null,GAS,9300,10000)));
        assertEquals(GAS,limits.get(0).tank().fluid());
        assertEquals(1,limits.get(0).safeBatches());
        assertEquals(200,limits.get(0).ticksLeft());
        assertEquals(0,ChemicalBalance.limits(f,List.of(new Tank(null,PLASTIC,0,16000))).get(0).safeBatches());
    }
}
