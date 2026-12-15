package game.center.modules.player

import com.google.protobuf.Message
import game.center.modules.player.manager.CenterPlayerManager
import game.common.nacos.NodeId
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.PlayerBrief

/*
 功能：Center 玩家在线索引与推送领域的唯一对外服务入口。
 */
object CenterPlayerService : IService {
    // 玩家在线会话与推送管理器
    private val centerPlayerManager: CenterPlayerManager
        get() = SingletonFactory.getInst(CenterPlayerManager::class.java)

    /*
     功能：登记玩家上线。
     */
    fun onOnline(brief: PlayerBrief, gameNodeId: NodeId) {
        centerPlayerManager.onOnline(brief, gameNodeId)
    }

    /*
     功能：登记玩家下线。
     */
    fun onOffline(playerId: Long, gameNodeId: NodeId) {
        centerPlayerManager.onOffline(playerId, gameNodeId)
    }

    /*
     功能：刷新玩家简要资料缓存。
     */
    fun updateBrief(brief: PlayerBrief) {
        centerPlayerManager.updateBrief(brief)
    }

    /*
     功能：检查玩家当前是否在线。
     */
    fun isOnline(playerId: Long): Boolean {
        return centerPlayerManager.isOnline(playerId)
    }

    /*
     功能：获取在线玩家当前所在的 Game 节点 ID（不在线返回 null）。
     */
    fun getOnlineGameNodeId(playerId: Long): NodeId? {
        return centerPlayerManager.getOnlineGameNodeId(playerId)
    }

    /*
     功能：获取近期活跃玩家列表。
     */
    fun recentActivePlayers(): List<PlayerBrief> {
        return centerPlayerManager.recentActivePlayers()
    }

    /*
     功能：获取或加载单名玩家简要资料。
     */
    suspend fun getOrLoadBrief(playerId: Long): PlayerBrief? {
        return centerPlayerManager.getOrLoadBrief(playerId)
    }

    /*
     功能：批量获取或加载多名玩家简要资料。
     */
    suspend fun getOrLoadBriefs(playerIds: Collection<Long>): Map<Long, PlayerBrief> {
        return centerPlayerManager.getOrLoadBriefs(playerIds)
    }

    /*
     功能：向指定在线玩家推送 Protobuf 下行消息。
     */
    fun postGamePushToPlayer(playerId: Long, message: Message) {
        centerPlayerManager.postGamePushToPlayer(playerId, message)
    }

    /*
     功能：向全服在线玩家广播 Protobuf 下行消息。
     */
    fun postAllGameBroadcastOnline(message: Message) {
        centerPlayerManager.postAllGameBroadcastOnline(message)
    }

    /*
     功能：向指定区服的全部在线玩家广播 Protobuf 下行消息。
     */
    fun postSectorBroadcastOnline(sectorId: Int, message: Message) {
        centerPlayerManager.postSectorBroadcastOnline(sectorId, message)
    }

    /*
     功能：永久迁服后更新玩家在 Center 缓存中的区服归属。
     */
    fun updatePlayerSector(playerId: Long, newSectorId: Int) {
        centerPlayerManager.updatePlayerSector(playerId, newSectorId)
    }

    /*
     功能：同步玩家公会归属变更。
     */
    suspend fun postGameGuildChanged(playerId: Long, guildId: Long, guildName: String) {
        centerPlayerManager.postGameGuildChanged(playerId, guildId, guildName)
    }
}
