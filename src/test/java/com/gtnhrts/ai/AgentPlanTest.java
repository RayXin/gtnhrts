package com.gtnhrts.ai;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AgentPlanTest {
    @Test void boilerFuelIsLimitedBeforeAnyPlanStepCanRun() {
        String boiler = "{tool:power_machine,arguments:{x:91,y:170,z:46,count:";
        assertEquals(3, jobs(boiler + "3}}").get(0).arguments().get("count").getAsInt());
        for (String invalid : new String[] {"0", "4", "-1", "2.5"})
            assertThrows(IllegalArgumentException.class, () -> jobs(boiler + invalid + "}}"));
    }

    @Test void buildUsesTheHeldControllerAndOnlySharesMachinesByExplicitRequest() {
        var id = "gregtech:gt.blockmachines";
        var oven = RtsCommand.buildCommand("build 99 171 45 WEST public".split(" "), id, 236, true);
        assertEquals(jobs("{tool:place_projection,arguments:{x:99,y:171,z:45,facing:WEST,publicMachine:true,"
                + "registryId:'gregtech:gt.blockmachines',meta:236,shape:multiblock}}").get(0).arguments(), oven);
        var lathe = RtsCommand.buildCommand("build 2 3 4".split(" "), id, 291, false);
        assertFalse(lathe.has("publicMachine"));
        assertFalse(lathe.has("shape"));
        assertFalse(RtsCommand.buildCommand("build 2 3 4 public".split(" "), id, 291, false).has("facing"));
        assertThrows(IllegalArgumentException.class, () ->
                RtsCommand.buildCommand("build 1 2 3 WEST true".split(" "), id, 291, false));
    }

    @Test void fieldCommandsMapToTheSameJobsAsTheAgent() {
        var tap = RtsCommand.areaCommand("resin 84 170 47 10 5 4 2".split(" "));
        assertEquals(jobs("{tool:tend_field,arguments:{x:84,y:170,z:47,width:10,length:5,height:4,mode:resin,passes:2}}").get(0), tap);
        var grove = RtsCommand.areaCommand("grove -1 170 4 8 3 minecraft:sapling@4 0 TConstruct:lumberaxe".split(" "));
        assertEquals(jobs("{tool:tend_field,arguments:{x:-1,y:170,z:4,width:8,length:3,mode:trees,"
                + "seed:'minecraft:sapling',meta:4,passes:0,tool:'TConstruct:lumberaxe'}}").get(0), grove);
        var level = RtsCommand.areaCommand("level 1 2 3 4 5 6 3 minecraft:stone".split(" "));
        assertEquals(jobs("{tool:earthwork,arguments:{x:1,y:2,z:3,width:4,length:5,height:6,floor:3,"
                + "filler:'minecraft:stone'}}").get(0), level);
        assertFalse(RtsCommand.areaCommand("farm 1 2 3 4 5".split(" ")).arguments().has("seed"));
        assertThrows(IllegalArgumentException.class, () -> RtsCommand.areaCommand("grove 1 2 3 4 5".split(" ")));
        assertThrows(IllegalArgumentException.class, () -> RtsCommand.areaCommand("farm 1 2 3 4 5 @1".split(" ")));
    }

    private static List<AgentPlan> jobs(String body) {
        return AgentPlan.parse(new JsonParser().parse("{jobs:[" + body + "]}").getAsJsonObject());
    }

    @Test void keepsOrderAndMachineArguments() {
        var steps = jobs("{tool:place_projection,arguments:{x:2,y:70,z:-5,registryId:'gregtech:gt.blockmachines',meta:291}},"
                + "{tool:start_craft,arguments:{query:screw,count:4}},{tool:advance_technology,arguments:{limit:1}}");
        assertEquals(List.of("place_projection", "start_craft", "advance_technology"),
                steps.stream().map(AgentPlan::action).toList());
        assertEquals(291, steps.get(0).arguments().get("meta").getAsInt());
    }

    @Test void namedHomeRequiresOneNameAndTheFullExpectedLanding() {
        String visit = "{tool:visit_home,arguments:{name:'铜矿',dimension:-1,x:-40,y:112,z:-27}}";
        assertEquals("visit_home", jobs(visit).get(0).action());
        for (var invalid : List.of(visit.replace("铜矿", "/back"), visit.replace("铜矿", "A B"),
                visit.replace("dimension:-1,", ""), visit.replace("-1,", "-1.5,"),
                visit.replace("z:-27", "command:spawn"), visit.replace("x:-40,", ""), visit.replace("112", "256")))
            assertThrows(IllegalArgumentException.class, () -> jobs(invalid));
    }

    @Test void canReturnFromAMineWithoutPassingArbitraryCommands() {
        var jobs = jobs("{tool:mine_vein,arguments:{}},{tool:return_home,arguments:{unload:true}},"
                + "{tool:advance_technology,arguments:{limit:2}}");
        assertEquals("return_home", jobs.get(1).action());
        for (String arg : List.of("unload:1", "command:'/spawn'", "x:1,y:2,z:3"))
            assertThrows(IllegalArgumentException.class, () -> jobs("{tool:return_home,arguments:{" + arg + "}}"));
    }

    @Test void cannotAuthorizeOrChangePermissionsWithAJob() {
        for (String name : List.of("stop_all", "quest_submit", "run_plan", "confirm", "configure_storage",
                "manage_passive_blacklist", "demolish_blocks"))
            assertThrows(IllegalArgumentException.class, () -> jobs("{tool:" + name + ",arguments:{}}"));
        assertThrows(IllegalArgumentException.class, () -> jobs("{tool:place_projection,arguments:{x:1,y:2,z:3,publicMachine:'true'}}"));
        assertThrows(IllegalArgumentException.class, () -> jobs("{tool:advance_technology,arguments:{claimRewards:1}}"));
        assertFalse(jobs("{tool:advance_technology,arguments:{claimRewards:false}}").get(0).arguments().get("claimRewards").getAsBoolean());
    }

    @Test void resourceAreasNeedCoordinatesAndCannotPerformUnrelatedActions() {
        String body = "{sources:[{registryId:'minecraft:sand',tool:earthwork,arguments:{x:2,y:64,z:9,width:8}}]}";
        var sources = AgentPlan.sources(new JsonParser().parse(body).getAsJsonObject());
        assertEquals("minecraft:sand", sources.get(0).registryId());
        assertEquals(8, sources.get(0).job().arguments().get("width").getAsInt());
        for (String invalid : List.of(body.replace("earthwork", "configure_storage"), body.replace("earthwork", "place_projection"),
                body.replace("width:8", "floor:64"), body.replace("width:8", "passes:0"),
                body.replace("earthwork", "mine_vein").replace("x:2,y:64,z:9,", ""), body.replace("tool:", "meta:2.5,tool:")))
            assertThrows(IllegalArgumentException.class, () -> AgentPlan.sources(new JsonParser().parse(invalid).getAsJsonObject()));
    }

    @Test void miningSourceUsesTheNamedLandingAndChecksTheOrePositionRelativeToIt() {
        String body = "{sources:[{registryId:'gregtech:gt.metaitem.03',meta:5035,tool:mine_vein,"
                + "home:{name:copper,dimension:-1,x:-41,y:112,z:-27},arguments:{limit:18}}]}";
        var source = AgentPlan.sources(new JsonParser().parse(body).getAsJsonObject()).get(0);
        assertEquals("copper", source.home().name());
        assertEquals(-1, source.home().dimension());
        assertEquals(112, source.home().landing().y);
        assertEquals(18, source.job().arguments().get("limit").getAsInt());
        String located = body.replace("limit:18", "x:-38,y:112,z:-27,limit:18");
        assertEquals(1, AgentPlan.sources(new JsonParser().parse(located).getAsJsonObject()).size());
        for (var invalid : List.of(located.replace("-38", "20"), located.replace("mine_vein", "earthwork"),
                body.replace("copper", "'/back'"), body.replace("dimension:-1,", ""), body.replace("home:{", "home:{command:tp,")))
            assertThrows(IllegalArgumentException.class, () -> AgentPlan.sources(new JsonParser().parse(invalid).getAsJsonObject()));
    }

    @Test void trialProductionRequiresAValidBatchSize() {
        for (int n : List.of(0, 1, 6))
            assertEquals(1, jobs("{tool:plan_line,arguments:{x:1,y:2,z:3,preset:lv_polyethylene,batches:" + n + "}}").size());
        for (int n : List.of(-1, 7))
            assertThrows(IllegalArgumentException.class, () -> jobs("{tool:plan_line,arguments:{x:1,y:2,z:3,preset:lv_polyethylene,batches:" + n + "}}"));
    }

    @Test void refusesAmbiguousBuildsBeforeTheFirstAction() {
        for (String params : List.of("facing:UP", "graphIndex:0,preset:lv_polyethylene", "batches:2",
                "steps:[]", "steps:[{map:compressor,output:cell,circuit:1.5}]", "steps:[{map:1,output:cell}]"))
            assertThrows(IllegalArgumentException.class, () -> jobs("{tool:organize_storage,arguments:{}},"
                    + "{tool:plan_line,arguments:{x:1,y:2,z:3," + params + "}}"));
        for (String params : List.of("meta:3", "query:coal,registryId:coal", "query:brick,shape:multiblock,width:3"))
            assertThrows(IllegalArgumentException.class, () -> jobs("{tool:place_projection,arguments:{x:1,y:2,z:3," + params + "}}"));
    }

    @Test void rejectsMalformedJobsBeforeStartingEarlierSteps() {
        assertThrows(IllegalArgumentException.class, () -> jobs(""));
        assertThrows(IllegalArgumentException.class, () -> jobs("{tool:mine_vein,arguments:{x:2}}"));
        String farm = "{tool:tend_field,arguments:{x:1,y:2,z:3,passes:0}}";
        assertEquals(1, jobs(farm).size());
        assertThrows(IllegalArgumentException.class, () -> jobs(farm + ",{tool:prepare_meals,arguments:{}}"));
        for (String v : List.of("null", "true", "'1'", "[]", "3.14", "-1", "0", "1025", "4294967297"))
            assertThrows(IllegalArgumentException.class, () -> jobs("{tool:organize_storage,arguments:{}},"
                    + "{tool:start_craft,arguments:{query:screw,count:" + v + "}}"));
    }
}
