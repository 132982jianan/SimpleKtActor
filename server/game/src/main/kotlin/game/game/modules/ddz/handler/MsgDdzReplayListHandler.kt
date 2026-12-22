package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.model.Player
import game.proto.DdzReplayListReq

/*
 功能：接收查询本人最近 72 小时斗地主对局历史摘要请求。
 */
class MsgDdzReplayListHandler : AbsPlayerRequestHandler<Player, DdzReplayListReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(player: Player, ddzReplayListReq: DdzReplayListReq) {
        ddzService.handleDdzReplayList(player)
    }
}
