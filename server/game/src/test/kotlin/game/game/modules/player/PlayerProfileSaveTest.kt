package game.game.modules.player

import game.common.db.DbPlayer
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.player.manager.PlayerSaveManager
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking

class PlayerProfileSaveTest {
    private fun playerState(): PlayerActorState {
        val now = Instant.fromEpochMilliseconds(0)
        return PlayerActorState(DbPlayer(1L, "test", 1, "test", 1000, items = DbPlayer.defaultItems(1000L),
            createdAt = now, lastLoginAt = now), sessionId = 2L)
    }

    @Test
    fun savesLatestChangesOnceAndAlwaysWritesAtLogout() = runBlocking {
        val state = playerState()
        val writes = mutableListOf<DbPlayer>()
        val persist: suspend (DbPlayer) -> Boolean = { writes.add(it) }
        state.saveIfChanged(persist)
        state.dbPlayer = state.dbPlayer.withBeans(980)
        state.dbPlayer = state.dbPlayer.withBeans(960).copy(guildId = 9L)
        state.saveIfChanged(persist)
        state.saveIfChanged(persist)
        state.saveProfile(persist)
        assertEquals(listOf(1000L, 960L, 960L), writes.map { it.beans })
        assertEquals(9L, writes.last().guildId)
    }

    @Test
    fun unconfirmedAndFailedWritesAreRetried() = runBlocking {
        val state = playerState()
        assertFailsWith<IllegalStateException> { state.saveIfChanged { false } }
        assertFailsWith<IllegalArgumentException> { state.saveIfChanged { throw IllegalArgumentException() } }
        var writes = 0
        repeat(2) {
            state.saveIfChanged {
                writes++
                true
            }
        }
        assertEquals(1, writes)
    }

    @Test
    fun logoutSaveRetriesAtMostFiveTimesBeforeGivingUp() = runBlocking {
        val manager = PlayerSaveManager()
        val state = playerState()
        var attempts = 0
        val saved = manager.saveProfileOnLogout(
            playerActorState = state,
            persist = {
                attempts++
                throw IllegalStateException("mongo unavailable")
            },
            retryDelay = Duration.ZERO,
        )
        assertFalse(saved)
        assertEquals(6, attempts)
    }

    @Test
    fun logoutSaveSucceedsWithinFiveRetries() = runBlocking {
        val manager = PlayerSaveManager()
        val state = playerState()
        var attempts = 0
        val saved = manager.saveProfileOnLogout(
            playerActorState = state,
            persist = {
                attempts++
                if (attempts <= 5) {
                    throw IllegalStateException("temporary failure")
                }
                true
            },
            retryDelay = Duration.ZERO,
        )
        assertTrue(saved)
        assertEquals(6, attempts)
    }
}
