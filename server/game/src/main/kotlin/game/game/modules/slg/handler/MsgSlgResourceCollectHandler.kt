package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgResourceCollectReq

/*
 功能：接收客户端 收取内城资源田累计产出 请求并交由 SlgService 处理。
 */
class MsgSlgResourceCollectHandler : AbsPlayerRequestHandler<Player, SlgResourceCollectReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgResourceCollectReq: SlgResourceCollectReq) {
        slgService.handleResourceCollect(player, slgResourceCollectReq)
    }
}
