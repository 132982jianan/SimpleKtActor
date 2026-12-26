package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendApplyListReq

/*
 功能：接收获取好友申请列表请求。
 */
class MsgFriendApplyListHandler : AbsPlayerRequestHandler<PlayerActor, FriendApplyListReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendApplyListReq: FriendApplyListReq) {
        friendService.handleFriendApplyList(playerActor)
    }
}
