package game.center.modules.friend

import game.center.modules.friend.manager.FriendActorManager
import game.center.modules.friend.model.FriendActorState
import game.common.config.MongoConfig
import game.common.db.DbFriend
import game.common.modules.config.manager.ConfigManager
import game.common.modules.friend.config.FriendConfigModule
import game.common.mongo.Db
import game.common.mongo.Mongo
import game.proto.ErrorCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

class OfflineGiftMongoTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "GAME_TEST_MONGO_URI", matches = ".+")
    fun `unclaimed gifts from the same player survive midnight and are consumed once per gift`() = runBlocking {
        ConfigManager().load()
        Mongo.init(MongoConfig(System.getenv("GAME_TEST_MONGO_URI"), "game_gift_test_${UUID.randomUUID()}"))
        val database = Mongo.getDatabase()
        try {
            Db.start(database)
            val limit = FriendConfigModule.friendDailyClaimLimit
            val stored = DbFriend(1L, dailyResetDay = LocalDate(2026, 12, 1), claimedTodayCount = limit,
                pendingGiftsFrom = List(limit + 1) { 2L })
            Db.dbFriend.insert(stored)
            val state = FriendActorState(assertNotNull(Db.dbFriend.findOne(1L)).normalizeDaily(LocalDate(2026, 12, 2)))
            assertEquals(1, FriendActorManager.handleClaimGift(state, 2L).claimedCount)
            assertEquals(limit - 1, FriendActorManager.handleOneKeyClaim(state).claimedCount)
            assertEquals(ErrorCode.FriendGiftClaimLimit, FriendActorManager.handleClaimGift(state, 2L).code)
            val nextDay = FriendActorState(assertNotNull(Db.dbFriend.findOne(1L)).normalizeDaily(LocalDate(2026, 12, 3)))
            assertEquals(1, FriendActorManager.handleClaimGift(nextDay, 2L).claimedCount)
            assertEquals(ErrorCode.FriendGiftNothingToClaim, FriendActorManager.handleClaimGift(nextDay, 2L).code)
            assertEquals(emptyList(), assertNotNull(Db.dbFriend.findOne(1L)).pendingGiftsFrom)
        } finally {
            database.drop()
            Mongo.close()
        }
    }
}
