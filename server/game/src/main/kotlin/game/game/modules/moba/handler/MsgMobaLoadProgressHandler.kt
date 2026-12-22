package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaLoadProgressReq

/*
 功能：接收 3D 场景加载进度与就绪上报请求。
 */
class MsgMobaLoadProgressHandler : AbsPlayerRequestHandler<Player, MobaLoadProgressReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaLoadProgressReq: MobaLoadProgressReq) {
        mobaService.handleLoadProgress(player, mobaLoadProgressReq)
    }
}
