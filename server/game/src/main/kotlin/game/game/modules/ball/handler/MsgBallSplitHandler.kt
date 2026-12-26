package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.actor.PlayerActor
import game.proto.BallSplitReq

/*
 功能：处理客户端触发 Space 分身弹射请求。
 */
object MsgBallSplitHandler : AbsPlayerRequestHandler<PlayerActor, BallSplitReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ballSplitReq: BallSplitReq) {
        ballService.handleSplit(playerActor, ballSplitReq)
    }
}
