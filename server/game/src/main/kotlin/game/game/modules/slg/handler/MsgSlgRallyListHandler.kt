package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgRallyListReq

/*
 功能：接收客户端 查询本联盟活跃集结列表 请求并交由 SlgService 处理。
 */
class MsgSlgRallyListHandler : AbsPlayerRequestHandler<PlayerActor, SlgRallyListReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgRallyListReq: SlgRallyListReq) {
        slgService.handleRallyList(playerActor)
    }
}
