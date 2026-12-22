package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaReplayPlayReq

/*
 功能：接收拉取单局英雄峡谷帧同步完整回放数据请求。
 */
class MsgMobaReplayPlayHandler : AbsPlayerRequestHandler<Player, MobaReplayPlayReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaReplayPlayReq: MobaReplayPlayReq) {
        mobaService.handleReplayPlay(player, mobaReplayPlayReq)
    }
}
