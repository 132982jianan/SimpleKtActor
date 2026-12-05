package game.common.db

import game.common.db.model.ReplayParticipant
import game.common.db.model.RecordedAction
import game.common.mongo.DbDocument
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/** 棋谱使用独立序号，仅在终局写入一次。历史列表投影不加载 actions。 */
@Serializable
data class DbReplay(
    override val _id: Long,
    @Contextual val endedAt: Instant,
    val players: List<ReplayParticipant>,
    val boardSize: Int,
    val moveCount: Int,
    val winnerColor: Int,
    val endReason: Int,
    val actions: List<RecordedAction> = emptyList(),
) : DbDocument<Long>
