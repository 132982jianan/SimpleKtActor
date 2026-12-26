package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.actor.PlayerActor
import game.proto.FishJoinRoomReq

/*
 功能：接收快速进房或加入指定捕鱼房间请求（默认进入观战态）。
 */
class MsgFishJoinRoomHandler : AbsPlayerRequestHandler<PlayerActor, FishJoinRoomReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, fishJoinRoomReq: FishJoinRoomReq) {
        fishService.handleFishJoinRoom(playerActor, fishJoinRoomReq)
    }
}
