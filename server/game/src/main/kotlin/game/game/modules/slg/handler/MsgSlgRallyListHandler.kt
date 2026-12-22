package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgRallyListReq

/*
 功能：接收客户端 查询本联盟活跃集结列表 请求并交由 SlgService 处理。
 */
class MsgSlgRallyListHandler : AbsPlayerRequestHandler<Player, SlgRallyListReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgRallyListReq: SlgRallyListReq) {
        slgService.handleRallyList(player)
    }
}
