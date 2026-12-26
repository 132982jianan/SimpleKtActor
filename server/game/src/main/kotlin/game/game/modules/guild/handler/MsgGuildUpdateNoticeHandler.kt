package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildUpdateNoticeReq

/*
 功能：接收修改公会公告请求。
 */
class MsgGuildUpdateNoticeHandler : AbsPlayerRequestHandler<PlayerActor, GuildUpdateNoticeReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildUpdateNoticeReq: GuildUpdateNoticeReq) {
        guildService.handleGuildUpdateNotice(playerActor, guildUpdateNoticeReq)
    }
}
