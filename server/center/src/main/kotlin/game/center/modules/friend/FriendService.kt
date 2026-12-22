package game.center.modules.friend

import game.center.modules.friend.actor.FriendActor
import game.center.modules.friend.actor.FriendManagerActor
import game.center.modules.friend.manager.FriendActorManager
import game.center.modules.friend.manager.FriendQueryManager
import game.center.modules.friend.actor.FriendActorId
import game.center.modules.friend.actor.FriendActorState
import game.center.modules.friend.actor.FriendManagerActorId
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ErrorCode
import game.proto.FriendApplyListResp
import game.proto.FriendApplyReq
import game.proto.FriendApplyResp
import game.proto.FriendDeleteReq
import game.proto.FriendDeleteResp
import game.proto.FriendHandleApplyReq
import game.proto.FriendHandleApplyResp
import game.proto.FriendListResp
import game.proto.FriendRecommendResp
import game.proto.FriendSearchReq
import game.proto.FriendSearchResp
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
import game.rpc.proto.CenterFriendRecommendAnswer
import game.rpc.proto.CenterFriendRecommendAsk
import game.rpc.proto.CenterFriendSearchAnswer
import game.rpc.proto.CenterFriendSearchAsk
import game.rpc.proto.CenterFriendSendGiftAnswer
import game.rpc.proto.CenterFriendSendGiftAsk
import game.rpc.proto.FriendInternalSyncAnswer
import game.rpc.proto.FriendInternalSyncAsk
import game.rpc.proto.FriendRelationSnapshotAnswer

/*
 功能：Center 好友领域的唯一对外服务入口（全 Protobuf 通信）。
 */
object FriendService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 玩家好友关系与送礼 Actor 管理器
    private val friendActorManager: FriendActorManager
        get() = SingletonFactory.getInst(FriendActorManager::class.java)

    // 好友搜索与推荐管理器
    private val friendQueryManager: FriendQueryManager
        get() = SingletonFactory.getInst(FriendQueryManager::class.java)

    /*
     功能：处理好友单人送礼请求。
     */
    suspend fun callFriendActorSendGift(centerFriendSendGiftAsk: CenterFriendSendGiftAsk): CenterFriendSendGiftAnswer {
        return friendActorManager.callFriendActorSendGift(centerFriendSendGiftAsk)
    }

    /*
     功能：处理好友单人领礼请求。
     */
    suspend fun callFriendActorClaimGift(centerFriendClaimGiftAsk: CenterFriendClaimGiftAsk): CenterFriendClaimGiftAnswer {
        return friendActorManager.callFriendActorClaimGift(centerFriendClaimGiftAsk)
    }

    /*
     功能：处理一键领取好友礼物请求。
     */
    suspend fun callFriendActorOneKeyClaim(
        centerFriendOneKeyClaimAsk: CenterFriendOneKeyClaimAsk,
    ): CenterFriendOneKeyClaimAnswer {
        return friendActorManager.callFriendActorOneKeyClaim(centerFriendOneKeyClaimAsk)
    }

    /*
     功能：处理一键赠送好友礼物请求。
     */
    suspend fun callFriendActorOneKeySend(
        centerFriendOneKeySendAsk: CenterFriendOneKeySendAsk,
    ): CenterFriendOneKeySendAnswer {
        return friendActorManager.callFriendActorOneKeySend(centerFriendOneKeySendAsk)
    }

    /*
     功能：查询玩家好友与申请关系快照。
     */
    suspend fun callFriendActorRelationSnapshot(playerId: Long): FriendRelationSnapshotAnswer {
        return friendActorManager.callFriendActorRelationSnapshot(playerId)
    }

    /*
     功能：校验目标玩家和当前关系，向对方发起好友申请。
     */
    suspend fun handleFriendApply(
        friendActor: FriendActor,
        centerFriendApplyAsk: CenterFriendApplyAsk,
    ): CenterFriendApplyAnswer {
        val friendApplyResp = friendActorManager.handleFriendApply(friendActor, centerFriendApplyAsk.request)
        return CenterFriendApplyAnswer.newBuilder().setResponse(friendApplyResp).build()
    }

    /*
     功能：返回收到的好友申请及申请人的资料。
     */
    suspend fun handleFriendApplyList(friendActor: FriendActor): CenterFriendApplyListAnswer {
        val friendApplyListResp = friendActorManager.handleFriendApplyList(friendActor)
        return CenterFriendApplyListAnswer.newBuilder().setResponse(friendApplyListResp).build()
    }

    /*
     功能：解除好友关系并通知对方同步。
     */
    suspend fun handleFriendDelete(
        friendActor: FriendActor,
        centerFriendDeleteAsk: CenterFriendDeleteAsk,
    ): CenterFriendDeleteAnswer {
        val friendDeleteResp = friendActorManager.handleFriendDelete(friendActor, centerFriendDeleteAsk.request)
        return CenterFriendDeleteAnswer.newBuilder().setResponse(friendDeleteResp).build()
    }

    /*
     功能：处理对好友申请的通过或拒绝，并同步双方状态。
     */
    suspend fun handleFriendApplyDecision(
        friendActor: FriendActor,
        centerFriendHandleApplyAsk: CenterFriendHandleApplyAsk,
    ): CenterFriendHandleApplyAnswer {
        val friendHandleApplyResp = friendActorManager.handleFriendApplyDecision(friendActor, centerFriendHandleApplyAsk.request)
        return CenterFriendHandleApplyAnswer.newBuilder().setResponse(friendHandleApplyResp).build()
    }

    /*
     功能：读取好友列表并附上玩家资料和在线状态。
     */
    suspend fun handleFriendList(friendActor: FriendActor): CenterFriendListAnswer {
        val friendListResp = friendActorManager.handleFriendList(friendActor)
        return CenterFriendListAnswer.newBuilder().setResponse(friendListResp).build()
    }

    /*
     功能：根据可推荐玩家和配置数量返回好友候选列表。
     */
    suspend fun handleFriendRecommend(
        friendManagerActor: FriendManagerActor,
        centerFriendRecommendAsk: CenterFriendRecommendAsk,
    ): CenterFriendRecommendAnswer {
        val friendRecommendResp = friendQueryManager.handleFriendRecommend(friendManagerActor, centerFriendRecommendAsk.playerId)
        return CenterFriendRecommendAnswer.newBuilder().setResponse(friendRecommendResp).build()
    }

    /*
     功能：按玩家 ID 或昵称搜索玩家并排除自己。
     */
    suspend fun handleFriendSearch(
        friendManagerActor: FriendManagerActor,
        centerFriendSearchAsk: CenterFriendSearchAsk,
    ): CenterFriendSearchAnswer {
        val friendSearchResp = friendQueryManager.handleFriendSearch(
            friendManagerActor,
            centerFriendSearchAsk.playerId,
            centerFriendSearchAsk.request,
        )
        return CenterFriendSearchAnswer.newBuilder().setResponse(friendSearchResp).build()
    }

    /*
     功能：核对待领礼物及当日额度，返回实际领取数量供 Game 入账。
     */
    suspend fun handleClaimGift(
        friendActor: FriendActor,
        centerFriendClaimGiftAsk: CenterFriendClaimGiftAsk,
    ): CenterFriendClaimGiftAnswer {
        return friendActorManager.handleClaimGift(friendActor, centerFriendClaimGiftAsk.fromPlayerId)
    }

    /*
     功能：在目标玩家的好友 Actor 中应用对端的关系或礼物变更。
     */
    suspend fun handleFriendInternalSync(
        friendActor: FriendActor,
        friendInternalSyncAsk: FriendInternalSyncAsk,
    ): FriendInternalSyncAnswer {
        val applied = friendActorManager.handleInternalSync(friendActor, friendInternalSyncAsk)
        return FriendInternalSyncAnswer.newBuilder().setOk(applied).build()
    }

    /*
     功能：批量领取待收礼物，并受每日领礼额度限制。
     */
    suspend fun handleOneKeyClaim(friendActor: FriendActor): CenterFriendOneKeyClaimAnswer {
        return friendActorManager.handleOneKeyClaim(friendActor)
    }

    /*
     功能：根据当日剩余额度和可支付份数给好友分发送礼。
     */
    suspend fun handleOneKeySend(
        friendActor: FriendActor,
        centerFriendOneKeySendAsk: CenterFriendOneKeySendAsk,
    ): CenterFriendOneKeySendAnswer {
        return friendActorManager.handleOneKeySend(friendActor, centerFriendOneKeySendAsk.maxSendCount)
    }

    /*
     功能：检查好友关系及当日送礼限制，记录赠送并同步收礼方。
     */
    suspend fun handleSendGift(
        friendActor: FriendActor,
        centerFriendSendGiftAsk: CenterFriendSendGiftAsk,
    ): CenterFriendSendGiftAnswer {
        return friendActorManager.handleSendGift(friendActor, centerFriendSendGiftAsk.targetPlayerId)
    }

    /*
     功能：返回当前好友关系快照，供查询和推荐使用。
     */
    suspend fun handleFriendRelationSnapshot(friendActor: FriendActor): FriendRelationSnapshotAnswer {
        return friendActorManager.handleFriendRelationSnapshot(friendActor)
    }

    /*
     功能：将发起好友申请交给 FriendActor 串行处理。
     */
    suspend fun callFriendActorApply(centerFriendApplyAsk: CenterFriendApplyAsk): CenterFriendApplyAnswer {
        return actorManagerService.callProto(FriendActorId(centerFriendApplyAsk.playerId), centerFriendApplyAsk)
            ?: CenterFriendApplyAnswer.newBuilder()
                .setResponse(FriendApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将获取好友申请列表交给 FriendActor 串行处理。
     */
    suspend fun callFriendActorApplyList(centerFriendApplyListAsk: CenterFriendApplyListAsk): CenterFriendApplyListAnswer {
        return actorManagerService.callProto(FriendActorId(centerFriendApplyListAsk.playerId), centerFriendApplyListAsk)
            ?: CenterFriendApplyListAnswer.newBuilder()
                .setResponse(FriendApplyListResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将删除好友交给 FriendActor 串行处理。
     */
    suspend fun callFriendActorDelete(centerFriendDeleteAsk: CenterFriendDeleteAsk): CenterFriendDeleteAnswer {
        return actorManagerService.callProto(FriendActorId(centerFriendDeleteAsk.playerId), centerFriendDeleteAsk)
            ?: CenterFriendDeleteAnswer.newBuilder()
                .setResponse(FriendDeleteResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将审批好友申请交给 FriendActor 串行处理。
     */
    suspend fun callFriendActorHandleApply(
        centerFriendHandleApplyAsk: CenterFriendHandleApplyAsk,
    ): CenterFriendHandleApplyAnswer {
        return actorManagerService.callProto(FriendActorId(centerFriendHandleApplyAsk.playerId), centerFriendHandleApplyAsk)
            ?: CenterFriendHandleApplyAnswer.newBuilder()
                .setResponse(FriendHandleApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将获取好友列表交给 FriendActor 串行处理。
     */
    suspend fun callFriendActorList(centerFriendListAsk: CenterFriendListAsk): CenterFriendListAnswer {
        return actorManagerService.callProto(FriendActorId(centerFriendListAsk.playerId), centerFriendListAsk)
            ?: CenterFriendListAnswer.newBuilder()
                .setResponse(FriendListResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将获取推荐好友交给 FriendManagerActor 串行处理。
     */
    suspend fun callFriendManagerActorRecommend(
        centerFriendRecommendAsk: CenterFriendRecommendAsk,
    ): CenterFriendRecommendAnswer {
        return actorManagerService.callProto(FriendManagerActorId, centerFriendRecommendAsk)
            ?: CenterFriendRecommendAnswer.newBuilder()
                .setResponse(FriendRecommendResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }

    /*
     功能：将精准搜索玩家交给 FriendManagerActor 串行处理。
     */
    suspend fun callFriendManagerActorSearch(centerFriendSearchAsk: CenterFriendSearchAsk): CenterFriendSearchAnswer {
        return actorManagerService.callProto(FriendManagerActorId, centerFriendSearchAsk)
            ?: CenterFriendSearchAnswer.newBuilder()
                .setResponse(FriendSearchResp.newBuilder().setCode(ErrorCode.ErrServerBusy))
                .build()
    }
}
