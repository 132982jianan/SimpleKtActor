package game.game.modules.replay.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.replay.ReplayService
import game.proto.ReplayPlayReq

/*
 功能：接收玩家按棋谱 ID 播放一盘对局的请求。
 */
class MsgReplayPlayHandler : AbsPlayerRequestHandler<Player, ReplayPlayReq>() {
    private val replayService: ReplayService
        get() = SingletonFactory.getInst(ReplayService::class.java)

    override suspend fun handlePlayerRequest(player: Player, request: ReplayPlayReq) {
        replayService.handleReplayPlay(player, request)
    }
}
