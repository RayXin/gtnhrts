package com.gtnhrts.ai;

import com.google.gson.JsonParser;
import com.gtnhrts.client.AutoInputGuard;
import com.gtnhrts.compat.Kitchen;
import com.gtnhrts.compat.SpiceHistory;
import com.gtnhrts.features.survival.AutoEat;
import com.gtnhrts.features.survival.FieldCare;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.MaterialReserves;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.FoodStats;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TastingReplayTest {
    @Test void kitchenQueryFindsNearbyDevicesWithoutACrosshairTarget() {
        var mc=mock(Minecraft.class);
        mc.theWorld=mock(WorldClient.class);
        mc.thePlayer=mock(EntityClientPlayerMP.class);
        when(mc.thePlayer.getHealth()).thenReturn(20f);
        var tile=mock(TileEntity.class);
        try (var games=mockStatic(Minecraft.class); var devices=mockStatic(Kitchen.class)) {
            games.when(Minecraft::getMinecraft).thenReturn(mc);
            devices.when(()->Kitchen.nearby(eq(mc),any(),eq(10))).thenReturn(List.of(tile));
            devices.when(()->Kitchen.kind(tile.getClass().getName())).thenReturn("oven");
            devices.when(()->Kitchen.position(tile)).thenReturn(new BlockPos3(1,65,1));
            devices.when(()->Kitchen.burning(tile)).thenReturn(true);
            var request=new JsonParser().parse("{name:'kitchen',query:true,arguments:{radius:10,detail:true}}").getAsJsonObject();
            var result=new JsonParser().parse(Harness.call(mc,request)).getAsJsonObject();
            assertTrue(result.get("ok").getAsBoolean(),result.toString());
            var first=result.getAsJsonArray("rows").get(0).getAsJsonObject();
            assertEquals("oven",first.get("kind").getAsString());
            assertTrue(first.get("burning").getAsBoolean());
            assertEquals(65,first.getAsJsonObject("pos").get("y").getAsInt());
        }
    }

    @ParameterizedTest @ValueSource(strings={"late","lost","full"})
    void usesOneServingAndWaitsForCredit(String mode,@TempDir Path dir) {
        var mc=mock(Minecraft.class);
        mc.theWorld=mock(WorldClient.class);
        mc.gameSettings=mock(GameSettings.class);
        mc.gameSettings.keyBindsHotbar=new net.minecraft.client.settings.KeyBinding[9];
        mc.playerController=mock(PlayerControllerMP.class);
        var player=mc.thePlayer=mock(EntityClientPlayerMP.class);
        when(player.getHealth()).thenReturn(20f);
        player.onGround=true;
        player.capabilities=new PlayerCapabilities();
        player.openContainer=player.inventoryContainer=mock(Container.class);
        var bag=player.inventory=new InventoryPlayer(player);
        var food=new FoodStats();
        food.setFoodLevel(6);
        when(player.getFoodStats()).thenReturn(food);
        when(player.canEat(false)).thenReturn(!mode.equals("full"));
        var bread=ItemKey.of("minecraft:bread");
        var apple=ItemKey.of("minecraft:apple");
        var expected=new ItemFood(3,false);
        var saved=new ItemFood(2,false);
        bag.mainInventory[2]=new ItemStack(saved,1,0);
        bag.mainInventory[4]=new ItemStack(expected,2,0);
        var credit=new AtomicBoolean();
        var reserves=MaterialReserves.get();
        reserves.useWorld(dir.resolve("kitchen.json").toFile());
        assertTrue(reserves.lock(apple,1));
        var registry=mock(StationRegistry.class);
        when(registry.collectPlayerInventoryStock(player)).thenAnswer(c->Map.of(apple,1,bread,bag.mainInventory[4].stackSize));
        when(registry.collectAvailableStock(player)).thenAnswer(c->registry.collectPlayerInventoryStock(player));
        try (var history=mockConstruction(SpiceHistory.class,(h,c)->{
                when(h.score()).thenAnswer(call->credit.get()?new SpiceHistory.Score(13,37):new SpiceHistory.Score(12,34));
                when(h.eligible(any())).thenReturn(true);
                when(h.eaten(any())).thenAnswer(call->credit.get());
            }); var stations=mockStatic(StationRegistry.class); var ids=mockStatic(ItemKeyAdapter.class);
             var hazards=mockStatic(FieldCare.class); var input=mockStatic(AutoInputGuard.class);
             var games=mockStatic(Minecraft.class); var loader=mockStatic(cpw.mods.fml.common.Loader.class)) {
            games.when(Minecraft::getMinecraft).thenReturn(mc);
            stations.when(StationRegistry::get).thenReturn(registry);
            ids.when(()->ItemKeyAdapter.getCachedRegistryId(expected)).thenReturn(bread.registryId);
            ids.when(()->ItemKeyAdapter.getCachedRegistryId(saved)).thenReturn(apple.registryId);
            ids.when(()->ItemKeyAdapter.toStack(bread)).thenReturn(new ItemStack(expected,1,0));
            ids.when(()->ItemKeyAdapter.toStack(apple)).thenReturn(new ItemStack(saved,1,0));
            var request=new JsonParser().parse("{name:'taste_food',id:'food-"+mode+"',arguments:{count:1,cook:false}}").getAsJsonObject();
            var start=Harness.call(mc,request);
            assertTrue(start.contains("started"),start);
            for (int i=0;i<160 && Harness.active();i++) {
                if (!AutoEat.get().tick(mc,false)) GoalRunner.tick(mc);
                Harness.tick(mc);
                if (!mode.equals("full") && i==4) bag.mainInventory[4].stackSize=1;
                if (i==36 && mode.equals("late")) {
                    assertTrue(Harness.active());
                    credit.set(true);
                }
            }
            var reply=Harness.call(mc,request);
            assertFalse(Harness.active(),reply);
            verify(mc.playerController,times(mode.equals("full")?0:1)).sendUseItem(same(player),same(mc.theWorld),same(bag.mainInventory[4]));
            assertEquals(1,bag.mainInventory[2].stackSize);
            assertEquals(0,bag.currentItem);
            var r=new JsonParser().parse(reply).getAsJsonObject();
            assertEquals(switch(mode) {case "full" -> "deferred"; case "late" -> "completed"; default -> "failed";},
                    r.get("phase").getAsString(),reply);
            assertEquals(mode.equals("late")?3:0,r.get("pointsGained").getAsInt());
            System.out.println(reply);
        } finally {
            reserves.useWorld(null);
            AutoEat.get().cancel(mc);
            GoalRunner.cancel();
            Harness.disconnected();
        }
    }
}
