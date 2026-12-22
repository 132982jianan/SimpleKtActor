package game.game.modules.friend.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.friend.FriendService
import game.game.modules.player.model.Player
import game.proto.FriendApplyListReq

/*
 功能：接收获取好友申请列表请求。
 */
class MsgFriendApplyListHandler : AbsPlayerRequestHandler<Player, FriendApplyListReq>() {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    override suspend fun handlePlayerRequest(player: Player, friendApplyListReq: FriendApplyListReq) {
        friendService.handleFriendApplyList(player)
    }
}
