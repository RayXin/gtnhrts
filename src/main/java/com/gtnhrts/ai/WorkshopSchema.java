package com.gtnhrts.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 本地助手按需发现工具，避免把整个工坊目录塞进每次游戏内聊天。 */
final class WorkshopSchema {
    private static final Set<String> READ = Set.of("mining_status","bee_survey","crop_survey","research_status","aspect_sources","map_area","check_light","kitchen","food_status","observe", "get_status", "get_stock", "inspect_storage", "search_items",
            "get_held_item", "get_inventory_items", "get_hotbar_items", "get_patterns", "get_recipe_sources",
            "diagnose_recipe", "get_failure_log", "get_craft_queue", "get_task_info", "take_screenshot",
            "scan_stations", "plan_craft", "list_production_lines", "crops_preview_mutation", "oresim_find_veins",
            "oresim_find_oil", "quest_status", "quest_route", "quest_chapters","quest_read","quest_search", "quest_workshop", "material_check",
            "live_recipes", "recipe_browser", "workshop_plan", "workshop_result", "trial_receipt", "steam_ore", "machine_status", "machine_list", "planner_requirements", "machine_diff",
            "chemistry", "process_balance", "activity_log", "ae_scan", "ae_terminal", "ae_stock", "ae_review", "ae_delivery", "pattern_draft", "logistics", "recovery_check", "stock_watch", "warehouse_plan", "survey_site", "route_line", "machine_shape", "line_inspection", "check_structure", "check_chunks");
    private static final Map<String,JsonObject> TOOLS = new LinkedHashMap<>();
    private static final JsonObject POSITION = object(num("x","",-30000000,30000000),num("y","",0,255),
            num("z","",-30000000,30000000),str("ref","本次观察的方块引用，与 x、y、z 二选一"));

    static boolean contains(String name) { return TOOLS.containsKey(name); }
    static boolean query(String name) { return READ.contains(name); }
    static void append(JsonArray tools) { TOOLS.values().forEach(tools::add); }

    private record Field(String name, JsonObject schema, boolean required) {}

    private static JsonObject type(String name, String description) {
        var schema = new JsonObject();
        schema.addProperty("type",name);
        if (!description.isEmpty()) schema.addProperty("description",description);
        return schema;
    }

    private static Field field(String name,JsonObject schema) {
        return new Field(name.replace("!",""),schema,name.endsWith("!"));
    }

    private static Field str(String name,String desc) { return field(name,type("string",desc)); }
    private static Field flag(String name,String desc) { return field(name,type("boolean",desc)); }
    private static Field num(String name,String desc,int min,int max) {
        var p = type("integer",desc);
        p.addProperty("minimum",min);
        p.addProperty("maximum",max);
        return field(name,p);
    }

    private static JsonObject object(Field... fields) {
        var result = type("object","");
        var required = new JsonArray();
        var props = new JsonObject();
        for (var f : fields) {
            props.add(f.name,f.schema);
            if (f.required) required.add(new JsonPrimitive(f.name));
        }
        result.add("properties",props);
        result.addProperty("additionalProperties",false);
        if (required.size()>0) result.add("required",required);
        return result;
    }

    private static Field list(String name,String desc,int max,JsonObject items) {
        var array = type("array",desc);
        array.add("items",items);
        array.addProperty("minItems",1);
        array.addProperty("maxItems",max);
        return field(name,array);
    }

    private static void tool(String name,String description,Field... fields) {
        var def = AiToolSchema.fnTool(name,description,new JsonObject());
        def.getAsJsonObject("function").add("parameters",object(fields));
        TOOLS.put(name,def);
    }

    static {
        var id = str("registryId!","物品注册名");
        var meta = num("meta","物品损伤值，默认 0",0,32767);
        var amount = num("count!","目标件数",1,1000000);
        var offset = num("offset","从第几条开始，默认 0",0,1000000);
        var limit = num("limit","返回条数，默认 16",1,64);
        var pos = POSITION;
        pos.addProperty("description","{x,y,z} 或 {ref}。引用来自 observe、machine_list 或 map_area。");
        var nearby = field("pos",pos);
        tool("open_device","靠近并打开指定的 ME 终端、蜂箱或神秘研究台，返回 openedBy。",nearby,str("face","同一格有多个终端时指定所在面"));
        tool("close_device","关闭本次主动打开、玩家未接手的设备窗口。",str("openedBy!","open_device 的任务号"));
        tool("map_area","读取地形、楼层或剖面。点为空气，问号为未加载。坐标从左上角沿列和行递增。",nearby,
                str("plane","xz、xy、zy 或 surface（地表高度）"),num("radius","半径，默认 6",1,32),
                flag("detail","列出带方块实体的设备和引用"),offset,limit);
        tool("check_light","批量读取脚部所在格的方块光 blockLight 和原始天空光 skyLight（0–15），不移动、不加载区块。每个坐标距玩家最多 96 格。未加载的行标为 loaded=false。",
                list("points","按顺序测量指定位置，最多 512 格。与 pos、radius 互斥",512,pos),
                nearby,num("radius","以 pos 或玩家脚部为中心的水平正方形半径，默认 0",0,10),
                num("minBlock","低于此方块光计入 below，默认 8，不计天空光",0,15),
                flag("darkOnly","仅列出低于阈值和未加载的格子，汇总仍覆盖全部坐标"));
        var scan=num("radius","扫描半径，默认 12",1,32);
        var filter=str("query","按名称、编号或条件过滤");
        tool("crop_survey","当前 CropsNH 育种、已登记农田、附近作物、种子、杂交与土壤。",str("view","status、zones、plots、seeds、crops、mutations"),flag("detail","作物架的土壤、耕地湿度和光照"),scan,filter,offset,limit);
        tool("bee_survey","当前育种、附近蜂箱、持有的蜜蜂、蜂种与突变条件。",str("view","status、apiaries、housing（已打开的蜂箱）、bag、species、mutations"),scan,filter,offset,limit);
        tool("aspect_sources","神秘时代要素和材料来源，loading 时继续查询。选中状态取自玩家的材料授权。",str("tag","要素编号，如 terra。省略时列出有来源的要素"),filter,flag("detail","材料包含的全部要素"),offset,limit);
        tool("research_status","神秘时代研究台、笔记完成状态、笔墨和待发送步骤。",flag("detail","已发现要素及研究台储量"));
        tool("observe","查看准星或附近现场，按名称和注册名过滤。",str("view","target、bag、blocks、entities、drops、window"),
                str("query","筛选词"),nearby,num("radius","半径",1,12),flag("detail","包括空格、背包槽和 NBT"),offset,limit);
        tool("approach","走到可看见指定面的位置并对准。默认准星方块。",nearby,str("face","UP、DOWN、NORTH、SOUTH、EAST、WEST"));
        tool("break_block","核对原方块和工具后精确拆除单格。默认准星。",nearby);
        tool("place_block","在指定面外的空格放置一块。默认准星命中面，沿用建造确认。",nearby,id,meta,str("face","支撑面"),str("facing","机器正面"));
        tool("use_block","对指定面右键一次。空手指定空快捷栏格。可向空 CropsNH 作物架播种或取还锅架厨具。",nearby,
                str("face","指定面"),num("slot!","背包格",0,35),str("registryId","有物品时必填"),meta,str("nbt","标签"),num("rackSlot","锅架挂位",0,1),flag("sneak","潜行操作"));
        tool("hold_item","持续使用一次指定物品并归还工具，时长按客户端刻数。",num("slot!","背包格",0,35),
                id,meta,str("nbt","标签"),num("ticks!","持续时长",1,1200));
        tool("collect_drops","按拾取前看到的掉落物核对背包增量。",nearby,num("radius","半径",1,12));
        tool("store_output","将本次连接中已确认入包的生产实收存进指定箱子。同一实收只准发起一次入库。",str("task!","生产任务号"),field("pos!",pos));
        tool("transfer","按名称和数量从箱子或厨房取物或存入。默认准星设备。",nearby,id,meta,
                str("nbt","带标签时传完整标签"),str("direction!","take 或 store"),amount);
        tool("move_stack","按 observe bag 返回的格号在背包内定量分堆。",num("from!","来源格",0,35),num("to!","目标格",0,35),
                id,meta,str("nbt","带标签时传 detail 返回的 NBT"),num("count!","件数",1,64));
        tool("kitchen","按距离列出厨房、锅架和烤箱。detail 查看客户端可见的物品，仓库数量用 index_storages 核实。",
                num("radius","半径，默认 16",1,64),flag("detail","查看可见物品"),offset,limit);
        tool("oven_cook","在准星或指定空烤箱烹饪一份食材并核实出料。fuelSlot 指定背包燃料，最多使用一件。",
                nearby,num("slot!","食材格",0,35),id,meta,str("nbt","食材标签"),num("fuelSlot","燃料格",0,35));
        tool("food_status","永久尝鲜种类和积分、可食用状态、库存中未吃过且未预留的食物。",str("query","筛选食物"),offset,limit);
        tool("taste_food","尝鲜，每种只吃一份。用库存和现有厨具，饱了交还控制权。",num("count","最多种数，默认 8",1,128),
                str("query","筛选食物"),flag("cook","允许用现有材料制作，默认开启"),num("fuelSlot","允许用此格燃料和附近空烤箱烹饪",0,35),field("field",object(field("pos!",pos),
                num("width!","田宽",1,64),num("length!","田长",1,64))));
        var targets = list("targets!","任务编号或 UUID，来自游戏任务书",12,type("string",""));
        var quest = str("quest!","任务编号或 UUID");
        var choices = list("branches","固定可选前置",32,object(quest,str("via!","选择的前置任务编号")));
        var groups = list("groups","指定任务材料组",32,object(quest,num("group!","任务内的组号",0,10000)));
        tool("quest_chapters","查看当前任务书各章节完成率，按名称过滤。",str("query","章节名"),offset,limit);
        tool("quest_read","查看单个任务的条件、实物缺口、位置、奖励选项和领取状态，只读。",quest);
        tool("quest_search","按中英文名称或编号查本局任务，返回实时完成进度、领奖设置和配方浏览器链接。",str("query","检索词"),flag("unfinished","只显示未完成"),str("chapter","仅在匹配章节中搜索"),
                flag("ready","只看已解锁且未完成"),flag("unclaimed","只看已完成且有未领取奖励的任务"),offset,limit);
        tool("quest_workshop","多目标依赖和分支成本。按背包、仓库、在制、待取分列备料和缺口。换线、队友完成或取货后重查。",targets,choices,groups,offset,limit);
        tool("start_quest_route","按实时任务书推进选定路线，沿用游戏的审批和领奖开关。",targets,choices,groups);
        tool("reward_policy","仅玩家明确要求时更改全局主动领奖设置。默认关闭，开启后同分或无合适选项会跳过。",flag("enabled!","是否主动选取奖励"));
        tool("material_check","查询任务预留和手动预留。按精确物品查背包、库存、在制、机器出料和扣除保护后的数量。",
                list("items","检查的物品",96,object(id,meta)));
        tool("reserve_material","设置本世界自动生产要保留的数量。清除保护需要玩家明确要求。",id,meta,num("count!","保留数量，0 为解除",0,1000000));
        tool("reserve_quest","本局按实时任务缺口保留检测材料。#496 默认保护。",quest,num("group","选定的材料组",0,10000),flag("enabled!","是否保护"));
        var goods = str("goods!","配方浏览器物品 ID，如 i:minecraft:iron_ingot:0 或 f:gregtech:ethylene");
        var index = num("recipe!","recipe_browser 中的配方下标，从 0 开始",0,1000000);
        tool("recipe_browser","查 GTNH 2.9.3 实际配方、机器、电压、流体、矿辞、概率、工具和电路。",goods,flag("uses","按用途查询"),str("machine","仅看指定机器"),offset,limit);
        tool("live_recipes","查询当前实例可执行的配方和可选原料，返回本单可用的 route。流体用 fluid:名称。",id,meta,
                str("machine","筛选配方图或工艺"),str("input","筛选原料名或物品 ID"),flag("detail","列出原料候选、工具和副产物"),offset,limit);
        tool("workshop_plan","多单共享余料和设备，合并重复目标，按目标时间估算台数、缓冲、功率和缺料。返回计划号。",
                list("orders!","需要生产的数量。矿处指定 raw 时优先试算匠魂直接熔炼和浇铸。",32,object(id,meta,amount,str("route","live_recipes 返回的所选配方"),field("raw",object(id,meta)))),
                num("minutes","完成这些订单的目标时间，默认 1 分钟",1,1440));
        var plan = str("plan!","本局最近一次 workshop_plan 的计划号");
        var order = num("order!","订单号，从 1 开始",1,32);
        var stage = num("stage!","工序号，从 1 开始",1,10000);
        tool("workshop_result","读取计划结果和可试产、可插单的工序。",plan);
        tool("produce_orders","执行已核实的整张生产计划。队列非空时拒绝，防止夹带其他订单。",plan);
        tool("cast_ore","执行已核实的单一矿种直接熔炼、浇铸订单。只用对应计划中的原料和配方。",plan,order);
        tool("trial_batch","只投一批原料并核对产物和返还物。",plan,order,stage);
        tool("trial_receipt","核实试产实收、用时和剩余数量。");
        tool("finish_trial","仅验收成功后按当前回执继续生产余量。",str("receipt!","验收回执号"));
        tool("rush_order","主线等出料时，借用空闲公用机插入指定工序，自动检查备料和往返时间。",plan,order,stage);
        var positions = list("positions!","machine_list 返回的工位，按期望路线排列",48,pos);
        var source = field("source",pos);
        var circuit = num("circuit","设置电路 1 到 24，-1 移除",-1,24);
        var restore = flag("restore","恢复到上次修改前");
        tool("planner_requirements","读取 GTNH Planner 图纸的工位顺序、精确机型、电压和电路，按附近可用设备算缺口。",
                num("graphIndex","list_production_lines 中从 0 开始的图纸序号，默认当前图纸",0,10000),
                flag("polyethylene","采用 LV 聚乙烯样例图纸"),num("radius","只复用范围内的公用设备",1,96));
        tool("machine_status","核对准星或指定机器的权限、仓室、功率、运行和试产状态。未知设备只读。",nearby);
        tool("probe_controller","打开获准的多方块控制器，只核实本次同步的成形状态。",nearby);
        tool("steam_ore","核对本局蒸汽矿处机型、现场复用和库存。",num("radius","查找半径，默认 32",1,96));
        tool("machine_list","按距离列工作区设备，detail 包括端口、残留和能量概况。",str("query","按机器名称或配方图筛选"),
                num("radius","只看附近的设备",1,96),flag("detail","读取巡查记录和供能概况"),offset,limit);
        tool("machine_visit","逐台走到机器并开窗核查，不移动物品。",positions);
        tool("collect_output","从指定公用机器取回指定数量的产物。",positions,id,meta,amount);
        tool("machine_diff","预览同型号复制、恢复或指定参数。只改指定参数，支持按顺序启停空闲工位、固定电路和配置输出。",positions,source,circuit,restore,
                flag("working","启用空闲机器"),flag("autoItems","自动输出物品"),flag("autoFluids","自动输出流体"),
                str("output","输出面 UP、DOWN、NORTH、SOUTH、EAST 或 WEST"));
        tool("configure_machines","只执行已核对的差异，每台重读、应用并复查，残留冲突会停止。",str("preview!","machine_diff 的预览号"));
        tool("chemistry","据实测槽位和 #759 计算聚乙烯、空单元、气源、回收及炼厂平衡。三种目标均为 mB。",
                num("plastic","缺省按任务还缺的聚乙烯",0,1000000),num("fuel","柴油",0,1000000),num("lubricant","润滑油",0,1000000),
                flag("tower","蒸馏塔处理裂解气"),flag("creosote","使用杂酚油"),num("route","选用气源路线下标，默认最快",0,100));
        tool("process_balance","按配方先后核算循环启动料、净消耗、返还物和每个产物罐的安全批数。",list("steps!","按实际投料顺序",32,object(goods,index,num("batches!","批次",1,1000000))),
                list("tanks","末道工序独立的出口罐，数量均为 mB",64,object(field("pos!",pos),str("fluid","流体 ID，空罐可省略"),num("amount!","已有",0,Integer.MAX_VALUE),num("capacity!","容量",1,Integer.MAX_VALUE))));
        tool("ae_scan","读取附近已加载 ME 线缆、各面客户端频道显示、颜色和可见 P2P。未同步的频率返回未知。",num("radius","半径，默认 24",1,64),offset,limit);
        tool("ae_terminal","读取当前 AE 窗口的 CPU、接口阻挡模式、样板槽、背包及当前窗口可见的已编码样板。");
        var quote=str("quote!","ae_quote 核对号");
        tool("ae_stock","已打开且允许读取的 ME 终端，含零库存可合成样板。物品用个，流体用 mB。",
                str("query","名称或物品 ID"),flag("craftable","按可合成状态筛选"),flag("detail","含 NBT"),offset,limit);
        tool("ae_quote","从打开的 ME 终端向 AE 请求合成计算。只算料，等任务返回 quote。",goods,
                num("count!","请求数量，流体为 mB",1,Integer.MAX_VALUE),str("nbt","有标签时传 ae_stock 的完整 NBT"));
        tool("ae_review","重读当前 AE 确认窗口的用料、缺口、预留冲突和 CPU。",quote,offset,limit);
        tool("ae_submit","仅提交同一窗口、物品、数量和用料的已核对订单。发送后用 ae_delivery 查增量。",quote);
        tool("ae_delivery","同一终端相对下单前的净增量，含其他来源和消耗，不能证明订单归属。",quote);
        var formula = list("patterns!","使用 recipe_browser 产出配方编号，为矿辞选择具体物品",32,
                object(goods,index,list("ores","具体替代品",32,object(str("ore!","矿辞名，不带 o: 前缀"),id,meta))));
        tool("pattern_draft","预检 AE 加工样板，核对可见样板、返还物、固定电路、催化剂和流体。",formula);
        tool("pattern_stage","在已打开的空白加工样板终端填入一张草稿，保留玩家原有草稿。",formula);
        tool("pattern_complete","仅在成品入包且空白样板消耗正确时清掉本次编码留下的虚拟槽。",str("draft!","样板核对号"));
        tool("pattern_encode","核对刚放入的加工样板，消耗一张空白样板并移入背包。需检查 ae_terminal 回执。",str("draft!","pattern_stage 核对号"));
        var radius = num("radius","以玩家为中心的范围，默认 16",1,96);
        tool("warehouse_plan","按可读可写实体箱的真实物品和格数预估分类、相邻分箱、容量缺口和抽屉候选。先核实未读容器。",
                radius,list("positions","仅计算指定容器，不跨范围",128,pos),flag("useEmptyDrawers","为大量物品分配可用的空单格抽屉"));
        tool("inspect_boxes","只开指定范围内的箱子核实库存，不搬动物品。",radius,list("positions","可只巡查指定箱子",128,pos));
        tool("organize_boxes","只在指定箱子、桶、抽屉之间整理。双箱按一个容器计，只传 warehouse_plan 列出的主位置。",radius,
                list("positions!","允许动用的仓储",128,pos),
                list("filters","仅在允许使用空抽屉时，传 warehouse_plan 分配的单格抽屉和首件物品",128,object(field("pos!",pos),id,meta)));
        var facing = str("facing","正面 NORTH、EAST、SOUTH 或 WEST");
        var label = str("label","投影名称，最多 32 字");
        var at = field("pos!",pos);
        tool("survey_site","在玩家附近实测平地、净空和维护通道，返回可放置矩形和朝向。",num("width","横向格数",1,32),
                num("length","纵深格数",1,32),num("height","净空",1,16),num("radius","搜索半径，默认 20",3,48));
        tool("route_line","按两端实际机器或端口坐标规划三维走线。返回两端之间需放的方块，绕开现有机器、检修位及保护区。",
                field("from!",pos),field("to!",pos),str("kind!","power、pipe 或 me"),
                list("avoid","已规划的线和保留通道",512,pos),flag("isolate","严格禁止线路与旧线或其他预留线贴邻，默认开启"));
        tool("show_markers","在游戏里标出路线、错位方块或分区，不改方块。省略 points 清除。",list("points","青色正常，红色冲突",1024,object(at,label,flag("blocked","冲突"))));
        tool("preview_layout","任意混合方块的实体投影，玩家确认后按层建造。先测地形、确认材料和朝向。",label,
                list("blocks!","施工清单，从现场和配方计算",1024,object(at,id,meta,facing,
                        flag("structure","按控制器展开完整结构"),num("circuit","单方块机器电路号",1,24))),flag("shared","机器是否公用"));
        tool("connect_line","按已核对的现有管线顺序，使用剪线钳或普通模式扳手补接断开的面并复查。不得混接流体。",str("kind!","power 或 pipe"),list("points!","含两端的逐格位置",512,pos));
        tool("line_inspection","沿实际 GT 管线从上游到下游逐格检查断开、支路、覆盖板和已巡查泵的流向。",list("points!","含起点和终点的有序线路",512,pos));
        tool("machine_shape","核实机器占地、结构高度和控制器相对位置，按正面朝北计算。",id,meta);
        tool("check_structure","按实际多方块模板逐层比对，输出缺块、错位和材料。",at,id,meta,facing,num("layer","绝对高度，只看该层",1,254));
        tool("check_chunks","开工、恢复和补货前检查供电、加工、回收各点所在区块当前是否已加载。",list("points!","链路上的位置",1024,pos));
        tool("pack_box","从指定来源箱补齐目的箱缺少的可堆叠普通补给，先开箱检查再逐次验收。",radius,at,
                list("sources!","已确认的来源箱，不含目的箱",127,pos),list("items!","目的箱的目标库存",64,object(id,meta,amount)));
        tool("logistics","读取背包和装备、实测矿点、空格、储能和供汽概况。query 过滤已发现矿点。",str("query","矿种"),limit);
        tool("recovery_check","恢复前列出上次投料的机器、区块、待回收液体和当前实物缺口。");
        tool("stock_watch","本次连接的补货规则与暂停原因。");
        tool("set_stock_watch","仅获准持续补货才启用。在本局指定地点按下限触发、补到上限。主动停止或离开世界取消。",id,meta,
                num("min!","低于此数量触发，0 解除",0,1000000),num("max","补到该数量",1,1000000),
                num("reserveEu","可用电力缓冲下限 EU",0,Integer.MAX_VALUE),field("output",pos),
                list("chain","供电、输送、产物回收的关键位置",128,pos));
        tool("gather_to_stock","按可用存货、在制和待取产物计算缺口，只采到目标。指定林地需要可补种的树苗。",id,meta,amount,
                str("mode!","resin、trees 或 crops"),field("origin!",pos),num("width!","选区宽",1,64),
                num("length!","选区长",1,64),num("height","树脂高度",1,5),str("seed","树苗或种子注册名"),
                num("seedMeta","种子损伤值",0,32766),str("tool","林场伐木斧注册名"),str("log","原木方块名"));
        tool("activity_log","查看本次连接的自动操作和收发记录，按时间排序。",limit);
    }

    static void validate(String name,JsonObject args) {
        validate(name,TOOLS.get(name).getAsJsonObject("function").getAsJsonObject("parameters"),args);
        if (name.equals("check_light") && args.has("points") && (args.has("pos") || args.has("radius")))
            throw new IllegalArgumentException("check_light.points 不能与 pos 或 radius 同时使用");
    }

    private static final class Base {
        static final Map<String,JsonObject> PARAMETERS = new LinkedHashMap<>();
        static {
            for (var tool : AiToolSchema.buildOpenAiToolsJson()) {
                var fn = tool.getAsJsonObject().getAsJsonObject("function");
                PARAMETERS.put(fn.get("name").getAsString(),fn.getAsJsonObject("parameters"));
            }
        }
    }

    static void validateCall(String name, JsonObject args) {
        if (contains(name)) return; // 工坊入口在执行前校验。
        var schema = Base.PARAMETERS.get(name);
        if (schema == null) throw new IllegalArgumentException("name");
        validate(name,schema,args);
        if (name.equals("run_plan")) {
            for (var step : AgentPlan.parse(args)) validateCall(step.action(),step.arguments());
            for (var source : AgentPlan.sources(args)) validateCall(source.job().action(),source.job().arguments());
        }
    }

    private static void validate(String path,JsonObject schema,JsonElement value) {
        if (value == null || value.isJsonNull()) throw new IllegalArgumentException(path);
        boolean valid = switch (schema.get("type").getAsString()) {
            case "string" -> value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                    && !value.getAsString().isBlank() && value.getAsString().length() <= (path.endsWith(".nbt") ? 8192 : 256);
            case "boolean" -> value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean();
            case "integer" -> value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                    && value.getAsDouble()==value.getAsInt() && (!schema.has("minimum") || value.getAsInt()>=schema.get("minimum").getAsInt())
                    && (!schema.has("maximum") || value.getAsInt()<=schema.get("maximum").getAsInt());
            case "array" -> {
                if (!value.isJsonArray() || schema.has("minItems") && value.getAsJsonArray().size()<schema.get("minItems").getAsInt()
                        || schema.has("maxItems") && value.getAsJsonArray().size()>schema.get("maxItems").getAsInt()) yield false;
                if (schema.has("items")) for (var v : value.getAsJsonArray()) validate(path,schema.getAsJsonObject("items"),v);
                yield true;
            }
            case "object" -> {
                if (!value.isJsonObject()) yield false;
                if (schema==POSITION) {
                    var p=value.getAsJsonObject();
                    if (p.has("ref") ? p.entrySet().size()!=1 : !(p.has("x") && p.has("y") && p.has("z"))) yield false;
                }
                var props = schema.getAsJsonObject("properties");
                if (props == null) yield true;
                if (schema.has("required")) for (var key : schema.getAsJsonArray("required"))
                    if (!value.getAsJsonObject().has(key.getAsString())) throw new IllegalArgumentException(path+"."+key.getAsString());
                for (var e : value.getAsJsonObject().entrySet()) {
                    if (!props.has(e.getKey())) throw new IllegalArgumentException(path+"."+e.getKey());
                    validate(path+"."+e.getKey(),props.getAsJsonObject(e.getKey()),e.getValue());
                }
                yield true;
            }
            default -> false;
        };
        if (!valid) throw new IllegalArgumentException(path);
    }
}
