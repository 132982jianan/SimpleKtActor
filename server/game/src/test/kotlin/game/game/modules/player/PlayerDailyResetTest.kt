package game.game.modules.player

import game.common.db.DbPlayer
import game.common.modules.event.EventService
import game.common.modules.event.manager.EventManager
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.game.modules.event.model.PlayerLoginAfterSyncEventData
import game.game.modules.event.model.PlayerLoginEventData
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.player.manager.PlayerDailyResetManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class PlayerDailyResetTest {
    private val originalOffset = GameClock.gmTimeOffsetMillis()
    private val calls = mutableListOf<String>()
    private val playerActorState = PlayerActorState(DbPlayer(1, "account", 1, "tester", 1000, items = DbPlayer.defaultItems(1000L)), 1)
    private object OtherModule

    @BeforeTest
    fun register() {
        GameClock.gmUpdateServerTimeOffset(0, forceReset = true)
        SingletonFactory.register(listOf(EventService, EventManager))
        EventService.register(PlayerLoginEventData::class.java, this) {
            calls.add("init:${it.newDay}")
        }
        EventService.register(PlayerSyncModuleDataEventData::class.java, this) {
            yield()
            calls.add("sync:${it.login}")
        }
        EventService.register(PlayerLoginAfterSyncEventData::class.java, this) {
            calls.add("after")
        }
    }

    @AfterTest
    fun clear() {
        runBlocking { EventManager.onShutdown() }
        SingletonFactory.clear()
        GameClock.gmUpdateServerTimeOffset(originalOffset, forceReset = true)
    }

    @Test
    fun `login and day changes run in order while rewinding only refreshes state`() = runBlocking {
        checkSync(true, "init:true", "sync:true", "after")
        checkSync(true, "init:false", "sync:true", "after")
        checkSync(false)
        GameClock.gmUpdateServerTimeOffset(3 * 86_400_000L)
        checkSync(false, "init:true", "sync:false", "after")
        checkSync(false)
        GameClock.gmUpdateServerTimeOffset(0, forceReset = true)
        checkSync(false, "init:false", "sync:false", "after")
    }

    @Test
    fun `login fails before completion while an online listener failure is isolated`() = runBlocking {
        EventService.register(PlayerLoginEventData::class.java, OtherModule) { error("module unavailable") }
        assertFailsWith<IllegalStateException> { PlayerDailyResetManager.synchronize(playerActorState, login = true) }
        assertNull(playerActorState.dbPlayer.lastModuleSyncDay)
        calls.clear()
        PlayerDailyResetManager.synchronize(playerActorState, login = false)
        assertEquals(listOf("init:true", "sync:false", "after"), calls)
    }

    @Test
    fun `duplicate subscriptions fail and cancellation stops later phases`() = runBlocking {
        assertFailsWith<IllegalStateException> {
            EventService.register(PlayerLoginEventData::class.java, this@PlayerDailyResetTest) {}
        }
        EventService.register(PlayerLoginEventData::class.java, OtherModule) { throw CancellationException() }
        assertFailsWith<CancellationException> { PlayerDailyResetManager.synchronize(playerActorState, login = false) }
        assertNull(playerActorState.dbPlayer.lastModuleSyncDay)
        assertEquals(listOf("init:true"), calls)
    }

    private suspend fun checkSync(login: Boolean, vararg expected: String) {
        calls.clear()
        PlayerDailyResetManager.synchronize(playerActorState, login)
        assertEquals(expected.toList(), calls)
    }
}
