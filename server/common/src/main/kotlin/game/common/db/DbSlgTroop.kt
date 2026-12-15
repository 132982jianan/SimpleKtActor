package game.common.db

import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.db.model.slg.SlgHeroData
import game.common.db.model.slg.SlgTilePoint
import game.common.mongo.DbDocument
import kotlinx.serialization.Serializable

/**
 * SLG 大地图持久化活跃部队文档（集合名：SlgTroop），支持停服全量刷盘与重启按 GameClock 自动续算行军与采集进度。
 */
@Serializable
data class DbSlgTroop(
    override val _id: Long,
    val mapId: Int,
    val regionX: Int,
    val regionY: Int,
    val ownerPlayerId: Long,
    val ownerName: String,
    val gameNodeId: Int = 1,
    val guildId: Long = 0L,
    val guildName: String = "",
    val homeSectorId: Int = 1,
    val marchType: Int,
    val state: Int,
    val primaryUnitClass: Int = 1,
    val leadHeroId: Int = 0,
    val heroSnapshots: List<SlgHeroData> = emptyList(),
    val unitId2CountMap: Map<Int, Int> = emptyMap(),
    val initTotalTroops: Int = 0,
    val attackRangeX100: Int = 150,
    val moveSpeedX10: Int = 10,
    val loadCap: Long = 0L,
    val curX100: Int = 0,
    val curY100: Int = 0,
    val originX: Int = 0,
    val originY: Int = 0,
    val targetX: Int = 0,
    val targetY: Int = 0,
    val targetObjId: Long = 0L,
    val targetTroopId: Long = 0L,
    val rallyId: Long = 0L,
    val battleId: Long = 0L,
    val waypoints: List<SlgTilePoint> = emptyList(),
    val waypointIndex: Int = 0,
    val departTimeMs: Long = 0L,
    val arriveTimeMs: Long = 0L,
    val lastTickAtMs: Long = 0L,
    val carriedItems: Map<Int, Long> = emptyMap(),
    val attrSnapshot: SlgBattleAttrSnapshot = SlgBattleAttrSnapshot(),
    val handoverSeq: Int = 0,
    val heroExpPending: Int = 0,
    val campOnArrive: Boolean = false,
) : DbDocument<Long>
