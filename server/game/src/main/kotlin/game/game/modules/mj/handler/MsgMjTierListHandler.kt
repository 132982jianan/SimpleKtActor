package game.game.modules.mj.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mj.MjService
import game.game.modules.player.model.Player
import game.proto.MjTierListReq

/*
 功能：接收查询麻将场次配置列表与当前排队人数请求。
 */
class MsgMjTierListHandler : AbsPlayerRequestHandler<Player, MjTierListReq>() {
    private val mjService: MjService
        get() = SingletonFactory.getInst(MjService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mjTierListReq: MjTierListReq) {
        mjService.handleMjTierList(player)
    }
}
