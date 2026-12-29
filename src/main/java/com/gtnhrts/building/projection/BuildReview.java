package com.gtnhrts.building.projection;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemBlock;
import net.minecraft.world.World;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 草稿只提供给渲染器。确认前不写入建造队列、材料清单、仓储或撤销记录。 */
public final class BuildReview {
    public record Result(boolean ok, boolean pending, String message, int blocks) {
        private Result(boolean ok, boolean pending, String message) { this(ok, pending, message, 0); }
    }
    private record Layout(World world, List<GhostProjection> blocks, String label, boolean shared, int roofSize,
                          PolyethyleneStart trial, BaseLayout base) {
        List<GhostProjection> firstBatch() { return roofSize == 0 ? blocks : blocks.subList(0, roofSize); }
        List<GhostProjection> machines() { return blocks.subList(roofSize, blocks.size()); }
        List<GhostProjection> pending() {
            return blocks.stream().filter(g -> g.getStatus() != GhostProjection.Status.DONE).toList();
        }
    }
    private record Preview(Layout layout, List<GhostProjection> ghosts, boolean confirm) {}
    public record Marker(BlockPos3 pos,String label,boolean blocked) {}
    private static World markerWorld;
    private static List<Marker> markers = List.of();

    public static void mark(World world,List<Marker> points) {
        markerWorld = points.isEmpty()?null:world;
        markers = List.copyOf(points);
    }

    static List<Marker> markers(World world) { return world==markerWorld?markers:List.of(); }

    public static Result previewLayout(Minecraft mc, String label, List<GhostProjection> blocks, boolean shared) {
        return propose(mc,label,blocks,shared,0,null,true);
    }
    private static Preview preview;
    private static Layout building;

    private BuildReview() {}

    public static List<GhostProjection> ghosts(World world) {
        return preview != null && preview.layout.world == world ? preview.ghosts : List.of();
    }

    public static boolean waiting() { return preview != null; }
    public static boolean building() { return building != null; }
    static BaseLayout base(World world) {
        return waiting() && preview.layout.world == world ? preview.layout.base : null;
    }

    public static String prompt() {
        return zhEn("预览布局，输入 /rts confirm 建造，/rts cancel 取消",
                "Preview ready. Use /rts confirm to build or /rts cancel to discard");
    }

    public static Result propose(Minecraft mc, String label, List<GhostProjection> blocks, boolean shared, int batches) {
        return propose(mc, label, blocks, shared, batches, null, false);
    }

    public static Result planBase(Minecraft mc) {
        if (waiting()) return new Result(false, true, prompt());
        var base = BaseLayout.find(mc);
        if (base == null) return new Result(false, false, zhEn("附近没有合适的 7×9 空地，请换到平地，留出两格净空。",
                "No clear 7×9 site nearby. Face level ground with two blocks of headroom."));
        return propose(mc, base.label(), base.ghosts(mc.thePlayer.dimension), true, 0, base, true);
    }

    private static Result propose(Minecraft mc, String label, List<GhostProjection> blocks, boolean shared, int batches, BaseLayout base, boolean confirm) {
        if (waiting()) return new Result(false, true, prompt());
        var trial = batches == 0 ? null : new PolyethyleneStart(blocks, batches);
        var plan = new Layout(mc.theWorld, List.copyOf(blocks), label, shared, 0, trial, base);
        String problem = check(mc, plan, true);
        if (problem != null) return new Result(false, false, problem);
        int missing = plan.pending().size();
        if (missing == 0) {
            var message = zhEn("方块已就位", "Blocks already in place");
            TaskManager.get().setNotice(message);
            return new Result(true, false, message);
        }
        try {
            var shelter = MachineShelter.design(mc.theWorld, blocks);
            if (!shelter.isEmpty()) {
                var all = new java.util.ArrayList<>(shelter);
                all.addAll(blocks);
                plan = new Layout(mc.theWorld, List.copyOf(all), label + zhEn("（含雨棚）", " with shelter"), shared, shelter.size(), trial, base);
                missing += shelter.size();
                problem = check(mc, plan, false);
                if (problem != null) return new Result(false, false, problem);
            }
        } catch (IllegalArgumentException e) {
            return new Result(false, false, e.getMessage());
        }
        mark(null,List.of());
        preview = new Preview(plan, plan.pending(), confirm);
        if (RtsConfig.fullAccess && !confirm) return approve(mc);
        String message = plan.label + (base == null ? " × " + missing + "  " + prompt()
                : zhEn("。关闭面板看投影，输入 /rts confirm 建造或 /rts cancel 取消。",
                        ". Close the panel to view. Use /rts confirm to build or /rts cancel to discard."));
        TaskManager.get().setNotice(message);
        mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText(message));
        return new Result(true, true, message, missing);
    }

    public static Result approve(Minecraft mc) {
        if (preview == null) return new Result(false, false, zhEn("没有待确认的布局", "No layout to confirm"));
        var plan = preview.layout;
        String error = check(mc, plan, false);
        if (error != null) {
            discard();
            TaskManager.get().setNotice(error);
            return new Result(false, false, error);
        }
        preview = null;
        var supplies = plan.trial == null ? List.<GoalRunner.Supply>of() : plan.trial.supplies();
        var pending = plan.pending();
        var connection = mc.getNetHandler();
        if (GoalRunner.prepareBuild(mc, pending, supplies, () -> {
            // 跨维度采矿后客户端会重建 WorldClient。只在同一连接上重新核对原维度和全部点位。
            var current = connection != null && connection == mc.getNetHandler() && mc.theWorld != plan.world
                    ? new Layout(mc.theWorld, plan.blocks, plan.label, plan.shared, plan.roofSize, plan.trial, plan.base) : plan;
            var submitted = submit(mc, current);
            if (!submitted.ok()) GoalRunner.cancel();
            TaskManager.get().setNotice(submitted.message());
        })) {
            var message = zhEn("正在准备建造材料 ", "Preparing materials for ") + plan.label;
            TaskManager.get().setNotice(message);
            return new Result(true, false, message, pending.size());
        }
        var result = submit(mc, plan);
        if (!result.ok()) GoalRunner.cancel();
        TaskManager.get().setNotice(result.message());
        return result;
    }

    private static Result submit(Minecraft mc, Layout plan) {
        String problem = check(mc, plan, false);
        if (problem != null) return new Result(false, waiting(), problem);
        if (plan.roofSize == 0 && plan.blocks.stream().anyMatch(g -> MachineShelter.needed(plan.world, g)))
            return new Result(false, waiting(), zhEn("遮雨条件已变化，请检查雨棚", "Check the shelter before placing machines"));
        var manager = ProjectionManager.get();
        var pending = plan.pending();
        var batch = plan.roofSize == 0 ? pending : plan.firstBatch();
        int queued = manager.addProjectionsBatch(mc.theWorld, batch, plan.label);
        if (queued != batch.size()) {
            for (var block : plan.firstBatch())
                if (manager.getProjection(block.dimensionId, block.pos) == block)
                    manager.removeProjection(block.dimensionId, block.pos);
            return new Result(false, waiting(), zhEn("位置已变化，请重新预览", "Position changed. Preview again"));
        }
        preview = null;
        building = plan;
        manager.setAutoBuildEnabled(true);
        return new Result(true, false, zhEn("已开始建造 ", "Started building ") + plan.label, pending.size());
    }

    private static String check(Minecraft mc, Layout plan, boolean firstLook) {
        if (plan.world != mc.theWorld || mc.thePlayer == null || mc.thePlayer.isDead || mc.thePlayer.inventory.getItemStack() != null)
            return zhEn("请在原来的世界清空光标后重试", "Return to the original world and clear your cursor");
        if (building != null || TaskManager.get().terminalBusy() || !ProjectionManager.get().isEmpty())
            return zhEn("请先完成已有任务和建造队列", "Finish the current tasks and build queue first");
        if (plan.base != null && !plan.base.clear(plan.world))
            return zhEn("基地地形或通道已变化，请重新规划", "The site or walkway changed. Plan the base again");
        if (plan.blocks.isEmpty() || plan.blocks.size() > 4096)
            return zhEn("布局需要 1 至 4096 个方块", "Layout must contain 1 to 4096 blocks");
        var access = StorageAccessConfig.get();
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        Set<BlockPos3> seen = new HashSet<>();
        for (var g : plan.blocks) {
            var p = g.pos;
            if (g.dimensionId != mc.thePlayer.dimension || !seen.add(p) || p.y < 1 || p.y > 254
                    || feet.distSq(p) > 96 * 96 || !plan.world.blockExists(p.x, p.y, p.z)
                    || g.prototype == null || !(g.prototype.getItem() instanceof ItemBlock)
                    || !access.allowsFieldChange(p))
                return zhEn("位置重复、已占用、受保护或未加载 ", "Position overlaps, is occupied, protected or unloaded at ") + p;
            // 接续普通方块和方向完全相同的公共机器。已有机器不加入队列，不转向或更改配置。
            boolean occupied = !plan.world.isAirBlock(p.x, p.y, p.z);
            boolean tile = plan.world.getTileEntity(p.x, p.y, p.z) != null;
            boolean reusable = isMachine(g) ? plan.shared && access.machineRule(p) == StorageAccessConfig.MachineRule.WHITELIST
                    && ProjectionManager.facingState(plan.world, p, g.getDesiredFacing()) == ProjectionManager.FacingState.READY : !tile;
            if (occupied && reusable && g.setup == null && ProjectionManager.matchesWorldBlock(plan.world, p, g.prototype)) {
                if (firstLook) g.setStatus(GhostProjection.Status.DONE, "");
                if (g.getStatus() == GhostProjection.Status.DONE) continue;
            }
            if (occupied || tile || g.getStatus() == GhostProjection.Status.DONE)
                return zhEn("位置已被占用或原方块发生变化 ", "Occupied or changed block at ") + p;
            if (isMachine(g) && !plan.shared && access.machineRule(p) == StorageAccessConfig.MachineRule.WHITELIST)
                return zhEn("产线设备不能放入公共区 ", "Dedicated machines cannot use a public position ") + p;
        }
        return null;
    }

    private static boolean isMachine(GhostProjection g) {
        // GT 把电线、流体管和机器注册成同一方块。管线不能自动加入专用机器黑名单，否则放好后无法接线。
        return "gregtech:gt.blockmachines".equals(g.itemKey.registryId)
                && !(gregtech.common.blocks.ItemMachines.getMetaTileEntity(g.prototype) instanceof gregtech.api.metatileentity.MetaPipeEntity);
    }

    public static void tick(World world) {
        var player = Minecraft.getMinecraft().thePlayer;
        if ((waiting() || building()) && (player == null || player.isDead)) { reset(); return; }
        if (markerWorld!=null && markerWorld!=world) mark(null,List.of());
        if (preview != null && preview.layout.world != world) discard();
        if (waiting() && RtsConfig.fullAccess && !preview.confirm) approve(Minecraft.getMinecraft());
        if (building == null) return;
        if (building.world != world) { reset(); return; }
        var queue = ProjectionManager.get();
        boolean pending = false;
        for (var g : building.firstBatch()) {
            if (g.getStatus() == GhostProjection.Status.FAILED || !queue.isAutoBuildEnabled()) {
                reset();
                return;
            }
            if (queue.getProjection(g.dimensionId, g.pos) == g) pending = true;
            else if (g.getStatus() != GhostProjection.Status.DONE) {
                reset();
                TaskManager.get().setNotice(zhEn("布局已更改，后续任务已停止", "Layout changed. Remaining steps stopped"));
                return;
            }
        }
        if (pending || TaskManager.get().terminalBusy()) return;
        if (building.firstBatch().stream().anyMatch(g -> !ProjectionManager.matchesWorldBlock(world, g.pos, g.prototype))) {
            reset();
            TaskManager.get().setNotice(zhEn("建造结果与投影不符，后续任务已停止", "Unverified build. Remaining steps stopped"));
            return;
        }
        var completed = building;
        for (var g : completed.firstBatch()) if (isMachine(g)) mark(g);
        building = null;
        if (completed.roofSize > 0) {
            var result = submit(Minecraft.getMinecraft(), new Layout(world, completed.machines(), completed.label,
                    completed.shared, 0, completed.trial, null));
            if (!result.ok()) GoalRunner.cancel();
            TaskManager.get().setNotice(result.message);
        } else if (completed.trial != null && !TaskManager.get().startOperation(completed.label, completed.trial)) {
            GoalRunner.cancel();
            TaskManager.get().setNotice(zhEn("已建造，无法开始试产，请检查背包", "Built. Check inventory before starting"));
        } else {
            if (completed.trial == null) GoalRunner.verified(BuildReview.class);
            else GoalRunner.trialStarted(completed.trial);
            com.gtnhrts.ai.Harness.built(completed.trial);
        }
    }

    public static void placed(GhostProjection g) {
        if (building == null || !isMachine(g) || !building.blocks.contains(g)
                || !ProjectionManager.matchesWorldBlock(building.world, g.pos, g.prototype)) return;
        if (building.trial != null) building.trial.installed(g, building.world);
        mark(g);
    }

    private static void mark(GhostProjection g) {
        var access = StorageAccessConfig.get();
        if (access.machineRule(g.pos) == StorageAccessConfig.MachineRule.DEFAULT) {
            access.setMachineRule(g.pos, building.shared ? StorageAccessConfig.MachineRule.WHITELIST
                    : StorageAccessConfig.MachineRule.BLACKLIST);
        }
    }

    public static void discard() {
        mark(null,List.of());
        if (preview != null) GoalRunner.cancel();
        preview = null;
    }
    public static void reset() {
        discard();
        if (building != null) {
            GoalRunner.cancel();
            ProjectionManager.get().setAutoBuildEnabled(false);
        }
        building = null;
    }
}
