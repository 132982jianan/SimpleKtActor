package game.game.modules.gomoku.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.gomoku.GomokuService
import game.game.modules.player.model.Player
import game.proto.GomokuMoveReq

/*
 功能：接收五子棋落子请求。
 */
class MsgGomokuMoveHandler : AbsPlayerRequestHandler<Player, GomokuMoveReq>() {
    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    override suspend fun handlePlayerRequest(player: Player, gomokuMoveReq: GomokuMoveReq) {
        gomokuService.handleGomokuMove(player, gomokuMoveReq)
    }
}
