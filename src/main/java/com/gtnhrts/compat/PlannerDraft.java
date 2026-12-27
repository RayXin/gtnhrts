package com.gtnhrts.compat;

import codechicken.nei.recipe.IRecipeHandler;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import gregtech.api.GregTechAPI;
import gregtech.api.enums.GTValues;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEBasicMachineBronze;
import gregtech.api.recipe.RecipeMap;
import gregtech.api.util.GTRecipe;
import gregtech.nei.GTNEIDefaultHandler;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 使用本机 GT 配方生成独立的 Planner 图，不写入玩家的存档或当前编辑槽。 */
public final class PlannerDraft {
    private PlannerDraft() {}

    public record Stage(String map, String output, String input, int circuit, String tier) {
        public Stage {
            if (map.isBlank() || output.isBlank() || circuit < -1 || circuit > 24 || !Arrays.asList(GTValues.VN).contains(tier))
                throw new IllegalArgumentException(zhEn("请检查配方表、产物、电路和电压", "Check recipe map, output, circuit and voltage"));
        }
    }

    public static List<Stage> polyethylene() {
        return List.of(new Stage("gt.recipe.compressor", "IC2:itemCellEmpty@5", "IC2:itemCellEmpty@0", -1, "LV"),
                new Stage("gt.recipe.chemicalreactor", "fluid:molten.plastic", "IC2:itemCellEmpty@5", 1, "LV"));
    }

    private static boolean has(String key, ItemStack[] items, FluidStack[] fluids) {
        if (key.isEmpty()) return true;
        if (key.startsWith("fluid:")) {
            if (fluids != null) for (var fluid : fluids)
                if (fluid != null && fluid.getFluid() != null && key.substring(6).equals(fluid.getFluid().getName())) return true;
        } else if (items != null) {
            for (var item : items) if (item != null
                    && key.equals(ItemKeyAdapter.getCachedRegistryId(item.getItem()) + "@" + item.getItemDamage())) return true;
        }
        return false;
    }

    private static GTNEIDefaultHandler handler(Stage spec) {
        var map = RecipeMap.ALL_RECIPE_MAPS.get(spec.map);
        if (map == null) throw new IllegalArgumentException(zhEn("未找到配方表 ", "Unknown recipe map ") + spec.map);
        var max = GTValues.V[Arrays.asList(GTValues.VN).indexOf(spec.tier)];
        GTRecipe selected = null;
        for (var r : map.getAllRecipes()) {
            if (!r.mEnabled || r.mHidden || r.mEUt > max || !has(spec.output, r.mOutputs, r.mFluidOutputs)
                    || !has(spec.input, r.mInputs, r.mFluidInputs)
                    || spec.circuit >= 0 && !has("gregtech:gt.integrated_circuit@" + spec.circuit, r.mInputs, null)) continue;
            if (selected != null) throw new IllegalArgumentException(zhEn("配方不唯一，请限定原料或电路 ", "Specify the input or circuit for ") + spec.output);
            selected = r;
        }
        if (selected == null) throw new IllegalArgumentException(zhEn("未找到对应电压的配方 ", "No recipe at this voltage for ") + spec.output);
        var handler = new GTNEIDefaultHandler(map.getDefaultRecipeCategory());
        handler.arecipes.add(handler.new CachedDefaultRecipe(selected));
        return handler;
    }

    public static GtnhPlannerCompat.PlannerLineSnapshot create(String name, List<Stage> steps) throws ReflectiveOperationException {
        if (steps.isEmpty() || steps.size() > 64) throw new IllegalArgumentException("1..64");
        var graphType = Class.forName("com.gtnhplanner.data.flowchart.Graph");
        var nodeType = Class.forName("com.gtnhplanner.data.flowchart.Node");
        var edgeType = Class.forName("com.gtnhplanner.data.flowchart.Edge");
        var graph = graphType.getConstructor(String.class).newInstance(name);
        var constructor = nodeType.getConstructor(IRecipeHandler.class, int.class, int.class, int.class);
        List<Object> nodes = new ArrayList<>();
        for (Stage spec : steps) {
            Object node = constructor.newInstance(handler(spec), 0, nodes.size() * 200, 0);
            selectMachine(node, spec);
            graphType.getMethod("addNode", nodeType).invoke(graph, node);
            connect(graph, edgeType, nodes, node);
            nodes.add(node);
        }
        var machines = GtnhPlannerCompat.extractFromGraphViaCardModel(graph);
        if (machines.size() != steps.size()) throw new IllegalArgumentException(zhEn("Planner 未能解析全部机器", "Planner could not resolve all machines"));
        machines.sort(java.util.Comparator.comparingInt(m -> m.layoutX));
        return new GtnhPlannerCompat.PlannerLineSnapshot(-1, name, machines);
    }

    private static void selectMachine(Object node, Stage spec) throws ReflectiveOperationException {
        var card = Class.forName("com.gtnhplanner.ui.card.CardModel");
        var choices = (List<?>) card.getMethod("catalystsOf", node.getClass()).invoke(null, node);
        int tier = Arrays.asList(GTValues.VN).indexOf(spec.tier);
        for (var value : choices) {
            if (!(value instanceof ItemStack stack)
                    || !"gregtech:gt.blockmachines".equals(ItemKeyAdapter.getCachedRegistryId(stack.getItem()))) continue;
            int id = stack.getItemDamage();
            if (id <= 0 || id >= GregTechAPI.METATILEENTITIES.length
                    || !(GregTechAPI.METATILEENTITIES[id] instanceof MTEBasicMachine machine)
                    || machine instanceof MTEBasicMachineBronze || machine.mTier != tier
                    || machine.getRecipeMap() != RecipeMap.ALL_RECIPE_MAPS.get(spec.map)) continue;
            Class.forName("com.gtnhplanner.ui.card.CardDefaults")
                    .getMethod("useMachine", node.getClass(), ItemStack.class, boolean.class).invoke(null, node, stack, true);
            return;
        }
        throw new IllegalArgumentException(zhEn("Planner 找不到对应电压的单方块机器 ", "No matching single-block machine in Planner ")
                + spec.tier + " " + spec.map);
    }

    private static void connect(Object graph, Class<?> edge, List<Object> nodes, Object target) throws ReflectiveOperationException {
        var type = target.getClass();
        var inputs = (List<?>) type.getField("inputs").get(target);
        nextInput: for (int i = 0; i < inputs.size(); i++) {
            var input = inputs.get(i);
            var key = input.getClass().getMethod("key").invoke(input);
            if (key == null || key.toString().isBlank()) continue;
            for (int j = nodes.size() - 1; j >= 0; j--) {
                var source = nodes.get(j);
                var outputs = (List<?>) type.getField("outputs").get(source);
                for (int k = 0; k < outputs.size(); k++) {
                    var output = outputs.get(k);
                    if (!key.equals(output.getClass().getMethod("key").invoke(output))) continue;
                    var id = type.getField("id");
                    var wire = edge.getConstructor(UUID.class, UUID.class, UUID.class, int.class, int.class)
                            .newInstance(UUID.randomUUID(), id.get(source), id.get(target), k, i);
                    graph.getClass().getMethod("addEdge", edge).invoke(graph, wire);
                    continue nextInput;
                }
            }
        }
    }
}
