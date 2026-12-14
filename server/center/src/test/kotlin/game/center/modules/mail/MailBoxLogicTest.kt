package game.center.modules.mail

import game.center.modules.mail.actor.MailManagerActorState
import game.center.modules.mail.manager.MailManagerActorManager
import game.center.modules.mail.manager.MailPlayerBoxManager
import game.common.db.DbGlobalMail
import game.common.db.DbMail
import game.common.db.model.MailRewardEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class MailBoxLogicTest {
    @Test
    fun evictionPrioritizesReadClaimedAndNeverEvictsLocked() {
        val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
        val expire = Instant.fromEpochMilliseconds(1_705_000_000_000L)

        val lockedOldest = DbMail(
            _id = 1L,
            playerId = 100L,
            title = "锁定最旧",
            content = "",
            flag = DbMail.FLAG_READ or DbMail.FLAG_CLAIMED or DbMail.FLAG_LOCKED,
            createdAt = Instant.fromEpochMilliseconds(now.toEpochMilliseconds() - 5000L),
            expireAt = expire,
        )
        val readClaimedOld = DbMail(
            _id = 2L,
            playerId = 100L,
            title = "已读已领最旧",
            content = "",
            flag = DbMail.FLAG_READ or DbMail.FLAG_CLAIMED,
            createdAt = Instant.fromEpochMilliseconds(now.toEpochMilliseconds() - 4000L),
            expireAt = expire,
        )
        val readUnclaimed = DbMail(
            _id = 3L,
            playerId = 100L,
            title = "已读未领",
            content = "",
            flag = DbMail.FLAG_READ,
            rewards = listOf(MailRewardEntry(itemId = 1, count = 100L)),
            createdAt = Instant.fromEpochMilliseconds(now.toEpochMilliseconds() - 3000L),
            expireAt = expire,
        )
        val unread = DbMail(
            _id = 4L,
            playerId = 100L,
            title = "未读",
            content = "",
            flag = 0,
            rewards = listOf(MailRewardEntry(itemId = 10001, count = 1L)),
            createdAt = Instant.fromEpochMilliseconds(now.toEpochMilliseconds() - 2000L),
            expireAt = expire,
        )

        // 上限 2 封 -> 应优先淘汰 id=2 (已读已领) 与 id=3 (已读未领)，绝不淘汰锁定邮件 id=1，保留未读 id=4
        val evicted = MailPlayerBoxManager.selectEvictionMailIds(
            listOf(lockedOldest, readClaimedOld, readUnclaimed, unread),
            maxInboxCount = 2,
        )
        assertEquals(listOf(2L, 3L), evicted)
        assertFalse(1L in evicted)
    }

    @Test
    fun collectPendingGlobalsFiltersByCursorExpiryAndPlayerCreatedWindow() {
        val state = MailManagerActorState()
        val nowMs = 1_700_000_100_000L

        // id=1: 已拉取（游标=1），应跳过
        state.globalMailId2DocMap[1L] = DbGlobalMail(
            _id = 1L,
            title = "old",
            content = "c",
            createdAt = Instant.fromEpochMilliseconds(nowMs - 50000L),
            expireAt = Instant.fromEpochMilliseconds(nowMs + 50000L),
        )
        // id=2: 已过期，应跳过
        state.globalMailId2DocMap[2L] = DbGlobalMail(
            _id = 2L,
            title = "expired",
            content = "c",
            createdAt = Instant.fromEpochMilliseconds(nowMs - 40000L),
            expireAt = Instant.fromEpochMilliseconds(nowMs - 1L),
        )
        // id=3: 仅限早期创角玩家（maxCreatedAt < 玩家创角时间），应跳过但推进游标
        state.globalMailId2DocMap[3L] = DbGlobalMail(
            _id = 3L,
            title = "veteran",
            content = "c",
            maxPlayerCreatedAt = Instant.fromEpochMilliseconds(nowMs - 10000L),
            createdAt = Instant.fromEpochMilliseconds(nowMs - 5000L),
            expireAt = Instant.fromEpochMilliseconds(nowMs + 50000L),
        )
        // id=4: 匹配有效全服邮件
        state.globalMailId2DocMap[4L] = DbGlobalMail(
            _id = 4L,
            title = "active",
            content = "hello",
            rewards = listOf(MailRewardEntry(itemId = 1, count = 200L)),
            createdAt = Instant.fromEpochMilliseconds(nowMs - 2000L),
            expireAt = Instant.fromEpochMilliseconds(nowMs + 50000L),
        )

        val (matched, newCursor) = MailManagerActorManager.collectPendingGlobals(
            state = state,
            lastPulledGlobalMailId = 1L,
            playerCreatedAtMs = nowMs - 1000L,
            nowMillis = nowMs,
        )
        assertEquals(4L, newCursor)
        assertEquals(1, matched.size)
        assertEquals(4L, matched[0].globalMailId)
        assertTrue(matched[0].rewardsList.any { it.itemId == 1 && it.count == 200L })
    }
}
