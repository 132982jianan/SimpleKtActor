package game.slg.modules.region.manager

import game.common.actor.ActorManagerService
import game.common.time.GameClock
import game.common.coroutine.Dispatcher
import game.common.mongo.Db
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop
import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.db.model.slg.SlgHeroData
import game.common.db.model.slg.SlgTilePoint
import game.common.modules.id.IdService
import game.common.modules.player.PlayerOnlineService
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgMapConfigModule
import game.common.modules.slg.config.SlgUnitConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.ESlgMapObjType
import game.common.xls.ESlgUnitClass
import game.proto.ErrorCode
import game.proto.SlgMapObjBrief
import game.proto.SlgMapObjType
import game.proto.SlgMarchType
import game.proto.SlgTroopState
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.CenterSlgKvkReportScoreAsk
import game.rpc.proto.GameSlgCityPlunderedAsk
import game.rpc.proto.SlgBuildGuildFlagAnswer
import game.rpc.proto.SlgBuildGuildFlagAsk
import game.rpc.proto.SlgCreateMarchAnswer
import game.rpc.proto.SlgCreateMarchAsk
import game.rpc.proto.SlgCreateScoutAnswer
import game.rpc.proto.SlgCreateScoutAsk
import game.rpc.proto.SlgGetObjDetailAnswer
import game.rpc.proto.SlgGetObjDetailAsk
import game.rpc.proto.SlgLineSegmentSyncAsk
import game.rpc.proto.SlgRecallMarchAnswer
import game.rpc.proto.SlgRecallMarchAsk
import game.rpc.proto.SlgRedirectMarchAnswer
import game.rpc.proto.SlgRedirectMarchAsk
import game.rpc.proto.SlgRegionBattleUpdateAsk
import game.rpc.proto.SlgRegionShutdownAsk
import game.rpc.proto.SlgRegionTickAsk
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
import game.rpc.proto.SlgTroopHandoverAsk
import game.rpc.proto.SlgUnsubscribeViewportAnswer
import game.rpc.proto.SlgUnsubscribeViewportAsk
import game.slg.modules.battle.SlgBattleService
import game.slg.modules.battle.model.SlgBattleUnit
import game.slg.modules.rally.SlgRallyService
import game.slg.modules.region.actor.SlgRegionActor
import game.slg.modules.region.actor.SlgRegionActorId
import game.slg.modules.region.actor.SlgRegionActorState
import game.slg.modules.region.model.SlgBattleSettleSummary
import game.slg.modules.world.SlgWorldService
import game.slg.modules.world.model.SlgAStarPathfinder
import game.slg.modules.world.model.SlgTerrainMap
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 功能：SLG 100×100 大地图分块权威管理器，承载占格矩阵、2Hz 部队行军与无锁跨区交接、14 种行军到达结算、资源采集、野怪配额刷新与 30s/停服刷盘。
 */
class SlgRegionManager : IService {
    private val logger = KotlinLogging.logger {}
    private val tickScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)
    private val pendingRegionId2StateMap = java.util.concurrent.ConcurrentHashMap<SlgRegionActorId, SlgRegionActorState>()
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val idService: IdService
        get() = SingletonFactory.getInst(IdService::class.java)

    private val aoiManager: SlgAoiManager
        get() = SingletonFactory.getInst(SlgAoiManager::class.java)

    private val slgBattleService: SlgBattleService
        get() = SingletonFactory.getInst(SlgBattleService::class.java)

    private val slgRallyService: SlgRallyService
        get() = SingletonFactory.getInst(SlgRallyService::class.java)

    private val slgWorldService: SlgWorldService
        get() = SingletonFactory.getInst(SlgWorldService::class.java)

    /*
     功能：初始化单个 100×100 分块 SlgRegionActor，装载恢复的静态实体与部队，补齐野怪/资源田配额并启动 2Hz 节拍。
     */
    suspend fun initRegion(
        mapId: Int,
        regionX: Int,
        regionY: Int,
        loadedObjs: List<DbSlgMapObj>,
        loadedTroops: List<DbSlgTroop>,
        terrain: SlgTerrainMap,
    ) {
        // 1. 创建分块状态并装载起服恢复的静态实体与在外部队
        val state = SlgRegionActorState(
            mapId = mapId,
            regionX = regionX,
            regionY = regionY,
        )
        for (mapObj in loadedObjs) {
            placeObjInState(state, mapObj, markDirty = false)
        }
        for (troop in loadedTroops) {
            placeTroopInState(state, troop, markDirty = false)
        }
        // 2. 补齐本分块野怪与资源田刷新配额
        refillSpawnQuota(state, terrain)
        // 3. 暂存初始状态并投递首拍节拍驱动消息激活 RegionActor
        val actorId = SlgRegionActorId(mapId, regionX, regionY)
        pendingRegionId2StateMap[actorId] = state
        actorManagerService.postProto(
            actorId,
            SlgRegionTickAsk.newBuilder()
                .setMapId(mapId)
                .setRegionX(regionX)
                .setRegionY(regionY)
                .setTickSeq(0L)
                .build(),
        )
    }

    /*
     功能：执行 2Hz Region 主节拍（推进在途行军/返城、执行无锁跨区交接、推进资源采集、每 30 秒异步刷盘与补怪）。
     */
    suspend fun handleRegionTick(slgRegionActor: SlgRegionActor, slgRegionTickAsk: SlgRegionTickAsk) {
        // 1. 首拍认领预构建状态，并校验未停服及节拍序号防重入
        if (!slgRegionActor.hasState()) {
            val initState = pendingRegionId2StateMap.remove(slgRegionActor.actorId) ?: return
            slgRegionActor.state = initState
        }
        val state = slgRegionActor.state
        if (state.stopped || slgRegionTickAsk.tickSeq != state.tickSeq) {
            return
        }
        state.tickJob = null
        val nowMillis = GameClock.nowMillis()
        val terrain = slgWorldService.getTerrainMap()

        // 2. 遍历分块内活跃部队，分别推进在途行军/返城与资源田采集进度
        val troopIds = state.troopId2EntityMap.keys.toList()
        for (troopId in troopIds) {
            val troop = state.troopId2EntityMap[troopId] ?: continue
            when (troop.state) {
                SlgTroopState.SlgTroopMarching_VALUE,
                SlgTroopState.SlgTroopReturning_VALUE -> {
                    advanceMarchingTroop(state, troop, nowMillis, terrain)
                }
                SlgTroopState.SlgTroopGathering_VALUE -> {
                    advanceGatheringTroop(state, troop, nowMillis, terrain)
                }
            }
        }

        // 3. 按低频周期分别执行燃烧主城扣耐久（5 秒）与脏实体刷盘/配额补刷（30 秒）
        state.tickCounter += 1
        // 每 10 个 500ms 拍（约 5 秒）结算一次燃烧中主城的城墙耐久掉血，耐久归零自动触发强制随机飞城
        if (state.tickCounter % 10 == 0) {
            tickBurningCities(state, nowMillis)
        }
        // 每 60 个 500ms 拍（30 秒）执行增量脏标刷盘并补齐缺失野怪与矿点配额
        if (state.tickCounter >= 60) {
            state.tickCounter = 0
            flushDirtyEntities(state, forceAll = false)
            refillSpawnQuota(state, terrain)
        }

        // 4. 递增节拍序号并调度下一拍 500ms 定时任务
        state.tickSeq += 1L
        scheduleNextTick(slgRegionActor.actorId, state)
    }

    /*
     功能：处理停服通知：立即取消 2Hz 节拍，刷新全量在途部队时间戳并强制同步刷盘至 MongoDB。
     */
    suspend fun handleRegionShutdown(slgRegionActor: SlgRegionActor, slgRegionShutdownAsk: SlgRegionShutdownAsk) {
        // 1. 标记停服并取消 2Hz 节拍协程
        val state = slgRegionActor.state
        state.stopped = true
        state.tickJob?.cancel()
        state.tickJob = null
        // 2. 统一刷新所有在途部队时间戳并强制全量同步落库 MongoDB
        val nowMillis = GameClock.nowMillis()
        for ((troopId, troop) in state.troopId2EntityMap) {
            state.troopId2EntityMap[troopId] = troop.copy(lastTickAtMs = nowMillis)
        }
        flushDirtyEntities(state, forceAll = true)
        logger.debug {
            "Region(${state.regionX},${state.regionY}) 停服刷盘完成: objs=${state.objId2EntityMap.size}, troops=${state.troopId2EntityMap.size}, reason=${slgRegionShutdownAsk.reason}"
        }
    }

    /*
     功能：处理其他 Region 单向异步投递的无锁跨区部队交接（凭 handoverSeq 幂等防重）。
     */
    fun handleTroopHandover(slgRegionActor: SlgRegionActor, slgTroopHandoverAsk: SlgTroopHandoverAsk) {
        // 1. 按 handoverSeq 做幂等防重并反序列化跨区交接部队文档
        val state = slgRegionActor.state
        val lastSeq = state.troopId2LastHandoverSeqMap[slgTroopHandoverAsk.troopId] ?: 0
        if (slgTroopHandoverAsk.handoverSeq <= lastSeq) {
            return
        }
        val incoming = runCatching {
            json.decodeFromString(DbSlgTroop.serializer(), slgTroopHandoverAsk.troopJson)
        }.getOrNull() ?: return
        state.troopId2LastHandoverSeqMap[slgTroopHandoverAsk.troopId] = slgTroopHandoverAsk.handoverSeq
        // 2. 修正所属分块与实时联盟归属后写入本分块状态，广播 AOI 并更新全局路由索引
        val liveGuildId = resolveLiveGuildId(incoming.ownerPlayerId, incoming.guildId)
        val liveGuildName = resolveLiveGuildName(incoming.ownerPlayerId, incoming.guildName)
        val localized = incoming.copy(
            regionX = state.regionX,
            regionY = state.regionY,
            guildId = liveGuildId,
            guildName = liveGuildName,
        )
        placeTroopInState(state, localized, markDirty = true)
        val cellIndex = state.aoiGrid.cellIndexForWorld(localized.curX100 / 100, localized.curY100 / 100)
        aoiManager.broadcastTroopUpdate(state, localized, -1, cellIndex)
        slgWorldService.updateTroopRegionIndex(localized._id, localized.ownerPlayerId, state.regionX, state.regionY)
    }

    /*
     功能：处理跨区穿格行军线登记或注销（维度二 AOI）。
     */
    fun handleLineSegmentSync(slgRegionActor: SlgRegionActor, slgLineSegmentSyncAsk: SlgLineSegmentSyncAsk) {
        aoiManager.handleLineSegmentSync(slgRegionActor.state, slgLineSegmentSyncAsk)
    }

    /*
     功能：处理视口订阅，返回本 Region 视口初始全量快照；若防守方刚上线/重连且本区块存在攻打其主城的在途敌军，补发攻城预警。
     */
    fun handleSubscribeViewport(
        slgRegionActor: SlgRegionActor,
        slgSubscribeViewportAsk: SlgSubscribeViewportAsk,
    ): SlgSubscribeViewportAnswer {
        // 1. 登记视口订阅并采集本分块初始全量快照
        val state = slgRegionActor.state
        val snapshot = aoiManager.subscribeViewport(state, slgSubscribeViewportAsk)
        // 2. 扫描本分块内指向该玩家主城的在途敌方攻城部队并补推红光预警
        val myCity = slgWorldService.findCityByPlayerId(slgSubscribeViewportAsk.playerId)
        if (myCity != null && slgSubscribeViewportAsk.gameNodeId > 0) {
            val nowMs = GameClock.nowMillis()
            val myProtected = myCity.shieldEndTimeMs > nowMs || myCity.crossShadow
            for (troop in state.troopId2EntityMap.values) {
                if (
                    !myProtected &&
                    troop.state == SlgTroopState.SlgTroopMarching_VALUE &&
                    troop.marchType == SlgMarchType.SlgMarchAttackCity_VALUE &&
                    troop.targetObjId == myCity._id &&
                    troop.ownerPlayerId != slgSubscribeViewportAsk.playerId &&
                    !isFriendlyFaction(
                        troop.ownerPlayerId,
                        resolveLiveGuildId(troop.ownerPlayerId, troop.guildId),
                        slgSubscribeViewportAsk.playerId,
                        myCity.guildId,
                    )
                ) {
                    aoiManager.pushAttackWarn(
                        state.mapId,
                        slgSubscribeViewportAsk.playerId,
                        slgSubscribeViewportAsk.gameNodeId,
                        troop,
                        active = true,
                    )
                }
            }
        }
        return SlgSubscribeViewportAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setSnapshot(snapshot)
            .build()
    }

    /*
     功能：处理视口退订。
     */
    fun handleUnsubscribeViewport(
        slgRegionActor: SlgRegionActor,
        slgUnsubscribeViewportAsk: SlgUnsubscribeViewportAsk,
    ): SlgUnsubscribeViewportAnswer {
        aoiManager.unsubscribeViewport(slgRegionActor.state, slgUnsubscribeViewportAsk.playerId)
        return SlgUnsubscribeViewportAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：查询本 Region 内单个静态实体详情。
     */
    fun handleGetObjDetail(slgRegionActor: SlgRegionActor, slgGetObjDetailAsk: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        val mapObj = slgRegionActor.state.objId2EntityMap[slgGetObjDetailAsk.objId]
            ?: return SlgGetObjDetailAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
        return SlgGetObjDetailAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setDetail(aoiManager.toObjDetail(slgRegionActor.state, mapObj))
            .build()
    }

    /*
     功能：在本 Region 内按「空闲矿优先 -> 距中心由近及远 -> 等级降序 -> ID 升序」搜索最优匹配目标，跳过近期已搜目标及己方/盟友采集中矿点。
     */
    fun handleSearchInRegion(slgRegionActor: SlgRegionActor, slgSearchMapObjAsk: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        // 1. 预处理资源点类型判定、排除目标集与搜索者实时联盟 ID
        val state = slgRegionActor.state
        val isResourceSearch = slgSearchMapObjAsk.objTypeValue == ESlgMapObjType.farm_node ||
            slgSearchMapObjAsk.objTypeValue == ESlgMapObjType.wood_node ||
            slgSearchMapObjAsk.objTypeValue == ESlgMapObjType.stone_node ||
            slgSearchMapObjAsk.objTypeValue == ESlgMapObjType.gold_node
        val excludeIds = if (slgSearchMapObjAsk.excludeObjIdsCount > 0) {
            slgSearchMapObjAsk.excludeObjIdsList.toHashSet()
        } else {
            emptySet()
        }
        val searcherGuildId = if (slgSearchMapObjAsk.playerId > 0L) resolveLiveGuildId(slgSearchMapObjAsk.playerId, 0L) else 0L

        var bestObj: DbSlgMapObj? = null
        var bestOccupied = false
        var bestDistanceSquared = Long.MAX_VALUE

        // 2. 遍历本分块静态实体，过滤类型/等级/排除集/己方或盟友占矿，并择优保留候选
        for (mapObj in state.objId2EntityMap.values) {
            if (mapObj.objType != slgSearchMapObjAsk.objTypeValue || mapObj.crossShadow) {
                continue
            }
            if (slgSearchMapObjAsk.level > 0 && mapObj.level != slgSearchMapObjAsk.level) {
                continue
            }
            if (mapObj._id in excludeIds) {
                continue
            }
            var occupied = false
            if (isResourceSearch) {
                if (mapObj.remainResource <= 0L) {
                    continue
                }
                if (mapObj.gatheringTroopId > 0L) {
                    val occupier = state.troopId2EntityMap[mapObj.gatheringTroopId]
                    if (occupier != null && occupier.state == SlgTroopState.SlgTroopGathering_VALUE) {
                        if (slgSearchMapObjAsk.playerId > 0L) {
                            val occupierGuildId = resolveLiveGuildId(occupier.ownerPlayerId, occupier.guildId)
                            if (isFriendlyFaction(slgSearchMapObjAsk.playerId, searcherGuildId, occupier.ownerPlayerId, occupierGuildId)) {
                                continue
                            }
                        }
                        occupied = true
                    }
                }
            }

            val dx = (mapObj.x - slgSearchMapObjAsk.originX).toLong()
            val dy = (mapObj.y - slgSearchMapObjAsk.originY).toLong()
            val distanceSquared = dx * dx + dy * dy
            val better = bestObj == null || isBetterSearchCandidate(
                candidateOccupied = occupied,
                candidateDistanceSquared = distanceSquared,
                candidateLevel = mapObj.level,
                candidateObjId = mapObj._id,
                bestOccupied = bestOccupied,
                bestDistanceSquared = bestDistanceSquared,
                bestLevel = bestObj.level,
                bestObjId = bestObj._id,
            )
            if (better) {
                bestObj = mapObj
                bestOccupied = occupied
                bestDistanceSquared = distanceSquared
            }
        }
        // 3. 返回本分块最优命中目标或未命中结果
        val chosen = bestObj ?: return SlgSearchMapObjAnswer.newBuilder().setCode(ErrorCode.ErrOk).setFound(false).build()
        return SlgSearchMapObjAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setFound(true)
            .setTarget(aoiManager.toObjBrief(chosen))
            .setTargetOccupied(bestOccupied)
            .build()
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
        // 1. 优先选择未被占用的空闲矿点/目标
        if (candidateOccupied != bestOccupied) {
            return !candidateOccupied
        }
        // 2. 其次按距离原点由近及远比较
        if (candidateDistanceSquared != bestDistanceSquared) {
            return candidateDistanceSquared < bestDistanceSquared
        }
        // 3. 距离相同时优先等级高、objId 小的稳定顺序
        if (candidateLevel != bestLevel) {
            return candidateLevel > bestLevel
        }
        return candidateObjId < bestObjId
    }

    /*
     功能：在本 Region 幂等创建玩家主城（寻找空闲 2×2 可建造坐标，落库并广播进入视野）。
     */
    suspend fun handleSpawnCity(slgRegionActor: SlgRegionActor, slgSpawnCityAsk: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        // 1. 幂等检查本分块内是否已有该玩家主城
        val state = slgRegionActor.state
        val existing = state.objId2EntityMap.values.firstOrNull {
            it.objType == ESlgMapObjType.city && it.ownerPlayerId == slgSpawnCityAsk.playerId
        }
        if (existing != null) {
            return SlgSpawnCityAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setCityObjId(existing._id)
                .setX(existing.x)
                .setY(existing.y)
                .build()
        }
        // 2. 校验指定坐标或随机寻找空闲 2×2 可建造地块
        val terrain = slgWorldService.getTerrainMap()
        val slot = if (slgSpawnCityAsk.usePreferredPos) {
            if (!isSlotFreeInRegion(state, terrain, slgSpawnCityAsk.preferredX, slgSpawnCityAsk.preferredY, 2, ignoreObjId = slgSpawnCityAsk.reuseCityObjId)) {
                return SlgSpawnCityAnswer.newBuilder().setCode(ErrorCode.SlgTileBlocked).build()
            }
            SlgTilePoint(slgSpawnCityAsk.preferredX, slgSpawnCityAsk.preferredY)
        } else {
            findFreeSlotInRegion(state, terrain, footprint = 2)
                ?: return SlgSpawnCityAnswer.newBuilder().setCode(ErrorCode.SlgTileBlocked).build()
        }
        // 3. 构造主城实体（支持跨分块迁城复用 ID）、落格入库并广播视野更新
        val cityObjId = if (slgSpawnCityAsk.reuseCityObjId > 0L) slgSpawnCityAsk.reuseCityObjId else idService.newSlgMapObjId()
        val city = DbSlgMapObj(
            _id = cityObjId,
            mapId = state.mapId,
            regionX = state.regionX,
            regionY = state.regionY,
            objType = ESlgMapObjType.city,
            configId = 1,
            x = slot.x,
            y = slot.y,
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
            wallHp = slgSpawnCityAsk.wallHp.coerceAtLeast(1000),
            maxWallHp = slgSpawnCityAsk.maxWallHp.coerceAtLeast(1000),
        )
        placeObjInState(state, city, markDirty = true)
        Db.dbSlgMapObj.replace(city)
        aoiManager.broadcastObjUpdate(state, city)
        return SlgSpawnCityAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setCityObjId(city._id)
            .setX(city.x)
            .setY(city.y)
            .build()
    }

    /*
     功能：永久迁服或 KvK 退场时原子摘除本 Region 内的玩家主城。
     */
    suspend fun handleRemoveCity(
        slgRegionActor: SlgRegionActor,
        slgRemoveCityForMigrateAsk: SlgRemoveCityForMigrateAsk,
    ): SlgRemoveCityForMigrateAnswer {
        // 1. 查找目标主城并在非强制模式下校验本分块内无该玩家在途部队
        val state = slgRegionActor.state
        val city = state.objId2EntityMap.values.firstOrNull {
            it.objType == ESlgMapObjType.city && it.ownerPlayerId == slgRemoveCityForMigrateAsk.playerId
        }
        if (city == null) {
            return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrOk).build()
        }
        if (!slgRemoveCityForMigrateAsk.forceRemove) {
            val hasBusyTroop = state.troopId2EntityMap.values.any { it.ownerPlayerId == slgRemoveCityForMigrateAsk.playerId }
            if (hasBusyTroop) {
                return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.SlgMigrateHasMarch).build()
            }
        }
        // 2. 清理占格状态、按需删除 MongoDB 记录并广播主城移除
        removeObjFromState(state, city, recordDbDelete = !slgRemoveCityForMigrateAsk.skipDbDelete)
        if (!slgRemoveCityForMigrateAsk.skipDbDelete) {
            Db.dbSlgMapObj.delete(city._id)
        }
        aoiManager.broadcastObjRemoved(state, city._id, city.x, city.y)
        return SlgRemoveCityForMigrateAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setOldX(city.x)
            .setOldY(city.y)
            .build()
    }

    /*
     功能：切换原服主城的跨服保护虚影态。
     */
    suspend fun handleToggleCrossShadow(
        slgRegionActor: SlgRegionActor,
        slgToggleCrossShadowAsk: SlgToggleCrossShadowAsk,
    ): SlgToggleCrossShadowAnswer {
        // 1. 定位本分块内玩家主城并更新跨服虚影保护标记
        val state = slgRegionActor.state
        val city = state.objId2EntityMap.values.firstOrNull {
            it.objType == ESlgMapObjType.city && it.ownerPlayerId == slgToggleCrossShadowAsk.playerId
        } ?: return SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
        val updated = city.copy(crossShadow = slgToggleCrossShadowAsk.shadowOn)
        // 2. 持久化主城状态、广播 AOI 更新并返回原城坐标
        state.objId2EntityMap[city._id] = updated
        state.dirtyObjIdSet.add(city._id)
        Db.dbSlgMapObj.replace(updated)
        aoiManager.broadcastObjUpdate(state, updated)
        return SlgToggleCrossShadowAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHomeX(updated.x)
            .setHomeY(updated.y)
            .build()
    }

    /*
     功能：在同 Region 内执行随机或定点迁城（跨 Region 迁城由 SlgWorldCoordManager 组合摘城+建城完成）。
     */
    suspend fun handleRelocateCityInRegion(
        slgRegionActor: SlgRegionActor,
        slgRelocateCityAsk: SlgRelocateCityAsk,
    ): SlgRelocateCityAnswer {
        // 1. 定位原主城并按定点/随机模式校验或选取本分块内新的空闲 2×2 地块
        val state = slgRegionActor.state
        val city = state.objId2EntityMap.values.firstOrNull {
            it.objType == ESlgMapObjType.city && it.ownerPlayerId == slgRelocateCityAsk.playerId
        } ?: return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
        val terrain = slgWorldService.getTerrainMap()
        val newSlot = if (slgRelocateCityAsk.relocateMode == 2) {
            if (!isSlotFreeInRegion(state, terrain, slgRelocateCityAsk.targetX, slgRelocateCityAsk.targetY, 2, ignoreObjId = city._id)) {
                return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.SlgTileBlocked).build()
            }
            SlgTilePoint(slgRelocateCityAsk.targetX, slgRelocateCityAsk.targetY)
        } else {
            findFreeSlotInRegion(state, terrain, footprint = 2)
                ?: return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.SlgTileBlocked).build()
        }
        // 2. 释放旧占格、写入新坐标占格并持久化 MongoDB，同时向新旧视野推送移除与进入
        val oldX = city.x
        val oldY = city.y
        removeObjFromState(state, city, recordDbDelete = false)
        val moved = city.copy(x = newSlot.x, y = newSlot.y)
        placeObjInState(state, moved, markDirty = true)
        Db.dbSlgMapObj.replace(moved)
        aoiManager.broadcastObjRemoved(state, city._id, oldX, oldY)
        aoiManager.broadcastObjUpdate(state, moved)
        return SlgRelocateCityAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setNewX(moved.x)
            .setNewY(moved.y)
            .build()
    }

    /*
     功能：同步主城等级、战力、护盾与联盟归属变更，同时刷新本分块内该玩家在途部队的联盟归属并撤销已成友方/受保护目标的攻城预警。
     */
    suspend fun handleSyncCityState(
        slgRegionActor: SlgRegionActor,
        slgSyncCityStateAsk: SlgSyncCityStateAsk,
    ): SlgSyncCityStateAnswer {
        // 1. 同步更新本分块内玩家主城属性，并在开启护盾或成为友方时撤销指向该城的攻城预警
        val state = slgRegionActor.state
        val nowMs = GameClock.nowMillis()
        var handled = false
        val city = state.objId2EntityMap.values.firstOrNull {
            it.objType == ESlgMapObjType.city && it.ownerPlayerId == slgSyncCityStateAsk.playerId
        }
        if (city != null) {
            val safeMaxWallHp = slgSyncCityStateAsk.maxWallHp.coerceAtLeast(1000)
            val safeWallHp = slgSyncCityStateAsk.wallHp.coerceIn(0, safeMaxWallHp)
            val updated = city.copy(
                level = slgSyncCityStateAsk.castleLevel.coerceAtLeast(1),
                power = slgSyncCityStateAsk.power,
                guildId = slgSyncCityStateAsk.guildId,
                guildName = slgSyncCityStateAsk.guildName,
                shieldEndTimeMs = slgSyncCityStateAsk.shieldEndTimeMs,
                wallHp = safeWallHp,
                maxWallHp = safeMaxWallHp,
                burnEndTimeMs = if (safeWallHp >= safeMaxWallHp) 0L else city.burnEndTimeMs,
            )
            state.objId2EntityMap[city._id] = updated
            state.dirtyObjIdSet.add(city._id)
            aoiManager.broadcastObjUpdate(state, updated)
            handled = true

            // 防守方加入进攻方联盟或开启护盾时，立即撤销本分块内针对该主城的攻城红光预警
            val cityProtected = updated.shieldEndTimeMs > nowMs || updated.crossShadow
            for (incoming in state.troopId2EntityMap.values) {
                if (
                    incoming.state == SlgTroopState.SlgTroopMarching_VALUE &&
                    incoming.marchType == SlgMarchType.SlgMarchAttackCity_VALUE &&
                    incoming.targetObjId == updated._id
                ) {
                    val attackerGuildId = resolveLiveGuildId(incoming.ownerPlayerId, incoming.guildId)
                    if (cityProtected || isFriendlyFaction(incoming.ownerPlayerId, attackerGuildId, updated.ownerPlayerId, updated.guildId)) {
                        notifyCityAttackWarn(state, incoming, active = false)
                    }
                }
            }
        }

        // 2. 同步刷新本分块内该玩家所有在外部队的联盟归属、穿格行军线与友方攻城预警撤销
        // 同步刷新本分块内该玩家所有在外部队的最新联盟归属（涵盖同分块与跨分块行军）
        val troopIds = state.troopId2EntityMap.keys.toList()
        for (troopId in troopIds) {
            val troop = state.troopId2EntityMap[troopId] ?: continue
            if (troop.ownerPlayerId != slgSyncCityStateAsk.playerId) {
                continue
            }
            if (troop.guildId == slgSyncCityStateAsk.guildId && troop.guildName == slgSyncCityStateAsk.guildName) {
                continue
            }
            val updatedTroop = troop.copy(
                guildId = slgSyncCityStateAsk.guildId,
                guildName = slgSyncCityStateAsk.guildName,
            )
            state.troopId2EntityMap[troopId] = updatedTroop
            state.dirtyTroopIdSet.add(troopId)
            val cellIndex = state.aoiGrid.cellIndexForWorld(updatedTroop.curX100 / 100, updatedTroop.curY100 / 100)
            aoiManager.broadcastTroopUpdate(state, updatedTroop, cellIndex, cellIndex)
            if (
                updatedTroop.state == SlgTroopState.SlgTroopMarching_VALUE ||
                updatedTroop.state == SlgTroopState.SlgTroopReturning_VALUE
            ) {
                syncPassingLinesForTroop(updatedTroop, remove = false)
            }
            // 进攻方行军中途加入目标主城所在联盟时，立即撤销防守方攻城红光预警
            if (
                updatedTroop.state == SlgTroopState.SlgTroopMarching_VALUE &&
                updatedTroop.marchType == SlgMarchType.SlgMarchAttackCity_VALUE &&
                updatedTroop.targetObjId > 0L
            ) {
                val targetCity = state.objId2EntityMap[updatedTroop.targetObjId]
                    ?: slgWorldService.findCityByObjId(updatedTroop.targetObjId)
                if (targetCity != null &&
                    isFriendlyFaction(updatedTroop.ownerPlayerId, updatedTroop.guildId, targetCity.ownerPlayerId, targetCity.guildId)
                ) {
                    notifyCityAttackWarn(state, updatedTroop, active = false)
                }
            }
            handled = true
        }

        return SlgSyncCityStateAnswer.newBuilder().setOk(handled).build()
    }

    /*
     功能：在出发 Region 内创建一条出征行军部队（三段式 A* 寻路 + 穿格行军线同步 + 敌袭红光告警）。
     */
    suspend fun handleCreateMarch(slgRegionActor: SlgRegionActor, slgCreateMarchAsk: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        // 1. 校验出征兵力数量以及目标阵营友好性、护盾保护与矿点友军占用前置条件
        val state = slgRegionActor.state
        val marchCreateReq = slgCreateMarchAsk.request
        val totalTroops = marchCreateReq.unitId2CountMapMap.values.sum()
        if (totalTroops <= 0 && marchCreateReq.marchType != SlgMarchType.SlgMarchScout && marchCreateReq.marchType != SlgMarchType.SlgMarchAllianceTrade) {
            return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotEnough).build()
        }
        val nowMs = GameClock.nowMillis()
        // 严格阵营与护盾前置校验：同联盟/自身友好不可攻打或侦查，有和平护盾或跨服虚影的敌方主城不可攻打或侦查
        if (marchCreateReq.marchType == SlgMarchType.SlgMarchAttackCity ||
            marchCreateReq.marchType == SlgMarchType.SlgMarchRallyStart ||
            marchCreateReq.marchType == SlgMarchType.SlgMarchScout
        ) {
            val targetCity = if (marchCreateReq.targetObjId > 0L) {
                slgWorldService.findCityByObjId(marchCreateReq.targetObjId)
            } else {
                null
            }
            if (targetCity != null) {
                if (isFriendlyFaction(slgCreateMarchAsk.playerId, slgCreateMarchAsk.guildId, targetCity.ownerPlayerId, targetCity.guildId)) {
                    return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
                }
                if (targetCity.shieldEndTimeMs > nowMs || targetCity.crossShadow) {
                    return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.SlgTargetShielded).build()
                }
            }
        }
        if ((marchCreateReq.marchType == SlgMarchType.SlgMarchAttackTroop || marchCreateReq.marchType == SlgMarchType.SlgMarchRallyIntercept) &&
            marchCreateReq.targetTroopId > 0L
        ) {
            val targetTroop = state.troopId2EntityMap[marchCreateReq.targetTroopId]
            if (targetTroop != null) {
                val targetGuildId = resolveLiveGuildId(targetTroop.ownerPlayerId, targetTroop.guildId)
                if (isFriendlyFaction(slgCreateMarchAsk.playerId, slgCreateMarchAsk.guildId, targetTroop.ownerPlayerId, targetGuildId)) {
                    return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
                }
            }
        }
        if (marchCreateReq.marchType == SlgMarchType.SlgMarchAttackBuilding && marchCreateReq.targetObjId > 0L) {
            val targetBuilding = state.objId2EntityMap[marchCreateReq.targetObjId]
            if (targetBuilding != null &&
                isFriendlyFaction(slgCreateMarchAsk.playerId, slgCreateMarchAsk.guildId, targetBuilding.ownerPlayerId, targetBuilding.guildId)
            ) {
                return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
            }
        }
        if (marchCreateReq.marchType == SlgMarchType.SlgMarchGatherResource && marchCreateReq.targetObjId > 0L) {
            val node = state.objId2EntityMap[marchCreateReq.targetObjId]
            if (node != null && node.gatheringTroopId > 0L) {
                val occupier = state.troopId2EntityMap[node.gatheringTroopId]
                if (occupier != null && occupier.state == SlgTroopState.SlgTroopGathering_VALUE) {
                    val occupierGuildId = resolveLiveGuildId(occupier.ownerPlayerId, occupier.guildId)
                    if (isFriendlyFaction(slgCreateMarchAsk.playerId, slgCreateMarchAsk.guildId, occupier.ownerPlayerId, occupierGuildId)) {
                        return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
                    }
                }
            }
        }
        // 2. 执行 A* 寻路、汇总部队衍生属性（主兵种/射程/最慢移速/总负重）并推算行军耗时
        val terrain = slgWorldService.getTerrainMap()
        val isScout = marchCreateReq.marchType == SlgMarchType.SlgMarchScout
        val waypoints = SlgAStarPathfinder.findPath(
            terrain = terrain,
            startX = slgCreateMarchAsk.fromX,
            startY = slgCreateMarchAsk.fromY,
            goalX = marchCreateReq.targetX,
            goalY = marchCreateReq.targetY,
            ignoreTerrain = isScout,
        )
        val (primaryClass, rangeX100, speedX10, totalLoad) = computeTroopDerivedStats(
            unitId2CountMap = marchCreateReq.unitId2CountMapMap,
            attrLoadPct = slgCreateMarchAsk.attrSnapshot.loadCapPct,
            isScout = isScout,
        )
        val distance = SlgAStarPathfinder.totalDistance(waypoints).coerceAtLeast(1.0)
        val targetFootprint = if (marchCreateReq.targetObjId > 0L) (state.objId2EntityMap[marchCreateReq.targetObjId]?.footprint ?: 1) else 1
        val stopDistanceTiles = resolveMarchStopDistX100(
            marchType = marchCreateReq.marchTypeValue,
            attackRangeX100 = rangeX100,
            targetFootprint = targetFootprint,
            isReturning = false,
        ) / 100.0
        val effectiveDistance = (distance - stopDistanceTiles).coerceAtLeast(0.4)
        val speedTilesPerSec = (speedX10 / 10.0) * (10000 + slgCreateMarchAsk.attrSnapshot.marchSpeedPct).coerceAtLeast(5000) / 10000.0
        val travelMs = ((effectiveDistance / speedTilesPerSec.coerceAtLeast(0.8)) * 1000.0).toLong().coerceAtLeast(1200L)
        // 3. 构建部队实体并登记至分块状态、AOI 视野、穿格行军线、全局索引与敌袭攻城预警
        val nowMillis = GameClock.nowMillis()
        val troopId = idService.newSlgTroopId()
        val troop = DbSlgTroop(
            _id = troopId,
            mapId = state.mapId,
            regionX = state.regionX,
            regionY = state.regionY,
            ownerPlayerId = slgCreateMarchAsk.playerId,
            ownerName = slgCreateMarchAsk.nickname,
            gameNodeId = slgCreateMarchAsk.gameNodeId,
            guildId = slgCreateMarchAsk.guildId,
            guildName = slgCreateMarchAsk.guildName,
            homeSectorId = slgCreateMarchAsk.homeSectorId,
            marchType = marchCreateReq.marchTypeValue,
            state = SlgTroopState.SlgTroopMarching_VALUE,
            primaryUnitClass = primaryClass,
            leadHeroId = slgCreateMarchAsk.heroesList.firstOrNull()?.heroId ?: marchCreateReq.heroIdsList.firstOrNull() ?: 0,
            heroSnapshots = slgCreateMarchAsk.heroesList.map { heroProto ->
                SlgHeroData(
                    heroId = heroProto.heroId,
                    level = heroProto.level,
                    star = heroProto.star,
                    activeSkillLv = heroProto.activeSkillLv,
                    passiveSkillLv = heroProto.passiveSkillLv,
                )
            },
            unitId2CountMap = marchCreateReq.unitId2CountMapMap.toMap(),
            initTotalTroops = totalTroops,
            attackRangeX100 = rangeX100,
            moveSpeedX10 = speedX10,
            loadCap = totalLoad,
            curX100 = slgCreateMarchAsk.fromX * 100,
            curY100 = slgCreateMarchAsk.fromY * 100,
            originX = slgCreateMarchAsk.fromX,
            originY = slgCreateMarchAsk.fromY,
            targetX = marchCreateReq.targetX,
            targetY = marchCreateReq.targetY,
            targetObjId = marchCreateReq.targetObjId,
            targetTroopId = marchCreateReq.targetTroopId,
            rallyId = marchCreateReq.rallyId,
            waypoints = waypoints,
            waypointIndex = if (waypoints.size > 1) 1 else 0,
            departTimeMs = nowMillis,
            arriveTimeMs = nowMillis + travelMs,
            lastTickAtMs = nowMillis,
            carriedItems = marchCreateReq.tradeResMapMap.toMap(),
            attrSnapshot = SlgBattleAttrSnapshot(
                atk = slgCreateMarchAsk.attrSnapshot.atk,
                def = slgCreateMarchAsk.attrSnapshot.def,
                hp = slgCreateMarchAsk.attrSnapshot.hp,
                marchSpeedPct = slgCreateMarchAsk.attrSnapshot.marchSpeedPct,
                gatherSpeedPct = slgCreateMarchAsk.attrSnapshot.gatherSpeedPct,
                loadCapPct = slgCreateMarchAsk.attrSnapshot.loadCapPct,
                dmgUpPct = slgCreateMarchAsk.attrSnapshot.dmgUpPct,
                dmgDownPct = slgCreateMarchAsk.attrSnapshot.dmgDownPct,
                rageGainPct = slgCreateMarchAsk.attrSnapshot.rageGainPct,
                critRatePct = slgCreateMarchAsk.attrSnapshot.critRatePct,
                critDmgPct = slgCreateMarchAsk.attrSnapshot.critDmgPct,
            ),
            campOnArrive = marchCreateReq.marchType == SlgMarchType.SlgMarchMoveAndCamp,
        )
        placeTroopInState(state, troop, markDirty = true)
        val cellIndex = state.aoiGrid.cellIndexForWorld(slgCreateMarchAsk.fromX, slgCreateMarchAsk.fromY)
        aoiManager.broadcastTroopUpdate(state, troop, -1, cellIndex)
        syncPassingLinesForTroop(troop, remove = false)
        slgWorldService.updateTroopRegionIndex(troop._id, troop.ownerPlayerId, state.regionX, state.regionY)

        // 若目标为敌方主城，按全局主城投影 + 防守方真实在线 Game 节点发送红光攻城预警（离线则不发无效 RPC，待重连订阅时补推）
        notifyCityAttackWarn(state, troop, active = true)

        return SlgCreateMarchAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTroop(aoiManager.toTroopBrief(troop, state))
            .build()
    }

    /*
     功能：派出高速无视地形斥候侦查部队。
     */
    suspend fun handleCreateScout(slgRegionActor: SlgRegionActor, slgCreateScoutAsk: SlgCreateScoutAsk): SlgCreateScoutAnswer {
        // 1. 将斥候侦查请求转换为斥候类型的标准行军创建请求
        val scoutMarchCreateReq = game.proto.SlgMarchCreateReq.newBuilder()
            .setMarchType(SlgMarchType.SlgMarchScout)
            .setTargetX(slgCreateScoutAsk.request.targetX)
            .setTargetY(slgCreateScoutAsk.request.targetY)
            .setTargetObjId(slgCreateScoutAsk.request.targetObjId)
            .build()
        // 2. 复用行军创建管线派出斥候并封装侦查回包
        val answer = handleCreateMarch(
            slgRegionActor,
            SlgCreateMarchAsk.newBuilder()
                .setMapId(slgCreateScoutAsk.mapId)
                .setPlayerId(slgCreateScoutAsk.playerId)
                .setNickname(slgCreateScoutAsk.nickname)
                .setGameNodeId(slgCreateScoutAsk.gameNodeId)
                .setGuildId(slgCreateScoutAsk.guildId)
                .setFromX(slgCreateScoutAsk.fromX)
                .setFromY(slgCreateScoutAsk.fromY)
                .setRequest(scoutMarchCreateReq)
                .build(),
        )
        return SlgCreateScoutAnswer.newBuilder()
            .setCode(answer.code)
            .setTroop(answer.troop)
            .build()
    }

    /*
     功能：处理自由行军中途改目标、战中拉扯走位、切换集火目标或野外扎营。
     */
    fun handleRedirectMarch(slgRegionActor: SlgRegionActor, slgRedirectMarchAsk: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        // 1. 校验部队存在及归属权，若正处战斗中则直接转发战中切换集火或风筝走位指令
        val state = slgRegionActor.state
        val troop = state.troopId2EntityMap[slgRedirectMarchAsk.request.troopId]
            ?: return SlgRedirectMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        if (troop.ownerPlayerId != slgRedirectMarchAsk.playerId) {
            return SlgRedirectMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        }
        // 战斗中支持动态切换集火目标或风筝拉扯走位
        if (troop.state == SlgTroopState.SlgTroopFighting_VALUE && troop.battleId > 0L) {
            if (slgRedirectMarchAsk.request.targetTroopId > 0L) {
                slgBattleService.postBattleCommand(
                    battleId = troop.battleId,
                    unitEntityId = troop._id,
                    commandType = 1,
                    targetEntityId = slgRedirectMarchAsk.request.targetTroopId,
                )
            } else {
                slgBattleService.postBattleCommand(
                    battleId = troop.battleId,
                    unitEntityId = troop._id,
                    commandType = 2,
                    moveX100 = slgRedirectMarchAsk.request.targetX * 100,
                    moveY100 = slgRedirectMarchAsk.request.targetY * 100,
                )
            }
            return SlgRedirectMarchAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setTroop(aoiManager.toTroopBrief(troop, state))
                .build()
        }
        // 2. 非战斗态从当前坐标重新 A* 寻路、释放原采集占矿并更新新目标航点与到达时间
        val terrain = slgWorldService.getTerrainMap()
        val currentTileX = troop.curX100 / 100
        val currentTileY = troop.curY100 / 100
        val waypoints = SlgAStarPathfinder.findPath(
            terrain = terrain,
            startX = currentTileX,
            startY = currentTileY,
            goalX = slgRedirectMarchAsk.request.targetX,
            goalY = slgRedirectMarchAsk.request.targetY,
            ignoreTerrain = troop.marchType == SlgMarchType.SlgMarchScout_VALUE,
        )
        val distance = SlgAStarPathfinder.totalDistance(waypoints).coerceAtLeast(1.0)
        val speedTilesPerSec = (troop.moveSpeedX10 / 10.0) *
            (10000 + troop.attrSnapshot.marchSpeedPct).coerceAtLeast(5000) / 10000.0
        val travelMs = ((distance / speedTilesPerSec.coerceAtLeast(0.8)) * 1000.0).toLong().coerceAtLeast(1000L)
        val nowMillis = GameClock.nowMillis()
        releaseGatheringNodeIfHeld(state, troop)
        val updated = troop.copy(
            state = SlgTroopState.SlgTroopMarching_VALUE,
            targetX = slgRedirectMarchAsk.request.targetX,
            targetY = slgRedirectMarchAsk.request.targetY,
            targetObjId = slgRedirectMarchAsk.request.targetObjId,
            targetTroopId = slgRedirectMarchAsk.request.targetTroopId,
            waypoints = waypoints,
            waypointIndex = if (waypoints.size > 1) 1 else 0,
            departTimeMs = nowMillis,
            arriveTimeMs = nowMillis + travelMs,
            lastTickAtMs = nowMillis,
            campOnArrive = slgRedirectMarchAsk.request.campOnArrive,
        )
        // 3. 回写部队状态、广播 AOI 并替换跨区穿格行军线
        state.troopId2EntityMap[troop._id] = updated
        state.dirtyTroopIdSet.add(troop._id)
        val cellIndex = state.aoiGrid.cellIndexForWorld(currentTileX, currentTileY)
        aoiManager.broadcastTroopUpdate(state, updated, cellIndex, cellIndex)
        replacePassingLinesForTroop(troop, updated)
        return SlgRedirectMarchAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTroop(aoiManager.toTroopBrief(updated, state))
            .build()
    }

    /*
     功能：执行行军加速，按万分比缩短剩余行军时间。
     */
    fun handleSpeedupMarch(slgRegionActor: SlgRegionActor, slgSpeedupMarchAsk: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        // 1. 校验部队存在及归属玩家身份
        val state = slgRegionActor.state
        val troop = state.troopId2EntityMap[slgSpeedupMarchAsk.troopId]
            ?: return SlgSpeedupMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        if (troop.ownerPlayerId != slgSpeedupMarchAsk.playerId) {
            return SlgSpeedupMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        }
        // 2. 按万分比缩减剩余到达时间并等比例提升当前行军速度
        val nowMillis = GameClock.nowMillis()
        val remainingMs = (troop.arriveTimeMs - nowMillis).coerceAtLeast(0L)
        val cutMs = (remainingMs * slgSpeedupMarchAsk.reduceRatioBp.coerceIn(500, 9000)) / 10000L
        val newSpeedX10 = (troop.moveSpeedX10 * 10000 / (10000 - slgSpeedupMarchAsk.reduceRatioBp.coerceIn(500, 8000))).coerceAtMost(120)
        val updated = troop.copy(
            arriveTimeMs = maxOf(nowMillis + 500L, troop.arriveTimeMs - cutMs),
            moveSpeedX10 = newSpeedX10,
            lastTickAtMs = nowMillis,
        )
        // 3. 回写脏状态、广播视野更新并返回加速后部队快照
        state.troopId2EntityMap[troop._id] = updated
        state.dirtyTroopIdSet.add(troop._id)
        val cellIndex = state.aoiGrid.cellIndexForWorld(updated.curX100 / 100, updated.curY100 / 100)
        aoiManager.broadcastTroopUpdate(state, updated, cellIndex, cellIndex)
        return SlgSpeedupMarchAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTroop(aoiManager.toTroopBrief(updated, state))
            .build()
    }

    /*
     功能：处理撤军返城或战中主动脱战撤离（攻城部队撤离时同步撤销防守方红光攻城预警）。
     */
    suspend fun handleRecallMarch(slgRegionActor: SlgRegionActor, slgRecallMarchAsk: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        // 1. 校验部队存在及归属权，若正处战斗中则下发战中撤军脱战指令
        val state = slgRegionActor.state
        val troop = state.troopId2EntityMap[slgRecallMarchAsk.troopId]
            ?: return SlgRecallMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        if (slgRecallMarchAsk.playerId > 0L && troop.ownerPlayerId != slgRecallMarchAsk.playerId) {
            return SlgRecallMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        }
        if (troop.state == SlgTroopState.SlgTroopFighting_VALUE && troop.battleId > 0L) {
            slgBattleService.postBattleCommand(
                battleId = troop.battleId,
                unitEntityId = troop._id,
                commandType = 3,
            )
            return SlgRecallMarchAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setTroop(aoiManager.toTroopBrief(troop, state))
                .build()
        }
        // 2. 撤销攻城红光预警并切换部队为掉头返城状态
        notifyCityAttackWarn(state, troop, active = false)
        val returning = switchTroopToReturning(state, troop, slgWorldService.getTerrainMap())
        return SlgRecallMarchAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setTroop(aoiManager.toTroopBrief(returning, state))
            .build()
    }

    /*
     功能：跨分块查找受袭敌方主城并解析防守方真实在线 Game 节点推送/撤销红光预警（防守方离线时不发无效 RPC）。
     */
    private suspend fun notifyCityAttackWarn(
        state: SlgRegionActorState,
        troop: DbSlgTroop,
        active: Boolean,
    ) {
        // 1. 仅针对攻城行军解析目标敌方主城及防守方玩家 ID
        if (troop.marchType != SlgMarchType.SlgMarchAttackCity_VALUE || troop.targetObjId <= 0L) {
            return
        }
        val targetCity = state.objId2EntityMap[troop.targetObjId]
            ?: slgWorldService.findCityByObjId(troop.targetObjId)
            ?: return
        val defenderId = targetCity.ownerPlayerId
        if (defenderId <= 0L || defenderId == troop.ownerPlayerId) {
            return
        }
        // 2. 查找防守方当前真实在线 Game 节点并下发/撤销攻城红光告警
        val defenderGameNodeId = state.aoiGrid.playerId2GameNodeIdMap[defenderId]
            ?: runCatching { PlayerOnlineService.getOnlineGameNodeId(defenderId) }.getOrNull()
            ?: return
        if (defenderGameNodeId > 0) {
            aoiManager.pushAttackWarn(state.mapId, defenderId, defenderGameNodeId, troop, active)
        }
    }

    /*
     功能：在本 Region 放置联盟领地旗帜或中心要塞。
     */
    suspend fun handleBuildGuildFlag(
        slgRegionActor: SlgRegionActor,
        slgBuildGuildFlagAsk: SlgBuildGuildFlagAsk,
    ): SlgBuildGuildFlagAnswer {
        // 1. 确定建筑占地尺寸并校验目标坐标可建造且无占格冲突
        val state = slgRegionActor.state
        val terrain = slgWorldService.getTerrainMap()
        val isAllianceFort = slgBuildGuildFlagAsk.objType == SlgMapObjType.SlgMapObjAllianceFort
        val footprint = if (isAllianceFort) 2 else 1
        if (!isSlotFreeInRegion(state, terrain, slgBuildGuildFlagAsk.x, slgBuildGuildFlagAsk.y, footprint)) {
            return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.SlgTileBlocked).build()
        }
        // 2. 创建联盟旗帜/要塞实体、落格持久化并广播进入视野
        val objId = idService.newSlgMapObjId()
        val flag = DbSlgMapObj(
            _id = objId,
            mapId = state.mapId,
            regionX = state.regionX,
            regionY = state.regionY,
            objType = slgBuildGuildFlagAsk.objTypeValue,
            configId = if (isAllianceFort) 901 else 801,
            x = slgBuildGuildFlagAsk.x,
            y = slgBuildGuildFlagAsk.y,
            footprint = footprint,
            level = 1,
            name = if (isAllianceFort) "${slgBuildGuildFlagAsk.guildName}要塞" else "${slgBuildGuildFlagAsk.guildName}领地旗帜",
            ownerPlayerId = slgBuildGuildFlagAsk.playerId,
            guildId = slgBuildGuildFlagAsk.guildId,
            guildName = slgBuildGuildFlagAsk.guildName,
            garrisonTroops = 1000,
            maxGarrisonTroops = 5000,
            buildProgressPermille = 500,
        )
        placeObjInState(state, flag, markDirty = true)
        Db.dbSlgMapObj.replace(flag)
        aoiManager.broadcastObjUpdate(state, flag)
        return SlgBuildGuildFlagAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setObjId(objId)
            .build()
    }

    /*
     功能：接收 SlgBattleActor 推送的 1Hz 战斗帧广播与战毕结算回写。
     */
    suspend fun handleBattleUpdate(slgRegionActor: SlgRegionActor, slgRegionBattleUpdateAsk: SlgRegionBattleUpdateAsk) {
        // 1. 广播本拍 1Hz 战斗帧至周边视野观察者，未终局时直接返回
        val state = slgRegionActor.state
        aoiManager.broadcastBattleFrame(
            state,
            slgRegionBattleUpdateAsk.centerX,
            slgRegionBattleUpdateAsk.centerY,
            slgRegionBattleUpdateAsk.frameBytes.toByteArray(),
        )
        if (!slgRegionBattleUpdateAsk.finished || slgRegionBattleUpdateAsk.settleJson.isBlank()) {
            return
        }
        val settle = runCatching {
            json.decodeFromString(SlgBattleSettleSummary.serializer(), slgRegionBattleUpdateAsk.settleJson)
        }.getOrNull() ?: return

        val terrain = slgWorldService.getTerrainMap()
        // 2. 按战斗目标类型结算静态实体（删野怪 / 攻城掠夺烧墙与城破飞城 / 战略据点易主与 KvK 积分上报）
        // 1) 更新目标静态实体（打怪胜利删除野怪、攻城掠夺触发烧墙与资源掠夺、据点/王座易主并上报 KvK 积分）
        val targetObj = if (settle.targetObjId > 0L) state.objId2EntityMap[settle.targetObjId] else null
        var plunderItems: Map<Int, Long> = emptyMap()
        if (targetObj != null) {
            when {
                settle.targetObjDestroyed && (targetObj.objType == ESlgMapObjType.monster || targetObj.objType == ESlgMapObjType.elite_boss) -> {
                    removeObjFromState(state, targetObj)
                    aoiManager.broadcastObjRemoved(state, targetObj._id, targetObj.x, targetObj.y)
                }
                targetObj.objType == ESlgMapObjType.city && settle.attackerWon -> {
                    val nowMillis = GameClock.nowMillis()
                    val burnEnd = nowMillis + 30 * 60_000L
                    val wallDamage = maxOf(2000, (targetObj.maxWallHp * 35) / 100)
                    val newWallHp = (targetObj.wallHp - wallDamage).coerceAtLeast(0)
                    val defenderGameNodeId = runCatching {
                        PlayerOnlineService.getOnlineGameNodeId(targetObj.ownerPlayerId)
                    }.getOrNull() ?: 1
                    val plunderAnswer = runCatching {
                        Cluster.callGame(NodeId(defenderGameNodeId)) { gameStub ->
                            gameStub.notifySlgCityPlundered(
                                GameSlgCityPlunderedAsk.newBuilder()
                                    .setDefenderPlayerId(targetObj.ownerPlayerId)
                                    .setAttackerPlayerId(settle.newOwnerPlayerId)
                                    .setWallDamage(wallDamage)
                                    .setBurnEndTimeMs(burnEnd)
                                    .setPlunderCap(50000L)
                                    .build(),
                            )
                        }
                    }.getOrNull()
                    if (plunderAnswer != null) {
                        plunderItems = plunderAnswer.plunderedMap
                    }
                    val updatedCity = targetObj.copy(wallHp = newWallHp, burnEndTimeMs = burnEnd)
                    state.objId2EntityMap[targetObj._id] = updatedCity
                    state.dirtyObjIdSet.add(targetObj._id)
                    aoiManager.broadcastObjUpdate(state, updatedCity)
                    if (newWallHp <= 0) {
                        slgWorldService.triggerCityBurnoutFlyAwayAsync(
                            mapId = state.mapId,
                            defenderPlayerId = targetObj.ownerPlayerId,
                            attackerPlayerId = settle.newOwnerPlayerId,
                            maxWallHp = targetObj.maxWallHp,
                        )
                    }
                }
                targetObj.objType in listOf(
                    ESlgMapObjType.pass_gate,
                    ESlgMapObjType.altar,
                    ESlgMapObjType.wonder,
                    ESlgMapObjType.alliance_flag,
                    ESlgMapObjType.alliance_fort,
                ) -> {
                    if (settle.attackerWon && settle.newOwnerGuildId > 0L) {
                        val captured = targetObj.copy(
                            guildId = settle.newOwnerGuildId,
                            guildName = settle.newOwnerGuildName.ifBlank { "联盟#${settle.newOwnerGuildId}" },
                            ownerPlayerId = settle.newOwnerPlayerId,
                            ownerName = settle.newOwnerPlayerName,
                            garrisonTroops = 1000,
                            occupyStartMs = GameClock.nowMillis(),
                        )
                        state.objId2EntityMap[targetObj._id] = captured
                        state.dirtyObjIdSet.add(targetObj._id)
                        aoiManager.broadcastObjUpdate(state, captured)
                        if (state.mapId >= 10000) {
                            Cluster.postCenter { centerStub ->
                                centerStub.slgKvkReportScore(
                                    CenterSlgKvkReportScoreAsk.newBuilder()
                                        .setPlayerId(settle.newOwnerPlayerId)
                                        .setSectorId(1)
                                        .setScoreDelta(if (targetObj.objType == ESlgMapObjType.wonder) 5000L else 1000L)
                                        .setKillDelta(0L)
                                        .build(),
                                )
                            }
                        }
                    } else {
                        val updatedNode = targetObj.copy(garrisonTroops = settle.targetRemainTroops.coerceAtLeast(0))
                        state.objId2EntityMap[targetObj._id] = updatedNode
                        state.dirtyObjIdSet.add(targetObj._id)
                        aoiManager.broadcastObjUpdate(state, updatedNode)
                    }
                }
            }
        }

        // 3. 合并战利品与掠夺资源回写各参战部队，全灭直接回城结算、残兵掉头返城
        // 2) 更新所有参战玩家部队状态并遣返城池
        for ((troopId, remainUnits) in settle.troopId2RemainUnitMap) {
            val troop = state.troopId2EntityMap[troopId] ?: continue
            val rewardItems = LinkedHashMap<Int, Long>(troop.carriedItems)
            for ((itemId, count) in settle.troopId2RewardItemsMap[troopId].orEmpty()) {
                rewardItems[itemId] = (rewardItems[itemId] ?: 0L) + count
            }
            if (settle.attackerWon && troop.ownerPlayerId == settle.newOwnerPlayerId) {
                for ((itemId, count) in plunderItems) {
                    rewardItems[itemId] = (rewardItems[itemId] ?: 0L) + count
                }
            }
            val updatedTroop = troop.copy(
                battleId = 0L,
                unitId2CountMap = remainUnits,
                carriedItems = rewardItems,
                heroExpPending = troop.heroExpPending + (settle.troopId2HeroExpMap[troopId] ?: 0),
            )
            state.troopId2EntityMap[troopId] = updatedTroop
            notifyCityAttackWarn(state, updatedTroop, active = false)
            if (remainUnits.values.sum() <= 0) {
                // 全军重伤/溃败：直接走回城结算释放英雄
                finishTroopReturn(state, updatedTroop)
            } else {
                switchTroopToReturning(state, updatedTroop, terrain)
            }
        }
    }

    /**
     * 计算各类行军在目标外缘应停下的物理半径 / 射程距离（x100 格），避免部队与野怪/资源田/城池重合重叠：
     * - 返城 / 野外扎营：0（直达落点）；
     * - 远程攻击（弓450/法500）：停在自身射程内缘（4.2 / 4.7 格）远程施法或齐射；
     * - 近战攻击（步/骑150）：停在目标建筑外缘（1.8 格起，随 footprint 递增），贴身对峙不穿模；
     * - 采集/探索/侦查：停在资源点外侧 1.4 格处。
     */
    private fun resolveMarchStopDistX100(
        marchType: Int,
        attackRangeX100: Int,
        targetFootprint: Int,
        isReturning: Boolean,
    ): Double {
        // 1. 返城与野外扎营直达落点，停靠半径为 0
        if (isReturning || marchType == SlgMarchType.SlgMarchMoveAndCamp_VALUE) {
            return 0.0
        }
        // 2. 按战斗远程/近战射程或采集/侦查类型返回对应的防穿模停靠外缘距离
        return when (marchType) {
            SlgMarchType.SlgMarchAttackMonster_VALUE,
            SlgMarchType.SlgMarchAttackTroop_VALUE,
            SlgMarchType.SlgMarchAttackCity_VALUE,
            SlgMarchType.SlgMarchAttackBuilding_VALUE,
            SlgMarchType.SlgMarchRallyStart_VALUE,
            SlgMarchType.SlgMarchRallyIntercept_VALUE -> {
                val bodyPadding = (targetFootprint.coerceAtLeast(1) - 1) * 40.0
                if (attackRangeX100 > 200) {
                    (attackRangeX100 - 30.0 + bodyPadding * 0.5).coerceAtLeast(220.0)
                } else {
                    attackRangeX100.coerceAtLeast(150).toDouble() + 30.0 + bodyPadding
                }
            }
            SlgMarchType.SlgMarchGatherResource_VALUE,
            SlgMarchType.SlgMarchExploreDiscovery_VALUE,
            SlgMarchType.SlgMarchScout_VALUE -> 140.0
            else -> 0.0
        }
    }

    private suspend fun advanceMarchingTroop(
        state: SlgRegionActorState,
        troop: DbSlgTroop,
        nowMillis: Long,
        terrain: SlgTerrainMap,
    ) {
        // 1. 计算本拍位移步长、目标外缘停靠半径与是否已满足到达条件
        val deltaSeconds = ((nowMillis - troop.lastTickAtMs).coerceIn(100L, 5000L)) / 1000.0
        val speedTilesPerSec = (troop.moveSpeedX10 / 10.0) *
            (10000 + troop.attrSnapshot.marchSpeedPct).coerceAtLeast(5000) / 10000.0
        var stepX100 = (speedTilesPerSec * deltaSeconds * 100.0).coerceAtLeast(15.0)
        var currentX = troop.curX100.toDouble()
        var currentY = troop.curY100.toDouble()
        var waypointIndex = troop.waypointIndex.coerceIn(0, maxOf(0, troop.waypoints.size - 1))

        val isReturning = troop.state == SlgTroopState.SlgTroopReturning_VALUE
        val targetObj = if (!isReturning && troop.targetObjId > 0L) state.objId2EntityMap[troop.targetObjId] else null
        val stopDistanceX100 = resolveMarchStopDistX100(
            marchType = troop.marchType,
            attackRangeX100 = troop.attackRangeX100,
            targetFootprint = targetObj?.footprint ?: 1,
            isReturning = isReturning,
        )
        val endPoint = troop.waypoints.lastOrNull()
        val finalX = (endPoint?.x ?: troop.targetX) * 100.0
        val finalY = (endPoint?.y ?: troop.targetY) * 100.0

        var arrived = troop.waypoints.isEmpty() || nowMillis >= troop.arriveTimeMs
        if (!arrived && stopDistanceX100 > 0.0 && hypot(finalX - currentX, finalY - currentY) <= stopDistanceX100) {
            arrived = true
        }

        // 2. 沿 A* 航点折线推进坐标，抵达射程外缘或终点时精准对齐停靠点
        if (!arrived) {
            while (stepX100 > 0.0 && waypointIndex < troop.waypoints.size) {
                val waypoint = troop.waypoints[waypointIndex]
                val targetX = waypoint.x * 100.0
                val targetY = waypoint.y * 100.0
                val previousX = currentX
                val previousY = currentY
                val distance = hypot(targetX - currentX, targetY - currentY)
                if (distance <= stepX100) {
                    currentX = targetX
                    currentY = targetY
                    stepX100 -= distance
                    waypointIndex += 1
                } else {
                    currentX += (targetX - currentX) / distance * stepX100
                    currentY += (targetY - currentY) / distance * stepX100
                    stepX100 = 0.0
                }
                if (stopDistanceX100 > 0.0) {
                    val distanceToFinal = hypot(finalX - currentX, finalY - currentY)
                    if (distanceToFinal <= stopDistanceX100) {
                        // 刚好停在射程/物理半径外缘，不与目标重叠
                        val vectorX = previousX - finalX
                        val vectorY = previousY - finalY
                        val vectorLength = hypot(vectorX, vectorY)
                        if (vectorLength > 1.0) {
                            currentX = finalX + (vectorX / vectorLength) * stopDistanceX100
                            currentY = finalY + (vectorY / vectorLength) * stopDistanceX100
                        }
                        arrived = true
                        break
                    }
                }
            }
            if (waypointIndex >= troop.waypoints.size) {
                arrived = true
            }
        }
        if (arrived && troop.waypoints.isNotEmpty()) {
            if (stopDistanceX100 > 0.0) {
                val distanceToFinal = hypot(finalX - currentX, finalY - currentY)
                if (distanceToFinal > stopDistanceX100 || distanceToFinal < stopDistanceX100 * 0.75) {
                    val referenceX = if (hypot(currentX - finalX, currentY - finalY) > 1.0) currentX else troop.originX * 100.0
                    val referenceY = if (hypot(currentX - finalX, currentY - finalY) > 1.0) currentY else troop.originY * 100.0
                    val vectorX = referenceX - finalX
                    val vectorY = referenceY - finalY
                    val vectorLength = hypot(vectorX, vectorY)
                    if (vectorLength > 1.0) {
                        currentX = finalX + (vectorX / vectorLength) * stopDistanceX100
                        currentY = finalY + (vectorY / vectorLength) * stopDistanceX100
                    }
                }
            } else {
                currentX = finalX
                currentY = finalY
            }
        }

        // 3. 若跨越分块边界则执行无锁单向异步 Handover 交接至新分块
        val newX100 = currentX.roundToInt().coerceIn(0, (terrain.mapSize - 1) * 100)
        val newY100 = currentY.roundToInt().coerceIn(0, (terrain.mapSize - 1) * 100)
        val newTileX = newX100 / 100
        val newTileY = newY100 / 100
        val oldTileX = troop.curX100 / 100
        val oldTileY = troop.curY100 / 100

        val regionSize = SlgConfigModule.regionSize
        val newRegionX = (newTileX / regionSize).coerceIn(0, SlgConfigModule.regionGridCount - 1)
        val newRegionY = (newTileY / regionSize).coerceIn(0, SlgConfigModule.regionGridCount - 1)

        val movedTroop = troop.copy(
            curX100 = newX100,
            curY100 = newY100,
            waypointIndex = waypointIndex,
            lastTickAtMs = nowMillis,
        )

        // 跨越 100×100 分块边界：执行无锁单向异步 Handover（严禁 Region <-> Region 双向 call）
        if (newRegionX != state.regionX || newRegionY != state.regionY) {
            removeTroopFromState(state, troop)
            aoiManager.broadcastTroopRemoved(state, troop._id, oldTileX, oldTileY)
            val nextHandoverSeq = movedTroop.handoverSeq + 1
            val handedTroop = movedTroop.copy(regionX = newRegionX, regionY = newRegionY, handoverSeq = nextHandoverSeq)
            actorManagerService.postProto(
                SlgRegionActorId(state.mapId, newRegionX, newRegionY),
                SlgTroopHandoverAsk.newBuilder()
                    .setMapId(state.mapId)
                    .setTroopId(handedTroop._id)
                    .setHandoverSeq(nextHandoverSeq)
                    .setTroopJson(json.encodeToString(handedTroop))
                    .build(),
            )
            return
        }

        // 4. 更新本分块 AOI 桶归属与广播位置，已抵达终点时触发归城或到达结算
        val oldCellIndex = state.aoiGrid.cellIndexForWorld(oldTileX, oldTileY)
        val newCellIndex = state.aoiGrid.cellIndexForWorld(newTileX, newTileY)
        if (oldCellIndex != newCellIndex) {
            state.aoiGrid.getCell(oldCellIndex).troopIds.remove(troop._id)
            state.aoiGrid.getCell(newCellIndex).troopIds.add(troop._id)
        }
        state.troopId2EntityMap[troop._id] = movedTroop
        state.dirtyTroopIdSet.add(troop._id)
        aoiManager.broadcastTroopUpdate(state, movedTroop, oldCellIndex, newCellIndex)

        if (arrived) {
            if (movedTroop.state == SlgTroopState.SlgTroopReturning_VALUE) {
                finishTroopReturn(state, movedTroop)
            } else {
                handleMarchArrival(state, movedTroop, terrain)
            }
        }
    }

    private suspend fun handleMarchArrival(
        state: SlgRegionActorState,
        rawTroop: DbSlgTroop,
        terrain: SlgTerrainMap,
    ) {
        // 1. 校准部队最新联盟归属快照并注销已抵达的穿格行军线
        val troop = syncTroopGuildSnapshot(state, rawTroop)
        val attackerGuildId = troop.guildId
        syncPassingLinesForTroop(troop, remove = true)
        // 2. 按行军业务类型分发到达结算（扎营/采矿抢矿/PVE/PVP/攻城据点/侦查/集结/援防/建造/贸易/探索）
        when (troop.marchType) {
            SlgMarchType.SlgMarchMoveAndCamp_VALUE -> {
                val camped = troop.copy(state = SlgTroopState.SlgTroopCamping_VALUE)
                state.troopId2EntityMap[troop._id] = camped
                state.dirtyTroopIdSet.add(troop._id)
                val cellIndex = state.aoiGrid.cellIndexForWorld(camped.curX100 / 100, camped.curY100 / 100)
                aoiManager.broadcastTroopUpdate(state, camped, cellIndex, cellIndex)
            }
            SlgMarchType.SlgMarchGatherResource_VALUE -> {
                val node = state.objId2EntityMap[troop.targetObjId]
                if (node == null || node.remainResource <= 0L) {
                    switchTroopToReturning(state, troop, terrain)
                    return
                }
                val occupier = if (node.gatheringTroopId > 0L) state.troopId2EntityMap[node.gatheringTroopId] else null
                if (occupier != null && occupier._id != troop._id) {
                    val syncedOccupier = syncTroopGuildSnapshot(state, occupier)
                    if (isFriendlyFaction(troop.ownerPlayerId, attackerGuildId, syncedOccupier.ownerPlayerId, syncedOccupier.guildId)) {
                        // 矿点已被己方或盟友占领，不顶替、不交战，无损返城
                        switchTroopToReturning(state, troop, terrain)
                        return
                    }
                    // 抢矿野外 PVP 战斗
                    startPvpBattle(state, troop, syncedOccupier, battleKind = 2, targetObjId = node._id)
                    return
                }
                val updatedNode = node.copy(gatheringTroopId = troop._id)
                val gathering = troop.copy(
                    state = SlgTroopState.SlgTroopGathering_VALUE,
                    lastTickAtMs = GameClock.nowMillis(),
                )
                state.objId2EntityMap[node._id] = updatedNode
                state.troopId2EntityMap[troop._id] = gathering
                state.dirtyObjIdSet.add(node._id)
                state.dirtyTroopIdSet.add(troop._id)
                aoiManager.broadcastObjUpdate(state, updatedNode)
                val cellIndex = state.aoiGrid.cellIndexForWorld(gathering.curX100 / 100, gathering.curY100 / 100)
                aoiManager.broadcastTroopUpdate(state, gathering, cellIndex, cellIndex)
            }
            SlgMarchType.SlgMarchAttackMonster_VALUE -> {
                val monster = state.objId2EntityMap[troop.targetObjId]
                if (monster == null) {
                    switchTroopToReturning(state, troop, terrain)
                    return
                }
                startPveOrBuildingBattle(state, troop, monster, battleKind = 1)
            }
            SlgMarchType.SlgMarchAttackTroop_VALUE,
            SlgMarchType.SlgMarchRallyIntercept_VALUE -> {
                val rawEnemy = state.troopId2EntityMap[troop.targetTroopId]
                val enemy = if (rawEnemy != null) syncTroopGuildSnapshot(state, rawEnemy) else null
                if (enemy == null || isFriendlyFaction(troop.ownerPlayerId, attackerGuildId, enemy.ownerPlayerId, enemy.guildId)) {
                    switchTroopToReturning(state, troop, terrain)
                    return
                }
                if (enemy.battleId > 0L) {
                    // 动态中途加入进行中的战斗（多队围殴！）
                    val joinUnit = buildPlayerBattleUnit(troop, side = 1)
                    slgBattleService.postJoinBattle(enemy.battleId, joinUnit)
                    val fighting = troop.copy(
                        state = SlgTroopState.SlgTroopFighting_VALUE,
                        battleId = enemy.battleId,
                    )
                    state.troopId2EntityMap[troop._id] = fighting
                    state.dirtyTroopIdSet.add(troop._id)
                } else {
                    startPvpBattle(state, troop, enemy, battleKind = 2, targetObjId = 0L)
                }
            }
            SlgMarchType.SlgMarchAttackCity_VALUE,
            SlgMarchType.SlgMarchRallyStart_VALUE -> {
                val targetObj = state.objId2EntityMap[troop.targetObjId]
                if (targetObj == null) {
                    notifyCityAttackWarn(state, troop, active = false)
                    switchTroopToReturning(state, troop, terrain)
                    return
                }
                val now = GameClock.nowMillis()
                val targetGuildId = if (targetObj.objType == ESlgMapObjType.city) {
                    resolveLiveGuildId(targetObj.ownerPlayerId, targetObj.guildId)
                } else {
                    targetObj.guildId
                }
                val friendlyTarget = isFriendlyFaction(troop.ownerPlayerId, attackerGuildId, targetObj.ownerPlayerId, targetGuildId)
                val cityProtected = targetObj.objType == ESlgMapObjType.city &&
                    (targetObj.shieldEndTimeMs > now || targetObj.crossShadow)
                if (friendlyTarget || cityProtected) {
                    // 目标已成友方、开启和平护盾或跨服虚影保护，撤销攻城预警并无损返城
                    notifyCityAttackWarn(state, troop, active = false)
                    switchTroopToReturning(state, troop, terrain)
                    return
                }
                val kind = if (targetObj.objType == ESlgMapObjType.city) 3 else 4
                startPveOrBuildingBattle(state, troop, targetObj, battleKind = kind)
            }
            SlgMarchType.SlgMarchAttackBuilding_VALUE -> {
                val building = state.objId2EntityMap[troop.targetObjId]
                if (building == null ||
                    isFriendlyFaction(troop.ownerPlayerId, attackerGuildId, building.ownerPlayerId, building.guildId)
                ) {
                    switchTroopToReturning(state, troop, terrain)
                    return
                }
                startPveOrBuildingBattle(state, troop, building, battleKind = 4)
            }
            SlgMarchType.SlgMarchScout_VALUE -> {
                val target = state.objId2EntityMap[troop.targetObjId]
                val now = GameClock.nowMillis()
                if (target != null) {
                    val targetGuildId = if (target.objType == ESlgMapObjType.city) {
                        resolveLiveGuildId(target.ownerPlayerId, target.guildId)
                    } else {
                        target.guildId
                    }
                    val friendlyTarget = isFriendlyFaction(troop.ownerPlayerId, attackerGuildId, target.ownerPlayerId, targetGuildId)
                    val cityProtected = target.objType == ESlgMapObjType.city &&
                        (target.shieldEndTimeMs > now || target.crossShadow)
                    if (friendlyTarget || cityProtected) {
                        switchTroopToReturning(state, troop, terrain)
                        return
                    }
                }
                val title = "【侦查报告】${target?.name ?: "坐标(${troop.targetX},${troop.targetY})"}"
                val content = if (target != null) {
                    "目标：${target.name}（Lv.${target.level}），坐标(${target.x},${target.y})，" +
                        "所属领主：${target.ownerName.ifBlank { "无主" }}，守军兵力：${target.garrisonTroops}，剩余储量：${target.remainResource}。"
                } else {
                    "侦查坐标(${troop.targetX},${troop.targetY}) 暂无静态目标。"
                }
                Cluster.postCenter { centerStub ->
                    centerStub.mailSendPlayer(
                        CenterMailSendPlayerAsk.newBuilder()
                            .addTargetPlayerIds(troop.ownerPlayerId)
                            .setTemplateKey("slg_scout_report")
                            .setTitle(title)
                            .setContent(content)
                            .setExpireDays(7)
                            .setShowOnly(true)
                            .setMailCategory(2)
                            .build(),
                    )
                }
                switchTroopToReturning(state, troop, terrain)
            }
            SlgMarchType.SlgMarchRallyJoin_VALUE -> {
                val garrisoned = troop.copy(state = SlgTroopState.SlgTroopGarrisoned_VALUE)
                state.troopId2EntityMap[troop._id] = garrisoned
                state.dirtyTroopIdSet.add(troop._id)
                slgRallyService.postMemberArrived(troop.rallyId, troop.ownerPlayerId, troop._id)
            }
            SlgMarchType.SlgMarchReinforceGarrison_VALUE -> {
                val target = state.objId2EntityMap[troop.targetObjId]
                if (target != null) {
                    val reinforced = target.copy(
                        garrisonTroops = target.garrisonTroops + troop.unitId2CountMap.values.sum(),
                    )
                    state.objId2EntityMap[target._id] = reinforced
                    state.dirtyObjIdSet.add(target._id)
                    aoiManager.broadcastObjUpdate(state, reinforced)
                }
                val garrisoned = troop.copy(state = SlgTroopState.SlgTroopGarrisoned_VALUE)
                state.troopId2EntityMap[troop._id] = garrisoned
                state.dirtyTroopIdSet.add(troop._id)
            }
            SlgMarchType.SlgMarchBuildTerritory_VALUE -> {
                val target = state.objId2EntityMap[troop.targetObjId]
                if (target != null) {
                    val built = target.copy(buildProgressPermille = 1000)
                    state.objId2EntityMap[target._id] = built
                    state.dirtyObjIdSet.add(target._id)
                    aoiManager.broadcastObjUpdate(state, built)
                }
                switchTroopToReturning(state, troop, terrain)
            }
            SlgMarchType.SlgMarchAllianceTrade_VALUE -> {
                val targetCity = state.objId2EntityMap[troop.targetObjId]
                if (targetCity != null && targetCity.ownerPlayerId > 0L && troop.carriedItems.isNotEmpty()) {
                    val rewards = troop.carriedItems.map { (itemId, count) ->
                        game.proto.MailRewardItem.newBuilder()
                            .setItemId(itemId)
                            .setCount(count)
                            .build()
                    }
                    Cluster.postCenter { centerStub ->
                        centerStub.mailSendPlayer(
                            CenterMailSendPlayerAsk.newBuilder()
                                .addTargetPlayerIds(targetCity.ownerPlayerId)
                                .setTitle("【联盟商队援助】来自 ${troop.ownerName}")
                                .setContent("盟友 ${troop.ownerName} 的商队已抵达您的城堡，请查收支援资源！")
                                .addAllRewards(rewards)
                                .setExpireDays(14)
                                .setMailCategory(0)
                                .build(),
                        )
                    }
                }
                val emptyCaravan = troop.copy(carriedItems = emptyMap())
                state.troopId2EntityMap[troop._id] = emptyCaravan
                switchTroopToReturning(state, emptyCaravan, terrain)
            }
            SlgMarchType.SlgMarchExploreDiscovery_VALUE -> {
                val discovery = state.objId2EntityMap[troop.targetObjId]
                val bonusItems = LinkedHashMap<Int, Long>(troop.carriedItems)
                bonusItems[50001] = (bonusItems[50001] ?: 0L) + 10000L
                bonusItems[50010] = (bonusItems[50010] ?: 0L) + 2L
                if (discovery != null && discovery.objType == ESlgMapObjType.discovery) {
                    removeObjFromState(state, discovery)
                    aoiManager.broadcastObjRemoved(state, discovery._id, discovery.x, discovery.y)
                }
                val enriched = troop.copy(carriedItems = bonusItems, heroExpPending = troop.heroExpPending + 300)
                state.troopId2EntityMap[troop._id] = enriched
                switchTroopToReturning(state, enriched, terrain)
            }
            else -> {
                switchTroopToReturning(state, troop, terrain)
            }
        }
    }

    private suspend fun advanceGatheringTroop(
        state: SlgRegionActorState,
        troop: DbSlgTroop,
        nowMillis: Long,
        terrain: SlgTerrainMap,
    ) {
        // 1. 校验目标资源点存活与余量，缺失或采空时立即掉头返城
        val node = state.objId2EntityMap[troop.targetObjId]
        if (node == null || node.remainResource <= 0L) {
            switchTroopToReturning(state, troop, terrain)
            return
        }
        // 2. 按本拍时间差、采集速率与剩余负重计算本次实际采集增量并更新部队负载
        val mapConfig = SlgMapConfigModule.getConfig(node.configId)
        val ratePerMin = (mapConfig?.gatherRatePerMin ?: 300).toDouble()
        val speedMultiplier = (10000 + troop.attrSnapshot.gatherSpeedPct).coerceAtLeast(10000) / 10000.0
        val elapsedSeconds = ((nowMillis - troop.lastTickAtMs).coerceIn(100L, 60_000L)) / 1000.0
        val alreadyCarried = troop.carriedItems.values.sum()
        val remainingCapacity = (troop.loadCap - alreadyCarried).coerceAtLeast(0L)
        val delta = ((ratePerMin * speedMultiplier / 60.0) * elapsedSeconds).toLong().coerceAtLeast(1L)
        val taken = minOf(delta, remainingCapacity, node.remainResource)
        val resourceItemId = mapConfig?.resourceItemId ?: 50001

        val newCarried = LinkedHashMap<Int, Long>(troop.carriedItems)
        if (taken > 0L) {
            newCarried[resourceItemId] = (newCarried[resourceItemId] ?: 0L) + taken
        }
        val newNodeRemain = (node.remainResource - taken).coerceAtLeast(0L)
        val updatedTroop = troop.copy(carriedItems = newCarried, lastTickAtMs = nowMillis)
        state.troopId2EntityMap[troop._id] = updatedTroop
        state.dirtyTroopIdSet.add(troop._id)

        // 3. 矿点耗尽或部队满载时收尾发采集报告并返城，否则低频校偏广播实时进度
        if (newNodeRemain <= 0L || (alreadyCarried + taken) >= troop.loadCap) {
            if (newNodeRemain <= 0L) {
                removeObjFromState(state, node)
                aoiManager.broadcastObjRemoved(state, node._id, node.x, node.y)
            } else {
                val updatedNode = node.copy(remainResource = newNodeRemain, gatheringTroopId = 0L)
                state.objId2EntityMap[node._id] = updatedNode
                state.dirtyObjIdSet.add(node._id)
                aoiManager.broadcastObjUpdate(state, updatedNode)
            }
            // 发送采集战报邮件（mailCategory=3）
            Cluster.postCenter { centerStub ->
                centerStub.mailSendPlayer(
                    CenterMailSendPlayerAsk.newBuilder()
                        .addTargetPlayerIds(troop.ownerPlayerId)
                        .setTemplateKey("slg_gather_report")
                        .setTitle("【采集报告】${node.name}")
                        .setContent("您的部队已在 (${node.x},${node.y}) 采集完成，满载 ${newCarried.values.sum()} 资源启程凯旋！")
                        .setExpireDays(7)
                        .setShowOnly(true)
                        .setMailCategory(3)
                        .build(),
                )
            }
            switchTroopToReturning(state, updatedTroop, terrain)
        } else {
            val updatedNode = node.copy(remainResource = newNodeRemain)
            state.objId2EntityMap[node._id] = updatedNode
            state.dirtyObjIdSet.add(node._id)
            // 每 10 拍（约 5 秒）低频校偏广播一次采集中的矿点与部队进度，避免 2Hz 刷屏并确保前端实时精准
            if (state.tickCounter % 10 == 0) {
                aoiManager.broadcastObjUpdate(state, updatedNode)
                val cellIndex = state.aoiGrid.cellIndexForWorld(updatedTroop.curX100 / 100, updatedTroop.curY100 / 100)
                aoiManager.broadcastTroopUpdate(state, updatedTroop, cellIndex, cellIndex)
            }
        }
    }

    private suspend fun startPveOrBuildingBattle(
        state: SlgRegionActorState,
        attackerTroop: DbSlgTroop,
        targetObj: DbSlgMapObj,
        battleKind: Int,
    ) {
        // 1. 生成战斗 ID 并构建攻方玩家部队与守方野怪/城池/据点守军战斗单位
        val battleId = idService.newSlgBattleId()
        val attackerUnit = buildPlayerBattleUnit(attackerTroop, side = 1)
        val mapConfig = SlgMapConfigModule.getConfig(targetObj.configId)
        val defenderTroops = when {
            targetObj.garrisonTroops > 0 -> targetObj.garrisonTroops
            mapConfig != null && mapConfig.monsterTroops > 0 -> mapConfig.monsterTroops
            else -> 1200
        }
        val defenderUnit = SlgBattleUnit(
            entityId = targetObj._id,
            isPlayerTroop = false,
            side = 2,
            ownerPlayerId = targetObj.ownerPlayerId,
            ownerName = targetObj.name.ifBlank { "守军" },
            gameNodeId = 1,
            guildId = targetObj.guildId,
            homeSectorId = targetObj.homeSectorId,
            unitClass = ESlgUnitClass.infantry,
            // 静态营地/城池/据点守军原地迎战，确保血条与远程弹道始终严格对准建筑本体不悬空漂移
            attackRangeX100 = 520,
            moveSpeedX10 = 0,
            originX100 = targetObj.x * 100,
            originY100 = targetObj.y * 100,
            x100 = targetObj.x * 100,
            y100 = targetObj.y * 100,
            initTroops = defenderTroops,
            unitId2CountMap = linkedMapOf(11 to defenderTroops),
            heroSnapshots = emptyList(),
            baseAttr = SlgBattleAttrSnapshot(
                atk = (mapConfig?.monsterAtk ?: 120).toLong().coerceAtLeast(80L),
                def = (mapConfig?.monsterDef ?: 100).toLong().coerceAtLeast(80L),
                hp = 150L,
            ),
            monsterConfigId = targetObj.configId,
            monsterRewardExp = mapConfig?.rewardExp ?: 200,
            monsterRewardItemId = mapConfig?.rewardItemId ?: 50001,
            monsterRewardItemCount = mapConfig?.rewardItemCount ?: 5000,
        )
        // 2. 切换攻方部队为战斗态、广播双方战斗标记并启动实时战斗 Actor
        val fighting = attackerTroop.copy(
            state = SlgTroopState.SlgTroopFighting_VALUE,
            battleId = battleId,
            lastTickAtMs = GameClock.nowMillis(),
        )
        state.troopId2EntityMap[attackerTroop._id] = fighting
        state.dirtyTroopIdSet.add(attackerTroop._id)
        aoiManager.broadcastObjUpdate(state, targetObj, battleId)
        val cellIndex = state.aoiGrid.cellIndexForWorld(fighting.curX100 / 100, fighting.curY100 / 100)
        aoiManager.broadcastTroopUpdate(state, fighting, cellIndex, cellIndex)

        slgBattleService.startBattle(
            battleId = battleId,
            mapId = state.mapId,
            regionX = state.regionX,
            regionY = state.regionY,
            battleKind = battleKind,
            targetObjId = targetObj._id,
            centerX = targetObj.x,
            centerY = targetObj.y,
            initialUnits = listOf(attackerUnit, defenderUnit),
        )
    }

    private suspend fun startPvpBattle(
        state: SlgRegionActorState,
        attackerTroop: DbSlgTroop,
        defenderTroop: DbSlgTroop,
        battleKind: Int,
        targetObjId: Long,
    ) {
        // 1. 分配战斗 ID 并将攻守两支玩家部队转换为参战单位
        val battleId = idService.newSlgBattleId()
        val attackerUnit = buildPlayerBattleUnit(attackerTroop, side = 1)
        val defenderUnit = buildPlayerBattleUnit(defenderTroop, side = 2)
        // 2. 将双方状态切换为战斗中并启动 PVP 实时战斗 Actor
        val nowMillis = GameClock.nowMillis()
        val attackerFighting = attackerTroop.copy(state = SlgTroopState.SlgTroopFighting_VALUE, battleId = battleId, lastTickAtMs = nowMillis)
        val defenderFighting = defenderTroop.copy(state = SlgTroopState.SlgTroopFighting_VALUE, battleId = battleId, lastTickAtMs = nowMillis)
        state.troopId2EntityMap[attackerTroop._id] = attackerFighting
        state.troopId2EntityMap[defenderTroop._id] = defenderFighting
        state.dirtyTroopIdSet.add(attackerTroop._id)
        state.dirtyTroopIdSet.add(defenderTroop._id)

        slgBattleService.startBattle(
            battleId = battleId,
            mapId = state.mapId,
            regionX = state.regionX,
            regionY = state.regionY,
            battleKind = battleKind,
            targetObjId = targetObjId,
            centerX = defenderTroop.curX100 / 100,
            centerY = defenderTroop.curY100 / 100,
            initialUnits = listOf(attackerUnit, defenderUnit),
        )
    }

    private fun buildPlayerBattleUnit(troop: DbSlgTroop, side: Int): SlgBattleUnit {
        // 1. 映射部队基础标识、空间位置、兵种组成、英雄与属性快照构建战斗单位
        return SlgBattleUnit(
            entityId = troop._id,
            isPlayerTroop = true,
            side = side,
            ownerPlayerId = troop.ownerPlayerId,
            ownerName = troop.ownerName,
            gameNodeId = troop.gameNodeId,
            guildId = troop.guildId,
            homeSectorId = troop.homeSectorId,
            unitClass = troop.primaryUnitClass,
            attackRangeX100 = troop.attackRangeX100,
            moveSpeedX10 = troop.moveSpeedX10,
            originX100 = troop.originX * 100,
            originY100 = troop.originY * 100,
            x100 = troop.curX100,
            y100 = troop.curY100,
            initTroops = troop.unitId2CountMap.values.sum().coerceAtLeast(1),
            unitId2CountMap = troop.unitId2CountMap.toMutableMap(),
            heroSnapshots = troop.heroSnapshots,
            baseAttr = troop.attrSnapshot,
        )
    }

    private fun resolveLiveGuildId(playerId: Long, fallbackGuildId: Long): Long {
        if (playerId <= 0L) {
            return fallbackGuildId
        }
        return slgWorldService.findCityByPlayerId(playerId)?.guildId ?: fallbackGuildId
    }

    private fun resolveLiveGuildName(playerId: Long, fallbackGuildName: String): String {
        if (playerId <= 0L) {
            return fallbackGuildName
        }
        return slgWorldService.findCityByPlayerId(playerId)?.guildName ?: fallbackGuildName
    }

    private fun syncTroopGuildSnapshot(state: SlgRegionActorState, troop: DbSlgTroop): DbSlgTroop {
        val liveGuildId = resolveLiveGuildId(troop.ownerPlayerId, troop.guildId)
        val liveGuildName = resolveLiveGuildName(troop.ownerPlayerId, troop.guildName)
        if (liveGuildId == troop.guildId && liveGuildName == troop.guildName) {
            return troop
        }
        val synced = troop.copy(guildId = liveGuildId, guildName = liveGuildName)
        state.troopId2EntityMap[troop._id] = synced
        state.dirtyTroopIdSet.add(troop._id)
        return synced
    }

    private fun isFriendlyFaction(
        myPlayerId: Long,
        myGuildId: Long,
        targetPlayerId: Long,
        targetGuildId: Long,
    ): Boolean {
        if (targetPlayerId > 0L && myPlayerId == targetPlayerId) {
            return true
        }
        return myGuildId > 0L && targetGuildId == myGuildId
    }

    private fun tickBurningCities(state: SlgRegionActorState, nowMillis: Long) {
        // 1. 扫描本分块内处于燃烧期且尚有城墙耐久的玩家主城
        val objIds = state.objId2EntityMap.keys.toList()
        for (objId in objIds) {
            val mapObj = state.objId2EntityMap[objId] ?: continue
            if (mapObj.objType != ESlgMapObjType.city || mapObj.burnEndTimeMs <= nowMillis || mapObj.wallHp <= 0) {
                continue
            }
            // 2. 扣减燃烧耐久并广播更新，耐久归零时异步触发强制随机飞城
            val nextWallHp = (mapObj.wallHp - 100).coerceAtLeast(0)
            val updatedCity = mapObj.copy(wallHp = nextWallHp)
            state.objId2EntityMap[objId] = updatedCity
            state.dirtyObjIdSet.add(objId)
            aoiManager.broadcastObjUpdate(state, updatedCity)
            if (nextWallHp <= 0) {
                slgWorldService.triggerCityBurnoutFlyAwayAsync(
                    mapId = state.mapId,
                    defenderPlayerId = mapObj.ownerPlayerId,
                    attackerPlayerId = 0L,
                    maxWallHp = mapObj.maxWallHp,
                )
            }
        }
    }

    private fun releaseGatheringNodeIfHeld(state: SlgRegionActorState, troop: DbSlgTroop) {
        if (troop.targetObjId <= 0L) {
            return
        }
        val previousNode = state.objId2EntityMap[troop.targetObjId] ?: return
        if (previousNode.gatheringTroopId == troop._id) {
            val releasedNode = previousNode.copy(gatheringTroopId = 0L)
            state.objId2EntityMap[previousNode._id] = releasedNode
            state.dirtyObjIdSet.add(previousNode._id)
            aoiManager.broadcastObjUpdate(state, releasedNode)
        }
    }

    private fun switchTroopToReturning(
        state: SlgRegionActorState,
        troop: DbSlgTroop,
        terrain: SlgTerrainMap,
    ): DbSlgTroop {
        // 1. 释放当前占用的资源矿点，并规划从当前位置返回主城的 A* 航点与耗时
        releaseGatheringNodeIfHeld(state, troop)
        val currentTileX = troop.curX100 / 100
        val currentTileY = troop.curY100 / 100
        val waypoints = SlgAStarPathfinder.findPath(
            terrain = terrain,
            startX = currentTileX,
            startY = currentTileY,
            goalX = troop.originX,
            goalY = troop.originY,
            ignoreTerrain = troop.marchType == SlgMarchType.SlgMarchScout_VALUE,
        )
        val distance = SlgAStarPathfinder.totalDistance(waypoints).coerceAtLeast(1.0)
        val speedTilesPerSec = (troop.moveSpeedX10 / 10.0) *
            (10000 + troop.attrSnapshot.marchSpeedPct).coerceAtLeast(5000) / 10000.0
        val travelMs = ((distance / speedTilesPerSec.coerceAtLeast(1.0)) * 1000.0).toLong().coerceAtLeast(1000L)
        // 2. 切换部队状态为返城态、回写脏标、广播 AOI 并替换穿格行军线
        val nowMillis = GameClock.nowMillis()
        val returning = troop.copy(
            state = SlgTroopState.SlgTroopReturning_VALUE,
            targetX = troop.originX,
            targetY = troop.originY,
            targetObjId = 0L,
            battleId = 0L,
            waypoints = waypoints,
            waypointIndex = if (waypoints.size > 1) 1 else 0,
            departTimeMs = nowMillis,
            arriveTimeMs = nowMillis + travelMs,
            lastTickAtMs = nowMillis,
        )
        state.troopId2EntityMap[troop._id] = returning
        state.dirtyTroopIdSet.add(troop._id)
        val cellIndex = state.aoiGrid.cellIndexForWorld(currentTileX, currentTileY)
        aoiManager.broadcastTroopUpdate(state, returning, cellIndex, cellIndex)
        replacePassingLinesForTroop(troop, returning)
        return returning
    }

    private suspend fun finishTroopReturn(state: SlgRegionActorState, troop: DbSlgTroop) {
        val tileX = troop.curX100 / 100
        val tileY = troop.curY100 / 100
        removeTroopFromState(state, troop)
        aoiManager.broadcastTroopRemoved(state, troop._id, tileX, tileY)
        syncPassingLinesForTroop(troop, remove = true)
        slgWorldService.removeTroopRegionIndex(troop._id, troop.ownerPlayerId)
        Db.dbSlgTroop.delete(troop._id)
        // 统一走支持离线 DB 兜底的部队归城回调，绝不因玩家掉线或重启丢兵丢资源
        slgWorldService.deliverTroopReturnWithOfflineFallback(troop)
    }

    private fun resolveLineTouchedRegions(troop: DbSlgTroop): Set<Pair<Int, Int>> {
        // 1. 沿航点折线按 25 格步长采样，收集路径经过的全部所属分块
        val regionSize = SlgConfigModule.regionSize
        val gridCount = SlgConfigModule.regionGridCount
        val touchedRegions = LinkedHashSet<Pair<Int, Int>>()
        val waypoints = troop.waypoints
        for (waypointIndex in waypoints.indices) {
            val waypoint = waypoints[waypointIndex]
            val regionX = (waypoint.x / regionSize).coerceIn(0, gridCount - 1)
            val regionY = (waypoint.y / regionSize).coerceIn(0, gridCount - 1)
            touchedRegions.add(regionX to regionY)
            if (waypointIndex + 1 < waypoints.size) {
                val nextWaypoint = waypoints[waypointIndex + 1]
                val distance = hypot((nextWaypoint.x - waypoint.x).toDouble(), (nextWaypoint.y - waypoint.y).toDouble())
                val steps = (distance / 25.0).toInt().coerceAtLeast(1)
                for (step in 1 until steps) {
                    val ratio = step.toDouble() / steps.toDouble()
                    val sampleX = (waypoint.x + (nextWaypoint.x - waypoint.x) * ratio).toInt()
                    val sampleY = (waypoint.y + (nextWaypoint.y - waypoint.y) * ratio).toInt()
                    touchedRegions.add(
                        (sampleX / regionSize).coerceIn(0, gridCount - 1) to (sampleY / regionSize).coerceIn(0, gridCount - 1),
                    )
                }
            }
        }
        // 2. 补充目标点及部队当前所在分块，确保起终点不遗漏
        if (troop.targetX > 0 || troop.targetY > 0) {
            touchedRegions.add(
                (troop.targetX / regionSize).coerceIn(0, gridCount - 1) to
                    (troop.targetY / regionSize).coerceIn(0, gridCount - 1),
            )
        }
        touchedRegions.add(troop.regionX.coerceIn(0, gridCount - 1) to troop.regionY.coerceIn(0, gridCount - 1))
        return touchedRegions
    }

    private fun replacePassingLinesForTroop(oldTroop: DbSlgTroop, newTroop: DbSlgTroop) {
        // 1. 计算新旧航线覆盖分块差集，向不再途经的旧分块发送行军线注销通知
        val oldRegions = resolveLineTouchedRegions(oldTroop)
        val newRegions = if (newTroop.waypoints.size >= 2) resolveLineTouchedRegions(newTroop) else emptySet()
        for ((regionX, regionY) in oldRegions - newRegions) {
            actorManagerService.postProto(
                SlgRegionActorId(oldTroop.mapId, regionX, regionY),
                SlgLineSegmentSyncAsk.newBuilder()
                    .setMapId(oldTroop.mapId)
                    .setTroopId(oldTroop._id)
                    .setRemove(true)
                    .setLineJson("")
                    .build(),
            )
        }
        // 2. 向新路径途经的全部分块同步最新穿格行军线覆盖数据
        if (newRegions.isNotEmpty()) {
            val lineJson = json.encodeToString(aoiManager.buildLineOverlay(newTroop))
            for ((regionX, regionY) in newRegions) {
                actorManagerService.postProto(
                    SlgRegionActorId(newTroop.mapId, regionX, regionY),
                    SlgLineSegmentSyncAsk.newBuilder()
                        .setMapId(newTroop.mapId)
                        .setTroopId(newTroop._id)
                        .setRemove(false)
                        .setLineJson(lineJson)
                        .build(),
                )
            }
        }
    }

    private fun syncPassingLinesForTroop(troop: DbSlgTroop, remove: Boolean) {
        // 1. 校验非移除场景下至少具备起止两个航点，并解析途经分块集合
        if (troop.waypoints.size < 2 && !remove) {
            return
        }
        val touchedRegions = resolveLineTouchedRegions(troop)
        val lineJson = if (remove) "" else json.encodeToString(aoiManager.buildLineOverlay(troop))
        // 2. 向途经全部分块异步广播穿格行军线登记或注销请求
        for ((regionX, regionY) in touchedRegions) {
            actorManagerService.postProto(
                SlgRegionActorId(troop.mapId, regionX, regionY),
                SlgLineSegmentSyncAsk.newBuilder()
                    .setMapId(troop.mapId)
                    .setTroopId(troop._id)
                    .setRemove(remove)
                    .setLineJson(lineJson)
                    .build(),
            )
        }
    }

    private suspend fun refillSpawnQuota(state: SlgRegionActorState, terrain: SlgTerrainMap) {
        // 1. 计算分块中心所处资源带等级并统计现有各配置 ID 实体数量
        val regionSize = SlgConfigModule.regionSize
        val centerX = state.regionX * regionSize + regionSize / 2
        val centerY = state.regionY * regionSize + regionSize / 2
        val regionZone = terrain.getZone(centerX, centerY)
        val countByConfig = HashMap<Int, Int>()
        for (mapObj in state.objId2EntityMap.values) {
            countByConfig[mapObj.configId] = (countByConfig[mapObj.configId] ?: 0) + 1
        }
        // 2. 遍历匹配资源带的可刷配置，按缺口寻找空闲地块补齐野怪与资源田
        for (mapConfig in SlgMapConfigModule.spawnableConfigList) {
            if (regionZone !in mapConfig.zoneMin..mapConfig.zoneMax) {
                continue
            }
            val current = countByConfig[mapConfig.configId] ?: 0
            val need = mapConfig.spawnQuotaPerRegion - current
            if (need <= 0) {
                continue
            }
            for (i in 0 until need) {
                val slot = findFreeSlotInRegion(state, terrain, mapConfig.footprint) ?: break
                val objId = idService.newSlgMapObjId()
                val spawned = DbSlgMapObj(
                    _id = objId,
                    mapId = state.mapId,
                    regionX = state.regionX,
                    regionY = state.regionY,
                    objType = mapConfig.objType,
                    configId = mapConfig.configId,
                    x = slot.x,
                    y = slot.y,
                    footprint = mapConfig.footprint,
                    level = mapConfig.level,
                    name = mapConfig.name,
                    remainResource = mapConfig.resourceAmount,
                    totalResource = mapConfig.resourceAmount,
                    garrisonTroops = mapConfig.monsterTroops,
                    maxGarrisonTroops = mapConfig.monsterTroops,
                )
                placeObjInState(state, spawned, markDirty = true)
            }
        }
    }

    private suspend fun flushDirtyEntities(state: SlgRegionActorState, forceAll: Boolean) {
        // 1. 按全量（停服）或脏标增量模式将静态实体与部队持久化至 MongoDB
        if (forceAll) {
            for (mapObj in state.objId2EntityMap.values) {
                runCatching { Db.dbSlgMapObj.replace(mapObj) }
            }
            for (troop in state.troopId2EntityMap.values) {
                runCatching { Db.dbSlgTroop.replace(troop) }
            }
        } else {
            for (objId in state.dirtyObjIdSet) {
                val mapObj = state.objId2EntityMap[objId]
                if (mapObj != null) {
                    runCatching { Db.dbSlgMapObj.replace(mapObj) }
                }
            }
            for (troopId in state.dirtyTroopIdSet) {
                val troop = state.troopId2EntityMap[troopId]
                if (troop != null) {
                    runCatching { Db.dbSlgTroop.replace(troop) }
                }
            }
        }
        // 2. 执行待删除实体与部队的 DB 清理并重置全部脏标/删除集合
        for (deletedObjId in state.deletedObjIdSet) {
            runCatching { Db.dbSlgMapObj.delete(deletedObjId) }
        }
        for (deletedTroopId in state.deletedTroopIdSet) {
            runCatching { Db.dbSlgTroop.delete(deletedTroopId) }
        }
        state.dirtyObjIdSet.clear()
        state.dirtyTroopIdSet.clear()
        state.deletedObjIdSet.clear()
        state.deletedTroopIdSet.clear()
    }

    private fun placeObjInState(state: SlgRegionActorState, mapObj: DbSlgMapObj, markDirty: Boolean) {
        // 1. 登记实体映射并按占地尺寸填充本分块占格矩阵
        state.objId2EntityMap[mapObj._id] = mapObj
        val regionSize = state.aoiGrid.regionSize
        val baseX = state.regionX * regionSize
        val baseY = state.regionY * regionSize
        for (dy in 0 until mapObj.footprint) {
            for (dx in 0 until mapObj.footprint) {
                val localX = (mapObj.x + dx) - baseX
                val localY = (mapObj.y + dy) - baseY
                if (localX in 0 until regionSize && localY in 0 until regionSize) {
                    state.occupancyGrid[localY * regionSize + localX] = mapObj._id
                }
            }
        }
        // 2. 加入所属 AOI 桶并按需标记脏标
        state.aoiGrid.getCellForWorld(mapObj.x, mapObj.y).objectIds.add(mapObj._id)
        if (markDirty) {
            state.dirtyObjIdSet.add(mapObj._id)
            state.deletedObjIdSet.remove(mapObj._id)
        }
    }

    private fun removeObjFromState(
        state: SlgRegionActorState,
        mapObj: DbSlgMapObj,
        recordDbDelete: Boolean = true,
    ) {
        // 1. 移除实体映射并清理其在分块占格矩阵中的全部占地格子
        state.objId2EntityMap.remove(mapObj._id)
        val regionSize = state.aoiGrid.regionSize
        val baseX = state.regionX * regionSize
        val baseY = state.regionY * regionSize
        for (dy in 0 until mapObj.footprint) {
            for (dx in 0 until mapObj.footprint) {
                val localX = (mapObj.x + dx) - baseX
                val localY = (mapObj.y + dy) - baseY
                if (localX in 0 until regionSize && localY in 0 until regionSize) {
                    if (state.occupancyGrid[localY * regionSize + localX] == mapObj._id) {
                        state.occupancyGrid[localY * regionSize + localX] = 0L
                    }
                }
            }
        }
        // 2. 从 AOI 桶与脏集合移除，并按需登记待删 DB ID
        state.aoiGrid.getCellForWorld(mapObj.x, mapObj.y).objectIds.remove(mapObj._id)
        state.dirtyObjIdSet.remove(mapObj._id)
        if (recordDbDelete) {
            state.deletedObjIdSet.add(mapObj._id)
        }
    }

    private fun placeTroopInState(state: SlgRegionActorState, troop: DbSlgTroop, markDirty: Boolean) {
        state.troopId2EntityMap[troop._id] = troop
        state.aoiGrid.getCellForWorld(troop.curX100 / 100, troop.curY100 / 100).troopIds.add(troop._id)
        if (markDirty) {
            state.dirtyTroopIdSet.add(troop._id)
            state.deletedTroopIdSet.remove(troop._id)
        }
    }

    private fun removeTroopFromState(state: SlgRegionActorState, troop: DbSlgTroop) {
        state.troopId2EntityMap.remove(troop._id)
        state.aoiGrid.getCellForWorld(troop.curX100 / 100, troop.curY100 / 100).troopIds.remove(troop._id)
        state.dirtyTroopIdSet.remove(troop._id)
        state.deletedTroopIdSet.add(troop._id)
    }

    private fun isSlotFreeInRegion(
        state: SlgRegionActorState,
        terrain: SlgTerrainMap,
        worldX: Int,
        worldY: Int,
        footprint: Int,
        ignoreObjId: Long = 0L,
    ): Boolean {
        // 1. 先校验目标占地矩形地形是否允许建造
        if (!terrain.isAreaBuildable(worldX, worldY, footprint)) {
            return false
        }
        // 2. 逐格校验在本分块边界内且未被其他实体占用
        val regionSize = state.aoiGrid.regionSize
        val baseX = state.regionX * regionSize
        val baseY = state.regionY * regionSize
        for (dy in 0 until footprint) {
            for (dx in 0 until footprint) {
                val localX = (worldX + dx) - baseX
                val localY = (worldY + dy) - baseY
                if (localX !in 0 until regionSize || localY !in 0 until regionSize) {
                    return false
                }
                val occupantObjId = state.occupancyGrid[localY * regionSize + localX]
                if (occupantObjId != 0L && occupantObjId != ignoreObjId) {
                    return false
                }
            }
        }
        return true
    }

    private fun findFreeSlotInRegion(
        state: SlgRegionActorState,
        terrain: SlgTerrainMap,
        footprint: Int,
    ): SlgTilePoint? {
        // 1. 计算分块原点并在安全内边距范围内随机采样最多 80 次寻找空闲地块
        val regionSize = state.aoiGrid.regionSize
        val baseX = state.regionX * regionSize
        val baseY = state.regionY * regionSize
        val random = Random.Default
        for (attempt in 0 until 80) {
            val worldX = baseX + random.nextInt(2, regionSize - footprint - 2)
            val worldY = baseY + random.nextInt(2, regionSize - footprint - 2)
            if (isSlotFreeInRegion(state, terrain, worldX, worldY, footprint)) {
                return SlgTilePoint(worldX, worldY)
            }
        }
        return null
    }

    private fun computeTroopDerivedStats(
        unitId2CountMap: Map<Int, Int>,
        attrLoadPct: Int,
        isScout: Boolean,
    ): QuadrupleStats {
        // 1. 斥候直接返回高速无负重固定属性
        if (isScout) {
            return QuadrupleStats(ESlgUnitClass.cavalry, 150, 48, 0L)
        }
        // 2. 遍历参战兵种统计各兵种大类数量、全队最慢移速与基础负重之和
        var maxClass = ESlgUnitClass.infantry
        var maxClassCount = -1
        var minSpeed = 999
        var baseLoad = 0L
        val classCountMap = HashMap<Int, Int>()
        for ((unitId, unitCount) in unitId2CountMap) {
            if (unitCount <= 0) {
                continue
            }
            val unitConfig = SlgUnitConfigModule.getConfig(unitId)
            val unitClass = unitConfig?.unitClass ?: ESlgUnitClass.infantry
            classCountMap[unitClass] = (classCountMap[unitClass] ?: 0) + unitCount
            val moveSpeed = unitConfig?.moveSpeedX10 ?: 14
            if (moveSpeed < minSpeed) {
                minSpeed = moveSpeed
            }
            baseLoad += (unitConfig?.loadCap ?: 20).toLong() * unitCount
        }
        // 3. 取人数最多大类确定主兵种与射程，并结合负重万分比加成返回汇总结果
        for ((unitClass, unitCount) in classCountMap) {
            if (unitCount > maxClassCount) {
                maxClassCount = unitCount
                maxClass = unitClass
            }
        }
        val range = when (maxClass) {
            ESlgUnitClass.archer -> 450
            ESlgUnitClass.mage -> 500
            else -> 150
        }
        val finalSpeed = if (minSpeed == 999) 14 else minSpeed
        val finalLoad = (baseLoad * (10000L + attrLoadPct) / 10000L).coerceAtLeast(1000L)
        return QuadrupleStats(maxClass, range, finalSpeed, finalLoad)
    }

    private fun scheduleNextTick(actorId: SlgRegionActorId, state: SlgRegionActorState) {
        // 1. 取消旧节拍协程并启动延迟 500ms 的下一拍 Region 节拍投递
        val nextTickSeq = state.tickSeq
        state.tickJob?.cancel()
        state.tickJob = tickScope.launch {
            delay(500L)
            actorManagerService.postProto(
                actorId,
                SlgRegionTickAsk.newBuilder()
                    .setMapId(state.mapId)
                    .setRegionX(state.regionX)
                    .setRegionY(state.regionY)
                    .setTickSeq(nextTickSeq)
                    .build(),
            )
        }
    }

    private data class QuadrupleStats(
        val primaryClass: Int,
        val rangeX100: Int,
        val speedX10: Int,
        val totalLoad: Long,
    )
}
