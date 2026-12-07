package game.game.modules.task

import game.common.db.DbPlayer
import game.common.modules.event.EventService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.event.model.IPlayerEventData
import game.game.modules.event.model.PlayerFishCaughtEventData
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.event.model.PlayerLoginEventData
import game.game.modules.event.model.PlayerMobaStatsEventData
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.event.model.TaskTypeCountEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.rank.RankService
import game.game.modules.task.manager.TaskCountManager
import game.game.modules.task.manager.TaskEventTypeManager
import game.game.modules.task.manager.TaskManager
import game.game.modules.task.manager.TaskProtoManager
import game.proto.ErrorCode
import game.proto.TaskClaimReq
import game.proto.TaskClaimResp
import game.proto.TaskListResp
import game.proto.TaskUpdatePush
import game.rpc.proto.GameDdzSettleAsk
import game.rpc.proto.GameGomokuSettleAsk
import game.rpc.proto.GameMjSettleAsk
import game.rpc.proto.GameMobaSettleAsk

/**
 * 任务领域唯一对外入口：负责事件注册、客户端协议处理与离线结算任务推进。
 */
object TaskService : IService {
    private val taskManager: TaskManager
        get() = SingletonFactory.getInst(TaskManager::class.java)

    private val taskProtoManager: TaskProtoManager
        get() = SingletonFactory.getInst(TaskProtoManager::class.java)

    private val taskCountManager: TaskCountManager
        get() = SingletonFactory.getInst(TaskCountManager::class.java)

    private val taskEventTypeManager: TaskEventTypeManager
        get() = SingletonFactory.getInst(TaskEventTypeManager::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    override fun onInit() {
        eventService.register(PlayerLoginEventData::class.java, this, ::onPlayerLoginOrCrossDay)
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)

        // 统一订阅计数型与状态型任务关心的全部业务事件，再转换为 TaskTypeCountEventData 消费。
        for (eventClass in taskEventTypeManager.getAllEventClassSet()) {
            registerBusinessEvent(eventClass)
        }
        eventService.register(TaskTypeCountEventData::class.java, this, ::onTaskTypeCount)
    }

    private fun <T : IPlayerEventData> registerBusinessEvent(eventClass: Class<T>) {
        eventService.register(eventClass, this) { eventData ->
            onChangeToTaskTypeCountEvent(eventData)
        }
    }

    private suspend fun onPlayerLoginOrCrossDay(eventData: PlayerLoginEventData) {
        val refreshedProfile = taskManager.refreshPlayerAllTask(eventData.player.dbPlayer, eventData.now)
        if (refreshedProfile !== eventData.player.dbPlayer) {
            eventData.player.dbPlayer = refreshedProfile
        }
    }

    private suspend fun onPlayerSyncModuleData(eventData: PlayerSyncModuleDataEventData) {
        pushTasks(eventData.player)
    }

    private suspend fun onChangeToTaskTypeCountEvent(eventData: IPlayerEventData) {
        val onlinePlayer = eventData.player ?: return
        var targetOwnerSet: Set<Int>? = null
        if (eventData is PlayerGameSettledEventData) {
            val (updatedProfile, eligibleOwnerSet) = taskManager.recordSettlementMeta(
                onlinePlayer.dbPlayer,
                eventData,
            )
            onlinePlayer.dbPlayer = updatedProfile
            if (eligibleOwnerSet.isEmpty()) {
                return
            }
            targetOwnerSet = eligibleOwnerSet
        }
        val taskEventList = taskCountManager.createTaskTypeCountEventDataList(eventData, targetOwnerSet)
        if (taskEventList.isEmpty()) {
            return
        }
        val beforeProfile = onlinePlayer.dbPlayer
        for (taskEvent in taskEventList) {
            eventService.sendEventData(taskEvent)
        }
        if (onlinePlayer.dbPlayer != beforeProfile) {
            pushTasks(onlinePlayer)
        }
    }

    private suspend fun onTaskTypeCount(eventData: TaskTypeCountEventData) {
        val onlinePlayer = eventData.player ?: return
        val nowMillis = GameClock.nowMillis()
        val updatedProfile = taskManager.onTaskTypeCount(onlinePlayer.dbPlayer, eventData, nowMillis)
        if (updatedProfile !== onlinePlayer.dbPlayer) {
            onlinePlayer.dbPlayer = updatedProfile
        }
    }

    /*
     功能：向在线玩家推送最新任务与活跃度清单。
     */
    suspend fun pushTasks(player: Player) {
        val nowMillis = GameClock.nowMillis()
        val refreshedProfile = taskManager.refreshPlayerAllTask(player.dbPlayer, nowMillis)
        if (refreshedProfile !== player.dbPlayer) {
            player.dbPlayer = refreshedProfile
        }
        playerService.postToClient(
            player,
            TaskUpdatePush.newBuilder()
                .addAllPages(taskProtoManager.buildAllPages(player.dbPlayer, nowMillis))
                .build(),
        )
    }

    /*
     功能：离线五子棋对局结算复用同一套计数型与状态型任务推进链路，返回更新后的玩家主档。
     */
    fun recordOfflineGomokuSettlement(profile: DbPlayer, settlement: GameGomokuSettleAsk): DbPlayer {
        val nowMillis = GameClock.nowMillis()
        val settledEvent = PlayerGameSettledEventData.fromGomoku(
            player = null,
            settlement = settlement,
            nowMillis = nowMillis,
        )
        return applyOfflineSettledEvent(profile, settledEvent, nowMillis)
    }

    /*
     功能：离线斗地主对局结算复用同一套计数型与状态型任务推进链路，返回更新后的玩家主档。
     */
    fun recordOfflineDdzSettlement(profile: DbPlayer, settlement: GameDdzSettleAsk): DbPlayer {
        val nowMillis = GameClock.nowMillis()
        val settledEvent = PlayerGameSettledEventData.fromDdz(
            player = null,
            settlement = settlement,
            nowMillis = nowMillis,
        )
        return applyOfflineSettledEvent(profile, settledEvent, nowMillis)
    }

    /*
     功能：离线经典麻将对局结算复用同一套计数型与状态型任务推进链路，返回更新后的玩家主档。
     */
    fun recordOfflineMjSettlement(profile: DbPlayer, settlement: GameMjSettleAsk): DbPlayer {
        val nowMillis = GameClock.nowMillis()
        val settledEvent = PlayerGameSettledEventData.fromMahjong(
            player = null,
            settlement = settlement,
            nowMillis = nowMillis,
        )
        return applyOfflineSettledEvent(profile, settledEvent, nowMillis)
    }

    /*
     功能：离线捕鱼捕获批量入账或断线超时结清复用同一套计数型任务推进链路，返回更新后的玩家主档。
     */
    fun recordOfflineFishCaught(
        profile: DbPlayer,
        caughtCount: Int,
        bossCaughtCount: Int,
        earnedBeans: Long,
        happenedAtMillis: Long,
    ): DbPlayer {
        if (caughtCount <= 0 && bossCaughtCount <= 0) {
            return profile
        }
        val nowMillis = GameClock.nowMillis()
        val fishEvent = PlayerFishCaughtEventData(
            player = null,
            caughtCount = caughtCount,
            bossCaughtCount = bossCaughtCount,
            earnedBeans = earnedBeans,
            happenedAtMillis = if (happenedAtMillis > 0L) happenedAtMillis else nowMillis,
        )
        var currentProfile = profile
        val taskEventList = taskCountManager.createTaskTypeCountEventDataList(fishEvent)
        for (taskEvent in taskEventList) {
            currentProfile = taskManager.onTaskTypeCount(currentProfile, taskEvent, nowMillis)
        }
        return currentProfile
    }

    /*
     功能：离线英雄峡谷终局结算复用同一套计数型与状态型任务推进链路（含对局数/胜场/击杀助攻/推塔），返回更新后的玩家主档。
     */
    fun recordOfflineMobaSettlement(profile: DbPlayer, settlement: GameMobaSettleAsk): DbPlayer {
        val nowMillis = GameClock.nowMillis()
        val settledEvent = PlayerGameSettledEventData.fromMoba(
            player = null,
            settlement = settlement,
            nowMillis = nowMillis,
        )
        var currentProfile = applyOfflineSettledEvent(profile, settledEvent, nowMillis)
        val killAssist = settlement.kills + settlement.assists
        if (killAssist > 0 || settlement.towersDestroyed > 0) {
            val mobaEvent = PlayerMobaStatsEventData(
                player = null,
                killAssistCount = killAssist,
                towersDestroyed = settlement.towersDestroyed,
                happenedAtMillis = if (settlement.endedAtMillis > 0L) settlement.endedAtMillis else nowMillis,
            )
            val taskEventList = taskCountManager.createTaskTypeCountEventDataList(mobaEvent)
            for (taskEvent in taskEventList) {
                currentProfile = taskManager.onTaskTypeCount(currentProfile, taskEvent, nowMillis)
            }
        }
        return currentProfile
    }

    private fun applyOfflineSettledEvent(
        profile: DbPlayer,
        settledEvent: PlayerGameSettledEventData,
        nowMillis: Long,
    ): DbPlayer {
        val (metaUpdatedProfile, eligibleOwnerSet) = taskManager.recordSettlementMeta(profile, settledEvent)
        if (eligibleOwnerSet.isEmpty()) {
            return metaUpdatedProfile
        }
        var currentProfile = metaUpdatedProfile
        val taskEventList = taskCountManager.createTaskTypeCountEventDataList(settledEvent, eligibleOwnerSet)
        for (taskEvent in taskEventList) {
            currentProfile = taskManager.onTaskTypeCount(currentProfile, taskEvent, nowMillis)
        }
        return currentProfile
    }

    /*
     功能：查询当前玩家全部归属的任务进度及活跃度档位。
     */
    suspend fun handleTaskList(player: Player) {
        val nowMillis = GameClock.nowMillis()
        val refreshedProfile = taskManager.refreshPlayerAllTask(player.dbPlayer, nowMillis)
        if (refreshedProfile !== player.dbPlayer) {
            player.dbPlayer = refreshedProfile
        }
        playerService.postToClient(
            player,
            TaskListResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .addAllPages(taskProtoManager.buildAllPages(player.dbPlayer, nowMillis))
                .build(),
        )
    }

    /*
     功能：在玩家邮箱内校验周期、领取任务与活跃度档位奖励，并同步最新豆数与榜单。
     */
    suspend fun handleTaskClaim(player: Player, request: TaskClaimReq) {
        val nowMillis = GameClock.nowMillis()
        val profileBeforeClaim = player.dbPlayer
        val (errorCode, profileAfterClaim) = taskManager.claim(profileBeforeClaim, request, nowMillis)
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
            TaskClaimResp.newBuilder()
                .setCode(errorCode)
                .setAddedBeans(addedBeans)
                .addAllPages(taskProtoManager.buildAllPages(player.dbPlayer, nowMillis))
                .build(),
        )
        if (errorCode == ErrorCode.ErrOk) {
            rankService.syncPlayerRank(player.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(player.dbPlayer, online = true)
        }
    }
}
