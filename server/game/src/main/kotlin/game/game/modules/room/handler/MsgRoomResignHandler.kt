package game.game.modules.room.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.room.RoomService
import game.proto.RoomResignReq

/*
 功能：接收认输请求。
 */
class MsgRoomResignHandler : AbsPlayerRequestHandler<Player, RoomResignReq>() {
    private val roomService: RoomService
        get() = SingletonFactory.getInst(RoomService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: RoomResignReq) {
        roomService.handleRoomResign(player)
    }
}
