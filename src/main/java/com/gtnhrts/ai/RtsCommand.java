package com.gtnhrts.ai;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.building.projection.BuildReview;
import com.gtnhrts.building.projection.MultiblockStructureExtractor;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.ChatComponentText;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 只在本地指令表注册。AI 工具不能确认自己的方案或修改授权。 */
public final class RtsCommand extends CommandBase {
    public static void registerClientCommand() {
        net.minecraftforge.client.ClientCommandHandler.instance.registerCommand(new RtsCommand());
    }

    @Override public String getCommandName() { return "rts"; }
    @Override public String getCommandUsage(ICommandSender sender) {
        return "/rts confirm | cancel | full on | full off | rewards on | rewards off | stop | status | organize [radius] | visit | home [unload] | veins on | veins off | mine [count] block [--torch] | minevein [query | x y z] | pause | resume | farm | grove | slime | resin | level | meals [count] | advance [questId] | base | build | power | pe x y z [batches]";
    }
    @Override public int getRequiredPermissionLevel() { return 0; }

    @Override public void processCommand(ICommandSender sender, String[] args) {
        var mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.thePlayer != sender) return;
        String command = String.join(" ", args);
        String result = switch (command) {
            case "veins on", "veins off" -> com.gtnhrts.features.mining.MiningManager.get()
                    .detector().enable(command.equals("veins on"));
            case "confirm" -> GoalRunner.waiting() ? GoalRunner.approve() : BuildReview.approve(mc).message();
            case "cancel" -> {
                if (!GoalRunner.waiting() && !BuildReview.waiting())
                    yield zhEn("没有待确认的任务或布局", "No pending task or layout");
                String label = GoalRunner.active() ? zhEn("已取消任务", "Task cancelled") : zhEn("已取消预览", "Preview discarded");
                if (GoalRunner.waiting()) GoalRunner.cancel();
                else BuildReview.discard();
                TaskManager.get().setNotice(label);
                yield label;
            }
            case "full on", "full off" -> {
                RtsConfig.fullAccess = command.equals("full on");
                RtsConfig.save();
                yield access();
            }
            case "rewards on", "rewards off" -> {
                RtsConfig.autoClaimBestRewards = command.equals("rewards on");
                RtsConfig.save();
                yield rewards();
            }
            case "stop" -> {
                TaskManager.get().stopAll(true);
                yield zhEn("已停止自动任务", "Automation stopped");
            }
            case "pause", "resume" -> {
                try {
                    var miningNotice = MiningTools.control(mc,"#" + command);
                    yield miningNotice == null ? zhEn("没有采矿任务", "No mining task") : miningNotice;
                } catch (IllegalArgumentException e) { yield e.getMessage(); }
            }
            case "status" -> {
                var tasks = TaskManager.get();
                var job = tasks.getActiveJob();
                String progress = GoalRunner.active() ? GoalRunner.step() + "/" + GoalRunner.total() + "  " : "";
                String detail = BuildReview.waiting() ? BuildReview.prompt() : job != null
                        ? job.getPlan().target.displayName + " × " + job.getPlan().targetCount + "  " + job.getCurrentStepText()
                        : tasks.getLastNotice();
                yield access() + "  " + rewards() + "  " + progress + detail;
            }
            default -> start(sender, args);
        };
        if (result != null) mc.thePlayer.addChatMessage(new ChatComponentText(result));
    }

    private String start(ICommandSender sender, String[] args) {
        if (args.length == 0) return getCommandUsage(sender);
        var params = new JsonObject();
        String tool;
        try {
            switch (args[0]) {
                case "base", "slime" -> {
                    if (args.length != 1) return getCommandUsage(sender);
                    tool = args[0].equals("base") ? "plan_base" : "harvest_slime_trees";
                }
                case "visit" -> {
                    if (args.length != 6) throw new IllegalArgumentException("visit");
                    tool = "visit_home";
                    position(params, args);
                    params.addProperty("dimension", Integer.parseInt(args[4]));
                    params.addProperty("name", args[5]);
                }
                case "home" -> {
                    if (args.length > 2 || args.length == 2 && !"unload".equals(args[1]))
                        throw new IllegalArgumentException("home");
                    tool = "return_home";
                    params.addProperty("unload", args.length == 2);
                }
                case "organize", "meals", "advance" -> {
                    if (args.length > 2) return getCommandUsage(sender);
                    tool = switch (args[0]) {
                        case "organize" -> "organize_storage";
                        case "meals" -> "prepare_meals";
                        default -> "advance_technology";
                    };
                    if (args.length == 2) {
                        if (args[0].equals("advance")) params.addProperty("questId", args[1].matches("[0-9]+")
                                ? new java.util.UUID(0, Long.parseLong(args[1])).toString() : args[1]);
                        else params.addProperty(args[0].equals("organize") ? "radius" : "count", Integer.parseInt(args[1]));
                    }
                }
                case "farm", "grove", "resin", "level" -> {
                    var job = areaCommand(args);
                    params = job.arguments();
                    tool = job.action();
                }
                case "build" -> {
                    var held = Minecraft.getMinecraft().thePlayer.getHeldItem();
                    if (held == null || !(held.getItem() instanceof ItemBlock))
                        return zhEn("请手持要放置的方块或机器控制器", "Hold a block or machine controller");
                    params = buildCommand(args, ItemKeyAdapter.getCachedRegistryId(held.getItem()), held.getItemDamage(),
                            MultiblockStructureExtractor.isConstructable(held));
                    tool = "place_projection";
                }
                case "mine", "minevein" -> {
                    return MiningTools.command(Minecraft.getMinecraft(),"#" + String.join(" ",args));
                }
                case "pe", "power" -> {
                    boolean pe = args[0].equals("pe");
                    tool = pe ? "plan_line" : "power_machine";
                    if (pe) params.addProperty("preset", "lv_polyethylene");
                    if (args.length == 4 || args.length == 5) {
                        position(params, args);
                        if (args.length == 5) params.addProperty(pe ? "batches" : "count", Integer.parseInt(args[4]));
                    } else throw new IllegalArgumentException("coordinates");
                }
                default -> { return getCommandUsage(sender); }
            }
        } catch (IllegalArgumentException e) {
            return switch (args[0]) {
                case "mine", "minevein" -> e.getMessage();
                case "visit" -> "/rts visit x y z dimension name";
                case "home" -> "/rts home [unload]";
                case "farm" -> "/rts farm x y z width length [seed[@meta] [passes]]";
                case "grove" -> "/rts grove x y z width length sapling[@meta] [passes [tool [log]]]";
                case "resin" -> "/rts resin x y z width length [height [passes]]";
                case "level" -> "/rts level x y z width length height floor [filler]";
                case "build" -> "/rts build x y z [NORTH|SOUTH|EAST|WEST] [public]";
                case "power" -> "/rts power x y z [count]";
                default -> getCommandUsage(sender);
            };
        }
        var reply = new JsonParser().parse(AiToolExecutor.executeOnClientThread(tool, params)).getAsJsonObject();
        if (reply.has("error")) return reply.get("error").getAsString();
        if (BuildReview.waiting() && reply.has("awaitingConfirmation")) return null;
        if (reply.has("notice")) return reply.get("notice").getAsString();
        return TaskManager.get().getLastNotice();
    }

    private static void position(JsonObject params, String[] args) {
        params.addProperty("x", Integer.parseInt(args[1]));
        params.addProperty("y", Integer.parseInt(args[2]));
        params.addProperty("z", Integer.parseInt(args[3]));
    }

    static JsonObject buildCommand(String[] args, String id, int meta, boolean multiblock) {
        if (args.length < 4 || args.length > 6) throw new IllegalArgumentException("build");
        boolean shared = args.length > 4 && "public".equals(args[args.length - 1]);
        if (args.length == 6 && !shared) throw new IllegalArgumentException("public");
        var params = new JsonObject();
        position(params, args);
        params.addProperty("registryId", id);
        params.addProperty("meta", meta);
        if (args.length > (shared ? 5 : 4)) params.addProperty("facing", args[4]);
        if (shared) params.addProperty("publicMachine", true);
        if (multiblock) params.addProperty("shape", "multiblock");
        return params;
    }

    static AgentPlan areaCommand(String[] args) {
        boolean grove = args[0].equals("grove"), level = args[0].equals("level");
        if (args.length < (level ? 8 : grove ? 7 : 6) || args.length > (level ? 9 : grove ? 10 : 8))
            throw new IllegalArgumentException("area");
        var params = new JsonObject();
        position(params, args);
        params.addProperty("width", Integer.parseInt(args[4]));
        params.addProperty("length", Integer.parseInt(args[5]));
        if (level) {
            params.addProperty("height", Integer.parseInt(args[6]));
            params.addProperty("floor", Integer.parseInt(args[7]));
            if (args.length > 8) params.addProperty("filler", args[8]);
            return new AgentPlan("earthwork", params);
        }
        if (args[0].equals("resin")) {
            params.addProperty("mode", "resin");
            if (args.length > 6) params.addProperty("height", Integer.parseInt(args[6]));
            if (args.length > 7) params.addProperty("passes", Integer.parseInt(args[7]));
            return new AgentPlan("tend_field", params);
        }
        params.addProperty("mode", grove ? "trees" : "crops");
        if (args.length > 6) {
            String[] seed = args[6].split("@", 2);
            if (seed[0].isBlank()) throw new IllegalArgumentException("seed");
            params.addProperty("seed", seed[0]);
            if (seed.length > 1) params.addProperty("meta", Integer.parseInt(seed[1]));
        }
        if (args.length > 7) params.addProperty("passes", Integer.parseInt(args[7]));
        if (args.length > 8) params.addProperty("tool", args[8]);
        if (args.length > 9) params.addProperty("log", args[9]);
        return new AgentPlan("tend_field", params);
    }

    private static String rewards() {
        return RtsConfig.autoClaimBestRewards ? zhEn("主动领取最佳奖励已开启", "Auto-claim best rewards on")
                : zhEn("主动领取最佳奖励已关闭", "Auto-claim best rewards off");
    }

    private static String access() {
        return RtsConfig.fullAccess ? zhEn("完全授权已开启，建造和交任务无需确认", "Full access on. Build and submit quests automatically")
                : zhEn("完全授权已关闭，建造和交任务需确认", "Full access off. Confirm builds and quest submissions");
    }
}
