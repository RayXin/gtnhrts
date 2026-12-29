package com.gtnhrts.production.recipe;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BrowserRecipesTest {
    private final BrowserRecipes ref = BrowserRecipes.get();

    @Test void linksPointAtThePinnedPublicVersionAndCarryNoPlayerState() {
        var quest = BrowserRecipes.quest(new UUID(0,65));
        assertEquals("version=2.9.3-v7-ref8e048809b6&page=quests&quest-version=2.9.3&quest=q1t",quest.getQuery());
        assertTrue(ref.link(ItemKey.of("minecraft:glass")).getQuery().endsWith("&item=i:minecraft:glass:0&view=recipes"));
        assertTrue(ref.link(ItemKey.fluid("ethylene")).getQuery().endsWith("&item=f:gregtech:ethylene&view=recipes"));
        assertNull(ref.link(ItemKey.of("minecraft:iron_ingot#custom")));
    }

    @Test void aggregatesRepeatedGridSlotsAndNeverCountsCircuitAsConsumable() {
        var machine = "i:gregtech:gt.blockmachines:109";
        var grid = ref.making(machine).stream().filter(r -> r.machine().equals("Crafting (Shaped)")).findFirst().orElseThrow();
        assertEquals(Map.of("i:gregtech:gt.blockmachines:5121",6L,"i:gregtech:gt.blockmachines:1",1L,
                "i:minecraft:glass:0",1L,"o:craftingPiston",1L), grid.needs(1));
        assertEquals(1,ref.using("i:gregtech:gt.blockmachines:5121").stream().filter(grid::equals).count());
        String plastic = "f:gregtech:molten.plastic";
        var formulas = ref.making(plastic).stream().filter(r -> r.machine().equals("Chemical Reactor")).toList();
        assertEquals(4,formulas.size());
        assertEquals(Set.of(144,216,1152,1728),formulas.stream().map(f -> f.yieldOf(plastic)).collect(Collectors.toSet()));
        for (var f : formulas) {
            assertEquals(30,f.power());
            assertEquals(2,f.needs(1).size());
            assertEquals(f.circuit() == 1 ? 160 : 1120, f.ticks());
            assertEquals(f.circuit() == 1 ? 144 : 1152, f.needs(1).get("f:gregtech:ethylene").intValue());
        }
    }

    @Test void distinguishesCokeFromSlowerSteelRoutesAndIgnoresChancedAsh() {
        String steel = "i:gregtech:gt.metaitem.01:11305";
        var recipe = ref.making(steel).stream().filter(r -> r.machine().equals("Bricked Blast Furnace")
                && r.needs(8).equals(Map.of("i:minecraft:iron_ingot:0",8L,"i:Railcraft:fuel.coke:0",16L)))
                .findFirst().orElseThrow();
        assertEquals(38400,recipe.cycles(steel,8) * recipe.ticks());
        assertEquals(0,recipe.yieldOf("i:gregtech:gt.metaitem.01:2815"));
    }
}
