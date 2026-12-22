package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgBuildUpgradeReq

/*
 功能：接收客户端 发起内城建筑升级 请求并交由 SlgService 处理。
 */
class MsgSlgBuildUpgradeHandler : AbsPlayerRequestHandler<Player, SlgBuildUpgradeReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgBuildUpgradeReq: SlgBuildUpgradeReq) {
        slgService.handleBuildUpgrade(player, slgBuildUpgradeReq)
    }
}
