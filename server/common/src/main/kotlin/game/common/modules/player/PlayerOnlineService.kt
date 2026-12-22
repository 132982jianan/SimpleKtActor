package game.common.modules.player

import game.common.modules.player.manager.PlayerOnlineRedisManager
import game.common.service.IService
import game.common.service.SingletonFactory

/*
 功能：公共玩家在线快照领域唯一入口。
 */
object PlayerOnlineService : IService {
    private val playerOnlineRedisManager: PlayerOnlineRedisManager
        get() = SingletonFactory.getInst(PlayerOnlineRedisManager::class.java)

    /*
     功能：记录玩家当前在线所在的 Game 节点编号。
     */
    suspend fun setPlayerOnline(playerId: Long, gameNodeId: Int) {
        playerOnlineRedisManager.setPlayerOnline(playerId, gameNodeId)
    }

    /*
     功能：查询玩家当前在线所在的 Game 节点编号，不在线时返回 null。
     */
    suspend fun getOnlineGameNodeId(playerId: Long): Int? {
        return playerOnlineRedisManager.getOnlineGameNodeId(playerId)
    }

    /*
     功能：移除玩家的在线节点快照记录。
     */
    suspend fun removePlayerOnline(playerId: Long) {
        playerOnlineRedisManager.removePlayerOnline(playerId)
    }

    /*
     功能：清理指定 Game 节点在 Redis 中的全部在线玩家快照。
     */
    suspend fun clearGameOnlineSnapshot(gameNodeId: Int) {
        playerOnlineRedisManager.clearGameOnlineSnapshot(gameNodeId)
    }
}
