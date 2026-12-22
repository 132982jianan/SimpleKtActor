package game.slg.modules.world.manager

import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop
import game.common.db.model.slg.SlgTilePoint
import game.common.modules.id.IdService
import game.common.modules.player.PlayerOnlineService
import game.common.modules.slg.config.SlgConfigModule
import game.common.mongo.Db
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.xls.ESlgMapObjType
import game.proto.ErrorCode
import game.proto.SlgMacroHotspot
import game.proto.SlgMacroMapPush
import game.proto.SlgMacroTerritory
import game.proto.SlgMapObjBrief
import game.proto.SlgMapObjType
import game.proto.SlgStrategicNode
import game.proto.SlgViewportSnapshotPush
import game.proto.SlgWonderInfoResp
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.GameSlgCityPlunderedAsk
import game.rpc.proto.SlgWorldCoordInitAnswer
import game.rpc.proto.SlgWorldShutdownAnswer
import game.rpc.proto.SlgWorldTroopIndexSyncAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import game.rpc.proto.SlgAdminMapControlAnswer
import game.rpc.proto.SlgAdminMapControlAsk
import game.rpc.proto.SlgBuildGuildFlagAnswer
import game.rpc.proto.SlgBuildGuildFlagAsk
import game.rpc.proto.SlgCheckPlayerBusyAnswer
import game.rpc.proto.SlgCheckPlayerBusyAsk
import game.rpc.proto.SlgCreateMarchAnswer
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgCreateScoutAnswer
import game.rpc.proto.SlgCreateScoutAsk
import game.rpc.proto.SlgGetObjDetailAnswer
import game.rpc.proto.SlgGetObjDetailAsk
import game.rpc.proto.SlgGetWonderInfoAnswer
import game.rpc.proto.SlgGetWonderInfoAsk
import game.rpc.proto.SlgRecallMarchAnswer
import game.rpc.proto.SlgRecallMarchAsk
import game.rpc.proto.SlgRedirectMarchAnswer
import game.rpc.proto.SlgRedirectMarchAsk
import game.rpc.proto.SlgRelocateCityAnswer
import game.rpc.proto.SlgRelocateCityAsk
import game.rpc.proto.SlgRemoveCityForMigrateAnswer
import game.rpc.proto.SlgRemoveCityForMigrateAsk
import game.rpc.proto.SlgSearchMapObjAnswer
import game.rpc.proto.SlgSearchMapObjAsk
import game.rpc.proto.SlgSpawnCityAnswer
import game.rpc.proto.SlgSpawnCityAsk
import game.rpc.proto.SlgSpeedupMarchAnswer
import game.rpc.proto.SlgSpeedupMarchAsk
import game.rpc.proto.SlgSubscribeViewportAnswer
import game.rpc.proto.SlgSubscribeViewportAsk
import game.rpc.proto.SlgSyncCityStateAnswer
import game.rpc.proto.SlgSyncCityStateAsk
import game.rpc.proto.SlgToggleCrossShadowAnswer
import game.rpc.proto.SlgToggleCrossShadowAsk
import game.rpc.proto.SlgUnsubscribeViewportAnswer
import game.rpc.proto.SlgUnsubscribeViewportAsk
import game.rpc.proto.SlgWorldCoordInitAsk
import game.rpc.proto.SlgWorldObjIndexSyncAsk
import game.rpc.proto.SlgWorldShutdownAsk
import game.rpc.proto.SlgWorldTroopIndexSyncAsk
import game.rpc.proto.SlgWorldWatcherSyncAsk
import game.slg.modules.battle.SlgBattleService
import game.slg.modules.rally.SlgRallyService
import game.slg.modules.region.SlgRegionService
import game.slg.modules.region.actor.SlgRegionActorId
import game.slg.modules.world.actor.SlgWorldCoordActor
import game.slg.modules.world.actor.SlgWorldCoordActorId
import game.slg.modules.world.actor.SlgWorldCoordActorState
import game.slg.modules.world.model.SlgTerrainMap
import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Ticker
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.random.Random

/*
 功能：SLG 单图全局世界协调管理器——采用「Single-Writer Actor 单写仲裁 + 不可变快照 ConcurrentHashMap 无锁只读投影」架构：
 1) 所有 add/remove/update/复合校验写入严格串行收敛到 SlgWorldCoordActor 单邮箱（杜绝 check-then-act 与多表不一致竞态）；
 2) 所有高频只读查询与 O(1) 路由定位直接无锁读取不可变值 ConcurrentHashMap 投影（不阻塞 Actor 邮箱）；
 3) Region -> WorldCoord 严格单向异步 postProto，WorldCoord -> Region 严格自上而下单向 callProto，彻底杜绝死锁。
 */
class SlgWorldCoordManager : IService {
    private val logger = KotlinLogging.logger {}

    @Volatile
    private var activeMapId: Int = 1

    @Volatile
    private var terrainMap: SlgTerrainMap = SlgTerrainMap()

    private val shuttingDown = AtomicBoolean(false)
    private val flyAwayScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)
    private val flyAwayInProgressSet = ConcurrentHashMap.newKeySet<Long>()

    // 启动期暂存初始权威状态，供 SlgWorldCoordActor 首次 protoRequestSpawn 认领
    private val mapId2PendingInitStateMap = ConcurrentHashMap<Int, SlgWorldCoordActorState>()

    // ==================== 无锁只读投影（铁律：仅允许在 SlgWorldCoordActor 邮箱内写入，且 Value 全为不可变快照） ====================
    private val playerId2CityObjReadMap = ConcurrentHashMap<Long, DbSlgMapObj>()
    private val objId2CityObjReadMap = ConcurrentHashMap<Long, DbSlgMapObj>()
    private val objId2RegionPairReadMap = ConcurrentHashMap<Long, Pair<Int, Int>>()
    private val troopId2RegionPairReadMap = ConcurrentHashMap<Long, Pair<Int, Int>>()
    private val playerId2TroopIdSetReadMap = ConcurrentHashMap<Long, Set<Long>>()
    private val objId2StrategicNodeReadMap = ConcurrentHashMap<Long, DbSlgMapObj>()
    private val guildId2TerritoryCenterReadMap = ConcurrentHashMap<Long, Pair<String, SlgTilePoint>>()
    private val watcherPlayerIdReadMap = ConcurrentHashMap<Long, Boolean>()

    // 雷达搜索短期历史（Caffeine + GameClock 逻辑时钟）：按「玩家 + 地图 + 目标类型 + 等级」隔离，
    // 连续点击搜索时自动按距离轮询下一个附近目标；超过 90 秒（或所有附近目标均已轮询完）后自动过期重新可搜到最近目标。
    private val searchCacheTicker = Ticker { GameClock.nowMillis() * 1_000_000L }
    private val playerSearchHistoryCache: Cache<SearchHistoryScopeKey, Cache<Long, Boolean>> = Caffeine.newBuilder()
        .maximumSize(50_000)
        .expireAfterAccess(5, TimeUnit.MINUTES)
        .ticker(searchCacheTicker)
        .build()

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val slgRegionService: SlgRegionService
        get() = SingletonFactory.getInst(SlgRegionService::class.java)

    private val slgBattleService: SlgBattleService
        get() = SingletonFactory.getInst(SlgBattleService::class.java)

    private val slgRallyService: SlgRallyService
        get() = SingletonFactory.getInst(SlgRallyService::class.java)

    private val shutdownRecoveryManager: SlgShutdownRecoveryManager
        get() = SingletonFactory.getInst(SlgShutdownRecoveryManager::class.java)

    /*
     功能：获取只读共享地形位图。
     */
    fun getTerrainMap(): SlgTerrainMap {
        return terrainMap
    }

    /*
     功能：获取当前节点承载的大地图 ID。
     */
    fun getActiveMapId(): Int {
        return activeMapId
    }

    /*
     功能：无锁读取全局主城投影（支持跨 Region 查询敌方/己方主城实体）。
     */
    fun findCityByObjId(objId: Long): DbSlgMapObj? {
        return objId2CityObjReadMap[objId]
    }

    /*
     功能：无锁按玩家 ID 读取全局主城投影。
     */
    fun findCityByPlayerId(playerId: Long): DbSlgMapObj? {
        return playerId2CityObjReadMap[playerId]
    }

    /*
     功能：城墙耐久归零后异步触发强制随机飞城（脱离 RegionActor 邮箱避免反向同步死锁），恢复满耐久并通知在线/离线守城玩家。
     */
    fun triggerCityBurnoutFlyAwayAsync(
        mapId: Int,
        defenderPlayerId: Long,
        attackerPlayerId: Long,
        maxWallHp: Int,
    ) {
        // 1. 校验防守方玩家 ID 并通过并发去重集合防止同一玩家重复飞城
        if (defenderPlayerId <= 0L || !flyAwayInProgressSet.add(defenderPlayerId)) {
            return
        }
        flyAwayScope.launch {
            try {
                // 2. 在独立协程内执行随机迁城，成功后再将新主城城墙耐久重置为满值
                val relocated = relocateCity(
                    SlgRelocateCityAsk.newBuilder()
                        .setMapId(mapId)
                        .setPlayerId(defenderPlayerId)
                        .setRelocateMode(1)
                        .build(),
                )
                if (relocated.code != ErrorCode.ErrOk) {
                    logger.warn { "城破随机飞城失败: mapId=$mapId, playerId=$defenderPlayerId, code=${relocated.code}" }
                    return@launch
                }
                val citySnapshot = findCityByPlayerId(defenderPlayerId)
                val resetHp = maxWallHp.coerceAtLeast(citySnapshot?.maxWallHp ?: 5000)
                if (citySnapshot != null) {
                    syncCityState(
                        SlgSyncCityStateAsk.newBuilder()
                            .setMapId(mapId)
                            .setPlayerId(defenderPlayerId)
                            .setCastleLevel(citySnapshot.level)
                            .setPower(citySnapshot.power)
                            .setGuildId(citySnapshot.guildId)
                            .setGuildName(citySnapshot.guildName)
                            .setShieldEndTimeMs(0L)
                            .setWallHp(resetHp)
                            .setMaxWallHp(resetHp)
                            .build(),
                    )
                }
                // 3. 通知防守方所属 Game 节点更新坐标耐久，并通过 Center 发送城破飞城战报邮件
                val liveGameNodeId = runCatching {
                    PlayerOnlineService.getOnlineGameNodeId(defenderPlayerId)
                }.getOrNull() ?: 1
                runCatching {
                    Cluster.callGame(NodeId(liveGameNodeId)) { gameStub ->
                        gameStub.notifySlgCityPlundered(
                            GameSlgCityPlunderedAsk.newBuilder()
                                .setDefenderPlayerId(defenderPlayerId)
                                .setAttackerPlayerId(attackerPlayerId)
                                .setWallDamage(0)
                                .setBurnEndTimeMs(0L)
                                .setPlunderCap(0L)
                                .setForcedRelocated(true)
                                .setNewCityX(relocated.newX)
                                .setNewCityY(relocated.newY)
                                .setResetWallHp(resetHp)
                                .build(),
                        )
                    }
                }
                Cluster.postCenter { centerStub ->
                    centerStub.mailSendPlayer(
                        CenterMailSendPlayerAsk.newBuilder()
                            .addTargetPlayerIds(defenderPlayerId)
                            .setTemplateKey("slg_city_flyaway")
                            .setTitle("【城破飞城战报】主城被迫随机迁城")
                            .setContent("您的城墙耐久已归零，主城已被攻破并强制随机迁城至 (${relocated.newX}, ${relocated.newY})，城墙耐久已恢复至 $resetHp。")
                            .setExpireDays(7)
                            .setShowOnly(true)
                            .setMailCategory(1)
                            .build(),
                    )
                }
                logger.info {
                    "SLG 主城城破触发强制随机飞城: mapId=$mapId, playerId=$defenderPlayerId, newPos=(${relocated.newX},${relocated.newY})"
                }
            } catch (throwable: Throwable) {
                logger.error(throwable) { "城破随机飞城执行异常: mapId=$mapId, playerId=$defenderPlayerId" }
            } finally {
                flyAwayInProgressSet.remove(defenderPlayerId)
            }
        }
    }

    /*
     功能：由 SlgRegionActor 单向异步 postProto 通知 SlgWorldCoordActor 更新部队所在分块路由索引（严禁反向同步 call）。
     */
    fun updateTroopRegionIndex(troopId: Long, ownerPlayerId: Long, regionX: Int, regionY: Int) {
        actorManagerService.postProto(
            SlgWorldCoordActorId(activeMapId),
            SlgWorldTroopIndexSyncAsk.newBuilder()
                .setMapId(activeMapId)
                .setTroopId(troopId)
                .setOwnerPlayerId(ownerPlayerId)
                .setRegionX(regionX)
                .setRegionY(regionY)
                .setRemove(false)
                .build(),
        )
    }

    /*
     功能：由 SlgRegionActor 单向异步 postProto 通知 SlgWorldCoordActor 注销已归城部队的全局路由索引。
     */
    fun removeTroopRegionIndex(troopId: Long, ownerPlayerId: Long) {
        actorManagerService.postProto(
            SlgWorldCoordActorId(activeMapId),
            SlgWorldTroopIndexSyncAsk.newBuilder()
                .setMapId(activeMapId)
                .setTroopId(troopId)
                .setOwnerPlayerId(ownerPlayerId)
                .setRemove(true)
                .build(),
        )
    }

    /*
     功能：初始化整张 600×600 SLG 大地图（起服恢复补偿 -> 确保帝国王座/关隘/圣坛存在 -> 启动单写 SlgWorldCoordActor -> 装配 36 个 RegionActor）。
     */
    suspend fun initWorld(mapId: Int) {
        // 1. 初始化地形位图、执行 MongoDB 启动补偿恢复并确保王座/关隘/圣坛存在
        activeMapId = mapId
        shuttingDown.set(false)
        terrainMap = SlgTerrainMap(SlgConfigModule.mapSize)

        val recovery = shutdownRecoveryManager.performStartupRecoveryFromDb(mapId, terrainMap)
        val allObjs = recovery.recoveredObjs.toMutableList()
        ensureStrategicNodes(mapId, allObjs)

        // 2. 按分块网格拆分实体与部队，构建单写世界协调器初始权威索引
        val gridCount = SlgConfigModule.regionGridCount
        val objsByRegion = HashMap<Pair<Int, Int>, MutableList<DbSlgMapObj>>()
        val troopsByRegion = HashMap<Pair<Int, Int>, MutableList<DbSlgTroop>>()
        val initialState = SlgWorldCoordActorState(mapId = mapId, initialized = true, shuttingDown = false)

        for (mapObj in allObjs) {
            val regionKey = mapObj.regionX.coerceIn(0, gridCount - 1) to mapObj.regionY.coerceIn(0, gridCount - 1)
            objsByRegion.computeIfAbsent(regionKey) { ArrayList() }.add(mapObj)
            indexMapObjInState(initialState, mapObj)
        }
        for (troop in recovery.recoveredTroops) {
            val regionKey = troop.regionX.coerceIn(0, gridCount - 1) to troop.regionY.coerceIn(0, gridCount - 1)
            troopsByRegion.computeIfAbsent(regionKey) { ArrayList() }.add(troop)
            initialState.troopId2RegionPairMap[troop._id] = regionKey
            if (troop.ownerPlayerId > 0L) {
                initialState.playerId2TroopIdSetMap.computeIfAbsent(troop.ownerPlayerId) { linkedSetOf() }.add(troop._id)
            }
        }

        // 3. 激活 SlgWorldCoordActor 发布只读投影，再依次装配全部 36 个 RegionActor
        // 先在 SlgWorldCoordActor 邮箱内落定单写权威状态并发布全量只读投影
        mapId2PendingInitStateMap[mapId] = initialState
        actorManagerService.callProto<SlgWorldCoordActorId, SlgWorldCoordInitAsk, SlgWorldCoordInitAnswer>(
            SlgWorldCoordActorId(mapId),
            SlgWorldCoordInitAsk.newBuilder().setMapId(mapId).build(),
        )

        for (regionY in 0 until gridCount) {
            for (regionX in 0 until gridCount) {
                val regionKey = regionX to regionY
                slgRegionService.initRegion(
                    mapId = mapId,
                    regionX = regionX,
                    regionY = regionY,
                    loadedObjs = objsByRegion[regionKey].orEmpty(),
                    loadedTroops = troopsByRegion[regionKey].orEmpty(),
                    terrain = terrainMap,
                )
            }
        }
        logger.info {
            "SLG 大地图初始化完成: mapId=$mapId, regions=${gridCount * gridCount}, cities=${playerId2CityObjReadMap.size}, " +
                "strategicNodes=${objId2StrategicNodeReadMap.size}, activeTroops=${troopId2RegionPairReadMap.size}"
        }
    }

    /*
     功能：执行停服保护流程（先通知 SlgWorldCoordActor 串行关闭写入口 -> 解散集结/战斗休战 -> 36 个 Region 全量刷盘）。
     */
    suspend fun shutdownWorld(reason: String) {
        if (!shuttingDown.compareAndSet(false, true)) {
            return
        }
        actorManagerService.callProto<SlgWorldCoordActorId, SlgWorldShutdownAsk, SlgWorldShutdownAnswer>(
            SlgWorldCoordActorId(activeMapId),
            SlgWorldShutdownAsk.newBuilder().setMapId(activeMapId).setReason(reason).build(),
        )
        shutdownRecoveryManager.performGracefulShutdown(activeMapId, reason)
    }

    // ==================== 对外写入口（全部投递进 SlgWorldCoordActor 单邮箱串行仲裁） ====================

    /*
     功能：幂等创建或恢复玩家主城（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun spawnCity(slgSpawnCityAsk: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgSpawnCityAsk, SlgSpawnCityAnswer>(
            SlgWorldCoordActorId(slgSpawnCityAsk.mapId),
            slgSpawnCityAsk,
        ) ?: SlgSpawnCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：永久迁服或 KvK 离场前原子校验并摘除原服主城（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun removeCityForMigrate(slgRemoveCityForMigrateAsk: SlgRemoveCityForMigrateAsk): SlgRemoveCityForMigrateAnswer {
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer>(
            SlgWorldCoordActorId(slgRemoveCityForMigrateAsk.mapId),
            slgRemoveCityForMigrateAsk,
        ) ?: SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：切换原服主城跨服保护虚影态（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun toggleCrossShadow(slgToggleCrossShadowAsk: SlgToggleCrossShadowAsk): SlgToggleCrossShadowAnswer {
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgToggleCrossShadowAsk, SlgToggleCrossShadowAnswer>(
            SlgWorldCoordActorId(slgToggleCrossShadowAsk.mapId),
            slgToggleCrossShadowAsk,
        ) ?: SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：随机或定点迁城（投递至 SlgWorldCoordActor 单写仲裁，杜绝与迁服摘城/KvK清场并发竞态）。
     */
    suspend fun relocateCity(slgRelocateCityAsk: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        if (shuttingDown.get()) {
            return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgRelocateCityAsk, SlgRelocateCityAnswer>(
            SlgWorldCoordActorId(slgRelocateCityAsk.mapId),
            slgRelocateCityAsk,
        ) ?: SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：同步主城等级、战力、护盾与联盟归属变更（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun syncCityState(slgSyncCityStateAsk: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgSyncCityStateAsk, SlgSyncCityStateAnswer>(
            SlgWorldCoordActorId(slgSyncCityStateAsk.mapId),
            slgSyncCityStateAsk,
        ) ?: SlgSyncCityStateAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：放置联盟旗帜或中心要塞（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun buildGuildFlag(slgBuildGuildFlagAsk: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        if (shuttingDown.get()) {
            return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgBuildGuildFlagAsk, SlgBuildGuildFlagAnswer>(
            SlgWorldCoordActorId(slgBuildGuildFlagAsk.mapId),
            slgBuildGuildFlagAsk,
        ) ?: SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：运维负载监控与 KvK 赛终分批清场（action=3 分批清场进入 SlgWorldCoordActor 单写仲裁，纯监控直接无锁读投影）。
     */
    suspend fun adminMapControl(slgAdminMapControlAsk: SlgAdminMapControlAsk): SlgAdminMapControlAnswer {
        // 1. 分批清场写操作路由进 SlgWorldCoordActor 单写邮箱串行仲裁
        if (slgAdminMapControlAsk.action == 3) {
            return actorManagerService.callProto<SlgWorldCoordActorId, SlgAdminMapControlAsk, SlgAdminMapControlAnswer>(
                SlgWorldCoordActorId(slgAdminMapControlAsk.mapId),
                slgAdminMapControlAsk,
            ) ?: SlgAdminMapControlAnswer.newBuilder().setOk(false).setMessage("世界协调器繁忙").build()
        }
        // 2. 纯监控查询直接无锁汇总各只读投影与活跃服务计数
        return SlgAdminMapControlAnswer.newBuilder()
            .setOk(true)
            .setCityCount(playerId2CityObjReadMap.size)
            .setTroopCount(troopId2RegionPairReadMap.size)
            .setBattleCount(slgBattleService.getActiveBattleCount())
            .setRallyCount(slgRallyService.getActiveRallyCount())
            .setWatcherCount(watcherPlayerIdReadMap.size)
            .setMessage("地图运行正常")
            .build()
    }

    // ==================== SlgWorldCoordActor 单写者处理方法（仅在单邮箱内串行执行，唯一允许写入只读投影） ====================

    /*
     功能：SlgWorldCoordActor 首次启动认领初始状态并全量发布无锁只读投影。
     */
    fun handleWorldCoordInit(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldCoordInitAsk: SlgWorldCoordInitAsk,
    ) {
        val pending = mapId2PendingInitStateMap.remove(slgWorldCoordInitAsk.mapId)
        val state = pending ?: SlgWorldCoordActorState(mapId = slgWorldCoordInitAsk.mapId, initialized = true)
        slgWorldCoordActor.state = state
        rebuildReadProjectionsFromState(state)
    }

    /*
     功能：SlgWorldCoordActor 串行标记停服，停止接收新的建城/迁城/插旗写入。
     */
    fun handleWorldCoordShutdown(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldShutdownAsk: SlgWorldShutdownAsk,
    ) {
        slgWorldCoordActor.state.shuttingDown = true
        logger.info { "SlgWorldCoordActor 已进入停服静默态: mapId=${slgWorldShutdownAsk.mapId}, reason=${slgWorldShutdownAsk.reason}" }
    }

    /*
     功能：SlgWorldCoordActor 串行幂等创建或恢复玩家主城（杜绝同一玩家并发双城）。
     */
    suspend fun handleSpawnCity(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgSpawnCityAsk: SlgSpawnCityAsk,
    ): SlgSpawnCityAnswer {
        // 1. 校验未处于停服态并检查玩家是否已存在主城（幂等返回）
        val state = slgWorldCoordActor.state
        if (state.shuttingDown) {
            return SlgSpawnCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val existing = state.playerId2CityObjMap[slgSpawnCityAsk.playerId]
        if (existing != null) {
            return SlgSpawnCityAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setCityObjId(existing._id)
                .setX(existing.x)
                .setY(existing.y)
                .build()
        }
        // 2. 依次尝试候选出生分块落城，成功后写入权威索引与只读投影
        val candidates = pickSpawnRegions(slgSpawnCityAsk.homeSectorId, slgSpawnCityAsk.spawnZoneMode)
        for ((regionX, regionY) in candidates) {
            val answer = actorManagerService.callProto<SlgRegionActorId, SlgSpawnCityAsk, SlgSpawnCityAnswer>(
                SlgRegionActorId(slgSpawnCityAsk.mapId, regionX, regionY),
                slgSpawnCityAsk,
            )
            if (answer != null && answer.code == ErrorCode.ErrOk && answer.cityObjId > 0L) {
                val indexed = DbSlgMapObj(
                    _id = answer.cityObjId,
                    mapId = slgSpawnCityAsk.mapId,
                    regionX = regionX,
                    regionY = regionY,
                    objType = ESlgMapObjType.city,
                    configId = 1,
                    x = answer.x,
                    y = answer.y,
                    footprint = 2,
                    level = slgSpawnCityAsk.castleLevel.coerceAtLeast(1),
                    name = "${slgSpawnCityAsk.nickname}的城堡",
                    ownerPlayerId = slgSpawnCityAsk.playerId,
                    ownerName = slgSpawnCityAsk.nickname,
                    guildId = slgSpawnCityAsk.guildId,
                    guildName = slgSpawnCityAsk.guildName,
                    homeSectorId = slgSpawnCityAsk.homeSectorId,
                    power = slgSpawnCityAsk.power,
                    shieldEndTimeMs = slgSpawnCityAsk.shieldEndTimeMs,
                    wallHp = slgSpawnCityAsk.wallHp,
                    maxWallHp = slgSpawnCityAsk.maxWallHp,
                )
                putMapObjInStateAndProjection(state, indexed)
                return answer
            }
        }
        return SlgSpawnCityAnswer.newBuilder().setCode(ErrorCode.SlgTileBlocked).build()
    }

    /*
     功能：SlgWorldCoordActor 串行原子校验并摘除原服主城（同一邮箱内读权威部队集合，零 TOCTOU 竞态）。
     */
    suspend fun handleRemoveCityForMigrate(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgRemoveCityForMigrateAsk: SlgRemoveCityForMigrateAsk,
    ): SlgRemoveCityForMigrateAnswer {
        // 1. 非强制摘城时串行校验玩家无在途部队与活跃集结
        val state = slgWorldCoordActor.state
        if (!slgRemoveCityForMigrateAsk.forceRemove) {
            val activeTroops = state.playerId2TroopIdSetMap[slgRemoveCityForMigrateAsk.playerId]?.size ?: 0
            val activeRallies = slgRallyService.countPlayerActiveRallies(slgRemoveCityForMigrateAsk.playerId)
            if (activeTroops > 0 || activeRallies > 0) {
                return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.SlgMigrateHasMarch).build()
            }
        }
        // 2. 定位原主城所属分块并同步通知该 RegionActor 摘城
        val city = state.playerId2CityObjMap[slgRemoveCityForMigrateAsk.playerId]
            ?: return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrOk).build()
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer>(
            SlgRegionActorId(slgRemoveCityForMigrateAsk.mapId, city.regionX, city.regionY),
            slgRemoveCityForMigrateAsk,
        ) ?: return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        // 3. 摘城成功后同步清理权威状态与无锁只读投影
        if (answer.code == ErrorCode.ErrOk) {
            removeCityFromStateAndProjection(state, slgRemoveCityForMigrateAsk.playerId, city._id)
        }
        return answer
    }

    /*
     功能：SlgWorldCoordActor 串行切换原服主城跨服保护虚影态。
     */
    suspend fun handleToggleCrossShadow(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgToggleCrossShadowAsk: SlgToggleCrossShadowAsk,
    ): SlgToggleCrossShadowAnswer {
        // 1. 定位玩家主城并同步调用所属 RegionActor 切换跨服虚影状态
        val state = slgWorldCoordActor.state
        val city = state.playerId2CityObjMap[slgToggleCrossShadowAsk.playerId]
            ?: return SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgToggleCrossShadowAsk, SlgToggleCrossShadowAnswer>(
            SlgRegionActorId(slgToggleCrossShadowAsk.mapId, city.regionX, city.regionY),
            slgToggleCrossShadowAsk,
        ) ?: return SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        // 2. 切换成功后更新主城权威快照与只读投影
        if (answer.code == ErrorCode.ErrOk) {
            putCityInStateAndProjection(state, city.copy(crossShadow = slgToggleCrossShadowAsk.shadowOn))
        }
        return answer
    }

    /*
     功能：SlgWorldCoordActor 串行执行随机或定点迁城（支持同分块迁城与跨分块先建后摘组合迁城）。
     */
    suspend fun handleRelocateCity(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgRelocateCityAsk: SlgRelocateCityAsk,
    ): SlgRelocateCityAnswer {
        // 1. 校验未停服与原主城存在，并解析随机或定点目标分块坐标
        val state = slgWorldCoordActor.state
        if (state.shuttingDown) {
            return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val city = state.playerId2CityObjMap[slgRelocateCityAsk.playerId]
            ?: return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
        val (targetRegionX, targetRegionY) = if (slgRelocateCityAsk.relocateMode == 2) {
            slgRegionService.resolveRegionCoord(slgRelocateCityAsk.targetX, slgRelocateCityAsk.targetY)
        } else {
            val outer = pickSpawnRegions(city.homeSectorId, 0)
            outer[Random.nextInt(outer.size)]
        }
        // 2. 同分块迁城直接委托原 RegionActor 原地更新并同步主城投影
        if (targetRegionX == city.regionX && targetRegionY == city.regionY) {
            val answer = actorManagerService.callProto<SlgRegionActorId, SlgRelocateCityAsk, SlgRelocateCityAnswer>(
                SlgRegionActorId(slgRelocateCityAsk.mapId, city.regionX, city.regionY),
                slgRelocateCityAsk,
            ) ?: return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
            if (answer.code == ErrorCode.ErrOk) {
                putCityInStateAndProjection(state, city.copy(x = answer.newX, y = answer.newY))
            }
            return answer
        }

        // 3. 跨分块迁城采用「先在新分块复用 ID 落城 -> 再从旧分块摘除内存 -> 更新全局索引投影」
        // 跨分块迁城：复用原 city._id 在新分块落城并原地原子覆盖 MongoDB（避免唯一索引 E11000 冲突），成功后再从旧分块内存摘除
        val spawnAskBuilder = SlgSpawnCityAsk.newBuilder()
            .setMapId(slgRelocateCityAsk.mapId)
            .setPlayerId(slgRelocateCityAsk.playerId)
            .setNickname(city.ownerName)
            .setCastleLevel(city.level)
            .setPower(city.power)
            .setGuildId(city.guildId)
            .setGuildName(city.guildName)
            .setHomeSectorId(city.homeSectorId)
            .setShieldEndTimeMs(city.shieldEndTimeMs)
            .setWallHp(city.wallHp)
            .setMaxWallHp(city.maxWallHp)
            .setReuseCityObjId(city._id)
        if (slgRelocateCityAsk.relocateMode == 2) {
            spawnAskBuilder
                .setPreferredX(slgRelocateCityAsk.targetX)
                .setPreferredY(slgRelocateCityAsk.targetY)
                .setUsePreferredPos(true)
        }
        val spawned = actorManagerService.callProto<SlgRegionActorId, SlgSpawnCityAsk, SlgSpawnCityAnswer>(
            SlgRegionActorId(slgRelocateCityAsk.mapId, targetRegionX, targetRegionY),
            spawnAskBuilder.build(),
        )
        if (spawned == null || spawned.code != ErrorCode.ErrOk) {
            return SlgRelocateCityAnswer.newBuilder().setCode(spawned?.code ?: ErrorCode.SlgTileBlocked).build()
        }
        actorManagerService.callProto<SlgRegionActorId, SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer>(
            SlgRegionActorId(slgRelocateCityAsk.mapId, city.regionX, city.regionY),
            SlgRemoveCityForMigrateAsk.newBuilder()
                .setMapId(slgRelocateCityAsk.mapId)
                .setPlayerId(slgRelocateCityAsk.playerId)
                .setForceRemove(true)
                .setSkipDbDelete(true)
                .build(),
        )
        state.objId2RegionPairMap.remove(city._id)
        objId2RegionPairReadMap.remove(city._id)
        val movedCity = city.copy(
            _id = spawned.cityObjId,
            regionX = targetRegionX,
            regionY = targetRegionY,
            x = spawned.x,
            y = spawned.y,
        )
        putMapObjInStateAndProjection(state, movedCity)
        return SlgRelocateCityAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setNewX(movedCity.x)
            .setNewY(movedCity.y)
            .build()
    }

    /*
     功能：SlgWorldCoordActor 串行同步主城等级、战力、护盾与联盟归属变更，并同步刷新该玩家跨分块在途部队的联盟归属。
     */
    suspend fun handleSyncCityState(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgSyncCityStateAsk: SlgSyncCityStateAsk,
    ): SlgSyncCityStateAnswer {
        // 1. 定位主城、构造更新后快照并同步通知主城所在 RegionActor
        val state = slgWorldCoordActor.state
        val city = state.playerId2CityObjMap[slgSyncCityStateAsk.playerId]
            ?: return SlgSyncCityStateAnswer.newBuilder().setOk(false).build()
        val guildChanged = city.guildId != slgSyncCityStateAsk.guildId || city.guildName != slgSyncCityStateAsk.guildName
        val updated = city.copy(
            level = slgSyncCityStateAsk.castleLevel.coerceAtLeast(1),
            power = slgSyncCityStateAsk.power,
            guildId = slgSyncCityStateAsk.guildId,
            guildName = slgSyncCityStateAsk.guildName,
            shieldEndTimeMs = slgSyncCityStateAsk.shieldEndTimeMs,
            wallHp = slgSyncCityStateAsk.wallHp,
            maxWallHp = slgSyncCityStateAsk.maxWallHp,
        )
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgSyncCityStateAsk, SlgSyncCityStateAnswer>(
            SlgRegionActorId(slgSyncCityStateAsk.mapId, city.regionX, city.regionY),
            slgSyncCityStateAsk,
        ) ?: return SlgSyncCityStateAnswer.newBuilder().setOk(false).build()
        // 2. 更新主城只读投影；若联盟归属发生变化则异步广播至该玩家在途部队所在的其他分块
        if (answer.ok) {
            putCityInStateAndProjection(state, updated)
            if (guildChanged) {
                val cityRegion = city.regionX to city.regionY
                val extraTroopRegions = state.playerId2TroopIdSetMap[slgSyncCityStateAsk.playerId]
                    .orEmpty()
                    .mapNotNull { state.troopId2RegionPairMap[it] }
                    .filter { it != cityRegion }
                    .toSet()
                for ((regionX, regionY) in extraTroopRegions) {
                    actorManagerService.postProto(
                        SlgRegionActorId(slgSyncCityStateAsk.mapId, regionX, regionY),
                        slgSyncCityStateAsk,
                    )
                }
            }
        }
        return answer
    }

    /*
     功能：SlgWorldCoordActor 串行放置联盟旗帜/要塞并登记联盟疆域中心。
     */
    suspend fun handleBuildGuildFlag(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgBuildGuildFlagAsk: SlgBuildGuildFlagAsk,
    ): SlgBuildGuildFlagAnswer {
        // 1. 校验未停服并委托目标坐标所属 RegionActor 放置联盟旗帜/要塞
        val state = slgWorldCoordActor.state
        if (state.shuttingDown) {
            return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val (regionX, regionY) = slgRegionService.resolveRegionCoord(slgBuildGuildFlagAsk.x, slgBuildGuildFlagAsk.y)
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgBuildGuildFlagAsk, SlgBuildGuildFlagAnswer>(
            SlgRegionActorId(slgBuildGuildFlagAsk.mapId, regionX, regionY),
            slgBuildGuildFlagAsk,
        ) ?: return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        // 2. 放置成功后登记实体分块索引与联盟疆域中心只读投影
        if (answer.code == ErrorCode.ErrOk && slgBuildGuildFlagAsk.guildId > 0L) {
            val regionPair = regionX to regionY
            state.objId2RegionPairMap[answer.objId] = regionPair
            objId2RegionPairReadMap[answer.objId] = regionPair
            val center = slgBuildGuildFlagAsk.guildName to SlgTilePoint(slgBuildGuildFlagAsk.x, slgBuildGuildFlagAsk.y)
            state.guildId2TerritoryCenterMap[slgBuildGuildFlagAsk.guildId] = center
            guildId2TerritoryCenterReadMap[slgBuildGuildFlagAsk.guildId] = center
        }
        return answer
    }

    /*
     功能：SlgWorldCoordActor 串行执行 KvK 赛终分批清场返乡（与正常迁城/摘城严格串行互斥）。
     */
    suspend fun handleAdminMapControl(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgAdminMapControlAsk: SlgAdminMapControlAsk,
    ): SlgAdminMapControlAnswer {
        // 1. 采集当前世界协调器各项权威运行指标
        val state = slgWorldCoordActor.state
        val answerBuilder = SlgAdminMapControlAnswer.newBuilder()
            .setOk(true)
            .setCityCount(state.playerId2CityObjMap.size)
            .setTroopCount(state.troopId2RegionPairMap.size)
            .setBattleCount(slgBattleService.getActiveBattleCount())
            .setRallyCount(slgRallyService.getActiveRallyCount())
            .setWatcherCount(state.watcherPlayerIdSet.size)
        // 2. action=3 时按批次上限串行执行强制摘城清场并记录返乡玩家列表
        if (slgAdminMapControlAsk.action == 3) {
            val limit = slgAdminMapControlAsk.batchLimit.coerceIn(1, 500)
            val targets = state.playerId2CityObjMap.keys.take(limit)
            for (playerId in targets) {
                handleRemoveCityForMigrate(
                    slgWorldCoordActor,
                    SlgRemoveCityForMigrateAsk.newBuilder()
                        .setMapId(slgAdminMapControlAsk.mapId)
                        .setPlayerId(playerId)
                        .setForceRemove(true)
                        .build(),
                )
                answerBuilder.addEvacuatedPlayerIds(playerId)
            }
            answerBuilder.setCityCount(state.playerId2CityObjMap.size)
            answerBuilder.setMessage("已分批清场返乡 ${targets.size} 名玩家")
        } else {
            answerBuilder.setMessage("地图运行正常")
        }
        return answerBuilder.build()
    }

    /*
     功能：SlgWorldCoordActor 串行处理部队分块索引增删改，并发布不可变 Set<Long> 快照到只读投影。
     */
    fun handleTroopIndexSync(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldTroopIndexSyncAsk: SlgWorldTroopIndexSyncAsk,
    ) {
        // 1. 移除模式下同步删除部队分块索引并刷新玩家在外部队不可变快照
        val state = slgWorldCoordActor.state
        if (slgWorldTroopIndexSyncAsk.remove) {
            state.troopId2RegionPairMap.remove(slgWorldTroopIndexSyncAsk.troopId)
            troopId2RegionPairReadMap.remove(slgWorldTroopIndexSyncAsk.troopId)
            if (slgWorldTroopIndexSyncAsk.ownerPlayerId > 0L) {
                val troopIdSet = state.playerId2TroopIdSetMap[slgWorldTroopIndexSyncAsk.ownerPlayerId]
                if (troopIdSet != null) {
                    troopIdSet.remove(slgWorldTroopIndexSyncAsk.troopId)
                    if (troopIdSet.isEmpty()) {
                        state.playerId2TroopIdSetMap.remove(slgWorldTroopIndexSyncAsk.ownerPlayerId)
                        playerId2TroopIdSetReadMap.remove(slgWorldTroopIndexSyncAsk.ownerPlayerId)
                    } else {
                        playerId2TroopIdSetReadMap[slgWorldTroopIndexSyncAsk.ownerPlayerId] = troopIdSet.toSet()
                    }
                }
            }
            return
        }
        // 2. 更新模式下写入最新所属分块坐标并发布更新后的玩家部队集合快照
        val regionPair = slgWorldTroopIndexSyncAsk.regionX to slgWorldTroopIndexSyncAsk.regionY
        state.troopId2RegionPairMap[slgWorldTroopIndexSyncAsk.troopId] = regionPair
        troopId2RegionPairReadMap[slgWorldTroopIndexSyncAsk.troopId] = regionPair
        if (slgWorldTroopIndexSyncAsk.ownerPlayerId > 0L) {
            val troopIdSet = state.playerId2TroopIdSetMap.computeIfAbsent(slgWorldTroopIndexSyncAsk.ownerPlayerId) { linkedSetOf() }
            if (troopIdSet.add(slgWorldTroopIndexSyncAsk.troopId) || !playerId2TroopIdSetReadMap.containsKey(slgWorldTroopIndexSyncAsk.ownerPlayerId)) {
                playerId2TroopIdSetReadMap[slgWorldTroopIndexSyncAsk.ownerPlayerId] = troopIdSet.toSet()
            }
        }
    }

    /*
     功能：SlgWorldCoordActor 串行维护静态实体路由索引并同步只读投影。
     */
    fun handleObjIndexSync(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldObjIndexSyncAsk: SlgWorldObjIndexSyncAsk,
    ) {
        val state = slgWorldCoordActor.state
        if (slgWorldObjIndexSyncAsk.remove) {
            state.objId2RegionPairMap.remove(slgWorldObjIndexSyncAsk.objId)
            objId2RegionPairReadMap.remove(slgWorldObjIndexSyncAsk.objId)
        } else {
            val regionPair = slgWorldObjIndexSyncAsk.regionX to slgWorldObjIndexSyncAsk.regionY
            state.objId2RegionPairMap[slgWorldObjIndexSyncAsk.objId] = regionPair
            objId2RegionPairReadMap[slgWorldObjIndexSyncAsk.objId] = regionPair
        }
    }

    /*
     功能：SlgWorldCoordActor 串行维护大地图在线视口观察者集合并同步只读投影。
     */
    fun handleWatcherSync(
        slgWorldCoordActor: SlgWorldCoordActor,
        slgWorldWatcherSyncAsk: SlgWorldWatcherSyncAsk,
    ) {
        val state = slgWorldCoordActor.state
        if (slgWorldWatcherSyncAsk.remove) {
            state.watcherPlayerIdSet.remove(slgWorldWatcherSyncAsk.playerId)
            watcherPlayerIdReadMap.remove(slgWorldWatcherSyncAsk.playerId)
        } else {
            state.watcherPlayerIdSet.add(slgWorldWatcherSyncAsk.playerId)
            watcherPlayerIdReadMap[slgWorldWatcherSyncAsk.playerId] = true
        }
    }

    // ==================== 高频无锁只读与 O(1) 路由方法（直读不可变投影，不抢 WorldCoordActor 邮箱） ====================

    /*
     功能：无锁只读校验玩家在本图是否存在活跃在外部队或集结（写前最终强校验会在 SlgWorldCoordActor 内再次串行确认）。
     */
    fun checkPlayerBusy(slgCheckPlayerBusyAsk: SlgCheckPlayerBusyAsk): SlgCheckPlayerBusyAnswer {
        val activeTroops = playerId2TroopIdSetReadMap[slgCheckPlayerBusyAsk.playerId]?.size ?: 0
        val activeRallies = slgRallyService.countPlayerActiveRallies(slgCheckPlayerBusyAsk.playerId)
        return SlgCheckPlayerBusyAnswer.newBuilder()
            .setActiveTroopCount(activeTroops)
            .setActiveRallyCount(activeRallies)
            .build()
    }

    /*
     功能：多 Region 扇出视口订阅与无极缩放 LOD 汇总（zoomLod=2 附带全图宏观战略沙盘摘要）。
     */
    suspend fun subscribeViewport(slgSubscribeViewportAsk: SlgSubscribeViewportAsk): SlgSubscribeViewportAnswer {
        // 1. 首次订阅时异步登记全局观察者，并计算视口及 ±10 格缓冲覆盖的分块范围
        if (!watcherPlayerIdReadMap.containsKey(slgSubscribeViewportAsk.playerId)) {
            actorManagerService.postProto(
                SlgWorldCoordActorId(slgSubscribeViewportAsk.mapId),
                SlgWorldWatcherSyncAsk.newBuilder()
                    .setMapId(slgSubscribeViewportAsk.mapId)
                    .setPlayerId(slgSubscribeViewportAsk.playerId)
                    .setRemove(false)
                    .build(),
            )
        }
        val gridCount = SlgConfigModule.regionGridCount
        val regionSize = SlgConfigModule.regionSize
        val minRegionX = ((slgSubscribeViewportAsk.minX - 10) / regionSize).coerceIn(0, gridCount - 1)
        val maxRegionX = ((slgSubscribeViewportAsk.maxX + 10) / regionSize).coerceIn(0, gridCount - 1)
        val minRegionY = ((slgSubscribeViewportAsk.minY - 10) / regionSize).coerceIn(0, gridCount - 1)
        val maxRegionY = ((slgSubscribeViewportAsk.maxY + 10) / regionSize).coerceIn(0, gridCount - 1)

        // 2. 扇出调用覆盖范围内的全部 RegionActor 并按 ID 去重合并视口快照
        val mergedSnapshot = SlgViewportSnapshotPush.newBuilder()
            .setMapId(slgSubscribeViewportAsk.mapId)
            .setMapSize(SlgConfigModule.mapSize)
            .setServerTimeMs(GameClock.nowMillis())
        val seenObjIds = HashSet<Long>()
        val seenTroopIds = HashSet<Long>()
        val seenLineIds = HashSet<Long>()

        for (regionY in minRegionY..maxRegionY) {
            for (regionX in minRegionX..maxRegionX) {
                val part = actorManagerService.callProto<SlgRegionActorId, SlgSubscribeViewportAsk, SlgSubscribeViewportAnswer>(
                    SlgRegionActorId(slgSubscribeViewportAsk.mapId, regionX, regionY),
                    slgSubscribeViewportAsk,
                ) ?: continue
                for (mapObjBrief in part.snapshot.objsList) {
                    if (seenObjIds.add(mapObjBrief.objId)) {
                        mergedSnapshot.addObjs(mapObjBrief)
                    }
                }
                for (troop in part.snapshot.troopsList) {
                    if (seenTroopIds.add(troop.troopId)) {
                        mergedSnapshot.addTroops(troop)
                    }
                }
                for (line in part.snapshot.linesList) {
                    if (seenLineIds.add(line.troopId)) {
                        mergedSnapshot.addLines(line)
                    }
                }
            }
        }

        // 3. 封装视口快照回包，缩放至宏观层（LOD>=2）时附带全图战略沙盘数据
        val answerBuilder = SlgSubscribeViewportAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setSnapshot(mergedSnapshot.build())
        if (slgSubscribeViewportAsk.zoomLod >= 2) {
            answerBuilder.setMacro(buildMacroMapPush(slgSubscribeViewportAsk.mapId, slgSubscribeViewportAsk.playerId))
        }
        return answerBuilder.build()
    }

    /*
     功能：注销指定玩家在全部 Region 的视口订阅，并异步通知 SlgWorldCoordActor 移除观察者。
     */
    fun unsubscribeViewport(slgUnsubscribeViewportAsk: SlgUnsubscribeViewportAsk): SlgUnsubscribeViewportAnswer {
        actorManagerService.postProto(
            SlgWorldCoordActorId(slgUnsubscribeViewportAsk.mapId),
            SlgWorldWatcherSyncAsk.newBuilder()
                .setMapId(slgUnsubscribeViewportAsk.mapId)
                .setPlayerId(slgUnsubscribeViewportAsk.playerId)
                .setRemove(true)
                .build(),
        )
        val gridCount = SlgConfigModule.regionGridCount
        for (regionY in 0 until gridCount) {
            for (regionX in 0 until gridCount) {
                actorManagerService.postProto(
                    SlgRegionActorId(slgUnsubscribeViewportAsk.mapId, regionX, regionY),
                    slgUnsubscribeViewportAsk,
                )
            }
        }
        return SlgUnsubscribeViewportAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：按 objId 优先无锁直读路由投影定位所属 Region 并返回静态实体详情（未命中时兜底扫描并异步补录索引）。
     */
    suspend fun getObjDetail(slgGetObjDetailAsk: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        // 1. 优先通过实体路由投影直接命中所属 RegionActor 查询详情
        val regionPair = objId2RegionPairReadMap[slgGetObjDetailAsk.objId]
        if (regionPair != null) {
            val answer = actorManagerService.callProto<SlgRegionActorId, SlgGetObjDetailAsk, SlgGetObjDetailAnswer>(
                SlgRegionActorId(slgGetObjDetailAsk.mapId, regionPair.first, regionPair.second),
                slgGetObjDetailAsk,
            )
            if (answer != null && answer.code == ErrorCode.ErrOk) {
                return answer
            }
        }
        // 2. 路由未命中时兜底扫描其余分块，找到后异步补录实体分块索引
        val gridCount = SlgConfigModule.regionGridCount
        for (regionY in 0 until gridCount) {
            for (regionX in 0 until gridCount) {
                if (regionPair != null && regionPair.first == regionX && regionPair.second == regionY) continue
                val answer = actorManagerService.callProto<SlgRegionActorId, SlgGetObjDetailAsk, SlgGetObjDetailAnswer>(
                    SlgRegionActorId(slgGetObjDetailAsk.mapId, regionX, regionY),
                    slgGetObjDetailAsk,
                )
                if (answer != null && answer.code == ErrorCode.ErrOk) {
                    actorManagerService.postProto(
                        SlgWorldCoordActorId(slgGetObjDetailAsk.mapId),
                        SlgWorldObjIndexSyncAsk.newBuilder()
                            .setMapId(slgGetObjDetailAsk.mapId)
                            .setObjId(slgGetObjDetailAsk.objId)
                            .setRegionX(regionX)
                            .setRegionY(regionY)
                            .setRemove(false)
                            .build(),
                    )
                    return answer
                }
            }
        }
        return SlgGetObjDetailAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
    }

    /*
     功能：雷达搜索周边匹配目标（由近及远排序 + Caffeine 记录近期已搜目标实现连续点击轮询，超时或轮询一圈后自动重新命中最近目标）。
     */
    suspend fun searchMapObj(slgSearchMapObjAsk: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        // 1. 获取并清理玩家按「地图+类型+等级」隔离的 Caffeine 搜索轮询历史缓存
        val visitedCache = if (slgSearchMapObjAsk.playerId > 0L) {
            val scopeKey = SearchHistoryScopeKey(
                playerId = slgSearchMapObjAsk.playerId,
                mapId = slgSearchMapObjAsk.mapId,
                objType = slgSearchMapObjAsk.objTypeValue,
                level = slgSearchMapObjAsk.level,
            )
            playerSearchHistoryCache.get(scopeKey) {
                Caffeine.newBuilder()
                    .maximumSize(SEARCH_HISTORY_MAX_PER_SCOPE)
                    .expireAfterWrite(SEARCH_HISTORY_EXPIRE_SECONDS, TimeUnit.SECONDS)
                    .ticker(searchCacheTicker)
                    .build()
            }
        } else {
            null
        }
        visitedCache?.cleanUp()

        // 2. 合并短期已搜目标与请求显式排除集合，执行优先近距剪枝搜索
        val excludeIds = LinkedHashSet<Long>()
        if (visitedCache != null) {
            excludeIds.addAll(visitedCache.asMap().keys)
        }
        if (slgSearchMapObjAsk.excludeObjIdsCount > 0) {
            excludeIds.addAll(slgSearchMapObjAsk.excludeObjIdsList)
        }

        var result = findBestSearchTarget(slgSearchMapObjAsk, excludeIds)
        // 3. 若本轮全部已轮询完毕则清空历史重头搜索，并记录本次命中目标供下次轮询排除
        if (!result.found && excludeIds.isNotEmpty()) {
            // 附近全部匹配目标本轮已轮询完毕：重置该玩家此类型搜索历史，重新从最近目标开始新一轮轮询
            visitedCache?.invalidateAll()
            val fallbackExcludes = if (slgSearchMapObjAsk.excludeObjIdsCount > 0) {
                slgSearchMapObjAsk.excludeObjIdsList.toSet()
            } else {
                emptySet()
            }
            result = findBestSearchTarget(slgSearchMapObjAsk, fallbackExcludes)
            if (!result.found && fallbackExcludes.isNotEmpty()) {
                result = findBestSearchTarget(slgSearchMapObjAsk, emptySet())
            }
        }
        if (result.found && result.hasTarget() && result.target.objId > 0L) {
            visitedCache?.put(result.target.objId, true)
        }
        return result
    }

    private suspend fun findBestSearchTarget(
        slgSearchMapObjAsk: SlgSearchMapObjAsk,
        excludeIds: Set<Long>,
    ): SlgSearchMapObjAnswer {
        // 1. 计算全图各分块到搜索原点的最短下界距离并按由近及远排序
        val regionSize = SlgConfigModule.regionSize
        val gridCount = SlgConfigModule.regionGridCount
        val regionOrder = ArrayList<Triple<Int, Int, Double>>(gridCount * gridCount)
        for (regionY in 0 until gridCount) {
            for (regionX in 0 until gridCount) {
                val minDistance = minDistToRegion(slgSearchMapObjAsk.originX, slgSearchMapObjAsk.originY, regionX, regionY, regionSize)
                regionOrder.add(Triple(regionX, regionY, minDistance))
            }
        }
        regionOrder.sortBy { it.third }

        // 2. 按距离序逐块查询并做距离下界精确剪枝，选出全局最优候选目标
        val regionAsk = slgSearchMapObjAsk.toBuilder()
            .clearExcludeObjIds()
            .addAllExcludeObjIds(excludeIds)
            .build()

        var bestTarget: SlgMapObjBrief? = null
        var bestOccupied = false
        var bestDistanceSquared = Long.MAX_VALUE
        var bestDistance = Double.MAX_VALUE

        for ((regionX, regionY, regionMinDistance) in regionOrder) {
            // 若已命中非占矿最优目标，且后续所有分块到原点的数学最短距离均大于当前最优距离，则精确剪枝
            if (bestTarget != null && !bestOccupied && regionMinDistance > bestDistance) {
                break
            }
            val part = actorManagerService.callProto<SlgRegionActorId, SlgSearchMapObjAsk, SlgSearchMapObjAnswer>(
                SlgRegionActorId(slgSearchMapObjAsk.mapId, regionX, regionY),
                regionAsk,
            ) ?: continue
            if (!part.found || !part.hasTarget()) {
                continue
            }
            val candidate = part.target
            val dx = (candidate.x - slgSearchMapObjAsk.originX).toLong()
            val dy = (candidate.y - slgSearchMapObjAsk.originY).toLong()
            val distanceSquared = dx * dx + dy * dy
            val better = bestTarget == null || isBetterSearchCandidate(
                candidateOccupied = part.targetOccupied,
                candidateDistanceSquared = distanceSquared,
                candidateLevel = candidate.level,
                candidateObjId = candidate.objId,
                bestOccupied = bestOccupied,
                bestDistanceSquared = bestDistanceSquared,
                bestLevel = bestTarget.level,
                bestObjId = bestTarget.objId,
            )
            if (better) {
                bestTarget = candidate
                bestOccupied = part.targetOccupied
                bestDistanceSquared = distanceSquared
                bestDistance = hypot(dx.toDouble(), dy.toDouble())
            }
        }
        // 3. 封装最优命中结果或未找到回包
        return if (bestTarget != null) {
            SlgSearchMapObjAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setFound(true)
                .setTarget(bestTarget)
                .setTargetOccupied(bestOccupied)
                .build()
        } else {
            SlgSearchMapObjAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setFound(false)
                .build()
        }
    }

    private fun minDistToRegion(originX: Int, originY: Int, regionX: Int, regionY: Int, regionSize: Int): Double {
        // 1. 计算目标分块对应的世界坐标矩形边界
        val minX = regionX * regionSize
        val maxX = minX + regionSize - 1
        val minY = regionY * regionSize
        val maxY = minY + regionSize - 1
        // 2. 分别求原点到矩形 X/Y 轴区间外的最近偏移量并返回欧氏距离
        val dx = when {
            originX < minX -> (minX - originX).toDouble()
            originX > maxX -> (originX - maxX).toDouble()
            else -> 0.0
        }
        val dy = when {
            originY < minY -> (minY - originY).toDouble()
            originY > maxY -> (originY - maxY).toDouble()
            else -> 0.0
        }
        return hypot(dx, dy)
    }

    private fun isBetterSearchCandidate(
        candidateOccupied: Boolean,
        candidateDistanceSquared: Long,
        candidateLevel: Int,
        candidateObjId: Long,
        bestOccupied: Boolean,
        bestDistanceSquared: Long,
        bestLevel: Int,
        bestObjId: Long,
    ): Boolean {
        // 1. 优先选择未被占用的空闲目标
        if (candidateOccupied != bestOccupied) {
            return !candidateOccupied
        }
        // 2. 其次按距离平方由近及远排序
        if (candidateDistanceSquared != bestDistanceSquared) {
            return candidateDistanceSquared < bestDistanceSquared
        }
        // 3. 距离相同时优先等级高、objId 小的稳定顺序
        if (candidateLevel != bestLevel) {
            return candidateLevel > bestLevel
        }
        return candidateObjId < bestObjId
    }

    private data class SearchHistoryScopeKey(
        val playerId: Long,
        val mapId: Int,
        val objType: Int,
        val level: Int,
    )

    companion object {
        private const val SEARCH_HISTORY_EXPIRE_SECONDS = 90L
        private const val SEARCH_HISTORY_MAX_PER_SCOPE = 32L
    }

    /*
     功能：创建一条出征部队并路由至出发分块（成功后经 SlgWorldCoordActor 同步写穿索引，保障出征后立即改道/加速必命中）。
     */
    suspend fun createMarch(slgCreateMarchAsk: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        // 1. 校验未停服并将出征请求路由至出发坐标所属 RegionActor
        if (shuttingDown.get()) {
            return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val (regionX, regionY) = slgRegionService.resolveRegionCoord(slgCreateMarchAsk.fromX, slgCreateMarchAsk.fromY)
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgCreateMarchAsk, SlgCreateMarchAnswer>(
            SlgRegionActorId(slgCreateMarchAsk.mapId, regionX, regionY),
            slgCreateMarchAsk,
        ) ?: return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        // 2. 出征成功后同步写穿部队分块路由索引，确保后续改道/加速立即可查
        if (answer.code == ErrorCode.ErrOk && answer.hasTroop() && answer.troop.troopId > 0L) {
            actorManagerService.callProto<SlgWorldCoordActorId, SlgWorldTroopIndexSyncAsk, SlgWorldTroopIndexSyncAnswer>(
                SlgWorldCoordActorId(slgCreateMarchAsk.mapId),
                SlgWorldTroopIndexSyncAsk.newBuilder()
                    .setMapId(slgCreateMarchAsk.mapId)
                    .setTroopId(answer.troop.troopId)
                    .setOwnerPlayerId(slgCreateMarchAsk.playerId)
                    .setRegionX(regionX)
                    .setRegionY(regionY)
                    .setRemove(false)
                    .build(),
            )
        }
        return answer
    }

    /*
     功能：路由自由行军中途改道或战中拉扯至部队当前所在分块（无锁读投影，若恰逢跨区交接微秒窗口则自动向相邻分块兜底）。
     */
    suspend fun redirectMarch(slgRedirectMarchAsk: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        // 1. 通过部队路由投影直发目标所属 RegionActor 执行中途改道
        val regionPair = troopId2RegionPairReadMap[slgRedirectMarchAsk.request.troopId]
            ?: return SlgRedirectMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        val direct = actorManagerService.callProto<SlgRegionActorId, SlgRedirectMarchAsk, SlgRedirectMarchAnswer>(
            SlgRegionActorId(slgRedirectMarchAsk.mapId, regionPair.first, regionPair.second),
            slgRedirectMarchAsk,
        )
        if (direct != null && direct.code != ErrorCode.SlgTroopNotFound) {
            return direct
        }
        // 2. 若恰逢跨分块交接窗口未命中，依次探测相邻八分块兜底
        for ((neighborRegionX, neighborRegionY) in neighborRegions(regionPair.first, regionPair.second)) {
            val retry = actorManagerService.callProto<SlgRegionActorId, SlgRedirectMarchAsk, SlgRedirectMarchAnswer>(
                SlgRegionActorId(slgRedirectMarchAsk.mapId, neighborRegionX, neighborRegionY),
                slgRedirectMarchAsk,
            )
            if (retry != null && retry.code != ErrorCode.SlgTroopNotFound) {
                return retry
            }
        }
        return direct ?: SlgRedirectMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
    }

    /*
     功能：路由行军加速至部队当前所在分块（无锁读投影，若恰逢跨区交接窗口则自动邻区兜底）。
     */
    suspend fun speedupMarch(slgSpeedupMarchAsk: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        // 1. 通过部队路由投影直发目标所属 RegionActor 执行行军加速
        val regionPair = troopId2RegionPairReadMap[slgSpeedupMarchAsk.troopId]
            ?: return SlgSpeedupMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        val direct = actorManagerService.callProto<SlgRegionActorId, SlgSpeedupMarchAsk, SlgSpeedupMarchAnswer>(
            SlgRegionActorId(slgSpeedupMarchAsk.mapId, regionPair.first, regionPair.second),
            slgSpeedupMarchAsk,
        )
        if (direct != null && direct.code != ErrorCode.SlgTroopNotFound) {
            return direct
        }
        // 2. 若恰逢跨分块交接窗口未命中，依次探测相邻八分块兜底
        for ((neighborRegionX, neighborRegionY) in neighborRegions(regionPair.first, regionPair.second)) {
            val retry = actorManagerService.callProto<SlgRegionActorId, SlgSpeedupMarchAsk, SlgSpeedupMarchAnswer>(
                SlgRegionActorId(slgSpeedupMarchAsk.mapId, neighborRegionX, neighborRegionY),
                slgSpeedupMarchAsk,
            )
            if (retry != null && retry.code != ErrorCode.SlgTroopNotFound) {
                return retry
            }
        }
        return direct ?: SlgSpeedupMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
    }

    /*
     功能：路由撤军/脱战至部队当前所在分块（无锁读投影，若恰逢跨区交接窗口则自动邻区兜底）。
     */
    suspend fun recallMarch(slgRecallMarchAsk: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        // 1. 通过部队路由投影直发目标所属 RegionActor 执行撤军/脱战
        val regionPair = troopId2RegionPairReadMap[slgRecallMarchAsk.troopId]
            ?: return SlgRecallMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        val direct = actorManagerService.callProto<SlgRegionActorId, SlgRecallMarchAsk, SlgRecallMarchAnswer>(
            SlgRegionActorId(slgRecallMarchAsk.mapId, regionPair.first, regionPair.second),
            slgRecallMarchAsk,
        )
        if (direct != null && direct.code != ErrorCode.SlgTroopNotFound) {
            return direct
        }
        // 2. 若恰逢跨分块交接窗口未命中，依次探测相邻八分块兜底
        for ((neighborRegionX, neighborRegionY) in neighborRegions(regionPair.first, regionPair.second)) {
            val retry = actorManagerService.callProto<SlgRegionActorId, SlgRecallMarchAsk, SlgRecallMarchAnswer>(
                SlgRegionActorId(slgRecallMarchAsk.mapId, neighborRegionX, neighborRegionY),
                slgRecallMarchAsk,
            )
            if (retry != null && retry.code != ErrorCode.SlgTroopNotFound) {
                return retry
            }
        }
        return direct ?: SlgRecallMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
    }

    /*
     功能：路由高速斥候侦查至出发分块。
     */
    suspend fun createScout(slgCreateScoutAsk: SlgCreateScoutAsk): SlgCreateScoutAnswer {
        if (shuttingDown.get()) {
            return SlgCreateScoutAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val (regionX, regionY) = slgRegionService.resolveRegionCoord(slgCreateScoutAsk.fromX, slgCreateScoutAsk.fromY)
        return actorManagerService.callProto<SlgRegionActorId, SlgCreateScoutAsk, SlgCreateScoutAnswer>(
            SlgRegionActorId(slgCreateScoutAsk.mapId, regionX, regionY),
            slgCreateScoutAsk,
        ) ?: SlgCreateScoutAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：无锁只读查询本图帝国王座、关隘与圣坛占领归属信息。
     */
    fun getWonderInfo(slgGetWonderInfoAsk: SlgGetWonderInfoAsk): SlgGetWonderInfoAnswer {
        // 1. 初始化王座与战略据点查询回包构建器
        val responseBuilder = SlgWonderInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setMapId(slgGetWonderInfoAsk.mapId)
        // 2. 遍历战略据点只读投影，提取帝国王座国王信息并组装全部据点列表
        for (node in objId2StrategicNodeReadMap.values) {
            if (node.objType == ESlgMapObjType.wonder) {
                responseBuilder.setKingPlayerId(node.ownerPlayerId)
                responseBuilder.setKingNickname(node.ownerName)
                responseBuilder.setKingGuildId(node.guildId)
                responseBuilder.setKingGuildName(node.guildName)
                responseBuilder.setOccupyStartMs(node.occupyStartMs)
            }
            responseBuilder.addNodes(
                SlgStrategicNode.newBuilder()
                    .setObjId(node._id)
                    .setObjType(SlgMapObjType.forNumber(node.objType) ?: SlgMapObjType.SlgMapObjUnknown)
                    .setName(node.name)
                    .setX(node.x)
                    .setY(node.y)
                    .setOwnerGuildId(node.guildId)
                    .setOwnerGuildName(node.guildName)
                    .build(),
            )
        }
        return SlgGetWonderInfoAnswer.newBuilder().setResponse(responseBuilder.build()).build()
    }

    // ==================== 内部辅助方法（权威态与只读投影同步） ====================

    private fun rebuildReadProjectionsFromState(state: SlgWorldCoordActorState) {
        // 1. 全量重建主城（按玩家与按实体双键）及实体分块路由投影
        playerId2CityObjReadMap.clear()
        playerId2CityObjReadMap.putAll(state.playerId2CityObjMap)

        objId2CityObjReadMap.clear()
        for (city in state.playerId2CityObjMap.values) {
            objId2CityObjReadMap[city._id] = city
        }

        objId2RegionPairReadMap.clear()
        objId2RegionPairReadMap.putAll(state.objId2RegionPairMap)

        // 2. 全量重建部队分块路由与玩家在外部队不可变集合投影
        troopId2RegionPairReadMap.clear()
        troopId2RegionPairReadMap.putAll(state.troopId2RegionPairMap)

        playerId2TroopIdSetReadMap.clear()
        for ((playerId, troopIdSet) in state.playerId2TroopIdSetMap) {
            if (troopIdSet.isNotEmpty()) {
                playerId2TroopIdSetReadMap[playerId] = troopIdSet.toSet()
            }
        }

        // 3. 全量重建战略据点、联盟疆域中心与大地图观察者投影
        objId2StrategicNodeReadMap.clear()
        objId2StrategicNodeReadMap.putAll(state.objId2StrategicNodeMap)

        guildId2TerritoryCenterReadMap.clear()
        guildId2TerritoryCenterReadMap.putAll(state.guildId2TerritoryCenterMap)

        watcherPlayerIdReadMap.clear()
        for (playerId in state.watcherPlayerIdSet) {
            watcherPlayerIdReadMap[playerId] = true
        }
    }

    private fun indexMapObjInState(state: SlgWorldCoordActorState, mapObj: DbSlgMapObj) {
        state.objId2RegionPairMap[mapObj._id] = mapObj.regionX to mapObj.regionY
        if (mapObj.objType == ESlgMapObjType.city && mapObj.ownerPlayerId > 0L) {
            state.playerId2CityObjMap[mapObj.ownerPlayerId] = mapObj
        }
        if (mapObj.objType in listOf(ESlgMapObjType.wonder, ESlgMapObjType.pass_gate, ESlgMapObjType.altar)) {
            state.objId2StrategicNodeMap[mapObj._id] = mapObj
        }
        if ((mapObj.objType == ESlgMapObjType.alliance_flag || mapObj.objType == ESlgMapObjType.alliance_fort) && mapObj.guildId > 0L) {
            state.guildId2TerritoryCenterMap[mapObj.guildId] = mapObj.guildName to SlgTilePoint(mapObj.x, mapObj.y)
        }
    }

    private fun putMapObjInStateAndProjection(state: SlgWorldCoordActorState, mapObj: DbSlgMapObj) {
        // 1. 先更新单写者权威状态内的分类索引
        indexMapObjInState(state, mapObj)
        // 2. 同步刷新实体路由、主城、战略据点与联盟疆域的无锁只读投影
        objId2RegionPairReadMap[mapObj._id] = mapObj.regionX to mapObj.regionY
        if (mapObj.objType == ESlgMapObjType.city && mapObj.ownerPlayerId > 0L) {
            playerId2CityObjReadMap[mapObj.ownerPlayerId] = mapObj
            objId2CityObjReadMap[mapObj._id] = mapObj
        }
        if (mapObj.objType in listOf(ESlgMapObjType.wonder, ESlgMapObjType.pass_gate, ESlgMapObjType.altar)) {
            objId2StrategicNodeReadMap[mapObj._id] = mapObj
        }
        if ((mapObj.objType == ESlgMapObjType.alliance_flag || mapObj.objType == ESlgMapObjType.alliance_fort) && mapObj.guildId > 0L) {
            guildId2TerritoryCenterReadMap[mapObj.guildId] = mapObj.guildName to SlgTilePoint(mapObj.x, mapObj.y)
        }
    }

    private fun putCityInStateAndProjection(state: SlgWorldCoordActorState, city: DbSlgMapObj) {
        state.playerId2CityObjMap[city.ownerPlayerId] = city
        playerId2CityObjReadMap[city.ownerPlayerId] = city
        objId2CityObjReadMap[city._id] = city
    }

    private fun removeCityFromStateAndProjection(state: SlgWorldCoordActorState, playerId: Long, cityObjId: Long) {
        state.playerId2CityObjMap.remove(playerId)
        playerId2CityObjReadMap.remove(playerId)
        objId2CityObjReadMap.remove(cityObjId)
        state.objId2RegionPairMap.remove(cityObjId)
        objId2RegionPairReadMap.remove(cityObjId)
    }

    private fun neighborRegions(regionX: Int, regionY: Int): List<Pair<Int, Int>> {
        // 1. 扫描当前分块周围 3×3 邻域（排除自身）
        val gridCount = SlgConfigModule.regionGridCount
        val neighbors = ArrayList<Pair<Int, Int>>(8)
        for (dy in -1..1) {
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                // 2. 过滤越界坐标后加入候选邻区列表
                val neighborRegionX = regionX + dx
                val neighborRegionY = regionY + dy
                if (neighborRegionX in 0 until gridCount && neighborRegionY in 0 until gridCount) {
                    neighbors.add(neighborRegionX to neighborRegionY)
                }
            }
        }
        return neighbors
    }

    private suspend fun ensureStrategicNodes(mapId: Int, allObjs: MutableList<DbSlgMapObj>) {
        // 1. 构建已存在实体坐标签名集与 9 处核心战略据点预设清单
        val existingTypes = allObjs.map { it.objType to (it.x to it.y) }.toSet()
        val presets = listOf(
            StrategicPreset(ESlgMapObjType.wonder, 1201, "苍穹帝国王座", 298, 298, 4, 25, 25000),
            StrategicPreset(ESlgMapObjType.pass_gate, 1001, "北境冰河关隘", 299, 212, 2, 15, 12000),
            StrategicPreset(ESlgMapObjType.pass_gate, 1002, "南境烈焰关隘", 299, 388, 2, 15, 12000),
            StrategicPreset(ESlgMapObjType.pass_gate, 1003, "西境疾风关隘", 212, 299, 2, 15, 12000),
            StrategicPreset(ESlgMapObjType.pass_gate, 1004, "东境圣盾关隘", 388, 299, 2, 15, 12000),
            StrategicPreset(ESlgMapObjType.altar, 1101, "战神圣坛", 180, 180, 2, 10, 8000),
            StrategicPreset(ESlgMapObjType.altar, 1102, "丰饶圣坛", 420, 180, 2, 10, 8000),
            StrategicPreset(ESlgMapObjType.altar, 1103, "疾行圣坛", 180, 420, 2, 10, 8000),
            StrategicPreset(ESlgMapObjType.altar, 1104, "睿智圣坛", 420, 420, 2, 10, 8000),
        )
        // 2. 缺失的据点自动补建、落库并追加至启动实体列表
        for (preset in presets) {
            if ((preset.objType to (preset.x to preset.y)) in existingTypes) {
                continue
            }
            val (regionX, regionY) = slgRegionService.resolveRegionCoord(preset.x, preset.y)
            val node = DbSlgMapObj(
                _id = idService.newSlgMapObjId(),
                mapId = mapId,
                regionX = regionX,
                regionY = regionY,
                objType = preset.objType,
                configId = preset.configId,
                x = preset.x,
                y = preset.y,
                footprint = preset.footprint,
                level = preset.level,
                name = preset.name,
                garrisonTroops = preset.garrison,
                maxGarrisonTroops = preset.garrison,
            )
            Db.dbSlgMapObj.replace(node)
            allObjs.add(node)
        }
    }

    private fun pickSpawnRegions(homeSectorId: Int, spawnZoneMode: Int): List<Pair<Int, Int>> {
        // 1. 跨服 KvK 阵营模式下按原服归属返回对应边角出生分块
        if (spawnZoneMode == 1) {
            return when (homeSectorId % 3) {
                1 -> listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1)
                2 -> listOf(5 to 0, 4 to 0, 5 to 1, 4 to 1)
                else -> listOf(2 to 5, 3 to 5, 1 to 5, 4 to 5)
            }
        }
        // 2. 本服常规模式下随机打乱最外圈资源带分块作为落城候选序列
        val outerRing = listOf(
            0 to 0, 1 to 0, 2 to 0, 3 to 0, 4 to 0, 5 to 0,
            0 to 5, 1 to 5, 2 to 5, 3 to 5, 4 to 5, 5 to 5,
            0 to 1, 0 to 2, 0 to 3, 0 to 4,
            5 to 1, 5 to 2, 5 to 3, 5 to 4,
        )
        return outerRing.shuffled()
    }

    private fun buildMacroMapPush(mapId: Int, playerId: Long): SlgMacroMapPush {
        // 1. 汇总各联盟疆域中心圆点
        val macroPushBuilder = SlgMacroMapPush.newBuilder()
            .setMapId(mapId)
            .setServerTimeMs(GameClock.nowMillis())
        for ((guildId, territoryPair) in guildId2TerritoryCenterReadMap) {
            macroPushBuilder.addTerritories(
                SlgMacroTerritory.newBuilder()
                    .setGuildId(guildId)
                    .setGuildName(territoryPair.first)
                    .setCenterX(territoryPair.second.x)
                    .setCenterY(territoryPair.second.y)
                    .setRadius(30)
                    .setHomeSectorId(1)
                    .build(),
            )
        }
        // 2. 汇总帝国王座、关隘与圣坛等战略热点坐标
        for (node in objId2StrategicNodeReadMap.values) {
            val hotspotType = when (node.objType) {
                ESlgMapObjType.wonder -> 1
                ESlgMapObjType.pass_gate -> 2
                else -> 3
            }
            macroPushBuilder.addHotspots(
                SlgMacroHotspot.newBuilder()
                    .setHotspotType(hotspotType)
                    .setX(node.x)
                    .setY(node.y)
                    .setLabel(node.name)
                    .setOwnerGuildId(node.guildId)
                    .build(),
            )
        }
        // 3. 叠加请求者自身主城锚点并返回全图宏观沙盘协议
        val myCity = playerId2CityObjReadMap[playerId]
        if (myCity != null) {
            macroPushBuilder.addHotspots(
                SlgMacroHotspot.newBuilder()
                    .setHotspotType(5)
                    .setX(myCity.x)
                    .setY(myCity.y)
                    .setLabel("我的主城")
                    .setOwnerGuildId(myCity.guildId)
                    .build(),
            )
        }
        return macroPushBuilder.build()
    }

    private data class StrategicPreset(
        val objType: Int,
        val configId: Int,
        val name: String,
        val x: Int,
        val y: Int,
        val footprint: Int,
        val level: Int,
        val garrison: Int,
    )
}
