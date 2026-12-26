package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgRallyCreateReq

/*
 功能：接收客户端 发起联盟集结 请求并交由 SlgService 处理。
 */
class MsgSlgRallyCreateHandler : AbsPlayerRequestHandler<PlayerActor, SlgRallyCreateReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgRallyCreateReq: SlgRallyCreateReq) {
        slgService.handleRallyCreate(playerActor, slgRallyCreateReq)
    }
}
