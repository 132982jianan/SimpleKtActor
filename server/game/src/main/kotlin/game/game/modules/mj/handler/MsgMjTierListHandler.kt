package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.actor.PlayerActor
import game.proto.MjTierListReq

/*
 功能：接收查询麻将场次配置列表与当前排队人数请求。
 */
class MsgMjTierListHandler : AbsPlayerRequestHandler<PlayerActor, MjTierListReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mjTierListReq: MjTierListReq) {
        mjService.handleMjTierList(playerActor)
    }
}
