package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.model.Player
import game.proto.BallTierListReq

/*
 功能：处理客户端查询球球大作战场次列表与实时人数请求。
 */
object MsgBallTierListHandler : AbsPlayerRequestHandler<Player, BallTierListReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ballTierListReq: BallTierListReq) {
        ballService.handleTierList(player)
    }
}
