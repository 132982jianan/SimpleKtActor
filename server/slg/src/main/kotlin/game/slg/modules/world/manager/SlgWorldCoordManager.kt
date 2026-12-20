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
        if (defenderPlayerId <= 0L || !flyAwayInProgressSet.add(defenderPlayerId)) {
            return
        }
        flyAwayScope.launch {
            try {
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
            } catch (ex: Throwable) {
                logger.error(ex) { "城破随机飞城执行异常: mapId=$mapId, playerId=$defenderPlayerId" }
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
        activeMapId = mapId
        shuttingDown.set(false)
        terrainMap = SlgTerrainMap(SlgConfigModule.mapSize)

        val recovery = shutdownRecoveryManager.performStartupRecoveryFromDb(mapId, terrainMap)
        val allObjs = recovery.recoveredObjs.toMutableList()
        ensureStrategicNodes(mapId, allObjs)

        val gridCount = SlgConfigModule.regionGridCount
        val objsByRegion = HashMap<Pair<Int, Int>, MutableList<DbSlgMapObj>>()
        val troopsByRegion = HashMap<Pair<Int, Int>, MutableList<DbSlgTroop>>()
        val initialState = SlgWorldCoordActorState(mapId = mapId, initialized = true, shuttingDown = false)

        for (obj in allObjs) {
            val key = obj.regionX.coerceIn(0, gridCount - 1) to obj.regionY.coerceIn(0, gridCount - 1)
            objsByRegion.computeIfAbsent(key) { ArrayList() }.add(obj)
            indexMapObjInState(initialState, obj)
        }
        for (troop in recovery.recoveredTroops) {
            val key = troop.regionX.coerceIn(0, gridCount - 1) to troop.regionY.coerceIn(0, gridCount - 1)
            troopsByRegion.computeIfAbsent(key) { ArrayList() }.add(troop)
            initialState.troopId2RegionPairMap[troop._id] = key
            if (troop.ownerPlayerId > 0L) {
                initialState.playerId2TroopIdSetMap.computeIfAbsent(troop.ownerPlayerId) { linkedSetOf() }.add(troop._id)
            }
        }

        // 先在 SlgWorldCoordActor 邮箱内落定单写权威状态并发布全量只读投影
        mapId2PendingInitStateMap[mapId] = initialState
        actorManagerService.callProto<SlgWorldCoordActorId, SlgWorldCoordInitAsk, SlgWorldCoordInitAnswer>(
            SlgWorldCoordActorId(mapId),
            SlgWorldCoordInitAsk.newBuilder().setMapId(mapId).build(),
        )

        for (ry in 0 until gridCount) {
            for (rx in 0 until gridCount) {
                val key = rx to ry
                slgRegionService.initRegion(
                    mapId = mapId,
                    regionX = rx,
                    regionY = ry,
                    loadedObjs = objsByRegion[key].orEmpty(),
                    loadedTroops = troopsByRegion[key].orEmpty(),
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
    suspend fun spawnCity(ask: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgSpawnCityAsk, SlgSpawnCityAnswer>(
            SlgWorldCoordActorId(ask.mapId),
            ask,
        ) ?: SlgSpawnCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：永久迁服或 KvK 离场前原子校验并摘除原服主城（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun removeCityForMigrate(ask: SlgRemoveCityForMigrateAsk): SlgRemoveCityForMigrateAnswer {
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer>(
            SlgWorldCoordActorId(ask.mapId),
            ask,
        ) ?: SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：切换原服主城跨服保护虚影态（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun toggleCrossShadow(ask: SlgToggleCrossShadowAsk): SlgToggleCrossShadowAnswer {
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgToggleCrossShadowAsk, SlgToggleCrossShadowAnswer>(
            SlgWorldCoordActorId(ask.mapId),
            ask,
        ) ?: SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：随机或定点迁城（投递至 SlgWorldCoordActor 单写仲裁，杜绝与迁服摘城/KvK清场并发竞态）。
     */
    suspend fun relocateCity(ask: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        if (shuttingDown.get()) {
            return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgRelocateCityAsk, SlgRelocateCityAnswer>(
            SlgWorldCoordActorId(ask.mapId),
            ask,
        ) ?: SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：同步主城等级、战力、护盾与联盟归属变更（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun syncCityState(ask: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgSyncCityStateAsk, SlgSyncCityStateAnswer>(
            SlgWorldCoordActorId(ask.mapId),
            ask,
        ) ?: SlgSyncCityStateAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：放置联盟旗帜或中心要塞（投递至 SlgWorldCoordActor 单写仲裁）。
     */
    suspend fun buildGuildFlag(ask: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        if (shuttingDown.get()) {
            return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        return actorManagerService.callProto<SlgWorldCoordActorId, SlgBuildGuildFlagAsk, SlgBuildGuildFlagAnswer>(
            SlgWorldCoordActorId(ask.mapId),
            ask,
        ) ?: SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：运维负载监控与 KvK 赛终分批清场（action=3 分批清场进入 SlgWorldCoordActor 单写仲裁，纯监控直接无锁读投影）。
     */
    suspend fun adminMapControl(ask: SlgAdminMapControlAsk): SlgAdminMapControlAnswer {
        if (ask.action == 3) {
            return actorManagerService.callProto<SlgWorldCoordActorId, SlgAdminMapControlAsk, SlgAdminMapControlAnswer>(
                SlgWorldCoordActorId(ask.mapId),
                ask,
            ) ?: SlgAdminMapControlAnswer.newBuilder().setOk(false).setMessage("世界协调器繁忙").build()
        }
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
    fun handleWorldCoordInit(actor: SlgWorldCoordActor, ask: SlgWorldCoordInitAsk) {
        val pending = mapId2PendingInitStateMap.remove(ask.mapId)
        val state = pending ?: SlgWorldCoordActorState(mapId = ask.mapId, initialized = true)
        actor.state = state
        rebuildReadProjectionsFromState(state)
    }

    /*
     功能：SlgWorldCoordActor 串行标记停服，停止接收新的建城/迁城/插旗写入。
     */
    fun handleWorldCoordShutdown(actor: SlgWorldCoordActor, ask: SlgWorldShutdownAsk) {
        actor.state.shuttingDown = true
        logger.info { "SlgWorldCoordActor 已进入停服静默态: mapId=${ask.mapId}, reason=${ask.reason}" }
    }

    /*
     功能：SlgWorldCoordActor 串行幂等创建或恢复玩家主城（杜绝同一玩家并发双城）。
     */
    suspend fun handleSpawnCity(actor: SlgWorldCoordActor, ask: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        val state = actor.state
        if (state.shuttingDown) {
            return SlgSpawnCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val existing = state.playerId2CityObjMap[ask.playerId]
        if (existing != null) {
            return SlgSpawnCityAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setCityObjId(existing._id)
                .setX(existing.x)
                .setY(existing.y)
                .build()
        }
        val candidates = pickSpawnRegions(ask.homeSectorId, ask.spawnZoneMode)
        for ((rx, ry) in candidates) {
            val answer = actorManagerService.callProto<SlgRegionActorId, SlgSpawnCityAsk, SlgSpawnCityAnswer>(
                SlgRegionActorId(ask.mapId, rx, ry),
                ask,
            )
            if (answer != null && answer.code == ErrorCode.ErrOk && answer.cityObjId > 0L) {
                val indexed = DbSlgMapObj(
                    _id = answer.cityObjId,
                    mapId = ask.mapId,
                    regionX = rx,
                    regionY = ry,
                    objType = ESlgMapObjType.city,
                    configId = 1,
                    x = answer.x,
                    y = answer.y,
                    footprint = 2,
                    level = ask.castleLevel.coerceAtLeast(1),
                    name = "${ask.nickname}的城堡",
                    ownerPlayerId = ask.playerId,
                    ownerName = ask.nickname,
                    guildId = ask.guildId,
                    guildName = ask.guildName,
                    homeSectorId = ask.homeSectorId,
                    power = ask.power,
                    shieldEndTimeMs = ask.shieldEndTimeMs,
                    wallHp = ask.wallHp,
                    maxWallHp = ask.maxWallHp,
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
        actor: SlgWorldCoordActor,
        ask: SlgRemoveCityForMigrateAsk,
    ): SlgRemoveCityForMigrateAnswer {
        val state = actor.state
        if (!ask.forceRemove) {
            val activeTroops = state.playerId2TroopIdSetMap[ask.playerId]?.size ?: 0
            val activeRallies = slgRallyService.countPlayerActiveRallies(ask.playerId)
            if (activeTroops > 0 || activeRallies > 0) {
                return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.SlgMigrateHasMarch).build()
            }
        }
        val city = state.playerId2CityObjMap[ask.playerId]
            ?: return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrOk).build()
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer>(
            SlgRegionActorId(ask.mapId, city.regionX, city.regionY),
            ask,
        ) ?: return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (answer.code == ErrorCode.ErrOk) {
            removeCityFromStateAndProjection(state, ask.playerId, city._id)
        }
        return answer
    }

    /*
     功能：SlgWorldCoordActor 串行切换原服主城跨服保护虚影态。
     */
    suspend fun handleToggleCrossShadow(
        actor: SlgWorldCoordActor,
        ask: SlgToggleCrossShadowAsk,
    ): SlgToggleCrossShadowAnswer {
        val state = actor.state
        val city = state.playerId2CityObjMap[ask.playerId]
            ?: return SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgToggleCrossShadowAsk, SlgToggleCrossShadowAnswer>(
            SlgRegionActorId(ask.mapId, city.regionX, city.regionY),
            ask,
        ) ?: return SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (answer.code == ErrorCode.ErrOk) {
            putCityInStateAndProjection(state, city.copy(crossShadow = ask.shadowOn))
        }
        return answer
    }

    /*
     功能：SlgWorldCoordActor 串行执行随机或定点迁城（支持同分块迁城与跨分块先建后摘组合迁城）。
     */
    suspend fun handleRelocateCity(actor: SlgWorldCoordActor, ask: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        val state = actor.state
        if (state.shuttingDown) {
            return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val city = state.playerId2CityObjMap[ask.playerId]
            ?: return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
        val (targetRx, targetRy) = if (ask.relocateMode == 2) {
            slgRegionService.resolveRegionCoord(ask.targetX, ask.targetY)
        } else {
            val outer = pickSpawnRegions(city.homeSectorId, 0)
            outer[Random.nextInt(outer.size)]
        }
        if (targetRx == city.regionX && targetRy == city.regionY) {
            val answer = actorManagerService.callProto<SlgRegionActorId, SlgRelocateCityAsk, SlgRelocateCityAnswer>(
                SlgRegionActorId(ask.mapId, city.regionX, city.regionY),
                ask,
            ) ?: return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
            if (answer.code == ErrorCode.ErrOk) {
                putCityInStateAndProjection(state, city.copy(x = answer.newX, y = answer.newY))
            }
            return answer
        }

        // 跨分块迁城：复用原 city._id 在新分块落城并原地原子覆盖 MongoDB（避免唯一索引 E11000 冲突），成功后再从旧分块内存摘除
        val spawnAskBuilder = SlgSpawnCityAsk.newBuilder()
            .setMapId(ask.mapId)
            .setPlayerId(ask.playerId)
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
        if (ask.relocateMode == 2) {
            spawnAskBuilder
                .setPreferredX(ask.targetX)
                .setPreferredY(ask.targetY)
                .setUsePreferredPos(true)
        }
        val spawned = actorManagerService.callProto<SlgRegionActorId, SlgSpawnCityAsk, SlgSpawnCityAnswer>(
            SlgRegionActorId(ask.mapId, targetRx, targetRy),
            spawnAskBuilder.build(),
        )
        if (spawned == null || spawned.code != ErrorCode.ErrOk) {
            return SlgRelocateCityAnswer.newBuilder().setCode(spawned?.code ?: ErrorCode.SlgTileBlocked).build()
        }
        actorManagerService.callProto<SlgRegionActorId, SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer>(
            SlgRegionActorId(ask.mapId, city.regionX, city.regionY),
            SlgRemoveCityForMigrateAsk.newBuilder()
                .setMapId(ask.mapId)
                .setPlayerId(ask.playerId)
                .setForceRemove(true)
                .setSkipDbDelete(true)
                .build(),
        )
        state.objId2RegionPairMap.remove(city._id)
        objId2RegionPairReadMap.remove(city._id)
        val movedCity = city.copy(
            _id = spawned.cityObjId,
            regionX = targetRx,
            regionY = targetRy,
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
    suspend fun handleSyncCityState(actor: SlgWorldCoordActor, ask: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        val state = actor.state
        val city = state.playerId2CityObjMap[ask.playerId]
            ?: return SlgSyncCityStateAnswer.newBuilder().setOk(false).build()
        val guildChanged = city.guildId != ask.guildId || city.guildName != ask.guildName
        val updated = city.copy(
            level = ask.castleLevel.coerceAtLeast(1),
            power = ask.power,
            guildId = ask.guildId,
            guildName = ask.guildName,
            shieldEndTimeMs = ask.shieldEndTimeMs,
            wallHp = ask.wallHp,
            maxWallHp = ask.maxWallHp,
        )
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgSyncCityStateAsk, SlgSyncCityStateAnswer>(
            SlgRegionActorId(ask.mapId, city.regionX, city.regionY),
            ask,
        ) ?: return SlgSyncCityStateAnswer.newBuilder().setOk(false).build()
        if (answer.ok) {
            putCityInStateAndProjection(state, updated)
            if (guildChanged) {
                val cityRegion = city.regionX to city.regionY
                val extraTroopRegions = state.playerId2TroopIdSetMap[ask.playerId]
                    .orEmpty()
                    .mapNotNull { state.troopId2RegionPairMap[it] }
                    .filter { it != cityRegion }
                    .toSet()
                for ((rx, ry) in extraTroopRegions) {
                    actorManagerService.postProto(
                        SlgRegionActorId(ask.mapId, rx, ry),
                        ask,
                    )
                }
            }
        }
        return answer
    }

    /*
     功能：SlgWorldCoordActor 串行放置联盟旗帜/要塞并登记联盟疆域中心。
     */
    suspend fun handleBuildGuildFlag(actor: SlgWorldCoordActor, ask: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        val state = actor.state
        if (state.shuttingDown) {
            return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val (rx, ry) = slgRegionService.resolveRegionCoord(ask.x, ask.y)
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgBuildGuildFlagAsk, SlgBuildGuildFlagAnswer>(
            SlgRegionActorId(ask.mapId, rx, ry),
            ask,
        ) ?: return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (answer.code == ErrorCode.ErrOk && ask.guildId > 0L) {
            val pair = rx to ry
            state.objId2RegionPairMap[answer.objId] = pair
            objId2RegionPairReadMap[answer.objId] = pair
            val center = ask.guildName to SlgTilePoint(ask.x, ask.y)
            state.guildId2TerritoryCenterMap[ask.guildId] = center
            guildId2TerritoryCenterReadMap[ask.guildId] = center
        }
        return answer
    }

    /*
     功能：SlgWorldCoordActor 串行执行 KvK 赛终分批清场返乡（与正常迁城/摘城严格串行互斥）。
     */
    suspend fun handleAdminMapControl(
        actor: SlgWorldCoordActor,
        ask: SlgAdminMapControlAsk,
    ): SlgAdminMapControlAnswer {
        val state = actor.state
        val builder = SlgAdminMapControlAnswer.newBuilder()
            .setOk(true)
            .setCityCount(state.playerId2CityObjMap.size)
            .setTroopCount(state.troopId2RegionPairMap.size)
            .setBattleCount(slgBattleService.getActiveBattleCount())
            .setRallyCount(slgRallyService.getActiveRallyCount())
            .setWatcherCount(state.watcherPlayerIdSet.size)
        if (ask.action == 3) {
            val limit = ask.batchLimit.coerceIn(1, 500)
            val targets = state.playerId2CityObjMap.keys.take(limit)
            for (pid in targets) {
                handleRemoveCityForMigrate(
                    actor,
                    SlgRemoveCityForMigrateAsk.newBuilder()
                        .setMapId(ask.mapId)
                        .setPlayerId(pid)
                        .setForceRemove(true)
                        .build(),
                )
                builder.addEvacuatedPlayerIds(pid)
            }
            builder.setCityCount(state.playerId2CityObjMap.size)
            builder.setMessage("已分批清场返乡 ${targets.size} 名玩家")
        } else {
            builder.setMessage("地图运行正常")
        }
        return builder.build()
    }

    /*
     功能：SlgWorldCoordActor 串行处理部队分块索引增删改，并发布不可变 Set<Long> 快照到只读投影。
     */
    fun handleTroopIndexSync(actor: SlgWorldCoordActor, ask: SlgWorldTroopIndexSyncAsk) {
        val state = actor.state
        if (ask.remove) {
            state.troopId2RegionPairMap.remove(ask.troopId)
            troopId2RegionPairReadMap.remove(ask.troopId)
            if (ask.ownerPlayerId > 0L) {
                val set = state.playerId2TroopIdSetMap[ask.ownerPlayerId]
                if (set != null) {
                    set.remove(ask.troopId)
                    if (set.isEmpty()) {
                        state.playerId2TroopIdSetMap.remove(ask.ownerPlayerId)
                        playerId2TroopIdSetReadMap.remove(ask.ownerPlayerId)
                    } else {
                        playerId2TroopIdSetReadMap[ask.ownerPlayerId] = set.toSet()
                    }
                }
            }
            return
        }
        val pair = ask.regionX to ask.regionY
        state.troopId2RegionPairMap[ask.troopId] = pair
        troopId2RegionPairReadMap[ask.troopId] = pair
        if (ask.ownerPlayerId > 0L) {
            val set = state.playerId2TroopIdSetMap.computeIfAbsent(ask.ownerPlayerId) { linkedSetOf() }
            if (set.add(ask.troopId) || !playerId2TroopIdSetReadMap.containsKey(ask.ownerPlayerId)) {
                playerId2TroopIdSetReadMap[ask.ownerPlayerId] = set.toSet()
            }
        }
    }

    /*
     功能：SlgWorldCoordActor 串行维护静态实体路由索引并同步只读投影。
     */
    fun handleObjIndexSync(actor: SlgWorldCoordActor, ask: SlgWorldObjIndexSyncAsk) {
        val state = actor.state
        if (ask.remove) {
            state.objId2RegionPairMap.remove(ask.objId)
            objId2RegionPairReadMap.remove(ask.objId)
        } else {
            val pair = ask.regionX to ask.regionY
            state.objId2RegionPairMap[ask.objId] = pair
            objId2RegionPairReadMap[ask.objId] = pair
        }
    }

    /*
     功能：SlgWorldCoordActor 串行维护大地图在线视口观察者集合并同步只读投影。
     */
    fun handleWatcherSync(actor: SlgWorldCoordActor, ask: SlgWorldWatcherSyncAsk) {
        val state = actor.state
        if (ask.remove) {
            state.watcherPlayerIdSet.remove(ask.playerId)
            watcherPlayerIdReadMap.remove(ask.playerId)
        } else {
            state.watcherPlayerIdSet.add(ask.playerId)
            watcherPlayerIdReadMap[ask.playerId] = true
        }
    }

    // ==================== 高频无锁只读与 O(1) 路由方法（直读不可变投影，不抢 WorldCoordActor 邮箱） ====================

    /*
     功能：无锁只读校验玩家在本图是否存在活跃在外部队或集结（写前最终强校验会在 SlgWorldCoordActor 内再次串行确认）。
     */
    fun checkPlayerBusy(ask: SlgCheckPlayerBusyAsk): SlgCheckPlayerBusyAnswer {
        val activeTroops = playerId2TroopIdSetReadMap[ask.playerId]?.size ?: 0
        val activeRallies = slgRallyService.countPlayerActiveRallies(ask.playerId)
        return SlgCheckPlayerBusyAnswer.newBuilder()
            .setActiveTroopCount(activeTroops)
            .setActiveRallyCount(activeRallies)
            .build()
    }

    /*
     功能：多 Region 扇出视口订阅与无极缩放 LOD 汇总（zoomLod=2 附带全图宏观战略沙盘摘要）。
     */
    suspend fun subscribeViewport(ask: SlgSubscribeViewportAsk): SlgSubscribeViewportAnswer {
        if (!watcherPlayerIdReadMap.containsKey(ask.playerId)) {
            actorManagerService.postProto(
                SlgWorldCoordActorId(ask.mapId),
                SlgWorldWatcherSyncAsk.newBuilder().setMapId(ask.mapId).setPlayerId(ask.playerId).setRemove(false).build(),
            )
        }
        val gridCount = SlgConfigModule.regionGridCount
        val regionSize = SlgConfigModule.regionSize
        val minRx = ((ask.minX - 10) / regionSize).coerceIn(0, gridCount - 1)
        val maxRx = ((ask.maxX + 10) / regionSize).coerceIn(0, gridCount - 1)
        val minRy = ((ask.minY - 10) / regionSize).coerceIn(0, gridCount - 1)
        val maxRy = ((ask.maxY + 10) / regionSize).coerceIn(0, gridCount - 1)

        val mergedSnapshot = SlgViewportSnapshotPush.newBuilder()
            .setMapId(ask.mapId)
            .setMapSize(SlgConfigModule.mapSize)
            .setServerTimeMs(GameClock.nowMillis())
        val seenObjIds = HashSet<Long>()
        val seenTroopIds = HashSet<Long>()
        val seenLineIds = HashSet<Long>()

        for (ry in minRy..maxRy) {
            for (rx in minRx..maxRx) {
                val part = actorManagerService.callProto<SlgRegionActorId, SlgSubscribeViewportAsk, SlgSubscribeViewportAnswer>(
                    SlgRegionActorId(ask.mapId, rx, ry),
                    ask,
                ) ?: continue
                for (obj in part.snapshot.objsList) {
                    if (seenObjIds.add(obj.objId)) {
                        mergedSnapshot.addObjs(obj)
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

        val answerBuilder = SlgSubscribeViewportAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setSnapshot(mergedSnapshot.build())
        if (ask.zoomLod >= 2) {
            answerBuilder.setMacro(buildMacroMapPush(ask.mapId, ask.playerId))
        }
        return answerBuilder.build()
    }

    /*
     功能：注销指定玩家在全部 Region 的视口订阅，并异步通知 SlgWorldCoordActor 移除观察者。
     */
    fun unsubscribeViewport(ask: SlgUnsubscribeViewportAsk): SlgUnsubscribeViewportAnswer {
        actorManagerService.postProto(
            SlgWorldCoordActorId(ask.mapId),
            SlgWorldWatcherSyncAsk.newBuilder().setMapId(ask.mapId).setPlayerId(ask.playerId).setRemove(true).build(),
        )
        val gridCount = SlgConfigModule.regionGridCount
        for (ry in 0 until gridCount) {
            for (rx in 0 until gridCount) {
                actorManagerService.postProto(SlgRegionActorId(ask.mapId, rx, ry), ask)
            }
        }
        return SlgUnsubscribeViewportAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：按 objId 优先无锁直读路由投影定位所属 Region 并返回静态实体详情（未命中时兜底扫描并异步补录索引）。
     */
    suspend fun getObjDetail(ask: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        val regionPair = objId2RegionPairReadMap[ask.objId]
        if (regionPair != null) {
            val answer = actorManagerService.callProto<SlgRegionActorId, SlgGetObjDetailAsk, SlgGetObjDetailAnswer>(
                SlgRegionActorId(ask.mapId, regionPair.first, regionPair.second),
                ask,
            )
            if (answer != null && answer.code == ErrorCode.ErrOk) {
                return answer
            }
        }
        val gridCount = SlgConfigModule.regionGridCount
        for (ry in 0 until gridCount) {
            for (rx in 0 until gridCount) {
                if (regionPair != null && regionPair.first == rx && regionPair.second == ry) continue
                val answer = actorManagerService.callProto<SlgRegionActorId, SlgGetObjDetailAsk, SlgGetObjDetailAnswer>(
                    SlgRegionActorId(ask.mapId, rx, ry),
                    ask,
                )
                if (answer != null && answer.code == ErrorCode.ErrOk) {
                    actorManagerService.postProto(
                        SlgWorldCoordActorId(ask.mapId),
                        SlgWorldObjIndexSyncAsk.newBuilder()
                            .setMapId(ask.mapId)
                            .setObjId(ask.objId)
                            .setRegionX(rx)
                            .setRegionY(ry)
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
    suspend fun searchMapObj(ask: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        val visitedCache = if (ask.playerId > 0L) {
            val scopeKey = SearchHistoryScopeKey(
                playerId = ask.playerId,
                mapId = ask.mapId,
                objType = ask.objTypeValue,
                level = ask.level,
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

        val excludeIds = LinkedHashSet<Long>()
        if (visitedCache != null) {
            excludeIds.addAll(visitedCache.asMap().keys)
        }
        if (ask.excludeObjIdsCount > 0) {
            excludeIds.addAll(ask.excludeObjIdsList)
        }

        var result = findBestSearchTarget(ask, excludeIds)
        if (!result.found && excludeIds.isNotEmpty()) {
            // 附近全部匹配目标本轮已轮询完毕：重置该玩家此类型搜索历史，重新从最近目标开始新一轮轮询
            visitedCache?.invalidateAll()
            val fallbackExcludes = if (ask.excludeObjIdsCount > 0) ask.excludeObjIdsList.toSet() else emptySet()
            result = findBestSearchTarget(ask, fallbackExcludes)
            if (!result.found && fallbackExcludes.isNotEmpty()) {
                result = findBestSearchTarget(ask, emptySet())
            }
        }
        if (result.found && result.hasTarget() && result.target.objId > 0L) {
            visitedCache?.put(result.target.objId, true)
        }
        return result
    }

    private suspend fun findBestSearchTarget(
        ask: SlgSearchMapObjAsk,
        excludeIds: Set<Long>,
    ): SlgSearchMapObjAnswer {
        val regionSize = SlgConfigModule.regionSize
        val gridCount = SlgConfigModule.regionGridCount
        val regionOrder = ArrayList<Triple<Int, Int, Double>>(gridCount * gridCount)
        for (ry in 0 until gridCount) {
            for (rx in 0 until gridCount) {
                val minDist = minDistToRegion(ask.originX, ask.originY, rx, ry, regionSize)
                regionOrder.add(Triple(rx, ry, minDist))
            }
        }
        regionOrder.sortBy { it.third }

        val regionAsk = ask.toBuilder()
            .clearExcludeObjIds()
            .addAllExcludeObjIds(excludeIds)
            .build()

        var bestTarget: SlgMapObjBrief? = null
        var bestOccupied = false
        var bestDistSq = Long.MAX_VALUE
        var bestDist = Double.MAX_VALUE

        for ((rx, ry, regionMinDist) in regionOrder) {
            // 若已命中非占矿最优目标，且后续所有分块到原点的数学最短距离均大于当前最优距离，则精确剪枝
            if (bestTarget != null && !bestOccupied && regionMinDist > bestDist) {
                break
            }
            val part = actorManagerService.callProto<SlgRegionActorId, SlgSearchMapObjAsk, SlgSearchMapObjAnswer>(
                SlgRegionActorId(ask.mapId, rx, ry),
                regionAsk,
            ) ?: continue
            if (!part.found || !part.hasTarget()) {
                continue
            }
            val cand = part.target
            val dx = (cand.x - ask.originX).toLong()
            val dy = (cand.y - ask.originY).toLong()
            val distSq = dx * dx + dy * dy
            val better = bestTarget == null || isBetterSearchCandidate(
                candOccupied = part.targetOccupied,
                candDistSq = distSq,
                candLevel = cand.level,
                candObjId = cand.objId,
                bestOccupied = bestOccupied,
                bestDistSq = bestDistSq,
                bestLevel = bestTarget.level,
                bestObjId = bestTarget.objId,
            )
            if (better) {
                bestTarget = cand
                bestOccupied = part.targetOccupied
                bestDistSq = distSq
                bestDist = hypot(dx.toDouble(), dy.toDouble())
            }
        }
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

    private fun minDistToRegion(originX: Int, originY: Int, rx: Int, ry: Int, regionSize: Int): Double {
        val minX = rx * regionSize
        val maxX = minX + regionSize - 1
        val minY = ry * regionSize
        val maxY = minY + regionSize - 1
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
        candOccupied: Boolean,
        candDistSq: Long,
        candLevel: Int,
        candObjId: Long,
        bestOccupied: Boolean,
        bestDistSq: Long,
        bestLevel: Int,
        bestObjId: Long,
    ): Boolean {
        if (candOccupied != bestOccupied) {
            return !candOccupied
        }
        if (candDistSq != bestDistSq) {
            return candDistSq < bestDistSq
        }
        if (candLevel != bestLevel) {
            return candLevel > bestLevel
        }
        return candObjId < bestObjId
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
    suspend fun createMarch(ask: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        if (shuttingDown.get()) {
            return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val (rx, ry) = slgRegionService.resolveRegionCoord(ask.fromX, ask.fromY)
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgCreateMarchAsk, SlgCreateMarchAnswer>(
            SlgRegionActorId(ask.mapId, rx, ry),
            ask,
        ) ?: return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (answer.code == ErrorCode.ErrOk && answer.hasTroop() && answer.troop.troopId > 0L) {
            actorManagerService.callProto<SlgWorldCoordActorId, SlgWorldTroopIndexSyncAsk, SlgWorldTroopIndexSyncAnswer>(
                SlgWorldCoordActorId(ask.mapId),
                SlgWorldTroopIndexSyncAsk.newBuilder()
                    .setMapId(ask.mapId)
                    .setTroopId(answer.troop.troopId)
                    .setOwnerPlayerId(ask.playerId)
                    .setRegionX(rx)
                    .setRegionY(ry)
                    .setRemove(false)
                    .build(),
            )
        }
        return answer
    }

    /*
     功能：路由自由行军中途改道或战中拉扯至部队当前所在分块（无锁读投影，若恰逢跨区交接微秒窗口则自动向相邻分块兜底）。
     */
    suspend fun redirectMarch(ask: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        val pair = troopId2RegionPairReadMap[ask.request.troopId]
            ?: return SlgRedirectMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        val direct = actorManagerService.callProto<SlgRegionActorId, SlgRedirectMarchAsk, SlgRedirectMarchAnswer>(
            SlgRegionActorId(ask.mapId, pair.first, pair.second),
            ask,
        )
        if (direct != null && direct.code != ErrorCode.SlgTroopNotFound) {
            return direct
        }
        for ((nrx, nry) in neighborRegions(pair.first, pair.second)) {
            val retry = actorManagerService.callProto<SlgRegionActorId, SlgRedirectMarchAsk, SlgRedirectMarchAnswer>(
                SlgRegionActorId(ask.mapId, nrx, nry),
                ask,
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
    suspend fun speedupMarch(ask: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        val pair = troopId2RegionPairReadMap[ask.troopId]
            ?: return SlgSpeedupMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        val direct = actorManagerService.callProto<SlgRegionActorId, SlgSpeedupMarchAsk, SlgSpeedupMarchAnswer>(
            SlgRegionActorId(ask.mapId, pair.first, pair.second),
            ask,
        )
        if (direct != null && direct.code != ErrorCode.SlgTroopNotFound) {
            return direct
        }
        for ((nrx, nry) in neighborRegions(pair.first, pair.second)) {
            val retry = actorManagerService.callProto<SlgRegionActorId, SlgSpeedupMarchAsk, SlgSpeedupMarchAnswer>(
                SlgRegionActorId(ask.mapId, nrx, nry),
                ask,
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
    suspend fun recallMarch(ask: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        val pair = troopId2RegionPairReadMap[ask.troopId]
            ?: return SlgRecallMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        val direct = actorManagerService.callProto<SlgRegionActorId, SlgRecallMarchAsk, SlgRecallMarchAnswer>(
            SlgRegionActorId(ask.mapId, pair.first, pair.second),
            ask,
        )
        if (direct != null && direct.code != ErrorCode.SlgTroopNotFound) {
            return direct
        }
        for ((nrx, nry) in neighborRegions(pair.first, pair.second)) {
            val retry = actorManagerService.callProto<SlgRegionActorId, SlgRecallMarchAsk, SlgRecallMarchAnswer>(
                SlgRegionActorId(ask.mapId, nrx, nry),
                ask,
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
    suspend fun createScout(ask: SlgCreateScoutAsk): SlgCreateScoutAnswer {
        if (shuttingDown.get()) {
            return SlgCreateScoutAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val (rx, ry) = slgRegionService.resolveRegionCoord(ask.fromX, ask.fromY)
        return actorManagerService.callProto<SlgRegionActorId, SlgCreateScoutAsk, SlgCreateScoutAnswer>(
            SlgRegionActorId(ask.mapId, rx, ry),
            ask,
        ) ?: SlgCreateScoutAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：无锁只读查询本图帝国王座、关隘与圣坛占领归属信息。
     */
    fun getWonderInfo(ask: SlgGetWonderInfoAsk): SlgGetWonderInfoAnswer {
        val respBuilder = SlgWonderInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setMapId(ask.mapId)
        for (node in objId2StrategicNodeReadMap.values) {
            if (node.objType == ESlgMapObjType.wonder) {
                respBuilder.setKingPlayerId(node.ownerPlayerId)
                respBuilder.setKingNickname(node.ownerName)
                respBuilder.setKingGuildId(node.guildId)
                respBuilder.setKingGuildName(node.guildName)
                respBuilder.setOccupyStartMs(node.occupyStartMs)
            }
            respBuilder.addNodes(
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
        return SlgGetWonderInfoAnswer.newBuilder().setResponse(respBuilder.build()).build()
    }

    // ==================== 内部辅助方法（权威态与只读投影同步） ====================

    private fun rebuildReadProjectionsFromState(state: SlgWorldCoordActorState) {
        playerId2CityObjReadMap.clear()
        playerId2CityObjReadMap.putAll(state.playerId2CityObjMap)

        objId2CityObjReadMap.clear()
        for (city in state.playerId2CityObjMap.values) {
            objId2CityObjReadMap[city._id] = city
        }

        objId2RegionPairReadMap.clear()
        objId2RegionPairReadMap.putAll(state.objId2RegionPairMap)

        troopId2RegionPairReadMap.clear()
        troopId2RegionPairReadMap.putAll(state.troopId2RegionPairMap)

        playerId2TroopIdSetReadMap.clear()
        for ((pid, set) in state.playerId2TroopIdSetMap) {
            if (set.isNotEmpty()) {
                playerId2TroopIdSetReadMap[pid] = set.toSet()
            }
        }

        objId2StrategicNodeReadMap.clear()
        objId2StrategicNodeReadMap.putAll(state.objId2StrategicNodeMap)

        guildId2TerritoryCenterReadMap.clear()
        guildId2TerritoryCenterReadMap.putAll(state.guildId2TerritoryCenterMap)

        watcherPlayerIdReadMap.clear()
        for (pid in state.watcherPlayerIdSet) {
            watcherPlayerIdReadMap[pid] = true
        }
    }

    private fun indexMapObjInState(state: SlgWorldCoordActorState, obj: DbSlgMapObj) {
        state.objId2RegionPairMap[obj._id] = obj.regionX to obj.regionY
        if (obj.objType == ESlgMapObjType.city && obj.ownerPlayerId > 0L) {
            state.playerId2CityObjMap[obj.ownerPlayerId] = obj
        }
        if (obj.objType in listOf(ESlgMapObjType.wonder, ESlgMapObjType.pass_gate, ESlgMapObjType.altar)) {
            state.objId2StrategicNodeMap[obj._id] = obj
        }
        if ((obj.objType == ESlgMapObjType.alliance_flag || obj.objType == ESlgMapObjType.alliance_fort) && obj.guildId > 0L) {
            state.guildId2TerritoryCenterMap[obj.guildId] = obj.guildName to SlgTilePoint(obj.x, obj.y)
        }
    }

    private fun putMapObjInStateAndProjection(state: SlgWorldCoordActorState, obj: DbSlgMapObj) {
        indexMapObjInState(state, obj)
        objId2RegionPairReadMap[obj._id] = obj.regionX to obj.regionY
        if (obj.objType == ESlgMapObjType.city && obj.ownerPlayerId > 0L) {
            playerId2CityObjReadMap[obj.ownerPlayerId] = obj
            objId2CityObjReadMap[obj._id] = obj
        }
        if (obj.objType in listOf(ESlgMapObjType.wonder, ESlgMapObjType.pass_gate, ESlgMapObjType.altar)) {
            objId2StrategicNodeReadMap[obj._id] = obj
        }
        if ((obj.objType == ESlgMapObjType.alliance_flag || obj.objType == ESlgMapObjType.alliance_fort) && obj.guildId > 0L) {
            guildId2TerritoryCenterReadMap[obj.guildId] = obj.guildName to SlgTilePoint(obj.x, obj.y)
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

    private fun neighborRegions(rx: Int, ry: Int): List<Pair<Int, Int>> {
        val gridCount = SlgConfigModule.regionGridCount
        val neighbors = ArrayList<Pair<Int, Int>>(8)
        for (dy in -1..1) {
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = rx + dx
                val ny = ry + dy
                if (nx in 0 until gridCount && ny in 0 until gridCount) {
                    neighbors.add(nx to ny)
                }
            }
        }
        return neighbors
    }

    private suspend fun ensureStrategicNodes(mapId: Int, allObjs: MutableList<DbSlgMapObj>) {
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
        for (preset in presets) {
            if ((preset.objType to (preset.x to preset.y)) in existingTypes) {
                continue
            }
            val (rx, ry) = slgRegionService.resolveRegionCoord(preset.x, preset.y)
            val node = DbSlgMapObj(
                _id = idService.newSlgMapObjId(),
                mapId = mapId,
                regionX = rx,
                regionY = ry,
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
        if (spawnZoneMode == 1) {
            return when (homeSectorId % 3) {
                1 -> listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1)
                2 -> listOf(5 to 0, 4 to 0, 5 to 1, 4 to 1)
                else -> listOf(2 to 5, 3 to 5, 1 to 5, 4 to 5)
            }
        }
        val outerRing = listOf(
            0 to 0, 1 to 0, 2 to 0, 3 to 0, 4 to 0, 5 to 0,
            0 to 5, 1 to 5, 2 to 5, 3 to 5, 4 to 5, 5 to 5,
            0 to 1, 0 to 2, 0 to 3, 0 to 4,
            5 to 1, 5 to 2, 5 to 3, 5 to 4,
        )
        return outerRing.shuffled()
    }

    private fun buildMacroMapPush(mapId: Int, playerId: Long): SlgMacroMapPush {
        val builder = SlgMacroMapPush.newBuilder()
            .setMapId(mapId)
            .setServerTimeMs(GameClock.nowMillis())
        for ((guildId, pair) in guildId2TerritoryCenterReadMap) {
            builder.addTerritories(
                SlgMacroTerritory.newBuilder()
                    .setGuildId(guildId)
                    .setGuildName(pair.first)
                    .setCenterX(pair.second.x)
                    .setCenterY(pair.second.y)
                    .setRadius(30)
                    .setHomeSectorId(1)
                    .build(),
            )
        }
        for (node in objId2StrategicNodeReadMap.values) {
            val hType = when (node.objType) {
                ESlgMapObjType.wonder -> 1
                ESlgMapObjType.pass_gate -> 2
                else -> 3
            }
            builder.addHotspots(
                SlgMacroHotspot.newBuilder()
                    .setHotspotType(hType)
                    .setX(node.x)
                    .setY(node.y)
                    .setLabel(node.name)
                    .setOwnerGuildId(node.guildId)
                    .build(),
            )
        }
        val myCity = playerId2CityObjReadMap[playerId]
        if (myCity != null) {
            builder.addHotspots(
                SlgMacroHotspot.newBuilder()
                    .setHotspotType(5)
                    .setX(myCity.x)
                    .setY(myCity.y)
                    .setLabel("我的主城")
                    .setOwnerGuildId(myCity.guildId)
                    .build(),
            )
        }
        return builder.build()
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
