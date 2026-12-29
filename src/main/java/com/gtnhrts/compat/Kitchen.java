package com.gtnhrts.compat;

import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Cooking for Blockheads 的库存界面与烤箱界面使用不同的容器契约。 */
public final class Kitchen {
    private static final String ROOT="net.blay09.mods.cookingforblockheads.";
    private static final String TILE=ROOT+"tile.Tile";
    private static final String CONTAINER=ROOT+"container.";

    private Kitchen() {}

    public static String kind(String name) {
        if (!name.startsWith(TILE)) return "";
        return switch (name.substring(TILE.length())) {
            case "Fridge" -> "fridge";
            case "Cabinet" -> "cabinet";
            case "Counter" -> "counter";
            case "ToolRack" -> "rack";
            case "Oven" -> "oven";
            default -> "";
        };
    }

    public static boolean storage(String kind) {
        return "fridge".equals(kind) || "counter".equals(kind) || "cabinet".equals(kind);
    }

    public static String role(String name) {
        return switch (name) {
            case CONTAINER+"slot.SlotOvenFuel" -> "fuel";
            case CONTAINER+"slot.SlotOvenInput" -> "input";
            case CONTAINER+"slot.SlotOvenResult" -> "result";
            case CONTAINER+"slot.SlotOven" -> "cooking";
            case CONTAINER+"slot.SlotOvenTool" -> "tool";
            default -> "unknown";
        };
    }

    public static String role(Slot slot) { return role(slot.getClass().getName()); }

    public static BlockPos3 position(TileEntity t) { return new BlockPos3(t.xCoord,t.yCoord,t.zCoord); }

    public static BlockPos3 partner(TileEntity t) {
        if (t==null || !"fridge".equals(kind(t.getClass().getName()))) return null;
        try {
            Object other=t.getClass().getMethod("findNeighbourFridge").invoke(t);
            return other instanceof TileEntity te ? position(te) : null;
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalArgumentException("无法确认双层冰箱",e);
        }
    }

    public static boolean matches(TileEntity tile, Container c) {
        if (tile==null || tile.isInvalid() || c==null) return false;
        String kind=kind(tile.getClass().getName());
        try {
            if ("oven".equals(kind)) return c.getClass().getName().equals(CONTAINER+"ContainerCookingOven")
                    && c.getClass().getMethod("getTileEntity").invoke(c)==tile;
            return storage(kind) && c.getClass().getName().equals(CONTAINER+("fridge".equals(kind)?"ContainerFridge":"ContainerCounter"))
                    && c.getClass().getMethod("getContainerInventory").invoke(c)==tile;
        } catch (ReflectiveOperationException | LinkageError e) { return false; }
    }

    public static List<TileEntity> nearby(Minecraft mc, BlockPos3 feet, int radius) {
        var devices=new ArrayList<TileEntity>();
        var access=StorageAccessConfig.get();
        for (Object o:mc.theWorld.loadedTileEntityList) {
            if (!(o instanceof TileEntity t) || t.isInvalid() || kind(t.getClass().getName()).isEmpty()) continue;
            var p=position(t);
            if (feet.distSq(p)>radius*radius || !access.isStorageReadable(p,feet) || !access.allowsFieldChange(p)) continue;
            var other=partner(t);
            if (other!=null && (p.y>other.y || !access.isStorageReadable(other,feet))) continue;
            devices.add(t);
        }
        devices.sort(Comparator.comparingDouble(t->feet.distSq(position(t))));
        return devices;
    }

    public static ItemStack result(TileEntity oven,ItemStack ingredient) {
        if (ingredient==null || !kind(oven.getClass().getName()).equals("oven")) return null;
        try {
            return ItemStack.copyItemStack((ItemStack)oven.getClass().getMethod("getSmeltingResult",ItemStack.class).invoke(null,ingredient));
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalArgumentException("无法读取烤箱配方",e);
        }
    }

    public static boolean burning(TileEntity oven) {
        try { return (boolean)oven.getClass().getMethod("isBurning").invoke(oven); }
        catch (ReflectiveOperationException | LinkageError e) { throw new IllegalArgumentException("无法读取炉火",e); }
    }
}
