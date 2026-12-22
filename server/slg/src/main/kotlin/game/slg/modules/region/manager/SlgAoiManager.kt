package game.slg.modules.region.manager

import com.google.protobuf.ByteString
import game.common.time.GameClock
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgMapConfigModule
import game.common.nacos.NodeId
import kotlin.math.ceil
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.MsgId
import game.proto.SlgAttackWarnPush
import game.proto.SlgMapDeltaPush
import game.proto.SlgMapObjBrief
import game.proto.SlgMapObjDetail
import game.proto.SlgMapObjType
import game.proto.SlgMarchLine
import game.proto.SlgMarchType
import game.proto.SlgTilePos
import game.proto.SlgTroopBrief
import game.proto.SlgTroopState
import game.proto.SlgViewportSnapshotPush
import game.rpc.proto.GameBatchPushAsk
import game.rpc.proto.GamePushPlayerAsk
import game.rpc.proto.SlgLineSegmentSyncAsk
import game.rpc.proto.SlgSubscribeViewportAsk
import game.slg.modules.region.actor.SlgRegionActorState
import game.slg.modules.region.model.SlgLineOverlay
import game.slg.modules.world.SlgWorldService
import kotlinx.serialization.json.Json

/*
 功能：SLG 分块双维 AOI 管理器，负责 20×20 视口桶订阅/退订、+10 格滞后防抖、穿格行军线同步与按 Game 节点聚合的增量推送。
 */
class SlgAoiManager : IService {
    private val slgWorldService: SlgWorldService
        get() = SingletonFactory.getInst(SlgWorldService::class.java)

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /*
     功能：将持久化静态实体转换为轻量 SlgMapObjBrief 协议结构。
     */
    fun toObjBrief(mapObj: DbSlgMapObj, battleId: Long = 0L): SlgMapObjBrief {
        // 1. 按实体资源/驻军/城墙优先级换算当前血量千分比
        val nowMillis = GameClock.nowMillis()
        val hpRatioPermille = when {
            mapObj.totalResource > 0L -> ((mapObj.remainResource * 1000L) / mapObj.totalResource).toInt().coerceIn(0, 1000)
            mapObj.maxGarrisonTroops > 0 -> ((mapObj.garrisonTroops * 1000L) / mapObj.maxGarrisonTroops).toInt().coerceIn(0, 1000)
            mapObj.maxWallHp > 0 -> ((mapObj.wallHp * 1000L) / mapObj.maxWallHp).toInt().coerceIn(0, 1000)
            else -> 1000
        }
        // 2. 组装静态地图实体轻量展示协议
        return SlgMapObjBrief.newBuilder()
            .setObjId(mapObj._id)
            .setObjType(SlgMapObjType.forNumber(mapObj.objType) ?: SlgMapObjType.SlgMapObjUnknown)
            .setConfigId(mapObj.configId)
            .setX(mapObj.x)
            .setY(mapObj.y)
            .setFootprint(mapObj.footprint)
            .setLevel(mapObj.level)
            .setName(mapObj.name)
            .setOwnerPlayerId(mapObj.ownerPlayerId)
            .setOwnerName(mapObj.ownerName)
            .setGuildId(mapObj.guildId)
            .setGuildName(mapObj.guildName)
            .setHomeSectorId(mapObj.homeSectorId)
            .setShieldEndTimeMs(mapObj.shieldEndTimeMs)
            .setBurning(mapObj.burnEndTimeMs > nowMillis)
            .setCrossShadow(mapObj.crossShadow)
            .setHpRatioPermille(hpRatioPermille)
            .setBattleId(battleId)
            .build()
    }

    /*
     功能：将持久化静态实体转换为详情协议结构 SlgMapObjDetail（附带矿点产出资源与当前采集部队实时进度）。
     */
    fun toObjDetail(state: SlgRegionActorState, mapObj: DbSlgMapObj): SlgMapObjDetail {
        // 1. 读取配置元数据并构建静态实体基础详情字段
        val mapObjConfig = SlgMapConfigModule.getConfig(mapObj.configId)
        val resourceItemId = mapObjConfig?.resourceItemId ?: 0
        val baseGatherRatePerMin = mapObjConfig?.gatherRatePerMin ?: 0
        val detailBuilder = SlgMapObjDetail.newBuilder()
            .setBrief(toObjBrief(mapObj))
            .setRemainResource(mapObj.remainResource)
            .setTotalResource(mapObj.totalResource)
            .setGarrisonTroopCount(mapObj.garrisonTroops)
            .setBuildProgressPermille(mapObj.buildProgressPermille)
            .setOccupyGuildName(mapObj.guildName)
            .setPower(mapObj.power)
            .setResourceItemId(resourceItemId)
            .setBaseGatherRatePerMin(baseGatherRatePerMin)
            .setWallHp(mapObj.wallHp)
            .setMaxWallHp(mapObj.maxWallHp)
            .setBurnEndTimeMs(mapObj.burnEndTimeMs)
        // 2. 若当前有部队正在采集，实时计算采集速率、剩余时长并同步最新联盟归属
        if (mapObj.gatheringTroopId > 0L) {
            val gatheringTroop = state.troopId2EntityMap[mapObj.gatheringTroopId]
            if (gatheringTroop != null && gatheringTroop.state == SlgTroopState.SlgTroopGathering_VALUE) {
                val speedMultiplier = (10000 + gatheringTroop.attrSnapshot.gatherSpeedPct).coerceAtLeast(10000) / 10000.0
                val effectiveRatePerMin = (baseGatherRatePerMin.coerceAtLeast(1).toDouble() * speedMultiplier).toInt().coerceAtLeast(1)
                val gatheredAmount = gatheringTroop.carriedItems.values.sum()
                val remainingLoadCap = (gatheringTroop.loadCap - gatheredAmount).coerceAtLeast(0L)
                val remainingGatherTarget = minOf(remainingLoadCap, mapObj.remainResource.coerceAtLeast(0L))
                val remainingSeconds = if (remainingGatherTarget <= 0L) {
                    0
                } else {
                    ceil(remainingGatherTarget.toDouble() / (effectiveRatePerMin.toDouble() / 60.0)).toInt().coerceAtLeast(1)
                }
                val liveCity = slgWorldService.findCityByPlayerId(gatheringTroop.ownerPlayerId)
                val liveGuildId = liveCity?.guildId ?: gatheringTroop.guildId
                val liveGuildName = liveCity?.guildName ?: gatheringTroop.guildName
                val briefWithGatherGuild = detailBuilder.brief.toBuilder()
                    .setGuildId(liveGuildId)
                    .setGuildName(liveGuildName)
                    .build()
                detailBuilder.setBrief(briefWithGatherGuild)
                    .setOccupyGuildName(liveGuildName)
                    .setGatheringTroopId(gatheringTroop._id)
                    .setGatheringPlayerId(gatheringTroop.ownerPlayerId)
                    .setGatheringPlayerName(gatheringTroop.ownerName)
                    .setGatheringTroopCount(gatheringTroop.unitId2CountMap.values.sum())
                    .setGatheredAmount(gatheredAmount)
                    .setGatherLoadCap(gatheringTroop.loadCap)
                    .setGatherSpeedPerMin(effectiveRatePerMin)
                    .setGatherRemainSec(remainingSeconds)
            }
        }
        return detailBuilder.build()
    }

    /*
     功能：将持久化部队文档转换为客户端展示用 SlgTroopBrief（附带负重、已采资源与采集速率）。
     */
    fun toTroopBrief(troop: DbSlgTroop, state: SlgRegionActorState? = null): SlgTroopBrief {
        // 1. 解析部队携带资源、目标矿点配置与实时采集速率
        val carriedEntry = troop.carriedItems.entries.firstOrNull { it.value > 0L }
        val carriedAmount = troop.carriedItems.values.sum()
        val targetMapObj = if (troop.targetObjId > 0L && state != null) {
            state.objId2EntityMap[troop.targetObjId]
        } else {
            null
        }
        val targetMapConfig = targetMapObj?.let { SlgMapConfigModule.getConfig(it.configId) }
        val carriedResourceItemId = carriedEntry?.key ?: (targetMapConfig?.resourceItemId ?: 0)
        val gatherRatePerMin = if (troop.state == SlgTroopState.SlgTroopGathering_VALUE) {
            val baseRate = (targetMapConfig?.gatherRatePerMin ?: 300).toDouble()
            val speedMultiplier = (10000 + troop.attrSnapshot.gatherSpeedPct).coerceAtLeast(10000) / 10000.0
            (baseRate * speedMultiplier).toInt().coerceAtLeast(1)
        } else {
            0
        }
        // 2. 结合实时主城联盟归属组装部队展示协议与路径航点
        val liveGuildId = slgWorldService.findCityByPlayerId(troop.ownerPlayerId)?.guildId ?: troop.guildId
        val briefBuilder = SlgTroopBrief.newBuilder()
            .setTroopId(troop._id)
            .setOwnerPlayerId(troop.ownerPlayerId)
            .setOwnerName(troop.ownerName)
            .setGuildId(liveGuildId)
            .setHomeSectorId(troop.homeSectorId)
            .setMarchType(SlgMarchType.forNumber(troop.marchType) ?: SlgMarchType.SlgMarchMoveAndCamp)
            .setState(SlgTroopState.forNumber(troop.state) ?: SlgTroopState.SlgTroopMarching)
            .setPrimaryUnitClass(troop.primaryUnitClass)
            .setLeadHeroId(troop.leadHeroId)
            .addAllHeroIds(troop.heroSnapshots.map { it.heroId })
            .setCurX(troop.curX100)
            .setCurY(troop.curY100)
            .setTargetX(troop.targetX)
            .setTargetY(troop.targetY)
            .setCurrentTroops(troop.unitId2CountMap.values.sum())
            .setMaxTroops(troop.initTotalTroops)
            .setAttackRangeX100(troop.attackRangeX100)
            .setBattleId(troop.battleId)
            .setRallyId(troop.rallyId)
            .setDepartTimeMs(troop.departTimeMs)
            .setArriveTimeMs(troop.arriveTimeMs)
            .setCarriedResourceItemId(carriedResourceItemId)
            .setCarriedAmount(carriedAmount)
            .setLoadCap(troop.loadCap)
            .setGatherRatePerMin(gatherRatePerMin)
            .setTargetObjId(troop.targetObjId)
        for (waypoint in troop.waypoints) {
            briefBuilder.addWaypoints(SlgTilePos.newBuilder().setX(waypoint.x).setY(waypoint.y).build())
        }
        return briefBuilder.build()
    }

    /*
     功能：将穿格行军线覆盖模型转换为 SlgMarchLine 协议。
     */
    fun toMarchLine(overlay: SlgLineOverlay): SlgMarchLine {
        // 1. 填充行军线归属、样式与起止时间等基础信息
        val marchLineBuilder = SlgMarchLine.newBuilder()
            .setTroopId(overlay.troopId)
            .setOwnerPlayerId(overlay.ownerPlayerId)
            .setGuildId(overlay.guildId)
            .setMarchType(SlgMarchType.forNumber(overlay.marchType) ?: SlgMarchType.SlgMarchMoveAndCamp)
            .setLineStyle(overlay.lineStyle)
            .setDepartTimeMs(overlay.departTimeMs)
            .setArriveTimeMs(overlay.arriveTimeMs)
        // 2. 顺序追加全部折线路径航点坐标
        for (waypoint in overlay.waypoints) {
            marchLineBuilder.addWaypoints(SlgTilePos.newBuilder().setX(waypoint.x).setY(waypoint.y).build())
        }
        return marchLineBuilder.build()
    }

    /*
     功能：构造部队对应的穿格行军线对象（6 种视觉语义色线）。
     */
    fun buildLineOverlay(troop: DbSlgTroop): SlgLineOverlay {
        // 1. 按行军业务类型映射客户端视觉线型编码
        val lineStyle = when (troop.marchType) {
            SlgMarchType.SlgMarchScout_VALUE -> 5
            SlgMarchType.SlgMarchAllianceTrade_VALUE -> 4
            SlgMarchType.SlgMarchRallyStart_VALUE, SlgMarchType.SlgMarchRallyJoin_VALUE -> 3
            SlgMarchType.SlgMarchAttackCity_VALUE,
            SlgMarchType.SlgMarchAttackTroop_VALUE,
            SlgMarchType.SlgMarchRallyIntercept_VALUE,
            SlgMarchType.SlgMarchMonsterSiege_VALUE -> 6
            else -> 1
        }
        // 2. 构建穿格行军线覆盖模型
        return SlgLineOverlay(
            troopId = troop._id,
            ownerPlayerId = troop.ownerPlayerId,
            guildId = troop.guildId,
            marchType = troop.marchType,
            lineStyle = lineStyle,
            departTimeMs = troop.departTimeMs,
            arriveTimeMs = troop.arriveTimeMs,
            waypoints = troop.waypoints,
        )
    }

    /*
     功能：订阅或更新玩家在当前 Region 内的视口（含 +10 格滞后缓冲），返回本区块初始全量快照。
     */
    fun subscribeViewport(
        state: SlgRegionActorState,
        slgSubscribeViewportAsk: SlgSubscribeViewportAsk,
    ): SlgViewportSnapshotPush {
        // 1. 叠加 +10 格滞后缓冲并计算视口覆盖的 AOI 桶集合
        val aoiGrid = state.aoiGrid
        val padding = 10
        val newCells = aoiGrid.resolveCoveredCellIndices(
            minX = slgSubscribeViewportAsk.minX - padding,
            minY = slgSubscribeViewportAsk.minY - padding,
            maxX = slgSubscribeViewportAsk.maxX + padding,
            maxY = slgSubscribeViewportAsk.maxY + padding,
        )
        // 2. 差量更新玩家在各 AOI 桶中的观察者订阅与 GameNode 路由映射
        val oldCells = aoiGrid.playerId2CellIndexSetMap[slgSubscribeViewportAsk.playerId] ?: emptySet()
        for (removedCellIndex in oldCells - newCells) {
            aoiGrid.getCell(removedCellIndex).watcherPlayerIds.remove(slgSubscribeViewportAsk.playerId)
        }
        for (addedCellIndex in newCells - oldCells) {
            aoiGrid.getCell(addedCellIndex).watcherPlayerIds.add(slgSubscribeViewportAsk.playerId)
        }
        if (newCells.isEmpty()) {
            aoiGrid.playerId2CellIndexSetMap.remove(slgSubscribeViewportAsk.playerId)
            aoiGrid.playerId2GameNodeIdMap.remove(slgSubscribeViewportAsk.playerId)
        } else {
            aoiGrid.playerId2CellIndexSetMap[slgSubscribeViewportAsk.playerId] = newCells.toMutableSet()
            aoiGrid.playerId2GameNodeIdMap[slgSubscribeViewportAsk.playerId] = slgSubscribeViewportAsk.gameNodeId
        }

        // 3. 去重聚合覆盖桶内的静态实体、部队与穿格行军线，返回视口全量快照
        val snapshotBuilder = SlgViewportSnapshotPush.newBuilder()
            .setMapId(state.mapId)
            .setMapSize(SlgConfigModule.mapSize)
            .setServerTimeMs(GameClock.nowMillis())

        val seenObjIds = HashSet<Long>()
        val seenTroopIds = HashSet<Long>()
        val seenLineIds = HashSet<Long>()
        for (cellIndex in newCells) {
            val cell = aoiGrid.getCell(cellIndex)
            for (objId in cell.objectIds) {
                if (seenObjIds.add(objId)) {
                    val mapObj = state.objId2EntityMap[objId]
                    if (mapObj != null) {
                        snapshotBuilder.addObjs(toObjBrief(mapObj))
                    }
                }
            }
            for (troopId in cell.troopIds) {
                if (seenTroopIds.add(troopId)) {
                    val troop = state.troopId2EntityMap[troopId]
                    if (troop != null) {
                        snapshotBuilder.addTroops(toTroopBrief(troop, state))
                    }
                }
            }
            for (lineTroopId in cell.passingLineIds) {
                if (seenLineIds.add(lineTroopId)) {
                    val overlay = aoiGrid.troopId2LineOverlayMap[lineTroopId]
                    if (overlay != null) {
                        snapshotBuilder.addLines(toMarchLine(overlay))
                    }
                }
            }
        }
        return snapshotBuilder.build()
    }

    /*
     功能：注销指定玩家在当前 Region 的全部视口桶订阅。
     */
    fun unsubscribeViewport(state: SlgRegionActorState, playerId: Long) {
        val aoiGrid = state.aoiGrid
        val cells = aoiGrid.playerId2CellIndexSetMap.remove(playerId) ?: return
        aoiGrid.playerId2GameNodeIdMap.remove(playerId)
        for (cellIndex in cells) {
            aoiGrid.getCell(cellIndex).watcherPlayerIds.remove(playerId)
        }
    }

    /*
     功能：同步穿格行军线登记或注销，并向受影响的视野观察者广播 enterLines / leaveLineIds。
     */
    fun handleLineSegmentSync(state: SlgRegionActorState, slgLineSegmentSyncAsk: SlgLineSegmentSyncAsk) {
        // 1. 移除模式下从 AOI 桶注销穿格行军线并通知原观察者 leaveLineIds
        val aoiGrid = state.aoiGrid
        if (slgLineSegmentSyncAsk.remove) {
            val watchers = aoiGrid.removePassingLine(slgLineSegmentSyncAsk.troopId)
            if (watchers.isNotEmpty()) {
                val deltaPush = SlgMapDeltaPush.newBuilder()
                    .setMapId(state.mapId)
                    .addLeaveLineIds(slgLineSegmentSyncAsk.troopId)
                    .setServerTimeMs(GameClock.nowMillis())
                    .build()
                batchPushToWatchers(state, watchers, MsgId.MsgSlgMapDeltaPush, deltaPush.toByteArray())
            }
            return
        }
        // 2. 更新模式下反序列化线型覆盖模型并刷新覆盖桶映射
        val overlay = runCatching {
            json.decodeFromString(SlgLineOverlay.serializer(), slgLineSegmentSyncAsk.lineJson)
        }.getOrNull() ?: return
        val (enterWatchers, leaveWatchers) = aoiGrid.upsertPassingLine(overlay)
        // 3. 分别向新进入与已离开视野的观察者批量推送行军线增量
        if (enterWatchers.isNotEmpty()) {
            val deltaPush = SlgMapDeltaPush.newBuilder()
                .setMapId(state.mapId)
                .addEnterLines(toMarchLine(overlay))
                .setServerTimeMs(GameClock.nowMillis())
                .build()
            batchPushToWatchers(state, enterWatchers, MsgId.MsgSlgMapDeltaPush, deltaPush.toByteArray())
        }
        if (leaveWatchers.isNotEmpty()) {
            val deltaPush = SlgMapDeltaPush.newBuilder()
                .setMapId(state.mapId)
                .addLeaveLineIds(overlay.troopId)
                .setServerTimeMs(GameClock.nowMillis())
                .build()
            batchPushToWatchers(state, leaveWatchers, MsgId.MsgSlgMapDeltaPush, deltaPush.toByteArray())
        }
    }

    /*
     功能：广播静态实体新增或状态变更给所在 AOI 桶观察者。
     */
    fun broadcastObjUpdate(state: SlgRegionActorState, mapObj: DbSlgMapObj, battleId: Long = 0L) {
        val watchers = state.aoiGrid.watchersOfWorldPos(mapObj.x, mapObj.y)
        if (watchers.isEmpty()) {
            return
        }
        val deltaPush = SlgMapDeltaPush.newBuilder()
            .setMapId(state.mapId)
            .addEnterObjs(toObjBrief(mapObj, battleId))
            .setServerTimeMs(GameClock.nowMillis())
            .build()
        batchPushToWatchers(state, watchers, MsgId.MsgSlgMapDeltaPush, deltaPush.toByteArray())
    }

    /*
     功能：广播静态实体移除给所在 AOI 桶观察者。
     */
    fun broadcastObjRemoved(state: SlgRegionActorState, objId: Long, worldX: Int, worldY: Int) {
        val watchers = state.aoiGrid.watchersOfWorldPos(worldX, worldY)
        if (watchers.isEmpty()) {
            return
        }
        val deltaPush = SlgMapDeltaPush.newBuilder()
            .setMapId(state.mapId)
            .addLeaveObjIds(objId)
            .setServerTimeMs(GameClock.nowMillis())
            .build()
        batchPushToWatchers(state, watchers, MsgId.MsgSlgMapDeltaPush, deltaPush.toByteArray())
    }

    /*
     功能：广播部队进入或移动位置更新给相关 AOI 桶观察者。
     */
    fun broadcastTroopUpdate(state: SlgRegionActorState, troop: DbSlgTroop, oldCellIndex: Int, newCellIndex: Int) {
        // 1. 分别获取部队新旧 AOI 桶的观察者集合
        val aoiGrid = state.aoiGrid
        val newWatchers = aoiGrid.getCell(newCellIndex).watcherPlayerIds.toSet()
        val oldWatchers = if (oldCellIndex >= 0 && oldCellIndex != newCellIndex) {
            aoiGrid.getCell(oldCellIndex).watcherPlayerIds.toSet()
        } else {
            emptySet()
        }
        // 2. 向新桶观察者推送部队进入/状态更新
        if (newWatchers.isNotEmpty()) {
            val deltaPush = SlgMapDeltaPush.newBuilder()
                .setMapId(state.mapId)
                .addEnterTroops(toTroopBrief(troop, state))
                .setServerTimeMs(GameClock.nowMillis())
                .build()
            batchPushToWatchers(state, newWatchers, MsgId.MsgSlgMapDeltaPush, deltaPush.toByteArray())
        }
        // 3. 向离开视野的旧桶差集观察者推送部队移除
        val leftWatchers = oldWatchers - newWatchers
        if (leftWatchers.isNotEmpty()) {
            val deltaPush = SlgMapDeltaPush.newBuilder()
                .setMapId(state.mapId)
                .addLeaveTroopIds(troop._id)
                .setServerTimeMs(GameClock.nowMillis())
                .build()
            batchPushToWatchers(state, leftWatchers, MsgId.MsgSlgMapDeltaPush, deltaPush.toByteArray())
        }
    }

    /*
     功能：广播部队离开视野或消失给所在 AOI 桶观察者。
     */
    fun broadcastTroopRemoved(state: SlgRegionActorState, troopId: Long, worldX: Int, worldY: Int) {
        val watchers = state.aoiGrid.watchersOfWorldPos(worldX, worldY)
        if (watchers.isEmpty()) {
            return
        }
        val deltaPush = SlgMapDeltaPush.newBuilder()
            .setMapId(state.mapId)
            .addLeaveTroopIds(troopId)
            .setServerTimeMs(GameClock.nowMillis())
            .build()
        batchPushToWatchers(state, watchers, MsgId.MsgSlgMapDeltaPush, deltaPush.toByteArray())
    }

    /*
     功能：将 SlgBattleActor 推送的 1Hz 战斗帧广播给战场周边 AOI 观察者。
     */
    fun broadcastBattleFrame(state: SlgRegionActorState, centerX: Int, centerY: Int, frameBytes: ByteArray) {
        // 1. 校验帧载荷并解析战场中心周边 ±20 格覆盖的 AOI 桶
        if (frameBytes.isEmpty()) {
            return
        }
        val cells = state.aoiGrid.resolveCoveredCellIndices(
            minX = centerX - 20,
            minY = centerY - 20,
            maxX = centerX + 20,
            maxY = centerY + 20,
        )
        // 2. 收集观察者并批量推送战斗帧协议
        val watchers = state.aoiGrid.collectWatchers(cells)
        if (watchers.isEmpty()) {
            return
        }
        batchPushToWatchers(state, watchers, MsgId.MsgSlgBattleFramePush, frameBytes)
    }

    /*
     功能：向受袭防守方推送红光告警（攻城/抢矿/兽潮）。
     */
    fun pushAttackWarn(
        mapId: Int,
        defenderPlayerId: Long,
        defenderGameNodeId: Int,
        attackerTroop: DbSlgTroop,
        active: Boolean,
    ) {
        // 1. 校验防守方玩家与目标 Game 节点路由有效性
        if (defenderPlayerId <= 0L || defenderGameNodeId <= 0) {
            return
        }
        // 2. 构造受袭红光告警协议并异步推送至防守方所在 Game 节点
        val attackWarnPush = SlgAttackWarnPush.newBuilder()
            .setMapId(mapId)
            .setAttackerTroopId(attackerTroop._id)
            .setAttackerName(attackerTroop.ownerName)
            .setMarchType(attackerTroop.marchType)
            .setTargetX(attackerTroop.targetX)
            .setTargetY(attackerTroop.targetY)
            .setArriveTimeMs(attackerTroop.arriveTimeMs)
            .setActive(active)
            .build()
        Cluster.postGame(NodeId(defenderGameNodeId)) { gameStub ->
            gameStub.pushToPlayer(
                GamePushPlayerAsk.newBuilder()
                    .setPlayerId(defenderPlayerId)
                    .setMsgId(MsgId.MsgSlgAttackWarnPush)
                    .setBody(ByteString.copyFrom(attackWarnPush.toByteArray()))
                    .build(),
            )
        }
    }

    /*
     功能：按 gameNodeId 聚合观察者列表并批量 RPC 下发客户端推送消息，大幅减少跨进程包量。
     */
    fun batchPushToWatchers(
        state: SlgRegionActorState,
        watchers: Set<Long>,
        msgId: MsgId,
        bodyBytes: ByteArray,
    ) {
        // 1. 空观察者集合直接跳过
        if (watchers.isEmpty()) {
            return
        }
        // 2. 按观察者所属 gameNodeId 分组聚合目标玩家列表
        val gameNode2PlayersMap = LinkedHashMap<Int, MutableList<Long>>()
        for (playerId in watchers) {
            val gameNodeId = state.aoiGrid.playerId2GameNodeIdMap[playerId] ?: continue
            gameNode2PlayersMap.computeIfAbsent(gameNodeId) { ArrayList() }.add(playerId)
        }
        // 3. 逐个 Game 节点通过批量推送 RPC 下发协议负载
        val bodyByteString = ByteString.copyFrom(bodyBytes)
        for ((gameNodeId, playerIds) in gameNode2PlayersMap) {
            Cluster.postGame(NodeId(gameNodeId)) { gameStub ->
                gameStub.batchPushClientMsg(
                    GameBatchPushAsk.newBuilder()
                        .addAllPlayerIds(playerIds)
                        .setMsgId(msgId)
                        .setBody(bodyByteString)
                        .build(),
                )
            }
        }
    }
}
