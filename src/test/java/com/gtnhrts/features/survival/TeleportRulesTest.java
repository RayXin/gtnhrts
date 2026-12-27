package com.gtnhrts.features.survival;

import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TeleportRulesTest {
    @Test void waitsForCooldownWithoutConfusingWarmupOrPlayerChat() {
        assertEquals(264, TeleportRules.delay("现在无法使用，冷却时间：04:24"));
        assertEquals(3701, TeleportRules.delay("§cCooldown: 01:01:41"));
        assertEquals(125, TeleportRules.delay("You must wait 2 minutes 5 seconds"));
        assertEquals(0, TeleportRules.delay("Teleportation will commence in 5 seconds. Don't move."));
        assertEquals(0, TeleportRules.delay("<Player> 冷却时间：02:00"));
        assertTrue(TeleportRules.denied("你只能使用一次 /back！"));
        assertTrue(TeleportRules.commencing("§7传送中……"));
        assertTrue(TeleportRules.commencing("Teleportation commencing..."));
        assertFalse(TeleportRules.commencing("Teleportation will commence in 5 seconds. Don't move."));
        assertFalse(TeleportRules.commencing("<Player> 传送中……"));
    }

    @Test void onlyCommandsAndVerifiedLandings() {
        assertTrue(TeleportRules.valid("/home home"));
        assertTrue(TeleportRules.valid("/back"));
        assertFalse(TeleportRules.valid("home"));
        assertFalse(TeleportRules.valid("/home home\n/back"));
        var site = new BlockPos3(-12, 32, 41);
        assertFalse(TeleportRules.returned(-1, site, 0, site));
        assertFalse(TeleportRules.returned(0, site, 0, site.up(2)));
        assertFalse(TeleportRules.returned(0, site, 0, site.offset(5, 0, 0)));
        assertTrue(TeleportRules.returned(-1, site, -1, site.offset(-1, 0, 1)));
    }
}
