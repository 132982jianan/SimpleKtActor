package game.common.db

import game.common.db.model.BallPlayerStats
import game.common.db.model.DdzPlayerStats
import game.common.db.model.FishPlayerStats
import game.common.db.model.GomokuPlayerStats
import game.common.db.model.MjPlayerStats
import game.common.db.model.MobaPlayerStats
import game.common.db.model.TaskProgress
import game.common.db.model.activity.PlayerActivityData
import game.common.db.model.slg.SlgPlayerData
import game.common.modules.account.config.AccountConfigModule
import game.common.modules.item.config.ItemConfigModule
import game.common.modules.player.config.PlayerConfigModule
import game.common.mongo.DbDocument
import game.common.time.GameClock
import game.proto.HeadProfile
import game.proto.PlayerBrief
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable

/**
 * 玩家主档案持久化文档（集合名：Player），由 Game PlayerActor 串行维护资产与战绩。
 * 欢乐豆（itemId=1）、捕鱼子弹（itemId=2）与全部消耗/收藏道具统一存储在 items 背包映射中。
 */
@Serializable
data class DbPlayer(
    override val _id: Long,
    val accountId: String,
    val sectorId: Int = AccountConfigModule.defaultSector.sectorId,
    val nickname: String,
    val score: Int = PlayerConfigModule.initScore,
    val gomokuStats: GomokuPlayerStats = GomokuPlayerStats(),
    val ddzStats: DdzPlayerStats = DdzPlayerStats(),
    val mjStats: MjPlayerStats = MjPlayerStats(),
    val fishStats: FishPlayerStats = FishPlayerStats(),
    val mobaStats: MobaPlayerStats = MobaPlayerStats(),
    val ballStats: BallPlayerStats = BallPlayerStats(),
    val items: Map<Int, Long> = defaultItems(),
    val pendingBallBoostMass: Int = 0,
    val lastPulledGlobalMailId: Long = 0L,
    val claimedMailIds: List<Long> = emptyList(),
    @Contextual val ballFreeRewardDay: LocalDate? = null,
    val ballFreeRewardCount: Int = 0,
    val avatarId: Int = 1,
    val frameId: Int = 1,
    val guildId: Long = 0L,
    val guildName: String = "",
    val tasks: Map<Int, TaskProgress> = emptyMap(),
    val activities: PlayerActivityData = PlayerActivityData(),
    val shopPurchases: Map<String, Map<Int, Int>> = emptyMap(),
    @Contextual val lastModuleSyncDay: LocalDate? = null,
    @Contextual val createdAt: Instant = GameClock.now(),
    @Contextual val lastLoginAt: Instant = GameClock.now(),
    val currentMapId: Int = 0,
    val slgCityObjId: Long = 0L,
    val crossCityObjId: Long = 0L,
    @Contextual val lastMigrateAt: Instant? = null,
    val slgData: SlgPlayerData = SlgPlayerData(),
) : DbDocument<Long> {

    /** 当前持有欢乐豆数量（直接读取背包道具 ID=1）。 */
    val beans: Long
        get() = items[ItemConfigModule.ITEM_BEANS] ?: 0L

    /** 当前持有捕鱼子弹数量（直接读取背包道具 ID=2）。 */
    val fishBullets: Long
        get() = items[ItemConfigModule.ITEM_FISH_BULLETS] ?: 0L

    /** 返回更新指定道具数量后的新主档副本（数量 <= 0 自动移除键）。 */
    fun withItemCount(itemId: Int, newCount: Long): DbPlayer {
        val safeCount = newCount.coerceAtLeast(0L)
        val updatedItems = if (safeCount == 0L) {
            items - itemId
        } else {
            items + (itemId to safeCount)
        }
        return copy(items = updatedItems)
    }

    /** 返回更新欢乐豆数量后的新主档副本。 */
    fun withBeans(newBeans: Long): DbPlayer {
        return withItemCount(ItemConfigModule.ITEM_BEANS, newBeans)
    }

    /** 返回更新捕鱼子弹数量后的新主档副本。 */
    fun withFishBullets(newBullets: Long): DbPlayer {
        return withItemCount(ItemConfigModule.ITEM_FISH_BULLETS, newBullets)
    }

    fun toBrief(online: Boolean): PlayerBrief {
        return PlayerBrief.newBuilder()
            .setPlayerId(_id)
            .setNickname(nickname)
            .setScore(score)
            .setBeans(beans)
            .setOnline(online)
            .setHead(
                HeadProfile.newBuilder()
                    .setAvatarId(avatarId)
                    .setFrameId(frameId)
                    .build(),
            )
            .setGuildId(guildId)
            .setGuildName(guildName)
            .setGomokuStats(gomokuStats.toProto())
            .setDdzStats(ddzStats.toProto())
            .setMjStats(mjStats.toProto())
            .setFishBullets(fishBullets)
            .setFishStats(fishStats.toProto())
            .setMobaStats(mobaStats.toProto())
            .setBallStats(ballStats.toProto())
            .setPendingBallBoostMass(pendingBallBoostMass)
            .setSectorId(sectorId)
            .setSlgPower(slgData.totalPower)
            .setSlgCastleLevel(slgData.castleLevel)
            .build()
    }

    /** 当前大地图 ID（未处于跨服战场时自动回退至所属本服 sectorId）。 */
    val effectiveMapId: Int
        get() = if (currentMapId > 0) {
            currentMapId
        } else {
            sectorId
        }

    companion object {
        fun defaultItems(initBeans: Long = PlayerConfigModule.initBeans): Map<Int, Long> {
            return if (initBeans > 0L) {
                mapOf(ItemConfigModule.ITEM_BEANS to initBeans)
            } else {
                emptyMap()
            }
        }
    }
}
