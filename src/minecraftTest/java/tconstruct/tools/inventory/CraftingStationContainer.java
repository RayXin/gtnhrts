package tconstruct.tools.inventory;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCraftResult;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.tileentity.TileEntity;

/** 仅用于测试可选模组的窗口识别。每次打开都新建槽位，背包和方块实体保持不变。 */
public class CraftingStationContainer extends Container {
    public final TileEntity logic;

    public CraftingStationContainer(EntityPlayer player, TileEntity tile, int number) {
        logic = tile;
        windowId = number;
        var grid = new InventoryCrafting(this, 3, 3);
        addSlotToContainer(new SlotCrafting(player, grid, new InventoryCraftResult(), 0, 0, 0));
        for (int i = 0; i < 9; i++) addSlotToContainer(new Slot(grid, i, 0, 0));
        for (int i = 0; i < 36; i++) addSlotToContainer(new Slot(player.inventory, (9 + i) % 36, 0, 0));
    }

    @Override public boolean canInteractWith(EntityPlayer player) { return true; }
}
