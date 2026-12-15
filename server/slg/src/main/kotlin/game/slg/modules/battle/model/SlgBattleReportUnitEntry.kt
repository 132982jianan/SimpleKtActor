package game.slg.modules.battle.model

import kotlinx.serialization.Serializable

/**
 * 结构化战报中的单个参战方明细统计条目。
 */
@Serializable
data class SlgBattleReportUnitEntry(
    val entityId: Long,
    val side: Int,
    val ownerName: String,
    val leadHeroId: Int,
    val unitClass: Int,
    val initTroops: Int,
    val remainTroops: Int,
    val lightWounded: Int,
    val heavyWounded: Int,
    val deadTroops: Int,
    val kills: Int,
    val damageDealt: Long,
    val skillCasts: Int,
)
