package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgFormationSaveReq

/*
 功能：接收客户端 保存英雄带兵预设编队 请求并交由 SlgService 处理。
 */
class MsgSlgFormationSaveHandler : AbsPlayerRequestHandler<Player, SlgFormationSaveReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgFormationSaveReq: SlgFormationSaveReq) {
        slgService.handleFormationSave(player, slgFormationSaveReq)
    }
}
