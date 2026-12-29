package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "DSH_TEST_CLI", matches = ".+")
class DshPluginTest {
    @TempDir Path home;

    @Test void nativeToolsUseLocalApiAndWaitForTheGame() throws Exception {
        var tools = AiToolSchema.buildOpenAiToolsJson();
        WorkshopSchema.append(tools);
        var names = new java.util.HashSet<String>();
        for (var t : tools) assertTrue(names.add(t.getAsJsonObject().getAsJsonObject("function").get("name").getAsString()));
        System.out.println("Local API "+names.size()+" queries "+names.stream().filter(WorkshopSchema::query).count());
        var calls = new CopyOnWriteArrayList<String>();
        var statuses = new AtomicInteger();
        var api = new AiLocalApiServer(new AiLocalApiServer.Backend() {
            public boolean isInWorld() { return true; }
            public String getModVersion() { return "test"; }
            public JsonObject handleChat(String message) { throw new AssertionError(message); }
            public String executeTool(String name, JsonObject args) {
                assertEquals("harness",name);
                var request=args;
                name=request.has("name") ? request.get("name").getAsString() : "status";
                args=request.has("arguments") ? request.getAsJsonObject("arguments") : new JsonObject();
                if (!name.equals("status")) {
                    try { WorkshopSchema.validateCall(name,args); }
                    catch (IllegalArgumentException e) { return "{\"ok\":false}"; }
                    if (request.get("query").getAsBoolean()!=WorkshopSchema.query(name)) return "{\"ok\":false}";
                    if (!WorkshopSchema.query(name)) assertTrue(request.has("id"));
                }
                calls.add(name);
                String reply = switch (name) {
                    case "steam_ore" -> "{\"ok\":true,\"models\":[{\"role\":\"wash\"}]}";
                    case "inspect_storage" -> args.get("radius").getAsInt() == 8
                            ? "{\"ok\":true,\"locations\":[{\"items\":[{\"name\":\"锡锭\"}]}]}" : "{}";
                    case "quest_search" -> "{\"ok\":true,\"bookSize\":3798,\"rows\":[]}";
                    case "warehouse_plan" -> "{\"ok\":true,\"boxes\":[{\"pos\":{\"x\":1,\"y\":64,\"z\":1},\"slots\":27}],\"drawers\":[],\"unavailable\":[],\"uninspected\":[],\"bulk\":[],\"slotDemand\":{}}";
                    case "ae_scan" -> "{\"ok\":true,\"rows\":[]}";
                    case "logistics" -> "{\"ok\":true,\"inventory\":[],\"freeSlots\":22}";
                    case "planner_requirements" -> "{\"ok\":true,\"capacity\":[{\"add\":1}]}";
                    case "chemistry" -> "{\"ok\":true,\"observed\":0,\"equipment\":[{}],\"cells\":{},\"split\":{},\"limits\":[]}";
                    case "check_chunks" -> "{\"ok\":true,\"loaded\":false}";
                    case "plan_base" -> "{\"ok\":true,\"phase\":\"awaiting_player\",\"next\":\"/rts confirm\"}";
                    case "stop_all" -> "{\"ok\":true,\"stopped\":true}";
                    case "run_plan" -> AgentPlan.parse(args).size() == 1 ? "{\"ok\":true,\"task\":\"q1\",\"phase\":\"started\"}" : "{}";
                    case "status" -> switch (statuses.incrementAndGet()) {
                        case 1 -> "{\"ok\":true,\"phase\":\"awaiting_player\"}";
                        case 2 -> "{\"ok\":true,\"phase\":\"running\",\"task\":\"q1\"}";
                        case 3 -> "{\"ok\":true,\"phase\":\"completed\",\"task\":\"q1\"}";
                        case 4 -> "{\"ok\":true,\"phase\":\"paused\"}";
                        case 5 -> "{\"ok\":false,\"phase\":\"partial\"}";
                        default -> "{\"ok\":false,\"phase\":\"failed\"}";
                    };
                    default -> throw new AssertionError(name);
                };
                var response=new com.google.gson.JsonParser().parse(reply).getAsJsonObject();
                if (request.has("id")) {
                    response.add("task",request.get("id"));
                    if (!response.has("phase")) response.addProperty("phase","acknowledged");
                }
                return response.toString();
            }
        });
        api.start(0, "gtnhrts-test");
        try {
            var plugin = Path.of("plugins/dsh-gtnhrts").toAbsolutePath();
            run(0, "--profile", "sdk", "--dump-config");
            assertTrue(Files.exists(home.resolve("profiles/sdk/package.json")));
            run(0, "plugin", "--profile", "sdk", "add", "link:" + plugin);
            var patch = Files.writeString(home.resolve("verify.yml"),
                    "- insert:\n    - id: gtnhrts-test\n      name: '" + plugin.resolve("test/verify.mjs").toUri() + "'\n");
            run(api.getBoundPort(), "--profile", "sdk", "--patch", patch.toString());
            assertEquals(List.of("steam_ore","quest_search","warehouse_plan","ae_scan","logistics","planner_requirements","chemistry","check_chunks",
                    "inspect_storage", "plan_base", "status", "stop_all",
                    "run_plan", "status", "status", "status", "status", "status"), calls);
        } finally {
            api.stop();
        }
    }

    private void run(int port, String... arguments) throws Exception {
        var command = new ArrayList<String>();
        command.add(System.getenv("DSH_TEST_CLI"));
        command.addAll(List.of(arguments));
        var log = home.resolve("cli.log");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("DSH_HOME", home.toString());
        builder.environment().put("DSH_TELEMETRY_DISABLED", "1");
        builder.environment().put("GTNH_RTS_PORT", Integer.toString(port));
        builder.environment().put("GTNH_RTS_TOKEN", "gtnhrts-test");
        var process = builder.start();
        try {
            var report = home.resolve("result");
            if (port != 0) {
                for (int i = 0; i < 200 && process.isAlive() && !Files.exists(report); i++) Thread.sleep(100);
            }
            process.getOutputStream().close();
            assertTrue(process.waitFor(20, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), Files.readString(log));
            if (port != 0) {
                assertTrue(Files.exists(report), Files.readString(log));
                assertEquals("ok", Files.readString(report));
                System.out.println("DSH definitions "+Files.readString(home.resolve("descriptions")));
            }
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}
