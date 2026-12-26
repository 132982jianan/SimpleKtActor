package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.actor.PlayerActor
import game.proto.BallEjectReq

/*
 功能：处理客户端触发 W 吐孢子请求。
 */
object MsgBallEjectHandler : AbsPlayerRequestHandler<PlayerActor, BallEjectReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ballEjectReq: BallEjectReq) {
        ballService.handleEject(playerActor, ballEjectReq)
    }
}
