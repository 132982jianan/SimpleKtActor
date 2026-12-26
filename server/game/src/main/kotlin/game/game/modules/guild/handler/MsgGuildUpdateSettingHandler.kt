package game.game.modules.guild.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.guild.GuildService
import game.game.modules.player.actor.PlayerActor
import game.proto.GuildUpdateSettingReq

/*
 功能：接收修改公会设置请求。
 */
class MsgGuildUpdateSettingHandler : AbsPlayerRequestHandler<PlayerActor, GuildUpdateSettingReq>() {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, guildUpdateSettingReq: GuildUpdateSettingReq) {
        guildService.handleGuildUpdateSetting(playerActor, guildUpdateSettingReq)
    }
}
