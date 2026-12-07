package game.game.modules.gomoku

import game.common.config.MongoConfig
import game.common.db.DbGlobal
import game.common.db.DbGomokuReplay
import game.common.db.model.GomokuRecordedAction
import game.common.db.model.GomokuReplayParticipant
import game.common.modules.gomoku.GomokuReplayArchiveService
import game.common.modules.id.IdService
import game.common.mongo.Db
import game.common.mongo.Mongo
import game.common.time.GameClock
import game.proto.GomokuReplayActionKind
import game.proto.GomokuReplayListReq
import game.proto.GomokuReplayPlayReq
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

class GomokuReplayHistoryTest {
    @Test
    fun minimalRequests() {
        assertEquals(emptyList(), GomokuReplayListReq.getDescriptor().fields)
        assertEquals(listOf("replayId"), GomokuReplayPlayReq.getDescriptor().fields.map { it.name })
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GAME_TEST_MONGO_URI", matches = ".+")
    fun participantScopeOrderProjectionAndPermanentExpiry() = runBlocking {
        Mongo.init(MongoConfig(System.getenv("GAME_TEST_MONGO_URI"), "game_replay_test_${UUID.randomUUID()}"))
        val replayDatabase = Mongo.getDatabase()
        val now = GameClock.nowMillis()
        val replayActions = listOf(
            GomokuRecordedAction(GomokuReplayActionKind.GomokuReplayOfferDraw.number, 1),
            GomokuRecordedAction(GomokuReplayActionKind.GomokuReplayRejectDraw.number, 2),
            GomokuRecordedAction(GomokuReplayActionKind.GomokuReplayResign.number, 1),
        )
        try {
            Db.start(replayDatabase)
            Db.dbGlobal.insert(DbGlobal(DbGlobal.ID, 1))
            val idService = IdService()
            val firstReplayId = idService.newGomokuReplayId()
            val secondReplayId = idService.newGomokuReplayId()
            assertEquals(firstReplayId + 1, secondReplayId)
            val dbReplay = DbGomokuReplay(
                firstReplayId,
                Instant.fromEpochMilliseconds(now),
                listOf(GomokuReplayParticipant(10, "黑", 1), GomokuReplayParticipant(20, "白", 2)),
                15,
                0,
                2,
                2,
                replayActions,
            )
            GomokuReplayArchiveService.archiveFinishedGame(dbReplay)
            GomokuReplayArchiveService.archiveFinishedGame(dbReplay.copy(_id = secondReplayId))
            val playerHistory = GomokuReplayArchiveService.listForPlayer(10)
            assertEquals(listOf(secondReplayId, firstReplayId), playerHistory.map { it._id })
            assertEquals(emptyList(), playerHistory.first().actions)
            assertEquals(replayActions, assertNotNull(GomokuReplayArchiveService.findForPlayer(20, firstReplayId)).actions)
            assertEquals(emptyList(), GomokuReplayArchiveService.listForPlayer(30))
            assertNull(GomokuReplayArchiveService.findForPlayer(30, firstReplayId))
            val deadline = now + GomokuReplayArchiveService.retention.inWholeMilliseconds
            GomokuReplayArchiveService.deleteExpiredAt(deadline - 1)
            assertNotNull(Db.dbGomokuReplay.findOne(firstReplayId))
            GomokuReplayArchiveService.deleteExpiredAt(deadline)
            assertNull(GomokuReplayArchiveService.findForPlayer(10, firstReplayId))
            assertEquals(secondReplayId + 1, idService.newGomokuReplayId())
        } finally {
            replayDatabase.drop()
            Mongo.close()
        }
    }
}
