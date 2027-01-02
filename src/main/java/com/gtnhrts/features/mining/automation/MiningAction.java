package com.gtnhrts.features.mining.automation;

import com.gtnhrts.features.mining.VeinStock;
import com.gtnhrts.features.survival.FieldAction;
import com.gtnhrts.features.survival.FieldCare;
import com.gtnhrts.features.survival.WorkSupplies;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goal;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.navigation.command.MiningRequest;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.navigation.world.FallingBlockWait;
import com.gtnhrts.navigation.world.ToolSet1710;
import com.gtnhrts.production.execution.AreaHarvest;
import com.gtnhrts.production.execution.GtnhToolMatcher;
import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.execution.TaskReport;
import com.gtnhrts.production.execution.actions.MineBlockAction;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFalling;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 一次采矿作业独占导航。暂停保留采面、封墙和回捡路线，卸货期间完全交还角色。 */
public final class MiningAction implements FieldAction {
    private final MiningRequest request;
    private final MiningTargets targets;
    private final MiningSafety safety;
    private final MiningDrops drops = new MiningDrops();
    private final Map<BlockPos3,Boolean> struck = new LinkedHashMap<>();
    private final FallingBlockWait falling = new FallingBlockWait();
    private final TargetProgress progress = new TargetProgress();
    private final Map<BlockPos3,String> skipped = new LinkedHashMap<>();
    private final Set<BlockPos3> forbidden = new HashSet<>();
    private final Set<BlockPos3> stands = new HashSet<>();
    private final int dimension;
    private VeinOutline survey;
    private VeinStock stock;
    private TaskReport pauseReport;
    private VeinLayerCursor layers;
    private BlockPos3 target, obstacle, stop, lastBreak, audit, loading;
    private MineBlockAction breaking;
    private MineProtection protection;
    private Goal goal;
    private Block original;
    private int meta, direction, failures, settling, mined, cleared, strikes, refills, checkedLayer;
    private boolean verifyingLayer;
    private boolean predicted, finishing, counted, pauseRequested;
    private String detail, code = "";

    public void requestPause() { pauseRequested = true; }

    public MiningAction(Minecraft mc, MiningRequest request) {
        this.request = request;
        this.dimension = mc.thePlayer.dimension;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        if (request.start() != null && (feet.distSq(request.start()) > 128*128
                || !MiningSafety.loaded(mc.theWorld,request.start()) || !ObservedVeinAction.ore(mc.theWorld,request.start())))
            throw new IllegalArgumentException(zhEn("请指定附近已加载的矿石坐标", "Select loaded ore within 128 blocks"));
        safety = new MiningSafety(request.torch());
        targets = new MiningTargets(request,feet,skipped.keySet());
        target = request.start();
        detail = zhEn("正在定位矿石", "Locating ore");
    }

    public boolean vein() { return request.vein(); }
    public boolean torch() { return request.torch(); }
    public boolean paused() { return pauseReport != null; }
    public TaskReport pauseReport() { return pauseReport; }
    public VeinStock.Snapshot stock() { return stock == null ? null : stock.snapshot(); }
    public MiningArea currentRow() { return layers == null ? null : layers.row(); }
    public int mined() { return mined; }
    public int cleared() { return cleared; }
    public int strikes() { return strikes; }
    public int torches() { return safety.torches; }
    public int sealed() { return safety.sealed; }
    public BlockPos3 stopPosition() { return stop; }
    public Map<BlockPos3,String> skipped() { return skipped; }
    public String code() { return code; }
    public MiningArea bounds() { return layers == null ? null : layers.bounds; }
    public boolean predicted() { return predicted; }
    public boolean controlsInput() { return breaking != null || protection != null || obstacle != null || lastBreak != null; }
    @Override public BlockPos3 focus() { return breaking != null ? breaking.getPos() : target; }
    @Override public WorkSupplies supplies() { return WorkSupplies.MINING; }
    @Override public boolean betweenSteps() { return !controlsInput() && !drops.collecting() && !safety.breached(); }
    @Override public boolean canPause() { return false; } // 本作业自行封洞、补光和交还背包，不触发回家补给。
    @Override public String getStatusText() {
        return detail + " · " + progressText();
    }

    private String progressText() {
        return zhEn("已挖 ", "Cleared ") + cleared + zhEn("，目标 ", ", targets ") + mined
                + zhEn("，跳过 ", ", skipped ") + skipped.size();
    }
    @Override public String getFailureReason() { return getStatusText(); }

    public void resume(Minecraft mc) {
        if (!paused() || mc.thePlayer.dimension != dimension || stop == null
                || stop.distSq(InputOverrideHandler.getPlayerFeet(mc.thePlayer)) > 32*32)
            throw new IllegalArgumentException(zhEn("请先回到暂停的矿点 ", "Return to the paused mine ") + stop);
        if (ProductionInventory.freeSlots(mc) == 0) throw new IllegalArgumentException(zhEn("请先腾出背包空间", "Free inventory space first"));
        safety.retry();
        progress.reset();
        audit = null;
        failures = settling = 0;
        pauseReport = null;
        code = "";
        detail = zhEn("继续采矿", "Resuming mining");
    }

    private Status hold(Minecraft mc, String reason, String message) {
        stop = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        code = reason;
        String advice = switch (reason) {
            case "unloaded" -> zhEn("沿安全通道向该坐标靠近几格，区块加载后继续",
                    "Move a few blocks toward that location along a safe path, then resume.");
            case "inventory_full" -> zhEn("卸货后回到暂停点附近", "Unload and return near the pause point.");
            case "tool" -> zhEn("检查工具的耐久和采掘等级", "Check tool durability and harvest level.");
            case "supplies" -> zhEn("检查火把、封洞方块和放置位置", "Check torches, filler blocks and placement.");
            case "danger", "unsafe" -> zhEn("先脱离危险，站回安全地面", "Get out of danger and stand on safe ground.");
            case "falling" -> zhEn("等落沙停下再继续", "Let falling blocks settle before resuming.");
            case "unlit" -> zhEn("给标出的位置补上火把", "Light the indicated area with a torch.");
            default -> zhEn("准备好后继续采矿", "Resume mining when ready.");
        };
        pauseReport = new TaskReport(reason.equals("paused") ? TaskReport.State.PAUSED : TaskReport.State.HELD,
                vein() ? zhEn("矿脉采矿", "Vein mining") : zhEn("单点采矿", "Mining"), "",
                message,advice,zhEn("暂停点 ", "Paused at ") + stop + " · " + progressText());
        detail = message + " · " + advice + " · #resume";
        pause(mc);
        return Status.FAILED;
    }

    @Override public void pause(Minecraft mc) {
        if (breaking != null) breaking.cancel(mc);
        if (protection != null) protection.cancel(mc);
        drops.pause(mc);
        breaking = null;
        protection = null;
        obstacle = null;
        cancelPath();
    }

    @Override public void cancel(Minecraft mc) {
        pause(mc);
        if (!paused() && code.isEmpty()) {
            code = "stopped";
            detail = zhEn("采矿已停止", "Mining stopped");
        }
    }

    private void cancelPath() {
        NavigationEngine.get().cancel();
        goal = null;
    }

    /** 传给后台寻路的是当次快照。避开已有封墙、危险格和下一层，入口只允许清理天然地形。 */
    public record Access(Set<BlockPos3> blocked, Set<BlockPos3> spawners, BlockPos3 target, int bottom, MiningArea face) {
        public boolean dangerous(int x, int y, int z) {
            return !blocked.isEmpty() && blocked.contains(new BlockPos3(x,y,z))
                    || MiningSafety.nearSpawner(spawners,x,y,z);
        }

        public boolean permits(Block b, int meta, int x, int y, int z) {
            if (y < bottom || dangerous(x,y,z) || target != null && x == target.x && y == target.y && z == target.z) return false;
            return terrain(b,meta) || face != null && face.contains(x,y,z) && ObservedVeinAction.ore(b,meta);
        }
    }

    public Access access(BlockPos3 feet) {
        var blocked = new HashSet<>(safety.walls);
        blocked.addAll(safety.bypass);
        blocked.addAll(forbidden);
        int floor = layers == null ? 1 : Math.min(feet.y,layers.face().bottom());
        return new Access(blocked,Set.copyOf(safety.spawners),target,floor,layers == null ? null : layers.face());
    }

    public void obstacle(BlockPos3 p) { obstacle = p; }

    @Override public Status tick(Minecraft mc) {
        var player = mc.thePlayer;
        var feet = InputOverrideHandler.getPlayerFeet(player);
        var world = mc.theWorld;
        if (stock != null) stock.sample(world,lastBreak);
        observeStrike(world);
        if (player.capabilities.isCreativeMode || player.isInWater() || player.isBurning())
            return hold(mc,"unsafe",zhEn("请回到安全的生存模式落脚点", "Return to safe ground in survival mode"));
        if (protection != null) return player.onGround ? protect(mc) : Status.RUNNING;
        if (breaking != null && world.isAirBlock(breaking.getPos().x,breaking.getPos().y,breaking.getPos().z)) {
            var state = dig(mc);
            if (state != Status.RUNNING || breaking != null) return state;
        }
        boolean full = ProductionInventory.freeSlots(mc) == 0;
        if (breaking != null && !pauseRequested && !full) return dig(mc);
        if (!player.onGround && !pauseRequested && !full) return Status.RUNNING;
        if (player.onGround && breaking == null && !(cleared == 0 && (full || pauseRequested))) {
            safety.observe(world,feet);
            protection = safety.inspect(mc,feet,NavigationEngine.get().getNextWaypoint());
        }
        if (protection != null) {
            cancelPath();
            obstacle = null;
            return protect(mc);
        }
        if (pauseRequested) {
            pauseRequested = false;
            return hold(mc,"paused",zhEn("采矿已暂停", "Mining paused"));
        }
        if (full)
            return hold(mc,"inventory_full",zhEn("背包已满", "Inventory full"));
        if (FieldCare.emergency(mc))
            return hold(mc,"danger",zhEn("附近有敌人或生命值过低", "Hostile nearby or low health"));
        if (lastBreak != null) {
            if (falling.waiting(world,lastBreak)) {
                if (++settling > 100) return hold(mc,"falling",zhEn("落沙未停 ", "Falling blocks at ") + lastBreak);
                return Status.RUNNING;
            }
            lastBreak = null;
            settling = 0;
        }
        if (target == null && drops.due(finishing || verifyingLayer || layers == null ? null : layers.row())) {
            detail = zhEn("回捡掉落物", "Collecting drops");
            if (drops.approachingEnd(mc)) return Status.RUNNING;
            struck.clear();
            if (layers != null && drops.row() != null && !finishing && !verifyingLayer) {
                layers.finishRow(drops.row(),p -> MiningSafety.loaded(world,p) && !empty(world,p)
                        && validTarget(world,p) && !safety.protectedAt(world,p));
                if (drops.row().equals(layers.row())) return Status.RUNNING;
            }
            if (drops.sweep(mc) == Status.RUNNING) return Status.RUNNING;
        }
        if (finishing || verifyingLayer) return finish(mc,feet);
        if (obstacle != null) {
            var p = obstacle;
            obstacle = null;
            if (empty(world,p)) return Status.RUNNING;
            if (!access(feet).permits(world.getBlock(p.x,p.y,p.z),world.getBlockMetadata(p.x,p.y,p.z),p.x,p.y,p.z)
                    || unsafe(mc,p)) {
                forbidden.add(p);
                cancelPath();
                return Status.RUNNING;
            }
            return begin(mc,p,true);
        }

        if (layers == null && target == null) {
            if (!targets.ready(mc,feet)) return Status.RUNNING;
            target = targets.next();
            if (target == null) {
                if (mined == 0 && !drops.pending() && cleared == 0) {
                    code = "not_found";
                    detail = zhEn("附近没有可安全开采的匹配方块", "No matching accessible blocks nearby");
                    return Status.FAILED;
                }
                finishing = true;
                return Status.RUNNING;
            }
            progress.reset();
        }
        if (vein() && layers == null) {
            if (survey == null) {
                if (!MiningSafety.loaded(world,target)) return approachChunk(mc,feet,target);
                endApproach();
                if (!ObservedVeinAction.ore(world,target)) {
                    code = "not_ore";
                    detail = zhEn("请指定矿石，例如 ore:Coal", "Select an ore such as ore:Coal");
                    return Status.FAILED;
                }
                survey = new VeinOutline(target);
            }
            detail = zhEn("测量矿脉范围 ", "Measuring vein ") + target;
            if (!survey.scan(world)) {
                var edge = survey.missing();
                if (edge != null) return approachChunk(mc,feet,edge);
                endApproach();
                return Status.RUNNING;
            }
            endApproach();
            predicted = survey.predicted();
            layers = new VeinLayerCursor(survey.area());
            checkedLayer = layers.face().top();
            stock = new VeinStock(layers.bounds);
            survey = null;
            resetTarget();
        }
        if (layers != null && target == null) {
            for (int i=0; i<256; i++) {
                var p = layers.current();
                if (p == null) {
                    finishing = true;
                    return Status.RUNNING;
                }
                if (layers.face().top() != checkedLayer) {
                    verifyingLayer = true;
                    return Status.RUNNING;
                }
                var row = layers.row();
                if (drops.due(row)) return Status.RUNNING;
                if (!MiningSafety.loaded(world,p)) return approachChunk(mc,feet,p);
                endApproach();
                safety.restoreRow(world,row);
                if ("harvest_level".equals(skipped.get(p))) {
                    layers.skip();
                    continue;
                }
                if (empty(world,p) || !layers.rechecking() && struck.containsKey(p)) {
                    layers.advance(false);
                    continue;
                }
                target = p;
                direction = layers.approachSide();
                if (direction != 0) {
                    var stand = new BlockPos3(p.x+direction,layers.face().bottom(),p.z);
                    if (forbidden.contains(stand) || forbidden.contains(stand.up())) direction = 0;
                }
                break;
            }
            if (target == null) return Status.RUNNING;
        }
        if (!MiningSafety.loaded(world,target)) return approachChunk(mc,feet,target);
        endApproach();
        if (empty(world,target) || !vein() && !targets.matches(world,target)) {
            if (vein()) layers.advance(false);
            resetTarget();
            return Status.RUNNING;
        }
        if (!validTarget(world,target) || safety.protectedAt(world,target)) return skip(mc,"protected");
        if (progress.stalled(feet,target,0)) return skip(mc,"no_path");
        if (failedRoute()) {
            goal = null;
            if (++failures > 2) return skip(mc,"no_path");
            direction = 0;
        }
        var aim = stands.contains(feet) ? null : direction == 0 ? InputOverrideHandler.findReachableBlockHit(mc,target)
                : InputOverrideHandler.findReachableBlockSideHit(mc,target,side(),true);
        // 匠魂按整面处理范围采掘。边走边挖时给最远的角格也留足触及距离。
        boolean distantFace = direction != 0 && Math.abs(target.x + .5 - player.posX) > 3.5;
        if (aim != null && !distantFace && !standingOn(mc,target)) {
            if (goal != null) cancelPath();
            return begin(mc,target,false);
        }
        var nav = NavigationEngine.get();
        if (goal != null && nav.isBusy()) return Status.RUNNING;
        if (goal != null) {
            stands.add(feet);
            if (++failures > 3) return skip(mc,"no_stand");
            direction = 0;
        }
        detail = zhEn("前往采面 ", "Approaching ") + target;
        Goal approach = direction == 0
                ? new OreMiningController.GoalMineOre(target.x,target.y,target.z,false,stands)
                : Goals.block(new BlockPos3(target.x+direction,layers.face().bottom(),target.z));
        walk(layers == null ? approach : layers.face().keepAboveFloor(approach),true);
        return Status.RUNNING;
    }

    private void endApproach() {
        if (loading == null) return;
        if (goal != null) cancelPath();
        loading = null;
        progress.reset();
    }

    // 服务端视距可能比客户端短。每段只推进一个区块，数据一到就结束探路。
    private Status approachChunk(Minecraft mc, BlockPos3 feet, BlockPos3 edge) {
        if (!edge.equals(loading)) {
            if (goal != null) cancelPath();
            progress.reset();
            loading = edge;
        }
        detail = zhEn("正在靠近未加载区块 ", "Approaching unloaded chunk ") + edge;
        if (progress.stalled(feet,edge,0) || failedRoute())
            return hold(mc,"unloaded",zhEn("无法靠近未加载区块 ", "Cannot reach unloaded chunk ") + edge);
        if (goal == null || !NavigationEngine.get().isBusy()) {
            double distance = Math.hypot(edge.x-feet.x,edge.z-feet.z);
            if (distance > 1) {
                Goal step = new Goals.GroundNear(edge.x,edge.z,Math.max(1,(int)distance-16));
                walk(layers == null ? step : layers.face().keepAboveFloor(step),true);
            }
        }
        return Status.RUNNING;
    }

    private Status protect(Minecraft mc) {
        detail = protection.getStatusText();
        var state = protection.tick(mc);
        if (protection.lastSealed() != null) safety.sealed(protection.lastSealed());
        if (state == Status.FAILED) {
            var site = protection.unsupportedSite();
            if (site == null) return hold(mc,"supplies",protection.getFailureReason());
            if (protection.lighting()) {
                safety.moveLight(site);
            } else if (!safety.insetSeal(mc.theWorld,site)) {
                safety.bypassOpening(site);
                skipped.put(site,"unsealed_opening");
            }
            protection.cancel(mc);
            protection = null;
        }
        if (state == Status.DONE) {
            safety.placed();
            protection = null;
        }
        return Status.RUNNING;
    }

    private void walk(Goal destination, boolean dig) {
        goal = destination;
        NavigationEngine.get().setGoalAndPath(goal,dig,false,false);
    }

    private boolean failedRoute() {
        return goal != null && NavigationEngine.get().getState() == NavigationEngine.State.FAILED;
    }

    private static boolean standingOn(Minecraft mc, BlockPos3 p) {
        var box = mc.thePlayer.boundingBox;
        return p.y == (int)Math.floor(box.minY)-1 && p.x+1 > box.minX && p.x < box.maxX && p.z+1 > box.minZ && p.z < box.maxZ;
    }

    private boolean unsafe(Minecraft mc, BlockPos3 p) {
        return standingOn(mc,p) || safety.protectedAt(mc.theWorld,p);
    }

    private static boolean soil(Block b) {
        if (b == Blocks.gravel || b == Blocks.sand || b == Blocks.dirt || b == Blocks.grass
                || b == Blocks.clay || b == Blocks.soul_sand) return true;
        var id = Block.blockRegistry.getNameForObject(b);
        return "BiomesOPlenty:ash".equals(id) || "BiomesOPlenty:flesh".equals(id);
    }

    private static boolean terrain(Block block, int meta) {
        return soil(block) || ObservedVeinAction.hostRock(block,meta);
    }

    private static AreaHarvest.Tool areaTool(Block block, int meta) {
        // BOP 肉块使用海绵材质，未声明采掘工具时匠魂只会破坏中心格。
        if ("BiomesOPlenty:flesh".equals(Block.blockRegistry.getNameForObject(block))) {
            if ("pickaxe".equals(block.getHarvestTool(meta))) return AreaHarvest.Tool.HAMMER;
            if (!"shovel".equals(block.getHarvestTool(meta))) return null;
        }
        return soil(block) ? AreaHarvest.Tool.EXCAVATOR : AreaHarvest.Tool.HAMMER;
    }

    private static boolean empty(World w, BlockPos3 p) {
        Block b = w.getBlock(p.x,p.y,p.z);
        return w.isAirBlock(p.x,p.y,p.z) || b == Blocks.torch
                || "TConstruct:decoration.stonetorch".equals(Block.blockRegistry.getNameForObject(b));
    }

    private boolean validTarget(World world, BlockPos3 p) {
        var block = world.getBlock(p.x,p.y,p.z);
        if (block.getBlockHardness(world,p.x,p.y,p.z) < 0 || block.getMaterial().isLiquid()) return false;
        return !vein() ? targets.matches(world,p) : terrain(block,world.getBlockMetadata(p.x,p.y,p.z))
                || ObservedVeinAction.ore(world,p);
    }

    private ForgeDirection side() { return direction < 0 ? ForgeDirection.WEST : ForgeDirection.EAST; }

    private Status begin(Minecraft mc, BlockPos3 p, boolean access) {
        var w = mc.theWorld;
        original = w.getBlock(p.x,p.y,p.z);
        meta = w.getBlockMetadata(p.x,p.y,p.z);
        counted = vein() ? ObservedVeinAction.ore(w,p) : !access;
        var action = new MineBlockAction(p,false,true).forMining();
        var kind = areaTool(original,meta);
        boolean soft = kind != AreaHarvest.Tool.HAMMER;
        if (vein() || access || soft || ObservedVeinAction.ore(w,p) || ObservedVeinAction.hostRock(w,p)) {
            String toolClass = soft ? "shovel" : "pickaxe";
            Block block = original;
            int damage = meta;
            action.withTool(stack -> GtnhToolMatcher.collectToolClasses(stack).contains(toolClass)
                            && ToolSet1710.canStackHarvestBlock(block,damage,stack),
                    soft ? zhEn("铲子", "Shovel") : zhEn("镐子", "Pickaxe"));
        }
        if (!access && direction != 0 && kind != null) {
            var row = layers.row();
            var scope = new AreaHarvest.Scope(kind, q -> q.x == p.x && row.contains(q.x,q.y,q.z)
                    && validTarget(w,q) && !safety.protectedAt(w,q) && !skipped.containsKey(q),
                    q -> ObservedVeinAction.ore(w,q),remaining(),
                    q -> areaTool(w.getBlock(q.x,q.y,q.z),w.getBlockMetadata(q.x,q.y,q.z)) == kind);
            action.onVeinFace(scope,side());
        }
        detail = zhEn("开采 ", "Mining ") + p;
        falling.beforeBreak(w,p);
        breaking = action;
        return dig(mc);
    }

    private Status dig(Minecraft mc) {
        var p = breaking.getPos();
        var w = mc.theWorld;
        boolean access = !p.equals(target);
        if (!MiningSafety.loaded(w,p)) return hold(mc,"unloaded",zhEn("采掘区块未加载 ", "Chunk unloaded ") + p);
        if (!w.isAirBlock(p.x,p.y,p.z) && (safety.protectedAt(w,p) || original != w.getBlock(p.x,p.y,p.z)
                || meta != w.getBlockMetadata(p.x,p.y,p.z))) return reject(mc,p,access,"changed");
        var state = breaking.tick(mc);
        if (state == Status.RUNNING) {
            if (!access && direction != 0) followFace(mc,p);
            return state;
        }
        if (state == Status.FAILED) {
            if (breaking.unreachable() && !access && failures < 2) {
                // 走动或潜行改变视线时，换个落脚点再挖同一格，避免在整排中间留柱子。
                breaking.cancel(mc);
                breaking = null;
                stands.add(InputOverrideHandler.getPlayerFeet(mc.thePlayer));
                failures++;
                direction = 0;
                return Status.RUNNING;
            }
            if (breaking.unreachable()) return reject(mc,p,access,"no_path");
            // 选具已试过全背包。还有能工作的单格镐时，只绕过这块采不了的矿。
            if (breaking.missingTool() && ObservedVeinAction.ore(original,meta)
                    && GtnhToolMatcher.preferredToolSlot(mc.thePlayer.inventory.mainInventory,
                    stack -> !GtnhToolMatcher.isAreaOfEffectTool(stack)
                            && GtnhToolMatcher.collectToolClasses(stack).contains("pickaxe")) >= 0) {
                if (access) skipped.put(p,"harvest_level");
                return reject(mc,p,access,"harvest_level");
            }
            return hold(mc,"tool",breaking.getFailureReason());
        }
        if (!w.isAirBlock(p.x,p.y,p.z)) {
            if (w.getBlock(p.x,p.y,p.z) instanceof BlockFalling && ++refills <= 32) {
                breaking = null;
                return Status.RUNNING;
            }
            return reject(mc,p,access,"changed");
        }
        var strike = breaking.strike();
        if (strike != null && strike.blocks().size() > 1) {
            strikes++;
            safety.reserve(strike.blocks());
            for (var cell : strike.blocks()) struck.put(cell,strike.targets().contains(cell));
            observeStrike(w);
        } else {
            struck.remove(p);
            cleared++;
            skipped.remove(p);
            if (counted) mined++;
            safety.opened(w,List.of(p));
        }
        drops.broken(p,layers == null ? null : layers.row());
        lastBreak = p;
        settling = refills = 0;
        breaking = null;
        if (!access) {
            if (layers != null) layers.advance(true);
            resetTarget();
        }
        if (remaining() <= 0) finishing = true;
        return Status.RUNNING;
    }

    private int remaining() {
        if (request.limit() == Integer.MAX_VALUE) return Integer.MAX_VALUE;
        int remaining = request.limit() - mined;
        for (boolean ore : struck.values()) if (ore) remaining--;
        return remaining;
    }

    // 相邻格可能晚于锤心消失。直接瞄下一锤，留在原地的方块在行尾回程时补挖。
    private void observeStrike(World world) {
        if (struck.isEmpty()) return;
        var opened = new java.util.ArrayList<BlockPos3>();
        var it = struck.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var p = entry.getKey();
            if (!world.isAirBlock(p.x,p.y,p.z)) continue;
            opened.add(p);
            cleared++;
            if (entry.getValue()) mined++;
            it.remove();
        }
        if (!opened.isEmpty()) safety.opened(world,opened);
        if (mined >= request.limit()) finishing = true;
    }

    // 直巷内沿已打通的中心线边走边挖。转角、落差和障碍仍交给寻路器。
    private void followFace(Minecraft mc, BlockPos3 p) {
        var player = mc.thePlayer;
        var feet = InputOverrideHandler.getPlayerFeet(player);
        var input = NavigationEngine.get().input();
        int dx = -direction;
        var step = feet.offset(dx,0,0);
        if (player.onGround && feet.z == p.z && feet.y == layers.face().bottom()
                && (p.x + .5 - player.posX) * dx > 1.5 && !safety.breached()
                && !safety.bypass.contains(step) && !safety.bypass.contains(step.up())
                && InputOverrideHandler.isStandableTile(mc.theWorld,step.x,step.y,step.z)) {
            input.setInput(InputOverrideHandler.Input.MOVE_FORWARD,true);
        } else input.setInput(InputOverrideHandler.Input.MOVE_FORWARD,false);
    }

    private Status reject(Minecraft mc, BlockPos3 p, boolean access, String reason) {
        breaking.cancel(mc);
        breaking = null;
        if (!access) return skip(mc,reason);
        forbidden.add(p);
        cancelPath();
        return Status.RUNNING;
    }

    private Status skip(Minecraft mc, String why) {
        boolean route = why.equals("no_path") || why.equals("no_stand");
        if (route && layers != null && !layers.rechecking()) {
            // 隔墙暂时看不到的方块仍可作为下一段开路目标，打通相邻断面后再补挖。
            layers.defer();
        } else {
            skipped.put(target,why);
            if (!route) forbidden.add(target);
            if (layers != null) layers.skip();
        }
        resetTarget();
        return Status.RUNNING;
    }

    private void resetTarget() {
        if (goal != null) cancelPath();
        target = null;
        failures = direction = refills = 0;
        stands.clear();
        progress.reset();
    }

    private Status finish(Minecraft mc, BlockPos3 feet) {
        var dark = safety.darkFloor(mc.theWorld);
        if (dark != null) {
            if (dark.equals(audit) && !NavigationEngine.get().isBusy() || progress.stalled(feet,dark,0))
                return hold(mc,"unlit",zhEn("仍有暗处，请检查 ", "Unlit floor at ") + dark);
            if (!dark.equals(audit)) {
                audit = dark;
                detail = zhEn("复查照明 ", "Checking light ") + dark;
                walk(Goals.block(dark),false);
                safety.retry();
            }
            return Status.RUNNING;
        }
        cancelPath();
        if (verifyingLayer) {
            checkedLayer = layers.face().top();
            verifyingLayer = false;
            audit = null;
            progress.reset();
            return Status.RUNNING;
        }
        if (cleared == 0 || !vein() && (mined == 0 || request.limit() != Integer.MAX_VALUE && mined < request.limit())) {
            detail = zhEn("可采目标不足", "Insufficient accessible targets");
            code = "insufficient_targets";
            return Status.FAILED;
        }
        detail = zhEn("采矿结束", "Mining finished");
        code = "completed";
        return Status.DONE;
    }
}
