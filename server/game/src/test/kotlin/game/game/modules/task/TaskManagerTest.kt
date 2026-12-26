package game.game.modules.task

import com.google.gson.JsonParser
import game.common.db.DbPlayer
import game.common.modules.task.config.TaskConfigModule
import game.common.service.SingletonFactory
import game.common.xls.ETaskOwner
import game.common.xls.ETaskType
import game.common.xls.Tables
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.event.model.TaskTypeCountEventData
import game.game.modules.task.enums.EnumTaskOwner
import game.game.modules.task.enums.EnumTaskStatus
import game.game.modules.task.manager.TaskCalCountManager
import game.game.modules.task.manager.TaskCountManager
import game.game.modules.task.manager.TaskEventTypeManager
import game.game.modules.task.manager.TaskManager
import game.game.modules.task.manager.TaskProtoManager
import game.proto.ErrorCode
import game.proto.GomokuGameOverReason
import game.proto.TaskClaimKind
import game.proto.TaskClaimReq
import game.proto.TaskPeriod
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import game.rpc.proto.GameDdzSettleAsk
import game.rpc.proto.GameGomokuSettleAsk

class TaskManagerTest {
    private val sunday = Instant.parse("2026-12-06T15:59:59Z").toEpochMilli()
    private val monday = sunday + 1000L
    private val initialProfile = DbPlayer(1L, "account", 1, "棋手", 1000, items = DbPlayer.defaultItems(950L))

    private val taskCalCountManager = TaskCalCountManager()

    @BeforeTest
    fun setUp() {
        SingletonFactory.clear()
        SingletonFactory.register(
            listOf(
                TaskEventTypeManager,
                taskCalCountManager,
                TaskCountManager,
                TaskManager,
                TaskProtoManager,
            ),
        )
        TaskConfigModule.loadConfig(loadTables())
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    @Test
    fun firstLossBulkClaimIncludesNewTierAndIsIdempotent() {
        val played = applySettlement(initialProfile)
        val dailyCycle = TaskManager.cycleAt(ETaskOwner.day, sunday)
        val (claimCode, claimedProfile) = TaskManager.claim(played, buildClaimReq(dailyCycle.periodStart.toString()), sunday)

        assertEquals(ErrorCode.ErrOk, claimCode)
        assertEquals(1000L, claimedProfile.beans)

        val dailyProgress = TaskManager.getTaskProgress(claimedProfile, ETaskOwner.day)
        assertEquals(EnumTaskStatus.DONE.value, dailyProgress.tasks[101]?.status)
        assertEquals(40, dailyProgress.activity)
        assertEquals(setOf(1), dailyProgress.claimedTiers)
        assertEquals(
            TaskManager.getTaskProgress(played, ETaskOwner.week),
            TaskManager.getTaskProgress(claimedProfile, ETaskOwner.week),
        )

        val secondClaim = TaskManager.claim(claimedProfile, buildClaimReq(dailyCycle.periodStart.toString()), sunday)
        assertEquals(ErrorCode.TaskRewardUnavailable to claimedProfile, secondClaim)
    }

    @Test
    fun separateClaimsAndInsufficientOrInvalidRequests() {
        val played = applySettlement(initialProfile)
        val periodStart = TaskManager.cycleAt(ETaskOwner.day, sunday).periodStart.toString()

        val tierReq = buildClaimReq(periodStart, TaskClaimKind.TaskClaimTier, 1)
        val (prematureCode, _) = TaskManager.claim(played, tierReq, sunday)
        assertEquals(ErrorCode.TaskRewardUnavailable, prematureCode)

        val (itemCode, afterItemProfile) = TaskManager.claim(played, buildClaimReq(periodStart, TaskClaimKind.TaskClaimItem, 101), sunday)
        assertEquals(ErrorCode.ErrOk, itemCode)
        assertEquals(970L, afterItemProfile.beans)

        val (tierCode, afterTierProfile) = TaskManager.claim(afterItemProfile, tierReq, sunday)
        assertEquals(ErrorCode.ErrOk, tierCode)
        assertEquals(1000L, afterTierProfile.beans)

        val invalidAllReq = buildClaimReq(periodStart, TaskClaimKind.TaskClaimAll, 101)
        assertEquals(ErrorCode.ErrInvalidParam, TaskManager.claim(played, invalidAllReq, sunday).first)

        val overflowProfile = played.withBeans(Long.MAX_VALUE)
        assertEquals(ErrorCode.ErrInvalidParam, TaskManager.claim(overflowProfile, buildClaimReq(periodStart), sunday).first)
    }

    @Test
    fun expiryAndShanghaiMondayBoundary() {
        val sundayDaily = TaskManager.cycleAt(ETaskOwner.day, sunday)
        val sundayWeekly = TaskManager.cycleAt(ETaskOwner.week, sunday)
        val mondayDaily = TaskManager.cycleAt(ETaskOwner.day, monday)
        val mondayWeekly = TaskManager.cycleAt(ETaskOwner.week, monday)

        assertEquals("2026-12-07", mondayDaily.periodStart.toString())
        assertEquals(mondayDaily.periodStart, mondayWeekly.periodStart)
        assertEquals(monday, sundayDaily.expiresAt)
        assertEquals(monday, sundayWeekly.expiresAt)

        val played = applySettlement(initialProfile)
        val (expiredCode, expiredProfile) = TaskManager.claim(played, buildClaimReq(sundayDaily.periodStart.toString()), monday)
        assertEquals(ErrorCode.TaskPeriodExpired, expiredCode)
        assertEquals(0L, TaskManager.getTaskProgress(expiredProfile, ETaskOwner.week).tasks[201]?.progress)

        val crossBoundarySettled = applySettlement(initialProfile, end = sunday, now = monday)
        assertEquals(0L, TaskManager.getTaskProgress(crossBoundarySettled, ETaskOwner.day).tasks[101]?.progress)
        assertEquals(0L, TaskManager.getTaskProgress(crossBoundarySettled, ETaskOwner.week).tasks[201]?.progress)

        val lateTuesday = applySettlement(initialProfile, end = monday, now = monday + 86_400_000L)
        assertEquals(0L, TaskManager.getTaskProgress(lateTuesday, ETaskOwner.day).tasks[101]?.progress)
        assertEquals(1L, TaskManager.getTaskProgress(lateTuesday, ETaskOwner.week).tasks[201]?.progress)
    }

    @Test
    fun onlyEligibleGamesCountAndReplayDeliveryIsIdempotent() {
        for (reason in listOf(GomokuGameOverReason.GomokuGameOverResign, GomokuGameOverReason.GomokuGameOverDrawAgree)) {
            val shortGame = applySettlement(initialProfile, reason = reason, moves = 5)
            assertEquals(initialProfile, shortGame)

            val validGame = applySettlement(initialProfile, reason = reason, moves = 6)
            assertEquals(1L, TaskManager.getTaskProgress(validGame, ETaskOwner.day).tasks[101]?.progress)
            assertEquals(EnumTaskStatus.CLAIMABLE.value, TaskManager.getTaskProgress(validGame, ETaskOwner.day).tasks[101]?.status)
            assertEquals(validGame, applySettlement(validGame, reason = reason, moves = 6))
        }

        for (reason in listOf(GomokuGameOverReason.GomokuGameOverFiveInRow, GomokuGameOverReason.GomokuGameOverBoardFull)) {
            val settled = applySettlement(initialProfile, reason = reason, minMoves = 112)
            assertEquals(1L, TaskManager.getTaskProgress(settled, ETaskOwner.week).tasks[201]?.progress)
        }

        val won = applySettlement(initialProfile, outcome = 1)
        assertEquals(1L, TaskManager.getTaskProgress(won, ETaskOwner.day).tasks[103]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, TaskManager.getTaskProgress(won, ETaskOwner.day).tasks[103]?.status)

        val drawn = applySettlement(initialProfile, outcome = 3)
        assertEquals(0L, TaskManager.getTaskProgress(drawn, ETaskOwner.day).tasks[103]?.progress)
    }

    @Test
    fun stateTaskDistinctDaysAndCountingTaskGifts() {
        val mondayFirst = applySettlement(initialProfile, end = monday, replayId = 1L)
        val mondaySecond = applySettlement(mondayFirst, end = monday, replayId = 2L)
        val tuesday = applySettlement(mondaySecond, end = monday + 86_400_000L, replayId = 3L)
        val wednesday = applySettlement(tuesday, end = monday + 172_800_000L, replayId = 4L)

        // 状态型任务（不同日期对局天数）由 EnumTaskStateCenter + TaskCalCountManager 重算得出 3 天并自动完成
        val distinctDayTask = TaskManager.getTaskProgress(wednesday, ETaskOwner.week).tasks[203]
        assertEquals(3L, distinctDayTask?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, distinctDayTask?.status)
        assertEquals(3L, taskCalCountManager.playedDistinctDayCount(wednesday, ETaskOwner.week, 0))

        // 计数型任务（有效对局次数）周常累计 4 局、周三当日累计 1 局
        assertEquals(4L, TaskManager.getTaskProgress(wednesday, ETaskOwner.week).tasks[201]?.progress)
        assertEquals(1L, TaskManager.getTaskProgress(wednesday, ETaskOwner.day).tasks[101]?.progress)

        // 计数型任务（好友送礼）按确认份数推进
        val wednesdayMillis = monday + 172_800_000L
        val afterGifts = TaskManager.onTaskTypeCount(
            wednesday,
            TaskTypeCountEventData(
                playerActorState = null,
                taskType = ETaskType.send_gift_num,
                taskTarget = 0,
                count = 3L,
                eventTimeMillis = wednesdayMillis,
            ),
            wednesdayMillis,
        )
        assertEquals(3L, TaskManager.getTaskProgress(afterGifts, ETaskOwner.day).tasks[104]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, TaskManager.getTaskProgress(afterGifts, ETaskOwner.day).tasks[104]?.status)
        assertEquals(3L, TaskManager.getTaskProgress(afterGifts, ETaskOwner.week).tasks[204]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, TaskManager.getTaskProgress(afterGifts, ETaskOwner.week).tasks[204]?.status)

        // 协议展示进度上限为 targetNum
        val dailyPage = TaskProtoManager.buildPage(afterGifts, EnumTaskOwner.DAY, wednesdayMillis)
        val giftItem = dailyPage.itemsList.first { it.taskId == 104 }
        assertEquals(1, giftItem.progress)
        assertEquals(1, giftItem.target)
        assertTrue(TaskEventTypeManager.isRegisteredTaskType(ETaskType.play_distinct_days))
    }

    @Test
    fun ddzSettlementAdvancesUniversalAndDdzSpecificTasksWithCrossGameDedup() {
        // 五子棋 1 局（replayId=1）：推进通用任务 101，不推进斗地主专属任务 106
        val afterGomoku = applySettlement(initialProfile, end = sunday, replayId = 1L, outcome = 1)
        assertEquals(1L, TaskManager.getTaskProgress(afterGomoku, ETaskOwner.day).tasks[101]?.progress)
        assertEquals(0L, TaskManager.getTaskProgress(afterGomoku, ETaskOwner.day).tasks[106]?.progress)

        // 斗地主 1 局获胜（同样 replayId=1，不同玩法不冲突）：同时推进通用任务 102/201、斗地主日常 106 与斗地主周常 206
        val ddzSettle = GameDdzSettleAsk.newBuilder()
            .setReplayId(1L)
            .setEndedAtMillis(sunday)
            .setWon(true)
            .build()
        val ddzEvent = PlayerGameSettledEventData.fromDdz(playerActorState = null, settlement = ddzSettle, nowMillis = sunday)
        val (metaProfile, eligibleOwners) = TaskManager.recordSettlementMeta(afterGomoku, ddzEvent)
        var afterDdz = metaProfile
        for (taskEvent in TaskCountManager.createTaskTypeCountEventDataList(ddzEvent, eligibleOwners)) {
            afterDdz = TaskManager.onTaskTypeCount(afterDdz, taskEvent, sunday)
        }
        assertEquals(2L, TaskManager.getTaskProgress(afterDdz, ETaskOwner.day).tasks[102]?.progress)
        assertEquals(1L, TaskManager.getTaskProgress(afterDdz, ETaskOwner.day).tasks[106]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, TaskManager.getTaskProgress(afterDdz, ETaskOwner.day).tasks[106]?.status)
        assertEquals(1L, TaskManager.getTaskProgress(afterDdz, ETaskOwner.week).tasks[206]?.progress)

        // 重复投递同一斗地主 replayId=1 应被幂等去重
        val (_, dupOwners) = TaskManager.recordSettlementMeta(afterDdz, ddzEvent)
        assertTrue(dupOwners.isEmpty())
    }

    private fun applySettlement(
        profile: DbPlayer,
        end: Long = sunday,
        now: Long = end,
        replayId: Long = 1L,
        reason: GomokuGameOverReason = GomokuGameOverReason.GomokuGameOverResign,
        moves: Int = 6,
        minMoves: Int = 3,
        outcome: Int = 2,
    ): DbPlayer {
        val settlement = GameGomokuSettleAsk.newBuilder()
            .setReplayId(replayId)
            .setEndedAtMillis(end)
            .setReason(reason)
            .setTaskMinMovesPerPlayer(minMoves)
            .setMoveCount(moves)
            .setOutcome(outcome)
            .build()
        val eventData = PlayerGameSettledEventData.fromGomoku(
            playerActorState = null,
            settlement = settlement,
            nowMillis = now,
        )
        val (metaProfile, eligibleOwnerSet) = TaskManager.recordSettlementMeta(profile, eventData)
        if (eligibleOwnerSet.isEmpty()) {
            return metaProfile
        }
        var currentProfile = metaProfile
        val taskEventList = TaskCountManager.createTaskTypeCountEventDataList(eventData, eligibleOwnerSet)
        for (taskEvent in taskEventList) {
            currentProfile = TaskManager.onTaskTypeCount(currentProfile, taskEvent, now)
        }
        return currentProfile
    }

    private fun buildClaimReq(
        periodStart: String,
        kind: TaskClaimKind = TaskClaimKind.TaskClaimAll,
        rewardId: Int = 0,
    ): TaskClaimReq {
        return TaskClaimReq.newBuilder()
            .setPeriod(TaskPeriod.TaskDaily)
            .setPeriodStart(periodStart)
            .setKind(kind)
            .setRewardId(rewardId)
            .build()
    }

    private fun loadTables(): Tables {
        return Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
    }
}
