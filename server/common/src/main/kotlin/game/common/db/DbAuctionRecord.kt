package game.common.db

import game.common.mongo.DbDocument
import game.common.time.GameClock
import game.proto.AuctionRecord
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 拍卖行公共成交记录持久化文档（集合名：AuctionRecord），兼作卖家离线待结收益凭据。
 */
@Serializable
data class DbAuctionRecord(
    override val _id: Long,
    val itemId: Long,
    val sellerPlayerId: Long,
    val sellerNickname: String,
    val buyerPlayerId: Long,
    val buyerNickname: String,
    val score: Int,
    val beans: Long,
    val sellerSettled: Boolean = false,
    @Contextual val soldAt: Instant = GameClock.now(),
) : DbDocument<Long> {

    fun toProto(): AuctionRecord {
        return AuctionRecord.newBuilder()
            .setRecordId(_id)
            .setItemId(itemId)
            .setSellerPlayerId(sellerPlayerId)
            .setSellerNickname(sellerNickname)
            .setBuyerPlayerId(buyerPlayerId)
            .setBuyerNickname(buyerNickname)
            .setScore(score)
            .setBeans(beans)
            .setSoldAtMillis(soldAt.toEpochMilliseconds())
            .build()
    }
}
