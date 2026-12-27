package com.gtnhrts.compat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;
import java.lang.reflect.Method;

import com.gtnhrts.GtnhRtsMod;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;

/** 在当前客户端世界读取、登记已探明的矿点。未安装 VisualProspecting 时仍可使用种子和本地地形。 */
public final class VisualProspectingBridge {
    private VisualProspectingBridge() {}

    public record Observation(String veinName, boolean depleted) {}

    // 模组为可选依赖。首次在客户端查询时解析一次 API，避免每个矿点重复查找方法。
    private static final Access API = connect();

    public static Observation getVein(World world, int dimension, int chunkX, int chunkZ) {
        if (world == null || !world.isRemote || world.provider == null || world.provider.dimensionId != dimension) return null;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.theWorld != world || !mc.func_152345_ab() || API == null) return null;
        try {
            // 公开 API 接受方块坐标，返回值中的位置是区块坐标。
            Object entry = API.lookup.invoke(null, dimension, chunkX * 16 + 8, chunkZ * 16 + 8);
            if (entry == null || entry == API.empty
                    || API.dimension.getInt(entry) != dimension
                    || API.x.getInt(entry) != chunkX || API.z.getInt(entry) != chunkZ) return null;
            Object type = API.type.get(entry);
            if (type == null || type == API.noVein) return null;
            String name = (String) API.name.get(type);
            return name == null || name.isEmpty() ? null : new Observation(name, (boolean) API.depleted.invoke(entry));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // 切换世界时客户端缓存可能还未初始化，下一次刷新会重新查询。
            return null;
        }
    }

    private static final Writer WRITER = writer();

    /** 只接受中心区块。空指针、未加载和已有的 NO_VEIN 都不能当作未探明。 */
    public static void discover(World world, int cx, int cz, String internalName) {
        if (WRITER == null || world == null || !world.isRemote || world.provider == null) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.theWorld != world || !mc.func_152345_ab()) return;
        int dim = world.provider.dimensionId;
        try {
            if (API.lookup.invoke(null, dim, cx * 16 + 8, cz * 16 + 8) != API.empty) return;
            Object type = WRITER.byName.invoke(null, internalName);
            if (type == null || type == API.noVein || !internalName.equals(API.name.get(type))) return;
            var entry = WRITER.position.newInstance(dim, cx, cz, type, false, WRITER.source);
            if (API.x.getInt(entry) != cx || API.z.getInt(entry) != cz) return;
            WRITER.put.invoke(null, List.of(entry), List.of());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            GtnhRtsMod.LOG.debug("VisualProspecting discovery failed for {} @ {},{}", internalName, cx, cz, e);
        }
    }

    private record Writer(Method byName, Constructor<?> position, Object source, Method put) {}

    private static Writer writer() {
        if (API == null) return null;
        try {
            Class<?> source = Class.forName("com.sinthoras.visualprospecting.database.VeinSource");
            Class<?> types = Class.forName("com.sinthoras.visualprospecting.database.veintypes.VeinTypeCaching");
            return new Writer(types.getMethod("getVeinType", String.class),
                    API.lookup.getReturnType().getConstructor(int.class, int.class, int.class,
                            API.type.getType(), boolean.class, source), source.getField("API").get(null),
                    API.lookup.getDeclaringClass().getMethod("putProspectionResults", List.class, List.class));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            GtnhRtsMod.LOG.debug("VisualProspecting discovery API unavailable", e);
            return null;
        }
    }

    private record Access(Method lookup, Field dimension, Field x, Field z, Field type,
                          Field name, Method depleted, Object empty, Object noVein) {}

    private static Access connect() {
        try {
            Class<?> client = Class.forName("com.sinthoras.visualprospecting.VisualProspecting_API$LogicalClient");
            Method lookup = client.getMethod("getOreVein", int.class, int.class, int.class);
            Class<?> entry = lookup.getReturnType();
            Field type = entry.getField("veinType");
            return new Access(lookup, entry.getField("dimensionId"), entry.getField("chunkX"),
                    entry.getField("chunkZ"), type, type.getType().getField("name"), entry.getMethod("isDepleted"),
                    entry.getField("EMPTY_VEIN").get(null), type.getType().getField("NO_VEIN").get(null));
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            GtnhRtsMod.LOG.debug("VisualProspecting client API unavailable", incompatible);
            return null;
        }
    }
}
