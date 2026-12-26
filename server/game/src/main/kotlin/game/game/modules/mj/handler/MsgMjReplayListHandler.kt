package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjReplayListReq

/*
 功能：接收查询本人最近 72 逻辑小时麻将历史摘要请求。
 */
class MsgMjReplayListHandler : AbsPlayerRequestHandler<PlayerActor, MjReplayListReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjReplayListReq: MjReplayListReq) {
        mjService.handleMjReplayList(playerActor)
    }
}
