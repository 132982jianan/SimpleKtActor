package game.game.modules.rank.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.rank.RankService
import game.proto.RankListReq

/*
 功能：接收查询积分榜或豆子榜的请求。
 */
class MsgRankListHandler : AbsPlayerRequestHandler<Player, RankListReq>() {
    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    override suspend fun handlePlayerRequest(player: Player, rankListReq: RankListReq) {
        rankService.handleRankList(player, rankListReq)
    }
}
