package game.slg.modules.battle.model

import kotlinx.serialization.Serializable

/**
 * 归档于 Center.MailService extraJson 的结构化 SLG 战报数据（供前端邮箱战报详情页可视化展示）。
 */
@Serializable
data class SlgBattleReportData(
    val battleId: Long,
    val mapId: Int,
    val battleKind: String,
    val centerX: Int,
    val centerY: Int,
    val rounds: Int,
    val attackerWon: Boolean,
    val participants: List<SlgBattleReportUnitEntry>,
    val keyLogs: List<String>,
)
