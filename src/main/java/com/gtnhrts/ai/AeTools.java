package com.gtnhrts.ai;

import appeng.api.AEApi;
import appeng.api.implementations.ICraftingPatternItem;
import appeng.api.parts.IPartHost;
import appeng.api.parts.IPatternTerminal;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.container.implementations.*;
import appeng.container.sync.deltas.AEStackInventoryDelta;
import appeng.container.sync.handlers.AEStackInventorySyncHandler;
import appeng.parts.PartBasicState;
import appeng.parts.networking.PartCable;
import appeng.parts.p2p.PartP2PTunnel;
import appeng.parts.p2p.PartP2PTunnelME;
import appeng.tile.inventory.IAEStackInventory;
import com.google.gson.JsonObject;
import com.gtnhrts.compat.UnifiedStorageBridge;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.BrowserRecipes;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.MaterialReserves;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.GtMachineInspector;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidRegistry;

import java.util.*;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

/** 只访问客户端可见的窗口、背包及线缆渲染数据。写入走 AE 自带终端的同步和编码动作。 */
final class AeTools {
    private AeTools() {}

    static String execute(Minecraft mc,String name,JsonObject a) {
        if (name.startsWith("pattern_") && !name.equals("pattern_draft")) {
            var open=mc.thePlayer.openContainer;
            var pos=UnifiedStorageBridge.openedTerminal(mc,open,null);
            var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
            var access=StorageAccessConfig.get();
            if (DeviceWindow.owner(open)==null || pos==null || !access.isStorageReadable(pos,feet)
                    || !access.isStorageWritable(pos,feet))
                return errJson("请用 open_device 打开允许读写的样板终端，玩家接手后停止编辑");
        }
        return switch (name) {
            case "ae_scan" -> scan(mc,a);
            case "ae_terminal" -> terminal(mc);
            case "pattern_draft" -> drafts(mc,a,false);
            case "pattern_stage" -> drafts(mc,a,true);
            case "pattern_encode" -> encode(mc,a);
            case "pattern_complete" -> complete(mc,a);
            default -> throw new IllegalArgumentException(name);
        };
    }

    private record Link(long frequency,int state,int outputs,long observed) {}
    private static final Map<PartP2PTunnel<?>,Link> links=new WeakHashMap<>();

    // 频率不随线缆渲染同步。只采纳 Waila 当前命中的那一面，不把同格其它部件认成隧道。
    private static void observeTunnel() {
        try {
            var type=Class.forName("mcp.mobius.waila.api.impl.DataAccessorCommon");
            var accessor=type.getField("instance").get(null);
            if (accessor==null || !(type.getMethod("getTileEntity").invoke(accessor) instanceof TileEntity te)
                    || !(te instanceof IPartHost host)) return;
            var hit=(net.minecraft.util.MovingObjectPosition)type.getMethod("getPosition").invoke(accessor);
            if (hit==null || hit.hitVec==null || te.xCoord!=hit.blockX || te.yCoord!=hit.blockY || te.zCoord!=hit.blockZ) return;
            var selected=host.selectPart(hit.hitVec.addVector(-hit.blockX,-hit.blockY,-hit.blockZ));
            if (selected==null || !(selected.part instanceof PartP2PTunnel<?> tunnel)) return;
            var data=(net.minecraft.nbt.NBTTagCompound)type.getMethod("getNBTData").invoke(accessor);
            if (data==null || !data.hasKey("p2p_frequency")) return;
            var state=data.getIntArray("p2p_state");
            if (state.length==2) links.put(tunnel,new Link(data.getLong("p2p_frequency"),state[0],state[1],Minecraft.getSystemTime()));
        } catch (ReflectiveOperationException | LinkageError ignored) {
            // 未安装 Waila 时只报告 AE 自己同步的字段。
        }
    }

    private static JsonObject tunnel(PartP2PTunnel<?> part) {
        long frequency=part.getFrequency();
        var link=links.get(part);
        Boolean output=frequency==0?null:part.isOutput();
        if (link!=null && (frequency==0 || frequency==link.frequency())) {
            frequency=link.frequency();
            if (link.state()!=0) output=link.state()==1;
        } else link=null;
        return row("me",part instanceof PartP2PTunnelME,"frequency",frequency==0?null:Long.toHexString(frequency),
                "output",output,"outputs",link!=null && link.state()==2?link.outputs():null,
                "linked",link==null?null:link.state()!=0,"ageSeconds",link==null?null:(Minecraft.getSystemTime()-link.observed())/1000);
    }

    private static String scan(Minecraft mc,JsonObject a) {
        observeTunnel();
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        int r=getInt(a,"radius",24);
        var nodes=new TreeMap<BlockPos3,JsonObject>(Comparator.comparingDouble((BlockPos3 p) -> p.distSq(feet))
                .thenComparingInt(p -> p.x).thenComparingInt(p -> p.z).thenComparingInt(p -> p.y));
        // 终端和线缆通常不参与 tick，不能从世界的 tick 列表枚举。
        var loaded = new ArrayList<Object>();
        for (int x=(feet.x-r)>>4;x<=(feet.x+r)>>4;x++) for (int z=(feet.z-r)>>4;z<=(feet.z+r)>>4;z++) {
            var chunk=com.gtnhrts.world.StationRegistry.loadedStorageChunk(mc.theWorld,x<<4,feet.y,z<<4);
            if (chunk!=null) loaded.addAll(chunk.chunkTileEntityMap.values());
        }
        for (Object value : loaded) {
            if (!(value instanceof TileEntity te) || te.isInvalid()) continue;
            var p=new BlockPos3(te.xCoord,te.yCoord,te.zCoord);
            if (p.distSq(feet)>r*r) continue;
            if (!(te instanceof IPartHost host)) {
                if (te.getClass().getName().startsWith("appeng.tile."))
                    nodes.put(p,row("pos",p,"ref",SiteMap.remember(mc,p),"device",te.getClass().getSimpleName()));
                continue;
            }
            var data=row("pos",p,"ref",SiteMap.remember(mc,p),"color",host.getColor());
            if (host.getPart(ForgeDirection.UNKNOWN) instanceof PartCable cable) {
                var type=cable.getCableConnectionType();
                boolean dense=type.name().startsWith("DENSE");
                var faces=new LinkedHashMap<String,JsonObject>();
                int[] counts=display(cable);
                for (var d:ForgeDirection.VALID_DIRECTIONS) {
                    if (!cable.isConnected(d) && host.getPart(d)==null) continue;
                    // AE 同步的致密线条纹按 4 频道取整，不能报告成精确用量。
                    int bars=counts==null?-1:counts[d.ordinal()];
                    boolean known=bars>=0 && bars<=8 && (type.name().equals("SMART") || type.name().equals("DENSE"));
                    faces.put(d.name(),row("min",known?bars:null,"max",known?(dense?Math.min(32,bars*4+3):bars):null,
                            "connected",cable.isConnected(d)));
                    if (known && dense) faces.get(d.name()).addProperty("min",bars*4);
                }
                data.add("cable",row("kind",type,"capacity",dense?32:8,"faces",faces));
            }
            var parts=new ArrayList<JsonObject>();
            for (var d:ForgeDirection.VALID_DIRECTIONS) {
                var part=host.getPart(d);
                if (part==null) continue;
                var device=row("face",d,"type",part.getClass().getSimpleName());
                if (part instanceof appeng.parts.reporting.AbstractPartTerminal) {
                    var access=com.gtnhrts.world.StorageAccessConfig.get();
                    device.addProperty("terminal",true);
                    device.addProperty("readable",access.isStorageReadable(p,feet));
                    device.addProperty("writable",access.isStorageWritable(p,feet));
                }
                if (part instanceof PartBasicState state) {
                    device.addProperty("powered",state.isPowered());
                    device.addProperty("online",state.isActive());
                }
                if (part instanceof PartP2PTunnel<?> tunnel) device.add("tunnel",tunnel(tunnel));
                parts.add(device);
            }
            data.add("parts",row("v",parts).get("v"));
            nodes.put(p,data);
        }
        return page(a,List.copyOf(nodes.values()));
    }

    private static int[] display(PartCable cable) {
        try {
            var f=GtMachineInspector.ReflectionCache.findField(PartCable.class,"channelsOnSide");
            var power=GtMachineInspector.ReflectionCache.findField(PartCable.class,"powered");
            if (f!=null && power!=null && power.getBoolean(cable) && f.get(cable) instanceof int[] display && display.length>=6)
                return display;
        } catch (IllegalAccessException ignored) {}
        return null;
    }

    private record Pattern(Map<String,Long> inputs,Map<String,Long> outputs) {}

    private static String goods(IAEStack<?> s) {
        if (s instanceof IAEItemStack item) {
            var key=ItemKeyAdapter.fromStack(item.getItemStack());
            return key==null?null:BrowserRecipes.get().goods(key);
        }
        if (s instanceof IAEFluidStack fluid && fluid.getFluid()!=null)
            return BrowserRecipes.get().goods(com.gtnhrts.production.recipe.ItemKey.fluid(fluid.getFluid().getName()));
        return null;
    }

    private static Map<String,Long> amounts(IAEStack<?>[] slots) {
        var result=new LinkedHashMap<String,Long>();
        for (var s:slots) if (s!=null) {
            String id=goods(s);
            if (id==null) id="unknown";
            result.merge(id,s.getStackSize(),Math::addExact);
        }
        return result;
    }

    private static Map<String,Long> read(IAEStackInventory inv) {
        var slots=new IAEStack<?>[inv.getSizeInventory()];
        for (int i=0;i<slots.length;i++) slots[i]=inv.getAEStackInSlot(i);
        return amounts(slots);
    }

    private static Pattern current(ContainerPatternTerm c) {
        return new Pattern(read(c.inputsSync.get()),read(c.outputsSync.get()));
    }

    private static Set<Pattern> known(Minecraft mc) {
        var found=new LinkedHashSet<Pattern>();
        for (Object value:mc.thePlayer.openContainer.inventorySlots) {
            if (!(value instanceof Slot slot)) continue;
            ItemStack s=slot.getStack();
            if (s==null || !(s.getItem() instanceof ICraftingPatternItem pattern)) continue;
            var details=pattern.getPatternForItem(s,mc.theWorld);
            if (details!=null && !details.isCraftable())
                found.add(new Pattern(amounts(details.getAEInputs()),amounts(details.getAEOutputs())));
        }
        return found;
    }

    private static String terminal(Minecraft mc) {
        var open=mc.thePlayer.openContainer;
        var cpus=open instanceof ContainerCraftingStatus s?s.getCPUs()
                :open instanceof ContainerCraftConfirm c?c.cpuTable.getCPUs():null;
        JsonObject pattern=null, settings=null;
        if (open instanceof ContainerPatternTerm c) {
            var inv=c.getInventoryByName("pattern");
            var blank=inv==null?null:inv.getStackInSlot(0);
            pattern=row("crafting",c.isCraftingMode(),"draft",current(c),"blank",blank==null?0:blank.stackSize,
                    "occupied",inv==null || inv.getStackInSlot(1)!=null,"substitute",c.substituteSync.get(),
                    "inputSlots",c.inputsSync.get().getSizeInventory(),"outputSlots",c.outputsSync.get().getSizeInventory());
        }
        if (open instanceof ContainerInterface c)
            settings=row("blocking",c.getBlockingMode(),"smart",c.getSmartBlockingMode(),
                    "advanced",c.getAdvancedBlockingMode(),"locking",c.getLockCraftingMode(),"insertion",c.getInsertionMode());
        return ok("window",open.getClass().getSimpleName(),"openedBy",DeviceWindow.owner(open),"pattern",pattern,"interface",settings,
                "visiblePatterns",known(mc),"bytesRequired",open instanceof ContainerCraftConfirm c?c.bytesUsed:null,
                "cpus",cpus==null?null:cpus.stream().map(cpu -> row("name",cpu.getName(),"id",cpu.getSerial(),
                        "bytes",cpu.getStorage(),"busy",cpu.isBusy(),"suspended",cpu.isSuspended(),"coprocessors",cpu.getCoprocessors(),
                        "remaining",cpu.getRemainingItems(),"mode",cpu.allowMode())).toList());
    }

    private record Staged(String id,int world,int window,Pattern pattern,int blanks) {
        boolean matches(ContainerPatternTerm c,JsonObject a) {
            return window==c.windowId && world==com.gtnhrts.client.lifecycle.ClientWarmupManager.currentSessionGeneration()
                    && id.equals(a.get("draft").getAsString()) && current(c).equals(pattern);
        }
    }
    private static Staged submitted;
    private static Staged staged;

    private static IAEStack<?> concrete(BrowserRecipes.Part part,Map<String,JsonObject> choices) {
        var api=AEApi.instance().storage();
        var k=part.key();
        if (!part.ore().isEmpty()) {
            var choice=choices.get(part.ore());
            if (choice==null) return null;
            k=key(choice);
            if (!k.hasOreTag(part.ore())) return null;
        }
        if (k==null || k.meta==32767) return null;
        if (part.fluid()) {
            var fluid=FluidRegistry.getFluidStack(k.getFluidName(),part.amount());
            return fluid==null?null:api.createFluidStack(fluid);
        }
        var stack=ItemKeyAdapter.toStack(k,1);
        if (stack==null) return null;
        var ae=api.createItemStack(stack);
        ae.setStackSize(part.amount());
        return ae;
    }

    private static List<IAEStack<?>> resolve(List<BrowserRecipes.Part> parts,Map<String,JsonObject> choices,
                                              List<String> errors,boolean input) {
        var slots=new ArrayList<IAEStack<?>>();
        for (var part:parts) {
            if (input && !part.consumed()) continue;
            if (part.chance()!=10000 || part.amount()<1) {
                errors.add("概率材料或副产物需另行处理 "+part.id());
                continue;
            }
            var slot=concrete(part,choices);
            if (slot==null || goods(slot)==null) errors.add("缺少确定的物品或流体 "+part.id());
            else slots.add(slot);
        }
        if (slots.isEmpty()) errors.add(input?"没有可消耗的输入":"没有固定产出");
        return slots;
    }

    private static String drafts(Minecraft mc,JsonObject a,boolean fill) {
        var known=known(mc);
        var seen=new HashSet<Pattern>();
        var result=new ArrayList<JsonObject>();
        var entries=array(a,"patterns");
        if (fill && entries.size()!=1) return errJson("请逐张填入样板并核实编码结果");
        for (var entry:entries) {
            int i=entry.get("recipe").getAsInt();
            var formulas=BrowserRecipes.get().making(entry.get("goods").getAsString());
            if (i>=formulas.size()) return errJson("请核对配方编号");
            var f=formulas.get(i);
            var choices=new HashMap<String,JsonObject>();
            for (var option:array(entry,"ores")) choices.put(option.get("ore").getAsString(),option);
            var issues=new ArrayList<String>();
            var inputs=resolve(f.inputs(),choices,issues,true);
            var outputs=resolve(f.outputs(),choices,issues,false);
            var pattern=new Pattern(amounts(inputs.toArray(IAEStack<?>[]::new)),amounts(outputs.toArray(IAEStack<?>[]::new)));
            boolean existing=known.contains(pattern) || !seen.add(pattern);
            var fixed=f.inputs().stream().filter(p -> !p.consumed()).toList();
            result.add(row("machine",f.machine(),"circuit",f.circuit(),"fixed",fixed,"pattern",pattern,"issues",issues,"existing",existing));
            if (fill) {
                if (existing || !issues.isEmpty()) return errJson("已有相同样板或材料待核对，请查看 pattern_draft");
                return stage(mc,pattern,inputs,outputs);
            }
        }
        return ok("rows",result,"scope","背包、当前窗口和本批样板");
    }

    private static boolean ready(Minecraft mc,ContainerPatternTerm c) {
        var inv=c.getInventoryByName("pattern");
        return !TaskManager.get().terminalBusy() && mc.thePlayer.inventory.getItemStack()==null && inv!=null
                && inv.getStackInSlot(1)==null && usableBlank(mc,inv.getStackInSlot(0))
                && !c.isCraftingMode() && !c.substituteSync.get() && mc.thePlayer.inventory.getFirstEmptyStack()>=0;
    }

    private static boolean usableBlank(Minecraft mc,ItemStack blank) {
        if (blank==null || !IPatternTerminal.isBlankPattern(blank)) return false;
        var key=ItemKeyAdapter.fromStack(blank);
        if (key==null) return false;
        // 终端样板槽不属于背包或 ME 网络，按编码前实际的总数复核预留。
        var total=StationRegistry.get().collectAvailableStock(mc.thePlayer);
        total.merge(key,blank.stackSize,Integer::sum);
        return MaterialReserves.get().available(mc,total).getOrDefault(key,0)>0;
    }

    private static String loadBlanks(Minecraft mc,ContainerPatternTerm c,net.minecraft.inventory.IInventory inv) {
        var available=StationRegistry.get().planningStock(mc);
        // 数字键交换一次完成，空白槽和热栏之间不经过光标。
        for (int i=0;i<9;i++) {
            var blank=mc.thePlayer.inventory.getStackInSlot(i);
            if (blank==null || !IPatternTerminal.isBlankPattern(blank) || TaskManager.isReservedProductionHotbarSlot(i)
                    || available.getOrDefault(ItemKeyAdapter.fromStack(blank),0)<blank.stackSize) continue;
            for (var slot:c.inventorySlots) {
                if (slot.inventory!=inv || slot.getSlotIndex()!=0 || slot.getHasStack() || !slot.isItemValid(blank)
                        || slot.getSlotStackLimit()<blank.stackSize) continue;
                int amount=blank.stackSize;
                mc.playerController.windowClick(c.windowId,slot.slotNumber,i,2,mc.thePlayer);
                return ok("preparing","blank","slot",i,"expected",amount);
            }
        }
        return errJson("请将未预留的空白样板单独放在快捷栏");
    }

    private static String stage(Minecraft mc,Pattern pattern,List<IAEStack<?>> in,List<IAEStack<?>> out) {
        if (!(mc.thePlayer.openContainer instanceof ContainerPatternTerm c))
            return errJson("请打开样板终端");
        if (!c.inputsSync.get().isEmpty() || !c.outputsSync.get().isEmpty()) return errJson("终端仍有草稿，请先保存或清空");
        if (in.size()>c.inputsSync.get().getSizeInventory() || out.size()>c.outputsSync.get().getSizeInventory())
            return errJson("样板槽不够，请换用扩展样板终端");
        var inv=c.getInventoryByName("pattern");
        var bag=mc.thePlayer.inventory;
        if (inv==null || inv.getStackInSlot(1)!=null || bag.getItemStack()!=null || bag.getFirstEmptyStack()<0
                || TaskManager.get().terminalBusy() || c.substituteSync.get())
            return errJson("请关闭替代，清空成品槽和光标，并留一个背包空格");
        if (inv.getStackInSlot(0)==null) return loadBlanks(mc,c,inv);
        if (c.isCraftingMode()) {
            c.craftingModeSync.set(false);
            return ok("preparing","processing");
        }
        if (!ready(mc,c)) return errJson("请检查样板终端的模式和空白样板预留");
        fill(c.inputsSync,in);
        fill(c.outputsSync,out);
        staged=new Staged(UUID.randomUUID().toString(),com.gtnhrts.client.lifecycle.ClientWarmupManager.currentSessionGeneration(),
                c.windowId,pattern,c.getInventoryByName("pattern").getStackInSlot(0).stackSize);
        return ok("draft",staged.id,"pattern",pattern);
    }

    private static void fill(AEStackInventorySyncHandler sync,List<IAEStack<?>> slots) {
        for (int i=0;i<slots.size();i++) sync.applyAndQueueDelta(new AEStackInventoryDelta(i,slots.get(i)));
    }

    private static String encode(Minecraft mc,JsonObject a) {
        if (!(mc.thePlayer.openContainer instanceof ContainerPatternTerm c) || !ready(mc,c) || staged==null
                || !staged.matches(c,a) || known(mc).contains(staged.pattern))
            return errJson("窗口、材料或样板已变化，请重新检查样板终端");
        submitted=staged;
        staged=null;
        c.encodeAndMoveToInventoryAction.send(false);
        return ok("submitted",true,"next","请检查背包里的已编码样板及空白样板消耗");
    }

    private static String complete(Minecraft mc,JsonObject a) {
        if (!(mc.thePlayer.openContainer instanceof ContainerPatternTerm c) || submitted==null || !submitted.matches(c,a)
                || c.isCraftingMode() || !known(mc).contains(submitted.pattern)) return errJson("草稿已变化或未收到样板，请手动核对");
        var inv=c.getInventoryByName("pattern");
        var blank=inv.getStackInSlot(0);
        if (inv.getStackInSlot(1)!=null || (blank==null?0:blank.stackSize)!=submitted.blanks-1)
            return errJson("请检查样板槽的变化");
        submitted=null;
        c.clearAction.send();
        return ok("verified",true);
    }
}
