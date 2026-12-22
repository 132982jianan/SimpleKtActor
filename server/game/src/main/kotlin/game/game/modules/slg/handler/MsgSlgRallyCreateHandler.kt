package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgRallyCreateReq

/*
 功能：接收客户端 发起联盟集结 请求并交由 SlgService 处理。
 */
class MsgSlgRallyCreateHandler : AbsPlayerRequestHandler<Player, SlgRallyCreateReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgRallyCreateReq: SlgRallyCreateReq) {
        slgService.handleRallyCreate(player, slgRallyCreateReq)
    }
}
