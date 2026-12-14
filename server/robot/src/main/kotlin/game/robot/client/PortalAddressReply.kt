package game.robot.client

import kotlinx.serialization.Serializable

/*
 * 功能：Portal 节点 GET /game 返回的 Game 接入地址 JSON 模型。
 */
@Serializable
data class PortalAddressReply(
    val ip: String = "",
    val port: Int = 0,
)
