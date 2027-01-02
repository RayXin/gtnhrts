# 用 DeepSeek Harness 操作 GTNH

在 Minecraft 里对准一排箱子，在 DeepSeek Harness（DSH）里说“把这片仓库按种类分箱，圆石多就用抽屉，扩建前给我看投影”。DSH 负责对话和规划，GTNH RTS 负责读取现场、控制角色、显示投影和报告进度。游戏里不用再填模型地址和 API Key。

## 接入桌面版

使用本仓库配套的 GTNH RTS 客户端和同机 DeepSeek Harness 0.4.0-rc.1。插件使用 `/api/v1/harness` 和带 `queries` 的 `/api/v1/tools`，客户端和插件需一起更新。先启动过一次 DSH 桌面版，让它创建自己的配置。用桌面版随附的命令将本地插件加入 `desktop`。macOS 在仓库根目录运行下面的命令。

```sh
DSH="/Applications/DeepSeek Harness.app/Contents/Resources/runtime/cli/bin/dsh"
"$DSH" plugin --profile desktop add "link:$PWD/plugins/dsh-gtnhrts"
```

这是本地链接，使用期间保留插件目录。完全退出再打开 DSH。要移除时，使用同一条命令把 `add "link:$PWD/plugins/dsh-gtnhrts"` 换成 `remove dsh-gtnhrts`。

在游戏里按 **B → 设置 → AI 助手 → 本机访问**，开启本地接口并进入世界。插件只连接本机 `127.0.0.1`，默认端口 `25575`。自定义端口时给 DSH 进程设置 `GTNH_RTS_PORT`。建议在游戏里设置访问令牌，再把相同的值放入 DSH 进程的 `GTNH_RTS_TOKEN` 环境变量。令牌留空时，本机程序无需验证就能访问游戏。不要把令牌发给模型。

插件只在工具调用时联系游戏。DSH 会把工具结果用于会话，可能包含位置、物品名称、库存和任务进度。可执行的操作以正在运行的模组返回的清单为准。

## 在 DSH 里怎么说

进存档后先说“只查看游戏，告诉我手里拿着什么、面前是什么、有没有作业”。单人游戏切窗口时如果自动暂停，回到游戏按 **F3 + P** 切换失焦暂停，再退出暂停菜单。关闭后切窗口时怪物仍会活动。

| 你可以这样说 | 助手怎么做 |
|---|---|
| 把眼前这批史莱姆树砍掉 | 使用匠魂伐木斧，锁定前方 16 格内能看到的成熟树干，逐棵核对。 |
| 给我在附近找块平地，画个起步基地 | 查看地形和朝向，投影功能区、设备和通道。输入 `/rts confirm` 施工，或 `/rts cancel` 取消。 |
| 按用途整理这间仓库，别动机器旁的缓存箱。能用空抽屉，花钻石先告诉我 | 巡查、按格数分组，同类尽量相邻。比较普通箱、铁箱、金箱、钻石箱与抽屉的用量和制作条件。材料获准后可制作，再投影、确认放置、重新盘点和分箱。 |
| 看看离 LV 还差什么，比较路线，先用出料口现成的，别领奖 | 读本局 BetterQuesting 任务进度，查[对应配方](https://dacurse.github.io/gtnh-recipe-browser/?version=2.9.3-v7-ref8e048809b6)，分开列背包、库存、在制和待取。队友完成前置后复查。 |
| 对照 Planner 图纸看看车间还缺什么，能复用的就复用 | 按机型、距离和电路核对附近空闲公用工位。新建部分按结构占地和控制器位置找空地。 |
| 每十分钟要一批线缆，先做一批，验收后再继续 | 合并订单，估算台数、耗电和余料。试产记录实际交付、容器和用时。等待加工时能给空闲公用机插单。 |
| 按右边那台设置左边的压缩机，先列差异 | 开窗巡查，检查型号、余料和覆盖板，修改后重新开窗核实。可按本次连接内的备份恢复配置。 |
| 查这片 AE 为什么掉线，给缺少的加工样板补上 | 扫描已加载线缆和隧道，按可见样板、CPU、合成依赖和接口阻挡模式排查。打开加工样板终端、放入空白样板后可逐张核对并写入。 |
| 把供电和两种流体分开走，标出可能误连的位置 | 三维寻路，绕过维护位和既有管线。可按实际参数核算线损、启动次序。选择材料并确认施工后，逐格检查 GT 管线，用剪线钳或扳手补接断开的面。 |
| 按现有的乙烯规划塑料、柴油和润滑油 | 巡查可用机器，按独立罐核算补液、空单元、气源和回收。按工艺顺序核算启动料与净耗，估算副产物多久堵住出口。 |
| 从缺铁算起，找近的已探明矿脉，别消耗任务原矿 | 核算有效库存和加工路线，列出概率副产、工具、背包空间与往返距离。树脂、林场和作物可以按缺口采到够用为止。 |
| 把下界补给箱里的火把补到 64，顺便检查回程装备 | 对照背包和装备列清单，开箱核实来源和目的箱已有的数量，只补差额。 |
| 橡胶少于 64 时补到 256，留足电，异常了告诉我 | 本局在补货地点附近、角色空闲时检查库存。扣掉在途和待取数量。可指定最低储能、出料箱和沿线区块。离开世界、切换维度或主动停止会清除补货规则。 |

**紧急停止** 可以在游戏里输入 `/rts stop`，或让 DSH “停止游戏里的全部作业”。直接中断对话只会结束等待。已消耗的物品不会退回。失联后先查任务、实物和收发记录，再决定是否恢复。

**主动领取最佳奖励** 默认关闭，完全授权也不会改变。明确要求后可在 DSH 切换，或在游戏中用 `/rts rewards on` 和 `/rts rewards off`。这是跨存档的客户端设置。无合适选项、并列或背包空间不足时留给玩家。

## 工具和边界

默认只注册六个工具。`gtnh_tools` 按关键词找动作，传 `names` 看参数。`gtnh_query` 查数据，`gtnh_act` 执行，`gtnh_status` 传 `task` 查进度，`gtnh_stop` 停止。`gtnh_plan` 调用下面的组合操作，例如 `{"name":"gtnh_ore","arguments":{"action":"inspect"}}`。这些名称也能用 `gtnh_tools` 查参数。

普通动作和[命令行](../../UI_API_REFERENCE.md#minecraft-harness)共用同一份回执。用 `id` 标识一次下单，`waitSeconds` 在本地等待。查询可传 `select`、`until`。断线或超时先查原任务号。位置和物品从准星、工位和现场扫描中取。

- 采矿用 `gtnh_act` 调 `mine` 或 `mine_vein`，例如 `{"name":"mine_vein","arguments":{"query":"ore:Coal"},"id":"coal-1","waitSeconds":3600}`。客户端自己寻路、封洞和拾取。背包满时按回执卸货并返回矿点，调用 `mining_resume`。整脉模式到行尾回捡，忽略地狱岩、圆石和石头。用 `gtnh_query` 调 `mining_status` 看开采进度和暂停原因。
- `gtnh_ore` 用 `inspect` 查蒸汽矿处，`layout` 复用或投影设备，`pipes` 规划水和蒸汽，`plan` 分矿种备料，`cast` 匠魂直接熔铸，`trial` 试产，`finish` 按实收续单，`store` 按生产任务号入库。
- `gtnh_storage` 用 `survey` 巡查、`inspect` 估算、`craft` 制作、`preview` 投影、`sort` 整理。选定范围时每步都带 `positions`。允许使用空单格抽屉时，盘点与整理均传 `option=drawer`。已有抽屉按模板匹配。带额外数据的物品和不可堆叠物品只在原箱整理。不拆除旧箱或覆盖既有筛选。
- `gtnh_quest` 用 `chapters` 查章节、`read` 查单个任务的进度和奖励、`search` 查进度，`plan` 比路线，`supplies` 展开备料，`start` 按任务书推进。通配耐久或材料单独核实。无需导入任务文件。配方索引对应 GTNH 2.9.3，实际能否执行还需核对游戏配方和设备。
- `gtnh_factory` 用 `routes` 带 `count` 算直接用料，`inspect` 走到指定机器查罐存和缺口。用 `batch` 带 `id`、`plan` 和可选的 `box` 核实首批、续产和实际入库。中断后先查 `recovery_check`，再用 `recover` 处理在途物资。模组只保留最近一张生产计划，重新规划后使用新计划号。改配置先 `machine_visit`、`machine_diff`，再用一次性预览号调用 `configure_machines`。运行中、残留冲突和专线设备会拦下操作。
- [`gtnh_scene` 现场规划与 3D 预览](scene/README.md) 用 `capture` 只读取景，`inspect` 查空地和障碍，`plan` 离线出图、按组改稿，`compare` 比较两稿。聊天确认只选定方案。
- `gtnh_blueprint` 用 `plan` 按指定的相对坐标、旋转、镜像和重复间距统计部件，`preview` 提交游戏内预览。
- `gtnh_ae` 用 `open` 打开指定面的终端，`close` 只关闭对应 `openedBy` 的窗口。`order` 传唯一 `id` 算料、下单和核对库存净增量。`encode` 传唯一 `id` 和 `patterns` 写加工样板，空白样板放终端或快捷栏，编码结果在背包。在打开的终端用 `stock` 查库存、`quote` 算料、`review` 核对。用核对号 `submit` 一次，`delivery` 看同一终端的净增量。致密线用量可能是区间。隧道频率不全时，对准隧道等 Waila 显示后再次扫描。分组按可见线段，跨区块或无线桥需要核实。CPU 排班和回网分析是建议。写样板前确认机器、电路、催化剂和网络中不可见的旧样板。
- `gtnh_engineering` 输出线路标记、结构逐层差异和供电检查。用 `route` 看走向、`preview` 预览施工、`inspect` 复查、`connect` 补接已核对的线路。开工前核实电压、流体和已有支路。启动顺序可生成空闲工位的开关预览。没有可靠模板、仓室未指定、线路只有示意标记时不能当作已建成。
- `gtnh_chemistry` 的 `visit` 会移动角色，`refinery` 和 `balance` 用于核算。看不到的出口、泵和阀门须到现场核实。不会按估算自动开阀。
- `gtnh_logistics` 按已发现的矿点、装备和物资做准备。装箱时指定目的箱和来源箱，使用可堆叠的普通物品。氧气、燃料和回程方式仍需核对。

## 开发验证

插件通过 [DSH 工具注册表](https://github.com/deepseek-ai/deepseek-harness/blob/master/packages/core/tools/README.zh.md) 接入，详细动作见[模组本地接口](../../UI_API_REFERENCE.md)。下列测试使用本地 SDK、临时配置和测试数据，无需登录模型服务。先将 `DSH` 设为上文的命令路径。

```sh
node --test plugins/dsh-gtnhrts/test/*.test.mjs
DSH_TEST_CLI="$DSH" GTNH_TEST_NODE="$(command -v node)" ./gradlew --offline test
```
