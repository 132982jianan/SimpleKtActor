package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.actor.PlayerActor
import game.proto.MobaFrameInputReq

/*
 功能：接收局内确定性帧同步操作指令请求。
 */
class MsgMobaFrameInputHandler : AbsPlayerRequestHandler<PlayerActor, MobaFrameInputReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mobaFrameInputReq: MobaFrameInputReq) {
        mobaService.handleFrameInput(playerActor, mobaFrameInputReq)
    }
}
