package com.gtnhrts.navigation.command;

import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.api.Goal;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.navigation.command.ScoutRequest.Action;
import static com.gtnhrts.navigation.command.ScoutScan.Hit;

/** One movement request owns at most one NavigationEngine goal, including while re-planning. */
final class ScoutTrip {
    private final ScoutRequest request;
    private final ScoutScan scan;
    private final Deque<Hit> candidates = new ArrayDeque<>();
    private final Deque<BlockPos3> waypoints = new ArrayDeque<>();
    private final NavigationEngine nav;
    private final Consumer<String> log;
    private Hit target;
    private BlockPos3 destination;
    private Goal goal;
    private boolean scanning, exploring, paused;
    private int ticks, lastRoute;

    ScoutTrip(ScoutRequest request, BlockPos3 feet, Hit chosen, NavigationEngine nav, Consumer<String> log) {
        this.request = request;
        this.nav = nav;
        this.log = log;
        scanning = chosen == null && request.destination() == null;
        scan = scanning ? new ScoutScan(request, feet) : null;
        if (chosen != null) candidates.add(chosen);
        if (request.action() == Action.SEARCH) waypoints.addAll(patrol(feet, request.radius()));
    }

    /** Concentric rings, keeping each checkpoint inside the requested horizontal radius. */
    static Deque<BlockPos3> patrol(BlockPos3 p, int radius) {
        var path = new ArrayDeque<BlockPos3>();
        for (int r = Math.min(32, radius); ; r = Math.min(r+32, radius)) {
            int count = (int)Math.ceil(2*Math.PI*r / 32);
            for (int i=0; i<count; i++) {
                double angle = 2*Math.PI*i/count;
                var point = p.offset((int)(r*Math.cos(angle)),0,(int)(r*Math.sin(angle)));
                if (!point.equals(p) && !path.contains(point)) path.add(point);
            }
            if (r == radius) return path;
        }
    }

    void release() {
        if (nav.ownsGoal(goal)) nav.cancel();
        goal = null;
    }

    void pause(boolean value) {
        if (value) release();
        paused = value;
    }

    String status() {
        if (paused) return zhEn("导航已暂停，输入 #resume 继续", "Paused. Use #resume");
        if (scanning && scan.entities()) return zhEn("正在查找附近实体", "Scanning entities");
        if (scanning) return zhEn("查找中 ", "Scanning ") + scan.scannedCount() + "/" + scan.columnCount();
        if (exploring) return zhEn("探索中 ", "Exploring ") + destination;
        if (target != null) return (request.action() == Action.FOLLOW ? zhEn("跟随 ", "Following ") : zhEn("前往 ", "Going to "))
                + target.label() + " " + target.current();
        return zhEn("前往 ", "Going to ") + (candidates.isEmpty() ? request.destinationLabel() : candidates.getFirst().current());
    }

    /** False ends this request. The caller then releases only its own outstanding input. */
    boolean tick(World world, Entity player, BlockPos3 feet) {
        if (paused) return true;
        if (nav.isBusy() && !nav.ownsGoal(goal)) return false;
        if (goal != null && !nav.ownsGoal(goal) && nav.getState() == NavigationEngine.State.IDLE) return false;
        ticks++;
        if (request.destination() != null) {
            if (goal == null) return route(request.destination());
            if (nav.ownsGoal(goal)) return true;
            return finish(nav.getState() == NavigationEngine.State.ARRIVED
                    ? zhEn("已到达 ", "Arrived ") + feet : zhEn("没有找到可走的路线", "No path to the destination"));
        }
        if (request.action() == Action.SEARCH && (ticks > 3600 || !scan.within(feet.x, feet.z)))
            return finish(zhEn("探索已到范围或时间上限，未找到可达目标", "Search limit reached. No reachable target"));
        if (exploring && !scanning) {
            if (goal == null) return route(Goals.xz(destination.x, destination.z));
            if (nav.ownsGoal(goal) && ticks - lastRoute < (scan.entities() ? 10 : 100)) return true;
            scan.restart(feet);
            scanning = true;
        }
        if (scanning) {
            scan.advance(world, player);
            if (!scan.complete()) return true;
            scanning = false;
            for (Hit hit : scan.results()) if (hit.valid(world)) candidates.add(hit);
            if (candidates.isEmpty()) return continueSearch();
            if (exploring) release();
            exploring = false;
        }
        if (target != null) {
            if (target.valid(world)) {
                BlockPos3 now = target.current();
                if (target.entity() != null && request.action() == Action.SEARCH && !scan.within(now.x, now.z))
                    return finish(zhEn("目标已离开探索范围", "Target left search area"));
                if (goal == null) {
                    if (target.entity() == null || feet.distSq(now) > 9) return approach();
                } else if (target.entity() != null && ticks - lastRoute >= 10 && now.distSq(destination) >= 4) {
                    return approach();
                }
                if (nav.ownsGoal(goal)) return true;
                if (goal == null || nav.getState() == NavigationEngine.State.ARRIVED) {
                    if (target.entity() != null && feet.distSq(now) > 9) return approach();
                    if (request.action() == Action.FOLLOW) {
                        goal = null;
                        return true;
                    }
                    return finish(zhEn("已到达 ", "Arrived near ") + target.label() + " " + now);
                }
            } else if (target.entity() != null) {
                return finish(zhEn("目标实体已离开或消失，导航停止", "Target left tracking range. Stopped"));
            }
            release();
            target = null;
        }
        while (!candidates.isEmpty()) {
            target = candidates.removeFirst();
            if (target.valid(world)) {
                if (request.action() == Action.FOLLOW) candidates.clear();
                log.accept(zhEn("前往 ", "Approaching ") + target.label() + " " + target.current());
                return approach();
            }
        }
        return finish(zhEn("附近目标已变化或不可达，请用 #find 查看其他坐标", "Targets changed or unreachable. Try #find"));
    }

    private boolean continueSearch() {
        if (request.action() != Action.SEARCH || !scan.entities() && scan.missingCount() == 0)
            return finish(BaritoneCommands.notFound(scan));
        if (exploring && nav.ownsGoal(goal)) {
            lastRoute = ticks;
            return true;
        }
        if (waypoints.isEmpty()) return finish(zhEn("已走完探索路线，未找到目标", "Patrol completed. No match"));
        exploring = true;
        destination = waypoints.removeFirst();
        return route(Goals.xz(destination.x, destination.z));
    }

    private boolean approach() {
        destination = target.current();
        return route(target.entity() == null ? Goals.getToBlock(destination) : Goals.near(destination,2));
    }

    private boolean route(Goal next) {
        release();
        goal = next;
        lastRoute = ticks;
        nav.setGoalAndPath(next, false, false, false);
        return true;
    }

    private boolean finish(String message) {
        log.accept(message);
        return false;
    }
}
