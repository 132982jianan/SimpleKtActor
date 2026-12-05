package game.common.config

import kotlinx.serialization.Serializable

/**
 * Nacos 连接配置，支持环境变量覆盖。
 */
@Serializable
data class NacosConfig(
    val host: String = "nacos",
    val port: Int = 38848,
    val namespace: String = "public",
    val group: String = "DEFAULT_GROUP",
    val username: String = "nacos",
    val password: String = "nacos123abc#",
) {
    fun withEnvOverrides(): NacosConfig {
        val envHost = System.getenv("NACOS_HOST")?.takeIf { it.isNotBlank() } ?: host
        val envPort = System.getenv("NACOS_PORT")?.toIntOrNull() ?: port
        val envNamespace = System.getenv("NACOS_NAMESPACE")?.takeIf { it.isNotBlank() } ?: namespace
        val envGroup = System.getenv("NACOS_GROUP")?.takeIf { it.isNotBlank() } ?: group
        val envUser = System.getenv("NACOS_USERNAME")?.takeIf { it.isNotBlank() } ?: username
        val envPass = System.getenv("NACOS_PASSWORD")?.takeIf { it.isNotBlank() } ?: password
        return copy(
            host = envHost,
            port = envPort,
            namespace = envNamespace,
            group = envGroup,
            username = envUser,
            password = envPass,
        )
    }

    fun serverAddr(): String {
        return "$host:$port"
    }
}
