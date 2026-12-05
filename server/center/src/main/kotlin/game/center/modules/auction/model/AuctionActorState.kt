package game.center.modules.auction.model

import game.common.actor.ActorStateBase
import game.common.db.DbAuctionItem
import game.common.db.DbAuctionRecord

/**
 * Center AuctionActor 串行维护的拍卖行内存状态。
 */
class AuctionActorState : ActorStateBase<AuctionActorId> {
    // 是否已完成 MongoDB 启动加载
    var initialized: Boolean = false

    // itemId -> 在售积分商品文档
    val itemId2ItemMap: LinkedHashMap<Long, DbAuctionItem> = LinkedHashMap()

    // 全服最近公共成交记录（按成交时间与记录 ID 倒序，最新在前）
    val recentRecordList: ArrayDeque<DbAuctionRecord> = ArrayDeque()

    // 正在向 Game 派发或登录认领中的成交记录 ID 集合（防止在线派发与登录补偿并发重发）
    val settlingRecordIdSet: MutableSet<Long> = LinkedHashSet()
}
