package game.game.modules.moba.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.moba.MobaService
import game.game.modules.player.model.Player
import game.proto.MobaCustomSettingReq

/*
 功能：接收房主调整约战房 AI 难度、踢人或移交房主请求。
 */
class MsgMobaCustomSettingHandler : AbsPlayerRequestHandler<Player, MobaCustomSettingReq>() {
    private val mobaService: MobaService
        get() = SingletonFactory.getInst(MobaService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mobaCustomSettingReq: MobaCustomSettingReq) {
        mobaService.handleCustomSetting(player, mobaCustomSettingReq)
    }
}
