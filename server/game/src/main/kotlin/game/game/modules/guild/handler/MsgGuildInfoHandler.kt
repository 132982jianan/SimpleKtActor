package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.model.Player
import game.proto.GuildInfoReq

/*
 功能：接收查询我的公会详情请求。
 */
class MsgGuildInfoHandler : AbsPlayerRequestHandler<Player, GuildInfoReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(player: Player, guildInfoReq: GuildInfoReq) {
        guildService.handleGuildInfo(player)
    }
}
