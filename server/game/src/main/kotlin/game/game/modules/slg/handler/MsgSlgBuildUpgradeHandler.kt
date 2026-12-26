package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgBuildUpgradeReq

/*
 功能：接收客户端 发起内城建筑升级 请求并交由 SlgService 处理。
 */
class MsgSlgBuildUpgradeHandler : AbsPlayerRequestHandler<PlayerActor, SlgBuildUpgradeReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgBuildUpgradeReq: SlgBuildUpgradeReq) {
        slgService.handleBuildUpgrade(playerActor, slgBuildUpgradeReq)
    }
}
