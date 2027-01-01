package com.gtnhrts.navigation.command;

import com.gtnhrts.GtnhRtsMod;
import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.ai.Harness;
import com.gtnhrts.ai.MiningTools;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.item.Item;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.world.World;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.navigation.command.ScoutRequest.Action;
import static com.gtnhrts.navigation.command.ScoutScan.Hit;

/** Chat commands and results live only in this client's current world. */
public final class BaritoneCommands {
    private static final BaritoneCommands INSTANCE = new BaritoneCommands();
    public static BaritoneCommands get() { return INSTANCE; }

    private World world;
    private EntityPlayer player;
    private int dimension, sequence;
    private final Map<Integer, Hit> results = new LinkedHashMap<>();
    private ScoutScan query;
    private ScoutTrip trip;

    public static boolean local(String input) {
        String s = input.stripLeading();
        return s.startsWith("#") && (s.length() == 1 || Character.isLetter(s.charAt(1)));
    }

    public static List<String> complete(String input) {
        String[] words = input.stripLeading().toLowerCase(Locale.ROOT).split("\\s+", -1);
        String match = words[words.length-1];
        if (words.length == 1)
            return java.util.stream.Stream.concat(ScoutRequest.COMMANDS.stream(),java.util.stream.Stream.of("#mine","#minevein")).filter(s -> s.startsWith(match)).toList();
        boolean follow = words[0].equals("#follow");
        boolean mining = words[0].equals("#mine") || words[0].equals("#minevein");
        if (!follow && !mining && !List.of("#find","#search","#goto").contains(words[0])) return List.of();
        var choices = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        if (words.length == 2) {
            if (mining) choices.add("ore:Coal");
            else choices.addAll(follow ? List.of("player","entity","players","entities") : ScoutRequest.KINDS);
            if (!follow && !mining) choices.add("glow_berries");
        }
        if (words[0].equals("#mine") && !List.of(words).contains("--torch")) choices.add("--torch");
        String kind = words.length > 2 && ScoutRequest.KINDS.contains(words[1]) ? words[1] : follow ? "entity" : "block";
        if (words[words.length-2].equals("-r")) choices.addAll(List.of("32","64","128","256"));
        else if (kind.equals("player")) {
            var w = Minecraft.getMinecraft().theWorld;
            if (w != null) for (EntityPlayer p : w.playerEntities) choices.add(p.getCommandSenderName());
        } else if (!match.isEmpty() || words.length > 2) {
            if (kind.equals("machine")) return List.of();
            var registry = switch (kind) {
                case "entity" -> EntityList.stringToClassMapping.keySet();
                case "item" -> Item.itemRegistry.getKeys();
                default -> Block.blockRegistry.getKeys();
            };
            for (Object id : registry) {
                String full = id.toString();
                String key = full.toLowerCase(Locale.ROOT);
                if (key.startsWith(match) || key.substring(key.indexOf(':')+1).startsWith(match)) choices.add(full);
            }
        }
        return choices.stream().filter(s -> {
            String id = s.toLowerCase(Locale.ROOT);
            return id.startsWith(match) || id.substring(id.indexOf(':')+1).startsWith(match);
        }).limit(10).toList();
    }

    public boolean moving() { return trip != null; }

    public void stop() {
        query = null;
        if (trip != null) trip.release();
        trip = null;
    }

    private void sync(Minecraft mc) {
        EntityPlayer current = mc.thePlayer == null || mc.thePlayer.isDead ? null : mc.thePlayer;
        if (world == mc.theWorld && player == current && (player == null || dimension == player.dimension)) return;
        stop();
        results.clear();
        world = mc.theWorld;
        player = current;
        dimension = player == null ? 0 : player.dimension;
    }

    public void submit(Minecraft mc, String line) {
        sync(mc);
        if (player == null || world == null) return;
        try {
            var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
            var verb = line.strip().split("\\s+",2)[0].toLowerCase(Locale.ROOT);
            if (verb.equals("#mine") || verb.equals("#minevein")) {
                say(MiningTools.command(mc,line));
                return;
            }
            if (TaskManager.get().mining() != null || trip == null && query == null) {
                String message = MiningTools.control(mc,line.strip());
                if (message != null) { say(message); return; }
            }
            var request = ScoutRequest.parse(line,feet);
            switch (request.action()) {
                case HELP -> {
                    say(zhEn("只查位置，点坐标填入命令，回车出发", "Find only. Click a result, then press Enter"));
                    say("#find 发光浆果  ·  #find entity cow  ·  #find machine 301");
                    say("#goto chest  ·  #goto ~5 ~ ~  ·  #follow entity cow");
                    say(zhEn("边走边找 ", "Walk and search ") + "#search entity cow -r 128");
                    say("#mine 32 ore:Coal --torch  ·  #minevein ore:Coal  ·  #minevein 120 34 -50");
                    say("#status  ·  #pause  ·  #resume  ·  #stop");
                }
                case STOP -> {
                    boolean active = trip != null || query != null;
                    stop();
                    say(active ? zhEn("查找与导航已停止", "Search and navigation stopped") : idle());
                }
                case STATUS -> {
                    if (query != null) say(zhEn("查找区块 ", "Scanning chunks ") + query.scannedCount() + "/" + query.columnCount());
                    if (trip != null) say(trip.status());
                    else if (query == null) say(idle());
                }
                case PAUSE, RESUME -> {
                    if (trip == null) say(idle());
                    else {
                        trip.pause(request.action() == Action.PAUSE);
                        say(trip.status());
                    }
                }
                case FIND -> {
                    query = new ScoutScan(request, feet);
                    say(zhEn("正在查找，不移动角色 ", "Searching without moving ") + String.join(" ",request.names()));
                }
                default -> start(request, feet);
            }
        } catch (IllegalArgumentException e) {
            say(e.getMessage());
        } catch (RuntimeException e) {
            error(e);
        }
    }

    private void start(ScoutRequest request, BlockPos3 feet) {
        Hit hit = results.get(request.result());
        if (request.result() != 0 && (hit == null || !hit.valid(world))) {
            say(zhEn("这条结果已失效，请重新 #find", "Result expired. Run #find again"));
            return;
        }
        var nav = NavigationEngine.get();
        if (Harness.active() || GoalRunner.active() || trip == null && TaskManager.get().isAutoControlActive()) {
            say(zhEn("角色正在执行其他任务，仍可用 #find 查坐标", "Another task is active. You can still use #find"));
            return;
        }
        var next = new ScoutTrip(request, feet, hit, nav, this::say);
        if (trip != null) trip.release();
        trip = next;
        say((request.action() == Action.SEARCH
                ? zhEn("边走边找 ", "Searching for ") + request.destinationLabel() + zhEn("，半径 ", " within ") + request.radius()
                : zhEn("导航 ", "Navigation ") + (hit != null ? hit.label() : request.destinationLabel())) + "  ·  #stop");
    }

    public void tick(Minecraft mc) {
        sync(mc);
        if (player == null || world == null || query == null && trip == null || mc.isGamePaused()) return;
        try {
            if (query != null) {
                query.advance(world,player);
                if (query.complete()) {
                    report(query);
                    query = null;
                }
            }
            if (trip != null && mc.currentScreen == null && !trip.tick(world, player, InputOverrideHandler.getPlayerFeet(mc.thePlayer))) {
                trip.release();
                trip = null;
            }
        } catch (RuntimeException e) {
            stop();
            error(e);
        }
    }

    static String notFound(ScoutScan scan) {
        if (scan.entities()) return zhEn("当前追踪范围内没有匹配实体", "No matching entity in tracking range");
        if (scan.missingCount() == 0) return zhEn("范围内的区块已查完，没有匹配方块", "All chunks in range checked. No matching block");
        return zhEn("未找到目标，未加载区块 ", "No match. Unloaded chunks ") + scan.missingCount();
    }

    private void report(ScoutScan scan) {
        var hits = scan.results().stream().filter(h -> h.valid(world)).toList();
        results.clear();
        if (hits.isEmpty()) {
            say(notFound(scan) + (scan.entities() || scan.missingCount() > 0
                    ? zhEn("。可用 #search 边走边找", ". Use #search to explore") : ""));
            return;
        }
        String scope = scan.entities() ? "" : zhEn("已查区块 ", "Chunks ") + scan.loadedCount() + "/" + scan.columnCount() + "  ";
        say(scope + zhEn("最近 ", "Nearest ") + hits.size() + zhEn(" 处，点选后按回车前往", " matches. Click, then press Enter"));
        for (Hit hit : hits) {
            int id = ++sequence;
            results.put(id,hit);
            String command = "#goto result " + id;
            String text = hit.label() + " " + hit.current() + "  " + Math.round(Math.sqrt(hit.distanceSq())) + " m";
            var row = new ChatComponentText(text);
            row.getChatStyle().setColor(EnumChatFormatting.AQUA)
                    .setChatHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            new ChatComponentText(hit.details() + "\n" + command)))
                    .setChatClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command));
            player.addChatMessage(row);
        }
    }

    private static String idle() { return zhEn("当前没有查找或导航任务", "No search or navigation active"); }
    private void say(String s) { player.addChatMessage(new ChatComponentText(s)); }
    private void error(RuntimeException e) {
        GtnhRtsMod.LOG.warn("Local navigation command failed", e);
        say(zhEn("未能完成查找，请核对目标后重试", "Cannot complete search. Check the target and retry"));
    }
}
