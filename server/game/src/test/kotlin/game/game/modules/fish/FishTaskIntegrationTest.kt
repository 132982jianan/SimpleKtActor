package game.game.modules.fish

import com.google.gson.JsonParser
import game.common.db.DbPlayer
import game.common.modules.task.config.TaskConfigModule
import game.common.service.SingletonFactory
import game.common.xls.ETaskOwner
import game.common.xls.Tables
import game.game.modules.event.model.PlayerFishCaughtEventData
import game.game.modules.task.enums.EnumTaskStatus
import game.game.modules.task.manager.TaskCalCountManager
import game.game.modules.task.manager.TaskCountManager
import game.game.modules.task.manager.TaskEventTypeManager
import game.game.modules.task.manager.TaskManager
import game.game.modules.task.manager.TaskProtoManager
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class FishTaskIntegrationTest {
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
            ),
        )
        val tables = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        TaskConfigModule.loadConfig(tables)
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    @Test
    fun fishCaughtEventAdvancesDailyAndWeeklyFishingTasks() {
        var profile = DbPlayer(10L, "fish_acc", 1, "深海渔夫", 1000, items = DbPlayer.defaultItems(1000L))
        val event = PlayerFishCaughtEventData(
            playerActorState = null,
            caughtCount = 12,
            bossCaughtCount = 2,
            earnedBeans = 1200L,
            happenedAtMillis = nowMillis,
        )
        val taskEvents = TaskCountManager.createTaskTypeCountEventDataList(event)
        assertEquals(2, taskEvents.size, "应同时产出捕鱼条数与 Boss 击杀两类任务增量事件")

        for (taskEvent in taskEvents) {
            profile = TaskManager.onTaskTypeCount(profile, taskEvent, nowMillis)
        }

        val daily = TaskManager.getTaskProgress(profile, ETaskOwner.day)
        assertEquals(12L, daily.tasks[108]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, daily.tasks[108]?.status)

        val weekly = TaskManager.getTaskProgress(profile, ETaskOwner.week)
        assertEquals(12L, weekly.tasks[208]?.progress)
        assertEquals(EnumTaskStatus.IN_PROGRESS.value, weekly.tasks[208]?.status)
        assertEquals(2L, weekly.tasks[209]?.progress)
        assertEquals(EnumTaskStatus.CLAIMABLE.value, weekly.tasks[209]?.status)
    }
}
