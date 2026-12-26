package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildListReq

/*
 功能：接收获取公会列表或搜索请求。
 */
class MsgGuildListHandler : AbsPlayerRequestHandler<PlayerActor, GuildListReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildListReq: GuildListReq) {
        guildService.handleGuildList(playerActor, guildListReq)
    }
}
