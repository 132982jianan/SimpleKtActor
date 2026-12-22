package game.game.modules.friend

import game.proto.FriendListPush
import game.common.modules.event.EventService
import game.common.modules.friend.config.FriendConfigModule
import game.common.rpc.Cluster
import game.game.modules.event.model.PlayerSentGiftsEventData
import game.common.time.GameClock
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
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

    private suspend fun onPlayerSyncModuleData(event: PlayerSyncModuleDataEventData) {
        playerService.postToClient(event.player, FriendListPush.newBuilder().setList(queryFriendList(event.player)).build())
    }

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：由 Center 确认成功送礼后，给送方发放奖励并同步余额。
     */
    suspend fun handleFriendSendGift(player: Player, request: FriendSendGiftReq) {
        // 1. 调用 Center 执行好友送礼校验与每日次数扣减
        val giftBeans = FriendConfigModule.friendGiftBeans
        val sendGiftResponse = Cluster.callCenter { stub ->
            stub.friendSendGift(
                CenterFriendSendGiftAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setTargetPlayerId(request.targetPlayerId)
                    .build(),
            )
        }

        // 2. 送礼成功后为送方发放回礼豆子，并同步排行榜、玩家摘要与任务事件
        val addedBeans = if (sendGiftResponse?.code == ErrorCode.ErrOk) {
            giftBeans
        } else {
            0L
        }
        val sentAtMillis = GameClock.nowMillis()
        if (addedBeans > 0L) {
            player.dbPlayer = player.dbPlayer.withBeans(player.dbPlayer.beans + giftBeans)
            rankService.syncPlayerRank(player.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
            playerService.postPlayerInfoSync(player)
        }

        if (sendGiftResponse?.code == ErrorCode.ErrOk) {
            eventService.sendEventData(PlayerSentGiftsEventData(player, 1, sentAtMillis))
        }
        // 3. 向客户端返回送礼结果及最新余额
        playerService.postToClient(
            player,
            FriendSendGiftResp.newBuilder()
                .setCode(sendGiftResponse?.code ?: ErrorCode.ErrServerBusy)
                .setTargetPlayerId(request.targetPlayerId)
                .setAddedBeans(addedBeans)
                .setRemainBeans(player.dbPlayer.beans)
                .setSentTodayCount(sendGiftResponse?.sentTodayCount ?: 0)
                .build(),
        )
    }

    /*
     功能：从 Center 确认实际领取份数，增加玩家余额并同步排行。
     */
    suspend fun handleFriendClaimGift(player: Player, request: FriendClaimGiftReq) {
        // 1. 向 Center 确认可领取的好友礼物份数
        val claimGiftResponse = Cluster.callCenter { stub ->
            stub.friendClaimGift(
                CenterFriendClaimGiftAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setFromPlayerId(request.fromPlayerId)
                    .build(),
            )
        }

        // 2. 按确认份数发放豆子奖励并同步排行榜与资产信息
        var addedBeans = 0L
        if (claimGiftResponse != null && claimGiftResponse.code == ErrorCode.ErrOk && claimGiftResponse.claimedCount > 0) {
            addedBeans = claimGiftResponse.claimedCount.toLong() * FriendConfigModule.friendGiftBeans
            player.dbPlayer = player.dbPlayer.withBeans(player.dbPlayer.beans + addedBeans)

            rankService.syncPlayerRank(player.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
            playerService.postPlayerInfoSync(player)
        }

        // 3. 向客户端返回领礼响应
        playerService.postToClient(
            player,
            FriendClaimGiftResp.newBuilder()
                .setCode(claimGiftResponse?.code ?: ErrorCode.ErrServerBusy)
                .setFromPlayerId(request.fromPlayerId)
                .setAddedBeans(addedBeans)
                .setRemainBeans(player.dbPlayer.beans)
                .setClaimedTodayCount(claimGiftResponse?.claimedTodayCount ?: 0)
                .build(),
        )
    }

    /*
     功能：按 Center 确认的实际领礼和送礼份数分别发放奖励。
     */
    suspend fun handleFriendOneKeyGift(player: Player) {
        // 1. 依次向 Center 发起一键领礼与一键送礼请求
        val giftBeans = FriendConfigModule.friendGiftBeans
        val claimResp = Cluster.callCenter { stub ->
            stub.friendOneKeyClaim(
                CenterFriendOneKeyClaimAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        val sendResp = Cluster.callCenter { stub ->
            stub.friendOneKeySend(
                CenterFriendOneKeySendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setMaxSendCount(FriendConfigModule.friendDailySendLimit)
                    .build(),
            )
        }
        // 2. 汇总实际领礼与送礼奖励豆子入账，同步资产、排行榜并派发送礼任务事件
        val claimedCount = claimResp?.takeIf { it.code == ErrorCode.ErrOk }?.claimedCount ?: 0
        val sentCount = sendResp?.takeIf { it.code == ErrorCode.ErrOk }?.sentCount ?: 0
        val sentAtMillis = GameClock.nowMillis()
        val claimedBeans = claimedCount.toLong() * giftBeans
        val sentRewardBeans = sentCount.toLong() * giftBeans
        if (claimedCount > 0 || sentCount > 0) {
            player.dbPlayer = player.dbPlayer.withBeans(player.dbPlayer.beans + claimedBeans + sentRewardBeans)
            rankService.syncPlayerRank(player.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
            playerService.postPlayerInfoSync(player)
        }

        if (sentCount > 0) {
            eventService.sendEventData(PlayerSentGiftsEventData(player, sentCount, sentAtMillis))
        }
        // 3. 综合两步操作错误码并向客户端下发一键互赠结果
        val code = when {
            claimResp == null || sendResp == null -> {
                ErrorCode.ErrServerBusy
            }
            claimResp.code != ErrorCode.ErrOk && claimResp.code != ErrorCode.FriendGiftClaimLimit -> {
                claimResp.code
            }
            else -> {
                sendResp.code
            }
        }
        playerService.postToClient(
            player,
            FriendOneKeyGiftResp.newBuilder()
                .setCode(code)
                .setClaimedCount(claimedCount)
                .setClaimedBeans(claimedBeans)
                .setSentCount(sentCount)
                .setSentRewardBeans(sentRewardBeans)
                .setRemainBeans(player.dbPlayer.beans)
                .setSentTodayCount(sendResp?.sentTodayCount ?: 0)
                .setClaimedTodayCount(claimResp?.claimedTodayCount ?: 0)
                .build(),
        )
    }

    /*
     功能：通过 Center 的 FriendApply RPC 处理发起好友申请，将结果返回当前玩家。
     */
    suspend fun handleFriendApply(player: Player, request: FriendApplyReq) {
        val response = Cluster.callCenter { stub ->
            stub.friendApply(
                CenterFriendApplyAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: FriendApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Center 的 FriendApplyList RPC 处理获取好友申请列表，将结果返回当前玩家。
     */
    suspend fun handleFriendApplyList(player: Player) {
        val response = Cluster.callCenter { stub ->
            stub.friendApplyList(
                CenterFriendApplyListAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }?.response ?: FriendApplyListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Center 的 FriendDelete RPC 处理删除好友，将结果返回当前玩家。
     */
    suspend fun handleFriendDelete(player: Player, request: FriendDeleteReq) {
        val response = Cluster.callCenter { stub ->
            stub.friendDelete(
                CenterFriendDeleteAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: FriendDeleteResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Center 的 FriendHandleApply RPC 处理审批好友申请，将结果返回当前玩家。
     */
    suspend fun handleFriendHandleApply(player: Player, request: FriendHandleApplyReq) {
        val response = Cluster.callCenter { stub ->
            stub.friendHandleApply(
                CenterFriendHandleApplyAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: FriendHandleApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Center 的 FriendList RPC 处理获取好友列表，将结果返回当前玩家。
     */
    suspend fun handleFriendList(player: Player) {
        playerService.postToClient(player, queryFriendList(player))
    }

    private suspend fun queryFriendList(player: Player): FriendListResp {
        return Cluster.callCenter { stub ->
            stub.friendList(
                CenterFriendListAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }?.response ?: FriendListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：通过 Center 的 FriendRecommend RPC 处理获取推荐好友，将结果返回当前玩家。
     */
    suspend fun handleFriendRecommend(player: Player) {
        val response = Cluster.callCenter { stub ->
            stub.friendRecommend(
                CenterFriendRecommendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }?.response ?: FriendRecommendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：通过 Center 的 FriendSearch RPC 处理精准搜索玩家，将结果返回当前玩家。
     */
    suspend fun handleFriendSearch(player: Player, request: FriendSearchReq) {
        val response = Cluster.callCenter { stub ->
            stub.friendSearch(
                CenterFriendSearchAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }?.response ?: FriendSearchResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }
}
