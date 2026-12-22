package game.room.modules.fish.manager

import game.common.modules.fish.config.FishConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.common.xls.FishTierConfig
import game.proto.ErrorCode
import game.proto.FishFirePush
import game.proto.FishFireReq
import game.proto.FishFireResp
import game.proto.FishHitBatchPush
import game.proto.FishHitEvent
import game.proto.FishKillPush
import game.proto.FishKillRewardItem
import game.proto.FishSeatChangeReason
import game.proto.FishSeatUpdatePush
import game.proto.FishSpecialEffectPush
import game.proto.FishSpecialEffectType
import game.proto.FishSwitchCannonReq
import game.proto.FishSwitchCannonResp
import game.room.modules.fish.model.FishBulletState
import game.room.modules.fish.model.FishEntityState
import game.room.modules.fish.model.FishPoint2D
import game.room.modules.fish.actor.FishSceneActorState
import game.room.modules.fish.model.FishSeatState
import game.rpc.proto.GameFishRewardBatchAsk
import kotlin.math.cos
import kotlin.math.sin

/*
 功能：捕鱼战斗权威裁决管理器（切炮倍、开炮校验、子弹碰壁反弹、线段-圆碰撞、纯血量扣血、尾刀与 Boss 40%+60% 无损分红及 3 种特技鱼结算）。
 */
object FishCombatManager : IService {
    const val TICK_DT_SEC = 0.05
    const val BULLET_MAX_LIFETIME_MS = 8000L

    private val fishSceneBroadcastManager: FishSceneBroadcastManager
        get() = SingletonFactory.getInst(FishSceneBroadcastManager::class.java)

    /*
     功能：处理在座玩家切换炮台倍率，校验场次允许区间并广播座位更新。
     */
    fun handleSwitchCannon(
        state: FishSceneActorState,
        playerId: Long,
        fishSwitchCannonReq: FishSwitchCannonReq,
    ): FishSwitchCannonResp {
        // 1. 校验玩家在座在线状态及目标炮倍是否在场次允许范围内
        val seatState = state.findSeatByPlayerId(playerId)
        if (seatState == null || !seatState.online) {
            return FishSwitchCannonResp.newBuilder()
                .setCode(ErrorCode.FishNotSeated)
                .build()
        }
        val tierConfig = FishConfigModule.getTierById(state.tierId)
        if (tierConfig == null || !FishConfigModule.isCannonAllowedInTier(tierConfig, fishSwitchCannonReq.cannonLevel)) {
            return FishSwitchCannonResp.newBuilder()
                .setCode(ErrorCode.FishCannonNotAllowed)
                .setCannonLevel(seatState.cannonLevel)
                .build()
        }
        // 2. 更新座位炮倍与活跃时间并向全房广播座位变更
        if (seatState.cannonLevel != fishSwitchCannonReq.cannonLevel) {
            seatState.cannonLevel = fishSwitchCannonReq.cannonLevel
            seatState.lastActivitySceneTimeMs = state.sceneTimeMs
            fishSceneBroadcastManager.broadcastToRoom(
                state,
                FishSeatUpdatePush.newBuilder()
                    .setRoomId(state.roomId)
                    .setSeat(seatState.toProto())
                    .setReason(FishSeatChangeReason.FishSeatCannonChanged)
                    .setPreviousSeat(-1)
                    .setAffectedPlayerId(playerId)
                    .build(),
            )
        }
        return FishSwitchCannonResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setCannonLevel(seatState.cannonLevel)
            .build()
    }

    /*
     功能：处理在座玩家开炮请求，串行校验冷却、同屏上限与托管子弹余额后 O(1) 扣弹生成子弹并广播。
     */
    fun handleFire(
        state: FishSceneActorState,
        playerId: Long,
        fishFireReq: FishFireReq,
    ): FishFireResp {
        // 1. 校验玩家在座在线状态、场次配置与目标炮台档位合法性
        val seatState = state.findSeatByPlayerId(playerId)
        if (seatState == null || !seatState.online) {
            return FishFireResp.newBuilder()
                .setCode(ErrorCode.FishNotSeated)
                .build()
        }
        val tierConfig = FishConfigModule.getTierById(state.tierId)
            ?: return FishFireResp.newBuilder()
                .setCode(ErrorCode.FishTierNotFound)
                .setRemainBullets(seatState.escrowedBullets)
                .build()

        val targetCannonLevel = if (fishFireReq.cannonLevel > 0) {
            fishFireReq.cannonLevel
        } else {
            seatState.cannonLevel
        }
        if (!FishConfigModule.isCannonAllowedInTier(tierConfig, targetCannonLevel)) {
            return FishFireResp.newBuilder()
                .setCode(ErrorCode.FishCannonNotAllowed)
                .setRemainBullets(seatState.escrowedBullets)
                .build()
        }
        val cannonConfig = FishConfigModule.getCannonByLevel(targetCannonLevel)
            ?: return FishFireResp.newBuilder()
                .setCode(ErrorCode.FishCannonNotAllowed)
                .setRemainBullets(seatState.escrowedBullets)
                .build()

        // 2. 校验开炮冷却、单座同屏在飞子弹上限与托管弹夹余额
        if (seatState.lastFireSceneTimeMs > 0L &&
            state.sceneTimeMs - seatState.lastFireSceneTimeMs < cannonConfig.fireCooldownMs.toLong()
        ) {
            return FishFireResp.newBuilder()
                .setCode(ErrorCode.FishFireTooFast)
                .setRemainBullets(seatState.escrowedBullets)
                .build()
        }

        var activeBulletCount = 0
        for (bullet in state.bulletId2FishBulletMap.values) {
            if (bullet.ownerPlayerId == playerId) {
                activeBulletCount++
            }
        }
        if (activeBulletCount >= FishConfigModule.maxActiveBulletsPerSeat) {
            return FishFireResp.newBuilder()
                .setCode(ErrorCode.FishTooManyBullets)
                .setRemainBullets(seatState.escrowedBullets)
                .build()
        }

        val bulletCost = cannonConfig.bulletCost.toLong()
        if (seatState.escrowedBullets < bulletCost) {
            return FishFireResp.newBuilder()
                .setCode(ErrorCode.FishBulletNotEnough)
                .setRemainBullets(seatState.escrowedBullets)
                .build()
        }

        // 3. 扣除托管子弹、更新炮口角度与发射统计，并生成在飞子弹实体
        seatState.cannonLevel = targetCannonLevel
        val clampedAngle = FishPathMathManager.clampSeatAngle(seatState.seat, fishFireReq.angle.toDouble())
        seatState.aimAngle = clampedAngle.toFloat()
        seatState.escrowedBullets -= bulletCost
        seatState.lastFireSceneTimeMs = state.sceneTimeMs
        seatState.lastActivitySceneTimeMs = state.sceneTimeMs
        seatState.pendingBulletsFired += bulletCost
        seatState.sessionBulletsFired += bulletCost

        val barrelTip = FishPathMathManager.computeBarrelTip(seatState.seat, clampedAngle)
        val speed = cannonConfig.bulletSpeed.toDouble()
        val bullet = FishBulletState(
            bulletId = state.nextBulletId++,
            ownerPlayerId = playerId,
            seat = seatState.seat,
            cannonLevel = targetCannonLevel,
            damage = cannonConfig.damage,
            radius = cannonConfig.bulletRadius.toDouble(),
            x = barrelTip.x,
            y = barrelTip.y,
            vx = cos(clampedAngle) * speed,
            vy = sin(clampedAngle) * speed,
            bouncesLeft = FishConfigModule.bulletMaxBounces,
            spawnSceneTimeMs = state.sceneTimeMs,
        )
        state.bulletId2FishBulletMap[bullet.bulletId] = bullet

        // 4. 全房广播开炮事件并返回最新剩余子弹数
        fishSceneBroadcastManager.broadcastToRoom(
            state,
            FishFirePush.newBuilder()
                .setRoomId(state.roomId)
                .setBullet(bullet.toProto())
                .setAimAngle(seatState.aimAngle)
                .setSeatRemainBullets(seatState.escrowedBullets)
                .build(),
        )

        return FishFireResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setBulletId(bullet.bulletId)
            .setRemainBullets(seatState.escrowedBullets)
            .build()
    }

    /*
     功能：单拍（50ms）推进全部在飞子弹、处理碰壁反弹与线段-圆碰撞扣血，并广播命中与击杀事件。
     */
    fun stepBulletsAndCombat(state: FishSceneActorState, tierConfig: FishTierConfig) {
        // 1. 若无在飞子弹则直接跳过；否则预计算本拍全部可命中存活鱼的逻辑坐标
        if (state.bulletId2FishBulletMap.isEmpty()) {
            return
        }

        // 预先缓存本拍全部可命中存活鱼的当前逻辑坐标，避免嵌套重复求值
        val fishId2PositionMap = LinkedHashMap<Long, FishPoint2D>(state.fishId2FishEntityMap.size)
        for ((fishId, fish) in state.fishId2FishEntityMap) {
            val progress = FishPathMathManager.computeProgress(fish, state.motionTimeMs)
            if (progress in 0.0..<1.0) {
                val position = FishPathMathManager.evaluatePathPosition(fish.pathType, fish.points, fish.params, progress)
                if (FishPathMathManager.isInsideHittableBounds(position, fish.radius)) {
                    fishId2PositionMap[fishId] = position
                }
            }
        }

        // 2. 逐颗推进子弹位移与碰壁反弹，执行线段-圆碰撞判定并结算命中伤害
        val hitEvents = mutableListOf<FishHitEvent>()
        val removedBulletIds = mutableListOf<Long>()
        val bulletSnapshotList = state.bulletId2FishBulletMap.values.toList()

        for (bullet in bulletSnapshotList) {
            if (!state.bulletId2FishBulletMap.containsKey(bullet.bulletId)) {
                continue
            }
            val previousX = bullet.x
            val previousY = bullet.y
            val aliveAfterStep = advanceBulletWithBounce(bullet, TICK_DT_SEC, state.sceneTimeMs)
            if (!aliveAfterStep) {
                state.bulletId2FishBulletMap.remove(bullet.bulletId)
                removedBulletIds.add(bullet.bulletId)
                continue
            }

            // 线段-圆最近距离碰撞判定（取距离最短的存活鱼）
            var hitFish: FishEntityState? = null
            var hitFishPosition: FishPoint2D? = null
            var bestDistanceSquared = Double.MAX_VALUE

            for ((fishId, fishPosition) in fishId2PositionMap) {
                val fish = state.fishId2FishEntityMap[fishId] ?: continue
                if (fish.hp <= 0) {
                    continue
                }
                val combinedRadius = fish.radius + bullet.radius
                val distanceSquared = FishPathMathManager.pointToSegmentDistSq(
                    ax = previousX,
                    ay = previousY,
                    bx = bullet.x,
                    by = bullet.y,
                    cx = fishPosition.x,
                    cy = fishPosition.y,
                )
                if (distanceSquared <= combinedRadius * combinedRadius && distanceSquared < bestDistanceSquared) {
                    bestDistanceSquared = distanceSquared
                    hitFish = fish
                    hitFishPosition = fishPosition
                }
            }

            if (hitFish != null && hitFishPosition != null) {
                state.bulletId2FishBulletMap.remove(bullet.bulletId)
                removedBulletIds.add(bullet.bulletId)

                val ownerSeat = state.findSeatByPlayerId(bullet.ownerPlayerId)
                val attackerNickname = ownerSeat?.brief?.nickname
                    ?: state.playerId2SpectatorMap[bullet.ownerPlayerId]?.brief?.nickname
                    ?: "渔夫"
                val attackerGameNodeId = ownerSeat?.gameNodeId
                    ?: state.playerId2SpectatorMap[bullet.ownerPlayerId]?.gameNodeId

                val hitEvent = applyDamageToFish(
                    state = state,
                    tierConfig = tierConfig,
                    fish = hitFish,
                    fishPos = hitFishPosition,
                    bulletId = bullet.bulletId,
                    attackerPlayerId = bullet.ownerPlayerId,
                    attackerSeat = ownerSeat?.seat ?: bullet.seat,
                    attackerNickname = attackerNickname,
                    attackerGameNodeId = attackerGameNodeId,
                    rawDamage = bullet.damage,
                    allowSpecialTrigger = true,
                )
                hitEvents.add(hitEvent)
            }
        }

        // 3. 合并广播本拍的命中事件与销毁子弹清单
        if (hitEvents.isNotEmpty() || removedBulletIds.isNotEmpty()) {
            fishSceneBroadcastManager.broadcastToRoom(
                state,
                FishHitBatchPush.newBuilder()
                    .setRoomId(state.roomId)
                    .addAllHits(hitEvents)
                    .addAllRemovedBulletIds(removedBulletIds)
                    .build(),
            )
        }
    }

    /*
     功能：推进单颗子弹一个时间步长并执行边界镜像反弹，返回该子弹本拍后是否依然存活。
     */
    fun advanceBulletWithBounce(bullet: FishBulletState, deltaSeconds: Double, sceneTimeMs: Long): Boolean {
        // 1. 校验子弹最大存活时长并计算单步位移后的目标坐标
        if (sceneTimeMs - bullet.spawnSceneTimeMs >= BULLET_MAX_LIFETIME_MS) {
            return false
        }
        var nextX = bullet.x + bullet.vx * deltaSeconds
        var nextY = bullet.y + bullet.vy * deltaSeconds

        // 2. 循环处理四边越界镜像反弹与剩余反弹次数扣减
        var guard = 0
        while ((nextX < 0.0 || nextX > FishPathMathManager.CANVAS_WIDTH ||
                nextY < 0.0 || nextY > FishPathMathManager.CANVAS_HEIGHT) && guard < 4
        ) {
            guard++
            if (nextX < 0.0) {
                nextX = -nextX
                bullet.vx = -bullet.vx
                bullet.bouncesLeft--
            } else if (nextX > FishPathMathManager.CANVAS_WIDTH) {
                nextX = 2.0 * FishPathMathManager.CANVAS_WIDTH - nextX
                bullet.vx = -bullet.vx
                bullet.bouncesLeft--
            }
            if (nextY < 0.0) {
                nextY = -nextY
                bullet.vy = -bullet.vy
                bullet.bouncesLeft--
            } else if (nextY > FishPathMathManager.CANVAS_HEIGHT) {
                nextY = 2.0 * FishPathMathManager.CANVAS_HEIGHT - nextY
                bullet.vy = -bullet.vy
                bullet.bouncesLeft--
            }
            if (bullet.bouncesLeft < 0) {
                return false
            }
        }

        // 3. 钳制落点坐标回画布内并标记子弹继续存活
        bullet.x = nextX.coerceIn(0.0, FishPathMathManager.CANVAS_WIDTH)
        bullet.y = nextY.coerceIn(0.0, FishPathMathManager.CANVAS_HEIGHT)
        return true
    }

    /*
     功能：按鱼种分润模式计算精确整数豆子分配方案（普通鱼尾刀独得；大型/Boss 鱼尾刀 40% + 伤害占比 60%，余数归尾刀严格守恒）。
     */
    fun computeRewardDistribution(
        totalRewardBeans: Long,
        rewardMode: Int,
        killerPlayerId: Long,
        playerId2DamageMap: Map<Long, Int>,
    ): Map<Long, Long> {
        // 1. 校验奖励总额与分润模式，非 Boss 分润或无有效伤害时由尾刀玩家独得
        if (totalRewardBeans <= 0L) {
            return emptyMap()
        }
        if (rewardMode != FishConfigModule.REWARD_MODE_SPLIT_BOSS || playerId2DamageMap.isEmpty()) {
            return linkedMapOf(killerPlayerId to totalRewardBeans)
        }

        val totalDamage = playerId2DamageMap.values.sumOf { it.coerceAtLeast(0).toLong() }
        if (totalDamage <= 0L) {
            return linkedMapOf(killerPlayerId to totalRewardBeans)
        }

        // 2. 拆分 40% 尾刀奖与 60% 伤害池，按伤害占比向下取整分配伤害池
        val killBonus = (totalRewardBeans * 40L) / 100L
        val damagePool = totalRewardBeans - killBonus
        val playerId2RewardMap = LinkedHashMap<Long, Long>()
        var distributedPool = 0L

        for ((playerId, damage) in playerId2DamageMap) {
            if (damage <= 0) {
                continue
            }
            val share = (damagePool * damage.toLong()) / totalDamage
            if (share > 0L) {
                playerId2RewardMap[playerId] = (playerId2RewardMap[playerId] ?: 0L) + share
                distributedPool += share
            }
        }

        // 3. 将尾刀奖与整除余数全部归入击杀者，确保总豆子严格守恒
        val remainder = damagePool - distributedPool
        val killerExtra = killBonus + remainder
        playerId2RewardMap[killerPlayerId] = (playerId2RewardMap[killerPlayerId] ?: 0L) + killerExtra
        return playerId2RewardMap
    }

    /*
     功能：对指定存活鱼施加伤害并记录伤害贡献；若血量归零则原子结算分润、广播击杀并触发特技鱼技能。
     */
    fun applyDamageToFish(
        state: FishSceneActorState,
        tierConfig: FishTierConfig,
        fish: FishEntityState,
        fishPos: FishPoint2D,
        bulletId: Long,
        attackerPlayerId: Long,
        attackerSeat: Int,
        attackerNickname: String,
        attackerGameNodeId: NodeId?,
        rawDamage: Int,
        allowSpecialTrigger: Boolean,
    ): FishHitEvent {
        // 1. 计算实扣伤害、扣减鱼血量并累计攻击者伤害贡献与路由快照
        val actualDamage = minOf(fish.hp, rawDamage.coerceAtLeast(0))
        fish.hp -= actualDamage
        if (actualDamage > 0) {
            fish.playerId2DamageMap[attackerPlayerId] = (fish.playerId2DamageMap[attackerPlayerId] ?: 0) + actualDamage
            fish.playerId2NicknameMap[attackerPlayerId] = attackerNickname
            if (attackerGameNodeId != null) {
                fish.playerId2GameNodeIdMap[attackerPlayerId] = attackerGameNodeId
            }
        }

        // 2. 构建本次受击事件并检查是否击杀，血量归零时移出场外并触发击杀结算
        val hitEvent = FishHitEvent.newBuilder()
            .setFishId(fish.fishId)
            .setBulletId(bulletId)
            .setAttackerPlayerId(attackerPlayerId)
            .setDamage(actualDamage)
            .setRemainHp(fish.hp)
            .setHitX(fishPos.x.toFloat())
            .setHitY(fishPos.y.toFloat())
            .build()

        if (fish.hp <= 0) {
            state.fishId2FishEntityMap.remove(fish.fishId)
            resolveFishKilled(
                state = state,
                tierConfig = tierConfig,
                fish = fish,
                fishPos = fishPos,
                killerPlayerId = attackerPlayerId,
                killerSeat = attackerSeat,
                killerNickname = attackerNickname,
                killerGameNodeId = attackerGameNodeId,
                allowSpecialTrigger = allowSpecialTrigger,
            )
        }
        return hitEvent
    }

    /*
     功能：结算被击杀鱼的豆子分润、累计在座待回写收益、Boss 立即触发入账并执行特技鱼效果。
     */
    private fun resolveFishKilled(
        state: FishSceneActorState,
        tierConfig: FishTierConfig,
        fish: FishEntityState,
        fishPos: FishPoint2D,
        killerPlayerId: Long,
        killerSeat: Int,
        killerNickname: String,
        killerGameNodeId: NodeId?,
        allowSpecialTrigger: Boolean,
    ) {
        // 1. 计算本次击杀的豆子分润方案并初始化全房击杀广播体
        val rewardMap = computeRewardDistribution(
            totalRewardBeans = fish.rewardBeans,
            rewardMode = fish.rewardMode,
            killerPlayerId = killerPlayerId,
            playerId2DamageMap = fish.playerId2DamageMap,
        )

        val killPushBuilder = FishKillPush.newBuilder()
            .setRoomId(state.roomId)
            .setFishId(fish.fishId)
            .setSpeciesId(fish.speciesId)
            .setX(fishPos.x.toFloat())
            .setY(fishPos.y.toFloat())
            .setKillerPlayerId(killerPlayerId)
            .setKillerSeat(killerSeat)
            .setKillerNickname(killerNickname)
            .setTotalRewardBeans(fish.rewardBeans)
            .setBroadcastKill(fish.broadcastKill)

        // 2. 逐位记账收益（在座记入待上报缓冲，离座/退房直接发 Game 入账）并拼装分红明细
        val nowLogicalMs = GameClock.nowMillis()
        for ((beneficiaryPlayerId, beansGained) in rewardMap) {
            val isKiller = beneficiaryPlayerId == killerPlayerId
            val beneficiarySeat = state.findSeatByPlayerId(beneficiaryPlayerId)
            val beneficiaryNickname = beneficiarySeat?.brief?.nickname
                ?: fish.playerId2NicknameMap[beneficiaryPlayerId]
                ?: if (isKiller) killerNickname else "渔夫"

            killPushBuilder.addRewards(
                FishKillRewardItem.newBuilder()
                    .setPlayerId(beneficiaryPlayerId)
                    .setSeat(beneficiarySeat?.seat ?: -1)
                    .setNickname(beneficiaryNickname)
                    .setBeansGained(beansGained)
                    .setIsKiller(isKiller)
                    .build(),
            )

            if (beneficiarySeat != null) {
                beneficiarySeat.pendingBeans += beansGained
                beneficiarySeat.sessionBeansEarned += beansGained
                if (beansGained > beneficiarySeat.pendingMaxSingleReward) {
                    beneficiarySeat.pendingMaxSingleReward = beansGained
                }
                if (isKiller) {
                    beneficiarySeat.pendingCaught += 1
                    beneficiarySeat.sessionFishCaught += 1
                    if (fish.isBoss) {
                        beneficiarySeat.pendingBossCaught += 1
                        beneficiarySeat.sessionBossCaught += 1
                    }
                }
            } else {
                // 伤害分红玩家在击杀瞬间已离座或退房时，直接发批量入账通知其所在 Game，绝不吞豆
                val fallbackGameNode = state.playerId2SpectatorMap[beneficiaryPlayerId]?.gameNodeId
                    ?: fish.playerId2GameNodeIdMap[beneficiaryPlayerId]
                    ?: if (isKiller) killerGameNodeId else null
                if (fallbackGameNode != null && beansGained > 0L) {
                    Cluster.postGame(fallbackGameNode) { stub ->
                        stub.notifyFishRewardBatch(
                            GameFishRewardBatchAsk.newBuilder()
                                .setPlayerId(beneficiaryPlayerId)
                                .setRoomId(state.roomId)
                                .setBeansEarned(beansGained)
                                .setCaughtCount(if (isKiller) 1 else 0)
                                .setBossCaughtCount(if (isKiller && fish.isBoss) 1 else 0)
                                .setBulletsFired(0L)
                                .setMaxSingleReward(beansGained)
                                .setHappenedAtMillis(nowLogicalMs)
                                .build(),
                        )
                    }
                }
            }
        }

        // 3. 广播击杀结果、Boss 立即冲刷收益并按需触发特技鱼技能
        fishSceneBroadcastManager.broadcastToRoom(state, killPushBuilder.build())

        // 击杀 Boss 时立即回写全桌待入账收益，提升大厅豆子与豆子榜实时响应感
        if (fish.isBoss) {
            flushAllPendingRewards(state)
        }

        if (allowSpecialTrigger && fish.specialType != FishConfigModule.SPECIAL_NONE) {
            triggerSpecialFish(
                state = state,
                tierConfig = tierConfig,
                sourceFish = fish,
                originPos = fishPos,
                triggerPlayerId = killerPlayerId,
                triggerSeat = killerSeat,
                triggerNickname = killerNickname,
                triggerGameNodeId = killerGameNodeId,
            )
        }
    }

    /*
     功能：在同一 Tick 内原子执行三种特殊机制鱼技能（闪电电鳗连锁电击 / 冰冻水母 5 秒定身 / 爆裂河豚范围爆破）。
     */
    fun triggerSpecialFish(
        state: FishSceneActorState,
        tierConfig: FishTierConfig,
        sourceFish: FishEntityState,
        originPos: FishPoint2D,
        triggerPlayerId: Long,
        triggerSeat: Int,
        triggerNickname: String,
        triggerGameNodeId: NodeId?,
    ) {
        // 1. 读取特技鱼种配置并按特技类型分发结算逻辑
        val speciesConfig = FishConfigModule.getSpeciesById(sourceFish.speciesId) ?: return
        when (sourceFish.specialType) {
            FishConfigModule.SPECIAL_LIGHTNING -> {
                // 2. 闪电电鳗：筛选范围内普通鱼按血量升序取上限目标，施加连锁电击伤害并广播特效
                val radius = speciesConfig.specialRadius.toDouble().coerceAtLeast(100.0)
                val radiusSquared = radius * radius
                val maxTargets = speciesConfig.specialMaxTargets.coerceAtLeast(1)
                val damage = FishConfigModule.computeScaledSpecialDamage(speciesConfig, tierConfig)

                val candidates = mutableListOf<Pair<FishEntityState, FishPoint2D>>()
                for (target in state.fishId2FishEntityMap.values) {
                    if (target.hp <= 0 || target.isBoss || target.specialType != FishConfigModule.SPECIAL_NONE) {
                        continue
                    }
                    val progress = FishPathMathManager.computeProgress(target, state.motionTimeMs)
                    if (progress !in 0.0..<1.0) {
                        continue
                    }
                    val targetPosition = FishPathMathManager.evaluatePathPosition(target.pathType, target.points, target.params, progress)
                    val dx = targetPosition.x - originPos.x
                    val dy = targetPosition.y - originPos.y
                    if (dx * dx + dy * dy <= radiusSquared) {
                        candidates.add(target to targetPosition)
                    }
                }
                val selected = candidates.sortedBy { it.first.hp }.take(maxTargets)
                val targetFishIds = mutableListOf<Long>()
                val damageEvents = mutableListOf<FishHitEvent>()
                for ((targetFish, targetPosition) in selected) {
                    if (!state.fishId2FishEntityMap.containsKey(targetFish.fishId)) {
                        continue
                    }
                    targetFishIds.add(targetFish.fishId)
                    val hitEvent = applyDamageToFish(
                        state = state,
                        tierConfig = tierConfig,
                        fish = targetFish,
                        fishPos = targetPosition,
                        bulletId = 0L,
                        attackerPlayerId = triggerPlayerId,
                        attackerSeat = triggerSeat,
                        attackerNickname = triggerNickname,
                        attackerGameNodeId = triggerGameNodeId,
                        rawDamage = damage,
                        allowSpecialTrigger = false,
                    )
                    damageEvents.add(hitEvent)
                }

                fishSceneBroadcastManager.broadcastToRoom(
                    state,
                    FishSpecialEffectPush.newBuilder()
                        .setRoomId(state.roomId)
                        .setEffectType(FishSpecialEffectType.FishSpecialLightning)
                        .setTriggerPlayerId(triggerPlayerId)
                        .setTriggerSeat(triggerSeat)
                        .setSourceFishId(sourceFish.fishId)
                        .setOriginX(originPos.x.toFloat())
                        .setOriginY(originPos.y.toFloat())
                        .setRadius(radius.toFloat())
                        .addAllTargetFishIds(targetFishIds)
                        .addAllDamageEvents(damageEvents)
                        .build(),
                )
            }
            FishConfigModule.SPECIAL_FREEZE -> {
                // 2. 冰冻水母：更新房间冰冻截止场景时间并向全房广播定身特效
                val freezeUntil = state.sceneTimeMs + FishConfigModule.freezeDurationMs.toLong()
                state.freezeUntilSceneTimeMs = freezeUntil
                fishSceneBroadcastManager.broadcastToRoom(
                    state,
                    FishSpecialEffectPush.newBuilder()
                        .setRoomId(state.roomId)
                        .setEffectType(FishSpecialEffectType.FishSpecialFreeze)
                        .setTriggerPlayerId(triggerPlayerId)
                        .setTriggerSeat(triggerSeat)
                        .setSourceFishId(sourceFish.fishId)
                        .setOriginX(originPos.x.toFloat())
                        .setOriginY(originPos.y.toFloat())
                        .setFreezeUntilSceneTimeMs(freezeUntil)
                        .build(),
                )
            }
            FishConfigModule.SPECIAL_BOMB -> {
                // 2. 爆裂河豚：筛选爆炸半径内全部存活鱼，批量施加范围伤害并广播爆破特效
                val radius = speciesConfig.specialRadius.toDouble().coerceAtLeast(100.0)
                val radiusSquared = radius * radius
                val damage = FishConfigModule.computeScaledSpecialDamage(speciesConfig, tierConfig)

                val targets = mutableListOf<Pair<FishEntityState, FishPoint2D>>()
                for (target in state.fishId2FishEntityMap.values) {
                    if (target.hp <= 0) {
                        continue
                    }
                    val progress = FishPathMathManager.computeProgress(target, state.motionTimeMs)
                    if (progress !in 0.0..<1.0) {
                        continue
                    }
                    val targetPosition = FishPathMathManager.evaluatePathPosition(target.pathType, target.points, target.params, progress)
                    val dx = targetPosition.x - originPos.x
                    val dy = targetPosition.y - originPos.y
                    if (dx * dx + dy * dy <= radiusSquared) {
                        targets.add(target to targetPosition)
                    }
                }

                val targetFishIds = mutableListOf<Long>()
                val damageEvents = mutableListOf<FishHitEvent>()
                for ((targetFish, targetPosition) in targets) {
                    if (!state.fishId2FishEntityMap.containsKey(targetFish.fishId)) {
                        continue
                    }
                    targetFishIds.add(targetFish.fishId)
                    val hitEvent = applyDamageToFish(
                        state = state,
                        tierConfig = tierConfig,
                        fish = targetFish,
                        fishPos = targetPosition,
                        bulletId = 0L,
                        attackerPlayerId = triggerPlayerId,
                        attackerSeat = triggerSeat,
                        attackerNickname = triggerNickname,
                        attackerGameNodeId = triggerGameNodeId,
                        rawDamage = damage,
                        allowSpecialTrigger = false,
                    )
                    damageEvents.add(hitEvent)
                }

                fishSceneBroadcastManager.broadcastToRoom(
                    state,
                    FishSpecialEffectPush.newBuilder()
                        .setRoomId(state.roomId)
                        .setEffectType(FishSpecialEffectType.FishSpecialBomb)
                        .setTriggerPlayerId(triggerPlayerId)
                        .setTriggerSeat(triggerSeat)
                        .setSourceFishId(sourceFish.fishId)
                        .setOriginX(originPos.x.toFloat())
                        .setOriginY(originPos.y.toFloat())
                        .setRadius(radius.toFloat())
                        .addAllTargetFishIds(targetFishIds)
                        .addAllDamageEvents(damageEvents)
                        .build(),
                )
            }
        }
    }

    /*
     功能：将所有在座玩家缓冲的待回写豆子、捕鱼数与 Boss 击杀数批量异步上报至对应 Game 节点。
     */
    fun flushAllPendingRewards(state: FishSceneActorState) {
        val nowLogicalMs = GameClock.nowMillis()
        for (seatState in state.seatIndex2SeatStateArray) {
            if (seatState != null && seatState.hasPendingRewardFlush()) {
                flushSeatPendingRewards(state, seatState, nowLogicalMs)
            }
        }
    }

    /*
     功能：批量回写单个座位的待上报收益与战绩，并清零缓冲计数器。
     */
    private fun flushSeatPendingRewards(
        state: FishSceneActorState,
        seatState: FishSeatState,
        nowLogicalMs: Long,
    ) {
        // 1. 组装批量收益上报请求并同步刷新座位缓存豆子数、清零待回写计数器
        val gameFishRewardBatchAsk = GameFishRewardBatchAsk.newBuilder()
            .setPlayerId(seatState.playerId)
            .setRoomId(state.roomId)
            .setBeansEarned(seatState.pendingBeans)
            .setCaughtCount(seatState.pendingCaught)
            .setBossCaughtCount(seatState.pendingBossCaught)
            .setBulletsFired(seatState.pendingBulletsFired)
            .setMaxSingleReward(seatState.pendingMaxSingleReward)
            .setHappenedAtMillis(nowLogicalMs)
            .build()

        seatState.brief = seatState.brief.toBuilder()
            .setBeans(seatState.brief.beans + seatState.pendingBeans)
            .build()
        seatState.pendingBeans = 0L
        seatState.pendingCaught = 0
        seatState.pendingBossCaught = 0
        seatState.pendingBulletsFired = 0L
        seatState.pendingMaxSingleReward = 0L

        // 2. 异步投递至玩家所在 Game 节点完成入账
        Cluster.postGame(seatState.gameNodeId) { stub ->
            stub.notifyFishRewardBatch(gameFishRewardBatchAsk)
        }
    }
}
