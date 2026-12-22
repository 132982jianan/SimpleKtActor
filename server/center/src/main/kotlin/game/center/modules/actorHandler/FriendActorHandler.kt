package game.center.modules.actorHandler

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
            protoRequestSpawn<CenterFriendApplyAsk, CenterFriendApplyAnswer> { actor ->
                friendService.handleFriendApply(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）获取好友申请列表。
            protoRequestSpawn<CenterFriendApplyListAsk, CenterFriendApplyListAnswer> { actor ->
                friendService.handleFriendApplyList(actor)
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）删除好友。
            protoRequestSpawn<CenterFriendDeleteAsk, CenterFriendDeleteAnswer> { actor ->
                friendService.handleFriendDelete(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）审批好友申请。
            protoRequestSpawn<CenterFriendHandleApplyAsk, CenterFriendHandleApplyAnswer> { actor ->
                friendService.handleFriendApplyDecision(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）获取好友列表。
            protoRequestSpawn<CenterFriendListAsk, CenterFriendListAnswer> { actor ->
                friendService.handleFriendList(actor)
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）向指定好友送豆，校验当日送礼额度及是否已向对方送过。
            protoRequestSpawn<CenterFriendSendGiftAsk, CenterFriendSendGiftAnswer> { actor ->
                friendService.handleSendGift(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）领取指定好友的待领礼物，返回领取份数，供 Game 计算并发放豆子。
            protoRequestSpawn<CenterFriendClaimGiftAsk, CenterFriendClaimGiftAnswer> { actor ->
                friendService.handleClaimGift(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）在当日领取额度内批量收礼，返回本次领取份数和当日累计次数。
            protoRequestSpawn<CenterFriendOneKeyClaimAsk, CenterFriendOneKeyClaimAnswer> { actor ->
                friendService.handleOneKeyClaim(actor)
            }

            //功能：（Game.PlayerActor -> Center.FriendActor）按本次可送数量和当日限额，向尚未送过礼的好友批量送豆。
            protoRequestSpawn<CenterFriendOneKeySendAsk, CenterFriendOneKeySendAnswer> { actor ->
                friendService.handleOneKeySend(actor, this)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.FriendActor / Center.FriendActorManager -> Center.FriendActor）将对端的好友申请、审批、删除或送礼变更同步到本玩家的好友记录。
            protoRequestSpawn<FriendInternalSyncAsk, FriendInternalSyncAnswer> { actor ->
                friendService.handleFriendInternalSync(actor, this)
            }

            //功能：（Center.FriendManagerActor 或 Center.ChatActor -> Center.FriendActor）返回好友和双向待审批申请的 ID，供好友推荐过滤及私聊关系校验使用。
            protoRequestSpawn<FriendRelationSnapshotAsk, FriendRelationSnapshotAnswer> { actor ->
                friendService.handleFriendRelationSnapshot(actor)
            }
        }
    }
}
