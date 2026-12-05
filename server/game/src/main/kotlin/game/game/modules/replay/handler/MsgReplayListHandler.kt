package game.game.modules.replay.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.replay.ReplayService
import game.proto.ReplayListReq

/*
 功能：接收当前玩家查看近期对局历史的请求。
 */
class MsgReplayListHandler : AbsPlayerRequestHandler<Player, ReplayListReq>() {
    private val replayService: ReplayService
        get() = SingletonFactory.getInst(ReplayService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: ReplayListReq) {
        replayService.handleReplayList(player)
    }
}
