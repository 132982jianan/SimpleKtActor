package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.model.Player
import game.proto.GuildDisbandReq

/*
 功能：接收解散公会请求。
 */
class MsgGuildDisbandHandler : AbsPlayerRequestHandler<Player, GuildDisbandReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(player: Player, guildDisbandReq: GuildDisbandReq) {
        guildService.handleGuildDisband(player)
    }
}
