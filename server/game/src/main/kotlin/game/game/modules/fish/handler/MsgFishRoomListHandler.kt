package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.actor.PlayerActor
import game.proto.FishRoomListReq

/*
 功能：接收查询指定捕鱼场次的活跃房间列表请求。
 */
class MsgFishRoomListHandler : AbsPlayerRequestHandler<PlayerActor, FishRoomListReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, fishRoomListReq: FishRoomListReq) {
        fishService.handleFishRoomList(playerActor, fishRoomListReq)
    }
}
