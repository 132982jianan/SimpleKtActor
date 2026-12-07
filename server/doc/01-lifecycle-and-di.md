# 01. 启动流程、依赖注入与分层规范

本篇介绍节点如何启动与优雅停机、框架如何扫描并装配单例组件，以及项目强制执行的代码分层与调用边界。

---

## 1. 节点启动与停机流程

### 1.1 统一入口 `Application.kt`

所有五类节点共用唯一入口 `server/server/src/main/kotlin/game/Application.kt`，通过命令行参数指定节点类型与编号：

```bash
# 示例：启动 1 号 Game 节点
./server --kind=game --id=1

# 示例：启动 Center 节点（--id 默认为 1）
./server --kind=center
```

入口执行 4 个步骤：
1. 解析 `--kind`（`NodeKind`）与 `--id`（`NodeId`，从 1 开始）。
2. 映射到对应的 `IServerStart` 实现：`PortalStart` / `GameStart` / `CenterStart` / `RoomStart` / `InsightStart`。
3. 注册 JVM ShutdownHook（`kill -15` 触发），回调 `starter.stop()` 并唤醒主协程。
4. 调用 `starter.start(nodeId)`，成功后阻塞在 `shutdownSignal.await()`；若启动抛异常则 `exitProcess(1)`。

### 1.2 公共基座 `CommonStart`

每个节点的 `XxxStart.start(nodeId)` 第一步都是调用 `CommonStart.start(...)`，把本节点需要扫描的包传进去：

```kotlin
val nodeInfo = CommonStart.start(
    kind = NodeKind.game,
    nodeId = nodeId,
    PackageConstant.GAME_SERVICES,
)
```

`CommonStart.start` 严格按以下顺序初始化公共基础设施：

```text
step1  NodeContext.initIdentity(kind, nodeId) + Log4j2.reconfigure(processName)
       └─ 确定进程名（如 game1），把日志定向到 ../logs/game1.log
step2  ServiceLifecycle.init(PackageConstant.COMMON_SERVICES, *servicePackages)
       └─ 扫描所有 IService -> 注册进 SingletonFactory -> 按序执行所有组件的 onInit()
step3  NacosClient.init()
       └─ 等待 Nacos TCP 可达与 Naming/Config 服务 UP（每 5s 重试）
step4  configService.load() + 加载 net.yml -> NodeContext.initNodeInfo(localNodeInfo)
       └─ 加载全部 Luban 策划表，并计算本节点 IP 与端口
step5  Mongo.init() + Db.start()
       └─ 初始化 MongoDB 客户端、建集合与索引
step6  redisManager.init() + gameTimeService.loadOffset()
       └─ 校验 RedisKeyEnum 重复项、连接 Redis 并恢复分布式逻辑时钟偏移
step7  GlobalDb.load()
       └─ 读取或首次写入全服分区码（code）与首次开服时间（firstOpenAt）
step8  NacosServiceDiscovery.start(NodeKind.entries)
       └─ 拉取全集群健康节点快照并订阅变更
step9  ServiceLifecycle.start()
       └─ 按序执行全部 IService 的 onAfterInit()（含 IActorHandler 注册 Actor 邮箱）
```

之后各节点再执行自身特有逻辑（例如加载数据库状态、启动 `RpcServer`、启动 `GameWsServer` 或 `KtorHttpServer`），最后调用 `rpc.markReady()` 与 `NacosClient.registerCurrentNode(nodeInfo)` 对外暴露流量。

> **为什么先 `start()` 网络监听、最后才 `markReady()` 和注册 Nacos？**  
> `RpcServer` 启动初期默认处于 `NOT_SERVING` 状态（拦截所有非健康检查/反射的业务 RPC），确保本地 Actor 注册、DB 数据重建全部完成后再放行外部流量。

### 1.3 优雅停机顺序

停机与启动相反，遵循“先摘流量 → 再停业务 → 最后释放底层连接”的原则：

1. 各节点先调用 `NacosClient.deregisterCurrentNode()` 从注册中心摘除自己。
2. 停止接入层（如 `GameWsServer.stopAccepting()` / `KtorHttpServer.stop()`），处理在线收尾（如通知在线玩家停服下线），关闭 `RpcServer`（最多等待 5 秒排空在途 RPC）。
3. 调用 `CommonStart.stop()`：
   - `NacosClient.deregisterCurrentNode()`（幂等兜底）
   - `ServiceLifecycle.shutdown()`（**逆序** 执行所有 `IService.onShutdown()`，并清空 `SingletonFactory`）
   - `RpcClient.closeAll()`（优雅关闭全部出站 gRPC 通道）
   - 关闭 Redis → MongoDB → NacosClient
   - 最后关闭 `Dispatcher.shutdown()`（保证前面停机协程仍有线程池可用）

---

## 2. 运行上下文 `NodeContext`

任意模块可通过 `game.common.context.NodeContext` 获取当前节点信息，无需层层传参：

| 属性 / 方法 | 说明 | 示例 |
|---|---|---|
| `NodeContext.selfNodeKind` | 当前节点类型 `NodeKind` | `NodeKind.game` |
| `NodeContext.selfNodeId` | 当前节点编号 `NodeId` | `NodeId(1)` |
| `NodeContext.selfNodeIdValue` | 节点数字编号 `Int` | `1` |
| `NodeContext.processName` | 进程名 | `"game1"` |
| `NodeContext.selfNodeInfo` | 完整元信息（内/外网 IP、各端口、启动时间戳） | `NodeInfo(...)` |
| `NodeContext.isIdentityInitialized()` | 身份是否已初始化（step1 后为 `true`） | `Boolean` |
| `NodeContext.isNodeInfoInitialized()` | 完整元信息是否已初始化（step4 后为 `true`） | `Boolean` |

---

## 3. 单例装配与生命周期（DI 框架）

本项目不引入 Spring/Guice，而是使用轻量的 **反射扫描 + `SingletonFactory` + `ServiceLifecycle`** 方案。

### 3.1 核心组件

| 类 | 职责 |
|---|---|
| `ClassScanUtil` | 基于 Reflections 扫描指定包下某基类的所有非抽象实现；若为 Kotlin `object` 则直接复用 `objectInstance`，否则调用无参构造函数创建实例，结果按全限定类名稳定排序 |
| `IService` | 所有业务 Service、Manager、Handler、Controller、RpcImpl 的统一契约 |
| `EServiceOrder` | 声明必须提前初始化的顺序：`CONFIG_SERVICE` → `EVENT_SERVICE` → `DEFAULT` |
| `ServiceRegistry` | 扫描 `IService` 实现，去重并按 `getOrder()` + 类名排序 |
| `SingletonFactory` | 持有全部已登记的单例实例，支持 `getInst(clazz)` 按精确类型查找和 `getInstances(superType)` 按接口/基类批量查找 |
| `ServiceLifecycle` | 管理 `init()` → `start()` → `shutdown()` 三阶段状态机（带 `Mutex` 保护，`shutdown` 在 `NonCancellable` 下执行且幂等） |

### 3.2 `IService` 的三个生命周期钩子

```kotlin
interface IService {
    // 返回初始化优先级，默认 EServiceOrder.DEFAULT.ordinal
    fun getOrder(): Int = EServiceOrder.DEFAULT.ordinal

    // 阶段 1（同步）：所有单例都已注册进 SingletonFactory 后调用。
    // 适合：注册事件监听（EventService.register）、建立内存索引（如 PlayerRequestRegistry）。
    // 注意：此时 Nacos/Mongo/Redis/Luban 尚未初始化！
    fun onInit() {}

    // 阶段 2（挂起）：Mongo/Redis/Nacos/Luban/服务发现均已就绪后调用。
    // 适合：注册 ActorHandler（IActorHandler 默认在此阶段调用 registerHandlers()）、启动后台定时协程、加载初始数据。
    suspend fun onAfterInit() {}

    // 阶段 3（挂起，逆序执行）：停服时按启动逆序调用。
    // 适合：取消后台协程 Job、刷新缓存、释放资源。
    suspend fun onShutdown() {}
}
```

### 3.3 正确声明与注入依赖的写法

任何放在模块扫描包（`game.common` / `game.game` / `game.center` / `game.room` / `game.portal` / `game.insight`，定义在 `PackageConstant`）下、实现 `IService` 的非抽象 `class`（须有无参构造器）或 `object` 都会被自动发现。

```kotlin
package game.game.modules.demo

import game.common.modules.event.EventService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.demo.manager.DemoManager

/*
 功能：Demo 领域唯一对外业务入口。
 */
object DemoService : IService {
    // 规范：一律使用 private val + 自定义 get() 延迟获取单例
    private val demoManager: DemoManager
        get() = SingletonFactory.getInst(DemoManager::class.java)

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        // 此时所有 IService 均已注册进 SingletonFactory，可以安全注册事件监听
        eventService.register(SomeEventData::class.java, this, ::onSomeEvent)
    }

    override suspend fun onAfterInit() {
        // 此时 DB / Redis / Config 均已就绪
    }

    override suspend fun onShutdown() {
        // 释放资源
    }

    private suspend fun onSomeEvent(event: SomeEventData) {
        demoManager.process(event)
    }
}
```

> **为什么必须用 `get() = SingletonFactory.getInst(...)` 而不能写成 `val x = SingletonFactory.getInst(...)`？**  
> Kotlin `object` 或 `class` 实例化发生在 `ServiceRegistry.scan()` 阶段，此时 `SingletonFactory.register()` 尚未执行。如果写成直接赋值字段，实例化瞬间就会抛出 `IllegalStateException("单例未登记...")`。写成自定义 getter 则会在运行期首次使用时查询，彻底避免初始化顺序问题与循环依赖死锁。

---

## 4. 代码目录结构与领域分层规范

项目采用统一的领域模块划分规则，新人在任何节点新增功能都应遵守：

```text
game/<节点>/
├── <Node>Start.kt                 # 根包下唯一启动类（严禁放其他业务类）
├── rpc/
│   └── <Node>RpcImpl.kt           # 节点 gRPC 服务端实现（零 Bean 转换直接透传 Protobuf）
└── modules/
    ├── actorHandler/              # 本节点所有 Actor 的消息注册入口（一 Actor 一文件）
    │   └── XxxActorHandler.kt     # 实现 IActorHandler
    └── <领域名>/
        ├── XxxService.kt          # 领域根包唯一类：对外唯一入口
        ├── handler/               # （仅 Game）客户端协议入口 MsgXxxHandler.kt
        ├── controller/            # （仅 Portal/Insight）HTTP 接口 XxxController.kt
        ├── manager/               # 子功能实现 XxxManager.kt / 协议组装 XxxProtoManager.kt
        └── model/                 # 数据模型（ActorId、ActorState、纯内存状态、HTTP DTO 等）
```

### 4.1 强制调用边界

```text
[接口层] handler/ · actorHandler/ · controller/ · rpc/
              │  (只能调用 Service，严禁直接引用任何 Manager)
              ▼
[领域入口]  XxxService  ◄──── 跨领域调用 ────►  YyyService
              │                                      │
              ▼ (调用本领域 Manager)                  ▼
[业务实现]  XxxManager ◄── 同领域协作 ──► XxxProtoManager
              ✕ (禁止回调本领域的 XxxService)
```

总结四条铁律：
1. **接口层薄转发**：`handler/`、`actorHandler/`、`controller/`、`rpc/` 不写复杂业务，只做参数解包并调用所属/目标领域的 `XxxService`，**严禁直接引用领域 `manager/`**。
2. **跨领域走 Service**：A 领域需要 B 领域能力时，只能注入并调用 `BService`，**严禁绕过 `BService` 访问 B 领域的 `manager/`**。
3. **同领域 Manager 不回调 Service**：同领域多个 `manager/` 之间可以互相协作，但禁止反向调用本领域的 `XxxService`（避免循环分层）。
4. **协议组装职责分离**：领域内需要将业务状态组装为复杂客户端协议（如商城货架、任务列表、活动详情等）时，单独抽取 `manager/XxxProtoManager` 负责组装，业务 `manager/` 专注状态与规则校验。

---

## 5. 常见排查问题

- **启动报 `IllegalStateException: 单例未登记，请检查扫描范围和装配时机`**
  1. 检查目标类是否实现了 `IService`。
  2. 检查目标类是否放在当前节点的扫描包下（见 `PackageConstant`）。
  3. 检查是否误在字段初始化器或 `init {}` 块中调用了 `SingletonFactory.getInst(...)`（应改为 `get() = ...`）。
  4. 如果是 `class`（非 `object`），确保拥有公开无参构造函数。
- **单测中如何不启动完整节点就测试 `IService`？**  
  可直接调用 `SingletonFactory.register(listOf(...))` 注册被测组件与 mock/fake 依赖，测完在 `@AfterTest` 调用 `SingletonFactory.clear()` 清理。
