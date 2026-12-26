package game.game.modules.activity

import game.common.modules.event.EventService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.activity.manager.ActivityManager
import game.game.modules.activity.manager.ActivityProtoManager
import game.game.modules.event.model.PlayerLoginEventData
import game.game.modules.event.model.PlayerMinuteHeartbeatEventData
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.rank.RankService
import game.proto.ActivityListResp
import game.proto.ActivitySignReq
import game.proto.ActivitySignResp
import game.proto.ActivityTimeGiftClaimReq
import game.proto.ActivityTimeGiftClaimResp
import game.proto.ActivityUpdatePush
import game.proto.ErrorCode

/**
 * 活动领域唯一对外入口：负责登录/跨天刷新、活动列表同步及各子活动操作入口。
 */
object ActivityService : IService {
    private val activityManager: ActivityManager
        get() = SingletonFactory.getInst(ActivityManager::class.java)

    private val activityProtoManager: ActivityProtoManager
        get() = SingletonFactory.getInst(ActivityProtoManager::class.java)

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    override fun onInit() {
        eventService.register(PlayerLoginEventData::class.java, this, ::onPlayerLoginOrCrossDay)
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
        eventService.register(PlayerMinuteHeartbeatEventData::class.java, this, ::onPlayerMinuteHeartbeat)
    }

    private suspend fun onPlayerLoginOrCrossDay(playerLoginEventData: PlayerLoginEventData) {
        val playerActorState = playerLoginEventData.playerActorState
        val refreshedProfile = activityManager.refreshPlayerActivities(playerActorState.dbPlayer, playerLoginEventData.now)
        if (refreshedProfile !== playerActorState.dbPlayer) {
            playerActorState.dbPlayer = refreshedProfile
        }
    }

    private suspend fun onPlayerSyncModuleData(playerSyncModuleDataEventData: PlayerSyncModuleDataEventData) {
        pushActivities(playerSyncModuleDataEventData.playerActorState)
    }

    private suspend fun onPlayerMinuteHeartbeat(playerMinuteHeartbeatEventData: PlayerMinuteHeartbeatEventData) {
        // 1. 按分钟心跳时间重新计算玩家活动开启与结束状态
        val playerActorState = playerMinuteHeartbeatEventData.playerActorState
        val beforeProfile = playerActorState.dbPlayer
        val refreshedProfile = activityManager.refreshPlayerActivities(beforeProfile, playerMinuteHeartbeatEventData.nowMillis)
        // 2. 活动状态发生变化时更新玩家档案并推送最新活动页签
        if (refreshedProfile !== beforeProfile) {
            playerActorState.dbPlayer = refreshedProfile
            playerService.postToClient(
                playerActorState,
                ActivityUpdatePush.newBuilder()
                    .addAllTabs(activityProtoManager.buildTabViews(refreshedProfile, playerMinuteHeartbeatEventData.nowMillis))
                    .build(),
            )
        }
    }

    /*
     功能：向在线玩家推送最新开放的活动页签及进度状态。
     */
    suspend fun pushActivities(playerActorState: PlayerActorState) {
        val nowMillis = GameClock.nowMillis()
        val refreshedProfile = activityManager.refreshPlayerActivities(playerActorState.dbPlayer, nowMillis)
        if (refreshedProfile !== playerActorState.dbPlayer) {
            playerActorState.dbPlayer = refreshedProfile
        }
        playerService.postToClient(
            playerActorState,
            ActivityUpdatePush.newBuilder()
                .addAllTabs(activityProtoManager.buildTabViews(playerActorState.dbPlayer, nowMillis))
                .build(),
        )
    }

    /*
     功能：响应客户端查询当前开放活动列表，先按当前逻辑时间刷新活动窗口再返回视图。
     */
    suspend fun handleActivityList(playerActor: PlayerActor) {
        // 1. 按当前逻辑时间刷新玩家活动窗口并在变化时更新档案
        val playerActorState = playerActor.state
        val nowMillis = GameClock.nowMillis()
        val refreshedProfile = activityManager.refreshPlayerActivities(playerActorState.dbPlayer, nowMillis)
        if (refreshedProfile !== playerActorState.dbPlayer) {
            playerActorState.dbPlayer = refreshedProfile
        }
        // 2. 组装开放活动页签视图并返回客户端
        playerService.postToClient(
            playerActorState,
            ActivityListResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .addAllTabs(activityProtoManager.buildTabViews(playerActorState.dbPlayer, nowMillis))
                .build(),
        )
    }

    /*
     功能：处理签到活动的每日签到或累签宝箱领取，发放豆子并同步余额、排行榜与最新活动数据。
     */
    suspend fun handleActivitySign(playerActor: PlayerActor, activitySignReq: ActivitySignReq) {
        // 1. 执行签到或累签宝箱领取并回写更新后的玩家档案
        val playerActorState = playerActor.state
        val nowMillis = GameClock.nowMillis()
        val profileBeforeSign = playerActorState.dbPlayer
        val (errorCode, profileAfterSign) = activityManager.handleSign(profileBeforeSign, activitySignReq, nowMillis)
        if (profileAfterSign !== profileBeforeSign) {
            playerActorState.dbPlayer = profileAfterSign
        }
        // 2. 计算本次新增豆数并在成功时向客户端同步基础资产信息
        val addedBeans = if (errorCode == ErrorCode.ErrOk) {
            profileAfterSign.beans - profileBeforeSign.beans
        } else {
            0L
        }
        if (errorCode == ErrorCode.ErrOk) {
            playerService.postPlayerInfoSync(playerActorState)
        }
        // 3. 返回签到响应与最新活动页签，并同步排行榜与 Center 玩家摘要
        playerService.postToClient(
            playerActorState,
            ActivitySignResp.newBuilder()
                .setCode(errorCode)
                .setAddedBeans(addedBeans)
                .addAllTabs(activityProtoManager.buildTabViews(playerActorState.dbPlayer, nowMillis))
                .build(),
        )
        if (errorCode == ErrorCode.ErrOk) {
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        }
    }

    /*
     功能：处理定时吉时福利领取，发放豆子并同步余额、排行榜与最新活动列表。
     */
    suspend fun handleActivityTimeGiftClaim(playerActor: PlayerActor, activityTimeGiftClaimReq: ActivityTimeGiftClaimReq) {
        // 1. 执行定时吉时福利领取并回写更新后的玩家档案
        val playerActorState = playerActor.state
        val nowMillis = GameClock.nowMillis()
        val profileBeforeClaim = playerActorState.dbPlayer
        val (errorCode, profileAfterClaim) = activityManager.handleTimeGiftClaim(profileBeforeClaim, activityTimeGiftClaimReq, nowMillis)
        if (profileAfterClaim !== profileBeforeClaim) {
            playerActorState.dbPlayer = profileAfterClaim
        }
        // 2. 计算本次新增豆数并在成功时向客户端同步基础资产信息
        val addedBeans = if (errorCode == ErrorCode.ErrOk) {
            profileAfterClaim.beans - profileBeforeClaim.beans
        } else {
            0L
        }
        if (errorCode == ErrorCode.ErrOk) {
            playerService.postPlayerInfoSync(playerActorState)
        }
        // 3. 返回领取响应与最新活动页签，并同步排行榜与 Center 玩家摘要
        playerService.postToClient(
            playerActorState,
            ActivityTimeGiftClaimResp.newBuilder()
                .setCode(errorCode)
                .setAddedBeans(addedBeans)
                .addAllTabs(activityProtoManager.buildTabViews(playerActorState.dbPlayer, nowMillis))
                .build(),
        )
        if (errorCode == ErrorCode.ErrOk) {
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        }
    }
}
