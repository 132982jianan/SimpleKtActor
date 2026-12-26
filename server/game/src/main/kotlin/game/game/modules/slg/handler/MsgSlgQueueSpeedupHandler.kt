package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgQueueSpeedupReq

/*
 功能：接收客户端 使用加速道具缩短队列时间 请求并交由 SlgService 处理。
 */
class MsgSlgQueueSpeedupHandler : AbsPlayerRequestHandler<PlayerActor, SlgQueueSpeedupReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgQueueSpeedupReq: SlgQueueSpeedupReq) {
        slgService.handleQueueSpeedup(playerActor, slgQueueSpeedupReq)
    }
}
