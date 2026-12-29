package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.building.projection.*;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.*;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemBlock;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.*;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

final class SiteTools {
    private final Minecraft mc;
    private final BlockPos3 feet;
    private final Set<BlockPos3> reserved = new HashSet<>();

    private SiteTools(Minecraft mc) {
        this.mc=mc;
        feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        reserved.add(feet);
        reserved.add(feet.up());
        for (var s : StationRegistry.get().getWorkspaceDevices(feet)) {
            var p = s.pos;
            if (!loaded(p) || s.type==StationType.STORAGE) continue;
            var te = mc.theWorld.getTileEntity(p.x,p.y,p.z);
            if (te instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt) {
                reserve(p,gt.getFrontFacing());
                var reading=MachineSurvey.last(s);
                if (reading!=null && reading.settings()!=null) reserve(p,reading.settings().front());
            }
        }
    }

    private void reserve(BlockPos3 p,ForgeDirection d) {
        if (d==null || d==ForgeDirection.UNKNOWN) return;
        var face=p.offset(d.offsetX,d.offsetY,d.offsetZ);
        reserved.add(face);
        reserved.add(face.up());
    }

    private boolean loaded(BlockPos3 p) { return StationRegistry.loadedStorageChunk(mc.theWorld,p.x,p.y,p.z)!=null; }
    private boolean clear(BlockPos3 p) {
        return p.y>0 && p.y<255 && p.distSq(feet)<=96*96 && loaded(p) && !reserved.contains(p)
                && mc.theWorld.isAirBlock(p.x,p.y,p.z) && StorageAccessConfig.get().allowsFieldChange(p);
    }

    static String execute(Minecraft mc,String name,JsonObject a) {
        var site = new SiteTools(mc);
        return switch (name) {
            case "survey_site" -> site.survey(a);
            case "route_line" -> site.route(a);
            case "check_structure" -> site.structure(a);
            case "check_chunks" -> site.chunks(a);
            case "show_markers" -> site.show(a);
            case "connect_line" -> site.connect(a);
            case "line_inspection" -> site.inspect(a);
            case "machine_shape" -> site.shape(a);
            case "preview_layout" -> site.layout(a);
            default -> throw new IllegalArgumentException(name);
        };
    }

    private String survey(JsonObject a) {
        int width=getInt(a,"width",7), depth=getInt(a,"length",9), height=getInt(a,"height",2), radius=getInt(a,"radius",20);
        var ahead=ProjectionMath.facingFromRotateSteps(2,mc.thePlayer.rotationYaw);
        var open = new HashMap<BlockPos3,Boolean>();
        var choices = new ArrayList<JsonObject>();
        // 每格地形只查一次。分方向各选最近的一片地，入口在面向玩家的一边。
        for (int turn : new int[]{0,1,3,2}) {
            var d=ProjectionMath.rotateClockwise(ahead,turn);
            direction:
            for (int f=1;f<=radius;f++) for (int off=0;off<=2*f;off++) {
                int side=(off%2==0?1:-1)*((off+1)/2)-width/2;
                var first=feet.offset(f*d.dx-side*d.dz,0,f*d.dz+side*d.dx);
                boolean fits=true;
                for (int z=0;fits && z<depth;z++) for (int x=0;x<width;x++) {
                    var p=first.offset(z*d.dx-x*d.dz,0,z*d.dz+x*d.dx);
                    if (!open.computeIfAbsent(p,k -> {
                        if (!loaded(k) || !StorageAccessConfig.get().allowsFieldChange(k.down())
                                || mc.theWorld.getTileEntity(k.x,k.y-1,k.z)!=null
                                || !mc.theWorld.isSideSolid(k.x,k.y-1,k.z,ForgeDirection.UP)) return false;
                        for (int y=0;y<height;y++) if (!clear(k.up(y))) return false;
                        return true;
                    })) { fits=false; break; }
                }
                if (!fits) continue;
                choices.add(row("first",first,"forward",d,"depthX",d.dx,"depthZ",d.dz,"widthX",-d.dz,"widthZ",d.dx));
                break direction;
            }
        }
        return ok("origin",feet,"width",width,"length",depth,"height",height,"sites",choices);
    }

    private String route(JsonObject a) {
        var from=AgentPlan.position(a.getAsJsonObject("from"));
        var to=AgentPlan.position(a.getAsJsonObject("to"));
        if (!loaded(from) || !loaded(to) || from.distSq(feet)>96*96 || to.distSq(feet)>96*96)
            return errJson("请走近线路两端，确认区块已加载");
        String kind = a.get("kind").getAsString();
        if (!Set.of("power","pipe","me").contains(kind)) return errJson("支持 power、pipe、me 三类线路");
        boolean isolate=getBool(a,"isolate",true);
        var adjacent = new HashMap<BlockPos3,Set<BlockPos3>>();
        var old = new HashMap<BlockPos3,Boolean>();
        var avoid = new HashSet<BlockPos3>();
        for (var r : array(a,"avoid")) avoid.add(AgentPlan.position(r));
        var route = CableRoute.plan(from,to,p -> {
            if (!clear(p) || avoid.contains(p)) return -1;
            for (var side : CableRoute.SIDES) {
                var near = CableRoute.next(p,side);
                if (near.equals(from) || near.equals(to)) continue;
                if (avoid.contains(near) || old.computeIfAbsent(near,this::conduit)) {
                    if (isolate) return -1;
                    adjacent.computeIfAbsent(p,k -> new LinkedHashSet<>()).add(near);
                }
            }
            return (adjacent.containsKey(p)?45:0)+(kind.equals("pipe") && p.y!=from.y?3:0);
        });
        if (route==null) return errJson("没有找到可用的走线空间，请换接入面或分段规划");
        var risks = route.blocks().stream().filter(adjacent::containsKey).map(p -> row("pos",p,"neighbors",adjacent.get(p))).toList();
        return ok("kind",kind,"from",from,"to",to,"blocks",route.blocks(),"count",route.blocks().size(),
                "bends",route.bends(),"crossings",route.crossings(),"possibleConnections",risks);
    }

    private boolean conduit(BlockPos3 p) {
        if (!loaded(p)) return true;
        var te=mc.theWorld.getTileEntity(p.x,p.y,p.z);
        if (te==null) return false;
        Object tile=te instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt?gt.getMetaTileEntity():te;
        if (tile==null) return false;
        String cls=tile.getClass().getName().toLowerCase(Locale.ROOT);
        return cls.contains("cable") || cls.contains("pipe") || cls.contains("conduit") || cls.contains("multipart");
    }

    private String connect(JsonObject a) {
        String kind=a.get("kind").getAsString();
        if (!kind.equals("pipe") && !kind.equals("power")) return errJson("请选择导线或流体管");
        var path=array(a,"points").stream().map(AgentPlan::position).toList();
        var op=new com.gtnhrts.production.execution.actions.ConnectLineAction(mc,path,feet,kind.equals("power"));
        return op.complete()?ok("started",false,"connected",true):startOperation("补接管线",op);
    }

    private String inspect(JsonObject a) {
        var path=array(a,"points").stream().map(AgentPlan::position).toList();
        if (path.size()<2 || new HashSet<>(path).size()!=path.size()) return errJson("请按顺序指定不重复的线路起点、沿途格和终点");
        var rows=new ArrayList<JsonObject>();
        for (int i=0;i<path.size();i++) {
            var pos=path.get(i);
            var prev=i==0?null:path.get(i-1);
            var next=i+1==path.size()?null:path.get(i+1);
            if (prev!=null && prev.manhattan(pos)!=1) return errJson("请逐格检查，线路在此跳过了一段 "+pos);
            if (!loaded(pos) || pos.distSq(feet)>96*96) return errJson("请走近管线 "+pos);
            var te=mc.theWorld.getTileEntity(pos.x,pos.y,pos.z);
            var issues=new LinkedHashSet<String>();
            var faces=new ArrayList<JsonObject>();
            var pipe=te instanceof gregtech.api.metatileentity.BaseMetaPipeEntity p?p:null;
            var station=StationRegistry.get().getStationAt(pos);
            var reading=station==null?null:MachineSurvey.last(station);
            if (pipe==null && prev!=null && next!=null) issues.add("沿途缺少可识别的 GT 管线");
            if (te==null) issues.add("未发现端口或管线");
            for (var d:ForgeDirection.VALID_DIRECTIONS) {
                var neighbor=pos.offset(d.offsetX,d.offsetY,d.offsetZ);
                boolean entering=neighbor.equals(prev), leaving=neighbor.equals(next);
                boolean connected=pipe!=null && (pipe.mConnections & d.flag)!=0;
                if (pipe!=null && !connected && (entering || leaving)) issues.add("线路断开 "+d);
                if (connected && !entering && !leaving) issues.add("核对额外支路 "+d);
                String coverName=null;
                JsonObject settings=null;
                if (te instanceof gregtech.api.interfaces.tileentity.ICoverable tile) {
                    var cover=tile.getCoverAtSide(d);
                    if (cover.isValid()) {
                        var key=ItemKeyAdapter.fromStack(cover.asItemStack());
                        coverName=key==null?cover.getClass().getSimpleName():key.displayName;
                        if (reading!=null && reading.settings()!=null)
                            for (var c:reading.settings().setup().covers)
                                if (c.side==d && c.key.equals(key)) settings=MachineTools.coverSettings(c.config);
                        if (entering || leaving) {
                            if (cover.hasCoverGUI() && settings==null) issues.add("核对覆盖板设置 "+d);
                            if (cover instanceof gregtech.common.covers.CoverIOBase && settings!=null
                                    && settings.has("direction") && !settings.get("direction").getAsString().equals(entering?"IMPORT":"EXPORT"))
                                issues.add("转运方向与料流相反 "+d);
                        }
                    }
                }
                if (connected || entering || leaving || coverName!=null)
                    faces.add(row("face",d,"connected",pipe==null?null:connected,"cover",coverName,"settings",settings));
            }
            rows.add(row("pos",pos,"faces",faces,"issues",issues,
                    "readingAgeSeconds",reading==null?null:(Minecraft.getSystemTime()-reading.time())/1000));
        }
        return ok("rows",rows);
    }

    private String chunks(JsonObject a) {
        var chunks = new LinkedHashMap<String,Boolean>();
        for (var r : array(a,"points")) {
            var p=AgentPlan.position(r);
            chunks.merge((p.x>>4)+","+(p.z>>4),loaded(p),Boolean::logicalAnd);
        }
        return ok("dimension",mc.thePlayer.dimension,"loaded",!chunks.containsValue(false),"chunks",chunks);
    }

    private static String label(JsonObject a,String defaultValue) {
        var name=getString(a,"label",defaultValue);
        if (name.length()>32 || name.indexOf('§')>=0 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("投影名称，请用不超过 32 字的普通文字");
        return name;
    }

    private String show(JsonObject a) {
        var markers=new ArrayList<BuildReview.Marker>();
        for (var r:array(a,"points")) {
            var pos=AgentPlan.position(r.getAsJsonObject("pos"));
            if (pos.distSq(feet)>96*96 || !loaded(pos)) return errJson("标记超出已加载的工作范围 "+pos);
            markers.add(new BuildReview.Marker(pos,label(r,""),getBool(r,"blocked",false)));
        }
        BuildReview.mark(mc.theWorld,markers);
        return ok("markers",markers.size());
    }

    private static ForgeDirection facing(JsonObject a,ForgeDirection fallback) {
        if (!a.has("facing")) return fallback;
        return switch(a.get("facing").getAsString().toUpperCase(Locale.ROOT)) {
            case "NORTH","SOUTH","EAST","WEST" -> ForgeDirection.valueOf(a.get("facing").getAsString().toUpperCase(Locale.ROOT));
            default -> throw new IllegalArgumentException("正面方向");
        };
    }

    private String shape(JsonObject a) {
        var stack=ItemKeyAdapter.toStack(key(a));
        if (stack==null || !(stack.getItem() instanceof gregtech.common.blocks.ItemMachines)
                || gregtech.common.blocks.ItemMachines.getMetaTileEntity(stack)==null)
            return errJson("请指定已注册的 GT 机器");
        if (!MultiblockStructureExtractor.isConstructable(stack)) {
            if (gregtech.common.blocks.ItemMachines.getMetaTileEntity(stack) instanceof gregtech.api.metatileentity.implementations.MTEMultiBlockBase)
                return errJson("此多方块需要手动核对模板");
            return ok("structure",false,"width",1,"length",1,"height",1,"maxX",0,"minY",0,"minZ",0,"blocks",1);
        }
        var bp=MultiblockStructureExtractor.completeStructure(stack,mc.theWorld);
        return ok("structure",true,"width",bp.sizeX,"length",bp.sizeZ,"height",bp.sizeY,
                "maxX",bp.maxX,"minY",bp.minY,"minZ",bp.minZ,"blocks",bp.blocks.size());
    }

    private String layout(JsonObject a) {
        var batch=new ArrayList<GhostProjection>();
        String title=label(a,"施工布局");
        for (var block:array(a,"blocks")) {
            var item=key(block);
            var stack=ItemKeyAdapter.toStack(item);
            var pos=AgentPlan.position(block.getAsJsonObject("pos"));
            if (stack==null || !(stack.getItem() instanceof ItemBlock)) return errJson("请用路线标记显示非方块部件 "+item.displayName);
            var face=facing(block,ForgeDirection.UNKNOWN);
            int circuit=getInt(block,"circuit",0);
            if (getBool(block,"structure",false)) {
                if (circuit!=0) return errJson("请在确定输入仓后设置电路");
                var bp=MultiblockStructureExtractor.completeStructure(stack,mc.theWorld);
                batch.addAll(bp.projections(pos,MultiblockStructureExtractor.rotation(face),title,mc.thePlayer.dimension));
            } else {
                var projection=new GhostProjection(pos,item,stack,face,title,mc.thePlayer.dimension);
                if (circuit!=0) {
                    if (face==ForgeDirection.UNKNOWN || !(stack.getItem() instanceof gregtech.common.blocks.ItemMachines))
                        return errJson("请指定 GT 机器的朝向再设置电路");
                    projection.setup=new BlueprintSetup(circuit,false,false,null,null,face.getOpposite(),List.of(),List.of());
                }
                batch.add(projection);
            }
            if (batch.size()>4096) return errJson("超过 4096 格，请分段建造");
        }
        for (var g:batch) if (reserved.contains(g.pos)) return errJson("请为玩家和机器操作面留空 "+g.pos);
        batch.sort(Comparator.comparingInt(g -> g.pos.y));
        return reviewResult(BuildReview.previewLayout(mc,title,batch,getBool(a,"shared",false)),title);
    }

    private String structure(JsonObject a) {
        var origin=AgentPlan.position(a.getAsJsonObject("pos"));
        if (!loaded(origin) || feet.distSq(origin)>96*96) return errJson("请靠近控制器");
        var item=key(a);
        var stack=ItemKeyAdapter.toStack(item);
        if (stack==null || !(stack.getItem() instanceof ItemBlock)) return errJson("请指定控制器方块");
        var bp=MultiblockStructureExtractor.completeStructure(stack,mc.theWorld);
        var rotation=MultiblockStructureExtractor.rotation(facing(a,ForgeDirection.NORTH));
        var layers=new TreeMap<Integer,List<JsonObject>>();
        var materials=new LinkedHashMap<ItemKey,Integer>();
        int layer=getInt(a,"layer",-1), correct=0;
        for (var g:bp.projections(origin,rotation,bp.displayName,mc.thePlayer.dimension)) {
            var p=g.pos;
            if (layer>=0 && p.y!=layer) continue;
            if (loaded(p) && ProjectionManager.matchesWorldBlock(mc.theWorld,p,g.prototype)) {correct++; continue;}
            String problem=!loaded(p)?"unloaded":mc.theWorld.isAirBlock(p.x,p.y,p.z)?"missing":"mismatch";
            layers.computeIfAbsent(p.y,k -> new ArrayList<>()).add(row("pos",p,"item",g.itemKey,"state",problem));
            if (!problem.equals("unloaded")) materials.merge(g.itemKey,1,Integer::sum);
        }
        return ok("structure",bp.displayName,"matching",correct,"differences",layers,"materials",items(materials));
    }
}
