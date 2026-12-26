package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.actor.PlayerActor
import game.proto.BallLeaveRoomReq

/*
 功能：处理客户端主动退出当前球球房间请求。
 */
object MsgBallLeaveRoomHandler : AbsPlayerRequestHandler<PlayerActor, BallLeaveRoomReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ballLeaveRoomReq: BallLeaveRoomReq) {
        ballService.handleLeaveRoom(playerActor, ballLeaveRoomReq)
    }
}
