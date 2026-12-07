# 04. 客户端网络层、协议编解码与消息分发

本篇介绍 Game 节点的 Netty WebSocket 接入层、RSA/AES 加密握手、Protobuf 协议规范，以及 Game 侧的客户端请求分发机制。

核心源码位于：
- `server/common/src/main/kotlin/game/common/netty/`
- `server/common/src/main/kotlin/game/common/proto/`
- `server/game/src/main/kotlin/game/game/netty/`
- `server/game/src/main/kotlin/game/game/clientMessage/`

---

## 1. Netty WebSocket Pipeline 全景

客户端先向 Portal 发起 `GET /game` 获取 Game 地址，随后直连 `ws://{host}:{port}/ws`。`GameWsServer` 在 Linux 下自动启用 `Epoll`，其他平台回退 `NIO`，每条连接的 Pipeline 严格按以下顺序装配：

```text
客户端 BinaryWebSocketFrame
   │
   ▼  HttpServerCodec + HttpObjectAggregator(65536) + WebSocketServerProtocolHandler("/ws")
   ▼  WebSocketFrameCodec            (BinaryWebSocketFrame <-> ByteBuf 互转)
   ▼  ReadTimeoutHandler(30s) / WriteTimeoutHandler(20s)
   ▼  ProtobufVarint32FrameDecoder / ProtobufVarint32LengthFieldPrepender  (防粘包/拆包)
   ▼  CryptServerCodec               (RSA 交换 128-bit AES 密钥 + AES/ECB/PKCS5Padding 加解密)
   ▼  ProtobufDecoder(ClientMsg) / ProtobufEncoder
   ▼  GameClientHandler              (接入 SessionActor)
```

### 1.1 `CryptServerCodec` 握手时序（重点）

`CryptServerCodec` 刻意覆写并**抑制了初始的 `channelActive`**，直到加密握手完成才向下游触发 `fireChannelActive()`：

1. WebSocket 建立后，客户端发送首包：自身生成的 **X.509 DER 编码 RSA 公钥**（带 varint32 长度头）。
2. `CryptServerCodec.decode()` 收到首包后，随机生成 **128 位 AES 密钥**，用客户端 RSA 公钥按 `RSA/ECB/PKCS1Padding` 加密回写给客户端。
3. 初始化本连接的 AES 加解密器，随后调用 `ctx.fireChannelActive()`。
4. `GameClientHandler.channelActive()` 收到激活事件，使用 `CallOrigin.withComponentOrigin("GameClientHandler.channelActive")` 创建该连接的 `SessionActor`（携带 `sessionId` 和 Netty `Channel`）。
5. 之后所有上下行帧均由 `CryptServerCodec` 自动按 `AES/ECB/PKCS5Padding` 加解密，再经 `ProtobufDecoder` 解码为统一的 `ClientMsg(msgId, body)`。

> **为什么延迟 `fireChannelActive()`？**  
> 防止尚未完成密钥交换的非法连接或扫描器提前在业务层创建 `SessionActor`。

---

## 2. Protobuf 协议规范与公共工具

### 2.1 命名与协议号硬性约定

| 场景 | 后缀 | 协议号规则（`protobuf/client/msgId.proto`） | 示例 |
|---|---|---|---|
| 客户端 → Game 请求 | `Req` | **奇数** | `MsgShopBuyReq = 303` |
| Game → 客户端 响应 | `Resp` | **偶数**（紧跟对应 `Req` 之后） | `MsgShopBuyResp = 304` |
| 服务端 → 客户端 推送 | `Push` | **偶数** | `MsgShopShelfPush = 310` |
| 服务端内部 RPC / Actor 调用 | `Ask` | 不分配客户端 `MsgId` | `CenterGuildListAsk` |
| 服务端内部 RPC / Actor 返回 | `Answer` | 不分配客户端 `MsgId` | `CenterGuildListAnswer` |

业务错误码规范：
- **不设通用 `MsgErrorPush`**；所有请求的业务错误一律通过配对 `XxxResp` 中的 `ErrorCode code` 字段返回。
- 客户端 `.proto` 文件规范：请求与响应成对紧邻，公共结构与枚举统一写在文件底部 `//////////下面是一些结构//////////` 下方，所有字段与枚举项带行尾注释并按列对齐。
- 修改客户端 `.proto` 后，运行 `protobuf/导出协议.bat` 同步生成前端静态代码至 `client/src/proto/`。

### 2.2 框架提供的协议工具类

| 工具类 | 核心方法 | 说明 |
|---|---|---|
| `ClientMsgProtocol` | `isRequest(id)` | 判断协议号是否为合法客户端请求（奇数） |
| | `resolveOutboundMsgId(message)` | 根据下行 `Resp`/`Push` 的 Protobuf 全名自动匹配对应的 `MsgId`（匹配规则：`Msg` + 消息名，例如 `ShopBuyResp` → `MsgShopBuyResp`） |
| | `parseMessage(id, body)` | 按 `MsgId` 动态反序列化 `ByteString`（主要用于日志格式化） |
| | `buildInvalidRequestReply(id, remainBeans?)` | 当客户端上行 `body` 无法反序列化时，动态构造对应 `XxxResp(code = ErrInvalidParam)` 兜底回包 |
| `ProtoHelper` | `wrap(message)` | 自动解析 `MsgId` 并打包成 `ClientMsg`，发送下行消息时**无需手动传 `MsgId`** |
| | `wrapBytes(msgId, body)` | 将已序列化的 `ByteString` 直接封装为 `ClientMsg`（用于跨节点透传推送） |
| `ProtoJson` | `print(msg)` / `printSafe(msg)` | Protobuf 转单行紧凑 JSON（保留 proto 字段名并输出默认值），供 `MsgLog` 打印 |

---

## 3. Game 客户端请求分发机制

### 3.1 三层登录阶段与 Owner 类型

客户端消息在 Game 侧沿着连接生命周期逐级下沉，每个阶段对应不同的 `Owner` 类型和执行邮箱：

```text
1. 未登录阶段 (SessionActor 邮箱)
   └─ Owner = SessionActorState  (如：心跳 MsgHeartBeatReq、账号登录 MsgAccountLoginReq)

2. 账号已占位、未进角色 (AccountActor 邮箱)
   └─ Owner = AccountActorState  (如：区服列表 MsgSectorListReq、角色登录 MsgPlayerLoginReq)

3. 角色已登录 (PlayerActor 邮箱)
   └─ Owner = Player             (几乎所有业务请求：商城、好友、公会、聊天、对局等)
```

### 3.2 `AbsPlayerRequestHandler` 与 `PlayerRequestRegistry`

框架通过泛型反射将“协议号解析 + 反序列化 + 路由阶段校验 + 收包日志”全部收口在 `AbsPlayerRequestHandler<Owner, Request>` 中：

- 继承 `AbsPlayerRequestHandler<Owner, Request>` 即自动成为 `IService`；
- 框架通过反射读取第一个泛型 `Owner` 确定该协议归属哪个邮箱阶段；
- 通过第二个泛型 `Request` 自动获取 `Parser` 并推导 `msgId = MsgId.valueOf("Msg" + descriptor.name)`；
- 在 `Game` 启动的 `onInit()` 阶段，`PlayerRequestRegistry` 会执行**两项强校验**：
  1. **防重复**：同一个 `MsgId` 在整个 Game 只能有一个 Handler；
  2. **防遗漏**：`msgId.proto` 中定义的**每一个奇数请求协议号**都必须存在对应的 Handler，缺一个都会直接阻止节点启动！

---

## 4. 新增一个客户端请求的完整示例

假设我们已经在 `protobuf/client/` 定义了 `MsgDemoActionReq` / `DemoActionReq` 和 `MsgDemoActionResp` / `DemoActionResp`。

### 第 1 步：编写 Handler

放到 `server/game/src/main/kotlin/game/game/modules/<领域>/handler/MsgDemoActionHandler.kt`：

```kotlin
package game.game.modules.demo.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.demo.DemoService
import game.game.modules.player.model.Player
import game.proto.DemoActionReq

/*
 功能：接收客户端 Demo 操作请求，交由 DemoService 校验并处理。
 */
class MsgDemoActionHandler : AbsPlayerRequestHandler<Player, DemoActionReq>() {
    private val demoService: DemoService
        get() = SingletonFactory.getInst(DemoService::class.java)

    override suspend fun handlePlayerRequest(owner: Player, request: DemoActionReq) {
        demoService.handleDemoAction(owner, request)
    }
}
```

> **注意**：
> - `handlePlayerRequest` 已经在目标 `PlayerActor` 的串行邮箱中执行，可以安全读写 `owner.dbPlayer` 和 `owner` 的运行时状态；
> - Handler 必须是无参构造的 `class`（或 `object`），会被 `ServiceLifecycle` 自动扫描注册，**无需手动在任何地方登记清单**。

### 第 2 步：在 `XxxService` 中处理并回包

```kotlin
suspend fun handleDemoAction(player: Player, request: DemoActionReq) {
    // 1. 业务处理（可调用本领域 manager 或远程 Cluster.callCenter）
    val code = demoManager.doAction(player, request)

    // 2. 构造 Resp 并通过 PlayerService 下发（自动推导 MsgId，无需手传）
    val resp = DemoActionResp.newBuilder()
        .setCode(code)
        .build()
    playerService.postToClient(player, resp)
}
```

### 第 3 步：跨节点主动向客户端推送（Push）

当 `Center` 或 `Room` 需要主动给在线玩家发 `XxxPush` 时：
1. 调用 `ProtoHelper.wrap(pushMessage)` 得到 `ClientMsg`（或用 `ClientMsgProtocol.resolveOutboundMsgId(pushMessage)` 获取 `msgId` 和 `pushMessage.toByteString()`）；
2. 通过 `Cluster.postGame(NodeId(targetGameNodeId)) { stub -> stub.pushToPlayer(...) }` 投递到玩家所在 Game 节点；
3. Game 节点在 `PlayerActor` → `SessionActor` 链路将原 `msgId` 与字节体写出至客户端连接，同时自动记录 `[SEND]` 日志。

---

## 5. 常见坑点

1. **新增了 `MsgXxxReq` 但启动 Game 报错 `以下客户端请求缺少 Game Handler`**：  
   这是 `PlayerRequestRegistry` 的防遗漏保护。只要在 `msgId.proto` 中定义了奇数协议号，就必须有对应的 `AbsPlayerRequestHandler` 子类（且位于 `game.game` 扫描包下）。
2. **发下行消息报 `未注册的客户端下行消息`**：  
   检查 `msgId.proto` 中的枚举名是否严格等于 `Msg` + Protobuf 消息名（如 `DemoActionResp` 必须对应 `MsgDemoActionResp`，`DemoUpdatePush` 必须对应 `MsgDemoUpdatePush`）。
3. **心跳或连接 30 秒自动断开**：  
   `GameWsServer` 配置了 `ReadTimeoutHandler(30)` 与 `WriteTimeoutHandler(20)`，客户端须在超时前定期发送 `MsgHeartBeatReq`。
