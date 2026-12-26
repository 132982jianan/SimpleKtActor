package game.game.modules.moba

import com.google.gson.JsonParser
import game.common.db.DbPlayer
import game.common.modules.moba.config.MobaConfigModule
import game.common.modules.task.config.TaskConfigModule
import game.common.service.SingletonFactory
import game.common.xls.ETaskOwner
import game.common.xls.Tables
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.event.model.PlayerMobaStatsEventData
import game.game.modules.moba.manager.MobaProtoManager
import game.game.modules.moba.manager.MobaSettleManager
import game.game.modules.task.enums.EnumTaskStatus
import game.game.modules.task.manager.TaskCalCountManager
import game.game.modules.task.manager.TaskCountManager
import game.game.modules.task.manager.TaskEventTypeManager
import game.game.modules.task.manager.TaskManager
import game.game.modules.task.manager.TaskProtoManager
import game.proto.MobaEndReason
import game.proto.MobaModeType
import game.rpc.proto.GameMobaSettleAsk
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MobaSettleAndTaskTest {
    private val nowMillis = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()

    @BeforeTest
    fun setUp() {
        SingletonFactory.clear()
        SingletonFactory.register(
            listOf(
                TaskEventTypeManager,
                TaskCalCountManager(),
                TaskCountManager,
                TaskManager,
                TaskProtoManager,
                MobaProtoManager,
                MobaSettleManager,
            ),
        )
        val tables = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        MobaConfigModule.loadConfig(tables)
        TaskConfigModule.loadConfig(tables)
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    @Test
    fun botModeEnforcesDailyRewardLimitAndNoScoreChange() {
        var profile = DbPlayer(100L, "moba_bot", 1, "峡谷先锋", 1000, items = DbPlayer.defaultItems(1000L))
        assertEquals(3, MobaProtoManager.computeBotRewardRemaining(profile.mobaStats))

        repeat(3) { idx ->
            val (nextProfile, beansDelta, scoreDelta) = MobaSettleManager.computeSettledProfile(
                profile,
                GameMobaSettleAsk.newBuilder()
                    .setPlayerId(100L)
                    .setRoomId(1L + idx)
                    .setReplayId(10L + idx)
                    .setEndedAtMillis(nowMillis)
                    .setModeType(MobaModeType.MobaModeBot)
                    .setEndReason(MobaEndReason.MobaEndNexusDestroyed)
                    .setDurationSec(480)
                    .setWon(true)
                    .setKills(8)
                    .setDeaths(2)
                    .setAssists(6)
                    .setTowersDestroyed(2)
                    .build(),
            )
            assertEquals(30L, beansDelta)
            assertEquals(0, scoreDelta)
            profile = nextProfile
        }
        assertEquals(1090L, profile.beans)
        assertEquals(1000, profile.score)
        assertEquals(0, MobaProtoManager.computeBotRewardRemaining(profile.mobaStats))

        // 第 4 场人机胜利不再奖励豆子，但战绩仍累计
        val (fourthProfile, fourthBeans, fourthScore) = MobaSettleManager.computeSettledProfile(
            profile,
            GameMobaSettleAsk.newBuilder()
                .setPlayerId(100L)
                .setRoomId(99L)
                .setReplayId(99L)
                .setEndedAtMillis(nowMillis)
                .setModeType(MobaModeType.MobaModeBot)
                .setEndReason(MobaEndReason.MobaEndNexusDestroyed)
                .setDurationSec(500)
                .setWon(true)
                .setKills(12)
                .build(),
        )
        assertEquals(0L, fourthBeans)
        assertEquals(0, fourthScore)
        assertEquals(4, fourthProfile.mobaStats.botWins)
        assertEquals(12, fourthProfile.mobaStats.maxKillsInGame)
    }

    @Test
    fun pvpAndCustomModesApplyExactEconomyAndMvpBonus() {
        val baseProfile = DbPlayer(200L, "moba_pvp", 1, "峡谷战神", 1000, items = DbPlayer.defaultItems(950L))

        // 5v5 真人胜局 + MVP：+90 豆，+15 + 5 = +20 积分
        val (wonProfile, winBeans, winScore) = MobaSettleManager.computeSettledProfile(
            baseProfile,
            GameMobaSettleAsk.newBuilder()
                .setPlayerId(200L)
                .setModeType(MobaModeType.MobaModePvpMatch)
                .setWon(true)
                .setIsMvp(true)
                .setKills(10)
                .setDeaths(1)
                .setAssists(9)
                .setTowersDestroyed(3)
                .build(),
        )
        assertEquals(90L, winBeans)
        assertEquals(20, winScore)
        assertEquals(1040L, wonProfile.beans)
        assertEquals(1020, wonProfile.score)
        assertEquals(1, wonProfile.mobaStats.mvpCount)

        // 5v5 真人负局：0 豆，-10 积分
        val (lostProfile, lossBeans, lossScore) = MobaSettleManager.computeSettledProfile(
            wonProfile,
            GameMobaSettleAsk.newBuilder()
                .setPlayerId(200L)
                .setModeType(MobaModeType.MobaModePvpMatch)
                .setWon(false)
                .build(),
        )
        assertEquals(0L, lossBeans)
        assertEquals(-10, lossScore)
        assertEquals(1010, lostProfile.score)

        // 好友约战：0 豆，0 积分，记录 customGames
        val (customProfile, customBeans, customScore) = MobaSettleManager.computeSettledProfile(
            lostProfile,
            GameMobaSettleAsk.newBuilder()
                .setPlayerId(200L)
                .setModeType(MobaModeType.MobaModeCustom)
                .setWon(true)
                .build(),
        )
        assertEquals(0L, customBeans)
        assertEquals(0, customScore)
        assertEquals(1, customProfile.mobaStats.customGames)
    }

    @Test
    fun mobaTasksRespectMinDurationAndAdvanceDailyAndWeeklyProgress() {
        val quickSurrender = GameMobaSettleAsk.newBuilder()
            .setReplayId(501L)
            .setEndedAtMillis(nowMillis)
            .setModeType(MobaModeType.MobaModeBot)
            .setEndReason(MobaEndReason.MobaEndSurrender)
            .setDurationSec(45)
            .build()
        assertFalse(MobaSettleManager.isTaskEligible(quickSurrender))

        val validMatch = GameMobaSettleAsk.newBuilder()
            .setReplayId(502L)
            .setEndedAtMillis(nowMillis)
            .setModeType(MobaModeType.MobaModeBot)
            .setEndReason(MobaEndReason.MobaEndNexusDestroyed)
            .setDurationSec(420)
            .setWon(true)
            .setKills(7)
            .setAssists(5)
            .setTowersDestroyed(3)
            .build()
        assertTrue(MobaSettleManager.isTaskEligible(validMatch))

        var profile = DbPlayer(300L, "moba_task", 1, "峡谷任务王", 1000, items = DbPlayer.defaultItems(1000L))
        val settledEvent = PlayerGameSettledEventData.fromMoba(null, validMatch, nowMillis)
        val (metaProfile, eligibleOwners) = TaskManager.recordSettlementMeta(profile, settledEvent)
        profile = metaProfile
        for (taskEvent in TaskCountManager.createTaskTypeCountEventDataList(settledEvent, eligibleOwners)) {
            profile = TaskManager.onTaskTypeCount(profile, taskEvent, nowMillis)
        }
        val statsEvent = PlayerMobaStatsEventData(
            playerActorState = null,
            killAssistCount = validMatch.kills + validMatch.assists,
            towersDestroyed = validMatch.towersDestroyed,
            happenedAtMillis = nowMillis,
        )
        for (taskEvent in TaskCountManager.createTaskTypeCountEventDataList(statsEvent)) {
            profile = TaskManager.onTaskTypeCount(profile, taskEvent, nowMillis)
        }

        val daily = TaskManager.getTaskProgress(profile, ETaskOwner.day)
        assertEquals(1L, daily.tasks[109]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, daily.tasks[109]?.status)

        val weekly = TaskManager.getTaskProgress(profile, ETaskOwner.week)
        assertEquals(12L, weekly.tasks[210]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, weekly.tasks[210]?.status)
        assertEquals(3L, weekly.tasks[211]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, weekly.tasks[211]?.status)
    }
}
