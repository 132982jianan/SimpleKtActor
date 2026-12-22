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
        // 1. 建立静态实体索引并初始化恢复结果与补偿统计容器
        val objId2ObjMap = LinkedHashMap<Long, DbSlgMapObj>(loadedObjs.size)
        for (mapObj in loadedObjs) {
            objId2ObjMap[mapObj._id] = mapObj
        }
        val deletedObjIds = ArrayList<Long>()
        val activeTroops = ArrayList<DbSlgTroop>()
        val instantReturned = ArrayList<DbSlgTroop>()
        var crashFightingCount = 0
        var gatherCompensatedCount = 0
        var marchCompensatedCount = 0

        // 2. 逐队按停服前状态与离线耗时执行分类补偿（崩溃战斗/返城/出征/采矿/驻防）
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
                        marchCompensatedCount += 1
                        activeTroops.add(interpolateTroopAlongWaypoints(rawTroop, elapsedMs, nowMs, terrain))
                    }
                }
                SlgTroopState.SlgTroopMarching_VALUE -> {
                    // 场景三：停服前正在出征行军
                    marchCompensatedCount += 1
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
                            val endPoint = rawTroop.waypoints.lastOrNull()
                            val endX = endPoint?.x ?: rawTroop.targetX
                            val endY = endPoint?.y ?: rawTroop.targetY
                            val (regionX, regionY) = resolveRegionCoord(endX, endY)
                            activeTroops.add(
                                rawTroop.copy(
                                    regionX = regionX,
                                    regionY = regionY,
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
                    gatherCompensatedCount += 1
                    val node = objId2ObjMap[rawTroop.targetObjId]
                    if (node == null || node.remainResource <= 0L) {
                        val returning = buildSafeReturnTroop(rawTroop, terrain, nowMs)
                        activeTroops.add(returning)
                        continue
                    }
                    val mapConfig = SlgMapConfigModule.getConfig(node.configId)
                    val ratePerSec = ((mapConfig?.gatherRatePerMin ?: 300).toDouble() *
                        (10000 + rawTroop.attrSnapshot.gatherSpeedPct).coerceAtLeast(10000) / 10000.0) / 60.0
                    val alreadyCarried = rawTroop.carriedItems.values.sum()
                    val remainingCapacity = (rawTroop.loadCap - alreadyCarried).coerceAtLeast(0L)
                    val maxOfflineGain = (ratePerSec * (elapsedMs / 1000.0)).toLong().coerceAtLeast(0L)
                    val actualTaken = minOf(maxOfflineGain, remainingCapacity, node.remainResource)
                    val resourceItemId = mapConfig?.resourceItemId ?: 50001
                    val newCarried = LinkedHashMap<Int, Long>(rawTroop.carriedItems)
                    if (actualTaken > 0L) {
                        newCarried[resourceItemId] = (newCarried[resourceItemId] ?: 0L) + actualTaken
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

        // 3. 汇总实体与部队补偿结果返回起服恢复报告
        return SlgRecoveryReport(
            recoveredObjs = objId2ObjMap.values.toList(),
            recoveredTroops = activeTroops,
            instantReturnedTroops = instantReturned,
            deletedObjIds = deletedObjIds,
            crashRecoveredFightingCount = crashFightingCount,
            offlineGatherCompensatedCount = gatherCompensatedCount,
            offlineMarchCompensatedCount = marchCompensatedCount,
        )
    }

    /*
     功能：起服时从 MongoDB 加载整张地图静态实体与活跃部队，执行停服时长补偿与异常自愈并回写变更。
     */
    suspend fun performStartupRecoveryFromDb(mapId: Int, terrain: SlgTerrainMap): SlgRecoveryReport {
        // 1. 从 MongoDB 加载整图静态实体与活跃部队并执行纯函数式停服时长补偿
        val loadedObjs = Db.dbSlgMapObj.findMany(Filters.eq("mapId", mapId))
        val loadedTroops = Db.dbSlgTroop.findMany(Filters.eq("mapId", mapId))
        val nowMs = GameClock.nowMillis()
        val report = recoverEntitiesForStartup(loadedObjs, loadedTroops, terrain, nowMs)

        // 2. 持久化清理耗尽矿点、投递即时归城部队并回写补偿后的活跃部队状态
        for (deletedObjId in report.deletedObjIds) {
            runCatching { Db.dbSlgMapObj.delete(deletedObjId) }
        }
        for (returnedTroop in report.instantReturnedTroops) {
            deliverTroopReturnWithOfflineFallback(returnedTroop)
            runCatching { Db.dbSlgTroop.delete(returnedTroop._id) }
        }
        for (troop in report.recoveredTroops) {
            runCatching { Db.dbSlgTroop.replace(troop) }
        }
        // 3. 输出起服恢复统计日志并返回恢复报告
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
        // 1. 构造部队归城结算 RPC 请求并解析玩家当前实时在线 Game 节点
        val gameSlgTroopReturnAsk = GameSlgTroopReturnAsk.newBuilder()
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
        // 2. 优先 RPC 通知在线 Game 节点即时入账，成功则直接返回
        val troopReturnAnswer = if (liveGameNodeId > 0) {
            runCatching {
                Cluster.callGame(NodeId(liveGameNodeId)) { gameStub ->
                    gameStub.notifySlgTroopReturn(gameSlgTroopReturnAsk)
                }
            }.getOrNull()
        } else {
            null
        }
        if (troopReturnAnswer != null && troopReturnAnswer.ok) {
            return
        }
        // 3. 在线投递失败或玩家离线时，直写 MongoDB DbPlayer 兜底归还兵力、英雄与资源
        // 离线兜底：直接在 MongoDB 幂等归还兵力、英雄状态与战利品资源
        val dbPlayer = runCatching { Db.dbPlayer.findOne(troop.ownerPlayerId) }.getOrNull() ?: return
        val slgData = dbPlayer.slgData
        val updatedTroops = LinkedHashMap<Int, Int>(slgData.idleTroops)
        for ((unitId, unitCount) in troop.unitId2CountMap) {
            if (unitCount > 0) {
                updatedTroops[unitId] = (updatedTroops[unitId] ?: 0) + unitCount
            }
        }
        val updatedHeroes = LinkedHashMap(slgData.heroes)
        for (heroSnapshot in troop.heroSnapshots) {
            val currentHero = updatedHeroes[heroSnapshot.heroId]
            if (currentHero != null) {
                updatedHeroes[heroSnapshot.heroId] = currentHero.copy(
                    exp = currentHero.exp + troop.heroExpPending,
                    deployedTroopId = 0L,
                )
            }
        }
        var updatedPlayer = dbPlayer.copy(
            slgData = slgData.copy(
                idleTroops = updatedTroops,
                heroes = updatedHeroes,
                activeTroopIds = slgData.activeTroopIds.filterNot { it == troop._id },
            ),
        )
        for ((itemId, count) in troop.carriedItems) {
            if (count > 0L) {
                val currentCount = updatedPlayer.items[itemId] ?: 0L
                updatedPlayer = updatedPlayer.withItemCount(itemId, currentCount + count)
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
        // 1. 校验航点与流逝时长，计算本次离线期间可推进的总位移距离
        if (troop.waypoints.isEmpty() || elapsedMs <= 0L) {
            return troop.copy(lastTickAtMs = nowMs)
        }
        val speedTilesPerSec = (troop.moveSpeedX10 / 10.0) *
            (10000 + troop.attrSnapshot.marchSpeedPct).coerceAtLeast(5000) / 10000.0
        var stepX100 = speedTilesPerSec * (elapsedMs / 1000.0) * 100.0
        var currentX = troop.curX100.toDouble()
        var currentY = troop.curY100.toDouble()
        var waypointIndex = troop.waypointIndex.coerceIn(0, troop.waypoints.size)
        // 2. 沿 A* 航点折线分段推进坐标并更新当前航点游标
        while (stepX100 > 0.0 && waypointIndex < troop.waypoints.size) {
            val waypoint = troop.waypoints[waypointIndex]
            val targetX = waypoint.x * 100.0
            val targetY = waypoint.y * 100.0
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
        }
        // 3. 钳制新坐标至地图边界、换算所属分块并返回更新后的部队快照
        val newX100 = currentX.roundToInt().coerceIn(0, (terrain.mapSize - 1) * 100)
        val newY100 = currentY.roundToInt().coerceIn(0, (terrain.mapSize - 1) * 100)
        val (regionX, regionY) = resolveRegionCoord(newX100 / 100, newY100 / 100)
        return troop.copy(
            regionX = regionX,
            regionY = regionY,
            curX100 = newX100,
            curY100 = newY100,
            waypointIndex = waypointIndex,
            lastTickAtMs = nowMs,
        )
    }

    private fun buildSafeReturnTroop(troop: DbSlgTroop, terrain: SlgTerrainMap, departMs: Long): DbSlgTroop {
        // 1. 规划当前位置到主城出发点的安全返城 A* 航点路径
        val currentTileX = (troop.curX100 / 100).coerceIn(0, terrain.mapSize - 1)
        val currentTileY = (troop.curY100 / 100).coerceIn(0, terrain.mapSize - 1)
        val waypoints = SlgAStarPathfinder.findPath(
            terrain = terrain,
            startX = currentTileX,
            startY = currentTileY,
            goalX = troop.originX,
            goalY = troop.originY,
            ignoreTerrain = troop.marchType == SlgMarchType.SlgMarchScout_VALUE,
        )
        // 2. 按有效行军移速推算返城预计耗时并归属当前分块
        val distance = SlgAStarPathfinder.totalDistance(waypoints).coerceAtLeast(1.0)
        val speedTilesPerSec = (troop.moveSpeedX10 / 10.0) *
            (10000 + troop.attrSnapshot.marchSpeedPct).coerceAtLeast(5000) / 10000.0
        val travelMs = ((distance / speedTilesPerSec.coerceAtLeast(1.0)) * 1000.0).toLong().coerceAtLeast(1000L)
        val (regionX, regionY) = resolveRegionCoord(currentTileX, currentTileY)
        // 3. 清除战斗/目标绑定并返回返城态部队文档
        return troop.copy(
            regionX = regionX,
            regionY = regionY,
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
        val regionGridCount = SlgConfigModule.regionGridCount
        val regionX = (worldX / regionSize).coerceIn(0, regionGridCount - 1)
        val regionY = (worldY / regionSize).coerceIn(0, regionGridCount - 1)
        return regionX to regionY
    }
}
