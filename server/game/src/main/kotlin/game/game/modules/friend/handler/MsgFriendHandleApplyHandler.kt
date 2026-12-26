package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendHandleApplyReq

/*
 功能：接收审批好友申请请求。
 */
class MsgFriendHandleApplyHandler : AbsPlayerRequestHandler<PlayerActor, FriendHandleApplyReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendHandleApplyReq: FriendHandleApplyReq) {
        friendService.handleFriendHandleApply(playerActor, friendHandleApplyReq)
    }
}
