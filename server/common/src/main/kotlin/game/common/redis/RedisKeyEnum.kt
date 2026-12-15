package game.common.redis

/**
 * Redis Key 集中管理枚举（参考 vega_server RedisKeyEnum），禁止在管理器或业务中散落硬编码键名。
 */
enum class RedisKeyEnum(
    val key: String,
    val expireSeconds: Long = 0L,
) {
    /**
     * 排行榜玩家展示元数据 Hash
     */
    RANK_PLAYER_META_HASH("game:rank:meta"),

    /**
     * 在线玩家快照 Hash（playerId -> gameNodeId）
     */
    ONLINE_PLAYER_HASH("game:online:players"),

    /**
     * 分布式逻辑时间偏移量（毫秒）
     */
    GAME_TIME_OFFSET("game:time_offset"),

    /**
     * 通用分布式锁前缀（默认 10 秒过期）
     */
    LOCK("game:lock:", 10L),

    /**
     * SLG 本服战力榜前缀（拼接 sectorId）
     */
    SLG_POWER_RANK("game:rank:slg:power:"),

    /**
     * SLG 本服击杀榜前缀（拼接 sectorId）
     */
    SLG_KILL_RANK("game:rank:slg:kill:"),

    /**
     * SLG 本服联盟战力榜前缀（拼接 sectorId）
     */
    SLG_GUILD_POWER_RANK("game:rank:slg:guild_power:"),

    /**
     * SLG 跨服 KvK 个人积分榜
     */
    SLG_KVK_SCORE_RANK("game:rank:slg:kvk_score"),
    ;

    fun buildKey(vararg parts: String): String {
        if (parts.isEmpty()) {
            return key
        }
        return key + parts.joinToString(":")
    }

    companion object {
        /**
         * 校验枚举中是否存在重复的 Redis Key 前缀。
         */
        fun checkDuplicateKeys() {
            val seenKeySet = hashSetOf<String>()
            for (redisKeyEnum in entries) {
                require(seenKeySet.add(redisKeyEnum.key)) {
                    "存在重复的 RedisKeyEnum 定义: ${redisKeyEnum.name}(${redisKeyEnum.key})"
                }
            }
        }
    }
}
