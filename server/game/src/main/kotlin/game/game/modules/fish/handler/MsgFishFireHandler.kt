package game.game.modules.fish.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.fish.FishService
import game.game.modules.player.actor.PlayerActor
import game.proto.FishFireReq

/*
 功能：接收在座玩家发射炮弹请求。
 */
class MsgFishFireHandler : AbsPlayerRequestHandler<PlayerActor, FishFireReq>() {
    private val fishService: FishService
        get() = SingletonFactory.getInst(FishService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, fishFireReq: FishFireReq) {
        fishService.handleFishFire(playerActor, fishFireReq)
    }
}
