package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.actor.PlayerActor
import game.proto.FishSitDownReq

/*
 功能：接收玩家点击空位入座、一键入座或换座请求。
 */
class MsgFishSitDownHandler : AbsPlayerRequestHandler<PlayerActor, FishSitDownReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, fishSitDownReq: FishSitDownReq) {
        fishService.handleFishSitDown(playerActor, fishSitDownReq)
    }
}
