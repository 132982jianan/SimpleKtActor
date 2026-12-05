package game.common.db

import game.common.mongo.DbDocument
import game.common.time.GameClock
import game.proto.AuctionItem
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 拍卖行在售积分商品持久化文档（集合名：AuctionItem），由 Center AuctionActor 串行维护。
 */
@Serializable
data class DbAuctionItem(
    override val _id: Long,
    val sellerPlayerId: Long,
    val sellerNickname: String,
    val score: Int,
    @Contextual val createdAt: Instant = GameClock.now(),
) : DbDocument<Long> {

    fun toProto(): AuctionItem {
        return AuctionItem.newBuilder()
            .setItemId(_id)
            .setSellerPlayerId(sellerPlayerId)
            .setSellerNickname(sellerNickname)
            .setScore(score)
            .setCreatedAtMillis(createdAt.toEpochMilliseconds())
            .build()
    }
}
