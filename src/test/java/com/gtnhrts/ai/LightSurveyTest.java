package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class LightSurveyTest {
    private static final BlockPos3 FEET = new BlockPos3(-16, 64, -1);

    private static JsonObject args(String json) {
        var input = new JsonParser().parse(json).getAsJsonObject();
        WorkshopSchema.validate("check_light", input);
        return input;
    }

    private static JsonObject survey(String json, Function<BlockPos3, LightSurvey.Light> sample) {
        return new JsonParser().parse(LightSurvey.survey(args(json), FEET, -1, sample)).getAsJsonObject();
    }

    @Test void acceptsReferencesAndRejectsAmbiguousRequests() {
        args("{points:[{ref:'ab-1'}]}");
        for (String bad : List.of("{points:[]}", "{points:[{}]}", "{points:[{x:1,z:1}]}",
                "{points:[{ref:'a'}],radius:1}", "{points:[{ref:'a'}],pos:{ref:'b'}}",
                "{radius:11}", "{radius:-1}", "{minBlock:16}", "{darkOnly:1}", "{pos:{x:0,y:256,z:0}}"))
            assertThrows(IllegalArgumentException.class, () -> args(bad), bad);
    }

    @Test void skyDoesNotHideDarkCellsAndUnknownIsNotZero() {
        var result = survey("{points:[{x:-15,y:64,z:-1},{x:-16,y:64,z:-1},{x:-17,y:65,z:0}],darkOnly:true}",
                p -> p.y == 65 ? null : new LightSurvey.Light(p.x == -15 ? 7 : 8, 15));
        assertTrue(result.get("ok").getAsBoolean());
        assertEquals(-1, result.get("dimension").getAsInt());
        assertEquals(3, result.get("total").getAsInt());
        assertEquals(8, result.get("minBlock").getAsInt());
        assertEquals(1, result.get("below").getAsInt());
        assertEquals(1, result.get("unloaded").getAsInt());
        var rows = result.getAsJsonArray("rows");
        assertEquals(2, rows.size());
        var low = rows.get(0).getAsJsonObject();
        assertEquals(7, low.get("blockLight").getAsInt());
        assertEquals(15, low.get("skyLight").getAsInt());
        var unknown = rows.get(1).getAsJsonObject();
        assertFalse(unknown.get("loaded").getAsBoolean());
        assertFalse(unknown.has("blockLight"));
        assertFalse(unknown.has("skyLight"));
        assertEquals(-17, unknown.getAsJsonObject("pos").get("x").getAsInt());
    }

    @Test void defaultsToFeetAndUsesTheSameHorizontalOrderAsMapArea() {
        var feet = survey("{}", p -> {
            assertEquals(FEET, p);
            return new LightSurvey.Light(0, 0);
        });
        assertEquals(1, feet.get("below").getAsInt());
        var result = survey("{pos:{x:-18,y:63,z:0},radius:1,minBlock:7}", p -> new LightSurvey.Light(7, 0));
        var rows = result.getAsJsonArray("rows");
        assertEquals(9, rows.size());
        assertEquals(0, result.get("below").getAsInt());
        assertEquals(new BlockPos3(-19,63,-1), AgentPlan.position(rows.get(0).getAsJsonObject().getAsJsonObject("pos")));
        assertEquals(new BlockPos3(-18,63,-1), AgentPlan.position(rows.get(1).getAsJsonObject().getAsJsonObject("pos")));
        assertEquals(new BlockPos3(-17,63,1), AgentPlan.position(rows.get(8).getAsJsonObject().getAsJsonObject("pos")));
    }

    @Test void returnsAll512SamplesAndChecksRangeBeforeReading() {
        String points = String.join(",", java.util.Collections.nCopies(512, "{x:80,y:64,z:-1}"));
        var result = survey("{points:[" + points + "]}", p -> new LightSurvey.Light(15, 0));
        assertEquals(512, result.getAsJsonArray("rows").size());
        assertThrows(IllegalArgumentException.class, () -> args("{points:[" + points + ",{ref:'x'}]}"));
        assertThrows(IllegalArgumentException.class, () ->
                survey("{pos:{x:80,y:64,z:-1},radius:1}", p -> fail("out of range")));
    }
}
