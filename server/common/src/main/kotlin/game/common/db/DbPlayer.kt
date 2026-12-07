package game.common.db

import game.common.db.model.DdzPlayerStats
import game.common.db.model.FishPlayerStats
import game.common.db.model.GomokuPlayerStats
import game.common.db.model.MjPlayerStats
import game.common.db.model.MobaPlayerStats
import game.common.db.model.TaskProgress
import game.common.db.model.activity.PlayerActivityData
import kotlinx.datetime.LocalDate
import kotlin.time.Instant
import kotlinx.serialization.Contextual
import game.common.modules.account.config.AccountConfigModule
import game.common.modules.player.config.PlayerConfigModule
import game.common.mongo.DbDocument
import game.common.time.GameClock
import game.proto.HeadProfile
import game.proto.PlayerBrief
import kotlinx.serialization.Serializable

/**
 * 玩家主档案持久化文档（集合名：Player），由 Game PlayerActor 串行维护资产与战绩。
 */
@Serializable
data class DbPlayer(
    override val _id: Long,
    val accountId: String,
    val sectorId: Int = AccountConfigModule.defaultSector.sectorId,
    val nickname: String,
    val score: Int = PlayerConfigModule.initScore,
    val beans: Long = PlayerConfigModule.initBeans,
    val gomokuStats: GomokuPlayerStats = GomokuPlayerStats(),
    val ddzStats: DdzPlayerStats = DdzPlayerStats(),
    val mjStats: MjPlayerStats = MjPlayerStats(),
    val fishBullets: Long = 0L,
    val fishStats: FishPlayerStats = FishPlayerStats(),
    val mobaStats: MobaPlayerStats = MobaPlayerStats(),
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
) : DbDocument<Long> {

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
            .build()
    }
}
