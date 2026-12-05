package game.game.modules.room.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.room.RoomService
import game.proto.RoomDrawRespondReq

/*
 功能：接收回应求和请求。
 */
class MsgRoomDrawRespondHandler : AbsPlayerRequestHandler<Player, RoomDrawRespondReq>() {
    private val roomService: RoomService
        get() = SingletonFactory.getInst(RoomService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: RoomDrawRespondReq) {
        roomService.handleRoomDrawRespond(player, request)
    }
}
