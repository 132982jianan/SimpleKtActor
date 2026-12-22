package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.model.Player
import game.proto.FishLeaveRoomReq

/*
 功能：接收玩家退出捕鱼房间请求（在座时同步结清托管子弹与收益）。
 */
class MsgFishLeaveRoomHandler : AbsPlayerRequestHandler<Player, FishLeaveRoomReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(player: Player, fishLeaveRoomReq: FishLeaveRoomReq) {
        fishService.handleFishLeaveRoom(player)
    }
}
