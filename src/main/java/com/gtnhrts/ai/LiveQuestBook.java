package com.gtnhrts.ai;

import betterquesting.api.api.QuestingAPI;
import betterquesting.api.enums.EnumLogic;
import betterquesting.api.properties.NativeProps;
import betterquesting.api.questing.IQuest;
import betterquesting.api2.utils.QuestTranslation;
import betterquesting.questing.QuestDatabase;
import betterquesting.questing.QuestLineDatabase;
import bq_standard.rewards.RewardChoice;
import bq_standard.rewards.RewardItem;
import bq_standard.rewards.RewardXP;
import bq_standard.tasks.ITaskItemInput;
import bq_standard.tasks.TaskCheckbox;
import bq_standard.tasks.TaskCrafting;
import bq_standard.tasks.TaskFluid;
import bq_standard.tasks.TaskHunt;
import bq_standard.tasks.TaskLocation;
import bq_standard.tasks.TaskRetrieval;
import com.gtnhrts.api.ui.UiActionResult;
import com.gtnhrts.production.recipe.InGameRecipeSource;
import com.gtnhrts.production.recipe.RecipeStep;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.util.EnumChatFormatting;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 所有进度都由 BetterQuesting 客户端副本提供。读取只在客户端线程进行。 */
public final class LiveQuestBook {
    public record Entry(UUID id, String title, String original, boolean complete) {
        public boolean matches(String query) {
            return query.isBlank() || number(id).equals(query.replace("#", ""))
                    || title.toLowerCase(Locale.ROOT).contains(query)
                    || original.toLowerCase(Locale.ROOT).contains(query) || id.toString().equalsIgnoreCase(query);
        }
    }
    public record Chapter(String title, int done, List<UUID> ids) {}
    public enum Kind { DETECT, SUBMIT, CRAFT, OTHER }

    public record Requirement(int group, String action, String description, ItemKey key, int amount,
                              int progress, int stock, boolean done, boolean optional, boolean oneOf,
                              Kind kind, String ore) {
        public boolean matches(ItemKey item) {
            return key != null && (item.matches(key) || ore != null && !ore.isEmpty() && item.hasOreTag(ore));
        }
        public int desired() {
            if (done || kind == Kind.OTHER) return 0;
            return kind == Kind.DETECT ? amount : Math.max(0,amount-progress);
        }
        public int missing() {
            return Math.max(0,desired()-(kind == Kind.CRAFT ? 0 : stock));
        }
    }
    public record Detail(Entry quest, boolean ready, boolean claimed, boolean alternative,
                         List<Requirement> requirements, List<UUID> prerequisites) {}

    private final UUID user;

    public LiveQuestBook(Minecraft mc) {
        user = QuestingAPI.getQuestingUUID(mc.thePlayer);
    }

    public static String number(UUID id) {
        return id.getMostSignificantBits() == 0 && id.getLeastSignificantBits() >= 0
                ? Long.toString(id.getLeastSignificantBits()) : id.toString();
    }

    public static UUID id(String id) {
        return id.matches("[0-9]+") ? new UUID(0, Long.parseLong(id)) : UUID.fromString(id);
    }

    static String title(UUID id, IQuest quest) {
        return EnumChatFormatting.getTextWithoutFormattingCodes(QuestTranslation.translateQuestName(id, quest));
    }

    public Entry find(UUID id) {
        var quest = QuestDatabase.INSTANCE.get(id);
        if (quest == null) return null;
        return new Entry(id, title(id, quest),
                EnumChatFormatting.getTextWithoutFormattingCodes(quest.getProperty(NativeProps.NAME)),
                quest.isComplete(user));
    }

    boolean ready(UUID id) { return QuestDatabase.INSTANCE.get(id).isUnlocked(user); }

    boolean unclaimed(UUID id) {
        var q=QuestDatabase.INSTANCE.get(id);
        return q.isComplete(user) && !q.hasClaimed(user) && !q.getRewards().getEntries().isEmpty();
    }

    record Reward(int group,String type,List<RecipeStep.ItemAmount> items,int xp) {}

    List<Reward> rewards(UUID id) {
        var rows=new ArrayList<Reward>();
        for (var e:QuestDatabase.INSTANCE.get(id).getRewards().getEntries()) {
            var value=e.getValue();
            if (value instanceof RewardXP xp) {
                rows.add(new Reward(e.getID(),"xp",List.of(),xp.amount));
                continue;
            }
            var items=new ArrayList<RecipeStep.ItemAmount>();
            String type=value.getClass().getSimpleName();
            var stacks=value instanceof RewardChoice c?c.choices:value instanceof RewardItem i?i.items:null;
            if (stacks!=null) {
                type=value instanceof RewardChoice?"choice":"fixed";
                for (var stack:stacks) {
                    var key=ItemKeyAdapter.fromStack(stack.getBaseStack());
                    if (key!=null) items.add(new RecipeStep.ItemAmount(key,stack.stackSize));
                }
            }
            rows.add(new Reward(e.getID(),type,items,0));
        }
        return rows;
    }

    record Visit(int group,int dimension,int x,int y,int z,int range,String structure,int biome,boolean invert,boolean taxiCab) {}

    List<Visit> visits(UUID id) {
        var visits=new ArrayList<Visit>();
        for (var e:QuestDatabase.INSTANCE.get(id).getTasks().getEntries())
            if (e.getValue() instanceof TaskLocation t && !t.hideInfo && !t.ignored(user) && !t.isComplete(user))
                visits.add(new Visit(e.getID(),t.dim,t.x,t.y,t.z,t.range,t.structure,t.biome,t.invert,t.taxiCab));
        return visits;
    }

    public int completed() {
        return (int) QuestDatabase.INSTANCE.values().stream().filter(q -> q.isComplete(user)).count();
    }

    public int size() { return QuestDatabase.INSTANCE.size(); }

    public List<Entry> entries() {
        return QuestDatabase.INSTANCE.keySet().stream().sorted().map(this::find).toList();
    }

    public List<Chapter> chapters() {
        var chapters = new ArrayList<Chapter>();
        for (var entry : QuestLineDatabase.INSTANCE.getOrderedEntries()) {
            var quests = entry.getValue().keySet().stream().filter(QuestDatabase.INSTANCE::containsKey).sorted().toList();
            int done = (int) quests.stream().filter(id -> QuestDatabase.INSTANCE.get(id).isComplete(user)).count();
            chapters.add(new Chapter(EnumChatFormatting.getTextWithoutFormattingCodes(
                    QuestTranslation.translateQuestLineName(entry)), done, quests));
        }
        return chapters;
    }

    public QuestRoute route(Collection<UUID> targets, Map<UUID, UUID> choices) {
        return route(targets, choices, user);
    }

    static QuestRoute route(Collection<UUID> targets, Map<UUID, UUID> choices, UUID user) {
        return QuestRoute.plan(targets, choices, id -> {
            var quest = QuestDatabase.INSTANCE.get(id);
            if (quest == null) return null;
            var logic = quest.getProperty(NativeProps.LOGIC_QUEST);
            var gate = logic == EnumLogic.AND ? QuestRoute.Gate.ALL :
                    logic == EnumLogic.OR ? QuestRoute.Gate.ANY : QuestRoute.Gate.MANUAL;
            boolean done = quest.isComplete(user);
            boolean ready = !done && quest.isUnlocked(user);
            return new QuestRoute.Node(id, quest.getRequirements().stream().sorted().toList(), gate, done, ready,
                    ready && TechnologyGoal.supported(quest, user));
        });
    }

    public Detail detail(UUID id, Map<ItemKey, Integer> stock) {
        var quest = QuestDatabase.INSTANCE.get(id);
        if (quest == null) return null;
        List<Requirement> parts = new ArrayList<>();
        for (var entry : quest.getTasks().getEntries()) {
            var task = entry.getValue();
            int group = entry.getID();
            boolean done = task.isComplete(user), optional = task.ignored(user);
            if (task instanceof ITaskItemInput items) {
                var retrieval = task instanceof TaskRetrieval r ? r : null;
                boolean craft = task instanceof TaskCrafting;
                var counts = craft ? ((TaskCrafting) task).getUsersProgress(user)
                        : retrieval != null ? retrieval.getUsersProgress(user) : null;
                String action = craft ? zhEn("制作", "Craft") : retrieval != null && retrieval.consume
                        ? zhEn("交付消耗", "Submit") : zhEn("检测", "Detect");
                int i = 0;
                for (var req : items.getItemInputs()) {
                    var stack = req.getBaseStack();
                    var key = ItemKeyAdapter.fromStack(stack);
                    int progress = counts != null && i < counts.length ? counts[i] : 0;
                    int have = key == null ? 0 : new GoalRunner.Need(key, req.getOreDict(), req.stackSize, craft).count(stock);
                    parts.add(new Requirement(group, action, key == null ? req.getOreDict() : key.displayName,
                            key, req.stackSize, progress, have, done || progress >= req.stackSize, optional,
                            retrieval != null && retrieval.requireOnlyOneItem,
                            craft ? Kind.CRAFT : retrieval != null && retrieval.consume ? Kind.SUBMIT : Kind.DETECT,
                            req.getOreDict()));
                    i++;
                }
            } else if (task instanceof TaskFluid fluid) {
                var counts = fluid.getUsersProgress(user);
                for (int i = 0; i < fluid.requiredFluids.size(); i++) {
                    var f = fluid.requiredFluids.get(i);
                    if (f == null || f.getFluid() == null) continue;
                    var key = ItemKey.fluid(f.getFluid().getName(), f.getLocalizedName());
                    int progress = counts != null && i < counts.length ? counts[i] : 0;
                    parts.add(new Requirement(group, fluid.consume ? zhEn("提交流体", "Submit fluid") : zhEn("检测流体", "Detect fluid"),
                            key.displayName, key, f.amount, progress, stock.getOrDefault(key, 0),
                            done || progress >= f.amount, optional, false, fluid.consume ? Kind.SUBMIT : Kind.DETECT, ""));
                }
            } else if (task instanceof TaskHunt hunt) {
                var progress=hunt.getUsersProgress(user);
                parts.add(new Requirement(group,zhEn("击杀","Hunt"),hunt.idName,null,hunt.required,
                        progress==null?0:progress,0,done,optional,false,Kind.OTHER,""));
            } else {
                String name = task instanceof TaskCheckbox ? zhEn("勾选确认", "Check box")
                        : task instanceof TaskLocation location ? (location.hideInfo ? zhEn("到访目标", "Visit target") : zhEn("到访维度 ", "Visit dimension ") + location.dim)
                        : QuestTranslation.translate(task.getUnlocalisedName());
                parts.add(new Requirement(group, name, "", null, 0, 0, 0, done, optional, false, Kind.OTHER, ""));
            }
        }
        parts.sort(Comparator.comparing(Requirement::optional));
        return new Detail(find(id), quest.isUnlocked(user), quest.isComplete(user) && quest.hasClaimed(user),
                quest.getProperty(NativeProps.LOGIC_TASK) == EnumLogic.OR, parts,
                quest.getRequirements().stream().sorted().toList());
    }

    public Detail detail(UUID id, Minecraft mc) {
        return detail(id, StationRegistry.get().collectAvailableStock(mc.thePlayer));
    }

    public record RouteCost(int quests, int missing, List<String> machines, List<Integer> dimensions) {}

    public RouteCost cost(QuestRoute path, Map<UUID,Integer> selectedGroups, Map<ItemKey,Integer> stock) {
        var machines = new java.util.LinkedHashSet<String>();
        var dimensions = new java.util.TreeSet<Integer>();
        var source = InGameRecipeSource.get();
        int missing = 0;
        for (var node : path.steps()) {
            var quest = QuestDatabase.INSTANCE.get(node.id());
            if (quest == null) continue;
            for (var task : quest.getTasks().getEntries()) {
                if (task.getValue() instanceof TaskLocation place && !place.hideInfo && !place.ignored(user)
                        && !place.isComplete(user)) dimensions.add(place.dim);
            }
            var d = detail(node.id(),stock);
            int group = preferred(d,selectedGroups);
            for (var r : required(d,group)) {
                if (r.missing() <= 0 || r.key == null) continue;
                missing++;
                if (source.isIndexed()) {
                    var options = source.enabledProductionRecipes(r.key);
                    if (!options.isEmpty() && options.stream().allMatch(step -> step.isMachineRecipe() && step.machineId.equals(options.get(0).machineId)))
                        machines.add(options.get(0).machineId);
                }
            }
        }
        return new RouteCost(path.steps().size(),missing,List.copyOf(machines),List.copyOf(dimensions));
    }

    public static List<Requirement> required(Detail d, int group) {
        var result = new ArrayList<Requirement>();
        var singles = new java.util.LinkedHashMap<Integer,Requirement>();
        for (var r : d.requirements) {
            if (r.optional || d.alternative && r.group != group) continue;
            if (r.oneOf) singles.merge(r.group,r,(a,b) -> a.missing() <= b.missing() ? a : b);
            else result.add(r);
        }
        result.addAll(singles.values());
        return result;
    }

    public static int preferred(Detail d, Map<UUID,Integer> groups) {
        if (!d.alternative) return -1;
        var options = d.requirements.stream().filter(r -> !r.optional).map(Requirement::group).distinct().toList();
        var forced = groups.get(d.quest.id());
        if (forced != null && options.contains(forced)) return forced;
        return options.stream().min(Comparator.comparingLong(id -> {
            long gap = 0;
            for (var r : required(d,id)) gap += r.missing();
            return gap;
        })).orElse(-1);
    }

    public boolean manualVisit(UUID id, int dimension) {
        var q = QuestDatabase.INSTANCE.get(id);
        return q != null && q.getTasks().getEntries().stream().anyMatch(e -> e.getValue() instanceof TaskLocation t
                && !t.isComplete(user) && !t.ignored(user) && t.dim != dimension);
    }

    public UiActionResult start(Minecraft mc, Collection<UUID> targets, Map<UUID, UUID> choices,
                                Map<UUID,Integer> groups) {
        var goals = new ArrayList<GoalRunner.Goal>();
        for (var id : targets) {
            var quest = find(id);
            if (quest == null) return UiActionResult.fail(zhEn("任务书已改变，请重新选择", "The quest book changed. Choose again."));
            if (!quest.complete) goals.add(new TechnologyGoal(id, null, 100, true, choices, groups));
        }
        if (goals.isEmpty()) return UiActionResult.fail(zhEn("所选任务已经完成", "Selected quests already complete"));
        var label = zhEn("按任务书推进", "Following the quest book");
        return GoalRunner.begin(mc, goals, label) ? UiActionResult.ok(label)
                : UiActionResult.fail(zhEn("请先结束当前操作并清空光标", "Finish the current task and clear the cursor first"));
    }
}
