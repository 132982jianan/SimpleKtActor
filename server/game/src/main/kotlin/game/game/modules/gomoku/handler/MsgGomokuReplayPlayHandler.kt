package game.game.modules.gomoku.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.gomoku.GomokuService
import game.game.modules.player.actor.PlayerActor
import game.proto.GomokuReplayPlayReq

/*
 功能：接收五子棋单局完整棋谱播放请求。
 */
class MsgGomokuReplayPlayHandler : AbsPlayerRequestHandler<PlayerActor, GomokuReplayPlayReq>() {
    private val gomokuService: GomokuService
        get() = SingletonFactory.getInst(GomokuService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, gomokuReplayPlayReq: GomokuReplayPlayReq) {
        gomokuService.handleGomokuReplayPlay(playerActor, gomokuReplayPlayReq)
    }
}
