package game.slg.modules.world.manager

import game.common.actor.ActorManagerService
import game.common.mongo.Db
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop
import game.common.db.model.slg.SlgTilePoint
import game.common.modules.id.IdService
import game.common.modules.slg.config.SlgConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.xls.ESlgMapObjType
import game.proto.ErrorCode
import game.proto.SlgMacroHotspot
import game.proto.SlgMacroMapPush
import game.proto.SlgMacroTerritory
import game.proto.SlgMapObjBrief
import game.proto.SlgViewportSnapshotPush
import game.proto.SlgWonderInfoResp
import game.proto.SlgStrategicNode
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
import game.slg.modules.battle.SlgBattleService
import game.slg.modules.rally.SlgRallyService
import game.slg.modules.region.SlgRegionService
import game.slg.modules.region.actor.SlgRegionActorId
import game.slg.modules.region.actor.SlgRegionActorState
import game.slg.modules.world.model.SlgTerrainMap
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.random.Random

/*
 功能：SLG 单图全局路由与世界协调管理器（管理 600×600 地形、36 个 100×100 分块启动初始化、跨分块路由、宏观沙盘与 KvK 清场）。
 */
class SlgWorldCoordManager : IService {
    private val logger = KotlinLogging.logger {}

    @Volatile
    private var activeMapId: Int = 1

    @Volatile
    private var terrainMap: SlgTerrainMap = SlgTerrainMap()

    private val shuttingDown = AtomicBoolean(false)

    // 轻量 O(1) 全局并发路由索引（严禁在高频 2Hz 循环内加锁）
    private val playerId2CityObjMap = ConcurrentHashMap<Long, DbSlgMapObj>()
    private val objId2RegionPairMap = ConcurrentHashMap<Long, Pair<Int, Int>>()
    private val troopId2RegionPairMap = ConcurrentHashMap<Long, Pair<Int, Int>>()
    private val playerId2TroopIdSetMap = ConcurrentHashMap<Long, MutableSet<Long>>()
    private val objId2StrategicNodeMap = ConcurrentHashMap<Long, DbSlgMapObj>()
    private val guildId2TerritoryCenterMap = ConcurrentHashMap<Long, Pair<String, SlgTilePoint>>()
    private val watcherPlayerIdSet = ConcurrentHashMap.newKeySet<Long>()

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
     功能：更新部队所在分块路由索引（供跨区 Handover 后精确寻址）。
     */
    fun updateTroopRegionIndex(troopId: Long, ownerPlayerId: Long, regionX: Int, regionY: Int) {
        troopId2RegionPairMap[troopId] = regionX to regionY
        if (ownerPlayerId > 0L) {
            playerId2TroopIdSetMap.computeIfAbsent(ownerPlayerId) { ConcurrentHashMap.newKeySet() }.add(troopId)
        }
    }

    /*
     功能：注销已归城部队的全局路由索引。
     */
    fun removeTroopRegionIndex(troopId: Long, ownerPlayerId: Long) {
        troopId2RegionPairMap.remove(troopId)
        playerId2TroopIdSetMap[ownerPlayerId]?.remove(troopId)
    }

    /*
     功能：初始化整张 600×600 SLG 大地图（起服恢复补偿 -> 确保帝国王座/关隘/圣坛存在 -> 并行装配 36 个 RegionActor）。
     */
    suspend fun initWorld(mapId: Int) {
        activeMapId = mapId
        shuttingDown.set(false)
        terrainMap = SlgTerrainMap(SlgConfigModule.mapSize)
        playerId2CityObjMap.clear()
        objId2RegionPairMap.clear()
        troopId2RegionPairMap.clear()
        playerId2TroopIdSetMap.clear()
        objId2StrategicNodeMap.clear()
        guildId2TerritoryCenterMap.clear()

        val recovery = shutdownRecoveryManager.performStartupRecoveryFromDb(mapId, terrainMap)
        val allObjs = recovery.recoveredObjs.toMutableList()
        ensureStrategicNodes(mapId, allObjs)

        val gridCount = SlgConfigModule.regionGridCount
        val objsByRegion = HashMap<Pair<Int, Int>, MutableList<DbSlgMapObj>>()
        val troopsByRegion = HashMap<Pair<Int, Int>, MutableList<DbSlgTroop>>()

        for (obj in allObjs) {
            val key = obj.regionX.coerceIn(0, gridCount - 1) to obj.regionY.coerceIn(0, gridCount - 1)
            objsByRegion.computeIfAbsent(key) { ArrayList() }.add(obj)
            indexMapObj(obj)
        }
        for (troop in recovery.recoveredTroops) {
            val key = troop.regionX.coerceIn(0, gridCount - 1) to troop.regionY.coerceIn(0, gridCount - 1)
            troopsByRegion.computeIfAbsent(key) { ArrayList() }.add(troop)
            updateTroopRegionIndex(troop._id, troop.ownerPlayerId, key.first, key.second)
        }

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
            "SLG 大地图初始化完成: mapId=$mapId, regions=${gridCount * gridCount}, cities=${playerId2CityObjMap.size}, " +
                "strategicNodes=${objId2StrategicNodeMap.size}, activeTroops=${troopId2RegionPairMap.size}"
        }
    }

    /*
     功能：执行停服保护流程（拒绝新出征 -> 解散待发集结 -> 所有战斗无损休战 -> 36 个 Region 全量刷盘）。
     */
    suspend fun shutdownWorld(reason: String) {
        if (!shuttingDown.compareAndSet(false, true)) {
            return
        }
        shutdownRecoveryManager.performGracefulShutdown(activeMapId, reason)
    }

    /*
     功能：幂等创建或恢复玩家主城（常规服随机外环安全区，KvK 按本服分三域阵营出生区）。
     */
    suspend fun spawnCity(ask: SlgSpawnCityAsk): SlgSpawnCityAnswer {
        val existing = playerId2CityObjMap[ask.playerId]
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
                indexMapObj(indexed)
                return answer
            }
        }
        return SlgSpawnCityAnswer.newBuilder().setCode(ErrorCode.SlgTileBlocked).build()
    }

    /*
     功能：永久迁服或 KvK 离场前原子校验并摘除原服主城。
     */
    suspend fun removeCityForMigrate(ask: SlgRemoveCityForMigrateAsk): SlgRemoveCityForMigrateAnswer {
        if (!ask.forceRemove) {
            val busy = checkPlayerBusy(
                SlgCheckPlayerBusyAsk.newBuilder().setMapId(ask.mapId).setPlayerId(ask.playerId).build(),
            )
            if (busy.activeTroopCount > 0 || busy.activeRallyCount > 0) {
                return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.SlgMigrateHasMarch).build()
            }
        }
        val city = playerId2CityObjMap[ask.playerId]
            ?: return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrOk).build()
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgRemoveCityForMigrateAsk, SlgRemoveCityForMigrateAnswer>(
            SlgRegionActorId(ask.mapId, city.regionX, city.regionY),
            ask,
        ) ?: return SlgRemoveCityForMigrateAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (answer.code == ErrorCode.ErrOk) {
            playerId2CityObjMap.remove(ask.playerId)
            objId2RegionPairMap.remove(city._id)
        }
        return answer
    }

    /*
     功能：切换原服主城跨服保护虚影态。
     */
    suspend fun toggleCrossShadow(ask: SlgToggleCrossShadowAsk): SlgToggleCrossShadowAnswer {
        val city = playerId2CityObjMap[ask.playerId]
            ?: return SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgToggleCrossShadowAsk, SlgToggleCrossShadowAnswer>(
            SlgRegionActorId(ask.mapId, city.regionX, city.regionY),
            ask,
        ) ?: return SlgToggleCrossShadowAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (answer.code == ErrorCode.ErrOk) {
            playerId2CityObjMap[ask.playerId] = city.copy(crossShadow = ask.shadowOn)
        }
        return answer
    }

    /*
     功能：执行随机或定点迁城（支持同分块迁城与跨分块摘建组合迁城）。
     */
    suspend fun relocateCity(ask: SlgRelocateCityAsk): SlgRelocateCityAnswer {
        if (shuttingDown.get()) {
            return SlgRelocateCityAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val city = playerId2CityObjMap[ask.playerId]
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
                playerId2CityObjMap[ask.playerId] = city.copy(x = answer.newX, y = answer.newY)
            }
            return answer
        }
        // 跨分块迁城：先在新分块落城，成功后再摘除旧分块主城，确保绝不丢失主城
        val spawnAsk = SlgSpawnCityAsk.newBuilder()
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
            .build()
        val spawned = actorManagerService.callProto<SlgRegionActorId, SlgSpawnCityAsk, SlgSpawnCityAnswer>(
            SlgRegionActorId(ask.mapId, targetRx, targetRy),
            spawnAsk,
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
                .build(),
        )
        objId2RegionPairMap.remove(city._id)
        val movedCity = city.copy(
            _id = spawned.cityObjId,
            regionX = targetRx,
            regionY = targetRy,
            x = spawned.x,
            y = spawned.y,
        )
        indexMapObj(movedCity)
        return SlgRelocateCityAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setNewX(movedCity.x)
            .setNewY(movedCity.y)
            .build()
    }

    /*
     功能：同步主城等级、战力、护盾与联盟归属变更。
     */
    suspend fun syncCityState(ask: SlgSyncCityStateAsk): SlgSyncCityStateAnswer {
        val city = playerId2CityObjMap[ask.playerId]
            ?: return SlgSyncCityStateAnswer.newBuilder().setOk(false).build()
        playerId2CityObjMap[ask.playerId] = city.copy(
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
        )
        return answer ?: SlgSyncCityStateAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：校验玩家在本图是否存在活跃在外部队或集结（永久迁服与进出 KvK 强门禁）。
     */
    fun checkPlayerBusy(ask: SlgCheckPlayerBusyAsk): SlgCheckPlayerBusyAnswer {
        val activeTroops = playerId2TroopIdSetMap[ask.playerId]?.size ?: 0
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
        watcherPlayerIdSet.add(ask.playerId)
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
     功能：注销指定玩家在全部 Region 的视口订阅。
     */
    fun unsubscribeViewport(ask: SlgUnsubscribeViewportAsk): SlgUnsubscribeViewportAnswer {
        watcherPlayerIdSet.remove(ask.playerId)
        val gridCount = SlgConfigModule.regionGridCount
        for (ry in 0 until gridCount) {
            for (rx in 0 until gridCount) {
                actorManagerService.postProto(SlgRegionActorId(ask.mapId, rx, ry), ask)
            }
        }
        return SlgUnsubscribeViewportAnswer.newBuilder().setOk(true).build()
    }

    /*
     功能：按 objId 精准定位所属 Region 并返回静态实体详情。
     */
    suspend fun getObjDetail(ask: SlgGetObjDetailAsk): SlgGetObjDetailAnswer {
        val regionPair = objId2RegionPairMap[ask.objId]
        if (regionPair != null) {
            val answer = actorManagerService.callProto<SlgRegionActorId, SlgGetObjDetailAsk, SlgGetObjDetailAnswer>(
                SlgRegionActorId(ask.mapId, regionPair.first, regionPair.second),
                ask,
            )
            if (answer != null && answer.code == ErrorCode.ErrOk) {
                return answer
            }
        }
        // 回退全图查找（应对动态刷新尚未登记索引的野怪/资源田）
        val gridCount = SlgConfigModule.regionGridCount
        for (ry in 0 until gridCount) {
            for (rx in 0 until gridCount) {
                val answer = actorManagerService.callProto<SlgRegionActorId, SlgGetObjDetailAsk, SlgGetObjDetailAnswer>(
                    SlgRegionActorId(ask.mapId, rx, ry),
                    ask,
                )
                if (answer != null && answer.code == ErrorCode.ErrOk) {
                    objId2RegionPairMap[ask.objId] = rx to ry
                    return answer
                }
            }
        }
        return SlgGetObjDetailAnswer.newBuilder().setCode(ErrorCode.SlgTargetInvalid).build()
    }

    /*
     功能：雷达搜索周边最近的指定类型与等级目标（由近及远遍历分块）。
     */
    suspend fun searchMapObj(ask: SlgSearchMapObjAsk): SlgSearchMapObjAnswer {
        val (originRx, originRy) = slgRegionService.resolveRegionCoord(ask.originX, ask.originY)
        val gridCount = SlgConfigModule.regionGridCount
        val regionOrder = ArrayList<Pair<Int, Int>>(gridCount * gridCount)
        for (ry in 0 until gridCount) {
            for (rx in 0 until gridCount) {
                regionOrder.add(rx to ry)
            }
        }
        regionOrder.sortBy { (rx, ry) -> hypot((rx - originRx).toDouble(), (ry - originRy).toDouble()) }

        var bestTarget: SlgMapObjBrief? = null
        var bestDist = Double.MAX_VALUE
        for ((rx, ry) in regionOrder) {
            val part = actorManagerService.callProto<SlgRegionActorId, SlgSearchMapObjAsk, SlgSearchMapObjAnswer>(
                SlgRegionActorId(ask.mapId, rx, ry),
                ask,
            ) ?: continue
            if (part.found) {
                val d = hypot((part.target.x - ask.originX).toDouble(), (part.target.y - ask.originY).toDouble())
                if (d < bestDist) {
                    bestDist = d
                    bestTarget = part.target
                }
                if (bestDist <= 60.0) {
                    break
                }
            }
        }
        return if (bestTarget != null) {
            SlgSearchMapObjAnswer.newBuilder().setCode(ErrorCode.ErrOk).setFound(true).setTarget(bestTarget).build()
        } else {
            SlgSearchMapObjAnswer.newBuilder().setCode(ErrorCode.ErrOk).setFound(false).build()
        }
    }

    /*
     功能：创建一条出征部队并路由至出发分块。
     */
    suspend fun createMarch(ask: SlgCreateMarchAsk): SlgCreateMarchAnswer {
        if (shuttingDown.get()) {
            return SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val (rx, ry) = slgRegionService.resolveRegionCoord(ask.fromX, ask.fromY)
        return actorManagerService.callProto<SlgRegionActorId, SlgCreateMarchAsk, SlgCreateMarchAnswer>(
            SlgRegionActorId(ask.mapId, rx, ry),
            ask,
        ) ?: SlgCreateMarchAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：路由自由行军中途改道或战中拉扯至部队当前所在分块。
     */
    suspend fun redirectMarch(ask: SlgRedirectMarchAsk): SlgRedirectMarchAnswer {
        val pair = troopId2RegionPairMap[ask.request.troopId]
            ?: return SlgRedirectMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        return actorManagerService.callProto<SlgRegionActorId, SlgRedirectMarchAsk, SlgRedirectMarchAnswer>(
            SlgRegionActorId(ask.mapId, pair.first, pair.second),
            ask,
        ) ?: SlgRedirectMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
    }

    /*
     功能：路由行军加速至部队当前所在分块。
     */
    suspend fun speedupMarch(ask: SlgSpeedupMarchAsk): SlgSpeedupMarchAnswer {
        val pair = troopId2RegionPairMap[ask.troopId]
            ?: return SlgSpeedupMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        return actorManagerService.callProto<SlgRegionActorId, SlgSpeedupMarchAsk, SlgSpeedupMarchAnswer>(
            SlgRegionActorId(ask.mapId, pair.first, pair.second),
            ask,
        ) ?: SlgSpeedupMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
    }

    /*
     功能：路由撤军/脱战至部队当前所在分块。
     */
    suspend fun recallMarch(ask: SlgRecallMarchAsk): SlgRecallMarchAnswer {
        val pair = troopId2RegionPairMap[ask.troopId]
            ?: return SlgRecallMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
        return actorManagerService.callProto<SlgRegionActorId, SlgRecallMarchAsk, SlgRecallMarchAnswer>(
            SlgRegionActorId(ask.mapId, pair.first, pair.second),
            ask,
        ) ?: SlgRecallMarchAnswer.newBuilder().setCode(ErrorCode.SlgTroopNotFound).build()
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
     功能：放置联盟旗帜或中心要塞，并登记联盟疆域中心索引。
     */
    suspend fun buildGuildFlag(ask: SlgBuildGuildFlagAsk): SlgBuildGuildFlagAnswer {
        if (shuttingDown.get()) {
            return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        val (rx, ry) = slgRegionService.resolveRegionCoord(ask.x, ask.y)
        val answer = actorManagerService.callProto<SlgRegionActorId, SlgBuildGuildFlagAsk, SlgBuildGuildFlagAnswer>(
            SlgRegionActorId(ask.mapId, rx, ry),
            ask,
        ) ?: return SlgBuildGuildFlagAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (answer.code == ErrorCode.ErrOk && ask.guildId > 0L) {
            objId2RegionPairMap[answer.objId] = rx to ry
            guildId2TerritoryCenterMap[ask.guildId] = ask.guildName to SlgTilePoint(ask.x, ask.y)
        }
        return answer
    }

    /*
     功能：查询本图帝国王座、关隘与圣坛占领归属信息。
     */
    fun getWonderInfo(ask: SlgGetWonderInfoAsk): SlgGetWonderInfoAnswer {
        val respBuilder = SlgWonderInfoResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setMapId(ask.mapId)
        for (node in objId2StrategicNodeMap.values) {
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
                    .setObjType(node.objType)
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

    /*
     功能：运维负载监控与 KvK 赛终分批清场（action=1 负载统计，2 刷新，3 分批清场返乡）。
     */
    suspend fun adminMapControl(ask: SlgAdminMapControlAsk): SlgAdminMapControlAnswer {
        val builder = SlgAdminMapControlAnswer.newBuilder()
            .setOk(true)
            .setCityCount(playerId2CityObjMap.size)
            .setTroopCount(troopId2RegionPairMap.size)
            .setBattleCount(slgBattleService.getActiveBattleCount())
            .setRallyCount(slgRallyService.getActiveRallyCount())
            .setWatcherCount(watcherPlayerIdSet.size)
        if (ask.action == 3) {
            val limit = ask.batchLimit.coerceIn(1, 500)
            val targets = playerId2CityObjMap.keys.take(limit)
            for (pid in targets) {
                removeCityForMigrate(
                    SlgRemoveCityForMigrateAsk.newBuilder()
                        .setMapId(ask.mapId)
                        .setPlayerId(pid)
                        .setForceRemove(true)
                        .build(),
                )
                builder.addEvacuatedPlayerIds(pid)
            }
            builder.setMessage("已分批清场返乡 ${targets.size} 名玩家")
        } else {
            builder.setMessage("地图运行正常")
        }
        return builder.build()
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

    private fun indexMapObj(obj: DbSlgMapObj) {
        objId2RegionPairMap[obj._id] = obj.regionX to obj.regionY
        if (obj.objType == ESlgMapObjType.city && obj.ownerPlayerId > 0L) {
            playerId2CityObjMap[obj.ownerPlayerId] = obj
        }
        if (obj.objType in listOf(ESlgMapObjType.wonder, ESlgMapObjType.pass_gate, ESlgMapObjType.altar)) {
            objId2StrategicNodeMap[obj._id] = obj
        }
        if ((obj.objType == ESlgMapObjType.alliance_flag || obj.objType == ESlgMapObjType.alliance_fort) && obj.guildId > 0L) {
            guildId2TerritoryCenterMap[obj.guildId] = obj.guildName to SlgTilePoint(obj.x, obj.y)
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
        for ((guildId, pair) in guildId2TerritoryCenterMap) {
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
        for (node in objId2StrategicNodeMap.values) {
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
        val myCity = playerId2CityObjMap[playerId]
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
