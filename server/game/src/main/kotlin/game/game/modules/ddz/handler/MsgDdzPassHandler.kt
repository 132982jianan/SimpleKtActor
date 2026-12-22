package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.model.Player
import game.proto.DdzPassReq

/*
 功能：接收斗地主不出/过牌请求。
 */
class MsgDdzPassHandler : AbsPlayerRequestHandler<Player, DdzPassReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ddzPassReq: DdzPassReq) {
        ddzService.handleDdzPass(player)
    }
}
