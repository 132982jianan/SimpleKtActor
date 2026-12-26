package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaStateHashReq

/*
 功能：接收客户端每 2 秒上报的逻辑核状态哈希抽检请求。
 */
class MsgMobaStateHashHandler : AbsPlayerRequestHandler<PlayerActor, MobaStateHashReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaStateHashReq: MobaStateHashReq) {
        mobaService.handleStateHash(playerActor, mobaStateHashReq)
    }
}
