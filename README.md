<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-dark.svg">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/hero-light.svg">
    <img src="docs/images/hero-dark.svg" width="100%" alt="GTNH RTS Commander — 按 B 选好成品和数量，角色自动翻箱、加工并收货的 GTNH 客户端模组">
  </picture>
</p>

<p align="center">
  <a href="https://github.com/2941037313/gtnhrts/releases/latest"><img src="https://img.shields.io/github/v/release/2941037313/gtnhrts?style=flat-square&label=%E6%AD%A3%E5%BC%8F%E7%89%88&color=0863AF" alt="最新正式版"></a>
  <a href="https://github.com/2941037313/gtnhrts/releases"><img src="https://img.shields.io/github/downloads/2941037313/gtnhrts/total?style=flat-square&label=%E4%B8%8B%E8%BD%BD%E9%87%8F&color=168A65" alt="总下载量"></a>
  <img src="https://img.shields.io/badge/GTNH-2.9.x%20%7C%20MC%201.7.10-4EA4F5?style=flat-square" alt="适用于 Minecraft 1.7.10 与 GTNH 2.9.x">
  <a href="https://github.com/2941037313/gtnhrts/actions/workflows/ci.yml?query=branch%3Anew"><img src="https://img.shields.io/github/actions/workflow/status/2941037313/gtnhrts/ci.yml?branch=new&style=flat-square&label=%E6%9E%84%E5%BB%BA" alt="new 分支构建状态"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-LGPL--3.0-516174?style=flat-square" alt="LGPL-3.0 协议"></a>
</p>

<p align="center">
  <a href="https://github.com/2941037313/gtnhrts/releases/latest"><strong>下载正式版</strong></a> ·
  <a href="#界面预览">界面预览</a> ·
  <a href="#怎么安装">怎么安装</a> ·
  <a href="#第一次合成">第一次合成</a> ·
  <a href="docs/main-build.md">玩家手册</a> ·
  <a href="docs/workspace.md">工作区和产线</a> ·
  <a href="docs/commander-themes.md">界面主题</a> ·
  <a href="https://github.com/2941037313/gtnhrts/issues/new/choose">反馈问题</a>
</p>

**GTNH RTS 是个帮你自动合成和建造的客户端模组。** 想做一组电路板，材料却散在好几个箱子里？按 **B** 选好成品、填上数量，角色就会去翻箱取料、做零件、给机器投料，再把成品收回来。卡在哪一步，点开任务就能看。

---

## 界面预览

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/showcase-home-dark.png">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/showcase-home-light.png">
    <img src="docs/images/showcase-home-dark.png" width="100%" alt="GTNH RTS Commander 新版总览界面：左侧线性图标导航，上方查看合成队列与最近合成，下方快速下单">
  </picture>
</p>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/images/showcase-recipe-tree.png" width="100%" alt="新版合成树界面：展示原料、成品、工作台与缺口提示，支持 8/16/32/64 快捷设数"><br>
      <strong>合成树</strong>：原料、成品与缺口一目了然，快捷调整数量
    </td>
    <td width="50%" align="center">
      <img src="docs/images/showcase-pattern-edit.png" width="100%" alt="新版样板左右分栏编辑界面：左侧切换样板，右侧直接调整配方与用料"><br>
      <strong>样板分栏编辑</strong>：左侧随时切换样板，右侧直接改配方
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/images/showcase-veins.png" width="100%" alt="世界探索界面：集中查看矿脉、油田、结构、群系与种子反推"><br>
      <strong>世界探索</strong>：矿脉、油田、结构、群系与种子反推
    </td>
    <td width="50%" align="center">
      <img src="docs/images/showcase-stoneborn.png" width="100%" alt="STONEBORN 暗色主题总览界面，内置经典暗色、STONEBORN、CozyUI+ 与晴空浅色四套主题"><br>
      <strong>四套内置主题</strong>：经典暗色、STONEBORN、CozyUI+ 与晴空浅色
    </td>
  </tr>
</table>

---

## 怎么安装

> [!NOTE]
> 适用于 **Minecraft 1.7.10 和 GT New Horizons 2.9.x**（LWJGL3ify，Java 17–26）。只装在自己的客户端，服务器不用装。联机前请先确认服务器允许使用自动化模组。

1. 退出游戏，下载 [gtnhrts-0.2.0.jar](https://github.com/2941037313/gtnhrts/releases/download/v0.2.0/gtnhrts-0.2.0.jar)。保留整合包里的 **ModularUI2**。
2. 在启动器里打开整合包的游戏目录，把旧版 gtnhrts 移出 `mods`，再把新 JAR 放进去。只留一份。
3. 进世界，关掉背包和聊天框，按 **B**。没反应就去 **选项 → 控制**，找到 **GTNH RTS**，把冲突的按键换掉。

以下操作针对当前源码。使用正式版的玩家可查看 [v0.2.0 操作指南](https://github.com/2941037313/gtnhrts/blob/v0.2.0/docs/main-build.md)、[更新说明](docs/releases/v0.2.0.md) 或[更早版本的手册](docs/guide.md)。

---

## 第一次合成

先做 **1 个熔炉**。把工作台放在角色能走到的地方，准备 8 个圆石，给背包留一个空位。装有 ServerUtilities 时，工作台和要用的箱子都要放在[本队认领区块](docs/workspace.md#扫描范围)里，等领地同步后再开始。

1. 圆石在箱子里时，按 **B → 库存 → 检查库存**。角色会走过去开箱。材料都在背包里可以跳过。
2. 在 **样板** 点 **＋**，搜「熔炉」，中键点熔炉，填 **1**。也可以直接点 NEI 配方旁的 **＋**。在 **合成预览** 核对材料、缺口和预计用时，再点 **开始合成**。队列已有任务时，新单排在最后。
3. 在 **总览** 点队列里的物品查看合成树，点数量修改订单总量，点箭头上移或下移。右键可置顶、置底或移除。已开工的订单也能改总量，已经投料的批次会收完。回到游戏画面按 **P** 暂停或继续，**Shift + P** 停止任务。

- **管理样板**：在 **样板** 网格里，左键选中后在右侧编辑，点左侧其他样板即可切换，中键打开合成预览，右键可以编辑合成树、暂停或恢复样板、删除样板。给 NEI 里能识别的配方点爱心也会生成样板，取消爱心不影响手动保存的样板。
- **外观与做法策略**：**设置 → 外观** 可以调整格子大小、合并库存和样板，或切换到蓝白配色的 **晴空**。**设置 → 合成** 默认选择 **仅样板**，缺少做法时需要手选。希望系统自动补全做法时，改为 **样板优先**。[了解如何指定材料和保存样板](docs/main-build.md#挑选和保存做法)

> [!TIP]
> 切换页面或关窗重开后，**合成树** 会记住上次打开的做法、手选材料和数量。退出存档或断开服务器后会清空这份临时记忆。想留到下次登录，用 **保存样板**。

---

## 让角色自己干活

脚本和命令行 Agent 可以用 [Minecraft Harness](UI_API_REFERENCE.md#minecraft-harness)。客户端与仓库代码需配套。开启游戏里的本地接口后，在仓库根目录运行 `./gtnh status`，Windows 用 `.\gtnh.cmd status`。操作由模组执行，脚本可以按任务号等到实收、暂停或需要玩家确认时再处理。

使用 [DeepSeek Harness 插件](plugins/dsh-gtnhrts/README.md) 可以在旁边直接说“把附近仓库按用途分箱”“按任务书规划到 LV 的材料”或“对照 Planner 只投影缺的机器”。DSH 负责对话和规划，游戏开启本地接口即可。任务进度直接读取当前存档。

在游戏聊天框输入 `/rts` 指令。指令由客户端处理，无需配置模型。输入 `/rts status` 查看当前步骤，输入 `/rts stop` 停止。

| 要做的事 | 指令与准备 |
|---|---|
| 整理仓库 | `/rts organize 16` 整理 16 格内允许读写的仓储。先存入匹配的抽屉和 JABBA 桶，再把普通材料按用途分箱，同类尽量相邻。背包留一个空格。带特殊数据或不可堆叠的物品只在原箱内整理。位置不足时会估算还缺几个普通单箱。 |
| 砍眼前的史莱姆树 | 面向树干，带上匠魂伐木斧，输入 `/rts slime`。只砍开工时前方 16 格内能看见树干的成熟史莱姆树，收集掉落物，不补种。 |
| 规划起步基地 | 面向平地输入 `/rts base`，关闭面板查看 7×9 的仓储、合成、熔炼和扩建区投影。输入 `/rts confirm` 开工或 `/rts cancel` 取消。开启完全授权后，起步基地仍需确认。 |
| 前往矿区 | `/rts visit 120 34 -50 0 iron` 前往已设置的 `iron` 家点。前三个数为预计落脚坐标，第四个为维度，主世界用 `0`，下界用 `-1`。落点不符时会停止后续任务。 |
| 回城卸货 | `/rts home unload` 回到基地并存入矿物等收获。只想回家时用 `/rts home`。 |
| 找到脚下的矿 | 按 **O → 矿脉 → 矿脉探测**，或输入 `/rts veins on`。地图标出有矿的区块，白点表示已发现的最高矿石。无需种子。[怎么看区块和高度](docs/advanced.md#矿脉探测) |
| 开采露出的矿脉 | `/rts mine` 选附近的露头，或用 `/rts mine 120 34 -50` 指向矿石。带好单格镐、火把、食物和封洞方块。角色会补光、封住矿道侧面的洞口，跳过紧邻液体或可能塌落的目标。 |
| 种田和收割 | `/rts farm 90 64 30 7 4 minecraft:wheat_seeds 0` 在 7×4 的田里持续收割、补种。只收已有作物时，省略种子和轮数。 |
| 砍树和补种 | `/rts grove 100 64 40 4 1 TConstruct:slime.sapling 1` 用匠魂伐木斧收一排史莱姆树。橡树用 `minecraft:sapling`，云杉用 `minecraft:sapling@1`。 |
| 采集橡胶树脂 | `/rts resin 128 64 36 14 7 4 1` 用 IC2 木龙头采集 14×7 范围、从 Y=64 到 67 的湿胶口。最后两个数是高度（1 至 5，默认 4）和轮数。跳过干胶口和紧贴树叶或其他方块的胶口。 |
| 整平地面 | `/rts level 80 62 30 6 4 5 63 minecraft:cobblestone` 清理 6×4 范围内 Y=64 到 66 的自然地形，用圆石填补 Y=62 和 63 的坑。 |
| 准备治愈之斧的大餐 | `/rts meals 20` 备齐六种大餐各 20 份，已有成品计入目标。提前放好食材、厨具和工作台。 |
| 推进治愈之斧任务 | `/rts advance 600` 推进「Hunger No More」。除大餐外还要备齐任务书要求的 13 种花园各 8 个、两种豆腐各 128 份。提交会消耗材料。 |
| 推进任务书 | `/rts advance` 从开局章节开始，或用 `/rts advance 33` 指定「Tinker-Time」。可输入十进制任务号或完整 UUID。支持找物品、制作、交材料和勾选任务。多个物品检测或制作选项只要求完成一组时，会优先尝试有材料的一组。用 `run_plan` 提供相应维度的矿点家后，还可完成进入该维度的任务。 |
| 摆放机器 | 手持控制器输入 `/rts build 99 65 45 NORTH public`。坐标是控制器位置，`public` 表示允许日常合成使用该机器，省略时默认为专用。GT 焦炉和砖高炉会投影整个结构，底层在控制器下方一格。 |
| 安装电池 | `/rts power 79 64 45` 从背包或附近仓库取同电压的已充电电池装入公共 GT 单机，保留还有电的电池，收回用尽的电池。开启完全授权后，公共机器在生产中耗尽电池时会使用背包中未预留的备用电池。背包有两个空格时也会去机器周围 16 格内的仓库取备用电池。 |
| 启动小型燃煤锅炉 | `/rts power 91 64 46 3` 检查公共锅炉，冷却后按需取水，投入 3 份煤或木炭并等待产汽。省略数量时用 1 份。已在产汽时不重复投料。准备好一桶水，或让角色能取到桶和水源。机器的排汽面要留空。开启完全授权后，普通合成缺汽时会检查紧贴机器侧面的公共小锅炉，从背包或锅炉周围 16 格的仓库取用水桶和煤。一次加 1 份煤，机器收到蒸汽后才会考虑再次补煤。 |
| 启动 Ender IO 蓄水库 | `/rts power 89 64 51` 指向 2×2 蓄水库西北角。背包或仓库里准备两个装水的铁桶，或提供空铁桶和水源。只补启动槽所缺的水，等蓄水库产水后再继续。 |
| 预览 LV 聚乙烯设备 | `/rts pe 80 64 100` 以给定坐标为起点，使用本机 GTNH Planner 和 GT 配方生成压缩机、反应釜与所需雨棚的投影。检查朝向和空间后用 `/rts confirm` 建造，或用 `/rts cancel` 取消。 |
| 建造后试产 | `/rts pe 80 64 100 3` 试产 3 批，可选 1 至 6 批。在背包或附近仓库备好 GT 扳手、两台 LV 机器、雨棚用圆石、两枚充好电的 LV 电池、每批 1 个 IC2 空单元和一个装有乙烯的通用流体单元。每批消耗 144 mB 乙烯，产出 144 mB 熔融聚乙烯。剩余乙烯和产物留在反应釜中。 |

**区域坐标**　从最小的 X、Y、Z 开始，宽沿 X 增大，长沿 Z 增大。田地和林场的 Y 填作物或树苗所在的高度。默认收一轮，轮数为 0 时持续工作，输入 `/rts stop` 停止。整地会直接挖掉范围内符合条件的方块，请先核对坐标。

**自动进食**　只在自动采矿和野外作业的间隙吃背包里的食物，缺食物时可手持治愈之斧恢复饥饿值。手动移动、攻击、使用物品、切换快捷栏或打开界面时会让出操作。

**林场补苗**　在背包或附近箱子备足树苗。原版树苗不足时，角色会尝试用 GT 剪枝器从同种树的下层树叶补苗，备齐后才砍树。在林场外 3 到 4 格处留一条同高度的平坦通道，供角色收工或等待下一轮。

**材料保护**　用铁砧改名的普通可堆叠材料单独计数。例如改名的铁锭不会用于普通铁锭配方。贵重物品和配方专用物品建议放在禁止自动取用的箱子里。

**机器分工**　打开 **工作区**，对公共 GT 或 Ender IO 机器点 **允许使用**。产线专用机器请保留保护。未获准的机器不会用于日常合成。[查看机器和仓储权限](docs/workspace.md)

**野外补给**　在服务器设好名为 `home` 的家，附近留出可用仓储、匠魂工具站、维修材料和备用工具。野外作业中背包满或工具快坏时，角色会尝试 `/home home` 卸货、补给，再用 `/back` 返回原地点。遇到可见敌对生物或生命值过低会撤回停机。传送权限、读秒和冷却由服务器决定，可在 `config/gtnhrts.cfg` 的 `survival` 下修改 `homeCommand`、`backCommand` 和进食阈值 `eatAt`。

**完全授权**　默认等待你确认布局、消耗任务材料和勾选任务。设置中的 **完全授权（Full access）** 或 `/rts full on` 可自动确认。需要补做工具时会使用规划选出的材料，保留已有的材料偏好。`/rts full off` 恢复逐次确认。开关保存在客户端配置中，切换服务器仍然生效。产线保护始终生效。

**主动领取最佳奖励**　默认关闭，完全授权也不会领奖。按 **B → 设置 → AI 助手 → 主动领取最佳奖励** 切换，或输入 `/rts rewards on` 开启、`/rts rewards off` 关闭。`/rts status` 可查看状态。设置保存在客户端，跨服务器生效。

开启后，推进任务时自动领取能放进背包的固定物品奖励，不再逐次询问。需要自选时，先看下一项任务和指定目标还缺多少检测或提交物品，再看工作台做法都缺的耗材。按能补上的数量比较，扣除可用库存和同一任务附送的物品。并列、用不上、已选了其他项或背包空格不足时，整项留给你，固定部分也一起保留。不会随机选择或批量补领旧任务。

需要组合种植、砍树、整地、摆机器和合成时，可以通过 [本地 Agent 接口](UI_API_REFERENCE.md#连续任务) 一次提交整组动作。

## 用 Baritone 命令找方块和实体

在游戏聊天框输入 `#help`。按 Tab 补全命令或注册名，按回车执行。以 `#` 加字母开头的消息由本机处理，不会发到服务器。普通聊天和 `/rts` 沿用原来的入口。

| 要做的事 | 输入示例 |
| --- | --- |
| 原地查坐标 | `#find 发光浆果` 查已经结果的藤蔓。也可用 `#find chest furnace` 同时查两种方块，或用 `#find wool@4` 指定世界中的方块元数据。 |
| 按 GT 机器编号查找 | `#find machine 301` 按 MetaTileID 查，和方块的 `@4` 是两种编号。 |
| 查附近生物、玩家、掉落物 | `#find entity cow`、`#find player Alex`、`#find item minecraft:diamond`。用 `#find players` 列出附近玩家。 |
| 前往目标 | `#goto chest` 或 `#goto entity cow`。也可给 X Z、X Y Z 或相对坐标，如 `#goto ~8 ~ ~-4`。 |
| 主动探索 | `#search 发光浆果 -r 192` 或 `#search entity cow -r 96`。先查附近，没找到时沿途复查新加载的区域。 |
| 持续跟随 | `#follow player Alex` 或 `#follow entity cow`。锁定一个实体，目标离开追踪范围就停止。 |
| 控制行程 | `#status` 看进度，`#pause` 暂停移动，`#resume` 继续，`#stop` 或 `#cancel` 停止这组命令。 |

`#find` 本身不会移动角色。结果按距离列出最近 8 处，按 T 打开聊天框，悬停看完整编号，点击坐标填入命令，再按回车前往。新查询出结果或切换世界后，旧链接失效。

默认水平半径 128 格，末尾加 `-r 1` 到 `-r 256` 可调整。只查当前维度客户端已加载的区块和收到的实体，未加载的地方仍是未知。探索路线以出发点为中心，最多尝试 3600 个活动游戏刻，正常约 3 分钟。走路不会主动拆方块、搭桥或起飞，遇到封闭洞穴不保证能走到。

## 还能拿它做什么

| 我想做的事 | 怎么用 |
| --- | --- |
| 从几只箱子里凑一组铁锭 | 在库存搜「铁锭」，左键取一组，右键只取一个。第一只箱子不够，角色会去下一只接着拿。 |
| 确认角色会去哪里开箱 | 装有 ServerUtilities 时只使用[本队认领区块](docs/workspace.md#扫描范围)，没有领地或尚未同步时停下。只有未安装时才使用附近区块。 |
| 看某只箱子或储罐里有什么 | 在 **工作区 → 仓储** 左键单击设备，右侧直接显示[库存记录](docs/storage.md#查看一只箱子或储罐)。单一流体会显示大图标、名称和升数。 |
| 不让角色动某几个箱子 | 在 **工作区 → 仓储** 右键箱子，点 **拉黑**。想恢复使用，到 **黑名单** 点 **解除拉黑**。只想用几只箱子时，在 **仓储设置** 开启 **只用指定仓储**，再右键 **指定此仓储**。 |
| 指定用组装机做箱子 | 在[合成树](docs/main-build.md#挑选和保存做法)点箱子，选组装机图标。改动只用于本单，想下次复用再点 **保存样板**。 |
| 材料不够一整单 | 在合成树点 **先做 12 个** 等按钮，只下单当前能完成的数量。剩余数量不会排队。 |
| 在基地上空摆一排机器 | 按 **G** 切换俯视，先摆投影，确认方向再建。[建造和飞行](docs/advanced.md#俯视建造) |
| 从 ME 网络取液、往抽屉存液 | 准备相应的容器，在库存里选 **流体**。[查看取存方法](docs/storage.md#直接从-me-网络取液) |

<details>
<summary><strong>展开更多玩法（只进/只出箱、工具自动归还、高炉排查、找矿与魔法自动化等 14 项）</strong></summary>

<br>

| 我想做的事 | 怎么用 |
| --- | --- |
| 原料箱只出，收货箱只进 | 右键箱子打开 **用途与优先级**，原料箱只勾 **可取**，收货箱只勾 **可存**。普通箱两项都勾。两项都取消会暂停存取，格子右上角显示暂停标记。可以[按组或多选设置](docs/storage.md#指定哪些箱子可以用)。 |
| 让工具用完回原箱 | **设置 → 仓储 → 归还借用的工具和模具** 默认开启。**归还名单** 默认填 `tools`，可用逗号追加 `模组名:物品名@数值` 或 `ore:矿辞名`。只想归还 GT 研钵可改填 `gregtech:gt.metatool.01@24`。自带工具留在背包里，原箱禁止存入时也不会把借来的工具送去别处。 |
| 优先把副产物放进指定箱子 | 在 **工作区 → 仓储** 右键箱子，打开 **用途与优先级**。用 **− / +** 或输入整数，数字越大越先存，默认 0。只在允许写入且有容量的容器中选择。成品和背包里原有的同类物品会留下。可在 **设置 → 仓储** 关闭 **副产物自动归仓**。 |
| 让角色晚上自己找床 | 打开 **设置 → 移动与寻路 → 夜间自动找床睡觉**，默认关闭。主世界入夜或遇到雷暴时，关掉界面、停止手动移动，等其他自动任务结束，角色就会在附近找床。 |
| 重新做一笔取消的订单 | 在 **总览 → [合成记录](docs/main-build.md#查看合成记录)** 点 **再下一单**。想先改数量或做法，点物品打开草稿。 |
| 给箱子指定木板 | 点树顶的箱子，选 **改用料**，搜索木种或把背包里的木板拖到输入格。想改用哪种原木，再点树中的木板。 |
| 查看哪道工序最慢 | 点合成树的 **瓶颈** 定位，展开 **步骤** 查看每步的进度、数量和用时。 |
| 找出哪台高炉有问题 | 在 **工作区 → 机器** 左键单击机型看详情。同组有多台时，再点一次同一格查看单台的线圈、炉温和供电，也可以筛选 **仅异常**。 |
| 让机器从指定的箱子进料、出料 | 在 **工作区 → 绑定机器** 左键点机器，直接设置进出料和参数。可参考[给组装机接两个箱子](docs/workspace.md#给组装机接两个箱子)。 |
| 拆除排队期间长草的泥土 | 普通泥土长成草方块后仍会继续铲。原位置换了别的方块，或 GT 机器型号变了，角色会停手。 |
| 培育作物、养蜂、做研究、找矿 | 在 **工具** 里选玩法。[作物、养蜂和探索](docs/advanced.md#作物养蜂和探索) |
| 用锤子自动挖矿 | 带上采收等级足够的 GT 锻造锤或匠魂大锤。角色用匠魂大锤时先潜行再挖单格，跳过带额外范围改造的工具。GT 锤可能改变掉落物。 |
| 重进后接着找矿 | 按 **O → 种子反推** 查看上次的种子和进度。主世界支持 GT 小矿时，可在 [X=16、Z=16 附近采样](docs/advanced.md#重新进服后找矿)，无需先找村庄。已核验的 S48 可用于预测矿脉，找油田要用完整种子。[扫描记录和种子保存](DEVELOPMENT.md#种子反推的扫描记录) |
| 使用血祭坛、注魔、坩埚和植物魔法设备 | 按 **B → 工具 → 农业与魔法**，查看[准备步骤](docs/main-build.md#血祭坛注魔坩埚和植物魔法)。 |

</details>

---

## 让本机 AI 软件连接游戏

在 **设置 → AI 助手 → 本机访问** 点 **复制 MCP 地址**，到电脑上的 AI 软件中添加一个 **Streamable HTTP** 服务并粘贴。默认地址是 `http://127.0.0.1:25575/mcp`，改过端口请以游戏里复制的地址为准。无需另开脚本。原有本地程序仍可使用 `/api/v1`。

游戏内助手接收你在游戏里输入的指令。MCP 让外部软件直接调用同一批游戏工具，不需要给游戏内助手配置模型。例如让它查背包、查看合成队列、诊断缺料或开始合成。游戏内的文字助手不会调用截图和读取故障日志这两项工具。外部软件可通过本地接口请求它们，截图需要进入世界并使用 OpenGL。

> [!WARNING]
> **默认开启本地接口，访问令牌留空。** 这样同一台电脑上的其他程序也能读取游戏信息、请求游戏截图和操作角色。只允许自己信任的软件连接。有需要可以设置访问令牌，在客户端填写 `Authorization: Bearer <令牌>`。不使用时关闭 **本地接口**，MCP 和原有本地接口会同时停用，不影响在游戏里使用助手。

---

## 遇到问题

先看[卡住了怎么办](docs/guide.md#卡住了怎么办)。如果还不行，[提交反馈](https://github.com/2941037313/gtnhrts/issues/new/choose)，写上 **整合包版本、模组文件名、做的东西、停在哪一步**。最好再附一张那一步的截图。

游戏实例里有 `logs/gtnhrts/failures.log` 的话，附上出错时间附近的一条记录就够了。发之前请遮掉不想公开的坐标和聊天内容。[怎么找日志](docs/guide.md#怎么发一份有用的报错)

---

<p align="center">
  <a href="DEVELOPMENT.md">开发与测试</a> ·
  <a href="UI_API_REFERENCE.md">界面和本地 API</a> ·
  <a href="docs/CHANGELOG.md">更新记录</a> ·
  <a href="https://github.com/2941037313/gtnhrts/actions/workflows/ci.yml">构建状态</a> ·
  <a href="LICENSE">LGPL-3.0</a>
</p>

<p align="center">
  感谢 <a href="https://github.com/Hcrab/RTSbuilding">Hcrab / JerryLunar</a> 的俯视建造模组、<a href="https://github.com/GTNewHorizons">GTNewHorizons</a> 社区和 <a href="https://github.com/Kiwi233/Translation-of-GTNH">Kiwi233 的 GTNH 中文翻译</a>。
</p>
