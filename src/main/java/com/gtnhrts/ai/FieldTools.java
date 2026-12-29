package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.features.bees.BeeBreedingAutoController;
import com.gtnhrts.features.crops.CropsFarmZoneStore;
import com.gtnhrts.features.crops.CropsNhAutoController;
import com.gtnhrts.features.crops.CropsNhRegistryBridge;
import com.gtnhrts.features.crops.CropSeedBank;
import com.gtnhrts.features.mining.MiningManager;
import com.gtnhrts.features.thaumcraft.Tc4ResearchAutoController;
import com.gtnhrts.features.thaumcraft.Tc4AspectMaterials;
import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.production.recipe.MaterialReserves;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.inventory.Slot;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

/** 读数和控制分开。长期作业只在控制器报告目标达成时交付成功回执。 */
final class FieldTools {
    private FieldTools() {}

    private static String aspects(Minecraft mc,JsonObject args) {
        var snapshot=Tc4AspectMaterials.get().snapshot(mc);
        var status=row("available",!snapshot.aspects().isEmpty(),"loading",snapshot.loading(),
                "scanned",snapshot.scanned(),"items",snapshot.total());
        String tag=getString(args,"tag","").toLowerCase(Locale.ROOT);
        String query=getString(args,"query","").toLowerCase(Locale.ROOT);
        var rows=new ArrayList<JsonObject>();
        if (tag.isEmpty()) {
            for (var info:snapshot.aspects()) {
                var sources=snapshot.rows(info.tag());
                if (sources.isEmpty() || !(info.tag()+" "+info.name()).toLowerCase(Locale.ROOT).contains(query)) continue;
                rows.add(row("tag",info.tag(),"name",info.name(),"sources",sources.size()));
            }
        } else {
            var stock=StationRegistry.get().getAvailableStockReadOnly(mc.thePlayer);
            var usable=MaterialReserves.get().available(mc,stock);
            boolean detail=getBool(args,"detail",false);
            for (var source:snapshot.rows(tag)) {
                var item=stockItem(source.key(),stock.getOrDefault(source.key(),0));
                if (!query.isEmpty() && !item.toString().toLowerCase(Locale.ROOT).contains(query)) continue;
                add(item,"each",source.amount(),"usable",usable.getOrDefault(source.key(),0),
                        "eligible",source.eligible(),"selected",source.selected(),"aspects",detail?source.aspects():null);
                rows.add(item);
            }
        }
        return page(args,rows,status);
    }

    static JsonObject housing(Minecraft mc) {
        var open=mc.thePlayer.openContainer;
        var hive=BeeBreedingAutoController.housing(open);
        if (hive==null || !ChestWindowSync.received(open)) throw new IllegalArgumentException("尚无同步的蜂箱窗口");
        var outputs=hive.outputs().stream().filter(Slot::getHasStack).map(FieldTools::beeSlot).toList();
        return row("queen",beeSlot(hive.queen()),"drone",beeSlot(hive.drone()),"outputs",outputs,
                "capacity",hive.outputs().size(),"errors",hive.errors());
    }

    private static JsonObject beeSlot(Slot slot) {
        var result=row("slot",slot.slotNumber);
        if (slot.getHasStack()) add(result,"item",SceneTools.item(slot.getStack(),false),
                "bee",BeeBreedingAutoController.inspectBee(slot.getStack(),slot.slotNumber));
        return result;
    }

    static String survey(Minecraft mc,String name,JsonObject args) {
        if (name.equals("aspect_sources")) return aspects(mc,args);
        if (name.equals("research_status"))
            return ok("available",Tc4ResearchAutoController.isAvailable(),
                    "table",Tc4ResearchAutoController.get().inspect(mc,getBool(args,"detail",false)));
        String view=getString(args,"view","status");
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        int radius=getInt(args,"radius",12);
        List<?> rows;
        JsonObject status;
        if (name.equals("crop_survey")) {
            var crops=CropsNhAutoController.get();
            status=row("available",CropsNhAutoController.isAvailable(),"active",crops.isActive(),"mode",crops.getMode(),
                    "checkpoint",crops.hasCheckpoint(),"status",crops.getStatusText(),"fields",crops.fieldProgress());
            rows=switch(view) {
                case "status" -> List.of();
                case "zones" -> CropsFarmZoneStore.get().getAllZones().stream()
                        .map(z -> row("id",z.id,"name",z.name,"x1",z.minX,"x2",z.maxX,"y",z.y,"z1",z.minZ,"z2",z.maxZ)).toList();
                case "seeds" -> CropSeedBank.list(mc);
                case "crops" -> CropsNhRegistryBridge.getAllRegisteredCropRecords();
                case "plots" -> {
                    var plots=new ArrayList<JsonObject>();
                    for (var plot:CropsNhAutoController.scanFarmPlots(mc.theWorld,feet,radius)) {
                        var p=plot.pos;
                        var info=row("plot",plot).getAsJsonObject("plot");
                        info.addProperty("ref",SiteMap.remember(mc,p));
                        var soil=mc.theWorld.getBlock(p.x,p.y-1,p.z);
                        if (soil==net.minecraft.init.Blocks.farmland)
                            info.addProperty("moisture",mc.theWorld.getBlockMetadata(p.x,p.y-1,p.z)&7);
                        if (getBool(args,"detail",false))
                            add(info,"soil",net.minecraft.block.Block.blockRegistry.getNameForObject(soil),
                                    "light",mc.theWorld.getBlockLightValue(p.x,p.y,p.z));
                        plots.add(info);
                    }
                    yield plots;
                }
                case "mutations" -> CropsNhAutoController.loadLiveMutations();
                default -> throw new IllegalArgumentException("view");
            };
        } else {
            if (view.equals("housing")) return ok("housing",housing(mc));
            var bees=BeeBreedingAutoController.get();
            status=row("available",BeeBreedingAutoController.isAvailable(),"active",bees.isActive(),
                    "status",bees.getStatusText(),"generations",bees.getGenerationsCompleted(),"missingApiary",bees.missingApiary());
            rows=switch(view) {
                case "status" -> List.of();
                case "apiaries" -> BeeBreedingAutoController.findNearbyApiaries(mc.theWorld,feet,radius).stream()
                        .map(p -> row("pos",p,"ref",SiteMap.remember(mc,p),"permitted",StorageAccessConfig.get().isStationPermitted(p,feet))).toList();
                case "species" -> BeeBreedingAutoController.loadAllRegisteredSpecies();
                case "mutations" -> BeeBreedingAutoController.loadLiveMutations();
                case "bag" -> {
                    var stock=new ArrayList<JsonObject>();
                    var inventory=mc.thePlayer.inventory.mainInventory;
                    for (int slot=0;slot<inventory.length;slot++) {
                        var bee=BeeBreedingAutoController.inspectBee(inventory[slot],slot);
                        if (bee!=null) stock.add(row("bee",bee,"count",inventory[slot].stackSize));
                    }
                    yield stock;
                }
                default -> throw new IllegalArgumentException("view");
            };
        }
        String text=getString(args,"query","").toLowerCase(Locale.ROOT);
        if (!text.isEmpty()) rows=rows.stream().filter(v -> row("v",v).toString().toLowerCase(Locale.ROOT).contains(text)).toList();
        return page(args,rows,status);
    }

    static Activity watch(Minecraft mc,String action) {
        return switch(action) {
            case "bees_control" -> BeeBreedingAutoController.get().isActive()?new Activity(action):null;
            case "crops_control" -> CropsNhAutoController.get().isActive()?new Activity(action):null;
            case "oresim_mine_vein" -> MiningManager.get().getMiner().isActive()?new Activity(action):null;
            case "tc4_solve_research" -> {
                var watcher=new Activity(action);
                watcher.table=mc.currentScreen;
                watcher.note=Tc4ResearchAutoController.get().inspect(mc,false).key();
                yield watcher;
            }
            default -> null;
        };
    }

    static final class Activity {
        final String name;
        private GuiScreen table;
        private String note;
        private int wait;

        private Activity(String name) { this.name=name; }

        void observe(Minecraft mc,TaskReceipts tasks) {
            switch(name) {
                case "crops_control" -> {
                    var crops=CropsNhAutoController.get();
                    if (crops.isActive()) tasks.update("running",crops.getStatusText(),"");
                    else if (crops.completed()) tasks.finish(this,true,-1,crops.getStatusText());
                    else if (crops.hasCheckpoint()) tasks.defer(this,crops.getStatusText(),"核实农田后 crops_control resume");
                    else tasks.finish(this,false,-1,crops.getStatusText());
                }
                case "bees_control" -> {
                    var bees=BeeBreedingAutoController.get();
                    tasks.current().addProperty("generations",bees.getGenerationsCompleted());
                    var open=mc.thePlayer.openContainer;
                    if (bees.isActive() && ChestWindowSync.received(open)) {
                        var hive=BeeBreedingAutoController.housing(open);
                        if (hive!=null) {
                            var tile=hive.tile();
                            add(tasks.current(),"position",new com.gtnhrts.world.BlockPos3(tile.xCoord,tile.yCoord,tile.zCoord),
                                    "housing",housing(mc));
                        }
                    }
                    if (!bees.isActive()) tasks.finish(this,bees.completed(),-1,bees.getStatusText());
                    else if (bees.missingApiary()) tasks.update("paused",bees.getStatusText(),"核对 bee_survey apiaries 或停止");
                    else tasks.update("running",bees.getStatusText(),"");
                }
                case "oresim_mine_vein" -> {
                    var miner=MiningManager.get().getMiner();
                    tasks.current().addProperty("mined",miner.getMinedCount());
                    if (miner.isActive()) tasks.update("running",miner.getStatusText(),"");
                    else tasks.finish(this,miner.surveyedAll() && miner.getMinedCount()>0,-1,miner.getStatusText());
                }
                case "tc4_solve_research" -> {
                    var solver=Tc4ResearchAutoController.get();
                    Tc4ResearchAutoController.Table read;
                    try {
                        read=solver.inspect(mc,false);
                    } catch (IllegalArgumentException unavailable) {
                        solver.cancelPackets();
                        tasks.interrupt("window","无法读取研究台，请重新核实笔记");
                        return;
                    }
                    if (mc.currentScreen!=table || !read.open() || !note.equals(read.key())) {
                        solver.cancelPackets();
                        tasks.interrupt("window","研究台或笔记已改变，请核实进度");
                    } else if (read.complete()) {
                        solver.cancelPackets();
                        tasks.finish(this,true,-1,"研究笔记已完成");
                    } else if (read.pending()>0) tasks.update("running","待发送 "+read.pending(),"");
                    else if (++wait>100) tasks.defer(this,"笔记尚未确认完成","复查 research_status");
                    else tasks.update("running","等待研究台同步","");
                }
            }
        }
    }
}
