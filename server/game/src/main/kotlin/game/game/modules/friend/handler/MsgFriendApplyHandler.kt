package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.model.Player
import game.proto.FriendApplyReq

/*
 功能：接收发起好友申请请求。
 */
class MsgFriendApplyHandler : AbsPlayerRequestHandler<Player, FriendApplyReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(player: Player, friendApplyReq: FriendApplyReq) {
        friendService.handleFriendApply(player, friendApplyReq)
    }
}
