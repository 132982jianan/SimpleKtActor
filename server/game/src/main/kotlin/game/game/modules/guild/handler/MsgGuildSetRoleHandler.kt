package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildSetRoleReq

/*
 功能：接收设置成员职级请求。
 */
class MsgGuildSetRoleHandler : AbsPlayerRequestHandler<PlayerActor, GuildSetRoleReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildSetRoleReq: GuildSetRoleReq) {
        guildService.handleGuildSetRole(playerActor, guildSetRoleReq)
    }
}
