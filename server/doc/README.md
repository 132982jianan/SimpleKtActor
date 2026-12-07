# 服务端框架使用指南（新人必读）

本文档面向刚接触本项目的服务端开发人员，按模块介绍框架层（以 `server/common` 为核心，辅以 `server/server`、`server/bson-kotlinx` 及 `server/game/clientMessage`）的设计思路、核心 API 与标准用法。

---

## 1. 整体架构速览

服务端采用 **Kotlin 2.3 + Gradle 9.2 + JDK 21** 多模块聚合架构，基于 **单并发协程 Actor 模型** 消除业务锁竞争，节点间通过 **Nacos 服务发现 + Protobuf gRPC** 通信。

### 1.1 Gradle 模块划分

| 模块 | 职责 | 根包唯一启动类 |
|---|---|---|
| `:common` | 框架层与公共领域（Actor、Cluster/gRPC、Nacos、Ktor HTTP、Netty 编解码、MongoDB、Redis、Luban 配置、Event、GameClock、日志追踪、ID 发号） | `game.common.CommonStart` |
| `:bson-kotlinx` | 自定义 MongoDB Kotlinx Serialization BSON 编解码扩展（含 `kotlin.time.Instant` 适配） | 无 |
| `:portal` | 入口服：提供 `GET /game` 返回可用 Game 地址 | `game.portal.PortalStart` |
| `:game` | 大厅/网关服：承载客户端 WebSocket 长连接、账号互踢、玩家主档与经济系统 | `game.game.GameStart` |
| `:center` | 中心服（单实例）：匹配、房间路由、社交（聊天/好友/公会）、拍卖行 | `game.center.CenterStart` |
| `:room` | 对局/场景服（多实例）：承载五子棋、斗地主、麻将、捕鱼、MOBA 等纯内存房间 Actor | `game.room.RoomStart` |
| `:insight` | 运维服：分布式逻辑时间调时、集群节点巡检、策划表全服热重载 | `game.insight.InsightStart` |
| `:server` | 聚合启动包：统一 `main()` 入口，根据 `--kind` 和 `--id` 拉起指定节点 | `game.ApplicationKt` |

### 1.2 节点端口自增规则

同类型节点只需通过命令行 `--kind=<NodeKind> --id=<N>` 启动（`N` 从 `1` 开始），端口自动计算，无需逐实例手配：

- **内部 gRPC 端口**：`baseRpcPort + id - 1`
- **容器内对外监听端口**：`basePublicPort + id - 1`
- **Nacos 暴露的公网端口**：`basePublicPort + portOffset + id - 1`（`portOffset` 由环境变量 `RPC_CONFIG_PORT_OFFSET` 控制）

| NodeKind | 实例数 | 对外基准端口 | RPC 基准端口 |
|---|---|---|---|
| `portal` | 1 | HTTP `20000` | `21000` |
| `game` | N | WS `20100+` | `21200+` |
| `center` | 1 | — | `21300` |
| `room` | N | — | `21400+` |
| `insight` | 1 | HTTP `20900` | `21500` |

### 1.3 请求链路全景

```text
客户端 (WebSocket + RSA/AES + varint32 + ClientMsg)
   │
   ▼
Game 节点
  GameClientHandler ──► SessionActor ──► AccountActor ──► PlayerActor
                                                             │
                                          AbsPlayerRequestHandler -> XxxService
                                                             │
                                         Cluster.call / post (gRPC + Protobuf)
                                              ┌──────────────┴──────────────┐
                                              ▼                             ▼
                                         Center 节点                    Room 节点
                                   CenterRpcImpl -> XxxActor      XxxRoomRpcImpl -> RoomActor
```

---

## 2. 文档目录与推荐阅读顺序

建议新人按以下顺序逐篇阅读：

| 序号 | 文档 | 核心内容 |
|---|---|---|
| 01 | [启动流程、依赖注入与分层规范](./01-lifecycle-and-di.md) | 进程启动/停机流程、`IService`、`SingletonFactory`、`ServiceLifecycle`、领域分层与调用红线 |
| 02 | [Actor 并发框架与协程调度](./02-actor.md) | `ActorManagerService`、`IActorHandler`、`protoSpawn/protoRequest`、`callProto/postProto`、`Dispatcher` |
| 03 | [节点发现与跨进程 RPC 通信](./03-cluster-rpc.md) | `NacosClient`、`NacosServiceDiscovery`、`RpcServer`、`Cluster.call/post`、`DaemonRpcImpl` |
| 04 | [客户端网络层、协议与消息分发](./04-network-and-protocol.md) | Netty WebSocket Pipeline、RSA/AES 握手、Protobuf 命名规范、`AbsPlayerRequestHandler`、下行推送 |
| 05 | [HTTP 服务框架（Ktor）](./05-http.md) | `KtorHttpServer`、`@HttpEndpoint`、`@Resource`、`IResourceHandler`、CORS 与路由校验 |
| 06 | [数据存储与发号器（Mongo/Redis/ID）](./06-storage-mongo-redis-id.md) | `Db`/`DbCollection`、原子更新、`bson-kotlinx`、`RedisManager`/`RedisKeyEnum`、`IdService` |
| 07 | [分层配置与策划配置表（Luban）](./07-config-and-luban.md) | `ConfigLoader` 优先级、YAML 配置、Luban `IConfigModule`、热重载与失败回滚 |
| 08 | [事件总线、逻辑时钟与日志追踪](./08-event-time-logging.md) | `EventService`、`GameClock`/`IGameTimeListener`、`Log4j2`、`MsgLog`、`CallOrigin` 全链路追踪 |

---

## 3. 新人开发必守红线（速查）

1. **禁止在业务中使用 Redis 分布式锁**：并发安全一律通过 Actor 串行邮箱解决（`RedisManager.tryLock` 仅限运维时钟偏移等极少数系统级元数据场景）。
2. **严格遵守领域访问边界**：
   - 每个业务领域目录下仅暴露唯一的 `XxxService`；
   - `handler/`、`actorHandler/`、`controller/` 与其他领域 **只能调用目标领域的 `XxxService`**，禁止跨领域直接访问其他领域的 `manager/`；
   - 同领域 `manager/` 之间可直接协作，但 **禁止回调本领域的 `XxxService`**。
3. **Actor 与 gRPC 全 Protobuf 化**：
   - 客户端消息使用 `Req`（奇数 MsgId）/ `Resp`（偶数）/ `Push`（偶数）；
   - 服务端内部 gRPC 与 Actor 邮箱消息 **强制** 使用 `game.rpc.proto` 包下的 `XxxAsk` / `XxxAnswer`（注册 Actor 处理器时框架会在启动期校验包名与后缀），禁止额外手写 Kotlin Request/Reply Bean 包装类。
4. **严禁业务代码直接调用系统时间**：涉及业务时间戳、跨天、跨周、过期判断时，一律使用 `GameClock.nowMillis()` / `GameClock.now()` / `GameClock.today()` / `GameClock.currentDayKey()`，禁止用 `System.currentTimeMillis()` 或 `Instant.now()`。
5. **Redis Key 集中管理**：所有固定键名和前缀统一定义在 `RedisKeyEnum` 中，禁止在业务代码中散落硬编码字符串；不使用 Redis Lua 脚本。
6. **单例依赖一律使用延迟 getter**：通过 `SingletonFactory.getInst(...)` 获取依赖时，必须写成 `private val foo: Foo get() = SingletonFactory.getInst(Foo::class.java)`，避免在对象构造期（尚未注册完成）触发 `IllegalStateException`。

---

## 4. 新人常见任务快速清单

### 场景 A：在 Game 新增一个客户端请求接口
1. 在 `protobuf/client/msgId.proto` 添加成对协议号（`MsgXxxReq` 奇数、`MsgXxxResp` 偶数），在对应业务 `.proto` 中定义 `XxxReq` / `XxxResp`。
2. 在 `server/game/src/main/kotlin/game/game/modules/<领域>/handler/` 下新建 `MsgXxxHandler.kt`，继承 `AbsPlayerRequestHandler<Player, XxxReq>()`，转发给所属领域的 `XxxService`。
3. 在 `XxxService` 编排业务（调用本领域 `manager/` 或通过 `Cluster.callCenter(...)` / `Cluster.callXxxRoom(...)` 远程裁决），调用 `playerService.postToClient(player, resp)` 回包。
4. 若不需要新协议，启动 Game 时 `PlayerRequestRegistry` 会自动扫描并校验是否存在遗漏或重复注册的请求 Handler。

### 场景 B：新增一种业务 Actor
1. 在 `modules/<领域>/model/` 定义 `XxxActorId : ActorIdBase`（用 `data class`）和 `XxxActorState : ActorStateBase<XxxActorId>`。
2. 在 `protobuf/rpc/actor_internal.proto`（或对应 `*_rpc.proto`）定义 `XxxAsk` / `XxxAnswer`。
3. 在本节点的 `modules/actorHandler/` 下新建 `XxxActorHandler : IActorHandler`，在 `registerHandlers()` 中通过 `actorManagerService.serve<XxxActorId, XxxActorState> { ... }` 注册消息。
4. 在 `XxxService` 中通过 `actorManagerService.callProto` / `postProto` 封装对外方法。

### 场景 C：新增一个 MongoDB 集合
1. 在 `server/common/src/main/kotlin/game/common/db/` 新建 `@Serializable data class DbXxx(...) : DbDocument<IdType>`（时间字段用 `kotlin.time.Instant` 并加 `@Contextual`）。
2. 在 `game.common.mongo.Db` 中声明 `lateinit var dbXxx: DbCollection<IdType, DbXxx>` 并在 `Db.start(database)` 中调用 `DbCollection.create(database)` 及创建必要索引。

### 场景 D：新增一张策划配置表
1. 在 `excel/Excels/` 新增 Excel 并在 `__tables__.xlsx` 登记，运行 `excel/导出配置.bat` 生成 Java 代码与 JSON。
2. 在 `server/common/src/main/kotlin/game/common/modules/<领域>/config/` 新建 `object XxxConfigModule : IConfigModule`，在 `loadConfig(tables)` 中先构造并校验临时结构，最后一次性替换 `@Volatile` 属性。
