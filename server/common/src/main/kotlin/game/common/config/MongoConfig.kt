package game.common.config

import kotlinx.serialization.Serializable

/**
 * MongoDB 连接配置，支持环境变量覆盖。
 */
@Serializable
data class MongoConfig(
    val uri: String = "mongodb://mongodb:37017",
    val database: String = "game_hub",
) {
    fun withEnvOverrides(): MongoConfig {
        val envUri = System.getenv("MONGO_URI")?.takeIf { it.isNotBlank() } ?: uri
        val envDb = System.getenv("MONGO_DATABASE")?.takeIf { it.isNotBlank() } ?: database
        return copy(uri = envUri, database = envDb)
    }
}
