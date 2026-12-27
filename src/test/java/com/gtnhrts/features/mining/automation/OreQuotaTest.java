package com.gtnhrts.features.mining.automation;

import com.gtnhrts.production.recipe.ItemKey;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OreQuotaTest {
    @Test void countsNewDropsAcrossUnloadTripsWithoutCountingExistingStock() {
        var quota = new OreQuota(ItemKey.of("minecraft:iron_ingot"), true, 10);
        assertFalse(quota.observe(18));
        assertFalse(quota.observe(24));
        assertFalse(quota.observe(24));
        assertFalse(quota.observe(0));
        assertFalse(quota.observe(3));
        assertTrue(quota.observe(4));
        assertTrue(quota.observe(0));
    }
}
