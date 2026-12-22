package game.room.modules.ball.manager

import game.common.modules.ball.config.BallConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.BallEatEvent
import game.proto.BallEntityType
import game.proto.ErrorCode
import game.room.modules.ball.actor.BallRoomActorState
import game.room.modules.ball.model.BallCellEntity
import game.room.modules.ball.model.BallPlayerEntity
import game.room.modules.ball.model.BallStaticEntity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/*
 功能：球球大作战 20Hz 权威物理与碰撞引擎（移动/边界/分裂弹射/软排斥/合体/吐孢子/绿刺炸裂与喂刺分裂/吞噬判定/安全复活）。
 */
object BallPhysicsManager : IService {
    const val SPLIT_COOLDOWN_MS = 350L
    const val SPLIT_MIN_MASS = 36f
    const val SPLIT_DASH_SPEED = 920f
    const val SPLIT_DASH_DURATION_MS = 450L

    const val EJECT_COOLDOWN_MS = 150L
    const val EJECT_MIN_MASS = 32f
    const val EJECT_COST_MASS = 14f
    const val SPORE_MASS = 12
    const val SPORE_RADIUS = 16f
    const val SPORE_EJECT_SPEED = 760f
    const val SPORE_SLIDE_DURATION_MS = 400L
    const val SPORE_SELF_PROTECT_MS = 300L

    const val VIRUS_MASS = 100
    const val VIRUS_RADIUS = 54f
    const val VIRUS_BURST_MIN_MASS = 125f
    const val VIRUS_BURST_BONUS_MASS = 60f
    const val VIRUS_FEED_SPLIT_COUNT = 7
    const val VIRUS_SHOOT_SPEED = 680f
    const val VIRUS_SHOOT_DURATION_MS = 500L

    const val EAT_MASS_RATIO = 1.25f
    const val EAT_COVER_FACTOR = 0.35f
    const val SPAWN_SHIELD_MS = 2500L

    const val EVENT_EAT_CELL = 1
    const val EVENT_VIRUS_BURST = 2
    const val EVENT_VIRUS_SPLIT = 3

    private val aoiGridManager: BallAoiGridManager
        get() = SingletonFactory.getInst(BallAoiGridManager::class.java)

    /*
     功能：根据质量计算非线性移动速度 V(M) = max(Vmin, Vbase / (1 + 0.32 * ln(1 + M / 20)))。
     */
    fun computeSpeed(mass: Float): Float {
        val baseSpeed = BallConfigModule.baseSpeed.toFloat()
        val minSpeed = BallConfigModule.minSpeed.toFloat()
        val denominator = 1.0 + 0.32 * ln(1.0 + mass.coerceAtLeast(1f).toDouble() / 20.0)
        return (baseSpeed / denominator.toFloat()).coerceAtLeast(minSpeed)
    }

    /*
     功能：计算分裂后两球的合体冷却时长（毫秒）：12s + 0.015s * M_half。
     */
    fun computeMergeCooldownMs(halfMass: Float): Long {
        return 12_000L + (halfMass * 15f).toLong()
    }

    /*
     功能：为指定玩家在地图安全位置生成初始单球并赋予 2.5s 出生保护盾。
     */
    fun spawnPlayerAtSafeLocation(
        state: BallRoomActorState,
        playerEntity: BallPlayerEntity,
        initialMass: Float,
        nowMs: Long,
        random: Random = Random.Default,
    ): BallCellEntity {
        // 1. 选取安全出生坐标并创建带保护盾的初始分身球
        val (safeX, safeY) = pickSafeSpawnPoint(state, playerEntity.playerId, random)
        val cell = BallCellEntity(
            entityId = state.allocateEntityId(),
            ownerId = playerEntity.playerId,
            ownerName = playerEntity.nickname,
            colorIndex = playerEntity.colorIndex,
            isBot = playerEntity.isBot,
            x = safeX,
            y = safeY,
            massFloat = initialMass,
            shieldUntilMs = nowMs + SPAWN_SHIELD_MS,
        )

        // 2. 插入 AOI 网格并重置玩家存活状态与视野中心
        aoiGridManager.addCell(state, cell)
        playerEntity.isDead = false
        playerEntity.respawnAtMs = 0L
        playerEntity.lastCenterX = safeX
        playerEntity.lastCenterY = safeY

        // 3. 刷新玩家历史最高质量记录
        val totalMass = computePlayerTotalMass(state, playerEntity)
        if (totalMass > playerEntity.maxMass) {
            playerEntity.maxMass = totalMass
        }
        return cell
    }

    /*
     功能：在地图随机采样 12 个远离边界候选点，选取距最近敌方大球边缘最远的安全复活坐标。
     */
    fun pickSafeSpawnPoint(
        state: BallRoomActorState,
        ownerId: Long,
        random: Random = Random.Default,
    ): Pair<Float, Float> {
        // 1. 计算远离边界的采样范围并初始化默认中心候选点
        val margin = 180f
        val minCoord = margin
        val maxCoord = (state.mapSize.toFloat() - margin).coerceAtLeast(minCoord + 100f)

        var bestX = state.mapSize * 0.5f
        var bestY = state.mapSize * 0.5f
        var bestClearance = -Float.MAX_VALUE

        // 2. 随机采样 12 个候选点，挑选距最近敌方分身边缘最远的坐标
        for (sample in 0 until 12) {
            val sampleX = minCoord + random.nextFloat() * (maxCoord - minCoord)
            val sampleY = minCoord + random.nextFloat() * (maxCoord - minCoord)
            var minDistanceToThreat = Float.MAX_VALUE
            for (cell in state.entityId2CellMap.values) {
                if (cell.ownerId == ownerId) {
                    continue
                }
                val distance = hypot(sampleX - cell.x, sampleY - cell.y) - cell.radius
                if (distance < minDistanceToThreat) {
                    minDistanceToThreat = distance
                }
            }
            if (minDistanceToThreat > bestClearance) {
                bestClearance = minDistanceToThreat
                bestX = sampleX
                bestY = sampleY
            }
        }
        return bestX to bestY
    }

    /*
     功能：补充地图食物彩豆至目标数量。
     */
    fun replenishFoods(state: BallRoomActorState, random: Random = Random.Default) {
        // 1. 统计当前场上食物数量并计算待补充缺口
        var currentFoods = 0
        for (entity in state.entityId2StaticMap.values) {
            if (entity.type == BallEntityType.BallEntityFood) {
                currentFoods++
            }
        }
        val need = state.targetFoodCount - currentFoods
        if (need <= 0) {
            return
        }

        // 2. 按概率生成普通豆与大彩豆并插入空间网格
        val margin = 40f
        val span = (state.mapSize.toFloat() - margin * 2f).coerceAtLeast(100f)
        for (index in 0 until need) {
            val isBigBean = random.nextFloat() < 0.12f
            val foodMass = if (isBigBean) 4 else if (random.nextFloat() < 0.5f) 1 else 2
            val foodRadius = if (isBigBean) 12f else 8f
            val food = BallStaticEntity(
                entityId = state.allocateEntityId(),
                type = BallEntityType.BallEntityFood,
                colorIndex = random.nextInt(12),
                x = margin + random.nextFloat() * span,
                y = margin + random.nextFloat() * span,
                mass = foodMass,
                radius = foodRadius,
            )
            aoiGridManager.addStatic(state, food)
        }
    }

    /*
     功能：补充地图绿色荆棘刺球至目标数量（远离玩家大球生成）。
     */
    fun replenishViruses(state: BallRoomActorState, nowMs: Long, forceAll: Boolean = false, random: Random = Random.Default) {
        // 1. 统计当前绿刺数量并校验补充缺口与刷新冷却
        var currentViruses = 0
        for (entity in state.entityId2StaticMap.values) {
            if (entity.type == BallEntityType.BallEntityVirus) {
                currentViruses++
            }
        }
        val need = state.targetVirusCount - currentViruses
        if (need <= 0) {
            return
        }
        if (!forceAll && nowMs < state.nextVirusRespawnMs) {
            return
        }

        // 2. 在安全内圈随机生成绿刺并更新下次刷新时间
        val spawnCount = if (forceAll) need else 1
        val margin = 240f
        val span = (state.mapSize.toFloat() - margin * 2f).coerceAtLeast(200f)
        for (index in 0 until spawnCount) {
            val virusX = margin + random.nextFloat() * span
            val virusY = margin + random.nextFloat() * span
            val virus = BallStaticEntity(
                entityId = state.allocateEntityId(),
                type = BallEntityType.BallEntityVirus,
                colorIndex = 0,
                x = virusX,
                y = virusY,
                mass = VIRUS_MASS,
                radius = VIRUS_RADIUS,
            )
            aoiGridManager.addStatic(state, virus)
        }
        state.nextVirusRespawnMs = nowMs + 5000L
    }

    /*
     功能：处理玩家触发 Space 分身弹射（校验冷却、质量 >= 36 与分身上限 16）。
     */
    fun handleSplit(
        state: BallRoomActorState,
        playerEntity: BallPlayerEntity,
        nowMs: Long,
    ): Pair<ErrorCode, Int> {
        // 1. 校验玩家存活状态、分裂冷却与分身数量上限
        if (playerEntity.isDead || playerEntity.cellIdSet.isEmpty()) {
            return ErrorCode.BallPlayerDead to 0
        }
        if (nowMs - playerEntity.lastSplitMs < SPLIT_COOLDOWN_MS) {
            return ErrorCode.BallSplitCooldown to playerEntity.cellIdSet.size
        }
        val maxCells = BallConfigModule.maxCells
        if (playerEntity.cellIdSet.size >= maxCells) {
            return ErrorCode.BallSplitCellLimit to playerEntity.cellIdSet.size
        }

        // 2. 按质量降序遍历可分裂母球，对半切分质量并生成向前弹射子球
        val currentCells = playerEntity.cellIdSet
            .mapNotNull { state.entityId2CellMap[it] }
            .sortedByDescending { it.massFloat }

        val directionLength = hypot(playerEntity.dirX, playerEntity.dirY)
        val dx = if (directionLength > 0.001f) playerEntity.dirX / directionLength else 1f
        val dy = if (directionLength > 0.001f) playerEntity.dirY / directionLength else 0f

        var splitCount = 0
        val newCells = ArrayList<BallCellEntity>()
        for (cell in currentCells) {
            if (playerEntity.cellIdSet.size + newCells.size >= maxCells) {
                break
            }
            if (cell.massFloat < SPLIT_MIN_MASS) {
                continue
            }
            val halfMass = cell.massFloat * 0.5f
            cell.massFloat = halfMass
            cell.refreshRadius()
            val mergeAt = nowMs + computeMergeCooldownMs(halfMass)
            cell.mergeAtMs = mergeAt

            val spawnDistance = cell.radius * 0.85f
            val childX = (cell.x + dx * spawnDistance).coerceIn(cell.radius, state.mapSize - cell.radius)
            val childY = (cell.y + dy * spawnDistance).coerceIn(cell.radius, state.mapSize - cell.radius)
            val child = BallCellEntity(
                entityId = state.allocateEntityId(),
                ownerId = playerEntity.playerId,
                ownerName = playerEntity.nickname,
                colorIndex = playerEntity.colorIndex,
                isBot = playerEntity.isBot,
                x = childX,
                y = childY,
                dashVx = dx * SPLIT_DASH_SPEED,
                dashVy = dy * SPLIT_DASH_SPEED,
                dashEndMs = nowMs + SPLIT_DASH_DURATION_MS,
                massFloat = halfMass,
                mergeAtMs = mergeAt,
                shieldUntilMs = cell.shieldUntilMs,
            )
            newCells.add(child)
            splitCount++
        }

        // 3. 将新子球注册进 AOI 网格并记录本次分裂时间戳
        if (splitCount == 0) {
            return ErrorCode.BallSplitMassNotEnough to playerEntity.cellIdSet.size
        }
        for (child in newCells) {
            aoiGridManager.addCell(state, child)
        }
        playerEntity.lastSplitMs = nowMs
        return ErrorCode.ErrOk to playerEntity.cellIdSet.size
    }

    /*
     功能：处理玩家触发 W 吐孢子（校验冷却与质量 >= 32，扣除 14 质量生成 12 质量滑行孢子）。
     */
    fun handleEject(
        state: BallRoomActorState,
        playerEntity: BallPlayerEntity,
        nowMs: Long,
    ): Pair<ErrorCode, Int> {
        // 1. 校验玩家存活状态与吐孢子冷却，并归一化发射方向
        if (playerEntity.isDead || playerEntity.cellIdSet.isEmpty()) {
            return ErrorCode.BallPlayerDead to 0
        }
        if (nowMs - playerEntity.lastEjectMs < EJECT_COOLDOWN_MS) {
            return ErrorCode.BallEjectCooldown to 0
        }
        val directionLength = hypot(playerEntity.dirX, playerEntity.dirY)
        val dx = if (directionLength > 0.001f) playerEntity.dirX / directionLength else 1f
        val dy = if (directionLength > 0.001f) playerEntity.dirY / directionLength else 0f

        // 2. 遍历满足质量条件的分身球，扣除质量并沿方向喷射滑行孢子
        var ejected = 0
        for (cellId in playerEntity.cellIdSet.toList()) {
            val cell = state.entityId2CellMap[cellId] ?: continue
            if (cell.massFloat < EJECT_MIN_MASS) {
                continue
            }
            cell.massFloat -= EJECT_COST_MASS
            cell.refreshRadius()

            val spawnX = (cell.x + dx * (cell.radius + SPORE_RADIUS * 0.6f)).coerceIn(SPORE_RADIUS, state.mapSize - SPORE_RADIUS)
            val spawnY = (cell.y + dy * (cell.radius + SPORE_RADIUS * 0.6f)).coerceIn(SPORE_RADIUS, state.mapSize - SPORE_RADIUS)
            val spore = BallStaticEntity(
                entityId = state.allocateEntityId(),
                type = BallEntityType.BallEntitySpore,
                ownerId = playerEntity.playerId,
                colorIndex = playerEntity.colorIndex,
                x = spawnX,
                y = spawnY,
                vx = dx * SPORE_EJECT_SPEED,
                vy = dy * SPORE_EJECT_SPEED,
                stopAtMs = nowMs + SPORE_SLIDE_DURATION_MS,
                mass = SPORE_MASS,
                radius = SPORE_RADIUS,
                protectOwnerUntilMs = nowMs + SPORE_SELF_PROTECT_MS,
            )
            aoiGridManager.addStatic(state, spore)
            ejected++
        }

        // 3. 检查是否成功喷射并更新冷却时间戳
        if (ejected == 0) {
            return ErrorCode.BallEjectMassNotEnough to 0
        }
        playerEntity.lastEjectMs = nowMs
        return ErrorCode.ErrOk to ejected
    }

    /*
     功能：推进单个 50ms 物理拍：分身移动/弹射/衰减、同主软排斥与自动合体、孢子/刺球滑行及全部权威碰撞判定。
     */
    fun stepPhysicsTick(
        state: BallRoomActorState,
        deltaSeconds: Float,
        nowMs: Long,
        onPlayerWiped: (victim: BallPlayerEntity, killerName: String) -> Unit,
        random: Random = Random.Default,
    ) {
        val mapSizeFloat = state.mapSize.toFloat()

        // 1. 推进全部玩家分身球移动、弹射阻尼、大球自然衰减与边界限制
        for (playerEntity in state.playerId2EntityMap.values) {
            if (playerEntity.isDead || playerEntity.cellIdSet.isEmpty()) {
                continue
            }
            val cells = playerEntity.cellIdSet.mapNotNull { state.entityId2CellMap[it] }
            if (cells.isEmpty()) {
                continue
            }

            // 计算多球质量加权质心与目标焦点（使多球朝目标平滑汇聚）
            var sumX = 0f
            var sumY = 0f
            var sumMass = 0f
            for (cell in cells) {
                sumX += cell.x * cell.massFloat
                sumY += cell.y * cell.massFloat
                sumMass += cell.massFloat
            }
            val centerX = sumX / sumMass.coerceAtLeast(1f)
            val centerY = sumY / sumMass.coerceAtLeast(1f)
            playerEntity.lastCenterX = centerX
            playerEntity.lastCenterY = centerY

            val targetDistance = 420f * playerEntity.speedRatio.coerceIn(0f, 1f)
            val targetX = centerX + playerEntity.dirX * targetDistance
            val targetY = centerY + playerEntity.dirY * targetDistance

            for (cell in cells) {
                // 大球自然质量衰减（M > 150 每秒蒸发 (M - 150) * 0.002）
                if (cell.massFloat > 150f) {
                    val decay = (cell.massFloat - 150f) * 0.002f * deltaSeconds
                    cell.massFloat = (cell.massFloat - decay).coerceAtLeast(150f)
                    cell.refreshRadius()
                }

                val toTargetX = targetX - cell.x
                val toTargetY = targetY - cell.y
                val distance = hypot(toTargetX, toTargetY)
                val maxSpeed = computeSpeed(cell.massFloat)
                val moveRatio = (distance / 80f).coerceIn(0f, 1f)
                val baseVx = if (distance > 1f) (toTargetX / distance) * maxSpeed * moveRatio else 0f
                val baseVy = if (distance > 1f) (toTargetY / distance) * maxSpeed * moveRatio else 0f

                // 指数阻尼衰减弹射速度
                if (nowMs < cell.dashEndMs) {
                    val damping = exp(-6.0 * deltaSeconds).toFloat()
                    cell.dashVx *= damping
                    cell.dashVy *= damping
                } else {
                    cell.dashVx = 0f
                    cell.dashVy = 0f
                }

                cell.vx = baseVx + cell.dashVx
                cell.vy = baseVy + cell.dashVy
                cell.x = (cell.x + cell.vx * deltaSeconds).coerceIn(cell.radius, mapSizeFloat - cell.radius)
                cell.y = (cell.y + cell.vy * deltaSeconds).coerceIn(cell.radius, mapSizeFloat - cell.radius)
                aoiGridManager.updateCellPosition(state, cell)
            }

            // 2. 同主分身软排斥或冷却到期自动合体
            resolveOwnCellsInteraction(state, cells, deltaSeconds, nowMs, mapSizeFloat)
        }

        // 3. 推进飞行中孢子与分裂刺球滑行
        val movingStatics = state.entityId2StaticMap.values.filter { it.isMoving(nowMs) }
        for (entity in movingStatics) {
            val damping = exp(-5.0 * deltaSeconds).toFloat()
            entity.x = (entity.x + entity.vx * deltaSeconds).coerceIn(entity.radius, mapSizeFloat - entity.radius)
            entity.y = (entity.y + entity.vy * deltaSeconds).coerceIn(entity.radius, mapSizeFloat - entity.radius)
            entity.vx *= damping
            entity.vy *= damping
            if (nowMs >= entity.stopAtMs || hypot(entity.vx, entity.vy) < 15f) {
                entity.vx = 0f
                entity.vy = 0f
                entity.stopAtMs = 0L
            }
            aoiGridManager.updateStaticPosition(state, entity)
        }

        // 4. 权威网格碰撞判定（孢子喂刺、球吃食物/孢子、大球撞刺炸裂、大球吃小球）
        resolveCollisions(state, nowMs, onPlayerWiped, random)

        // 5. 更新玩家历史最高质量记录
        for (playerEntity in state.playerId2EntityMap.values) {
            if (!playerEntity.isDead && playerEntity.cellIdSet.isNotEmpty()) {
                val totalMass = computePlayerTotalMass(state, playerEntity)
                if (totalMass > playerEntity.maxMass) {
                    playerEntity.maxMass = totalMass
                }
            }
        }
    }

    private fun resolveOwnCellsInteraction(
        state: BallRoomActorState,
        cells: List<BallCellEntity>,
        deltaSeconds: Float,
        nowMs: Long,
        mapSizeFloat: Float,
    ) {
        // 1. 单球无需处理交互，初始化本拍已合体销毁的分身集合
        if (cells.size <= 1) {
            return
        }
        val mergedRemoved = HashSet<Long>()

        // 2. 两两检测同主分身：冷却到期则吸引/融合，冷却中则施加弹性软排斥
        for (i in cells.indices) {
            val firstCell = cells[i]
            if (firstCell.entityId in mergedRemoved) continue
            for (j in i + 1 until cells.size) {
                val secondCell = cells[j]
                if (secondCell.entityId in mergedRemoved) continue
                val dx = secondCell.x - firstCell.x
                val dy = secondCell.y - firstCell.y
                val distance = hypot(dx, dy)
                val minDistance = firstCell.radius + secondCell.radius

                val canMerge = nowMs >= firstCell.mergeAtMs && nowMs >= secondCell.mergeAtMs && nowMs >= firstCell.dashEndMs && nowMs >= secondCell.dashEndMs
                if (canMerge) {
                    // 冷却结束：互相吸引，覆盖足够深时自动融合为 1 球
                    val mergeThreshold = maxOf(firstCell.radius, secondCell.radius) - 0.25f * min(firstCell.radius, secondCell.radius)
                    if (distance <= mergeThreshold) {
                        val totalMass = firstCell.massFloat + secondCell.massFloat
                        val keepCell = if (firstCell.massFloat >= secondCell.massFloat) firstCell else secondCell
                        val dropCell = if (keepCell === firstCell) secondCell else firstCell
                        keepCell.x = ((firstCell.x * firstCell.massFloat + secondCell.x * secondCell.massFloat) / totalMass).coerceIn(keepCell.radius, mapSizeFloat - keepCell.radius)
                        keepCell.y = ((firstCell.y * firstCell.massFloat + secondCell.y * secondCell.massFloat) / totalMass).coerceIn(keepCell.radius, mapSizeFloat - keepCell.radius)
                        keepCell.massFloat = totalMass
                        keepCell.refreshRadius()
                        aoiGridManager.updateCellPosition(state, keepCell)
                        aoiGridManager.removeCell(state, dropCell)
                        mergedRemoved.add(dropCell.entityId)
                        if (keepCell === secondCell) break
                    } else if (distance > 1f) {
                        val pull = 95f * deltaSeconds
                        val normalX = dx / distance
                        val normalY = dy / distance
                        firstCell.x = (firstCell.x + normalX * pull).coerceIn(firstCell.radius, mapSizeFloat - firstCell.radius)
                        firstCell.y = (firstCell.y + normalY * pull).coerceIn(firstCell.radius, mapSizeFloat - firstCell.radius)
                        secondCell.x = (secondCell.x - normalX * pull).coerceIn(secondCell.radius, mapSizeFloat - secondCell.radius)
                        secondCell.y = (secondCell.y - normalY * pull).coerceIn(secondCell.radius, mapSizeFloat - secondCell.radius)
                        aoiGridManager.updateCellPosition(state, firstCell)
                        aoiGridManager.updateCellPosition(state, secondCell)
                    }
                } else if (distance < minDistance) {
                    // 合体冷却中：施加弹性软排斥防止重叠穿模
                    val overlap = minDistance - distance
                    val normalX = if (distance > 0.01f) dx / distance else 1f
                    val normalY = if (distance > 0.01f) dy / distance else 0f
                    val push = overlap * 0.45f
                    firstCell.x = (firstCell.x - normalX * push).coerceIn(firstCell.radius, mapSizeFloat - firstCell.radius)
                    firstCell.y = (firstCell.y - normalY * push).coerceIn(firstCell.radius, mapSizeFloat - firstCell.radius)
                    secondCell.x = (secondCell.x + normalX * push).coerceIn(secondCell.radius, mapSizeFloat - secondCell.radius)
                    secondCell.y = (secondCell.y + normalY * push).coerceIn(secondCell.radius, mapSizeFloat - secondCell.radius)
                    aoiGridManager.updateCellPosition(state, firstCell)
                    aoiGridManager.updateCellPosition(state, secondCell)
                }
            }
        }
    }

    private fun resolveCollisions(
        state: BallRoomActorState,
        nowMs: Long,
        onPlayerWiped: (victim: BallPlayerEntity, killerName: String) -> Unit,
        random: Random,
    ) {
        val removedCells = HashSet<Long>()
        val removedStatics = HashSet<Long>()
        val neighborSet = HashSet<Long>(64)

        // 1. 孢子喂绿色刺球（吃满 7 颗孢子沿最后 1 颗孢子方向射出新绿刺）
        val virusList = state.entityId2StaticMap.values
            .filter { it.type == BallEntityType.BallEntityVirus }
            .toList()
        for (virus in virusList) {
            if (virus.entityId in removedStatics) continue
            neighborSet.clear()
            state.aoiGrid.queryCircle(virus.x, virus.y, virus.radius + SPORE_RADIUS + 20f, neighborSet)
            for (otherId in neighborSet) {
                if (otherId == virus.entityId || otherId in removedStatics) continue
                val spore = state.entityId2StaticMap[otherId] ?: continue
                if (spore.type != BallEntityType.BallEntitySpore) continue
                val distance = hypot(virus.x - spore.x, virus.y - spore.y)
                if (distance < virus.radius + spore.radius * 0.5f) {
                    removedStatics.add(spore.entityId)
                    aoiGridManager.removeStatic(state, spore)
                    virus.fedSporeCount++
                    virus.radius = VIRUS_RADIUS + virus.fedSporeCount * 2.5f
                    if (virus.fedSporeCount >= VIRUS_FEED_SPLIT_COUNT) {
                        virus.fedSporeCount = 0
                        virus.radius = VIRUS_RADIUS
                        val speedLength = hypot(spore.vx, spore.vy)
                        val shootDx = if (speedLength > 1f) spore.vx / speedLength else {
                            val fallbackDx = virus.x - spore.x
                            val fallbackDy = virus.y - spore.y
                            val fallbackLength = hypot(fallbackDx, fallbackDy)
                            if (fallbackLength > 0.1f) fallbackDx / fallbackLength else 1f
                        }
                        val shootDy = if (speedLength > 1f) spore.vy / speedLength else {
                            val fallbackDx = virus.x - spore.x
                            val fallbackDy = virus.y - spore.y
                            val fallbackLength = hypot(fallbackDx, fallbackDy)
                            if (fallbackLength > 0.1f) fallbackDy / fallbackLength else 0f
                        }
                        val newVirus = BallStaticEntity(
                            entityId = state.allocateEntityId(),
                            type = BallEntityType.BallEntityVirus,
                            x = (virus.x + shootDx * (VIRUS_RADIUS * 1.4f)).coerceIn(VIRUS_RADIUS, state.mapSize - VIRUS_RADIUS),
                            y = (virus.y + shootDy * (VIRUS_RADIUS * 1.4f)).coerceIn(VIRUS_RADIUS, state.mapSize - VIRUS_RADIUS),
                            vx = shootDx * VIRUS_SHOOT_SPEED,
                            vy = shootDy * VIRUS_SHOOT_SPEED,
                            stopAtMs = nowMs + VIRUS_SHOOT_DURATION_MS,
                            mass = VIRUS_MASS,
                            radius = VIRUS_RADIUS,
                        )
                        aoiGridManager.addStatic(state, newVirus)
                        state.pendingEatEvents.add(
                            BallEatEvent.newBuilder()
                                .setEaterEntityId(virus.entityId)
                                .setX(virus.x)
                                .setY(virus.y)
                                .setGainedMass(VIRUS_MASS)
                                .setEventType(EVENT_VIRUS_SPLIT)
                                .build(),
                        )
                    }
                }
            }
        }

        // 2. 按质量降序遍历分身球，检测食物、孢子、绿刺炸裂与敌方小球吞噬判定
        val allCells = state.entityId2CellMap.values.sortedByDescending { it.massFloat }
        for (cell in allCells) {
            if (cell.entityId in removedCells) continue
            val ownerEntity = state.playerId2EntityMap[cell.ownerId] ?: continue
            val cellShielded = nowMs < cell.shieldUntilMs

            neighborSet.clear()
            state.aoiGrid.queryCircle(cell.x, cell.y, cell.radius + 80f, neighborSet)

            for (otherId in neighborSet) {
                if (otherId == cell.entityId || otherId in removedCells || otherId in removedStatics) {
                    continue
                }
                // 检查静态/低频实体（食物/孢子/绿刺）
                val staticEntity = state.entityId2StaticMap[otherId]
                if (staticEntity != null) {
                    when (staticEntity.type) {
                        BallEntityType.BallEntityFood -> {
                            val distance = hypot(cell.x - staticEntity.x, cell.y - staticEntity.y)
                            if (distance < cell.radius + 0.5f * staticEntity.radius) {
                                removedStatics.add(staticEntity.entityId)
                                aoiGridManager.removeStatic(state, staticEntity)
                                cell.massFloat += staticEntity.mass.toFloat()
                                cell.refreshRadius()
                                ownerEntity.foodCount++
                            }
                        }
                        BallEntityType.BallEntitySpore -> {
                            if (staticEntity.ownerId == cell.ownerId && nowMs < staticEntity.protectOwnerUntilMs) {
                                continue
                            }
                            val distance = hypot(cell.x - staticEntity.x, cell.y - staticEntity.y)
                            if (distance < cell.radius + 0.5f * staticEntity.radius) {
                                removedStatics.add(staticEntity.entityId)
                                aoiGridManager.removeStatic(state, staticEntity)
                                cell.massFloat += staticEntity.mass.toFloat()
                                cell.refreshRadius()
                            }
                        }
                        BallEntityType.BallEntityVirus -> {
                            // 大球（M >= 125）覆盖绿刺中心触发炸裂，小球可自由穿行庇护
                            if (cell.massFloat >= VIRUS_BURST_MIN_MASS) {
                                val distance = hypot(cell.x - staticEntity.x, cell.y - staticEntity.y)
                                if (distance < cell.radius - 0.2f * staticEntity.radius) {
                                    removedStatics.add(staticEntity.entityId)
                                    aoiGridManager.removeStatic(state, staticEntity)
                                    burstCellOnVirus(state, ownerEntity, cell, nowMs, random)
                                    state.pendingEatEvents.add(
                                        BallEatEvent.newBuilder()
                                            .setEaterEntityId(cell.entityId)
                                            .setX(staticEntity.x)
                                            .setY(staticEntity.y)
                                            .setGainedMass(VIRUS_BURST_BONUS_MASS.toInt())
                                            .setEventType(EVENT_VIRUS_BURST)
                                            .build(),
                                    )
                                    break
                                }
                            }
                        }
                        else -> {
                            // 忽略未知类型
                        }
                    }
                    continue
                }

                // 检查敌方分身球吞噬判定
                val enemyCell = state.entityId2CellMap[otherId] ?: continue
                if (enemyCell.ownerId == cell.ownerId) {
                    continue
                }
                if (cellShielded || nowMs < enemyCell.shieldUntilMs) {
                    continue
                }
                if (cell.massFloat < enemyCell.massFloat * EAT_MASS_RATIO) {
                    continue
                }
                val distance = hypot(cell.x - enemyCell.x, cell.y - enemyCell.y)
                if (distance < cell.radius - EAT_COVER_FACTOR * enemyCell.radius) {
                    val gainedMass = enemyCell.massFloat
                    removedCells.add(enemyCell.entityId)
                    aoiGridManager.removeCell(state, enemyCell)

                    cell.massFloat += gainedMass
                    cell.refreshRadius()
                    state.pendingEatEvents.add(
                        BallEatEvent.newBuilder()
                            .setEaterEntityId(cell.entityId)
                            .setX(enemyCell.x)
                            .setY(enemyCell.y)
                            .setGainedMass(gainedMass.toInt())
                            .setEventType(EVENT_EAT_CELL)
                            .build(),
                    )

                    val victimEntity = state.playerId2EntityMap[enemyCell.ownerId]
                    if (victimEntity != null && victimEntity.cellIdSet.isEmpty() && !victimEntity.isDead) {
                        ownerEntity.killCount++
                        victimEntity.deathCount++
                        victimEntity.isDead = true
                        victimEntity.respawnAtMs = nowMs + BallConfigModule.respawnSec * 1000L
                        onPlayerWiped(victimEntity, ownerEntity.nickname)
                    }
                }
            }
        }
    }

    private fun burstCellOnVirus(
        state: BallRoomActorState,
        ownerEntity: BallPlayerEntity,
        cell: BallCellEntity,
        nowMs: Long,
        random: Random,
    ) {
        // 1. 加上撞刺奖励质量并按可用分身槽位计算炸裂片数与单片质量
        val totalMass = cell.massFloat + VIRUS_BURST_BONUS_MASS
        val maxCells = BallConfigModule.maxCells
        val availableSlots = (maxCells - ownerEntity.cellIdSet.size).coerceAtLeast(0)
        val pieceCount = min(6, availableSlots + 1).coerceAtLeast(1)
        val pieceMass = (totalMass / pieceCount.toFloat()).coerceAtLeast(16f)
        val mergeAt = nowMs + computeMergeCooldownMs(pieceMass)

        // 2. 更新母球质量、半径与合体冷却时间
        cell.massFloat = pieceMass
        cell.refreshRadius()
        cell.mergeAtMs = mergeAt

        // 3. 沿 360 度均匀角向四周弹射额外碎片分身并加入 AOI 网格
        val extraPieces = pieceCount - 1
        if (extraPieces <= 0) {
            return
        }
        val baseAngle = random.nextDouble() * PI * 2.0
        for (pieceIndex in 0 until extraPieces) {
            val angle = baseAngle + (PI * 2.0 * pieceIndex / extraPieces)
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            val spawnX = (cell.x + dx * cell.radius * 0.9f).coerceIn(cell.radius, state.mapSize - cell.radius)
            val spawnY = (cell.y + dy * cell.radius * 0.9f).coerceIn(cell.radius, state.mapSize - cell.radius)
            val shard = BallCellEntity(
                entityId = state.allocateEntityId(),
                ownerId = ownerEntity.playerId,
                ownerName = ownerEntity.nickname,
                colorIndex = ownerEntity.colorIndex,
                isBot = ownerEntity.isBot,
                x = spawnX,
                y = spawnY,
                dashVx = dx * 640f,
                dashVy = dy * 640f,
                dashEndMs = nowMs + 420L,
                massFloat = pieceMass,
                mergeAtMs = mergeAt,
            )
            aoiGridManager.addCell(state, shard)
        }
    }

    /*
     功能：计算某玩家当前所有存活分身的总质量。
     */
    fun computePlayerTotalMass(state: BallRoomActorState, playerEntity: BallPlayerEntity): Int {
        var total = 0f
        for (cellId in playerEntity.cellIdSet) {
            val cell = state.entityId2CellMap[cellId] ?: continue
            total += cell.massFloat
        }
        return total.toInt()
    }
}
