import { blueprint } from './blueprint.js'
import { storage } from './storage.js'
import { network } from './network.js'
import { engineering } from './engineering.js'
import { logistics } from './logistics.js'
import { factory } from './factory.js'
import { ore, oreParameters } from './ore.js'
import { quests, chemistry } from './workshop.js'

export const planners = new Map()
function planner(name,description,parameters,run,options={}) {
  planners.set(name,{name,description,parameters,run,via:'gtnh_plan',...options})
}

planner('gtnh_ore','蒸汽矿处。巡查、分矿种备料、复用或补建、分开供汽供水、试产、续单及实收入库。',oreParameters,ore)
planner('gtnh_storage',
  '智能整理 GTNH 仓库。survey 只开箱巡查，inspect 盘点、按类别分邻箱、比较抽屉和普通/铁/金/钻石箱的数量及实际制作条件。物资不足先汇报。获准用料后 craft 制作缺口，preview 显示扩容投影，玩家确认建造后复查，再 sort 实际整理。只处理指定位置时每步都传 positions。',
  {
    action: { type: 'string', required: true, enum: ['inspect','survey','craft','preview','sort'] },
    radius: { type: 'integer', description: '1 到 96，默认 16' },
    positions: { type: 'array', items: { type: 'object', additionalProperties: true }, description: '只处理这个范围内列出的箱子，用现场返回的 x、y、z。' },
    option: { type: 'string', enum: ['wood','iron','gold','diamond','drawer'], description: '扩容指定箱型。准许用空单格抽屉收大宗物品时，inspect 和 sort 都传 drawer' },
  }, storage)

const rows = description => ({ type: 'array', items: { type: 'object', additionalProperties: true }, description })
planner('gtnh_quest',
  '直接读取本局任务书，无需导入。search 搜索进度和配方链接。plan 看多目标共用材料、前置路线、维度和机器成本。supplies 核算整单工序与余料并更新最近生产计划。获准后 start 按实时进度推进，只服从游戏领奖开关。队友进度改变后复查。',
  {
    action:{type:'string',required:true,enum:['chapters','read','search','plan','supplies','start']},
    quest:{type:'string',description:'read 查询单个任务的需求、进度和奖励。'},
    chapter:{type:'string',description:'按章节筛选。'},ready:{type:'boolean',description:'已解锁且未完成。'},
    unclaimed:{type:'boolean',description:'有未领取的奖励。'},
    query:{type:'string',description:'中英文任务名或编号。'},unfinished:{type:'boolean',description:'只看未完成的任务。'},
    targets:{type:'array',items:{type:'string'},description:'任务编号字符串或 UUID，最多 12 个。'},
    branches:rows('按本局可选前置指定 {quest,via}，均用编号字符串。'), groups:rows('任务备选材料组 {quest,group}。'),
    offset:{type:'integer',description:'使用上次 nextOffset。'},limit:{type:'integer',description:'每页 1 至 64 条。'},
    minutes:{type:'integer',description:'备料目标时长，单位分钟。'},
  },quests)

planner('gtnh_chemistry',
  'refinery 结合机器实测和当前任务，比较聚乙烯气源、炼油路线、催化剂、空单元和各槽余量。visit 会移动角色到许可设备，巡查后再算。balance 按先后顺序核算配方启动料、回收流和末端罐堵塞时间。先核实出口，再安排生产。',
  {
    action:{type:'string',required:true,enum:['refinery','visit','balance']},
    plastic:{type:'integer',description:'目标聚乙烯 mB，默认读任务缺口。'},fuel:{type:'integer',description:'柴油目标 mB。'},
    lubricant:{type:'integer',description:'润滑油目标 mB。'},tower:{type:'boolean',description:'有蒸馏塔处理裂解气。'},
    creosote:{type:'boolean',description:'使用杂酚油。'},route:{type:'integer',description:'气源方案下标，从 0 开始。'},
    steps:rows('按顺序列出 {goods,recipe,batches}，用 recipe_browser 的产出配方下标。'),
    tanks:rows('对应末道工序的实测出口罐 {pos,fluid,amount,capacity}，使用配方内流体 ID 和 mB，未指定流体的空罐省略 fluid。'),
  },chemistry)

planner('gtnh_ae',
  'AE 终端。stock 查库存，order 按 id 算料下单并核对净增量，quote 只算料，review 查缺口，submit 用核对号下单，delivery 查同终端净增量。scan 查频道，terminal 查窗口，check 查依赖和 CPU。draft 预览加工样板，encode 写入。',
  {
    action: { type:'string', required:true, enum:['scan','open','close','terminal','stock','order','quote','review','submit','delivery','check','draft','encode'] },
    pos:{type:'object',additionalProperties:true},face:{type:'string'},openedBy:{type:'string',description:'open 返回的任务号。'},
    query:{type:'string'},craftable:{type:'boolean'},detail:{type:'boolean'},offset:{type:'integer'},limit:{type:'integer'},
    goods:{type:'string',description:'stock 返回的物品或流体 ID。'},nbt:{type:'string'},
    count:{type:'integer',description:'请求数量，流体用 mB。'},quote:{type:'string',description:'计算核对号。'},
    id:{type:'string',description:'order 和 encode 需要唯一任务号。编码时用 ae open 打开终端，空白样板放终端或快捷栏。'},waitSeconds:{type:'integer',description:'本地等待算料或库存变化。'},
    radius: { type:'integer', description:'扫描半径 1 至 64' },
    branches: rows('按相邻顺序提供规划支线 {name, devices, endpoints, dense, controller}，endpoints 是隧道端点数。'),
    endpoints: rows('补充已实测的 {pos, face, frequency, output, subnet, channels}，仅匹配实际扫描到的 ME 隧道。'),
    orders: rows('订单 {goods, count, bytes, urgent}，goods 为浏览器物品 ID。'),
    installed: rows('已核实的接口样板 {inputs, outputs, machine, circuit, returnsToNetwork}，输入输出为物品 ID 到数量的映射。'),
    stock: { type:'object',additionalProperties:true,description:'实际可用的 ME 库存，浏览器物品 ID 到数量。' },
    patterns: rows('样板 {goods, recipe, ores?}，recipe 是产出配方下标，ores 是 {ore, registryId, meta} 数组。'),
    keepOne: { type:'boolean',description:'默认预留最小的空闲 CPU 给急单。' },
  }, network)

const object = description => ({ type:'object', additionalProperties:true, description })
const coordinate = description => ({type:'array',items:{type:'integer'},description})
planner('gtnh_scene','只读测绘与离线 3D 审图。capture 小范围取景或补扫，inspect 定位，plan 出图或改一组，compare 比较同一快照的两稿。只在聊天确认，不投影、不施工。',{
  action:{type:'string',required:true,enum:['capture','inspect','plan','compare']},
  snapshot:{type:'string',description:'本地快照号。capture 带此参数只补缺。'},
  anchor:{type:'string',enum:['player','target'],description:'玩家脚下或准星方块，默认玩家。'},
  pos:object('指定绝对原点 {x,y,z}。'),
  facing:{type:'string',enum:['NORTH','EAST','SOUTH','WEST'],description:'局部前方，默认北。局部 +x 向右、+y 向上、-z 向前。'},
  from:coordinate('范围起点 [x,y,z]，相对原点。capture 默认 [-3,-2,-3]。'),
  to:coordinate('范围终点，含两端。capture 默认 [3,3,3]。'),
  budget:{type:'integer',description:'采集最多查询次数，默认 128。'},
  find:{type:'string',description:'查方块名或 door、field、storage、device 等。'},
  columns:{type:'boolean',description:'按列查地面、净空与缺测。'},
  limit:{type:'integer'},offset:{type:'integer'},
  title:{type:'string'},base:{type:'string',description:'已有方案号，plan 继承原分组并另存一稿。'},
  plan:{type:'string',description:'compare 用 base 和 plan 两个方案号。'},
  groups:rows('新增或整组替换 {id,name,kind,at:[x,y,z],size:[宽,高,深]}。keep 保留，reserve 占位，sketch 示意，remove 拆除，grade 整地加 top、fill、slope:{width,drop}，path 铺路加 block，build 用蓝图 parts 代替 size。支持 rotate、mirror、copies、step。'),
  move:object('移动一组 {id,by:[x,y,z]}，按世界轴时用 world 代替 by。'),
  drop:{type:'array',items:{type:'string'},description:'移除这些分组 id。'},
},async (game,args)=>(await import('./scene/index.js')).scene(game,args),{offlineHelp:true})

planner('gtnh_engineering',
  '为实际机器做三维走线、分层查错、启动顺序和供电核算。mark 为 true 时在世界标出路线或错位。材料等级和电气参数必须实测或由玩家给定。preview 使用选定材料预览实际管线，确认后施工，inspect 检查成品连接。获准后用 connect 和剪线钳或扳手补接断开的面，先核实负载和流体。ME 部件用 route 标记。',
  {
    action:{type:'string',required:true,enum:['route','preview','inspect','connect','power','startup','structure','chunks']},
    lines:rows('顺序规划 {from,to,kind,fluid?,isolate?,block?}，起止为实际端口位置，kind 取 pipe、power、me。默认不贴线。施工传实际线材 block={registryId,meta}。'),
    reserve:rows('不允许占用的维护通道和预留线位置。'),
    mark:{type:'boolean',description:'显示游戏内标记，不放方块。'},
    structure:object('控制器 {pos,registryId,meta,facing,layer?}，layer 是绝对高度。'),
    source:object('power 用 {voltage,amps}，startup 用 {eu,steam,water}，分别是可用 EU/t、L/t、供水已核实。'),
    segments:rows('从电源到末端的线段 {blocks,loss,amps,voltage}，loss 为每格每包损耗。'),
    loads:rows('设备 {name,segment,minVoltage,maxVoltage,eu,normal}，按实际并发，segment 从 0 开始，eu 与 normal 为峰值和常用 EU/t。'),
    prepare:{type:'boolean',description:'仅生成 startup 推荐工位的工作开关变更预览，需先巡查。'},
    machines:rows('设备 {name,pos,eu,steam,priority,running,continuous}，保留运行中的设备和连续工艺。'),
    kind:{type:'string',enum:['power','pipe'],description:'connect 补接电线或流体管。'},
    points:rows('chunks 查链路各关键点。inspect 和 connect 从源到目的逐格查已有 GT 管线，含首尾端口。'),
  }, engineering)

planner('gtnh_logistics',
  '根据本局实际背包和已探明矿点安排补给。ore 计算目标库存缺口、原矿保护、加工路线、副产物和回家路程。expedition 按目的地核对任务物品、装备和回程。pack 在明确许可后将选定来源箱中的普通堆叠物品补入出行箱。林场、树脂和作物按需采集用 gather_to_stock。',
  {
    action:{type:'string',required:true,enum:['ore','expedition','pack']},
    box:object('pack 的补给箱位置，取自现场。'),sources:rows('指定的来源箱位置，排除目的箱。'),
    radius:{type:'integer',description:'补给箱及来源箱须在此范围内，默认 16。'},
    destination:{type:'string',description:'目的地，如下界、月球。'},
    needs:rows('随行物品 {registryId,meta,count}，包括相关任务需求。'),
    query:{type:'string',description:'实测矿点中的矿种名。'},
    raw:object('原矿 {registryId,meta}'), product:object('产物 {registryId,meta}'),
    count:{type:'integer',description:'总目标数量。'}, home:object('已知基地位置 {x,y,z}'),
  },logistics)

planner('gtnh_factory',
  '产线与排障。routes 按机器、电压和电路查实时配方，plan 算多单瓶颈，batch 试产指定工序，核实后续产并按需入库。preview 复用已有设备并投影缺少的机型。rush 等主单空档再插单。diagnose 先查上游，watch 只提示要处理的事，recover 仅在用户要求恢复时用。执行整单用 produce_orders。',
  {
    action:{type:'string',required:true,enum:['routes','inspect','plan','batch','preview','diagnose','rush','watch','recover']},
    pos:object('inspect 走到指定单方块机器开窗，按输入罐余液和库存列出各配方的缺口。'),
    registryId:{type:'string'},meta:{type:'integer'},machine:{type:'string'},input:{type:'string'},
    count:{type:'integer',description:'routes 按目标件数或 mB 核对直接原料和预留。'},
    maxTier:{type:'integer',description:'最高配方电压等级。0 ULV，1 LV，2 MV，依次递增。'},circuit:{type:'integer'},
    offset:{type:'integer'},limit:{type:'integer'},detail:{type:'boolean'},
    id:{type:'string',description:'batch、recover 和 inspect 的任务号。同一会话用相同参数接续。'},box:object('batch 和 recover 指定已授权的入库箱 {x,y,z} 或 {ref}，省略时实收入包。'),
    graphIndex:{type:'integer',description:'按 list_production_lines 中从 0 开始的 Planner 图纸序号计算复用与补建，替代订单。'},
    polyethylene:{type:'boolean',description:'应用 LV 聚乙烯 Planner 样例。'}, radius:{type:'integer',description:'复用附近多少格内的空闲公用机，默认 24。'},
    orders:rows('需要生产的 {registryId,meta,count,route?}。'), minutes:{type:'integer',description:'目标用时，默认 1 分钟。'},
    plan:{type:'string',description:'已规划的计划号。'}, order:{type:'integer',description:'订单号，从 1 开始。'},
    stage:{type:'integer',description:'工序号，从 1 开始。'}, shared:{type:'boolean',description:'是否公用新设备。'},
    line:rows('从上游到下游列实际工位 {pos, machine?, tier?, circuit?, output?, fluid?, inputs?, changeover?}，需要红石时设 requiresRedstone，电源已核实时可补充 powered。'),
    mark:{type:'boolean',description:'在游戏标记故障位置。'}, waitSeconds:{type:'integer',description:'batch 等待 0 至 3600 秒，watch 最多 30 秒。'},
  },factory)

planner('gtnh_blueprint','按给定布局展开。plan 返回方块及用量，整座结构只数控制器。preview 提交游戏投影并核对整座结构，沿用建造确认。',{
  action:{type:'string',required:true,enum:['plan','preview']},
  origin:{...object('现场原点 {x,y,z}'),required:true},
  parts:{...rows('部件 {from:[x,y,z],to?,registryId,meta?,facing?,structure?,circuit?}，相对原点，to 为包含两端的长方体终点。'),required:true},
  rotate:{type:'integer',enum:[0,90,180,270],description:'从上方看顺时针旋转，单位度，连同机器正面一起转。'},
  mirror:{type:'string',enum:['x','z'],description:'旋转前反转该轴。'},
  copies:{type:'integer',description:'份数，默认 1。'},
  step:{type:'array',items:{type:'integer'},description:'每份相对前一份的偏移 [x,y,z]，随整体旋转。'},
  label:{type:'string'},shared:{type:'boolean'},
},blueprint)
