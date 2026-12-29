package com.gtnhrts.ai;

import com.google.gson.JsonParser;
import com.gtnhrts.production.recipe.WorkshopStock.Counts;
import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkshopToolsTest {
    private static void validate(String name,String args) {
        WorkshopSchema.validate(name,new JsonParser().parse(args).getAsJsonObject());
    }

    @Test void mapRowsRunSouthOrDownAndReferencesAreUnambiguous() {
        var c=new BlockPos3(-2,64,3);
        assertEquals(new BlockPos3(0,64,4),SiteMap.Plane.xz.point(c,2,1));
        assertEquals(new BlockPos3(-2,63,5),SiteMap.Plane.zy.point(c,2,1));
        assertEquals(new BlockPos3(0,63,3),SiteMap.Plane.xy.point(c,2,1));
        assertEquals(4225,java.util.stream.IntStream.range(0,4225).mapToObj(SiteMap::symbol).distinct().count());
        validate("machine_visit","{positions:[{ref:'ab-1'}]}");
        validate("map_area","{pos:{ref:'ab-1'},radius:32,detail:true}");
        for (var pos:List.of("{}","{x:1,y:60}","{x:1,y:2,z:3,ref:'a'}","{ref:''}"))
            assertThrows(IllegalArgumentException.class,()->validate("map_area","{pos:"+pos+"}"));
    }

    @Test void layoutRequiresWholeCoordinatesAndExplicitValidOptions() {
        String args="{blocks:[{pos:{x:1,y:64,z:-2},registryId:'gregtech:gt.blockmachines',meta:140,structure:true}]}";
        validate("preview_layout",args);
        for (String bad:List.of("y:62.5","y:-1","wrong:64","y:'64'","y:64,cost:0"))
            assertThrows(IllegalArgumentException.class,()->validate("preview_layout",args.replace("y:64",bad)));
        assertThrows(IllegalArgumentException.class,()->validate("preview_layout","{blocks:[]}"));
        assertThrows(IllegalArgumentException.class,()->validate("preview_layout",args.replace("true","1")));
        assertThrows(IllegalArgumentException.class,()->validate("preview_layout",args.replace("structure:true","circuit:25")));
    }

    @Test void readOnlyCallsNeverOpenMachinesOrModifyTheWorld() {
        for (String read:List.of("ae_stock","ae_review","ae_delivery","map_area","live_recipes","quest_workshop","machine_shape","warehouse_plan","machine_diff","line_inspection","pattern_draft",
                "kitchen","food_status","observe","steam_ore","machine_status"))
            assertTrue(WorkshopSchema.query(read));
        for (String write:List.of("ae_quote","ae_submit","inspect_boxes","machine_visit","reward_policy","configure_machines","pattern_stage","set_stock_watch",
                "cast_ore","taste_food","transfer","move_stack","store_output","probe_controller","unknown"))
            assertFalse(WorkshopSchema.query(write));
    }

    @Test void observingFieldsAndMaterialsDoesNotTakeControlOfADevice() {
        validate("aspect_sources","{tag:'metallum',detail:true,limit:1}");
        validate("crop_survey","{view:'plots',detail:true}");
        validate("bee_survey","{view:'housing'}");
        for (String read:List.of("crop_survey","bee_survey","aspect_sources")) assertTrue(WorkshopSchema.query(read));
        validate("open_device","{pos:{ref:'terminal'},face:'north'}");
        validate("close_device","{openedBy:'term-1'}");
        for (String write:List.of("open_device","close_device")) assertFalse(WorkshopSchema.query(write));
        assertThrows(IllegalArgumentException.class,()->validate("open_device","{pos:{x:1,z:3}}"));
        assertThrows(IllegalArgumentException.class,()->validate("close_device","{}"));
    }

    @Test void nativeOrdersRequireAPositiveCountAndASeparateSubmission() {
        validate("ae_quote","{goods:'i:minecraft:iron_ingot:0',count:4}");
        validate("ae_submit","{quote:'calculation'}");
        assertThrows(IllegalArgumentException.class,()->validate("ae_submit","{}"));
        assertThrows(IllegalArgumentException.class,()->validate("ae_quote","{goods:'f:water',count:0}"));
        assertThrows(IllegalArgumentException.class,()->validate("ae_quote","{goods:'f:water',count:1,autoStart:true}"));
    }

    @Test void oreOrdersRequireAnExactMaterialAndPlan() {
        String args="{orders:[{registryId:'test:metal',meta:1,count:2,raw:{registryId:'test:rock',meta:3}}]}";
        validate("workshop_plan",args);
        validate("cast_ore","{plan:'order-1',order:1}");
        assertThrows(IllegalArgumentException.class,()->validate("workshop_plan",args.replace("registryId:'test:rock',","")));
        assertThrows(IllegalArgumentException.class,()->validate("cast_ore","{order:1}"));
    }

    @Test void routesExcludePortsRespectBlockedCellsAndCountChunkBoundaries() {
        var source=new BlockPos3(-2,64,0);
        var target=new BlockPos3(2,64,0);
        var direct=CableRoute.plan(source,target,p->0);
        assertEquals(List.of(new BlockPos3(-1,64,0),new BlockPos3(0,64,0),new BlockPos3(1,64,0)),direct.blocks());
        assertEquals(0,direct.bends());
        assertEquals(1,direct.crossings());
        var detour=CableRoute.plan(source,target,p->p.x==0 && p.y<=64?-1:0);
        assertTrue(detour.blocks().contains(new BlockPos3(0,65,0)));
        assertEquals(2,detour.bends());
        assertNull(CableRoute.plan(source,target,p->-1));
        assertThrows(IllegalArgumentException.class,()->CableRoute.plan(source,source,p->0));
    }

    @Test void replenishmentCountsPendingAndUncollectedItemsExactlyOnce() {
        assertEquals(0,StockWatch.gap(64,256,new Counts(10,30,16,8)));
        assertEquals(193,StockWatch.gap(64,256,new Counts(10,30,16,7)));
        assertEquals(0,StockWatch.gap(64,256,new Counts(1,Integer.MAX_VALUE,64,0)));
    }
}
