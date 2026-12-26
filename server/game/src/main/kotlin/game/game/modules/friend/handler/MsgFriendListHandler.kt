package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.actor.PlayerActor
import game.proto.FriendListReq

/*
 功能：接收获取好友列表请求。
 */
class MsgFriendListHandler : AbsPlayerRequestHandler<PlayerActor, FriendListReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, friendListReq: FriendListReq) {
        friendService.handleFriendList(playerActor)
    }
}
