package game.common.db

import game.common.db.model.GomokuRecordedAction
import game.common.db.model.GomokuReplayParticipant
import game.common.mongo.DbDocument
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/** 五子棋棋谱使用独立序号，仅在终局写入一次（集合名：GomokuReplay）。历史列表投影不加载 actions。 */
@Serializable
data class DbGomokuReplay(
    override val _id: Long,
    @Contextual val endedAt: Instant,
    val players: List<GomokuReplayParticipant>,
    val boardSize: Int,
    val moveCount: Int,
    val winnerColor: Int,
    val endReason: Int,
    val actions: List<GomokuRecordedAction> = emptyList(),
) : DbDocument<Long>
