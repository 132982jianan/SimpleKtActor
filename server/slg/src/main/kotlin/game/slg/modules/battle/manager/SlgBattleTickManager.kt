package game.slg.modules.battle.manager

import com.google.protobuf.ByteString
import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.ESlgSkillTrigger
import game.proto.SlgActiveBuffView
import game.proto.SlgBattleEventFrame
import game.proto.SlgBattleFramePush
import game.proto.SlgBattleUnitFrame
import game.rpc.proto.GameSlgBattleSettleAsk
import game.rpc.proto.SlgBattleCommandAsk
import game.rpc.proto.SlgBattleJoinAsk
import game.rpc.proto.SlgBattleShutdownAsk
import game.rpc.proto.SlgBattleTickAsk
import game.rpc.proto.SlgRegionBattleUpdateAsk
import game.slg.modules.battle.actor.SlgBattleActor
import game.slg.modules.battle.actor.SlgBattleActorId
import game.slg.modules.battle.actor.SlgBattleActorState
import game.slg.modules.battle.model.SlgBattleUnit
import game.slg.modules.region.actor.SlgRegionActorId
import game.slg.modules.region.model.SlgBattleSettleSummary
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 功能：SLG 实时战斗主循环管理器（双频 500ms 空间追击/拉扯/脱战 + 1000ms 四阶段战斗结算/技能/Buff/反击/战损与停服安全休战）。
 */
class SlgBattleTickManager : IService {
    private val logger = KotlinLogging.logger {}
    private val tickScope = CoroutineScope(SupervisorJob() + Dispatcher.Actor)
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    // 活跃战斗 ID 索引（供监控统计与停服广播）
    private val activeBattleId2MapIdMap = ConcurrentHashMap<Long, Int>()
    private val pendingBattleId2StateMap = ConcurrentHashMap<SlgBattleActorId, SlgBattleActorState>()

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val buffLifecycleManager: SlgBuffLifecycleManager
        get() = SingletonFactory.getInst(SlgBuffLifecycleManager::class.java)

    private val effectExecutorManager: SlgEffectExecutorManager
        get() = SingletonFactory.getInst(SlgEffectExecutorManager::class.java)

    private val skillPipelineManager: SlgSkillPipelineManager
        get() = SingletonFactory.getInst(SlgSkillPipelineManager::class.java)

    private val battleReportManager: SlgBattleReportManager
        get() = SingletonFactory.getInst(SlgBattleReportManager::class.java)

    /*
     功能：返回当前活跃进行中的大地图实时战斗场次。
     */
    fun getActiveBattleCount(): Int {
        return activeBattleId2MapIdMap.size
    }

    /*
     功能：启动一场新的大地图持续实时战斗，立即触发第 0 拍开场技能并调度 500ms 双频节拍。
     */
    suspend fun startBattle(
        battleId: Long,
        mapId: Int,
        regionX: Int,
        regionY: Int,
        battleKind: Int,
        targetObjId: Long,
        centerX: Int,
        centerY: Int,
        initialUnits: List<SlgBattleUnit>,
    ) {
        // 1. 构建战斗 Actor 初始状态并登记所有初始参战单位
        val actorId = SlgBattleActorId(battleId)
        val unitMap = LinkedHashMap<Long, SlgBattleUnit>(initialUnits.size)
        for (unit in initialUnits) {
            unitMap[unit.entityId] = unit
        }
        val state = SlgBattleActorState(
            battleId = battleId,
            mapId = mapId,
            regionX = regionX,
            regionY = regionY,
            battleKind = battleKind,
            targetObjId = targetObjId,
            centerX = centerX,
            centerY = centerY,
            unitId2UnitMap = unitMap,
        )
        // 2. 第 0 拍为各单位锁定初始目标并触发开场被动/光环技能
        // 第 0 拍触发全部 on_battle_start 开场被动/光环技能
        val initEvents = ArrayList<SlgBattleEventFrame>()
        val random = Random.Default
        for (unit in state.unitId2UnitMap.values) {
            acquireTargetIfNeeded(state, unit)
            val target = state.unitId2UnitMap[unit.lockTargetId]
            skillPipelineManager.triggerSkills(
                state = state,
                caster = unit,
                triggerTiming = ESlgSkillTrigger.on_battle_start,
                primaryTarget = target,
                events = initEvents,
                random = random,
            )
        }
        // 3. 暂存初始状态、投递第 0 拍节拍驱动消息并登记活跃战斗索引
        pendingBattleId2StateMap[actorId] = state
        actorManagerService.postProto(
            actorId,
            SlgBattleTickAsk.newBuilder()
                .setBattleId(battleId)
                .setTickSeq(0L)
                .build(),
        )
        activeBattleId2MapIdMap[battleId] = mapId
    }

    /*
     功能：处理中途动态增援/多队围殴加入本场战斗。
     */
    fun handleJoin(slgBattleActor: SlgBattleActor, slgBattleJoinAsk: SlgBattleJoinAsk) {
        // 1. 校验战斗未结束并反序列化入战单位数据
        val state = slgBattleActor.state
        if (state.finished) {
            return
        }
        val unit = runCatching { json.decodeFromString(SlgBattleUnit.serializer(), slgBattleJoinAsk.unitJson) }.getOrNull() ?: return
        // 2. 写入战场单位表、锁定敌方目标并触发入战开场技能
        state.unitId2UnitMap[unit.entityId] = unit
        acquireTargetIfNeeded(state, unit)
        val target = state.unitId2UnitMap[unit.lockTargetId]
        val events = ArrayList<SlgBattleEventFrame>()
        skillPipelineManager.triggerSkills(
            state = state,
            caster = unit,
            triggerTiming = ESlgSkillTrigger.on_battle_start,
            primaryTarget = target,
            events = events,
            random = Random.Default,
        )
        // 3. 追加动态增援战报日志
        if (state.battleLogs.size < 40) {
            state.battleLogs.add("第${state.round}拍 ${unit.ownerName} 动态加入战斗（阵营${unit.side}）")
        }
    }

    /*
     功能：处理玩家战中实时操控指令（切换集火目标、走位拉扯风筝或主动撤离脱战）。
     */
    fun handleCommand(slgBattleActor: SlgBattleActor, slgBattleCommandAsk: SlgBattleCommandAsk) {
        // 1. 校验战斗状态及被操控单位存活
        val state = slgBattleActor.state
        if (state.finished) {
            return
        }
        val unit = state.unitId2UnitMap[slgBattleCommandAsk.unitEntityId] ?: return
        if (!unit.isAlive) {
            return
        }
        // 2. 按指令类型分发处理：1=切换集火目标，2=拉扯走位，3=主动撤军脱战
        when (slgBattleCommandAsk.commandType) {
            1 -> {
                val target = state.unitId2UnitMap[slgBattleCommandAsk.targetEntityId]
                if (target != null && target.isAlive && target.side != unit.side) {
                    unit.lockTargetId = target.entityId
                    unit.retreatRequested = false
                }
            }
            2 -> {
                unit.moveTargetX100 = slgBattleCommandAsk.moveX100
                unit.moveTargetY100 = slgBattleCommandAsk.moveY100
                unit.retreatRequested = false
            }
            3 -> {
                unit.retreatRequested = true
                unit.moveTargetX100 = unit.originX100
                unit.moveTargetY100 = unit.originY100
            }
        }
    }

    /*
     功能：处理 500ms 双频战斗节拍（奇数拍执行空间追击/拉扯/脱战，偶数拍额外执行 1Hz 技能/Buff/普攻/反击与帧广播）。
     */
    suspend fun handleTick(slgBattleActor: SlgBattleActor, slgBattleTickAsk: SlgBattleTickAsk) {
        // 1. 首次收到节拍时挂载预构建状态，并校验战斗未结束及节拍序号防重入
        if (!slgBattleActor.hasState()) {
            val initState = pendingBattleId2StateMap.remove(slgBattleActor.actorId) ?: return
            slgBattleActor.state = initState
        }
        val state = slgBattleActor.state
        if (state.finished || slgBattleTickAsk.tickSeq != state.subTickCount) {
            return
        }
        state.tickJob = null
        val random = Random.Default
        val events = ArrayList<SlgBattleEventFrame>()

        // 2. 执行 500ms 空间追击、拉扯走位与脱战步进
        // 500ms 空间追击、拉扯走位、撤退追击伤害与野怪脱战检测
        executeSpatialStep(state, events, random)

        // 3. 逢偶数子拍（1Hz）执行完整战斗结算、胜负判定并广播战斗帧
        // 每 2 个 500ms 子拍（1Hz）执行完整四阶段战斗结算并广播战拍帧
        val isCombatRound = (state.subTickCount % 2L == 1L)
        if (isCombatRound) {
            executeCombatRound(state, events, random)
            val finishedNow = checkBattleFinished(state)
            if (finishedNow) {
                finalizeBattle(slgBattleActor, events, shutdownCeasefire = false)
                return
            }
            pushBattleFrameToRegion(state, events, finished = false, settleSummary = null)
        }

        // 4. 递增子拍计数并调度下一拍 500ms 定时任务
        state.subTickCount += 1L
        scheduleNextTick(slgBattleActor.actorId, state)
    }

    /*
     功能：执行单个 500ms 空间步进（近战追击、远程走位风筝、野怪脱战回满血、撤军承受追击伤害后脱离）。
     */
    fun executeSpatialStep(
        state: SlgBattleActorState,
        events: MutableList<SlgBattleEventFrame>,
        random: Random,
    ) {
        for (unit in state.unitId2UnitMap.values) {
            // 1. 过滤阵亡或眩晕单位并计算本 500ms 步进最大位移距离
            if (!unit.isAlive) {
                continue
            }
            if (buffLifecycleManager.isStunned(unit)) {
                continue
            }
            val effectiveAttr = buffLifecycleManager.computeEffectiveAttr(unit)
            val stepDistanceX100 = ((unit.moveSpeedX10 * 5) * (10000 + effectiveAttr.marchSpeedPct) / 10000.0)
                .roundToInt()
                .coerceAtLeast(30)

            // 2. 处理主动撤离脱战：结算敌方追击伤害后标记脱离战场
            // 1) 主动撤离脱战：向出发方向退却，脱离前承受敌方追击伤害
            if (unit.retreatRequested) {
                val attackers = state.unitId2UnitMap.values.filter {
                    it.isAlive && it.side != unit.side && it.lockTargetId == unit.entityId
                }
                for (chaser in attackers) {
                    val distance = distanceX100(chaser, unit)
                    if (distance <= chaser.attackRangeX100 + 250) {
                        val (damage, isCrit) = effectExecutorManager.applyDamage(
                            state = state,
                            attacker = chaser,
                            defender = unit,
                            factorX100 = 60,
                            isTrueDamage = false,
                            multiTargetIndex = 0,
                            random = random,
                        )
                        events.add(
                            SlgBattleEventFrame.newBuilder()
                                .setEventType(1)
                                .setSourceId(chaser.entityId)
                                .setTargetId(unit.entityId)
                                .setValue(damage)
                                .setCrit(isCrit)
                                .setLabel("追击")
                                .build(),
                        )
                    }
                }
                moveTowards(unit, unit.originX100, unit.originY100, stepDistanceX100)
                unit.detached = true
                events.add(
                    SlgBattleEventFrame.newBuilder()
                        .setEventType(8)
                        .setSourceId(unit.entityId)
                        .setTargetId(unit.entityId)
                        .setLabel("撤军脱战")
                        .build(),
                )
                continue
            }

            // 3. 优先执行玩家手动风筝/拉扯走位指令
            // 2) 玩家手动拉扯/风筝走位点
            val moveTargetX = unit.moveTargetX100
            val moveTargetY = unit.moveTargetY100
            if (moveTargetX != null && moveTargetY != null) {
                val arrived = moveTowards(unit, moveTargetX, moveTargetY, stepDistanceX100)
                if (arrived) {
                    unit.moveTargetX100 = null
                    unit.moveTargetY100 = null
                }
                continue
            }

            // 4. 自动锁定最近敌军并推进至攻击射程外缘
            // 3) 锁定最近敌军并自动追击至攻击射程外缘（绝不步入目标半径重合）
            val target = acquireTargetIfNeeded(state, unit) ?: continue
            val distance = distanceX100(unit, target)
            val stopRadiusX100 = unit.attackRangeX100.coerceAtLeast(170).toDouble()
            if (distance > stopRadiusX100 + 15.0) {
                val moveDistance = minOf(stepDistanceX100.toDouble(), (distance - stopRadiusX100).coerceAtLeast(1.0)).roundToInt()
                if (moveDistance > 0) {
                    moveTowards(unit, target.x100, target.y100, moveDistance)
                }
            }

            // 5. 校验野外怪物脱战半径，越界后立即脱战归位并回满兵力
            // 4) 野怪脱战半径检测（超过 leashRadiusX100 时立刻脱战重置血量）
            if (!unit.isPlayerTroop && state.battleKind == 1) {
                val distanceFromOrigin = hypot(
                    (unit.x100 - unit.originX100).toDouble(),
                    (unit.y100 - unit.originY100).toDouble(),
                )
                if (distanceFromOrigin > unit.leashRadiusX100) {
                    unit.x100 = unit.originX100
                    unit.y100 = unit.originY100
                    val primaryUnitId = unit.unitId2CountMap.keys.firstOrNull() ?: 11
                    unit.unitId2CountMap[primaryUnitId] = unit.initTroops
                    unit.detached = true
                    events.add(
                        SlgBattleEventFrame.newBuilder()
                            .setEventType(8)
                            .setSourceId(unit.entityId)
                            .setTargetId(unit.entityId)
                            .setLabel("脱战回血")
                            .build(),
                    )
                }
            }
        }
    }

    /*
     功能：执行单个 1Hz 完整四阶段战斗结算（阶段一 DOT/HOT/Buff 过期，阶段二 周期/低血/满怒技能，阶段三 普攻与近战反击，阶段四 胜负检查）。
     */
    fun executeCombatRound(
        state: SlgBattleActorState,
        events: MutableList<SlgBattleEventFrame>,
        random: Random,
    ) {
        // 1. 递增战斗回合数并快照当前存活单位列表
        state.round += 1
        val aliveUnits = state.unitId2UnitMap.values.filter { it.isAlive }

        // 2. 阶段一：结算各存活单位的 DOT/HOT、Buff 过期与技能冷却递减
        // 阶段一：DOT 伤害、HOT 治疗、Buff 倒计时与技能冷却递减
        for (unit in aliveUnits) {
            if (!unit.isAlive) {
                continue
            }
            val (lightPct, heavyPct, _) = effectExecutorManager.casualtyRatiosFor(state.battleKind, unit.side == 2)
            buffLifecycleManager.processDotHotAndExpire(state, unit, lightPct, heavyPct, events)
            skillPipelineManager.tickCooldowns(unit)
        }

        // 3. 阶段二：触发周期技能、低血触发技及满怒主动大招
        // 阶段二：触发周期技能、低血技能与怒气满 1000 主动大招
        for (unit in aliveUnits) {
            if (!unit.isAlive) {
                continue
            }
            val target = acquireTargetIfNeeded(state, unit)
            skillPipelineManager.triggerSkills(
                state = state,
                caster = unit,
                triggerTiming = ESlgSkillTrigger.on_round_tick,
                primaryTarget = target,
                events = events,
                random = random,
            )
            skillPipelineManager.triggerSkills(
                state = state,
                caster = unit,
                triggerTiming = ESlgSkillTrigger.on_hp_below,
                primaryTarget = target,
                events = events,
                random = random,
            )
            if (unit.rage >= 1000 && !buffLifecycleManager.isSilenced(unit) && target != null) {
                val distance = distanceX100(unit, target)
                if (distance <= maxOf(unit.attackRangeX100, 350)) {
                    val casted = skillPipelineManager.triggerSkills(
                        state = state,
                        caster = unit,
                        triggerTiming = ESlgSkillTrigger.on_rage_full,
                        primaryTarget = target,
                        events = events,
                        random = random,
                    )
                    if (casted) {
                        unit.rage = 0
                    }
                }
            }
        }

        // 4. 阶段三：执行普通攻击、怒气增长、普攻/受击被动与射程内反击
        // 阶段三：普通攻击、命中触发被动、近战反击（远程风筝免受近战反击）与怒气积累
        for (unit in aliveUnits) {
            if (!unit.isAlive) {
                continue
            }
            if (buffLifecycleManager.isDisarmed(unit)) {
                continue
            }
            val target = acquireTargetIfNeeded(state, unit) ?: continue
            val distance = distanceX100(unit, target)
            if (distance > unit.attackRangeX100 + 110) {
                continue
            }
            val (damage, isCrit) = effectExecutorManager.applyDamage(
                state = state,
                attacker = unit,
                defender = target,
                factorX100 = 100,
                isTrueDamage = false,
                multiTargetIndex = 0,
                random = random,
            )
            val isRanged = unit.attackRangeX100 > 200
            events.add(
                SlgBattleEventFrame.newBuilder()
                    .setEventType(if (isRanged) 3 else 1)
                    .setSourceId(unit.entityId)
                    .setTargetId(target.entityId)
                    .setValue(damage)
                    .setCrit(isCrit)
                    .setLabel(if (isCrit) "暴击" else "")
                    .build(),
            )
            // 怒气获取：攻方 +100，受击方 +50（乘各自怒气获取万分比）
            val attackerEffectiveAttr = buffLifecycleManager.computeEffectiveAttr(unit)
            val defenderEffectiveAttr = buffLifecycleManager.computeEffectiveAttr(target)
            unit.rage = (unit.rage + (100 * (10000 + attackerEffectiveAttr.rageGainPct) / 10000)).coerceAtMost(1000)
            target.rage = (target.rage + (50 * (10000 + defenderEffectiveAttr.rageGainPct) / 10000)).coerceAtMost(1000)

            // 触发普攻后被动与受击被动
            skillPipelineManager.triggerSkills(
                state = state,
                caster = unit,
                triggerTiming = ESlgSkillTrigger.on_normal_attack,
                primaryTarget = target,
                events = events,
                random = random,
            )
            if (target.isAlive) {
                skillPipelineManager.triggerSkills(
                    state = state,
                    caster = target,
                    triggerTiming = ESlgSkillTrigger.on_be_hit,
                    primaryTarget = unit,
                    events = events,
                    random = random,
                )
            }

            // 仅近战（或射程足以够到攻击者）可触发反击：远程弓/法风筝打近战免受近战反击
            if (target.isAlive && !buffLifecycleManager.isDisarmed(target) && distance <= target.attackRangeX100) {
                val (counterDamage, counterCrit) = effectExecutorManager.applyDamage(
                    state = state,
                    attacker = target,
                    defender = unit,
                    factorX100 = 65,
                    isTrueDamage = false,
                    multiTargetIndex = 0,
                    random = random,
                )
                events.add(
                    SlgBattleEventFrame.newBuilder()
                        .setEventType(2)
                        .setSourceId(target.entityId)
                        .setTargetId(unit.entityId)
                        .setValue(counterDamage)
                        .setCrit(counterCrit)
                        .setLabel("反击")
                        .build(),
                )
            }
        }
    }

    /*
     功能：停服安全休战处理：取消战斗节拍、无额外战损地汇总各队残兵并同步回写 Region，避免进程关闭时兵力丢失。
     */
    suspend fun handleShutdown(slgBattleActor: SlgBattleActor, slgBattleShutdownAsk: SlgBattleShutdownAsk) {
        val state = slgBattleActor.state
        if (state.finished) {
            return
        }
        logger.info { "SLG 战斗停服安全休战: battleId=${state.battleId}, reason=${slgBattleShutdownAsk.reason}" }
        finalizeBattle(slgBattleActor, emptyList(), shutdownCeasefire = true)
    }

    /*
     功能：停服时同步广播通知本节点所有活跃 SlgBattleActor 执行安全休战。
     */
    suspend fun callAllBattleActorsShutdown(reason: String) {
        val battleIds = activeBattleId2MapIdMap.keys.toList()
        for (battleId in battleIds) {
            runCatching {
                actorManagerService.callProto<SlgBattleActorId, SlgBattleShutdownAsk, game.rpc.proto.SlgBattleShutdownAnswer>(
                    SlgBattleActorId(battleId),
                    SlgBattleShutdownAsk.newBuilder().setReason(reason).build(),
                )
            }
        }
    }

    private fun checkBattleFinished(state: SlgBattleActorState): Boolean {
        val attackersAlive = state.unitId2UnitMap.values.any { it.side == 1 && it.isAlive }
        val defendersAlive = state.unitId2UnitMap.values.any { it.side == 2 && it.isAlive }
        return !attackersAlive || !defendersAlive || state.round >= 120
    }

    private suspend fun finalizeBattle(
        slgBattleActor: SlgBattleActor,
        events: List<SlgBattleEventFrame>,
        shutdownCeasefire: Boolean,
    ) {
        // 1. 标记战斗结束、取消节拍定时任务、清理活跃索引并判定攻守胜负
        val state = slgBattleActor.state
        state.finished = true
        state.tickJob?.cancel()
        state.tickJob = null
        activeBattleId2MapIdMap.remove(state.battleId)

        val attackersAlive = state.unitId2UnitMap.values.any { it.side == 1 && it.isAlive }
        val defendersAlive = state.unitId2UnitMap.values.any { it.side == 2 && it.isAlive }
        val attackerWon = !shutdownCeasefire && attackersAlive && !defendersAlive

        // 2. 逐队汇总残余兵力（轻伤归队）、经验与掉落奖励，并异步通知玩家所属 Game 节点结算
        // 战毕归还各单位剩余存活兵力（含轻伤战后自动恢复归队）
        val troopId2RemainUnitMap = LinkedHashMap<Long, Map<Int, Int>>()
        val troopId2DefeatedMap = LinkedHashMap<Long, Boolean>()
        val troopId2RetreatedMap = LinkedHashMap<Long, Boolean>()
        val troopId2HeroExpMap = LinkedHashMap<Long, Int>()
        val troopId2RewardItemsMap = LinkedHashMap<Long, Map<Int, Long>>()

        val monsterUnit = state.unitId2UnitMap.values.firstOrNull { !it.isPlayerTroop && it.side == 2 }
        val topAttacker = state.unitId2UnitMap.values
            .filter { it.isPlayerTroop && it.side == 1 }
            .maxByOrNull { it.totalDamageDealt }

        for (unit in state.unitId2UnitMap.values) {
            if (!unit.isPlayerTroop) {
                continue
            }
            // 战后轻伤自动恢复归队，重伤兵通过 GameRpc 进医院
            if (unit.lightWounded > 0) {
                val primaryUnitId = unit.unitId2CountMap.keys.firstOrNull() ?: 11
                unit.unitId2CountMap[primaryUnitId] = (unit.unitId2CountMap[primaryUnitId] ?: 0) + unit.lightWounded
            }
            val remainClean = unit.unitId2CountMap.filterValues { it > 0 }
            troopId2RemainUnitMap[unit.entityId] = remainClean
            troopId2DefeatedMap[unit.entityId] = unit.currentTroops <= 0
            troopId2RetreatedMap[unit.entityId] = unit.retreatRequested || shutdownCeasefire

            val unitWon = !shutdownCeasefire && ((unit.side == 1 && attackerWon) || (unit.side == 2 && !attackerWon))
            val expGain = if (shutdownCeasefire) {
                0
            } else if (unitWon && monsterUnit != null) {
                monsterUnit.monsterRewardExp.coerceAtLeast(150)
            } else {
                (unit.totalKills / 4).coerceIn(50, 800)
            }
            troopId2HeroExpMap[unit.entityId] = expGain

            val rewardMap = LinkedHashMap<Int, Long>()
            if (unitWon && monsterUnit != null && monsterUnit.monsterRewardItemId > 0 && monsterUnit.monsterRewardItemCount > 0) {
                rewardMap[monsterUnit.monsterRewardItemId] = monsterUnit.monsterRewardItemCount.toLong()
            }
            troopId2RewardItemsMap[unit.entityId] = rewardMap

            // 将重伤兵、累计击杀与英雄实战经验异步通知玩家所属 Game 节点
            if (!shutdownCeasefire && unit.ownerPlayerId > 0L) {
                val woundedMap = LinkedHashMap<Int, Int>()
                if (unit.heavyWounded > 0) {
                    val primaryUnitId = unit.unitId2CountMap.keys.firstOrNull() ?: 11
                    woundedMap[primaryUnitId] = unit.heavyWounded
                }
                Cluster.postGame(NodeId(unit.gameNodeId)) { gameStub ->
                    gameStub.notifySlgBattleSettle(
                        GameSlgBattleSettleAsk.newBuilder()
                            .setPlayerId(unit.ownerPlayerId)
                            .setBattleId(state.battleId)
                            .setWon(unitWon)
                            .putAllWoundedTroops(woundedMap)
                            .setKillsDelta(unit.totalKills.toLong())
                            .setHeroExpGain(expGain)
                            .addAllHeroIds(unit.heroSnapshots.map { it.heroId })
                            .putAllRewardItems(rewardMap)
                            .build(),
                    )
                }
            }
        }

        // 3. 汇总战毕摘要、下发结构化战报邮件并回写最终帧给 RegionActor 后关闭本 Actor
        val targetRemainTroops = state.unitId2UnitMap.values
            .filter { !it.isPlayerTroop && it.side == 2 }
            .sumOf { it.currentTroops }

        val settleSummary = SlgBattleSettleSummary(
            battleId = state.battleId,
            attackerWon = attackerWon,
            targetObjId = state.targetObjId,
            targetObjDestroyed = attackerWon && state.battleKind == 1,
            newOwnerGuildId = if (attackerWon) topAttacker?.guildId ?: 0L else 0L,
            newOwnerGuildName = "",
            newOwnerPlayerId = if (attackerWon) topAttacker?.ownerPlayerId ?: 0L else 0L,
            newOwnerPlayerName = if (attackerWon) topAttacker?.ownerName ?: "" else "",
            targetRemainTroops = targetRemainTroops,
            troopId2RemainUnitMap = troopId2RemainUnitMap,
            troopId2DefeatedMap = troopId2DefeatedMap,
            troopId2RetreatedMap = troopId2RetreatedMap,
            troopId2HeroExpMap = troopId2HeroExpMap,
            troopId2RewardItemsMap = troopId2RewardItemsMap,
        )

        // 战报归档邮件（停服休战不刷垃圾战报）
        if (!shutdownCeasefire) {
            battleReportManager.dispatchBattleReportMails(state, attackerWon)
        }
        // 回写结算结果与最终帧到 RegionActor
        pushBattleFrameToRegion(state, events, finished = true, settleSummary = settleSummary)
        slgBattleActor.close()
    }

    private suspend fun pushBattleFrameToRegion(
        state: SlgBattleActorState,
        events: List<SlgBattleEventFrame>,
        finished: Boolean,
        settleSummary: SlgBattleSettleSummary?,
    ) {
        // 1. 组装战斗帧主体以及各参战单位的坐标、兵力、护盾、怒气与活跃 Buff 快照
        val frameBuilder = SlgBattleFramePush.newBuilder()
            .setMapId(state.mapId)
            .setBattleId(state.battleId)
            .setRound(state.round)
            .setFinished(finished)
            .setCenterX(state.centerX)
            .setCenterY(state.centerY)
            .addAllEvents(events)

        for (unit in state.unitId2UnitMap.values) {
            val unitFrameBuilder = SlgBattleUnitFrame.newBuilder()
                .setUnitEntityId(unit.entityId)
                .setSide(unit.side)
                .setOwnerPlayerId(unit.ownerPlayerId)
                .setName(unit.ownerName)
                .setLeadHeroId(unit.leadHeroId)
                .setUnitClass(unit.unitClass)
                .setX100(unit.x100)
                .setY100(unit.y100)
                .setCurrentTroops(unit.currentTroops)
                .setMaxTroops(unit.initTroops)
                .setShieldPool(unit.shieldPool)
                .setRage(unit.rage)
                .setLockTargetId(unit.lockTargetId)
            for (buff in unit.activeBuffs) {
                unitFrameBuilder.addBuffs(
                    SlgActiveBuffView.newBuilder()
                        .setBuffId(buff.buffId)
                        .setStacks(buff.stacks)
                        .setRemainRounds(buff.remainRounds)
                        .setIsDebuff(buff.isDebuff)
                        .build(),
                )
            }
            frameBuilder.addUnits(unitFrameBuilder.build())
        }

        // 2. 封装 Region 战斗更新消息，终局同步 call 回写结算，进行中异步 post 广播
        val slgRegionBattleUpdateAsk = SlgRegionBattleUpdateAsk.newBuilder()
            .setMapId(state.mapId)
            .setBattleId(state.battleId)
            .setFinished(finished)
            .setCenterX(state.centerX)
            .setCenterY(state.centerY)
            .setFrameBytes(ByteString.copyFrom(frameBuilder.build().toByteArray()))
            .setSettleJson(if (settleSummary != null) json.encodeToString(settleSummary) else "")
            .build()

        val regionActorId = SlgRegionActorId(state.mapId, state.regionX, state.regionY)
        if (finished) {
            runCatching {
                actorManagerService.callProto<SlgRegionActorId, SlgRegionBattleUpdateAsk, game.rpc.proto.SlgRegionBattleUpdateAnswer>(
                    regionActorId,
                    slgRegionBattleUpdateAsk,
                )
            }
        } else {
            actorManagerService.postProto(regionActorId, slgRegionBattleUpdateAsk)
        }
    }

    private fun scheduleNextTick(actorId: SlgBattleActorId, state: SlgBattleActorState) {
        // 1. 取消旧节拍协程并启动延迟 500ms 的下一拍投递任务
        val nextTickSeq = state.subTickCount
        state.tickJob?.cancel()
        state.tickJob = tickScope.launch {
            delay(500L)
            actorManagerService.postProto(
                actorId,
                SlgBattleTickAsk.newBuilder()
                    .setBattleId(state.battleId)
                    .setTickSeq(nextTickSeq)
                    .build(),
            )
        }
    }

    private fun acquireTargetIfNeeded(state: SlgBattleActorState, unit: SlgBattleUnit): SlgBattleUnit? {
        val existing = state.unitId2UnitMap[unit.lockTargetId]
        if (existing != null && existing.isAlive && existing.side != unit.side) {
            return existing
        }
        val nearest = state.unitId2UnitMap.values
            .filter { it.isAlive && it.side != unit.side }
            .minByOrNull { distanceX100(unit, it) }
        unit.lockTargetId = nearest?.entityId ?: 0L
        return nearest
    }

    private fun distanceX100(firstUnit: SlgBattleUnit, secondUnit: SlgBattleUnit): Double {
        return hypot((firstUnit.x100 - secondUnit.x100).toDouble(), (firstUnit.y100 - secondUnit.y100).toDouble())
    }

    private fun moveTowards(unit: SlgBattleUnit, targetX: Int, targetY: Int, maxStep: Int): Boolean {
        val dx = (targetX - unit.x100).toDouble()
        val dy = (targetY - unit.y100).toDouble()
        val distance = hypot(dx, dy)
        if (distance <= maxStep.toDouble() || distance < 1.0) {
            unit.x100 = targetX
            unit.y100 = targetY
            return true
        }
        unit.x100 += ((dx / distance) * maxStep).roundToInt()
        unit.y100 += ((dy / distance) * maxStep).roundToInt()
        return false
    }
}
