package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaReplayListReq

/*
 功能：接收查询本人最近 72 小时英雄峡谷对局历史摘要请求。
 */
class MsgMobaReplayListHandler : AbsPlayerRequestHandler<PlayerActor, MobaReplayListReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaReplayListReq: MobaReplayListReq) {
        mobaService.handleReplayList(playerActor)
    }
}
