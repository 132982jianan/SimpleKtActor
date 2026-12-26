package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgKvkEnterReq

/*
 功能：接收客户端 传送进入跨服 KvK 战场 请求并交由 SlgService 处理。
 */
class MsgSlgKvkEnterHandler : AbsPlayerRequestHandler<PlayerActor, SlgKvkEnterReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgKvkEnterReq: SlgKvkEnterReq) {
        slgService.handleKvkEnter(playerActor)
    }
}
