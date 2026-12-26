package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaCustomJoinReq

/*
 功能：接收接受邀请或凭房号加入好友约战房请求。
 */
class MsgMobaCustomJoinHandler : AbsPlayerRequestHandler<PlayerActor, MobaCustomJoinReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaCustomJoinReq: MobaCustomJoinReq) {
        mobaService.handleCustomJoin(playerActor, mobaCustomJoinReq)
    }
}
