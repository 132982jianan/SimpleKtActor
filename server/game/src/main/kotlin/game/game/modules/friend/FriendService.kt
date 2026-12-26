package game.game.modules.friend

import game.common.modules.event.EventService
import game.common.modules.friend.config.FriendConfigModule
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.event.model.PlayerSentGiftsEventData
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.FriendApplyListResp
import game.proto.FriendApplyReq
import game.proto.FriendApplyResp
import game.proto.FriendClaimGiftReq
import game.proto.FriendClaimGiftResp
import game.proto.FriendDeleteReq
import game.proto.FriendDeleteResp
import game.proto.FriendHandleApplyReq
import game.proto.FriendHandleApplyResp
import game.proto.FriendListPush
import game.proto.FriendListResp
import game.proto.FriendOneKeyGiftResp
import game.proto.FriendRecommendResp
import game.proto.FriendSearchReq
import game.proto.FriendSearchResp
import game.proto.FriendSendGiftReq
import game.proto.FriendSendGiftResp
import game.rpc.proto.CenterFriendApplyAsk
import game.rpc.proto.CenterFriendApplyListAsk
import game.rpc.proto.CenterFriendClaimGiftAsk
import game.rpc.proto.CenterFriendDeleteAsk
import game.rpc.proto.CenterFriendHandleApplyAsk
import game.rpc.proto.CenterFriendListAsk
import game.rpc.proto.CenterFriendOneKeyClaimAsk
import game.rpc.proto.CenterFriendOneKeySendAsk
import game.rpc.proto.CenterFriendRecommendAsk
import game.rpc.proto.CenterFriendSearchAsk
import game.rpc.proto.CenterFriendSendGiftAsk

/*
 功能：好友领域入口服务，代理好友列表、申请、搜索及互赠领礼请求，并处理赠礼奖励发放与同步。
 */
object FriendService : IService {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private suspend fun onPlayerSyncModuleData(playerSyncModuleDataEventData: PlayerSyncModuleDataEventData) {
        val playerActorState = playerSyncModuleDataEventData.playerActorState
        playerService.postToClient(
            playerActorState,
            FriendListPush.newBuilder().setList(queryFriendList(playerActorState)).build(),
        )
    }

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：由 Center 确认成功送礼后，给送方发放奖励并同步余额。
     */
    suspend fun handleFriendSendGift(playerActor: PlayerActor, friendSendGiftReq: FriendSendGiftReq) {
        // 1. 调用 Center 执行好友送礼校验与每日次数扣减
        val playerActorState = playerActor.state
        val giftBeans = FriendConfigModule.friendGiftBeans
        val centerFriendSendGiftAnswer = Cluster.callCenter { centerStub ->
            centerStub.friendSendGift(
                CenterFriendSendGiftAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setTargetPlayerId(friendSendGiftReq.targetPlayerId)
                    .build(),
            )
        }

        // 2. 送礼成功后为送方发放回礼豆子，并同步排行榜、玩家摘要与任务事件
        val addedBeans = if (centerFriendSendGiftAnswer?.code == ErrorCode.ErrOk) {
            giftBeans
        } else {
            0L
        }
        val sentAtMillis = GameClock.nowMillis()
        if (addedBeans > 0L) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + giftBeans)
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
            playerService.postPlayerInfoSync(playerActorState)
        }

        if (centerFriendSendGiftAnswer?.code == ErrorCode.ErrOk) {
            eventService.sendEventData(PlayerSentGiftsEventData(playerActorState, 1, sentAtMillis))
        }
        // 3. 向客户端返回送礼结果及最新余额
        playerService.postToClient(
            playerActorState,
            FriendSendGiftResp.newBuilder()
                .setCode(centerFriendSendGiftAnswer?.code ?: ErrorCode.ErrServerBusy)
                .setTargetPlayerId(friendSendGiftReq.targetPlayerId)
                .setAddedBeans(addedBeans)
                .setRemainBeans(playerActorState.dbPlayer.beans)
                .setSentTodayCount(centerFriendSendGiftAnswer?.sentTodayCount ?: 0)
                .build(),
        )
    }

    /*
     功能：从 Center 确认实际领取份数，增加玩家余额并同步排行。
     */
    suspend fun handleFriendClaimGift(playerActor: PlayerActor, friendClaimGiftReq: FriendClaimGiftReq) {
        // 1. 向 Center 确认可领取的好友礼物份数
        val playerActorState = playerActor.state
        val centerFriendClaimGiftAnswer = Cluster.callCenter { centerStub ->
            centerStub.friendClaimGift(
                CenterFriendClaimGiftAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setFromPlayerId(friendClaimGiftReq.fromPlayerId)
                    .build(),
            )
        }

        // 2. 按确认份数发放豆子奖励并同步排行榜与资产信息
        var addedBeans = 0L
        if (centerFriendClaimGiftAnswer != null && centerFriendClaimGiftAnswer.code == ErrorCode.ErrOk && centerFriendClaimGiftAnswer.claimedCount > 0) {
            addedBeans = centerFriendClaimGiftAnswer.claimedCount.toLong() * FriendConfigModule.friendGiftBeans
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + addedBeans)

            rankService.syncPlayerRank(playerActorState.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
            playerService.postPlayerInfoSync(playerActorState)
        }

        // 3. 向客户端返回领礼响应
        playerService.postToClient(
            playerActorState,
            FriendClaimGiftResp.newBuilder()
                .setCode(centerFriendClaimGiftAnswer?.code ?: ErrorCode.ErrServerBusy)
                .setFromPlayerId(friendClaimGiftReq.fromPlayerId)
                .setAddedBeans(addedBeans)
                .setRemainBeans(playerActorState.dbPlayer.beans)
                .setClaimedTodayCount(centerFriendClaimGiftAnswer?.claimedTodayCount ?: 0)
                .build(),
        )
    }

    /*
     功能：按 Center 确认的实际领礼和送礼份数分别发放奖励。
     */
    suspend fun handleFriendOneKeyGift(playerActor: PlayerActor) {
        // 1. 依次向 Center 发起一键领礼与一键送礼请求
        val playerActorState = playerActor.state
        val giftBeans = FriendConfigModule.friendGiftBeans
        val centerFriendOneKeyClaimAnswer = Cluster.callCenter { centerStub ->
            centerStub.friendOneKeyClaim(
                CenterFriendOneKeyClaimAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        val centerFriendOneKeySendAnswer = Cluster.callCenter { centerStub ->
            centerStub.friendOneKeySend(
                CenterFriendOneKeySendAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setMaxSendCount(FriendConfigModule.friendDailySendLimit)
                    .build(),
            )
        }
        // 2. 汇总实际领礼与送礼奖励豆子入账，同步资产、排行榜并派发送礼任务事件
        val claimedCount = centerFriendOneKeyClaimAnswer?.takeIf { answer -> answer.code == ErrorCode.ErrOk }?.claimedCount ?: 0
        val sentCount = centerFriendOneKeySendAnswer?.takeIf { answer -> answer.code == ErrorCode.ErrOk }?.sentCount ?: 0
        val sentAtMillis = GameClock.nowMillis()
        val claimedBeans = claimedCount.toLong() * giftBeans
        val sentRewardBeans = sentCount.toLong() * giftBeans
        if (claimedCount > 0 || sentCount > 0) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.withBeans(playerActorState.dbPlayer.beans + claimedBeans + sentRewardBeans)
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
            playerService.postPlayerInfoSync(playerActorState)
        }

        if (sentCount > 0) {
            eventService.sendEventData(PlayerSentGiftsEventData(playerActorState, sentCount, sentAtMillis))
        }
        // 3. 综合两步操作错误码并向客户端下发一键互赠结果
        val errorCode = when {
            centerFriendOneKeyClaimAnswer == null || centerFriendOneKeySendAnswer == null -> {
                ErrorCode.ErrServerBusy
            }
            centerFriendOneKeyClaimAnswer.code != ErrorCode.ErrOk && centerFriendOneKeyClaimAnswer.code != ErrorCode.FriendGiftClaimLimit -> {
                centerFriendOneKeyClaimAnswer.code
            }
            else -> {
                centerFriendOneKeySendAnswer.code
            }
        }
        playerService.postToClient(
            playerActorState,
            FriendOneKeyGiftResp.newBuilder()
                .setCode(errorCode)
                .setClaimedCount(claimedCount)
                .setClaimedBeans(claimedBeans)
                .setSentCount(sentCount)
                .setSentRewardBeans(sentRewardBeans)
                .setRemainBeans(playerActorState.dbPlayer.beans)
                .setSentTodayCount(centerFriendOneKeySendAnswer?.sentTodayCount ?: 0)
                .setClaimedTodayCount(centerFriendOneKeyClaimAnswer?.claimedTodayCount ?: 0)
                .build(),
        )
    }

    /*
     功能：通过 Center 的 FriendApply RPC 处理发起好友申请，将结果返回当前玩家。
     */
    suspend fun handleFriendApply(playerActor: PlayerActor, friendApplyReq: FriendApplyReq) {
        val playerActorState = playerActor.state
        val friendApplyResp = Cluster.callCenter { centerStub ->
            centerStub.friendApply(
                CenterFriendApplyAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(friendApplyReq)
                    .build(),
            )
        }?.response ?: FriendApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, friendApplyResp)
    }

    /*
     功能：通过 Center 的 FriendApplyList RPC 处理获取好友申请列表，将结果返回当前玩家。
     */
    suspend fun handleFriendApplyList(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val friendApplyListResp = Cluster.callCenter { centerStub ->
            centerStub.friendApplyList(
                CenterFriendApplyListAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }?.response ?: FriendApplyListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, friendApplyListResp)
    }

    /*
     功能：通过 Center 的 FriendDelete RPC 处理删除好友，将结果返回当前玩家。
     */
    suspend fun handleFriendDelete(playerActor: PlayerActor, friendDeleteReq: FriendDeleteReq) {
        val playerActorState = playerActor.state
        val friendDeleteResp = Cluster.callCenter { centerStub ->
            centerStub.friendDelete(
                CenterFriendDeleteAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(friendDeleteReq)
                    .build(),
            )
        }?.response ?: FriendDeleteResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, friendDeleteResp)
    }

    /*
     功能：通过 Center 的 FriendHandleApply RPC 处理审批好友申请，将结果返回当前玩家。
     */
    suspend fun handleFriendHandleApply(playerActor: PlayerActor, friendHandleApplyReq: FriendHandleApplyReq) {
        val playerActorState = playerActor.state
        val friendHandleApplyResp = Cluster.callCenter { centerStub ->
            centerStub.friendHandleApply(
                CenterFriendHandleApplyAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(friendHandleApplyReq)
                    .build(),
            )
        }?.response ?: FriendHandleApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, friendHandleApplyResp)
    }

    /*
     功能：通过 Center 的 FriendList RPC 处理获取好友列表，将结果返回当前玩家。
     */
    suspend fun handleFriendList(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        playerService.postToClient(playerActorState, queryFriendList(playerActorState))
    }

    private suspend fun queryFriendList(playerActorState: PlayerActorState): FriendListResp {
        return Cluster.callCenter { centerStub ->
            centerStub.friendList(
                CenterFriendListAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }?.response ?: FriendListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：通过 Center 的 FriendRecommend RPC 处理获取推荐好友，将结果返回当前玩家。
     */
    suspend fun handleFriendRecommend(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val friendRecommendResp = Cluster.callCenter { centerStub ->
            centerStub.friendRecommend(
                CenterFriendRecommendAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }?.response ?: FriendRecommendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, friendRecommendResp)
    }

    /*
     功能：通过 Center 的 FriendSearch RPC 处理精准搜索玩家，将结果返回当前玩家。
     */
    suspend fun handleFriendSearch(playerActor: PlayerActor, friendSearchReq: FriendSearchReq) {
        val playerActorState = playerActor.state
        val friendSearchResp = Cluster.callCenter { centerStub ->
            centerStub.friendSearch(
                CenterFriendSearchAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(friendSearchReq)
                    .build(),
            )
        }?.response ?: FriendSearchResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, friendSearchResp)
    }
}
