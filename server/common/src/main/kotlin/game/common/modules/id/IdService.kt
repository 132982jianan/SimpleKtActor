package game.common.modules.id

import game.common.context.NodeContext
import game.common.db.DbGlobal
import game.common.modules.id.model.GuildId
import game.common.modules.id.model.IdGroup
import game.common.modules.id.model.PlayerId
import game.common.mongo.Db
import game.common.mongo.GlobalDb
import game.common.nacos.NodeKind
import game.common.service.IService

/*
 功能：提供全服通用分布式发号服务，生成聊天、玩家、公会、房间、回放、邮件及 SLG 实体等唯一 ID。
 */
class IdService : IService {
    private val chatIdGroup by lazy {
        val selfNode = NodeContext.selfNodeInfo
        // [BUGFIX] 修复原分组号仅区分 center(0) 与 nodeId、未区分不同 NodeKind 的潜在撞号 Bug：
        // 高 3 位编码 NodeKind.ordinal，低 7 位编码 nodeId（支持每类节点 1..127，总范围 0..1023）。
        require(selfNode.nodeId.id in 1..127) { "节点编号超出聊天发号器支持范围(1..127): ${selfNode.nodeId.id}" }
        val group = (selfNode.kind.ordinal shl 7) or selfNode.nodeId.id
        require(group in 0..1023)
        IdGroup(group)
    }

    /*
     功能：从本节点的发号器生成聊天消息 ID。
     */
    fun newChatId(): Long = chatIdGroup.genId()

    /*
     功能：分配数据库序列并按区码生成玩家 ID。
     */
    suspend fun newPlayerId(): PlayerId {
        val seq = Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.Player, 1)
        return PlayerId.genPlayerId(seq, GlobalDb.code)
    }

    /*
     功能：原子递增五子棋房间序列，返回新五子棋房间 ID。
     */
    suspend fun newGomokuRoomId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.GomokuRoom, 1)
    }

    /** 每份五子棋棋谱分配独立的 MongoDB 原子序号，删除过期棋谱不回收编号。 */
    suspend fun newGomokuReplayId(): Long = Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.GomokuReplay, 1)

    /*
     功能：分配数据库序列并按区码生成公会 ID。
     */
    suspend fun newGuildId(): GuildId {
        val seq = Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.Guild, 1)
        return GuildId.create(seq, GlobalDb.code)
    }

    /*
     功能：原子递增拍卖行在售商品序列，返回新商品 ID。
     */
    suspend fun newAuctionItemId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.AuctionItem, 1)
    }

    /*
     功能：原子递增拍卖行成交记录序列，返回新成交记录 ID。
     */
    suspend fun newAuctionRecordId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.AuctionRecord, 1)
    }

    /*
     功能：原子递增斗地主房间序列，返回新斗地主房间 ID。
     */
    suspend fun newDdzRoomId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.DdzRoom, 1)
    }

    /*
     功能：原子递增斗地主牌局回放序列，返回新回放 ID（删除过期回放不回收编号）。
     */
    suspend fun newDdzReplayId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.DdzReplay, 1)
    }

    /*
     功能：原子递增麻将房间序列，返回新麻将房间 ID。
     */
    suspend fun newMjRoomId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.MjRoom, 1)
    }

    /*
     功能：原子递增麻将牌局回放序列，返回新回放 ID（删除过期回放不回收编号）。
     */
    suspend fun newMjReplayId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.MjReplay, 1)
    }

    /*
     功能：原子递增多人捕鱼房间序列，返回新捕鱼房间 ID。
     */
    suspend fun newFishRoomId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.FishRoom, 1)
    }

    /*
     功能：原子递增 5v5 英雄峡谷房间（含好友约战厅/对局房）序列，返回新房间 ID。
     */
    suspend fun newMobaRoomId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.MobaRoom, 1)
    }

    /*
     功能：原子递增 5v5 英雄峡谷帧同步回放序列，返回新回放 ID（删除过期回放不回收编号）。
     */
    suspend fun newMobaReplayId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.MobaReplay, 1)
    }

    /*
     功能：原子递增球球大作战房间序列，返回新球球房间 ID。
     */
    suspend fun newBallRoomId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.BallRoom, 1)
    }

    /*
     功能：原子递增个人邮件序列，返回新邮件唯一 ID。
     */
    suspend fun newMailId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.Mail, 1)
    }

    /*
     功能：原子递增全服邮件模板序列，返回新全服邮件唯一 ID。
     */
    suspend fun newGlobalMailId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.GlobalMail, 1)
    }

    /*
     功能：原子递增 SLG 大地图静态实体序列，返回新实体唯一 ID。
     */
    suspend fun newSlgMapObjId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.SlgMapObj, 1)
    }

    /*
     功能：原子递增 SLG 大地图部队序列，返回新部队唯一 ID。
     */
    suspend fun newSlgTroopId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.SlgTroop, 1)
    }

    /*
     功能：原子递增 SLG 实时战斗序列，返回新战斗唯一 ID。
     */
    suspend fun newSlgBattleId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.SlgBattle, 1)
    }

    /*
     功能：原子递增 SLG 联盟集结序列，返回新集结唯一 ID。
     */
    suspend fun newSlgRallyId(): Long {
        return Db.dbGlobal.inc(DbGlobal.ID, DbGlobal::seq, DbGlobal.SeqType.SlgRally, 1)
    }
}
