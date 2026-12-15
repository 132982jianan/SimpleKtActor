package game.slg.modules.battle.model

import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.db.model.slg.SlgHeroData
import kotlinx.serialization.Serializable

/**
 * SlgBattleActor 内单个参战单位运行时模型（玩家部队、野怪、精英 Boss 或城池/关隘守军）。
 */
@Serializable
data class SlgBattleUnit(
    val entityId: Long,
    val isPlayerTroop: Boolean,
    val side: Int,
    val ownerPlayerId: Long,
    val ownerName: String,
    val gameNodeId: Int,
    val guildId: Long,
    val homeSectorId: Int,
    val unitClass: Int,
    val attackRangeX100: Int,
    val moveSpeedX10: Int,
    val originX100: Int,
    val originY100: Int,
    var x100: Int,
    var y100: Int,
    val initTroops: Int,
    val unitId2CountMap: MutableMap<Int, Int>,
    val heroSnapshots: List<SlgHeroData>,
    val baseAttr: SlgBattleAttrSnapshot,
    var shieldPool: Int = 0,
    var rage: Int = 0,
    var lightWounded: Int = 0,
    var heavyWounded: Int = 0,
    var deadTroops: Int = 0,
    var totalKills: Int = 0,
    var totalDamageDealt: Long = 0L,
    var skillCastCount: Int = 0,
    var lockTargetId: Long = 0L,
    var moveTargetX100: Int? = null,
    var moveTargetY100: Int? = null,
    var retreatRequested: Boolean = false,
    var detached: Boolean = false,
    var nextActiveHeroSlot: Int = 0,
    val activeBuffs: MutableList<SlgActiveBuff> = mutableListOf(),
    val skillId2CooldownMap: MutableMap<Int, Int> = mutableMapOf(),
    val triggeredHpBelowSkillIds: MutableSet<Int> = mutableSetOf(),
    val monsterConfigId: Int = 0,
    val monsterRewardExp: Int = 0,
    val monsterRewardItemId: Int = 0,
    val monsterRewardItemCount: Int = 0,
    val leashRadiusX100: Int = 800,
) {
    val currentTroops: Int
        get() = unitId2CountMap.values.sum().coerceAtLeast(0)

    val isAlive: Boolean
        get() = !detached && currentTroops > 0

    val leadHeroId: Int
        get() = heroSnapshots.firstOrNull()?.heroId ?: 0

    /** 按比例扣除本拍战损，返回实际扣除兵力与细分兵种扣减表。 */
    fun applyCasualty(rawLoss: Int, lightRatioPct: Int, heavyRatioPct: Int): Map<Int, Int> {
        val alive = currentTroops
        if (rawLoss <= 0 || alive <= 0) {
            return emptyMap()
        }
        val actualLoss = minOf(rawLoss, alive)
        val unitLossMap = LinkedHashMap<Int, Int>()
        var remaining = actualLoss
        val keys = unitId2CountMap.keys.toList()
        for ((idx, uid) in keys.withIndex()) {
            val cur = unitId2CountMap[uid] ?: 0
            if (cur <= 0 || remaining <= 0) {
                continue
            }
            val take = if (idx == keys.lastIndex) {
                minOf(cur, remaining)
            } else {
                minOf(cur, ((actualLoss.toLong() * cur) / alive).toInt().coerceAtLeast(1))
            }
            unitId2CountMap[uid] = cur - take
            unitLossMap[uid] = take
            remaining -= take
        }
        val heavy = (actualLoss * heavyRatioPct) / 100
        val dead = if (lightRatioPct + heavyRatioPct >= 100) {
            0
        } else {
            (actualLoss * (100 - lightRatioPct - heavyRatioPct)) / 100
        }
        val light = (actualLoss - heavy - dead).coerceAtLeast(0)
        lightWounded += light
        heavyWounded += heavy
        deadTroops += dead
        return unitLossMap
    }

    /** 治疗本场轻伤兵恢复作战兵力，返回实际恢复人数。 */
    fun healLightWounded(healAmount: Int): Int {
        if (healAmount <= 0 || lightWounded <= 0) {
            return 0
        }
        val restored = minOf(healAmount, lightWounded)
        lightWounded -= restored
        val primaryUid = unitId2CountMap.keys.firstOrNull() ?: 11
        unitId2CountMap[primaryUid] = (unitId2CountMap[primaryUid] ?: 0) + restored
        return restored
    }
}
