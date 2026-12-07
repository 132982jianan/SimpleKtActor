# 03. 节点发现（Nacos）与跨进程 RPC（Cluster）

跨进程通信由 **Nacos 3.1.0 服务注册/发现** 与 **gRPC Kotlin 协程客户端/服务端** 组成，并通过 `Cluster` 门面提供简洁的 `call` / `post` API。

源码位于：`server/common/src/main/kotlin/game/common/nacos/` 与 `game/common/rpc/`。

---

## 1. 服务注册与发现（Nacos）

### 1.1 核心模型

- **`NodeKind`**：五类节点枚举 `portal`、`game`、`center`、`room`、`insight`。
- **`NodeId(val id: Int)`**：同类型节点的正整数编号（`>= 1`），决定端口号偏移。
- **`NodeInfo`**：注册到 Nacos 的进程元数据，包含 `kind`、`nodeId`、`privateIp`、`privateRpcPort`、`publicIp`、`publicWsPort`、`publicHttpPort`、`portOffset`、`startInstant`、`processName`（如 `game1`）。

### 1.2 `NacosClient` 与 `NacosServiceDiscovery`

框架在 `CommonStart.start()` 中已自动完成初始化和订阅，业务代码通常只需查询节点，无需手动操作 `NacosClient`。

常用查询 API（`game.common.nacos.NacosServiceDiscovery`）：

```kotlin
// 1. 获取某类节点的全部健康实例 Map<NodeId, NodeInfo>
val allGames = NacosServiceDiscovery.getNodes(NodeKind.game)

// 2. 按 NodeId 精确查找健康节点
val game1 = NacosServiceDiscovery.getNode(NodeKind.game, NodeId(1))

// 3. 轮询选择一个健康节点（按 nodeId 排序后轮询，常用于 Portal 选 Game、Center 分配 Room）
val chosenRoom = NacosServiceDiscovery.chooseRoundRobin(NodeKind.room)

// 4. 获取唯一节点（按 id 最小的健康实例，常用于定位单实例 Center）
val centerNode = NacosServiceDiscovery.chooseSingle(NodeKind.center)

// 5. 订阅节点上下线变更通知
NacosServiceDiscovery.subscribe(NodeKind.room) { changedKind ->
    // 节点列表刷新时回调
}
```

### 1.3 `NodeSubscriber` 连接池管理

`NodeSubscriber(nodeKind)` 订阅指定类型节点的 Nacos 变更，内部采用**懒刷新（`AtomicBoolean` 标记）**：
- 若节点的 `privateIp`、`privateRpcPort`、`startInstant` 均未变化，**直接复用已有 `ManagedChannel`**；
- 若节点重启（`startInstant` 变化）或地址变化，自动关闭旧连接并建立新 `RpcClient`；
- 若节点下线，自动移除并优雅关闭其通道。

---

## 2. 跨进程调用门面：`Cluster`

业务代码**不直接创建 `ManagedChannel` 或 `RpcClient`**，而是统一通过 `game.common.rpc.Cluster` 发起跨进程调用。

### 2.1 `call` 与 `post` 的区别

| 方式 | 语义 | 返回值 | 超时与异常处理 | 适用场景 |
|---|---|---|---|---|
| `Cluster.call*` | 挂起等待远端返回 | `R?`（节点不可达或异常时返回 `null`） | 默认 10 秒 deadline，异常记录 warn 日志并返回 `null` | 需要远端裁决结果或回包给客户端的请求（如匹配、扣费校验、查询好友列表） |
| `Cluster.post*` | 异步 fire-and-forget | `Unit` | 在独立 `postScope`（`SupervisorJob() + Dispatcher.Actor`）中发射，**不阻塞当前 Actor 协程**；自动透传 `CallOrigin` | 通知类消息、下行转发、对局结算回调、不关心返回值的异步同步 |
| `Cluster.callAllByNodeKind` / `callAllDaemon` | 并发调用同类所有健康节点 | `Map<NodeId, Result<R>>` | 内部 `async` + `awaitAll` 并发收集每个节点的成功/失败结果 | 运维巡检、全服时间同步、配置热重载 |
| `Cluster.postAllByNodeKind` / `postAllGame` | 向同类所有健康节点异步广播 | `Unit` | 逐节点并发发射，互不阻塞 | 全服广播聊天、全局事件通知 |

### 2.2 强类型便捷方法一览

`Cluster` 为所有业务服务提供了开箱即用的便捷入口（默认自带 10 秒超时）：

```kotlin
// 调用 Center（自动定位唯一健康 Center 节点）
val answer = Cluster.callCenter { stub ->
    stub.guildList(ask)
}
Cluster.postCenter { stub ->
    stub.updatePlayerBrief(ask)
}

// 调用指定 Game 节点
val kickAns = Cluster.callGame(NodeId(oldGameId)) { stub ->
    stub.kickAccount(ask)
}
Cluster.postGame(NodeId(targetGameId)) { stub ->
    stub.pushToPlayer(pushAsk)
}
Cluster.postAllGame { stub ->
    stub.broadcast(broadcastAsk)
}

// 调用指定 Room 节点上的各玩法服务
Cluster.callGomokuRoom(roomNodeId) { stub -> stub.placeStone(ask) }
Cluster.callDdzRoom(roomNodeId) { stub -> stub.playCards(ask) }
Cluster.callMjRoom(roomNodeId) { stub -> stub.action(ask) }
Cluster.callFishScene(roomNodeId) { stub -> stub.fire(ask) }
Cluster.callMobaRoom(roomNodeId) { stub -> stub.submitInput(ask) }
// 对应均有 postGomokuRoom / postDdzRoom / postMjRoom / postFishScene / postMobaRoom

// 并发调用某类所有节点的运维服务 DaemonRpcService
val results = Cluster.callAllDaemon(NodeKind.game) { stub ->
    stub.nodeStatus(DaemonNodeStatusAsk.getDefaultInstance())
}
```

### 2.3 使用 `Cluster.call` 时的典型防御写法

因为 `Cluster.call*` 在远端节点宕机、网络超时或未启动时会返回 `null`，调用方务必处理空值（例如回滚预扣资产或返回 `ErrServerUnavailable`）：

```kotlin
val answer = Cluster.callCenter { stub ->
    stub.createAuction(ask)
}
if (answer == null) {
    // 远端不可达：回滚本机预扣并通知客户端服务暂不可用
    rollbackLocalCost(player)
    return ErrorCode.ErrServerUnavailable
}
```

---

## 3. gRPC 服务端：`RpcServer` 与自动挂载能力

每个节点在启动时创建 `RpcServer`：

```kotlin
// 示例：GameStart.kt
val rpc = RpcServer(nodeInfo.privateRpcPort, gameRpcImpl)
rpc.start()       // 开始监听端口，此时对外状态为 NOT_SERVING（拒绝业务流量）
// ... 完成本节点其余准备（如启动 WebSocket / 恢复数据）...
rpc.markReady()   // 开放业务流量并将 grpc.health 置为 SERVING
```

`RpcServer` 内置了以下标准基础设施，业务侧无需重复配置：
1. **统一线程池**：`ServerBuilder.executor(Dispatcher.actorExecutor)`，且通过 `CoroutineContextServerInterceptor` 将所有协程 RPC 方法调度到 `Dispatcher.Actor`。
2. **调用源自动透传**：自动解析请求 Header 中的 `x-source-origin`，注入 `CallOriginContext`，使后续发往 Actor 或下一跳 RPC 的日志完整串联（详见 `08-event-time-logging.md`）。
3. **就绪拦截开关**：`markReady()` 之前，除 `grpc.health` 与 `grpc.reflection` 外的所有请求直接返回 `Status.UNAVAILABLE("Node is not ready yet")`。
4. **自动日志拦截器**：`RpcServerLoggingInterceptor` 与客户端 `RpcClientLoggingInterceptor` 配对记录 `[RPC-SEND]`、`[RPC-RECV]`、`[RPC-ERR]` 及耗时。
5. **默认自动挂载三大系统服务**：
   - `HealthStatusManager`（标准 gRPC 健康检查）
   - `ProtoReflectionService`（支持 `grpcurl` / Postman 等工具直接反射调试）
   - `DaemonRpcImpl`（集群运维服务：分布式调时 `updateGameTime`、节点内存与时钟巡检 `nodeStatus`、策划表热重载 `reloadConfig`）
6. **大包支持与保活**：客户端和服务端默认 `maxInboundMessageSize = 16MB`；客户端自动开启 HTTP/2 KeepAlive（30 秒心跳、10 秒超时）。

---

## 4. 如何新增一个跨进程 RPC 接口（标准 4 步）

### 第 1 步：定义 `.proto` 接口

在 `protobuf/rpc/` 对应的 `.proto` 文件（如 `center_rpc.proto`）中添加方法：
- `rpc` 方法名使用 **PascalCase**（如 `rpc DemoAction(...)`），编译后 `grpc-kotlin` 会自动生成 camelCase 方法 `demoAction(...)`；
- 入参必须以 **`Ask`** 结尾，出参必须以 **`Answer`** 结尾。

```protobuf
service CenterRpcService {
  rpc DemoAction (CenterDemoActionAsk) returns (CenterDemoActionAnswer);
}

message CenterDemoActionAsk {
  int64 player_id = 1; // 玩家 ID
  int32 param = 2;     // 业务参数
}

message CenterDemoActionAnswer {
  game.ErrorCode code = 1; // 错误码
}
```

> `:common` 模块的 Gradle 构建会自动编译 `../../protobuf/client` 和 `../../protobuf/rpc` 目录，修改 `.proto` 后刷新/编译 Gradle 即可生成 Kotlin stub。

### 第 2 步：在目标节点的 `XxxRpcImpl` 中实现接口

`XxxRpcImpl` 实现 `IService`（由 `SingletonFactory` 托管），**零 Bean 转换直接透传 Protobuf 给领域 `XxxService`**：

```kotlin
class CenterRpcImpl : CenterRpcServiceGrpcKt.CenterRpcServiceCoroutineImplBase(), IService {
    private val demoService: DemoService
        get() = SingletonFactory.getInst(DemoService::class.java)

    override suspend fun demoAction(request: CenterDemoActionAsk): CenterDemoActionAnswer {
        return demoService.callDemoAction(request)
    }
}
```

### 第 3 步：若是全新 `service`，在 `Cluster` 中补充 stub 与便捷方法

如果是新增一个独立的 `service XxxRpcService`（而非在已有 `GameRpcService` / `CenterRpcService` 中加方法）：
1. 在目标节点的 `XxxStart.kt` 将新的 `XxxRpcImpl` 传入 `RpcServer(port, ..., xxxRpcImpl)`；
2. 在 `Cluster.kt` 中补充 `xxxStub(client)` 以及 `callXxx` / `postXxx` 方法。

### 第 4 步：在调用方通过 `Cluster` 发起调用

```kotlin
val answer = Cluster.callCenter { stub ->
    stub.demoAction(
        CenterDemoActionAsk.newBuilder()
            .setPlayerId(player.playerId)
            .setParam(42)
            .build()
    )
}
```

---

## 5. 注意事项

- **不要在业务 RPC 实现中做耗时阻塞 IO**：`RpcServer` 运行在 `Dispatcher.Actor` 协程上下文中，应避免使用 `Thread.sleep` 或同步阻塞网络调用；重磁盘 IO 请切 `withContext(Dispatchers.IO)`。
- **跨进程传客户端消息时的规范**：需要由 Center/Room 决定客户端响应内容时，把客户端 `XxxReq` 嵌套在 `Ask` 中传过去，远端把构造好的客户端 `XxxResp` 嵌套在 `Answer` 中返回，Game 收到后直接取出 `answer.response` 发给客户端。
