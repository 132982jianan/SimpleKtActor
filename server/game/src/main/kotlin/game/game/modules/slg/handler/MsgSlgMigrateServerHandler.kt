package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgMigrateServerReq

/*
 功能：接收客户端 执行永久迁服（1服/2服/3服互迁） 请求并交由 SlgService 处理。
 */
class MsgSlgMigrateServerHandler : AbsPlayerRequestHandler<Player, SlgMigrateServerReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgMigrateServerReq: SlgMigrateServerReq) {
        slgService.handleMigrateServer(player, slgMigrateServerReq)
    }
}
