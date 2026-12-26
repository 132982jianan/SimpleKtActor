package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgGuildHelpClickReq

/*
 功能：接收客户端 发起联盟求助或一键帮助盟友 请求并交由 SlgService 处理。
 */
class MsgSlgGuildHelpClickHandler : AbsPlayerRequestHandler<PlayerActor, SlgGuildHelpClickReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgGuildHelpClickReq: SlgGuildHelpClickReq) {
        slgService.handleGuildHelpClick(playerActor, slgGuildHelpClickReq)
    }
}
