package com.gtnhrts.ai;

import com.google.gson.*;
import com.gtnhrts.FailureLog;
import com.gtnhrts.RtsConfig;
import com.gtnhrts.api.ui.UiActionResult;
import com.gtnhrts.production.recipe.*;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;

import java.util.*;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.LiveQuestBook.*;

final class WorkshopTools {
    private WorkshopTools() {}

    private static final Gson JSON = new GsonBuilder()
            .registerTypeAdapter(ItemKey.class, (JsonSerializer<ItemKey>)(k,t,c) -> {
                var out = stockItem(k,0);
                out.remove("count");
                return out;
            })
            .registerTypeAdapter(UUID.class,(JsonSerializer<UUID>)(id,t,c) -> new JsonPrimitive(number(id)))
            .create();

    static JsonObject row(Object... columns) {
        var result = new JsonObject();
        add(result,columns);
        return result;
    }

    static void add(JsonObject result,Object... columns) {
        for (int i=0; i<columns.length; i+=2)
            result.add((String)columns[i],JSON.toJsonTree(columns[i+1]));
    }

    static String ok(Object... columns) {
        var obj = row(columns);
        obj.addProperty("ok",true);
        return obj.toString();
    }

    static String started(UiActionResult result) {
        return result.ok ? ok("started",true,"notice",result.message) : errJson(result.message);
    }

    static List<JsonObject> items(Map<ItemKey,Integer> amounts) {
        return amounts.entrySet().stream().map(e -> stockItem(e.getKey(),e.getValue())).toList();
    }

    static ItemKey key(JsonObject a) {
        String id = a.get("registryId").getAsString();
        int meta = getInt(a,"meta",0);
        var k = resolveExactRegistryKey(id,meta);
        if (k==null || k.meta==ItemKey.WILDCARD_META) throw new IllegalArgumentException("物品 "+id+"@"+meta);
        return k;
    }

    static List<JsonObject> array(JsonObject a,String field) {
        var list = new ArrayList<JsonObject>();
        if (a.has(field)) for (var e : a.getAsJsonArray(field)) list.add(e.getAsJsonObject());
        return list;
    }

    static String page(JsonObject args,List<?> rows) {
        return page(args,rows,new JsonObject());
    }

    static String page(JsonObject args,List<?> rows,JsonObject metadata) {
        int offset = getInt(args,"offset",0);
        int end = Math.min(rows.size(),offset+getInt(args,"limit",16));
        metadata.addProperty("ok",true);
        metadata.addProperty("total",rows.size());
        metadata.add("rows",JSON.toJsonTree(rows.subList(Math.min(offset,end),end)));
        if (end<rows.size()) metadata.addProperty("nextOffset",end);
        return metadata.toString();
    }

    static String execute(Minecraft mc, String name, JsonObject a) {
        return switch (name) {
            case "crop_survey","bee_survey","research_status","aspect_sources" -> FieldTools.survey(mc,name,a);
            case "map_area" -> SiteMap.read(mc,a);
            case "check_light" -> LightSurvey.read(mc,a);
            case "store_output" -> Harness.store(mc,a);
            case "food_status" -> TasteGoal.status(mc,a);
            case "taste_food" -> {
                var area=a.getAsJsonObject("field");
                var field=area==null?null:new com.gtnhrts.features.survival.WorkArea(AgentPlan.position(area.getAsJsonObject("pos")),
                        getInt(area,"width",1),1,getInt(area,"length",1));
                if (field!=null && field.origin().distSq(com.gtnhrts.navigation.control.InputOverrideHandler.getPlayerFeet(mc.thePlayer))>64*64)
                    throw new IllegalArgumentException("field");
                var goal=new TasteGoal(getInt(a,"count",8),getBool(a,"cook",true),getString(a,"query",""),field,getInt(a,"fuelSlot",-1));
                yield GoalRunner.begin(mc,List.of(goal),"检查尝鲜记录") ? ok("started",true) : errJson("请先结束当前任务");
            }
            case "break_block","place_block","use_block","hold_item","transfer","observe","move_stack","approach","collect_drops","kitchen","oven_cook" -> SceneTools.execute(mc,name,a);
            case "quest_chapters","quest_read","quest_search" -> search(mc,name,a);
            case "quest_workshop", "start_quest_route" -> quests(mc,a,name.equals("start_quest_route"));
            case "reward_policy" -> {
                RtsConfig.autoClaimBestRewards = a.get("enabled").getAsBoolean();
                RtsConfig.save();
                yield ok("autoClaimBestRewards",RtsConfig.autoClaimBestRewards);
            }
            case "material_check", "reserve_material", "reserve_quest" -> materials(mc,name,a);
            case "logistics","recovery_check","gather_to_stock" -> LogisticsTools.execute(mc,name,a);
            case "stock_watch","set_stock_watch" -> StockWatch.execute(mc,name,a);
            case "activity_log" -> ok("events",FailureLog.recent(getInt(a,"limit",16)));
            case "probe_controller","machine_status","steam_ore","planner_requirements","machine_list","machine_visit","collect_output","machine_diff","configure_machines" ->
                    MachineTools.execute(mc,name,a);
            case "recipe_browser","chemistry","process_balance" -> ProcessTools.execute(mc,name,a);
            case "ae_scan","ae_terminal","pattern_draft","pattern_stage","pattern_encode","pattern_complete" ->
                    AeTools.execute(mc,name,a);
            case "ae_stock","ae_review","ae_delivery","ae_submit" -> AeOrders.execute(mc,name,a);
            case "ae_quote","open_device" -> Harness.call(mc,row("id",UUID.randomUUID().toString(),"name",name,"arguments",a));
            case "close_device" -> DeviceWindow.close(mc,a);
            case "pack_box","warehouse_plan","organize_boxes","inspect_boxes" -> StorageTools.execute(mc,name,a);
            case "survey_site","route_line","show_markers","preview_layout","machine_shape","connect_line","line_inspection","check_structure","check_chunks" ->
                    SiteTools.execute(mc,name,a);
            default -> OrderTools.execute(name,a);
        };
    }

    private static UUID task(LiveQuestBook book,String raw) {
        UUID target;
        try { target = id(raw.trim().replaceFirst("^#","")); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("任务编号 "+raw); }
        if (book.find(target)==null) throw new IllegalArgumentException("任务编号 "+raw);
        return target;
    }

    private static String search(Minecraft mc,String name,JsonObject a) {
        var book = new LiveQuestBook(mc);
        var q = getString(a,"query","").trim().toLowerCase(Locale.ROOT);
        if (name.equals("quest_chapters"))
            return page(a,book.chapters().stream().filter(c -> c.title().toLowerCase(Locale.ROOT).contains(q))
                    .map(c -> row("chapter",c.title(),"done",c.done(),"total",c.ids().size())).toList());
        if (name.equals("quest_read")) {
            var id=task(book,a.get("quest").getAsString());
            var stock=WorkshopStock.current(mc);
            var d=book.detail(id,stock.available());
            return ok("quest",d.quest(),"ready",d.ready(),"claimed",d.claimed(),"alternative",d.alternative(),
                    "prerequisites",d.prerequisites(),"visits",book.visits(id),"rewards",book.rewards(id),
                    "needs",d.requirements().stream().map(r -> {
                        var need=row("task",r,"missing",r.missing());
                        if (r.key()!=null && r.key().registryId.contains("#fluid=")) {
                            var fluid=ItemKeyAdapter.getContainedFluid(ItemKeyAdapter.toStack(r.key()));
                            if (fluid!=null && fluid.getFluid()!=null && fluid.amount>0)
                                need.add("contents",row("registryId","fluid:"+fluid.getFluid().getName(),"eachMb",fluid.amount,
                                        "missingMb",(long)r.missing()*fluid.amount));
                        }
                        return need;
                    }).toList(),
                    "autoClaimBestRewards",RtsConfig.autoClaimBestRewards);
        }
        boolean ready=getBool(a,"ready",false),unclaimed=getBool(a,"unclaimed",false);
        boolean pending = ready || getBool(a,"unfinished",false);
        String chapter=getString(a,"chapter","").toLowerCase(Locale.ROOT);
        var entries=chapter.isEmpty()?book.entries().stream():book.chapters().stream()
                .filter(c -> c.title().toLowerCase(Locale.ROOT).contains(chapter))
                .flatMap(c -> c.ids().stream()).distinct().map(book::find);
        var results = entries.filter(e -> (!pending || !e.complete()) && e.matches(q)
                && (!ready || book.ready(e.id())) && (!unclaimed || book.unclaimed(e.id()))).toList();
        int offset = getInt(a,"offset",0), limit = getInt(a,"limit",16);
        var rows = results.stream().skip(offset).limit(limit).map(e -> row("id",e.id(),"title",e.title(),
                "done",e.complete(),"ready",book.ready(e.id()),"unclaimed",book.unclaimed(e.id()),"link",BrowserRecipes.quest(e.id()))).toList();
        return ok("completed",book.completed(),"bookSize",book.size(),"autoClaimBestRewards",RtsConfig.autoClaimBestRewards,
                "matches",results.size(),"rows",rows,"nextOffset",offset+limit<results.size()?offset+limit:null);
    }

    private static String quests(Minecraft mc,JsonObject a,boolean start) {
        var book = new LiveQuestBook(mc);
        var targets = new LinkedHashSet<UUID>();
        for (var v : a.getAsJsonArray("targets")) targets.add(task(book,v.getAsString()));
        var choices = new LinkedHashMap<UUID,UUID>();
        var groups = new LinkedHashMap<UUID,Integer>();
        var live = WorkshopStock.current(mc);
        for (var branch : array(a,"branches")) {
            var q = task(book,branch.get("quest").getAsString());
            var via = task(book,branch.get("via").getAsString());
            if (!book.detail(q,live.available()).prerequisites().contains(via) || choices.put(q,via)!=null)
                return errJson("请从该任务实际前置中选择一条路线");
        }
        for (var option : array(a,"groups")) {
            var q = task(book,option.get("quest").getAsString());
            int group = option.get("group").getAsInt();
            var detail = book.detail(q,live.available());
            if (!detail.alternative() || detail.requirements().stream().noneMatch(r -> r.group()==group) || groups.put(q,group)!=null)
                return errJson("该任务没有对应的备选材料组");
        }
        var path = book.route(targets,choices);
        if (start) return started(book.start(mc,targets,choices,groups));
        int offset = getInt(a,"offset",0), limit = getInt(a,"limit",16);
        var tasks = new ArrayList<JsonObject>();
        var needs = new ArrayList<Requirement>();
        var branches = new ArrayList<JsonObject>();
        int index = 0;
        for (var node : path.steps()) {
            var d = book.detail(node.id(),live.available());
            int group = preferred(d,groups);
            var requirements = required(d,group);
            needs.addAll(requirements);
            if (index++<offset || tasks.size()>=limit) continue;
            if (node.gate()==QuestRoute.Gate.ANY) for (var via : node.requires()) {
                var pinned = new LinkedHashMap<>(choices);
                pinned.put(node.id(),via);
                var option = book.route(targets,pinned);
                branches.add(row("quest",node.id(),"via",via,"title",book.find(via).title(),
                        "selected",via.equals(path.branches().get(node.id())),"cost",book.cost(option,groups,live.available())));
            }
            tasks.add(row("id",node.id(),"title",d.quest().title(),"ready",d.ready(),"automatic",node.automatic(),
                    "group",group,"alternatives",d.alternative()?d.requirements():null,"prerequisites",d.prerequisites(),
                    "needs",requirements.stream().map(r -> row("task",r,"stock",live.amounts(r::matches),"missing",r.missing())).toList()));
        }
        var orders = new ArrayList<JsonObject>();
        var collect = new ArrayList<JsonObject>();
        var craftOnly = WorkshopPlan.requests(needs.stream().filter(r -> r.kind()==LiveQuestBook.Kind.CRAFT).toList(),live.running());
        WorkshopPlan.requests(needs,live.running()).forEach((item,n) -> {
            int pickup = Math.min(n-craftOnly.getOrDefault(item,0),live.amounts(item::matches).output());
            if (pickup>0) collect.add(stockItem(item,pickup));
            if (n>pickup) orders.add(stockItem(item,n-pickup));
        });
        return ok("targets",targets,"cost",book.cost(path,groups,live.available()),"blocked",path.blocked(),
                "next",QuestWorkshop.first(mc,path,Set.of()),"branches",branches,"tasks",tasks,"collectFirst",collect,"estimatedOrders",orders,
                "nextOffset",offset+limit<path.steps().size()?offset+limit:null,"autoClaimBestRewards",RtsConfig.autoClaimBestRewards);
    }

    private static String materials(Minecraft mc,String name,JsonObject a) {
        var protection = MaterialReserves.get();
        if (name.equals("reserve_material") && !protection.lock(key(a),a.get("count").getAsInt()))
            return errJson("本世界的材料保护未保存");
        if (name.equals("reserve_quest")) {
            var book = new LiveQuestBook(mc);
            var id = task(book,a.get("quest").getAsString());
            int group = getInt(a,"group",-1);
            boolean enabled = a.get("enabled").getAsBoolean();
            if (group>=0 && book.detail(id,mc).requirements().stream().noneMatch(r -> r.group()==group))
                return errJson("未找到这组材料");
            if (id.equals(new UUID(0,496)) && !protection.protectOres(enabled)) return errJson("原矿保护未保存");
            protection.watch(id,group,enabled);
        }
        var stock = WorkshopStock.current(mc);
        var usable = StationRegistry.get().planningStock(mc);
        var rows = new ArrayList<JsonObject>();
        var requested=name.equals("reserve_material")?List.of(a):array(a,"items");
        for (var entry : requested) {
            var item = key(entry);
            rows.add(row("item",item,"goods",BrowserRecipes.get().goods(item),"counts",stock.amounts(item::matches),
                    "reserved",protection.fixed().getOrDefault(item,0),
                    "usable",WorkshopStock.count(usable,item::matches)));
        }
        if (!requested.isEmpty()) return ok("materials",rows);
        return ok("materials",rows,"reserved",items(protection.fixed()),"questNeeds",protection.pending(mc),
                "rawOresProtected",protection.protectsOres());
    }
}
