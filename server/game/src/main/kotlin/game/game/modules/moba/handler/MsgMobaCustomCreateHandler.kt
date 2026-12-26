package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaCustomCreateReq

/*
 功能：接收创建好友约战备战厅请求。
 */
class MsgMobaCustomCreateHandler : AbsPlayerRequestHandler<PlayerActor, MobaCustomCreateReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaCustomCreateReq: MobaCustomCreateReq) {
        mobaService.handleCustomCreate(playerActor, mobaCustomCreateReq)
    }
}
