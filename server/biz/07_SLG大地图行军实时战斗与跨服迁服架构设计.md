# SLG 大地图行军、实时战斗与跨服迁服子项目架构设计

> 文档编号：`07`  
> 目标路径：`server/biz/07_SLG大地图行军实时战斗与跨服迁服架构设计.md`  
> 状态：**待审核**  
> 参考项目与精华抽取：
> - **区服隔离与账号多角模型**：参考 `E:\01_gitee_other\slm_20260523\server\code`（`DbSector` + `DbAccount.playerList` 天然分服隔离与战区 `crossBlockId`）
> - **自由行军、实时战斗与三层技能/Buff/属性体系**：参考 `E:\01_gitee\ageofsea_gameserver_20250212`（大地图多级空间网格、`SceneBattle` 实时交战、`SceneSkillGroup / AbstractSceneSkillEffect / SceneBuffGroup` 与 `AbsAttributeTable` 分来源属性聚合）
> - **SLG 行军指令、寻路与战报循环**：参考 `E:\01_gitee\f_proj_20260116`（`NextSLGServer` 的 `SLGWorld` / `SLGCar` 行军任务机、轻量网格 A* 寻路、`SLGFight` 混战与结构化战报）
> - **跨服架构与迁服生命周期**：参考 `E:\01_gitee\LF_20250513`（`ChangeServerType` 永久迁服 vs 临时跨服战场双模设计、`Supervisor` 赛程编排、迁服前置校验与子系统回调）  
> 适用规范：严格遵循 `SimpleKtActor` 仓库根目录 `AGENTS.md` 及 `01`~`06` 号文档确立的全部硬性规范（SLM 组合式 Actor 框架、OC 风格领域分层、`SingletonFactory` 装配、Actor 独立 `actor/` 三件套、全 Protobuf `Ask/Answer` 通信、单文件单类、Luban 配置模块归口 `server/common`、严禁业务使用 Redis 分布式锁与 Lua 脚本、分布式时钟 `GameClock` 统一计时）。**本项目不包含机器人模块。**

---

## 1. 背景目标、三项目精华对照与已确认共识

### 1.1 项目定位与工程价值

目前 `SimpleKtActor` 已运行 6 款大厅子游戏（五子棋、欢乐斗地主、经典麻将、多人捕鱼、5v5 英雄峡谷、球球大作战）以及完备的通用基础设施（账号互踢、背包道具、双层邮件、好友、公会、聊天、商城、任务、活动、拍卖行、排行榜、Insight 分布式逻辑时钟）。

本次新增第 7 个融合子项目——**中世纪奇幻题材 SLG 策略王国**，以「**Actor 空间+战斗两级拆分大地图** + **自由行军与 1Hz 实时技能/Buff 战斗** + **1服/2服天然隔离与 MongoDB 无锁迁服** + **KvK 临时跨服战场** + **2.5D 精致奇幻大地图视觉**」为核心，补齐大厅体系中「**长周期持久化大世界（MMO/SLG）**」架构范式，并与现有 6 款休闲竞技玩法并行共存（SLG 内城建造、野外采集与行军在后台持续运行，不阻塞玩家同时体验棋牌、捕鱼、MOBA 或球球）。

### 1.2 四参考项目精华抽取对照表

| 架构维度 | 参考项目原型 | 抽取的精华设计 | SimpleKtActor 落地方案 |
|---|---|---|---|
| **多区服与多角模型** | `slm_20260523` (`DbSector` / `DbAccount`) | `DbSector` 维护区服与战区 `crossBlockId`；`DbAccount.playerList` 支持同账号在不同区服拥有独立角色 | 升级 `SimpleKtActor` 单 1 服为 **1服 / 2服天然隔离**，默认每账号每服至多 1 角，开放选服建角与「迁服」按钮 |
| **大地图并发与性能** | `ageofsea` 分层网格 + `SimpleKtActor` Actor 模型 | 多级空间格子拆分 + 避免单线程全图阻塞 | **混合两级 Actor 拆分**：`SlgRegionActor(mapId, rx, ry)` 分块管地块/行军/采集/AOI + `SlgBattleActor(battleId)` 独立拆出热点实时战斗 + `SlgWorldCoordActor(mapId)` 轻量全局协调 |
| **行军与寻路** | `ageofsea` 自由行军 + `f_proj` `SLGCar` / `A*` | 野外自由变向/扎营/围殴 + 经典 SLG 任务状态机 + 障碍寻路 | 自由行军 + 经典指令融合版：打怪、采集、攻城、集结、增援、侦查、改道、扎营、加速、撤军 + 山河阻挡轻量网格 A* |
| **实时战斗与技能 Buff** | `ageofsea` `SceneBattle/Skill/Buff` + `f_proj` `SLGFight` | 1Hz 大地图持续交战、触发时机驱动、Skill→Effect→Buff 管线、分来源属性表与结构化战报 | 独立 `SlgBattleActor` 1Hz 实时战拍，Luban 驱动三层技能/效果/Buff 引擎 + `SlgAttrTable` 分来源属性聚合 + 战报复用既有 `Center.MailService` |
| **永久迁服与跨服战场** | `LF_20250513` (`ChangeServerType` / `CrossMoveCityUtil` / `Supervisor`) | 明确区分永久迁服与临时跨服进出、严格前置校验、Supervisor 编排跨服赛程 | 新增独立进程 `NodeKind.slg`（`slg1`=1服、`slg2`=2服、`slg3`=跨服 KvK 战场）；利用共享 MongoDB 实现**无断线 Actor 编排式标识改写迁服** + `Center.SlgKvkSupervisorActor` 编排跨服王座战 |

### 1.3 已确认需求共识汇总

| 序号 | 设计维度 | 已确认共识方案 |
|---|---|---|
| 1 | 目标仓库与融合定位 | 落地于 `E:\03_github\SimpleKtActor`，作为大厅第 7 个融合子项目；复用既有账号/登录/邮件/背包/聊天/公会/商城/任务/分布式时钟；SLG 为常驻持久化玩法，与现有 6 款开房玩法**互不阻塞**；**不开发机器人**。 |
| 2 | 区服隔离与角色模型 | 严格参考 `slm_20260523`：新增 `DbSector` 默认提供 **1服、2服**（同属战区 `crossBlockId=1`），1服与 2服大地图、联盟、本服世界聊天、SLG 榜单天然隔离；`DbAccount.playerList` 支持同账号在 1服、2服分别创建独立角色（每服至多 1 角）。 |
| 3 | 新增地图进程与拓扑 | 新增第 6 类节点 `NodeKind.slg`（模块 `server/slg`，RPC 基准端口 `21600+`）：`slg1` 承载 1服大地图（`mapId=1`）、`slg2` 承载 2服大地图（`mapId=2`）、`slg3` 承载跨服 KvK 公共大地图（`mapId=10001`）。`game1/game2` 保持无状态接入，按 `DbPlayer.sectorId / currentMapId` 经 gRPC 路由至目标 `slg` 节点。 |
| 4 | 大地图 Actor 拆分策略 | **四类 Actor 协同拆分（全面无锁化）**：① 空间分块 `SlgRegionActor(mapId, rx, ry)`（600×600 地图切为 6×6=36 块，每块 100×100）串行负责占格/行军/采集/AOI 与无锁单向跨区交接；② 热点实时战斗独立拆为 `SlgBattleActor(battleId)`；③ 联盟集结独立拆为 `SlgRallyActor(rallyId)` 串行仲裁汇合/踢人/发车；④ 轻量全局 `SlgWorldCoordActor(mapId)` 负责随机落点、全图刷怪/矿配额与王座关隘归属。 |
| 5 | 行军模式与大地图玩法 | **自由行军 + `f_proj` 全套经典 SLG 指令融合版**：打野怪、精英 Boss 集结、攻城掠夺、攻占关隘/桥梁/圣坛/王座奇观、资源采集与抢矿、联盟集结（Rally）、盟友增援/驻防、联盟资源运输（Trade）、侦查、野外自由改道/扎营/加速/撤军/多队围殴，配合山河阻挡与轻量网格 A* 寻路。 |
| 6 | 实时战斗与技能/效果/Buff | **《万龙觉醒》风格大地图持续实时对战 + 配置驱动三层引擎（Skill → Effect → Buff）**：绝非“碰一下即出战报”，而是大地图上持续多秒的真实交火——区分**近战（步/骑贴脸）与远程（弓/法真实射程、可隔河/后排风筝输出与弹道特效）**，交战中支持**实时拖拽走位/拉扯脱战/切集火目标/多队围殴包夹/野怪仇恨拉脱回血**；`SlgBattleActor` 以 1Hz 驱动主副将多触发时机技能、可组合原子效果与完整 Buff 体系，战毕归档结构化战报邮件。 |
| 7 | 跨服体系与养成不中断 | 参考 LF 落地**永久迁服 + 临时跨服战场**，且**跨服后原有全部内城养成（建筑/科技/造兵/医院/英雄/背包/任务/活动）100% 持续不中断**：① 永久迁服（1服 ↔ 2服）：前置校验 → 原地图摘城 → MongoDB 改写 `DbPlayer.sectorId` 与 `DbAccount.players` → 目标服安全区随机落点建城 → 榜单迁移与无断线热切；② 临时跨服战场（KvK 跨服王座战）：`Center` 编排赛程，1服/2服玩家传送至 `slg3` 同图竞技，原服留保护虚影，退场或赛终原路返回。 |
| 8 | 内城养成与系统边界 | 内城覆盖 4 资源（复用 `DbPlayer.items`）、建筑队列、学院科技、步骑弓造兵与医院治疗、英雄招募升星编队、分来源属性聚合表、加速与护盾；**直接复用并升级 `Center.Guild`**（增加 `sectorId` 实现分服隔离，扩展领地旗帜/帮助/科技/集结）；好友/邮件/既有 6 款休闲玩法保持跨服互通。 |
| 9 | 前端美术与无极缩放特效 | **精致手绘奇幻中世纪 2.5D 等距风格（类 ROK）+ 无极缩放特效**：Vue 3 + Canvas 2D/Pixi 7 层渲染管线、连续指数弹簧无极缩放（`0.12x ↔ 2.5x`）、漂浮穿云层与实体→战略领地色块 Alpha 平滑渐隐、极限放大无缝切入内城、AI 生成高清精灵素材与实时技能飘字/Buff 特效。 |

---

## 2. 总体集群拓扑与多区服架构设计

### 2.1 六类节点拓扑（新增 `NodeKind.slg`）

在现有 5 类节点（`portal / game / center / room / insight`）基础上新增第 6 类节点 **`slg`**（独立 Gradle 子模块 `server/slg`），严格遵守 SLM 端口自增规则（`baseRpcPort + id - 1`）：

| NodeKind | 默认实例 | 对外基准端口 | RPC 基准端口 | 核心职责与本次扩展 | 承载业务 Actor |
|---|---|---|---|---|---|
| `portal` | 唯一（1） | HTTP `20000` | `21000` | 校验 `game / center / room / slg` 就绪后，按轮询返回可用 `game` WS 地址（无状态接入） | 无 |
| `game` | 2（`game1..2`） | WS `20100+` | `21200+` | 升级支持多区服选服建角（1服/2服）；新增 `modules/slg/` 承载内城建筑、资源产出、科技、造兵、医院、英雄、属性聚合、迁服发起与大地图请求路由 | `SessionActor`、`AccountActor`、`PlayerActor` |
| `center` | 唯一（1） | — | `21300` | 升级 `Guild` 支持 `sectorId` 分服隔离并扩展联盟科技/帮助/领地/集结；升级 `Chat` 支持本服世界频道与跨服频道；新增 `SlgMapRouteActor`（地图路由表）与 `SlgKvkSupervisorActor`（参考 LF Supervisor 编排跨服 KvK 赛程） | 既有 Actor + **`SlgMapRouteActor`、`SlgKvkSupervisorActor`** |
| `room` | 2（`room1..2`） | — | `21400+` | 既有 6 款休闲竞技对局服，**零侵入改动** | 既有 6 类 Room Actor |
| **`slg`** | **3（`slg1..3`）** | — | **`21600+`** | **新增 SLG 持久大地图服务器进程：`slg1` 托管 1服大地图（`mapId=1`），`slg2` 托管 2服大地图（`mapId=2`），`slg3` 托管跨服 KvK 公共战场大地图（`mapId=10001`）；挂载 `SlgMapRpcImpl`** | **`SlgWorldCoordActor`、`SlgRegionActor(6×6)`、`SlgBattleActor(按场次)`、`SlgRallyActor(按集结)`** |
| `insight` | 唯一（1） | HTTP `20900` | `21500` | 新增 SLG 运维 HTTP Controller（查看各服地图负载、GM 开启/推进 KvK 阶段、给指定玩家发 SLG 资源/迁服令/刷新野怪）；既有 `GameClock` 推进时间无缝作用于所有 SLG 计时器 | 无 |

### 2.2 集群通信与跨服路由全景图

```mermaid
flowchart LR
    Client["Vue 3 客户端<br/>(选服1/2服 + 内城 + 2.5D大地图 + 迁服/KvK)"]
    Portal["portal (20000)<br/>无状态接入路由"]
    Game["game1..2 (20100+ / 21200+)<br/>AccountActor(多服角色) + PlayerActor(内城/属性/资产)"]
    Insight["insight (20900 / 21500)<br/>分布式时钟 / 配置热更 / KvK 运维"]

    Client -- "GET /game" --> Portal
    Client -- "WS /ws (RSA+AES+Protobuf)" --> Game

    subgraph CenterNode["center (21300)"]
        Guild["GuildManagerActor + GuildActor<br/>(按 sectorId 隔离 + 联盟科技/帮助/领地/集结)"]
        Mail["MailManagerActor + MailActor<br/>(承载 SLG 战斗/侦查/采集/迁服战报)"]
        Chat["ChatActor<br/>(本服世界 / 跨服战区 / 联盟 / 私聊)"]
        MapRoute["SlgMapRouteActor<br/>(mapId -> slgNodeId 权威路由)"]
        KvkSup["SlgKvkSupervisorActor<br/>(参考 LF Supervisor 编排 KvK)"]
    end

    subgraph Slg1["slg1 (21600) · 1服大地图 mapId=1"]
        W1["SlgWorldCoordActor(1)"]
        R1["SlgRegionActor(1, 0..5, 0..5)<br/>36个空间分块Actor"]
        B1["SlgBattleActor(battleId)<br/>1Hz 实时技能/Buff战斗"]
    end

    subgraph Slg2["slg2 (21601) · 2服大地图 mapId=2"]
        W2["SlgWorldCoordActor(2)"]
        R2["SlgRegionActor(2, 0..5, 0..5)<br/>36个空间分块Actor"]
        B2["SlgBattleActor(battleId)"]
    end

    subgraph Slg3["slg3 (21602) · 跨服KvK战场 mapId=10001"]
        W3["SlgWorldCoordActor(10001)"]
        R3["SlgRegionActor(10001, 0..5, 0..5)"]
        B3["SlgBattleActor(battleId)"]
    end

    Game -- "按 currentMapId 路由行军/视口/迁城" --> Slg1
    Game -- "迁服后热切路由" --> Slg2
    Game -- "进入 KvK 战场路由" --> Slg3
    Slg1 -- "GameBatchPushAsk (AOI/行军/战斗实时推送)" --> Game
    Slg2 -- "GameBatchPushAsk" --> Game
    Slg3 -- "GameBatchPushAsk" --> Game
    Slg1 -- "战报/采集报告 SendSystemMailAsk" --> Mail
    Slg2 -- "战报/采集报告 SendSystemMailAsk" --> Mail
    Slg3 -- "KvK 战报与积分上报" --> KvkSup
    Game -- "迁服/KvK 路由与联盟协同" --> CenterNode
    Insight -- "时钟推进 / KvK 阶段操控" --> CenterNode
```

### 2.3 为什么采用「无状态 Game + 独立分服 SLG 地图进程」？

1. **完美适配现有 `SimpleKtActor` 与共享 MongoDB**：`game1/game2` 维持无状态接入，玩家从 1服 迁到 2服 时，**不需要断开 WebSocket、不需要客户端重连 Portal、不触发账号互踢竞态**，由 `PlayerActor` 串行完成跨 `slg` 节点拆城/建城与 MongoDB 标识改写后，直接热推新服视野快照即可秒切 2服！
2. **天然支持横向水平扩容**：每个区服的大地图独占一个独立 `slg` 进程（1服在 `slg1`、2服在 `slg2`、跨服战场在 `slg3`），进程内再由 36 个 `SlgRegionActor` + 独立 `SlgBattleActor` 并行榨干多核 CPU；未来新增 3服/4服 只需在 `DbSector` 加一条记录并起 `slg4` 进程，通过 `SlgMapRouteActor` 自动注册上线。
3. **节点启动与配置**：`slg` 进程通过启动参数 `--kind=slg --id=1 --map-id=1`（默认 `mapId == nodeId`，跨服进程传 `--id=3 --map-id=10001`）或 YAML/环境变量指定承载的 `mapId`，启动时向 `Center.SlgMapRouteActor` 注册 `(mapId -> slgNodeId)`，并在 `docker-compose.yml` 默认编排 `slg1 / slg2 / slg3`。

---

## 3. 多区服隔离、同账号多角与跨服/迁服架构（参考 SLM + LF）

### 3.1 `DbSector` 与 `DbAccount` 多区服角色模型（严格对齐 `slm_20260523`）

将当前固定单一 1服 升级为标准多区服架构：

1. **新增 `DbSector`（MongoDB 集合 `Sector`）**：
   - `_id: Int`（`sectorId`，首次启动自动初始化 `1` 荣耀一服、`2` 苍穹二服）；
   - `sectorName: String`、`crossBlockId: Int`（战区 ID，1服与 2服默认同属 `crossBlockId = 1`，支持同战区开启 KvK 跨服战场）；
   - `state: Int`（开服/维护/停服）、`firstOpenAt: Instant`（单服开服时间，独立于大厅全局时间）、`isNew: Boolean`、`isRecommend: Boolean`、`registerLimit: Int`、`registeredCount: Int`、`allowMigrateIn: Boolean`（是否允许迁入）。
2. **升级 `DbAccount`（兼容旧存档平滑升级）**：
   - 保留原单角字段兼容反序列化，引入 `slm` 风格 **`players: List<AccountPlayerEntry>`**（每项包含 `playerId: Long`、`sectorId: Int`、`createdAt: Instant`、`lastLoginAt: Instant?`）；
   - 旧账号首次登录时自动将历史 `playerId` 迁移为 `players = [AccountPlayerEntry(playerId, sectorId = 1)]`；
   - **选服与创角规则**：
     - `MsgSectorListReq` 返回全部开放区服（1服、2服）及本账号在各服是否已有角色（角色名、主城等级、战力摘要）；
     - 玩家选择 `sectorId = 2` 登录时，若 `players` 中无 `sectorId == 2` 记录，则由 `IdService.newPlayerId()` 分配全新 `playerId` 并在 2服创建独立 `DbPlayer` 文档及 2服大地图初始主城；
     - 同一账号在 1服、2服拥有完全独立的两个 `playerId` 与两份 `DbPlayer` 存档（资产、内城、英雄、大地图城池完全隔离）。
3. **升级 `DbPlayer` 区服与跨服标识字段**：
   - `sectorId: Int`：玩家当前归属本服 ID（`1` 或 `2`）；
   - `currentMapId: Int`：玩家主城当前所在大地图 ID（平时等于 `sectorId`；进入跨服 KvK 战场期间为 `10001`）；
   - `slgCityObjId: Long`：本服大地图主城实体 ID；
   - `crossCityObjId: Long`：跨服战场临时主城实体 ID（未在跨服战场时为 `0`）；
   - `lastMigrateAt: Instant?`：上次永久迁服的逻辑时间（用于冷却校验）；
   - `slgData: SlgPlayerData`：内城建筑、队列、科技、兵力、伤兵、英雄、编队、书签等 SLG 核心内嵌数据。

### 3.2 永久迁服（1服 ↔ 2服）：MongoDB 标识改写 + 无锁 Actor 编排

参考 `LF_20250513` 的 `ChangeServerType.MIGRATE_SERVER` 完整四步生命周期，结合本项目共享 MongoDB 与无分布式锁原则，设计**七步原子编排式迁服状态机**（入口位于 `Game.PlayerActor` 串行触发，全程使用 `Cluster.call` 同步确认 + 幂等补偿）：

```mermaid
sequenceDiagram
    autonumber
    participant C as Vue3 客户端
    participant P as Game.PlayerActor
    participant A as Game.AccountActor
    participant S1 as slg1 (原1服地图)
    participant DB as MongoDB (DbPlayer/DbAccount)
    participant S2 as slg2 (目标2服地图)
    participant Ct as Center (Rank/Chat/Route)

    C->>P: MsgSlgMigrateServerReq(targetSectorId=2)
    Note over P: Step1 串行置 migrating=true 冻结内城/出征操作<br/>前置校验：目标服存在且可迁入 / 非同服 / 不在KvK /<br/>无在外部队与集结 / 已退联盟 / 迁服CD已过 / 移民令足够
    P->>A: callProto(AccountCheckMigrateSlotAsk: targetSectorId=2)
    A-->>P: 校验目标服本账号无已有角色 -> OK (预占槽位防并发)
    Note over P: Step2 预扣移民令道具（失败可原地回滚）
    P->>S1: callSlg(SlgRemoveCityForMigrateAsk: mapId=1, playerId)
    Note over S1: SlgWorldCoordActor -> 所在 RegionActor<br/>二次校验无活跃行军/集结/战斗 -> 原子摘除主城与占格并删除 DbSlgMapObj
    S1-->>P: RemoveCityAnswer(ok=true, oldPos)
    Note over P: Step3 原子改写 MongoDB 归属标识
    P->>DB: 更新 DbPlayer(sectorId=2, currentMapId=2, slgCityObjId=0, lastMigrateAt=now)
    P->>A: callProto(AccountCommitMigrateAsk: playerId, 1 -> 2)
    A->>DB: 更新 DbAccount.players 中该 playerId 的 sectorId=2
    Note over P: Step4 目标服大地图安全区随机落点建城
    P->>S2: callSlg(SlgSpawnCityAsk: mapId=2, playerId, citySnapshot, randomZone=OUTER_SAFE)
    Note over S2: SlgWorldCoordActor 选空旷安全区 -> 目标 RegionActor 落格建城并写 DbSlgMapObj
    S2-->>P: SpawnCityAnswer(ok=true, newCityObjId, newX, newY)
    P->>DB: 回写 DbPlayer(slgCityObjId=newCityObjId) 并立即存盘
    Note over P: Step5 同步 Center / Redis 榜单与频道切换
    P->>Ct: postCenter(SlgMigrateNotifyAsk: playerId, fromSector=1, toSector=2, power, kills)
    Note over Ct: 摘除1服 SLG 战力/击杀榜 -> 写入2服榜<br/>切换本服世界聊天频道上下文
    Note over P: Step6 解冻 migrating=false，零断线热推客户端
    P-->>C: MsgSlgMigrateServerResp(ErrOk, newSectorId=2, newX, newY)
    P-->>C: MsgSlgViewportSnapshotPush(2服新主城周边全量视野)
```

**关键异常与幂等容错保障（零丢城、零双城）**：
- **Step 1~2 任一环节失败**：直接原地回滚预扣的移民令，解除 `migrating` 冻结，原服城池毫发无损；
- **Step 3 成功后若 Step 4 目标服 `slg2` 短暂不可达**：此时 `DbPlayer.sectorId` 已切为 `2` 且 `slgCityObjId == 0`（无主城孤儿态）；客户端收到重试提示或玩家下次登录/打开大地图时，`PlayerActor` 检测到 `slgCityObjId == 0` 会自动向当前 `sectorId` 对应的 `slg` 节点补触发一次幂等 `SlgSpawnCityAsk`（按 `playerId` 唯一约束防重复建城），确保 100% 自动自愈且绝不会在 1服和 2服同时出现两座城；
- **彻底杜绝竞态**：`PlayerActor` 单邮箱串行 + `SlgRegionActor` 单邮箱串行 + `AccountActor` 单邮箱串行，全程**零 Redis 分布式锁**！

### 3.3 临时跨服战场（KvK 跨服王座争霸，参考 LF `CROSS_FIGHT_ENTER/EXIT` + `Supervisor`）

在 `Center` 新增 **`SlgKvkSupervisorActor`**（参考 LF `Supervisor` 流程编排器），依托 `GameClock` 驱动同一战区（`crossBlockId = 1`，即 1服 vs 2服）的跨服赛季周期：

1. **五阶段状态机（支持 Insight 运维后台手动一键推进阶段，方便开发验收）**：
   - `Idle（休战）` → `Preview（预告期）` → `Preparing（战前备战，开放报名与领免费跨服传送令）` → `Fighting（激战期，`slg3` 跨服战场大地图 `mapId = 10001` 开放，争夺中央跨服王座与高级矿区）` → `Settling（结算期，强制清场返乡、结算个人/联盟/区服三榜并发放邮件奖励）` → 回到 `Idle`。
2. **进入跨服战场（`CROSS_FIGHT_ENTER`）**：
   - 玩家点击「进入跨服战场」，校验：① KvK 处于 `Fighting` 阶段；② 本服无在外部队与集结；③ 消耗 1 张跨服传送令（活动每日免费送）；
   - **原服留保护虚影**：`slg1/slg2` 将原服主城标记为 `CROSS_WAR_SHADOW`（开启免战保护罩、禁止被攻打与侦查，保留原坐标不丢失）；
   - **跨服随机落点建临时城**：`slg3` 按玩家所属本服 `homeSectorId` 分阵营出生区（如 1服落地图西半区、2服落地图东半区）随机分配坐标建城；
   - 更新 `DbPlayer.currentMapId = 10001`、`crossCityObjId = newObjId`，玩家大地图视口与行军无缝切入 `slg3`；战斗产生重伤正常进入本机 `PlayerActor` 医院，击杀/占领王座实时累加 KvK 三维积分榜！
3. **主动离开或赛终强制返乡（`CROSS_FIGHT_EXIT`）**：
   - 玩家点击「返回本服」或 KvK 进入 `Settling` 阶段：强制召回跨服在外部队 → 销毁 `slg3` 临时主城 → 清除 `slg1/slg2` 原服主城虚影保护状态 → 恢复 `DbPlayer.currentMapId = DbPlayer.sectorId`、`crossCityObjId = 0` → 热推原服大地图视野。
   - **跨服战期间禁止永久迁服**（`currentMapId != sectorId` 时拒绝 `MsgSlgMigrateServerReq`），彻底避免状态交叉。

### 3.4 跨服后原有养成 100% 不中断架构保障（核心体验承诺）

与传统 SLG「把角色数据拆包搬库到跨服进程，导致跨服期间部分养成禁用或延迟回写」不同，本架构将**内城养成态（`Game.PlayerActor` + MongoDB `DbPlayer`）与大地图空间态（`slg1/slg2/slg3`）彻底解耦**：

1. **所有养成队列零中断**：无论是**永久迁服（1服 → 2服）**还是**临时跨服（进入 `slg3` KvK 战场）**，玩家的 `PlayerActor` 始终运行在无状态 `Game` 进程中且独占 `DbPlayer` 文档——正在升级的建筑队列、正在研究的学院科技、正在训练的兵营、正在治疗的医院、英雄升级升星、背包道具使用、商城购买、日常/周常任务、活动签到与邮件领奖**全部 100% 照常继续，零冻结、零禁用、零延迟**；
2. **跨服产出与战损实时回流养成**：在 2服 或 `slg3` 跨服大地图上采集到的粮木石金、打野掉落的加速卡与英雄经验、攻城掠夺的资源、以及实时战斗产生的重伤兵，均通过 `GameRpcService` 直接实时入账至同一个 `PlayerActor`；玩家在跨服战场间隙切回内城即可立刻花掉刚抢来的资源继续升本、点科技、治伤兵、造新兵；
3. **养成提升实时反哺跨服战斗**：跨服期间玩家每次完成建筑/科技/英雄养成，`SlgAttrTableManager` 立即重算最新属性与战力，后续在目标服或跨服战场派出的每一支新部队自动携带最新 `BattleAttrSnapshot`，并将最新主城外观等级实时同步给当前所在 `slg` 节点的主城实体！

### 3.5 既有大厅系统按区服隔离边界清单

| 现有系统 | 隔离策略 | 具体改造点 |
|---|---|---|
| **公会/联盟（`Center.Guild`）** | **按 `sectorId` 严格隔离** | `DbGuild` 增加 `sectorId: Int`（旧公会默认补 `1`）、`guildName` 改为同服或全局唯一；`GuildList / GuildApply` 仅匹配同 `sectorId` 公会；新增 SLG 扩展能力（联盟领地旗帜、联盟科技、联盟帮助加速、联盟集结与战争日志） |
| **聊天（`Center.Chat`）** | **本服世界隔离 + 新增跨服频道** | 扩展 `ChatChannel`：`ChatWorld` 按 `sectorId` 拆分历史与广播桶；新增 `ChatCrossBlock`（同战区 1服/2服 跨服世界聊天频道）；`ChatGuild` 随联盟天然隔离 |
| **排行榜（`common.rank`）** | **SLG 榜按服隔离 + KvK 跨服榜** | 既有 `RankScore / RankBeans` 保持全服互通；新增 `SlgPower`（本服战力榜）、`SlgKill`（本服击杀榜）、`SlgGuildPower`（本服联盟战力榜，Redis Key 拼 `sectorId`）及 `SlgKvkScore`（跨服榜），迁服自动摘旧写新 |
| **邮件（`Center.Mail`）** | **跨服互通，承载全部 SLG 战报** | 复用既有 `MailManagerActor + MailActor`，新增结构化附件/扩展 JSON 战报字段（`battleReportJson` / `mailCategory = System | Battle | Scout | Gather`），前端邮箱弹窗支持「战报详情页」可视化渲染 |
| **背包（`Game.Item`）** | **跨服互通，统一承载 SLG 资产** | 复用 `DbPlayer.items`，按区间分配 SLG 道具 ID（四资源、体力、各类加速卡、战争护盾、定点/随机迁城令、移民令、跨服传送令、英雄信物），统一走 `ItemService` 串行增删 |
| **好友与 6 款休闲玩法** | **保持跨服互通，零回归** | `playerId` 全集群唯一，1服与 2服玩家仍可互加好友、跨服组局打五子棋/斗地主/麻将/捕鱼/5v5/球球 |

---

## 4. 大地图混合两级 Actor 拆分架构与高性能同步设计

这是本子项目服务端架构的核心亮点：通过**空间分块 + 独立战斗 + 轻量全局协调**彻底解决传统 SLG 单线程世界地图的性能瓶颈，且全程遵循 `SimpleKtActor` 的纯 Actor 串行无锁范式。

### 4.1 地图坐标系、生态带与四级网格划分

借鉴 `ageofsea_gameserver_20250212` 的分层网格设计，单张大地图默认 **`600 × 600` 逻辑地块（`x ∈ [0, 599], y ∈ [0, 599]`）**（通过 `SlgMapConfig.xlsx` 可热更配置）：

- **三层同心生态资源带**：
  - **外环安全发育区（Zone 1，边缘至内缩 150 格）**：低级资源点（Lv.1~3）、低级野怪（Lv.1~8），**新创角与永久迁服随机落点默认区域**；
  - **中环资源争夺区（Zone 2，中层 150~240 格）**：中高级资源点（Lv.4~6）、精英野怪（Lv.9~15）与中立关卡/要塞，适合联盟铺旗抢地；
  - **核心王座争霸区（Zone 3，中心 `[240..359, 240..359]`）**：最高级富矿（Lv.7~8）、世界精英集结 Boss 与中央 **4×4 帝国王座奇观（Imperial Wonder，坐标 `298..301`）**；
- **固定山脉河流阻挡地形**：由确定性地形配置表/位图（`SlgTerrainMap`，1 bit/格仅占 `45 KB` 内存）加载，山脉与未架桥水域为不可通行阻挡，石桥关隘为天然战略咽喉；
- **四类网格粒度**：
  1. **地块占格（`1 × 1`）**：资源点、野怪、旗帜占 `1×1`，玩家主城占 `2×2`，王座奇观占 `4×4`；
  2. **AOI 视野子格（`20 × 20`）**：每个 `100×100` Region 内细分 `5 × 5 = 25` 个 AOI 桶，实现 O(1) 视口裁剪；
  3. **Actor 空间分块（`100 × 100`）**：全图 `600×600` 静态切分为 **`6 × 6 = 36` 个 `SlgRegionActor(mapId, rx, ry)`**（`rx, ry ∈ 0..5`）；
  4. **刷新配额区（`100 × 100`）**：与 Region 一一对齐，每个 Region 自主按配置密度维持本区块内的野怪与资源田数量！

### 4.2 四类地图 Actor 职责边界、防死锁 DAG 与 SLG 高并发痛点全解

```mermaid
flowchart TD
    Coord["SlgWorldCoordActor(mapId)<br/>全局低频协调<br/>• 随机落点与迁城/迁服仲裁<br/>• 玩家主城/部队全局路由索引<br/>• 关隘/圣坛/王座归属与 ID 分配"]
    RegionA["SlgRegionActor(mapId, rx, ry)<br/>空间分块 Actor（每服 36 个并行）<br/>• 本块 100×100 地块占格与障碍查询<br/>• 主城/资源田/野怪/旗帜/关隘生命周期<br/>• 2Hz 部队移动、采集、脱战回血与巡逻<br/>• 区块内 20×20 AOI 订阅与增量推送"]
    RegionB["SlgRegionActor(mapId, rx', ry')<br/>相邻空间分块 Actor"]
    Rally["SlgRallyActor(rallyId)<br/>联盟集结独立 Actor（按单次集结拉起）<br/>• 串行管理集结倒计时、容量上限与成员汇合<br/>• 成员踢出/解散退兵与到期发车合成集结大军<br/>• 集结大军行军追踪与战毕分摊返还各成员兵力"]
    Battle["SlgBattleActor(battleId)<br/>热点实时战斗 Actor（按战局按需拉起）<br/>• 1Hz 权威实时回合推进<br/>• Skill → Effect → Buff 完整引擎<br/>• 步骑弓克制 / 多队夹击围殴 / 中途撤军<br/>• 战毕结算回写与结构化战报生成"]

    Coord -- "callProto: 落格建城 / 摘城 / 跨区迁城" --> RegionA
    RegionA -- "postProto: SlgTroopHandoverAsk (单向异步交接，永不 call!)" --> RegionB
    RegionA -- "postProto: 集结汇合抵达 / 取消" --> Rally
    Rally -- "postProto: 发车生成集结大军 / 解散返兵" --> RegionA
    RegionA -- "postProto: 发起开战 / 增援入团 / 撤军指令" --> Battle
    Battle -- "postProto: 实时战拍快照(AOI广播) / 战毕回写结果" --> RegionA
    Battle -- "postProto: 战报归档与伤兵/击杀同步" --> GameCenter["Game.PlayerActor / Center.Mail"]
```

**传统 SLG 八大高并发痛点 vs Actor 模型无锁解法总览（零分布式锁、零死锁）**：

| 传统 SLG 高并发痛点 | 传统锁方案缺陷 | 本架构 Actor 模型解法 |
|---|---|---|
| **1. 单线程大地图全图瓶颈** | 千人同时行军、采集、AOI 刷新阻塞主循环 | `600×600` 静态切分为 **36 个 `SlgRegionActor`** 并行调度，各管 `100×100` 地块与 `25` 个 AOI 桶，横向多核榨干性能 |
| **2. 百人王座团战拖垮全图** | 密集技能/Buff 计算阻塞周边行军与视野同步 | 每场交战/混战群独立拉起 **`SlgBattleActor(battleId)`** 跑 1Hz 结算，仅将轻量化战拍帧异步推给 Region 广播，热点彻底隔离 |
| **3. 跨区行军双锁死锁/丢队** | 部队跨越两个分区时双向加锁易死锁或状态丢失 | 严禁 `Region <-> Region` 双向 `callProto`，采用单向异步 **`postProto(SlgTroopHandoverAsk)`** + 单调 `handoverSeq` 幂等防重 |
| **4. 集结发车/取消/迟到竞态** | 集结倒计时瞬间盟友刚好到达或队长点解散，极易吞兵 | 单次集结独占 **`SlgRallyActor(rallyId)`** 邮箱串行仲裁：先到入编、发车后到达自动原地原路退兵、解散统一广播返城，零吞兵 |
| **5. 两支敌军同毫秒到达抢同一矿点** | 并发修改矿点归属引发双占用或丢队 | 矿点归属由其所在单个 `SlgRegionActor` 邮箱串行裁决：先到者占矿，后到者在同一邮箱内立刻判定冲突并拉起 `SlgBattleActor` 抢矿 |
| **6. 出征/训练/治疗双花兵力与资源** | 并发点击出征或被攻城掠夺同时花资源导致负库存 | 单名玩家全部兵力、医院、资源严格由其唯一 **`Game.PlayerActor`** 串行预扣与入账，远端失败原地回滚 |
| **7. 永久迁服出现双城或丢城** | 跨库同步中途崩溃留下双服重复城池 | `PlayerActor` 置 `migrating` 冻结 → `slg1` 摘城确认 → MongoDB 改写 `sectorId` 且 `slgCityObjId=0` → `slg2` 唯一索引建城 + 孤儿城登录自愈 |
| **8. 跨服 KvK 赛终全服同时返乡雪崩** | 几千玩家同一秒退场打爆数据库与 RPC | `Center.SlgKvkSupervisorActor` 分片节流（如每 100ms 批量推送 50 人）有序销毁 `slg3` 临时城并解封原服虚影，平滑无毛刺 |

### 4.3 部队跨 Region 无锁异步交接协议（Handover）与 A* 寻路

当一支行军部队从 `Region(rx1, ry1)` 跨越边界进入 `Region(rx2, ry2)` 时：
1. **寻路选型与路径平滑（纯 Kotlin 零 Native 依赖，兼顾绕障真实感与笔直线条）**：
   - 不引入 Recast4j 等重型 C++/NavMesh 依赖（保持纯 Kotlin/JVM 零外部二进制依赖，Docker 跨平台零成本运行），而是在全进程共享只读的 `SlgTerrainMap`（`600×600` 仅占 `45 KB`，零锁并发读）上实现**「LOS 直线优先 + 8 方向网格 A* 绕障 + String-Pulling 折点拉直抽稀」三段式寻路**：
     - **Step 1（LOS 快速拉线）**：先做 Bresenham 视线检测，起终点之间无山脉/未架桥河道阻挡时直接生成 `2` 点笔直路径（90% 常规场景微秒级完成）；
     - **Step 2（网格 A* 真实绕障）**：遇山脉或河道阻挡时执行 8 方向启发式 A*（自动优先通过石桥与关隘），真实绕过地形障碍；
     - **Step 3（String-Pulling 拐点抽稀）**：将锯齿状格子路径按视线拉直合并，最终只保留 `2 ~ 8` 个关键拐点 `waypoints: List<TilePos>`，行军折线自然笔直、贴合石桥关隘且极省网络流量；
   - 仅高速侦察兵（`Scout`）默认高空直线无视地形，其余地面部队严格沿 `waypoints` 绕障行军！
2. **跨区块交接（Handover）**：
   - 源 `SlgRegionActor` 在 2Hz（500ms）移动 Tick 中检测到部队新坐标归属 `targetRegion != selfRegion`；
   - 源 Region 递增 `troop.handoverSeq++`，将部队从本块活跃表移出并向本块 AOI 订阅者下发离开（或由客户端跨区去重），立即向目标 Region 发射 **`postProto(SlgTroopHandoverAsk(troopState, handoverSeq))`**；
   - 目标 `SlgRegionActor` 校验 `handoverSeq` 幂等防重，接管部队状态、注册进目标 AOI 桶并向目标块订阅者推送入场，同时异步 `postProto` 更新 `SlgWorldCoordActor` 的 `troopId -> regionKey` 路由索引（供玩家随时下达中途改道/加速/撤军指令精准寻址！）；
   - **追击动态目标**：若部队追击一支已跨区的敌方部队，源 Region 找不到目标时通过 `SlgWorldCoordActor` 最新路由重新定位目标所在坐标并续行。

### 4.4 真实双维度 AOI 视野管理引擎（实体桶 AOI + 行军线穿格 AOI）

严格落实**真实服务端权威 AOI**（拒绝伪全图下发或客户端硬裁剪），融合 `ageofsea_gameserver_20250212`（`SceneAOICell` + `AbstractSceneLineObject` 穿格线广播 + `ViewportSimple/Detail` 两级同步）与本架构多 `SlgRegionActor` 分块，构建**双维度工业级 AOI 引擎**：

1. **维度一：实体空间桶 AOI（`SlgAoiBucketGrid`，每个 `SlgRegionActor` 内 `5×5 = 25` 个 `20×20` 桶）**：
   - 每个 `SlgAoiCell(cellX, cellY)` 同时维护三张紧凑集合：
     - `objectIds: MutableSet<Long>`（主城/资源田/野怪/旗帜/关隘/遗迹等静态实体）；
     - `troopIds: MutableSet<Long>`（当前位于本桶的活跃部队）；
     - `watcherPlayerIds: MutableSet<Long>`（当前视口覆盖本桶的在线观察者玩家 ID）；
   - **精确差量视野变更（Enter / Leave + 滞后防抖）**：
     - 客户端拖动/缩放相机时（每 `200ms` 或移动超过 `8` 格节流）上报 `MsgSlgViewportSubscribeReq(mapId, minX, minY, maxX, maxY, zoomLod)`；
     - 视口扩展 `+10` 格滞后缓冲（Enter 圈略小于 Leave 圈），彻底杜绝镜头在桶边界微晃时反复进出闪烁；
     - 任意时刻近/中景视口最多跨越 `1~4` 个相邻 `SlgRegionActor`；每个 Region 仅对 `addedCells = newCells - oldCells` 注册观察者并返回 `enterEntities`，仅对 `removedCells = oldCells - newCells` 注销观察者并返回 `leaveEntityIds`；
   - **O(可见人数) 精准事件扩散**：实体出生、跨桶移动（取新旧桶观察者差集分别发 `Enter / Update / Leave`）、状态变更（开盾/着火/被占领）或 `SlgBattleActor` 1Hz 战斗帧推送时，**只通知对应 `SlgAoiCell.watcherPlayerIds`**，绝不向视野外玩家多发 1 字节！
2. **维度二：长距离行军线穿格 AOI（解决「起点终点不在屏但行军线横穿屏幕」经典难题）**：
   - 每个 `SlgAoiCell` 额外维护 `passingLineIds: MutableSet<Long>`（途径本桶的行军线 ID）；
   - 每当一条行军线创建、改道或召回时，使用 **DDA/Bresenham 网格光栅化算法**算出折线段穿越的全部 `20×20` `SlgAoiCell`（跨 Region 的超长线按区块切段后通过单向 `postProto(SlgLineSegmentSyncAsk)` 异步登记到途经 Region 的对应桶）；
   - 玩家视口覆盖行军线途径的任意一个桶，立即通过 `enterLines` 看到完整发光行军光轨与阵营色；行军线改道或结束时自动注销沿途桶并精准推送 `leaveLineIds`！
3. **维度三：两级按需同步 + 远景无极缩放 LOD 切换**：
   - **视野推送只发轻量摘要（`ViewportSimple` 思想）**：仅下发 `objId / type / pos / level / ownerBrief / shield / burn / hpRatio / activeBuffIds`；玩家点击某个实体时再通过 `MsgSlgObjDetailReq` 按需拉取详细驻军/主副将/倒计时详情；
   - **远景穿云 LOD 自动降频**：当无极缩放拉远进入 `zoom < 0.38` 战略沙盘层时，自动注销高频 `SlgRegionActor` 实体桶订阅，改由 `SlgWorldCoordActor` 每 `3s` 下发宏观战略摘要（联盟领地轮廓、关隘王座归属、己方城池与红点战事脉冲），带宽直降至 `< 1 KB/s`；
   - **按 `Game` 节点聚合下行**：各 `SlgRegionActor` 每 `500ms` 将本拍 AOI 增量与 1Hz 战斗表现按玩家所在 `gameNodeId` 打包，复用 `GameBatchPushAsk` 异步批推，显著削减跨进程 gRPC 扇出！

---

## 5. 大地图核心玩法与行军指令状态机

### 5.1 英雄带兵编队（Squad Formation）与自由行军状态机

行军出征与英雄系统强绑定——**每次出征必须组建一支「英雄 + 兵种兵力」编队**：
- **编队槽位与带兵上限**：玩家可预设并同时派出 `1 ~ 5` 支行军队列（随主城等级与学院科技解锁）。每支编队由 **`1` 名主将 + `1 ~ 2` 名副将（默认主副 2 将，第 3 槽随主城等级/配置解锁）** 与 **各英雄所率领的兵种及兵力** 构成；
- **英雄带兵容量与兵种专精**：每名英雄拥有独立统帅带兵上限 `leadCapacity`（随英雄等级、星级与主城/科技成长），编队总兵力上限为编队内各英雄带兵上限之和；英雄具备专属兵种专精（步/骑/弓/法），统帅对应专精兵种触发额外属性与技能加成；
- **出征强校验与状态锁定（`Game.PlayerActor` 串行）**：
  - 同一名英雄同一时刻只能隶属 **1 支在外部队**（标记 `deployedTroopId`，回城后自动释放）；
  - 出征时串行锁定所选英雄并预扣主城空闲兵力，按编队内所有英雄及所带兵种冻结一份 **`BattleAttrSnapshot`**，同时推导出该编队的**行军移速**（取队内兵种基准移速并叠加英雄/科技/领地加速）、**总负重**与**有效攻击射程**（纯弓/法远程编队享有 `4.5~5.0` 格隔河射程，含步/骑近战则需抵近接战）；
  - 编队内所有出征英雄的主动与被动技能全部进入 `SlgBattleActor` 生效，且打野/作战胜利后由**参战编队内全部英雄共享实战经验升级**，形成「养英雄 → 扩带兵上限与强技能 → 编队出征 → 获经验与资源」的核心正循环。

每支玩家出征部队是大地图上的一等持久化实体，状态机如下：

```mermaid
stateDiagram-v2
    [*] --> Marching: 出征(打怪/采集/攻城/增援/驻扎/集结/侦查)
    Marching --> Marching: 自由改目标 / 行军加速 / 跨Region交接
    Marching --> Returning: 玩家中途撤军 / 目标消失
    Marching --> Camping: 到达空地 -> 野外驻扎
    Marching --> Gathering: 到达资源田(无冲突) -> 开始采集
    Marching --> Fighting: 接触野怪/敌队/敌矿/敌城 -> 进入 SlgBattleActor
    Marching --> Garrisoned: 到达友城/联盟建筑/王座 -> 驻防或加入集结
    Camping --> Marching: 下达新移动/攻击/采集指令
    Camping --> Fighting: 遭敌方部队野外主动攻击
    Camping --> Returning: 撤军回城
    Gathering --> Fighting: 遭敌方抢矿交战
    Gathering --> Returning: 矿点采空 / 负重满 / 主动撤军
    Fighting --> Fighting: 1Hz 实时技能/Buff交战 / 友敌新队加入围殴
    Fighting --> Gathering: 抢矿胜利接管资源田
    Fighting --> Camping: 野外击败目标原地待命(或按设置自动返程)
    Fighting --> Returning: 战败溃逃(残兵归城) / 主动中途撤军(受追击) / 打野胜利自动携带战利品返程
    Garrisoned --> Fighting: 驻防点遇袭或集结发车接战
    Garrisoned --> Returning: 撤回驻防
    Returning --> [*]: 回到主城(剩余兵力/采集资源/打野战利品入账，轻伤自动治愈)
```

### 5.2 全套 14 种特色行军类型与大地图趣味玩法矩阵（博采 `f_proj` + `ageofsea` + `LF` 之长）

除基础打怪/采集/攻城外，综合抽取三项目最具乐趣与策略深度的行军指令与大地图事件，全部接入统一的 `ESlgMarchType` 枚举与 Actor 管线：

| 分类 | `ESlgMarchType` 行军类型 | 灵感来源 | 核心玩法与策略亮点 |
|---|---|---|---|
| **自由行军与野战** | `1. MoveAndCamp`（自由移动/野外扎营） | `ageofsea` | 部队开赴任意空地驻扎待命，支持随时二次改道、占领河岸高地卡位或埋伏 |
| | `2. AttackMonster`（野外打怪） | 三项目 | 消耗体力实时交战 `Lv.1~25` 野怪，支持多队围殴、远程风筝与野怪拉脱回巢，配雷达一键搜索 |
| | `3. AttackTroop`（野外追击/截击 PvP） | `ageofsea` | 实时锁定并追击敌方在外部队（如骑兵绕后切远程弓/法队、拦截敌方采矿或返程队伍） |
| **资源与掠夺** | `4. GatherResource`（资源采集与抢矿） | 三项目 | 采集 `Lv.1~8` 粮木石金矿点，按负重与加成结算；若目标矿已有敌方驻采则直接拉起实时抢矿战 |
| | `5. AttackCity`（单队攻城掠夺） | 三项目 | 攻打无护盾敌城（自身破盾），拉起守军+城防+盟友协防实时战，胜则掠夺非保护资源并点燃城墙（城防归零强制飞城） |
| | `6. Scout`（高速侦查） | `ageofsea` / `LF` | 极速侦察兵不占主战队列，抵达瞬采敌城/矿点/关隘/王座情报并通过邮件发送结构化侦查报告 |
| **集结与联盟战** | `7. RallyStart / RallyJoin / RallyMarch`（联盟集结） | 三项目 | 独立 **`SlgRallyActor`** 仲裁，针对精英巨龙 Boss、敌城、桥梁关隘、圣坛或王座发起 `1/3/5m` 集结汇合，合成集结大军统一出征并按兵力比例分摊战损与战利品 |
| | **`8. RallyIntercept`（半路伏击反集结）** | **`f_proj` (`BUS_GATHER_BUS`)** | **高策略亮点！** 针对敌盟正在行进中的「集结大军」可单队拦截或发起己方反集结大军半路迎击，在野外强行打散敌方攻城/抢王座主力！ |
| | `9. AttackBuilding`（攻占关隘/桥梁/圣坛/旗帜/王座） | `f_proj` (`SLGBuildType`) | 攻打初态 NPC 守卫或敌盟占领的石桥关隘（控咽喉）、中立圣坛（全盟常驻攻防/采集 Buff）、联盟旗帜与中心 `4×4` 帝国王座 |
| | `10. ReinforceGarrison`（盟友增援/据点驻防） | 三项目 | 向盟友主城、联盟要塞、已占关隘或王座派驻协防部队，遇袭自动投入守方 `SlgBattleActor` 协同作战 |
| | **`11. BuildTerritory`（工兵建造/修复旗帜与要塞）** | `ageofsea` / `LF` | 盟主/副盟主放置联盟要塞或 `7×7` 领地旗帜后，成员派部队行军入驻工地加速建造（兵力越多越快），敌方可派兵强拆打断！ |
| | **`12. AllianceTrade`（联盟商队资源运输）** | `ageofsea` / `f_proj` / `LF` | 同盟成员互派商队运送粮木石金支援急需资源升级的盟友（走商栈税率与单次运量，路上呈现醒目商队行军线） |
| **奇遇与反向事件** | **`13. ExploreDiscovery`（远古遗迹/雷达奇遇探索）** | `LF` (`DISCOVERY`) + `f_proj` (`RADAR_*`) | 地图定期在玩家周边刷出闪光远古遗迹、迷雾宝箱与赏金悬赏点，派队行军抵达后随机触发「直接开箱得加速与资源 / 营救流民获赠士兵 / 触发伏兵实时开战」三类惊喜奇遇！ |
| | **`14. MonsterSiege`（兽潮攻城·反向行军防守）** | `LF` (`MONSTER_SIEGE`) | 个人/联盟可开启多波次「兽潮攻城」事件：附近野怪营地反向朝玩家主城派出绯红行军波次，玩家既可在城外拦截风筝，也可呼叫盟友 `ReinforceGarrison` 驻防死守，全波通关赢取丰厚联盟宝箱与里程碑奖励！ |

> **附：迁城与王座机制**：支持**随机迁城 / 定点迁城 / 新手迁城**（`SlgWorldCoordActor` 原子协调跨 Region 摘格与落格）；地图中心 `4×4` **帝国王座**按赛程开放争夺，持续占领达标即加冕本服国王（或跨服 KvK 霸主），享有全服/全盟专属王座 Buff 与官职任命特权！

---

## 6. 《万龙觉醒》风格大地图实时对战与三层 Skill / Effect / Buff 引擎

完整融合 **《万龙觉醒》（Call of Dragons）实时大地图战术对战体验** 与 `ageofsea_gameserver_20250212`（`SceneBattle / SceneSkillGroup / SceneBuffGroup / AbsAttributeTable`）、`f_proj_20260116`（`SLGFight`）的底层引擎精髓：**战斗绝不是「行军过去碰一下就瞬间出战报结束」，而是在大地图上持续进行、肉眼可见、可随时操作拉扯的多人实时交锋。**

### 6.1 《万龙觉醒》风格持续实时对战核心特征

1. **近战与远程真实射程体系（含隔河输出与阵型拉扯）**：
   - 兵种扩展为经典四类（或三主系 + 法师远程）：**步兵（近战坦克，射程 `1.5` 格）**、**骑兵（高机动突袭，射程 `1.5` 格）**、**弓兵（物理远程，射程 `4.5` 格）**、**法师（魔法远程 AoE/控场，射程 `5.0` 格）**；
   - **地形战术联动**：近战部队须沿桥/关隘绕过河流与山脉贴近目标，而弓兵/法师部队可站在河岸或友方步兵后排，直接跨越河道对射程内敌人发射实时箭雨/奥术飞弹，彻底还原《万龙觉醒》的地形博弈！
2. **交战中实时可操控（拉扯、风筝、切火、围殴、拉脱）**：
   - 部队进入战斗后依然保持大地图实体坐标，玩家可随时对交战中的部队下达指令：
     - **实时换目标集火**：点击另一敌队立即切换锁定；
     - **风筝与后撤拉扯**：将残血远程/主力拖离敌方射程，敌方近战追击至脱离最大追击距离（或野怪离开出生点超过 `leashRadius` 仇恨范围）时自动**拉脱并满血回巢**；
     - **动态包夹围殴与后排切入**：多支己方/盟友部队随时从侧翼加入同一场 `SlgBattleActor` 形成多打一夹击增伤，骑兵可绕过前排步兵直接突袭敌方远程弓/法队；
     - **脱离战斗**：主动指令撤军远离射程即可脱战返城（近战贴身强撤会承受一次追击伤害）。
3. **持续实时视觉反馈（非瞬间结算）**：
   - 一场常规打野或野战持续 **`10 ~ 45 秒`**（高兵力团战可持续数分钟），期间每拍实时同步兵力血条、怒气进度、远程弹道飞行、AoE 扇形/圆形技能范围释放、暴击/治疗飘字与 Buff/Debuff 图标，直到一方兵力归零、主动拉脱或全员撤离才正式结束战斗并下发邮件战报！

### 6.2 `SlgBattleActor` 独立实时战斗生命周期

当部队进入目标的有效攻击距离 `attackRange`（或主动指令攻击后追击至射程内）时：
1. 若目标尚未处于战斗中，由 `SlgRegionActor` 向 `SlgWorldCoordActor` 申请 `battleId`，`postProto` 拉起新 `SlgBattleActor(battleId)`，将双方部队快照（含当前坐标、射程、冻结后的 `BattleAttrSnapshot`、兵种分布、主副将技能列表）移交入战，并将地图上部队状态切为 `Fighting`；
2. 若目标已在某场 `battleId` 战斗中（例如盟友赶来**多队围殴同一野怪**、**远程后排架枪输出**或**骑兵绕后切入**），直接向该 `SlgBattleActor(battleId)` 投递 `SlgBattleJoinAsk`，新部队动态加入战局并实时参与空间位置/射程/AoE 判定，**无缝支持 1v1、Nv1 围殴、NvM 自由团战与集结攻防**！
3. `SlgBattleActor` 内部采用 **双频协程节拍**（均防积压）：
   - **每 500ms（2Hz 空间追击与射程拍）**：同步各交战部队实时移动/追击/拉扯位移、检查是否超出 `attackRange` 或触发野怪 `leashRadius` 仇恨拉脱；
   - **每 1000ms（1Hz 战斗技能与 Buff 拍）**：执行完整普攻、远程弹道、Skill → Effect → Buff 管线与兵损计算，将精简战拍帧经 `SlgRegionActor` 按 `GameBatchPushAsk` 广播给 AOI 视野内全部在线玩家！

### 6.3 三层配置驱动架构：`Skill → Effect → Buff`

全部战斗规则由 Luban Excel 配置表（`SkillConfig.xlsx` / `SkillEffectConfig.xlsx` / `BuffConfig.xlsx`）驱动，服务端按 `enum` 工厂映射执行，策划热更配置表即可创造新英雄与新机制：

```mermaid
flowchart LR
    subgraph Trigger["1. Skill 层（技能触发与目标选择）"]
        S1["触发时机 ESkillTriggerTiming<br/>• OnBattleStart (开战被动)<br/>• OnRageFull (满1000怒主动大招)<br/>• OnNormalAttack (普攻后)<br/>• OnBeHit (受击反击)<br/>• OnHpBelow (残血触发)<br/>• OnRoundTick (周期触发)"]
        S2["前置校验<br/>• 沉默/控制检查<br/>• 冷却回合 CD / 概率<br/>• 兵种限定(全/步/骑/弓)"]
        S3["目标选择器 ESkillTargetType<br/>• CurrentTarget (主目标)<br/>• EnemyAoeCircle (圆形多目标上限N)<br/>• EnemyAoeFan (扇形多目标)<br/>• Self (自身)<br/>• FriendlyAoe (周围友军围殴队)"]
    end

    subgraph Effect["2. Effect 层（原子效果管线）"]
        E1["DirectDamage / SkillDamage<br/>(系数伤害 + 暴击 + 兵种克制)"]
        E2["TrueDamage<br/>(无视防御/护盾穿透伤)"]
        E3["HealLightWound<br/>(治疗本场轻伤兵回血)"]
        E4["AddShield<br/>(生成吸收护盾池)"]
        E5["ModifyRage<br/>(增怒 / 吸怒 / 减敌怒)"]
        E6["ApplyBuff / DispelBuff<br/>(挂 Buff / 驱散增益或净化减益)"]
        E7["ExtraAttack<br/>(触发额外普攻连击)"]
    end

    subgraph Buff["3. Buff 层（状态与生命周期）"]
        B1["属性修正 ExtraAttribute<br/>(加减攻/防/血/增减伤/怒气效率)"]
        B2["周期效果 DOT / HOT<br/>(每拍灼烧/流血扣兵 / 持续治疗)"]
        B3["强控状态 Control<br/>(Silence沉默 / Disarm缴械 / Stun眩晕)"]
        B4["叠加与覆盖规则 EBuffStackRule<br/>• Refresh (刷新时长)<br/>• Stack (叠层上限N并刷新)<br/>• ReplaceHigher (高值覆盖)<br/>• Coexist (独立共存)"]
    end

    S1 --> S2 --> S3 --> Effect
    E6 --> Buff
    Buff -- "实时修正属性 / 拦截行动 / 每拍触发DOT" --> Trigger
```

### 6.4 1Hz 单拍权威结算管线（每 1000ms 执行一次）

每个战斗拍 `round++` 在 `SlgBattleActor` 邮箱内严格按以下确定性顺序执行：

1. **阶段 1 — 拍初周期与 Buff 结算**：
   - 所有存活参战部队执行 Buff 生命周期推进：结算 `DOT`（灼烧/流血伤害）与 `HOT`（持续治疗轻伤）、递减 Buff 剩余拍数并清理到期 Buff、重算当前动态生效属性（`baseSnapshot + activeBuffAttrs`）；
   - 处理已提交的中途撤军队列：撤军部队承受锁定它的敌队一次**追击伤害**后脱离战斗，状态切回 `Returning` 回交 `SlgRegionActor`；
2. **阶段 2 — 普攻、反击与怒气累积**：
   - 未处于 `Stun（眩晕）` 或 `Disarm（缴械）` 的部队对当前锁定目标发动普攻（同时触发受击方基础反击伤害，模拟 ROK 围殴反伤真实手感）；
   - **兵种克制与射程定位**：步兵克骑兵（`+15%`）、骑兵克弓/法（`+15%`，且高移速易切后排）、弓兵/法师克步兵（`+15%`，且具备远程 `4.5~5.0` 格射程可隔河输出）；
   - **仅近战贴身触发反击**：被远程超距攻击时，若受击方为近战且目标在自身射程外，受击方不会凭空隔空反伤，必须追近至射程内才可还手（还原《万龙觉醒》真实远程风筝体验！）；
   - **多队夹击/围殴增伤**：当目标同时被 `k` 支敌队围攻时（`k >= 2`），从第 2 支队起每多 1 队，全部围攻方获得 `+5%` 夹击增伤（上限 `+25%`），鼓励玩家多队列包夹或盟友合围；
   - 普攻与受击为部队累加怒气（默认普攻 `+100`、受击 `+50`，受怒气回复 Buff 与技能加成）；
   - 依次检出 `OnNormalAttack`、`OnBeHit`、`OnHpBelow`、`OnRoundTick` 触发型技能；
3. **阶段 3 — 满怒主动大招释放**：
   - 怒气达到 `1000` 且未处于 `Silence（沉默）` / `Stun（眩晕）` 的部队，扣除 `1000` 怒气释放**主将主动大招**（下一拍若副将大招就绪再释放副将主动技，避免同拍叠加爆炸，与 ROK 经典节奏一致）；
   - 按 `SkillConfig.effectIds` 顺序依次执行所有原子 `Effect`，处理护盾优先吸收、AoE 伤害递减（如多目标每多命中 1 队递减 `15%`）与 Buff 挂载；
4. **阶段 4 — 兵损分层与胜负判定**：
   - **伤害转兵损公式（开方非线性平衡，防高兵力绝对碾压）**：
     $$\text{RawDmg} = \sqrt{\text{AtkTroops}} \times \frac{\text{AtkAttr}}{\max(100,\ \text{DefAttr})} \times \text{SkillFactor} \times (1 + \text{DmgUp} - \text{DmgDown}) \times \text{CounterMult} \times \text{FlankMult}$$
   - **三层伤亡归宿（兼顾策略代价与爽感）**：
     - **打野怪（PVE）**：`80%` 轻伤（战毕回城自动免费恢复）、`20%` 重伤（进内城医院治疗）、`0%` 阵亡；
     - **野外 PvP / 抢矿**：`50%` 轻伤、`45%` 重伤（超医院容量部分转阵亡）、`5%` 直接阵亡；
     - **攻城战**：攻方 `35%` 轻伤 / `45%` 重伤 / `20%` 阵亡；守方 `40%` 轻伤 / `55%` 重伤 / `5%` 阵亡（守城优势）；
   - 某一方全部部队兵力归零时立即判定战斗结束：汇总伤害统计、技能释放次数、击杀数、资源掠夺/野怪掉落，生成结构化 **`SlgBattleReport`** 经 `Center.MailService` 发送给所有参战玩家，将存活部队与战损同步回 `SlgRegionActor` 和 `Game.PlayerActor`，最后自动关闭并回收 `SlgBattleActor`！

### 6.5 统一分来源属性聚合表（参考 AgeOfSea `AbsAttributeTable`）

为确保「内城养成越高，大地图战斗越强」且单调可追溯，在 `Game.PlayerActor` 内存维护 `SlgAttrTable`：
- **三维索引结构**：`attrType(ESlgAttrType) -> sourceType(ESlgAttrSource) -> sourceKey(String) -> attrValue(Long)`；
- **六大属性来源**：`Building（建筑）`、`Tech（学院科技）`、`Hero（英雄等级/星级/被动）`、`AllianceTech（联盟科技）`、`ItemBuff（道具/增益）`、`KingdomBuff（王座官职/领地加成）`；
- 任一养成升级（如学院科技升级、建筑完工、英雄升星）只需按 `(sourceType, sourceKey)` 精准替换旧条目并增量重算总属性，**杜绝重复叠加与卸载残留**；
- 部队出征时，将「玩家全局属性 + 该队列主副将专属属性 + 兵种基础三维」合并冻结为一份不可变 **`BattleAttrSnapshot`** 随部队发送给 `slg` 节点；同时向客户端推送最新综合战力与属性面板。

---

## 7. 内城养成与大地图持久化设计

### 7.1 内城六大养成闭环（全计时接入 `GameClock`）

所有内城养成操作由 `Game.PlayerActor` 单邮箱串行处理，零锁保一致，计时全部采用 `GameClock.nowMillis()`（Insight 调快时间后建筑/科技/造兵/治疗立刻到期完工，极易验证！）：

| 模块 | 核心机制与业务规则 |
|---|---|
| **四基础资源与仓库** | 粮（`itemId=1001`）、木（`1002`）、石（`1003`）、金（`1004`）统一归入 `DbPlayer.items` 背包体系；城内农田/伐木场/采石场/金矿按建筑等级离线累计产出（上限 12 小时，点击一键收取）；仓库按等级提供不可被掠夺的资源保护上限。 |
| **建筑与建造队列** | 11 类核心建筑（主城大厅、农场、伐木场、采石场、金矿、步兵营、骑兵营、弓兵营、学院、医院、仓库、城墙、战争大厅）；默认 1 条永久队列 + 道具解锁第 2 队列；支持**向联盟发起帮助**（每次盟友点击帮助减少剩余时间 `max(1分钟, 1%)`，上限由主城等级决定）及消耗通用/建筑加速道具减时。 |
| **学院科技树** | 分为**经济线**（4 资源产量、采集加速、负重提升）与**军事线**（步/骑/弓攻防血、行军速度、出征队列数量上限、医院容量）；单研究队列，支持联盟帮助与研究加速。 |
| **造兵与医院治疗** | 步兵（近战盾）/骑兵（高机动突袭）/弓兵（物理远程）/法师（魔法远程 AoE）四大兵种各设 `T1 ~ T4` 四阶（需对应学院科技解锁），兵营支持造兵与低阶晋升；重伤兵进入医院（不占出征名额），可选择部分或全量消耗资源治疗并支持治疗加速与联盟帮助；超医院容量的重伤兵自动转阵亡。 |
| **英雄养成与带兵编队** | 首发配置 **8 名特色奇幻英雄**（如圣盾骑士-步兵专精减伤护盾、烈焰魔导-法师专精 AoE 灼烧、疾风枪骑-骑兵专精高移速破甲冲锋、精灵神射-弓兵专精超远风筝、自然德鲁伊-群疗与采集辅助等）；支持酒馆招募/信物升星/打野实战与经验书升级/技能升级；**英雄等级与星级直接决定单英雄带兵上限 `leadCapacity`**，玩家可自由配置多个英雄带各自兵种兵力组成编队（预设编队槽 + 快捷一键满兵出征），编队内全部英雄技能均在 `SlgBattleActor` 生效。 |
| **道具加速与护盾** | 复用既有 `ItemService` 与商城系统：新增通用/建筑/科研/造兵/治疗/行军加速卡（5m/15m/60m）、和平护盾（8h/24h）、定点迁城令、随机迁城令、体力药水、**移民令（1服↔2服迁服）**、**跨服传送令（KvK 进出）**。 |

### 7.2 MongoDB 持久化与宕机/重启恢复策略

1. **新增 MongoDB 集合（`server/common/db/`）**：
   - `DbSector`（集合 `Sector`）：区服配置与战区归属；
   - `DbSlgMapObj`（集合 `SlgMapObj`）：大地图持久化实体（主城、联盟要塞、联盟旗帜、王座奇观、活跃资源田、精英野怪），建立复合索引 `(mapId ASC, regionX ASC, regionY ASC)` 与唯一索引 `(mapId ASC, ownerPlayerId ASC, objType ASC)`（防同服双主城！）；
   - `DbSlgTroop`（集合 `SlgTroop`）：大地图持久化部队（行军、采集、扎营、驻防、集结状态与路径），建立索引 `(mapId ASC, regionX ASC, regionY ASC)` 与 `(ownerPlayerId ASC)`；
   - `DbSlgKvkState`（集合 `SlgKvkState`）：战区 KvK 赛季当前阶段、各阶段时间戳、阵营积分与历史战果。
2. **脏标批量落盘 + 优雅停服全量刷盘**：
   - 各 `SlgRegionActor` 内存维护 `dirtyObjIds / deletedObjIds / dirtyTroopIds`，每 **`30 秒`** 异步批量写回 MongoDB（主城创建/迁城/迁服摘城等关键节点**立即同步落盘**，确保绝不丢城）；
   - 优雅停服 `SlgStart.stop()`：先向所有 `SlgBattleActor` 广播优雅中止（按当前剩余兵力保存并安全脱战回写 Region），再触发全部 36 个 `SlgRegionActor` 执行全量脏数据刷盘后关闭；
   - **进程启动自动恢复**：`slg` 启动时按自身 `mapId` 从 MongoDB 一次性加载 `DbSlgMapObj` 与 `DbSlgTroop`，按坐标分发至 36 个 `SlgRegionActor` 重建占格矩阵与 AOI 桶，按 `GameClock.nowMillis()` 补偿离线期间的行军进度与采集进度，并按密度补刷缺口野怪与资源田，重启后大世界无缝延续！

---

## 8. 协议规划、Luban 配置表与模块代码目录

### 8.1 客户端 Protobuf 协议号段规划（零冲突）

严格遵循 `AGENTS.md` 硬性规范（`Req` 奇数、`Resp/Push` 偶数、`ErrorCode` 内置回包、行尾注释列对齐）：

| 新增 `.proto` 文件 | `MsgId` 号段 | `ErrorCode` 号段 | 核心协议一览 |
|---|---|---|---|
| `protobuf/client/slg_city.proto` | `2000 ~ 2099` | `2000 ~ 2099` | `SlgCityInfoReq/Resp`（全量内城快照）、`SlgResourceCollectReq/Resp`、`SlgBuildUpgradeReq/Resp`、`SlgQueueSpeedupReq/Resp`、`SlgTechResearchReq/Resp`、`SlgTrainTroopReq/Resp`、`SlgHealWoundedReq/Resp`、`SlgHeroUpgradeReq/Resp`、`SlgHeroStarUpReq/Resp`、`SlgHeroSkillUpReq/Resp`、`SlgFormationSaveReq/Resp`（保存英雄带兵预设编队）、`SlgCityUpdatePush`、`SlgQueueFinishPush`、`SlgAttrUpdatePush` |
| `protobuf/client/slg_map.proto` | `2100 ~ 2199` | `2100 ~ 2199` | `SlgViewportSubscribeReq/Resp`、`SlgMapSearchReq/Resp`、`SlgMarchCreateReq/Resp`（出征）、`SlgMarchRedirectReq/Resp`（自由改目标/扎营）、`SlgMarchSpeedupReq/Resp`、`SlgMarchRecallReq/Resp`（撤军）、`SlgScoutReq/Resp`、`SlgCityRelocateReq/Resp`（随机/定点迁城）、`SlgPeaceShieldReq/Resp`、`SlgBookmarkOpReq/Resp`、`SlgViewportSnapshotPush`、`SlgMapDeltaPush`（2Hz 实体与行军增量）、`SlgBattleFramePush`（1Hz 实时战斗兵力/怒气/技能/Buff/飘字）、`SlgAttackWarnPush`（敌袭红光预警） |
| `protobuf/client/slg_cross.proto` | `2200 ~ 2299` | `2200 ~ 2299` | `SlgGuildHelpListReq/Resp`、`SlgGuildHelpClickReq/Resp`、`SlgGuildTechDonateReq/Resp`、`SlgGuildFlagBuildReq/Resp`、`SlgRallyListReq/Resp`、`SlgRallyCreateReq/Resp`、`SlgRallyJoinReq/Resp`、`SlgWonderInfoReq/Resp`、`SlgMigratePreviewReq/Resp`（迁服条件预检）、`SlgMigrateServerReq/Resp`（**1服↔2服迁服按钮**）、`SlgKvkInfoReq/Resp`、`SlgKvkEnterReq/Resp`（进入跨服战场）、`SlgKvkExitReq/Resp`（返回本服）、`SlgMigrateSuccessPush`、`SlgKvkStatePush` |

同时扩展既有 `login.proto`（`SectorInfo` 增加 `hasRole / roleNickname / castleLevel / power / allowMigrateIn`）与 `common.proto`（`GameType.GameSlg = 7`、`PlayerBrief` 增加 `sectorId / slgPower / slgCastleLevel`）。

### 8.2 内部 gRPC 协议扩展（全 Protobuf `Ask / Answer`）

- **新增 `protobuf/rpc/slg_map_rpc.proto`（`SlgMapRpcService`，挂载于 `SlgStart`）**：
  - `SpawnCity` / `RemoveCityForMigrate` / `ToggleCrossShadow` / `RelocateCity` / `SetPeaceShield`
  - `SubscribeViewport` / `UnsubscribeViewport` / `SearchMapObj`
  - `CreateMarch` / `RedirectMarch` / `SpeedupMarch` / `RecallMarch` / `CreateScout` / `CreateRally` / `JoinRally` / `BuildGuildFlag`
  - `GetWonderInfo` / `AdminResetMap`（仅限 KvK 重置与运维）
- **扩展 `protobuf/rpc/center_rpc.proto`**：
  - 地图路由：`SlgRegisterMapNode`、`SlgResolveMapNode`；
  - 跨服 KvK：`SlgKvkGetInfo`、`SlgKvkReportScore`、`SlgKvkAdminAdvancePhase`；
  - 联盟扩展：`GuildHelpAdd/Click`、`GuildTechDonate`、`GuildTerritorySync`、`SlgMigrateSyncRankAndChat`；
- **扩展 `protobuf/rpc/game_rpc.proto`**：
  - 新增 `NotifySlgTroopReturn(GameSlgTroopReturnAsk)`（部队归城返还兵力/重伤/采集资源/打野掉落）、`NotifySlgBattleSettle(GameSlgBattleSettleAsk)`（战损、击杀数、医院伤兵与任务触发）、`NotifySlgCityPlundered(GameSlgCityPlunderedAsk)`（攻城被掠夺扣资源与城墙燃烧同步）；
  - 既有 `BatchPushClientMsg(GameBatchPushAsk)` 零改动直接承载大地图 2Hz AOI 与 1Hz 战斗聚包推送！

### 8.3 Luban 策划配置表清单（全部归口 `server/common`）

| Excel 表 | 对应 `IConfigModule`（`game.common.modules.slg.config`） | 核心配置内容 |
|---|---|---|
| `SlgBuildingConfig.xlsx` | `SlgBuildingConfigModule` | 建筑类型 × 等级：前置建筑、资源消耗、耗时、产能/容量/属性加成、战力 |
| `SlgTechConfig.xlsx` | `SlgTechConfigModule` | 学院科技与联盟科技等级、前置科技、消耗、耗时、属性加成 |
| `SlgUnitConfig.xlsx` | `SlgUnitConfigModule` | 步/骑/弓/法 `T1~T4` 攻防血、**攻击射程 `attackRange`**、移速、负重、造价、耗时、兵种克制矩阵 |
| `SlgHeroConfig.xlsx` | `SlgHeroConfigModule` | 8 名奇幻英雄基础成长、星级上限、绑定主动技/被动技 ID、立绘 Key |
| `SlgSkillConfig.xlsx` | `SlgSkillConfigModule` | 技能触发时机、条件、怒气/CD、目标选择器、关联 `effectIds` 列表 |
| `SlgSkillEffectConfig.xlsx` | `SlgSkillConfigModule` | 原子效果类型（直伤/AoE/真伤/治疗/护盾/增减怒/挂 Buff/驱散/连击）与参数 |
| `SlgBuffConfig.xlsx` | `SlgSkillConfigModule` | Buff 类型（属性/DOT/HOT/控制）、叠层与覆盖规则、持续拍数、可驱散标记、图标 Key |
| `SlgMapObjConfig.xlsx` | `SlgMapConfigModule` | 资源田 Lv.1~8、野怪 Lv.1~25、精英 Boss、王座奇观属性、刷怪密度与掉落表 |
| `SlgKvkConfig.xlsx` | `SlgKvkConfigModule` | KvK 各阶段时长、阵营出生区范围、积分规则与三榜排名奖励 |
| `GlobalConfig.xlsx`（扩展） | `SlgConfigModule` | 地图尺寸（`600`）、分块数（`6×6`）、迁服 CD、移民令 itemId、跨服令 itemId、体力上限与恢复速度 |

### 8.4 新增与扩展模块目录规划（严格遵守 Actor 三件套规范）

```text
server/
├── common/src/main/kotlin/game/common/
│   ├── nacos/NodeKind.kt                        # 新增 NodeKind.slg
│   ├── redis/RedisKeyEnum.kt                    # 新增 SLG 本服/KvK 排行榜 Key 前缀
│   ├── db/
│   │   ├── DbSector.kt                          # 新增：多区服配置文档
│   │   ├── DbAccount.kt                         # 升级：players 列表支持每服独立角色
│   │   ├── DbPlayer.kt                          # 升级：sectorId/currentMapId/slgData
│   │   ├── DbGuild.kt                           # 升级：sectorId/领地/科技/帮助
│   │   ├── DbSlgMapObj.kt                       # 新增：大地图静态实体文档
│   │   ├── DbSlgTroop.kt                        # 新增：大地图部队文档
│   │   ├── DbSlgKvkState.kt                     # 新增：KvK 赛季状态文档
│   │   └── model/slg/                           # SlgPlayerData / SlgBuilding / SlgHero / BattleAttrSnapshot 等内嵌模型
│   └── modules/slg/config/                      # 全部 SLG Luban ConfigModule 归口 common
├── slg/                                         # 新增独立 Gradle 模块（SLG 大地图进程）
│   ├── build.gradle.kts
│   └── src/main/kotlin/game/slg/
│       ├── SlgStart.kt                          # 根包唯一启动类（挂载 SlgMapRpcImpl）
│       ├── rpc/SlgMapRpcImpl.kt                 # gRPC 入口，零 Bean 转换透传 SlgMapService
│       └── modules/
│           ├── actorHandler/
│           │   ├── SlgWorldCoordActorHandler.kt
│           │   ├── SlgRegionActorHandler.kt
│           │   ├── SlgRallyActorHandler.kt
│           │   └── SlgBattleActorHandler.kt
│           ├── world/                           # 全局协调领域
│           │   ├── SlgWorldService.kt           # 唯一对外入口
│           │   ├── actor/                       # SlgWorldCoordActor.kt / Id.kt / State.kt
│           │   ├── manager/                     # 选点落城 / 迁服拆建 / 寻路地形 / 雷达搜索 / 关隘与王座奇观
│           │   └── model/                       # SlgTerrainMap / SlgAStarPathfinder
│           ├── region/                          # 空间分块领域（36 块并行）
│           │   ├── SlgRegionService.kt          # 唯一对外入口
│           │   ├── actor/                       # SlgRegionActor.kt / Id.kt / State.kt
│           │   ├── manager/                     # 占格 / 2Hz行军与跨区Handover / 采集 / 商队 / 刷怪 / 20x20 AOI聚包 / 30s脏盘
│           │   └── model/                       # SlgMapObjectEntity / SlgTroopEntity / SlgAoiBucketGrid
│           ├── rally/                           # 联盟集结独立仲裁领域
│           │   ├── SlgRallyService.kt           # 唯一对外入口
│           │   ├── actor/                       # SlgRallyActor.kt / Id.kt / State.kt
│           │   ├── manager/                     # 集结创建 / 盟友汇合 / 踢人解散 / 到期合成大军发车 / 战毕分红
│           │   └── model/                       # SlgRallyState / SlgRallyMember
│           └── battle/                          # 独立 1Hz 实时战斗与技能/效果/Buff 引擎
│               ├── SlgBattleService.kt          # 唯一对外入口
│               ├── actor/                       # SlgBattleActor.kt / Id.kt / State.kt
│               ├── manager/                     # SlgBattleTickManager / SlgSkillPipelineManager / SlgEffectExecutorManager / SlgBuffLifecycleManager / SlgBattleReportManager
│               └── model/                       # BattleUnit / ActiveBuff / RoundFrame / BattleReportData
├── game/src/main/kotlin/game/game/modules/slg/
│   ├── SlgService.kt                            # Game 侧 SLG 领域唯一入口
│   ├── handler/                                 # 单 Req 单 AbsPlayerRequestHandler（内城/行军/迁服/KvK）
│   └── manager/                                 # SlgCityManager / SlgAttrTableManager / SlgHeroManager / SlgMapProxyManager / SlgMigrateManager / SlgKvkProxyManager
├── center/src/main/kotlin/game/center/modules/
│   ├── slgroute/                                # SlgMapRouteActor（三件套）+ 地图节点路由
│   ├── slgkvk/                                  # SlgKvkSupervisorActor（三件套）+ KvK 赛程编排
│   └── guild/                                   # 升级按 sectorId 隔离 + 帮助/科技/领地/集结
└── insight/src/main/kotlin/game/insight/modules/slg/
    └── controller/                              # SlgClusterStatusController / SlgKvkPhaseController / SlgGmGrantController
```

---

## 9. 精致 2.5D 中世纪奇幻视觉与 Vue 3 前端渲染设计

为了把 SLG 大地图做得赏心悦目、层次分明且在浏览器内稳定保持 60fps，前端采用 **「ROK（《万国觉醒》）手绘奇幻中世纪 2.5D 等距视觉规范」**，结合分层渲染与多级 LOD：

### 9.1 入口直达与 1:1 概念图视觉还原基准

- **大厅直达大地图（零中间页）**：玩家在大厅点击第 7 张玩法卡片 **「SLG 策略王国」** 后，**直接全屏跳转至下图所示的 2.5D 奇幻中世纪大地图主页面**（镜头默认平滑定焦在己方主城与周边疆域；双击己方主城、滚轮极限放大 `>= 2.10x` 或点击左下角「进城」按钮即可无缝飞镜切入内城养成界面）；
- **概念预览图即实装视觉验收标准**：以下概念图（`imgs/35_slg_worldmap_concept.jpg`）作为实装阶段的视觉基准，UI 坚持「全屏沉浸画布 + 精致铜金描边极简 HUD」（左上资源/战力条 + 右上圆形古铜小地图与 `1服 / 迁服` 快捷入口），绝不用厚重遮挡面板破坏地图观感：

![SLG 2.5D 中世纪奇幻大地图视觉设计概念图](../../imgs/35_slg_worldmap_concept.jpg)

#### 高精度美术资产与渲染还原方案（杜绝粗糙程序色块）

为确保实机 Vue 3 前端真正达到预览图级别的手绘奇幻 2.5D 质感，实装阶段采用**「AI 统一画风精绘透明底精灵图集 + 预烘焙等距手绘地形 + 动态粒子/光效合成」**方案（全部静态资源归口 `client/src/assets/slg/`，统一暖日光影角度与 2.5D 等距视角）：

| 资产分层 | 精灵与贴图清单（AI 精绘 + 透明通道抠图） | 运行时渲染合成 |
|---|---|---|
| **地形底图与自然地貌** | 手绘翡翠草地无缝底纹、古松森林丛贴图、雪顶山脉模块（大/中/小）、碧水河道与石桥贴图、金色乡间土路瓦片 | OffscreenCanvas 分块预烘焙静态地形底板 + 水面流动高光动画，保证 60fps 零卡顿拖动 |
| **2.5D 城池与奇观精灵** | 3 阶玩家主城（木石堡 / 蓝顶石城 / 金顶宏城）、中心大理石金顶帝国王座、联盟要塞、石桥关隘、中立圣坛、飘动联盟旗帜（蓝/红/金） | 按 Y 轴深度排序绘制 + 柔化落地阴影；和平护盾叠加半透明青蓝径向球体穹顶与折射光晕 |
| **资源田、野怪与奇遇精灵** | 金麦风车农田、原木伐木场、蓝晶采石场、矿车金矿、野蛮人营地、火山熔岩暗焰巨龙 Boss 巢穴、神秘远古遗迹 | 叠加微动画（风车缓转、营地篝火摇曳、火山熔岩呼吸光、遗迹星辉粒子） |
| **兵种方阵、英雄与战斗 VFX** | 步兵/骑兵/弓兵/法师微型 2.5D 小队精灵（4~8 朝向镜像）、8 名英雄高清立绘、16+ 技能与 Buff 精致图标 | 弯曲渐变双层流光行军线 + 远程箭雨/火球弹道 + 金色 AoE 爆发光环 + 血条/怒气/Buff 图标 + 飘字 |

### 9.2 无极缩放特效（Seamless Infinite Zoom）与分层渲染管线

复刻《万国觉醒》最具惊艳感的**「内城 ↔ 战术大地图 ↔ 穿云战略沙盘」无缝无极缩放特效**，前端基于 Vue 3 + Canvas 2D / PixiJS 构建 **7 层 2.5D 渲染管线 + 连续弹簧相机**：

#### （1）无极缩放四段连续过渡与穿云特效

- **连续指数弹簧相机（`zoom ∈ [0.12, 2.50]`）**：滚轮 / 双指捏合以**鼠标指针所在世界坐标为锚点**做指数插值缩放，配惯性阻尼与边界弹性回弹，60fps 丝滑无锯齿、绝不出现离散档位卡顿跳变；
- **四段视觉无缝渐变曲线（Alpha Cross-Fade）**：
  1. **`zoom ∈ [2.10, 2.50]`（极限放大无缝穿入内城）**：当镜头锚定在己方主城持续放大超过 `2.10x` 时，主城城墙外围渐隐、高细节内城建筑布局平滑淡入（同时保留顶部「大地图 / 内城」一键缓动飞镜按钮），实现「从百里疆域一镜拉近到城内兵营」的震撼观感；
  2. **`zoom ∈ [0.85, 2.10]`（近景战术层）**：全量绘制 2.5D 建筑阴影、摇曳树木与河流波光、步/骑/弓动画行军方阵、1Hz 实时战斗血条/怒气条/技能范围特效/伤害飘字与微型 Buff 图标；
  3. **`zoom ∈ [0.38, 0.85]`（中景行军与穿云过渡层）**：在 `0.38 ~ 0.55` 区间动态激活**多层视差漂浮云海（Parallax Cloud Veil）**，镜头拉远穿过柔和云雾的同时，微观小人与飘字平滑渐隐（`alpha: 1 -> 0`），放大后的城池/矿点简标、发光行军光轨、联盟集结大箭头与领地旗帜轮廓平滑浮现（`alpha: 0 -> 1`）；
  4. **`zoom ∈ [0.12, 0.38]`（远景王国战略沙盘层）**：镜头冲破云层俯瞰整张 `600×600` 王国大陆，无缝切换为羊皮纸质感地形与高亮联盟色块疆域图，清晰标出 1服/2服 联盟版图、关隘要塞归属、帝国王座圣光柱、敌袭红点脉冲与全图集结战事热点，并自动切换低频宏观摘要订阅（带宽 `< 1 KB/s`）；
- **视觉特效点缀**：水面流动高光、领地边界流光扫描、城池护盾动态能量波纹、迁城/迁服落地时的金色传送法阵光柱、以及从 1服 迁往 2服 时的「高空穿云转场飞镜」特效！

#### （2）7 层 2.5D 画布与极简 HUD 交互

1. **Layer 0 — 分层生态地形底图**：确定性分形噪声按 Zone 1/2/3 混合翡翠草地、古松森林、金沙道路、雪山山脉与流动波光碧水河道，预烘焙 OffscreenCanvas 瓦片缓存保障 60fps；
2. **Layer 1 — 联盟领地与战略边界**：带柔和发光描边的半透明联盟色块领地、随风微摆的联盟旗帜、关隘防线与王座辐射圣光圈；
3. **Layer 2 — 2.5D 静态世界建筑**：按 Y 轴深度排序绘制多阶玩家主城（蓝光脉动和平护盾穹顶、城墙着火粒子、跨服虚影半透明光效与等级铭牌）、4 类特色资源田、野怪营地、火山暗焰巨龙 Boss 堡垒、石桥关隘、中立圣坛与中心金顶大理石帝国王座；
4. **Layer 3 — 超清晰行军光轨与 2.5D 动画小队**：
   - **高对比度双层行军线渲染**：底层加微暗描边投影保证在草地/雪山/碧水上都清晰锐利，上层绘制带流动方向的动态虚线光轨、拐点柔化弧角与目标靶心波纹；
   - **6 类颜色 + 线型语义一眼识别**：**翠绿流光虚线（己方常规）**、**天蓝双轨线（盟友增援/驻防）**、**琥珀金加粗脉冲线（联盟集结大军，带倒计时盾徽）**、**暖金点状线（联盟商队运输）**、**青白高速细线（侦察兵）**、**绯红高频告警闪烁线（敌袭/攻城/兽潮攻城/反集结拦截）**；
   - **行军交互与小队动画**：鼠标悬停或选中行军线时整条折线高亮并弹出操作浮签（发起人/兵种兵力/剩余秒数/快捷加速·改道·撤军·反集结拦截）；小队按兵种组合显示微型步/骑/弓/法方阵沿折线切向插值移动，附带主将圆形头像与倒计时胶囊；
5. **Layer 4 — 1Hz 实时战斗表现层**：交战单位上方实时渲染紧凑双条 HUD（兵力血条 + 金色怒气条）、脚下圆形/扇形技能范围特效（烈焰爆发、圣盾光环、剑气斩击）、上浮暴击/治疗飘字与最多 5 枚微型 Buff/Debuff 状态角标（悬停看详情与剩余拍数）；
6. **Layer 5 — 穿云视差与战略沙盘覆盖层**：无极缩放中远景穿云粒子、战略疆域色块、联盟大字铭文、王座光柱与全图战事热力脉冲；
7. **Layer 6 — 极简 HUD 与核心交互入口**：
   - 顶部：四资源余额 + 战力 + 体力条 + **当前区服徽章（`1服` / `2服` / `KvK 跨服战场`）**；
   - 右上角：可折叠实时小地图 + **缩放比例滑块/复位键** + **「迁服」显眼按钮**（打开 `SlgMigrateDialog.vue`，清晰展示目标服列表、前置条件勾选灯、移民令库存与一键迁服确认）+ **「KvK 跨服战场」入口按钮**；
   - 左下角：内城/大地图无缝飞镜切换按钮、雷达搜索弹窗（秒搜指定等级野怪/矿点）、坐标书签、在外部队快捷队列条（点击飞镜追踪、加速、改道、扎营或撤军）；
   - 右下角：英雄/编队/科技/医院/联盟战争（帮助 + 集结 + 领地 + 商队）快捷栏 + 升级版邮箱战报弹窗（图文展示回合曲线、技能/Buff 触发统计与战损明细）。

---

## 10. 实施阶段规划与验收标准

待本共识文档审核通过后，按以下 **6 个阶段** 稳步实施，每阶段独立编译与自动化单测全绿后推进：

| 阶段 | 核心交付内容 | 阶段验收标准 |
|---|---|---|
| **阶段一：多区服基础设施、Luban 配置表与 Protobuf 协议** | 新增 `DbSector`、升级 `DbAccount.players` 与选服多角登录（默认 1服/2服）；新增 `NodeKind.slg` 与 `server/slg` 骨架；新增 SLG 9 张 Excel 配置表与 `common` ConfigModule；编写 `slg_city / slg_map / slg_cross / slg_map_rpc.proto` 并导出前后端代码 | `./gradlew :server:installDist` 编译通过；1账号可在 1服、2服分别建角登录互不干扰；配置与协议导出零报错。 |
| **阶段二：内城六大养成、属性聚合表与联盟分服升级** | 实现 `Game` 侧 `modules/slg/` 内城资源、建筑队列、学院科技、造兵、医院、英雄与 `SlgAttrTable`；升级 `Center.Guild` 支持 `sectorId` 隔离与帮助/科技/集结；接入 `GameClock` 与 `ItemService` | Kotlin 单测覆盖：升级建筑/科技/英雄后 `SlgAttrTable` 单调递增且卸载无残留、联盟帮助减时、Insight 推进时间队列秒完工、1服/2服联盟与聊天严格隔离。 |
| **阶段三：大地图两级 Actor 拆分与自由行军/采集/寻路（`server/slg`）** | 实现 `SlgWorldCoordActor`、`SlgRegionActor(6×6)`、`SlgAStarPathfinder`、2Hz 移动与跨区无锁 `Handover`、采集、侦查、迁城、雷达搜索、领地旗帜、20×20 AOI 跨块订阅与 30s 脏盘重启恢复 | Kotlin 单测覆盖：部队跨越多个 Region 边界无丢失/无重放、山河阻挡 A* 绕桥寻路、多块视口 AOI 差量精准、采集负重结算与抢矿触发、停服刷盘重启后主城与行军完整恢复。 |
| **阶段四：1Hz 实时战斗与三层 Skill/Effect/Buff 引擎** | 实现独立 `SlgBattleActor` 1Hz 战斗内核、配置驱动 `Skill -> Effect -> Buff` 管线（触发时机/AoE/护盾/DOT/HOT/沉默眩晕/叠层刷新/驱散）、兵种克制、多队夹击围殴、中途撤军追击、三层伤亡进医院与结构化战报邮件 | Kotlin 单测覆盖：各触发时机与原子 Effect 精确生效、沉默禁大招/眩晕禁普攻/护盾优先吸收/DOT 每拍扣兵/叠层上限与驱散、多队动态中途加入围殴、中途撤军追击与邮箱战报完整可读。 |
| **阶段五：永久迁服（1服↔2服）与跨服 KvK 战场** | 实现 `SlgMigrateManager` 七步无锁迁服状态机（含前置校验、目标服已有角色拒绝、孤儿城自愈、榜单与频道热切）；实现 `Center.SlgKvkSupervisorActor` 五阶段编排与 `slg3` 跨服战场进出（原服虚影保护与赛终强返）；补齐 Insight 运维接口 | 集成测试验证：1服玩家点击迁服按钮无断线迁入 2服并随机落点，原服城池彻底消失、2服新坐标可见、榜单同步切换；1服与 2服玩家同时进入 `slg3` 跨服战场交火抢王座，赛终安全返乡。 |
| **阶段六：1:1 概念图视觉前端、AI 精灵图集与 Docker 联调冒烟** | 按概念图统一画风用 AI 批量生成并抠图全套透明底 2.5D 精灵（城池/王座/矿点/野怪/龙巢/兵种/英雄/地形/Buff 图标）；实现大厅直达全屏 2.5D 大地图、7 层渲染与连续弹簧穿云无极缩放、极简铜金 HUD（左上资源栏 + 右上圆形小地图与迁服按钮）、内城无缝切换与战报邮箱；更新 `docker-compose.yml`（拉起 `slg1..3`）与 `AGENTS.md` | `npm run build` 零报错；浏览器实机画面达到概念图视觉水准，双浏览器账号分别登录 1服与 2服完整跑通内城养成 → 无极缩放穿云 → 自由行军与万龙觉醒式实时技能对战 → 采集/集结/反集结 → 1服一键迁服至 2服随机落点 → 开启 KvK 跨服战场同图对决全链路！ |

---

## 11. 审阅确认清单

请您审阅本文档及大地图概念预览图，重点确认以下几点，确认后即可按阶段启动编码实施：

1. **进程与大地图四类 Actor 拆分**：新增 `NodeKind.slg`（`slg1`=1服、`slg2`=2服、`slg3`=跨服 KvK），单图 `600×600` 切分为 `6×6 = 36` 个 `SlgRegionActor` + 独立 `SlgBattleActor(battleId)` + 独立 `SlgRallyActor(rallyId)` + 轻量 `SlgWorldCoordActor(mapId)`，跨 Region 严格单向 `postProto` 交接彻底杜绝死锁与双花，是否认可？
2. **多区服、MongoDB 迁服与跨服不中断养成**：对齐 `slm` 每账号每服至多 1 角色，迁服经 Actor 编排摘城 + MongoDB 改写 `DbPlayer.sectorId / DbAccount.players` + 目标服随机落点在线热切；无论迁服还是进 KvK，原有内城养成（建筑/科技/造兵/医院/英雄/任务/背包）100% 继续运行不中断，是否符合您的预期？
3. **全套 SLG 玩法与《万龙觉醒》风格实时对战**：融合 `f_proj` + `ageofsea` 覆盖自由行军、打怪、攻城掠夺、采集抢矿、联盟集结（打 Boss/打城/夺关隘与王座）、增援、商队、侦查与领地旗帜；大地图持续实时交火（步/骑近战贴脸 + 弓/法真实射程隔河风筝 + 战中走位拉扯/切目标/野怪拉脱 + 双频 2Hz 空间 / 1Hz 战斗结算 + Luban 三层 `Skill → Effect → Buff` 引擎），是否需要增补特定机制？
4. **视觉美术风格与无极缩放特效**：手绘奇幻中世纪 2.5D 等距大地图（如预览图风格）+ 连续弹簧无极缩放 + 漂浮穿云转场 + 极限放大无缝切入内城，不含机器人模块，协议占用 `MsgId / ErrorCode` `2000~2299`，是否确认通过？
