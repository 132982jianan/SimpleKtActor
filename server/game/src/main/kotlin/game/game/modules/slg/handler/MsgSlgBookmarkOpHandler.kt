package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgBookmarkOpReq

/*
 功能：接收客户端 坐标书签增删查操作 请求并交由 SlgService 处理。
 */
class MsgSlgBookmarkOpHandler : AbsPlayerRequestHandler<PlayerActor, SlgBookmarkOpReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgBookmarkOpReq: SlgBookmarkOpReq) {
        slgService.handleBookmarkOp(playerActor, slgBookmarkOpReq)
    }
}
