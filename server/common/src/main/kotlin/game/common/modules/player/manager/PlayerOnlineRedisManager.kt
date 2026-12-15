package game.common.modules.player.manager

import game.common.redis.RedisKeyEnum
import game.common.redis.RedisManager
import game.common.service.IService
import game.common.service.SingletonFactory
import kotlinx.coroutines.flow.toList

/*
 功能：玩家在线快照 Redis 管理器，维护 playerId -> gameNodeId 的在线映射。
 */
object PlayerOnlineRedisManager : IService {
    private val redisManager: RedisManager
        get() = SingletonFactory.getInst(RedisManager::class.java)

    /**
     * 标记玩家在线快照（playerId -> gameNodeId）。
     */
    suspend fun setPlayerOnline(playerId: Long, gameNodeId: Int) {
        redisManager.redisCoroutinesCommands.hset(
            RedisKeyEnum.ONLINE_PLAYER_HASH.key,
            playerId.toString(),
            gameNodeId.toString(),
        )
    }

    /**
     * 查询玩家当前在线所在的 Game 节点 ID（不在线返回 null）。
     */
    suspend fun getOnlineGameNodeId(playerId: Long): Int? {
        return redisManager.redisCoroutinesCommands.hget(
            RedisKeyEnum.ONLINE_PLAYER_HASH.key,
            playerId.toString(),
        )?.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * 移除玩家在线快照。
     */
    suspend fun removePlayerOnline(playerId: Long) {
        redisManager.redisCoroutinesCommands.hdel(
            RedisKeyEnum.ONLINE_PLAYER_HASH.key,
            playerId.toString(),
        )
    }

    /**
     * 清空指定 Game 节点的残留在线快照（节点启动或关闭时调用）。
     */
    suspend fun clearGameOnlineSnapshot(gameNodeId: Int) {
        val redisCoroutinesCommands = redisManager.redisCoroutinesCommands
        val allOnlineEntries = redisCoroutinesCommands.hgetall(RedisKeyEnum.ONLINE_PLAYER_HASH.key).toList()
        val stalePlayerIds = allOnlineEntries
            .filter { it.hasValue() && it.value == gameNodeId.toString() }
            .map { it.key }
        if (stalePlayerIds.isNotEmpty()) {
            redisCoroutinesCommands.hdel(RedisKeyEnum.ONLINE_PLAYER_HASH.key, *stalePlayerIds.toTypedArray())
        }
    }
}
