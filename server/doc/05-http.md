# 05. HTTP 服务框架（Ktor）

Portal（入口服）与 Insight（运维服）对外提供 JSON HTTP API，均基于 `server/common` 中封装的类型化 Ktor HTTP 框架，**无需手写路由表、CORS 头、JSON 解析与访问日志**。

源码位于：`server/common/src/main/kotlin/game/common/http/`。

---

## 1. 核心组件

| 类 / 注解 | 职责说明 |
|---|---|
| `KtorHttpServer` | 基于 Ktor Netty 引擎的统一监听器。自动安装 `Resources`、`ContentNegotiation(Json)`，并从 `SingletonFactory.getInstances(IResourceHandler::class.java)` 收集本节点所有 Controller 交给 `HttpHandlerRegistry.install(...)` |
| `@HttpEndpoint(method: HttpVerb)` | 标记在 Controller 类上，声明 HTTP 方法（支持 `HttpVerb.GET` / `HttpVerb.POST`） |
| `IResourceHandler<Path, Req, Rep>` | Controller 契约（继承自 `IService`）：<br>- `Path`：带 `@Serializable` + Ktor `@Resource("/...")` 的路径/查询参数类型<br>- `Req`：POST 请求体类型（GET 或无 Body 时写 `Unit`）<br>- `Rep`：响应体类型（带 `@Serializable`） |
| `HttpHandlerRegistry` | 统一路由注册器，负责契约校验、去重、自动挂载 `OPTIONS` 预检、CORS 响应头、JSON 编解码、设置 `CallOriginContext` 以及记录 `[HTTP]` / `[HTTP-ERR]` 日志 |

### 1.1 框架自动提供的能力

1. **启动期强校验**：
   - 缺少 `@HttpEndpoint` 注解 → 启动报错；
   - `GET` 接口声明了非 `Unit` 的请求体 `Req` → 启动报错；
   - 两个 Controller 声明了相同的 `(HttpVerb, path)` → 启动报 `HTTP 路由重复`。
2. **统一 JSON 序列化配置**（`HttpHandlerRegistry.httpJson`）：
   - `encodeDefaults = true`（默认值也会序列化输出）
   - `ignoreUnknownKeys = true`（兼容前端多余字段）
   - `explicitNulls = false`（忽略 `null` 字段）
3. **自动 CORS 与禁缓存**：
   - 为每个注册的路径自动生成 `OPTIONS` 路由（返回 `204 No Content`）；
   - 自动附加 `Access-Control-Allow-Origin: *`、`Access-Control-Allow-Methods`、`Access-Control-Allow-Headers: Content-Type, Authorization` 和 `Cache-Control: no-store`。
4. **自动链路来源与访问日志**：
   - 执行 `handlerCall` 时自动包裹 `withContext(CallOriginContext(CallOrigin.formatComponent(controllerSimpleName)))`，因此 Controller 内发起的 `Cluster.call*` 日志会清晰显示来源为 `insight1.UpdateGameTimeController`；
   - 自动打印 `[HTTP] METHOD /path status=200 cost=3ms req=... resp=...`（异常时打印 `[HTTP-ERR]`，长报文超过 4096 字符自动截断）。

---

## 2. 完整使用示例

> **放置位置规范**：每个 HTTP 接口独立一个文件，放在所属领域的 `modules/<领域>/controller/XxxController.kt`，请求/响应 DTO 放在 `modules/<领域>/model/`。Controller 只做薄转发，业务全部交由所属 `XxxService`。

### 2.1 新增一个 GET 接口（无请求体）

参考 `server/portal/src/main/kotlin/game/portal/modules/game/controller/GameAddressController.kt`：

```kotlin
package game.portal.modules.game.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.service.SingletonFactory
import game.portal.modules.game.GameRouteService
import game.portal.modules.game.model.GameAddressResponse
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：检查集群就绪状态，轮询选出供客户端直连的 Game 地址。
 */
@HttpEndpoint(HttpVerb.GET)
object GameAddressController : IResourceHandler<GameAddressController.Path, Unit, GameAddressResponse> {
    private val gameRouteService: GameRouteService
        get() = SingletonFactory.getInst(GameRouteService::class.java)

    @Serializable
    @Resource("/game")
    class Path

    override suspend fun handlerCall(ctx: RoutingContext, path: Path, req: Unit): GameAddressResponse {
        return gameRouteService.selectGameAddress()
    }
}
```

#### 如果 GET 需要路径参数或 Query 参数？

直接在 `Path` 类上声明属性即可，Ktor `Resources` 插件会自动绑定：

```kotlin
@Serializable
@Resource("/api/players/{playerId}")
data class Path(
    val playerId: Long,          // 路径参数：{playerId}
    val includeOffline: Boolean = false, // Query 参数：?includeOffline=true
)
```

### 2.2 新增一个 POST 接口（带 JSON 请求体）

参考 `server/insight/src/main/kotlin/game/insight/modules/gameTime/controller/UpdateGameTimeController.kt`：

```kotlin
package game.insight.modules.gameTime.controller

import game.common.http.HttpEndpoint
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.common.modules.gameTime.model.UpdateGameTimeResponse
import game.common.service.SingletonFactory
import game.insight.modules.gameTime.InsightTimeService
import game.insight.modules.gameTime.model.UpdateGameTimeRequest
import io.ktor.resources.Resource
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable

/*
 功能：处理逻辑时间调整并返回同步结果。
 */
@HttpEndpoint(HttpVerb.POST)
object UpdateGameTimeController : IResourceHandler<UpdateGameTimeController.Path, UpdateGameTimeRequest, UpdateGameTimeResponse> {
    private val insightTimeService: InsightTimeService
        get() = SingletonFactory.getInst(InsightTimeService::class.java)

    @Serializable
    @Resource("/api/game-time/update")
    class Path

    override suspend fun handlerCall(ctx: RoutingContext, path: Path, req: UpdateGameTimeRequest): UpdateGameTimeResponse {
        return insightTimeService.updateGameTime(req)
    }
}
```

---

## 3. 在节点启动类挂载 HTTP 服务

参考 `PortalStart.kt` / `InsightStart.kt`：

```kotlin
// 1. 按 NodeKind 与 NodeId 计算监听端口（portal: 20000+, insight: 20900+）
val listenPort = CommonStart.netConfig.listenHttpPort(NodeKind.portal, nodeId)

// 2. 启动 KtorHttpServer（自动安装本节点已扫描到的全部 IResourceHandler）
val server = KtorHttpServer(listenPort)
server.start()

// 3. 停服时优雅关闭
server.stop()
```

---

## 4. 常见注意事项

- **自定义 HTTP 状态码**：默认返回 `200 OK`；若某接口需要自定义状态码，可在 `handlerCall` 中通过 `ctx.call.response.status(HttpStatusCode.ServiceUnavailable)` 设置，再正常返回响应对象。
- **所有 `Path`、`Req`、`Rep` 必须标注 `@Serializable`**（`Unit` 除外），否则 `kotlinx.serialization` 无法编解码。
- **不要直接调用 `ctx.call.respond(...)`**：统一由 `HttpHandlerRegistry` 拿到 `handlerCall` 的返回值后做日志打印并调用 `call.respond(...)`，避免二次响应异常。
