package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TaskReceiptsTest {
    @Test void retentionNeverEvictsActiveWorkOrLetsAnOldIdResubmit() {
        var r = new TaskReceipts();
        var args = new JsonObject();
        args.addProperty("count",2);
        var owner = new Object();
        var receipt = r.begin("main","move_stack",args,owner,new JsonObject());
        for (int i=0;i<300;i++)
            r.begin("rush-"+i,"rush_order",new JsonObject(),null,new JsonObject());
        assertSame(receipt,r.current());
        assertSame(receipt,r.lookup("main","move_stack",args));
        assertEquals("conflict",r.lookup("main","move_stack",new JsonObject()).get("code").getAsString());
        assertEquals("expired",r.lookup("rush-0","rush_order",new JsonObject()).get("code").getAsString());
        assertThrows(IllegalStateException.class,()->r.begin("rush-0","rush_order",args,null,new JsonObject()));
        r.finish(owner,true,2,"");
        assertEquals(2,r.lookup("main",null,null).get("received").getAsInt());
    }

    @Test void idIsBoundToArgumentsAndAnUnrelatedCompletionCannotSettleIt() {
        var r=new TaskReceipts();
        var a=new JsonObject();
        var owner=new Object();
        var result=r.begin("order","fetch_item",a,owner,new JsonObject());
        r.finish("different",true,20,"");
        assertEquals("started",result.get("phase").getAsString());
        r.update("paused","接管","等待玩家");
        assertEquals("paused",r.lookup("order",null,null).get("phase").getAsString());
        assertEquals("conflict",r.lookup("order","start_craft",a).get("code").getAsString());
        r.finish(owner,false,3,"缺货");
        assertEquals("partial",result.get("phase").getAsString());
        assertSame(result,r.lookup("order","fetch_item",a));
        assertNull(r.current());
        r.begin("batch","run_plan",a,owner,new JsonObject());
        r.interrupt("disconnected","断线");
        r.finish(owner,true,1,"");
        assertEquals("failed",r.lookup("batch",null,null).get("phase").getAsString());
    }

    @Test void disconnectAfterProductionKeepsPartialProgressWhenStorageHasNotFinished() {
        var r=new TaskReceipts();
        var receipt=r.begin("first","trial_batch",new JsonObject(),"machine",new JsonObject());
        receipt.addProperty("received",2);
        r.transfer("box");
        r.finish("machine",true,2,"");
        assertSame(receipt,r.current());
        r.interrupt("disconnected","断线");
        r.finish("box",true,2,"");
        assertFalse(receipt.get("ok").getAsBoolean());
        assertEquals("partial",receipt.get("phase").getAsString());
        assertEquals("disconnected",receipt.get("code").getAsString());
        assertEquals(2,receipt.get("received").getAsInt());
        assertFalse(receipt.has("stored"));
        assertNull(r.current());
    }

    @Test void recoveryMayOnlyDepositTheVerifiedIncreaseUpToTheRemainingOrder() {
        var r=new TaskReceipts();
        var out=r.begin("recover","resume_interrupted_job",new JsonObject(),"entry",new JsonObject());
        out.addProperty("heldBefore",8);
        out.addProperty("due",2);
        assertEquals(0,r.recoveryReceived(10));
        out.addProperty("heldAfter",7);
        assertEquals(0,r.recoveryReceived(10));
        out.addProperty("heldAfter",9);
        assertEquals(1,r.recoveryReceived(10));
        out.addProperty("heldAfter",12);
        assertEquals(2,r.recoveryReceived(10));
        assertEquals(10,out.get("accounted").getAsInt());
        assertEquals(1,r.recoveryReceived(1));
    }

    @Test void stoppingAHiveCountsOnlyObservedGenerations() {
        for (int n:new int[]{0,1}) {
            var r=new TaskReceipts();
            var receipt=r.begin("breed","bees_control",new JsonObject(),"apiary",new JsonObject());
            receipt.addProperty("generations",n);
            r.interrupt("stopped","停止");
            assertEquals(n==0?"failed":"partial",receipt.get("phase").getAsString());
        }
    }

    @Test void invalidOrUnsupportedStepsFailBeforeDispatch() {
        for (String args:new String[]{"{jobs:[{tool:'stop_all',arguments:{}}]}",
                "{jobs:[{tool:'start_craft',arguments:{registryId:'a',wrong:1}}]}",
                "{jobs:[{tool:'organize_storage',arguments:{radius:'4'}}]}"})
            assertThrows(IllegalArgumentException.class,()->WorkshopSchema.validateCall("run_plan",new JsonParser().parse(args).getAsJsonObject()));
    }
}
