# 02. Actor 并发框架与协程调度

本项目绝大多数有状态业务（会话、账号、玩家、匹配队列、房间路由、公会、好友、聊天、拍卖行、各类牌局/对局房间）均构建在组合式 Actor 框架之上，**通过单并发协程串行消费邮箱消息，实现无锁状态访问**。

源码位于：`server/common/src/main/kotlin/game/common/actor/` 与 `game/common/coroutine/Dispatcher.kt`。

---

## 1. 核心概念与类职责

| 类 / 接口 | 职责说明 |
|---|---|
| `ActorIdBase` | Actor 唯一标识标记接口。每个 Actor 类型定义自己的 `data class XxxActorId(...) : ActorIdBase`（依靠 `equals`/`hashCode` 作为 Map Key） |
| `ActorStateBase<ActorId>` | Actor 运行时状态标记接口，存放该 Actor 独占的可变内存状态 |
| `Actor<ActorId, ActorState>` | 运行时容器：封装 `actorId`、延迟初始化的 `state`、私有的 `Channel` 邮箱、`Dispatcher.Actor.limitedParallelism(1)` 串行协程循环以及关闭钩子 `onClose` |
| `ActorGroup<ActorId, ActorState>` | 同类 `ActorId` 的实例注册表，用 `ConcurrentHashMap.putIfAbsent` 保证同一 ID 全局原子创建 |
| `ActorRegistryBuilder` | 注册 DSL 构建器，提供 `protoSpawn`、`protoRequest`、`protoRequestSpawn` |
| `ActorManagerService` | 全局 Actor 管理器单例（`IService`），提供 `serve`、`callProto`、`postProto`、`broadcastProto`、`finalizeProto` |
| `IActorHandler` | 继承自 `IService`，各节点用于注册 Actor 邮箱消息的标准接口；框架会在 `onAfterInit()` 自动调用其 `registerHandlers()` |
| `ActorNotFoundException` | 目标 Actor 不存在或已关闭时用于通知邮箱内剩余等待者，防止 `callProto` 永久挂起（`ActorGroup.callProto` 会捕获并返回 `null`） |

### 执行模型图

```text
任意调用方 (Netty / gRPC / 其他 Actor / 定时器)
        │  postProto / callProto (携带 Protobuf Ask)
        ▼
  ActorManagerService ──► ActorGroup[ActorId::class]
                                 │
                   ConcurrentHashMap<ActorId, Actor>
                                 │
                                 ▼
                    Actor(actorId) 专属 Channel 邮箱
                                 │
         Dispatcher.Actor.limitedParallelism(1) 单并发协程循环
                                 │
                  串行执行注册的 lambda，读写 actor.state（无需加锁）
```

> **为什么天然线程安全？**  
> 每个 `Actor` 启动时绑定 `Dispatcher.Actor.limitedParallelism(1)`，确保同一时刻最多只有一个协程在消费该 Actor 的邮箱。即使处理器内部发生挂起（`suspend`，如查 DB、调 RPC），下一条消息也会在当前消息完全返回后才被取出执行，因此 **单条消息内对 `actor.state` 的读写是完全原子且串行的**。

---

## 2. 三种消息注册原语

在 `actorManagerService.serve<Id, State> { ... }` 中，框架提供三种注册方式，区别在于 **Actor 不存在时是否允许自动创建（spawn）** 以及 **Actor 已存在时是否允许接收（request）**：

| 注册原语 | `spawn` | `request` | Lambda 签名 | 典型适用场景 |
|---|---|---|---|---|
| `protoSpawn<Ask, Answer>` | `true` | `false` | `suspend Ask.(Actor<Id, State>) -> Answer` | 仅用于创建并初始化新 Actor（若已存在则投递/调用直接返回 `null`）。例：`SessionConnectedAsk`、`GuildInitAsk`、`RoomCreateAsk` |
| `protoRequest<Ask, Answer>` | `false` | `true` | `suspend Ask.(Actor<Id, State>) -> Answer` | 仅发给已存在的 Actor（若不存在则返回 `null`）。绝大多数业务操作均用此方式 |
| `protoRequestSpawn<Ask, Answer>` | `true` | `true` | `suspend Ask.(Actor<Id, State>, Boolean) -> Answer` | 不存在时自动创建，已存在时直接处理；第二个参数 `spawning: Boolean` 告知当前是否为首次创建。例：单例常驻型 Actor（`ChatActor`、`MatchActor`、`FriendActor`） |

### 强制校验规则（启动期检查）

`ActorRegistryBuilder.registerProto` 在注册时会强制校验：
1. 入站消息 `Ask` 必须位于 `game.rpc.proto` 包下且类名以 **`Ask`** 结尾；
2. 回包消息 `Answer` 必须位于 `game.rpc.proto` 包下且类名以 **`Answer`** 结尾，且必须与入站 `XxxAsk` 严格一一对应（例如 `DemoInitAsk` 必须配对 `DemoInitAnswer`，禁止多个 `Ask` 共用通用 `ActorAnswer`）。

不满足条件会在启动期直接抛出 `IllegalArgumentException`。

---

## 3. 完整上手示例

下面以一个最小化的“背包/公会”风格 Actor 为例，演示从定义到调用的全部 4 步。

### 第 1 步：定义 `ActorId` 与 `ActorState`

放在 `modules/<领域>/model/` 下：

```kotlin
package game.center.modules.demo.model

import game.common.actor.ActorIdBase
import game.common.actor.ActorStateBase

// 1. 必须是 data class（或 object），保证 equals / hashCode 正确
data class DemoActorId(
    val roomId: Long,
) : ActorIdBase

// 2. 存放该 Actor 独占的可变状态
data class DemoActorState(
    val roomId: Long,
    val members: MutableSet<Long> = linkedSetOf(),
) : ActorStateBase<DemoActorId>
```

> **提示**：对于全服单例 Actor（如匹配队列、聊天中心），可以把 `ActorId` 定义为 `object MatchActorId : ActorIdBase`。

### 第 2 步：在 `protobuf/rpc/actor_internal.proto` 定义消息

```protobuf
message DemoInitAsk {
  int64 room_id = 1; // 房间 ID
}

message DemoJoinAsk {
  int64 player_id = 1; // 玩家 ID
}

message DemoJoinAnswer {
  bool ok = 1;          // 是否成功
  int32 member_num = 2; // 当前成员数
}
```

### 第 3 步：编写 `XxxActorHandler` 注册邮箱消息

所有 Actor 消息注册类统一放在本节点的 `modules/actorHandler/` 目录下，实现 `IActorHandler`，按规范分「玩家请求」和「非玩家请求」两组注释：

```kotlin
package game.center.modules.actorHandler

import game.center.modules.demo.DemoService
import game.center.modules.demo.model.DemoActorId
import game.center.modules.demo.model.DemoActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.DemoInitAnswer
import game.rpc.proto.DemoInitAsk
import game.rpc.proto.DemoJoinAnswer
import game.rpc.proto.DemoJoinAsk

/*
 功能：DemoActor 的消息注册入口。
 */
class DemoActorHandler : IActorHandler {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val demoService: DemoService
        get() = SingletonFactory.getInst(DemoService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<DemoActorId, DemoActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.DemoActor）玩家加入目标房间。
            protoRequest<DemoJoinAsk, DemoJoinAnswer> { actor ->
                // 注意：邮箱内同步调用 Service 的处理方法，不再重复投递消息
                demoService.handleJoinInActor(actor.state, playerId)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.DemoService -> Center.DemoActor）初始化并拉起 DemoActor。
            protoSpawn<DemoInitAsk, DemoInitAnswer> { actor ->
                actor.state = DemoActorState(roomId = roomId)
                // 可选：注册销毁前清理钩子（如取消定时器）
                actor.onClose {
                    demoService.onDemoActorClosed(actor.actorId.roomId)
                }
                DemoInitAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
```

### 第 4 步：在 `XxxService` 中封装调用入口

```kotlin
package game.center.modules.demo

import game.center.modules.demo.model.DemoActorId
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.DemoInitAnswer
import game.rpc.proto.DemoInitAsk
import game.rpc.proto.DemoJoinAnswer
import game.rpc.proto.DemoJoinAsk

object DemoService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 1. 挂起调用（等待结果）：目标不存在或已关闭时返回 null
    suspend fun callJoin(roomId: Long, playerId: Long): DemoJoinAnswer? {
        return actorManagerService.callProto(
            DemoActorId(roomId),
            DemoJoinAsk.newBuilder().setPlayerId(playerId).build(),
        )
    }

    // 2. 异步投递（fire-and-forget）：非挂起，立即返回 Unit?（null 表示未找到处理器或无法投递）
    fun postInit(roomId: Long) {
        actorManagerService.postProto(
            DemoActorId(roomId),
            DemoInitAsk.newBuilder().setRoomId(roomId).build(),
        )
    }
}
```

---

## 4. 进阶 API 用法

### 4.1 创建时传入本地初始状态 `initialState`

有时 Actor 需要持有**不可序列化为 Protobuf 的进程内对象**（典型例子：Game 的 `SessionActor` 需要持有 Netty `Channel`）。此时可使用 `postProto` 的第三个参数 `initialState`：

```kotlin
actorManagerService.postProto(
    actorId = SessionActorId(sessionId),
    proto = SessionConnectedAsk.getDefaultInstance(),
    initialState = SessionActorState(sessionId = sessionId, channel = channel),
)
```

> **限制**：`initialState` 只能搭配 `protoSpawn`（`spawn = true && request = false`）使用，否则框架会直接 `require` 报错。

### 4.2 Actor 主动销毁与关闭钩子

在 Actor 邮箱处理逻辑中调用 `actor.close()` 即可优雅销毁当前 Actor：
- `actor.close()` 会标记关闭并关闭 `mailboxChannel`；
- 当前正在执行的消息处理完毕后，主循环退出 `while (!closed)`；
- `finally` 块会自动执行：
  1. `drainRemaining()`：排空邮箱中残留的未处理消息，并对所有正在 `callProto` 等待结果的调用方回调 `ActorNotFoundException`（调用方最终收到 `null` 而不会死等）；
  2. `actorGroup.remove(actorId, this)`：从 `ActorGroup` 移除自身；
  3. 依次执行通过 `actor.onClose { ... }` 注册的清理钩子。

如果 `protoSpawn` 初始化失败（比如从 DB 查不到文档），只需在回调里调用 `actor.close()` 并返回即可，框架会自动完成清理。

### 4.3 广播与优雅停服排空

- **向同类所有存活 Actor 广播（异步）**：
  ```kotlin
  // 返回成功投递的 Actor 数量
  val count = actorManagerService.broadcastProto(
      PlayerActorId::class,
      PlayerCheckDayAsk.getDefaultInstance(),
  )
  // 或使用 reified 重载：
  actorManagerService.broadcastProto<PlayerActorId, PlayerCheckDayAsk>(
      PlayerCheckDayAsk.getDefaultInstance(),
  )
  ```
- **停服时停止创建并等待全部 Actor 退出**：
  ```kotlin
  // 1) 停止接收新 Actor 创建；2) 广播停服消息（消息处理器中调用 actor.close()）；3) join 等待全部主循环结束
  actorManagerService.finalizeProto(
      SessionActorId::class,
      SessionShutdownAsk.newBuilder().setReason("服务器正在关闭维护").build(),
  )
  ```

---

## 5. 协程调度器 `Dispatcher`

`game.common.coroutine.Dispatcher` 维护两个全局守护线程池：

| 调度器 | 线程池配置 | 用途 |
|---|---|---|
| `Dispatcher.Actor` | 核心线程 `max(cpuCore, 10)`，最大 `max(cpuCore * 2, 20)`，线程名 `actor-worker-*` | 承载所有 `Actor` 串行协程、gRPC 服务端回调、`Cluster.post` 异步投递 |
| `Dispatcher.Scheduler` | 核心线程 `2`，最大 `4`，线程名 `scheduler-worker-*` | 承载后台定时任务（如上海零点跨天调度器、房间超时扫描、过期棋谱定时清理） |

> **切记**：不要在定时协程里直接读写某个 Actor 的内存状态！定时协程只负责触发信号，通过 `postProto` / `broadcastProto` 把消息发给对应 Actor，在 Actor 邮箱内串行处理（可参考 `PlayerDailyResetManager`）。

---

## 6. 避坑指南（必读）

1. **严禁自调用死锁（Self-Call Deadlock）**：  
   Actor A 在自己的邮箱处理逻辑中，**绝对不能** `callProto(actorA.actorId, ...)` 自己！因为当前消息还没执行完，下一条消息永远不会被消费，协程会永久挂起。同 Actor 内部直接调用普通函数，异步自发消息请用 `postProto`。
2. **警惕双向互调死锁（A ⇄ B）**：  
   如果 Actor A `callProto` B，同时 B 又 `callProto` A，双方都会互相等待对方邮箱空闲而死锁。设计时应保持清晰的层级单向调用（如 `ManagerActor -> EntityActor`，或 `Game -> Center -> Room`），反向通知一律使用 `postProto` / `Cluster.post`。
3. **检查 `hasState()` 或保证 `protoSpawn` 完成初始化**：  
   如果使用 `protoRequestSpawn`，首次创建时 `spawning == true` 且 `actor.state` 尚未赋值，必须先初始化 `actor.state` 再访问。
4. **异常处理行为**：  
   - 在 `callProto` 模式下，Actor 内部抛出的异常会被 `ActorInvoke` 记录错误日志并**传播回调用方**；
   - 在 `postProto` 模式下，异常会被捕获并记录错误日志，**不会导致该 Actor 主循环崩溃退出**。
5. **邮箱容量配置**：  
   `serve()` 默认使用 `Channel.UNLIMITED` 无限邮箱。如特殊场景需要背压或丢弃策略，可通过 `serve(capacity = ..., onBufferOverflow = ...)` 定制。
