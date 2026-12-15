package game.common.db.model.slg

import kotlinx.serialization.Serializable

/**
 * SLG 玩家内城核心内嵌存档（随 DbPlayer 同文档串行存盘，支持跨服与永久迁服 100% 养成不中断）。
 */
@Serializable
data class SlgPlayerData(
    val initialized: Boolean = false,
    val cityX: Int = 0,
    val cityY: Int = 0,
    val stamina: Int = 200,
    val staminaUpdatedAtMs: Long = 0L,
    val shieldEndTimeMs: Long = 0L,
    val wallHp: Int = 5000,
    val burnEndTimeMs: Long = 0L,
    val totalPower: Long = 0L,
    val totalKills: Long = 0L,
    val buildings: Map<Int, SlgBuildingData> = emptyMap(),
    val queues: List<SlgQueueData> = emptyList(),
    val techLevels: Map<Int, Int> = emptyMap(),
    val idleTroops: Map<Int, Int> = emptyMap(),
    val woundedTroops: Map<Int, Int> = emptyMap(),
    val heroes: Map<Int, SlgHeroData> = emptyMap(),
    val formations: Map<Int, SlgFormationData> = emptyMap(),
    val bookmarks: List<SlgBookmarkData> = emptyList(),
    val activeTroopIds: List<Long> = emptyList(),
) {
    /** 当前主城等级（默认 1 级）。 */
    val castleLevel: Int
        get() = buildings[1]?.level ?: 1
}
