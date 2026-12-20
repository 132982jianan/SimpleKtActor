package game.slg

import com.google.gson.JsonParser
import game.common.actor.ActorGroup
import game.common.actor.ActorManagerService
import game.common.actor.ActorRegistry
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop
import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.db.model.slg.SlgTilePoint
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgMapConfigModule
import game.common.service.SingletonFactory
import game.common.service.registry.ServiceRegistry
import game.common.xls.ESlgMapObjType
import game.common.xls.Tables
import game.proto.ErrorCode
import game.proto.SlgMapObjType
import game.proto.SlgMarchCreateReq
import game.proto.SlgMarchType
import game.proto.SlgTroopState
import game.rpc.proto.SlgCheckPlayerBusyAsk
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgGetObjDetailAsk
import game.rpc.proto.SlgRegionTickAnswer
import game.rpc.proto.SlgRegionTickAsk
import game.rpc.proto.SlgSearchMapObjAsk
import game.rpc.proto.SlgSyncCityStateAsk
import game.rpc.proto.SlgWorldCoordInitAnswer
import game.rpc.proto.SlgWorldCoordInitAsk
import game.rpc.proto.SlgWorldTroopIndexSyncAnswer
import game.rpc.proto.SlgWorldTroopIndexSyncAsk
import game.rpc.proto.SlgWorldWatcherSyncAnswer
import game.rpc.proto.SlgWorldWatcherSyncAsk
import game.slg.modules.actorHandler.SlgRegionActorHandler
import game.slg.modules.actorHandler.SlgWorldCoordActorHandler
import game.slg.modules.rally.SlgRallyService
import game.slg.modules.region.actor.SlgRegionActor
import game.slg.modules.region.actor.SlgRegionActorId
import game.slg.modules.region.actor.SlgRegionActorState
import game.slg.modules.region.manager.SlgRegionManager
import game.slg.modules.region.model.SlgAoiBucketGrid
import game.slg.modules.region.model.SlgLineOverlay
import game.slg.modules.world.SlgWorldService
import game.slg.modules.world.actor.SlgWorldCoordActorId
import game.slg.modules.world.manager.SlgShutdownRecoveryManager
import game.slg.modules.world.manager.SlgWorldCoordManager
import game.slg.modules.world.model.SlgAStarPathfinder
import game.slg.modules.world.model.SlgTerrainMap
import game.common.time.GameClock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.io.InputStreamReader
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlgWorldAndRecoveryTest {
    @BeforeTest
    fun setUp() {
        val tables = Tables { file ->
            val stream = requireNotNull(javaClass.classLoader.getResourceAsStream("config/json/$file.json")) {
                "缺少 Luban 配置资源: $file.json"
            }
            InputStreamReader(stream, Charsets.UTF_8).use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        SlgConfigModule.loadConfig(tables)
        SlgMapConfigModule.loadConfig(tables)
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    @Test
    fun terrainAndThreeStageAStarRouteAroundRiversAndMountains() {
        val terrain = SlgTerrainMap(600)
        assertEquals(3, terrain.getZone(300, 300))
        assertEquals(2, terrain.getZone(200, 200))
        assertEquals(1, terrain.getZone(40, 40))
        assertTrue(terrain.isAreaBuildable(298, 298, 4), "帝国王座 4x4 广场必须可落格")

        // 跨越内环河道（中心 300,300 往东北角 380,220 走 45 度石桥附近，或斜向绕过河道）
        val path = SlgAStarPathfinder.findPath(terrain, 260, 200, 310, 295, ignoreTerrain = false)
        assertTrue(path.size >= 2, "寻路应返回有效路径")
        assertEquals(SlgTilePoint(260, 200), path.first())
        assertEquals(SlgTilePoint(310, 295), path.last())
        for (wp in path) {
            assertTrue(terrain.isWalkable(wp.x, wp.y), "地面部队路径拐点不应落在山脉/河道上: $wp")
        }

        // 高速斥候无视地形障碍直线飞行
        val scoutPath = SlgAStarPathfinder.findPath(terrain, 50, 50, 300, 300, ignoreTerrain = true)
        assertEquals(2, scoutPath.size)
    }

    @Test
    fun aoiBucketGridSupportsViewportAndDdaPassingLineSync() {
        val grid = SlgAoiBucketGrid(regionX = 1, regionY = 1, regionSize = 100, cellSize = 20)
        val covered = grid.resolveCoveredCellIndices(110, 110, 150, 150)
        assertTrue(covered.isNotEmpty())
        for (idx in covered) {
            grid.getCell(idx).watcherPlayerIds.add(9001L)
        }

        // 一条从 (50, 125) 穿越到 (260, 125) 的跨区行军线，起终点均不在 Region(1,1)，但中途横穿该区块
        val overlay = SlgLineOverlay(
            troopId = 777L,
            ownerPlayerId = 100L,
            guildId = 10L,
            marchType = SlgMarchType.SlgMarchAttackCity_VALUE,
            lineStyle = 6,
            departTimeMs = 1000L,
            arriveTimeMs = 20000L,
            waypoints = listOf(SlgTilePoint(50, 125), SlgTilePoint(260, 125)),
        )
        val (enterWatchers, leaveWatchers) = grid.upsertPassingLine(overlay)
        assertTrue(9001L in enterWatchers, "穿格行军线必须通知途经桶内的在线观察者")
        assertTrue(leaveWatchers.isEmpty())

        val removedWatchers = grid.removePassingLine(777L)
        assertTrue(9001L in removedWatchers, "移除穿格行军线必须通知受影响观察者")
        assertFalse(grid.troopId2LineOverlayMap.containsKey(777L))
    }

    @Test
    fun shutdownAndStartupRecoveryCompensatesMarchGatherReturnAndCrashFighting() {
        val terrain = SlgTerrainMap(600)
        val manager = SlgShutdownRecoveryManager()
        val shutdownAt = 1_000_000L
        val restartAt = shutdownAt + 60_000L // 停服 60 秒后重启

        val farmCfg = SlgMapConfigModule.objType2ConfigListMap[ESlgMapObjType.farm_node]!!.first()
        val farmNode = DbSlgMapObj(
            _id = 5001L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            objType = ESlgMapObjType.farm_node,
            configId = farmCfg.configId,
            x = 60,
            y = 60,
            remainResource = 20000L,
            totalResource = 20000L,
            gatheringTroopId = 2003L,
        )

        // 1) 在途跨分块行军部队：停服前在 (95,50)，速度 2.0 格/秒，60 秒内前进 120 格，但 arriveTimeMs 未到 -> 应插值跨入 Region(1,0)
        val marchingTroop = DbSlgTroop(
            _id = 2001L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            ownerPlayerId = 101L,
            ownerName = "领主A",
            marchType = SlgMarchType.SlgMarchMoveAndCamp_VALUE,
            state = SlgTroopState.SlgTroopMarching_VALUE,
            moveSpeedX10 = 10, // 1.0 格/秒
            curX100 = 9500,
            curY100 = 5000,
            originX = 50,
            originY = 50,
            targetX = 200,
            targetY = 50,
            waypoints = listOf(SlgTilePoint(95, 50), SlgTilePoint(200, 50)),
            waypointIndex = 1,
            departTimeMs = shutdownAt - 5000L,
            arriveTimeMs = shutdownAt + 105_000L,
            lastTickAtMs = shutdownAt,
            unitId2CountMap = mapOf(11 to 1000),
            attrSnapshot = SlgBattleAttrSnapshot(),
        )

        // 2) 停服期间已到达、但目标野怪已消失的行军部队 -> 应自动安全掉头返城
        val vanishedTargetTroop = DbSlgTroop(
            _id = 2002L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            ownerPlayerId = 102L,
            ownerName = "领主B",
            marchType = SlgMarchType.SlgMarchAttackMonster_VALUE,
            state = SlgTroopState.SlgTroopMarching_VALUE,
            moveSpeedX10 = 20,
            curX100 = 4000,
            curY100 = 4000,
            originX = 30,
            originY = 30,
            targetX = 50,
            targetY = 50,
            targetObjId = 99999L, // 不存在的目标
            waypoints = listOf(SlgTilePoint(40, 40), SlgTilePoint(50, 50)),
            waypointIndex = 1,
            departTimeMs = shutdownAt - 1000L,
            arriveTimeMs = shutdownAt + 5000L,
            lastTickAtMs = shutdownAt,
            unitId2CountMap = mapOf(11 to 800),
        )

        // 3) 停服前正在采矿的部队：loadCap=100 远小于 60s 采集量，且距主城极近 -> 离线满载并一步完成返城入账！
        val gatheringTroop = DbSlgTroop(
            _id = 2003L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            ownerPlayerId = 103L,
            ownerName = "领主C",
            marchType = SlgMarchType.SlgMarchGatherResource_VALUE,
            state = SlgTroopState.SlgTroopGathering_VALUE,
            moveSpeedX10 = 20,
            loadCap = 100L,
            curX100 = 6000,
            curY100 = 6000,
            originX = 58,
            originY = 60,
            targetX = 60,
            targetY = 60,
            targetObjId = 5001L,
            lastTickAtMs = shutdownAt,
            unitId2CountMap = mapOf(11 to 500),
        )

        // 4) 停服前正在返城且停服期间已抵家的部队 -> 进入 instantReturnedTroops
        val returningTroop = DbSlgTroop(
            _id = 2004L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            ownerPlayerId = 104L,
            ownerName = "领主D",
            marchType = SlgMarchType.SlgMarchAttackMonster_VALUE,
            state = SlgTroopState.SlgTroopReturning_VALUE,
            moveSpeedX10 = 20,
            curX100 = 3500,
            curY100 = 3500,
            originX = 30,
            originY = 30,
            targetX = 30,
            targetY = 30,
            departTimeMs = shutdownAt - 2000L,
            arriveTimeMs = shutdownAt + 3000L,
            lastTickAtMs = shutdownAt,
            unitId2CountMap = mapOf(21 to 600),
            carriedItems = mapOf(50001 to 3000L),
        )

        // 5) kill -9 崩溃残留的 Fighting 部队 -> 必须无损自愈转为 Returning 且 battleId 归零
        val crashFightingTroop = DbSlgTroop(
            _id = 2005L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            ownerPlayerId = 105L,
            ownerName = "领主E",
            marchType = SlgMarchType.SlgMarchAttackTroop_VALUE,
            state = SlgTroopState.SlgTroopFighting_VALUE,
            battleId = 8888L,
            moveSpeedX10 = 15,
            curX100 = 7000,
            curY100 = 7000,
            originX = 20,
            originY = 20,
            targetX = 70,
            targetY = 70,
            lastTickAtMs = shutdownAt,
            unitId2CountMap = mapOf(31 to 1200),
        )

        val report = manager.recoverEntitiesForStartup(
            loadedObjs = listOf(farmNode),
            loadedTroops = listOf(marchingTroop, vanishedTargetTroop, gatheringTroop, returningTroop, crashFightingTroop),
            terrain = terrain,
            nowMs = restartAt,
        )

        // 校验 1：行军插值且跨分块重算 (95 + 60 = 155 -> regionX = 1)
        val recMarch = report.recoveredTroops.first { it._id == 2001L }
        assertEquals(1, recMarch.regionX, "在途行军补偿跨界后应自动更新所属 RegionX")
        assertTrue(recMarch.curX100 in 15400..15600, "行军位置应精确按 60 秒速度插值: actual=${recMarch.curX100}")

        // 校验 2：目标已消失的到达部队自动转为返城
        val recVanished = report.recoveredTroops.first { it._id == 2002L }
        assertEquals(SlgTroopState.SlgTroopReturning_VALUE, recVanished.state)

        // 校验 3 & 4：离线采满并返城完成 + 原本返城已抵家，两者均应进入即时入账队列且资源完整
        val instantById = report.instantReturnedTroops.associateBy { it._id }
        assertTrue(instantById.containsKey(2003L), "停服期间满载并足够返城的采集部队应一步结算归城")
        assertEquals(100L, instantById[2003L]!!.carriedItems.values.sum(), "离线采集量应受 loadCap 准确上限保护")
        assertTrue(instantById.containsKey(2004L), "停服期间已抵家的返城部队应立即归还兵力与资源")
        assertEquals(3000L, instantById[2004L]!!.carriedItems[50001])

        // 校验 5：kill -9 崩溃残留战斗部队无损转为返城
        val recCrash = report.recoveredTroops.first { it._id == 2005L }
        assertEquals(1, report.crashRecoveredFightingCount)
        assertEquals(SlgTroopState.SlgTroopReturning_VALUE, recCrash.state)
        assertEquals(0L, recCrash.battleId)
        assertEquals(1200, recCrash.unitId2CountMap[31], "崩溃自愈不得丢失残余兵力")
    }

    @Test
    fun worldCoordSingleWriterActorSerializesConcurrentIndexWritesAndReadProjection() = runBlocking<Unit> {
        SingletonFactory.register(ServiceRegistry.scan("game.common", "game.slg"))
        val actorManager = SingletonFactory.getInst(ActorManagerService::class.java)
        val handler = SingletonFactory.getInst(SlgWorldCoordActorHandler::class.java)
        handler.registerHandlers()

        val mapId = 99
        val coordId = SlgWorldCoordActorId(mapId)
        val initAns = actorManager.callProto<SlgWorldCoordActorId, SlgWorldCoordInitAsk, SlgWorldCoordInitAnswer>(
            coordId,
            SlgWorldCoordInitAsk.newBuilder().setMapId(mapId).build(),
        )
        assertTrue(initAns?.ok == true, "SlgWorldCoordActor 初始化应成功")

        val coordManager = SingletonFactory.getInst(SlgWorldCoordManager::class.java)
        // 并发写入 50 支部队索引并更新分块，验证单写者 Actor 串行仲裁后不可变只读投影数量精确一致
        val addJobs = (1L..50L).map { tid ->
            async {
                actorManager.callProto<SlgWorldCoordActorId, SlgWorldTroopIndexSyncAsk, SlgWorldTroopIndexSyncAnswer>(
                    coordId,
                    SlgWorldTroopIndexSyncAsk.newBuilder()
                        .setMapId(mapId)
                        .setTroopId(tid)
                        .setOwnerPlayerId(7001L)
                        .setRegionX((tid % 6).toInt())
                        .setRegionY(((tid / 6) % 6).toInt())
                        .setRemove(false)
                        .build(),
                )
            }
        }
        addJobs.awaitAll()

        val busyAfterAdd = coordManager.checkPlayerBusy(
            SlgCheckPlayerBusyAsk.newBuilder().setMapId(mapId).setPlayerId(7001L).build(),
        )
        assertEquals(50, busyAfterAdd.activeTroopCount, "50 支部队并发登记后只读投影应精确为 50")

        // 并发移除其中 30 支部队，再验证剩余精确为 20，最后全清后归零
        val removeFirst30 = (1L..30L).map { tid ->
            async {
                actorManager.callProto<SlgWorldCoordActorId, SlgWorldTroopIndexSyncAsk, SlgWorldTroopIndexSyncAnswer>(
                    coordId,
                    SlgWorldTroopIndexSyncAsk.newBuilder()
                        .setMapId(mapId)
                        .setTroopId(tid)
                        .setOwnerPlayerId(7001L)
                        .setRemove(true)
                        .build(),
                )
            }
        }
        removeFirst30.awaitAll()
        assertEquals(
            20,
            coordManager.checkPlayerBusy(
                SlgCheckPlayerBusyAsk.newBuilder().setMapId(mapId).setPlayerId(7001L).build(),
            ).activeTroopCount,
        )

        val removeRest = (31L..50L).map { tid ->
            async {
                actorManager.callProto<SlgWorldCoordActorId, SlgWorldTroopIndexSyncAsk, SlgWorldTroopIndexSyncAnswer>(
                    coordId,
                    SlgWorldTroopIndexSyncAsk.newBuilder()
                        .setMapId(mapId)
                        .setTroopId(tid)
                        .setOwnerPlayerId(7001L)
                        .setRemove(true)
                        .build(),
                )
            }
        }
        removeRest.awaitAll()
        assertEquals(
            0,
            coordManager.checkPlayerBusy(
                SlgCheckPlayerBusyAsk.newBuilder().setMapId(mapId).setPlayerId(7001L).build(),
            ).activeTroopCount,
        )

        // 校验观察者增删也经单写者串行更新
        actorManager.callProto<SlgWorldCoordActorId, SlgWorldWatcherSyncAsk, SlgWorldWatcherSyncAnswer>(
            coordId,
            SlgWorldWatcherSyncAsk.newBuilder().setMapId(mapId).setPlayerId(7001L).setRemove(false).build(),
        )
        actorManager.callProto<SlgWorldCoordActorId, SlgWorldWatcherSyncAsk, SlgWorldWatcherSyncAnswer>(
            coordId,
            SlgWorldWatcherSyncAsk.newBuilder().setMapId(mapId).setPlayerId(7001L).setRemove(true).build(),
        )
        actorManager.onShutdown()
    }

    @Test
    fun midMarchGuildJoinSyncsTroopsAndPreventsFriendlyCityAttackAndGatherContest() = runBlocking<Unit> {
        SingletonFactory.register(ServiceRegistry.scan("game.common", "game.slg"))
        val actorManager = SingletonFactory.getInst(ActorManagerService::class.java)
        SingletonFactory.getInst(SlgWorldCoordActorHandler::class.java).registerHandlers()
        SingletonFactory.getInst(SlgRegionActorHandler::class.java).registerHandlers()

        val regionManager = SingletonFactory.getInst(SlgRegionManager::class.java)
        val mapId = 1
        val now = GameClock.nowMillis()
        val guildId = 888L
        val guildName = "jn1的工会"

        val regionState = SlgRegionActorState(mapId = mapId, regionX = 0, regionY = 0)
        val attackerCity = DbSlgMapObj(
            _id = 10001L,
            mapId = mapId,
            regionX = 0,
            regionY = 0,
            objType = ESlgMapObjType.city,
            configId = 1,
            x = 20,
            y = 20,
            footprint = 2,
            level = 4,
            name = "player1的城堡",
            ownerPlayerId = 101L,
            ownerName = "player1",
            guildId = 0L,
            guildName = "",
        )
        val defenderCity = DbSlgMapObj(
            _id = 10002L,
            mapId = mapId,
            regionX = 0,
            regionY = 0,
            objType = ESlgMapObjType.city,
            configId = 1,
            x = 30,
            y = 20,
            footprint = 2,
            level = 1,
            name = "player2的城堡",
            ownerPlayerId = 102L,
            ownerName = "player2",
            guildId = guildId,
            guildName = guildName,
        )
        val goldMine = DbSlgMapObj(
            _id = 10003L,
            mapId = mapId,
            regionX = 0,
            regionY = 0,
            objType = ESlgMapObjType.gold_node,
            configId = SlgMapConfigModule.objType2ConfigListMap[ESlgMapObjType.gold_node]!!.first().configId,
            x = 35,
            y = 25,
            footprint = 1,
            level = 2,
            name = "皇家金矿",
            remainResource = 75000L,
            totalResource = 75000L,
            gatheringTroopId = 30001L,
        )
        val allyGatheringTroop = DbSlgTroop(
            _id = 30001L,
            mapId = mapId,
            regionX = 0,
            regionY = 0,
            ownerPlayerId = 101L,
            ownerName = "player1",
            guildId = 0L,
            guildName = "",
            marchType = SlgMarchType.SlgMarchGatherResource_VALUE,
            state = SlgTroopState.SlgTroopGathering_VALUE,
            curX100 = 3500,
            curY100 = 2500,
            originX = 20,
            originY = 20,
            targetX = 35,
            targetY = 25,
            targetObjId = goldMine._id,
            unitId2CountMap = mapOf(11 to 2000),
            loadCap = 50000L,
            lastTickAtMs = now,
        )
        val attackingCityTroop = DbSlgTroop(
            _id = 30002L,
            mapId = mapId,
            regionX = 0,
            regionY = 0,
            ownerPlayerId = 101L,
            ownerName = "player1",
            guildId = 0L,
            guildName = "",
            marchType = SlgMarchType.SlgMarchAttackCity_VALUE,
            state = SlgTroopState.SlgTroopMarching_VALUE,
            moveSpeedX10 = 20,
            curX100 = 2900,
            curY100 = 2000,
            originX = 20,
            originY = 20,
            targetX = 30,
            targetY = 20,
            targetObjId = defenderCity._id,
            waypoints = listOf(SlgTilePoint(20, 20), SlgTilePoint(30, 20)),
            waypointIndex = 1,
            departTimeMs = now - 5000L,
            arriveTimeMs = now - 10L, // 下一次 tick 即到达目标主城
            lastTickAtMs = now - 500L,
            unitId2CountMap = mapOf(11 to 5000),
        )
        val contestingMineTroop = DbSlgTroop(
            _id = 30003L,
            mapId = mapId,
            regionX = 0,
            regionY = 0,
            ownerPlayerId = 102L,
            ownerName = "player2",
            guildId = guildId,
            guildName = guildName,
            marchType = SlgMarchType.SlgMarchGatherResource_VALUE,
            state = SlgTroopState.SlgTroopMarching_VALUE,
            moveSpeedX10 = 20,
            curX100 = 3400,
            curY100 = 2500,
            originX = 30,
            originY = 20,
            targetX = 35,
            targetY = 25,
            targetObjId = goldMine._id,
            waypoints = listOf(SlgTilePoint(30, 20), SlgTilePoint(35, 25)),
            waypointIndex = 1,
            departTimeMs = now - 5000L,
            arriveTimeMs = now - 10L, // 下一次 tick 即到达盟友正在采集的金矿
            lastTickAtMs = now - 500L,
            unitId2CountMap = mapOf(11 to 4000),
        )

        regionState.objId2EntityMap[attackerCity._id] = attackerCity
        regionState.objId2EntityMap[defenderCity._id] = defenderCity
        regionState.objId2EntityMap[goldMine._id] = goldMine
        regionState.troopId2EntityMap[allyGatheringTroop._id] = allyGatheringTroop
        regionState.troopId2EntityMap[attackingCityTroop._id] = attackingCityTroop
        regionState.troopId2EntityMap[contestingMineTroop._id] = contestingMineTroop

        val regionActor = SlgRegionActor(SlgRegionActorId(mapId, 0, 0), ActorGroup(ActorRegistry()))
        regionActor.state = regionState

        // 1) 行军途中 player1 加入与 player2 相同的工会 -> 主城和在途/采矿部队 guildId 必须全部同步更新
        val syncAns = regionManager.handleSyncCityState(
            regionActor,
            SlgSyncCityStateAsk.newBuilder()
                .setMapId(mapId)
                .setPlayerId(101L)
                .setCastleLevel(4)
                .setPower(10000L)
                .setGuildId(guildId)
                .setGuildName(guildName)
                .setWallHp(5000)
                .setMaxWallHp(5000)
                .build(),
        )
        assertTrue(syncAns.ok)
        assertEquals(guildId, regionState.objId2EntityMap[attackerCity._id]!!.guildId)
        assertEquals(guildId, regionState.troopId2EntityMap[allyGatheringTroop._id]!!.guildId)
        assertEquals(guildId, regionState.troopId2EntityMap[attackingCityTroop._id]!!.guildId)

        // 2) 查询金矿详情应携带采矿者最新所属联盟 ID 与名称，供前端禁用抢夺按钮
        val detailAns = regionManager.handleGetObjDetail(
            regionActor,
            SlgGetObjDetailAsk.newBuilder().setMapId(mapId).setObjId(goldMine._id).build(),
        )
        assertEquals(ErrorCode.ErrOk, detailAns.code)
        assertEquals(guildId, detailAns.detail.brief.guildId)
        assertEquals(guildName, detailAns.detail.occupyGuildName)

        // 3) player2 出发前试图派兵抢夺盟友 player1 正在采集的金矿 -> 直接前置拒绝
        val createAns = regionManager.handleCreateMarch(
            regionActor,
            SlgCreateMarchAsk.newBuilder()
                .setMapId(mapId)
                .setPlayerId(102L)
                .setNickname("player2")
                .setGameNodeId(1)
                .setGuildId(guildId)
                .setGuildName(guildName)
                .setFromX(30)
                .setFromY(20)
                .setRequest(
                    SlgMarchCreateReq.newBuilder()
                        .setMarchType(SlgMarchType.SlgMarchGatherResource)
                        .setTargetX(35)
                        .setTargetY(25)
                        .setTargetObjId(goldMine._id)
                        .putUnitId2CountMap(11, 1000)
                        .build(),
                )
                .build(),
        )
        assertEquals(ErrorCode.SlgTargetInvalid, createAns.code, "盟友正在采集的资源点不允许派兵抢夺")

        // 4) 推进一次 RegionTick 使攻城部队和抢矿部队到达目标 -> 均因已成同盟而无损返城，不触发战斗、不顶替盟友采矿
        regionManager.handleRegionTick(
            regionActor,
            SlgRegionTickAsk.newBuilder().setMapId(mapId).setRegionX(0).setRegionY(0).setTickSeq(0L).build(),
        )
        regionState.tickJob?.cancel()
        assertEquals(
            SlgTroopState.SlgTroopReturning_VALUE,
            regionState.troopId2EntityMap[attackingCityTroop._id]!!.state,
            "进攻方行军中途加入目标公会后，到达主城必须无损返城而非开战",
        )
        assertEquals(
            SlgTroopState.SlgTroopReturning_VALUE,
            regionState.troopId2EntityMap[contestingMineTroop._id]!!.state,
            "到达盟友正在采集的资源点时，必须无损返城而非抢矿或顶替",
        )
        assertEquals(
            allyGatheringTroop._id,
            regionState.objId2EntityMap[goldMine._id]!!.gatheringTroopId,
            "盟友正在采集的矿点归属不得被覆盖",
        )
        actorManager.onShutdown()
    }

    @Test
    fun radarSearchRotatesNearbyTargetsByDistanceAndExpiresViaCaffeine() = runBlocking<Unit> {
        SingletonFactory.register(ServiceRegistry.scan("game.common", "game.slg"))
        val actorManager = SingletonFactory.getInst(ActorManagerService::class.java)
        SingletonFactory.getInst(SlgWorldCoordActorHandler::class.java).registerHandlers()
        SingletonFactory.getInst(SlgRegionActorHandler::class.java).registerHandlers()

        val regionManager = SingletonFactory.getInst(SlgRegionManager::class.java)
        val coordManager = SingletonFactory.getInst(SlgWorldCoordManager::class.java)
        val mapId = 77
        val terrain = SlgTerrainMap(600)

        // 原点位于 Region(0,0) 边界 (98, 50)，怪1在隔壁 Region(1,0) 仅距 5 格，怪2/怪3在 Region(0,0) 分别距 10 格与 15 格
        val monster1 = DbSlgMapObj(
            _id = 40001L,
            mapId = mapId,
            regionX = 1,
            regionY = 0,
            objType = ESlgMapObjType.monster,
            configId = 201,
            x = 103,
            y = 50,
            footprint = 1,
            level = 5,
            name = "荒野蛮族1",
            garrisonTroops = 1500,
        )
        val monster2 = DbSlgMapObj(
            _id = 40002L,
            mapId = mapId,
            regionX = 0,
            regionY = 0,
            objType = ESlgMapObjType.monster,
            configId = 201,
            x = 88,
            y = 50,
            footprint = 1,
            level = 5,
            name = "荒野蛮族2",
            garrisonTroops = 1500,
        )
        val monster3 = DbSlgMapObj(
            _id = 40003L,
            mapId = mapId,
            regionX = 0,
            regionY = 0,
            objType = ESlgMapObjType.monster,
            configId = 201,
            x = 83,
            y = 50,
            footprint = 1,
            level = 8,
            name = "荒野蛮族3",
            garrisonTroops = 2500,
        )

        // 直接初始化两个测试分块（不刷额外野怪，只放入精确的 3 只怪）
        val state00 = SlgRegionActorState(mapId = mapId, regionX = 0, regionY = 0)
        state00.objId2EntityMap[monster2._id] = monster2
        state00.objId2EntityMap[monster3._id] = monster3
        val state10 = SlgRegionActorState(mapId = mapId, regionX = 1, regionY = 0)
        state10.objId2EntityMap[monster1._id] = monster1

        // 借助反射向 pendingRegionId2StateMap 注入干净测试分块并通过 TickAsk 激活真实 RegionActor
        val pendingField = SlgRegionManager::class.java.getDeclaredField("pendingRegionId2StateMap")
        pendingField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val pendingMap = pendingField.get(regionManager) as java.util.concurrent.ConcurrentHashMap<SlgRegionActorId, SlgRegionActorState>
        pendingMap[SlgRegionActorId(mapId, 0, 0)] = state00
        pendingMap[SlgRegionActorId(mapId, 1, 0)] = state10

        actorManager.callProto<SlgRegionActorId, SlgRegionTickAsk, SlgRegionTickAnswer>(
            SlgRegionActorId(mapId, 0, 0),
            SlgRegionTickAsk.newBuilder().setMapId(mapId).setRegionX(0).setRegionY(0).setTickSeq(0L).build(),
        )
        actorManager.callProto<SlgRegionActorId, SlgRegionTickAsk, SlgRegionTickAnswer>(
            SlgRegionActorId(mapId, 1, 0),
            SlgRegionTickAsk.newBuilder().setMapId(mapId).setRegionX(1).setRegionY(0).setTickSeq(0L).build(),
        )
        state00.tickJob?.cancel()
        state10.tickJob?.cancel()

        // 其余未初始化分块不响应或跳过，保证测试环境只存在上述 3 只怪
        val askP1 = SlgSearchMapObjAsk.newBuilder()
            .setMapId(mapId)
            .setOriginX(98)
            .setOriginY(50)
            .setObjType(SlgMapObjType.SlgMapObjMonster)
            .setLevel(0)
            .setPlayerId(1001L)
            .build()
        val askP2 = askP1.toBuilder().setPlayerId(1002L).build()

        try {
            // 1) 按距离由近及远依次轮询：怪1(跨分块5格) -> 怪2(10格) -> 怪3(15格)
            val r1 = coordManager.searchMapObj(askP1)
            assertTrue(r1.found)
            assertEquals(monster1._id, r1.target.objId, "第1次搜索应精准跨分块命中最近的怪1")

            // 其他玩家独立维度互不干扰
            val p2r1 = coordManager.searchMapObj(askP2)
            assertTrue(p2r1.found)
            assertEquals(monster1._id, p2r1.target.objId, "其他玩家首次搜索也应命中怪1")

            val r2 = coordManager.searchMapObj(askP1)
            assertTrue(r2.found)
            assertEquals(monster2._id, r2.target.objId, "第2次搜索应跳过怪1轮询到怪2")

            val r3 = coordManager.searchMapObj(askP1)
            assertTrue(r3.found)
            assertEquals(monster3._id, r3.target.objId, "第3次搜索应跳过怪1/怪2轮询到怪3")

            // 2) 全部搜完一轮后自动回绕，重新命中怪1
            val r4 = coordManager.searchMapObj(askP1)
            assertTrue(r4.found)
            assertEquals(monster1._id, r4.target.objId, "轮询一圈后应自动重置并重新命中怪1")

            // 3) 未过期前再次点击仍跳过怪1命中怪2
            val r5 = coordManager.searchMapObj(askP1)
            assertTrue(r5.found)
            assertEquals(monster2._id, r5.target.objId, "未超时前应继续跳过怪1命中怪2")

            // 4) 推进逻辑时钟超过 90 秒后，Caffeine 缓存自动过期，再次搜索重新回到最近的怪1
            GameClock.gmUpdateServerTimeOffset(91_000L)
            val rAfterExpire = coordManager.searchMapObj(askP1)
            assertTrue(rAfterExpire.found)
            assertEquals(monster1._id, rAfterExpire.target.objId, "超过 Caffeine TTL 后应能再次搜到怪1")
        } finally {
            GameClock.gmUpdateServerTimeOffset(0L, forceReset = true)
            state00.stopped = true
            state10.stopped = true
            state00.tickJob?.cancel()
            state10.tickJob?.cancel()
            actorManager.onShutdown()
        }
    }
}
