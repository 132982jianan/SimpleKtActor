package game.slg.modules.battle.manager

import game.common.modules.slg.config.SlgHeroConfigModule
import game.common.modules.slg.config.SlgSkillConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.ESlgSkillTarget
import game.common.xls.ESlgSkillTrigger
import game.common.xls.ESlgUnitClass
import game.common.xls.SlgSkillConfig
import game.proto.SlgBattleEventFrame
import game.slg.modules.battle.actor.SlgBattleActorState
import game.slg.modules.battle.model.SlgBattleUnit
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random

/*
 功能：SLG 战斗技能触发管线管理器，支持 6 类触发时机、5 类空间目标选择器、冷却计数与主副将交替施放怒气大招。
 */
class SlgSkillPipelineManager : IService {
    private val buffLifecycleManager: SlgBuffLifecycleManager
        get() = SingletonFactory.getInst(SlgBuffLifecycleManager::class.java)

    private val effectExecutorManager: SlgEffectExecutorManager
        get() = SingletonFactory.getInst(SlgEffectExecutorManager::class.java)

    /*
     功能：递减单位全部技能冷却拍数。
     */
    fun tickCooldowns(unit: SlgBattleUnit) {
        // 1. 无冷却中技能时直接跳过
        if (unit.skillId2CooldownMap.isEmpty()) {
            return
        }
        // 2. 逐项递减剩余冷却拍数，归零后从冷却表移除
        val iterator = unit.skillId2CooldownMap.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val next = entry.value - 1
            if (next <= 0) {
                iterator.remove()
            } else {
                entry.setValue(next)
            }
        }
    }

    /*
     功能：按触发时机扫描单位所有参战英雄挂载的技能并执行符合条件的技能。
     */
    fun triggerSkills(
        state: SlgBattleActorState,
        caster: SlgBattleUnit,
        triggerTiming: Int,
        primaryTarget: SlgBattleUnit?,
        events: MutableList<SlgBattleEventFrame>,
        random: Random,
    ): Boolean {
        // 1. 校验施法者存活、沉默态以及当前触发时机下可用技能列表
        if (!caster.isAlive) {
            return false
        }
        if (triggerTiming == ESlgSkillTrigger.on_rage_full && buffLifecycleManager.isSilenced(caster)) {
            return false
        }
        val skills = collectSkillsForUnit(caster, triggerTiming)
        if (skills.isEmpty()) {
            return false
        }
        // 2. 逐个校验触发条件、选取目标与效果配置，并写入冷却/触发标记
        var castedAny = false
        for (skillConfig in skills) {
            if (!caster.isAlive) {
                break
            }
            if (!checkTriggerCondition(state, caster, skillConfig, random)) {
                continue
            }
            val targets = selectTargets(state, caster, primaryTarget, skillConfig)
            if (targets.isEmpty()) {
                continue
            }
            val effects = SlgSkillConfigModule.getSkillEffects(skillConfig.skillId)
            if (effects.isEmpty()) {
                continue
            }
            if (skillConfig.cooldownRounds > 0) {
                caster.skillId2CooldownMap[skillConfig.skillId] = skillConfig.cooldownRounds
            }
            if (skillConfig.triggerTiming == ESlgSkillTrigger.on_hp_below) {
                caster.triggeredHpBelowSkillIds.add(skillConfig.skillId)
            }
            // 3. 执行技能原子效果、追加战报日志，满怒主动大招每拍仅施放一次
            caster.skillCastCount += 1
            effectExecutorManager.executeEffects(
                state = state,
                caster = caster,
                primaryTarget = primaryTarget,
                selectedTargets = targets,
                skillConfig = skillConfig,
                effects = effects,
                events = events,
                random = random,
            )
            if (state.battleLogs.size < 40) {
                state.battleLogs.add("第${state.round}拍 ${caster.ownerName} 施放【${skillConfig.name}】命中 ${targets.size} 支目标")
            }
            castedAny = true
            if (triggerTiming == ESlgSkillTrigger.on_rage_full) {
                break
            }
        }
        return castedAny
    }

    /*
     功能：按目标选择器类型（CurrentTarget/EnemyAoeCircle/EnemyAoeFan/Self/FriendlyAoe）解析受影响目标列表。
     */
    fun selectTargets(
        state: SlgBattleActorState,
        caster: SlgBattleUnit,
        primaryTarget: SlgBattleUnit?,
        skillConfig: SlgSkillConfig,
    ): List<SlgBattleUnit> {
        // 1. 解析目标数量上限与空间覆盖半径
        val limit = skillConfig.maxTargets.coerceAtLeast(1)
        val radius = skillConfig.aoeRadiusX100.coerceAtLeast(200).toDouble()
        // 2. 按目标选择器类型（自身/当前目标/圆形/扇形/友方 AOE）筛选并按距离截断
        return when (skillConfig.targetType) {
            ESlgSkillTarget.self -> listOf(caster)
            ESlgSkillTarget.current_target -> {
                val target = primaryTarget?.takeIf { it.isAlive }
                    ?: findNearestEnemy(state, caster)
                if (target != null) listOf(target) else emptyList()
            }
            ESlgSkillTarget.enemy_aoe_circle -> {
                val anchor = primaryTarget?.takeIf { it.isAlive } ?: caster
                state.unitId2UnitMap.values
                    .filter { it.isAlive && it.side != caster.side }
                    .map { it to hypot((it.x100 - anchor.x100).toDouble(), (it.y100 - anchor.y100).toDouble()) }
                    .filter { (_, distance) -> distance <= radius }
                    .sortedBy { (_, distance) -> distance }
                    .take(limit)
                    .map { (unit, _) -> unit }
            }
            ESlgSkillTarget.enemy_aoe_fan -> {
                val anchor = primaryTarget?.takeIf { it.isAlive } ?: findNearestEnemy(state, caster) ?: return emptyList()
                val baseAngle = atan2((anchor.y100 - caster.y100).toDouble(), (anchor.x100 - caster.x100).toDouble())
                val maxHalfConeRadians = Math.toRadians(60.0)
                state.unitId2UnitMap.values
                    .filter { it.isAlive && it.side != caster.side }
                    .map { it to hypot((it.x100 - caster.x100).toDouble(), (it.y100 - caster.y100).toDouble()) }
                    .filter { (enemy, distance) ->
                        if (distance > radius) {
                            return@filter false
                        }
                        if (enemy.entityId == anchor.entityId || distance < 1.0) {
                            return@filter true
                        }
                        val angle = atan2((enemy.y100 - caster.y100).toDouble(), (enemy.x100 - caster.x100).toDouble())
                        var angleDiff = kotlin.math.abs(angle - baseAngle)
                        if (angleDiff > Math.PI) {
                            angleDiff = 2.0 * Math.PI - angleDiff
                        }
                        angleDiff <= maxHalfConeRadians
                    }
                    .sortedBy { (_, distance) -> distance }
                    .take(limit)
                    .map { (unit, _) -> unit }
            }
            ESlgSkillTarget.friendly_aoe -> {
                state.unitId2UnitMap.values
                    .filter { it.isAlive && it.side == caster.side }
                    .map { it to hypot((it.x100 - caster.x100).toDouble(), (it.y100 - caster.y100).toDouble()) }
                    .filter { (_, distance) -> distance <= radius }
                    .sortedBy { (_, distance) -> distance }
                    .take(limit)
                    .map { (unit, _) -> unit }
            }
            else -> emptyList()
        }
    }

    private fun collectSkillsForUnit(unit: SlgBattleUnit, triggerTiming: Int): List<SlgSkillConfig> {
        // 1. 无参战英雄快照时直接返回空列表
        if (unit.heroSnapshots.isEmpty()) {
            return emptyList()
        }
        val result = ArrayList<SlgSkillConfig>()
        // 2. 满怒主动大招按主副将槽位轮转选取单个可用技能并推进轮转游标
        if (triggerTiming == ESlgSkillTrigger.on_rage_full) {
            val slotCount = unit.heroSnapshots.size
            for (offset in 0 until slotCount) {
                val slotIndex = (unit.nextActiveHeroSlot + offset) % slotCount
                val hero = unit.heroSnapshots[slotIndex]
                val heroConfig = SlgHeroConfigModule.getConfig(hero.heroId) ?: continue
                val skillConfig = SlgSkillConfigModule.getSkill(heroConfig.activeSkillId) ?: continue
                if (skillConfig.triggerTiming == triggerTiming) {
                    result.add(skillConfig)
                    unit.nextActiveHeroSlot = (slotIndex + 1) % slotCount
                    break
                }
            }
            return result
        }
        // 3. 其余触发时机遍历全部英雄收集匹配的主动与被动技能
        for (hero in unit.heroSnapshots) {
            val heroConfig = SlgHeroConfigModule.getConfig(hero.heroId) ?: continue
            val active = SlgSkillConfigModule.getSkill(heroConfig.activeSkillId)
            if (active != null && active.triggerTiming == triggerTiming) {
                result.add(active)
            }
            val passive = SlgSkillConfigModule.getSkill(heroConfig.passiveSkillId)
            if (passive != null && passive.triggerTiming == triggerTiming) {
                result.add(passive)
            }
        }
        return result
    }

    private fun checkTriggerCondition(
        state: SlgBattleActorState,
        caster: SlgBattleUnit,
        skillConfig: SlgSkillConfig,
        random: Random,
    ): Boolean {
        // 1. 校验兵种限制与技能冷却状态
        if (skillConfig.unitClassLimit != ESlgUnitClass.all && skillConfig.unitClassLimit != caster.unitClass) {
            return false
        }
        if ((caster.skillId2CooldownMap[skillConfig.skillId] ?: 0) > 0) {
            return false
        }
        // 2. 校验低血量一次性阈值与周期拍间隔条件
        if (skillConfig.triggerTiming == ESlgSkillTrigger.on_hp_below) {
            if (caster.triggeredHpBelowSkillIds.contains(skillConfig.skillId)) {
                return false
            }
            val hpPct = if (caster.initTroops <= 0) 0 else (caster.currentTroops * 100) / caster.initTroops
            if (hpPct > skillConfig.triggerParam) {
                return false
            }
        }
        if (skillConfig.triggerTiming == ESlgSkillTrigger.on_round_tick) {
            val interval = skillConfig.triggerParam.coerceAtLeast(1)
            if (state.round <= 0 || state.round % interval != 0) {
                return false
            }
        }
        // 3. 判定技能概率触发检定
        if (skillConfig.chancePct < 100 && random.nextInt(100) >= skillConfig.chancePct) {
            return false
        }
        return true
    }

    private fun findNearestEnemy(state: SlgBattleActorState, caster: SlgBattleUnit): SlgBattleUnit? {
        return state.unitId2UnitMap.values
            .filter { it.isAlive && it.side != caster.side }
            .minByOrNull { hypot((it.x100 - caster.x100).toDouble(), (it.y100 - caster.y100).toDouble()) }
    }
}
