# 07. 分层配置与策划配置表（Luban）

服务端的配置分为两类：
1. **基础设施配置（YAML）**：Nacos、MongoDB、Redis、网络与端口基准（`ConfigLoader`）；
2. **策划业务配置表（Excel → Luban JSON）**：全局常量、商城、任务、活动、各玩法场次参数（`ConfigService` + `IConfigModule`），支持全服在线热重载与失败自动回滚。

---

## 1. 基础设施配置：`ConfigLoader`

源码位于：`server/common/src/main/kotlin/game/common/config/`，默认配置文件内置在 `server/common/src/main/resources/conf/`（`nacos.yml`、`net.yml`、`mongo.yml`、`redis.yml`）。

### 1.1 加载优先级（从高到低）

`ConfigLoader.load<T>(name)` 按以下分层策略解析配置：

```text
1. 环境变量覆盖（最高优先级，通过各 Config 的 withEnvOverrides() / resolveXxx() 生效）
2. Nacos 远程配置（dataId = "<name>.yml"，group = nacos.group）
3. 进程外部目录文件：../conf/<name>.yml  ──►  conf/<name>.yml
4. Jar 包内 classpath 兜底：conf/<name>.yml
```

> 注：
> - `nacos.yml` 自身因为要在连接 Nacos 前读取，使用的是 `ConfigLoader.loadLocal<NacosConfig>("nacos").withEnvOverrides()`；
> - 若 Nacos 上尚无远程配置，`ConfigLoader.load` 会在回退本地配置的同时尝试把本地内容发布为 `<name>_default.yml` 方便运维参考。

### 1.2 常用环境变量一览

| 配置文件 | 数据类 | 支持覆盖的环境变量 |
|---|---|---|
| `nacos.yml` | `NacosConfig` | `NACOS_HOST`、`NACOS_PORT`、`NACOS_NAMESPACE`、`NACOS_GROUP`、`NACOS_USERNAME`、`NACOS_PASSWORD` |
| `net.yml` | `NetConfig` | `RPC_CONFIG_PRIVATE_IP`、`RPC_CONFIG_PUBLIC_IP`、`RPC_CONFIG_PORT_OFFSET` |
| `mongo.yml` | `MongoConfig` | `MONGO_URI`、`MONGO_DATABASE` |
| `redis.yml` | `RedisConfig` | `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD`、`REDIS_DATABASE` |

### 1.3 `NetConfig` 端口计算方法

业务或启动类不要硬编码端口号，统一通过 `CommonStart.netConfig` 计算：

- `netConfig.rpcPort(kind, nodeId)` → `baseRpcPort + id - 1`
- `netConfig.listenWsPort(nodeId)` → `gameWsBasePort + id - 1`（容器内实际监听）
- `netConfig.publicWsPort(kind, nodeId)` → `gameWsBasePort + portOffset + id - 1`（注册到 Nacos 给客户端直连）
- `netConfig.listenHttpPort(kind, nodeId)` / `netConfig.publicHttpPort(kind, nodeId)`

---

## 2. 策划配置表（Luban）框架

源码位于：`server/common/src/main/kotlin/game/common/modules/config/`，Luban 导出的 Java 实体类位于 `server/common/src/main/java/game/common/xls/`，默认 JSON 位于 `server/common/src/main/resources/config/json/`。

### 2.1 核心组件

| 组件 | 职责 |
|---|---|
| `ConfigService` | 公共配置领域唯一入口（`EServiceOrder.CONFIG_SERVICE` 最先初始化），提供 `load()` 与 `reload()` |
| `ConfigManager` | 负责读取整套 `Tables`、按序调用每个 `IConfigModule.loadConfig(tables)`，并用 `Mutex` 保护热重载并发与失败回滚 |
| `IConfigModule` | 各业务领域配置模块的统一契约：`fun loadConfig(tables: Tables)` |
| `@ConfigModule(order: Int)` | 可选注解，存在模块间依赖时指定加载顺序（数值越小越先加载；未标注默认 `Int.MAX_VALUE`，同级按全限定类名排序） |
| `ModuleConfigRegistry` | 扫描 `game.common` 包下所有 `IConfigModule` 实现（支持 Kotlin `object` 或无参 `class`） |
| `GlobalConfigModule` | 全局竖表模块（`@ConfigModule(order = 0)`），直接暴露 `GlobalConfigModule.global: GlobalConfig` |

### 2.2 JSON 文件读取路径（支持外部热更）

`ConfigManager.readTable(name)` 读取 `config/json/<name>.json` 的顺序：
1. 外部目录 `../config/json/<name>.json`
2. 当前目录 `config/json/<name>.json`
3. Jar 包内 classpath `config/json/<name>.json`

因此线上/容器内只需替换挂载目录的 `config/json/*.json` 文件，再通过 Insight 运维页点击热重载，即可让全集群不重启生效！

### 2.3 如何新增一个策划配置模块（标准 3 步）

#### 第 1 步：配表并导出
1. 在 `excel/Excels/` 中新增或修改 `.xlsx`（如 `DemoConfig.xlsx`），并在 `__tables__.xlsx` 中登记；
2. 双击/运行 `excel/导出配置.bat`，将自动生成：
   - Java 类到 `server/common/src/main/java/game/common/xls/`
   - JSON 数据到 `server/common/src/main/resources/config/json/`（及客户端目录）。

#### 第 2 步：在 `common` 中编写 `XxxConfigModule`

**必须放在 `game.common` 包下**（推荐 `game.common.modules.<领域>.config.XxxConfigModule`），因为 `ModuleConfigRegistry` 扫描范围是 `PackageConstant.COMMON_SERVICES`：

```kotlin
package game.common.modules.demo.config

import game.common.modules.config.annotation.ConfigModule
import game.common.modules.config.model.IConfigModule
import game.common.xls.DemoConfig
import game.common.xls.Tables

// 若依赖 GlobalConfigModule，可不加注解或设置 order > 0
@ConfigModule(order = 10)
object DemoConfigModule : IConfigModule {
    // 1. 用 @Volatile 持有不可变快照引用，保证热重载时多线程读安全
    @Volatile
    var id2ConfigMap: Map<Int, DemoConfig> = emptyMap()
        private set

    override fun loadConfig(tables: Tables) {
        // 2. 先在临时集合中构造并完成全部业务合法性校验（不要边遍历边改原字段！）
        val tmpMap = linkedMapOf<Int, DemoConfig>()
        for (row in tables.tbDemoConfig.dataList) {
            require(row.id > 0 && row.rewardBeans >= 0) {
                "DemoConfig 配置非法: id=${row.id}"
            }
            require(tmpMap.put(row.id, row) == null) {
                "DemoConfig 主键重复: id=${row.id}"
            }
        }
        // 3. 全部校验通过后，最后一次性原子替换引用
        id2ConfigMap = tmpMap
    }
}
```

#### 第 3 步：在业务中读取配置

```kotlin
// 读取全局竖表（GlobalConfig.xlsx）
val initialBeans = GlobalConfigModule.global.initBeans

// 读取领域配置模块（热重载后自动拿到最新不可变快照）
val cfg = DemoConfigModule.id2ConfigMap[demoId]
```

---

## 3. 热重载与自动回滚机制（必知）

当运维端调用 Insight 的配置重载接口时，Insight 通过 `Cluster.callAllDaemon` 向全集群所有节点（`portal` / `game` / `center` / `room` / `insight`）并发下发 `DaemonReloadConfigAsk`，各节点在 `DaemonRpcImpl.reloadConfig` 中执行 `configService.reload()`：

1. **原子解析**：先在 `Dispatchers.IO` 上解析整套新 `Tables`。若 JSON 语法损坏或缺文件，直接抛错，**尚未触动任何业务模块**。
2. **逐模块刷新 + 失败回滚**：依次调用每个 `IConfigModule.loadConfig(newTables)`。若第 k 个模块校验失败抛出异常，`ConfigManager` 会立即用上一套有效 `lubanTables` 把前 k-1 个已更新的模块恢复原状，再将错误信息返回给 Insight。
3. **写 `loadConfig` 的黄金法则**：
   - **一定要“先构造并校验临时变量，最后一行才赋值 `@Volatile` 属性”**；
   - **不要暴露可变集合（`MutableMap` / `MutableList`）给外部修改**；
   - 保证 `loadConfig` 幂等且无外部副作用（不要在 `loadConfig` 里写 DB 或发 RPC），这样失败回滚才能 100% 干净。
