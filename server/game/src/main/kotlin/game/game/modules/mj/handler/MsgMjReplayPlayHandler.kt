package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.model.Player
import game.proto.MjReplayPlayReq

/*
 功能：接收拉取单局麻将 4 家明牌完整回放请求。
 */
class MsgMjReplayPlayHandler : AbsPlayerRequestHandler<Player, MjReplayPlayReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mjReplayPlayReq: MjReplayPlayReq) {
        mjService.handleMjReplayPlay(player, mjReplayPlayReq)
    }
}
