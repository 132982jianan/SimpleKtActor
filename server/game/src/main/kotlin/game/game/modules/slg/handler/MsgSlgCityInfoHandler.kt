package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgCityInfoReq

/*
 功能：接收客户端 查询 SLG 内城全量快照 请求并交由 SlgService 处理。
 */
class MsgSlgCityInfoHandler : AbsPlayerRequestHandler<PlayerActor, SlgCityInfoReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgCityInfoReq: SlgCityInfoReq) {
        slgService.handleCityInfo(playerActor)
    }
}
