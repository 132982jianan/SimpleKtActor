<div align="center">

# SimpleKtActor · 松间游艺大厅

**基于 Kotlin 协程组合式 Actor 模型的分布式多玩法实时棋牌游戏全栈开源项目**

[![Kotlin](https://img.shields.io/badge/Kotlin-2.3.0-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![JDK](https://img.shields.io/badge/JDK-21-ED8B00?logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Gradle](https://img.shields.io/badge/Gradle-9.2.0-02303A?logo=gradle&logoColor=white)](https://gradle.org/)
[![Netty](https://img.shields.io/badge/Netty-4.1-009639)](https://netty.io/)
[![gRPC](https://img.shields.io/badge/gRPC%20%2B%20Protobuf-4.33-4285F4)](https://grpc.io/)
[![Vue 3](https://img.shields.io/badge/Vue-3%20%2B%20TypeScript-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![Docker Compose](https://img.shields.io/badge/Docker%20Compose-One--Click-2496ED?logo=docker&logoColor=white)](https://docs.docker.com/compose/)

一款可直接在本机一键拉起 **14 容器微服务集群** 的生产级游戏服务端架构实战项目。<br/>
完整涵盖 **经典五子棋**、**三人欢乐斗地主**、**四人 3D 经典大众麻将**、**四人多人在线捕鱼（+10 人观战）**、**5v5 英雄峡谷（3D 写实 MOBA · 20Hz 确定性帧同步）**、**球球大作战（30~50 人实时 AOI 吞噬混战）** 与 **王国远征 SLG（600×600 分块自由行军 · 实时战斗 · 停起服无损恢复 · 永久迁服与跨服 KvK）** 七大实时玩法，以及 **全大厅统一道具背包、双层邮件系统、拍卖行、活动中心、任务系统、商城、双维度排行榜、公会、好友、多频道聊天、72 小时复盘、分布式逻辑时钟运维台与独立加密压测机器人 CLI** 等商业化全栈系统。

</div>

> [!IMPORTANT]
> ### 🔥 欢迎加入技术交流 QQ 群
>
> [![点击一键加入 QQ 交流群](https://img.shields.io/badge/%E7%82%B9%E5%87%BB%E4%B8%80%E9%94%AE%E5%8A%A0%E5%85%A5%20QQ%20%E4%BA%A4%E6%B5%81%E7%BE%A4-1134247984-FF5722?style=for-the-badge&logo=qq&logoColor=white&labelColor=12B7F5)](https://qm.qq.com/q/JaZyZ28ywW)
> &nbsp;
> ![作者 QQ](https://img.shields.io/badge/%E4%BD%9C%E8%80%85%20QQ-1072772483-24292F?style=for-the-badge&logo=qq&logoColor=white&labelColor=EB1923)
>
> - **官方 QQ 交流群**：**[👉 点击这里一键加入「SimpleKtActor分布式游戏服务器」（群号：`1134247984`）](https://qm.qq.com/q/JaZyZ28ywW)**
> - **作者 QQ**：**`1072772483`**（欢迎交流游戏服务端架构、Actor 模型设计与本地部署问题）

<div align="center">
  <img src="imgs/02_lobby_wide.png" alt="松间游艺七大玩法大厅全景" width="96%" />
  <br/>
  <sub>松间游艺多玩法全景大厅：一屏直达经典五子棋 / 欢乐斗地主 / 经典大众麻将 / 深海多人捕鱼 / 5v5 英雄峡谷 / 球球大作战 / 王国远征 SLG 七大玩法，底部集成 11 大商业化与社交系统（含邮箱红点与统一道具背包）</sub>
</div>

---

## 目录

- [核心技术亮点](#核心技术亮点)
- [项目目录总览](#项目目录总览)
- [全栈技术选型一览](#全栈技术选型一览)
- [服务端集群运行效果](#服务端集群运行效果)
- [客户端全功能实机展示](#客户端全功能实机展示)
  - [1. 登录选服、多玩法大厅与个人战绩](#1-登录选服多玩法大厅与个人战绩)
  - [2. 经典五子棋与 72 小时棋谱回放](#2-经典五子棋与-72-小时棋谱回放)
  - [3. 三人欢乐斗地主](#3-三人欢乐斗地主)
  - [4. 四人经典大众麻将（3D 国风牌桌）](#4-四人经典大众麻将3d-国风牌桌)
  - [5. 多人在线深海捕鱼（Canvas 2D 60fps 实时同步）](#5-多人在线深海捕鱼canvas-2d-60fps-实时同步)
  - [6. 5v5 英雄峡谷（3D 写实 MOBA · 20Hz 确定性帧同步）](#6-5v5-英雄峡谷3d-写实-moba--20hz-确定性帧同步)
  - [7. 球球大作战、统一道具背包与双层邮件系统](#7-球球大作战统一道具背包与双层邮件系统)
  - [8. 王国远征 SLG（2.5D 万国觉醒风内城与 600×600 大地图实时战斗）](#8-王国远征-slg25d-万国觉醒风内城与-600600-大地图实时战斗)
  - [9. 经济与商业化系统（拍卖行 · 商城 · 活动 · 任务 · 排行榜）](#9-经济与商业化系统拍卖行--商城--活动--任务--排行榜)
  - [10. 社交系统全家桶（公会 · 好友 · 多频道聊天室）](#10-社交系统全家桶公会--好友--多频道聊天室)
- [系统架构与六类节点设计](#系统架构与六类节点设计)
- [5 分钟本地跑通全集群](#5-分钟本地跑通全集群)
- [独立加密 WebSocket 压测机器人 CLI](#独立加密-websocket-压测机器人-cli)
- [二次开发与修改指南](#二次开发与修改指南)

---

## 核心技术亮点

- **纯 Kotlin 协程组合式 Actor 并发架构与三文件 `actor/` 包规范**：玩家资产、匹配队列、房间牌局、好友关系、公会审批、双层邮件、拍卖撮合全部基于 Actor 邮箱串行仲裁（每个 Actor 统一归口于 `modules/<领域>/actor/` 下的 `XxxActor.kt` / `XxxActorId.kt` / `XxxActorState.kt`），**业务层零 Redis 分布式锁**，彻底消除并发超卖、重复领奖、重复入会与负豆扣款等竞态问题。
- **六类节点微服务集群与端口自增**：`Portal`、`Game (×N)`、`Center`、`Room (×N)`、`SLG (×N，一服一图 + 跨服 KvK 战场图)`、`Insight` 单一代码仓聚合打包，通过 `--kind`、`--id` 与 `--map-id` 启动并自动递增对外/内部 RPC 端口，依托 **Nacos 3.1** 实现服务发现与水平扩展。
- **全链路 Protobuf + 显式 gRPC 通信**：客户端基于 Netty WebSocket（varint32 分帧 + **RSA 密钥交换 + 128-bit AES 全帧加密** + Protobuf）；服务端进程间通过 `Cluster.call / post` 封装 gRPC 连接池，Actor 邮箱原生支持 Protobuf 零 Bean 转换透传。
- **七玩法平行可扩展服务端（覆盖回合、实时、帧同步、AOI 混战与大地图 SLG）**：`Room` 节点承载五子棋、三人斗地主、四人经典大众麻将、**20Hz 实时多人捕鱼**、**20Hz 确定性帧同步 5v5 MOBA** 与 **20Hz 动态 AOI 球球大作战**；独立 `SLG` 节点通过 **36 个 100×100 `SlgRegionActor` + 单写者 `SlgWorldCoordActor`（不可变只读投影）+ 三段式 A* 寻路 + 1Hz 三层技能实时战斗引擎** 承载 600×600 自由行军大地图，并内置 **停服五步优雅刷盘与起服时间补偿无损恢复**、**多服（S1/S2/S3）隔离永久迁服** 与 **跨服 KvK 失落王国战场**。
- **统一道具背包与双层邮件系统**：全大厅资产统一收口至 `DbPlayer.items`（`itemId = 1` 为欢乐豆、`itemId = 2` 为捕鱼子弹、`10001+` 为宝箱/弹药包/开局加成券/徽章）；邮件采用 `MailManagerActor` + `MailActor(playerId)` 双层 Actor 架构，支持全服邮件 Pull-on-Open 增量派生、位掩码状态、满 100 封安全淘汰、两阶段无锁幂等附件领奖及 Insight GM 发信接口。
- **数据驱动的策划表与热重载**：内置自包含 **Luban 4.11** 导出管线（无需外部绝对路径），配置玩法场次、道具背包、邮件模板、商城货架、日常/周常任务、三层活动体系与排行榜规则，支持通过 `Insight` 运维台一键全集群热重载。
- **分布式逻辑时钟（`GameClock`）与独立压测 CLI**：全服统一逻辑时钟并持久化至 Redis，支持运维台一键快进时间测试跨日/跨周逻辑与邮件/棋谱过期；附带不打入生产部署包的 `server/robot` 独立加密 WebSocket 压测工具，一键发起百人级并发登录、领邮件与球球实时 AOI 压测。

---

## 项目目录总览

### 顶层目录功能说明

| 目录 | 定位 | 核心功能与包含内容 |
| --- | --- | --- |
| **`client/`** | 游戏客户端 | 基于 **Vue 3 + Vite + TypeScript + Pinia** 构建的「松间游艺大厅」浏览器前端（独立本地运行，不打入 Docker）。包含七大玩法 UI（含 **Three.js 3D 英雄峡谷** / 3D 麻将 / Canvas 2D 60fps 深海捕鱼与**球球大作战**、**2.5D 万国觉醒风 SLG 内城与无闪烁 60fps 自由行军大地图**渲染）、统一**道具背包与邮箱**弹窗、Portal 寻址与 WebSocket + RSA/AES 加密网络层、Pinia 分领域状态管理，以及静态导出的 Protobuf 协议（`src/proto/`）与前端配置表（`src/config/`）。 |
| **`deploy/`** | 容器编排与一键部署 | 基于 **Docker Compose** 与华为云 SWR 公共加速镜像的一键集群部署目录（无需自建业务镜像）。包含 **14 容器**集群编排文件 `docker-compose.yml`（含 `slg1~slg4`）、环境变量模板 `.env.example`、Redis 配置 `etc/redis/redis.conf`、运行期数据挂载目录 `data/`，以及按依赖有序启停集群的 `start.bat` 与 `stop.bat`。 |
| **`excel/`** | Luban 策划配置表与导出工具 | 游戏数值与系统规则的单一配置源，仓库自包含 **Luban 4.11（.NET 8）** 导出工具（`Tools/Luban/`），无外部路径依赖。`Excels/` 下包含竖表常量表 `GlobalConfig.xlsx` 及斗地主/麻将/捕鱼/MOBA/球球场次、**9 张 SLG 建筑/科技/兵种/统帅/技能/Buff/地貌/KvK 配置表**、统一道具表 `ItemConfig.xlsx`、邮件模板 `MailTemplateConfig.xlsx`、商城、任务、活动、排行榜等 30+ 张业务表；运行 `导出配置.bat` 可一键同步生成服务端与前端的 JSON 数据及强类型代码。 |
| **`imgs/`** | 项目展示图片资源 | 存放 `README.md` 引用的高清实机展示截图，包含 Docker 服务端集群运行总览（`server.png`）以及客户端七玩法大厅、全玩法核心实战、SLG 2.5D 内城/大地图/战斗/统帅/迁服/KvK、复盘、经济商业化与社交系统全套界面图。 |
| **`protobuf/`** | 全链路通信协议定义 | 统一管理前后端及微服务内部协议源文件：`client/` 存放客户端 ↔ 服务端 23 个业务 `.proto`（遵循 `Req` 奇数、`Resp/Push` 偶数，七大玩法对应 `gomoku` / `ddz` / `mj` / `fish` / `moba` / `ball` / `slg_city` / `slg_map` / `slg_cross` 及 `mail` / `item`）；`rpc/` 存放服务端跨进程 gRPC 与 Actor 内部通信 11 个 `.proto`（遵循 `Ask / Answer` 命名）。运行 `导出协议.bat` 可静态生成客户端 `game_proto.{js,d.ts}`，服务端由 Gradle 插件自动编译。 |
| **`server/`** | 分布式服务端、运维后台与压测 CLI | 基于 **Kotlin 2.3.0 + Gradle 9.2.0 + JDK 21** 的多模块后端主工程，聚合打包为统一发行包后按 `--kind` / `--id` 启动六类微服务节点（`portal` / `game` / `center` / `room` / `slg` / `insight`）。同时包含公共框架与 Actor 引擎（`common/`、`bson-kotlinx/`）、统一启动入口（`server/`）、独立的 Vue 3 分布式运维前端（`insight_web/`）、独立加密 WebSocket 压测 CLI（`robot/`，不打入生产部署包）、Gradle 构建约定（`buildSrc/`）及 7 份玩法架构设计文档（`biz/01_~07_`）。 |

### 详细目录树

```text
SimpleKtActor/
├── client/                 # Vue 3 + Vite + TypeScript + Pinia 游戏客户端
│   └── src/
│       ├── components/     # 大厅、五子棋(gomoku/)、斗地主(ddz/)、3D麻将(mj/)、多人捕鱼(fish/)、5v5英雄峡谷(moba/)、球球大作战(ball/)、王国远征SLG(slg/)、邮箱、背包、拍卖行、活动、任务、社交面板
│       ├── moba/           # 5v5 英雄峡谷纯整数确定性逻辑核(sim/)与 Three.js 写实 3D 峡谷渲染引擎(render/)
│       ├── slg/            # 王国远征 SLG 2.5D 等距无闪烁大地图渲染器（60fps 行军插值、3D 菲涅尔护盾、方向尖箭头、战略沙盘）
│       ├── net/            # WebSocket 客户端、RSA/AES 加解密、Protobuf 编解码与 Portal 寻址
│       ├── stores/         # Pinia 状态管理（game / ddz / mj / fish / moba / ball / slg / mail / item / replayHistory）
│       ├── utils/          # 斗地主/麻将规则、捕鱼路径与 Canvas 2D 60fps 渲染引擎（含 ballCanvasRenderer.ts）
│       ├── proto/          # 由 protobuf/ 静态导出的 Protobuf TypeScript/JS 协议代码
│       └── config/         # 由 excel/ 导出的前端 Luban 配置表 JSON 与 TypeScript 代码
├── deploy/                 # Docker Compose 14 容器集群编排与一键部署
│   ├── docker-compose.yml  # nacos / mongodb / redis / portal / game1-2 / center / room1-2 / slg1-4 / insight 编排
│   ├── start.bat           # 一键打包服务端、同步产物与配置并按依赖顺序拉起全集群
│   ├── stop.bat            # 按服务依赖逆序优雅停服（确保 SLG/Game/Center 刷盘完成后再停中间件）
│   ├── .env.example        # 环境变量与端口偏移模板
│   ├── etc/redis/          # Redis 配置文件（redis.conf）
│   └── data/               # 挂载的服务端发行目录（gameserver/）与中间件持久化数据
├── excel/                  # Luban 4.11 策划配置表与导出工具链
│   ├── Excels/             # GlobalConfig.xlsx、元数据表与 17+ 张玩法/商业化业务配置表
│   ├── Defines/            # Luban 内置扩展类型定义
│   ├── Tools/Luban/        # 随仓自包含的 Luban 导出工具
│   ├── luban.conf          # 服务端 / 客户端导出目标配置
│   └── 导出配置.bat         # 一键导出前后端 JSON 数据与强类型代码
├── imgs/                   # README 展示用集群运行总览与客户端全功能高清截图
├── protobuf/               # 全链路 Protobuf 协议定义与导出脚本
│   ├── client/             # 客户端 <-> 服务端业务协议（msgId.proto + 各系统协议）
│   ├── rpc/                # 服务端跨进程 gRPC 与 Actor 内部通信协议（Ask / Answer）
│   └── 导出协议.bat         # 基于 pbjs/pbts 静态导出前端协议至 client/src/proto/
├── server/                 # Kotlin 2.3.0 + Gradle 9.2.0 多模块服务端与运维后台
│   ├── common/             # Actor 框架、Cluster(call/post)、GameClock、Mongo/Redis、Luban 配置模块、Protobuf/gRPC 生成代码
│   ├── bson-kotlinx/       # MongoDB kotlinx.serialization BSON 序列化适配模块
│   ├── portal/             # Portal 入口服（轮询分配健康 Game 节点）
│   ├── game/               # Game 逻辑服（会话、账号、玩家、统一背包、SLG内城与三维属性、邮件领奖、任务、活动、商城、排行与七玩法接入）
│   ├── center/             # Center 中心服（多玩法匹配队列、纯内存房间路由、捕鱼房池、双层邮件、聊天、好友、公会、拍卖行）
│   ├── room/               # Room 对局/场景服（五子棋 / 斗地主 / 经典麻将 / 20Hz 捕鱼 / 5v5 MOBA / 20Hz AOI 球球大作战）
│   ├── slg/                # SLG 大地图独立进程（一服一图 + 跨服 KvK 战场图：36 分块 RegionActor、单写 WorldCoordActor、3 层实时战斗与停起服恢复）
│   ├── insight/            # Insight 运维服（分布式调时、节点巡检、全服配置热重载、GM 邮件与 SLG/KvK 运维 HTTP API）
│   ├── server/             # 聚合打包与统一启动入口（game.ApplicationKt）
│   ├── robot/              # 独立加密 WebSocket 压测机器人 CLI（不打入生产部署包）
│   ├── insight_web/        # 独立的 Vue 3 集群运维前端
│   ├── biz/                # 七大玩法架构设计文档（01_五子棋 ~ 07_SLG大地图行军实时战斗与跨服迁服）
│   └── buildSrc/           # Gradle 公共构建约定插件
├── AGENTS.md               # 完整项目架构设计、协议约定与编码规范文档
└── README.md               # 项目说明文档
```

---

## 全栈技术选型一览

### 后端技术栈（服务端集群）

| 分类 | 技术 / 组件 | 版本 | 用途与工程实践 |
| --- | --- | :---: | --- |
| **语言与运行时** | Kotlin / JDK | `2.3.0` / `21` | 全服务端采用 Kotlin 编写，运行于 `eclipse-temurin:21-jdk-jammy` |
| **并发与 Actor 模型** | `kotlinx-coroutines` + 自研组合式 Actor | `1.10.2` | 玩家、房间、匹配、好友、公会、拍卖均由 Actor 邮箱串行仲裁，业务层零 Redis 分布式锁 |
| **构建与聚合打包** | Gradle + Version Catalog + `kotlinx-cli` | `9.2.0` / `0.3.6` | 多模块统一管理（`common` / `portal` / `game` / `center` / `room` / `insight`），单包 `server.jar` 按 `--kind` / `--id` 启动 |
| **依赖注入与扫描** | Reflections + `SingletonFactory` | `0.10.2` | 启动时自动扫描 `IService` / `IActorHandler` / `AbsPlayerRequestHandler` 注册，按逆序优雅停服 |
| **客户端长连接网关** | Netty（WebSocket + RSA/AES） | `4.1.112.Final` | `/ws` 接入、varint32 分帧、RSA 密钥交换 + 128-bit AES 全帧加密 + `ClientMsg` 编解码 |
| **HTTP 服务框架** | Ktor Server / Client（Netty 引擎） | `3.3.3` | 支撑 `Portal` 选服入口与 `Insight` 运维 API，采用 `@Resource` 强类型路由与 `ContentNegotiation` |
| **跨进程 RPC** | gRPC + `grpc-kotlin` | `1.68.1` / `1.4.1` | 基于 `Cluster.call / post` 封装连接池与 `DaemonRpc` 广播，启用 `HealthStatus` 与反射服务 |
| **通信协议** | Protocol Buffers（`protoc` / Kotlin DSL） | `4.33.0` | 客户端协议与服务端内部 gRPC / Actor 邮箱全链路直传 Protobuf，零 Bean 转换开销 |
| **序列化与时间** | `kotlinx-serialization` / `kaml` / Gson / `kotlinx-datetime` | `1.9.0` / `0.61.0` / `2.11.0` / `0.7.1` | JSON & YAML 配置解析、Luban 策划表加载、上海时区逻辑时钟与跨日/跨周计算 |
| **缓存、日志与测试** | Caffeine / SLF4J / Log4j2 / `kotlin-logging` / JUnit 5 | `3.2.2` / `2.0.16` / `2.24.1` / `7.0.3` | 高性能本地缓存、结构化 JSON 日志、协议完整性与核心玩法/Actor 单测 |

### 前端技术栈（游戏客户端 & 运维后台）

| 分类 | 技术 / 组件 | 版本 | 用途与工程实践 |
| --- | --- | :---: | --- |
| **核心框架与语言** | Vue 3（Composition API）+ TypeScript | `3.5.13` / `5.7.3` | 游戏客户端（`client/`）与分布式运维前端（`server/insight_web/`）双独立工程，`vue-tsc` 严格类型检查 |
| **构建工具** | Vite | `6.0.11` | 极速本地开发热更新与生产打包 |
| **状态管理** | Pinia | `3.0.1` | 按领域拆分大厅、五子棋、斗地主、麻将、捕鱼、MOBA、球球、邮件、道具背包与 72 小时复盘 Store |
| **3D / 2D 游戏渲染** | Three.js / HTML5 Canvas 2D | `0.187.0` / 原生 | **Three.js** 构建 **5v5 英雄峡谷写实 3D 峡谷（10 定制英雄 / 40 技能特效 / 战争迷雾 / 全屏 3D 回放）** 与 3D 国风麻将牌桌；**Canvas 2D（60fps HiDPI）** 驱动多人在线深海捕鱼与**球球大作战动态 AOI 吞噬战场** |
| **协议与加密通信** | `protobufjs` + `protobufjs-cli` + `node-forge` | `7.4.0` / `1.1.3` / `1.3.1` | `pbjs` / `pbts` 静态导出 ES6 协议模块与 `.d.ts`（零运行时解析 `.proto`）；`node-forge` 实现 RSA 握手与 AES-128 加解密 |

### 策划配表与协议工具链

| 分类 | 工具 / 方案 | 说明 |
| --- | --- | --- |
| **Luban 策划配置表** | **Luban 4.11**（`.NET 8`，仓库自包含 `excel/Tools/Luban/`） | 支持竖表常量表 `GlobalConfig.xlsx` 与 17+ 张业务表（斗地主/麻将/捕鱼多档场次、15 种鱼类/炮台/弹药商店、商城货架、日常/周常任务与活跃度、三层活动体系、排行榜）；运行 `excel/导出配置.bat` 一键同步导出服务端 `java-json` + JSON 与前端 `typescript-json` + JSON，支持 `Insight` 一键全服热重载 |
| **Protobuf 自动化导出** | Gradle `protobuf-gradle-plugin 0.9.5` + `protobuf/导出协议.bat` | 服务端构建自动编译 `protobuf/client` 与 `protobuf/rpc` 并生成 Descriptor Set 做启动校验；前端脚本一键输出 `client/src/proto/game_proto.{js,d.ts}` |

### 中间件、数据存储与容器化部署

| 分类 | 技术 / 组件 | 版本 | 用途与工程实践 |
| --- | --- | :---: | --- |
| **服务注册与发现** | Nacos（Server + `nacos-client` `pure`） | `3.1.0` | 六类节点 `NodeKind + NodeId` 自动注册发现与健康剔除；支持内置 YAML + 环境变量 + Nacos 配置优先覆盖 |
| **文档数据库** | MongoDB + `mongodb-driver-kotlin-coroutine` + `:bson-kotlinx` | `5.0.14` / `5.5.1` | 账号原子占位、玩家主档存盘、72 小时棋谱归档，以及好友、公会、拍卖行数据持久化 |
| **内存缓存与榜单** | Redis + Lettuce（协程客户端）+ Commons Pool2 | `7.0.15` / `6.4.0` | 积分榜 / 豆子榜 ZSet 保序排名、在线快照与分布式逻辑时钟偏移持久化；统一由 `RedisKeyEnum` 管理，无 Lua 脚本 |
| **容器编排与部署** | Docker Compose + 华为云 SWR 公共加速镜像 | Compose v2 | 不自建业务镜像，通过 `deploy/start.bat` / `deploy/stop.bat` 按依赖顺序打包、启停并挂载至 `eclipse-temurin:21-jdk-jammy`，一键管理 14 容器完整微服务集群 |

---

## 服务端集群运行效果

一条命令（`.\deploy\start.bat`）即可通过 Docker Compose 在本机按依赖顺序拉起 **14 个容器**（`nacos`、`mongodb`、`redis`、`portal`、`game1`、`game2`、`center`、`room1`、`room2`、`slg1`、`slg2`、`slg3`、`slg4`、`insight`），无需自建业务镜像，挂载构建产物即刻启动：

<div align="center">
  <img src="imgs/server.png" alt="Docker Compose 服务端集群运行总览" width="96%" />
  <br/>
  <sub>Docker 微服务集群稳定运行总览（双 Game + 双 Room + 4×SLG + Portal + Center + Insight + Nacos + MongoDB + Redis）</sub>
</div>

---

## 客户端全功能实机展示

### 1. 登录选服、多玩法大厅与个人战绩

- **登录与账号互踢**：客户端向 Portal 轮询获取健康 Game 节点并建立 RSA/AES 加密 WebSocket；同账号重复登录通过 MongoDB 原子占位触发跨服互踢，保障全局单会话一致。
- **多玩法游艺大厅**：国风松间美学 UI，一屏直达经典五子棋、欢乐斗地主、经典大众麻将、深海多人捕鱼、**5v5 英雄峡谷（3D 写实 MOBA）**、**球球大作战** 与 **王国远征 SLG** 七大玩法，跨玩法匹配/进房由服务端无锁互斥保护；顶部展示通用积分与豆子，底部集成 11 大系统入口与红点提示。
- **五玩法独立战绩档案**：点击左上角头像可查看玩家 ID、所属公会以及五子棋胜负平、斗地主地主/农民胜率与春天/最高倍数、麻将自摸/接炮/最高番数、捕鱼子弹库存/Boss 击杀与赢豆以及 5v5 英雄峡谷人机/排位胜负、总击杀/推塔/MVP 等独立数据统计。

<table>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/01_login.png" alt="登录界面" /><br/>
      <b>登录与连接设置</b><br/>
      <sub>支持 Portal 地址配置、调试账号登录、选服与跨服互踢</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/03_profile.png" alt="玩家个人资料与三玩法战绩" /><br/>
      <b>三玩法独立战绩资料卡</b><br/>
      <sub>按玩法独立聚合战绩（五子棋 / 斗地主 / 经典麻将）</sub>
    </td>
  </tr>
</table>

---

### 2. 经典五子棋与 72 小时棋谱回放

- **15×15 无禁手木盘对弈**：全局 FIFO 匹配，随机分配黑白、黑先手，支持落子高亮、求和、认输与房间内实时聊天；任意一方（甚至双方）掉线绝不判负、绝不毁房，重连自动下发全量棋盘快照续弈。
- **终局棋谱与自动播放复盘**：每一步有效落子、求和、认输均按逻辑时钟归档至 MongoDB，支持在大厅「对局历史」中回看最近 **72 个游戏逻辑小时** 内的全部对局，支持逐步自动播放、暂停与重新播放。

<table>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/04_gomoku_playing.png" alt="经典五子棋实局对战" /><br/>
      <b>经典五子棋 15×15 实时对弈</b><br/>
      <sub>支持在线状态同步、房间实时聊天、求和/认输与断线续盘</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/05_gomoku_replay.png" alt="五子棋终局棋谱回放" /><br/>
      <b>72 小时终局棋谱回放播放器</b><br/>
      <sub>支持五子棋 / 斗地主 / 麻将多玩法历史复盘，还原每步落子与终局裁决</sub>
    </td>
  </tr>
</table>

---

### 3. 三人欢乐斗地主

- **多档底分场次**：由 `DdzTierConfig.xlsx` 驱动新手场 / 进阶场 / 大师场多档底分、入场豆门槛与封顶倍数，余额不足一键引导商城或任务补豆。
- **经典叫分与完整牌型**：随机首叫（不叫 / 1 分 / 2 分 / 3 分，流局自动重发），完整实现 **14 种标准牌型**（单张、对子、三带、顺子、连对、飞机、四带二、炸弹、王炸）与上下文歧义解析及一键智能「提示」。
- **防透视与无锁守恒结算**：服务端按玩家视角私发手牌快照；支持物理倒计时防竞态自动托管，炸弹/王炸/春天/反春翻倍，终局采用两阶段无锁豆子守恒结算（先扣输家防负豆，再按实扣总额精准分给赢家）并生成三家明牌复盘。

<div align="center">
  <img src="imgs/08_ddz_playing.png" alt="欢乐斗地主三人实战牌桌" width="90%" />
  <br/>
  <sub>欢乐斗地主 3 人实战牌桌：底牌公示、地主/农民身份标识、实时倍率、倒计时、智能提示与出牌交互</sub>
</div>

<br/>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/06_ddz_tiers.png" alt="欢乐斗地主选择场次" /><br/>
      <b>多档场次选择弹窗</b><br/>
      <sub>Luban 配置表驱动底分、入场门槛与封顶倍率</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/07_ddz_bidding.png" alt="欢乐斗地主叫分阶段" /><br/>
      <b>三人经典叫分抢地主</b><br/>
      <sub>支持不叫 / 1 分 / 2 分 / 3 分，叫 3 分直定地主</sub>
    </td>
  </tr>
</table>

---

### 4. 四人经典大众麻将（3D 国风牌桌）

- **3D 质感国风牌桌**：红木桌框 + 碧玉绒布牌面 + 立体 3D 麻将牌与中央风位罗盘，实时高亮当前出牌方、最后打出的牌与剩余牌山张数。
- **完整国粹规则与 21 种翻倍番型**：136 张无花牌随机定庄，支持 **吃、碰、直杠、补杠、暗杠、自摸、点炮、抢杠胡、一炮多响**；支持标准胡、七对、豪华七对、十三幺及 21 种翻倍番型自动多拆解取最优解。
- **零多余等待并发响应窗 & 分级托管**：多玩家同时具备吃/碰/杠/胡响应权时，服务端实时按优先级提前裁决；支持过水不胡锁定、合法无作弊听牌余张提示、防透视私有快照、一炮多响破产按比例守恒分摊以及四家明牌逐步复盘。

<div align="center">
  <img src="imgs/10_mj_playing.png" alt="经典大众麻将3D国风牌桌" width="90%" />
  <br/>
  <sub>四人经典大众麻将 3D 牌桌实战：红木立体牌桌、中央风向罗盘、牌河记录、手牌选中高亮与快捷出牌</sub>
</div>

<br/>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/11_mj_action.png" alt="麻将吃碰杠胡实时响应弹窗" /><br/>
      <b>吃 / 碰 / 杠 / 胡实时响应窗口</b><br/>
      <sub>并发响应优先级仲裁，响应超时仅自动「过」不强制切托管</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/09_mj_tiers.png" alt="经典大众麻将场次选择" /><br/>
      <b>麻将多档底分场次</b><br/>
      <sub>多场次独立匹配队列与封顶番倍配置，支持热重载</sub>
    </td>
  </tr>
</table>

---

### 5. 多人在线深海捕鱼（Canvas 2D 60fps 实时同步）

- **三档场次与开放进出动态房池**：`FishTierConfig.xlsx` 驱动 **浅海初级场（1x~2x）/ 珊瑚中级场（2x~5x）/ 深渊高级场（5x~10x）**；单房固定 **4 个炮台座位 + 最多 10 人观战**，支持「快速进场」或「选房间」进房先观战、随时点击空位入座/换座/离座观战；具备 **30 秒断线重连保护**、**120 秒挂机自动起立** 与 **60 秒空房自动回收**。
- **纯服务端权威 20Hz 引擎 & 双时钟零漂移同步**：`FishSceneActor` 以 20Hz（50ms）防积压 Tick 驱动 4 类确定性参数化路径（直线 / 三次贝塞尔 / 正弦波 / 圆弧）、子弹碰壁最多 5 次反弹与线段-圆防穿鱼碰撞；冰冻期间仅暂停 `motionTimeMs` 运动时间轴，解冻零跳变恢复；客户端 Canvas 2D 以 60fps HiDPI 渲染，服务端按 Game 节点聚合 `BatchPushClientMsg` 降低 7~14 倍跨服 RPC 扇出。
- **12 种卡通鱼 + 3 种特技鱼 + 定时鱼潮**：含浅青小鱼、小丑鱼、石甲龟鱼、魔鬼鱼、银刃剑鱼、黄金巨鲨、紫晶章鱼王、深海蓝鲸 Boss，以及 **闪电电鳗（连锁电击）**、**冰冻水母（全场定身 5 秒）**、**爆裂河豚（范围爆破）** 与每 150 秒触发的 3 套鱼潮编队；普通鱼「尾刀独得」，巨型/Boss 鱼采用 **40% 尾刀奖励 + 60% 伤害占比无损整数分红**。
- **无锁弹药托管（Seat-Escrow）经济闭环**：玩家用大厅豆子在弹药商店购弹，入座时由 `PlayerActor` 原子托管子弹至房间实现 O(1) 零 RPC 开火，在座买弹直充炮台弹夹（失败自动退回主档），每 2 秒批量回写豆子并同步豆子榜（不增减竞技积分）与捕鱼日常/周常任务，离座/超时/停服全额退还剩余子弹并推送本场战报。

<div align="center">
  <img src="imgs/24_fish_playing.png" alt="多人在线深海捕鱼实时联机实战画面" width="90%" />
  <br/>
  <sub>多人在线深海捕鱼 Canvas 2D 60fps 实战：3 人同屏联机开火、4 方位炮台与换座 HUD、实时血条、自动连发、碰壁弹道与捕获飘字</sub>
</div>

<br/>

<table>
  <tr>
    <td width="33.3%" align="center">
      <img src="imgs/23_fish_tiers.png" alt="深海捕鱼场次与房间列表" /><br/>
      <b>三档场次与房间列表</b><br/>
      <sub>支持快速进场、展开查看活跃房间座位数与观战人数及快捷补弹</sub>
    </td>
    <td width="33.3%" align="center">
      <img src="imgs/25_fish_shop.png" alt="捕鱼弹药商店" /><br/>
      <b>房内弹药商店（直充弹夹）</b><br/>
      <sub>大厅豆子随时购入多档子弹包，在座期间无感直充炮台弹夹</sub>
    </td>
    <td width="33.3%" align="center">
      <img src="imgs/26_fish_guide.png" alt="深海鱼种图鉴与规则" /><br/>
      <b>15 种鱼种图鉴与分红说明</b><br/>
      <sub>清晰展示全部生态鱼、Boss 分红机制与闪电/冰冻/爆裂特技规则</sub>
    </td>
  </tr>
</table>

---

### 6. 5v5 英雄峡谷（3D 写实 MOBA · 20Hz 确定性帧同步）

- **三种开黑模式**：支持 **快速人机实战**（单人秒开 1 真人 + 9 智能 AI，简单/普通/困难 3 档难度，每日 3 次胜局赢豆）、**好友自定义约战房**（10 席备战厅自由选边/换位/邀在线好友/空位自动补 AI）以及 **5v5 真人公共排位匹配**（预扣 50 豆，胜方 +90 豆 & +15 积分，MVP 额外 +5 分，45 秒超时自动补 AI 防久等）。
- **20Hz 确定性帧同步（Lockstep）+ 纯整数逻辑核**：`Room` 节点的 `MobaRoomActor` 每 50ms 广播全员帧指令；客户端内置纯整数定点数确定性引擎（零浮点/零平台随机差异）驱动 Three.js 60fps 写实 3D 峡谷插值渲染；内置 **多端共识裁决 + 定期 `StateHash` 状态哈希一致性校验**，断线 5 秒由同源确定性五路 AI 自动托管，重连高速分页追帧无缝续战。
- **10 位高辨识度 3D 英雄 × 40 个原版机制技能**：涵盖上/野/中/射/辅五路（如 **诺克战斧** 1~5 层流血与满层血怒真伤断头台/无情铁手扇形拽人/Q 外圈回血、**德玛剑卫** 沉默加速/审判旋风、**影刃刺客** 瞬步穿墙/2.5s 死亡印记二段引爆、**盲僧武者** 天音波飞踢/猛龙摆尾保龄球击飞、**烈焰萝莉** 4 层嗜火眩晕/提伯斯火焰巨熊、**寒冰游侠** 穿透小兵的全图魔法水晶箭等），并配备完整 **三路带腿迈步小兵与血条、18 座防御塔警戒圈与水晶枢纽、红蓝 Buff/元素小龙/纳什男爵、草丛战争迷雾、12 件限购装备商店、3D 环形回城光柱、阵亡灰屏倒计时与死亡承伤明细**。
- **全屏 72 小时 3D 战局回放**：终局稀疏帧流 GZIP 归档至 MongoDB 保存 72 个逻辑小时，大厅「对局历史」一键拉起全屏 3D 复盘，支持 `0.5x ~ 4x` 倍速、进度条快照秒跳、上帝/蓝/红三视角迷雾切换及点击 3D 英雄持续跟拍。

<div align="center">
  <img src="imgs/28_moba_darius_q.png" alt="5v5英雄峡谷诺手Q大杀四方实战画面" width="92%" />
  <br/>
  <sub>5v5 英雄峡谷 3D 写实实战（诺克战斧 · 诺手）：中路河道桥头施放 Q「大杀四方」猩红斧圈、飘字伤害、防御塔警戒圈、战争迷雾、双频道聊天与实时小地图</sub>
</div>

<br/>

<table>
  <tr>
    <td width="33.3%" align="center">
      <img src="imgs/27_moba_hero_select.png" alt="5v5英雄峡谷选人界面" /><br/>
      <b>10 英雄盲选与技能预览</b><br/>
      <sub>分路筛选、完整 QWER 技能数值说明、召唤师技能互换与队内聊天</sub>
    </td>
    <td width="33.3%" align="center">
      <img src="imgs/29_moba_lane_minions.png" alt="诺手与蓝方三路兵线推进" /><br/>
      <b>中路推线与 3D 骨骼小兵</b><br/>
      <sub>诺手巨斧模型与自身普攻圈、迈步小兵与滚轮炮车血条、三路写实地形</sub>
    </td>
    <td width="33.3%" align="center">
      <img src="imgs/30_moba_nexus_fight.png" alt="高地大水晶攻防团战" /><br/>
      <b>高地门牙与大水晶团战</b><br/>
      <sub>实时伤害飘字、全服击杀播报、残塔基座、出装系统与完整推塔拆水晶流程</sub>
    </td>
  </tr>
</table>

---

### 7. 球球大作战、统一道具背包与双层邮件系统

- **球球大作战（第 6 玩法 · 20Hz 权威物理 + 10Hz 动态 AOI 同步）**：
  - **三档场次与极速匹配**：`BallTierConfig.xlsx` 驱动 **新手乱斗场**（免费畅玩、每日 5 次领奖、不动积分）、**进阶赏金场**（入场 50 豆）与 **大师赏金场**（入场 200 豆）；4 秒短倒计时自动补齐 30~50 人房内 AI 即刻开战，支持开局消耗背包中的「球球开局质量券」获得首命 +40 质量（60 质量起跑）优势。
  - **动态空间网格 AOI + 完整吞噬机制**：`Room.BallRoomActor` 以 200×200 空间桶网格精确计算多球分身并集视野，10Hz 差量推送 `enter / update / leave`；完整实现非线性质量降速、`Space` 分身弹射（最多 16 分身、15s 后吸引自动合体）、`W` 吐孢子（连续喂食 7 颗孢子分裂绿色荆棘刺球）、大球撞刺炸裂、1.25× 质量吞噬判定、全灭 3 秒无敌护盾安全复活与 4 分片错峰 AI；前端 `BallRoomView.vue` 支持 **鼠标指针指向 + 键盘方向键（`↑↓←→`）** 双控、60fps 外推平滑插值、动态相机缩放、实时 Top 10 榜、缩略小地图与房内聊天。
  - **离线托管与邮件兜底**：局中离线自动切换保命 AI 托管，重连秒回全量 AOI 快照；若终局时玩家离线，排名豆子与宝箱掉落自动通过系统邮件补发；Room 停服自动全额退还赏金场门票豆。
- **全大厅统一道具背包（`ItemBagPanel.vue`）**：
  - 彻底移除零散货币字段，由 `DbPlayer.items: Map<Int, Long>` 统一承载全部资产：`itemId = 1` 为 **欢乐豆**、`itemId = 2` 为 **捕鱼子弹**、`10001~10004` 为豆子袋与木/银/金宝箱、`20001~20002` 为捕鱼弹药箱、`30001` 为球球开局质量加成券、`40001` 为纪念徽章。
  - 大厅底部点击 **「背包」** 可按分类筛选并一键使用宝箱、弹药包与加成券；商城同步支持直接购买道具入包，各玩法产出统一走道具接口发放。
- **双层邮件系统（`MailManagerActor` + `MailActor(playerId)`）**：
  - 全服邮件（`DbGlobalMail`）采用写扩散-读拉取（Pull-on-Open）按玩家游标增量派生至个人信箱（`DbMail`），10 分钟空闲自动钝化释放内存；支持位掩码状态（已读 / 已领 / 锁定 / 标星 / 仅展示）、满 100 封安全淘汰（绝不淘汰未领附件与锁定邮件）、30 天过期自动清理与两阶段无锁幂等附件领奖（附件统一采用 `(itemId, count)`）。
  - 新创角自动发放「欢迎邮件」（附赠豆子小袋 ×2 + 球球开局质量券 ×2）；Insight 运维服提供 `POST /api/mail/send-player`、`POST /api/mail/send-global`、`GET /api/mail/global`、`DELETE /api/mail/global/{id}` 四个 GM 邮件 HTTP 接口。

<div align="center">
  <img src="imgs/32_ball_playing.png" alt="球球大作战 60fps 实时 AOI 混战画面" width="92%" />
  <br/>
  <sub>球球大作战 Canvas 2D 60fps 实战：100/200 双层动态 AOI 网格、绿色荆棘刺球、多边形彩豆、实时 Top 10 质量榜、左下角缩略小地图与 Space 分身 / W 吐孢子操作</sub>
</div>

<br/>

<table>
  <tr>
    <td width="33.3%" align="center">
      <img src="imgs/31_ball_tiers.png" alt="球球大作战三档场次选择" /><br/>
      <b>三档场次与开局质量券</b><br/>
      <sub>新手乱斗 / 进阶赏金 / 大师赏金，实时排队与在玩人数、一键勾选首命 +40 质量加成</sub>
    </td>
    <td width="33.3%" align="center">
      <img src="imgs/33_mail_panel.png" alt="双层邮件系统大厅邮箱" /><br/>
      <b>双层邮件系统（大厅邮箱）</b><br/>
      <sub>支持收藏、锁定免疫淘汰、一键领奖入包与一键删已读，新创角自动发放启航礼包</sub>
    </td>
    <td width="33.3%" align="center">
      <img src="imgs/34_item_bag.png" alt="全大厅统一道具背包" /><br/>
      <b>全大厅统一道具背包</b><br/>
      <sub>欢乐豆、捕鱼子弹、各类宝箱与球球质量券统一入包管理，支持分类筛选与一键使用</sub>
    </td>
  </tr>
</table>

---

### 8. 王国远征 SLG（2.5D 万国觉醒风内城与 600×600 大地图实时战斗）

- **第六类独立进程 `NodeKind.slg`（默认 4 节点：S1 / S2 / S3 本服 + `mapId=10001` 跨服 KvK 战场）**：启动时自动幂等初始化 3 个常规王国（`DbSector`，MongoDB 唯一索引 + Redis 互斥防并发）；每账号最多 1 角色，首登选服绑定 `DbAccount.sectorId`，支持无断线热切永久迁服与全服隔离的世界聊天/公会/排行榜。
- **600×600 分块空间并发 + 单写者 Actor 仲裁**：整图切分为 **6×6 = 36 个 100×100 `SlgRegionActor`**（独立占格矩阵、5×5=25 个 20×20 AOI 桶网格、+10 格滞后防抖与 DDA 穿格行军线同步），跨分块移动采用单向异步 `SlgTroopHandoverAsk`（`handoverSeq` 单调防重）；全局协调层采用 **`SlgWorldCoordActor` 单写仲裁 + 不可变快照 `ConcurrentHashMap` 无锁只读投影**，兼顾零并发竞态与 O(1) 高频路由。
- **三段式 A* 寻路 + 60fps 丝滑行军 + 兵种射程停靠与三层实时战斗**：
  - 确定性 `SlgTerrainMap` 生成双环蜿蜒河流、石桥、山脉与森林；`SlgAStarPathfinder` 执行 Bresenham LOS → 8 向 A* → String-Pulling；前端结合服务端时钟偏移与折线弧长外推实现 **60fps 丝滑行军插值** 与流动方向尖箭头（`>>>>` / `<<<<`）。
  - 部队按自身物理半径与攻击射程停靠开打（近战步/骑停在 `1.8~3.0` 格外缘、远程弓兵 `4.2` 格、法师 `4.7` 格远程施法），彻底告别重合穿模；`SlgBattleActor` 双频驱动 500ms 空间拉扯追击 + 1000ms 四阶段战斗结算（DOT/HOT → 6 类技能触发时机 → 9 种原子效果与 4 种 Buff 叠层 → +15% 兵种克制、多队夹击与 PVE 零阵亡/PVP 三段战损），战毕归档结构化战报至邮箱。
- **停服五步保护与起服无损时间补偿恢复（`SlgShutdownRecoveryManager`）**：停服依次拒绝新派兵 → 解散待发集结 → 活跃战斗无损休战回写残兵 → 36 个 Region 停拍同步全量落库 → Nacos 注销；重启按停服时长精确补偿在途行军插值与跨分块重算、目标消失安全返城、离线采矿补算与满载返城、到期返城直接入账（含离线直写 `DbPlayer` 绝不丢兵丢资源）及 `kill -9` 崩溃残战自愈返城。
- **万国觉醒风 2.5D 全套美术与交互**：AI 生成并去背 14 座 2.5D 内城建筑、4 大兵种行军编队（步/骑/弓/法）、野怪营地、暗焰龙巢、失落王座、森林/山脉集群；大地图支持无极缩放（平滑过渡战略沙盘零闪烁）、6 层 **3D 立体菲涅尔和平护盾穹顶**、蓝金光泽圆钮 HUD、独立 **统帅殿堂单体养成** 与 **预设编队** 界面，且支持在统一道具背包中直接开启 8h/24h 和平护盾与使用体力药水。

<div align="center">
  <img src="imgs/37_slg_world_march.png" alt="王国远征 SLG 600x600 大地图、3D 菲涅尔护盾与 60fps 自由行军" width="94%" />
  <br/>
  <sub>王国远征 SLG 2.5D 大地图实战：3D 立体菲涅尔能量护盾完整包裹主城、60fps 丝滑步兵团沿绿色流动方向箭头（&lt;&lt;&lt;&lt;）奔赴丰饶农田、无闪烁暖橄榄草坪与万国觉醒风蓝金圆钮 HUD</sub>
</div>

<br/>

<div align="center">
  <img src="imgs/36_slg_city.png" alt="王国远征 SLG 2.5D 万国觉醒风日光内城" width="94%" />
  <br/>
  <sub>2.5D 日光内城全景：初始全开 14 座独立 2.5D 建筑（市政厅城堡、兵营、皇家学院、奥术法师塔、圣光医院、战争大厅、联盟大使馆与四类资源田），支持漂浮气泡一键收获与滚轮无极缩放</sub>
</div>

<br/>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/38_slg_battle.png" alt="SLG 大地图实时远程射程战斗" /><br/>
      <b>大地图 1Hz 实时战斗与兵种射程停靠</b><br/>
      <sub>法术团精准停在 4.7 格射程外远程施法打击荒野蛮族，实时展示弹道、血条怒气与飘字伤害（绝不穿模重合）</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/39_slg_commander.png" alt="统帅殿堂单体养成界面" /><br/>
      <b>统帅殿堂（单体养成）与独立预设编队</b><br/>
      <sub>左侧统帅名册切换、右侧聚焦单体星级/经验/带兵上限/主被动技能养成，并拆分专用「编队」配置界面</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/40_slg_migrate.png" alt="王国永久迁服零断线热切" /><br/>
      <b>多服隔离与零断线永久迁服</b><br/>
      <sub>S1 / S2 / S3 独立王国世界，四项前置条件原子预检、实时冷却倒计时与在线热切主城/榜单/聊天归属</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/41_slg_kvk.png" alt="跨服 KvK 失落王国战场" /><br/>
      <b>跨服 KvK 失落王国战场</b><br/>
      <sub>五阶段赛季状态机、三域王国阵营积分榜，传送进入跨服战场时原服主城自动开启保护虚影</sub>
    </td>
  </tr>
</table>

---

### 9. 经济与商业化系统（拍卖行 · 商城 · 活动 · 任务 · 排行榜）

- **松间拍卖行**：玩家可将富余积分自由上架为商品（1:1 兑豆无手续费），支持按时间/价格排序浏览市场、管理个人挂单、随时下架退分及查询历史成交记录；全流程经 Center `AuctionActor` 与 Game `PlayerActor` 无锁串行协调，保障跨玩家资产守恒。
- **活动中心**：采用三层 Luban 配置表（时间控制策略 × 页签聚合 × 模板实例）+ 多态活动存档架构，支持创角偏移、固定日期、开服偏移、常驻 4 种时间策略与互斥组；已落地「新人七日棋礼」逐日解锁签到与 3/5/7 天累签里程碑宝箱，依托心跳分钟级检测实现无定时器自动启停与推送。
- **日常 & 周常任务系统**：采用双枚举事件驱动（计数型增量累加 + 状态型实时重算），自动接取并跨五子棋/斗地主/麻将/捕鱼/社交/拍卖联动统计，按上海逻辑时钟零点自动刷新，支持一键领取当前页签所有已完成任务与活跃度宝箱。
- **棋亭商城 & 双维度排行榜**：商城由 `ShopConfig.xlsx` 配置每日免费领豆与多档模拟购买限购并支持热重载；排行榜基于 Redis ZSet 独立维护 **积分榜** 与 **豆子榜**，同分按首次达成先后保序。

<table>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/16_auction_market.png" alt="松间拍卖行市场" /><br/>
      <b>松间拍卖行 · 拍卖市场</b><br/>
      <sub>自由排序筛选、多档视觉勋章展示与一键购买</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/17_auction_mine.png" alt="松间拍卖行我的上架" /><br/>
      <b>松间拍卖行 · 我的上架</b><br/>
      <sub>快捷档位/滑块自由定价，预扣积分、未售可随时下架退分</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/15_activity.png" alt="活动中心新人七日棋礼" /><br/>
      <b>活动中心 · 新人七日棋礼</b><br/>
      <sub>三层 Luban 配置驱动，支持逐日签到与累签里程碑宝箱</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/12_shop.png" alt="棋亭商城" /><br/>
      <b>棋亭商城</b><br/>
      <sub>每日免费 200 豆 + 多档模拟购买，按上海逻辑时钟零点重置限购</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/13_tasks_daily.png" alt="大厅日常任务与活跃度" /><br/>
      <b>日常任务与日活跃度宝箱</b><br/>
      <sub>多玩法对局自动推进进度，支持「一键领取」任务与活跃度档位</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/14_tasks_weekly.png" alt="大厅周常任务" /><br/>
      <b>周常任务与周活跃度进度</b><br/>
      <sub>每周一上海零点自动重置，跨玩法与社交行为联动</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="imgs/18_rank_score.png" alt="实时积分排行榜" /><br/>
      <b>积分排行榜（Redis ZSet）</b><br/>
      <sub>实时全服积分排名，同分按首次达成先后精准保序</sub>
    </td>
    <td width="50%" align="center">
      <img src="imgs/19_rank_beans.png" alt="实时豆子排行榜" /><br/>
      <b>豆子排行榜（Redis ZSet）</b><br/>
      <sub>与积分榜独立维护，打开面板按需实时拉取</sub>
    </td>
  </tr>
</table>

---

### 10. 社交系统全家桶（公会 · 好友 · 多频道聊天室）

- **公会系统（双层 Actor 无环架构）**：由 `GuildManagerActor` + `GuildActor` 协同，通过 `CommitJoin` 单协程原子裁决消除并发多入会竞态；支持创建公会、列表/搜索、自动加入开关、入会审批、公告编辑、副会长职级管理、会长转让、踢人与解散。
- **好友与送礼系统**：由 `FriendManagerActor` + 玩家独立 `FriendActor` 串行维护，支持精准搜索、推荐好友、申请审批、在线状态展示、单人/一键送礼与领礼（离线礼物跨日逐份保留，每日额度按逻辑时钟 0 点刷新）。
- **四频道实时聊天**：支持 **世界频道**（全服广播）、**公会频道**（公会成员推送）、**好友私聊**（校验好友关系与会话列表）以及对局内 **房间频道**。

<table>
  <tr>
    <td width="33.3%" align="center">
      <img src="imgs/20_guild.png" alt="公会系统" /><br/>
      <b>公会管理（松间弈社）</b><br/>
      <sub>创建、公告、成员职级、审批与直达公会聊天</sub>
    </td>
    <td width="33.3%" align="center">
      <img src="imgs/21_friend.png" alt="好友系统" /><br/>
      <b>好友与每日送礼</b><br/>
      <sub>精准搜索、推荐好友、申请审批与一键领送豆子</sub>
    </td>
    <td width="33.3%" align="center">
      <img src="imgs/22_chat.png" alt="多频道聊天室" /><br/>
      <b>多频道实时聊天室</b><br/>
      <sub>支持世界、公会、好友私聊与房间内四频道互通</sub>
    </td>
  </tr>
</table>

---

## 系统架构与六类节点设计

### 分布式拓扑与请求链路

```mermaid
flowchart LR
    Client["Vue 3 游戏客户端<br/>(WebSocket + RSA/AES + Protobuf)"]
    OpsWeb["Vue 3 运维前端<br/>(insight_web)"]

    Portal["Portal 节点<br/>(Ktor HTTP 20000)"]
    Game["Game 节点 ×N<br/>(Netty WS 20100+ / gRPC 21200+)<br/>SessionActor / AccountActor / PlayerActor"]
    Center["Center 节点<br/>(gRPC 21300)<br/>Match / RoomMgr / SlgMapRoute / SlgKvk / Mail / Chat / Friend / Guild / Auction"]
    Room["Room 节点 ×N<br/>(gRPC 21400+)<br/>Gomoku / Ddz / Mj / FishScene / MobaRoom / BallRoom Actor"]
    Slg["SLG 大地图节点 ×N<br/>(gRPC 21600+, S1~S3 + KvK 10001)<br/>SlgWorldCoordActor + 36×SlgRegionActor + SlgBattleActor + SlgRallyActor"]
    Insight["Insight 运维节点<br/>(Ktor HTTP 20900 / gRPC 21500)"]

    Infra[("Nacos 3.1 服务发现<br/>MongoDB 5.0 持久化<br/>Redis 7.0 排行榜/时钟/快照")]

    Client -- "1. HTTP GET /game 轮询选服" --> Portal
    Client -- "2. 加密 WebSocket 长连接" --> Game
    Game <-- "Cluster.call / post (gRPC)" --> Center
    Game <-- "Cluster.call / post (gRPC)" --> Room
    Game <-- "大地图/行军/迁服/KvK (gRPC)" --> Slg
    Center <-- "房间创建与路由调度 (gRPC)" --> Room
    Center <-- "SLG 地图路由与赛程清场 (gRPC)" --> Slg
    OpsWeb -- "HTTP API" --> Insight
    Insight -- "DaemonRpc 广播<br/>调时 / 巡检 / 热重载" --> Game
    Insight -- "DaemonRpc 广播" --> Center
    Insight -- "DaemonRpc 广播" --> Room
    Insight -- "DaemonRpc / SLG 巡检" --> Slg
    Game --- Infra
    Center --- Infra
    Room --- Infra
    Slg --- Infra
    Portal --- Infra
    Insight --- Infra
```

### 六类节点职责与端口自增规则

同类型节点只需传入 `--id=<N>`（默认 `1`），即可自动递增监听端口（`basePort + id - 1`），支持平滑横向扩容：

| 节点类型 | 默认实例数 | 对外入口端口 | 内部 gRPC 端口 | 核心职责与承载 Actor |
| --- | :---: | --- | --- | --- |
| **`portal`** | 1 | HTTP `20000` | `21000` | 检查 `game` / `center` / `room` / `slg` 健康状态，按节点编号轮询分配 Game WebSocket 地址 |
| **`game`** | 2（可扩展） | WS `20100+` | `21200+` | RSA/AES 加密握手、账号原子占位与跨服互踢、玩家主档与统一道具背包串行管理、SLG 内城与三维属性引擎、邮件领奖、任务/活动/商城/排行榜、七玩法上下行路由（`SessionActor` / `AccountActor` / `PlayerActor`） |
| **`center`** | 1 | — | `21300` | 多玩法全局匹配队列、纯内存房间路由表、SLG 地图路由与 KvK 赛季总控、捕鱼动态房池、双层邮件系统、分服隔离世界/公会/跨服聊天中心、好友、公会、拍卖行（`XxxMatchActor` / `XxxRoomMgrActor` / `SlgMapRouteActor` / `SlgKvkSupervisorActor` / `MailManagerActor` / `MailActor` / `ChatActor` / `FriendActor` / `GuildActor` / `AuctionActor`） |
| **`room`** | 2（可扩展） | — | `21400+` | 六类对局与场景服：同时挂载五子棋（`GomokuRoomActor`）、三人斗地主（`DdzRoomActor`）、四人经典麻将（`MjRoomActor`）、20Hz 多人捕鱼（`FishSceneActor`）、20Hz 帧同步 5v5 MOBA（`MobaRoomActor`）与 **20Hz 动态 AOI 球球大作战（`BallRoomActor`）** |
| **`slg`** | 4（可扩展） | — | `21600+` | 独立 SLG 大地图物理与实时战斗服（通过 `--map-id` 承载 `S1/S2/S3` 本服图及 `10001` 跨服 KvK 战场图）：**单写者 `SlgWorldCoordActor`（不可变只读投影）+ 36 个 100×100 `SlgRegionActor` + 1Hz 三层技能 `SlgBattleActor` + `SlgRallyActor`**，内置停服五步全量刷盘与起服时间补偿恢复 |
| **`insight`** | 1 | HTTP `20900` | `21500` | 全集群节点健康巡检（逻辑时钟与 JVM 堆内存）、全服推进/重置分布式逻辑时间、一键 Luban 配置热重载、GM 个人/全服邮件与 SLG/KvK 运维监控 HTTP API |

### 核心工程实践

| 维度 | 设计约束与实现亮点 |
| --- | --- |
| **无锁并发与领域分层** | 模块按 `modules/<领域>/` 划分，对外仅暴露唯一 `XxxService`，内部由 `manager/`、`model/` 与 `actorHandler/` 协作；严禁跨领域绕过 `XxxService`，核心竞态全部由 Actor 邮箱串行解决 |
| **玩家主档存盘策略** | 首次建档立即落盘；在线变更由 `PlayerActor` 串行修改，每 5 分钟脏检查差异落盘；正常下线与优雅停服强制刷盘后再释放账号占位 |
| **强类型协议分发** | 客户端 `Req` 奇数、`Resp/Push` 偶数；Game 侧单请求单 `AbsPlayerRequestHandler`，启动自动校验缺失/重复注册，回包按 Protobuf 类型自动推导消息号；内部 RPC 与 Actor 消息统一采用 `Ask / Answer` 命名 |
| **全服逻辑时钟与热重载** | 所有跨日/跨周刷新、活动开关、72 小时棋谱过期统一读取 `GameClock`；通过 `Insight` 广播 `DaemonRpc` 即可一键推进/重置全集群时间或热重载 Luban 策划表 |

---

## 5 分钟本地跑通全集群

> 以下示例基于 **Windows PowerShell**。
>
> **前置环境**：JDK 21、Node.js（建议 22 LTS）与 npm、支持 Linux 容器的 Docker Desktop / Docker Compose（仓库已自带 Gradle Wrapper；仅重新导出策划 Excel 表时需要额外安装 .NET 8）。

### 第一步：一键启动 14 容器服务端集群

在仓库根目录执行以下命令，脚本将自动调用 Gradle 聚合打包并启动 Nacos、MongoDB、Redis 及全部六类游戏节点（含 `slg1~slg4`，首次启动会拉取基础镜像与依赖）：

```powershell
if (!(Test-Path .\deploy\.env)) { Copy-Item .\deploy\.env.example .\deploy\.env }
.\deploy\start.bat
```

### 第二步：验证集群就绪

浏览器访问 Portal 入口 [http://127.0.0.1:20000/game](http://127.0.0.1:20000/game)。当 Game、Center 与 Room 均完成 Nacos 注册后，将返回可用 Game 节点地址，例如：

```json
{"ip":"127.0.0.1","port":20100}
```

### 第三步：启动游戏客户端并体验多人实战

在仓库根目录新开终端启动前端开发服务器，然后访问 [http://127.0.0.1:5180](http://127.0.0.1:5180)：

```powershell
cd .\client
npm install
npm run dev
```

- **单人体验**：任意输入调试账号（如 `demo1`）登录并进入「1服」，即可先在底部「邮箱」一键领取新人欢迎邮件附件、在「背包」使用宝箱与质量加成券，并体验商城、七日签到活动、任务、拍卖行、排行榜、公会与世界聊天。
- **多人联机实战**：直接在浏览器中打开多个标签页并登录不同账号（如 `p1`、`p2`、`p3`、`p4`）——
  - 开 **2 个标签页** → 匹配体验 **经典五子棋** 实时对弈与 72 小时棋谱回放；
  - 开 **3 个标签页** → 同选「新手场」匹配体验 **欢乐斗地主** 叫分抢地主与出牌；
  - 开 **4 个标签页** → 同选「新手场」匹配体验 **经典大众麻将** 3D 牌桌吃碰杠胡；
  - 开 **1~14 个标签页** → 进入 **深海多人捕鱼** 同一房间体验 4 座联机开火、换座、观战、特技鱼、鱼潮与 Boss 集火分红；
  - 开 **1~10 个标签页** → 进入 **5v5 英雄峡谷** 体验单人秒开人机局（1v9 智能 AI）、好友自定义约战开黑或 5v5 真人匹配、3D 写实峡谷技能激战与 72 小时全屏 3D 帧同步回放；
  - 开 **1~50 个标签页** → 进入 **球球大作战**（4 秒自动补 AI 即刻开战），移动鼠标或按方向键控制走位、`Space` 分身冲刺、`W` 吐孢子喂绿刺，争夺前 10 赢取豆子与宝箱道具；
  - 开 **1~N 个标签页** → 进入 **王国远征 SLG**（初始全功能即开），体验 2.5D 日光内城建造征兵、600×600 无闪烁大地图 60fps 自由行军、3D 菲涅尔和平护盾、兵种射程停靠实时战斗、单体统帅养成、独立预设编队、S1/S2/S3 零断线永久迁服与跨服 KvK 失落王国战场。

### 第四步：按需启动分布式运维台（Insight）

新开终端启动运维前端，访问 [http://127.0.0.1:5174](http://127.0.0.1:5174)，可实时查看全集群节点堆内存、推进/重置全服逻辑时间（一键测试跨日签到与限购刷新）或触发全服策划表热重载：

```powershell
cd .\server\insight_web
npm install
npm run dev
```

### 停止集群

在各前端终端按 `Ctrl + C`，并在仓库根目录执行：

```powershell
.\deploy\stop.bat
```

> **安全提示**：当前默认配置面向本地开发与学习演示（包含无密码调试登录及修改全服时间的运维接口），请勿直接暴露至公网生产环境。

---

## 独立加密 WebSocket 压测机器人 CLI

仓库内置独立子模块 `server/robot`（不加入生产 `:server` 依赖，绝不打入 Docker 镜像），完整实现客户端侧 RSA/AES 加密握手（与服务端 `CryptServerCodec` 字节级对齐），可一键发起多并发真实协议压测（自动执行 Portal 寻址 → 登录 → 邮件查领删 → 球球大作战匹配 → 持续游走/分身/吐孢子与实时指标统计）：

```powershell
# 1. 构建独立压测 CLI 发行包
cd .\server
.\gradlew.bat :robot:installDist --console=plain

# 2. 对本地集群发起 50 个并发机器人压测（持续 60 秒）
.\robot\build\install\robot\bin\robot.bat --portal http://127.0.0.1:20000 --count 50 --tier 1 --prefix stress_bot --durationSec 60 --rampMs 30
```

运行期间每 5 秒输出实时在线数、登录耗时 `P50 / P95 / P99`、邮件领取数、入房/完赛数、接收到的 AOI 帧数与业务错误码分布。

---

## 二次开发与修改指南

| 修改目标 | 操作流程与验证命令 |
| --- | --- |
| **新增或修改客户端协议** | 编辑 `protobuf/client/*.proto`（遵循 `Req` 奇数、`Resp/Push` 偶数约定），在根目录运行 `.\protobuf\导出协议.bat` 更新 `client/src/proto/`，服务端由 Gradle 自动编译。 |
| **新增或修改内部 RPC / Actor 协议** | 编辑 `protobuf/rpc/*.proto`（遵循 `Ask / Answer` 命名约定）及对应模块实现，在 `server/` 目录下执行 `.\gradlew.bat test` 完成编译与单测验证。 |
| **调整游戏数值、商城、任务或活动表** | 编辑 `excel/Excels/*.xlsx`，在根目录运行 `.\excel\导出配置.bat` 同步导出前后端 JSON 与代码；运行中的本地集群可重新执行 `.\deploy\start.bat` 或通过 Insight 一键热重载。 |
| **修改游戏或运维前端页面** | 在 `client/` 或 `server/insight_web/` 下执行 `npm run build` 完成 TypeScript 类型检查与构建验证。 |

完整架构设计、领域分层约束（`XxxService` / `XxxManager` / `XxxActorHandler`）、Actor 通信范式、协议命名规范与编码细则请查阅 **[AGENTS.md](AGENTS.md)**。
