package com.gtnhrts.features.mining.automation;

import com.gtnhrts.production.execution.actions.MineBlockAction;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.Block;
import net.minecraft.block.BlockOre;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.player.PlayerCapabilities;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.gtnhrts.production.execution.actions.IExecutionStep.Status.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ObservedVeinSyncTest {
    private final Minecraft mc = mock(Minecraft.class);
    private final WorldClient world = mock(WorldClient.class);
    private final BlockOre ore = mock(BlockOre.class);
    private final Block air = mock(Block.class);
    private final BlockPos3 target = new BlockPos3(1, 29, 0);
    private final StorageAccessConfig access = mock(StorageAccessConfig.class);

    ObservedVeinSyncTest() {
        var player = mc.thePlayer = mock(EntityClientPlayerMP.class);
        player.capabilities = new PlayerCapabilities();
        player.posY = 29;
        mc.theWorld = world;
        when(air.getMaterial()).thenReturn(Material.air);
        when(world.blockExists(anyInt(), anyInt(), anyInt())).thenReturn(true);
        when(world.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(air);
        when(world.getBlock(1, 29, 0)).thenReturn(ore);
        when(world.isAirBlock(1, 30, 0)).thenReturn(true);
        when(access.allowsFieldChange(target)).thenReturn(true);
    }

    private void replay(java.util.function.Consumer<ObservedVeinAction> check) {
        try (var permissions = mockStatic(StorageAccessConfig.class);
             var swings = mockConstruction(MineBlockAction.class, withSettings().defaultAnswer(RETURNS_SELF),
                     (step, context) -> {
                         when(step.tick(mc)).thenReturn(DONE);
                         when(step.targets()).thenReturn(List.of(target));
                     })) {
            permissions.when(StorageAccessConfig::get).thenReturn(access);
            var vein = ObservedVeinAction.find(mc, target, 1);
            assertNotNull(vein);
            assertEquals(RUNNING, vein.tick(mc), vein::getFailureReason);
            check.accept(vein);
            assertEquals(1, swings.constructed().size());
            verify(swings.constructed().get(0), times(1)).tick(mc);
        }
    }

    @Test void waitsForTheMinedBlockToSettleWithoutBreakingItTwice() {
        replay(vein -> {
            assertEquals(RUNNING, vein.tick(mc), vein::getFailureReason);
            when(world.blockExists(anyInt(), anyInt(), anyInt())).thenReturn(false);
            when(world.blockExists(1, 29, 0)).thenReturn(true);
            when(world.getBlock(1, 29, 0)).thenReturn(air);
            when(world.isAirBlock(1, 29, 0)).thenReturn(true);
            assertEquals(RUNNING, vein.tick(mc), vein::getFailureReason);
            assertTrue(vein.getStatusText().contains("1"), vein::getStatusText);
        });
    }

    @Test void unchangedExplicitTargetTimesOutWithoutCreditingOrChangingTargets() {
        replay(vein -> {
            var state = RUNNING;
            for (int i = 0; i < 20 && state == RUNNING; i++) state = vein.tick(mc);
            assertEquals(FAILED, state);
            assertTrue(vein.getFailureReason().contains(target.toString()));
            assertEquals(target, vein.focus());
            assertFalse(vein.getStatusText().contains("1"));
        });
    }

    @Test void unloadedChunkCannotConfirmTheLastSwing() {
        replay(vein -> {
            when(world.blockExists(1, 29, 0)).thenReturn(false);
            when(world.isAirBlock(1, 29, 0)).thenReturn(true);
            assertEquals(FAILED, vein.tick(mc));
            assertFalse(vein.getStatusText().contains("1"));
        });
    }

    @Test void automaticSearchSkipsAnUnconfirmedBlockOnlyAfterTheGracePeriod() {
        var other = new BlockPos3(-2, 29, 0);
        when(world.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(ore);
        when(ore.getMaterial()).thenReturn(Material.rock);
        when(world.isAirBlock(-2, 30, 0)).thenReturn(true);
        when(access.allowsFieldChange(other)).thenReturn(true);
        try (var permissions = mockStatic(StorageAccessConfig.class);
             var swings = mockConstruction(MineBlockAction.class, withSettings().defaultAnswer(RETURNS_SELF),
                     (step, context) -> when(step.tick(mc)).thenReturn(DONE))) {
            permissions.when(StorageAccessConfig::get).thenReturn(access);
            var vein = ObservedVeinAction.find(mc, null, 1);
            assertNotNull(vein);
            for (int tick = 0; tick < 9; tick++) {
                assertEquals(RUNNING, vein.tick(mc), vein::getFailureReason);
                assertEquals(target, vein.focus());
            }
            for (int tick = 0; tick < 6 && swings.constructed().size() < 2; tick++)
                assertEquals(RUNNING, vein.tick(mc), vein::getFailureReason);
            assertEquals(other, vein.focus());
            assertEquals(2, swings.constructed().size());
            verify(swings.constructed().get(0), times(1)).tick(mc);
            verify(swings.constructed().get(1), times(1)).tick(mc);
        }
    }
}
