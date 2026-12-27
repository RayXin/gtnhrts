package com.gtnhrts.features.survival;

import com.gtnhrts.world.BlockPos3;

import java.util.ArrayList;
import java.util.List;

/** 原点为最小坐标。农田和林场的 Y 是作物或树苗所在的那一层。 */
public record WorkArea(BlockPos3 origin, int width, int height, int length) {
    public WorkArea {
        if (origin == null || origin.y < 1 || origin.y > 254 || Math.abs((long) origin.x) > 29999936
                || Math.abs((long) origin.z) > 29999936 || width < 1 || width > 64 || length < 1 || length > 64
                || height < 1 || height > 64 || height + origin.y > 255 || width * length * height > 4096)
            throw new IllegalArgumentException("area");
    }

    public boolean includesColumn(BlockPos3 p) {
        return columnDistance(p) == 0;
    }

    int columnDistance(BlockPos3 p) {
        int dx = Math.max(origin.x - p.x, p.x - (origin.x + width - 1));
        int dz = Math.max(origin.z - p.z, p.z - (origin.z + length - 1));
        return Math.max(0, Math.max(dx, dz));
    }

    public List<BlockPos3> layer(int offset) {
        List<BlockPos3> cells = new ArrayList<>(width * length);
        for (int z = 0; z < length; z++) for (int i = 0; i < width; i++)
            cells.add(origin.offset((z & 1) == 0 ? i : width - i - 1, offset, z));
        return cells;
    }
}
