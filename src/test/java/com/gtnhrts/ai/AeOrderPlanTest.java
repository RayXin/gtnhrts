package com.gtnhrts.ai;

import com.gtnhrts.production.execution.TrialBatch;
import com.gtnhrts.production.recipe.ItemKey;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AeOrderPlanTest {
    private final ItemKey iron=ItemKey.of("minecraft:iron_ingot",0,"Iron");

    @Test void simulationFlagBeforeCpuSyncDoesNotReportMissingMaterials() {
        var lines=List.of(new AeOrderPlan.Line(iron,"",3,0,0));
        assertFalse(new AeOrderPlan(lines,0,true).synchronizedResult(6,6));
        assertFalse(new AeOrderPlan(lines,0,false).synchronizedResult(6,6));
        assertFalse(new AeOrderPlan(lines,9,false).synchronizedResult(6,2));
        assertTrue(new AeOrderPlan(lines,9,false).synchronizedResult(6,6));
        assertTrue(new AeOrderPlan(List.of(new AeOrderPlan.Line(iron,"",3,0,2)),0,true).synchronizedResult(6,0));
    }

    @Test void protectedStockCanBeKeptInBagButNeverUsedAsMeInput() {
        var network=Map.of(iron,13);
        assertEquals(Map.of(iron,4),AeOrderPlan.usableInNetwork(network,Map.of(iron,4)));
        assertEquals(network,AeOrderPlan.usableInNetwork(network,Map.of(iron,16)));
        assertEquals(Map.of(iron,0),AeOrderPlan.usableInNetwork(network,Map.of()));
    }

    @Test void twoTaggedLinesMustShareTheSameUnreservedStock() {
        var a=new AeOrderPlan.Line(iron,"{a:1}",4,0,0);
        var b=new AeOrderPlan.Line(iron,"{a:2}",3,0,0);
        var plan=new AeOrderPlan(List.of(a,b),384,false);
        assertFalse(plan.blocked(Map.of(iron,6)).isEmpty());
        assertTrue(plan.blocked(Map.of(iron,7)).isEmpty());
        assertNotEquals(plan,new AeOrderPlan(List.of(a,a),384,false));
        assertFalse(new AeOrderPlan(List.of(a),384,true).blocked(Map.of(iron,9)).isEmpty());
        assertFalse(new AeOrderPlan(List.of(new AeOrderPlan.Line(iron,"",0,8,1)),384,false)
                .blocked(Map.of(iron,9)).isEmpty());
    }

    @Test void deliveryIsANetChangeNotTheExistingStock() {
        var delivery=new AeOrderPlan.Delivery(3_000_000_000L,7);
        assertFalse(delivery.reached(3_000_000_006L));
        assertEquals(-4,delivery.delta(2_999_999_996L));
        assertTrue(delivery.reached(3_000_000_007L));
    }

    @Test void continuationBindsToTheActualTrialNotAnotherEqualResult() {
        var trial=new TrialBatch.Result(iron,1,3,null,30,24,"",true);
        var id=OrderTools.receiptToken(trial);
        assertNotNull(id);
        assertEquals(id,OrderTools.receiptToken(trial));
        assertNotEquals(id,OrderTools.receiptToken(new TrialBatch.Result(iron,1,3,null,30,24,"",true)));
        assertNull(OrderTools.receiptToken(new TrialBatch.Result(iron,1,0,null,30,24,"",true)));
        assertNull(OrderTools.receiptToken(new TrialBatch.Result(iron,1,3,null,30,24,"",false)));
    }
}
