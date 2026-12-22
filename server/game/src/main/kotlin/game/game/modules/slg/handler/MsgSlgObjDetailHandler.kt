package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.model.Player
import game.game.modules.slg.SlgService
import game.proto.SlgObjDetailReq

/*
 功能：接收客户端 按需查询大地图实体详情 请求并交由 SlgService 处理。
 */
class MsgSlgObjDetailHandler : AbsPlayerRequestHandler<Player, SlgObjDetailReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(player: Player, slgObjDetailReq: SlgObjDetailReq) {
        slgService.handleObjDetail(player, slgObjDetailReq)
    }
}
