package com.gtnhrts.features.mining.automation;

import com.gtnhrts.features.mining.GtnhOreSimulator;
import com.gtnhrts.features.survival.FieldCare;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Rotation;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.AreaHarvest;
import com.gtnhrts.production.execution.actions.MineBlockAction;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.block.BlockOre;
import net.minecraft.block.material.Material;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraftforge.common.util.ForgeDirection;
import com.gtnhrts.navigation.command.MiningRequest;
import com.gtnhrts.production.execution.actions.IExecutionStep.Status;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MiningActionTest {
    private final Minecraft mc = mock(Minecraft.class);
    private final Item ore = new Item();
    private final BlockPos3 face = new BlockPos3(2,32,0);

    MiningActionTest() {
        var player = mc.thePlayer = mock(EntityClientPlayerMP.class);
        player.inventory = new InventoryPlayer(player);
        player.capabilities = new PlayerCapabilities();
        player.posY = 32;
        player.onGround = true;
        mc.theWorld = mock(WorldClient.class);
    }

    private EntityItem drop(int id, int amount) {
        var entity = mock(EntityItem.class);
        entity.posY = 32;
        when(entity.getEntityId()).thenReturn(id);
        when(entity.getEntityItem()).thenReturn(new ItemStack(ore,amount));
        return entity;
    }

    @Test void usesTheWholeWestFaceAndWaitsForAllNineDropsBeforeFinishing() throws ReflectiveOperationException {
        var player = mc.thePlayer;
        var bounds = net.minecraft.entity.Entity.class.getField("boundingBox");
        bounds.setAccessible(true);
        bounds.set(player,AxisAlignedBB.getBoundingBox(0,31,0,.6,32.8,.6));
        var hammer = new ItemStack(new Item());
        var tool = new NBTTagCompound();
        tool.setInteger("TotalDurability",1000);
        hammer.setTagInfo("InfiTool",tool);
        player.inventory.mainInventory[0] = hammer;
        var world = mc.theWorld;
        world.loadedTileEntityList = new java.util.ArrayList<>();
        var block = mock(BlockOre.class);
        when(block.getMaterial()).thenReturn(Material.ground);
        when(world.blockExists(anyInt(),anyInt(),anyInt())).thenReturn(true);
        when(world.getBlock(anyInt(),anyInt(),anyInt())).thenReturn(block);
        when(world.canBlockSeeTheSky(anyInt(),anyInt(),anyInt())).thenReturn(true);
        var hit = new InputOverrideHandler.AimHit(new Rotation(-90,0),
                new MovingObjectPosition(2,32,0,4,Vec3.createVectorHelper(2,32.5,.5)));
        var access = mock(StorageAccessConfig.class);
        when(access.allowsFieldChange(any())).thenReturn(true);
        var cut = new java.util.HashSet<BlockPos3>();
        when(world.isAirBlock(anyInt(),anyInt(),anyInt())).thenAnswer(call ->
                cut.contains(new BlockPos3(call.getArgument(0),call.getArgument(1),call.getArgument(2))));
        try (var navigation = mockStatic(NavigationEngine.class);
             var care = mockStatic(FieldCare.class);
             var loaded = mockStatic(GtnhOreSimulator.class);
             var permissions = mockStatic(StorageAccessConfig.class);
             var input = mockStatic(InputOverrideHandler.class);
             var area = mockStatic(AreaHarvest.class,CALLS_REAL_METHODS);
             var survey = mockConstruction(VeinOutline.class,(outline,context) -> {
                 when(outline.scan(world)).thenReturn(true);
                 when(outline.area()).thenReturn(new MiningArea(2,3,-1,2,31,33));
             });
             var swings = mockConstruction(MineBlockAction.class,withSettings().defaultAnswer(RETURNS_SELF),
                     (swing,context) -> {
                         when(swing.getPos()).thenReturn(face);
                         when(swing.onVeinFace(any(),eq(ForgeDirection.WEST))).thenAnswer(call -> {
                             var strike = AreaHarvest.check(mc,face,hit,hammer,call.getArgument(0));
                             assertNotNull(strike);
                             cut.addAll(strike.blocks());
                             when(swing.clearedArea(world)).thenReturn(strike.blocks());
                             when(swing.targets()).thenReturn(strike.targets());
                             return swing;
                         });
                         when(swing.tick(mc)).thenReturn(Status.DONE);
                     })) {
            navigation.when(NavigationEngine::get).thenReturn(mock(NavigationEngine.class));
            permissions.when(StorageAccessConfig::get).thenReturn(access);
            loaded.when(() -> GtnhOreSimulator.isSurveyChunkLoaded(eq(world),anyInt(),anyInt())).thenReturn(true);
            input.when(() -> InputOverrideHandler.getPlayerFeet(player)).thenReturn(new BlockPos3(0,31,0));
            input.when(() -> InputOverrideHandler.findReachableBlockSideHit(mc,face,ForgeDirection.WEST,true)).thenReturn(hit);
            area.when(() -> AreaHarvest.kind(hammer)).thenReturn(AreaHarvest.Tool.HAMMER);
            var job = new MiningAction(mc,MiningRequest.parse("#minevein 2 32 0"));
            assertEquals(Status.RUNNING,job.tick(mc),job::getStatusText);
            assertEquals(1,swings.constructed().size(),job::getStatusText);
            assertEquals(9,job.cleared(),job::getStatusText);
            assertEquals(9,job.mined());
            assertEquals(1,job.strikes());
            job.pickup(drop(2,9));
            assertEquals(Status.RUNNING,job.tick(mc));
            assertEquals(9,job.missing());
            player.inventory.mainInventory[1] = new ItemStack(ore,9);
            var result = Status.RUNNING;
            for (int i=0; i<25 && result==Status.RUNNING; i++) result=job.tick(mc);
            assertEquals(Status.DONE,result,job::getStatusText);
            assertEquals(9,job.received());
            assertEquals(0,job.missing());
            assertEquals(1,swings.constructed().size());
        }
    }

    @Test void fullBagReleasesControlAndResumeRequiresFreeSpaceAtTheOriginalMine() {
        try (var navigation = mockStatic(NavigationEngine.class)) {
            var engine = mock(NavigationEngine.class);
            navigation.when(NavigationEngine::get).thenReturn(engine);
            var job = new MiningAction(mc,MiningRequest.parse("#minevein ore:Coal"));
            Arrays.fill(mc.thePlayer.inventory.mainInventory,new ItemStack(ore,64));
            assertEquals(Status.FAILED,job.tick(mc));
            verify(engine).cancel();
            assertTrue(job.paused());
            assertEquals("inventory_full",job.code());
            assertThrows(IllegalArgumentException.class,() -> job.resume(mc));
            mc.thePlayer.inventory.mainInventory[15] = null;
            mc.thePlayer.posX = 64;
            assertThrows(IllegalArgumentException.class,() -> job.resume(mc));
            mc.thePlayer.posX = 1;
            mc.thePlayer.dimension = -1;
            assertThrows(IllegalArgumentException.class,() -> job.resume(mc));
            mc.thePlayer.dimension = 0;
            job.resume(mc);
            assertFalse(job.paused());
            assertEquals("",job.code());
            job.requestPause();
            assertEquals(Status.FAILED,job.tick(mc));
            assertEquals("paused",job.code());
        }
    }

    @Test void pickupBetweenWorldTicksStillRequiresInventoryCredit() {
        var drops = new MiningDrops();
        drops.begin(mc,face);
        drops.pickup(drop(4,3));
        drops.observe(mc);
        assertEquals(3,drops.missing());
        assertEquals(0,drops.received());
        mc.thePlayer.inventory.mainInventory[14] = new ItemStack(ore,3);
        drops.observe(mc);
        assertEquals(0,drops.missing());
        assertEquals(3,drops.received());
        assertEquals(Status.RUNNING,drops.sweep(mc,true));
        for (int i=0; i<10; i++) drops.observe(mc);
        assertEquals(Status.DONE,drops.sweep(mc,true));
        assertFalse(drops.pending());
        assertEquals(3,drops.received());
    }

    @Test void mergesNewDropsAndRetainsShortfallAcrossUnloadAndResume() {
        var drops = new MiningDrops();
        mc.thePlayer.inventory.mainInventory[10] = new ItemStack(ore,60);
        drops.begin(mc,face);
        var a = drop(1,2);
        var b = drop(2,3);
        var far = drop(3,10);
        far.posX = 11;
        when(mc.theWorld.getEntitiesWithinAABB(eq(EntityItem.class),any())).thenReturn(List.of(a,b,far));
        drops.observe(mc);
        assertEquals(5,drops.missing());
        var merged = drop(2,5);
        when(mc.theWorld.getEntitiesWithinAABB(eq(EntityItem.class),any())).thenReturn(List.of(merged));
        drops.observe(mc);
        assertEquals(5,drops.missing());
        when(mc.theWorld.getEntitiesWithinAABB(eq(EntityItem.class),any())).thenReturn(List.of());
        mc.thePlayer.inventory.mainInventory[10].stackSize = 64;
        drops.observe(mc);
        assertEquals(4,drops.received());
        assertEquals(1,drops.missing());
        drops.pause(mc);
        mc.thePlayer.inventory.mainInventory[10] = null;
        drops.snapshot(mc);
        drops.observe(mc);
        assertEquals(1,drops.missing());
        for (int i=0; i<20; i++) assertEquals(Status.RUNNING,drops.sweep(mc,true));
        assertEquals(Status.FAILED,drops.sweep(mc,true));
        mc.thePlayer.inventory.mainInventory[15] = new ItemStack(ore);
        drops.observe(mc);
        assertEquals(0,drops.missing());
        assertEquals(5,drops.received());
    }

    @Test void keepsWallsCurrentTargetLowerLayersAndSpawnerRangeOutOfAccessPaths() {
        var cage = face.offset(11,0,0);
        var access = new MiningAction.Access(Set.of(face.down()),Set.of(cage),face,31);
        assertTrue(access.dangerous(cage.x-5,32,0));
        assertFalse(access.dangerous(cage.x-6,32,0));
        assertFalse(access.permits(null,2,31,0));
        assertFalse(access.permits(null,2,32,0));
        assertFalse(access.permits(null,0,30,0));
        assertFalse(access.permits(null,cage.x+2,32,0));
    }
}
