package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgGuildHelpListReq

/*
 功能：接收客户端 查询联盟待帮助队列列表 请求并交由 SlgService 处理。
 */
class MsgSlgGuildHelpListHandler : AbsPlayerRequestHandler<PlayerActor, SlgGuildHelpListReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgGuildHelpListReq: SlgGuildHelpListReq) {
        slgService.handleGuildHelpList(playerActor)
    }
}
