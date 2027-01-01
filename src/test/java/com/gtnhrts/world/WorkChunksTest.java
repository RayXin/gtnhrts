package com.gtnhrts.world;

import com.gtnhrts.world.WorkChunks.Cell;
import com.gtnhrts.world.StorageAccessConfig.AreaScope;
import com.gtnhrts.world.StorageAccessConfig.StorageFilterMode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class WorkChunksTest {
    @TempDir Path dir;
    private final BlockPos3 feet = new BlockPos3(-1, 65, -17);
    private final BlockPos3 far = new BlockPos3(1603, 65, -17);
    private final Cell here = Cell.at(feet);
    private final Cell there = Cell.at(far);

    private StorageAccessConfig rules() {
        return StorageAccessConfig.createIsolatedForTest(dir.resolve("access.properties").toFile());
    }

    @Test void selectedBaseWorksWithoutAClaimReplyAndCannotBeReplacedByALateReply() {
        var rules = rules();
        rules.initializeWorkRange(true);
        var waiting = rules.workChunks();
        assertFalse(rules.isStorageReadable(feet, feet));
        assertTrue(rules.addBaseArea("仓库", AreaScope.BOTH, feet.up(), feet.offset(-2, 0, -4)));
        assertTrue(rules.workChunks().usesBases());
        assertFalse(rules.workChunks().usesClaims());
        assertFalse(rules.updateClaims(waiting, Set.of(there)));
        assertFalse(rules.updateClaims(rules.workChunks(), Set.of(there)));
        assertFalse(rules.isStorageReadable(feet, feet));
        assertTrue(rules.refreshBaseChunks(here, 8, cell -> true));
        assertEquals(List.of(here), rules.workChunks().cells(feet));
        assertTrue(rules.isStorageReadable(feet, feet));
        assertTrue(rules.isStorageWritable(feet.up(), null));
        assertTrue(rules.isStationPermitted(feet, far));
        assertFalse(rules.isStorageReadable(feet.offset(-3, 0, 0), feet));
        assertFalse(rules.isStationPermitted(feet.up().up(), feet));
        assertFalse(rules.isStorageReadable(far, far));
        var base = rules.workChunks();
        int revision = rules.getRevision();
        assertFalse(rules.refreshBaseChunks(here, 8, cell -> true));
        rules.beginProductionRange(far);
        rules.endProductionRange();
        assertSame(base, rules.workChunks());
        assertEquals(revision, rules.getRevision());
        assertTrue(rules.useBaseAreas(false));
        assertTrue(rules.workChunks().usesClaims());
        assertFalse(rules.isStorageReadable(feet, feet));
        assertFalse(rules.updateClaims(waiting, Set.of(here)));
        assertTrue(rules.updateClaims(rules.workChunks(), Set.of(here)));
        assertTrue(rules.isStorageReadable(feet, feet));
    }

    @Test void selectedStorageChecksBothHalvesEvenAcrossAnUnclaimedBoundaryAndRespectsDenials() {
        var rules = rules();
        rules.initializeWorkRange(true);
        var other = feet.offset(1, 0, 0);
        rules.rememberChestPartner(feet, other);
        rules.addWhitelistBlock(feet);
        rules.addWhitelistBlock(other);
        rules.setWhitelistRespectsRange(false);
        rules.setFilterMode(StorageFilterMode.WHITELIST);
        assertTrue(rules.addBaseArea("左", AreaScope.STORAGE, feet, feet));
        assertTrue(rules.addBaseArea("车间", AreaScope.MACHINES, other, other));
        assertTrue(rules.refreshBaseChunks(here, 2, cell -> true));
        assertFalse(rules.inStorageRange(feet, null));
        assertFalse(rules.isStorageReadable(feet, null));
        assertFalse(rules.canPutDirectly(feet));
        assertFalse(rules.isStationPermitted(feet, feet));
        assertTrue(rules.isStationPermitted(other, feet));
        assertTrue(rules.addBaseArea("右", AreaScope.STORAGE, other, other));
        assertTrue(rules.refreshBaseChunks(here, 2, here::equals));
        assertFalse(rules.isStorageReadable(feet, feet));
        assertTrue(rules.refreshBaseChunks(here, 2, cell -> true));
        assertTrue(rules.isStorageReadable(feet, feet));
        assertTrue(rules.isStorageWritable(other, null));
        rules.setRemoved(List.of(other), true, true);
        assertFalse(rules.isStorageReadable(feet, feet));
        assertFalse(rules.isStorageWritable(other, null));
    }

    @Test void selectedAreasPersistButLoadedCellsDoNotAndAnEmptyBaseStaysClosed() {
        var saved = rules();
        saved.initializeWorkRange(true);
        assertTrue(saved.addBaseArea("仓库", AreaScope.STORAGE, feet, feet));
        assertTrue(saved.refreshBaseChunks(here, 8, cell -> true));
        var rules = rules();
        rules.initializeWorkRange(true);
        assertTrue(rules.workChunks().usesBases());
        assertEquals(0, rules.workChunks().size());
        assertTrue(rules.refreshBaseChunks(here, 8, cell -> true));
        assertTrue(rules.isStorageReadable(feet, null));
        assertFalse(rules.isStationPermitted(feet, feet));
        assertTrue(rules.updateWorkArea(rules.getWorkAreas().get(0), AreaScope.STORAGE, false));
        assertFalse(rules.workChunks().hasEnabledBase());
        assertFalse(rules.isStorageReadable(feet, null));
        assertTrue(rules.removeWorkArea(rules.getWorkAreas().get(0)));
        var empty = rules();
        assertTrue(empty.workChunks().usesBases());
        assertFalse(empty.refreshBaseChunks(here, 8, cell -> true));
        assertFalse(empty.isStorageReadable(feet, feet));
        assertTrue(empty.isStorageReadable(WorldStation.AE2_WIRELESS_POS, feet));
        assertTrue(empty.useBaseAreas(false));
        assertFalse(empty.workChunks().isFixed());
        assertTrue(empty.isStorageReadable(feet, feet));
    }

    @Test void existingAreaFiltersDoNotGrantAccessAndOnlyVisibleBaseChunksAreProbed() {
        var rules = rules();
        assertTrue(rules.addWorkArea("车间", AreaScope.BOTH, feet, feet.up()));
        assertTrue(rules.addWorkArea("仓库", AreaScope.STORAGE, feet, feet));
        assertTrue(rules.addWorkArea("分厂", AreaScope.BOTH, far, far));
        rules.initializeWorkRange(true);
        assertFalse(rules.isStorageReadable(feet, feet));
        assertTrue(rules.useBaseAreas(true));
        var probed = new HashSet<Cell>();
        assertTrue(rules.refreshBaseChunks(here, 9, cell -> {
            assertTrue(probed.add(cell));
            return true;
        }));
        assertEquals(Set.of(here), probed);
        assertFalse(rules.isStorageReadable(far, far));
        assertTrue(rules.refreshBaseChunks(there, 9, cell -> true));
        assertEquals(List.of(there), rules.workChunks().cells(far));
        assertTrue(rules.isStorageReadable(far, far));
        assertFalse(rules.isStorageReadable(feet, null));
        assertTrue(rules.refreshBaseChunks(there, 9, cell -> false));
        assertFalse(rules.isStorageReadable(far, far));
    }

    @Test void selectedFloorsIncludeDeepStorageWithoutScanningTheSpaceBetweenThem() {
        var rules = rules();
        assertEquals(55, rules.workChunks().scanMinY(feet));
        assertEquals(75, rules.workChunks().scanMaxY(feet));
        var basement = feet.offset(0, -30, 0);
        assertTrue(rules.addBaseArea("地下仓库", AreaScope.STORAGE, basement, basement.up()));
        assertTrue(rules.addBaseArea("车间", AreaScope.BOTH, feet, feet.up()));
        assertTrue(rules.refreshBaseChunks(here, 4, cell -> true));
        var range = rules.workChunks();
        assertEquals(basement.y, range.scanMinY(feet));
        assertEquals(feet.y + 1, range.scanMaxY(feet));
        assertTrue(range.insideBaseBounds(basement.x, basement.y, basement.z));
        assertFalse(range.insideBaseBounds(feet.x, feet.y - 5, feet.z));
        assertTrue(rules.isStorageReadable(basement, feet));
        assertFalse(rules.isStationPermitted(basement, feet));
    }

    @Test void installedModOverridesOldFollowChoiceAndKeepsNearbyBoundsForAnUninstall() throws Exception {
        var file = dir.resolve("access.properties");
        Files.writeString(file, "serverUtilitiesClaims=false\nworkChunks=7\nworkRadius=8\nradius=8\n");
        var rules = rules();
        var initial = rules.workChunks();
        assertFalse(initial.usesClaims());
        assertEquals(new Cell(-1, -2), here);
        assertEquals(49, initial.cells(feet).size());
        assertFalse(initial.cells(far).contains(here));
        rules.initializeWorkRange(true);
        assertFalse(rules.updateClaims(initial, Set.of(here)));
        Set<Cell> draft = new HashSet<>(List.of(there, here));
        assertTrue(rules.updateClaims(rules.workChunks(), draft));
        draft.clear();
        assertEquals(List.of(here, there), rules.workChunks().cells(far));
        var oldSession = rules.workChunks();
        rules.loadFromFile(file.toFile());
        assertFalse(rules.updateClaims(oldSession, Set.of(here)));
        assertTrue(rules.workChunks().usesClaims());
        assertEquals(0, rules.workChunks().size());
        assertFalse(rules.isStorageReadable(feet, feet));
        assertFalse(rules.isStationPermitted(feet, null));
        assertFalse(rules.canPutDirectly(feet));
        assertTrue(rules.updateClaims(rules.workChunks(), Set.of(here, there)));
        int revision = rules.getRevision();
        assertFalse(rules.updateClaims(rules.workChunks(), Set.of(here, there)));
        assertEquals(revision, rules.getRevision());
        for (var pos : List.of(feet, far, new BlockPos3(-16, 64, -32), new BlockPos3(1615, 200, -17))) {
            assertTrue(rules.isStationPermitted(pos, feet));
            assertTrue(rules.isStorageReadable(pos, feet));
            assertTrue(rules.isStorageWritable(pos, far));
        }
        for (var gap : List.of(new BlockPos3(-17, 64, -32), new BlockPos3(-1, 65, -16), feet.offset(1,0,0))) {
            assertFalse(rules.isStationPermitted(gap, feet));
            assertFalse(rules.isStorageReadable(gap, gap));
            assertFalse(rules.isStorageWritable(gap, null));
            assertFalse(rules.isMachinePartPermitted(gap));
        }
        var selected = rules.workChunks();
        rules.setWorkRange(WorkRange.NINE);
        assertSame(selected, rules.workChunks());
        assertTrue(rules.saveToFile(file.toFile()));
        assertFalse(Files.readString(file).contains("serverUtilitiesClaims"));
        rules = rules();
        assertFalse(rules.updateClaims(selected, Set.of(here)));
        assertFalse(rules.workChunks().usesClaims());
        assertEquals(WorkRange.SEVEN, rules.workRange());
        assertFalse(rules.isStorageReadable(feet.offset(-12,0,0), feet));
        assertFalse(rules.isStationPermitted(far, feet));
    }

    @Test void freshWorldWaitsAndUninstalledModIgnoresOldClaimsFlag() throws Exception {
        var file = dir.resolve("access.properties");
        var fresh = rules();
        fresh.initializeWorkRange(true);
        assertTrue(fresh.workChunks().usesClaims());
        assertTrue(fresh.workChunks().cells(feet).isEmpty());
        assertFalse(fresh.isStorageReadable(feet, feet));
        assertFalse(fresh.isStationPermitted(feet, feet));
        assertTrue(fresh.updateClaims(fresh.workChunks(), Set.of(here)));
        assertTrue(fresh.canPutDirectly(feet));
        Files.writeString(file, "serverUtilitiesClaims=true\nworkChunks=3\n");
        var noMod = rules();
        assertFalse(noMod.workChunks().usesClaims());
        assertTrue(noMod.isStationPermitted(feet, feet));
        assertFalse(noMod.isStationPermitted(far, feet));
        assertEquals(WorkRange.THREE, noMod.workRange());
    }

    @Test void remoteGrantsHeightAndBothChestHalvesStillRespectTeamClaims() {
        var rules = rules();
        rules.setFilterMode(StorageFilterMode.WHITELIST);
        rules.setWhitelistRespectsRange(false);
        rules.addWhitelistBlock(far);
        rules.addWhitelistBlock(feet);
        assertTrue(rules.isStorageReadable(far, feet));
        var border = feet.offset(1,0,0);
        rules.rememberChestPartner(feet, border);
        rules.initializeWorkRange(true);
        assertTrue(rules.updateClaims(rules.workChunks(), Set.of(here)));
        assertFalse(rules.isStorageReadable(far, null));
        assertFalse(rules.isStorageReadable(feet, null));
        assertFalse(rules.canPutDirectly(feet));
        assertFalse(rules.isAvailableForPort(feet, false));
        assertTrue(rules.isStorageReadable(WorldStation.AE2_WIRELESS_POS, feet));
        assertTrue(rules.isInStorageWhitelist(far));
        rules.setWhitelistRespectsRange(true);
        assertTrue(rules.updateClaims(rules.workChunks(), Set.of(there)));
        assertTrue(rules.isStorageReadable(far, feet));
        assertTrue(rules.isStationPermitted(far, feet));
        rules.setStorageScanVerticalRadius(4);
        assertFalse(rules.isStorageReadable(far, feet.up().offset(0,4,0)));
        assertFalse(rules.isStationPermitted(far, feet.up().offset(0,4,0)));
        rules.setRemoved(List.of(far), true, true);
        assertFalse(rules().isStorageWritable(far, feet));
    }

    @Test void unclaimAllDoesNotRestoreNearbyAccessOrReuseAStaleReply() {
        var rules = rules();
        rules.initializeWorkRange(true);
        assertTrue(rules.updateClaims(rules.workChunks(), Set.of(here, there)));
        var old = rules.workChunks();
        assertTrue(rules.updateClaims(old, Set.of()));
        assertFalse(rules.updateClaims(old, Set.of(here)));
        assertFalse(rules.isStationPermitted(feet, feet));
        assertFalse(rules.isStorageReadable(far, far));
        assertThrows(IllegalArgumentException.class,
                () -> old.withClaims(Set.of(new Cell(Cell.LIMIT, 10))));
    }
}
