package game.slg.modules.battle.model

import kotlinx.serialization.Serializable

/**
 * 战斗内生效的单个 Buff/Debuff 运行时实例。
 */
@Serializable
data class SlgActiveBuff(
    val buffId: Int,
    val sourceEntityId: Long,
    val buffType: Int,
    val isDebuff: Boolean,
    val stackRule: Int,
    val maxStacks: Int,
    var stacks: Int,
    var remainRounds: Int,
    val attrType: Int,
    val attrValue: Long,
    val tickFactorX100: Int,
    val dispellable: Boolean,
    val casterAtkSnapshot: Long,
    val casterTroopsSnapshot: Int,
)
