package game.game.modules.ball.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ball.BallService
import game.game.modules.player.model.Player
import game.proto.BallLeaveRoomReq

/*
 功能：处理客户端主动退出当前球球房间请求。
 */
object MsgBallLeaveRoomHandler : AbsPlayerRequestHandler<Player, BallLeaveRoomReq>() {
    private val ballService: BallService
        get() = SingletonFactory.getInst(BallService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ballLeaveRoomReq: BallLeaveRoomReq) {
        ballService.handleLeaveRoom(player, ballLeaveRoomReq)
    }
}
