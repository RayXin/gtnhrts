package com.gtnhrts.navigation.command;

import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goal;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.world.BlockPos3;
import cpw.mods.fml.common.Loader;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.event.ClickEvent;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.IChatComponent;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScoutTest {
    private final BlockPos3 origin = new BlockPos3(-1,64,-1);

    @BeforeAll static void setup() {
        if (Block.blockRegistry.containsKey("minecraft:stone")) return;
        try (var fml = mockStatic(Loader.class)) {
            var loader = mock(Loader.class);
            fml.when(Loader::instance).thenReturn(loader);
            Block.registerBlocks();
        }
    }

    @Test void syntaxAndLocalTabCompletion() {
        assertTrue(BaritoneCommands.local("  #FIND stone"));
        assertFalse(BaritoneCommands.local("go #find"));
        assertFalse(BaritoneCommands.local("/rts mine"));
        assertFalse(BaritoneCommands.local("#123"));
        assertEquals(List.of("#follow"),BaritoneCommands.complete("#fol"));
        assertEquals(List.of("#mine","#minevein"),BaritoneCommands.complete("#min"));
        assertTrue(BaritoneCommands.complete("#mine iron_ore --t").contains("--torch"));
        assertTrue(BaritoneCommands.complete("#find diamon").contains("minecraft:diamond_ore"));
        assertTrue(BaritoneCommands.complete("#find entity co").contains("Cow"));
        assertEquals(ScoutRequest.Kind.PLAYER, ScoutRequest.parse("#follow player Alex",origin).kind());
        assertEquals(ScoutRequest.Action.STOP, ScoutRequest.parse("#cancel",origin).action());
        assertEquals(Goals.xz(-11,8),ScoutRequest.parse("#goto ~-10 8",origin).destination());
        assertEquals(Goals.block(new BlockPos3(-3,64,5)),ScoutRequest.parse("#goto -3 ~ ~6",origin).destination());
        for (String bad : List.of("#goto ~","0","#find -r 3","#goto 1 256 2","#search pig -r 257",
                "#follow block water","#find machine -3","#goto result 0","#goto 5 not-a-number","#find chest -r 0"))
            assertThrows(IllegalArgumentException.class,() -> ScoutRequest.parse(bad,origin),bad);
    }

    private static Chunk chunk(WorldClient world, int x, int z) {
        var c = new Chunk(world,x,z);
        c.isChunkLoaded = true;
        when(world.getChunkFromChunkCoords(x,z)).thenReturn(c);
        return c;
    }

    private static void set(Chunk c, int x, int y, int z, String type, int metadata) {
        var a = c.getBlockStorageArray();
        if (a[y>>4] == null) a[y>>4] = new ExtendedBlockStorage(y & ~15,true);
        a[y>>4].func_150818_a(x&15,y&15,z&15,Block.getBlockFromName("minecraft:"+type));
        a[y>>4].setExtBlockMetadata(x&15,y&15,z&15,metadata);
        // As in Chunk.fillChunk, recount the section from its IDs. Other tests can load Blocks.air before bootstrap.
        a[y>>4].removeInvalidBlocks();
    }

    private ScoutScan scan(WorldClient world, String command) {
        var scan = new ScoutScan(ScoutRequest.parse(command,origin),origin);
        int frames = 0;
        do {
            assertTrue(frames++ < 300);
            scan.advance(world,null);
        } while (!scan.complete());
        return scan;
    }

    @Test void miningScanExcludesSkippedCellsAndRefillsFromTheNearestRemainingBlocks() {
        var world = mock(WorldClient.class);
        var a = chunk(world,-1,-1);
        for (int i=1; i<=11; i++) set(a,-i,64,-1,"iron_ore",0);
        set(a,-1,65,-1,"wool",4);
        var skip = new java.util.HashSet<BlockPos3>();
        skip.add(origin);
        var scan = ScoutScan.mining(List.of("wool@4"),origin,
                (b,m) -> b == Block.getBlockFromName("minecraft:iron_ore"),p -> !skip.contains(p));
        while (!scan.complete()) scan.advance(world,null);
        assertEquals(8,scan.candidates().size());
        assertTrue(scan.candidates().contains(origin.up()));
        assertFalse(scan.candidates().contains(origin));
        skip.addAll(scan.candidates());
        scan.restart(new BlockPos3(-11,64,-1));
        while (!scan.complete()) scan.advance(world,null);
        assertEquals(List.of(new BlockPos3(-11,64,-1),new BlockPos3(-10,64,-1),new BlockPos3(-9,64,-1)),
                scan.candidates());
    }

    @Test void actualChunkSectionsRespectNegativeBoundariesWorldHeightMetadataAndUnloadedChunks() {
        var world = mock(WorldClient.class);
        var empty = new EmptyChunk(world,0,0);
        empty.isChunkLoaded = true;
        when(world.getChunkFromChunkCoords(anyInt(),anyInt())).thenReturn(empty);
        var a = chunk(world,-1,-1);
        var b = chunk(world,0,-1);
        set(a,-3,64,-1,"wool",4);
        set(a,-1,64,-1,"wool",1);
        set(a,-1,255,-2,"wool",4);
        set(b,0,64,-1,"wool",4);
        set(b,2,64,-1,"wool",4);
        var s = scan(world,"#find minecraft:wool@4 -r 2");
        assertEquals(2,s.loadedCount());
        assertEquals(2,s.missingCount());
        assertEquals(List.of(new BlockPos3(0,64,-1),new BlockPos3(-3,64,-1),new BlockPos3(-1,255,-2)),
                s.results().stream().map(ScoutScan.Hit::pos).toList());
        assertTrue(s.results().get(0).valid(world));
        set(b,0,64,-1,"wool",2);
        assertFalse(s.results().get(0).valid(world));
        b.isChunkLoaded=false;
        assertEquals(3,scan(world,"#find wool -r 2").results().size());
    }

    @Test void boundsResultsAndRechecksBeforeSelecting() {
        var world = mock(WorldClient.class);
        var c = chunk(world,-1,-1);
        for (int i=1;i<=16;i++) set(c,-i,64,-1,"chest",2);
        var s = scan(world,"#find chest");
        assertEquals(8,s.results().size());
        assertEquals(new BlockPos3(-8,64,-1),s.results().get(7).pos());
        c.isChunkLoaded=false;
        assertFalse(s.results().get(0).valid(world));
        assertThrows(IllegalArgumentException.class,()->scan(world,"#find no:such_block"));
    }

    @Test void machineIdIsIndependentOfWorldMetadataAtNegativeCoordinates() {
        var world = mock(WorldClient.class);
        var c = chunk(world,-1,-1);
        set(c,-3,64,-7,"chest",4);
        var tile = mock(TileEntity.class, withSettings().extraInterfaces(IGregTechTileEntity.class)
                .defaultAnswer(call -> call.getMethod().getName().equals("getMetaTileID")
                        ? 301 : RETURNS_DEFAULTS.answer(call)));
        c.chunkTileEntityMap.put(new ChunkPosition(13,64,9),tile);
        var hit = scan(world,"#find machine 301 -r 16").results().get(0);
        assertEquals(new BlockPos3(-3,64,-7),hit.pos());
        assertEquals(4,hit.meta());
        assertEquals("GT #301",hit.label());
        assertTrue(scan(world,"#find machine 4").results().isEmpty());
        c.chunkTileEntityMap.clear();
        assertFalse(hit.valid(world));
    }

    @Test void clickOnlySuggestsTheCommandAndDimensionChangeExpiresIt() {
        var mc = mock(Minecraft.class);
        mc.theWorld = mock(WorldClient.class);
        mc.thePlayer = mock(EntityClientPlayerMP.class);
        set(chunk(mc.theWorld,0,0),1,64,2,"chest",2);
        var commands = new BaritoneCommands();
        commands.submit(mc,"#find chest -r 8");
        for (int i=0;i<75;i++) commands.tick(mc);
        var messages = ArgumentCaptor.forClass(IChatComponent.class);
        verify(mc.thePlayer,atLeast(3)).addChatMessage(messages.capture());
        var event = messages.getValue().getChatStyle().getChatClickEvent();
        assertEquals(ClickEvent.Action.SUGGEST_COMMAND,event.getAction());
        assertTrue(messages.getValue().getChatStyle().getChatHoverEvent().getValue()
                .getUnformattedText().contains("minecraft:chest@2"));
        assertFalse(commands.moving());
        mc.thePlayer.dimension++;
        commands.submit(mc,event.getValue());
        assertFalse(commands.moving());
        verify(mc.thePlayer,never()).sendChatMessage(anyString());
    }

    @Test void movingEntityRepathsAndNeverFollowsAReusedId() {
        var world = mock(WorldClient.class);
        var cow = new EntityCow(null);
        cow.setPosition(.5,64,-.5);
        world.loadedEntityList = new ArrayList<>(List.of(cow));
        when(world.getEntityByID(cow.getEntityId())).thenReturn(cow);
        var nav = mock(NavigationEngine.class);
        var trip = new ScoutTrip(ScoutRequest.parse("#follow entity cow",origin),origin,null,nav,s -> {});
        assertTrue(trip.tick(world,null,origin));
        verify(nav).setGoalAndPath(eq(Goals.near(new BlockPos3(0,64,-1),2)),eq(false),eq(false),eq(false));
        when(nav.getState()).thenReturn(NavigationEngine.State.ARRIVED);
        assertTrue(trip.tick(world,null,origin));
        cow.setPosition(7,64,-.1);
        assertTrue(trip.tick(world,null,origin));
        verify(nav).setGoalAndPath(eq(Goals.near(new BlockPos3(7,64,-1),2)),eq(false),eq(false),eq(false));
        when(world.getEntityByID(cow.getEntityId())).thenReturn(mock(EntityCow.class));
        assertFalse(trip.tick(world,null,origin));
    }

    @Test void walkingBetweenPatrolPointsKeepsLookingForNewEntities() {
        var world = mock(WorldClient.class);
        world.loadedEntityList = new ArrayList<>();
        var nav = mock(NavigationEngine.class);
        when(nav.ownsGoal(any(Goal.class))).thenReturn(true);
        var trip = new ScoutTrip(ScoutRequest.parse("#search entity cow -r 64",origin),origin,null,nav,s -> {});
        for (int i=0;i<25;i++) assertTrue(trip.tick(world,null,origin));
        verify(nav,times(1)).setGoalAndPath(any(Goals.GoalXZ.class),eq(false),eq(false),eq(false));
        var cow = new EntityCow(null);
        cow.setPosition(13.5,65,-.5);
        world.loadedEntityList.add(cow);
        when(world.getEntityByID(cow.getEntityId())).thenReturn(cow);
        for (int i=0;i<10;i++) assertTrue(trip.tick(world,null,origin));
        verify(nav).setGoalAndPath(eq(Goals.near(new BlockPos3(13,65,-1),2)),eq(false),eq(false),eq(false));
        verify(nav).cancel();
        cow.setPosition(70,65,-.5);
        assertFalse(trip.tick(world,null,origin));
    }

    @Test void pauseAndResumeBlockRouteRecheckReachabilityEvenAtCloseRange() {
        var world = mock(WorldClient.class);
        set(chunk(world,0,-1),1,64,-1,"chest",2);
        var nav = mock(NavigationEngine.class);
        when(nav.ownsGoal(any(Goal.class))).thenReturn(true);
        var trip = new ScoutTrip(ScoutRequest.parse("#goto chest -r 3",origin),origin,null,nav,s -> {});
        for (int i=0;i<10;i++) assertTrue(trip.tick(world,null,origin));
        trip.pause(true);
        for (int i=0;i<10;i++) assertTrue(trip.tick(world,null,origin));
        verify(nav).cancel();
        verify(nav,times(1)).setGoalAndPath(any(),eq(false),eq(false),eq(false));
        trip.pause(false);
        assertTrue(trip.tick(world,null,origin));
        verify(nav,times(2)).setGoalAndPath(eq(Goals.getToBlock(new BlockPos3(1,64,-1))),eq(false),eq(false),eq(false));
    }

    @Test void explorationChecksNewlyLoadedChunksAndDoesNotCancelAnotherTask() {
        var world = mock(WorldClient.class);
        var nav = mock(NavigationEngine.class);
        var trip = new ScoutTrip(ScoutRequest.parse("#search chest -r 32",origin),origin,null,nav,s -> {});
        var dispatched = new AtomicReference<Goal>();
        doAnswer(call -> { dispatched.set(call.getArgument(0)); return null; })
                .when(nav).setGoalAndPath(any(),anyBoolean(),anyBoolean(),anyBoolean());
        for (int i=0;i<30 && dispatched.get()==null;i++) assertTrue(trip.tick(world,null,origin));
        verify(nav).setGoalAndPath(any(Goals.GoalXZ.class),eq(false),eq(false),eq(false));
        when(nav.getState()).thenReturn(NavigationEngine.State.ARRIVED);
        set(chunk(world,0,-1),2,64,-1,"chest",0);
        for (int i=0;i<20 && trip.tick(world,null,origin);i++) {}
        verify(nav).setGoalAndPath(eq(Goals.getToBlock(new BlockPos3(2,64,-1))),eq(false),eq(false),eq(false));
        trip.release();
        verify(nav,never()).cancel();
        var points = ScoutTrip.patrol(origin,99);
        assertFalse(points.isEmpty());
        assertTrue(points.stream().allMatch(p -> p.dist(origin)<=99));
    }
}
