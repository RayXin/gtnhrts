package com.gtnhrts.navigation.command;

import com.gtnhrts.navigation.api.Goal;
import com.gtnhrts.navigation.api.Goals;
import com.gtnhrts.world.BlockPos3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static com.gtnhrts.client.RtsI18n.zhEn;

record ScoutRequest(Action action, Kind kind, List<String> names, int radius, Goal destination, int result) {
    enum Action { HELP, FIND, GOTO, SEARCH, FOLLOW, STATUS, STOP, PAUSE, RESUME }
    enum Kind { BLOCK, MACHINE, ENTITY, PLAYER, ITEM }
    static final int DEFAULT_RADIUS = 128;
    static final int MAX_RADIUS = 256;
    static final List<String> COMMANDS = List.of("#find", "#goto", "#search", "#follow", "#stop",
            "#cancel", "#pause", "#resume", "#status", "#help");
    static final List<String> KINDS = List.of("block", "machine", "entity", "player", "item");

    static ScoutRequest parse(String input, BlockPos3 feet) {
        var args = new ArrayList<>(Arrays.asList(input.trim().split("\\s+")));
        String verb = args.remove(0).toLowerCase(Locale.ROOT);
        if (verb.equals("#cancel")) verb = "#stop";
        if (!COMMANDS.contains(verb)) throw usage();
        Action action = Action.valueOf(verb.substring(1).toUpperCase(Locale.ROOT));
        if (action != Action.GOTO && action != Action.FIND && action != Action.SEARCH && action != Action.FOLLOW) {
            if (!args.isEmpty() && action != Action.HELP) throw usage();
            return new ScoutRequest(action, null, List.of(), 0, null, 0);
        }
        if (args.isEmpty()) throw usage();
        if (action == Action.GOTO && args.get(0).equalsIgnoreCase("result")) {
            if (args.size() != 2) throw usage();
            return new ScoutRequest(action, null, List.of(), 0, null, positive(args.get(1), Integer.MAX_VALUE));
        }
        if (action == Action.GOTO && args.get(0).matches("[~+-]?\\d+|~|~[+-]\\d+")) {
            if (args.size() != 2 && args.size() != 3) throw usage();
            int x = coordinate(args.get(0), feet.x), z = coordinate(args.get(args.size()-1), feet.z);
            Goal goal = Goals.xz(x,z);
            if (args.size() == 3) {
                int y = coordinate(args.get(1), feet.y);
                if (y < 0 || y > 255) throw usage();
                goal = Goals.block(new BlockPos3(x,y,z));
            }
            return new ScoutRequest(action, null, List.of(), 0, goal, 0);
        }
        int radius = DEFAULT_RADIUS;
        if (args.size() >= 2 && args.get(args.size()-2).equalsIgnoreCase("-r")) {
            radius = positive(args.remove(args.size()-1), MAX_RADIUS);
            args.remove(args.size()-1);
        }
        if (args.isEmpty() || args.stream().anyMatch(s -> s.startsWith("-"))) throw usage();
        String selector = args.get(0).toLowerCase(Locale.ROOT);
        Kind kind = action == Action.FOLLOW ? Kind.ENTITY : Kind.BLOCK;
        if (KINDS.contains(selector)) {
            kind = Kind.valueOf(selector.toUpperCase(Locale.ROOT));
            args.remove(0);
        } else if (selector.equals("players") || selector.equals("entities")) {
            kind = selector.equals("players") ? Kind.PLAYER : Kind.ENTITY;
            args.remove(0);
            if (args.isEmpty()) args.add("*");
        }
        if (args.isEmpty() || args.size() > 12 || action == Action.FOLLOW && (kind == Kind.BLOCK || kind == Kind.MACHINE))
            throw usage();
        if (kind == Kind.MACHINE) for (var id : args) nonNegative(id, 32767);
        return new ScoutRequest(action, kind, List.copyOf(args), radius, null, 0);
    }

    String destinationLabel() {
        if (destination instanceof Goals.GoalBlock p) return new BlockPos3(p.x, p.y, p.z).toString();
        if (destination instanceof Goals.GoalXZ p) return "(" + p.x + ", " + p.z + ")";
        return String.join(" ", names);
    }

    private static int coordinate(String s, int base) {
        if (s.equals("~")) return base;
        try {
            long n = s.startsWith("~") ? (long)base + Integer.parseInt(s.substring(1)) : Integer.parseInt(s);
            if (Math.abs(n) < 30000000) return (int)n;
        } catch (NumberFormatException ignored) {}
        throw usage();
    }

    static int nonNegative(String s, int max) {
        try {
            int n = Integer.parseInt(s);
            if (n >= 0 && n <= max) return n;
        } catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException(zhEn("数字范围应为 ", "Expected ") + "0–" + max);
    }

    private static int positive(String s, int max) {
        int n = nonNegative(s, max);
        if (n == 0) throw usage();
        return n;
    }

    private static IllegalArgumentException usage() {
        return new IllegalArgumentException(zhEn("用法有误，输入 #help 查看示例", "Invalid command. Try #help"));
    }
}
