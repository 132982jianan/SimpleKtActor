package game.center.modules.friend.manager

import game.center.modules.friend.actor.FriendActor
import game.center.modules.friend.actor.FriendActorId
import game.center.modules.friend.actor.FriendActorState
import game.center.modules.player.CenterPlayerService
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.db.DbFriend
import game.common.modules.friend.config.FriendConfigModule
import game.common.mongo.Db
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.ErrorCode
import game.proto.FriendApplyItem
import game.proto.FriendApplyListResp
import game.proto.FriendApplyReq
import game.proto.FriendApplyResp
import game.proto.FriendDeleteReq
import game.proto.FriendDeleteResp
import game.proto.FriendHandleApplyReq
import game.proto.FriendHandleApplyResp
import game.proto.FriendItem
import game.proto.FriendListResp
import game.proto.FriendUpdatePush
import game.rpc.proto.CenterFriendClaimGiftAnswer
import game.rpc.proto.CenterFriendClaimGiftAsk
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
import game.rpc.proto.FriendSyncActionType
import kotlin.time.Instant

/*
 功能：FriendActor 生命周期与 100% Protobuf 好友关系/每日送礼领礼管理器。
 */
object FriendActorManager : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    // 跨模块玩家在线索引与推送唯一入口
    private val centerPlayerService: CenterPlayerService
        get() = SingletonFactory.getInst(CenterPlayerService::class.java)

    /*
     功能：提取当前玩家的好友关系快照。
     */
    suspend fun handleFriendRelationSnapshot(friendActor: FriendActor): FriendRelationSnapshotAnswer {
        val friendDocument = ensureLoaded(friendActor).dbFriend
        return FriendRelationSnapshotAnswer.newBuilder()
            .addAllFriendIds(friendDocument.friends.keys)
            .addAllSentApplyIds(friendDocument.sentApplies.keys)
            .addAllReceivedApplyIds(friendDocument.receivedApplies.keys)
            .build()
    }

    /*
     功能：投递单人送礼 Protobuf 请求。
     */
    suspend fun callFriendActorSendGift(centerFriendSendGiftAsk: CenterFriendSendGiftAsk): CenterFriendSendGiftAnswer {
        val centerFriendSendGiftAnswer: CenterFriendSendGiftAnswer =
            actorManagerService.callProto(FriendActorId(centerFriendSendGiftAsk.playerId), centerFriendSendGiftAsk)
                ?: return CenterFriendSendGiftAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (centerFriendSendGiftAnswer.code == ErrorCode.ErrOk &&
            !callFriendActorDeliverGift(centerFriendSendGiftAsk.playerId, centerFriendSendGiftAsk.targetPlayerId)
        ) {
            return centerFriendSendGiftAnswer.toBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        return centerFriendSendGiftAnswer
    }

    /*
     功能：投递单人领礼 Protobuf 请求。
     */
    suspend fun callFriendActorClaimGift(centerFriendClaimGiftAsk: CenterFriendClaimGiftAsk): CenterFriendClaimGiftAnswer {
        return actorManagerService.callProto(FriendActorId(centerFriendClaimGiftAsk.playerId), centerFriendClaimGiftAsk)
            ?: CenterFriendClaimGiftAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：投递一键领礼 Protobuf 请求。
     */
    suspend fun callFriendActorOneKeyClaim(
        centerFriendOneKeyClaimAsk: CenterFriendOneKeyClaimAsk,
    ): CenterFriendOneKeyClaimAnswer {
        return actorManagerService.callProto(FriendActorId(centerFriendOneKeyClaimAsk.playerId), centerFriendOneKeyClaimAsk)
            ?: CenterFriendOneKeyClaimAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：投递一键送礼 Protobuf 请求。
     */
    suspend fun callFriendActorOneKeySend(
        centerFriendOneKeySendAsk: CenterFriendOneKeySendAsk,
    ): CenterFriendOneKeySendAnswer {
        val centerFriendOneKeySendAnswer: CenterFriendOneKeySendAnswer =
            actorManagerService.callProto(FriendActorId(centerFriendOneKeySendAsk.playerId), centerFriendOneKeySendAsk)
                ?: return CenterFriendOneKeySendAnswer.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        var deliveredCount = 0
        for (targetPlayerId in centerFriendOneKeySendAnswer.targetPlayerIdsList) {
            if (callFriendActorDeliverGift(centerFriendOneKeySendAsk.playerId, targetPlayerId)) {
                deliveredCount++
            }
        }
        return centerFriendOneKeySendAnswer.toBuilder().clearTargetPlayerIds().setSentCount(deliveredCount).build()
    }

    /*
     功能：查询指定玩家好友关系快照（Protobuf）。
     */
    suspend fun callFriendActorRelationSnapshot(playerId: Long): FriendRelationSnapshotAnswer {
        return actorManagerService.callProto(
            FriendActorId(playerId),
            FriendRelationSnapshotAsk.getDefaultInstance(),
        ) ?: FriendRelationSnapshotAnswer.getDefaultInstance()
    }

    /*
     功能：确保 FriendActor 状态已从数据库加载，并执行跨天送领礼计数刷新后返回可用状态。
     */
    private suspend fun ensureLoaded(friendActor: FriendActor): FriendActorState {
        // 1. 若状态未初始化则从 MongoDB 加载（不存在则新建默认文档）并执行跨天归一化
        if (!friendActor.hasState()) {
            val loadedDbFriend = Db.dbFriend.findOne(friendActor.actorId.playerId)
                ?: DbFriend(_id = friendActor.actorId.playerId)
            friendActor.state = FriendActorState(loadedDbFriend.normalizeDaily())
        } else {
            // 2. 已初始化时检查跨天计数重置，若发生跨天刷新则持久化回库
            val normalizedDbFriend = friendActor.state.dbFriend.normalizeDaily()
            if (normalizedDbFriend !== friendActor.state.dbFriend) {
                friendActor.state.dbFriend = normalizedDbFriend
                Db.dbFriend.replace(normalizedDbFriend)
            }
        }
        return friendActor.state
    }

    /*
     功能：读取好友列表并附上玩家资料和在线状态。
     */
    suspend fun handleFriendList(friendActor: FriendActor): FriendListResp {
        // 1. 加载好友文档并批量查询所有好友的最新资料简介
        val friendDocument = ensureLoaded(friendActor).dbFriend
        val playerId2PlayerBriefMap = centerPlayerService.getOrLoadBriefs(friendDocument.friends.keys)
        val responseBuilder = FriendListResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setSentTodayCount(friendDocument.sentTodayCount)
            .setSentDailyLimit(FriendConfigModule.friendDailySendLimit)
            .setClaimedTodayCount(friendDocument.claimedTodayCount)
            .setClaimedDailyLimit(FriendConfigModule.friendDailyClaimLimit)
            .setPendingApplyCount(friendDocument.receivedApplies.size)

        // 2. 按在线优先、添加时间倒序排序并组装好友列表项
        val sortedFriends = friendDocument.friends.entries.sortedWith(
            compareByDescending<Map.Entry<Long, Instant>> { centerPlayerService.isOnline(it.key) }
                .thenByDescending { it.value },
        )
        for ((friendPlayerId, addedAt) in sortedFriends) {
            val friendBrief = playerId2PlayerBriefMap[friendPlayerId] ?: continue
            responseBuilder.addFriends(
                FriendItem.newBuilder()
                    .setBrief(friendBrief)
                    .setSentGiftToday(friendPlayerId in friendDocument.sentTodayTargets)
                    .setHasClaimableGift(friendPlayerId in friendDocument.pendingGiftsFrom)
                    .setAddedAt(addedAt.toEpochMilliseconds())
                    .build(),
            )
        }
        return responseBuilder.build()
    }

    /*
     功能：校验目标玩家和当前关系，向对方发起好友申请。
     */
    suspend fun handleFriendApply(friendActor: FriendActor, friendApplyReq: FriendApplyReq): FriendApplyResp {
        // 1. 校验目标玩家合法性、存在性以及当前是否已是好友或重复申请
        val friendActorState = ensureLoaded(friendActor)
        val selfId = friendActorState.dbFriend._id
        val targetPlayerId = friendApplyReq.targetPlayerId
        if (targetPlayerId == 0L) {
            return FriendApplyResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (targetPlayerId == selfId) {
            return FriendApplyResp.newBuilder().setCode(ErrorCode.FriendSelf).build()
        }
        if (centerPlayerService.getOrLoadBrief(targetPlayerId) == null) {
            return FriendApplyResp.newBuilder().setCode(ErrorCode.FriendNotFound).build()
        }
        if (targetPlayerId in friendActorState.dbFriend.friends) {
            return FriendApplyResp.newBuilder().setCode(ErrorCode.FriendAlready).build()
        }
        if (targetPlayerId in friendActorState.dbFriend.sentApplies) {
            return FriendApplyResp.newBuilder().setCode(ErrorCode.FriendApplyExists).build()
        }

        // 2. 若对方已向自己发起申请，则双向直接自动结为好友并推送更新
        val nowMillis = GameClock.nowMillis()
        if (targetPlayerId in friendActorState.dbFriend.receivedApplies) {
            val updatedFriendDocument = friendActorState.dbFriend.copy(
                friends = friendActorState.dbFriend.friends + (targetPlayerId to Instant.fromEpochMilliseconds(nowMillis)),
                receivedApplies = friendActorState.dbFriend.receivedApplies - targetPlayerId,
                sentApplies = friendActorState.dbFriend.sentApplies - targetPlayerId,
            )
            Db.dbFriend.replace(updatedFriendDocument)
            friendActorState.dbFriend = updatedFriendDocument
            postFriendActorSync(targetPlayerId, FriendSyncActionType.FriendSyncAcceptFriend, selfId, nowMillis)
            postGameFriendUpdate(selfId, "accept")
            postGameFriendUpdate(targetPlayerId, "accept")
            return FriendApplyResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        }

        // 3. 记录发出申请并持久化，异步同步至对方 FriendActor 并推送通知
        val updatedFriendDocument = friendActorState.dbFriend.copy(
            sentApplies = friendActorState.dbFriend.sentApplies + (targetPlayerId to Instant.fromEpochMilliseconds(nowMillis)),
        )
        Db.dbFriend.replace(updatedFriendDocument)
        friendActorState.dbFriend = updatedFriendDocument
        postFriendActorSync(targetPlayerId, FriendSyncActionType.FriendSyncReceiveApply, selfId, nowMillis)
        postGameFriendUpdate(targetPlayerId, "apply")
        return FriendApplyResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：返回收到的好友申请及申请人的资料。
     */
    suspend fun handleFriendApplyList(friendActor: FriendActor): FriendApplyListResp {
        // 1. 加载收到的好友申请映射并批量补齐申请人资料
        val applicantId2ApplyAtMap = ensureLoaded(friendActor).dbFriend.receivedApplies
        val playerId2PlayerBriefMap = centerPlayerService.getOrLoadBriefs(applicantId2ApplyAtMap.keys)
        // 2. 按申请时间倒序组装好友申请列表响应
        val responseBuilder = FriendApplyListResp.newBuilder().setCode(ErrorCode.ErrOk)
        for ((applicantPlayerId, applyAt) in applicantId2ApplyAtMap.entries.sortedByDescending { it.value }) {
            val applicantBrief = playerId2PlayerBriefMap[applicantPlayerId] ?: continue
            responseBuilder.addApplies(
                FriendApplyItem.newBuilder()
                    .setFromPlayer(applicantBrief)
                    .setApplyAt(applyAt.toEpochMilliseconds())
                    .build(),
            )
        }
        return responseBuilder.build()
    }

    /*
     功能：处理对好友申请的通过或拒绝，并同步双方状态。
     */
    suspend fun handleFriendApplyDecision(
        friendActor: FriendActor,
        friendHandleApplyReq: FriendHandleApplyReq,
    ): FriendHandleApplyResp {
        // 1. 校验待处理的好友申请记录是否存在
        val friendActorState = ensureLoaded(friendActor)
        val selfId = friendActorState.dbFriend._id
        val applicantPlayerId = friendHandleApplyReq.fromPlayerId
        if (applicantPlayerId !in friendActorState.dbFriend.receivedApplies) {
            return FriendHandleApplyResp.newBuilder().setCode(ErrorCode.FriendApplyNotFound).build()
        }

        // 2. 根据同意或拒绝更新本地好友文档并落库，同时异步通知对方同步
        val nowMillis = GameClock.nowMillis()
        if (friendHandleApplyReq.accept) {
            val updatedFriendDocument = friendActorState.dbFriend.copy(
                friends = friendActorState.dbFriend.friends + (applicantPlayerId to Instant.fromEpochMilliseconds(nowMillis)),
                receivedApplies = friendActorState.dbFriend.receivedApplies - applicantPlayerId,
                sentApplies = friendActorState.dbFriend.sentApplies - applicantPlayerId,
            )
            Db.dbFriend.replace(updatedFriendDocument)
            friendActorState.dbFriend = updatedFriendDocument
            postFriendActorSync(applicantPlayerId, FriendSyncActionType.FriendSyncAcceptFriend, selfId, nowMillis)
            postGameFriendUpdate(applicantPlayerId, "accept")
        } else {
            val updatedFriendDocument = friendActorState.dbFriend.copy(
                receivedApplies = friendActorState.dbFriend.receivedApplies - applicantPlayerId,
            )
            Db.dbFriend.replace(updatedFriendDocument)
            friendActorState.dbFriend = updatedFriendDocument
            postFriendActorSync(applicantPlayerId, FriendSyncActionType.FriendSyncRejectApply, selfId, nowMillis)
        }

        return FriendHandleApplyResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：解除好友关系并通知对方同步。
     */
    suspend fun handleFriendDelete(friendActor: FriendActor, friendDeleteReq: FriendDeleteReq): FriendDeleteResp {
        // 1. 校验目标玩家是否处于当前好友列表中
        val friendActorState = ensureLoaded(friendActor)
        val selfId = friendActorState.dbFriend._id
        val targetPlayerId = friendDeleteReq.targetPlayerId
        if (targetPlayerId !in friendActorState.dbFriend.friends) {
            return FriendDeleteResp.newBuilder().setCode(ErrorCode.FriendNotFriend).build()
        }

        // 2. 移除好友关系与来自对方的待领礼物并落库，同步通知对方解除关系
        val updatedFriendDocument = friendActorState.dbFriend.copy(
            friends = friendActorState.dbFriend.friends - targetPlayerId,
            pendingGiftsFrom = friendActorState.dbFriend.pendingGiftsFrom.filterNot { it == targetPlayerId },
        )
        Db.dbFriend.replace(updatedFriendDocument)
        friendActorState.dbFriend = updatedFriendDocument
        postFriendActorSync(targetPlayerId, FriendSyncActionType.FriendSyncRemoveFriend, selfId, GameClock.nowMillis())
        postGameFriendUpdate(targetPlayerId, "delete")
        return FriendDeleteResp.newBuilder().setCode(ErrorCode.ErrOk).build()
    }

    /*
     功能：检查好友关系及当日送礼限制，记录赠送并同步收礼方。
     */
    suspend fun handleSendGift(friendActor: FriendActor, targetPlayerId: Long): CenterFriendSendGiftAnswer {
        // 1. 校验好友关系、当日总送礼上限以及是否已向该好友送过礼
        val friendActorState = ensureLoaded(friendActor)
        val friendDocument = friendActorState.dbFriend
        if (targetPlayerId !in friendDocument.friends) {
            return CenterFriendSendGiftAnswer.newBuilder()
                .setCode(ErrorCode.FriendNotFriend)
                .setSentTodayCount(friendDocument.sentTodayCount)
                .build()
        }
        if (friendDocument.sentTodayCount >= FriendConfigModule.friendDailySendLimit) {
            return CenterFriendSendGiftAnswer.newBuilder()
                .setCode(ErrorCode.FriendGiftSendLimit)
                .setSentTodayCount(friendDocument.sentTodayCount)
                .build()
        }
        if (targetPlayerId in friendDocument.sentTodayTargets) {
            return CenterFriendSendGiftAnswer.newBuilder()
                .setCode(ErrorCode.FriendGiftAlreadySentToday)
                .setSentTodayCount(friendDocument.sentTodayCount)
                .build()
        }

        // 2. 更新当日已送目标集合与送礼次数并落库，返回最新统计
        val updatedFriendDocument = friendDocument.copy(
            sentTodayTargets = friendDocument.sentTodayTargets + targetPlayerId,
            sentTodayCount = friendDocument.sentTodayCount + 1,
        )
        Db.dbFriend.replace(updatedFriendDocument)
        friendActorState.dbFriend = updatedFriendDocument

        return CenterFriendSendGiftAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setSentTodayCount(updatedFriendDocument.sentTodayCount)
            .build()
    }

    /*
     功能：在 FriendActor 内加载状态后核对待领礼物及当日额度，返回实际领取数量供 Game 入账。
     */
    suspend fun handleClaimGift(friendActor: FriendActor, fromPlayerId: Long): CenterFriendClaimGiftAnswer {
        return handleClaimGift(ensureLoaded(friendActor), fromPlayerId)
    }

    /*
     功能：核对待领礼物及当日额度，返回实际领取数量供 Game 入账。
     */
    suspend fun handleClaimGift(friendActorState: FriendActorState, fromPlayerId: Long): CenterFriendClaimGiftAnswer {
        // 1. 校验当日剩余领礼额度与指定好友的待领礼物是否存在
        val friendDocument = friendActorState.dbFriend
        val remainQuota = FriendConfigModule.friendDailyClaimLimit - friendDocument.claimedTodayCount
        if (remainQuota <= 0) {
            return CenterFriendClaimGiftAnswer.newBuilder()
                .setCode(ErrorCode.FriendGiftClaimLimit)
                .setClaimedCount(0)
                .setClaimedTodayCount(friendDocument.claimedTodayCount)
                .build()
        }
        if (fromPlayerId !in friendDocument.pendingGiftsFrom) {
            return CenterFriendClaimGiftAnswer.newBuilder()
                .setCode(ErrorCode.FriendGiftNothingToClaim)
                .setClaimedCount(0)
                .setClaimedTodayCount(friendDocument.claimedTodayCount)
                .build()
        }
        // 2. 扣减待领记录、累加今日领礼数并落库返回
        val updatedFriendDocument = friendDocument.copy(
            pendingGiftsFrom = friendDocument.pendingGiftsFrom - fromPlayerId,
            claimedTodayCount = friendDocument.claimedTodayCount + 1,
        )
        Db.dbFriend.replace(updatedFriendDocument)
        friendActorState.dbFriend = updatedFriendDocument
        return CenterFriendClaimGiftAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setClaimedCount(1)
            .setClaimedTodayCount(updatedFriendDocument.claimedTodayCount)
            .build()
    }

    /*
     功能：在 FriendActor 内加载状态后批量领取待收礼物，并受每日领礼额度限制。
     */
    suspend fun handleOneKeyClaim(friendActor: FriendActor): CenterFriendOneKeyClaimAnswer {
        return handleOneKeyClaim(ensureLoaded(friendActor))
    }

    /*
     功能：批量领取待收礼物，并受每日领礼额度限制。
     */
    suspend fun handleOneKeyClaim(friendActorState: FriendActorState): CenterFriendOneKeyClaimAnswer {
        // 1. 计算当日剩余领礼额度并截取本次可领取的待领礼物列表
        val friendDocument = friendActorState.dbFriend
        val remainQuota = FriendConfigModule.friendDailyClaimLimit - friendDocument.claimedTodayCount
        if (remainQuota <= 0) {
            return CenterFriendOneKeyClaimAnswer.newBuilder()
                .setCode(ErrorCode.FriendGiftClaimLimit)
                .setClaimedCount(0)
                .setClaimedTodayCount(friendDocument.claimedTodayCount)
                .build()
        }
        val toClaim = friendDocument.pendingGiftsFrom.take(remainQuota)
        if (toClaim.isEmpty()) {
            return CenterFriendOneKeyClaimAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setClaimedCount(0)
                .setClaimedTodayCount(friendDocument.claimedTodayCount)
                .build()
        }
        // 2. 批量移除已领记录、更新今日已领计数并持久化返回
        val updatedFriendDocument = friendDocument.copy(
            pendingGiftsFrom = friendDocument.pendingGiftsFrom.drop(toClaim.size),
            claimedTodayCount = friendDocument.claimedTodayCount + toClaim.size,
        )
        Db.dbFriend.replace(updatedFriendDocument)
        friendActorState.dbFriend = updatedFriendDocument
        return CenterFriendOneKeyClaimAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setClaimedCount(toClaim.size)
            .setClaimedTodayCount(updatedFriendDocument.claimedTodayCount)
            .build()
    }

    /*
     功能：根据当日剩余额度和请求份数给好友分发送礼。
     */
    suspend fun handleOneKeySend(friendActor: FriendActor, maxSendCount: Int): CenterFriendOneKeySendAnswer {
        // 1. 结合当日剩余送礼额度与请求上限，筛选今日未送过礼的候选好友
        val friendActorState = ensureLoaded(friendActor)
        val friendDocument = friendActorState.dbFriend
        val remainQuota = (FriendConfigModule.friendDailySendLimit - friendDocument.sentTodayCount).coerceAtLeast(0)
        val limit = minOf(maxSendCount.coerceAtLeast(0), remainQuota)
        if (limit <= 0) {
            return CenterFriendOneKeySendAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setSentCount(0)
                .setSentTodayCount(friendDocument.sentTodayCount)
                .build()
        }
        val candidates = friendDocument.friends.keys
            .filter { it !in friendDocument.sentTodayTargets }
            .take(limit)
        if (candidates.isEmpty()) {
            return CenterFriendOneKeySendAnswer.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setSentCount(0)
                .setSentTodayCount(friendDocument.sentTodayCount)
                .build()
        }
        // 2. 批量记录当日已送目标与计数并落库，返回待投递目标列表
        val updatedFriendDocument = friendDocument.copy(
            sentTodayTargets = friendDocument.sentTodayTargets + candidates,
            sentTodayCount = friendDocument.sentTodayCount + candidates.size,
        )
        Db.dbFriend.replace(updatedFriendDocument)
        friendActorState.dbFriend = updatedFriendDocument

        return CenterFriendOneKeySendAnswer.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .addAllTargetPlayerIds(candidates)
            .setSentTodayCount(updatedFriendDocument.sentTodayCount)
            .build()
    }

    /*
     功能：按同步事件更新本玩家的申请、好友关系或待领礼物。
     */
    suspend fun handleInternalSync(friendActor: FriendActor, friendInternalSyncAsk: FriendInternalSyncAsk): Boolean {
        // 1. 加载本玩家好友文档并按同步动作类型计算更新后的文档状态
        val friendActorState = ensureLoaded(friendActor)
        val friendDocument = friendActorState.dbFriend
        val peerPlayerId = friendInternalSyncAsk.peerPlayerId
        val updatedFriendDocument = when (friendInternalSyncAsk.action) {
            FriendSyncActionType.FriendSyncReceiveApply -> {
                if (peerPlayerId in friendDocument.friends) {
                    friendDocument
                } else {
                    friendDocument.copy(
                        receivedApplies = friendDocument.receivedApplies + (peerPlayerId to Instant.fromEpochMilliseconds(friendInternalSyncAsk.timestamp)),
                    )
                }
            }

            FriendSyncActionType.FriendSyncAcceptFriend -> {
                friendDocument.copy(
                    friends = friendDocument.friends + (peerPlayerId to Instant.fromEpochMilliseconds(friendInternalSyncAsk.timestamp)),
                    sentApplies = friendDocument.sentApplies - peerPlayerId,
                    receivedApplies = friendDocument.receivedApplies - peerPlayerId,
                )
            }

            FriendSyncActionType.FriendSyncRejectApply -> {
                friendDocument.copy(sentApplies = friendDocument.sentApplies - peerPlayerId)
            }

            FriendSyncActionType.FriendSyncRemoveFriend -> {
                friendDocument.copy(
                    friends = friendDocument.friends - peerPlayerId,
                    pendingGiftsFrom = friendDocument.pendingGiftsFrom.filterNot { it == peerPlayerId },
                )
            }

            FriendSyncActionType.FriendSyncReceiveGift -> {
                if (peerPlayerId !in friendDocument.friends) {
                    friendDocument
                } else {
                    friendDocument.copy(pendingGiftsFrom = friendDocument.pendingGiftsFrom + peerPlayerId)
                }
            }

            else -> friendDocument
        }
        // 2. 若文档有变化则持久化回库，并在收到礼物时推送红点刷新
        if (updatedFriendDocument != friendDocument) {
            Db.dbFriend.replace(updatedFriendDocument)
            friendActorState.dbFriend = updatedFriendDocument
            if (friendInternalSyncAsk.action == FriendSyncActionType.FriendSyncReceiveGift) {
                postGameFriendUpdate(friendDocument._id, "gift")
            }
        }
        return friendInternalSyncAsk.action != FriendSyncActionType.FriendSyncReceiveGift || updatedFriendDocument != friendDocument
    }

    // 在发送方邮箱外等待收方 FriendActor 落库，双方互送时不会互相等待。
    private suspend fun callFriendActorDeliverGift(senderId: Long, targetId: Long): Boolean {
        val friendInternalSyncAnswer: FriendInternalSyncAnswer? = actorManagerService.callProto(
            FriendActorId(targetId),
            FriendInternalSyncAsk.newBuilder()
                .setAction(FriendSyncActionType.FriendSyncReceiveGift)
                .setPeerPlayerId(senderId)
                .setTimestamp(GameClock.nowMillis())
                .build(),
        )
        return friendInternalSyncAnswer?.ok == true
    }

    /*
     功能：向对方的好友 Actor 投递关系或礼物变更。
     */
    private fun postFriendActorSync(targetPlayerId: Long, action: FriendSyncActionType, peerId: Long, timestamp: Long) {
        actorManagerService.postProto(
            FriendActorId(targetPlayerId),
            FriendInternalSyncAsk.newBuilder()
                .setAction(action)
                .setPeerPlayerId(peerId)
                .setTimestamp(timestamp)
                .build(),
        )
    }

    /*
     功能：通知在线客户端刷新好友数据。
     */
    private fun postGameFriendUpdate(playerId: Long, reason: String) {
        centerPlayerService.postGamePushToPlayer(
            playerId,
            FriendUpdatePush.newBuilder().setReason(reason).build(),
        )
    }


}
