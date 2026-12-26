package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.actor.PlayerActor
import game.proto.FishStandUpReq

/*
 功能：接收在座玩家主动离座转为观战请求。
 */
class MsgFishStandUpHandler : AbsPlayerRequestHandler<PlayerActor, FishStandUpReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, fishStandUpReq: FishStandUpReq) {
        fishService.handleFishStandUp(playerActor)
    }
}
