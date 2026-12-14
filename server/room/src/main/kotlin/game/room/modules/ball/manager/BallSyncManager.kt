package game.room.modules.ball.manager

import com.google.protobuf.Message
import game.common.nacos.NodeId
import game.common.proto.ClientMsgProtocol
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.BallAoiSyncPush
import game.proto.BallCellDelta
import game.proto.BallEntityType
import game.proto.BallEntityView
import game.proto.BallMinimapDot
import game.proto.BallRankEntry
import game.proto.BallRankSyncPush
import game.proto.BallRoomSnapshotPush
import game.room.modules.ball.actor.BallRoomActorState
import game.room.modules.ball.model.BallCellEntity
import game.room.modules.ball.model.BallPlayerEntity
import game.room.modules.ball.model.BallStaticEntity
import game.rpc.proto.GameBatchPushAsk
import game.rpc.proto.GamePushPlayerAsk

/*
 功能：球球大作战同步管理器，负责全量快照、10Hz 动态 AOI 差量合包、1Hz Top 10 榜广播与按 Game 聚合推送（AI 零下行）。
 */
object BallSyncManager : IService {
    private val aoiGridManager: BallAoiGridManager
        get() = SingletonFactory.getInst(BallAoiGridManager::class.java)

    private val physicsManager: BallPhysicsManager
        get() = SingletonFactory.getInst(BallPhysicsManager::class.java)

    /*
     功能：计算当前全员质量排名榜单（返回排序后的全部 BallRankEntry 列表）。
     */
    fun buildSortedRankings(state: BallRoomActorState): List<BallRankEntry> {
        return state.playerId2EntityMap.values
            .map { playerEntity ->
                val mass = physicsManager.computePlayerTotalMass(state, playerEntity)
                Triple(playerEntity, mass, playerEntity.maxMass)
            }
            .sortedWith(
                compareByDescending<Triple<BallPlayerEntity, Int, Int>> { it.second }
                    .thenByDescending { it.third }
                    .thenByDescending { it.first.killCount }
                    .thenBy { it.first.playerId },
            )
            .mapIndexed { idx, (playerEntity, mass, _) ->
                BallRankEntry.newBuilder()
                    .setRank(idx + 1)
                    .setPlayerId(playerEntity.playerId)
                    .setNickname(playerEntity.nickname)
                    .setTotalMass(mass)
                    .setKillCount(playerEntity.killCount)
                    .setIsBot(playerEntity.isBot)
                    .build()
            }
    }

    /*
     功能：为刚进房或断线重连的在线真人构建并推送全量 AOI 视野快照 BallRoomSnapshotPush。
     */
    fun pushFullSnapshot(
        state: BallRoomActorState,
        playerEntity: BallPlayerEntity,
        nowMs: Long,
    ) {
        if (playerEntity.isBot || !playerEntity.online) {
            return
        }
        val visibleIds = aoiGridManager.queryPlayerVisibleEntities(state, playerEntity)
        playerEntity.lastVisibleEntityIdSet = visibleIds

        val rankings = buildSortedRankings(state)
        val myRank = rankings.indexOfFirst { it.playerId == playerEntity.playerId }.let { if (it >= 0) it + 1 else rankings.size }
        val remainSec = ((state.endPhysicalMs - nowMs).coerceAtLeast(0L) / 1000L).toInt()
        val respawnRemainMs = if (playerEntity.isDead) {
            (playerEntity.respawnAtMs - nowMs).coerceAtLeast(0L).toInt()
        } else {
            0
        }

        val builder = BallRoomSnapshotPush.newBuilder()
            .setRoomId(state.roomId)
            .setTierId(state.tierId)
            .setTierName(state.tierName)
            .setMapSize(state.mapSize)
            .setServerTimeMs(nowMs)
            .setTickSeq(state.tickSeq.toInt())
            .setRemainSec(remainSec)
            .setMyPlayerId(playerEntity.playerId)
            .setIsDead(playerEntity.isDead)
            .setRespawnRemainMs(respawnRemainMs)
            .setMyKillCount(playerEntity.killCount)
            .setMyMaxMass(playerEntity.maxMass)
            .addAllTopRanks(rankings.take(10))
            .setMyRank(myRank)
            .setTotalPlayers(state.playerId2EntityMap.size)
            .addAllVirusDots(collectVirusDots(state))

        for (entityId in visibleIds) {
            val view = buildEntityView(state, entityId, nowMs)
            if (view != null) {
                builder.addEntities(view)
            }
        }
        postToPlayer(playerEntity, builder.build())
    }

    /*
     功能：10Hz 同步拍：仅对在线真人计算 AOI 视野差量（enter / updateCells / leave / eatEvents），AI 零下行推送。
     */
    fun pushAoiDeltaToOnlineHumans(state: BallRoomActorState, nowMs: Long) {
        val remainSec = ((state.endPhysicalMs - nowMs).coerceAtLeast(0L) / 1000L).toInt()
        val eatEvents = if (state.pendingEatEvents.isNotEmpty()) {
            state.pendingEatEvents.toList()
        } else {
            emptyList()
        }
        state.pendingEatEvents.clear()

        for (playerEntity in state.playerId2EntityMap.values) {
            if (playerEntity.isBot || !playerEntity.online || playerEntity.gameNodeId == null) {
                continue
            }
            val currentVisible = aoiGridManager.queryPlayerVisibleEntities(state, playerEntity)
            val previousVisible = playerEntity.lastVisibleEntityIdSet

            val pushBuilder = BallAoiSyncPush.newBuilder()
                .setRoomId(state.roomId)
                .setServerTimeMs(nowMs)
                .setTickSeq(state.tickSeq.toInt())
                .setRemainSec(remainSec)

            // 1. enterEntities（新进入视野）与 updateCells（已在视野内的动态实体差量）
            for (entityId in currentVisible) {
                if (entityId !in previousVisible) {
                    val view = buildEntityView(state, entityId, nowMs)
                    if (view != null) {
                        pushBuilder.addEnterEntities(view)
                    }
                } else {
                    val cell = state.entityId2CellMap[entityId]
                    if (cell != null) {
                        pushBuilder.addUpdateCells(toCellDelta(cell, nowMs))
                    } else {
                        val staticEntity = state.entityId2StaticMap[entityId]
                        if (staticEntity != null && (staticEntity.isMoving(nowMs) || staticEntity.type == BallEntityType.BallEntityVirus && staticEntity.fedSporeCount > 0)) {
                            pushBuilder.addUpdateCells(
                                BallCellDelta.newBuilder()
                                    .setEntityId(staticEntity.entityId)
                                    .setX(staticEntity.x)
                                    .setY(staticEntity.y)
                                    .setVx(staticEntity.vx)
                                    .setVy(staticEntity.vy)
                                    .setRadius(staticEntity.radius)
                                    .setMass(staticEntity.mass)
                                    .setShielded(false)
                                    .build(),
                            )
                        }
                    }
                }
            }

            // 2. leaveEntityIds（离开视野或已销毁）
            for (oldId in previousVisible) {
                if (oldId !in currentVisible) {
                    pushBuilder.addLeaveEntityIds(oldId)
                }
            }

            // 3. 过滤出视野附近的吃球/撞刺视觉事件
            for (event in eatEvents) {
                if (event.eaterEntityId in currentVisible) {
                    pushBuilder.addEatEvents(event)
                }
            }

            playerEntity.lastVisibleEntityIdSet = currentVisible
            postToPlayer(playerEntity, pushBuilder.build())
        }
    }

    /*
     功能：1Hz 低频同步：向房内全部在线真人下发 Top 10 质量榜、小地图皇冠点与绿刺坐标。
     */
    fun pushRankSyncToOnlineHumans(state: BallRoomActorState, nowMs: Long) {
        val rankings = buildSortedRankings(state)
        val top10 = rankings.take(10)
        val remainSec = ((state.endPhysicalMs - nowMs).coerceAtLeast(0L) / 1000L).toInt()
        val virusDots = collectVirusDots(state)

        var leaderDot: BallMinimapDot? = null
        val leaderId = top10.firstOrNull()?.playerId
        if (leaderId != null) {
            val leaderEntity = state.playerId2EntityMap[leaderId]
            if (leaderEntity != null && !leaderEntity.isDead) {
                leaderDot = BallMinimapDot.newBuilder()
                    .setX(leaderEntity.lastCenterX)
                    .setY(leaderEntity.lastCenterY)
                    .build()
            }
        }

        val playerId2RankEntryMap = HashMap<Long, BallRankEntry>(rankings.size)
        for (entry in rankings) {
            playerId2RankEntryMap[entry.playerId] = entry
        }

        for (playerEntity in state.playerId2EntityMap.values) {
            if (playerEntity.isBot || !playerEntity.online || playerEntity.gameNodeId == null) {
                continue
            }
            val myEntry = playerId2RankEntryMap[playerEntity.playerId]
            val builder = BallRankSyncPush.newBuilder()
                .setRoomId(state.roomId)
                .setRemainSec(remainSec)
                .addAllTopRanks(top10)
                .setMyRank(myEntry?.rank ?: rankings.size)
                .setMyTotalMass(myEntry?.totalMass ?: 0)
                .setMyKillCount(playerEntity.killCount)
                .setTotalPlayers(state.playerId2EntityMap.size)
                .addAllVirusDots(virusDots)
            if (leaderDot != null) {
                builder.setLeaderDot(leaderDot)
            }
            postToPlayer(playerEntity, builder.build())
        }
    }

    /*
     功能：按 Game 节点聚合，经 GameBatchPushAsk 向房内全部在线真人广播同一消息（用于房间聊天等）。
     */
    fun broadcastToOnlineHumans(state: BallRoomActorState, message: Message) {
        val nodeId2PlayerIdsMap = LinkedHashMap<NodeId, MutableList<Long>>()
        for (playerEntity in state.playerId2EntityMap.values) {
            if (playerEntity.isBot || !playerEntity.online) {
                continue
            }
            val gameNodeId = playerEntity.gameNodeId ?: continue
            nodeId2PlayerIdsMap.getOrPut(gameNodeId) { ArrayList() }.add(playerEntity.playerId)
        }
        if (nodeId2PlayerIdsMap.isEmpty()) {
            return
        }
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        val body = message.toByteString()
        for ((gameNodeId, playerIdList) in nodeId2PlayerIdsMap) {
            Cluster.postGame(gameNodeId) { stub ->
                stub.batchPushClientMsg(
                    GameBatchPushAsk.newBuilder()
                        .addAllPlayerIds(playerIdList)
                        .setMsgId(msgId)
                        .setBody(body)
                        .build(),
                )
            }
        }
    }

    /*
     功能：向单个在线真人推送 Protobuf 下行消息。
     */
    fun postToPlayer(playerEntity: BallPlayerEntity, message: Message) {
        if (playerEntity.isBot || !playerEntity.online) {
            return
        }
        val gameNodeId = playerEntity.gameNodeId ?: return
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        val body = message.toByteString()
        Cluster.postGame(gameNodeId) { stub ->
            stub.pushToPlayer(
                GamePushPlayerAsk.newBuilder()
                    .setPlayerId(playerEntity.playerId)
                    .setMsgId(msgId)
                    .setBody(body)
                    .build(),
            )
        }
    }

    private fun buildEntityView(state: BallRoomActorState, entityId: Long, nowMs: Long): BallEntityView? {
        val cell = state.entityId2CellMap[entityId]
        if (cell != null) {
            return BallEntityView.newBuilder()
                .setEntityId(cell.entityId)
                .setType(BallEntityType.BallEntityCell)
                .setOwnerId(cell.ownerId)
                .setOwnerName(cell.ownerName)
                .setColorIndex(cell.colorIndex)
                .setX(cell.x)
                .setY(cell.y)
                .setVx(cell.vx)
                .setVy(cell.vy)
                .setRadius(cell.radius)
                .setMass(cell.mass)
                .setShielded(nowMs < cell.shieldUntilMs)
                .setIsBot(cell.isBot)
                .build()
        }
        val staticEntity = state.entityId2StaticMap[entityId] ?: return null
        return BallEntityView.newBuilder()
            .setEntityId(staticEntity.entityId)
            .setType(staticEntity.type)
            .setOwnerId(staticEntity.ownerId)
            .setColorIndex(staticEntity.colorIndex)
            .setX(staticEntity.x)
            .setY(staticEntity.y)
            .setVx(staticEntity.vx)
            .setVy(staticEntity.vy)
            .setRadius(staticEntity.radius)
            .setMass(staticEntity.mass)
            .setShielded(false)
            .setIsBot(false)
            .build()
    }

    private fun toCellDelta(cell: BallCellEntity, nowMs: Long): BallCellDelta {
        return BallCellDelta.newBuilder()
            .setEntityId(cell.entityId)
            .setX(cell.x)
            .setY(cell.y)
            .setVx(cell.vx)
            .setVy(cell.vy)
            .setRadius(cell.radius)
            .setMass(cell.mass)
            .setShielded(nowMs < cell.shieldUntilMs)
            .build()
    }

    private fun collectVirusDots(state: BallRoomActorState): List<BallMinimapDot> {
        val result = ArrayList<BallMinimapDot>()
        for (entity in state.entityId2StaticMap.values) {
            if (entity.type == BallEntityType.BallEntityVirus) {
                result.add(
                    BallMinimapDot.newBuilder()
                        .setX(entity.x)
                        .setY(entity.y)
                        .build(),
                )
            }
        }
        return result
    }
}
