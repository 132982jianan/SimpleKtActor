package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.model.Player
import game.proto.DdzTierListReq

/*
 功能：接收查询斗地主场次列表与各场当前排队人数的请求。
 */
class MsgDdzTierListHandler : AbsPlayerRequestHandler<Player, DdzTierListReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ddzTierListReq: DdzTierListReq) {
        ddzService.handleDdzTierList(player)
    }
}
