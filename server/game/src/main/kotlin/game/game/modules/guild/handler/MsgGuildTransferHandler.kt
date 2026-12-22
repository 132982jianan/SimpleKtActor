package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.model.Player
import game.proto.GuildTransferReq

/*
 功能：接收转让会长请求。
 */
class MsgGuildTransferHandler : AbsPlayerRequestHandler<Player, GuildTransferReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(player: Player, guildTransferReq: GuildTransferReq) {
        guildService.handleGuildTransfer(player, guildTransferReq)
    }
}
