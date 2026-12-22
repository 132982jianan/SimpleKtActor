package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.model.Player
import game.proto.BallMatchCancelReq

/*
 功能：处理客户端取消球球大作战匹配请求。
 */
object MsgBallMatchCancelHandler : AbsPlayerRequestHandler<Player, BallMatchCancelReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ballMatchCancelReq: BallMatchCancelReq) {
        ballService.handleMatchCancel(player)
    }
}
