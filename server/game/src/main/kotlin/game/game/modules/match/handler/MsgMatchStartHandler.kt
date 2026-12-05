package game.game.modules.match.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.match.MatchService
import game.game.modules.player.model.Player
import game.proto.MatchStartReq

/*
 功能：接收开始快速匹配请求。
 */
class MsgMatchStartHandler : AbsPlayerRequestHandler<Player, MatchStartReq>() {
    private val matchService: MatchService
        get() = SingletonFactory.getInst(MatchService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: MatchStartReq) {
        matchService.handleMatchStart(player)
    }
}
