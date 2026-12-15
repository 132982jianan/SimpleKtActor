package game.slg.modules.rally.model

import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.db.model.slg.SlgHeroData
import kotlinx.serialization.Serializable

/**
 * 联盟集结单个参战成员部队条目。
 */
@Serializable
data class SlgRallyMemberEntry(
    val playerId: Long,
    val nickname: String,
    val gameNodeId: Int,
    val homeSectorId: Int,
    val troopId: Long,
    val heroSnapshots: List<SlgHeroData>,
    val unitId2CountMap: Map<Int, Int>,
    val attrSnapshot: SlgBattleAttrSnapshot,
    val arrived: Boolean = false,
) {
    val totalTroops: Int
        get() = unitId2CountMap.values.sum()
}
