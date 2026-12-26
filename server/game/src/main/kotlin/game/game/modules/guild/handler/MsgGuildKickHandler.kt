package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildKickReq

/*
 功能：接收踢出公会成员请求。
 */
class MsgGuildKickHandler : AbsPlayerRequestHandler<PlayerActor, GuildKickReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildKickReq: GuildKickReq) {
        guildService.handleGuildKick(playerActor, guildKickReq)
    }
}
