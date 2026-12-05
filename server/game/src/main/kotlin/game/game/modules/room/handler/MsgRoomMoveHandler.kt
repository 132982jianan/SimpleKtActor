package game.game.modules.room.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.room.RoomService
import game.proto.RoomMoveReq

/*
 功能：接收落子请求。
 */
class MsgRoomMoveHandler : AbsPlayerRequestHandler<Player, RoomMoveReq>() {
    private val roomService: RoomService
        get() = SingletonFactory.getInst(RoomService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: RoomMoveReq) {
        roomService.handleRoomMove(player, request)
    }
}
