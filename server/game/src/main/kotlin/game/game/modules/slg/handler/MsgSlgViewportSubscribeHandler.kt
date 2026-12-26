package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgViewportSubscribeReq

/*
 功能：接收客户端 订阅或更新大地图视口与缩放LOD 请求并交由 SlgService 处理。
 */
class MsgSlgViewportSubscribeHandler : AbsPlayerRequestHandler<PlayerActor, SlgViewportSubscribeReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgViewportSubscribeReq: SlgViewportSubscribeReq) {
        slgService.handleViewportSubscribe(playerActor, slgViewportSubscribeReq)
    }
}
