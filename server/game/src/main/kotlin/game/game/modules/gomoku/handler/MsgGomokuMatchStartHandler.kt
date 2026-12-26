package game.game.modules.gomoku.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.gomoku.GomokuService
import game.game.modules.player.actor.PlayerActor
import game.proto.GomokuMatchStartReq

/*
 功能：接收开始五子棋快速匹配请求。
 */
class MsgGomokuMatchStartHandler : AbsPlayerRequestHandler<PlayerActor, GomokuMatchStartReq>() {
    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, gomokuMatchStartReq: GomokuMatchStartReq) {
        gomokuService.handleGomokuMatchStart(playerActor)
    }
}
