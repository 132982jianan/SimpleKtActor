package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgMigratePreviewReq

/*
 功能：接收客户端 永久迁服前置条件与可选服预检 请求并交由 SlgService 处理。
 */
class MsgSlgMigratePreviewHandler : AbsPlayerRequestHandler<Player, SlgMigratePreviewReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgMigratePreviewReq: SlgMigratePreviewReq) {
        slgService.handleMigratePreview(player)
    }
}
