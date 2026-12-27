package com.gtnhrts.features.survival;

import com.gtnhrts.RtsConfig;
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
    private ItemStack serving;
    private boolean using, holdingAxe;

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

    public boolean tick(Minecraft mc) {
        var player = mc.thePlayer;
        var inventory = player.inventory;
        if (retry > 0) { retry--; return false; }
        int hunger = player.getFoodStats().getFoodLevel();
        if (!busy()) {
            if (!RtsConfig.autoEat || hunger > RtsConfig.eatAt || player.capabilities.isCreativeMode
                    || player.isDead || !player.onGround || player.isInWater() || player.isBurning()
                    || player.isUsingItem() || !HeadlessContainerHelper.canUsePlayerInventory(mc)) return false;
            int source = choose(inventory.mainInventory, 20 - hunger, player.canEat(false));
            if (source < 0) { retry = 40; return false; }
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
            inventory.currentItem = slot;
            mc.playerController.updateController();
            return true;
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
        if (!RtsConfig.autoEat || player.isDead || inventory.currentItem != slot
                || !sameFood(serving, held) || !HeadlessContainerHelper.canUsePlayerInventory(mc)
                || ++wait > Math.max(100, serving.getMaxItemUseDuration() + 60)) {
            if (!holdingAxe) remember();
            cancel(mc);
            retry = 60;
            return true;
        }
        // 治愈之斧只需要手持。发送右键会与准星下的方块交互。
        if (holdingAxe) return true;
        if (!using) {
            mc.playerController.sendUseItem(player, mc.theWorld, held);
            using = true;
        }
        return true;
    }

    private void remember() {
        recent.addFirst(foodId(serving));
        if (recent.size() > 12) recent.removeLast();
    }

    public void cancel(Minecraft mc) {
        if (busy() && mc != null && mc.thePlayer != null && mc.playerController != null
                && mc.thePlayer.inventory.currentItem == slot) {
            if (using && mc.thePlayer.isUsingItem() && sameFood(mc.thePlayer.getItemInUse(), serving))
                mc.playerController.onStoppedUsingItem(mc.thePlayer);
            mc.thePlayer.inventory.currentItem = original;
            mc.playerController.updateController();
        }
        original = -1;
        using = false;
        holdingAxe = false;
        serving = null;
    }
}
