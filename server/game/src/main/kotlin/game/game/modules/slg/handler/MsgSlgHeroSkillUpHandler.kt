package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgHeroSkillUpReq

/*
 功能：接收客户端 英雄技能升级 请求并交由 SlgService 处理。
 */
class MsgSlgHeroSkillUpHandler : AbsPlayerRequestHandler<PlayerActor, SlgHeroSkillUpReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgHeroSkillUpReq: SlgHeroSkillUpReq) {
        slgService.handleHeroSkillUp(playerActor, slgHeroSkillUpReq)
    }
}
