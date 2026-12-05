package game.game.modules.replay

import game.common.config.MongoConfig
import game.common.db.DbGlobal
import game.common.db.DbReplay
import game.common.db.model.RecordedAction
import game.common.db.model.ReplayParticipant
import game.common.modules.id.IdService
import game.common.modules.replay.ReplayArchiveService
import game.common.mongo.Db
import game.common.mongo.Mongo
import game.common.time.GameClock
import game.proto.ReplayActionKind
import game.proto.ReplayListReq
import game.proto.ReplayPlayReq
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

class ReplayHistoryTest {
    @Test
    fun minimalRequests() {
        assertEquals(emptyList(), ReplayListReq.getDescriptor().fields)
        assertEquals(listOf("replayId"), ReplayPlayReq.getDescriptor().fields.map { it.name })
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "WZQ_TEST_MONGO_URI", matches = ".+")
    fun participantScopeOrderProjectionAndPermanentExpiry() = runBlocking {
        Mongo.init(MongoConfig(System.getenv("WZQ_TEST_MONGO_URI"), "wzq_replay_test_${UUID.randomUUID()}"))
        val replayDatabase = Mongo.getDatabase()
        val now = GameClock.nowMillis()
        val replayActions = listOf(RecordedAction(ReplayActionKind.ReplayOfferDraw.number, 1),
            RecordedAction(ReplayActionKind.ReplayRejectDraw.number, 2), RecordedAction(ReplayActionKind.ReplayResign.number, 1))
        try {
            Db.start(replayDatabase)
            Db.dbGlobal.insert(DbGlobal(DbGlobal.ID, 1))
            val idService = IdService()
            val firstReplayId = idService.newReplayId()
            val secondReplayId = idService.newReplayId()
            assertEquals(firstReplayId + 1, secondReplayId)
            val dbReplay = DbReplay(firstReplayId, Instant.fromEpochMilliseconds(now),
                listOf(ReplayParticipant(10, "黑", 1), ReplayParticipant(20, "白", 2)), 15, 0, 2, 2, replayActions)
            ReplayArchiveService.archiveFinishedGame(dbReplay)
            ReplayArchiveService.archiveFinishedGame(dbReplay.copy(_id = secondReplayId))
            val playerHistory = ReplayArchiveService.listForPlayer(10)
            assertEquals(listOf(secondReplayId, firstReplayId), playerHistory.map { it._id })
            assertEquals(emptyList(), playerHistory.first().actions)
            assertEquals(replayActions, assertNotNull(ReplayArchiveService.findForPlayer(20, firstReplayId)).actions)
            assertEquals(emptyList(), ReplayArchiveService.listForPlayer(30))
            assertNull(ReplayArchiveService.findForPlayer(30, firstReplayId))
            val deadline = now + ReplayArchiveService.retention.inWholeMilliseconds
            ReplayArchiveService.deleteExpiredAt(deadline - 1)
            assertNotNull(Db.dbReplay.findOne(firstReplayId))
            ReplayArchiveService.deleteExpiredAt(deadline)
            assertNull(ReplayArchiveService.findForPlayer(10, firstReplayId))
            assertEquals(secondReplayId + 1, idService.newReplayId())
        } finally {
            replayDatabase.drop()
            Mongo.close()
        }
    }
}
