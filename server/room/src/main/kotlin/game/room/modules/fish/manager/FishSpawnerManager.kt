package game.room.modules.fish.manager

import game.common.modules.fish.config.FishConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.FishSpeciesConfig
import game.common.xls.FishTierConfig
import game.proto.FishPathType
import game.proto.FishSpawnBatchPush
import game.proto.FishTidePush
import game.room.modules.fish.model.FishEntityState
import game.room.modules.fish.model.FishPoint2D
import game.room.modules.fish.model.FishSceneActorState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 功能：捕鱼鱼群生成器与鱼潮状态机管理器（常规加权刷鱼、小鱼编队、150s 定时鱼潮 3 套经典阵型与清场）。
 */
object FishSpawnerManager : IService {
    private const val TIDE_WARNING_DURATION_MS = 3000L
    private const val TIDE_ACTIVE_DURATION_MS = 22_000L
    private const val MIN_NORMAL_FISH_COUNT = 18
    private const val TARGET_NORMAL_FISH_COUNT = 26
    private const val MAX_NORMAL_FISH_COUNT = 32

    private val fishSceneBroadcastManager: FishSceneBroadcastManager
        get() = SingletonFactory.getInst(FishSceneBroadcastManager::class.java)

    /*
     功能：房间创建时初始化初始海底鱼群与首次鱼潮倒计时。
     */
    fun initInitialFishes(state: FishSceneActorState, tierConfig: FishTierConfig) {
        state.tidePhase = FishSceneActorState.TIDE_PHASE_NORMAL
        state.tideStyle = 1
        state.nextTideTransitionSceneTimeMs = state.sceneTimeMs + FishConfigModule.tideIntervalSec * 1000L
        state.nextNormalSpawnSceneTimeMs = state.sceneTimeMs + 800L

        val initialBatch = mutableListOf<FishEntityState>()
        repeat(16) {
            val species = pickWeightedSpecies(state.tierId, allowBoss = false) ?: return@repeat
            val fish = createSingleFish(
                state = state,
                species = species,
                tierConfig = tierConfig,
                spawnMotionOffsetMs = -Random.nextLong(500L, 4500L),
            )
            state.fishId2FishEntityMap[fish.fishId] = fish
            initialBatch.add(fish)
        }
        // 开房即展示一条标志性石甲龟鱼，提升第一眼视觉丰富度
        val armorSpecies = FishConfigModule.getSpeciesById(107)
        if (armorSpecies != null) {
            val armorFish = createSingleFish(
                state = state,
                species = armorSpecies,
                tierConfig = tierConfig,
                spawnMotionOffsetMs = -1500L,
            )
            state.fishId2FishEntityMap[armorFish.fishId] = armorFish
            initialBatch.add(armorFish)
        }
    }

    /*
     功能：每拍驱动鱼群离场清理、鱼潮三阶段状态机切换与常规刷鱼补充。
     */
    fun stepSpawnerAndTide(state: FishSceneActorState, tierConfig: FishTierConfig) {
        // 1. 静默清理已完成路径游离画面的过期鱼
        val expiredFishIds = mutableListOf<Long>()
        for ((fishId, fish) in state.fishId2FishEntityMap) {
            val progress = FishPathMathManager.computeProgress(fish, state.motionTimeMs)
            if (progress >= 1.0) {
                expiredFishIds.add(fishId)
            }
        }
        for (expiredId in expiredFishIds) {
            state.fishId2FishEntityMap.remove(expiredId)
        }

        // 2. 冰冻期间暂停常规刷鱼与鱼潮启动，保持定身体验纯粹
        if (state.isFrozen()) {
            return
        }

        // 3. 推进鱼潮状态机
        when (state.tidePhase) {
            FishSceneActorState.TIDE_PHASE_NORMAL -> {
                if (state.sceneTimeMs >= state.nextTideTransitionSceneTimeMs) {
                    enterTideWarning(state)
                    return
                }
                stepNormalSpawn(state, tierConfig)
            }
            FishSceneActorState.TIDE_PHASE_WARNING -> {
                if (state.sceneTimeMs >= state.nextTideTransitionSceneTimeMs) {
                    enterTideActive(state, tierConfig)
                }
            }
            FishSceneActorState.TIDE_PHASE_ACTIVE -> {
                if (state.sceneTimeMs >= state.nextTideTransitionSceneTimeMs || state.fishId2FishEntityMap.isEmpty()) {
                    exitTideToNormal(state)
                }
            }
        }
    }

    /*
     功能：进入鱼潮清场预警阶段（持续 3 秒），广播提示并暂停常规刷鱼。
     */
    fun enterTideWarning(state: FishSceneActorState) {
        state.tidePhase = FishSceneActorState.TIDE_PHASE_WARNING
        state.nextTideTransitionSceneTimeMs = state.sceneTimeMs + TIDE_WARNING_DURATION_MS
        fishSceneBroadcastManager.broadcastToRoom(
            state,
            FishTidePush.newBuilder()
                .setRoomId(state.roomId)
                .setTidePhase(state.tidePhase)
                .setTideStyle(state.tideStyle)
                .setPhaseEndSceneTimeMs(state.nextTideTransitionSceneTimeMs)
                .build(),
        )
    }

    /*
     功能：清场后进入鱼潮阵型巡游期，按当前 tideStyle（1~3）批量生成编队鱼群并推送。
     */
    fun enterTideActive(state: FishSceneActorState, tierConfig: FishTierConfig): List<FishEntityState> {
        state.fishId2FishEntityMap.clear()
        state.tidePhase = FishSceneActorState.TIDE_PHASE_ACTIVE
        state.nextTideTransitionSceneTimeMs = state.sceneTimeMs + TIDE_ACTIVE_DURATION_MS

        val spawnedList = when (state.tideStyle) {
            1 -> spawnFormationDualSineWave(state, tierConfig)
            2 -> spawnFormationSpiralRing(state, tierConfig)
            else -> spawnFormationDualSideV(state, tierConfig)
        }
        for (fish in spawnedList) {
            state.fishId2FishEntityMap[fish.fishId] = fish
        }

        fishSceneBroadcastManager.broadcastToRoom(
            state,
            FishTidePush.newBuilder()
                .setRoomId(state.roomId)
                .setTidePhase(state.tidePhase)
                .setTideStyle(state.tideStyle)
                .setPhaseEndSceneTimeMs(state.nextTideTransitionSceneTimeMs)
                .build(),
        )
        broadcastSpawnBatch(state, spawnedList, isTide = true)
        return spawnedList
    }

    /*
     功能：结束鱼潮并轮换下一次阵型风格，切回常规刷鱼期。
     */
    private fun exitTideToNormal(state: FishSceneActorState) {
        state.tidePhase = FishSceneActorState.TIDE_PHASE_NORMAL
        state.tideStyle = (state.tideStyle % 3) + 1
        state.nextTideTransitionSceneTimeMs = state.sceneTimeMs + FishConfigModule.tideIntervalSec * 1000L
        state.nextNormalSpawnSceneTimeMs = state.sceneTimeMs + 500L
        fishSceneBroadcastManager.broadcastToRoom(
            state,
            FishTidePush.newBuilder()
                .setRoomId(state.roomId)
                .setTidePhase(state.tidePhase)
                .setTideStyle(state.tideStyle)
                .setPhaseEndSceneTimeMs(state.nextTideTransitionSceneTimeMs)
                .build(),
        )
    }

    private fun stepNormalSpawn(state: FishSceneActorState, tierConfig: FishTierConfig) {
        val currentCount = state.fishId2FishEntityMap.size
        if (currentCount >= MAX_NORMAL_FISH_COUNT) {
            return
        }
        if (currentCount >= MIN_NORMAL_FISH_COUNT && state.sceneTimeMs < state.nextNormalSpawnSceneTimeMs) {
            return
        }

        val spawnedBatch = mutableListOf<FishEntityState>()
        val hasAliveBoss = state.fishId2FishEntityMap.values.any { it.isBoss }
        val needCount = if (currentCount < MIN_NORMAL_FISH_COUNT) {
            (TARGET_NORMAL_FISH_COUNT - currentCount).coerceAtMost(5)
        } else {
            Random.nextInt(1, 3)
        }

        var remaining = needCount
        while (remaining > 0 && state.fishId2FishEntityMap.size + spawnedBatch.size < MAX_NORMAL_FISH_COUNT) {
            val species = pickWeightedSpecies(state.tierId, allowBoss = !hasAliveBoss) ?: break
            if (species.speciesId in 101..103 && remaining >= 3 && Random.nextDouble() < 0.45) {
                val schoolSize = Random.nextInt(3, 6).coerceAtMost(MAX_NORMAL_FISH_COUNT - state.fishId2FishEntityMap.size - spawnedBatch.size)
                val school = createSmallFishSchool(state, species, tierConfig, schoolSize)
                spawnedBatch.addAll(school)
                remaining -= school.size
            } else {
                val fish = createSingleFish(state, species, tierConfig, spawnMotionOffsetMs = 0L)
                spawnedBatch.add(fish)
                remaining -= 1
            }
        }

        if (spawnedBatch.isNotEmpty()) {
            for (fish in spawnedBatch) {
                state.fishId2FishEntityMap[fish.fishId] = fish
            }
            broadcastSpawnBatch(state, spawnedBatch, isTide = false)
        }
        state.nextNormalSpawnSceneTimeMs = state.sceneTimeMs + Random.nextLong(900L, 1700L)
    }

    private fun pickWeightedSpecies(tierId: Int, allowBoss: Boolean): FishSpeciesConfig? {
        val candidates = FishConfigModule.allSpeciesList.filter { species ->
            val weight = FishConfigModule.getSpawnWeight(species, tierId)
            weight > 0 && (allowBoss || !species.isBoss)
        }
        if (candidates.isEmpty()) {
            return null
        }
        var totalWeight = 0
        for (species in candidates) {
            totalWeight += FishConfigModule.getSpawnWeight(species, tierId)
        }
        if (totalWeight <= 0) {
            return candidates.first()
        }
        var roll = Random.nextInt(totalWeight)
        for (species in candidates) {
            roll -= FishConfigModule.getSpawnWeight(species, tierId)
            if (roll < 0) {
                return species
            }
        }
        return candidates.last()
    }

    private fun createSingleFish(
        state: FishSceneActorState,
        species: FishSpeciesConfig,
        tierConfig: FishTierConfig,
        spawnMotionOffsetMs: Long,
    ): FishEntityState {
        val durationMs = if (species.maxDurationMs > species.minDurationMs) {
            Random.nextInt(species.minDurationMs, species.maxDurationMs + 1)
        } else {
            species.minDurationMs
        }
        val (pathType, points, params) = generateRandomPath(species)
        return buildFishEntity(
            state = state,
            species = species,
            tierConfig = tierConfig,
            spawnMotionTimeMs = state.motionTimeMs + spawnMotionOffsetMs,
            durationMs = durationMs,
            pathType = pathType,
            points = points,
            params = params,
        )
    }

    private fun createSmallFishSchool(
        state: FishSceneActorState,
        species: FishSpeciesConfig,
        tierConfig: FishTierConfig,
        count: Int,
    ): List<FishEntityState> {
        val fromLeft = Random.nextBoolean()
        val startX = if (fromLeft) -70.0 else FishPathMathManager.CANVAS_WIDTH + 70.0
        val endX = if (fromLeft) FishPathMathManager.CANVAS_WIDTH + 70.0 else -70.0
        val baseY = Random.nextDouble(140.0, 580.0)
        val endY = (baseY + Random.nextDouble(-120.0, 120.0)).coerceIn(110.0, 610.0)
        val durationMs = Random.nextInt(species.minDurationMs, species.maxDurationMs + 1)
        val amplitude = Random.nextDouble(28.0, 56.0)
        val frequency = Random.nextDouble(1.4, 2.4)
        val phase = Random.nextDouble(0.0, 2.0 * PI)

        val result = mutableListOf<FishEntityState>()
        for (index in 0 until count) {
            val rowOffsetY = ((index % 3) - 1) * 32.0
            val delayMs = index * 320L
            val fish = buildFishEntity(
                state = state,
                species = species,
                tierConfig = tierConfig,
                spawnMotionTimeMs = state.motionTimeMs + delayMs,
                durationMs = durationMs,
                pathType = FishPathType.FishPathSineWave,
                points = listOf(
                    FishPoint2D(startX, (baseY + rowOffsetY).coerceIn(90.0, 630.0)),
                    FishPoint2D(endX, (endY + rowOffsetY).coerceIn(90.0, 630.0)),
                ),
                params = listOf(amplitude, frequency, phase),
            )
            result.add(fish)
        }
        return result
    }

    private fun generateRandomPath(
        species: FishSpeciesConfig,
    ): Triple<FishPathType, List<FishPoint2D>, List<Double>> {
        val fromLeft = Random.nextBoolean()
        val margin = species.radius + 56.0
        val startX = if (fromLeft) -margin else FishPathMathManager.CANVAS_WIDTH + margin
        val endX = if (fromLeft) FishPathMathManager.CANVAS_WIDTH + margin else -margin
        val startY = Random.nextDouble(115.0, 605.0)
        val endY = Random.nextDouble(115.0, 605.0)

        // Boss 与剑鱼偏向干净大气的曲线或直线冲刺
        if (species.speciesId == 109) {
            return Triple(
                FishPathType.FishPathLinear,
                listOf(FishPoint2D(startX, startY), FishPoint2D(endX, endY)),
                emptyList(),
            )
        }
        if (species.speciesId == 104 || Random.nextDouble() < 0.30) {
            val amplitude = Random.nextDouble(32.0, 68.0)
            val frequency = Random.nextDouble(1.5, 2.8)
            val phase = Random.nextDouble(0.0, 2.0 * PI)
            return Triple(
                FishPathType.FishPathSineWave,
                listOf(FishPoint2D(startX, startY), FishPoint2D(endX, endY)),
                listOf(amplitude, frequency, phase),
            )
        }

        val ctrl1X = if (fromLeft) Random.nextDouble(300.0, 560.0) else Random.nextDouble(720.0, 980.0)
        val ctrl2X = if (fromLeft) Random.nextDouble(720.0, 980.0) else Random.nextDouble(300.0, 560.0)
        val ctrl1Y = Random.nextDouble(95.0, 625.0)
        val ctrl2Y = Random.nextDouble(95.0, 625.0)
        return Triple(
            FishPathType.FishPathCubicBezier,
            listOf(
                FishPoint2D(startX, startY),
                FishPoint2D(ctrl1X, ctrl1Y),
                FishPoint2D(ctrl2X, ctrl2Y),
                FishPoint2D(endX, endY),
            ),
            emptyList(),
        )
    }

    /**
     * 阵型 1：双排波浪鱼阵（上下两列正弦小鱼护航，中间穿插石甲龟鱼与黄金巨鲨）。
     */
    private fun spawnFormationDualSineWave(
        state: FishSceneActorState,
        tierConfig: FishTierConfig,
    ): List<FishEntityState> {
        val result = mutableListOf<FishEntityState>()
        val smallA = FishConfigModule.getSpeciesById(101) ?: FishConfigModule.allSpeciesList.first()
        val smallB = FishConfigModule.getSpeciesById(103) ?: smallA
        val armor = FishConfigModule.getSpeciesById(107) ?: smallA
        val shark = FishConfigModule.getSpeciesById(110) ?: armor

        for (index in 0 until 10) {
            val offsetMs = index * 520L
            result.add(
                buildFishEntity(
                    state = state,
                    species = smallA,
                    tierConfig = tierConfig,
                    spawnMotionTimeMs = state.motionTimeMs + offsetMs,
                    durationMs = 13_000,
                    pathType = FishPathType.FishPathSineWave,
                    points = listOf(FishPoint2D(-60.0, 210.0), FishPoint2D(1340.0, 210.0)),
                    params = listOf(42.0, 2.5, 0.0),
                ),
            )
            result.add(
                buildFishEntity(
                    state = state,
                    species = smallB,
                    tierConfig = tierConfig,
                    spawnMotionTimeMs = state.motionTimeMs + offsetMs,
                    durationMs = 13_000,
                    pathType = FishPathType.FishPathSineWave,
                    points = listOf(FishPoint2D(-60.0, 510.0), FishPoint2D(1340.0, 510.0)),
                    params = listOf(42.0, 2.5, PI),
                ),
            )
        }
        for (index in 0 until 3) {
            val species = if (index == 1) shark else armor
            result.add(
                buildFishEntity(
                    state = state,
                    species = species,
                    tierConfig = tierConfig,
                    spawnMotionTimeMs = state.motionTimeMs + 1400L + index * 2400L,
                    durationMs = 15_500,
                    pathType = FishPathType.FishPathLinear,
                    points = listOf(FishPoint2D(-100.0, 360.0), FishPoint2D(1380.0, 360.0)),
                    params = emptyList(),
                ),
            )
        }
        return result
    }

    /**
     * 阵型 2：螺旋圆环鱼阵（中央深海蓝鲸 Boss 缓慢横穿，外圈多层小鱼与水母沿圆弧环绕巡游）。
     */
    private fun spawnFormationSpiralRing(
        state: FishSceneActorState,
        tierConfig: FishTierConfig,
    ): List<FishEntityState> {
        val result = mutableListOf<FishEntityState>()
        val center = FishPoint2D(640.0, 360.0)
        val clown = FishConfigModule.getSpeciesById(102) ?: FishConfigModule.allSpeciesList.first()
        val angel = FishConfigModule.getSpeciesById(104) ?: clown
        val jelly = FishConfigModule.getSpeciesById(202) ?: angel
        val whale = FishConfigModule.getSpeciesById(112) ?: angel

        for (index in 0 until 12) {
            val startAngle = (2.0 * PI * index) / 12.0
            result.add(
                buildFishEntity(
                    state = state,
                    species = clown,
                    tierConfig = tierConfig,
                    spawnMotionTimeMs = state.motionTimeMs,
                    durationMs = 18_500,
                    pathType = FishPathType.FishPathArc,
                    points = listOf(center),
                    params = listOf(185.0, startAngle, 2.0 * PI),
                ),
            )
        }
        for (index in 0 until 8) {
            val startAngle = (2.0 * PI * index) / 8.0
            val species = if (index % 4 == 0) jelly else angel
            result.add(
                buildFishEntity(
                    state = state,
                    species = species,
                    tierConfig = tierConfig,
                    spawnMotionTimeMs = state.motionTimeMs + 200L,
                    durationMs = 19_000,
                    pathType = FishPathType.FishPathArc,
                    points = listOf(center),
                    params = listOf(275.0, startAngle, -2.0 * PI),
                ),
            )
        }
        result.add(
            buildFishEntity(
                state = state,
                species = whale,
                tierConfig = tierConfig,
                spawnMotionTimeMs = state.motionTimeMs + 600L,
                durationMs = 20_500,
                pathType = FishPathType.FishPathLinear,
                points = listOf(FishPoint2D(-120.0, 360.0), FishPoint2D(1400.0, 360.0)),
                params = emptyList(),
            ),
        )
        return result
    }

    /**
     * 阵型 3：双侧对冲编队（左右两侧交替涌出 V 字形高收益鱼队）。
     */
    private fun spawnFormationDualSideV(
        state: FishSceneActorState,
        tierConfig: FishTierConfig,
    ): List<FishEntityState> {
        val result = mutableListOf<FishEntityState>()
        val blueFish = FishConfigModule.getSpeciesById(103) ?: FishConfigModule.allSpeciesList.first()
        val manta = FishConfigModule.getSpeciesById(108) ?: blueFish
        val octopus = FishConfigModule.getSpeciesById(111) ?: manta
        val eel = FishConfigModule.getSpeciesById(201) ?: blueFish

        val yOffsets = listOf(-140.0, -70.0, 0.0, 70.0, 140.0)
        for ((idx, dy) in yOffsets.withIndex()) {
            val delayMs = kotlin.math.abs(idx - 2) * 420L
            val leftSpecies = if (idx == 2) manta else blueFish
            val rightSpecies = if (idx == 2) eel else blueFish
            result.add(
                buildFishEntity(
                    state = state,
                    species = leftSpecies,
                    tierConfig = tierConfig,
                    spawnMotionTimeMs = state.motionTimeMs + delayMs,
                    durationMs = 13_500,
                    pathType = FishPathType.FishPathLinear,
                    points = listOf(FishPoint2D(-80.0, 260.0 + dy * 0.6), FishPoint2D(1360.0, 260.0 + dy * 0.6)),
                    params = emptyList(),
                ),
            )
            result.add(
                buildFishEntity(
                    state = state,
                    species = rightSpecies,
                    tierConfig = tierConfig,
                    spawnMotionTimeMs = state.motionTimeMs + 900L + delayMs,
                    durationMs = 13_500,
                    pathType = FishPathType.FishPathLinear,
                    points = listOf(FishPoint2D(1360.0, 460.0 + dy * 0.6), FishPoint2D(-80.0, 460.0 + dy * 0.6)),
                    params = emptyList(),
                ),
            )
        }
        result.add(
            buildFishEntity(
                state = state,
                species = octopus,
                tierConfig = tierConfig,
                spawnMotionTimeMs = state.motionTimeMs + 2200L,
                durationMs = 17_500,
                pathType = FishPathType.FishPathCubicBezier,
                points = listOf(
                    FishPoint2D(-100.0, 360.0),
                    FishPoint2D(420.0, 220.0),
                    FishPoint2D(860.0, 500.0),
                    FishPoint2D(1380.0, 360.0),
                ),
                params = emptyList(),
            ),
        )
        // 额外补充少量外围圆弧护航小鱼
        for (i in 0 until 6) {
            val angle = i * (PI / 3.0)
            result.add(
                buildFishEntity(
                    state = state,
                    species = blueFish,
                    tierConfig = tierConfig,
                    spawnMotionTimeMs = state.motionTimeMs + 300L,
                    durationMs = 15_000,
                    pathType = FishPathType.FishPathLinear,
                    points = listOf(
                        FishPoint2D(-80.0, 360.0 + sin(angle) * 180.0),
                        FishPoint2D(1360.0, 360.0 + cos(angle) * 180.0),
                    ),
                    params = emptyList(),
                ),
            )
        }
        return result
    }

    private fun buildFishEntity(
        state: FishSceneActorState,
        species: FishSpeciesConfig,
        tierConfig: FishTierConfig,
        spawnMotionTimeMs: Long,
        durationMs: Int,
        pathType: FishPathType,
        points: List<FishPoint2D>,
        params: List<Double>,
    ): FishEntityState {
        val fishId = state.nextFishId++
        val scaledHp = FishConfigModule.computeScaledHp(species, tierConfig)
        val scaledReward = FishConfigModule.computeScaledReward(species, tierConfig)
        return FishEntityState(
            fishId = fishId,
            speciesId = species.speciesId,
            spawnMotionTimeMs = spawnMotionTimeMs,
            durationMs = durationMs,
            pathType = pathType,
            points = points,
            params = params,
            radius = species.radius.toDouble(),
            maxHp = scaledHp,
            hp = scaledHp,
            rewardBeans = scaledReward,
            rewardMode = species.rewardMode,
            specialType = species.specialType,
            isBoss = species.isBoss,
            broadcastKill = species.broadcastKill,
        )
    }

    private fun broadcastSpawnBatch(
        state: FishSceneActorState,
        fishes: List<FishEntityState>,
        isTide: Boolean,
    ) {
        if (fishes.isEmpty()) {
            return
        }
        val builder = FishSpawnBatchPush.newBuilder()
            .setRoomId(state.roomId)
            .setIsTide(isTide)
        for (fish in fishes) {
            builder.addFishes(fish.toProto())
        }
        fishSceneBroadcastManager.broadcastToRoom(state, builder.build())
    }
}
