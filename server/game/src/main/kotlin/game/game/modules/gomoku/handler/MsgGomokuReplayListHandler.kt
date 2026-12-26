package game.game.modules.gomoku.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.gomoku.GomokuService
import game.game.modules.player.actor.PlayerActor
import game.proto.GomokuReplayListReq

/*
 功能：接收五子棋历史棋谱摘要列表请求。
 */
class MsgGomokuReplayListHandler : AbsPlayerRequestHandler<PlayerActor, GomokuReplayListReq>() {
    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, gomokuReplayListReq: GomokuReplayListReq) {
        gomokuService.handleGomokuReplayList(playerActor)
    }
}
