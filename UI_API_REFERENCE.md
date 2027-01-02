# GTNH-RTS 纯客户端 UI 接口文档（UI API Reference）

> **包路径**：`com.gtnhrts.api.ui`  
> **总入口**：`RtsUiApi`  
> 模组在客户端运行。`/rts` 指令由客户端处理。已生效的配置保存到 `config/gtnhrts.cfg` 或当前存档配置目录。生产期间处于待生效状态的修改保留在当前世界会话。

---

## 一、总入口与全局状态：`RtsUiApi`

```java
import com.gtnhrts.api.ui.*;
```

| 子系统入口方法 | 返回类 | 负责能力 |
|---|---|---|
| `RtsUiApi.ai()` | `AiUiApi` | AI 对话、事件监听、厂商预设、API 参数、连接测试、本地 HTTP 服务、工具直调 |
| `RtsUiApi.crafting()` | `CraftingUiApi` | 物品模糊搜索、库存查询、多阶段合成规划/启动、队列、NEI 配方钉选、站点、清机、存取料 |
| `RtsUiApi.storage()` | `StorageUiApi` | 工作区范围和历史权限的兼容接口 |
| `RtsUiApi.projection()` | `ProjectionUiApi` | RTS 幽灵投影、AE2 零 GUI 直拉开关、StructureLib 全息多方块自动建造 |
| `RtsUiApi.demolition()` | `DemolitionUiApi` | GTNH 安全 1x1 拆除队列、防 3x3 误拆、破后冷却、单格/区域/连锁拆除 |
| `RtsUiApi.crops()` | `CropsUiApi` | CropsNH 目标育种、排田与种植条件预览、提属性（Gr/Ga/Re）、农田区管理 |
| `RtsUiApi.bees()` | `BeesUiApi` | 林业 / Gendustry 自动育种、附近蜂箱扫描、突变表查询 |
| `RtsUiApi.tc4()` | `Tc4UiApi` | 神秘时代研究台、要素用料、坩埚与注魔 |
| `RtsUiApi.botania()` | `BotaniaUiApi` | 植物魔法五类设备的独立任务 |
| `RtsUiApi.oresim()` | `OreSimUiApi` | 存档种子管理、GTNH 矿脉/地下油田预测、ESP 渲染配置、种子引导自动挖矿 |
| `RtsUiApi.lines()` | `ProductionLineUiApi` | 统一编辑机器、进出料、批次配方、持续供货与保护区域 |
| `RtsUiApi.tinkers()` | `TinkersUiApi` | 匠魂（Tinkers' Construct）多部件定制工具与冶炼炉队列/合成 |
| `RtsUiApi.world()` | `WorldNavUiApi` | 玩家坐标、准星方块坐标、自动寻路、扳手连接、物品右键交互、RTS 俯视视角开关 |
| `RtsUiApi.config()` | `ConfigUiApi` | 运行时通用模组参数读写（自动保存） |

### 全局操作与总览快照（`RtsUiApi.get()`）

- `RtsUiApi.GlobalStatusSnapshot getGlobalStatus()`：单次读取全部模块实时总览状态（世界状态、玩家坐标、维度、活跃合成任务、AE2 无线终端、站点/可读箱子数、待建投影/待拆队列、可恢复中断任务、农田/养蜂/TC4/挖矿/产线/AI 忙碌与本地 HTTP 状态）。
- `UiActionResult stopAll()` / `stopAll(boolean notifyChat)`：一键停止所有自动化任务。
- `boolean hasRecoverableJob()` / `String getRecoverySummary()` / `UiActionResult resumeInterruptedJob()`：断点续做检查与一键恢复。
- `String getLastNotice()` / `String getModVersion()`

所有写操作统一返回 **`UiActionResult`**：
```java
public final class UiActionResult {
    public final boolean ok;       // 是否成功
    public final String code;      // "OK", "NOT_IN_WORLD", "BUSY", "INVALID_ARG", "NOT_FOUND" 等
    public final String message;   // 可直接用于 Toast / 状态条提示的中文说明
}
```

---

## 二、AI 助手 UI 接口：`RtsUiApi.ai()` (`AiUiApi`)

### 1. 对话发送、历史记录与取消

```java
AiUiApi ai = RtsUiApi.ai();

// 发送自然语言指令（异步执行，自动将 USER / TOOL_CALL / ASSISTANT / ERROR 写入 UI 消息日志）
UiActionResult r = ai.sendMessage("帮我合成一个砖高炉");

// 或带单次完成回调（保证在 Minecraft 客户端主线程回调！）
ai.sendMessage("帮我合成一个砖高炉", outcome -> {
    // outcome.success, outcome.reply, outcome.error, outcome.executedTools
});

// 状态查询 & 取消
boolean busy = ai.isBusy();
String phase = ai.getActivePhase();         // 例如 "思考中..." / "调用工具: start_craft" / "整理最终回复..."
UiActionResult cancelRes = ai.cancelCurrentRequest();

// 获取持久化内存对话气泡（开关 GUI 不丢失；每条消息含单调递增 id，方便 UI 增量刷新/滚动）
List<AiChatLog.Message> msgs = ai.getMessages();
// Role 枚举: USER, ASSISTANT, TOOL_CALL, SYSTEM, ERROR
// TOOL_CALL 气泡自带 toolName / toolArgsJson / toolResultJson，UI 可做折叠详情卡片

// 清空对话历史（同时清空 LLM 上下文和 UI 气泡日志）
ai.clearConversation();

// 手动插入本地系统提示气泡 & 获取快捷提示词芯片列表
ai.appendSystemNotice("已切换至 DeepSeek 模型");
List<String> quickPrompts = ai.getQuickPromptSuggestions();

// 轻量状态快照（供标题栏/角标渲染）
AiUiApi.AiStateSnapshot state = ai.getState();
```

### 2. 响应式 UI 事件监听（所有回调保证在 MC 客户端主线程触发）

```java
AiUiApi.AiUiListener listener = new AiUiApi.AiUiListener() {
    @Override
    public void onMessageAdded(AiChatLog.Message message) {
        // 新气泡到达（USER / TOOL_CALL / ASSISTANT / ERROR / SYSTEM），刷新滚动条到底部
    }

    @Override
    public void onBusyStateChanged(boolean busy, String activePhase) {
        // 切换 [发送]/[取消] 按钮及顶部状态栏文字（如 "调用工具: search_items"）
    }

    @Override
    public void onToolCalled(String toolName, String argsJson, String resultJson) {
        // 实时工具调用通知（多轮 Function Calling 过程中每调用一个模组工具立即回调！）
    }

    @Override
    public void onTurnFinished(OpenAiCompatClient.ChatOutcome outcome) {
        // 整轮对话完成
    }

    @Override
    public void onHistoryCleared() {
        // 清空列表
    }

    @Override
    public void onConfigChanged(AiUiApi.AiConfigSnapshot config) {
        // 配置/预设/本地服务器状态变更时同步刷新设置表单
    }
};

// 在你的 GuiScreen.initGui() 注册，在 GuiScreen.onGuiClosed() 注销：
RtsUiApi.ai().addListener(listener);
RtsUiApi.ai().removeListener(listener);
```

### 3. 模型配置、一键厂商预设与连接测试

```java
AiUiApi ai = RtsUiApi.ai();

// 读取当前配置快照（绑定 UI 表单）
AiUiApi.AiConfigSnapshot cfg = ai.getConfig();
// 字段：apiEnabled, baseUrl, apiKey, maskedApiKey, hasEffectiveApiKey,
//      model, maxToolRounds, systemPromptExtra,
//      localServerEnabled, localServerPort, localServerToken,
//      localServerRunning, localServerBoundPort, localServerBaseUrl

// 获取内置 7 个厂商预设（OPENAI / DEEPSEEK / SILICONFLOW / QWEN_DASHSCOPE / GEMINI_OPENAI / OLLAMA_LOCAL / LM_STUDIO_LOCAL）
List<AiProviderPreset> presets = ai.getProviderPresets();
ai.applyProviderPreset(AiProviderPreset.DEEPSEEK); // 一键填入 URL + 推荐模型并保存（保留原有 Key）

// 单项修改（均自动持久化到 config/gtnhrts.cfg）
ai.setApiEnabled(true);
ai.setBaseUrl("https://api.deepseek.com/v1");
ai.setApiKey("sk-xxxx");
ai.setModel("deepseek-chat");
ai.setMaxToolRounds(6);
ai.setSystemPromptExtra("优先使用 AE2 无线终端");

// 设置表单一键批量保存
UiActionResult saved = ai.updateLlmConfig(
    true, baseUrl, apiKey, model, maxToolRounds, extraPrompt
);

// 异步测试连接（[测试连接] 按钮，客户端主线程回调延迟 ms 与成功/报错原因）
ai.testConnectionAsync(result -> {
    // result.ok, result.message 例如 "连接成功 (312ms): OK"
});
```

### 4. 本地 HTTP+JSON 服务控制（供外部 Agent / MCP / 外部 WebUI 接入）

```java
UiActionResult srvRes = ai.setLocalServerConfig(true, 25575, ""); // 仅绑定 127.0.0.1，支持可选 Bearer Token
ai.startLocalServer();
ai.stopLocalServer();
boolean running = ai.isLocalServerRunning();
int boundPort = ai.getLocalServerPort();
String url = ai.getLocalServerBaseUrl(); // "http://127.0.0.1:25575/api/v1"
```

外部 HTTP 端点一览（`127.0.0.1:<port>`）：
- `GET /api/v1/health` — 健康检查与版本
- `GET /api/v1/tools` — 返回当前工具定义 `tools` 和查询动作名 `queries`，包含外部助手专用的工坊工具
- `GET /api/v1/status` — 获取实时游戏状态 JSON
- `POST /api/v1/harness` — 提交一次动作、查询现场或按任务号读取回执，见 [Minecraft Harness](#minecraft-harness)
- `POST /api/v1/tools/call` — Body `{"name":"start_craft","arguments":{"query":"砖高炉","count":1}}`
- `POST /api/v1/tool/<toolName>` — 快捷路径直调指定工具
- `POST /api/v1/chat` — Body `{"message":"帮我合成砖高炉"}`（触发内置 LLM 多轮思考与调用）

[DeepSeek Harness 插件](plugins/dsh-gtnhrts/README.md)按 `queries` 区分查询和执行，直接使用健康检查、状态、工具清单和工具调用接口。模型、对话和计划留在 DSH。启用令牌时，健康检查之外的请求使用 Bearer 令牌。

`get_status` 返回 `playerPos`、`yaw`、`pitch`、生命值、饥饿值和当前作业。手持物和准星目标存在时才返回 `heldItem` 和 `targetBlock`。查看 `needsRespawn`、`gamePaused`、`pauseOnLostFocus`、`awaitingConfirmation` 和 `task` 可以区分游戏暂停、等待确认、等待操作和失败。任务报告提供 `state`、`name`、`step`、`reason` 和 `advice`。队列里有投影或拆除目标时，还要看 `autoBuild` 和 `autoDemolish` 是否开启。空闲不代表上一个任务成功。

`inspect_storage` 只读取已有仓储快照，默认半径 16 格。返回 `cachedLocations` 和按距离排序的 `locations`，每处给出坐标、可见物品、`visibleTypes`、`needsInspection` 和 `canDeposit`。已知且可存入时才报告 `knownFreeSlots`，不把网络存储折算成箱子格数。每个位置的每种物品占一条，无可见物品的位置也占一条。每页默认 64 条，最多 128 条。同一个位置可能跨页，按坐标合并。保持玩家位置和半径不变，将 `nextOffset` 传给下次调用的 `offset`，直到不再返回它。巡查或搬运后从第一页重读。

#### Minecraft Harness

使用配套客户端，在 **B → 设置 → AI 助手 → 本机访问** 开启本地接口。仓库里的命令使用 Node.js，建议 22 或更新版本，无需安装 npm 包。macOS 在项目根目录运行 `./gtnh`，Windows 用 `.\gtnh.cmd`。端口默认 `25575`，可用环境变量 `GTNH_RTS_PORT` 和 `GTNH_RTS_TOKEN` 指定端口和令牌。只连接 `127.0.0.1`。Python、JS 和其他脚本在游戏外运行。

**从现场选目标**

```sh
./gtnh status
./gtnh tools machine
./gtnh help observe machine_status trial_batch
./gtnh query observe
./gtnh query observe '{"view":"bag","detail":true,"limit":36}'
./gtnh query observe '{"view":"window","detail":true}'
./gtnh query observe '{"view":"drops","radius":5}'
```

`tools` 默认一页 12 个名称，下一页用 `./gtnh tools machine 12`。物品和设备列表按返回的 `nextOffset` 续查。`observe` 默认看准星，支持 `blocks`、`entities` 等视图和 `query` 筛选。用 `slot` 指定背包格，用 `pos` 指定方块。带标签的物品先读 `detail`，把完整 `nbt` 和 `registryId`、`meta` 一起传回。槽位不确定时先观察。

**任务书和现场**

```sh
./gtnh quest chapters '{"query":"LV"}'
./gtnh quest search '{"chapter":"LV","ready":true,"limit":6}'
./gtnh quest read '{"quest":"759"}'
./gtnh query map_area '{"plane":"xz","radius":5,"detail":true}'
./gtnh query machine_list '{"radius":12,"detail":true,"limit":4}'
./gtnh query crop_survey '{"view":"mutations","limit":4}'
./gtnh query bee_survey '{"view":"mutations","query":"Imperial"}'
./gtnh query research_status '{"detail":true}'
```

`pos` 可填坐标或现场返回的 `{"ref":"引用值"}`。换世界、换维度或方块改变后重新观察。GT 方块的 `meta` 是世界中的方块数据，`machineMeta` 对应机器物品的 meta。机器状态中的 `front` 是主面，`outputFacing` 是输出或排汽方向。未同步的主面留空。

**批量测光**

`check_light` 是只读查询。使用 `./gtnh help check_light` 查看参数。Agent 可从 `GET /api/v1/tools` 的 `queries` 列表发现它，无需任务号或玩家移动。

```sh
./gtnh query check_light
./gtnh query check_light '{"points":[{"x":-8353,"y":85,"z":-11573},{"x":-8359,"y":84,"z":-11573}]}'
./gtnh query check_light '{"pos":{"x":-8353,"y":85,"z":-11573},"radius":4,"minBlock":8,"darkOnly":true}'
```

- 默认查玩家脚部所在格。传 `points` 时按输入顺序查 1 至 512 个坐标或引用，可跨高度。单独使用 `pos` 和 `radius` 时，在中心所在的 XZ 平面从北向南逐行读，每行从西向东读。半径为 0 至 10，默认 0。每个采样点距玩家最多 96 格。
- `rows` 中的 `blockLight` 是方块光，`skyLight` 是未经昼夜修正的天空光，均为 0 至 15。无天空维度的天空光为 0。未加载的格子只有 `pos` 和 `loaded:false`，不会触发加载。
- `total` 是采样总数，`below` 统计方块光低于 `minBlock` 的已加载格，`unloaded` 统计未知格。`minBlock` 默认 8。`darkOnly:true` 仅保留暗格和未知格，汇总不变。检查通道时传入实际站立格，斜坡按每格脚部高度传点。仅当 `below` 和 `unloaded` 都是 0 时，整批才达到亮度目标。查询不判断地面材质、通行条件或怪物生成规则。

HTTP 请求可向 `POST /api/v1/harness` 发送 `{"name":"check_light","query":true,"arguments":{"radius":4,"darkOnly":true}}`。使用 `POST /api/v1/tools/call` 时只传 `name` 和 `arguments`。

**设备操作**

`open_device` 走到指定面并核实打开的设备。只有对应的 `openedBy` 能关闭这个窗口。玩家接管后，原任务停止编辑，保留窗口和草稿。蜂箱视图给出蜂后、雄蜂、产物槽和当前环境问题。代数在观察到新蜂后时增加。

```sh
./gtnh act open_device '{"pos":{"ref":"蜂箱引用"}}' hive-1 20
./gtnh query bee_survey '{"view":"housing"}'
./gtnh act close_device '{"openedBy":"hive-1"}' close-hive-1
./gtnh query crop_survey '{"view":"plots","detail":true,"limit":6}'
./gtnh query aspect_sources '{"tag":"metallum","limit":4}'
```

向空的单作物架播种可用 `./gtnh act use_block '{"pos":{"ref":"作物架引用"},"slot":6,"registryId":"minecraft:wheat_seeds"}' sow-1 15`。先核对种子槽、土壤和湿度。回执会核实作物和种子消耗。神秘研究台也使用 `open_device`，检查 `research_status` 后才调用 `tc4_solve_research`。要素材料页区分已选来源、预留和可用数量。

Agent 选择场地、朝向和部件。下面的例子先在本地展开相对坐标并统计用料。用 `preview` 将图纸交给游戏内建造预览，施工沿用玩家确认流程。

```sh
./gtnh blueprint plan '{"origin":{"x":10,"y":64,"z":12},"parts":[{"from":[0,0,0],"to":[2,0,0],"registryId":"minecraft:stone"}],"rotate":90,"copies":2,"step":[0,0,3]}'
```

**发起动作和取回实收**

下面的例子假定背包第 11 格有 6 个圆石、第 12 格为空。所有坐标、物品、槽位和设备均按现场替换。最后两个参数是自定任务号和本地等待秒数。

```sh
./gtnh act move_stack '{"from":11,"to":12,"count":2,"registryId":"minecraft:cobblestone"}' split-1 10
./gtnh status split-1
./gtnh wait split-1 30
```

正常结果有 `"phase":"completed","received":2`，两格各有 4 和 2 件。服务器只确认一件且剩余已放回时，返回 `partial` 和 `received:1`。同一次请求始终用相同任务号，换参数会报冲突。进程内保留最近 256 份回执，执行中的回执保留到结束，过期的号不能再次执行。客户端重启后先盘点实物。切换存档时也要用新任务号。

| 回执 | 脚本如何处理 |
|---|---|
| `started`、`running` | 继续查原任务。等候到期不取消作业 |
| `awaiting_player`、`paused` | 按 `next` 或 `detail` 处理。玩家接管后由玩家继续 |
| `deferred` | 角色已空闲。保留 `remaining`，条件满足后以新号补做剩余份数 |
| `completed` | 读取动作的 `received`、`held`、`done` 或尝鲜记录 |
| `partial`、`failed`、`blocked` | 先核实已完成的部分、光标、现场和缺料 |
| `idle`、`acknowledged`、`unverified`、`unknown` | 分别表示当前空闲、请求已应答、缺少完成证据、回执不确定。都不能据此认定产物已入包 |

`./gtnh stop` 停止作业。玩家可以直接接管，停止不会退回已消耗的材料。中断生产先用 `./gtnh query recovery_check` 检查区块、库存和待收产物，再用 `./gtnh resume recover-1` 发起一次恢复。手动暂停需玩家在游戏内继续。

**外部脚本**

`run` 从标准输入读一个 JSON 对象或 1 至 64 步的数组。`stream` 按行收发 JSON。步骤可带 `query` 指明读写，省略时查本地动作目录。`select` 选取返回字段，`until` 在本地等待查询字段等于指定值，`waitSeconds` 范围为 0 到 3600。遇到失败、暂停或未结束的异步任务，批次停在该步并返回 `remaining`。检查各步的 `phase`，进程退出码不能代替实收。

```python
import json, os, subprocess

steps = [
    {"name": "live_recipes", "query": True, "arguments": {
        "registryId": "minecraft:iron_block", "machine": "compressor",
        "input": "minecraft:iron_ingot", "limit": 1}, "select": ["rows.0.inputs"]},
    {"name": "workshop_plan", "query": True, "arguments": {"orders": [{
        "registryId": "minecraft:iron_block", "count": 2,
        "route": {"$ref": "0.rows.0.route"}}]}, "select": ["orders.0.steps"]},
]
cli = r".\gtnh.cmd" if os.name == "nt" else "./gtnh"
reply = subprocess.run([cli, "run"], input=json.dumps(steps), text=True,
                       encoding="utf-8", capture_output=True)
print(json.loads(reply.stdout))
```

`$ref` 从前面步骤的完整结果取值，步骤和数组下标从 0 开始。`select` 只精简返回给调用方的字段。上例只计算，不投料。流体目标传 `registryId` 如 `fluid:oxygen`，数量用 mB。查询 `material_check` 带 `items` 时只返回所选物品的数量、手动预留和扣除保护后可用量，省略 `items` 查全部预留。

核对 `ready`、设备和原料后，用返回的计划号执行 `./gtnh act trial_batch '{"plan":"计划号","order":1,"stage":1}' press-1 60`。订单号和工序号从 1 开始。试产成功时读 `verified`、`position`、`received`、`remaining` 和 `ticks`。有余量时可用回执中的 `receipt` 调用 `finish_trial`，只在当前试产仍有效时接受。试产和续单各有独立任务号，入库时分别指定。

直接用 HTTP 时，向 `/api/v1/harness` 发送单个 `{"name":"machine_list","query":true,"arguments":{"limit":4}}`，执行动作时带 `id`。传 `{"id":"split-1"}` 查回执，传 `{}` 查当前状态。批处理、字段选择和轮询在 CLI 或 DSH 进程内完成。

**指定 GT 设备、试产和恢复**

```sh
./gtnh query quest_read '{"quest":"759"}' needs.0.task.key,needs.0.task.stock,needs.0.contents,claimed
./gtnh factory routes '{"registryId":"gregtech:gt.metaitem.99#fluid=molten.plastic","meta":874,"machine":"gt.recipe.chemicalreactor","input":"压缩空气单元","maxTier":1,"circuit":1,"count":2,"limit":1}'
./gtnh factory inspect '{"id":"inspect-1","pos":{"ref":"反应釜引用"},"registryId":"gregtech:gt.metaitem.99#fluid=molten.plastic","meta":874,"input":"压缩空气单元","count":2,"limit":1}'
```

- `routes` 查实时配方。带 `count` 时按整批展开，`required` 是直接用量，`usable` 已扣除预留，`short` 是可搬运库存缺口。非消耗品只需备一套。多种原料共用库存时标记 `shared`，由 `workshop_plan` 统一分配。概率配方的 `nominalOutput` 是标称产量。
- `inspect` 会走到指定的单方块机器开窗。按实测机型和电压筛选，`inTank` 是输入罐读数，`bring` 是需携带的 mB，`shortHere` 是这台机器计入罐存后的缺口。输入冲突看 `conflict`。换机或想刷新读数时用新巡查号。工坊仍按可搬运库存备料，巡查不锁定派工设备。
- `machine_status` 的 `euInputFaces` 表示机型允许的进电面。实际接线、覆盖板和供电情况另行核对。停机时检查 `recovery_check`、`lastTanks` 和 `ageSeconds`。缺少 `underpowered`、`stuttering` 或 `lastProgress` 时供电和进度可能尚未同步。
- 单元保持完整的 `registryId` 和 `meta`，任务需求中的 `contents.eachMb` 表示每件容量。任务库存、任务完成和领奖分别读取，查询不会提交物品或领奖。

从 `workshop_plan` 取计划号，核对工序、设备、`hot` 和 `requiresProtection`。替换示例中的计划号和箱子引用。

```sh
./gtnh factory batch '{"plan":"计划号","order":1,"stage":1,"id":"pe-01","box":{"ref":"箱子引用"},"waitSeconds":60}'
./gtnh status pe-01
./gtnh query recovery_check
```

`batch` 先核实首批实收和返还物，再以 `pe-01.rest` 续产。传 `box` 时，每段由客户端先将本段实收入箱。CLI 超时后已启动的入库仍会继续。同一客户端进程内用相同的计划号、任务号、工序和目的箱接续。终端断线、回执不明或游戏重启时先盘点，不要直接换号重下。

仅在确有中断订单且已核对现场时执行 `./gtnh factory recover '{"id":"recover-01","box":{"ref":"箱子引用"},"waitSeconds":60}'`。`accounted` 是订单已核对的总进度，`received` 是本次新增实收，`stored` 是本次实际入库。恢复首批后，按仍缺的数量重新备料。直接用 HTTP、`run` 或 DSH 时，`trial_batch`、`finish_trial`、`resume_interrupted_job` 可在 `arguments` 同级传 `storeAt`。仅接受可按件搬运的物品和已获授权的普通箱子。

**ME 终端下单**

打开允许读写的 ME 终端。用 `stock` 找到目标的 `goods`，带标签时加 `detail:true` 并把完整 `nbt` 传给 `quote`。算料、核对、提交分别执行。把下列示例里的核对号换成算料结果的 `quote`。

```sh
./gtnh ae stock '{"query":"iron","craftable":true,"limit":5}'
./gtnh ae quote '{"goods":"i:minecraft:iron_ingot:0","count":16,"id":"calc-1"}'
./gtnh ae review '{"quote":"核对号"}'
./gtnh ae submit '{"quote":"核对号","id":"send-1"}'
./gtnh ae delivery '{"quote":"核对号","waitSeconds":60}'
```

算料的 `completed` 表示已读到用料表。检查 `ready`、`blocked` 和 `missing`。提交后 `unverified` 仅表示已发出请求。回到同一终端核实 `delta`，达到所需净增量时 `reached=true`。其他玩家存取和产线消耗也会影响净增量，不能靠它证明某个 CPU 完工。失联先查提交任务号和网络，避免重复下单。

也可以用唯一任务号一次完成算料、提交和库存核对。写加工样板前用 `recipe_browser` 核对配方序号、固定工具和电路，再用 `ae draft` 查看输入和产出。

```sh
./gtnh ae open '{"pos":{"ref":"终端引用"},"face":"north","id":"term-1"}'
./gtnh ae order '{"id":"planks-1","goods":"i:minecraft:planks:0","count":2,"waitSeconds":60}'
./gtnh ae draft '{"patterns":[{"goods":"i:minecraft:iron_block:0","recipe":0}]}'
./gtnh ae encode '{"id":"blocks-1","patterns":[{"goods":"i:minecraft:iron_block:0","recipe":0}]}'
./gtnh ae close '{"openedBy":"term-1"}'
```

`order` 使用 `id.quote` 算料和 `id` 提交。库存证据见 `evidence=netStock`。遇到用料保护或算料不足时查看 `ae review`。`encode` 要求由 Agent 打开的可写样板终端，空白样板可放终端或单独放在快捷栏。终端空闲时可切换到加工模式。每张样板都核实空白消耗、编码结果和草稿清空后再处理下一张。`written` 和 `skipped` 为从 0 开始的序号。去重范围包括当前窗口、背包、本批以及调用方提供的 `installed`。编码成功后样板在背包里，仍需安装到对应的接口。

**备料、合成和尝鲜**

```sh
./gtnh query plan_craft '{"registryId":"minecraft:torch","count":4}'
./gtnh act ensure_item '{"registryId":"minecraft:torch","count":4}' torches-1 90
./gtnh query kitchen '{"detail":true}'
./gtnh query food_status '{"limit":4}'
./gtnh act taste_food '{"count":8,"fuelSlot":15,"field":{"pos":{"x":32,"y":64,"z":10},"width":3,"length":4}}' meal-1 120
./gtnh query food_status '{"limit":4}'
```

`ensure_item` 把背包补到目标量，优先用现货。要新制指定数量用 `start_craft`。用 `transfer` 从准星箱子、冰箱或橱柜按量取放，`direction` 选 `take` 或 `store`。用 `approach` 对准方块面，`use_block` 的 `rackSlot` 指定锅架挂位 0 或 1。右键后等待服务器同步该方块和命中面外侧邻格，再核对方块、工具或锅架库存变化。未收到同步时先检查现场，避免重复点击。持续使用、放置、拆除和拾取分别用 `hold_item`、`place_block`、`break_block`、`collect_drops`。

`field` 可省略，指定时先收一遍田里的成熟作物。`taste_food` 从原版和 HarvestCraft 中选能安全食用、符合 Spice of Life 计分条件且未预留的新菜，先找现货，再查可用食材和厨具能做的单道配方。`cook:false` 限制为现货。指定 `fuelSlot` 才会尝试用空烤箱和随身食材。每种只吃一份，背包消耗、永久记录和积分都核对后才增加 `eaten` 和 `pointsGained`。饱了释放控制权，可先做其他任务。用 `material_check` 查看保留量，`reserve_material` 和 `reserve_quest` 指定额外保护。尝鲜和矿处流程不切换领奖设置。

**青铜大型蒸汽矿处**

```sh
./gtnh ore
./gtnh help ore machine_status check_structure
./gtnh query machine_status
./gtnh ore '{"action":"layout","roles":["macerate","wash","hammer"],"id":"layout-1"}'
```

- 巡查返回本局注册的机型、现有工位和控制器存量。设备分开报告 `discovered`、`readable`、`controllable`、`formed` 和上次 `lastTrialVerified`。未知设备只观察。布局按现场朝向和模板生成投影，列出 `reuse` 和 `missing`。先核对建材与仓室，按游戏提示确认。
- 用 `pipes` 规划管线。每段提供两端 `from` 和 `to`、介质 `fluid` 和从库存查到的管材 `block`。蒸汽和水分别用 `steam`、`water`。施工后按端点和中间格顺序查 `line_inspection`，确认介质和支路后才用 `connect_line` 补接。
- 用 `plan` 按矿种备料。每种给 `raw`、`product` 和目标存量 `count`。下面的 Python 示例沿用上面的 `cli`，变量 `pipe`、`raw`、`product` 只传所选物品的 `registryId` 和 `meta`，两端用现场返回的 `pos`。管线投影和矿料规划分开调用。

```python
def ore(**args):
    command = {"op": "ore", "arguments": args}
    reply = subprocess.run([cli, "run"], input=json.dumps(command), text=True,
                           encoding="utf-8", capture_output=True)
    return json.loads(reply.stdout)

preview = ore(action="pipes", id="pipe-1",
              lines=[{"from": boiler, "to": steam_in, "fluid": "steam", "block": pipe}])
plan = ore(action="plan", ores=[{"raw": raw, "product": product, "count": 16}])
```

- 核对 `routes` 中的预留、可用量、在制和待取。已有可用的冶炼炉和浇铸设备时，优先试算指定矿料直接熔炼和浇铸，保留玩家指定的配方。仅 `next` 为 `cast` 的订单可以使用 `./gtnh ore '{"action":"cast","plan":"本局计划号","order":1,"id":"cast-1","waitSeconds":120}'`。投产后重新盘点和规划下一种矿。
- `./gtnh ore '{"action":"trial","plan":"本局计划号","order":1,"stage":1,"id":"ore-1","waitSeconds":120}'` 先检查控制器和仓室，只试固定产量的蒸汽多方块工序。未成形、供能不足、运行中或端口不明时停止。遇堵塞核对 `machine_status`、`trial_receipt` 和待取出料，避免重复投料。
- 有余量和验证通过的回执时，用 `./gtnh ore '{"action":"finish","receipt":"试产回执号","id":"ore-2","waitSeconds":120}'` 续单。用 `./gtnh ore '{"action":"store","task":"ore-1","box":{"x":5,"y":64,"z":3},"id":"store-1"}'` 将这笔生产实收存入指定箱子。限同一世界和维度内的普通无标签物品。每笔生产只允许发起一次入库，部分成功时先核对箱内和背包。

#### 客户端采矿

```sh
./gtnh act mine '{"query":"ore:Coal","limit":32,"torch":true}' coal-blocks 3600
./gtnh act mine_vein '{"query":"ore:Coal"}' coal-vein 3600
./gtnh query mining_status '{}'
./gtnh act mining_resume '{}' coal-resume 3600
```

前两行任选一种启动。客户端负责找矿、寻路、选工具、封洞和拾取。整脉模式始终补光，挖到行尾后回捡本行，单点模式在换目标前拾取。回捡忽略原版地狱岩、圆石和石头。命令行末尾的秒数用于本地等待。直接调 MCP 时，把 `waitSeconds` 放在参数里，可等 0 到 3600 秒。超时不会取消作业。需要继续等时，命令行用 `./gtnh wait 任务号 3600`，MCP 用 `mining_status` 并传 `waitSeconds`。等待和执行都无需模型逐步调度。

`bounds` 的东、南边界不含端点，高度含两端。`predicted=true` 表示通过种子核对到生成范围，否则使用实测同矿带外接矩形。`cleared` 包括通道和夹石，`mined` 只记目标，`areaStrikes` 记一次挖开多格的次数。`skippedBlocks` 最多列 24 个跳过位置和原因。`unsealed_opening` 表示洞口和内侧均无法封堵，已留出一格绕行，未计入 `sealed`。

确定矿脉范围后，`remainingOres.ores` 按本地化矿种名返回剩余方块数，只统计范围内天然 GT 大矿。`sampled` 和 `total` 分别是已采样和全部区块数。未采样的区块不计入数量，`cached=true` 表示部分区块在视距外，沿用上次读数。

暂停回执包含 `reason`、`next` 和 `returnTo`，分别给出原因、处理建议和暂停点。背包满时回执为 `phase=deferred`、`code=inventory_full`。卸货补给后回到该处，用新任务号调用 `mining_resume`。

#### 连续任务

向 `POST /api/v1/tool/run_plan` 提交 1 至 64 步。下面的示例在指定位置摆放公共 LV 电炉，装入电池，再按任务书推进到「基础加工」。坐标需要换成当前世界的空地。准备机器、圆石、已充电的 LV 电池和任务所需材料。

```json
{
  "jobs": [
    {"tool":"place_projection","arguments":{"x":79,"y":170,"z":45,"registryId":"gregtech:gt.blockmachines","meta":261,"publicMachine":true}},
    {"tool":"power_machine","arguments":{"x":79,"y":170,"z":45}},
    {"tool":"advance_technology","arguments":{"questId":"00000000-0000-0000-0000-000000000012"}}
  ]
}
```

收到 `started: true` 表示计划已开始。客户端自行执行、等待并核对结果，执行期间无需模型轮询。`GET /api/v1/status` 返回 `planStep`、`planSize`、`lastNotice`、`autoActive` 和 `autoClaimBestRewards`。若 `awaitingConfirmation` 为真，玩家可用 `/rts confirm` 继续，或用 `/rts cancel` 取消。`/rts full on` 开启完全授权，`/rts full off` 恢复逐次确认。外部计划不能切换授权。用 `stop_all` 或 `/rts stop` 停止，已放置或消耗的物品不会自动退回。

| 步骤或单独调用的工具 | 参数与行为 |
|---|---|
| `plan_line` | `x,y,z` 为起点。用 `graphIndex` 选择本地 Planner 图纸，或用 `steps` 指定有序的配方步骤。每步包含 `map,output`，可指定 `input,circuit,tier`，物品格式为 `registryId@meta`，流体为 `fluid:name`。使用 `preset: "lv_polyethylene"` 建造相邻的专用压缩机与反应釜，`batches` 为 0 时只建造，1 至 6 时自动试产。试产要求南北朝向、间距 1。 |
| `place_projection` | `x,y,z,registryId,meta` 指定位置和方块。可传 `width,height,length` 及 `shape`，支持 `solid`、`shell`、`walls`。用 `shape: "multiblock"` 时坐标指控制器，省略尺寸。支持确定的完整结构，如 GT 焦炉和砖高炉。仓室位置未定时停止。GT 机器默认专用，指定 `publicMachine: true` 才供日常合成使用。 |
| `power_machine` | `x,y,z` 指定公共机器。GT 电力单机保留有电的电池，回收用尽的电池。从背包或可读仓库取同电压的已充电电池，装入前核实电量。GT 小型燃煤锅炉先读水位和温度，仅在冷却停机时按需补水并点火。`count` 指定煤或木炭数量，允许 1 至 3，默认为 1。运行中不追加燃料。面板同时显示温度达到 100 °C 且开始耗水，才继续下一步。对已摆成 2×2 的 Ender IO 蓄水库，指定西北角（X、Z 最小），省略 `count`，用原版水桶补满 2,000 mB 启动槽并验证产水。 |
| `organize_storage` | 整理 `radius` 格内允许读写的仓储，默认 16 格。先归入匹配的抽屉和桶，再按用途分箱，同类尽量相邻。不可堆叠或带特殊数据的物品只在原箱整理。位置不足时估算缺少的普通单箱数。 |
| `harvest_slime_trees` | 单独调用，无参数。锁定前方 16 格内树干可见的成熟史莱姆树，用匠魂伐木斧采收并拾取，不补种。 |
| `plan_base` | 单独调用，无参数。在前方平地预览 7×9 起步基地。即使开启完全授权，也要由玩家输入 `/rts confirm` 建造或 `/rts cancel` 取消。 |
| `mine` | `query` 用空格分隔方块名、方块名@元数据或 `ore:Coal`。`limit` 是开采块数，省略时挖附近匹配方块。设 `torch:true` 自动补光。 |
| `mine_vein` | 用 `query` 选矿种，或用 `x,y,z` 指定矿石，均省略时选附近矿石。默认用匠魂大锤、开掘铲分层清空矿脉，包含夹石。可选 `limit` 限制矿石数，取 1 到 4096。 |
| `mining_status`、`mining_resume` | 查询本局最近一次采矿，或在同维度暂停点 32 格内续挖。新采矿任务、断开连接会替换或清除暂停进度。 |
| `visit_home` | 通过 `/home` 前往已设好的作业点。填写家点名称 `name`、维度 `dimension` 和脚下坐标 `x,y,z`。收到服务器定位并核对落点后才执行下一步。 |
| `return_home` | 结束采集时回基地，核实落地后执行下一步。默认保留背包，传 `unload: true` 卸下矿物等收获。仅发送本地设置的回家指令。 |
| `earthwork` | 从 `x,y,z` 沿正方向清理 `width,height,length` 内的自然地形，最多 4096 格。指定 `floor` 时用 `filler` 填平到该高度。 |
| `tend_field` | `x,y,z` 为作物层最小点，`width,length` 为范围。用 `mode: "resin"` 和 IC2 木龙头采胶，`height` 为检查的层数（1 至 5，默认 4），跳过干胶口。用 `mode: "crops"` 收割，提供 `seed,meta` 可播种。用 `mode: "trees"` 和树苗 `seed`、指定工具 `tool` 砍树补种。`passes` 默认为 1，0 表示持续工作，只能放在最后一步。 |
| `start_craft` | 指定 `registryId,meta,count` 或用 `query` 选择物品，计划核对背包新增数量。 |
| `prepare_meals` | `count` 为六种大餐各自的目标存量，默认 20。提供 `x,y,z,width,length` 时先采收这块田地。 |
| `advance_technology` | 指定 `questId` 时先完成前置任务，`limit` 默认 100。也可用 `chapterId` 推进章节，默认从开局章节开始，每次最多 8 个任务。可用 `limit` 调整到 1 至 100。是否自动领奖取决于玩家开关，初始关闭。省略 `claimRewards` 或传 `true` 沿用玩家设置，传 `false` 仅跳过本步领奖。 |

可在 `jobs` 旁添加 `sources`。客户端先数背包物品，再检查附近 64 格内允许读取的库存。只有目标物品或原料不足时才执行指定的采集动作。涉及布局的步骤要等确认后才会算料。示例中的任务需要 128 份沙子，角色会从指定区域挖够缺少的部分。

```json
{
  "jobs": [
    {"tool":"advance_technology","arguments":{"questId":"00000000-0000-0000-0000-000000000011"}}
  ],
  "sources": [
    {"registryId":"minecraft:sand","tool":"earthwork","arguments":{"x":99,"y":170,"z":36,"width":20,"length":7}}
  ]
}
```

可声明最多 32 个来源，按顺序尝试。每个来源包含掉落物的 `registryId`、可选的 `meta`、`tool` 和 `arguments`。本地来源须指定坐标，使用发起计划时的维度。支持 `earthwork` 定量采集自然地形、`mine_vein` 从露头采集一条矿脉、`tend_field` 收割一轮。采集区不接受填地指令。没有合适的来源或配方时，任务停止并显示缺口。

用 `mine_vein` 补料时，`limit` 是开采上限。按实际捡到的数量补足缺口后停止开采，再做最后一轮拾取。若需要烧炼，能烧出同一目标的不同原矿按产量合计。中途回家卸货仍计入本次收获。直接把采矿作为 `jobs` 的一步时，按给定上限开采。

在基地下单时，可给 `mine_vein` 来源指定已设置的矿点 `home`。出发前会核对背包空位、单格镐、火把和封洞材料，按需从工作区补给。落地后再按实际矿石核对采掘等级。以下示例在缺矿时前往下界铜矿，最多采 24 块。落地后自动找附近的露头，也可在 `arguments` 里指定一块距离落点 32 格以内的矿石坐标。采完自动回家卸货，重新盘点后继续原订单。矿点和基地坐标需换成自己服务器上的位置。

```json
{
  "jobs": [
    {"tool":"start_craft","arguments":{"registryId":"gregtech:gt.metaitem.01","meta":11035,"count":8}}
  ],
  "sources": [
    {
      "registryId":"gregtech:gt.metaitem.03","meta":5035,"tool":"mine_vein",
      "home":{"name":"copper","dimension":-1,"x":-41,"y":112,"z":-27},
      "arguments":{"limit":24}
    }
  ]
}
```

#### BetterQuesting 任务书

通过 `POST /api/v1/tool/<工具名>` 传入 JSON。所有操作针对当前玩家与当前世界。

| 工具 | 参数 | 用途 |
|---|---|---|
| `quest_status` | `{}`、`{"chapterId":"章节 UUID"}` 或 `{"questId":"任务 UUID"}` | 依次查询章节、任务列表、子任务进度与物品需求 |
| `quest_detect` | `{"questId":"任务 UUID"}` | 请求原生任务检测。有未完成的标准消耗项时提示使用提交接口 |
| `quest_submit` | `{"questId":"任务 UUID"}` | 对整个任务执行任务书的手动检测与提交，服务端按规则扣除对应材料 |
| `quest_checkbox` | `{"questId":"任务 UUID","taskId":0}` | 勾选指定复选框，编号取自任务详情 |

`quest.taskLogic` 为 `AND` 时需要完成所有必选子任务，为 `OR` 时只需完成一组。自动推进遇到不扣料的物品检测或制作选项时，优先尝试可备齐的一组，缺料时再换组。子任务的 `optional` 表示任务书允许跳过该项。物品检测的 `requireOnlyOneItem` 为真时，只需满足其中一种。纯维度到访任务用 `dimension` 标出目的地。若 `sources` 声明了该维度的矿点家，角色会到访、等待任务书检测后回家，后续采矿仍可使用原矿点。指定坐标、群系或建筑的探索任务留给玩家。

默认需要确认交料和勾选。收到 `awaitingConfirmation: true` 时在客户端确认。操作返回 `sent: true` 后，等服务器同步，再用 `quest_status` 查看 `complete`、`claimed` 和物品进度。只读查询不会触发提交。

`advance_technology` 单独遵守客户端的「主动领取最佳奖励」设置。只有玩家可以通过设置或 `/rts rewards on`、`/rts rewards off` 切换。完全授权和外部计划均不能覆盖关闭状态。开启后自动领取固定物品，可同时包含非负经验奖励。单组选项只有在能补缺且有唯一最佳选择时才会自动选择，收到相同选项的服务器回传后再领奖。并列、均无用、背包空格不足、含多组选项或其他效果时，整项留给玩家。`quest_detect`、`quest_submit` 和 `quest_checkbox` 不代领。

### 5. 模组工具发现与直调（可供 UI 工具面板/调试器/快捷宏使用）

```java
List<AiUiApi.ToolDescriptor> tools = ai.getAvailableTools(); // name, description, parametersSchemaJson
String rawOpenAiSchema = ai.getOpenAiToolsJsonString();
String jsonResult = ai.executeToolSync("get_status", new JsonObject());
ai.executeToolAsync("start_craft", argsJson, resJson -> { /* client thread */ });
```

---

## 三、合成、搜索、库存、队列与站点：`RtsUiApi.crafting()` (`CraftingUiApi`)

| 方法 | 说明 |
|---|---|
| `searchItems(String query, int limit)` | 中英文/注册 ID 模糊搜索 GTNH 全部可合成物品 + 库存物品，返回 `List<ItemSearchResult>`（含 `ItemKey`, `craftable`, `stock`, `iconStack`） |
| `resolveExactItem(String registryId, int meta)` | 精确解析 `registryId@meta`（支持 `fluid:`）为 `ItemKey` |
| `queryStock(String filterQuery, int limit)` | 查询玩家背包 + AE2 + 合法可读箱子合并库存，返回 `List<StockEntry>` |
| `getAvailableStockMap()` | 返回完整 `Map<ItemKey, Integer>` 库存快照 |
| `planCraft(ItemKey target, int count)` | 预览多阶段合成树 `ProductionPlan`（不启动执行，含 `stages` 与 `missing` 缺料明细） |
| `startCraft(ItemKey target, int count)` / `startCraftByQuery(query, count)` / `startCraftByRegistryId(id, meta, count)` | 启动多阶段自动合成 |
| `getActiveJob()` / `setPauseNewDispatches(boolean)` / `isRunningQueue()` | 当前执行中的合成任务详情快照 & 暂停派发新机器开关 |
| `getQueueEntries()` / `getSelectedQueueIndex()` / `setSelectedQueueIndex(idx)` | 生产队列条目与选中项 |
| `addToQueue(key, delta)` / `setOrAddQueueEntry(key, count)` / `adjustQueueCount(idx, delta)` / `removeQueueEntry(idx)` / `clearQueue()` | 队列增删改 |
| `scanAndReplanQueue()` / `startQueueAll()` / `startQueueEntry(idx)` | 重扫基地并重规划队列 / 启动队列执行 |
| `pinRecipe(item, machineOrRecipeId)` / `clearPinnedRecipes()` / `getPinnedRecipes()` | 钉选/清空特定物品的指定配方或机器 |
| `scanStationsAroundPlayer()` / `getStationsSortedByDistance()` / `getStationsByType(StationType)` | 扫描与获取基地站点（每条 `StationSnapshot` 含距离、黑/白名单状态、缓存状态） |
| `walkToStation(pos)` / `cleanupMachine(pos)` | 寻路前往站点 / 清理机器残留物品与流体（保留编程电路） |
| `fetchFromStorage(key, count)` / `putItemIntoContainer(pos, key, count)` / `depositSurplusToChest(freeSlots)` | 取料 / 放料 / 自动整理背包存仓 |
| `startStorageIndex(forceRefreshWireless)` / `clearStorageCache(deleteDiskFile)` / `getCachedStorageCount()` / `hasLinkedAe2WirelessTerminal()` | 存储箱子索引、缓存管理与 AE2 无线终端状态 |

---

## 四、仓储读取范围与存档兼容接口

`RtsUiApi.storage()` 提供 `StorageUiApi`。下表中的旧过滤接口供已有存档和调用方使用。工作区只提供移除、恢复和限定基地范围。不要用存档字段生成点选菜单。

| 方法 | 说明 |
|---|---|
| `getConfig()` | 获取 `StorageConfigSnapshot`（当前模式、水平半径、垂直限高、全部开关、白/黑名单方块与区域列表、当前可读箱子数） |
| `setFilterMode(StorageFilterMode)` / `cycleFilterMode()` | 切换 `BLACKLIST` / `WHITELIST` / `HYBRID`（立即生效并持久化） |
| `setHorizontalRadius(int)` / `adjustHorizontalRadius(int delta)` | 调整水平/球形半径（`4..256`） |
| `setVerticalRadius(int)` / `adjustVerticalRadius(int delta)` | 调整垂直高度限制（`0`=球形，`1..128`=圆柱限高） |
| `setWhitelistRespectsRange(boolean)` | 白名单模式是否受范围限制 |
| `setHybridIncludeInRange(boolean)` | 混合模式策略：`false`=白名单大区+黑名单抠洞，`true`=范围内非黑名单+范围外白名单 |
| `setAllowAe2InWhitelistMode(boolean)` | 白名单模式下是否允许读取 AE2 无线终端 |
| `toggleWhitelistBlock(pos)` / `addWhitelistBlock(pos)` / `removeWhitelistBlock(pos)` | 切换、添加或移除一格白名单，框内也只改这一格 |
| `toggleBlacklistBlock(pos)` / `addBlacklistBlock(pos)` / `removeBlacklistBlock(pos)` | 切换、添加或移除一格仓储黑名单，框内也只改这一格 |
| `clearStorageBlock(pos)` / `clearLookedBlockLists()` | 清除指定坐标或准星所指一格的仓储标记。保留存取方向、被动保护与产线设置 |
| `addWhitelistRegion(label, c1, c2)` / `addBlacklistRegion(label, c1, c2)` | 单格和框选均以后一次标记为准。两种名单相交时，仅替换交集，剩余部分按原名保存为子框 |
| `removeWhitelistRegion(index)` / `removeBlacklistRegion(index)` | 删除列表中指定的一个区域 |
| `removeWhitelistRegionAt(pos)` / `removeBlacklistRegionAt(pos)` | 整体删除包含该坐标的所有同色区域。单格清除请使用 `clearStorageBlock` |
| `clearWhitelist()` / `clearBlacklist()` | 清空对应名单中的单格与区域 |
| `isWhitelistCovered()` | 旧名单重叠时保留黑名单。黑名单覆盖最后一格白名单后，默认混合模式仍限制范围扫描，直到重新标白或主动清空白名单 |
| `isStorageReadable(pos)` / `isInWhitelist(pos)` / `isInBlacklist(pos)` | 查询单个坐标当前读写权限 |
| `toggleLookedBlockWhitelist()` / `toggleLookedBlockBlacklist()` | 准星指向箱子一键加入/移出白名单或黑名单 |
| `getPassiveBlockedBlocks()` / `getPassiveBlockedRegions()` / `togglePassiveBlock(pos)` / `addPassiveBlock(pos)` / `removePassiveBlock(pos)` / `addPassiveRegion(label, c1, c2)` / `removePassiveRegionAt(pos)` / `clearPassiveRegions()` | 被动产线保护黑名单管理 |

---

## 五、RTS 投影、AE2 直拉与全息多方块：`RtsUiApi.projection()` (`ProjectionUiApi`)

| 方法 | 说明 |
|---|---|
| `getStatus()` / `getAllProjections()` | 获取投影全局开关/统计快照与全部幽灵投影条目列表 |
| `setProjectionModeEnabled(bool)` / `toggleProjectionMode()` | 投影模式开关 |
| `setAutoBuildEnabled(bool)` / `toggleAutoBuild()` | 自动建造开关 |
| `setUseAe2DirectPickBlock(bool)` | AE2 无线终端零 GUI 直拉方块开关（持久化） |
| `setUseStructureLibAutoBuild(bool)` | GT 多方块控制器放置后自动触发全息投影仪 + AE2 建造开关（持久化） |
| `setPlacementFacing(ForgeDirection)` / `rotatePlacementFacing(quarterTurns)` | 默认放置朝向控制 |
| `addProjection(pos, keyOrStack, facing, groupLabel)` / `rotateProjection(pos, turns)` / `removeProjection(pos)` / `removeProjectionsIn(positions)` | 添加、旋转、删除幽灵投影 |
| `clearAll()` / `clearFailed()` / `retryFailed()` / `undoLastAction()` | 清空、清理失败项、重试失败项、撤销操作 |
| `startStructureLibAutoBuild(controllerPos, maxClicks)` / `startStructureLibAutoBuildLookedBlock(maxClicks)` | 手动对指定坐标或准星指向的 GT 多方块控制器一键触发全息自动建造 |

---

## 六、安全拆除队列：`RtsUiApi.demolition()` (`DemolitionUiApi`)

| 方法 | 说明 |
|---|---|
| `getStatus()` / `getAllTargets()` | 获取拆除状态快照（开关、防 3x3、破后冷却 tick、队列长度）与全部待拆目标 |
| `setAutoDemolishEnabled(bool)` / `toggleAutoDemolish()` | 自动拆除队列执行开关 |
| `setAvoidAoETools(bool)` / `setPostBreakCooldownTicks(int 0..10)` | 禁用 3x3/AoE 工具与破后安全停顿 tick（持久化） |
| `addBlock(pos)` / `addBox(c1, c2)` / `addConnectedSameBlock(seed, maxBlocks)` | 添加单格 / 3D 区域 / 同类连锁方块到安全拆除队列 |
| `removeTarget(pos)` / `clearAll()` / `retryFailed()` / `undoLastAdd()` | 移除 / 清空 / 重试 / 撤销 |
| `mineSingleBlockNow(pos)` | 立即按 GTNH 工具匹配精确拆除单个方块 |

---

## 七、特色自动化子系统接口

### 1. CropsNH 农业杂交与提属性：`RtsUiApi.crops()` (`CropsUiApi`)
- `isAvailable()` / `getStatus()` -> `CropsStatusSnapshot`
- `previewOrder(CropPageState selection)` 返回多田预览。第一次可能正在计算，随后读取缓存。用 `details` 显示步骤和本轮用料，用 `warnings` 显示缺口。`reachable` 只表示能推导出品种路线，开工还要核对具体位置、材料和光照。
- `previewMutation(String targetCrop, String optionalZoneId)` 保留单田预览入口。
- `CropPageState.fields(store)` 返回勾选的农田，按优先田排在前面。`selectedMode()` 可为 `SEED`、`IMPROVE`、`BULK` 或 `LEVEL`。
- `CropsNhAutoController.get().startOrder(fields, selection)` 按选定模式启动。`pauseBreeding()` 保留进度，`resumeBreeding()` 按当前田况恢复，`stop()` 取消任务并清除断点。
- `startAutoMutation(targetCrop)` / `startStatLeveling(cropId, maxGr, maxGa, maxRe)`
- `startAutoMutationInZone(zone, targetCrop, alsoStatLevelAfter, maxGr, maxGa, maxRe)` / `startAutoStatLevelInZone(...)` / `startAutoFarmInZoneId(...)`
- `stop()`
- 农田区管理：`getAllZones()` / `getZone(id)` / `findZoneContaining(pos)` / `createAndSaveZone(id, name, x1, z1, x2, z2, cropY, underSoil)` / `removeZone(id)` / `getAllLiveMutations()`

### 2. 林业养蜂：`RtsUiApi.bees()` (`BeesUiApi`)
- `isAvailable()` / `getStatus()` -> `BeesStatusSnapshot`
- `startBreeding(String targetSpecies)` / `stop()`
- `findNearbyApiaries(int radius)` / `getAllLiveMutations()`

### 3. 农业与魔法中的附加功能

#### 神秘时代 `RtsUiApi.tc4()`

- `getAspectMaterials()` 读取当前玩家的要素注册表和可用库存。用 `snapshot.rows(tag)` 取得按单件含量降序排列的材料，`loading()` 表示还在分帧读取。没有库存的已选材料仍可取消。
- `setAspectMaterial(tag, key, selected)` 只改变当前要素的勾选。坩埚和蒸馏共用选择，默认不授权。投料必须对应仍有缺口且已获准的要素，同件物品的其他产出一并抵扣。自动选料优先减少消耗件数，件数相同再比较剩余要素。
- `getCrucibleRecipes(includeLocked)`、`scanNearbyCrucibles()`、`previewCrucibleFeed(recipe, count, pot)`、`startCrucible(recipe, count, pos)` 支持普通炼金和倍矿。达标后只用锅内现成的要素、水和背包或可用仓库中的催化剂加做整份，成品数可能大于目标。
- `getInfusionRecipes(includeLocked)`、`scanNearbyMatrices()`、`previewInfusionFeed(recipe, pos)`、`startInfusion(recipe, count, pos)` 用于注魔。优先利用可用源质。蒸馏副产物可装进普通罐或每支 8 点的安瓿。补罐会检查实际配方、研究、工作台和法杖，临时补料期间 `getStatus().infusionActive` 保持为真。
- `solveOpenResearchTable()` 处理已打开的研究台。坩埚与注魔分别支持暂停、继续和停止。

#### 植物魔法 `RtsUiApi.botania()`

入口为工具 → 农业与魔法 → 植物魔法。使用独立控制器，配方不写入终端或样板。

- `isAvailable()`、`getRecipes(kind)` 和 `scanNearby(kind)` 查询当前模组和许可设备。支持花药台、魔力池注魔、符文祭坛、泰拉凝聚板、白雏菊净化。
- `start(recipe, count, preferred)` 按目标成品数执行，传入 `null` 可自动选择设备。若指定了具体设备，设备失效时不会自动换台。
- `getStatus()`、`pause()`、`resume()` 和 `stop()` 用于查询和控制任务。玩家需提前建好结构并为耗魔设备提供魔力。白雏菊仅采集本轮放置的材料转化出的方块，放水需要封闭空位，完整采集雪块或冰需要单格精准采集工具。

### 4. OreSim 矿脉/油田预测与自动挖矿：`RtsUiApi.oresim()` (`OreSimUiApi`)
- `getStatus()` -> `OreSimStatusSnapshot`
- `parseAndApplySeed(raw, persist)` 返回输入和核验结果。普通整数按完整世界种子处理，`S48=值` 仅供本次矿脉预测使用。输入与地形或已探明矿脉冲突时保留原值。
- `setWorldSeed(long seed, boolean persist)` 设置完整种子。`clearSeed()` 清除当前值，`tryAutoDetectSingleplayerSeed()` 尝试读取单人存档种子。
- 预测：`findNearestVeins(query, radiusChunks, maxResults)` / `findNearestOilFields(query, radiusRegions, maxResults)`
- 自动挖矿：`startMineNearestVein(query, radiusChunks)` / `startMineVein(VeinRoll, fallbackQuery)` / `stopMiner()`
- ESP 配置：`setEspEnabled` / `setEspStyle` / `setEspRangeBlocks` / `setShowVeinCenters` / `setShowFluidFields` / `setShowAllVeinsInEsp` / `toggleVeinEsp` / `setVeinEspEnabled` / `getEnabledVeins` / `enableAllVeins` / `disableAllVeins`

### 5. 产线管理：`RtsUiApi.lines()` (`ProductionLineUiApi`)
- `getAllLines()` / `getLinesByMode(Mode)` / `getLine(id)` / `nextUniqueId(prefix)`
- `putLine(ProductionLine)` / `setLineEnabled(id, enabled)` / `toggleLineEnabled(id)` / `removeLine(id)`
- 工作区使用 `StorageAccessConfig.setRemoved(positions, storage, removed)` 和 `setRemovedArea(region, storage, removed)` 管理移除与恢复。`storage=true` 指仓储。`setWorkRadius(radius)` 同时调整机器和仓储范围。保留旧名单接口兼容历史配置。
- `UnifiedBindDraft.select(context, mode, label, callback)` 一次只执行页面指定的动作。普通视角和俯视共用草稿。`Tab` 切换视角，`Enter` 确认并提交坐标，`Esc` 取消。只有多方块修正与独立外置 IO 需要在两个步骤之间切换。
- `RegionAction` 统一工作区和俯视工具里的移除、恢复操作。`RegionDrawDraft` 处理基地范围、产线和农田。选区不会切换到其他用途。
- 产线编辑器收到坐标后更新 `FacilityDraft`。`draft.validate(...)` 检查设备、同组控制器、端口、大箱另一半、范围冲突以及每批投入和产出。`draft.build()` 根据设备和实际物料生成 `ProductionLine`。
- `ProductionLine.Setup` 保存管道供液、常驻工具、限定产物、编程电路、废液处理和同组控制器。`PortBinding.tank` 指实体储罐，`itemsOnly` 指只传物品。机器未指定的通道可以直接操作。`MultiblockBinding.overrides()` 表示手动修正的仓室类别。
- `putLine(line, draft.corrections)` 同时提交产线和仓室更改。只修正仓室时可以保留普通机器身份。运行时通过 `ProductionLineStore.forEditing()` 展示待生效的修改，实际派工仍读取当前已生效定义。`pending(id)` 表示等待应用。暂停保留占用，删除释放占用。
- 旧三点接口 `RegionDrawDraft.beginProductionLine`、`pickMachineIo`、`commitActive` 和区域重划仍可使用。新交互见[工作区与产线](docs/workspace.md)。

### 6. 匠魂工具：`RtsUiApi.tinkers()` (`TinkersUiApi`)
- `isAvailable()` / `isSmelteryAvailable()`
- `getAvailableTools()` / `getAvailableMaterials()` / `getMaterialSpec(id)`
- `buildCustomToolKey(...)` / `buildCustomToolStack(...)`
- `queueCustomTool(..., count)` 和 `craftCustomToolNow(..., count)` 默认优先换件，每单升级一把。没有同类工具时按数量新造。
- `candidates(tool)` 获取背包中的同类工具快照，`preferred(choices)` 优先选手持或唯一一把。有多把且没有手持时由玩家选定。
- `submit(tool, materials, count, original, createNew, now)` 传入四个槽位的材质 ID 和选定的原工具快照。`createNew=true` 明确新造，`now=true` 立即启动。旧工具失效时换件请求会失败。

### 7. 世界导航与交互：`RtsUiApi.world()` (`WorldNavUiApi`)
- `isInWorld()` / `getPlayerFeet()` / `getLookedBlockPos()` / `getCurrentDimensionId()`
- `walkTo(pos, range)` / `wrenchConnect(pos, sides)` / `useItemOnBlock(pos, itemKey, times, side)`
- `isRtsCameraEnabled()` / `toggleRtsCamera()`

### 8. 运行时模组设置：`RtsUiApi.config()` (`ConfigUiApi`)
- `getSnapshot()` -> `RuntimeConfigSnapshot`
- 全部 Setter 自动调用 `RtsConfig.save()`：`setStationScanRadius` / `setClickCooldownTicks` / `setMachineWaitTimeoutTicks` / `setMachineStallTimeoutTicks` / `setUseAe2DirectPickBlock` / `setUseStructureLibAutoBuild` / `setAvoidAoEToolsForDemolition` / `setDemolitionPostBreakCooldownTicks` / `setAllowPathBreakBlocks` / `setAllowPathPlaceBlocks` / `setAllowSprint` / `setFreeLook` / `setShowHud` / `setRenderPath` / `setToolMinDurability`
