package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.actor.PlayerActor
import game.proto.BallTierListReq

/*
 功能：处理客户端查询球球大作战场次列表与实时人数请求。
 */
object MsgBallTierListHandler : AbsPlayerRequestHandler<PlayerActor, BallTierListReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ballTierListReq: BallTierListReq) {
        ballService.handleTierList(playerActor)
    }
}
