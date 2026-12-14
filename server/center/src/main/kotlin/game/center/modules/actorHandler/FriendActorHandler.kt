package game.center.modules.actorHandler

import game.center.modules.chat.actor.ChatActor
import game.center.modules.friend.actor.FriendActor
import game.center.modules.friend.actor.FriendManagerActor
import game.center.modules.friend.FriendService
import game.center.modules.friend.actor.FriendActorId
import game.center.modules.friend.actor.FriendActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterFriendApplyAnswer
import game.rpc.proto.CenterFriendApplyAsk
import game.rpc.proto.CenterFriendApplyListAnswer
import game.rpc.proto.CenterFriendApplyListAsk
import game.rpc.proto.CenterFriendClaimGiftAnswer
import game.rpc.proto.CenterFriendClaimGiftAsk
import game.rpc.proto.CenterFriendDeleteAnswer
import game.rpc.proto.CenterFriendDeleteAsk
import game.rpc.proto.CenterFriendHandleApplyAnswer
import game.rpc.proto.CenterFriendHandleApplyAsk
import game.rpc.proto.CenterFriendListAnswer
import game.rpc.proto.CenterFriendListAsk
import game.rpc.proto.CenterFriendOneKeyClaimAnswer
import game.rpc.proto.CenterFriendOneKeyClaimAsk
import game.rpc.proto.CenterFriendOneKeySendAnswer
import game.rpc.proto.CenterFriendOneKeySendAsk
import game.rpc.proto.CenterFriendSendGiftAnswer
import game.rpc.proto.CenterFriendSendGiftAsk
import game.rpc.proto.FriendInternalSyncAnswer
import game.rpc.proto.FriendInternalSyncAsk
import game.rpc.proto.FriendRelationSnapshotAnswer
import game.rpc.proto.FriendRelationSnapshotAsk

/*
 功能：FriendActor 的消息注册入口。
 */
class FriendActorHandler : IActorHandler {
    private val friendService: FriendService
        get() = SingletonFactory.getInst(FriendService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<FriendActorId, FriendActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.FriendActor）发起好友申请。
            protoRequestSpawn<CenterFriendApplyAsk, CenterFriendApplyAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                val response = friendService.handleFriendApply(actor.state, request)
                CenterFriendApplyAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）获取好友申请列表。
            protoRequestSpawn<CenterFriendApplyListAsk, CenterFriendApplyListAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                val response = friendService.handleFriendApplyList(actor.state)
                CenterFriendApplyListAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）删除好友。
            protoRequestSpawn<CenterFriendDeleteAsk, CenterFriendDeleteAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                val response = friendService.handleFriendDelete(actor.state, request)
                CenterFriendDeleteAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）审批好友申请。
            protoRequestSpawn<CenterFriendHandleApplyAsk, CenterFriendHandleApplyAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                val response = friendService.handleFriendApplyDecision(actor.state, request)
                CenterFriendHandleApplyAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）获取好友列表。
            protoRequestSpawn<CenterFriendListAsk, CenterFriendListAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                val response = friendService.handleFriendList(actor.state)
                CenterFriendListAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（经 Game 转发）向指定好友送豆，校验当日送礼额度及是否已向对方送过。
            protoRequestSpawn<CenterFriendSendGiftAsk, CenterFriendSendGiftAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                friendService.handleSendGift(actor.state, targetPlayerId)
            }

            //功能：（经 Game 转发）领取指定好友的待领礼物，返回领取份数，供 Game 计算并发放豆子。
            protoRequestSpawn<CenterFriendClaimGiftAsk, CenterFriendClaimGiftAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                friendService.handleClaimGift(actor.state, fromPlayerId)
            }

            //功能：（经 Game 转发）在当日领取额度内批量收礼，返回本次领取份数和当日累计次数。
            protoRequestSpawn<CenterFriendOneKeyClaimAsk, CenterFriendOneKeyClaimAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                friendService.handleOneKeyClaim(actor.state)
            }

            //功能：（经 Game 转发）按本次可送数量和当日限额，向尚未送过礼的好友批量送豆。
            protoRequestSpawn<CenterFriendOneKeySendAsk, CenterFriendOneKeySendAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                friendService.handleOneKeySend(actor.state, maxSendCount)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.FriendActor / Center.FriendActorManager -> Center.FriendActor）将对端的好友申请、审批、删除或送礼变更同步到本玩家的好友记录。
            protoRequestSpawn<FriendInternalSyncAsk, FriendInternalSyncAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                val applied = friendService.handleFriendInternalSync(actor.state, this)
                FriendInternalSyncAnswer.newBuilder().setOk(applied).build()
            }

            //功能：（Center.FriendManagerActor 或 Center.ChatActor -> Center.FriendActor）返回好友和双向待审批申请的 ID，供好友推荐过滤及私聊关系校验使用。
            protoRequestSpawn<FriendRelationSnapshotAsk, FriendRelationSnapshotAnswer> { actor, spawning ->
                friendService.loadFriendStateIfNeeded(actor, spawning)
                friendService.handleFriendRelationSnapshot(actor.state)
            }
        }
    }
}
