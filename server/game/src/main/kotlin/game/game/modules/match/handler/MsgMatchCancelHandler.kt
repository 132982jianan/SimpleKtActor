package game.game.modules.match.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.match.MatchService
import game.game.modules.player.model.Player
import game.proto.MatchCancelReq

/*
 功能：接收取消快速匹配请求。
 */
class MsgMatchCancelHandler : AbsPlayerRequestHandler<Player, MatchCancelReq>() {
    private val matchService: MatchService
        get() = SingletonFactory.getInst(MatchService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: MatchCancelReq) {
        matchService.handleMatchCancel(player)
    }
}
