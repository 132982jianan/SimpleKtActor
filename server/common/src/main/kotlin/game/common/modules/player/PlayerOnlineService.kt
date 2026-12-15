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

    suspend fun setPlayerOnline(playerId: Long, gameNodeId: Int) {
        playerOnlineRedisManager.setPlayerOnline(playerId, gameNodeId)
    }

    suspend fun getOnlineGameNodeId(playerId: Long): Int? {
        return playerOnlineRedisManager.getOnlineGameNodeId(playerId)
    }

    suspend fun removePlayerOnline(playerId: Long) {
        playerOnlineRedisManager.removePlayerOnline(playerId)
    }

    suspend fun clearGameOnlineSnapshot(gameNodeId: Int) {
        playerOnlineRedisManager.clearGameOnlineSnapshot(gameNodeId)
    }
}
