package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgMarchRecallReq

/*
 功能：接收客户端 撤军或战中脱离战斗 请求并交由 SlgService 处理。
 */
class MsgSlgMarchRecallHandler : AbsPlayerRequestHandler<PlayerActor, SlgMarchRecallReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgMarchRecallReq: SlgMarchRecallReq) {
        slgService.handleMarchRecall(playerActor, slgMarchRecallReq)
    }
}
