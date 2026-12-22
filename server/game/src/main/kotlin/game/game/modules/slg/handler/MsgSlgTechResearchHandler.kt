package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgTechResearchReq

/*
 功能：接收客户端 发起学院科技研究 请求并交由 SlgService 处理。
 */
class MsgSlgTechResearchHandler : AbsPlayerRequestHandler<Player, SlgTechResearchReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgTechResearchReq: SlgTechResearchReq) {
        slgService.handleTechResearch(player, slgTechResearchReq)
    }
}
