package com.gtnhrts.production.execution;

import com.gtnhrts.ai.GoalRunner;
import com.gtnhrts.api.ui.UiActionResult;
import com.gtnhrts.client.lifecycle.ClientWarmupManager;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.PinnedRecipeSpec;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.ProductionQueue;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 试产独立下单，只有回收数量和返还物都符合才开放余量按钮。 */
public final class TrialBatch {
    public record Result(ItemKey product, int delivered, int remaining, BlockPos3 position, long ticks,
                         long estimate, String message, boolean verified) {}

    private static TrialBatch last;
    private final int world = ClientWarmupManager.currentSessionGeneration();
    private final ItemKey product;
    private final int required, batch;
    private final String pin;
    private final BlockPos3 pos;
    private String order;
    private boolean continuing;
    private long start;
    private Map<ItemKey,Integer> before;
    private Result result;

    private TrialBatch(ProductionPlan.PlannedStage s, int required) {
        this.required = required;
        product = s.recipe.primaryOutput;
        batch = s.recipe.primaryOutputCount;
        pin = PinnedRecipeSpec.encodeMenuChoice(s.recipe,s);
        pos = s.station.pos;
    }

    private static TrialBatch current() {
        if (last != null && last.world != ClientWarmupManager.currentSessionGeneration()) last = null;
        return last;
    }

    public static Result receipt() {
        var trial = current();
        return trial == null ? null : trial.result;
    }

    static boolean active(String id) {
        var trial = current();
        return id != null && trial != null && id.equals(trial.order);
    }

    public static boolean eligible(ProductionPlan.PlannedStage s) {
        return s != null && s.station != null && s.recipe.isMachineRecipe() && s.recipe.outputChance == 10000
                && !s.recipe.hasChancedInputs() && !s.recipe.primaryOutput.isSmelteryFluid()
                && s.recipe.primaryOutputCount > 0 && s.recipe.primaryOutputCount <= ProductionQueue.QueueEntry.maxAllowedCount(s.recipe.primaryOutput);
    }

    public static UiActionResult start(ProductionPlan.PlannedStage stage, int total) {
        if (!eligible(stage) || total <= 0 || total > ProductionQueue.QueueEntry.maxAllowedCount(stage.recipe.primaryOutput))
            return UiActionResult.fail(zhEn("请选择固定产量的机器配方","Choose a deterministic machine recipe"));
        return new TrialBatch(stage,total).launch(false);
    }

    public static UiActionResult finish(Result receipt) {
        var t = current();
        if (t == null || t.result != receipt || receipt == null || !receipt.verified || receipt.remaining <= 0)
            return UiActionResult.fail(zhEn("请重新核对试产结果","Review the trial result again"));
        return t.launch(true);
    }

    private UiActionResult launch(boolean more) {
        var tasks = TaskManager.get();
        var mc = Minecraft.getMinecraft();
        if (mc == null || mc.thePlayer == null || mc.theWorld == null) return UiActionResult.notInWorld();
        if (GoalRunner.active() || tasks.terminalBusy() || tasks.hasRecoverableJob() || mc.thePlayer.inventory.getItemStack()!=null)
            return UiActionResult.fail(zhEn("请先收尾当前订单并清空光标","Finish pending work and clear your cursor"));
        // 取出产物、回收余液和存箱之间仍会受到温度伤害。首批和续单分别核对当前防护。
        if (!HotItemSafetyHelper.canCarryProduct(mc.thePlayer,product))
            return UiActionResult.fail(zhEn("请先穿戴与产物温度匹配的防护装备，再生产 ",
                    "Equip suitable thermal protection before producing ")+product.displayName);
        int quantity = more ? result.remaining : batch;
        var queue = ProductionQueue.get();
        int index = queue.addNewEntryWithPinnedRecipe(product,ItemKeyAdapter.toStack(product),quantity,pin);
        if (index < 0 || !tasks.startQueueEntry(index)) {
            if (index >= 0) queue.remove(index);
            return UiActionResult.fail(tasks.getLastNotice());
        }
        last = this;
        continuing = more;
        order = queue.getEntries().get(index).entryId;
        start = mc.theWorld.getTotalWorldTime();
        result = null;
        return UiActionResult.ok((more ? zhEn("开始生产余量 ","Producing remainder ") :
                zhEn("试产一批 ","Trial batch ")) + product.displayName + " × " + quantity);
    }

    static boolean verifyPlan(Minecraft mc, String id, ProductionPlan plan) {
        if (!active(id)) return true;
        if (!plan.success || plan.stages.isEmpty()) return false;
        var t = last;
        var stage = plan.stages.get(plan.stages.size()-1);
        if (!eligible(stage) || !stage.station.pos.equals(t.pos)
                || !PinnedRecipeSpec.sameSuccessfulRecipe(t.pin,PinnedRecipeSpec.encodeMenuChoice(stage.recipe,stage))
                || !stage.recipe.primaryOutput.equals(t.product)
                || !t.continuing && (plan.stages.size() != 1 || stage.batches != 1 || plan.targetCount != t.batch)) {
            t.stop(zhEn("工位或用料已变化，请先备齐这一批的直接原料","Check the station and prepare the direct inputs for a single batch"));
            return false;
        }
        t.before = StationRegistry.get().collectPlayerInventoryStock(mc.thePlayer);
        t.start = mc.theWorld.getTotalWorldTime();
        return true;
    }

    static int delivered(ProductionPlan.PlannedStage stage, ItemKey item, Map<ItemKey,Integer> before,
                         Map<ItemKey,Integer> after) {
        return Math.max(0,after.getOrDefault(item,0)-before.getOrDefault(item,0)
                +stage.consumedInputs.getOrDefault(item,0));
    }

    static Map<ItemKey,Integer> missing(ProductionPlan.PlannedStage stage, Map<ItemKey,Integer> before,
                                        Map<ItemKey,Integer> after) {
        var owed = new LinkedHashMap<ItemKey,Integer>();
        owed.put(stage.recipe.primaryOutput,stage.expectedOutputCount);
        for (var e : stage.actualExtraOutputs()) owed.merge(e.item,e.count,Integer::sum);
        owed.replaceAll((key,count) -> Math.max(0,count-delivered(stage,key,before,after)));
        owed.values().removeIf(n -> n <= 0);
        return owed;
    }

    static Result complete(Minecraft mc, String id, ProductionPlan plan) {
        if (!active(id)) return null;
        var t = last;
        t.order = null;
        if (t.continuing || t.before == null) return null;
        var after = StationRegistry.get().collectPlayerInventoryStock(mc.thePlayer);
        var stage = plan.stages.get(0);
        var missing = missing(stage,t.before,after);
        long ticks = mc.theWorld.getTotalWorldTime()-t.start;
        int received = delivered(stage,t.product,t.before,after);
        String message = missing.isEmpty() ? zhEn("产量和返还物已核对","Output and returns verified")
                : zhEn("未收齐 ","Still missing ") + String.join(", ",missing.entrySet().stream()
                        .map(e -> e.getKey().displayName+" × "+e.getValue()).toList());
        t.result = new Result(t.product,received,Math.max(0,t.required-received),t.pos,ticks,
                stage.estimatedDurationTicks(),message,missing.isEmpty());
        return t.result;
    }

    static void failed(String id, String reason) {
        if (active(id)) last.stop(reason);
    }

    private void stop(String reason) {
        order = null;
        result = new Result(product,0,0,pos,0,0,reason,false);
    }
}
