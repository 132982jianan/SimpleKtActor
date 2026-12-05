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
import game.game.modules.player.model.Player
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

    private suspend fun onPlayerLoginOrCrossDay(eventData: PlayerLoginEventData) {
        val refreshedProfile = activityManager.refreshPlayerActivities(eventData.player.dbPlayer, eventData.now)
        if (refreshedProfile !== eventData.player.dbPlayer) {
            eventData.player.dbPlayer = refreshedProfile
        }
    }

    private suspend fun onPlayerSyncModuleData(eventData: PlayerSyncModuleDataEventData) {
        pushActivities(eventData.player)
    }

    private suspend fun onPlayerMinuteHeartbeat(eventData: PlayerMinuteHeartbeatEventData) {
        val player = eventData.player
        val beforeProfile = player.dbPlayer
        val refreshedProfile = activityManager.refreshPlayerActivities(beforeProfile, eventData.nowMillis)
        if (refreshedProfile !== beforeProfile) {
            player.dbPlayer = refreshedProfile
            playerService.postToClient(
                player,
                ActivityUpdatePush.newBuilder()
                    .addAllTabs(activityProtoManager.buildTabViews(refreshedProfile, eventData.nowMillis))
                    .build(),
            )
        }
    }

    /*
     功能：向在线玩家推送最新开放的活动页签及进度状态。
     */
    suspend fun pushActivities(player: Player) {
        val nowMillis = GameClock.nowMillis()
        val refreshedProfile = activityManager.refreshPlayerActivities(player.dbPlayer, nowMillis)
        if (refreshedProfile !== player.dbPlayer) {
            player.dbPlayer = refreshedProfile
        }
        playerService.postToClient(
            player,
            ActivityUpdatePush.newBuilder()
                .addAllTabs(activityProtoManager.buildTabViews(player.dbPlayer, nowMillis))
                .build(),
        )
    }

    /*
     功能：响应客户端查询当前开放活动列表，先按当前逻辑时间刷新活动窗口再返回视图。
     */
    suspend fun handleActivityList(player: Player) {
        val nowMillis = GameClock.nowMillis()
        val refreshedProfile = activityManager.refreshPlayerActivities(player.dbPlayer, nowMillis)
        if (refreshedProfile !== player.dbPlayer) {
            player.dbPlayer = refreshedProfile
        }
        playerService.postToClient(
            player,
            ActivityListResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .addAllTabs(activityProtoManager.buildTabViews(player.dbPlayer, nowMillis))
                .build(),
        )
    }

    /*
     功能：处理签到活动的每日签到或累签宝箱领取，发放豆子并同步余额、排行榜与最新活动数据。
     */
    suspend fun handleActivitySign(player: Player, request: ActivitySignReq) {
        val nowMillis = GameClock.nowMillis()
        val profileBeforeSign = player.dbPlayer
        val (errorCode, profileAfterSign) = activityManager.handleSign(profileBeforeSign, request, nowMillis)
        if (profileAfterSign !== profileBeforeSign) {
            player.dbPlayer = profileAfterSign
        }
        val addedBeans = if (errorCode == ErrorCode.ErrOk) {
            profileAfterSign.beans - profileBeforeSign.beans
        } else {
            0L
        }
        if (errorCode == ErrorCode.ErrOk) {
            playerService.postPlayerInfoSync(player)
        }
        playerService.postToClient(
            player,
            ActivitySignResp.newBuilder()
                .setCode(errorCode)
                .setAddedBeans(addedBeans)
                .addAllTabs(activityProtoManager.buildTabViews(player.dbPlayer, nowMillis))
                .build(),
        )
        if (errorCode == ErrorCode.ErrOk) {
            rankService.syncPlayerRank(player.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        }
    }

    /*
     功能：处理定时吉时福利领取，发放豆子并同步余额、排行榜与最新活动列表。
     */
    suspend fun handleActivityTimeGiftClaim(player: Player, request: ActivityTimeGiftClaimReq) {
        val nowMillis = GameClock.nowMillis()
        val profileBeforeClaim = player.dbPlayer
        val (errorCode, profileAfterClaim) = activityManager.handleTimeGiftClaim(profileBeforeClaim, request, nowMillis)
        if (profileAfterClaim !== profileBeforeClaim) {
            player.dbPlayer = profileAfterClaim
        }
        val addedBeans = if (errorCode == ErrorCode.ErrOk) {
            profileAfterClaim.beans - profileBeforeClaim.beans
        } else {
            0L
        }
        if (errorCode == ErrorCode.ErrOk) {
            playerService.postPlayerInfoSync(player)
        }
        playerService.postToClient(
            player,
            ActivityTimeGiftClaimResp.newBuilder()
                .setCode(errorCode)
                .setAddedBeans(addedBeans)
                .addAllTabs(activityProtoManager.buildTabViews(player.dbPlayer, nowMillis))
                .build(),
        )
        if (errorCode == ErrorCode.ErrOk) {
            rankService.syncPlayerRank(player.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        }
    }
}
