# 06. 数据存储与发号器（MongoDB、Redis、ID）

本篇涵盖服务端三大数据基础设施的使用方法：
1. **MongoDB**（主持久化库，协程驱动 + 自定义 `bson-kotlinx`）
2. **Redis**（排行榜 ZSet、在线快照、逻辑时间偏移持久化，Lettuce 协程客户端）
3. **分布式 ID 发号器**（`IdService`、`IdGroup`、`PlayerId`、`GuildId`）

---

## 1. MongoDB 持久化框架

源码位于：`server/common/src/main/kotlin/game/common/mongo/`、`game/common/db/` 以及 `server/bson-kotlinx/`。

### 1.1 核心组件

| 类 / 模块 | 说明 |
|---|---|
| `Mongo` | 封装 `mongodb-driver-kotlin-coroutine`（5.5.1）客户端与连接池（默认 `maxSize=100, minSize=5`），自动注册 `InstantCodec` |
| `:bson-kotlinx` | 项目内置定制的 BSON Kotlinx Serialization 编解码模块，除标准类型外还支持 `kotlin.time.Instant`、`kotlinx.datetime.LocalDate/LocalDateTime/LocalTime` 直接映射为 `BsonDateTime`（毫秒精度），默认 `encodeDefaults = true, explicitNulls = false` |
| `DbDocument<Id>` | 所有独立 MongoDB 文档必须实现的接口，强制包含 `override val _id: Id` |
| `DbCollection<Id, Data>` | 泛型协程集合封装，提供类型安全的 CRUD、索引、以及条件原子更新操作 |
| `Db` | 全局集合统一注册入口（如 `Db.dbPlayer`、`Db.dbAccount`、`Db.dbGuild`），在 `CommonStart` 阶段建集合与索引 |
| `GlobalDb` | 读取并缓存全服唯一的分区码 `GlobalDb.code` 与首次开服时间 `GlobalDb.firstOpenAt`（存储在 `DbGlobal` 文档 `_id = 1` 中） |

### 1.2 如何新增一个 MongoDB 集合（2 步）

**第 1 步**：在 `server/common/src/main/kotlin/game/common/db/` 定义文档模型，实现 `DbDocument<Id>` 并加 `@Serializable`：

```kotlin
package game.common.db

import game.common.mongo.DbDocument
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

@Serializable
data class DbDemoRecord(
    override val _id: Long,
    val playerId: Long,
    val score: Int = 0,
    // 重要：kotlin.time.Instant 字段必须加 @Contextual，以便走 BsonDateTime 序列化
    @Contextual val createdAt: Instant,
) : DbDocument<Long>
```

**第 2 步**：在 `game.common.mongo.Db` 中声明集合并在 `Db.start(database)` 中初始化及建索引：

```kotlin
lateinit var dbDemoRecord: DbCollection<Long, DbDemoRecord>
    private set

// 在 Db.start(database) 中：
// 默认集合名为去掉 "Db" 前缀的类名，此处自动映射为 "DemoRecord"
dbDemoRecord = DbCollection.create(database)
dbDemoRecord.createIndex(DbDemoRecord::playerId)
// 如需复合索引：
dbDemoRecord.createIndex(
    Indexes.compoundIndex(Indexes.ascending("playerId"), Indexes.descending("createdAt", "_id"))
)
```

### 1.3 `DbCollection` 常用方法速查

| 分类 | 方法 | 说明 |
|---|---|---|
| **按主键查询** | `findOne(id)` | 返回 `Data?` |
| | `findManyByIds(ids)` | 批量 `_id in ids`（空集合自动短路返回 `emptyList()`） |
| | `findAll()` | 全表扫描（仅限初始化加载小集合，如公会索引/在售拍卖） |
| **条件查询** | `findFirst(filter)` / `findMany(filter)` | 传入 MongoDB `Filters.*` |
| | `findSorted(filter, sort, projection)` / `findSortedLimit(filter, sort, limit)` | 排序与分页限制 |
| | `search(field, value)` / `searchRegex(field, pattern, limit = 20)` | 按字段精确查 / 忽略大小写正则模糊查 |
| **写入与替换** | `insert(data): Boolean` | 插入新文档；**主键冲突（errorCode 11000）返回 `false` 而非抛异常**，常用于唯一名称占位（如 `DbGuildName`） |
| | `replace(data): Boolean` | 按 `_id` 全量替换（`upsert = true`） |
| | `replaceOne(field1, comp1, field2, comp2, data): Boolean` | 带双字段乐观锁条件的全量替换（`upsert = false`） |
| | `updateFieldByIds(ids, field, value): Long` | 批量更新某字段 |
| **删除** | `delete(id): Boolean` / `deleteMany(filter): Long` | 单条或条件批量删除 |
| **原子并发原语** | `setOnce(id, field, value): Boolean` | 仅在文档新建或字段不存在时写入一次（`GlobalDb` 初始化使用） |
| | `inc(id, mapField, key, delta): Long` | 原子递增文档内 Map 的某个计数并返回新值（`IdService` 序列发号使用） |
| | `findOneNullAndUpdate(id, f1, comp1, set1, f2, set2)` | 条件：`_id == id && (f1 == comp1 || f1 == null || f1 不存在)`，原子写入 `f1=set1, f2=set2` 并返回新文档（用于跨 Game 账号原子占位） |
| | `findOneAndUpdate(id, f1, comp1, set1, f2, comp2, set2)` | 双条件原子更新；`set1`/`set2` 为 `null` 时自动执行 `$unset`（用于清理过期占位） |

---

## 2. Redis 缓存框架

源码位于：`server/common/src/main/kotlin/game/common/redis/`。

### 2.1 `RedisKeyEnum`：键名集中管理

**规范**：禁止在业务或 Manager 中硬编码 Redis Key 字符串！所有固定键名和前缀必须统一登记在 `RedisKeyEnum` 中。`RedisManager.init()` 启动时会自动调用 `RedisKeyEnum.checkDuplicateKeys()` 校验重复前缀。

```kotlin
enum class RedisKeyEnum(
    val key: String,
    val expireSeconds: Long = 0L,
) {
    RANK_PLAYER_META_HASH("game:rank:meta"),
    ONLINE_PLAYER_HASH("game:online:players"),
    GAME_TIME_OFFSET("game:time_offset"),
    LOCK("game:lock:", 10L),
    ;

    // 拼接动态后缀，例如 RedisKeyEnum.LOCK.buildKey("time") -> "game:lock:time"
    fun buildKey(vararg parts: String): String { ... }
}
```

### 2.2 `RedisManager` 用法

`RedisManager` 是一个 `IService`，在 `CommonStart` 阶段初始化 Lettuce 7.0 协程连接，对外暴露 `redisCoroutinesCommands: RedisCoroutinesCommands<String, String>`：

```kotlin
class DemoRedisManager : IService {
    private val redisManager: RedisManager
        get() = SingletonFactory.getInst(RedisManager::class.java)

    suspend fun getOnlineGameId(playerId: Long): Int? {
        val raw = redisManager.redisCoroutinesCommands.hget(
            RedisKeyEnum.ONLINE_PLAYER_HASH.key,
            playerId.toString(),
        )
        return raw?.toIntOrNull()
    }

    suspend fun setOnlineGameId(playerId: Long, gameNodeId: Int) {
        redisManager.redisCoroutinesCommands.hset(
            RedisKeyEnum.ONLINE_PLAYER_HASH.key,
            playerId.toString(),
            gameNodeId.toString(),
        )
    }
}
```

> **重要架构约束**：
> 1. **严禁在业务代码中使用 `tryLock` / `unlock`（Redis 分布式锁）**！业务并发控制必须通过 Actor 串行模型解决。`tryLock` 仅限运维时钟偏移（`GameTimeOffsetManager`）等极少数跨节点系统元数据场景。
> 2. **不使用 Redis Lua 脚本**，保持读写逻辑清晰可调试。

---

## 3. 分布式 ID 发号器

源码位于：`server/common/src/main/kotlin/game/common/modules/id/`。

项目同时提供 **数据库原子序列** 和 **纯内存 Snowflake 风格发号器** 两种方案，按业务持久性需求选用：

### 3.1 `IdService`（数据库原子序列 + 分区编码）

`IdService` 是一个 `IService`，通过 `Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, SeqType.Xxx, 1)` 保证跨进程全局严格唯一、重启不重复、删除记录不回收编号：

```kotlin
private val idService: IdService
    get() = SingletonFactory.getInst(IdService::class.java)

val playerId: PlayerId = idService.newPlayerId()    // 带分区码 GlobalDb.code 与机器人号段预留
val guildId: GuildId = idService.newGuildId()       // 带分区码 GlobalDb.code 与机器人号段预留
val roomId: Long = idService.newGomokuRoomId()      // 单调递增 Long
val replayId: Long = idService.newGomokuReplayId()  // 独立序列，清理过期文档不复用
val chatId: Long = idService.newChatId()            // 走内存 IdGroup（高频轻量，无需打 DB）
```

**编码结构参考**：
- **`PlayerId`**：`HEADER(10_123_456_789L) + (area << 28) + ROBOT_MAX(26_000) + seq`，天然规避机器人号段且跨区不冲突。
- **`GuildId`**：`(area << 28) + HEADER(10_987_654_321L) + ROBOT_MAX(8_192) + seq`。

**如何新增一种持久化业务 ID？**
1. 在 `DbGlobal.SeqType` 枚举增加新项（如 `DemoOrder`）；
2. 在 `IdService` 新增方法：`suspend fun newDemoOrderId(): Long = Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.DemoOrder, 1)`。

### 3.2 `IdGroup`（纯内存高频发号器）

用于会话 ID（`GameWsServer`）、聊天消息 ID（`IdService.newChatId()`）等高频、无需 DB 往返的场景：
- 64 位结构：`[10 bit group (0..1023)] | [41 bit 初始毫秒时间戳] | [12 bit 起始序列]`；
- 内部基于 `AtomicLong.incrementAndGet()`，零锁、无时钟回拨阻塞（序列溢出直接进位到时间位）；
- 只要不同节点传入不同的 `group`（如 `Center` 用 `0`，各 `Game` 用 `nodeId.id`），即可保证全集群唯一。
