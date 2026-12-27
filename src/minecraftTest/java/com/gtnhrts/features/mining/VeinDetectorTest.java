package com.gtnhrts.features.mining;

import com.gtnhrts.features.mining.VeinSurvey.Cell;
import com.gtnhrts.features.mining.seedcracker.WorldFeatureScanner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VeinDetectorTest {
    @Test void aProviderReportingEveryChunkDoesNotTurnPlaceholdersIntoSurveyResults() {
        var mc = mock(Minecraft.class);
        mc.gameSettings = mock(GameSettings.class);
        mc.thePlayer = mock(EntityClientPlayerMP.class);
        mc.thePlayer.posX = -.25;
        mc.thePlayer.posZ = -16.25;
        var world = mc.theWorld = mock(WorldClient.class);
        var provider = mock(IChunkProvider.class);
        when(world.getChunkProvider()).thenReturn(provider);
        when(provider.chunkExists(anyInt(), anyInt())).thenReturn(true);
        var empty = mock(EmptyChunk.class);
        empty.isChunkLoaded = true;
        when(world.getChunkFromChunkCoords(anyInt(), anyInt())).thenReturn(empty);
        var chunk = mock(Chunk.class);
        when(chunk.getBlockStorageArray()).thenReturn(new ExtendedBlockStorage[16]);
        when(world.getChunkFromChunkCoords(-1, -2)).thenReturn(chunk);
        var detector = new VeinDetector();
        var history = new WorldFeatureScanner();
        detector.tick(mc, "Overworld", history);
        assertEquals(0, detector.loadedCount());
        chunk.isChunkLoaded = true;
        for (int i = 0; i < 10; i++) detector.tick(mc, "Overworld", history);
        assertEquals(1, detector.loadedCount());
        assertTrue(detector.scanned(new Cell(-1, -2)));
        assertTrue(detector.visible().isEmpty());
        verify(empty, never()).getBlockStorageArray();
        chunk.isChunkLoaded = false;
        for (int i = 0; i < 10; i++) detector.tick(mc, "Overworld", history);
        assertFalse(detector.scanned(new Cell(-1, -2)));
        assertEquals(0, detector.loadedCount());
    }
}
