package com.gtnhrts.features.mining;

import com.gtnhrts.features.mining.automation.MiningArea;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.block.BlockOre;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.world.chunk.Chunk;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VeinStockTest {
    @Test void countsOnlySurveyedOresAndReplacesTheLastSampleAfterReload() {
        var world = mock(WorldClient.class);
        var ore = mock(BlockOre.class);
        var left = mock(Chunk.class);
        var right = mock(Chunk.class);
        var stock = new VeinStock(new MiningArea(-1,1,-2,0,90,90));
        try (var chunks = mockStatic(GtnhOreSimulator.class); var ores = mockStatic(VeinDetector.class)) {
            chunks.when(() -> GtnhOreSimulator.loadedChunk(world,-1,-1)).thenReturn(left,null,left);
            chunks.when(() -> GtnhOreSimulator.loadedChunk(world,0,-1)).thenReturn(right);
            ores.when(() -> VeinDetector.oreAt(any(),anyInt(),anyInt(),anyInt(),anyMap())).thenCallRealMethod();
            ores.when(() -> VeinDetector.identify(ore,0)).thenReturn(new VeinSurvey.Ore(1,"Tetrahedrite","黝铜矿",0));
            ores.when(() -> VeinDetector.identify(ore,1)).thenReturn(new VeinSurvey.Ore(2,"Copper","铜",0));
            ores.when(() -> VeinDetector.identify(ore,2)).thenReturn(VeinDetector.NONE);
            ores.when(() -> VeinDetector.identify(ore,3)).thenReturn(VeinDetector.NONE);
            when(left.getBlock(15,90,14)).thenReturn(ore).thenReturn(null);
            when(left.getBlock(15,90,15)).thenReturn(ore);
            when(left.getBlockMetadata(15,90,15)).thenReturn(2);
            when(right.getBlock(0,90,14)).thenReturn(ore);
            when(right.getBlockMetadata(0,90,14)).thenReturn(1);
            when(right.getBlock(0,90,15)).thenReturn(ore);
            when(right.getBlockMetadata(0,90,15)).thenReturn(3);
            stock.sample(world,null);
            assertEquals(new VeinStock.Snapshot(Map.of("黝铜矿",1),1,2,false), stock.snapshot());
            assertTrue(stock.snapshot().partial());
            stock.sample(world,null);
            assertEquals(Map.of("黝铜矿",1,"铜",1),stock.snapshot().ores());
            assertFalse(stock.snapshot().partial());
            stock.sample(world,null);
            assertTrue(stock.snapshot().cached());
            assertEquals(1,stock.snapshot().ores().get("黝铜矿"));
            stock.sample(world,new BlockPos3(-1,90,-2));
            assertEquals(new VeinStock.Snapshot(Map.of("黝铜矿",0,"铜",1),2,2,false),stock.snapshot());
            verify(left,never()).getBlock(14,90,14);
            verify(right,never()).getBlock(1,90,14);
        }
    }
}
