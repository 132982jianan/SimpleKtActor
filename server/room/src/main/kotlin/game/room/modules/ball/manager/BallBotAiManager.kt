package game.room.modules.ball.manager

import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.BallEntityType
import game.room.modules.ball.actor.BallRoomActorState
import game.room.modules.ball.model.BallPlayerEntity
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/*
 功能：球球大作战房内分级 AI 与断线保命托管大脑，4 分片错峰每 200ms 决策一次。
 */
object BallBotAiManager : IService {
    private val BOT_NAMES = listOf(
        "星河吞噬者", "霓虹泡泡", "深空猎手", "极光球王", "量子孢子", "引力奇点",
        "银河游侠", "超新星", "脉冲球手", "暗物质", "彗星尾翼", "星云漫步",
        "裂变先锋", "彩豆收割机", "蓝巨星", "红矮星", "太空奶糖", "光年疾驰",
        "零度风暴", "星尘旅人", "磁暴球球", "黑洞边缘", "轨道骑士", "陨石冲锋",
        "苍穹领主", "月影分身", "幻彩果冻", "天狼星", "猎户座", "仙女座",
        "火星快车", "木星大红斑", "土星光环", "天王星", "海王星", "冥王星",
        "织女星", "牛郎星", "北极星", "南十字", "水星疾风", "金星辉光",
        "白矮星", "中子星", "类星体", "星际海盗", "星门守卫", "量子跃迁",
        "光子脉冲", "重离子",
    )

    private val physicsManager: BallPhysicsManager
        get() = SingletonFactory.getInst(BallPhysicsManager::class.java)

    /*
     功能：生成指定序号的拟真房内 AI 昵称。
     */
    fun botNameForIndex(index: Int): String {
        val baseName = BOT_NAMES[index % BOT_NAMES.size]
        val suffix = index / BOT_NAMES.size
        return if (suffix == 0) baseName else "$baseName${suffix + 1}"
    }

    /*
     功能：4 分片错峰执行本拍 25% AI 机器人与断线托管玩家的决策（逃生 > 避刺 > 追杀/分裂 > 吃食物）。
     */
    fun stepAiShard(
        state: BallRoomActorState,
        nowMs: Long,
        random: Random = Random.Default,
    ) {
        // 1. 计算当前帧命中的 AI 分片索引并复用邻居查询集合
        val shard = (state.tickSeq and 3L).toInt()
        val neighborSet = HashSet<Long>(64)
        val mapSizeF = state.mapSize.toFloat()

        // 2. 遍历属于当前分片的存活 AI 与断线托管玩家，感知周边威胁、猎物、绿刺与食物
        for (playerEntity in state.playerId2EntityMap.values) {
            if (!playerEntity.isBot && !playerEntity.aiTakeover) {
                continue
            }
            if (playerEntity.isDead || playerEntity.cellIdSet.isEmpty()) {
                continue
            }
            if ((abs(playerEntity.playerId) % 4L).toInt() != shard) {
                continue
            }

            val myCells = playerEntity.cellIdSet.mapNotNull { state.entityId2CellMap[it] }
            if (myCells.isEmpty()) {
                continue
            }
            val mainCell = myCells.maxBy { it.massFloat }
            val minMass = myCells.minOf { it.massFloat }
            val maxMass = mainCell.massFloat

            neighborSet.clear()
            state.aoiGrid.queryCircle(mainCell.x, mainCell.y, 460f, neighborSet)

            var fleeX = 0f
            var fleeY = 0f
            var hasThreat = false

            var bestPreyX = 0f
            var bestPreyY = 0f
            var bestPreyDist = Float.MAX_VALUE
            var bestPreyMass = 0f

            var bestFoodX = 0f
            var bestFoodY = 0f
            var bestFoodScore = -Float.MAX_VALUE

            var avoidVirusX = 0f
            var avoidVirusY = 0f

            for (otherId in neighborSet) {
                val otherCell = state.entityId2CellMap[otherId]
                if (otherCell != null && otherCell.ownerId != playerEntity.playerId) {
                    val dx = otherCell.x - mainCell.x
                    val dy = otherCell.y - mainCell.y
                    val dist = hypot(dx, dy).coerceAtLeast(1f)
                    if (otherCell.massFloat >= minMass * BallPhysicsManager.EAT_MASS_RATIO && dist < 450f) {
                        // 威胁球：计算加权逃生反方向
                        val weight = (450f - dist) / 450f
                        fleeX -= (dx / dist) * weight
                        fleeY -= (dy / dist) * weight
                        hasThreat = true
                    } else if (
                        !playerEntity.aiTakeover &&
                        maxMass >= otherCell.massFloat * 1.32f &&
                        otherCell.massFloat >= maxMass * 0.25f &&
                        dist < 300f &&
                        nowMs >= otherCell.shieldUntilMs
                    ) {
                        if (dist < bestPreyDist) {
                            bestPreyDist = dist
                            bestPreyX = otherCell.x
                            bestPreyY = otherCell.y
                            bestPreyMass = otherCell.massFloat
                        }
                    }
                    continue
                }

                val staticEntity = state.entityId2StaticMap[otherId] ?: continue
                val dx = staticEntity.x - mainCell.x
                val dy = staticEntity.y - mainCell.y
                val dist = hypot(dx, dy).coerceAtLeast(1f)
                when (staticEntity.type) {
                    BallEntityType.BallEntityVirus -> {
                        if (maxMass >= BallPhysicsManager.VIRUS_BURST_MIN_MASS && dist < mainCell.radius + staticEntity.radius + 90f) {
                            avoidVirusX -= (dx / dist) * 1.8f
                            avoidVirusY -= (dy / dist) * 1.8f
                        }
                    }
                    BallEntityType.BallEntityFood, BallEntityType.BallEntitySpore -> {
                        val value = staticEntity.mass.toFloat() / (dist + 30f)
                        if (value > bestFoodScore) {
                            bestFoodScore = value
                            bestFoodX = staticEntity.x
                            bestFoodY = staticEntity.y
                        }
                    }
                    else -> {
                        // 忽略
                    }
                }
            }

            // 3. 按逃生 > 猎杀（含分裂扑杀） > 觅食 > 巡游的优先级生成目标向量并应用移动方向
            var targetDx: Float
            var targetDy: Float
            if (hasThreat) {
                targetDx = fleeX + avoidVirusX
                targetDy = fleeY + avoidVirusY
                // 靠墙时自动切向绕行避免钻死角
                if (mainCell.x < 260f) targetDx += 0.9f
                if (mainCell.x > mapSizeF - 260f) targetDx -= 0.9f
                if (mainCell.y < 260f) targetDy += 0.9f
                if (mainCell.y > mapSizeF - 260f) targetDy -= 0.9f
            } else if (bestPreyDist < Float.MAX_VALUE) {
                targetDx = (bestPreyX - mainCell.x) + avoidVirusX * 120f
                targetDy = (bestPreyY - mainCell.y) + avoidVirusY * 120f
                // 猎手型或稳健型在安全条件下偶尔触发分裂扑杀
                val splitChance = if (playerEntity.aiPersonality == 1) 0.14f else 0.05f
                if (
                    maxMass >= 80f &&
                    maxMass * 0.5f >= bestPreyMass * BallPhysicsManager.EAT_MASS_RATIO &&
                    bestPreyDist < 220f &&
                    playerEntity.cellIdSet.size < 4 &&
                    random.nextFloat() < splitChance
                ) {
                    applyNormalizedDir(playerEntity, targetDx, targetDy)
                    physicsManager.handleSplit(state, playerEntity, nowMs)
                }
            } else if (bestFoodScore > -Float.MAX_VALUE) {
                targetDx = (bestFoodX - mainCell.x) + avoidVirusX * 120f
                targetDy = (bestFoodY - mainCell.y) + avoidVirusY * 120f
            } else {
                // 向地图中心附近随机巡游
                targetDx = (mapSizeF * 0.5f - mainCell.x) * 0.002f + (random.nextFloat() - 0.5f) * 2f + avoidVirusX
                targetDy = (mapSizeF * 0.5f - mainCell.y) * 0.002f + (random.nextFloat() - 0.5f) * 2f + avoidVirusY
            }

            applyNormalizedDir(playerEntity, targetDx, targetDy)
            playerEntity.speedRatio = 1f
        }
    }

    private fun applyNormalizedDir(playerEntity: BallPlayerEntity, dx: Float, dy: Float) {
        val len = hypot(dx, dy)
        if (len > 0.001f) {
            playerEntity.dirX = dx / len
            playerEntity.dirY = dy / len
        }
    }
}
