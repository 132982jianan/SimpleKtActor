package game.common.mongo

import com.mongodb.kotlin.client.coroutine.MongoDatabase
import game.common.db.DbAccount
import game.common.db.DbAuctionItem
import game.common.db.DbAuctionRecord
import game.common.db.DbFriend
import game.common.db.DbGlobal
import game.common.db.DbGlobalMail
import game.common.db.DbGuild
import game.common.db.DbGuildName
import com.mongodb.client.model.Filters
import com.mongodb.client.model.IndexOptions
import com.mongodb.client.model.Indexes
import game.common.db.DbDdzReplay
import game.common.db.DbGomokuReplay
import game.common.db.DbMail
import game.common.db.DbMjReplay
import game.common.db.DbMobaReplay
import game.common.db.DbPlayer
import game.common.db.DbSector
import game.common.db.DbSlgKvkState
import game.common.db.DbSlgMapObj
import game.common.db.DbSlgTroop

/**
 * 全局 MongoDB 集合统一注册入口。
 */
object Db {
    lateinit var dbGlobal: DbCollection<Int, DbGlobal>
        private set
    lateinit var dbAccount: DbCollection<String, DbAccount>
        private set
    lateinit var dbGomokuReplay: DbCollection<Long, DbGomokuReplay>
        private set
    lateinit var dbDdzReplay: DbCollection<Long, DbDdzReplay>
        private set
    lateinit var dbMjReplay: DbCollection<Long, DbMjReplay>
        private set
    lateinit var dbMobaReplay: DbCollection<Long, DbMobaReplay>
        private set
    lateinit var dbPlayer: DbCollection<Long, DbPlayer>
        private set
    lateinit var dbFriend: DbCollection<Long, DbFriend>
        private set
    lateinit var dbGuild: DbCollection<Long, DbGuild>
        private set
    lateinit var dbGuildName: DbCollection<String, DbGuildName>
        private set
    lateinit var dbAuctionItem: DbCollection<Long, DbAuctionItem>
        private set
    lateinit var dbAuctionRecord: DbCollection<Long, DbAuctionRecord>
        private set
    lateinit var dbMail: DbCollection<Long, DbMail>
        private set
    lateinit var dbGlobalMail: DbCollection<Long, DbGlobalMail>
        private set
    lateinit var dbSector: DbCollection<Int, DbSector>
        private set
    lateinit var dbSlgMapObj: DbCollection<Long, DbSlgMapObj>
        private set
    lateinit var dbSlgTroop: DbCollection<Long, DbSlgTroop>
        private set
    lateinit var dbSlgKvkState: DbCollection<Int, DbSlgKvkState>
        private set

    suspend fun start() {
        start(Mongo.getDatabase())
    }

    suspend fun start(database: MongoDatabase) {
        // 所有业务集合在起服时建好，空集合不写入占位文档。
        dbGlobal = DbCollection.create(database)
        dbAccount = DbCollection.create(database)
        dbGomokuReplay = DbCollection.create(database)
        dbGomokuReplay.createIndex(DbGomokuReplay::endedAt)
        dbGomokuReplay.createIndex(Indexes.compoundIndex(Indexes.ascending("players.playerId"), Indexes.descending("endedAt", "_id")))
        dbDdzReplay = DbCollection.create(database)
        dbDdzReplay.createIndex(DbDdzReplay::endedAt)
        dbDdzReplay.createIndex(Indexes.compoundIndex(Indexes.ascending("players.playerId"), Indexes.descending("endedAt", "_id")))
        dbMjReplay = DbCollection.create(database)
        dbMjReplay.createIndex(DbMjReplay::endedAt)
        dbMjReplay.createIndex(Indexes.compoundIndex(Indexes.ascending("players.playerId"), Indexes.descending("endedAt", "_id")))
        dbMobaReplay = DbCollection.create(database)
        dbMobaReplay.createIndex(DbMobaReplay::finishedAt)
        dbMobaReplay.createIndex(Indexes.compoundIndex(Indexes.ascending("humanPlayerIds"), Indexes.descending("finishedAt", "_id")))
        dbPlayer = DbCollection.create(database)
        dbFriend = DbCollection.create(database)
        dbGuild = DbCollection.create(database)
        dbGuildName = DbCollection.create(database)
        dbAuctionItem = DbCollection.create(database)
        dbAuctionRecord = DbCollection.create(database)
        dbMail = DbCollection.create(database)
        dbGlobalMail = DbCollection.create(database)

        // 创建邮件集合索引（支撑个人收件箱高效拉取与全服过期清理）。
        dbMail.createIndex(Indexes.compoundIndex(Indexes.ascending("playerId"), Indexes.descending("createdAt", "_id")))
        dbMail.createIndex(DbMail::expireAt)
        dbGlobalMail.createIndex(DbGlobalMail::expireAt)

        // 创建拍卖行商品与公共成交记录索引。
        dbAuctionItem.createIndex(DbAuctionItem::sellerPlayerId)
        dbAuctionItem.createIndex(DbAuctionItem::createdAt)
        dbAuctionRecord.createIndex(Indexes.descending("soldAt", "_id"))
        dbAuctionRecord.createIndex(Indexes.compoundIndex(Indexes.ascending("sellerPlayerId"), Indexes.ascending("sellerSettled")))

        // 创建玩家查询所需的索引。
        dbPlayer.createIndex(DbPlayer::accountId)
        dbPlayer.createIndex(DbPlayer::nickname)
        dbPlayer.createIndex(DbPlayer::score)

        // SLG 多区服与大地图持久化集合及索引。
        dbSector = DbCollection.create(database)
        dbSlgMapObj = DbCollection.create(database)
        dbSlgTroop = DbCollection.create(database)
        dbSlgKvkState = DbCollection.create(database)

        dbSlgMapObj.createIndex(
            Indexes.compoundIndex(
                Indexes.ascending("mapId"),
                Indexes.ascending("regionX"),
                Indexes.ascending("regionY"),
            ),
        )
        // 单张大地图下每个玩家最多存在一座主城（objType=1），防止迁服或并发建城产生双主城。
        dbSlgMapObj.createIndex(
            Indexes.compoundIndex(
                Indexes.ascending("mapId"),
                Indexes.ascending("ownerPlayerId"),
                Indexes.ascending("objType"),
            ),
            IndexOptions()
                .unique(true)
                .partialFilterExpression(
                    Filters.and(
                        Filters.eq("objType", 1),
                        Filters.gt("ownerPlayerId", 0L),
                    ),
                ),
        )
        dbSlgTroop.createIndex(
            Indexes.compoundIndex(
                Indexes.ascending("mapId"),
                Indexes.ascending("regionX"),
                Indexes.ascending("regionY"),
            ),
        )
        dbSlgTroop.createIndex(DbSlgTroop::ownerPlayerId)
    }
}
