package game.game.modules.gomoku.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.gomoku.GomokuService
import game.game.modules.player.model.Player
import game.proto.GomokuResignReq

/*
 功能：接收五子棋认输请求。
 */
class MsgGomokuResignHandler : AbsPlayerRequestHandler<Player, GomokuResignReq>() {
    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    override suspend fun handlePlayerRequest(player: Player, gomokuResignReq: GomokuResignReq) {
        gomokuService.handleGomokuResign(player)
    }
}
