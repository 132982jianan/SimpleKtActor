package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildHandleApplyReq

/*
 功能：接收审批入会申请请求。
 */
class MsgGuildHandleApplyHandler : AbsPlayerRequestHandler<PlayerActor, GuildHandleApplyReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildHandleApplyReq: GuildHandleApplyReq) {
        guildService.handleGuildHandleApply(playerActor, guildHandleApplyReq)
    }
}
