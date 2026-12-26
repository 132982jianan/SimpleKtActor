package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildTransferReq

/*
 功能：接收转让会长请求。
 */
class MsgGuildTransferHandler : AbsPlayerRequestHandler<PlayerActor, GuildTransferReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildTransferReq: GuildTransferReq) {
        guildService.handleGuildTransfer(playerActor, guildTransferReq)
    }
}
