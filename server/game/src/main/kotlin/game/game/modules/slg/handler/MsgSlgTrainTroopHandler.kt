package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgTrainTroopReq

/*
 功能：接收客户端 发起兵营训练士兵 请求并交由 SlgService 处理。
 */
class MsgSlgTrainTroopHandler : AbsPlayerRequestHandler<Player, SlgTrainTroopReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgTrainTroopReq: SlgTrainTroopReq) {
        slgService.handleTrainTroop(player, slgTrainTroopReq)
    }
}
