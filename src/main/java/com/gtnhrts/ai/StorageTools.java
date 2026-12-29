package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.compat.StorageDrawerBridge;
import com.gtnhrts.compat.UnifiedStorageBridge;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.actions.WarehouseAction;
import com.gtnhrts.production.execution.actions.WarehouseLayout;
import com.gtnhrts.production.execution.actions.WarehouseLayout.Group;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.*;
import net.minecraft.client.Minecraft;

import java.util.*;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

final class StorageTools {
    private StorageTools() {}

    static String execute(Minecraft mc,String name,JsonObject a) {
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        int radius=getInt(a,"radius",16);
        var selected=new LinkedHashSet<BlockPos3>();
        for (var entry:array(a,"positions")) selected.add(AgentPlan.position(entry));
        if (name.equals("pack_box")) {
            var target=AgentPlan.position(a.getAsJsonObject("pos"));
            for (var entry:array(a,"sources")) selected.add(AgentPlan.position(entry));
            if (!selected.add(target)) return errJson("补给箱不能同时作为来源");
            var manifest=new LinkedHashMap<ItemKey,Integer>();
            for (var entry:array(a,"items")) {
                var k=key(entry);
                var sample=ItemKeyAdapter.toStack(k);
                if (sample==null || sample.getMaxStackSize()<=1 || sample.hasTagCompound() || k.isFluid())
                    return errJson("请单独核实工具、装备或特殊物品 "+k.displayName);
                manifest.merge(k,entry.get("count").getAsInt(),Math::addExact);
            }
            return startOperation("补齐出行物资",WarehouseAction.pack(radius,selected,target,manifest));
        }
        if (name.equals("organize_boxes")) {
            var filters=new LinkedHashMap<BlockPos3,ItemKey>();
            for (var entry:array(a,"filters")) {
                var p=AgentPlan.position(entry.getAsJsonObject("pos"));
                var k=key(entry);
                if (!selected.contains(p) || !mc.theWorld.blockExists(p.x,p.y,p.z) || filters.put(p,k)!=null
                        || p.distSq(feet)>radius*radius || StorageDrawerBridge.emptySingle(mc.theWorld.getTileEntity(p.x,p.y,p.z),
                        ItemKeyAdapter.toStack(k))==null) return errJson("抽屉已变化，请重新盘点 "+p);
            }
            return startOperation("分类收纳",new WarehouseAction(radius,null,selected,filters));
        }
        var registry=StationRegistry.get();
        registry.scanAroundPlayer();
        var snapshot=registry.getStorageContentsSnapshot();
        var uninspected=new LinkedHashSet<BlockPos3>();
        var stock=new LinkedHashMap<ItemKey,Integer>();
        var seen=new HashSet<BlockPos3>();
        var boxes=new ArrayList<WarehouseLayout.Box>();
        var drawers=new ArrayList<JsonObject>();
        var emptyDrawers=new LinkedHashSet<BlockPos3>();
        var drawerRoom=new HashMap<ItemKey,Long>();
        var accessible=new HashSet<BlockPos3>();
        var world=mc.theWorld;
        var locations=registry.getStationsOfType(StationType.STORAGE).stream().map(s -> s.pos)
                .filter(p -> !WorldStation.isZeroWalkVirtualStorage(p) && p.distSq(feet)<=radius*radius)
                .filter(p -> selected.isEmpty() || selected.contains(p))
                .sorted(Comparator.comparingDouble(p -> feet.distSq(p))).toList();
        for (var p:locations) {
            if (!seen.add(p) || StationRegistry.loadedStorageChunk(world,p.x,p.y,p.z)==null || !registry.acceptsTerminalDeposit(p,feet)
                    || !StorageAccessConfig.get().isStorageReadable(p,feet) || registry.isAutomationBufferStorage(world,p)) continue;
            var tile=world.getTileEntity(p.x,p.y,p.z);
            if (tile==null || UnifiedStorageBridge.isAe2TerminalOrChest(tile)) continue;
            if (StorageDrawerBridge.hasItemFace(tile)) {
                var view=StorageDrawerBridge.depositView(tile);
                if (view==null || view.voidOverflow() || view.creative()) continue;
                accessible.add(p);
                for (var slot:view.slots()) {
                    var template=slot.template();
                    if (template==null) {
                        if (view.slots().size()==1) emptyDrawers.add(p);
                    } else if (!template.hasTagCompound() && slot.capacity()>slot.amount()) {
                        var sample=template.copy();
                        sample.stackSize=1;
                        if (StorageDrawerBridge.destination(tile,sample)!=null)
                            drawerRoom.merge(ItemKeyAdapter.fromStack(template),slot.capacity()-slot.amount(),Long::sum);
                    }
                }
                drawers.add(row("pos",p,"slots",
                        view.slots().stream().map(s -> row("template",s.template()==null?null:ItemKeyAdapter.fromStack(s.template()),
                                "count",s.amount(),"capacity",s.capacity()==0?null:s.capacity(),"hasTemplate",s.template()!=null)).toList()));
                continue;
            }
            if (UnifiedStorageBridge.isRestrictedNonDepositTile(tile)
                    || !StationRegistry.StorageTilePolicy.isGenericStorageClassName(tile.getClass().getName())) continue;
            var pair=StationRegistry.findPairedDoubleChestPos(world,p);
            if (pair!=null) {
                seen.add(pair);
                if (pair.distSq(feet)>radius*radius || !StorageAccessConfig.get().isStorageReadable(pair,feet)
                        || !registry.acceptsTerminalDeposit(pair,feet)) continue;
            }
            accessible.add(p);
            var cached=pair!=null && !snapshot.containsKey(p)?pair:p;
            int empty=registry.getKnownFreeSlots(cached);
            if (registry.needsStorageInspection(cached) || empty<0 || !snapshot.containsKey(cached)) uninspected.add(p);
            if (empty<0 || !snapshot.containsKey(cached)) continue;
            var slots=new EnumMap<Group,Integer>(Group.class);
            for (var e:snapshot.get(cached).entrySet()) {
                var k=e.getKey();
                if (k.isFluid() || e.getValue()<=0) continue;
                var stack=ItemKeyAdapter.toStack(k);
                if (stack==null || stack.getMaxStackSize()<=1 || stack.hasTagCompound()) continue;
                slots.merge(WarehouseLayout.group(k),(e.getValue()-1)/stack.getMaxStackSize()+1,Integer::sum);
                stock.merge(k,e.getValue(),Integer::sum);
            }
            boxes.add(new WarehouseLayout.Box(p,empty+slots.values().stream().mapToInt(Integer::intValue).sum(),slots));
        }
        if (name.equals("inspect_boxes")) {
            var points=new LinkedHashSet<>(uninspected);
            for (var b:boxes) points.add(b.pos());
            if (points.isEmpty()) return ok("started",false,"notice","没有需要开箱的普通容器");
            var state=TaskManager.get().inspectBoxes(points);
            return ok("started",state==TaskManager.StockCheck.STARTED,"notice",TaskManager.get().getLastNotice(),"positions",points);
        }
        stock.replaceAll((k,total) -> (int)Math.max(0,total-drawerRoom.getOrDefault(k,0L)));
        var filters=new ArrayList<JsonObject>();
        if (getBool(a,"useEmptyDrawers",false)) {
            var items=stock.keySet().stream().sorted(Comparator.comparingInt(stock::get).reversed()).toList();
            for (var k:items) {
                var sample=ItemKeyAdapter.toStack(k);
                if (stock.get(k)<=7*sample.getMaxStackSize()) continue;
                var iter=emptyDrawers.iterator();
                while (stock.get(k)>0 && iter.hasNext()) {
                    var p=iter.next();
                    var slot=StorageDrawerBridge.emptySingle(world.getTileEntity(p.x,p.y,p.z),sample);
                    if (slot==null) continue;
                    filters.add(row("pos",p,"registryId",k.registryId,"meta",k.meta));
                    stock.put(k,(int)Math.max(0,stock.get(k)-slot.capacity()));
                    iter.remove();
                }
            }
        }
        var targets=new ArrayList<JsonObject>();
        var demand=new EnumMap<Group,Integer>(Group.class);
        var bulk=new ArrayList<JsonObject>();
        for (var e:stock.entrySet()) {
            if (e.getValue()<=0) continue;
            int stacks=(e.getValue()-1)/ItemKeyAdapter.toStack(e.getKey()).getMaxStackSize()+1;
            var group=WarehouseLayout.group(e.getKey());
            demand.merge(group,stacks,Integer::sum);
            if (stacks>=8) bulk.add(row("group",group,"item",e.getKey(),"count",e.getValue(),"stacks",stacks));
        }
        var layout=WarehouseLayout.arrange(boxes,demand);
        for (var b:boxes) targets.add(row("pos",b.pos(),"slots",b.capacity(),"used",b.used(),"group",layout.assignments().get(b.pos())));
        return ok("origin",feet,"radius",radius,"uninspected",uninspected,"boxes",targets,"drawers",drawers,"slotDemand",demand,
                "bulk",bulk,"filters",filters,"unavailable",selected.stream().filter(p -> !accessible.contains(p)).toList());
    }
}
