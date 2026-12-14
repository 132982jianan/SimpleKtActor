package game.center.modules.actorHandler

import game.center.modules.friend.actor.FriendManagerActor
import game.center.modules.friend.FriendService
import game.center.modules.friend.actor.FriendManagerActorId
import game.center.modules.friend.actor.FriendManagerActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterFriendRecommendAnswer
import game.rpc.proto.CenterFriendRecommendAsk
import game.rpc.proto.CenterFriendSearchAnswer
import game.rpc.proto.CenterFriendSearchAsk

/*
 功能：FriendManagerActor 的消息注册入口。
 */
class FriendManagerActorHandler : IActorHandler {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<FriendManagerActorId, FriendManagerActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.FriendManagerActor）获取推荐好友。
            protoRequestSpawn<CenterFriendRecommendAsk, CenterFriendRecommendAnswer> { actor, _ ->
                if (!actor.hasState()) {
                    actor.state = FriendManagerActorState()
                }
                val response = friendService.handleFriendRecommend(playerId)
                CenterFriendRecommendAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.FriendManagerActor）精准搜索玩家。
            protoRequestSpawn<CenterFriendSearchAsk, CenterFriendSearchAnswer> { actor, _ ->
                if (!actor.hasState()) {
                    actor.state = FriendManagerActorState()
                }
                val response = friendService.handleFriendSearch(playerId, request)
                CenterFriendSearchAnswer.newBuilder().setResponse(response).build()
            }
        }
    }
}
