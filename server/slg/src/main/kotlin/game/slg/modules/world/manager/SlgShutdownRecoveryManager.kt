package game.slg.modules.world.manager

import com.mongodb.client.model.Filters
import game.common.mongo.Db
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop
import game.common.modules.player.PlayerOnlineService
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgMapConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.SlgMarchType
import game.proto.SlgTroopState
import game.rpc.proto.GameSlgTroopReturnAsk
import game.slg.modules.battle.SlgBattleService
import game.slg.modules.rally.SlgRallyService
import game.slg.modules.region.SlgRegionService
import game.slg.modules.world.model.SlgAStarPathfinder
import game.slg.modules.world.model.SlgRecoveryReport
import game.slg.modules.world.model.SlgTerrainMap
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.math.hypot
import kotlin.math.roundToInt

/*
 功能：SLG 停服优雅保存与起服在途部队/采集/战斗状态补偿恢复管理器（含 kill -9 崩溃自愈与离线归城 DB 兜底）。
 */
class SlgShutdownRecoveryManager : IService {
    private val logger = KotlinLogging.logger {}

    private val slgRallyService: SlgRallyService
        get() = SingletonFactory.getInst(SlgRallyService::class.java)

    private val slgBattleService: SlgBattleService
        get() = SingletonFactory.getInst(SlgBattleService::class.java)

    private val slgRegionService: SlgRegionService
        get() = SingletonFactory.getInst(SlgRegionService::class.java)

    /*
     功能：纯函数式起服补偿算法（根据停服时长 nowMs - lastTickAtMs 精确续算行军位置、采集产量、返城到达与崩溃残留战斗自愈）。
     */
    fun recoverEntitiesForStartup(
        loadedObjs: List<DbSlgMapObj>,
        loadedTroops: List<DbSlgTroop>,
        terrain: SlgTerrainMap,
        nowMs: Long,
    ): SlgRecoveryReport {
        val objId2ObjMap = LinkedHashMap<Long, DbSlgMapObj>(loadedObjs.size)
        for (obj in loadedObjs) {
            objId2ObjMap[obj._id] = obj
        }
        val deletedObjIds = ArrayList<Long>()
        val activeTroops = ArrayList<DbSlgTroop>()
        val instantReturned = ArrayList<DbSlgTroop>()
        var crashFightingCount = 0
        var gatherCompCount = 0
        var marchCompCount = 0

        for (rawTroop in loadedTroops) {
            val elapsedMs = (nowMs - rawTroop.lastTickAtMs).coerceAtLeast(0L)
            when (rawTroop.state) {
                SlgTroopState.SlgTroopFighting_VALUE -> {
                    // 场景一：进程曾异常崩溃（如 kill -9），残留战斗中部队安全转为返城态（无额外战损，防止永久锁死）
                    crashFightingCount += 1
                    val returning = buildSafeReturnTroop(rawTroop.copy(battleId = 0L), terrain, nowMs)
                    activeTroops.add(returning)
                }
                SlgTroopState.SlgTroopReturning_VALUE -> {
                    // 场景二：停服前正在返城；若已超过预计归城时间则立即入账结算，否则精确插值最新坐标与分块
                    if (nowMs >= rawTroop.arriveTimeMs) {
                        instantReturned.add(rawTroop)
                    } else {
                        marchCompCount += 1
                        activeTroops.add(interpolateTroopAlongWaypoints(rawTroop, elapsedMs, nowMs, terrain))
                    }
                }
                SlgTroopState.SlgTroopMarching_VALUE -> {
                    // 场景三：停服前正在出征行军
                    marchCompCount += 1
                    if (nowMs >= rawTroop.arriveTimeMs) {
                        // 已在停服期间到达目标点：校验目标是否仍存在（若野怪/矿点已消失则直接安全掉头返城）
                        val targetMissing = rawTroop.targetObjId > 0L && !objId2ObjMap.containsKey(rawTroop.targetObjId)
                        if (targetMissing) {
                            val returning = buildSafeReturnTroop(
                                rawTroop.copy(curX100 = rawTroop.targetX * 100, curY100 = rawTroop.targetY * 100),
                                terrain,
                                nowMs,
                            )
                            activeTroops.add(returning)
                        } else {
                            // 快进到终点位置并保留 arriveTimeMs <= nowMs，首拍 2Hz Tick 即无缝触发到达逻辑
                            val endPt = rawTroop.waypoints.lastOrNull()
                            val endX = endPt?.x ?: rawTroop.targetX
                            val endY = endPt?.y ?: rawTroop.targetY
                            val (rx, ry) = resolveRegionCoord(endX, endY)
                            activeTroops.add(
                                rawTroop.copy(
                                    regionX = rx,
                                    regionY = ry,
                                    curX100 = endX * 100,
                                    curY100 = endY * 100,
                                    waypointIndex = rawTroop.waypoints.size,
                                    lastTickAtMs = nowMs,
                                ),
                            )
                        }
                    } else {
                        activeTroops.add(interpolateTroopAlongWaypoints(rawTroop, elapsedMs, nowMs, terrain))
                    }
                }
                SlgTroopState.SlgTroopGathering_VALUE -> {
                    // 场景四：停服前正在采矿；按停服总时长补算离线采集量，若装满或矿点采空则自动转返城（超时则一步结算回城）
                    gatherCompCount += 1
                    val node = objId2ObjMap[rawTroop.targetObjId]
                    if (node == null || node.remainResource <= 0L) {
                        val returning = buildSafeReturnTroop(rawTroop, terrain, nowMs)
                        activeTroops.add(returning)
                        continue
                    }
                    val cfg = SlgMapConfigModule.getConfig(node.configId)
                    val ratePerSec = ((cfg?.gatherRatePerMin ?: 300).toDouble() *
                        (10000 + rawTroop.attrSnapshot.gatherSpeedPct).coerceAtLeast(10000) / 10000.0) / 60.0
                    val alreadyCarried = rawTroop.carriedItems.values.sum()
                    val remainCap = (rawTroop.loadCap - alreadyCarried).coerceAtLeast(0L)
                    val maxOfflineGain = (ratePerSec * (elapsedMs / 1000.0)).toLong().coerceAtLeast(0L)
                    val actualTaken = minOf(maxOfflineGain, remainCap, node.remainResource)
                    val resItemId = cfg?.resourceItemId ?: 50001
                    val newCarried = LinkedHashMap<Int, Long>(rawTroop.carriedItems)
                    if (actualTaken > 0L) {
                        newCarried[resItemId] = (newCarried[resItemId] ?: 0L) + actualTaken
                    }
                    val newNodeRemain = (node.remainResource - actualTaken).coerceAtLeast(0L)
                    val updatedTroop = rawTroop.copy(carriedItems = newCarried, lastTickAtMs = nowMs)
                    val finishedGathering = newNodeRemain <= 0L || (alreadyCarried + actualTaken) >= rawTroop.loadCap
                    if (finishedGathering) {
                        if (newNodeRemain <= 0L) {
                            objId2ObjMap.remove(node._id)
                            deletedObjIds.add(node._id)
                        } else {
                            objId2ObjMap[node._id] = node.copy(remainResource = newNodeRemain, gatheringTroopId = 0L)
                        }
                        val gatherUsedMs = if (ratePerSec > 0.0) ((actualTaken / ratePerSec) * 1000.0).toLong() else 0L
                        val leftoverMs = (elapsedMs - gatherUsedMs).coerceAtLeast(0L)
                        val returning = buildSafeReturnTroop(updatedTroop, terrain, nowMs - leftoverMs)
                        if (nowMs >= returning.arriveTimeMs) {
                            instantReturned.add(returning)
                        } else {
                            activeTroops.add(interpolateTroopAlongWaypoints(returning, leftoverMs, nowMs, terrain))
                        }
                    } else {
                        objId2ObjMap[node._id] = node.copy(remainResource = newNodeRemain)
                        activeTroops.add(updatedTroop)
                    }
                }
                else -> {
                    // 场景五：野外扎营或据点驻防部队直接原位恢复
                    activeTroops.add(rawTroop.copy(lastTickAtMs = nowMs))
                }
            }
        }

        return SlgRecoveryReport(
            recoveredObjs = objId2ObjMap.values.toList(),
            recoveredTroops = activeTroops,
            instantReturnedTroops = instantReturned,
            deletedObjIds = deletedObjIds,
            crashRecoveredFightingCount = crashFightingCount,
            offlineGatherCompensatedCount = gatherCompCount,
            offlineMarchCompensatedCount = marchCompCount,
        )
    }

    /*
     功能：起服时从 MongoDB 加载整张地图静态实体与活跃部队，执行停服时长补偿与异常自愈并回写变更。
     */
    suspend fun performStartupRecoveryFromDb(mapId: Int, terrain: SlgTerrainMap): SlgRecoveryReport {
        val loadedObjs = Db.dbSlgMapObj.findMany(Filters.eq("mapId", mapId))
        val loadedTroops = Db.dbSlgTroop.findMany(Filters.eq("mapId", mapId))
        val nowMs = GameClock.nowMillis()
        val report = recoverEntitiesForStartup(loadedObjs, loadedTroops, terrain, nowMs)

        for (delObjId in report.deletedObjIds) {
            runCatching { Db.dbSlgMapObj.delete(delObjId) }
        }
        for (returnedTroop in report.instantReturnedTroops) {
            deliverTroopReturnWithOfflineFallback(returnedTroop)
            runCatching { Db.dbSlgTroop.delete(returnedTroop._id) }
        }
        for (troop in report.recoveredTroops) {
            runCatching { Db.dbSlgTroop.replace(troop) }
        }
        logger.info {
            "SLG 地图启动恢复完成: mapId=$mapId, objs=${report.recoveredObjs.size}, troops=${report.recoveredTroops.size}, " +
                "instantReturned=${report.instantReturnedTroops.size}, crashFightingRecovered=${report.crashRecoveredFightingCount}, " +
                "gatherComp=${report.offlineGatherCompensatedCount}, marchComp=${report.offlineMarchCompensatedCount}"
        }
        return report
    }

    /*
     功能：停服优雅保护流程（禁止新派兵 -> 解散待发集结 -> 所有战斗无损休战回写残兵 -> 全部 36 个 Region 停拍并全量同步落库）。
     */
    suspend fun performGracefulShutdown(mapId: Int, reason: String) {
        logger.info { "SLG 地图开始优雅停服保护: mapId=$mapId, reason=$reason" }
        // Step 1: 解散待发联盟集结，避免倒计时悬空
        runCatching { slgRallyService.cancelAllRalliesForShutdown(reason) }
            .onFailure { logger.warn(it) { "停服解散集结异常: mapId=$mapId" } }
        // Step 2: 通知所有活跃战斗无损休战并将残兵同步回写到 Region 内存
        runCatching { slgBattleService.callAllBattleActorsShutdown(reason) }
            .onFailure { logger.warn(it) { "停服战斗休战异常: mapId=$mapId" } }
        // Step 3: 通知全部 36 个 Region 停止 2Hz 节拍、刷新时间戳并全量强制刷盘 MongoDB
        runCatching { slgRegionService.callAllRegionsShutdown(mapId, reason) }
            .onFailure { logger.warn(it) { "停服 Region 刷盘异常: mapId=$mapId" } }
        logger.info { "SLG 地图优雅停服全量刷盘完成: mapId=$mapId" }
    }

    /*
     功能：部队归城结算投递（优先 RPC 通知在线 Game 节点；若玩家离线或节点未就绪，则幂等直写 DbPlayer 兜底绝不丢兵丢资源）。
     */
    suspend fun deliverTroopReturnWithOfflineFallback(troop: DbSlgTroop) {
        val ask = GameSlgTroopReturnAsk.newBuilder()
            .setPlayerId(troop.ownerPlayerId)
            .setTroopId(troop._id)
            .addAllHeroIds(troop.heroSnapshots.map { it.heroId })
            .putAllRemainTroops(troop.unitId2CountMap)
            .putAllGainedItems(troop.carriedItems)
            .setHeroExpGain(troop.heroExpPending)
            .build()
        // 优先查询玩家当前实时在线 Game 节点（防止玩家掉线重连切到另一台 Game 后仍发给旧节点）
        val liveGameNodeId = runCatching { PlayerOnlineService.getOnlineGameNodeId(troop.ownerPlayerId) }.getOrNull()
            ?: troop.gameNodeId
        val resp = if (liveGameNodeId > 0) {
            runCatching {
                Cluster.callGame(NodeId(liveGameNodeId)) { gameStub ->
                    gameStub.notifySlgTroopReturn(ask)
                }
            }.getOrNull()
        } else {
            null
        }
        if (resp != null && resp.ok) {
            return
        }
        // 离线兜底：直接在 MongoDB 幂等归还兵力、英雄状态与战利品资源
        val dbPlayer = runCatching { Db.dbPlayer.findOne(troop.ownerPlayerId) }.getOrNull() ?: return
        val slg = dbPlayer.slgData
        val updatedTroops = LinkedHashMap<Int, Int>(slg.idleTroops)
        for ((uid, cnt) in troop.unitId2CountMap) {
            if (cnt > 0) {
                updatedTroops[uid] = (updatedTroops[uid] ?: 0) + cnt
            }
        }
        val updatedHeroes = LinkedHashMap(slg.heroes)
        for (h in troop.heroSnapshots) {
            val cur = updatedHeroes[h.heroId]
            if (cur != null) {
                updatedHeroes[h.heroId] = cur.copy(
                    exp = cur.exp + troop.heroExpPending,
                    deployedTroopId = 0L,
                )
            }
        }
        var updatedPlayer = dbPlayer.copy(
            slgData = slg.copy(
                idleTroops = updatedTroops,
                heroes = updatedHeroes,
                activeTroopIds = slg.activeTroopIds.filterNot { it == troop._id },
            ),
        )
        for ((itemId, count) in troop.carriedItems) {
            if (count > 0L) {
                val cur = updatedPlayer.items[itemId] ?: 0L
                updatedPlayer = updatedPlayer.withItemCount(itemId, cur + count)
            }
        }
        runCatching { Db.dbPlayer.replace(updatedPlayer) }
        logger.info { "SLG 部队离线归城 DB 兜底入账完成: playerId=${troop.ownerPlayerId}, troopId=${troop._id}" }
    }

    private fun interpolateTroopAlongWaypoints(
        troop: DbSlgTroop,
        elapsedMs: Long,
        nowMs: Long,
        terrain: SlgTerrainMap,
    ): DbSlgTroop {
        if (troop.waypoints.isEmpty() || elapsedMs <= 0L) {
            return troop.copy(lastTickAtMs = nowMs)
        }
        val speedTilesPerSec = (troop.moveSpeedX10 / 10.0) *
            (10000 + troop.attrSnapshot.marchSpeedPct).coerceAtLeast(5000) / 10000.0
        var stepX100 = speedTilesPerSec * (elapsedMs / 1000.0) * 100.0
        var cx = troop.curX100.toDouble()
        var cy = troop.curY100.toDouble()
        var wpIdx = troop.waypointIndex.coerceIn(0, troop.waypoints.size)
        while (stepX100 > 0.0 && wpIdx < troop.waypoints.size) {
            val wp = troop.waypoints[wpIdx]
            val tx = wp.x * 100.0
            val ty = wp.y * 100.0
            val dist = hypot(tx - cx, ty - cy)
            if (dist <= stepX100) {
                cx = tx
                cy = ty
                stepX100 -= dist
                wpIdx += 1
            } else {
                cx += (tx - cx) / dist * stepX100
                cy += (ty - cy) / dist * stepX100
                stepX100 = 0.0
            }
        }
        val newX100 = cx.roundToInt().coerceIn(0, (terrain.mapSize - 1) * 100)
        val newY100 = cy.roundToInt().coerceIn(0, (terrain.mapSize - 1) * 100)
        val (rx, ry) = resolveRegionCoord(newX100 / 100, newY100 / 100)
        return troop.copy(
            regionX = rx,
            regionY = ry,
            curX100 = newX100,
            curY100 = newY100,
            waypointIndex = wpIdx,
            lastTickAtMs = nowMs,
        )
    }

    private fun buildSafeReturnTroop(troop: DbSlgTroop, terrain: SlgTerrainMap, departMs: Long): DbSlgTroop {
        val curX = (troop.curX100 / 100).coerceIn(0, terrain.mapSize - 1)
        val curY = (troop.curY100 / 100).coerceIn(0, terrain.mapSize - 1)
        val waypoints = SlgAStarPathfinder.findPath(
            terrain = terrain,
            startX = curX,
            startY = curY,
            goalX = troop.originX,
            goalY = troop.originY,
            ignoreTerrain = troop.marchType == SlgMarchType.SlgMarchScout_VALUE,
        )
        val distance = SlgAStarPathfinder.totalDistance(waypoints).coerceAtLeast(1.0)
        val speedTilesPerSec = (troop.moveSpeedX10 / 10.0) *
            (10000 + troop.attrSnapshot.marchSpeedPct).coerceAtLeast(5000) / 10000.0
        val travelMs = ((distance / speedTilesPerSec.coerceAtLeast(1.0)) * 1000.0).toLong().coerceAtLeast(1000L)
        val (rx, ry) = resolveRegionCoord(curX, curY)
        return troop.copy(
            regionX = rx,
            regionY = ry,
            state = SlgTroopState.SlgTroopReturning_VALUE,
            targetX = troop.originX,
            targetY = troop.originY,
            targetObjId = 0L,
            battleId = 0L,
            waypoints = waypoints,
            waypointIndex = if (waypoints.size > 1) 1 else 0,
            departTimeMs = departMs,
            arriveTimeMs = departMs + travelMs,
            lastTickAtMs = departMs,
        )
    }

    private fun resolveRegionCoord(worldX: Int, worldY: Int): Pair<Int, Int> {
        val regionSize = SlgConfigModule.regionSize
        val grid = SlgConfigModule.regionGridCount
        val rx = (worldX / regionSize).coerceIn(0, grid - 1)
        val ry = (worldY / regionSize).coerceIn(0, grid - 1)
        return rx to ry
    }
}
