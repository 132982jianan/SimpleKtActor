package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.model.Player
import game.proto.BallMatchStartReq

/*
 功能：处理客户端加入球球大作战匹配队列请求。
 */
object MsgBallMatchStartHandler : AbsPlayerRequestHandler<Player, BallMatchStartReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ballMatchStartReq: BallMatchStartReq) {
        ballService.handleMatchStart(player, ballMatchStartReq)
    }
}
