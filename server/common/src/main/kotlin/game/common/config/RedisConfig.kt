package game.common.config

import kotlinx.serialization.Serializable

/**
 * Redis 连接配置，支持环境变量覆盖。
 */
@Serializable
data class RedisConfig(
    val host: String = "redis",
    val port: Int = 36379,
    val password: String = "redis_password",
    val database: Int = 0,
) {
    fun withEnvOverrides(): RedisConfig {
        val envHost = System.getenv("REDIS_HOST")?.takeIf { it.isNotBlank() } ?: host
        val envPort = System.getenv("REDIS_PORT")?.toIntOrNull() ?: port
        val envPass = System.getenv("REDIS_PASSWORD") ?: password
        val envDb = System.getenv("REDIS_DATABASE")?.toIntOrNull() ?: database
        return copy(host = envHost, port = envPort, password = envPass, database = envDb)
    }
}
