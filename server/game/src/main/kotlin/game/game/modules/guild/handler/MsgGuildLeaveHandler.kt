package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildLeaveReq

/*
 功能：接收主动退出公会请求。
 */
class MsgGuildLeaveHandler : AbsPlayerRequestHandler<PlayerActor, GuildLeaveReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildLeaveReq: GuildLeaveReq) {
        guildService.handleGuildLeave(playerActor)
    }
}
