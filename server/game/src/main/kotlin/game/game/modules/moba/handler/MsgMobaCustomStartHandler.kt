package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaCustomStartReq

/*
 功能：接收房主启动好友约战（空位补 AI 进入 25s 盲选）请求。
 */
class MsgMobaCustomStartHandler : AbsPlayerRequestHandler<Player, MobaCustomStartReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaCustomStartReq: MobaCustomStartReq) {
        mobaService.handleCustomStart(player)
    }
}
