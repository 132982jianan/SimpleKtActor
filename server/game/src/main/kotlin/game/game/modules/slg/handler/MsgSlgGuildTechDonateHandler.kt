package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgGuildTechDonateReq

/*
 功能：接收客户端 联盟科技捐献 请求并交由 SlgService 处理。
 */
class MsgSlgGuildTechDonateHandler : AbsPlayerRequestHandler<PlayerActor, SlgGuildTechDonateReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgGuildTechDonateReq: SlgGuildTechDonateReq) {
        slgService.handleGuildTechDonate(playerActor, slgGuildTechDonateReq)
    }
}
