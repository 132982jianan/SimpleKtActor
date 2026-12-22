package game.center.modules.player.manager

import com.google.protobuf.Message
import game.center.modules.player.model.CenterOnlineSession
import game.common.mongo.Db
import game.common.nacos.NodeId
import game.common.proto.ClientMsgProtocol
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.time.GameClock
import game.proto.PlayerBrief
import game.rpc.proto.GameBroadcastAsk
import game.rpc.proto.GameGuildChangedAsk
import game.rpc.proto.GamePushPlayerAsk
import java.util.concurrent.ConcurrentHashMap

/*
 功能：Center 全局在线玩家索引、资料缓存与下行推送管理器。
 */
object CenterPlayerManager : IService {
    // 当前在线玩家会话表
    private val playerId2CenterOnlineSessionMap = ConcurrentHashMap<Long, CenterOnlineSession>()

    // 近期活跃玩家资料缓存
    private val playerId2RecentPlayerBriefMap = ConcurrentHashMap<Long, PlayerBrief>()

    /*
     功能：记录玩家在指定 Game 上线。
     */
    fun onOnline(brief: PlayerBrief, gameNodeId: NodeId) {
        val now = GameClock.nowMillis()
        val onlineBrief = brief.toBuilder().setOnline(true).build()
        playerId2CenterOnlineSessionMap[brief.playerId] = CenterOnlineSession(onlineBrief, gameNodeId, now)
        playerId2RecentPlayerBriefMap[brief.playerId] = onlineBrief
    }

    /*
     功能：记录玩家从指定 Game 下线。
     */
    fun onOffline(playerId: Long, gameNodeId: NodeId) {
        val existingOnlineSession = playerId2CenterOnlineSessionMap[playerId]
        if (existingOnlineSession != null && existingOnlineSession.gameNodeId == gameNodeId) {
            playerId2CenterOnlineSessionMap.remove(playerId, existingOnlineSession)
            playerId2RecentPlayerBriefMap[playerId] = existingOnlineSession.brief.toBuilder().setOnline(false).build()
        }
    }

    /*
     功能：更新玩家简要资料缓存。
     */
    fun updateBrief(brief: PlayerBrief) {
        val onlineSession = playerId2CenterOnlineSessionMap[brief.playerId]
        if (onlineSession != null) {
            val updatedPlayerBrief = brief.toBuilder().setOnline(true).build()
            playerId2CenterOnlineSessionMap[brief.playerId] = onlineSession.copy(
                brief = updatedPlayerBrief,
                lastActiveAt = GameClock.nowMillis(),
            )
            playerId2RecentPlayerBriefMap[brief.playerId] = updatedPlayerBrief
        } else {
            playerId2RecentPlayerBriefMap[brief.playerId] = brief.toBuilder().setOnline(false).build()
        }
    }

    /*
     功能：判断玩家当前是否在线。
     */
    fun isOnline(playerId: Long): Boolean {
        return playerId2CenterOnlineSessionMap.containsKey(playerId)
    }

    /*
     功能：获取在线玩家当前所在的 Game 节点 ID（不在线返回 null）。
     */
    fun getOnlineGameNodeId(playerId: Long): NodeId? {
        return playerId2CenterOnlineSessionMap[playerId]?.gameNodeId
    }

    /*
     功能：获取近期活跃玩家列表（优先标注实时在线状态）。
     */
    fun recentActivePlayers(): List<PlayerBrief> {
        val onlineIds = playerId2CenterOnlineSessionMap.keys
        return playerId2RecentPlayerBriefMap.values.map { brief ->
            brief.toBuilder().setOnline(brief.playerId in onlineIds).build()
        }
    }

    /*
     功能：优先从缓存获取玩家资料，未命中时查询 MongoDB。
     */
    suspend fun getOrLoadBrief(playerId: Long): PlayerBrief? {
        // 1. 优先命中在线会话缓存与近期活跃离线资料缓存
        val onlineSession = playerId2CenterOnlineSessionMap[playerId]
        if (onlineSession != null) {
            return onlineSession.brief
        }
        val cachedPlayerBrief = playerId2RecentPlayerBriefMap[playerId]
        if (cachedPlayerBrief != null) {
            return cachedPlayerBrief.toBuilder().setOnline(false).build()
        }
        // 2. 缓存未命中时回源查询 MongoDB 并回填近期活跃缓存
        val dbPlayer = Db.dbPlayer.findOne(playerId) ?: return null
        val loadedPlayerBrief = dbPlayer.toBrief(online = false)
        playerId2RecentPlayerBriefMap[playerId] = loadedPlayerBrief
        return loadedPlayerBrief
    }

    /*
     功能：批量获取或加载多名玩家资料。
     */
    suspend fun getOrLoadBriefs(playerIds: Collection<Long>): Map<Long, PlayerBrief> {
        // 1. 先从在线会话表与近期活跃缓存批量命中，记录未命中 ID 列表
        val playerId2PlayerBriefMap = linkedMapOf<Long, PlayerBrief>()
        val missingPlayerIds = mutableListOf<Long>()
        for (playerId in playerIds) {
            val onlineSession = playerId2CenterOnlineSessionMap[playerId]
            if (onlineSession != null) {
                playerId2PlayerBriefMap[playerId] = onlineSession.brief
            } else {
                val cachedPlayerBrief = playerId2RecentPlayerBriefMap[playerId]
                if (cachedPlayerBrief != null) {
                    playerId2PlayerBriefMap[playerId] = cachedPlayerBrief.toBuilder().setOnline(false).build()
                } else {
                    missingPlayerIds.add(playerId)
                }
            }
        }
        // 2. 对未命中的玩家一次性批量查库并回填内存缓存
        if (missingPlayerIds.isNotEmpty()) {
            val dbPlayers = Db.dbPlayer.findManyByIds(missingPlayerIds)
            for (dbPlayer in dbPlayers) {
                val loadedPlayerBrief = dbPlayer.toBrief(online = false)
                playerId2RecentPlayerBriefMap[dbPlayer._id] = loadedPlayerBrief
                playerId2PlayerBriefMap[dbPlayer._id] = loadedPlayerBrief
            }
        }
        return playerId2PlayerBriefMap
    }

    /*
     功能：通过目标玩家所在 Game 推送 Protobuf 下行消息。
     */
    fun postGamePushToPlayer(playerId: Long, message: Message) {
        val onlineSession = playerId2CenterOnlineSessionMap[playerId] ?: return
        Cluster.postGame(onlineSession.gameNodeId) { stub ->
            stub.pushToPlayer(
                GamePushPlayerAsk.newBuilder()
                    .setPlayerId(playerId)
                    .setMsgId(ClientMsgProtocol.resolveOutboundMsgId(message))
                    .setBody(message.toByteString())
                    .build(),
            )
        }
    }

    /*
     功能：向全部 Game 节点在线玩家广播 Protobuf 下行消息。
     */
    fun postAllGameBroadcastOnline(message: Message) {
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        val body = message.toByteString()
        Cluster.postAllGame { stub ->
            stub.broadcastOnline(
                GameBroadcastAsk.newBuilder()
                    .setMsgId(msgId)
                    .setBody(body)
                    .build(),
            )
        }
    }

    /*
     功能：向指定区服的全部在线玩家广播 Protobuf 下行消息（用于本服世界聊天隔离广播）。
     */
    fun postSectorBroadcastOnline(sectorId: Int, message: Message) {
        // 1. 筛选属于目标区服的在线玩家并按承载 Game 节点分组聚合
        val msgId = ClientMsgProtocol.resolveOutboundMsgId(message)
        val body = message.toByteString()
        val nodeId2PlayerIdListMap = LinkedHashMap<NodeId, MutableList<Long>>()
        for (session in playerId2CenterOnlineSessionMap.values) {
            val playerSectorId = if (session.brief.sectorId > 0) session.brief.sectorId else 1
            if (playerSectorId == sectorId) {
                nodeId2PlayerIdListMap.computeIfAbsent(session.gameNodeId) { ArrayList() }.add(session.brief.playerId)
            }
        }
        // 2. 按 Game 节点逐个发送批量推送 RPC，减少跨进程网络开销
        for ((gameNodeId, playerIds) in nodeId2PlayerIdListMap) {
            Cluster.postGame(gameNodeId) { stub ->
                stub.batchPushClientMsg(
                    game.rpc.proto.GameBatchPushAsk.newBuilder()
                        .addAllPlayerIds(playerIds)
                        .setMsgId(msgId)
                        .setBody(body)
                        .build(),
                )
            }
        }
    }

    /*
     功能：永久迁服完成后刷新玩家在 Center 在线会话缓存中的区服 ID。
     */
    fun updatePlayerSector(playerId: Long, newSectorId: Int) {
        val onlineSession = playerId2CenterOnlineSessionMap[playerId]
        if (onlineSession != null) {
            val updatedBrief = onlineSession.brief.toBuilder().setSectorId(newSectorId).build()
            playerId2CenterOnlineSessionMap[playerId] = onlineSession.copy(brief = updatedBrief)
            playerId2RecentPlayerBriefMap[playerId] = updatedBrief
        } else {
            val cached = playerId2RecentPlayerBriefMap[playerId]
            if (cached != null) {
                playerId2RecentPlayerBriefMap[playerId] = cached.toBuilder().setSectorId(newSectorId).build()
            }
        }
    }

    /*
     功能：同步玩家公会归属变更至缓存、在线 Game 或离线 MongoDB。
     */
    suspend fun postGameGuildChanged(playerId: Long, guildId: Long, guildName: String) {
        // 1. 刷新 Center 内存中的近期活跃资料与在线会话缓存
        val existingPlayerBrief = playerId2RecentPlayerBriefMap[playerId]
        if (existingPlayerBrief != null) {
            val updatedPlayerBrief = existingPlayerBrief.toBuilder()
                .setGuildId(guildId)
                .setGuildName(guildName)
                .build()
            playerId2RecentPlayerBriefMap[playerId] = updatedPlayerBrief
            val onlineSession = playerId2CenterOnlineSessionMap[playerId]
            if (onlineSession != null) {
                playerId2CenterOnlineSessionMap[playerId] = onlineSession.copy(brief = updatedPlayerBrief)
            }
        }
        // 2. 在线玩家通知对应 Game 节点同步，离线玩家直接回写 MongoDB 角色文档
        val onlineSession = playerId2CenterOnlineSessionMap[playerId]
        if (onlineSession != null) {
            Cluster.postGame(onlineSession.gameNodeId) { stub ->
                stub.notifyGuildChanged(
                    GameGuildChangedAsk.newBuilder()
                        .setPlayerId(playerId)
                        .setGuildId(guildId)
                        .setGuildName(guildName)
                        .build(),
                )
            }
            return
        }
        val dbPlayer = Db.dbPlayer.findOne(playerId)
        if (dbPlayer != null) {
            Db.dbPlayer.replace(dbPlayer.copy(guildId = guildId, guildName = guildName))
        }
    }
}
