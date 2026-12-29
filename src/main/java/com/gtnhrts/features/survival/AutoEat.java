package com.gtnhrts.features.survival;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.client.AutoInputGuard;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.init.Items;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;

import java.util.ArrayDeque;
import java.util.Deque;

/** 只在两次完整操作之间进食。Spice of Life 下优先吃最近没吃过的种类。 */
public final class AutoEat {
    private static final AutoEat INSTANCE = new AutoEat();
    private final Deque<String> recent = new ArrayDeque<>();
    private int original = -1, slot, started, wait, retry;
    private int sourceSlot = -1;
    private ItemStack serving, displaced;
    private boolean using, holdingAxe, single;

    public boolean serve(Minecraft mc, ItemStack sample) {
        if (busy() || !edible(sample) || !mc.thePlayer.canEat(false) || manualInput(mc)
                || mc.thePlayer.isUsingItem() || mc.thePlayer.capabilities.isCreativeMode || !mc.thePlayer.onGround
                || mc.thePlayer.isInWater() || mc.thePlayer.isBurning() || FieldCare.emergency(mc)
                || !HeadlessContainerHelper.canUsePlayerInventory(mc)) return false;
        var inv=mc.thePlayer.inventory;
        for (int i=0;i<36;i++) {
            if (!sameFood(sample,inv.mainInventory[i]) || TaskManager.isReservedProductionHotbarSlot(i)) continue;
            retry=0;
            single=true;
            return equip(mc,i,mc.thePlayer.getFoodStats().getFoodLevel());
        }
        return false;
    }

    private AutoEat() {}
    public static AutoEat get() { return INSTANCE; }
    public boolean busy() { return original >= 0; }
    public boolean holdingAxe() { return holdingAxe; }

    public boolean holds(KeyBinding binding) {
        if (!using) return false;
        Minecraft mc = Minecraft.getMinecraft();
        return mc != null && mc.thePlayer != null && mc.gameSettings != null
                && binding == mc.gameSettings.keyBindUseItem && mc.thePlayer.isUsingItem()
                && mc.thePlayer.inventory.currentItem == slot
                && sameFood(mc.thePlayer.getItemInUse(), serving);
    }

    private static boolean sameFood(ItemStack a, ItemStack b) {
        return a != null && b != null && a.isItemEqual(b) && ItemStack.areItemStackTagsEqual(a, b);
    }

    private static String foodId(ItemStack stack) {
        return ItemKeyAdapter.getCachedRegistryId(stack.getItem()) + "#" + stack.getItemDamage();
    }

    static boolean healingAxe(ItemStack stack) {
        return stack != null && stack.stackSize > 0
                && "ExtraUtilities:defoliageAxe".equals(ItemKeyAdapter.getCachedRegistryId(stack.getItem()));
    }

    public static boolean edible(ItemStack stack) {
        if (stack == null || stack.stackSize <= 0 || !(stack.getItem() instanceof ItemFood food)
                || food.func_150905_g(stack) <= 0) return false;
        var item = stack.getItem();
        if (item == Items.rotten_flesh || item == Items.spider_eye || item == Items.poisonous_potato
                || item == Items.fish || item == Items.chicken || item == Items.beef || item == Items.porkchop
                || item == Items.golden_apple) return false;
        String id = ItemKeyAdapter.getCachedRegistryId(item);
        return (id.startsWith("minecraft:") || id.startsWith("harvestcraft:"))
                && !id.contains("raw") && !id.contains("poison");
    }

    private int choose(ItemStack[] stacks, int hunger, boolean canEat) {
        int best = -1, axe = -1, score = Integer.MIN_VALUE;
        for (int i = 0; i < 36; i++) {
            if (TaskManager.isReservedProductionHotbarSlot(i)) continue;
            if (healingAxe(stacks[i])) axe = i;
            if (!canEat || !edible(stacks[i])) continue;
            int points = ((ItemFood) stacks[i].getItem()).func_150905_g(stacks[i]);
            int rank = 3 * Math.min(points, hunger) - Math.max(0, points - hunger);
            int age = 0;
            for (String previous : recent) {
                if (previous.equals(foodId(stacks[i]))) rank -= 32 - age;
                age++;
            }
            if (rank > score) { best = i; score = rank; }
        }
        return best < 0 ? axe : best;
    }

    public static boolean manualInput(Minecraft mc) {
        var keys = mc.gameSettings;
        if (mc.currentScreen != null || keys == null) return true;
        if (AutoInputGuard.movementKeysDown(mc) || AutoInputGuard.physicalBindingDown(keys.keyBindAttack)
                || AutoInputGuard.physicalBindingDown(keys.keyBindUseItem)
                || AutoInputGuard.physicalBindingDown(keys.keyBindPickBlock)
                || AutoInputGuard.physicalBindingDown(keys.keyBindDrop)) return true;
        for (var key : keys.keyBindsHotbar) if (AutoInputGuard.physicalBindingDown(key)) return true;
        return false;
    }

    public boolean tick(Minecraft mc, boolean workBreak) {
        if (retry > 0) retry--;
        if (!single && (!workBreak || !RtsConfig.autoEat)) {
            if (busy()) cancel(mc);
            return false;
        }
        var player = mc.thePlayer;
        var inventory = player.inventory;
        int hunger = player.getFoodStats().getFoodLevel();
        if (!busy() && hunger > RtsConfig.eatAt) return false;
        if (manualInput(mc) || busy() && inventory.currentItem != slot) {
            if (busy()) cancel(mc);
            retry = 20;
            return false;
        }
        if (retry > 0) return false;
        if (player.capabilities.isCreativeMode || player.isDead || !player.onGround || player.isInWater()
                || player.isBurning() || !HeadlessContainerHelper.canUsePlayerInventory(mc) || FieldCare.emergency(mc)) {
            if (busy()) cancel(mc);
            return false;
        }
        if (!busy()) {
            if (player.isUsingItem()) return false;
            int source = choose(inventory.mainInventory, 20 - hunger, player.canEat(false));
            if (source < 0) { retry = 40; return false; }
            return equip(mc,source,hunger);
        }
        ItemStack held = inventory.getCurrentItem();
        if (holdingAxe && hunger != started) {
            started = hunger;
            wait = 0;
        }
        // 斧头每 40 tick 在两端分别生效，客户端可能比服务器提前一次显示满饱食度。
        if (holdingAxe && hunger >= 20 && wait >= 42) {
            cancel(mc);
            return true;
        }
        if (using && (hunger > started || !sameFood(serving, held) || held.stackSize < serving.stackSize)) {
            remember();
            cancel(mc);
            retry = 10;
            return true;
        }
        if (!sameFood(serving, held) || ++wait > Math.max(100, serving.getMaxItemUseDuration() + 60)) {
            if (!holdingAxe) remember();
            cancel(mc);
            retry = 60;
            return true;
        }
        // 治愈之斧只需要手持。发送右键会与准星下的方块交互。
        if (holdingAxe) return true;
        if (!using) {
            if (single) {
                try {
                    if (!player.canEat(false) || !new com.gtnhrts.compat.SpiceHistory(player).eligible(held)) {
                        cancel(mc);
                        return true;
                    }
                } catch (IllegalArgumentException unavailable) {
                    cancel(mc);
                    TaskManager.get().setNotice(unavailable.getMessage());
                    return true;
                }
            }
            mc.playerController.sendUseItem(player, mc.theWorld, held);
            using = true;
        }
        return true;
    }

    private boolean equip(Minecraft mc,int source,int hunger) {
        var inventory=mc.thePlayer.inventory;
        original = inventory.currentItem;
        serving = inventory.mainInventory[source].copy();
        holdingAxe = healingAxe(serving);
        started = hunger;
        wait = 0;
        NavigationEngine.get().input().stopAll(mc);
        if (source >= 9 && !HeadlessContainerHelper.swapMainInventoryToHotbar(mc, source, original == 8 ? 7 : 8)) {
            cancel(mc);
            retry = 40;
            return false;
        }
        slot = source < 9 ? source : inventory.currentItem;
        if (source >= 9) {
            sourceSlot = source;
            displaced = ItemStack.copyItemStack(inventory.mainInventory[source]);
        }
        inventory.currentItem = slot;
        mc.playerController.updateController();
        return true;
    }

    private void remember() {
        recent.addFirst(foodId(serving));
        if (recent.size() > 12) recent.removeLast();
    }

    public void cancel(Minecraft mc) {
        if (busy() && mc != null && mc.thePlayer != null && mc.playerController != null) {
            if (using && mc.thePlayer.isUsingItem() && sameFood(mc.thePlayer.getItemInUse(), serving))
                mc.playerController.onStoppedUsingItem(mc.thePlayer);
            var inv = mc.thePlayer.inventory;
            if (inv.currentItem == slot) {
                inv.currentItem = original;
                mc.playerController.updateController();
            }
            // 只有借用的两格仍是本次换出的物品和剩余食物时，才按原位置换回。
            if (sourceSlot >= 9 && !mc.thePlayer.isDead && HeadlessContainerHelper.canUsePlayerInventory(mc)
                    && ItemStack.areItemStacksEqual(displaced, inv.mainInventory[sourceSlot])
                    && (inv.mainInventory[slot] == null || sameFood(serving, inv.mainInventory[slot]))) {
                int source = HeadlessContainerHelper.findPlayerInventoryContainerSlot(mc, sourceSlot);
                if (source >= 0) HeadlessContainerHelper.playerInventoryWindowClick(mc, source, slot, 2);
            }
        }
        sourceSlot = -1;
        retry = 0;
        displaced = null;
        original = -1;
        using = false;
        single = false;
        holdingAxe = false;
        serving = null;
    }
}
