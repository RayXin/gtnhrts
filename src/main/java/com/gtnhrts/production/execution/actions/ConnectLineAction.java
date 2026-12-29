package com.gtnhrts.production.execution.actions;

import com.gtnhrts.FailureLog;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import gregtech.api.metatileentity.BaseMetaPipeEntity;
import gregtech.api.metatileentity.implementations.MTEFluidPipe;
import net.minecraft.client.Minecraft;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 每次只操作一个未连的面。另一端可能已随之接通，下一步先读同步掩码再决定是否需要点击。 */
public final class ConnectLineAction implements IExecutionStep {
    private record Port(BlockPos3 pos,BaseMetaPipeEntity pipe,ForgeDirection face,BlockPos3 next,TileEntity neighbor) {
        boolean connected() { return (pipe.mConnections & face.flag)!=0; }
        boolean valid(Minecraft mc) {
            return !pipe.isInvalid() && !neighbor.isInvalid() && tile(mc,pos)==pipe && tile(mc,next)==neighbor;
        }
    }
    private final List<Port> ports=new ArrayList<>();
    private WrenchConnectAction step;
    private int index;
    private String failure="";

    private static TileEntity tile(Minecraft mc,BlockPos3 p) {
        if (StationRegistry.loadedStorageChunk(mc.theWorld,p.x,p.y,p.z)==null) return null;
        return mc.theWorld.getTileEntity(p.x,p.y,p.z);
    }

    public ConnectLineAction(Minecraft mc, List<BlockPos3> path, BlockPos3 feet, boolean cable) {
        if (path.size()<2 || new HashSet<>(path).size()!=path.size()) throw new IllegalArgumentException("请提供完整的无重复线路");
        for (int i=0;i<path.size();i++) {
            var p=path.get(i);
            var before=i==0?null:path.get(i-1);
            var after=i+1==path.size()?null:path.get(i+1);
            if (p.distSq(feet)>96*96 || before!=null && before.manhattan(p)!=1 || !StorageAccessConfig.get().allowsFieldChange(p))
                throw new IllegalArgumentException("线路不连续或目标超出允许范围 "+p);
            var te=tile(mc,p);
            if (!(te instanceof BaseMetaPipeEntity pipe)) {
                var station=StationRegistry.get().getStationAt(p);
                if (before!=null && after!=null || te==null || station==null
                        || !StorageAccessConfig.get().isPublicStationPermitted(station,feet))
                    throw new IllegalArgumentException("请先核实线路端口和工位权限 "+p);
                continue;
            }
            if (cable ? !WrenchConnectAction.isCableTile(pipe) : !(pipe.getMetaTileEntity() instanceof MTEFluidPipe))
                throw new IllegalArgumentException("请分开指定导线和流体管 "+p);
            for (var d:ForgeDirection.VALID_DIRECTIONS) {
                var q=p.offset(d.offsetX,d.offsetY,d.offsetZ);
                if (!q.equals(before) && !q.equals(after)) {
                    if (before!=null && after!=null && (pipe.mConnections & d.flag)!=0)
                        throw new IllegalArgumentException("请先核对中间支路 "+p+" "+d);
                    continue;
                }
                var neighbor=tile(mc,q);
                if (neighbor==null || pipe.getCoverAtSide(d).isValid()
                        || neighbor instanceof gregtech.api.interfaces.tileentity.ICoverable gt && gt.getCoverAtSide(d.getOpposite()).isValid())
                    throw new IllegalArgumentException("请先核实相邻端口与覆盖板 "+p+" "+d);
                ports.add(new Port(p,pipe,d,q,neighbor));
            }
        }
        if (ports.isEmpty()) throw new IllegalArgumentException("没有可连接的 GT 管线");
    }

    public boolean complete() { return ports.stream().allMatch(Port::connected); }

    @Override public Status tick(Minecraft mc) {
        while (index<ports.size()) {
            var port=ports.get(index);
            if (!port.valid(mc)) return fail(zhEn("线路已变动或卸载 ","Line changed or unloaded ")+port.pos);
            if (step==null && port.connected()) { index++; continue; }
            if (step==null) step=new WrenchConnectAction(port.pos,List.of(port.face));
            var result=step.tick(mc);
            if (result==Status.FAILED) return fail(step.getFailureReason());
            if (result==Status.RUNNING) return result;
            FailureLog.event(zhEn("已核对连接 ","Verified connection ")+port.pos+" "+port.face);
            step=null;
            index++;
        }
        for (var port:ports) if (!port.valid(mc) || !port.connected())
            return fail(zhEn("连接未生效 ","Connection not verified ")+port.pos+" "+port.face);
        return Status.DONE;
    }

    private Status fail(String reason) { failure=reason; return Status.FAILED; }
    @Override public String getFailureReason() { return failure; }
    @Override public String getStatusText() {
        return index>=ports.size()?zhEn("管线已核对","Line verified"):zhEn("核对连接 ","Checking connections ")+(index+1)+"/"+ports.size();
    }
    @Override public void cancel(Minecraft mc) { if (step!=null) step.cancel(mc); }
}
