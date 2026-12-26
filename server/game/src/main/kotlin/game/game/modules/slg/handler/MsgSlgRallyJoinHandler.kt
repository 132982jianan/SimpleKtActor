package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgRallyJoinReq

/*
 功能：接收客户端 派兵加入联盟集结 请求并交由 SlgService 处理。
 */
class MsgSlgRallyJoinHandler : AbsPlayerRequestHandler<PlayerActor, SlgRallyJoinReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgRallyJoinReq: SlgRallyJoinReq) {
        slgService.handleRallyJoin(playerActor, slgRallyJoinReq)
    }
}
