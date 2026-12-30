package com.gtnhrts.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.world.EnumSkyBlock;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static com.gtnhrts.ai.AiToolExecutor.getBool;
import static com.gtnhrts.ai.AiToolExecutor.getInt;
import static com.gtnhrts.ai.WorkshopTools.*;

final class LightSurvey {
    record Light(int block, int sky) {}

    static String read(Minecraft mc, JsonObject args) {
        var world = mc.theWorld;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        return survey(args, feet, mc.thePlayer.dimension, p -> {
            if (StationRegistry.loadedStorageChunk(world, p.x, p.y, p.z) == null) return null;
            int block = world.getSavedLightValue(EnumSkyBlock.Block, p.x, p.y, p.z);
            int sky = world.provider.hasNoSky ? 0 : world.getSavedLightValue(EnumSkyBlock.Sky, p.x, p.y, p.z);
            return new Light(block, sky);
        });
    }

    private static List<BlockPos3> positions(JsonObject args, BlockPos3 feet) {
        if (args.has("points")) return array(args, "points").stream().map(AgentPlan::position).toList();
        var center = args.has("pos") ? AgentPlan.position(args.getAsJsonObject("pos")) : feet;
        int r = getInt(args, "radius", 0);
        var points = new ArrayList<BlockPos3>();
        for (int z = -r; z <= r; z++)
            for (int x = -r; x <= r; x++)
                points.add(center.offset(x, 0, z));
        return points;
    }

    static String survey(JsonObject args, BlockPos3 feet, int dimension, Function<BlockPos3, Light> sample) {
        var points = positions(args, feet);
        if (points.stream().anyMatch(p -> p.distSq(feet) > 96 * 96))
            throw new IllegalArgumentException("check_light 各格与玩家的距离不能超过 96 格");
        int threshold = getInt(args, "minBlock", 8);
        boolean darkOnly = getBool(args, "darkOnly", false);
        var rows = new JsonArray();
        int below = 0, unloaded = 0;
        for (var p : points) {
            var light = sample.apply(p);
            if (light == null) {
                unloaded++;
                rows.add(row("pos", p, "loaded", false));
                continue;
            }
            if (light.block < threshold) below++;
            else if (darkOnly) continue;
            rows.add(row("pos", p, "loaded", true, "blockLight", light.block, "skyLight", light.sky));
        }
        return ok("dimension", dimension, "total", points.size(), "minBlock", threshold,
                "below", below, "unloaded", unloaded, "rows", rows);
    }
}
