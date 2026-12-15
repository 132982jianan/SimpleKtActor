package game.portal.modules.game.model

import kotlinx.serialization.Serializable

/*
 功能：Portal 健康检查返回数据模型。
 */
@Serializable
data class HealthResponse(
    val status: String,
    val gameCount: Int,
    val centerCount: Int,
    val roomCount: Int,
    val slgCount: Int = 0,
)
