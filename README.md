# 休闲游戏大厅

这是一个可以在本机启动的多人在线五子棋项目。两名玩家通过浏览器登录同一区服，在大厅匹配后进入 15×15 棋盘对弈。仓库包含 Vue 游戏客户端、Kotlin 多节点服务端、独立的运维前端，以及协议、策划配置和 Docker Compose 部署脚本。

## 本地跑通第一局

以下命令适用于 Windows PowerShell。准备 JDK 21、Node.js（建议 22 LTS）和 npm，并启动支持 Linux 容器的 Docker Compose 环境。仓库已包含 Gradle Wrapper。只有重新导出 Excel 配置时才需要额外安装 .NET 8。

1. **启动服务端。** 在仓库根目录运行以下命令。脚本会用 Gradle 打包服务端，把产物复制到 `deploy/data/gameserver/`，然后启动基础服务和游戏节点。首次运行需要下载依赖和镜像。

   ```powershell
   if (!(Test-Path .\deploy\.env)) { Copy-Item .\deploy\.env.example .\deploy\.env }
   .\deploy\run.bat
   ```

2. **确认集群就绪。** 打开 [Portal 的 Game 地址查询接口](http://127.0.0.1:20000/game)。Game、Center 和 Room 均有健康实例时，默认第一个节点的响应为 `{"ip":"127.0.0.1","port":20100}`。客户端据此连接 `ws://127.0.0.1:20100/ws`。缺少地址时，先检查容器状态与注册日志。

3. **启动游戏客户端。** 在仓库根目录打开另一个终端，执行以下命令，再访问 [游戏大厅入口](http://127.0.0.1:5180)。用两个浏览器窗口、两个不同的调试账号登录，选择「1服」，分别点击「开始快速匹配」。匹配成功后黑方先行。

   ```powershell
   cd .\client
   npm ci
   npm run dev
   ```

4. **按需打开运维台。** 在仓库根目录另开终端，执行以下命令，访问 [运维台](http://127.0.0.1:5174)。它通过 Vite 代理访问 Insight 的 HTTP 接口，可查看节点状态、调整全服逻辑时间和重载配置。

   ```powershell
   cd .\server\insight_web
   npm ci
   npm run dev
   ```

结束联调时，在各前端终端按 `Ctrl+C`，并在仓库根目录运行 `docker compose -f .\deploy\docker-compose.yml down`。数据库的挂载数据保留在本机。当前配置用于本地开发，包含调试登录和能修改全服状态的运维接口，请勿直接暴露到公网。

## 玩法与功能

| 功能 | 当前行为 |
| --- | --- |
| 登录与重连 | 使用调试账号登录并进入 1 服。同账号重复登录会触发互踢。对局中断线不会判负，房间仍在时，以原账号重新进服即可收到完整棋盘快照。 |
| 匹配与对局 | 全局按排队顺序匹配，随机分配黑白。15×15 棋盘无禁手，支持落子、认输、求和与房间聊天，满盘未分胜负则判和。 |
| 对局历史 | 大厅可回放本人最近 72 个游戏逻辑小时内已结束的对局。棋谱从空盘逐步自动播放，可暂停、继续，包含认输和求和过程。GM 快进可测试过期，重置时间不会恢复已过期棋谱。 |
| 豆子与积分 | 默认初始各 1000，大厅「商城」含每日免费 200 豆及 ¥5 / ¥10 / ¥30 三档模拟购买，不扣款。价格、发豆数与每人每日限购在 `excel/Excels/ShopConfig.xlsx` 配置，导出后可用 Insight 热重载。匹配预扣 50 豆，取消退回。开局后双方均消耗入场豆，结算不发豆。胜方加 10 积分，负方扣 10 积分（最低 0 分），和棋积分不变。积分榜和豆子榜独立排名。 |
| 聊天与好友 | 支持世界、房间、公会和好友私聊。可搜索或推荐好友、申请和审批、删除好友，以及单人或批量收送礼物。 |
| 公会 | 支持创建、搜索、申请、审批或自动加入，以及公告、成员职级、会长转让和解散。 |
| 集群运维 | Insight 可查看节点逻辑时钟和 JVM 堆内存、同步时间偏移、触发 Luban 配置热重载。商城限购和好友送礼使用同一逻辑时钟，按上海时区跨日。 |

玩法数值以 [GlobalConfig.xlsx](excel/Excels/GlobalConfig.xlsx) 为准。

## 一次请求怎样穿过集群

客户端向 Portal 请求一次地址，随后直接连接 Game。Portal 对健康的 Game 实例轮询分配，一条 WebSocket 从握手到断开始终属于同一实例。玩家开始匹配时，Game 的 PlayerActor 串行预扣入场费，Center 处理全局排队，Room 保存棋盘。房间的落子结果经各玩家当前连接的 Game 推送。

| 节点 | 默认实例 | 客户端或运维入口 | 内部 gRPC 端口 | 主要职责 |
| --- | ---: | --- | --- | --- |
| Portal | 1 | HTTP 20000 | 21000 | 检查必要节点是否就绪，轮询分配 Game WebSocket 地址。 |
| Game | 2 | WebSocket 20100、20101 | 21200、21201 | 加密握手、会话、账号占位与互踢、玩家档案、豆子和积分、排行榜、上下行路由。 |
| Center | 1 | — | 21300 | 全局匹配队列、房间路由、聊天、好友和公会。 |
| Room | 2 | — | 21400、21401 | 校验落子、判定胜负、处理求和与认输，保存进行中的对局。 |
| Insight | 1 | HTTP 20900 | 21500 | 收集节点状态，广播时间偏移和配置重载请求。 |

- **通信。** 游戏 WebSocket 使用 varint32 分帧和 Protobuf 消息。服务端进程之间通过 `Cluster.call` / `Cluster.post` 发起 gRPC 调用。各领域由 Actor 串行处理状态变更，例如单个玩家的豆子由其 `PlayerActor` 修改。
- **数据归属。** MongoDB 保存账号、玩家与社交关系等持久数据。Redis 保存排行榜、在线快照和逻辑时间偏移。Nacos 用于节点注册与发现。
- **恢复边界。** 棋盘在 Room 内存中，房间路由在 Center 内存中。玩家掉线后可以续局，但重启对应 Room 或 Center 会丢失棋盘或路由。测试断线恢复时请保持服务端运行。

### 从哪里找业务入口

| 请求 | 客户端协议 Handler 所在位置 |
| --- | --- |
| 开始、取消匹配 | [Game 的 match 模块](server/game/src/main/kotlin/game/game/modules/match/handler/) |
| 好友送礼、领礼 | [Game 的 friend 模块](server/game/src/main/kotlin/game/game/modules/friend/handler/)处理玩家豆子，[Center 的 friend 模块](server/center/src/main/kotlin/game/center/modules/friend/)维护好友关系和每日限额 |
| 添加、审批好友 | [Game 的 friend/handler](server/game/src/main/kotlin/game/game/modules/friend/handler/) |
| 创建、加入公会和成员升职 | [Game 的 guild/handler](server/game/src/main/kotlin/game/game/modules/guild/handler/) 下的 `MsgGuildCreateHandler`、`MsgGuildApplyHandler`、`MsgGuildSetRoleHandler` |

客户端协议入口按泛型解码。业务回复只传消息体，例如 `playerService.postToClient(player, rankListResponse)`，公共层按 Protobuf 类型推导消息号。

所有客户端请求在 Game 各领域的 `handler/` 目录注册一次，共用 `PlayerRequestHandler<Owner, Request>`。例如 `MsgGuildCreateHandler → Game.GuildService → Center.GuildCreate RPC → GuildManagerActor`。房间操作同样从 Game 的 room 模块进入。登录后的业务使用运行时 `Player`，其中的 `DbPlayer` 是 MongoDB 主档。心跳和账号登录可在会话阶段执行，获取区服与角色登录由账号 Actor 执行。

## 目录导航

| 路径 | 从这里可以找到什么 |
| --- | --- |
| [client/](client/) | 游戏前端（Vue 3、Vite、TypeScript、Pinia）。`src/components/` 是登录、大厅、房间和社交面板，`src/stores/` 管理游戏状态，`src/net/` 负责连接与编解码。 |
| [server/](server/) | Kotlin 2.3.0、Gradle 9.2.0 多模块工程。`portal/`、`game/`、`center/`、`room/`、`insight/` 对应上表五类节点。 |
| [server/common/](server/common/) | Actor 框架、集群通信、数据库访问、逻辑时钟和配置加载等共享实现，也是服务端编译 Protobuf 的入口。 |
| [server/server/](server/server/) | 聚合打包与统一启动入口 `game.ApplicationKt`，通过 `--kind` 和 `--id` 选择节点角色和实例。 |
| [server/insight_web/](server/insight_web/) | 独立的 Vue 运维前端，有自己的 npm 依赖和开发服务器。 |
| [protobuf/](protobuf/) | `client/` 定义游戏消息、协议号和错误码，`rpc/` 定义节点间 gRPC 与 Actor 内部消息。 |
| [excel/](excel/) | `Excels/` 存放策划表，`Tools/Luban/` 随仓提供导出工具，`luban.conf` 定义前后端导出目标。 |
| [deploy/](deploy/) | Compose 定义、环境变量示例、Redis 配置及一键运行脚本。两个 Vue 前端均在宿主机独立运行。 |

## 修改与验证

| 你要改什么 | 修改后要做什么 |
| --- | --- |
| 客户端协议 | 修改 [protobuf/client/](protobuf/client/) 下的定义和协议号。先在 `client/` 执行 `npm ci`，再从根目录运行 `.\protobuf\导出协议.bat`，将生成的 `client/src/proto/` 与定义一起提交。服务端由 Gradle 编译同一套定义。 |
| 内部 RPC | 修改 [protobuf/rpc/](protobuf/rpc/) 及对应 Kotlin 实现。在 `server/` 下运行 `.\gradlew.bat test` 编译并执行服务端测试。 |
| 玩法数值 | 修改 Excel 源表，从根目录运行 `.\excel\导出配置.bat`，将源表和前后端生成的代码、JSON 一起提交。本地 Compose 集群可重新运行 `.\deploy\run.bat`，把新配置同步到挂载目录。 |
| 游戏或运维界面 | 在对应前端目录运行 `npm run build` 做类型检查和生产构建，再用 `npm run dev` 验证实际页面。 |

提交前请阅读 [AGENTS.md](AGENTS.md) 中的领域分层、Actor 通信、协议号和编码规范。请保留 Gradle Wrapper、npm 锁文件、Luban 工具及配置示例，个人环境变量、依赖缓存、部署数据和日志由 [.gitignore](.gitignore) 排除。

### 开发库与协议版本

此版本使用数值业务 ID 和 MongoDB 原生日期。开发环境请使用新库，并配套部署同一次导出的客户端和服务端协议。旧版字符串 ID 和时间戳字段没有迁移或兼容逻辑。

## 玩家主档存盘

首次建档立即写入 MongoDB。在线变更由 PlayerActor 串行处理，每五分钟检查一次，只写入与上次成功存盘不同的主档。正常下线和优雅停服会强制保存最终状态，再释放账号占位。进程异常终止可能丢失上次成功存盘之后的变更。离线结算和好友、公会关系仍按各自流程持久化。
