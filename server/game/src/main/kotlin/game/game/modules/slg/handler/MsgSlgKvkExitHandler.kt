package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgKvkExitReq

/*
 功能：接收客户端 主动离开跨服 KvK 战场返回本服 请求并交由 SlgService 处理。
 */
class MsgSlgKvkExitHandler : AbsPlayerRequestHandler<PlayerActor, SlgKvkExitReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgKvkExitReq: SlgKvkExitReq) {
        slgService.handleKvkExit(playerActor)
    }
}
