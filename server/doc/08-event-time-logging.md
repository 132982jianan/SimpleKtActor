# 08. 事件总线、分布式逻辑时钟与日志追踪

本篇介绍三个贯穿全节点的横切基础设施模块：
1. **进程内事件总线**（`EventService`）—— 用于跨领域解耦（如登录同步、任务进度触发）
2. **分布式逻辑时钟**（`GameClock` / `IGameTimeListener`）—— 用于业务时间与测试调时
3. **日志与全链路追踪**（`Log4j2` / `MsgLog` / `CallOrigin`）—— 用于定位跨协程、跨 Actor、跨节点问题

---

## 1. 进程内事件总线（`EventService`）

源码位于：`server/common/src/main/kotlin/game/common/modules/event/`。

### 1.1 设计特点

- **强类型**：所有事件实现标记接口 `IEventData`；
- **同协程串行执行**：`EventService.sendEventData(event)` 会在**发布者当前协程**（例如当前 `PlayerActor` 邮箱协程）中按注册顺序逐个 `suspend` 执行所有监听器，**不切换线程、不破坏 Actor 串行语义**；
- **防重复订阅**：同一个订阅者类（`subscriber.javaClass`）对同一事件类型只能注册一次，重复注册直接报错；
- **异常与取消控制**：
  - 协程 `CancellationException` 永远向上传播；
  - 默认遇到业务异常立即中止并向上抛出；若传入 `onListenerFailure` 回调，则记录错误日志、回调处理并继续执行后续监听器，做到领域间故障隔离。

### 1.2 使用示例（3 步）

**第 1 步**：定义强类型事件数据类：

```kotlin
package game.game.modules.event.model

import game.common.modules.event.model.IEventData
import game.game.modules.player.model.Player
import kotlinx.datetime.LocalDate

data class PlayerSyncModuleDataEventData(
    val player: Player,
    val day: LocalDate,
) : IEventData
```

**第 2 步**：在订阅者 `XxxService.onInit()` 中注册监听：

```kotlin
object ShopService : IService {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        // EventService 具有 EServiceOrder.EVENT_SERVICE 优先级，确保在业务组件前就绪、之后关闭
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private suspend fun onPlayerSyncModuleData(event: PlayerSyncModuleDataEventData) {
        // 此处与发布者处于同一个 PlayerActor 协程，可直接安全读取 event.player
    }
}
```

**第 3 步**：在发布者侧触发事件：

```kotlin
// 方式 A：默认模式（任意监听失败即向上抛异常）
eventService.sendEventData(PlayerSyncModuleDataEventData(player, today))

// 方式 B：故障隔离模式（单个模块同步失败不影响其他模块）
eventService.sendEventData(PlayerSyncModuleDataEventData(player, today)) { subscriberClass, ex ->
    logger.warn(ex) { "模块 ${subscriberClass.simpleName} 处理事件失败，已隔离继续" }
}
```

---

## 2. 分布式逻辑时钟（`GameClock`）

源码位于：`server/common/src/main/kotlin/game/common/time/` 与 `game/common/modules/gameTime/`。

为了方便研发与 QA 测试跨天、跨周、活动开启/结束、回放 72 小时过期等时间敏感功能，全集群共用一套可动态推进/重置的分布式逻辑时钟（偏移量持久化在 Redis `game:time_offset`，由 Insight 运维端通过 `DaemonRpcService.updateGameTime` 广播全服同步）。

### 2.1 常用 API（业务层必用）

| 方法 | 返回类型 | 说明 |
|---|---|---|
| `GameClock.nowMillis()` | `Long` | 当前逻辑毫秒时间戳（物理时间 + 集群偏移量） |
| `GameClock.nowSeconds()` | `Long` | 当前逻辑秒时间戳 |
| `GameClock.now()` | `kotlin.time.Instant` | 当前逻辑时间 `Instant`（适合直接存入 MongoDB `@Contextual Instant` 字段） |
| `GameClock.nowZoned()` | `ZonedDateTime` | 当前逻辑时间的上海时区（`Asia/Shanghai`）视图 |
| `GameClock.today()` | `kotlinx.datetime.LocalDate` | 当前上海逻辑日期 |
| `GameClock.currentDayKey()` | `String` | 当前上海逻辑日期键，格式 `yyyyMMdd`（如 `"20261207"`） |
| `GameClock.nextDayStartMillis()` | `Long` | 下一个上海零点 `00:00:00` 的逻辑毫秒时间戳 |
| `GameClock.nextWeekStartMillis()` | `Long` | 下周一上海零点 `00:00:00` 的逻辑毫秒时间戳 |
| `GameClock.delayUntil(targetMillis)` | `suspend Unit` | 感知逻辑时间跳变的挂起等待（每轮最多 `delay` 1 分钟，调时前跳后可及时唤醒） |
| `GameClock.systemNowMillis()` | `Long` | 真实物理时间（**仅限监控耗时、连接超时、跨服过期占位等物理运维判断，业务禁止使用**） |

### 2.2 监听 GM 调时事件：`IGameTimeListener`

如果你的组件维护了跨天/活动定时调度器，当运维端把时间往前跳了 1 天时，你希望**立刻唤醒定时协程**而不必等到下一次自然唤醒，只需实现 `IGameTimeListener`（继承自 `IService`）：

```kotlin
object DemoSchedulerManager : IGameTimeListener {
    // 使用 CONFLATED 通道，多次调时合并为一次唤醒信号
    private val clockChangeChannel = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    override suspend fun onAfterInit() {
        job = CoroutineScope(Dispatcher.Scheduler).launch(
            CallOriginContext(CallOrigin.formatComponent("DemoSchedulerManager")),
        ) {
            while (isActive) {
                val waitMillis = (GameClock.nextDayStartMillis() - GameClock.nowMillis()).coerceAtLeast(1L)
                // 等待自然跨天，或被 GM 调时立即唤醒
                withTimeoutOrNull(waitMillis) { clockChangeChannel.receive() }
                checkAndTriggerDailyTask()
            }
        }
    }

    // 本节点成功应用 GM 调时或重置后，GameTimeService 会自动回调所有 IGameTimeListener
    override fun onGameTimeApplied() {
        clockChangeChannel.trySend(Unit)
    }

    override suspend fun onShutdown() {
        job?.cancelAndJoin()
        job = null
    }
}
```

> **切记**：`onGameTimeApplied()` 是在 `DaemonRpcImpl` 协程内同步调用的，里面应只做非阻塞发信号（如 `Channel.trySend` 或 `ActorManagerService.broadcastProto`），不要做耗时阻塞操作，也不要直接修改某个 Actor 的内存状态。

---

## 3. 日志体系与全链路来源追踪

源码位于：`server/common/src/main/kotlin/game/common/log/`，配置文件为 `server/common/src/main/resources/log4j2.xml`。

### 3.1 业务代码如何写日志

项目使用 `kotlin-logging` + `Log4j2`（自动按进程名 `NodeContext.processName` 输出到 `../logs/<processName>.log`，单文件 50MB 滚动，保留 14 份）：

```kotlin
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

logger.info { "玩家进入房间: playerId=$playerId, roomId=$roomId" }
logger.warn(ex) { "调用远端失败: playerId=$playerId" }
```

> 使用 lambda `{ ... }` 风格：日志级别未开启时不会发生字符串拼接开销。

### 3.2 四大框架协议流向日志（`MsgLog`）

框架已自动在网络层、HTTP 层、gRPC 拦截器和 Actor 邮箱埋点，**业务代码无需重复手打收发报文日志**。遇到联调问题时，按以下标签 grep 日志即可还原完整调用链路：

| Logger 名称 | 日志标签 | 记录位置 | 默认级别说明 |
|---|---|---|---|
| `ClientMsg` | `[RECV]` / `[SEND]` | Game 客户端收发（带 `[accountId][playerId] MsgId size=... msg={...}`） | 心跳为 `TRACE`，其余为 `INFO`；超过 4096 字节只打 size 不打详情 |
| `HttpMsg` | `[HTTP]` / `[HTTP-ERR]` | `HttpHandlerRegistry` 自动记录方法、路径、状态码、耗时、入参与出参 | `INFO` / 异常 `WARN` |
| `RpcMsg` | `[RPC-SEND]` / `[RPC-RECV]` / `[RPC-ERR]` | `RpcClientLoggingInterceptor` 与 `RpcServerLoggingInterceptor` | `DaemonRpcService/NodeStatus` 为 `DEBUG`，其余为 `INFO` |
| `ActorMsg` | `[ACTOR-RECV]` / `[ACTOR-SEND]` | `ActorInvoke.callProcess` 自动记录 `from -> targetActor`、消息名与耗时 | 高频透传消息（如 `SessionClientMsgAsk`、`SessionPushAsk`）为 `TRACE`，连接/存盘为 `DEBUG`，其余 `INFO` |

**一条跨节点调用在日志中的样子**：

```text
# 1. Game 收到客户端请求
[RECV][acc_alice][10123482790] MsgGuildCreateReq size=18 msg={"name":"测试公会"}
# 2. Game 的 PlayerActor 发起 gRPC 到 Center
[RPC-SEND][game1.PlayerActor(10123482790) -> center1.CenterRpcService/GuildCreate] CenterGuildCreateAsk ...
# 3. Center 收到 gRPC 并投递给 GuildManagerActor
[RPC-RECV][game1.PlayerActor(10123482790) -> center1.CenterRpcService/GuildCreate] CenterGuildCreateAsk ...
[ACTOR-RECV][game1.PlayerActor(10123482790) -> center1.GuildManagerActor] CenterGuildCreateAsk ...
[ACTOR-SEND][center1.GuildManagerActor -> game1.PlayerActor(10123482790)] CenterGuildCreateAnswer cost=4ms ...
```

### 3.3 `CallOrigin` 与 `CallOriginContext`（何时需要手动设置？）

框架通过 `CallOriginContext`（实现了 `ThreadContextElement`）在协程挂起恢复和线程切换时自动维护调用来源，并在以下位置自动透传：
- 进入 `Actor` 主循环时 → 自动设为 `<node>.<ActorType>(<id>)`；
- 进入 Ktor Controller 时 → 自动设为 `<node>.<ControllerName>`；
- 经 `Cluster.post*` 发射异步协程时 → 自动捕获并延续当前调用来源；
- 经 gRPC 跨进程调用时 → 自动通过 HTTP/2 Header `x-source-origin` 传递到对端 `RpcServer`。

**只有当你自己启动一个独立的顶层后台协程、或者在 Netty 回调线程中发消息时**，才建议手动标注一次来源，让日志更可读：

```kotlin
// 场景 1：在自己启动的定时协程中设置 CallOriginContext
CoroutineScope(Dispatcher.Scheduler).launch(
    CallOriginContext(CallOrigin.formatComponent("DemoCleanupScheduler"))
) {
    // 协程内调用 postProto / Cluster.call 时，日志来源将自动显示为 center1.DemoCleanupScheduler
}

// 场景 2：在非协程的同步回调线程（如 Netty Handler）中临时标注来源
CallOrigin.withComponentOrigin("GameClientHandler.channelActive") {
    sessionService.postSessionActorConnected(sessionId, ctx.channel())
}
```

如果不手动设置，`CallOrigin.currentOrInfer()` 也会通过 `StackWalker` 自动回溯栈帧推断出首个业务类名与方法名作为兜底。
