package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaReportResultReq

/*
 功能：接收客户端终局战果与 KDA 明细上报请求。
 */
class MsgMobaReportResultHandler : AbsPlayerRequestHandler<PlayerActor, MobaReportResultReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaReportResultReq: MobaReportResultReq) {
        mobaService.handleReportResult(playerActor, mobaReportResultReq)
    }
}
