package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhrts.navigation.command.MiningRequest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MiningToolsTest {
    private static JsonObject json(String s) { return new JsonParser().parse(s).getAsJsonObject(); }

    @Test void commandsAndAgentUseTheSameTargetsAndLighting() {
        var single = MiningRequest.parse("#mine 32 ore:Coal minecraft:gold_ore --torch");
        var args = json("{query:'ore:Coal minecraft:gold_ore',limit:32,torch:true}");
        WorkshopSchema.validateCall("mine",args);
        assertEquals(single,MiningTools.request("mine",args));
        assertFalse(MiningRequest.parse("#mine stone").torch());
        assertFalse(MiningRequest.parse("#mine --torch false dirt").torch());
        assertTrue(MiningRequest.parse("#mine --torch iron_ore").torch());
        assertEquals(MiningRequest.parse("#minevein ore:Coal"),MiningTools.request("mine_vein",json("{query:'ore:Coal'}")));
        assertEquals(MiningRequest.parse("#minevein -13 21 55"),MiningTools.request("mine_vein",json("{x:-13,y:21,z:55}")));
        var whole = MiningTools.request("mine_vein",json("{}"));
        assertEquals(MiningRequest.parse("#minevein"),whole);
        assertTrue(whole.torch());
        assertEquals(Integer.MAX_VALUE,whole.limit());
    }

    @Test void rejectsAmbiguousOrIncompleteSelectionBeforeAnyMovement() {
        for (String cmd : List.of("#mine","#mine 0 stone","#minevein a b","#minevein --torch",
                "#minevein 0 -1 1","#mine --torch --torch ore:Coal","#mine stone --unknown"))
            assertThrows(IllegalArgumentException.class,() -> MiningRequest.parse(cmd),cmd);
        assertThrows(IllegalArgumentException.class,() -> MiningTools.request("mine_vein",json("{x:4,z:1}")));
        assertThrows(IllegalArgumentException.class,() -> MiningTools.request("mine_vein",json("{x:1,y:2,z:3,query:'ore:Tin'}")));
        assertThrows(IllegalArgumentException.class,() -> WorkshopSchema.validateCall("mine",json("{torch:true}")));
        assertThrows(IllegalArgumentException.class,() -> WorkshopSchema.validateCall("mining_resume",json("{waitSeconds:false}")));
        assertThrows(IllegalArgumentException.class,() -> AgentPlan.validate("mine_vein",json("{limit:4097}")));
    }

    @Test void aCompletedRunWakesTheWaiterAndDoesNotReplaceAnotherRunsReceipt() {
        int run = MiningEvents.start();
        var start = json("{miningRun:" + run + ",phase:running}").toString();
        var full = json("{miningRun:" + run + ",phase:deferred,code:inventory_full}").toString();
        var wait = json("{waitSeconds:1}");
        MiningEvents.finish(full);
        assertEquals(full,MiningEvents.waitFor(start,wait));
        assertEquals(start,MiningEvents.waitFor(start,new JsonObject()));
        MiningEvents.start();
        assertEquals(start,MiningEvents.waitFor(start,wait));
        MiningEvents.finish("{}");
    }
}
