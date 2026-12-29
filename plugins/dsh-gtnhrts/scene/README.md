# 现场规划与 3D 预览

在仓库根目录运行 `./gtnh tools scene` 或 `./gtnh help scene`。Windows 用 `gtnh.cmd`。使用 Node.js 22 或更新版本，无需安装依赖。DSH 通过 `gtnh_plan` 调用，例如 `{"name":"gtnh_scene","arguments":{"action":"capture","anchor":"target","facing":"WEST"}}`。只有 `capture` 会查询游戏。

## 以门为原点

对准门的下半格，指定走出门的方向。默认原点是玩家脚下，也可传绝对坐标 `pos: {x,y,z}`。默认朝北，局部坐标为 `[右,上,后]`，左和前用负值。以下尺寸和方向仅供演示，实际选址先看 `inspect` 返回的地标和范围。

```sh
./gtnh scene capture '{"anchor":"target","facing":"WEST","from":[-4,-3,-5],"to":[4,3,1]}'
./gtnh scene inspect '{"snapshot":"替换为快照号","find":"door","limit":4}'
./gtnh scene inspect '{"snapshot":"替换为快照号","from":[-2,-2,-4],"to":[0,3,-1],"columns":true}'
```

- `from` 和 `to` 相对原点，包含两端。查一格只传 `inspect.from`。位置同时返回绝对 `pos` 与局部 `local`。`lo/hi`、地面高度和剖切用世界坐标。室内把高度限制到本层，避免把石屋顶当作地面。
- `find` 可查注册名、工位名或 `field / door / storage / device / crop`。用 `limit` 和 `offset` 翻页。`columns` 返回逐柱地面、连续净空、首个阻挡物和缺测数。`free` 只在整段都是已知空气时为真。
- 默认采集 7×6×7 格，先后核对区块和维度。有只读 `map_area` 时读逐层 XZ 图和设备详情，否则读 `observe` 的完整球形分页。采集期间请站定。未加载、缺页、没扫到的格子均为未知。`budget` 默认 128 次查询，另有连接和工具目录请求。
- 补扫用 `capture` 带原 `snapshot` 和新的 `from/to`，覆盖 `holes` 或缺支撑处。已知区域会跳过，发现重叠位置变化就中止。补扫另存快照，可用 `plan` 同传原 `base` 和本次补扫的新 `snapshot` 重算。范围上限为水平每边 512 格、总体 200 万格。查询中心须在玩家 96 格内。切存档、现场变动或施工复核时重新采集，不沿用旧图。

## 离线出图与改稿

下面假设四块田已经测过，且在门的右手边。先按实际地形补扫到能确认支撑的深度。范围不够也可先看草稿。

```sh
./gtnh scene plan '{
  "snapshot":"替换为快照号","title":"扩地与仓库",
  "groups":[
    {"id":"fields","name":"四块田","kind":"keep","at":[4,-1,-20],"size":[20,4,20]},
    {"id":"yard","name":"平台","kind":"grade","at":[-17,-1,-17],"size":[16,1,16],
     "top":"minecraft:grass","fill":"minecraft:cobblestone","slope":{"width":6,"drop":1},"clearance":4},
    {"id":"road","name":"双格路","kind":"path","at":[-1,-1,-12],"size":[2,1,12],"block":"minecraft:stonebrick"},
    {"id":"store","name":"仓库","kind":"sketch","at":[-11,0,-14],"size":[7,5,8]}
  ]}'
./gtnh scene plan '{"base":"替换为首稿号","move":{"id":"store","world":[0,0,2]}}'
./gtnh scene compare '{"base":"替换为首稿号","plan":"替换为二稿号"}'
```

`move.world` 按世界轴偏移，+X 朝东，+Z 朝南。`move.by` 按局部轴偏移。改尺寸或内容时用原 `base` 加 `groups`，只传需要替换的完整组。同一个 `id` 只出现一次。`drop:["store"]` 删除组。两稿对比要求同一快照。也可以向 `./gtnh run` 或 `stream` 传 `{"op":"scene","arguments":{"action":"plan",...}}`，批量步骤可用 `{"$ref":"0.snapshot"}`。

| 分组 | 用法 |
|---|---|
| `keep`、`reserve` | 保留既有区域、预留空位。用 `size:[宽,高,深]`。和实际施工冲突时拦下该格。 |
| `grade` | `at[1]` 是表土相对高度，`size` 中高度填 1。可用 `outline:[[0,0],[8,0],[8,4],[4,4],[4,8],[0,8]]` 的格边顶点替换矩形。每柱向下至少查看 `depth` 格，直到遇到连续 `support` 格原地基，默认分别为 1 和 3。空洞打断连续支撑，缺测时整柱暂缓。只检查到该深度。 |
| `slope` 参数 | `width` 为最大外扩格数，`drop` 为每格下降高度，可用小数。可选 `shoulder` 为先按每格下降一格的宽度，外侧另用 `slope.top` 收边。接回原地面时停止。 |
| `path` | 矩形路面或 `points:[[0,0],[0,6],[4,6]],width:2`。沿折线向正轴扩宽。路面覆盖平台表层，`clearance` 默认留两格，遇障碍提示。材料传注册名或 `{"registryId":"minecraft:planks","meta":1}`。 |
| `build`、`sketch` | 用蓝图 `parts`，例如 `[{"from":[0,0,0],"registryId":"minecraft:chest","meta":0}]`。真实机器按实测物品型号、正面和电路填写。整座多方块控制器另列待复核。`sketch` 仅作示意，也能直接用 `size` 画范围。 |
| `remove` | 声明要清理的矩形或单层轮廓。箱子、机器、农田等另列迁移，不能直接算作已清空。 |

各组支持与蓝图相同的 `rotate`、`mirror`、`copies`、`step`。先在组内复制、镜像、旋转，再按现场朝向放到 `at`。单稿最多 25 万个规划位置。

## 审图和交接

打开返回的 `files.viewer`，无需联网。点分组或两个角，复制引用到聊天。换层核查地下、门口和管线，点冲突、空洞或缺测项逐个定位。四向拼图 `files.preview` 从左上起逐行是西南、东南、西北、东北视角。渲染用简化方块材质，外观、朝向和设备状态以现场为准。

本地文件默认放在 `~/.gtnhrts/scenes`，可用 `GTNH_SCENE_DIR` 指定目录。图中包含现场与坐标，分享前请核对。

- `plan.json` 保存分组，`review.json` 保存逐格差异、拆改、迁移、缺测和批次。查看 `alerts` 和 `issues` 核对阻挡与支撑。保留、复用、示意不计料。
- `materials.json` 统计已知新增和更换的目标方块，未扣除拆除回收或库存。每份 `blueprint-*.json` 只含向已知空气新增的部件，最多 1024 格，用 `./gtnh blueprint plan "$(cat 文件名)"` 离线复核。需先拆改的格子在 `replacements` 中单列。
- 聊天认可只选定一稿。实际施工须另行授权、复查现场、核实方块对应物品和机器配置。工具不提交投影或任务。
