# SimpleKtActor 多玩法游戏大厅项目架构与开发规范（AGENTS.md）

本文档记录项目已达成共识的完整架构、协议、业务规则、配置表、部署方案与代码规范。**编码与重构必须严格遵循本规范。**

> **参考项目路径约定**：
> - `wbs`：`E:\work_wbs\server`（配置表参考 `E:\work_wbs\design_table\excel`）
> - `oc`：`E:\work_oc\server\code`
> - `slm`：`E:\work\server\code`

---

## 1. 项目总览与技术选型（严格对齐 SLM 依赖与 Gradle 版本）

| 维度 | 选型与版本（对齐 SLM / OC） |
|---|---|
| 客户端 | Vue 3 + Vite + TypeScript + Pinia + `protobufjs`（静态导出代码，独立本地运行，不打入 Docker） |
| 运维前端 | `insight_web/`（Vue 3 + Vite + TypeScript，核心功能为分布式时间调整与集群节点状态巡检） |
| 服务端构建 | **Gradle `9.2.0`** + **Kotlin `2.3.0`** + JDK 21 多模块聚合（`common` 含原 `framework`） |
| 核心库版本 | Netty `4.1.112.Final`、Ktor `3.3.3`、Protobuf `4.33.0`（plugin `0.9.5`）、Coroutines `1.10.2`、Serialization `1.9.0`、MongoDB `5.5.1`（`mongodb-driver-kotlin-coroutine` + `bson-kotlinx`）、Nacos `3.1.0`（`pure`）、Lettuce `6.4.0.RELEASE`、Log4j2 `2.24.1`、SLF4J `2.0.16`、`kaml 0.61.0`、`kotlinx-cli 0.3.6`；gRPC 采用 OC 版本（`grpc 1.68.1` + `grpc-kotlin 1.4.1`） |
| 并发模型 | **SLM 组合式 Actor 框架**，绝大多数系统基于 Actor 串行仲裁，**严禁在业务中使用 Redis 分布式锁** |
| 进程间与 Actor 通信 | **OC 风格显式 Protobuf gRPC** + **SLM 风格 `Cluster.call` / `Cluster.post` 门面**；Actor 间通信一等公民支持 Protobuf（`callProto` / `postProto`），`XxxRpcImpl` 零 Bean 转换直接透传 Protobuf |
| 客户端网络 | Netty WebSocket（`/ws`），帧内完整保留 SLM 黏包/拆包编解码（varint32 包头）+ `CryptServerCodec`（RSA 交换 128 位 AES 密钥）+ `ClientMsg` Protobuf |
| 入口服 Portal | Ktor HTTP，`GET /game` 返回 JSON，不用 Protobuf |
| 策划配置表 | `excel/` 移植 Luban 4.11.0（`.NET 8`），支持竖表全局常量表 `GlobalConfig.xlsx`（`##column#var`），通过 `excel/导出配置.bat` 导出 JSON 与前后端代码 |
| 服务发现与配置 | Nacos 3.1.0 做进程级节点注册发现（`NodeKind + NodeId`）；基础 YAML 随包内置 + 环境变量覆盖（Nacos 配置优先、本地兜底） |
| 数据库与缓存 | MongoDB `5.0.14-focal`（SLM 风格集合封装 `DbCollection`）+ Redis `7.0.15-alpine`（Lettuce 协程，用于积分榜/豆子榜 ZSet、在线快照、分布式时间偏移持久化；固定键名统一由 `RedisKeyEnum` 集中管理，不使用 Lua 脚本） |
| 部署方式 | 不构建业务镜像，采用华为云 SWR 公共加速镜像（对齐 WBS，不拉取内网 36/210 镜像源），通过 `deploy/start.bat` / `deploy/stop.bat` 按依赖顺序打包、启停并挂载至 `eclipse-temurin:21-jdk-jammy` 容器一键运行 |

---

## 2. 仓库根目录与子模块规划

```text
SimpleKtActor/
├── AGENTS.md                 # 本架构与编码规范（含全部研发共识）
├── excel/                    # Luban 策划配置表目录（参考 E:\work_wbs\design_table\excel）
│   ├── luban.conf            # Luban 导出配置（server / client / all）
│   ├── Defines/builtin.xml   # 内置扩展类型定义
│   ├── Excels/               # Excel .xlsx 策划表（__tables__.xlsx / __beans__.xlsx / __enums__.xlsx / GlobalConfig.xlsx）
│   ├── Tools/Luban/          # 项目自包含 Luban 工具（不依赖外部绝对路径）
│   └── 导出配置.bat           # 相对路径一键导出 JSON 与前后端代码
├── protobuf/                 # 所有 Protobuf 定义与客户端导出脚本
│   ├── client/               # 客户端 <-> 服务端业务协议
│   │   ├── msgId.proto       # 仅包含 enum MsgId（Req 奇数、Resp/Push 偶数）
│   │   ├── common.proto      # 公共结构（ClientMsg、LoginType、HeadProfile、PlayerBrief、SectorInfo）
│   │   ├── error.proto       # 统一业务错误码（无通用 MsgErrorPush，错误码一律在各 Resp 返回）
│   │   ├── login.proto       # 账号登录、1服区服列表、玩家登录、心跳
│   │   ├── shop.proto        # 商城列表、模拟购买与商城数据推送
│   │   ├── gomoku.proto      # 五子棋匹配、棋盘快照、落子、认输、求和、结算与 72 小时回放
│   │   ├── ddz.proto         # 欢乐斗地主场次、匹配、叫分、出牌、托管与 72 小时回放
│   │   ├── mj.proto          # 经典大众麻将场次、匹配、吃碰杠胡、托管与 72 小时回放
│   │   ├── fish.proto        # 多人在线捕鱼场次、房池、入座开火、弹药商店与场景同步
│   │   ├── moba.proto        # 5v5 英雄峡谷（人机/好友约战/5v5 匹配、盲选、加载、20Hz 帧同步、投降、共识结算与 72 小时回放）
│   │   ├── ball.proto        # 球球大作战（场次、匹配、20Hz 物理、10Hz 动态 AOI 同步、分身/吐孢子与结算）
│   │   ├── mail.proto        # 全服双层邮件系统（个人/全服邮件、位掩码状态、统一附件领奖与一键删）
│   │   ├── item.proto        # 通用道具背包（统一资产 itemId=1 欢乐豆 / itemId=2 捕鱼子弹、宝箱与加成券使用）
│   │   ├── chat.proto        # 世界/房间/公会/好友私聊/队内聊天（ChatTeam）
│   │   ├── friend.proto      # 好友列表/申请/审批/删除/搜索/推荐好友/送礼收礼/一键领送
│   │   ├── guild.proto       # 公会创建/列表搜索/申请/审批/成员管理/公告/职级/转让/解散
│   │   └── rank.proto        # 积分排行榜与豆子排行榜
│   ├── rpc/                  # 服务端进程间 gRPC 与 Actor 内部 Protobuf 定义
│   │   ├── game_rpc.proto
│   │   ├── center_rpc.proto
│   │   ├── gomoku_room_rpc.proto
│   │   ├── ddz_room_rpc.proto
│   │   ├── mj_room_rpc.proto
│   │   ├── fish_room_rpc.proto
│   │   ├── moba_room_rpc.proto
│   │   ├── ball_room_rpc.proto
│   │   ├── daemon_rpc.proto  # 全集群节点通用运维服务（分布式时间同步/节点状态/配置热重载）
│   │   └── actor_internal.proto # Actor 间内部通信 Protobuf 消息
│   └── 导出协议.bat           # 导出 protobuf/client/*.proto 为静态 TS/JS 代码至 client/src/proto/
├── server/                   # Kotlin + Gradle 9.2.0 多模块服务端
│   ├── common/               # 公共模块（CommonStart、IServerStart、Actor 框架、Cluster call/post、DaemonRpcImpl、GameClock、DB、Redis、Config、Crypto、Protobuf/gRPC 生成代码）
│   ├── portal/               # Portal 服（根目录仅 PortalStart.kt）
│   ├── game/                # Game 服（根目录仅 GameStart.kt）
│   ├── center/               # Center 服（根目录仅 CenterStart.kt）
│   ├── room/                 # Room 服（根目录仅 RoomStart.kt）
│   ├── insight/              # Insight 运维服（根目录仅 InsightStart.kt，分布式时间、集群巡检与 GM 邮件发放）
│   ├── server/               # 聚合统一启动入口（game.ApplicationKt，产出 bin/ + lib/server.jar）
│   └── robot/                # 独立加密 WebSocket 压测机器人 CLI（不打入生产部署包）
├── client/                   # Vue 3 + Vite + TypeScript + Pinia 游戏客户端
├── insight_web/              # Vue 3 + Vite + TypeScript 运维管理前端（分布式时间调整）
└── deploy/                   # Docker Compose 一键部署目录
    ├── docker-compose.yml
    ├── .env & .env.example
    ├── etc/redis/redis.conf
    ├── data/gameserver/
    ├── start.bat
    └── stop.bat
```

---

## 3. 五类节点职责、端口自增与通信架构

### 3.1 节点角色与 SLM 端口自增规则

同类型节点按 `--id=<N>`（默认 `1`）自动递增端口，无需手工配置繁杂端口号：
- 内部 gRPC 端口：`baseRpcPort + id - 1`
- 容器对外监听端口：`basePublicPort + id - 1`；Nacos 暴露对外端口：`basePublicPort + portOffset + id - 1`

| NodeKind | 实例数 | 对外基准端口 | RPC 基准端口 | 核心职责 | 承载 Actor |
|---|---|---|---|---|---|
| `portal` | 唯一（1） | HTTP `20000` | `21000` | Game、Center、Room 就绪后，按节点编号轮询返回 Game 的 IP 和 WebSocket 端口 | 无业务 Actor |
| `game` | N（默认 2） | WS `20100+` | `21200+` | 账号原子占位与跨服互踢、1服选服、玩家档案/豆子/积分/每日领豆、积分榜与豆子榜（Redis ZSet）、全链路会话枢纽 | `SessionActor`、`AccountActor`、`PlayerActor` |
| `center` | 唯一（1） | — | `21300` | 五子棋/斗地主/麻将/5v5 英雄峡谷/球球大作战匹配与纯内存房间路由、好友约战备战厅、多人捕鱼三场次动态房间池、世界/私聊聊天中心、好友系统（含推荐与送礼）、公会双层 Actor 系统、双层邮件系统、拍卖行 | `GomokuMatchActor`、`GomokuRoomMgrActor`、`DdzMatchActor`、`DdzRoomMgrActor`、`MjMatchActor`、`MjRoomMgrActor`、`FishRoomMgrActor`、`MobaMatchActor`、`MobaRoomMgrActor`、`BallMatchActor`、`BallRoomMgrActor`、`ChatActor`、`FriendManagerActor`、`FriendActor`、`GuildManagerActor`、`GuildActor`、`MailManagerActor`、`MailActor`、`AuctionActor` |
| `room` | N（默认 2） | — | `21400+` | 多玩法纯内存对局与场景服：同时挂载五子棋（`GomokuRoomRpcService`）、斗地主（`DdzRoomRpcService`）、经典大众麻将（`MjRoomRpcService`）、多人在线捕鱼（`FishSceneRpcService`）、5v5 英雄峡谷（`MobaRoomRpcService`）与球球大作战（`BallRoomRpcService`），按玩法在 `modules/<玩法>/` 平行隔离独立领域与 Actor | `GomokuRoomActor`（五子棋）、`DdzRoomActor`（斗地主）、`MjRoomActor`（经典麻将）、`FishSceneActor`（多人捕鱼）、`MobaRoomActor`（5v5 英雄峡谷）、`BallRoomActor`（球球大作战） |
| `insight` | 唯一（1） | HTTP `20900` | `21500` | 分布式逻辑时间调整、全集群节点状态采集、Luban 配置全服热重载、GM 个人/全服邮件发放 HTTP API | 无业务 Actor |

### 3.2 跨进程 `Cluster`（`call` / `post`）与全 Protobuf Actor 通信

- **统一路由链路**：
  - 上行：`Client --WS--> Game(SessionActor / AccountActor / PlayerActor) --gRPC--> Center / Room`
  - 下行：`Center / Room --gRPC--> Game(PlayerActor / SessionActor) --WS--> Client`
- **跨进程 `Cluster` 门面**：
  - 对齐 SLM `Cluster` 命名规范、底层替换 kRPC 为 OC 风格 gRPC（`NodeSubscriber` + `ManagedChannel` 连接池），统一提供 **`call`**（挂起等待返回，带超时）与 **`post`**（非阻塞异步 fire-and-forget）以及 **`callAllByNodeKind`** / **`postAllByNodeKind`**。
  - 每个进程的 `RpcServer` 自动挂载 `DaemonRpcImpl`（用于接收 `insight` 广播的分布式时间同步、节点巡检与配置重载）、`HealthStatusManager` 与 `ProtoReflectionService`。
- **Actor 与模块间通信全 Protobuf 化**：
  - `ActorManagerService` 与 `ActorRegistryBuilder` 一等公民支持 Protobuf：`protoSpawn` / `protoRequest` / `protoRequestSpawn` 与 `callProto` / `postProto` / `broadcastProto` / `finalizeProto`。
  - Game 握手完成后用 Protobuf `SessionConnectedAsk` 创建会话，Netty `Channel` 只保存在本地初始状态中。全服所有跨进程 RPC、跨领域调用与 Actor 间通信均直接透传 Protobuf（`game_rpc.proto`、`center_rpc.proto`、`gomoku_room_rpc.proto`、`ddz_room_rpc.proto`、`mj_room_rpc.proto`、`fish_room_rpc.proto`、`moba_room_rpc.proto`、`daemon_rpc.proto`、`actor_internal.proto`），**杜绝重复编写 Kotlin Request/Reply Bean 包装类**；仅棋盘状态机（`GomokuBoard`）等纯进程内业务模型使用 Kotlin 类。
- **OC 风格领域模型与 `SingletonFactory` 依赖注入**：
  - 每个 Gradle 模块根包下**仅保留唯一启动类**（`CommonStart`、`PortalStart`、`GameStart`、`CenterStart`、`RoomStart`、`InsightStart`、`Application`）。
  - 业务功能统一按领域组织在 `modules/<领域>/` 下：领域根包**仅保留唯一的 `XxxService`** 作为对外唯一入口；各子功能实现为 `XxxManager` 放入 `manager/`；**每个业务领域的 Actor 必须独立建 `actor/` 子包，且每个 Actor 必须严格包含 3 个文件：`XxxActor.kt`（`typealias XxxActor = Actor<XxxActorId, XxxActorState>`）、`XxxActorId.kt`（实现 `ActorIdBase`）、`XxxActorState.kt`（实现 `ActorStateBase<XxxActorId>`），禁止将 `XxxActorId` / `XxxActorState` 散落在 `model/` 中**；领域其余业务数据模型（`data class` / 棋盘状态 / HTTP Model）放入 `model/`；每个 HTTP 请求对应 `controller/` 下的一个 `XxxController`。
  - 所有 `XxxService` 与 `XxxManager` 实现 `IService` 接口，由 `CommonStart.start(...)` 通过 `ServiceLifecycle.init` + `ClassScanUtil` 自动扫描并统一注册到 `SingletonFactory`；组件用 `private val` 和自定义 `get() = SingletonFactory.getInst(...)` 显式声明单例依赖，各节点的 Actor 消息注册类统一放在本节点的 `modules/actorHandler/`，每个 Actor 对应一个 `XxxActorHandler.kt`。客户端协议入口仍放在所属领域的 `modules/<领域>/handler/`。所有 Actor Handler 实现 `IActorHandler : IService`。Service 对外提供领域入口，HTTP Controller 独立于 Actor 注册。注册块中先分组列出玩家请求，再列出非玩家请求，使用带星号的分区标题，省略空分区。每条消息注册前用 `//功能：（请求来源）处理说明` 单行注释，分类只写在分区标题。非玩家消息按 `来源节点.发送方 -> 目标节点.接收方` 标明方向，非 Actor 来源写实际组件或生命周期方法，多来源分别注明。领域内需组装货架等业务协议数据时，按 WBS 风格由 `manager/XxxProtoManager` 负责组装，业务 Manager 负责业务状态和规则。Manager 负责具体处理，停服时由 `ServiceLifecycle.shutdown()` 逆序关闭并清理工厂。
  - 客户端 `handler/`、Actor 的 `actorHandler/` 和 HTTP 的 `controller/` 都是接口层，业务只能经所属或目标领域的 `XxxService` 调用，不允许直接引用领域 Manager。Actor 邮箱内仍同步调用 Service 中的处理方法，避免重复投递消息。跨领域只能调用目标领域的唯一 `XxxService`，严禁绕过 `XxxService` 访问其他领域的 `manager/`；同领域 `manager/` 之间可直接协作，但禁止回调本领域的 `XxxService`。

---

## 4. Protobuf 与网络编解码规范

### 4.1 Protobuf 编写风格约定（硬性约定）

**协议名按通信方向命名，此规则对所有新增和修改的 Protobuf 消息强制执行。**

| 通信方向 | 后缀 | 示例 |
|---|---|---|
| 客户端向 Game 发起请求 | `Req` | `GuildListReq` |
| Game 向客户端返回对应请求的结果 | `Resp` | `GuildListResp` |
| 服务端向客户端推送通知 | `Push` | `GuildUpdatePush` |
| 服务端内部向其他节点或 Actor 发起调用、投递通知 | `Ask` | `CenterGuildListAsk`、`PlayerSaveProfileAsk` |
| 内部 gRPC 或 Actor 返回处理结果 | `Answer` | `CenterGuildListAnswer`、`SessionPushAnswer` |

内部 gRPC 方法的入参与返回值、Actor 邮箱注册的消息与回包都必须严格遵守 `XxxAsk / XxxAnswer` 一一对应约定，严禁多个 `Ask` 共用通用 `ActorAnswer`。单向投递同样使用 `XxxAsk` 并配对 `XxxAnswer`。内部协议不分配客户端 `MsgId`。内部调用需要携带已有客户端消息时，可在 `Ask` 中携带具体的 `Req`，在 `Answer` 中携带具体的 `Resp`，由 Game 取出后发给客户端。棋子、玩家摘要等仅作为字段使用的数据结构保留业务名称。

1. `protobuf/client/msgId.proto` **仅定义 `enum MsgId`**，且每个请求/响应采用两个独立协议号：
   - **`Req` 为奇数**（如 `MsgHeartBeatReq = 101`）
   - **`Resp` 为偶数**（如 `MsgHeartBeatResp = 102`）
   - **`Push` 为偶数**（如 `MsgAccountFailPush = 150`）
   - 不设通用 `MsgErrorPush`，所有请求的业务错误码一律在对应 `XxxResp` 中通过 `ErrorCode code` 返回。
2. 客户端业务 `.proto` 文件结构固定为：
   - 请求与响应成对紧邻（同一对中间不留空行，不同协议组以及独立公共结构之间保留空行）：`XxxReq` + `XxxResp`
   - 推送消息独立定义：`XxxPush`
   - 公共结构与枚举统一写在文件底部 `//////////下面是一些结构//////////` 下方
   - **每个字段与枚举项必须带行尾注释，且同一 `message`/`enum` 块内所有行尾 `//` 注释必须按列对齐**：`ErrorCode code = 1; // 错误码（ErrOk 表示成功）`
3. `.proto` 中 gRPC `service` 的 `rpc` 方法名采用 **PascalCase**（如 `rpc AccountLogin(...)`），由 `protoc-gen-grpc-kotlin` 自动生成符合 Kotlin 习惯的 camelCase 方法 `accountLogin(...)`。
4. 服务端由 `server/common/build.gradle.kts` 直接编译 `../../protobuf/client` 与 `../../protobuf/rpc`；客户端由 `protobuf/导出协议.bat` 静态导出至 `client/src/proto/`，禁止运行时解析 `.proto`。

### 客户端请求分发

- 新增客户端 Handler 在类声明前用多行块注释写明「功能：」；对应 Service 的业务入口在方法前以同一格式说明处理的请求、数据或推送。
- Game 的每个客户端请求只有一个入口，位于所属领域的 `modules/<领域>/handler/MsgXxxHandler.kt`。所有入口继承同一个 `AbsPlayerRequestHandler<Owner, Request>`。协议泛型确定消息号和解析器，重复注册或缺少协议入口会阻止启动。登录后的 Owner 是运行时 `PlayerActor`，其 `PlayerActorState` 持有会话、排队、房间状态及一份 `DbPlayer` 主档。
- 下行响应和推送按客户端 Protobuf 全名匹配同名的 `MsgXxxResp` / `MsgXxxPush`。业务发送只传目标和消息体，转发已编码的字节时沿用收到的消息号。
- 握手后的心跳与账号登录由会话 Actor 处理，区服列表与角色登录由账号 Actor 处理。完成角色登录后，在玩家 Actor 的邮箱内调用具体领域 Handler，Handler 通过所属的 XxxService 执行业务。
- 好友申请、公会创建、成员升职、落子等在 Game 都有独立的客户端 Handler。领域 Service 对需要远端裁决的操作调用对应的类型化 gRPC 方法。Center 和 Room 接收内部 RPC，通过对应 Actor 串行执行，返回具体的内部 Answer。对于需要给客户端回包的业务，Game 取出其中的 Resp 并发送。
- 聊天请求沿用 `ChatChannel channel`，路由层按真实 Protobuf 描述读取。房间、公会和聊天的错误响应使用配对的 `MsgXxxResp` 和该响应的 `code` 字段。

Portal 和 Insight 使用 OC 的类型化 HTTP 契约。每个业务地址在所属领域的 `controller/XxxController.kt` 中声明 `@HttpEndpoint`、`@Resource` 和 `IResourceHandler<Path, Req, Rep>`，直接返回响应对象。公共注册器统一读取请求、序列化响应、处理 OPTIONS 和检查重复路由。

### 4.2 Game WebSocket Pipeline（完整对齐 SLM）

```text
HttpServerCodec -> HttpObjectAggregator(65536) -> WebSocketServerProtocolHandler("/ws")
  -> WebSocketFrameCodec (BinaryWebSocketFrame <-> ByteBuf)
  -> ReadTimeoutHandler(30s) & WriteTimeoutHandler(20s)
  -> ProtobufVarint32FrameDecoder & ProtobufVarint32LengthFieldPrepender
  -> CryptServerCodec（首次收客户端 X.509 RSA 公钥 -> RSA/ECB/PKCS1Padding 返回 128-bit AES 密钥 -> fireChannelActive -> 后续全帧 AES/ECB/PKCS5Padding）
  -> ProtobufDecoder(ClientMsg) & ProtobufEncoder
  -> GameClientHandler（channelActive 投递 SessionConnectedAsk，经 protoSpawn 创建 SessionActor）
```

---

## 5. 登录、1 服选服与账号互踢（严格参考 SLM）

1. 客户端 HTTP `GET /game` 请求 Portal 获取 顶层字段 `ip` 和 `port`，拼接 `ws://{host}:{port}/ws` 并直连所选 Game 完成 RSA/AES 握手。
2. Game 的 SessionActor 校验登录名并调用本进程的 AccountService，由 AccountActor 处理账号占位。
3. **MongoDB 原子占位与互踢**：
   - 本 Game 已存在 `AccountActor`：踢掉旧连接（下发 `AccountLogoutPush(LogoutOtherLogin)` 并关连接），拒绝本次新登录返回 `AccountFailPush(LoginAlreadyLogin)`，由客户端重试登录。
   - 本 Game 不存在 `AccountActor`：执行 `findOneNullAndUpdate` -> 若无文档则 `insert` -> 若主键冲突则查 `oldGameId` 跨服 `kickAccount`（失联且物理时间超 1 分钟则原子清空过期占位），并拒绝本次新登录返回 `LoginAlreadyLogin`。
4. 占位成功后返回 `AccountLoginResp` -> 客户端请求 `MsgSectorListReq` 返回固定 1 服 -> `MsgPlayerLoginReq(sectorId = 1)` 创建/初始化 `PlayerActor`，自动检查 `Center` 各玩法 `XxxRoomMgrActor` 是否存在未结束对局并触发断线重连恢复。

---

## 6. 五子棋玩法、纯内存断线重连、豆子经济与每日领豆

- **五子棋规则**：15×15 无禁手，随机黑白，黑先手，无单步超时；支持落子、认输、求和（发起/同意/拒绝）、房间聊天，225 格满盘判和。
- **纯内存房间与断线重连**：房间状态不入 MongoDB；任意一方（甚至双方）离线绝不判负、绝不毁房，重连进 1 服后 `GomokuRoomActor` 更新新 `gameNodeId` 并下发全量 `GomokuRoomSnapshotPush` 无缝续玩。
- **全局数值由 Excel 竖表（`GlobalConfig.xlsx`）统一配置**：
  - 初始 `1000` 豆、`1000` 积分；商城的免费和模拟购买商品独立配置在 `ShopConfig.xlsx`。每行定义价格（分）、到账豆数、每日限购、插画和顺序。PlayerActor 按上海逻辑日期和商品编号记录已购次数，回拨日期不清空记录。
  - 每人匹配预扣 `50` 豆，开局前成功取消匹配全额退回。胜、负、和均不发豆、不退入场费；积分胜 `+10`、负 `-10`（最低 `0`）、和棋不变。
- **无锁资金一致性**：单玩家豆子资产仅由其 `Game.PlayerActor` 串行修改（预扣 -> 远端校验失败回滚 / 确认移出后退款）。
- **双维度排行榜（Redis ZSet）**：支持 **积分排行榜（`RankScore`）** 与 **豆子排行榜（`RankBeans`）**，榜单只展示名次、玩家和对应数值，在线状态在好友与公会成员列表显示。两个榜单独立按当前数值降序，同值按首次达到本次数值的先后排序，重新登录不改变顺序。

---

### 终局棋谱与对局历史

- 进行中的 Room 保持纯内存。创建时由 IdService 的独立 Replay 序列分配棋谱 ID；每次通过业务校验的落子、认输、发起/拒绝/同意求和各记录一步。五连或满盘由最后一次落子结束，不额外添加动作。
- 终局记录使用上海逻辑时钟的结束时间。双方共用一份 MongoDB Replay 文档，棋谱 ID 不复用，断线和聊天不入棋谱。
- 大厅用空的 `GomokuReplayListReq` 查询本人最近 72 小时的全部五子棋摘要。点击后只传 replayId，Game 按当前玩家身份和服务端逻辑时间再次校验，再返回完整步骤。列表和播放协议不暴露房间号。
- 满 72 小时即不可见。Center 定期清理过期文档，GM 重置前按回拨前的逻辑时间清理，避免复活。客户端只读播放，每秒推进一步，允许暂停和继续。

### 日常、周常任务与活跃度

- 大厅任务页分日常、周常两个页签，全服共用固定清单，自动接取。任务进度、状态与活跃度直接保存在玩家主档 `DbPlayer.tasks` 中，不单独维护任务计划集合。
- 配置表采用 int32 枚举（`ETaskOwner` 任务归属、`ETaskRefreshType` 刷新类型、`ETaskType` 任务类型），禁止使用字符串表达周期或统计条件。`TaskConfig.xlsx` 配置归属、刷新类型、任务类型、目标参数、目标计数、排序、豆数、活跃度与启用状态；`TaskActivityConfig.xlsx` 配置各归属的刷新类型、活跃度门槛与奖励豆数；`TaskConfigModule` 在内存建立索引，启动与热重载共用同一套加载校验。
- 服务端参考 WBS 采用双枚举驱动：`EnumTaskTimesCenter`（计数型任务，从玩家业务事件提取本次增量并按 `EnumTaskProgressUpdate.ADD` 推进）与 `EnumTaskStateCenter`（状态型任务，经 `TaskCalCountManager` 读取玩家状态按 `EnumTaskProgressUpdate.MAX`/`REPLACE` 重算），由 `TaskEventTypeManager` 统一索引去重并经 `TaskCountManager` 转换为 `TaskTypeCountEventData` 消费；周期重置依据配置表 `ETaskRefreshType`（每日上海零点 / 每周一上海零点 / 不刷新）执行，未领任务与档位随周期过期。
- 五连和满盘和棋直接计数。认输、协议和棋需双方各落至少 `GlobalConfig.taskMinMovesPerPlayer` 子。按棋谱终局时间确定归属，同一棋谱只计一次，离线结算沿用相同规则。好友送礼按成功送出的实际份数计数。
- PlayerActor 串行处理领奖，只发豆子，任务领取后才增加对应归属活跃度。一键领取仅作用于当前页签，先领任务再领全部已解锁档位。玩家进度、领取记录与豆子按同一份玩家主档存盘。

### 活动系统（参考 SLM 框架 + 本项目规范）

- 三层 Luban 配置表全部采用 int32 枚举（`EActivityTimeType` 时间控制策略、`EActivityGenre` 活动模板类型），由 `server/common` 中的 `ActivityConfigModule` 统一加载校验：`ActivityTimeControlConfig.xlsx`（支持创角偏移、固定日期、开服偏移、常驻 4 种时间策略与互斥组）、`ActivityTabConfig.xlsx`（页签聚合）、`ActivityDataConfig.xlsx`（活动实例装配）及具体模板子表（首期落地七日签到 `ActivitySignConfig.xlsx` + `ActivitySignMilestoneConfig.xlsx`）。
- 玩家活动存档直接内嵌于 `DbPlayer.activities: PlayerActivityData`（记录互斥结束时间 `mutualEndMap`、已激活控制 `openControlMap` 及多态 `openActivityMap: Map<Int, BaseActivityData>`），不建独立全服调度表；开服时间持久化在 `DbGlobal.firstOpenAt` 并经 `GlobalDb` 加载。
- Game 侧 `modules/activity/` 采用 `IActivityModule<T>` + `ActivityFactory`（启动强校验 `@SerialName`）+ `ActivityManager`（过期清理 -> 关闭回调 -> 互斥与激活 -> 开启回调 -> `onRefresh` 刷新管线）；登录与跨天接入 `PlayerLoginEventData` / `PlayerSyncModuleDataEventData`，在线期间依托客户端心跳经 `SessionActor -> AccountActor -> PlayerActor` 触发分钟级节流事件 `PlayerMinuteHeartbeatEventData` 统一检测活动启停（无独立定时器 Job），状态实际变化时主动推送 `ActivityUpdatePush`；客户端协议遵循单请求单 `AbsPlayerRequestHandler` 规范（`MsgActivityListReq/Resp`、`MsgActivitySignReq/Resp`、`MsgActivityUpdatePush`）。

### 多游戏大厅、三人斗地主与四人经典大众麻将融合

- **多玩法可扩展架构**：五类进程拓扑保持不变；新增玩法（斗地主、经典麻将等）统一在 `server/room/modules/<玩法>/` 平行新增独立领域、`XxxRoomActorHandler` 与独立 gRPC Service（挂载至 `RoomStart` 的 `RpcServer`，通过 `Cluster` 复用 `NodeKind.room` 连接池），在 `server/center` 拆分独立 `XxxMatchActor` 与 `XxxRoomMgrActor`，在 `server/game` 新增独立 `modules/<玩法>/`，并由 `PlayerActorState.matchingGameType / activeGameType` 与 Center 单向路由查询实现无锁跨玩法互斥与断线重连分发。
- **三人斗地主规则与经济**：配置表 `DdzTierConfig.xlsx`（`DdzConfigModule` 归口 `common`）驱动新手/进阶/大师多场次底分、入场豆门槛、封顶倍数与胜负积分；采用经典叫分制（不叫/1/2/3 分，流局重发上限 `ddzMaxRedealCount`）、14 种标准牌型与上下文歧义解析、物理倒计时 + `turnSeq` 防竞态自动托管、防透视按玩家私发快照；终局采用两阶段无锁豆子守恒结算（先扣输家防负豆，再按实扣总额分给赢家）并归档至独立集合 `DbDdzReplay`（72 逻辑小时明牌复盘，GM 重置时间前同步清理）。
- **四人经典大众麻将规则与经济**：配置表 `MjTierConfig.xlsx` 与 `GlobalConfig.xlsx`（`mjDiscardTimeoutSec` / `mjClaimTimeoutSec` / `mjTrusteeDelayMs`，`MjConfigModule` 归口 `common`）驱动多场次与倒计时参数；136 张无花牌（`0..33` 统一编码）、随机定庄一局一结，支持标准胡/七对/豪华七对/十三幺与 21 种翻倍番型（多拆解取最优番型、`min(2^totalFan, maxMultiplier)`）、吃/碰/直杠/补杠/暗杠/自摸/点炮/抢杠胡/一炮多响并发响应窗口零多余等待提前裁决、过水不胡锁定、分级超时（响应窗超时仅自动过不强制切托管，托管可胡自动胡）及防透视私有快照（隐藏他家暗手与暗杠牌面）；终局采用两阶段无锁豆子守恒结算（一炮多响放炮者破产按理论应收占比精确分摊、余数归逆时针最近赢家）并归档至独立集合 `DbMjReplay`（72 逻辑小时四家明牌逐步复盘，GM 重置时间前同步清理）。
- **任务与战绩融合**：豆子与积分全大厅通用并共用双维度排行榜；战绩按玩法独立统计（`DbPlayer.ddzStats`、`DbPlayer.mjStats`、`DbPlayer.fishStats`）；`PlayerGameSettledEventData` 统一携带 `gameType` 与 `dedupKey`，捕鱼使用 `PlayerFishCaughtEventData` 驱动 `ETaskType.fish_catch_num` / `fish_boss_kill_num`，支持 `TaskConfig.taskTarget` 区分通用任务（`0`）与专属玩法任务（`1`=五子棋、`2`=斗地主、`3`=经典麻将、`4`=多人捕鱼）。
- **多人在线捕鱼规则与 20Hz 同步引擎**：配置表 `FishTierConfig.xlsx` / `FishCannonConfig.xlsx` / `FishSpeciesConfig.xlsx` / `FishShopConfig.xlsx` 及 `GlobalConfig.xlsx`（`FishConfigModule` 归口 `common`）驱动初级/中级/高级三档场次（固定 4 炮台座位 + 10 人观战）、1x/2x/5x/10x 炮倍、12 种卡通鱼 + 3 种特技鱼（闪电电鳗连锁电击 / 冰冻水母全场定身 5s / 爆裂河豚范围爆破）与 150s 鱼潮 3 套编队；`Room.FishSceneActor` 运行 20Hz（50ms）防积压 Tick 与双场景时钟（`sceneTimeMs` + 冰冻暂停的 `motionTimeMs`）、4 类确定性参数路径（直线/三次贝塞尔/正弦/圆弧）、子弹碰壁反弹与线段-圆碰撞、纯血量扣血、普通鱼尾刀独得与 Boss 40% 尾刀 + 60% 伤害占比无损整数分红，并按 `Game` 节点聚合打包 `GameBatchPushAsk` 降低 RPC 扇出；经济采用 **Seat-Escrow（座位弹药托管）**，在座开炮零跨节点 RPC 扣弹，房内购弹直充弹夹（失败自动退回主档），每 2 秒批量入账豆子（仅刷新豆子榜不动竞技积分），并具备 30s 断线保护、120s 挂机起立、60s 空房回收与停服全量退弹结清。

## 7. Center 社交系统（聊天、好友、公会——纯 Actor 无分布式锁）

- **聊天四频道**：世界大厅聊天（`ChatActor` 内存 50 条广播全服）、公会聊天（`GuildActor` 内存 50 条推公会成员）、好友私聊（`ChatActor` 校验好友关系，按会话内存 50 条推双方）、房间聊天（各玩法房间 Actor 内存 50 条推房内成员）。大厅从功能按钮打开二级弹窗；聊天室统一世界、公会、私聊三个页签，按玩家列出最近私聊会话，好友和公会入口直接定位到对应频道。
- **好友系统（`FriendManagerActor` + `FriendActor`）**：列表、申请/审批、删除、精准搜索、推荐好友、单人送礼/领礼（送方成功赠送时加 10 豆，收方主动领取时加 10 豆，离线礼物跨日逐份保留，每日送/领上限均由 Excel 配置为 5 次，同好友每日限送 1 次，按分布式时钟 0 点重置）及一键领取 & 一键送礼。每份 `DbFriend` 仅由对应玩家的 `FriendActor` 串行修改。
- **公会系统（`GuildManagerActor` + `GuildActor`）**：无环单向调用 + `CommitJoin` 单协程原子裁决，彻底消除并发多入会竞态；支持创建、列表/搜索、多申请、自动加入开关、审批、踢人、退出、公告、副会长职级设置、转让会长、解散。

---

## 8. 分布式逻辑时钟与 `insight` / `insight_web`

- **硬性约定：常规调时禁止时间回退。** 指定的目标时间不得早于当前逻辑时间或物理系统时间，目标偏移量不得小于集群已生效的偏移量。不满足条件时服务端拒绝请求。日常、周常等周期玩法直接沿用此约定，后续需求评审无需再次确认是否支持回拨。
- Insight 的“重置系统时间”是独立运维操作，只将偏移量清零，不能指定历史时间。已将逻辑时间推进到未来时，清零会使时钟回到物理系统时间。本文所述重置时保留购买记录、清理过期棋谱和刷新模块数据，均指这一操作。
- `GameClock` 维护全局虚拟时间偏移 `gmAdjustMillis`，全服业务时间戳与跨天判定（每日领豆、好友每日送礼上限重置）统一读取 `GameClock.nowMillis()` / `GameClock.currentDayKey()`。
- 偏移量通过 `GameTimeOffsetManager`（进程内 `Mutex` + Redis `SET NX EX` 锁，不使用 Lua 脚本）持久化于 `RedisKeyEnum.GAME_TIME_OFFSET`，任意节点启动时在 `CommonStart.start()` 自动加载恢复。
- `insight` 节点（HTTP `20900`）配合 `insight_web/` 前端提供：
  - 一键推进时间（`+1h` / `+6h` / `跨到次日 00:00` / `跨到下周一` / 指定未来时间）或重置到系统时间，通过 `Cluster.callAllDaemon` 广播全集群节点实时同步；
  - 实时巡检所有 Nacos 节点的逻辑时钟、偏移量与 JVM 堆内存；
  - 一键触发全集群 Luban 全局配置表热重载。

---

### 配置模块与 MongoDB 文档的组织

- **硬性要求：所有 Luban 策划配置模块（`IConfigModule` 的实现）必须放在 `server/common`。** 各业务领域的 `XxxConfigModule` 统一放在 `game.common.modules.<领域>.config`，即使只有一个节点使用也必须遵守。例如任务配置使用 `game.common.modules.task.config.TaskConfigModule`，棋盘配置使用 `game.common.modules.room.config.RoomConfigModule`。各节点统一从 common 自动发现配置模块，禁止在 Game、Room、Center、Portal、Insight 等节点模块中定义策划配置模块。节点专属的重载处理由该节点的业务组件承担，common 配置类不得反向依赖节点实现。
- Luban 生成的 `Tables` 负责读取所有导出的表。各模块在 `loadConfig(tables)` 中用 `xxxTmp` 整理并校验本领域所需的数据，最后替换模块属性。可以直接保留生成的表记录，也可以构建索引或业务结构。有加载顺序要求时使用 `@ConfigModule(order = ...)`。业务直接读取模块属性，启动和热重载共用同一套整理逻辑。
- `game.common.db` 根包只放对应独立 MongoDB 集合的 `DbXxx` 文档。内嵌类型放在 `game.common.db.model`，使用业务名，例如 `GuildMember` 和 `GuildApply`。MongoDB 基础设施沿用 SLM 的 `Mongo`、`Db`、`DbCollection`、`DbDocument` 命名，放在 `game.common.mongo`。业务通过 `Db.dbXxx` 调用集合方法，例如 `Db.dbPlayer.findOne(id)`。玩家、公会、房间编号由注入的 `IdService` 分配，各使用独立的 Mongo 原子序号。玩家和公会编号包含持久化的分区码。Game 会话和聊天消息使用 `IdGroup` 在节点内生成。
- 业务 ID 在 Kotlin 中用 `Long`，在 Protobuf 中用 `int64`。客户端用十进制字符串传递和展示 ID，避免 JavaScript Number 精度损失。Mongo Map 的 Kotlin 键可用 `Long` 或 `Int`，编码时按 BSON 文档要求写成字段名，解码时还原原类型。
- Mongo 文档中的时间点使用 `kotlin.time.Instant`，业务日使用 `kotlinx.datetime.LocalDate`，两者均写为 BSON Date。业务日取上海时区的日期，存为该日期的 UTC 零点。登录占位超时使用物理时钟。
- 生命周期组件把依赖声明为成员，统一用 `private val` 与 `get() = SingletonFactory.getInst(...)` 读取实例，不在 `onInit()` 给依赖赋值。Netty 等由外部创建的对象通过构造函数接收依赖。保留 `Db.dbXxx`、`Cluster` 和各领域配置模块的既定访问入口。

## 9. 编码、目录与脚本硬性规范

1. **文件编码**：所有文本文件统一 **UTF-8 无 BOM**，换行符默认 **LF（`\n`）**（Windows `.bat` 可使用 CRLF）。
2. **单文件单类（硬性需求）**：自己编写的业务 `.kt` 文件中，**每个文件只允许包含 1 个顶层类/接口/对象**。
3. **接口与抽象类命名规范（硬性需求）**：项目自定义接口以 **`I` 开头**（如 `IServerStart`），沿用 SLM 的 MongoDB 文档接口保留原名 `DbDocument`；项目自定义抽象类必须以 **`Abs` 开头**（如 `AbsPlayerRequestHandler`），便于直观识别抽象基类。
4. **模块根目录唯一入口与 Actor 三件套独立包（硬性需求）**：
   - 每个服务/公共模块根包（`game.common`、`game.portal`、`game.game`、`game.center`、`game.room`、`game.insight`）下仅保留唯一的 `XxxStart.kt` 入口类；每个业务领域目录 `modules/<领域>/` 根包下仅保留唯一的 `XxxService.kt`，子功能 `XxxManager` 放 `manager/`，数据模型 `data class` 放 `model/`，HTTP Controller 放 `controller/`。
   - **Actor 独立 `actor/` 包三文件硬性规范**（参考 SLM `slm.center.modules.friend.actor`）：凡包含 Actor 的业务领域，必须在 `modules/<领域>/actor/` 下独立建包，且每个 Actor 必须成套具备 3 个文件：`XxxActor.kt`（定义 `typealias XxxActor = Actor<XxxActorId, XxxActorState>` 并带 `/* 功能：... */` 注释）、`XxxActorId.kt`（实现 `ActorIdBase`）与 `XxxActorState.kt`（实现 `ActorStateBase<XxxActorId>`）；同领域存在双层 Actor（如 `FriendManagerActor` + `FriendActor`）时均放在该领域的 `actor/` 包内；业务 Service / Manager 签名统一使用 `XxxActor` 类型别名而非裸写 `Actor<XxxActorId, XxxActorState>`。
5. **领域分层与 `SingletonFactory` 依赖注入**：参考 OC 风格，所有 `XxxService` 与 `XxxManager` 实现 `IService` 并交由 `SingletonFactory` + `ServiceLifecycle` 统一扫描与装配；跨领域调用必须经目标领域的唯一 `XxxService`，同领域 `XxxManager` 直接协作且不得回调本领域 `XxxService`。
6. **控制语句格式**：严禁单行控制语句，`if`/`else`/`for`/`while`/`when` 分支体必须使用完整大括号与换行。
7. **协程与 I/O 规范**：gRPC、MongoDB、Redis 全程使用原生协程挂起链路，严禁在 Actor 或 gRPC Handler 中调用 `runBlocking`、`Future.get()` 等阻塞操作（仅进程入口与停机钩子允许 `runBlocking`）。
8. **脚本零绝对路径（硬性需求）**：`protobuf/导出协议.bat`、`excel/导出配置.bat`、`deploy/start.bat`、`deploy/stop.bat` 等全部脚本严禁硬编码任何本机绝对路径，所有路径必须基于 `%~dp0` 相对解析，项目需自带运行所需工具依赖以支持任意开发机独立运行。
9. **Kotlin 声明**：使用默认可见性和继承规则即可满足需求时，省略 internal、open 等修饰符。保留用于封装或继承的必要声明。
10. **命名见名知意（硬性需求）**：
    - **成员变量与局部变量**：名称必须清晰表达类型或业务语义，避免脱离上下文就无法分辨含义的泛化短名或缩写。例如 `redisClient: RedisClient`、`statefulRedisConnection: StatefulRedisConnection`、`redisCoroutinesCommands: RedisCoroutinesCommands`、`mongoClient: MongoClient`、`mongoDatabase: MongoDatabase`、`existingPlayerBrief: PlayerBrief`，避免使用 `client`、`connection`、`commands`、`existing`、`updated`、`cached`、`loaded`、`res`、`req`、`p`、`pid`、`kv` 等模糊命名。
    - **Map 命名**：内存与运行时 `Map` 字段及变量统一采用 `<keyDesc>2<ValueDesc>Map` 形式（如 `playerId2CenterOnlineSessionMap`、`eventClass2ListenerListMap`、`serviceClass2InstanceMap`）；MongoDB 持久化文档（`DbXxx`）中用于 BSON Schema 映射的字段保持简洁集合字段名。
    - **Actor 邮箱处理方法命名**：在 Actor 邮箱内直接执行消息处理的 Service/Manager 方法统一以 `handle<领域/Actor><动作>` 命名（如 `handleGuildManagerCommitJoin`、`handleRoomPlayerReconnect`），与外部投递消息的 `requestXxx` / `notifyXxx` 方法明确区分。
    - **Redis 访问直接清晰、Key 集中管理与业务分离**：`game.common.redis.RedisManager` 仅保留通用连接管理、Lettuce 协程命令入口、Redis 时间查询与 `SET NX EX` 锁等基础设施，严禁混入具体业务；排行榜、在线快照、分布式时间等业务读写统一按领域放入 `game.common.modules/<领域>/`（经 `XxxService` + `manager/XxxManager` 组织）。全程使用 Lettuce 协程命令直接操作，**禁止使用 Lua 脚本**与冗余的 `cmd()` 包装；固定 Redis Key 统一收口到 `game.common.redis.RedisKeyEnum` 集中定义并在启动时校验去重，排行榜等可扩展业务键名由 Excel 配置表（`RankConfig.xlsx` + `RankConfigModule`）驱动。
11. **Service / Manager / Rpc 注释规范（硬性需求）**：
    - 所有 `XxxService`、`XxxManager`、`XxxRpcImpl` **类/对象声明前必须具备 `/* 功能：... */` 多行块注释说明职责**。
    - `XxxService`、`XxxManager`、`XxxRpcImpl` 的**每一个对外方法/接口前都必须添加 `/* 功能：... */` 多行块注释**，简明描述该接口处理的请求、核心逻辑或转发目标，禁止遗漏。
12. **Git 提交信息规范（硬性需求）**：
    - 所有 Git `commit message` 必须统一使用**简洁清晰的中文**编写（推荐以 `新增：`、`修复：`、`优化：`、`重构：`、`文档：` 等中文前缀开头），禁止使用英文提交信息。

## 玩家主档存盘

首次建档立即写入 MongoDB。在线变更由 PlayerActor 串行处理，每五分钟检查一次，只写入与上次成功存盘不同的主档。正常下线和优雅停服会强制保存最终状态，再释放账号占位。进程异常终止可能丢失上次成功存盘之后的变更。离线结算和好友、公会关系仍按各自流程持久化。

## 玩家登录与跨天的模块事件

通用事件接口和分发器放在 common 的 `game.common.modules.event`。Game 专用的玩家事件数据类放在 `game.game.modules.event.model`，在线跨天调度保留在 `player/manager/PlayerDailyResetManager.kt`。Kotlin 具名函数声明在类或对象作用域，不在方法体内声明局部函数。

Game 在 PlayerActor 邮箱内依次发布 `PlayerLoginEventData`（初始化）、`PlayerSyncModuleDataEventData`（模块数据下发）、`PlayerLoginAfterSyncEventData`（同步后处理）。模块在 `onInit()` 中通过 `EventService.register` 注册强类型挂起监听，同一事件按注册顺序执行。登录的模块同步先于 `PlayerLoginFinishPush`。登录监听抛错时本次登录失败，在线跨天记录出错模块并继续，取消始终向上传播。

每个 Game 按上海逻辑零点调度一次广播，GM 调时唤醒调度器重新计算零点。在线玩家收到 `PlayerCheckDayAsk` 后核对主档的 `lastModuleSyncDay`，离线玩家在登录时核对。首次同步和向前跨日的 `newDay` 为真，GM 跨日期回拨只刷新当前日期的数据。领取记录不因校时而清空。各模块在同步事件监听中查询并直接发送自己的 Push，登录协议不引用各业务模块。登录同步世界聊天、好友、公会和商城（排行榜改为打开界面时按需拉取）。在线跨日只更新玩家摘要、时钟、好友今日额度及商城限购，保留当前聊天频道和排行榜页签。

## 5v5 英雄峡谷（20Hz 确定性帧同步子游戏）

- **复用现有 5 类节点**：不新增节点与端口。Room 新增 `MobaRoomActor` 与 `MobaRoomRpcImpl`（20Hz 逻辑帧收集、校验、定序广播、稀疏帧历史、断线 5s AI 托管注入、2s 状态哈希抽检、多端多数共识裁决与 GZIP 归档）；Center 新增 `MobaMatchActor`（5v5 匹配队列与超时补 AI）与 `MobaRoomMgrActor`（纯内存房间路由、好友约战备战厅管理与五玩法有向无环互斥检查）；Game 新增 `MobaService`、`Moba*Manager` 与 20 个 `MsgMoba*Handler`（`MsgId 1600~1699`、`ErrorCode 1600~1699`）。
- **三大入口模式与无锁经济**：
  - 快速人机（1 真人 + 9 AI，每日 3 次胜局 +30 豆，免费入场）。
  - 好友约战房（2~10 人邀友开黑/内战，支持在线好友弹窗邀请与房号加入，空位开战自动补 AI）。
  - 5v5 真人公共匹配（`Game.PlayerActor` 预扣 50 豆、取消全额退款，胜方 +90 豆 & +25 积分，负方 -15 积分，MVP 额外 +10 积分）。
- **策划表、任务与 72h 回放**：`MobaModeConfig.xlsx`、`MobaHeroConfig.xlsx`（10 英雄）、`MobaSkillConfig.xlsx`（40 技能）、`MobaItemConfig.xlsx`（12 装备）由 `game.common.modules.moba.config.MobaConfigModule` 统一加载校验；任务目标枚举扩展 `ETaskTarget.Moba = 5`（日常/周常任务 `109`/`210`/`211`）；聊天扩展 `ChatTeam = 5` 队内频道；终局稀疏帧流经 GZIP 压缩存入 MongoDB `moba_replays`（`DbMobaReplay`），保留 72 小时并在 `Center` 定时清理及 `GameTimeOffsetManager` GM 重置时钟前清理。
- **前端确定性核与 3D 渲染分离**：`client/src/moba/sim/` 严格使用 1000 倍定点数整数运算与 `DetRng`（Mulberry32），零 `Math.sin/cos/sqrt/atan2/random/Date.now` 与零 Three.js/DOM 依赖，确保多端逐比特一致与 `<20ms` 快照跳帧回放；`client/src/moba/render/` 基于 Three.js 程序化 PBR 构建 200×200 写实 3D 英雄峡谷（Shader 战争迷雾、动态水面、InstancedMesh 森林草丛、10 位关节英雄与实时小地图），支持 60fps 逻辑插值渲染与 72h 3D 复盘。

## 球球大作战、统一道具背包、双层邮件系统与独立压测 CLI

- **全大厅统一道具背包系统（`MsgId 1900~1999`）**：
  - `DbPlayer.items: Map<Int, Long>` 统一承载全部货币与道具资产，彻底移除独立的存储字段：`itemId = 1` 为 **欢乐豆**（`EItemType.currency`），`itemId = 2` 为 **捕鱼子弹**（`EItemType.currency`），`10001+` 为豆子宝箱、捕鱼弹药箱、球球开局质量加成券（`30001`）、纪念徽章（`40001`）等通用道具；`DbPlayer.beans` / `fishBullets` 作为读写 `items[1]` / `items[2]` 的计算属性对外透出。
  - 配置表 `ItemConfig.xlsx` 由 `game.common.modules.item.config.ItemConfigModule` 统一加载校验；商城 `ShopConfig.xlsx` 扩展 `rewardItemId` / `rewardItemCount` 支持直购道具入包；玩家在大厅底部 Dock 可直接打开 **「背包」** 查看所有货币/道具并使用宝箱、弹药包与加成券。
- **双层邮件系统（`MsgId 1800~1899`，纯 Actor 无锁）**：
  - Center 采用 **`MailManagerActor`（全服调度）+ `MailActor(playerId)`（单人信箱按需拉起与 10 分钟空闲钝化）** 双层架构：全服邮件（`DbGlobalMail`）采用写扩散-读拉取（Pull-on-Open/Login），按玩家 `lastGlobalMailId` 增量派生至个人信箱（`DbMail`），支持位掩码状态（已读/已领/锁定/标星/仅展示）、满 100 封按优先级淘汰（绝不淘汰未领附件与锁定邮件）以及 30 天过期自动清理（GM 时钟重置前经 `MailArchiveService` 同步清理过期文档）。
  - 附件结构 `MailRewardItem(itemId, count)` 全部走统一道具 ID；领奖采用 **两阶段无锁幂等协议**（Center `MailActor` 原子标记已领并返回附件清单 -> Game `PlayerActor` 调用 `ItemService.addItems` 统一入账，失败回滚），彻底杜绝并发双领。
  - Insight 运维服新增 4 个类型化 HTTP 接口：`POST /api/mail/send-player`、`POST /api/mail/send-global`、`GET /api/mail/global`、`DELETE /api/mail/global/{globalMailId}`。
- **球球大作战（第 6 玩法，`MsgId 1700~1799`）**：
  - 复刻 MoonDemo 核心并升级为 20Hz（50ms）权威物理 + 10Hz 动态空间网格 AOI 差量同步引擎：Room 新增 `BallRoomActor` 与 `BallRoomRpcImpl`（200×200 桶网格、多球分身并集视野、Space 分身弹射与 15s 合球、W 吐孢子与 7 孢喂刺分裂、撞刺炸裂、1.25× 质量吞噬、3s 安全区无敌复活、4 分片均摊 AI）；Center 新增 `BallMatchActor`（4s 极速匹配补 AI）与 `BallRoomMgrActor`（纯内存路由与六玩法互斥）；Game 新增 `BallService`、7 个 `MsgBall*Handler`、任务统计（`ETaskType.ball_kill_num` / `ball_top3_num`）及断线重连/离线邮件补发结算与停服全额退还入场豆。
  - 配置表 `BallTierConfig.xlsx`（新手免费场每日 5 次领奖 / 赏金进阶场 / 巅峰王座场）由 `game.common.modules.ball.config.BallConfigModule` 加载；前端 `BallRoomView.vue` + `ballCanvasRenderer.ts` 提供 60fps 速度外推插值渲染、动态相机缩放、实时 Top 10 榜、缩略小地图与房内聊天。
- **独立加密 WebSocket 压测机器人 CLI（`server/robot`）**：
  - 独立 Gradle 子模块（不加入 `:server` 生产依赖，绝不打入 Docker 镜像），完整实现客户端侧 `CryptClientCodec`（RSA/AES 握手字节级对齐 `CryptServerCodec`），复刻 MoonDemo `robot.lua` 执行 Portal 寻址 -> 登录 -> 邮件查领删 -> 球球匹配 -> 持续游走/分身/吐孢子并发压测，实时输出在线数、登录 P50/P95/P99 耗时、AOI 帧数与错误码分布。

## 王国远征 SLG（第 7 玩法，大地图自由行军、实时战斗与跨服迁服）

- **第六类独立进程 `NodeKind.slg`（RPC 基准端口 `21600+`）**：新增 `server/slg` 子模块（根目录唯一 `SlgStart.kt`，通过 `--kind=slg --id=N --map-id=M` 启动）。默认部署 4 个 SLG 进程：`slg1`（1服 `mapId=1`）、`slg2`（2服 `mapId=2`）、`slg3`（3服 `mapId=3`）与 `slg4`（跨服 KvK 战场 `mapId=10001`）。启动时自动幂等初始化 3 个常规服（`DbSector`，Redis `SET NX EX` + MongoDB `_id` 唯一索引防多进程并发）；每账号最多 1 角色，首登选服绑定 `DbAccount.sectorId`，后续自动入服并随永久迁服同步改写。
- **内城全功能即开与三维属性引擎（`Game` 节点，`MsgId 2001~2252`）**：玩家初始即开放全部 14 座内城建筑（Lv.1）、4 大兵种 T1 初始兵力、4 名初始英雄、充沛资源、加速/护盾/迁城/移民令与跨服传送令；内城存档内嵌 `DbPlayer.slgData`，`SlgAttrTable` 按 `BUILDING / TECH / HERO / GUILD / BUFF` 五维来源精准增量聚合，杜绝属性残留；35 个客户端协议严格遵循一请求一 `AbsPlayerRequestHandler`。
- **600×600 分块空间并发与双维 AOI（`server/slg`）**：
  - 6×6 = 36 个 100×100 `SlgRegionActor`（各自持占格矩阵、5×5=25 个 20×20 AOI 桶网格、+10 格滞后防抖与 DDA 穿格行军线光栅化）+ 确定性 `SlgTerrainMap` + 三段式 `SlgAStarPathfinder`（Bresenham LOS -> 8 向网格 A* -> String-Pulling）。跨分块移动采用单向异步 `SlgTroopHandoverAsk`（`handoverSeq` 单调递增防重），严禁 Region 间双向 `call`。
  - **三层实时战斗引擎（`SlgBattleActor`）**：双频 500ms 空间追击/远程风筝/野怪脱战 + 1000ms 四阶段战斗结算（DOT/HOT/过期 -> 6 类触发时机与 5 类空间目标选择器 -> 9 种原子效果与 4 种 Buff 叠层规则 -> 普攻与仅近战反击、+15% 兵种克制、+5%~+25% 多队夹击、PVE 80/20/0 严格零阵亡与 PVP/攻城三段战损分流）；战毕归档结构化 JSON 战报至 `Center.MailService`（`mailCategory=1` + `extraJson`）。
  - **停服保护与起服恢复（`SlgShutdownRecoveryManager`）**：停服执行五步优雅流程（拒绝新派兵 -> 解散待发集结 -> 全部活跃战斗无损休战回写残兵 -> 36 个 Region 停拍刷新 `lastTickAtMs` 并强制全量同步落库 -> Nacos 注销）；起服按 `GameClock.nowMillis() - lastTickAtMs` 精确补偿在途行军插值与跨分块重算、目标消失自动安全返城、离线采矿产量补算与满载返城、到期返城立即入账（含离线直写 `DbPlayer` 兜底绝不丢兵丢资源）以及 `kill -9` 崩溃残留战斗部队无损自愈返城。
- **多服隔离、永久迁服与跨服 KvK（`Center` & `Insight`）**：世界聊天与公会按 `sectorId` 严格隔离，新增跨服域频道 `ChatCrossBlock=6`；`Center` 新增 `SlgMapRouteActor`（`mapId -> slgNodeId` 动态路由）与 `SlgKvkSupervisorActor`（5 阶段赛程状态机、三域积分排行与赛终分批清场返乡）；永久迁服采用先校验 -> 原服原子摘城 -> 目标服落城 -> 同步切换账号区服、榜单与聊天上下文；`Insight` 提供 `GET /api/slg/status`、`POST /api/slg/kvk/phase`、`POST /api/slg/grant`。
- **2.5D 欧陆奇幻前端（`client/`）**：`slgStore.ts` + 7 层等距 Canvas 渲染器 `slgWorldRenderer.ts`（AI 生成去背 2.5D 城堡/帝国王座/火山龙巢/风车农田 PNG 精灵、0.14x~2.35x 无极指数缩放、穿云云海视差、战略宏观沙盘、六色流光行军线与 1Hz 技能 AoE/弹道/护盾怒气/飘字），配齐内城、英雄编队、出征、集结/王座、永久迁服、跨服 KvK 与邮件结构化战报组件。
