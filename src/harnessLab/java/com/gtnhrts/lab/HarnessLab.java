package com.gtnhrts.lab;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.parts.IPartHost;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.StorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.AEColor;
import appeng.helpers.PatternHelper;
import appeng.tile.misc.TileInterface;
import appeng.tile.storage.TileDrive;
import appeng.util.Platform;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import org.apache.logging.log4j.LogManager;

/** 独立开发服的测试输入和服务端盘点。终端操作、合成和取货均由客户端走正常游戏流程。 */
@Mod(modid="gtnhrtslab",name="GTNH RTS Local Test Fixtures",version="1",acceptableRemoteVersions="*")
public final class HarnessLab {
    @Mod.EventHandler
    public void start(FMLServerStartingEvent event) {
        var server=event.getServer();
        if (Boolean.getBoolean("gtnhrts.lab") && server.isDedicatedServer() && "127.0.0.1".equals(server.getHostname()))
            event.registerServerCommand(new FixtureCommand());
    }

    private static final class FixtureCommand extends CommandBase {
        @Override public String getCommandName() { return "harnesslab"; }
        @Override public String getCommandUsage(ICommandSender sender) { return "harnesslab ae|stock|screen|bees|inventory"; }

        @Override public void processCommand(ICommandSender sender,String[] args) {
            if (!(sender instanceof MinecraftServer server) || args.length!=1) return;
            var log=LogManager.getLogger("HarnessLab");
            try {
                var player=server.getConfigurationManager().func_152612_a("HarnessDev");
                if (player==null || player.dimension!=0) throw new IllegalStateException("测试角色未进入主世界");
                var world=player.worldObj;
                switch (args[0]) {
                    case "ae" -> prepare(player,world);
                    case "bees" -> bees(player);
                    case "inventory" -> {
                        for (var stack:player.inventory.mainInventory) if (stack!=null)
                            log.info("Bag {} @{} x{}",net.minecraft.item.Item.itemRegistry.getNameForObject(stack.getItem()),stack.getItemDamage(),stack.stackSize);
                        for (int[] point:new int[][]{{74,27},{78,27},{78,25},{74,25},{76,25},{76,29},{75,29},{74,29}}) {
                            var tile=world.getTileEntity(point[0],Y,point[1]);
                            log.info("Lab {} {} {}",point[0],point[1],tile==null?"-":tile.getClass().getSimpleName());
                            if (tile instanceof net.minecraft.inventory.IInventory inv) {
                                for (int i=0;i<inv.getSizeInventory();i++) {
                                    var stack=inv.getStackInSlot(i);
                                    if (stack!=null) log.info("  #{} {} @{} x{}",i,net.minecraft.item.Item.itemRegistry.getNameForObject(stack.getItem()),stack.getItemDamage(),stack.stackSize);
                                }
                            }
                        }
                    }
                    case "stock" -> {
                        var drive=(TileDrive)world.getTileEntity(X,Y,Z+1);
                        var cell=drive.getCellInvBySlot(0);
                        for (var block:new net.minecraft.block.Block[]{Blocks.log,Blocks.planks,Blocks.cobblestone,Blocks.crafting_table}) {
                            var wanted=AEApi.instance().storage().createItemStack(new ItemStack(block)).setStackSize(65536);
                            var actual=cell.extractItems(wanted,Actionable.SIMULATE,new BaseActionSource());
                            log.info("ME {} = {}",block.getUnlocalizedName(),actual==null?0:actual.getStackSize());
                        }
                    }
                    case "screen" -> log.info("Server window {} #{} cursor={}",player.openContainer.getClass().getSimpleName(),
                            player.openContainer.windowId,player.inventory.getItemStack());
                    default -> throw new IllegalArgumentException(getCommandUsage(sender));
                }
                log.info("Fixture {} OK",args[0]);
            } catch (Exception | LinkageError e) {
                log.error("Fixture "+args[0]+" failed",e);
            }
        }
    }

    private static void bees(EntityPlayerMP player) throws ReflectiveOperationException {
        var root=Class.forName("forestry.api.apiculture.BeeManager").getField("beeRoot").get(null);
        var species=Class.forName("forestry.api.genetics.ISpeciesRoot");
        var template=species.getMethod("getDefaultTemplate").invoke(root);
        var individual=species.getMethod("templateAsIndividual",Class.forName("[Lforestry.api.genetics.IAllele;")).invoke(root,template);
        var type=Class.forName("forestry.api.apiculture.EnumBeeType");
        for (String bee:new String[]{"PRINCESS","DRONE"}) {
            int id=((Enum<?>)type.getField(bee).get(null)).ordinal();
            var stack=(ItemStack)species.getMethod("getMemberStack",Class.forName("forestry.api.genetics.IIndividual"),int.class)
                    .invoke(root,individual,id);
            if (!player.inventory.addItemStackToInventory(stack)) throw new IllegalStateException("测试背包已满");
        }
    }

    // 仅用于 HarnessDev 测试平台。以一个终端和一套 4k 合成存储组成独立网络。
    private static final int X=78,Y=181,Z=29;

    @SuppressWarnings("unchecked")
    private static void prepare(EntityPlayerMP player,World world) {
        var api=AEApi.instance();
        var def=api.definitions();
        var blocks=def.blocks();
        var disk=def.items().cell1k().maybeStack(1).get();
        IMEInventoryHandler<IAEItemStack> cell=api.registries().cell().getCellInventory(disk,null,StorageChannel.ITEMS);
        for (var input:new ItemStack[]{new ItemStack(Blocks.log,16),new ItemStack(Blocks.cobblestone,64)}) {
            if (cell.injectItems(api.storage().createItemStack(input),Actionable.MODULATE,new BaseActionSource())!=null)
                throw new IllegalStateException("测试盘拒绝物品");
        }
        var pattern=pattern(world,new ItemStack(Blocks.log),1);
        var assembly=pattern(world,new ItemStack(Blocks.planks),2);
        for (int[] offset:new int[][]{{0,0},{0,1},{0,2},{1,1},{2,1},{-1,1}}) {
            if (!world.isAirBlock(X+offset[0],Y,Z+offset[1])) throw new IllegalStateException("测试位置非空");
        }
        if (world.isAirBlock(X,Y-1,Z)) world.setBlock(X,Y-1,Z,Blocks.stone);
        world.setBlock(X,Y,Z+2,blocks.energyCellCreative().maybeBlock().get());
        world.setBlock(X,Y,Z+1,blocks.drive().maybeBlock().get());
        var drive=(TileDrive)world.getTileEntity(X,Y,Z+1);
        drive.getInternalInventory().setInventorySlotContents(0,disk);
        drive.markDirty();
        var cpu=blocks.craftingStorage4k().maybeStack(1).get();
        world.setBlock(X-1,Y,Z+1,blocks.craftingStorage4k().maybeBlock().get(),cpu.getItemDamage(),3);
        world.setBlock(X+2,Y,Z+1,blocks.molecularAssembler().maybeBlock().get());
        world.setBlock(X+1,Y,Z+1,blocks.iface().maybeBlock().get());
        var terminal=(TileInterface)world.getTileEntity(X+1,Y,Z+1);
        var slots=terminal.getInventoryByName("patterns");
        slots.setInventorySlotContents(0,pattern);
        if (assembly!=null) slots.setInventorySlotContents(1,assembly);
        terminal.markDirty();
        var cable=def.parts().cableGlass().stack(AEColor.Transparent,1);
        cable.getItem().onItemUse(cable,player,world,X,Y-1,Z,1,.5f,1f,.5f);
        var bus=(IPartHost)world.getTileEntity(X,Y,Z);
        var screen=def.parts().patternTerminal().maybeStack(1).get();
        if (bus.addPart(screen,ForgeDirection.NORTH,player)==null)
            throw new IllegalStateException("ME 样板终端放置失败");
        world.markBlockForUpdate(X,Y,Z);
    }

    /** 按整合包实际工作台配方生成样板，包括 GTNH 改过的产量。 */
    private static ItemStack pattern(World world,ItemStack input,int side) {
        var matrix=new InventoryCrafting(new Container(){
            @Override public boolean canInteractWith(EntityPlayer player) { return false; }
        },3,3);
        var in=new NBTTagList();
        for (int i=0;i<9;i++) {
            var slot=new NBTTagCompound();
            if (i%3<side && i/3<side) {
                matrix.setInventorySlotContents(i,input.copy());
                Platform.writeItemStackToNBT(input,slot);
            }
            in.appendTag(slot);
        }
        var product=CraftingManager.getInstance().findMatchingRecipe(matrix,world);
        if (product==null && side>1) return null;
        if (product==null) throw new IllegalStateException("本包没有原木工作台配方");
        var out=new NBTTagList();
        out.appendTag(Platform.writeItemStackToNBT(product,new NBTTagCompound()));
        var pattern=AEApi.instance().definitions().items().encodedPattern().maybeStack(1).get();
        var tag=new NBTTagCompound();
        tag.setTag("in",in);
        tag.setTag("out",out);
        tag.setBoolean("crafting",true);
        pattern.setTagCompound(tag);
        new PatternHelper(pattern,world);
        LogManager.getLogger("HarnessLab").info("Pattern {}x {} -> {}",side*side,input,product);
        return pattern;
    }
}
