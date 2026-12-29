package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.client.lifecycle.ClientWarmupManager;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.world.BlockPos3;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import static com.gtnhrts.ai.AiToolExecutor.getBool;
import static com.gtnhrts.ai.AiToolExecutor.getInt;
import static com.gtnhrts.ai.AiToolExecutor.getString;
import static com.gtnhrts.ai.WorkshopTools.*;

/** 引用只定位观察过的方块，不携带操作权限。 */
final class SiteMap {
    private record Site(BlockPos3 pos, String block) {}
    private static final String prefix=UUID.randomUUID().toString().substring(0,6);
    private static final HashMap<Site,String> ids=new HashMap<>();
    private static final LinkedHashMap<String,Site> sites=new LinkedHashMap<>(128,0.75f,true);
    private static int session, dimension;
    private static long counter;

    private static void sync(Minecraft mc) {
        int now=ClientWarmupManager.currentSessionGeneration();
        if (session==now && dimension==mc.thePlayer.dimension) return;
        session=now;
        dimension=mc.thePlayer.dimension;
        ids.clear();
        sites.clear();
    }

    private static String block(Minecraft mc,BlockPos3 p) {
        var w=mc.theWorld;
        if (!w.blockExists(p.x,p.y,p.z)) return "?";
        if (w.isAirBlock(p.x,p.y,p.z)) return ".";
        var b=w.getBlock(p.x,p.y,p.z);
        int meta=w.getBlockMetadata(p.x,p.y,p.z);
        if (b.hasTileEntity(meta) && w.getTileEntity(p.x,p.y,p.z) instanceof IGregTechTileEntity gt)
            meta=gt.getMetaTileID();
        return Block.blockRegistry.getNameForObject(b)+"@"+meta;
    }

    static String remember(Minecraft mc,BlockPos3 p) {
        sync(mc);
        var site=new Site(p,block(mc,p));
        String id=ids.computeIfAbsent(site,k->prefix+"-"+Long.toString(++counter,36));
        sites.put(id,site);
        if (sites.size()>4096) ids.remove(sites.remove(sites.keySet().iterator().next()));
        return id;
    }

    static BlockPos3 resolve(String ref) {
        var mc=Minecraft.getMinecraft();
        sync(mc);
        var site=sites.get(ref);
        if (site==null || !site.block.equals(block(mc,site.pos)))
            throw new IllegalArgumentException("引用过期或方块已改变，请重新 observe");
        return site.pos;
    }

    enum Plane {
        xz, xy, zy, surface;
        BlockPos3 point(BlockPos3 center,int col,int row) {
            return switch (this) {
                case xz,surface -> center.offset(col,0,row);
                case xy -> center.offset(col,-row,0);
                case zy -> center.offset(0,-row,col);
            };
        }
    }

    static String read(Minecraft mc,JsonObject args) {
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var center=args.has("pos")?AgentPlan.position(args.getAsJsonObject("pos")):feet;
        if (feet.distSq(center)>96*96) throw new IllegalArgumentException("pos");
        var plane=Plane.valueOf(getString(args,"plane","xz"));
        int radius=getInt(args,"radius",6);
        boolean detail=getBool(args,"detail",false);
        var symbols=new LinkedHashMap<String,String>();
        var grid=new ArrayList<String>();
        var heights=new ArrayList<List<Integer>>();
        var devices=new ArrayList<BlockPos3>();
        for (int v=-radius;v<=radius;v++) {
            var line=new StringBuilder();
            var ys=new ArrayList<Integer>();
            for (int u=-radius;u<=radius;u++) {
                var p=plane.point(center,u,v);
                if (plane==Plane.surface) {
                    int y=mc.theWorld.blockExists(p.x,0,p.z)?mc.theWorld.getHeightValue(p.x,p.z)-1:-1;
                    ys.add(y);
                    p=new BlockPos3(p.x,y,p.z);
                }
                String name=block(mc,p);
                if (name.equals(".") || name.equals("?")) line.append(name);
                else {
                    line.append(symbols.computeIfAbsent(name,key->symbol(symbols.size())));
                    if (detail && mc.theWorld.getTileEntity(p.x,p.y,p.z)!=null) devices.add(p);
                }
            }
            grid.add(line.toString());
            if (!ys.isEmpty()) heights.add(ys);
        }
        var legend=new JsonObject();
        symbols.forEach((key,val)->legend.addProperty(val,key));
        var out=row("ok",true,"plane",plane,"center",center,"dimension",mc.thePlayer.dimension,
                "right",plane==Plane.zy?"+z":"+x","down",plane==Plane.xz || plane==Plane.surface?"+z":"-y",
                "grid",grid,"legend",legend);
        if (!heights.isEmpty()) out.add("heights",row("heights",heights).get("heights"));
        if (!detail) return out.toString();
        return SceneTools.blocks(mc,args,devices,out);
    }

    static String symbol(int i) {
        String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        return i<alphabet.length()?alphabet.substring(i,i+1):String.valueOf((char)(0x4e00+i-alphabet.length()));
    }
}
