package game.game.modules.slg.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.player.actor.PlayerActor
import game.game.modules.slg.SlgService
import game.proto.SlgGuildFlagBuildReq

/*
 功能：接收客户端 放置联盟领地旗帜或要塞 请求并交由 SlgService 处理。
 */
class MsgSlgGuildFlagBuildHandler : AbsPlayerRequestHandler<PlayerActor, SlgGuildFlagBuildReq>() {
    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, slgGuildFlagBuildReq: SlgGuildFlagBuildReq) {
        slgService.handleGuildFlagBuild(playerActor, slgGuildFlagBuildReq)
    }
}
