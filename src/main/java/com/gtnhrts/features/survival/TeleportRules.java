package com.gtnhrts.features.survival;

import com.gtnhrts.world.BlockPos3;
import java.util.Locale;
import java.util.regex.Pattern;

/** 读秒和开始传送分开处理。聊天提示本身不能证明传送已完成。 */
final class TeleportRules {
    private static final Pattern CLOCK = Pattern.compile("(?<!\\d)(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})(?!\\d)");
    private static final Pattern SECONDS = Pattern.compile("(\\d{1,4})\\s*(?:seconds?|s\\b|秒)");
    private static final Pattern MINUTES = Pattern.compile("(\\d{1,3})\\s*(?:minutes?|m\\b|分钟)");

    static boolean valid(String command) {
        return command != null && command.length() <= 100 && command.matches("/[\\w:-]+(?: [\\p{L}\\p{N}_.:-]+)*");
    }

    static int delay(String line) {
        String s = line.toLowerCase(Locale.ROOT).replaceAll("§.", "");
        if (s.contains("<") || !(s.contains("cooldown") || s.contains("冷却") || s.contains("please wait")
                || s.contains("wait another") || s.contains("must wait") || s.contains("还需等待"))) return 0;
        var clock = CLOCK.matcher(s);
        if (clock.find()) {
            int hours = clock.group(1) == null ? 0 : Integer.parseInt(clock.group(1));
            return hours * 3600 + Integer.parseInt(clock.group(2)) * 60 + Integer.parseInt(clock.group(3));
        }
        var minutes = MINUTES.matcher(s);
        var seconds = SECONDS.matcher(s);
        return (minutes.find() ? Integer.parseInt(minutes.group(1)) * 60 : 0)
                + (seconds.find() ? Integer.parseInt(seconds.group(1)) : 0);
    }

    static boolean denied(String line) {
        String s = line.toLowerCase(Locale.ROOT);
        return !s.contains("<") && (s.contains("只能使用一次") || s.contains("没有权限") || s.contains("没有设置家")
                || s.contains("传送已取消") || s.contains("取消传送") || s.contains("跨维度传送失败") || s.contains("no permission")
                || s.contains("don't have permission") || s.contains("unknown command") || s.contains("home not found")
                || s.contains("teleportation cancelled") || s.contains("only use /back once"));
    }

    static boolean commencing(String line) {
        String s = line.toLowerCase(Locale.ROOT).replaceAll("§.", "").trim();
        return s.startsWith("传送中") || s.startsWith("teleportation commencing");
    }

    static boolean returned(int dimension, BlockPos3 point, int currentDimension, BlockPos3 feet) {
        return dimension == currentDimension && Math.abs(point.y - feet.y) <= 1 && point.distSq(feet) <= 4;
    }
}
