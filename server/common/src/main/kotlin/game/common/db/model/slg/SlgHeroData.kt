package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 英雄持久化养成数据。
 */
@Serializable
data class SlgHeroData(
    val heroId: Int,
    val level: Int = 1,
    val exp: Int = 0,
    val star: Int = 1,
    val activeSkillLv: Int = 1,
    val passiveSkillLv: Int = 1,
    val deployedTroopId: Long = 0L,
)
