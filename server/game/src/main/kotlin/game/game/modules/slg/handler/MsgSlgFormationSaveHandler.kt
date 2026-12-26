package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgFormationSaveReq

/*
 功能：接收客户端 保存英雄带兵预设编队 请求并交由 SlgService 处理。
 */
class MsgSlgFormationSaveHandler : AbsPlayerRequestHandler<PlayerActor, SlgFormationSaveReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgFormationSaveReq: SlgFormationSaveReq) {
        slgService.handleFormationSave(playerActor, slgFormationSaveReq)
    }
}
