package com.gtnhrts.features.mining.automation;

import com.gtnhrts.features.mining.GtnhOreSimulator;
import com.gtnhrts.features.survival.FieldCare;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Rotation;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.AreaHarvest;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import net.minecraft.entity.item.EntityItem;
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

    @Test void usesTheWholeWestFaceAndFinishesWithoutInventoryReceipts() throws ReflectiveOperationException {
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
        var next = face.offset(1,0,0);
        var nextHit = new InputOverrideHandler.AimHit(new Rotation(-90,0),
                new MovingObjectPosition(3,32,0,4,Vec3.createVectorHelper(3,32.5,.5)));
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
                 when(outline.area()).thenReturn(new MiningArea(2,4,-1,2,31,33));
             });
             var swings = mockConstruction(MineBlockAction.class,withSettings().defaultAnswer(RETURNS_SELF),
                     (swing,context) -> {
                         var center = (BlockPos3)context.arguments().get(0);
                         when(swing.getPos()).thenReturn(center);
                         when(swing.onVeinFace(any(),eq(ForgeDirection.WEST))).thenAnswer(call -> {
                             var strike = AreaHarvest.check(mc,center,center.equals(face) ? hit : nextHit,hammer,call.getArgument(0));
                             assertNotNull(strike);
                             if (center.equals(face)) cut.add(face);
                             else cut.addAll(strike.blocks());
                             when(swing.strike()).thenReturn(strike);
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
            input.when(() -> InputOverrideHandler.findReachableBlockSideHit(mc,next,ForgeDirection.WEST,true)).thenReturn(nextHit);
            area.when(() -> AreaHarvest.kind(hammer)).thenReturn(AreaHarvest.Tool.HAMMER);
            var job = new MiningAction(mc,MiningRequest.parse("#minevein 2 32 0"));
            assertEquals(Status.RUNNING,job.tick(mc),job::getStatusText);
            assertEquals(1,swings.constructed().size(),job::getStatusText);
            assertEquals(1,job.cleared(),job::getStatusText);
            assertEquals(Status.RUNNING,job.tick(mc),job::getStatusText);
            assertEquals(2,swings.constructed().size(),job::getStatusText);
            verify(swings.constructed().get(0),times(1)).tick(mc);
            verify(world,never()).getEntitiesWithinAABB(eq(EntityItem.class),any());
            cut.addAll(swings.constructed().get(0).strike().blocks());
            assertEquals(2,job.strikes());
            var result = Status.RUNNING;
            for (int i=0; i<25 && result==Status.RUNNING; i++) result=job.tick(mc);
            assertEquals(Status.DONE,result,job::getStatusText);
            assertEquals(2,swings.constructed().size());
            assertEquals(18,job.mined());
            assertEquals(18,job.cleared());
            assertEquals(0,job.sealed());
        }
    }

    @Test void missingPickPausesButLowerTierPickBypassesJustThisOre() throws ReflectiveOperationException {
        var player = mc.thePlayer;
        var bounds = net.minecraft.entity.Entity.class.getField("boundingBox");
        bounds.setAccessible(true);
        bounds.set(player,AxisAlignedBB.getBoundingBox(0,32,0,.6,33.8,.6));
        var world = mc.theWorld;
        world.loadedTileEntityList = new java.util.ArrayList<>();
        var block = mock(BlockOre.class);
        when(block.getMaterial()).thenReturn(Material.rock);
        when(block.getHarvestTool(0)).thenReturn("pickaxe");
        when(block.getHarvestLevel(0)).thenReturn(6);
        when(world.blockExists(anyInt(),anyInt(),anyInt())).thenReturn(true);
        when(world.getBlock(anyInt(),anyInt(),anyInt())).thenReturn(block);
        when(world.canBlockSeeTheSky(anyInt(),anyInt(),anyInt())).thenReturn(true);
        var hit = new InputOverrideHandler.AimHit(new Rotation(-90,0),
                new MovingObjectPosition(2,32,0,4,Vec3.createVectorHelper(2,32.5,.5)));
        var feet = new BlockPos3(0,32,0);
        var access = mock(StorageAccessConfig.class);
        when(access.allowsFieldChange(any())).thenReturn(true);
        try (var navigation = mockStatic(NavigationEngine.class);
             var care = mockStatic(FieldCare.class);
             var loaded = mockStatic(GtnhOreSimulator.class);
             var permissions = mockStatic(StorageAccessConfig.class);
             var input = mockStatic(InputOverrideHandler.class);
             var survey = mockConstruction(VeinOutline.class,(outline,context) -> {
                 when(outline.scan(world)).thenReturn(true);
                 when(outline.area()).thenReturn(new MiningArea(2,4,0,1,32,32));
             })) {
            var engine = mock(NavigationEngine.class);
            when(engine.input()).thenReturn(mock(InputOverrideHandler.class));
            navigation.when(NavigationEngine::get).thenReturn(engine);
            permissions.when(StorageAccessConfig::get).thenReturn(access);
            loaded.when(() -> GtnhOreSimulator.isSurveyChunkLoaded(eq(world),anyInt(),anyInt())).thenReturn(true);
            input.when(() -> InputOverrideHandler.getPlayerFeet(player)).thenReturn(feet);
            input.when(() -> InputOverrideHandler.findReachableBlockSideHit(mc,face,ForgeDirection.WEST,true)).thenReturn(hit);
            var job = new MiningAction(mc,MiningRequest.parse("#minevein 2 32 0"));
            assertEquals(Status.FAILED,job.tick(mc),job::getStatusText);
            assertEquals("tool",job.code());
            assertTrue(job.skipped().isEmpty());
            var pick = new Item();
            pick.setHarvestLevel("pickaxe",5);
            player.inventory.mainInventory[0] = new ItemStack(pick);
            job.resume(mc);
            assertEquals(Status.RUNNING,job.tick(mc),job::getStatusText);
            assertFalse(job.paused());
            assertEquals("harvest_level",job.skipped().get(face));
            assertFalse(job.access(feet).permits(block,0,2,32,0));
            assertEquals(0,job.mined());
            assertEquals(0,job.cleared());
            assertEquals(Status.RUNNING,job.tick(mc),job::getStatusText);
            assertEquals(face.offset(1,0,0),job.focus());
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
            var report = job.pauseReport();
            assertTrue(report.stopped());
            assertFalse(report.reason().isBlank());
            assertFalse(report.advice().isBlank());
            assertTrue(report.detail().contains(job.stopPosition().toString()));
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
            assertNull(job.pauseReport());
            assertEquals("",job.code());
            job.requestPause();
            assertEquals(Status.FAILED,job.tick(mc));
            assertEquals("paused",job.code());
            assertFalse(job.pauseReport().stopped());
            assertNotSame(report,job.pauseReport());
        }
    }

    @Test void approachesAnUnloadedSurveyEdgeInShortStepsAndCanClearHostRock() {
        var world = mc.theWorld;
        var missing = new BlockPos3(-856,91,-1528);
        when(world.blockExists(anyInt(),anyInt(),anyInt())).thenReturn(true);
        var feet = new BlockPos3(-875,92,-1619);
        world.loadedTileEntityList = new java.util.ArrayList<>();
        var block = mock(BlockOre.class);
        when(world.getBlock(anyInt(),anyInt(),anyInt())).thenReturn(block);
        var engine = mock(NavigationEngine.class);
        try (var nav = mockStatic(NavigationEngine.class);
             var care = mockStatic(FieldCare.class);
             var loaded = mockStatic(GtnhOreSimulator.class);
             var input = mockStatic(InputOverrideHandler.class);
             var survey = mockConstruction(VeinOutline.class,(outline,context) ->
                     when(outline.missing()).thenReturn(missing))) {
            nav.when(NavigationEngine::get).thenReturn(engine);
            loaded.when(() -> GtnhOreSimulator.isSurveyChunkLoaded(eq(world),anyInt(),anyInt())).thenReturn(true);
            input.when(() -> InputOverrideHandler.getPlayerFeet(mc.thePlayer)).thenReturn(feet);
            var job = new MiningAction(mc,MiningRequest.parse("#minevein -872 91 -1583"));
            assertEquals(Status.RUNNING,job.tick(mc));
            verify(engine).setGoalAndPath(argThat(goal -> !goal.isInGoal(feet)
                    && goal.isInGoal(feet.offset(0,0,18))),eq(true),eq(false),eq(false));
            when(engine.getState()).thenReturn(NavigationEngine.State.FAILED);
            assertEquals(Status.FAILED,job.tick(mc));
            assertEquals("unloaded",job.code());
            assertTrue(job.getStatusText().contains(missing.toString()));
        }
    }

    @Test void aChangedLightSiteCanMoveButMissingTorchesMustPause() {
        var block = mock(BlockOre.class);
        var world = mc.theWorld;
        when(world.getBlock(face.x,face.y,face.z)).thenReturn(block);
        var access = mock(StorageAccessConfig.class);
        when(access.allowsFieldChange(face)).thenReturn(true);
        try (var nav = mockStatic(NavigationEngine.class);
             var permissions = mockStatic(StorageAccessConfig.class)) {
            var engine = mock(NavigationEngine.class);
            when(engine.input()).thenReturn(mock(InputOverrideHandler.class));
            nav.when(NavigationEngine::get).thenReturn(engine);
            permissions.when(StorageAccessConfig::get).thenReturn(access);
            var occupied = MineProtection.light(mc,face);
            assertEquals(Status.FAILED,occupied.tick(mc));
            assertEquals(face,occupied.unsupportedSite());
            assertTrue(occupied.lighting());
            when(world.isAirBlock(face.x,face.y,face.z)).thenReturn(true);
            var missing = MineProtection.light(mc,face);
            assertEquals(Status.FAILED,missing.tick(mc));
            assertNull(missing.unsupportedSite());
            assertNotEquals(occupied.getFailureReason(),missing.getFailureReason());
        }
    }

    @Test void aClosedMouthDoesNotWaitForAnExactInventoryDebit() throws ReflectiveOperationException {
        var seal = MineProtection.seal(mc,List.of(face));
        var block = mock(BlockOre.class);
        when(block.isNormalCube()).thenReturn(true);
        when(mc.theWorld.getBlock(face.x,face.y,face.z)).thenReturn(block);
        var expected = MineProtection.class.getDeclaredField("expected");
        expected.setAccessible(true);
        expected.set(seal,block);
        mc.thePlayer.inventory.mainInventory[0] = new ItemStack(ore,32);
        try (var navigation = mockStatic(NavigationEngine.class)) {
            var engine = mock(NavigationEngine.class);
            when(engine.input()).thenReturn(mock(InputOverrideHandler.class));
            navigation.when(NavigationEngine::get).thenReturn(engine);
            assertEquals(Status.DONE,seal.tick(mc));
            assertEquals(face,seal.lastSealed());
        }
    }

    @Test void doesNotTurnBackUntilTheRowEndsAndSweepsOnlyThisRow() {
        var route = new VeinLayerCursor(new MiningArea(2,86,-1,4,28,33));
        var drops = new MiningDrops();
        for (int x = 2; x < 86; x++) {
            var center = new BlockPos3(x,32,0);
            assertEquals(center,route.current());
            drops.broken(center,route.row());
            for (int i=0; i<9; i++) {
                assertFalse(drops.due(route.row()));
                route.advance(true);
            }
        }
        assertTrue(drops.due(route.row()));
        assertTrue(drops.onPath(new BlockPos3(2,31,-1)));
        assertTrue(drops.onPath(new BlockPos3(85,32,1)));
        assertFalse(drops.onPath(new BlockPos3(2,31,2)));
        assertFalse(drops.onPath(new BlockPos3(2,28,1)));
        assertTrue(drops.due(null));
        verifyNoInteractions(mc.theWorld);
        assertEquals(new MiningArea(2,86,2,4,31,33),route.row());
    }

    @Test void skipsOnlyTheThreeBulkBlocksOnTheWayBack() {
        var drop = mock(EntityItem.class);
        when(drop.getEntityItem()).thenReturn(new ItemStack(ore,32));
        try (var items = mockStatic(ItemKeyAdapter.class)) {
            for (String id : List.of("minecraft:netherrack","minecraft:cobblestone","minecraft:stone")) {
                items.when(() -> ItemKeyAdapter.getCachedRegistryId(ore)).thenReturn(id);
                assertFalse(MiningDrops.wanted(drop),id);
            }
            for (String id : List.of("gregtech:gt.blockores","minecraft:gravel","minecraft:quartz","mod:stone")) {
                items.when(() -> ItemKeyAdapter.getCachedRegistryId(ore)).thenReturn(id);
                assertTrue(MiningDrops.wanted(drop),id);
            }
        }
    }

    @Test void aRowWithNoRemainingItemsDoesNotWaitOrRequireAReceipt() {
        var drops = new MiningDrops();
        drops.broken(face,new MiningArea(2,86,-1,2,31,33));
        try (var navigation = mockStatic(NavigationEngine.class)) {
            navigation.when(NavigationEngine::get).thenReturn(mock(NavigationEngine.class));
            assertEquals(Status.DONE,drops.sweep(mc));
            assertFalse(drops.pending());
        }
    }

    @Test void movingToTheNextBandAlsoFinishesTheLastShortRow() {
        var route = new VeinLayerCursor(new MiningArea(-3,2,-2,2,28,33));
        for (int i=0; i<45; i++) route.advance(false);
        assertEquals(new MiningArea(-3,2,1,2,31,33),route.row());
        var drops = new MiningDrops();
        drops.broken(route.current(),route.row());
        for (int i=0; i<15; i++) route.advance(false);
        assertTrue(drops.due(route.row()));
        assertEquals(new MiningArea(-3,2,-2,1,28,30),route.row());
    }

    @Test void anUnsupportedMouthKeepsBothTheHammerAndTheRouteOutOfTheOpening() {
        var safety = new MiningSafety(true);
        safety.bypassOpening(face);
        var access = new MiningAction.Access(safety.bypass,Set.of(),null,30,null);
        for (var pos : List.of(face,face.up(),face.down(),face.offset(1,0,0))) {
            assertTrue(safety.protectedAt(mc.theWorld,pos));
            assertTrue(access.dangerous(pos.x,pos.y,pos.z));
        }
        assertFalse(access.dangerous(face.x+2,face.y,face.z));
        assertEquals(0,safety.sealed);
    }

    @Test void pathCanOpenNaturalOreInsideTheCurrentLayerOnly() {
        var layer = new MiningArea(-3,8,0,3,31,33);
        var access = new MiningAction.Access(Set.of(),Set.of(),face,31,layer);
        var rock = mock(BlockOre.class);
        when(rock.getMaterial()).thenReturn(Material.ground);
        assertTrue(access.permits(rock,0,3,32,0));
        assertFalse(access.permits(rock,0,3,30,0));
        assertFalse(access.permits(rock,0,3,32,3));
        assertFalse(access.permits(rock,0,2,32,0));
    }

    @Test void keepsWallsCurrentTargetLowerLayersAndSpawnerRangeOutOfAccessPaths() {
        var cage = face.offset(11,0,0);
        var access = new MiningAction.Access(Set.of(face.down()),Set.of(cage),face,31,null);
        assertTrue(access.dangerous(cage.x-5,32,0));
        assertFalse(access.dangerous(cage.x-6,32,0));
        assertFalse(access.permits(null,0,2,31,0));
        assertFalse(access.permits(null,0,2,32,0));
        assertFalse(access.permits(null,0,0,30,0));
        assertFalse(access.permits(null,0,cage.x+2,32,0));
    }
}
