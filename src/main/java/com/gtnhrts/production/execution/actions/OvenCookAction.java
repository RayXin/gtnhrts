package com.gtnhrts.production.execution.actions;

import com.gtnhrts.compat.Kitchen;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.NativeGuiOpenAttempt;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.production.execution.gui.ClickPrediction;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.production.execution.gui.GuiClickDriver;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.MaterialReserves;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

/** 一份食材只投一次。烤箱会自行把进料移到烹饪槽，不能按进料槽的差额补投。 */
public final class OvenCookAction implements IExecutionStep {
    private final TileEntity oven;
    private final BlockPos3 pos;
    private final ItemStack raw, product, fuel;
    private final int source, fuelSlot;
    private final NativeGuiOpenAttempt<Container> attempt;
    private final WalkAndOpenAction open;
    private final GuiClickDriver driver=new GuiClickDriver();
    private Container window;
    private Slot ingredient, burner, from, destination;
    private MoveStackAction pickup;
    private int age;
    private boolean loaded, fed;
    private String failure="";

    public OvenCookAction(Minecraft mc,TileEntity oven,int source,int fuelSlot) {
        this.oven=oven;
        this.pos=Kitchen.position(oven);
        this.source=source;
        this.fuelSlot=fuelSlot;
        raw=ItemStack.copyItemStack(mc.thePlayer.inventory.mainInventory[source]);
        product=Kitchen.result(oven,raw);
        fuel=fuelSlot<0?null:ItemStack.copyItemStack(mc.thePlayer.inventory.mainInventory[fuelSlot]);
        if (product==null || product.stackSize<1 || source==fuelSlot || fuelSlot>=0 && fuel==null)
            throw new IllegalArgumentException("请核对食材、配方和燃料");
        attempt=new NativeGuiOpenAttempt<>((gui,c)->Kitchen.matches(oven,c));
        open=new WalkAndOpenAction(pos,"烤箱",null,attempt);
    }

    private boolean allowed(Minecraft mc) {
        var access=StorageAccessConfig.get();
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        return !oven.isInvalid() && mc.theWorld.blockExists(pos.x,pos.y,pos.z)
                && mc.theWorld.getTileEntity(pos.x,pos.y,pos.z)==oven
                && access.allowsDirectTarget(mc.theWorld,pos) && access.isStorageReadable(pos,feet)
                && access.isStorageWritable(pos,feet);
    }

    private Slot empty(Minecraft mc) {
        for (Slot s:window.inventorySlots)
            if (s.inventory==mc.thePlayer.inventory && s.getSlotIndex()>=0 && s.getSlotIndex()<36
                    && !TaskManager.isReservedProductionHotbarSlot(s.getSlotIndex()) && !s.getHasStack()
                    && s.isItemValid(product) && s.getSlotStackLimit()>=product.stackSize) return s;
        return null;
    }

    private boolean spare(Minecraft mc,ItemStack stack) {
        var stock=StationRegistry.get().collectAvailableStock(mc.thePlayer);
        return MaterialReserves.get().available(mc,stock).getOrDefault(ItemKeyAdapter.fromStack(stack),0)>0;
    }

    private static int size(Slot s) { return s.getHasStack()?s.getStack().stackSize:0; }

    private boolean spent(Slot s, ItemStack stack) {
        return size(s)==stack.stackSize-1 && (!s.getHasStack() || ClickPrediction.sameKind(s.getStack(),stack));
    }

    private Status prepare(Minecraft mc) {
        from=MoveStackAction.bagSlot(mc,window,source);
        destination=empty(mc);
        if (destination==null || !ClickPrediction.same(raw,from.getStack()) || !spare(mc,raw)
                || !ClickPrediction.same(product,Kitchen.result(oven,raw)))
            return fail("请核对食材、预留和背包空位");
        for (Slot s:window.inventorySlots) {
            if (s.inventory==mc.thePlayer.inventory) continue;
            String role=Kitchen.role(s);
            if (role.equals("tool")) continue;
            if (role.equals("unknown") || s.getHasStack()) return fail("烤箱有余料或未知槽位，请先核对");
            if (role.equals("input") && s.isItemValid(raw)) ingredient=s;
            if (role.equals("fuel")) burner=s;
        }
        if (ingredient==null || burner==null) return fail("烤箱不接受这份食材");
        if (!Kitchen.burning(oven) && (fuel==null || !burner.isItemValid(fuel) || !spare(mc,fuel)
                || !ClickPrediction.same(fuel,MoveStackAction.bagSlot(mc,window,fuelSlot).getStack())))
            return fail("需要一份可用的燃料");
        driver.enqueueMoveExact(window,from,ingredient,1);
        loaded=true;
        return Status.RUNNING;
    }

    @Override public Status tick(Minecraft mc) {
        if (!allowed(mc)) return fail("烤箱或访问权限已改变");
        if (window==null) {
            var status=open.tick(mc);
            if (status==Status.FAILED) return fail(open.getFailureReason());
            if (status!=Status.DONE) return Status.RUNNING;
            window=HeadlessContainerHelper.getOpenServerContainer(mc);
            if (!attempt.accepted(window)) return fail("未打开指定烤箱");
        }
        if (HeadlessContainerHelper.getOpenServerContainer(mc)!=window || !Kitchen.matches(oven,window)
                || HeadlessContainerHelper.isPlayerOwnedWindow(mc)) return fail("烤箱窗口已改变");
        if (++age>1200) return fail("烤箱尚未出料，请检查炉火和余料，勿重复投料");
        if (!ChestWindowSync.received(window)) return age<100 ? Status.RUNNING : fail("等待烤箱同步超时");
        if (!driver.isIdle()) { driver.tick(mc); return Status.RUNNING; }
        if (ClickReceipts.live().unsettled()) return Status.RUNNING;
        if (pickup!=null) {
            var state=pickup.tick(mc);
            if (state==Status.DONE) HeadlessContainerHelper.closeServerContainerSafely(mc);
            return state;
        }
        if (mc.thePlayer.inventory.getItemStack()!=null) throw new ClickReceipts.Hold("烤箱操作后光标有物品");
        if (!loaded) return prepare(mc);
        if (!spent(from,raw)) return fail("食材数量不符，请检查烤箱");
        int inProcess=0;
        Slot result=null;
        for (Slot s:window.inventorySlots) {
            if (!s.getHasStack() || s.inventory==mc.thePlayer.inventory) continue;
            switch (Kitchen.role(s)) {
                case "input","cooking" -> {
                    if (!ClickPrediction.sameKind(raw,s.getStack())) return fail("烤箱中有其他食材");
                    inProcess+=size(s);
                }
                case "result" -> {
                    if (result!=null || !ClickPrediction.same(product,s.getStack())) return fail("烤箱产物与食谱不符");
                    result=s;
                }
                case "fuel" -> { if (!fed) return fail("烤箱中有其他燃料"); }
            }
        }
        if (fed && !spent(MoveStackAction.bagSlot(mc,window,fuelSlot),fuel)) return fail("燃料数量不符");
        if (result!=null && inProcess==0) {
            if (destination.getHasStack()) return fail("预留的出料空位已被占用");
            pickup=new MoveStackAction(mc,window,result,destination,product.stackSize);
        } else if (inProcess==1 && !fed && result==null && !Kitchen.burning(oven)) {
            if (fuel==null) return fail("炉火已熄灭，请补燃料，食材仍在烤箱");
            Slot supply=MoveStackAction.bagSlot(mc,window,fuelSlot);
            if (!ClickPrediction.same(fuel,supply.getStack()) || !burner.isItemValid(fuel) || !spare(mc,fuel))
                return fail("请检查燃料和预留");
            driver.enqueueMoveExact(window,supply,burner,1);
            fed=true;
        }
        return Status.RUNNING;
    }

    public int received() { return pickup==null?0:pickup.received(); }
    private Status fail(String reason) { failure=reason; return Status.FAILED; }
    @Override public String getFailureReason() { return failure; }
    @Override public String getStatusText() { return received()>0?"已取出 "+product.getDisplayName():loaded?"等待烤箱出料":"检查烤箱"; }
    @Override public void cancel(Minecraft mc) {
        driver.clear();
        if (pickup!=null) pickup.cancel(mc);
        if (window==null) open.cancel(mc);
        else if (attempt.accepted(window) && HeadlessContainerHelper.getOpenServerContainer(mc)==window)
            HeadlessContainerHelper.closeServerContainerSafely(mc);
    }
}
