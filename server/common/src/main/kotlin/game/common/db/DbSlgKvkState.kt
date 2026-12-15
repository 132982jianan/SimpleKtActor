package game.common.db

import game.common.db.model.slg.SlgKvkSectorRecord
import game.common.mongo.DbDocument
import kotlinx.serialization.Serializable

/**
 * SLG 跨服 KvK 赛季状态持久化文档（集合名：SlgKvkState），由 Center.SlgKvkSupervisorActor 独占串行推进。
 */
@Serializable
data class DbSlgKvkState(
    override val _id: Int = 1,
    val seasonId: Int = 1,
    val phase: Int = 0,
    val phaseStartTimeMs: Long = 0L,
    val phaseEndTimeMs: Long = 0L,
    val sectorScores: Map<Int, SlgKvkSectorRecord> = emptyMap(),
    val playerScores: Map<Long, Long> = emptyMap(),
    val activeKvkPlayerIds: List<Long> = emptyList(),
) : DbDocument<Int>
