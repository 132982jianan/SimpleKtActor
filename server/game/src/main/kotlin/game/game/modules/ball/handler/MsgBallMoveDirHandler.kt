package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.model.Player
import game.proto.BallMoveDirReq

/*
 功能：处理客户端 20Hz 高频球球移动方向向量上报请求。
 */
object MsgBallMoveDirHandler : AbsPlayerRequestHandler<Player, BallMoveDirReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ballMoveDirReq: BallMoveDirReq) {
        ballService.handleMoveDir(player, ballMoveDirReq)
    }
}
