package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaCustomSwitchSeatReq

/*
 功能：接收好友约战房内自由切换蓝红阵营席位请求。
 */
class MsgMobaCustomSwitchSeatHandler : AbsPlayerRequestHandler<PlayerActor, MobaCustomSwitchSeatReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaCustomSwitchSeatReq: MobaCustomSwitchSeatReq) {
        mobaService.handleCustomSwitchSeat(playerActor, mobaCustomSwitchSeatReq)
    }
}
