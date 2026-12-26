package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildCreateReq

/*
 功能：接收创建公会请求。
 */
class MsgGuildCreateHandler : AbsPlayerRequestHandler<PlayerActor, GuildCreateReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildCreateReq: GuildCreateReq) {
        guildService.handleGuildCreate(playerActor, guildCreateReq)
    }
}
