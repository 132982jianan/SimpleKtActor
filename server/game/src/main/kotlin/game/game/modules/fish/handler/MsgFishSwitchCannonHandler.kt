package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.actor.PlayerActor
import game.proto.FishSwitchCannonReq

/*
 功能：接收在座玩家切换炮台倍率请求。
 */
class MsgFishSwitchCannonHandler : AbsPlayerRequestHandler<PlayerActor, FishSwitchCannonReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, fishSwitchCannonReq: FishSwitchCannonReq) {
        fishService.handleFishSwitchCannon(playerActor, fishSwitchCannonReq)
    }
}
