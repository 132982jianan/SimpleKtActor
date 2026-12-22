package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaSyncFramesReq

/*
 功能：接收断线重连或丢包补帧时的历史稀疏帧分页拉取请求。
 */
class MsgMobaSyncFramesHandler : AbsPlayerRequestHandler<Player, MobaSyncFramesReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaSyncFramesReq: MobaSyncFramesReq) {
        mobaService.handleSyncFrames(player, mobaSyncFramesReq)
    }
}
