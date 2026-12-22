package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaModeInfoReq

/*
 功能：接收查询英雄峡谷模式配置、今日人机奖豆余次与排队人数请求。
 */
class MsgMobaModeInfoHandler : AbsPlayerRequestHandler<Player, MobaModeInfoReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaModeInfoReq: MobaModeInfoReq) {
        mobaService.handleModeInfo(player)
    }
}
