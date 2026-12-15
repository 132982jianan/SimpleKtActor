package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 冻结后的不可变部队战斗属性快照（出征时从 SlgAttrTable 生成并随行发送至 slg 节点）。
 */
@Serializable
data class SlgBattleAttrSnapshot(
    val atk: Long = 100L,
    val def: Long = 100L,
    val hp: Long = 1000L,
    val marchSpeedPct: Int = 0,
    val gatherSpeedPct: Int = 0,
    val loadCapPct: Int = 0,
    val dmgUpPct: Int = 0,
    val dmgDownPct: Int = 0,
    val rageGainPct: Int = 0,
    val critRatePct: Int = 500,
    val critDmgPct: Int = 15000,
)
