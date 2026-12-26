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
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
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
        val playerActorState = eventData.playerActorState
        val refreshedProfile = taskManager.refreshPlayerAllTask(playerActorState.dbPlayer, eventData.now)
        if (refreshedProfile !== playerActorState.dbPlayer) {
            playerActorState.dbPlayer = refreshedProfile
        }
    }

    private suspend fun onPlayerSyncModuleData(eventData: PlayerSyncModuleDataEventData) {
        pushTasks(eventData.playerActorState)
    }

    private suspend fun onChangeToTaskTypeCountEvent(eventData: IPlayerEventData) {
        // 1. 若属于对局结算事件，先按周期与 replayId 去重记录有效对局元数据
        val playerActorState = eventData.playerActorState ?: return
        var targetOwnerSet: Set<Int>? = null
        if (eventData is PlayerGameSettledEventData) {
            val (updatedProfile, eligibleOwnerSet) = taskManager.recordSettlementMeta(
                playerActorState.dbPlayer,
                eventData,
            )
            playerActorState.dbPlayer = updatedProfile
            if (eligibleOwnerSet.isEmpty()) {
                return
            }
            targetOwnerSet = eligibleOwnerSet
        }
        // 2. 将业务事件转换为标准任务计数/状态事件列表
        val taskEventList = taskCountManager.createTaskTypeCountEventDataList(eventData, targetOwnerSet)
        if (taskEventList.isEmpty()) {
            return
        }
        // 3. 依次派发任务变化事件，若主档任务数据产生变动则推送最新任务列表
        val beforeProfile = playerActorState.dbPlayer
        for (taskEvent in taskEventList) {
            eventService.sendEventData(taskEvent)
        }
        if (playerActorState.dbPlayer != beforeProfile) {
            pushTasks(playerActorState)
        }
    }

    private suspend fun onTaskTypeCount(eventData: TaskTypeCountEventData) {
        val playerActorState = eventData.playerActorState ?: return
        val nowMillis = GameClock.nowMillis()
        val updatedProfile = taskManager.onTaskTypeCount(playerActorState.dbPlayer, eventData, nowMillis)
        if (updatedProfile !== playerActorState.dbPlayer) {
            playerActorState.dbPlayer = updatedProfile
        }
    }

    /*
     功能：向在线玩家推送最新任务与活跃度清单。
     */
    suspend fun pushTasks(playerActorState: PlayerActorState) {
        val nowMillis = GameClock.nowMillis()
        val refreshedProfile = taskManager.refreshPlayerAllTask(playerActorState.dbPlayer, nowMillis)
        if (refreshedProfile !== playerActorState.dbPlayer) {
            playerActorState.dbPlayer = refreshedProfile
        }
        playerService.postToClient(
            playerActorState,
            TaskUpdatePush.newBuilder()
                .addAllPages(taskProtoManager.buildAllPages(playerActorState.dbPlayer, nowMillis))
                .build(),
        )
    }

    /*
     功能：离线五子棋对局结算复用同一套计数型与状态型任务推进链路，返回更新后的玩家主档。
     */
    fun recordOfflineGomokuSettlement(profile: DbPlayer, gameGomokuSettleAsk: GameGomokuSettleAsk): DbPlayer {
        val nowMillis = GameClock.nowMillis()
        val settledEvent = PlayerGameSettledEventData.fromGomoku(
            playerActorState = null,
            settlement = gameGomokuSettleAsk,
            nowMillis = nowMillis,
        )
        return applyOfflineSettledEvent(profile, settledEvent, nowMillis)
    }

    /*
     功能：离线斗地主对局结算复用同一套计数型与状态型任务推进链路，返回更新后的玩家主档。
     */
    fun recordOfflineDdzSettlement(profile: DbPlayer, gameDdzSettleAsk: GameDdzSettleAsk): DbPlayer {
        val nowMillis = GameClock.nowMillis()
        val settledEvent = PlayerGameSettledEventData.fromDdz(
            playerActorState = null,
            settlement = gameDdzSettleAsk,
            nowMillis = nowMillis,
        )
        return applyOfflineSettledEvent(profile, settledEvent, nowMillis)
    }

    /*
     功能：离线经典麻将对局结算复用同一套计数型与状态型任务推进链路，返回更新后的玩家主档。
     */
    fun recordOfflineMjSettlement(profile: DbPlayer, gameMjSettleAsk: GameMjSettleAsk): DbPlayer {
        val nowMillis = GameClock.nowMillis()
        val settledEvent = PlayerGameSettledEventData.fromMahjong(
            playerActorState = null,
            settlement = gameMjSettleAsk,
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
        // 1. 校验存在有效捕鱼计数并构造离线捕鱼事件数据
        if (caughtCount <= 0 && bossCaughtCount <= 0) {
            return profile
        }
        val nowMillis = GameClock.nowMillis()
        val fishEvent = PlayerFishCaughtEventData(
            playerActorState = null,
            caughtCount = caughtCount,
            bossCaughtCount = bossCaughtCount,
            earnedBeans = earnedBeans,
            happenedAtMillis = if (happenedAtMillis > 0L) happenedAtMillis else nowMillis,
        )
        // 2. 转换为任务计数事件并依次推进离线玩家任务进度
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
    fun recordOfflineMobaSettlement(profile: DbPlayer, gameMobaSettleAsk: GameMobaSettleAsk): DbPlayer {
        // 1. 推进 MOBA 离线终局对局数与胜场等通用结算任务
        val nowMillis = GameClock.nowMillis()
        val settledEvent = PlayerGameSettledEventData.fromMoba(
            playerActorState = null,
            settlement = gameMobaSettleAsk,
            nowMillis = nowMillis,
        )
        var currentProfile = applyOfflineSettledEvent(profile, settledEvent, nowMillis)
        // 2. 若本局包含击杀助攻或推塔统计，继续推进对应专项计数任务
        val killAssistCount = gameMobaSettleAsk.kills + gameMobaSettleAsk.assists
        if (killAssistCount > 0 || gameMobaSettleAsk.towersDestroyed > 0) {
            val mobaEvent = PlayerMobaStatsEventData(
                playerActorState = null,
                killAssistCount = killAssistCount,
                towersDestroyed = gameMobaSettleAsk.towersDestroyed,
                happenedAtMillis = if (gameMobaSettleAsk.endedAtMillis > 0L) gameMobaSettleAsk.endedAtMillis else nowMillis,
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
        // 1. 记录离线结算去重元数据并获取允许推进任务的周期归属集合
        val (metaUpdatedProfile, eligibleOwnerSet) = taskManager.recordSettlementMeta(profile, settledEvent)
        if (eligibleOwnerSet.isEmpty()) {
            return metaUpdatedProfile
        }
        // 2. 转换为任务计数/状态事件并逐条更新离线玩家主档任务进度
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
    suspend fun handleTaskList(playerActor: PlayerActor) {
        // 1. 按当前逻辑时间刷新玩家全部周期任务及状态型任务进度
        val playerActorState = playerActor.state
        val nowMillis = GameClock.nowMillis()
        val refreshedProfile = taskManager.refreshPlayerAllTask(playerActorState.dbPlayer, nowMillis)
        if (refreshedProfile !== playerActorState.dbPlayer) {
            playerActorState.dbPlayer = refreshedProfile
        }
        // 2. 组装全归属任务页签响应并推送给客户端
        playerService.postToClient(
            playerActorState,
            TaskListResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .addAllPages(taskProtoManager.buildAllPages(playerActorState.dbPlayer, nowMillis))
                .build(),
        )
    }

    /*
     功能：在玩家邮箱内校验周期、领取任务与活跃度档位奖励，并同步最新豆数与榜单。
     */
    suspend fun handleTaskClaim(playerActor: PlayerActor, taskClaimReq: TaskClaimReq) {
        // 1. 执行任务/活跃度领奖校验与发奖，并更新内存玩家档案
        val playerActorState = playerActor.state
        val nowMillis = GameClock.nowMillis()
        val profileBeforeClaim = playerActorState.dbPlayer
        val (errorCode, profileAfterClaim) = taskManager.claim(profileBeforeClaim, taskClaimReq, nowMillis)
        if (profileAfterClaim !== profileBeforeClaim) {
            playerActorState.dbPlayer = profileAfterClaim
        }
        // 2. 计算实际增豆量，领奖成功时同步资产给客户端并回发领奖结果
        val addedBeans = if (errorCode == ErrorCode.ErrOk) {
            profileAfterClaim.beans - profileBeforeClaim.beans
        } else {
            0L
        }
        if (errorCode == ErrorCode.ErrOk) {
            playerService.postPlayerInfoSync(playerActorState)
        }
        playerService.postToClient(
            playerActorState,
            TaskClaimResp.newBuilder()
                .setCode(errorCode)
                .setAddedBeans(addedBeans)
                .addAllPages(taskProtoManager.buildAllPages(playerActorState.dbPlayer, nowMillis))
                .build(),
        )
        // 3. 领奖成功后同步更新排行榜与 Center 在线摘要
        if (errorCode == ErrorCode.ErrOk) {
            rankService.syncPlayerRank(playerActorState.dbPlayer)
            playerService.postCenterUpdatePlayerBrief(playerActorState.dbPlayer, online = true)
        }
    }
}
