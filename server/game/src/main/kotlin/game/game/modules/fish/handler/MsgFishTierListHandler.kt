package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.model.Player
import game.proto.FishTierListReq

/*
 功能：接收查询捕鱼场次列表与各场次活跃房间/人数概览请求。
 */
class MsgFishTierListHandler : AbsPlayerRequestHandler<Player, FishTierListReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(player: Player, fishTierListReq: FishTierListReq) {
        fishService.handleFishTierList(player)
    }
}
