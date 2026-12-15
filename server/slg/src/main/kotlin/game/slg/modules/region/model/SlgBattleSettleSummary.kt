package game.slg.modules.region.model

import kotlinx.serialization.Serializable

/**
 * SlgBattleActor 战毕后回写给 SlgRegionActor 的结算摘要（同步各参战单位存活状态与据点归属变更）。
 */
@Serializable
data class SlgBattleSettleSummary(
    val battleId: Long,
    val attackerWon: Boolean,
    val targetObjId: Long = 0L,
    val targetObjDestroyed: Boolean = false,
    val newOwnerGuildId: Long = 0L,
    val newOwnerGuildName: String = "",
    val newOwnerPlayerId: Long = 0L,
    val newOwnerPlayerName: String = "",
    val targetRemainTroops: Int = 0,
    val troopId2RemainUnitMap: Map<Long, Map<Int, Int>> = emptyMap(),
    val troopId2DefeatedMap: Map<Long, Boolean> = emptyMap(),
    val troopId2RetreatedMap: Map<Long, Boolean> = emptyMap(),
    val troopId2HeroExpMap: Map<Long, Int> = emptyMap(),
    val troopId2RewardItemsMap: Map<Long, Map<Int, Long>> = emptyMap(),
)
