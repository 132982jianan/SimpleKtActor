package game.common.db

import game.common.mongo.DbDocument
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/** 全局序号与开服时间文档。分区码和首次开服时间在首次初始化时写入，此后保持不变。 */
@Serializable
data class DbGlobal(
    override val _id: Int,
    val code: Int,
    val seq: Map<SeqType, Long> = emptyMap(),
    @Contextual val firstOpenAt: Instant? = null,
) : DbDocument<Int> {
    companion object {
        const val ID = 1
    }

    enum class SeqType {
        Guild,
        Player,
        GomokuRoom,
        GomokuReplay,
        AuctionItem,
        AuctionRecord,
        DdzRoom,
        DdzReplay,
        MjRoom,
        MjReplay,
        FishRoom,
        MobaRoom,
        MobaReplay,
        BallRoom,
        Mail,
        GlobalMail,
        SlgMapObj,
        SlgTroop,
        SlgBattle,
        SlgRally,
    }
}
