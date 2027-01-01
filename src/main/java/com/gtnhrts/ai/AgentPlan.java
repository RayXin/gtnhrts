package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.world.BlockPos3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 计划只包含客户端能判定完成结果的动作。授权、停机和修改权限留在计划外。 */
record AgentPlan(String action, JsonObject arguments) {
    static final List<String> ACTIONS = List.of("place_projection", "plan_line", "power_machine", "organize_storage", "mine", "mine_vein",
            "earthwork", "tend_field", "ensure_item", "start_craft", "prepare_meals", "advance_technology", "visit_home", "return_home");
    static final List<String> GATHER = List.of("earthwork", "tend_field", "mine_vein");

    record Site(String name, int dimension, BlockPos3 landing) {}
    record Source(String registryId, int meta, AgentPlan job, Site home) {}

    static List<Source> sources(JsonObject args) {
        if (!args.has("sources")) return List.of();
        if (!args.get("sources").isJsonArray() || args.getAsJsonArray("sources").size() > 32)
            throw new IllegalArgumentException("sources");
        var list = new ArrayList<Source>();
        for (var value : args.getAsJsonArray("sources")) {
            if (!value.isJsonObject()) throw new IllegalArgumentException("source");
            var source = value.getAsJsonObject();
            if (!source.has("registryId") || !source.get("registryId").isJsonPrimitive()
                    || !source.get("registryId").getAsJsonPrimitive().isString()
                    || source.get("registryId").getAsString().isBlank()) throw new IllegalArgumentException("registryId");
            var job = parseJob(source);
            var params = job.arguments;
            Site site = null;
            if (source.has("home")) {
                if (!job.action.equals("mine_vein") || !source.get("home").isJsonObject())
                    throw new IllegalArgumentException("home");
                var home = source.getAsJsonObject("home");
                validate("visit_home", home);
                site = new Site(text(home, "name"), integer(home, "dimension"), position(home));
                if (params.has("x") && position(params).distSq(site.landing) > 32 * 32)
                    throw new IllegalArgumentException("home");
            }
            if (!GATHER.contains(job.action) || site == null && !params.has("x") || params.has("floor") || params.has("filler")
                    || params.has("passes") && params.get("passes").getAsInt() != 1)
                throw new IllegalArgumentException("source");
            int meta = source.has("meta") ? integer(source, "meta") : 0;
            if (meta < 0 || meta > 32767) throw new IllegalArgumentException("meta");
            list.add(new Source(source.get("registryId").getAsString(), meta, job, site));
        }
        return List.copyOf(list);
    }

    static BlockPos3 position(JsonObject params) {
        if (params.has("ref") && params.entrySet().size()==1) return SiteMap.resolve(text(params,"ref"));
        return new BlockPos3(integer(params, "x"), integer(params, "y"), integer(params, "z"));
    }

    private static int integer(JsonObject params, String key) {
        var value = params.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || value.getAsDouble() != value.getAsInt()) throw new IllegalArgumentException(key);
        return value.getAsInt();
    }

    static String text(JsonObject params, String key) {
        var value = params.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || value.getAsString().isBlank()) throw new IllegalArgumentException(key);
        return value.getAsString();
    }

    private static void validateLine(JsonObject params) {
        if (List.of("preset", "steps", "graphIndex").stream().filter(params::has).count() > 1)
            throw new IllegalArgumentException("plan_line");
        if (params.has("preset") && !"lv_polyethylene".equals(text(params, "preset")))
            throw new IllegalArgumentException("preset");
        if (params.has("batches") && integer(params, "batches") > 0 && !params.has("preset"))
            throw new IllegalArgumentException("batches");
        if (!params.has("steps")) return;
        var steps = params.get("steps");
        if (!steps.isJsonArray() || steps.getAsJsonArray().size() < 1 || steps.getAsJsonArray().size() > 64)
            throw new IllegalArgumentException("steps");
        for (var step : steps.getAsJsonArray()) {
            if (!step.isJsonObject()) throw new IllegalArgumentException("steps");
            var spec = step.getAsJsonObject();
            text(spec, "map");
            text(spec, "output");
            if (spec.has("tier")) text(spec, "tier");
            if (spec.has("input")) text(spec, "input");
            if (spec.has("circuit")) {
                int circuit = integer(spec, "circuit");
                if (circuit < -1 || circuit > 24) throw new IllegalArgumentException("circuit");
            }
        }
    }

    static void validate(String tool, JsonObject params) {
        if (!ACTIONS.contains(tool)) throw new IllegalArgumentException("tool");
        for (String key : List.of("query", "registryId", "name", "seed", "mode", "tool", "log", "filler", "questId", "chapterId"))
            if (params.has(key)) text(params, key);
        if ((tool.equals("ensure_item") || tool.equals("start_craft") || tool.equals("place_projection")) && params.has("query") == params.has("registryId"))
            throw new IllegalArgumentException("registryId");
        if (params.has("facing") && !List.of("NORTH", "EAST", "SOUTH", "WEST")
                .contains(text(params, "facing").trim().toUpperCase(Locale.ROOT))) throw new IllegalArgumentException("facing");
        if (params.has("shape")) {
            String shape = text(params, "shape");
            if (!List.of("solid", "walls", "shell", "multiblock").contains(shape)
                    || shape.equals("multiblock") && (params.has("width") || params.has("height") || params.has("length")))
                throw new IllegalArgumentException("shape");
        }
        if (tool.equals("mine") && !params.has("query")) throw new IllegalArgumentException("query");
        if (tool.equals("mine_vein") && params.has("x") && params.has("query"))
            throw new IllegalArgumentException("mine_vein");
        if (tool.equals("plan_line")) validateLine(params);
        if (tool.equals("advance_technology") && params.has("questId") && params.has("chapterId"))
            throw new IllegalArgumentException("questId");
        if (tool.equals("return_home") && params.entrySet().stream().anyMatch(e -> !e.getKey().equals("unload")))
            throw new IllegalArgumentException("return_home");
        if (tool.equals("visit_home")) {
            integer(params, "dimension");
            if (!text(params, "name").matches("[\\p{L}\\p{N}_-]{1,32}")
                    || params.entrySet().size() != 5 || !params.has("x") || !params.has("y") || !params.has("z"))
                throw new IllegalArgumentException("visit_home");
        }
        for (String key : List.of("publicMachine", "claimRewards", "unload")) {
            var value = params.get(key);
            if (value != null && (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()))
                throw new IllegalArgumentException(key);
        }
        for (String key : List.of("x", "y", "z", "floor", "width", "height", "length", "meta",
                "count", "radius", "limit", "passes", "graphIndex", "spacing", "batches")) {
            if (!params.has(key)) continue;
            int n = integer(params, key);
            boolean valid = switch (key) {
                case "x", "z" -> Math.abs((long) n) <= 29999936;
                case "y", "floor" -> n >= 0 && n <= 255;
                case "width", "height", "length" -> n >= 1 && n <= 64;
                case "passes" -> n >= 0 && n <= 1000;
                case "graphIndex" -> n >= -1 && n <= 32767;
                case "count" -> n >= 1 && n <= switch (tool) {
                    case "prepare_meals" -> 64;
                    case "power_machine" -> 3;
                    default -> 1024;
                };
                case "radius" -> n >= 1 && n <= 256;
                case "spacing" -> n >= 1 && n <= 8;
                case "batches" -> n >= 0 && n <= 6 && tool.equals("plan_line");
                case "limit" -> n >= 1 && (tool.equals("mine") || n <= (tool.equals("advance_technology") ? 100 : 4096));
                default -> n >= 0 && n <= 32767;
            };
            if (!valid) throw new IllegalArgumentException(key);
        }
        boolean position = params.has("x") || params.has("y") || params.has("z");
        if ((position || tool.equals("plan_line") || tool.equals("place_projection") || tool.equals("earthwork")
                || tool.equals("power_machine") || tool.equals("tend_field")) && !(params.has("x") && params.has("y") && params.has("z")))
            throw new IllegalArgumentException("coordinates");
    }

    static List<AgentPlan> parse(JsonObject args) {
        if (!args.has("jobs") || !args.get("jobs").isJsonArray()) throw new IllegalArgumentException("jobs");
        var jobs = args.getAsJsonArray("jobs");
        if (jobs.size() == 0 || jobs.size() > 64) throw new IllegalArgumentException("jobs");
        var list = new ArrayList<AgentPlan>();
        for (var value : jobs) {
            if (!value.isJsonObject()) throw new IllegalArgumentException("job");
            var job = parseJob(value.getAsJsonObject());
            var params = job.arguments;
            if (job.action.equals("tend_field") && params.has("passes")
                    && params.get("passes").getAsInt() == 0 && list.size() + 1 < jobs.size())
                throw new IllegalArgumentException("tool");
            list.add(job);
        }
        return List.copyOf(list);
    }

    private static AgentPlan parseJob(JsonObject job) {
        if (!job.has("tool") || !job.get("tool").isJsonPrimitive() || !job.has("arguments")
                || !job.get("arguments").isJsonObject()) throw new IllegalArgumentException("job");
        String tool = job.get("tool").getAsString();
        var params = job.getAsJsonObject("arguments");
        validate(tool, params);
        return new AgentPlan(tool, params);
    }
}
