package com.gtnhrts.navigation.pathing;

import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.world.BlockPos3;
import cpw.mods.fml.common.Loader;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.block.BlockCauldron;
import net.minecraft.block.BlockLadder;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.util.AxisAlignedBB;
import org.junit.jupiter.api.Test;

import static com.gtnhrts.navigation.control.InputOverrideHandler.Input.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LadderMovementTest {
    private final Minecraft mc = mock(Minecraft.class);
    private final EntityClientPlayerMP player = mc.thePlayer = mock(EntityClientPlayerMP.class);
    private final WorldClient world = mc.theWorld = mock(WorldClient.class);
    private final InputOverrideHandler input = new InputOverrideHandler();
    private final BlockPos3 base = new BlockPos3(0, 140, 0);
    private final PathResult path = new PathResult(List.of(base, base.up(), base.up(2), base.up(3)),
            List.of(MoveType.PILLAR_UP, MoveType.PILLAR_UP, MoveType.PILLAR_UP),
            Goals.block(base.up(3)), true, 4, 0);
    private final PathExecutor exec = new PathExecutor(path, false, false, false);

    LadderMovementTest() throws Exception {
        var floor = mock(BlockCauldron.class);
        var ladder = mock(BlockLadder.class);
        var air = mock(Block.class);
        when(floor.getMaterial()).thenReturn(Material.iron);
        when(ladder.getMaterial()).thenReturn(Material.circuits);
        when(air.getMaterial()).thenReturn(Material.air);
        when(world.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(air);
        when(world.getBlock(0, 140, 0)).thenReturn(floor);
        for (int y = 141; y <= 143; y++) when(world.getBlock(0, y, 0)).thenReturn(ladder);
        player.worldObj = world;
        player.capabilities = new PlayerCapabilities();
        player.posX = 0.4875;
        player.posZ = 0.502;
        player.stepHeight = 0.5F;
        var bounds = Entity.class.getDeclaredField("boundingBox");
        bounds.setAccessible(true);
        bounds.set(player, AxisAlignedBB.getBoundingBox(.18, 140.3125, .2, .78, 142.1125, .8));
    }

    private void tick(double height, boolean ground, boolean ladder) {
        player.boundingBox.minY = height;
        player.onGround = ground;
        when(player.isOnLadder()).thenReturn(ladder);
        exec.tick(mc, input);
        assertFalse(exec.isFailed());
    }

    @Test void climbsOutOfTheRecessWithoutWalkingOffTheLadder() {
        try (var loader = mockStatic(Loader.class)) {
            for (double y : new double[]{140.3125, 140.7325, 141.07, 141.33, 141.52, 141.76, 142.02}) {
                tick(y, y == 140.3125, y >= 141);
                assertTrue(input.isForced(JUMP), "jump at " + y);
                assertFalse(input.isForced(MOVE_FORWARD), "forward at " + y);
            }
            tick(143, false, true);
            assertTrue(exec.isFinished());
            assertFalse(input.isForced(JUMP));
        }
    }

    @Test void stillApproachesTheLadderFromOutsideItsColumn() {
        try (var loader = mockStatic(Loader.class)) {
            player.posX = 1.12;
            tick(140.3125, true, false);
            assertTrue(input.isForced(MOVE_FORWARD));
        }
    }

    @Test void aNewCeilingAboveTheLadderPreventsJumping() {
        try (var loader = mockStatic(Loader.class)) {
            var ceiling = mock(Block.class);
            when(ceiling.getMaterial()).thenReturn(Material.rock);
            when(world.getBlock(0, 142, 0)).thenReturn(ceiling);
            player.onGround = true;
            exec.tick(mc, input);
            assertTrue(exec.isFailed());
            assertFalse(input.isForced(JUMP));
        }
    }

    @Test void walkingOnlyAreasCannotEnableLadderJumping() {
        try (var loader = mockStatic(Loader.class)) {
            input.setWalkOnly(true);
            player.onGround = true;
            exec.tick(mc, input);
            assertTrue(exec.isFailed());
            assertFalse(input.isForced(JUMP));
            assertFalse(input.isForced(MOVE_FORWARD));
        }
    }
}
