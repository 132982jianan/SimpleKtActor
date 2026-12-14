package game.game.modules.activity

import com.google.gson.JsonParser
import game.common.db.DbPlayer
import game.common.db.model.activity.ActivityBasic
import game.common.db.model.activity.ActivitySignData
import game.common.db.model.activity.ActivityTimeGiftData
import game.common.db.model.activity.PlayerActivityData
import game.common.modules.activity.config.ActivityConfigModule
import game.common.mongo.codec.InstantCodec
import game.common.service.SingletonFactory
import game.common.xls.ActivityTimeControlConfig
import game.common.xls.EActivityGenre
import game.common.xls.EActivityTimeType
import game.common.xls.Tables
import game.game.modules.activity.manager.ActivityFactory
import game.game.modules.activity.manager.ActivityManager
import game.game.modules.activity.manager.ActivityProtoManager
import game.game.modules.activity.manager.ActivitySignManager
import game.game.modules.activity.manager.ActivityTimeGiftManager
import game.game.modules.activity.manager.ActivityTimeManager
import game.proto.ActivitySignKind
import game.proto.ActivitySignReq
import game.proto.ActivityTimeGiftClaimReq
import game.proto.ErrorCode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import org.bson.BsonBinaryReader
import org.bson.BsonBinaryWriter
import org.bson.codecs.DecoderContext
import org.bson.codecs.EncoderContext
import org.bson.codecs.configuration.CodecRegistries
import org.bson.codecs.kotlinx.KotlinSerializerCodec
import org.bson.io.BasicOutputBuffer
import java.nio.ByteBuffer

class ActivityManagerTest {
    private val day1 = Instant.parse("2026-12-04T02:00:00Z") // 上海 2026-12-04 10:00:00
    private val initialProfile = DbPlayer(
        _id = 1001L,
        accountId = "acc_act",
        sectorId = 1,
        nickname = "棋手甲",
        score = 1000,
        items = DbPlayer.defaultItems(1000L),
        createdAt = day1,
        lastLoginAt = day1,
    )

    @BeforeTest
    fun setUp() {
        SingletonFactory.clear()
        SingletonFactory.register(
            listOf(
                ActivityTimeManager,
                ActivitySignManager,
                ActivityTimeGiftManager,
                ActivityFactory,
                ActivityManager,
                ActivityProtoManager,
            ),
        )
        ActivityFactory.reloadModules()
        ActivityConfigModule.loadConfig(loadTables())
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    @Test
    fun createRoleSignOpensUnlocksByDayClaimsMilestonesAndExpires() {
        // 第 1 天刷新自动开启新人七日棋礼
        val day1Profile = ActivityManager.refreshPlayerActivities(initialProfile, day1.toEpochMilliseconds())
        val openSign = day1Profile.activities.openActivityMap[10101] as? ActivitySignData
        assertNotNull(openSign)
        assertEquals(1, ActivityTimeManager.getActivityDayIndex(openSign.basic.openAt, day1.toEpochMilliseconds()))

        // 第 1 天可签第 1 天，不能签第 2 天，不能领 3 天累签宝箱
        val (day2EarlyCode, _) = ActivityManager.handleSign(
            day1Profile,
            signReq(ActivitySignKind.ActivitySignDay, 2),
            day1.toEpochMilliseconds(),
        )
        assertEquals(ErrorCode.ActivityRewardUnavailable, day2EarlyCode)

        val (day1Code, afterDay1Sign) = ActivityManager.handleSign(
            day1Profile,
            signReq(ActivitySignKind.ActivitySignDay, 1),
            day1.toEpochMilliseconds(),
        )
        assertEquals(ErrorCode.ErrOk, day1Code)
        assertEquals(1050L, afterDay1Sign.beans)

        // 重复签到幂等拒绝
        val (dupCode, _) = ActivityManager.handleSign(
            afterDay1Sign,
            signReq(ActivitySignKind.ActivitySignDay, 1),
            day1.toEpochMilliseconds(),
        )
        assertEquals(ErrorCode.ActivityRewardUnavailable, dupCode)

        // 推进到第 3 天，可补签第 2 天、签第 3 天并领取累签 3 天宝箱（101011 -> +100 豆）
        val day3Millis = (day1 + 2.days).toEpochMilliseconds()
        val (day2Code, afterDay2Sign) = ActivityManager.handleSign(
            afterDay1Sign,
            signReq(ActivitySignKind.ActivitySignDay, 2),
            day3Millis,
        )
        assertEquals(ErrorCode.ErrOk, day2Code)
        assertEquals(1110L, afterDay2Sign.beans)

        val (day3Code, afterDay3Sign) = ActivityManager.handleSign(
            afterDay2Sign,
            signReq(ActivitySignKind.ActivitySignDay, 3),
            day3Millis,
        )
        assertEquals(ErrorCode.ErrOk, day3Code)
        assertEquals(1190L, afterDay3Sign.beans)

        val (msCode, afterMilestone) = ActivityManager.handleSign(
            afterDay3Sign,
            signReq(ActivitySignKind.ActivitySignMilestone, 101011),
            day3Millis,
        )
        assertEquals(ErrorCode.ErrOk, msCode)
        assertEquals(1290L, afterMilestone.beans)

        // 重复领取累签宝箱拒绝，未达 5 天档位拒绝
        assertEquals(
            ErrorCode.ActivityRewardUnavailable,
            ActivityManager.handleSign(afterMilestone, signReq(ActivitySignKind.ActivitySignMilestone, 101011), day3Millis).first,
        )
        assertEquals(
            ErrorCode.ActivityRewardUnavailable,
            ActivityManager.handleSign(afterMilestone, signReq(ActivitySignKind.ActivitySignMilestone, 101012), day3Millis).first,
        )

        // 校验协议视图组装
        val tabs = ActivityProtoManager.buildTabViews(afterMilestone, day3Millis)
        assertEquals(1, tabs.size)
        val actView = tabs.first().activitiesList.first()
        assertEquals(EActivityGenre.sign, actView.genreId)
        assertEquals(3, actView.sign.currentDay)
        assertEquals(3, actView.sign.signedCount)
        assertTrue(actView.sign.milestonesList.first { it.milestoneId == 101011 }.claimed)

        // 第 15 天（持续 14 天后）自动关闭且不重开
        val day15Millis = (day1 + 14.days).toEpochMilliseconds()
        val expiredProfile = ActivityManager.refreshPlayerActivities(afterMilestone, day15Millis)
        assertTrue(expiredProfile.activities.openActivityMap.isEmpty())
        assertTrue(expiredProfile.activities.openControlMap.isEmpty())
        assertEquals(
            ErrorCode.ActivityNotFound,
            ActivityManager.handleSign(expiredProfile, signReq(ActivitySignKind.ActivitySignDay, 4), day15Millis).first,
        )
    }

    @Test
    fun timeStrategiesResolveExpectedOpenAndCloseWindows() {
        val serverOpenAt = Instant.parse("2026-12-01T05:00:00Z")
        val nowInstant = Instant.parse("2026-12-04T02:00:00Z")

        val serverOpenCfg = ActivityTimeControlConfig(
            JsonParser.parseString(
                """{"controlId":20101,"timeType":${EActivityTimeType.server_open},"mutualGroup":20101,"openTime":"","openOffsetDays":2,"durationDays":7,"durationMinutes":0}""",
            ).asJsonObject,
        )
        val resolvedServerOpen = ActivityTimeManager.resolveOpenAt(serverOpenCfg, initialProfile, nowInstant, serverOpenAt)
        assertEquals(ActivityTimeManager.dayStartAt(serverOpenAt) + 1.days, resolvedServerOpen)
        assertEquals(resolvedServerOpen!! + 7.days, ActivityTimeManager.resolveCloseAt(resolvedServerOpen, 7))

        val futureServerOpenCfg = ActivityTimeControlConfig(
            JsonParser.parseString(
                """{"controlId":20102,"timeType":${EActivityTimeType.server_open},"mutualGroup":20102,"openTime":"","openOffsetDays":10,"durationDays":7,"durationMinutes":0}""",
            ).asJsonObject,
        )
        assertNull(ActivityTimeManager.resolveOpenAt(futureServerOpenCfg, initialProfile, nowInstant, serverOpenAt))

        val permanentCfg = ActivityTimeControlConfig(
            JsonParser.parseString(
                """{"controlId":40101,"timeType":${EActivityTimeType.permanent},"mutualGroup":40101,"openTime":"","openOffsetDays":0,"durationDays":0,"durationMinutes":0}""",
            ).asJsonObject,
        )
        val permanentOpen = ActivityTimeManager.resolveOpenAt(permanentCfg, initialProfile, nowInstant, serverOpenAt)
        assertEquals(ActivityTimeManager.dayStartAt(nowInstant), permanentOpen)
        assertNull(ActivityTimeManager.resolveCloseAt(permanentOpen!!, 0))
    }

    @Test
    fun dailyWindowTimeGiftOpensClaimsClosesAndReopensNextDay() {
        val beforeWindow = Instant.parse("2026-12-04T11:59:59Z") // 上海 19:59:59
        val insideWindow = Instant.parse("2026-12-04T12:00:00Z") // 上海 20:00:00
        val afterWindow = Instant.parse("2026-12-04T14:00:00Z")  // 上海 22:00:00
        val nextDayWindow = Instant.parse("2026-12-05T12:15:00Z") // 次日上海 20:15:00

        // 19:59 未开启
        val beforeProfile = ActivityManager.refreshPlayerActivities(initialProfile, beforeWindow.toEpochMilliseconds())
        assertNull(beforeProfile.activities.openActivityMap[20101])

        // 20:00 自动开启并领取 88 豆
        val openProfile = ActivityManager.refreshPlayerActivities(beforeProfile, insideWindow.toEpochMilliseconds())
        val giftData = openProfile.activities.openActivityMap[20101] as? ActivityTimeGiftData
        assertNotNull(giftData)
        assertEquals(false, giftData.claimed)

        val claimReq = ActivityTimeGiftClaimReq.newBuilder().setActivityId(20101).build()
        val (claimCode, claimedProfile) = ActivityManager.handleTimeGiftClaim(openProfile, claimReq, insideWindow.toEpochMilliseconds())
        assertEquals(ErrorCode.ErrOk, claimCode)
        assertEquals(1088L, claimedProfile.beans)

        // 当期重复领取拒绝
        assertEquals(
            ErrorCode.ActivityRewardUnavailable,
            ActivityManager.handleTimeGiftClaim(claimedProfile, claimReq, insideWindow.toEpochMilliseconds()).first,
        )

        // 22:00 自动关闭
        val closedProfile = ActivityManager.refreshPlayerActivities(claimedProfile, afterWindow.toEpochMilliseconds())
        assertNull(closedProfile.activities.openActivityMap[20101])
        assertEquals(
            ErrorCode.ActivityNotFound,
            ActivityManager.handleTimeGiftClaim(closedProfile, claimReq, afterWindow.toEpochMilliseconds()).first,
        )

        // 次日 20:15 自动开启新一期并可再次领取 88 豆
        val (nextDayCode, nextDayClaimed) = ActivityManager.handleTimeGiftClaim(
            closedProfile,
            claimReq,
            nextDayWindow.toEpochMilliseconds(),
        )
        assertEquals(ErrorCode.ErrOk, nextDayCode)
        assertEquals(1176L, nextDayClaimed.beans)

        // 模拟 Insight 回拨到 19:59 时关闭未来窗口活动
        val resetBackProfile = ActivityManager.refreshPlayerActivities(openProfile, beforeWindow.toEpochMilliseconds())
        assertNull(resetBackProfile.activities.openActivityMap[20101])
    }

    @Test
    fun fixedTimeActivityOpensAndClosesAtConfiguredTimestamps() {
        // 注入一条同日 12:00:00（上海时间）开启、持续 2 天的固定时间控制配置
        val tablesWithFixedTime = Tables { tableName ->
            val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("config/json/$tableName.json"))
            val element = stream.bufferedReader().use { JsonParser.parseReader(it) }
            if (tableName == "tbactivitytimecontrolconfig") {
                element.asJsonArray.add(
                    JsonParser.parseString(
                        """{"controlId":30101,"timeType":${EActivityTimeType.fixed_time},"mutualGroup":30101,"openTime":"2026-12-04 12:00:00","openOffsetDays":0,"durationDays":2,"durationMinutes":0}""",
                    ),
                )
            }
            if (tableName == "tbactivitydataconfig") {
                element.asJsonArray.add(
                    JsonParser.parseString(
                        """{"activityId":30101,"name":"午间限定签到","genreId":${EActivityGenre.sign},"timeControlId":30101,"groupId":10101,"tabId":101,"sortOrder":20,"enabled":true}""",
                    ),
                )
            }
            element
        }
        ActivityConfigModule.loadConfig(tablesWithFixedTime)

        val beforeNoon = Instant.parse("2026-12-04T03:59:59Z") // 上海 11:59:59
        val exactNoon = Instant.parse("2026-12-04T04:00:00Z")  // 上海 12:00:00
        val exactClose = exactNoon + 2.days

        val beforeProfile = ActivityManager.refreshPlayerActivities(initialProfile, beforeNoon.toEpochMilliseconds())
        assertNull(beforeProfile.activities.openActivityMap[30101])

        val noonProfile = ActivityManager.refreshPlayerActivities(beforeProfile, exactNoon.toEpochMilliseconds())
        assertNotNull(noonProfile.activities.openActivityMap[30101])

        val closedProfile = ActivityManager.refreshPlayerActivities(noonProfile, exactClose.toEpochMilliseconds())
        assertNull(closedProfile.activities.openActivityMap[30101])
    }

    @Test
    fun playerActivityDataPolymorphicBsonRoundTrip() {
        val openAt = ActivityTimeManager.dayStartAt(day1)
        val closeAt = openAt + 14.days
        val original = PlayerActivityData(
            mutualEndMap = mapOf(10101 to closeAt),
            openControlMap = mapOf(10101 to openAt),
            openActivityMap = mapOf(
                10101 to ActivitySignData(
                    basic = ActivityBasic(activityId = 10101, openAt = openAt, closeAt = closeAt),
                    signedDays = setOf(1, 2, 3),
                    claimedMilestones = setOf(101011),
                ),
                20101 to ActivityTimeGiftData(
                    basic = ActivityBasic(activityId = 20101, openAt = openAt, closeAt = closeAt),
                    claimed = true,
                ),
            ),
        )
        val codec = checkNotNull(KotlinSerializerCodec.create<PlayerActivityData>())
        val output = BasicOutputBuffer()
        BsonBinaryWriter(output).use { writer ->
            codec.encode(writer, original, EncoderContext.builder().build())
        }
        val decoded = BsonBinaryReader(ByteBuffer.wrap(output.toByteArray())).use { reader ->
            codec.decode(reader, DecoderContext.builder().build())
        }
        assertEquals(original, decoded)
        assertNotNull(CodecRegistries.fromCodecs(InstantCodec()))
    }

    private fun signReq(kind: ActivitySignKind, targetId: Int): ActivitySignReq {
        return ActivitySignReq.newBuilder()
            .setActivityId(10101)
            .setKind(kind)
            .setTargetId(targetId)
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
