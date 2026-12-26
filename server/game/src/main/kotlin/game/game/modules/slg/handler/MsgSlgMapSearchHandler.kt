package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgMapSearchReq

/*
 功能：接收客户端 雷达一键搜索大地图目标 请求并交由 SlgService 处理。
 */
class MsgSlgMapSearchHandler : AbsPlayerRequestHandler<PlayerActor, SlgMapSearchReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgMapSearchReq: SlgMapSearchReq) {
        slgService.handleMapSearch(playerActor, slgMapSearchReq)
    }
}
