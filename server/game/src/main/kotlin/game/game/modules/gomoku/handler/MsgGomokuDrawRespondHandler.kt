package game.game.modules.gomoku.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.gomoku.GomokuService
import game.game.modules.player.actor.PlayerActor
import game.proto.GomokuDrawRespondReq

/*
 功能：接收五子棋回应求和请求。
 */
class MsgGomokuDrawRespondHandler : AbsPlayerRequestHandler<PlayerActor, GomokuDrawRespondReq>() {
    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, gomokuDrawRespondReq: GomokuDrawRespondReq) {
        gomokuService.handleGomokuDrawRespond(playerActor, gomokuDrawRespondReq)
    }
}
