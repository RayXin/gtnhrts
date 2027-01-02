package com.gtnhrts.features.mining.automation;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.gtnhrts.GtnhRtsMod;
import com.gtnhrts.world.BlockPos3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 只保存完整实测的外接矩形。重新开采仍从第一行跳过已有空位，矿量重新读取。 */
record VeinMeasurement(BlockPos3 start, String ore, MiningArea bounds) {
    private static final Gson JSON = new Gson();

    // 1.7.10 随附的 Gson 不能通过反射写入 record 的 final 字段。
    private static final class Saved {
        BlockPos3 start;
        String ore;
        Extents bounds;
    }

    private static final class Extents {
        Integer west, east, north, south, bottom, top;
    }

    private static Path file(Path directory, BlockPos3 start) {
        return directory.resolve(start.x + "_" + start.y + "_" + start.z + ".json");
    }

    static MiningArea read(Path directory, BlockPos3 start, String ore) {
        if (directory == null) return null;
        var path = file(directory,start);
        if (!Files.isRegularFile(path)) return null;
        try {
            var record = JSON.fromJson(Files.readString(path),Saved.class);
            if (record == null || !start.equals(record.start) || !ore.equals(record.ore)) return null;
            var b = record.bounds;
            if (b == null || b.west == null || b.east == null || b.north == null
                    || b.south == null || b.bottom == null || b.top == null) return null;
            var box = new MiningArea(b.west,b.east,b.north,b.south,b.bottom,b.top);
            if (!box.contains(start.x,start.y,start.z) || box.bottom() < 1 || box.top() > 254
                    || (long)box.east()-box.west() > 512 || (long)box.south()-box.north() > 512) return null;
            return box;
        } catch (IOException | JsonParseException e) {
            GtnhRtsMod.LOG.warn("Cannot read vein measurement {}",path,e);
            return null;
        }
    }

    void save(Path directory) {
        if (directory == null) return;
        try {
            Files.createDirectories(directory);
            Files.writeString(file(directory,start),JSON.toJson(this));
        } catch (IOException e) {
            GtnhRtsMod.LOG.warn("Cannot save vein measurement at {}",start,e);
        }
    }
}
