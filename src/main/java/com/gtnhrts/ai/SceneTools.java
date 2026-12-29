package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.api.ui.WorldNavUiApi;
import com.gtnhrts.compat.Kitchen;
import com.gtnhrts.building.projection.DemolitionManager;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.actions.HandAction;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.MineBlockAction;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.production.execution.actions.OvenCookAction;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.actions.ApproachFace;
import com.gtnhrts.production.execution.actions.DropPickup;
import com.gtnhrts.production.execution.actions.MoveStackAction;
import com.gtnhrts.production.execution.actions.TransferAction;
import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

final class SceneTools {
    private SceneTools() {}

    static BlockPos3 target(Minecraft mc,JsonObject args) {
        BlockPos3 p = args.has("pos") ? AgentPlan.position(args.getAsJsonObject("pos")) : WorldNavUiApi.get().getLookedBlockPos();
        if (p==null || p.distSq(InputOverrideHandler.getPlayerFeet(mc.thePlayer))>96*96
                || !mc.theWorld.blockExists(p.x,p.y,p.z) || mc.theWorld.isAirBlock(p.x,p.y,p.z))
            throw new IllegalArgumentException("请对准已加载的方块或传入附近 pos");
        return p;
    }

    static JsonObject item(ItemStack stack,boolean detail) {
        if (stack==null || stack.getItem()==null) return null;
        var id=ItemKeyAdapter.getCachedRegistryId(stack.getItem());
        var info=row("registryId",id,"meta",stack.getItemDamage(),"count",stack.stackSize);
        if (stack.isItemStackDamageable()) info.addProperty("durability",stack.getMaxDamage()-stack.getItemDamage());
        if (stack.hasTagCompound()) {
            var tag=stack.getTagCompound();
            if (detail) info.addProperty("nbt",tag.toString());
            else info.addProperty("tagged",true);
            if (tag.hasKey("InfiTool") || tag.hasKey("GT.ToolStats")) {
                var key=ItemKeyAdapter.fromStack(stack);
                info.addProperty("tool",key.registryId);
                if (key.remainingCraftUses>=0) info.addProperty("uses",key.remainingCraftUses);
            }
        }
        return info;
    }

    private static JsonObject block(Minecraft mc,BlockPos3 p) {
        var b=mc.theWorld.getBlock(p.x,p.y,p.z);
        var info=row("pos",p,"registryId",Block.blockRegistry.getNameForObject(b),
                "meta",mc.theWorld.getBlockMetadata(p.x,p.y,p.z));
        if (b.hasTileEntity(info.get("meta").getAsInt()) &&
                mc.theWorld.getTileEntity(p.x,p.y,p.z) instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt)
            info.addProperty("machineMeta",gt.getMetaTileID());
        var s=StationRegistry.get().getStationAt(p);
        if (s!=null) info.addProperty("station",s.displayName);
        info.addProperty("ref",SiteMap.remember(mc,p));
        return info;
    }

    static String blocks(Minecraft mc,JsonObject args,java.util.List<BlockPos3> positions,JsonObject metadata) {
        String query=getString(args,"query","").toLowerCase(Locale.ROOT);
        int offset=getInt(args,"offset",0), limit=getInt(args,"limit",16);
        int total=0;
        var rows=new com.google.gson.JsonArray();
        for (var pos:positions) {
            if (!query.isBlank()) {
                var b=mc.theWorld.getBlock(pos.x,pos.y,pos.z);
                var station=StationRegistry.get().getStationAt(pos);
                var label=Block.blockRegistry.getNameForObject(b)+(station==null?"":" "+station.displayName);
                if (!label.toLowerCase(Locale.ROOT).contains(query)) continue;
            }
            if (total++>=offset && rows.size()<limit) rows.add(block(mc,pos));
        }
        metadata.add("rows",rows);
        metadata.addProperty("ok",true);
        metadata.addProperty("total",total);
        if (offset+limit<total) metadata.addProperty("nextOffset",offset+limit);
        return metadata.toString();
    }

    private static String review(Minecraft mc,String label,IExecutionStep action) {
        boolean accepted=GoalRunner.review(mc,label,new GoalRunner.Goal() {
            boolean started;
            @Override public void advance(Minecraft game,GoalRunner runner) {
                if (started) { runner.completeVerified(action.getStatusText()); return; }
                if (!TaskManager.get().startOperation(label,action)) { runner.finish("当前无法开始操作"); return; }
                runner.expect(action);
                started=true;
            }
        });
        return accepted?ok("started",true):errJson("请先完成当前任务");
    }

    private static void checkSlot(Minecraft mc,JsonObject a,int slot) {
        var stack=mc.thePlayer.inventory.mainInventory[slot];
        if (stack==null && slot<9 && !a.has("registryId") && !a.has("nbt") && !a.has("meta")) return;
        if (stack==null || !ItemKeyAdapter.getCachedRegistryId(stack.getItem()).equals(getString(a,"registryId",""))
                || stack.getItemDamage()!=getInt(a,"meta",0)
                || !(stack.hasTagCompound()?stack.getTagCompound().toString():"").equals(getString(a,"nbt","")))
            throw new IllegalArgumentException("来源格与物品不符，请用 observe 复查");
    }

    private static ForgeDirection face(JsonObject a) {
        return ForgeDirection.valueOf(getString(a,"face","UNKNOWN").toUpperCase(Locale.ROOT));
    }

    static String execute(Minecraft mc,String name,JsonObject a) {
        if (name.equals("break_block")) {
            var p=target(mc,a);
            var original=DemolitionManager.directTarget(mc.theWorld,p);
            if (original==null || !StorageAccessConfig.get().allowsDirectTarget(mc.theWorld,p))
                throw new IllegalArgumentException("此处不能安全拆除");
            return review(mc,"拆除单格 "+p,new MineBlockAction(original,false,true));
        }
        if (name.equals("place_block")) {
            var p=target(mc,a);
            var side=face(a);
            if (side==ForgeDirection.UNKNOWN && !a.has("pos") && mc.objectMouseOver!=null)
                side=ForgeDirection.getOrientation(mc.objectMouseOver.sideHit);
            if (side==ForgeDirection.UNKNOWN) throw new IllegalArgumentException("face");
            var at=p.offset(side.offsetX,side.offsetY,side.offsetZ);
            if (!mc.theWorld.blockExists(at.x,at.y,at.z) || !mc.theWorld.isAirBlock(at.x,at.y,at.z)
                    || !StorageAccessConfig.get().allowsFieldChange(at)) throw new IllegalArgumentException("相邻位置不可放置");
            var args=row("x",at.x,"y",at.y,"z",at.z,"registryId",getString(a,"registryId",""),"meta",getInt(a,"meta",0),
                    "facing",getString(a,"facing","NORTH"));
            AgentPlan.validate("place_projection",args);
            return toolPlaceProjection(mc,args);
        }
        if (name.equals("use_block") || name.equals("hold_item")) {
            int slot=getInt(a,"slot",-1);
            checkSlot(mc,a,slot);
            var p=name.equals("hold_item")?null:target(mc,a);
            int ticks=getInt(a,"ticks",0);
            var action=new HandAction(mc,p,face(a),slot,getBool(a,"sneak",false),ticks,getInt(a,"rackSlot",-1));
            if (action.rack()) return startOperation("取还锅架厨具",action);
            if (p!=null && com.gtnhrts.features.crops.CropsNhRegistryBridge.isCropStickTile(mc.theWorld.getTileEntity(p.x,p.y,p.z)))
                return startOperation("播种",action);
            var stack=mc.thePlayer.inventory.mainInventory[slot];
            var label=(stack==null?"空手":stack.getDisplayName())+(p==null?" 持续使用 "+ticks+" 刻":" 右键 "+p);
            return review(mc,label,action);
        }
        if (name.equals("transfer")) {
            boolean deposit=switch(getString(a,"direction","")) {
                case "take" -> false;
                case "store" -> true;
                default -> throw new IllegalArgumentException("direction");
            };
            String id=a.get("registryId").getAsString();
            int meta=getInt(a,"meta",0);
            if (meta==ItemKey.WILDCARD_META || cpw.mods.fml.common.registry.GameData.getItemRegistry().getObject(id)==null)
                throw new IllegalArgumentException("请指定实际物品和损伤值");
            return startOperation("定量移转",new TransferAction(mc,target(mc,a),
                    ItemKey.of(id,meta),getString(a,"nbt",""),getInt(a,"count",0),deposit));
        }
        if (name.equals("move_stack") || name.equals("oven_cook")) {
            int from=getInt(a,name.equals("oven_cook")?"slot":"from",-1);
            checkSlot(mc,a,from);
            if (name.equals("oven_cook")) {
                var p=target(mc,a);
                var oven=mc.theWorld.getTileEntity(p.x,p.y,p.z);
                if (oven==null || !Kitchen.kind(oven.getClass().getName()).equals("oven"))
                    throw new IllegalArgumentException("请指定烤箱");
                return startOperation("烹饪",new OvenCookAction(mc,oven,from,getInt(a,"fuelSlot",-1)));
            }
            return startOperation("分堆",MoveStackAction.inBag(mc,from,getInt(a,"to",-1),getInt(a,"count",0)));
        }
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        int radius=getInt(a,"radius",4);
        if (name.equals("approach"))
            return startOperation("靠近目标",new ApproachFace(mc,target(mc,a),face(a)));
        if (name.equals("collect_drops")) {
            var pos=a.has("pos")?AgentPlan.position(a.getAsJsonObject("pos")):feet;
            if (pos.distSq(feet)>32*32) throw new IllegalArgumentException("pos");
            return startOperation("拾取掉落物",new DropPickup(mc,pos,radius));
        }
        boolean detail=getBool(a,"detail",false);
        var rows=new ArrayList<JsonObject>();
        var metadata=new JsonObject();
        switch (name.equals("kitchen") ? name : getString(a,"view","target")) {
            case "target" -> {
                var p=WorldNavUiApi.get().getLookedBlockPos();
                var hit=mc.objectMouseOver;
                return ok("feet",feet,"dimension",mc.thePlayer.dimension,"held",item(mc.thePlayer.getHeldItem(),detail),
                        "target",p!=null && mc.theWorld.blockExists(p.x,p.y,p.z)?block(mc,p):null,
                        "face",p==null?null:ForgeDirection.getOrientation(hit.sideHit));
            }
            case "kitchen" -> {
                for (var tile:Kitchen.nearby(mc,feet,getInt(a,"radius",16))) {
                    String kind=Kitchen.kind(tile.getClass().getName());
                    var entry=row("pos",Kitchen.position(tile),"kind",kind);
                    if (kind.equals("oven")) entry.addProperty("burning",Kitchen.burning(tile));
                    if (detail && tile instanceof net.minecraft.inventory.IInventory inventory) {
                        var visible=new com.google.gson.JsonArray();
                        for (int i=0;i<inventory.getSizeInventory();i++) {
                            var content=item(inventory.getStackInSlot(i),false);
                            if (content!=null) {
                                content.addProperty("slot",i);
                                visible.add(content);
                            }
                        }
                        entry.add("visible",visible);
                    }
                    rows.add(entry);
                }
            }
            case "bag" -> {
                var bag=mc.thePlayer.inventory;
                metadata.addProperty("selected",bag.currentItem);
                for (int i=0;i<36;i++) {
                    var info=item(bag.mainInventory[i],detail);
                    if (info==null && !detail) continue;
                    if (info==null) info=new JsonObject();
                    info.addProperty("slot",i);
                    rows.add(info);
                }
            }
            case "entities","drops" -> {
                for (Entity e:mc.theWorld.loadedEntityList) {
                    if (e==null || e==mc.thePlayer || e.isDead || e.getDistanceSqToEntity(mc.thePlayer)>radius*radius
                            || !(e instanceof EntityItem) && "drops".equals(getString(a,"view",""))) continue;
                    var pos=new BlockPos3((int)Math.floor(e.posX),(int)Math.floor(e.posY),(int)Math.floor(e.posZ));
                    rows.add(row("entity",e.getEntityId(),"type",e.getClass().getSimpleName(),"pos",pos,
                            "item",e instanceof EntityItem d?item(d.getEntityItem(),detail):null));
                }
            }
            case "blocks" -> {
                var center=a.has("pos")?AgentPlan.position(a.getAsJsonObject("pos")):feet;
                if (center.distSq(feet)>96*96) throw new IllegalArgumentException("pos");
                var positions=new ArrayList<BlockPos3>();
                for (int x=-radius;x<=radius;x++) for (int y=-radius;y<=radius;y++) for (int z=-radius;z<=radius;z++) {
                    var p=new BlockPos3(center.x+x,center.y+y,center.z+z);
                    if (p.distSq(center)<=radius*radius && mc.theWorld.blockExists(p.x,p.y,p.z)
                            && !mc.theWorld.isAirBlock(p.x,p.y,p.z)) positions.add(p);
                }
                positions.sort(Comparator.comparingDouble(p->p.distSq(feet)));
                return blocks(mc,a,positions,metadata);
            }
            case "window" -> {
                var c=mc.thePlayer.openContainer;
                if (c==null) return errJson("没有窗口");
                var slots=ContainerSlotAdapter.inspect(c,null,null);
                metadata.addProperty("window",c.windowId);
                metadata.addProperty("type",c.getClass().getSimpleName());
                String openedBy=DeviceWindow.owner(c);
                if (openedBy!=null) metadata.addProperty("openedBy",openedBy);
                metadata.addProperty("playerOwned",openedBy==null && HeadlessContainerHelper.isPlayerOwnedWindow(mc));
                metadata.addProperty("synced",c==mc.thePlayer.inventoryContainer || ChestWindowSync.received(c));
                metadata.add("cursor",item(mc.thePlayer.inventory.getItemStack(),detail));
                for (Slot s:c.inventorySlots) {
                    if (s==null) continue;
                    var role=role(s,slots,c);
                    if (!detail && (role.equals("bag") || !s.getHasStack())) continue;
                    rows.add(row("slot",s.slotNumber,"role",role,"index",s.getSlotIndex(),"item",item(s.getStack(),detail)));
                }
            }
            default -> throw new IllegalArgumentException("view");
        }
        var query=getString(a,"query","").toLowerCase(Locale.ROOT);
        if (!query.isBlank()) rows.removeIf(r->!r.toString().toLowerCase(Locale.ROOT).contains(query));
        return page(a,rows,metadata);
    }

    private static String role(Slot s,ContainerSlotAdapter slots,net.minecraft.inventory.Container c) {
        if (slots.playerSlots.contains(s)) return "bag";
        if (!Kitchen.role(s).equals("unknown")) return Kitchen.role(s);
        if (slots.craftGridSlots.contains(s)) return "grid";
        if (slots.craftResultSlot==s) return "result";
        if (slots.machineInputSlots.contains(s)) return "input";
        if (slots.machineOutputSlots.contains(s)) return "output";
        if (slots.fuelSlot==s) return "fuel";
        if (slots.batterySlot==s) return "battery";
        if (slots.circuitSlot==s) return "circuit";
        if (slots.storageSlots.contains(s) && c instanceof net.minecraft.inventory.ContainerChest) return "storage";
        return "unknown";
    }
}
