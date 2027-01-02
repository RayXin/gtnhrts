package com.gtnhrts.dev;

import com.gtnhrts.GtnhRtsMod;
import com.gtnhrts.ai.MiningTools;
import com.gtnhrts.compat.tinkers.TinkersRecipeBridge;
import com.gtnhrts.features.mining.GtnhOreSimulator;
import com.gtnhrts.features.mining.MiningManager;
import com.gtnhrts.features.mining.automation.MiningAction;
import com.gtnhrts.features.mining.automation.MiningArea;
import com.gtnhrts.features.mining.math.GtnhOreSimMath.VeinRoll;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.world.BlockPos3;
import gregtech.common.ores.OreManager;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Teleporter;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.function.BiConsumer;

/** 只在新建单人世界中选取天然矿脉。测试入口在矿脉西侧，开路、采掘和回收均走正式指令。 */
final class VeinMiningCheck {
    private record Sample(int dim, String name, MiningArea row, BlockPos3 ore, int ores) {}
    private int trial, started, east, stable;
    private boolean preparing, checking;
    private volatile Sample sample;
    private volatile String error, result;
    private MiningAction action;
    private MiningAction single;
    private final List<BlockPos3> hardOres = new ArrayList<>();
    private final Set<String> used = new HashSet<>();
    private final List<ItemStack> tools = new ArrayList<>();
    private BlockPos3 last, mouth;
    private boolean detour;

    boolean tick(Minecraft mc, int tick, Queue<Runnable> server, BiConsumer<Boolean,String> check) {
        if (error != null) throw new IllegalStateException(error);
        if (result != null) {
            check.accept(true,result);
            if (++trial == 3) return true;
            result = null;
            sample = null;
            action = null;
            preparing = checking = false;
            stable = 0;
            used.clear();
        }
        if (checking) return false;
        if (!preparing) {
            if (!mc.isSingleplayer() || !mc.getIntegratedServer().getFolderName().startsWith("gtnhrts-ui-"))
                throw new IllegalStateException("Expected new dev world");
            tools.clear();
            hardOres.clear();
            int material = trial==1 ? 16 : 10;
            for (String id : List.of("hammer","pickaxe","excavator","shovel")) {
                var spec = TinkersRecipeBridge.getAvailableTools().stream()
                        .filter(t -> ("TConstruct:"+id).equalsIgnoreCase(t.registryId)).findFirst().orElseThrow();
                var stack = TinkersRecipeBridge.buildToolStack(spec,material,material,material,material);
                if (stack == null) throw new IllegalStateException("Missing " + id);
                tools.add(stack);
            }
            preparing = true;
            started = tick;
            server.add(() -> {
                try { prepare(); }
                catch (Throwable t) { error = t.toString(); GtnhRtsMod.LOG.error("[VeinTest] setup",t); }
            });
            return false;
        }
        if (tick-started > 4800) throw new IllegalStateException("Timed out on " + sample);
        if (sample == null || mc.thePlayer == null || mc.theWorld == null || mc.thePlayer.dimension != sample.dim)
            return false;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var row = sample.row;
        var p = sample.ore;
        if (action == null) {
            if (trial==1 && single!=null) {
                if (TaskManager.get().mining()==single) return false;
                var hard = new BlockPos3(row.west()-7,row.bottom()+1,row.north()+1);
                if (!"completed".equals(single.code()) || single.mined()!=1
                        || !"harvest_level".equals(single.skipped().get(hard))
                        || mc.theWorld.isAirBlock(hard.x,hard.y,hard.z)
                        || !mc.theWorld.isAirBlock(hard.x+3,hard.y,hard.z))
                    throw new IllegalStateException(single.getStatusText()+" skipped="+single.skipped());
                check.accept(true,"#mine skipped="+single.skipped()+" mined="+single.mined());
            } else if (!mc.thePlayer.onGround || mc.thePlayer.inventory.mainInventory[3] == null
                    || feet.x != row.west()-6 || !mc.theWorld.blockExists(p.x,p.y,p.z) || ++stable < 15) return false;
            if (mc.thePlayer.capabilities.isCreativeMode) throw new IllegalStateException("Expected survival");
            MiningManager.get().tryAutoDetectSingleplayerSeed();
            mc.displayGuiScreen(null);
            if (trial==1 && single==null) {
                MiningTools.command(mc,"#mine 1 TConstruct:SearedBrick@2 minecraft:soul_sand");
                single = TaskManager.get().mining();
                if (single==null) throw new IllegalStateException("Single mining did not start");
                return false;
            }
            MiningTools.command(mc,"#minevein " + p.x + " " + p.y + " " + p.z);
            action = TaskManager.get().mining();
            if (action == null) throw new IllegalStateException("Mining did not start");
            east = feet.x;
            GtnhRtsMod.LOG.info("[VeinTest] starting {} from {}",sample,feet);
        }
        if (action.paused() || TaskManager.get().mining() != action)
            throw new IllegalStateException(action.getStatusText() + " " + action.skipped());
        east = Math.max(east,feet.x);
        if (trial==2 && feet.x<row.west() && feet.z!=row.north()+1) detour=true;
        var held = mc.thePlayer.getHeldItem();
        if (held != null) used.add(held.getItem().getClass().getSimpleName());
        if (tick%60 == 0 || !feet.equals(last)) {
            GtnhRtsMod.LOG.info("[VeinTest] tick={} feet={} focus={} {} tools={} sealed={}",tick,feet,
                    action.focus(),action.getStatusText(),used,action.sealed());
            last = feet;
        }
        if (action.currentRow() == null || row.equals(action.currentRow())) return false;
        if (action.currentRow().north() != row.south() || action.currentRow().west() != row.west())
            throw new IllegalStateException("Unexpected row " + action.currentRow() + ", expected " + row);
        if (action.focus() == null || action.focus().z < row.south()) return false;
        String stats = sample + " cleared=" + action.cleared() + " ores=" + action.mined() + " strikes=" + action.strikes()
                + " sealed=" + action.sealed() + " torches=" + action.torches() + " east=" + east
                + " tools=" + used + " skipped=" + action.skipped() + " detour=" + detour;
        MiningTools.control(mc,"#stop");
        checking = true;
        server.add(() -> {
            try {
                var world = MinecraftServer.getServer().worldServerForDimension(sample.dim);
                var left = new ArrayList<String>();
                var barriers = new ArrayList<BlockPos3>();
                for (var hard : hardOres) {
                    if (!"harvest_level".equals(action.skipped().get(hard))
                            || world.getBlock(hard.x,hard.y,hard.z)!=Block.getBlockFromName("TConstruct:SearedBrick")
                            || world.getBlockMetadata(hard.x,hard.y,hard.z)!=hardOres.indexOf(hard)+1)
                        throw new IllegalStateException(stats + " expected to bypass " + hard);
                }
                for (int x=row.west(); x<row.east(); x++) for (int z=row.north(); z<row.south(); z++)
                    for (int y=row.bottom(); y<=row.top(); y++) {
                        var b = world.getBlock(x,y,z);
                        if (b==Blocks.air || b==Blocks.torch) continue;
                        var cell = new BlockPos3(x,y,z);
                        if (hardOres.contains(cell)) continue;
                        boolean liquid = false;
                        for (var d : ForgeDirection.VALID_DIRECTIONS)
                            liquid |= world.getBlock(x+d.offsetX,y+d.offsetY,z+d.offsetZ).getMaterial().isLiquid();
                        if (liquid && "protected".equals(action.skipped().get(cell))) barriers.add(cell);
                        else left.add(Block.blockRegistry.getNameForObject(b)+" at "+cell);
                    }
                if (!left.isEmpty() || east < row.east()-2 || action.mined()<sample.ores || action.strikes()==0
                        || !used.contains("Pickaxe") || !used.contains("Hammer") || trial==2 &&
                        (!used.contains("Excavator") || !used.contains("Shovel") || action.sealed()<2 || !detour
                        || !world.getBlock(mouth.x,mouth.y,mouth.z).isNormalCube()
                        || !world.getBlock(mouth.x,mouth.y+1,mouth.z).isNormalCube()))
                    throw new IllegalStateException(stats + " remaining=" + left);
                result = stats + " liquid barriers=" + barriers + " unexpected blocks=0";
            } catch (Throwable t) { error=t.toString(); }
        });
        return false;
    }

    private void prepare() {
        var srv = MinecraftServer.getServer();
        int dim = trial==0 ? 0 : -1;
        WorldServer world = srv.worldServerForDimension(dim);
        var owner = (EntityPlayerMP) srv.getConfigurationManager().playerEntityList.get(0);
        var spawn = world.getSpawnPoint();
        var results = GtnhOreSimulator.findNearestVeins(world.getSeed(),dim,GtnhOreSimulator.getDimensionName(world),
                dim==0 ? spawn.posX : 0,dim==0 ? spawn.posZ : 0,14,"",80,world);
        GtnhRtsMod.LOG.info("[VeinTest] dim={} candidates={}",dim,results.size());
        for (var candidate : results) {
            var roll = candidate.roll;
            if (roll.veinMinY < 8 || roll.veinMinY > (dim==0 ? 47 : 110) || roll.veinEastX-roll.veinWestX < 12) continue;
            var chosen = inspect(world,roll);
            if (chosen==null) continue;
            var row = chosen.row;
            int x = row.west()-6, y=row.bottom(), z=row.north()+1;
            if (trial==1) {
                // 只替换围岩，保留天然 GT 矿石。钴在行进中心线上，阿迪特在侧边。
                var hard = Block.getBlockFromName("TConstruct:SearedBrick");
                hardOres.clear();
                for (int at=row.west()+3;at<row.east()-3 && hardOres.size()<2;at++) {
                    int side=z+hardOres.size();
                    if (world.getBlock(at,y+1,side)!=Blocks.netherrack) continue;
                    hardOres.add(new BlockPos3(at,y+1,side));
                    at+=2;
                }
                if (hardOres.size()!=2) continue;
                for (var cell : hardOres) world.setBlock(cell.x,cell.y,cell.z,hard,hardOres.indexOf(cell)+1,3);
                world.setBlock(x-1,y+1,z,hard,2,3);
                world.setBlock(x+2,y+1,z,Blocks.soul_sand,0,3);
            }
            if (trial==2) {
                world.setBlock(x+1,y+1,z,Blocks.soul_sand,0,3);
                Block[] blocks = {Blocks.soul_sand,Block.getBlockFromName("BiomesOPlenty:ash"),
                        Block.getBlockFromName("BiomesOPlenty:flesh"),Block.getBlockFromName("BiomesOPlenty:ashStone")};
                int at = row.west()+2;
                for (var block : blocks) {
                    while (at<row.east() && world.getBlock(at,y+1,z)!=Blocks.netherrack) at++;
                    if (at>=row.east()) break;
                    for (int dy=0;dy<3;dy++) for (int dz=-1;dz<=1;dz++)
                        if (world.getBlock(at,y+dy,z+dz)==Blocks.netherrack)
                            world.setBlock(at,y+dy,z+dz,block,0,3);
                    GtnhRtsMod.LOG.info("[VeinTest] mixed face {} x={} tool={}",
                            Block.blockRegistry.getNameForObject(block),at,block.getHarvestTool(0));
                    at++;
                }
                int cross = at+1;
                while (cross<row.east()-1 && (world.getBlock(cross,y,z-1)!=Blocks.netherrack
                        || world.getBlock(cross,y+1,z-1)!=Blocks.netherrack)) cross++;
                if (cross>=row.east()-1) continue;
                mouth = new BlockPos3(cross,y,z-2);
                for (int dz=1;dz<=5;dz++) for (int dy=0;dy<2;dy++)
                    world.setBlockToAir(cross,y+dy,z-dz);
                for (int dy=0;dy<4;dy++) world.setBlock(x+2,y+dy,z,Blocks.bedrock,0,3);
            }
            world.setBlockToAir(x,y,z);
            world.setBlockToAir(x,y+1,z);
            if (owner.dimension!=dim) srv.getConfigurationManager().transferPlayerToDimension(owner,dim,new Teleporter(world) {
                @Override public void placeInPortal(Entity entity,double a,double b,double c,float yaw) {
                    entity.setLocationAndAngles(x+.5,y,z+.5,-90,0);
                    entity.motionX = entity.motionY = entity.motionZ = 0;
                }
            });
            owner.playerNetServerHandler.setPlayerLocation(x+.5,y,z+.5,-90,0);
            owner.inventory.clearInventory(null,-1);
            for (int i=0;i<tools.size();i++) owner.inventory.mainInventory[i]=tools.get(i).copy();
            owner.inventory.mainInventory[4] = new ItemStack(Blocks.torch,64);
            owner.inventory.mainInventory[5] = new ItemStack(Blocks.cobblestone,64);
            owner.inventory.mainInventory[6] = new ItemStack(Items.cooked_beef,32);
            owner.inventoryContainer.detectAndSendChanges();
            GtnhRtsMod.LOG.info("[VeinTest] prepared {}",chosen);
            sample=chosen;
            return;
        }
        throw new IllegalStateException("No suitable natural vein for dim " + dim);
    }

    private static Sample inspect(WorldServer world, VeinRoll roll) {
        var row = new MiningArea(roll.veinWestX,roll.veinEastX,roll.veinNorthZ,roll.veinNorthZ+3,
                roll.veinMinY+5,roll.veinMinY+7);
        for (int cx=(row.west()-6)>>4;cx<=((row.east()+1)>>4)+1;cx++)
            for (int cz=(row.north()-2)>>4;cz<=((row.south()+1)>>4)+1;cz++) world.getChunkProvider().loadChunk(cx,cz);
        BlockPos3 start=null;
        int count=0;
        for (int x=row.west()-6;x<row.east();x++) for (int z=row.north();z<row.south();z++)
            for (int y=row.bottom()-1;y<=row.top();y++) {
                var b=world.getBlock(x,y,z);
                if (b==Blocks.stone || b==Blocks.netherrack || b==Blocks.dirt || b==Blocks.gravel) continue;
                try (var info=OreManager.getOreInfo(world,x,y,z)) {
                    if (info==null || info.material==null || !info.isNatural) return null;
                    if (x<row.west() || y<row.bottom() || info.isSmall) continue;
                    int id=info.material.getId();
                    var v=roll.vein;
                    if (id==v.primaryId || id==v.secondaryId || id==v.betweenId || id==v.sporadicId) {
                        if (start==null) start=new BlockPos3(x,y,z);
                        count++;
                    }
                }
            }
        return start==null ? null : new Sample(world.provider.dimensionId,roll.vein.displayName,row,start,count);
    }
}
