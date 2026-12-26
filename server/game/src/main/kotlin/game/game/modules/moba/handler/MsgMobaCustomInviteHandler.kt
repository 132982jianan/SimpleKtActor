package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaCustomInviteReq

/*
 功能：接收邀请指定在线好友加入约战房请求。
 */
class MsgMobaCustomInviteHandler : AbsPlayerRequestHandler<PlayerActor, MobaCustomInviteReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaCustomInviteReq: MobaCustomInviteReq) {
        mobaService.handleCustomInvite(playerActor, mobaCustomInviteReq)
    }
}
