package com.gtnhrts.navigation.command;

import com.gtnhrts.world.BlockPos3;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** A missing limit means all loaded matches, or the entire selected vein. */
public record MiningRequest(boolean vein, List<String> names, BlockPos3 start, int limit, boolean torch) {
    public MiningRequest {
        names = List.copyOf(names);
        if (names.size() > 12 || names.stream().anyMatch(n -> n.isBlank() || n.startsWith("-"))
                || limit < 1 || !vein && (start != null || names.isEmpty())
                || vein && (!torch || names.size() > 1 || start != null && !names.isEmpty()))
            throw usage(vein);
        if (start != null && (Math.abs((long)start.x) > 29999936 || Math.abs((long)start.z) > 29999936
                || start.y < 1 || start.y > 254)) throw usage(true);
    }

    public static MiningRequest parse(String line) {
        var words = new ArrayList<>(Arrays.asList(line.strip().split("\\s+")));
        var verb = words.remove(0);
        boolean vein = verb.equalsIgnoreCase("#minevein");
        if (!vein && !verb.equalsIgnoreCase("#mine")) throw usage(false);
        if (vein && words.size() == 3) {
            try {
                var at = new BlockPos3(Integer.parseInt(words.get(0)), Integer.parseInt(words.get(1)), Integer.parseInt(words.get(2)));
                return new MiningRequest(true, List.of(), at, Integer.MAX_VALUE, true);
            } catch (NumberFormatException e) { throw usage(true); }
        }
        boolean torch = vein;
        int flag = words.indexOf("--torch");
        if (!vein && flag >= 0) {
            words.remove(flag);
            torch = true;
            if (flag < words.size() && List.of("true","false").contains(words.get(flag)))
                torch = Boolean.parseBoolean(words.remove(flag));
        }
        int limit = Integer.MAX_VALUE;
        if (!vein && !words.isEmpty() && words.get(0).matches("[0-9]+"))
            limit = ScoutRequest.nonNegative(words.remove(0), Integer.MAX_VALUE);
        return new MiningRequest(vein, words, null, limit, torch);
    }

    private static IllegalArgumentException usage(boolean vein) {
        return new IllegalArgumentException(vein ? "#minevein [x y z | ore:Coal]"
                : zhEn("#mine [数量] 方块… [--torch]", "#mine [count] block… [--torch]"));
    }
}
