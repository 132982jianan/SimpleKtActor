package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgTechResearchReq

/*
 功能：接收客户端 发起学院科技研究 请求并交由 SlgService 处理。
 */
class MsgSlgTechResearchHandler : AbsPlayerRequestHandler<PlayerActor, SlgTechResearchReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgTechResearchReq: SlgTechResearchReq) {
        slgService.handleTechResearch(playerActor, slgTechResearchReq)
    }
}
