package game.game.modules.room.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.room.RoomService
import game.proto.RoomDrawOfferReq

/*
 功能：接收发起求和请求。
 */
class MsgRoomDrawOfferHandler : AbsPlayerRequestHandler<Player, RoomDrawOfferReq>() {
    private val roomService: RoomService
        get() = SingletonFactory.getInst(RoomService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: RoomDrawOfferReq) {
        roomService.handleRoomDrawOffer(player)
    }
}
