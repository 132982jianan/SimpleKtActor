package game.portal.modules.game.model

import kotlinx.serialization.Serializable

/** 可连接的 Game 公网地址。集群未就绪时省略两个字段。 */
@Serializable
data class GameAddressResponse(
    val ip: String? = null,
    val port: Int? = null,
)
