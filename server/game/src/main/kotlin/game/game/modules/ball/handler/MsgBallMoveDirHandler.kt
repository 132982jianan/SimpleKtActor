package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.actor.PlayerActor
import game.proto.BallMoveDirReq

/*
 功能：处理客户端 20Hz 高频球球移动方向向量上报请求。
 */
object MsgBallMoveDirHandler : AbsPlayerRequestHandler<PlayerActor, BallMoveDirReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ballMoveDirReq: BallMoveDirReq) {
        ballService.handleMoveDir(playerActor, ballMoveDirReq)
    }
}
