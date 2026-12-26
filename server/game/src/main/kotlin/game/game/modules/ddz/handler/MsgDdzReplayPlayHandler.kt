package game.game.modules.ddz.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.ddz.DdzService
import game.game.modules.player.actor.PlayerActor
import game.proto.DdzReplayPlayReq

/*
 功能：接收拉取单局斗地主明牌完整回放请求。
 */
class MsgDdzReplayPlayHandler : AbsPlayerRequestHandler<PlayerActor, DdzReplayPlayReq>() {
    private val ddzService: DdzService
        get() = SingletonFactory.getInst(DdzService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, ddzReplayPlayReq: DdzReplayPlayReq) {
        ddzService.handleDdzReplayPlay(playerActor, ddzReplayPlayReq)
    }
}
