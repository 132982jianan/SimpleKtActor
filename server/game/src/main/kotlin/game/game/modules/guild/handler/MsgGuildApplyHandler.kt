package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.model.Player
import game.proto.GuildApplyReq

/*
 功能：接收申请加入公会请求。
 */
class MsgGuildApplyHandler : AbsPlayerRequestHandler<Player, GuildApplyReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(player: Player, guildApplyReq: GuildApplyReq) {
        guildService.handleGuildApply(player, guildApplyReq)
    }
}
