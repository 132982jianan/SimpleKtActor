package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaPickHeroReq

/*
 功能：接收盲选阶段选择英雄、切换召唤师技能或确认锁定请求。
 */
class MsgMobaPickHeroHandler : AbsPlayerRequestHandler<Player, MobaPickHeroReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaPickHeroReq: MobaPickHeroReq) {
        mobaService.handlePickHero(player, mobaPickHeroReq)
    }
}
