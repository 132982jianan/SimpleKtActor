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
    fun toObjBrief(obj: DbSlgMapObj, battleId: Long = 0L): SlgMapObjBrief {
        // 1. 按实体资源/驻军/城墙优先级换算当前血量千分比
        val now = GameClock.nowMillis()
        val hpRatio = when {
            obj.totalResource > 0L -> ((obj.remainResource * 1000L) / obj.totalResource).toInt().coerceIn(0, 1000)
            obj.maxGarrisonTroops > 0 -> ((obj.garrisonTroops * 1000L) / obj.maxGarrisonTroops).toInt().coerceIn(0, 1000)
            obj.maxWallHp > 0 -> ((obj.wallHp * 1000L) / obj.maxWallHp).toInt().coerceIn(0, 1000)
            else -> 1000
        }
        // 2. 组装静态地图实体轻量展示协议
        return SlgMapObjBrief.newBuilder()
            .setObjId(obj._id)
            .setObjType(SlgMapObjType.forNumber(obj.objType) ?: SlgMapObjType.SlgMapObjUnknown)
            .setConfigId(obj.configId)
            .setX(obj.x)
            .setY(obj.y)
            .setFootprint(obj.footprint)
            .setLevel(obj.level)
            .setName(obj.name)
            .setOwnerPlayerId(obj.ownerPlayerId)
            .setOwnerName(obj.ownerName)
            .setGuildId(obj.guildId)
            .setGuildName(obj.guildName)
            .setHomeSectorId(obj.homeSectorId)
            .setShieldEndTimeMs(obj.shieldEndTimeMs)
            .setBurning(obj.burnEndTimeMs > now)
            .setCrossShadow(obj.crossShadow)
            .setHpRatioPermille(hpRatio)
            .setBattleId(battleId)
            .build()
    }

    /*
     功能：将持久化静态实体转换为详情协议结构 SlgMapObjDetail（附带矿点产出资源与当前采集部队实时进度）。
     */
    fun toObjDetail(state: SlgRegionActorState, obj: DbSlgMapObj): SlgMapObjDetail {
        // 1. 读取配置元数据并构建静态实体基础详情字段
        val mapObjConfig = SlgMapConfigModule.getConfig(obj.configId)
        val resourceItemId = mapObjConfig?.resourceItemId ?: 0
        val baseGatherRatePerMin = mapObjConfig?.gatherRatePerMin ?: 0
        val builder = SlgMapObjDetail.newBuilder()
            .setBrief(toObjBrief(obj))
            .setRemainResource(obj.remainResource)
            .setTotalResource(obj.totalResource)
            .setGarrisonTroopCount(obj.garrisonTroops)
            .setBuildProgressPermille(obj.buildProgressPermille)
            .setOccupyGuildName(obj.guildName)
            .setPower(obj.power)
            .setResourceItemId(resourceItemId)
            .setBaseGatherRatePerMin(baseGatherRatePerMin)
            .setWallHp(obj.wallHp)
            .setMaxWallHp(obj.maxWallHp)
            .setBurnEndTimeMs(obj.burnEndTimeMs)
        // 2. 若当前有部队正在采集，实时计算采集速率、剩余时长并同步最新联盟归属
        if (obj.gatheringTroopId > 0L) {
            val gatheringTroop = state.troopId2EntityMap[obj.gatheringTroopId]
            if (gatheringTroop != null && gatheringTroop.state == SlgTroopState.SlgTroopGathering_VALUE) {
                val speedMult = (10000 + gatheringTroop.attrSnapshot.gatherSpeedPct).coerceAtLeast(10000) / 10000.0
                val effectiveRatePerMin = (baseGatherRatePerMin.coerceAtLeast(1).toDouble() * speedMult).toInt().coerceAtLeast(1)
                val gatheredAmount = gatheringTroop.carriedItems.values.sum()
                val remainLoadCap = (gatheringTroop.loadCap - gatheredAmount).coerceAtLeast(0L)
                val remainGatherTarget = minOf(remainLoadCap, obj.remainResource.coerceAtLeast(0L))
                val remainSeconds = if (remainGatherTarget <= 0L) {
                    0
                } else {
                    ceil(remainGatherTarget.toDouble() / (effectiveRatePerMin.toDouble() / 60.0)).toInt().coerceAtLeast(1)
                }
                val liveCity = slgWorldService.findCityByPlayerId(gatheringTroop.ownerPlayerId)
                val liveGuildId = liveCity?.guildId ?: gatheringTroop.guildId
                val liveGuildName = liveCity?.guildName ?: gatheringTroop.guildName
                val briefWithGatherGuild = builder.brief.toBuilder()
                    .setGuildId(liveGuildId)
                    .setGuildName(liveGuildName)
                    .build()
                builder.setBrief(briefWithGatherGuild)
                    .setOccupyGuildName(liveGuildName)
                    .setGatheringTroopId(gatheringTroop._id)
                    .setGatheringPlayerId(gatheringTroop.ownerPlayerId)
                    .setGatheringPlayerName(gatheringTroop.ownerName)
                    .setGatheringTroopCount(gatheringTroop.unitId2CountMap.values.sum())
                    .setGatheredAmount(gatheredAmount)
                    .setGatherLoadCap(gatheringTroop.loadCap)
                    .setGatherSpeedPerMin(effectiveRatePerMin)
                    .setGatherRemainSec(remainSeconds)
            }
        }
        return builder.build()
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
            val speedMult = (10000 + troop.attrSnapshot.gatherSpeedPct).coerceAtLeast(10000) / 10000.0
            (baseRate * speedMult).toInt().coerceAtLeast(1)
        } else {
            0
        }
        // 2. 结合实时主城联盟归属组装部队展示协议与路径航点
        val liveGuildId = slgWorldService.findCityByPlayerId(troop.ownerPlayerId)?.guildId ?: troop.guildId
        val builder = SlgTroopBrief.newBuilder()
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
        for (wp in troop.waypoints) {
            builder.addWaypoints(SlgTilePos.newBuilder().setX(wp.x).setY(wp.y).build())
        }
        return builder.build()
    }

    /*
     功能：将穿格行军线覆盖模型转换为 SlgMarchLine 协议。
     */
    fun toMarchLine(overlay: SlgLineOverlay): SlgMarchLine {
        // 1. 填充行军线归属、样式与起止时间等基础信息
        val builder = SlgMarchLine.newBuilder()
            .setTroopId(overlay.troopId)
            .setOwnerPlayerId(overlay.ownerPlayerId)
            .setGuildId(overlay.guildId)
            .setMarchType(SlgMarchType.forNumber(overlay.marchType) ?: SlgMarchType.SlgMarchMoveAndCamp)
            .setLineStyle(overlay.lineStyle)
            .setDepartTimeMs(overlay.departTimeMs)
            .setArriveTimeMs(overlay.arriveTimeMs)
        // 2. 顺序追加全部折线路径航点坐标
        for (wp in overlay.waypoints) {
            builder.addWaypoints(SlgTilePos.newBuilder().setX(wp.x).setY(wp.y).build())
        }
        return builder.build()
    }

    /*
     功能：构造部队对应的穿格行军线对象（6 种视觉语义色线）。
     */
    fun buildLineOverlay(troop: DbSlgTroop): SlgLineOverlay {
        // 1. 按行军业务类型映射客户端视觉线型编码
        val style = when (troop.marchType) {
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
            lineStyle = style,
            departTimeMs = troop.departTimeMs,
            arriveTimeMs = troop.arriveTimeMs,
            waypoints = troop.waypoints,
        )
    }

    /*
     功能：订阅或更新玩家在当前 Region 内的视口（含 +10 格滞后缓冲），返回本区块初始全量快照。
     */
    fun subscribeViewport(state: SlgRegionActorState, ask: SlgSubscribeViewportAsk): SlgViewportSnapshotPush {
        // 1. 叠加 +10 格滞后缓冲并计算视口覆盖的 AOI 桶集合
        val grid = state.aoiGrid
        val pad = 10
        val newCells = grid.resolveCoveredCellIndices(
            minX = ask.minX - pad,
            minY = ask.minY - pad,
            maxX = ask.maxX + pad,
            maxY = ask.maxY + pad,
        )
        // 2. 差量更新玩家在各 AOI 桶中的观察者订阅与 GameNode 路由映射
        val oldCells = grid.playerId2CellIndexSetMap[ask.playerId] ?: emptySet()
        for (removedIdx in oldCells - newCells) {
            grid.getCell(removedIdx).watcherPlayerIds.remove(ask.playerId)
        }
        for (addedIdx in newCells - oldCells) {
            grid.getCell(addedIdx).watcherPlayerIds.add(ask.playerId)
        }
        if (newCells.isEmpty()) {
            grid.playerId2CellIndexSetMap.remove(ask.playerId)
            grid.playerId2GameNodeIdMap.remove(ask.playerId)
        } else {
            grid.playerId2CellIndexSetMap[ask.playerId] = newCells.toMutableSet()
            grid.playerId2GameNodeIdMap[ask.playerId] = ask.gameNodeId
        }

        // 3. 去重聚合覆盖桶内的静态实体、部队与穿格行军线，返回视口全量快照
        val snapshot = SlgViewportSnapshotPush.newBuilder()
            .setMapId(state.mapId)
            .setMapSize(SlgConfigModule.mapSize)
            .setServerTimeMs(GameClock.nowMillis())

        val seenObjIds = HashSet<Long>()
        val seenTroopIds = HashSet<Long>()
        val seenLineIds = HashSet<Long>()
        for (cellIdx in newCells) {
            val cell = grid.getCell(cellIdx)
            for (objId in cell.objectIds) {
                if (seenObjIds.add(objId)) {
                    val obj = state.objId2EntityMap[objId]
                    if (obj != null) {
                        snapshot.addObjs(toObjBrief(obj))
                    }
                }
            }
            for (troopId in cell.troopIds) {
                if (seenTroopIds.add(troopId)) {
                    val troop = state.troopId2EntityMap[troopId]
                    if (troop != null) {
                        snapshot.addTroops(toTroopBrief(troop, state))
                    }
                }
            }
            for (lineTroopId in cell.passingLineIds) {
                if (seenLineIds.add(lineTroopId)) {
                    val overlay = grid.troopId2LineOverlayMap[lineTroopId]
                    if (overlay != null) {
                        snapshot.addLines(toMarchLine(overlay))
                    }
                }
            }
        }
        return snapshot.build()
    }

    /*
     功能：注销指定玩家在当前 Region 的全部视口桶订阅。
     */
    fun unsubscribeViewport(state: SlgRegionActorState, playerId: Long) {
        val grid = state.aoiGrid
        val cells = grid.playerId2CellIndexSetMap.remove(playerId) ?: return
        grid.playerId2GameNodeIdMap.remove(playerId)
        for (cellIdx in cells) {
            grid.getCell(cellIdx).watcherPlayerIds.remove(playerId)
        }
    }

    /*
     功能：同步穿格行军线登记或注销，并向受影响的视野观察者广播 enterLines / leaveLineIds。
     */
    fun handleLineSegmentSync(state: SlgRegionActorState, ask: SlgLineSegmentSyncAsk) {
        // 1. 移除模式下从 AOI 桶注销穿格行军线并通知原观察者 leaveLineIds
        val grid = state.aoiGrid
        if (ask.remove) {
            val watchers = grid.removePassingLine(ask.troopId)
            if (watchers.isNotEmpty()) {
                val delta = SlgMapDeltaPush.newBuilder()
                    .setMapId(state.mapId)
                    .addLeaveLineIds(ask.troopId)
                    .setServerTimeMs(GameClock.nowMillis())
                    .build()
                batchPushToWatchers(state, watchers, MsgId.MsgSlgMapDeltaPush, delta.toByteArray())
            }
            return
        }
        // 2. 更新模式下反序列化线型覆盖模型并刷新覆盖桶映射
        val overlay = runCatching { json.decodeFromString(SlgLineOverlay.serializer(), ask.lineJson) }.getOrNull() ?: return
        val (enterWatchers, leaveWatchers) = grid.upsertPassingLine(overlay)
        // 3. 分别向新进入与已离开视野的观察者批量推送行军线增量
        if (enterWatchers.isNotEmpty()) {
            val delta = SlgMapDeltaPush.newBuilder()
                .setMapId(state.mapId)
                .addEnterLines(toMarchLine(overlay))
                .setServerTimeMs(GameClock.nowMillis())
                .build()
            batchPushToWatchers(state, enterWatchers, MsgId.MsgSlgMapDeltaPush, delta.toByteArray())
        }
        if (leaveWatchers.isNotEmpty()) {
            val delta = SlgMapDeltaPush.newBuilder()
                .setMapId(state.mapId)
                .addLeaveLineIds(overlay.troopId)
                .setServerTimeMs(GameClock.nowMillis())
                .build()
            batchPushToWatchers(state, leaveWatchers, MsgId.MsgSlgMapDeltaPush, delta.toByteArray())
        }
    }

    /*
     功能：广播静态实体新增或状态变更给所在 AOI 桶观察者。
     */
    fun broadcastObjUpdate(state: SlgRegionActorState, obj: DbSlgMapObj, battleId: Long = 0L) {
        val watchers = state.aoiGrid.watchersOfWorldPos(obj.x, obj.y)
        if (watchers.isEmpty()) {
            return
        }
        val delta = SlgMapDeltaPush.newBuilder()
            .setMapId(state.mapId)
            .addEnterObjs(toObjBrief(obj, battleId))
            .setServerTimeMs(GameClock.nowMillis())
            .build()
        batchPushToWatchers(state, watchers, MsgId.MsgSlgMapDeltaPush, delta.toByteArray())
    }

    /*
     功能：广播静态实体移除给所在 AOI 桶观察者。
     */
    fun broadcastObjRemoved(state: SlgRegionActorState, objId: Long, worldX: Int, worldY: Int) {
        val watchers = state.aoiGrid.watchersOfWorldPos(worldX, worldY)
        if (watchers.isEmpty()) {
            return
        }
        val delta = SlgMapDeltaPush.newBuilder()
            .setMapId(state.mapId)
            .addLeaveObjIds(objId)
            .setServerTimeMs(GameClock.nowMillis())
            .build()
        batchPushToWatchers(state, watchers, MsgId.MsgSlgMapDeltaPush, delta.toByteArray())
    }

    /*
     功能：广播部队进入或移动位置更新给相关 AOI 桶观察者。
     */
    fun broadcastTroopUpdate(state: SlgRegionActorState, troop: DbSlgTroop, oldCellIdx: Int, newCellIdx: Int) {
        // 1. 分别获取部队新旧 AOI 桶的观察者集合
        val grid = state.aoiGrid
        val newWatchers = grid.getCell(newCellIdx).watcherPlayerIds.toSet()
        val oldWatchers = if (oldCellIdx >= 0 && oldCellIdx != newCellIdx) {
            grid.getCell(oldCellIdx).watcherPlayerIds.toSet()
        } else {
            emptySet()
        }
        // 2. 向新桶观察者推送部队进入/状态更新
        if (newWatchers.isNotEmpty()) {
            val delta = SlgMapDeltaPush.newBuilder()
                .setMapId(state.mapId)
                .addEnterTroops(toTroopBrief(troop, state))
                .setServerTimeMs(GameClock.nowMillis())
                .build()
            batchPushToWatchers(state, newWatchers, MsgId.MsgSlgMapDeltaPush, delta.toByteArray())
        }
        // 3. 向离开视野的旧桶差集观察者推送部队移除
        val leftWatchers = oldWatchers - newWatchers
        if (leftWatchers.isNotEmpty()) {
            val delta = SlgMapDeltaPush.newBuilder()
                .setMapId(state.mapId)
                .addLeaveTroopIds(troop._id)
                .setServerTimeMs(GameClock.nowMillis())
                .build()
            batchPushToWatchers(state, leftWatchers, MsgId.MsgSlgMapDeltaPush, delta.toByteArray())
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
        val delta = SlgMapDeltaPush.newBuilder()
            .setMapId(state.mapId)
            .addLeaveTroopIds(troopId)
            .setServerTimeMs(GameClock.nowMillis())
            .build()
        batchPushToWatchers(state, watchers, MsgId.MsgSlgMapDeltaPush, delta.toByteArray())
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
        val warn = SlgAttackWarnPush.newBuilder()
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
                    .setBody(ByteString.copyFrom(warn.toByteArray()))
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
        for (pid in watchers) {
            val gn = state.aoiGrid.playerId2GameNodeIdMap[pid] ?: continue
            gameNode2PlayersMap.computeIfAbsent(gn) { ArrayList() }.add(pid)
        }
        // 3. 逐个 Game 节点通过批量推送 RPC 下发协议负载
        val byteStr = ByteString.copyFrom(bodyBytes)
        for ((gameNodeId, pids) in gameNode2PlayersMap) {
            Cluster.postGame(NodeId(gameNodeId)) { gameStub ->
                gameStub.batchPushClientMsg(
                    GameBatchPushAsk.newBuilder()
                        .addAllPlayerIds(pids)
                        .setMsgId(msgId)
                        .setBody(byteStr)
                        .build(),
                )
            }
        }
    }
}
