package game.slg.modules.battle.manager

import game.common.modules.slg.config.SlgSkillConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.xls.ESlgEffectType
import game.common.xls.ESlgUnitClass
import game.common.xls.SlgSkillConfig
import game.common.xls.SlgSkillEffectConfig
import game.proto.SlgBattleEventFrame
import game.slg.modules.battle.actor.SlgBattleActorState
import game.slg.modules.battle.model.SlgBattleUnit
import kotlin.math.sqrt
import kotlin.random.Random

/*
 功能：SLG 战斗原子效果执行器，实现全部 9 种原子效果、非线性兵力伤害公式、兵种克制、多队夹击与三段战损分流。
 */
class SlgEffectExecutorManager : IService {
    private val buffLifecycleManager: SlgBuffLifecycleManager
        get() = SingletonFactory.getInst(SlgBuffLifecycleManager::class.java)

    /*
     功能：按战斗场景类型与攻守方返回（轻伤%, 重伤%, 阵亡%）三段战损配比。
     */
    fun casualtyRatiosFor(battleKind: Int, isDefender: Boolean): Triple<Int, Int, Int> {
        return when (battleKind) {
            1 -> Triple(80, 20, 0)
            2 -> Triple(50, 45, 5)
            3 -> if (isDefender) Triple(40, 55, 5) else Triple(35, 45, 20)
            else -> Triple(45, 45, 10)
        }
    }

    /*
     功能：计算兵种克制万分比加成（步克骑、骑克弓法、弓法克步各 +1500 万分比即 +15%）。
     */
    fun classCounterBonusBp(attackerClass: Int, defenderClass: Int): Int {
        if (attackerClass == ESlgUnitClass.infantry && defenderClass == ESlgUnitClass.cavalry) {
            return 1500
        }
        if (attackerClass == ESlgUnitClass.cavalry &&
            (defenderClass == ESlgUnitClass.archer || defenderClass == ESlgUnitClass.mage)
        ) {
            return 1500
        }
        if ((attackerClass == ESlgUnitClass.archer || attackerClass == ESlgUnitClass.mage) &&
            defenderClass == ESlgUnitClass.infantry
        ) {
            return 1500
        }
        return 0
    }

    /*
     功能：计算多队围殴夹击万分比加成（每多 1 支敌队同时围攻同一目标，额外 +5% 伤害，上限 +25%）。
     */
    fun flankingBonusBp(state: SlgBattleActorState, defender: SlgBattleUnit): Int {
        var attackersOnDefender = 0
        for (unit in state.unitId2UnitMap.values) {
            if (unit.isAlive && unit.side != defender.side && unit.lockTargetId == defender.entityId) {
                attackersOnDefender += 1
            }
        }
        if (attackersOnDefender <= 1) {
            return 0
        }
        return ((attackersOnDefender - 1) * 500).coerceAtMost(2500)
    }

    /*
     功能：执行一次单体伤害计算并扣减护盾与兵力，返回（总伤害, 是否暴击）。
     */
    fun applyDamage(
        state: SlgBattleActorState,
        attacker: SlgBattleUnit,
        defender: SlgBattleUnit,
        factorX100: Int,
        isTrueDamage: Boolean,
        multiTargetIdx: Int,
        random: Random,
    ): Pair<Int, Boolean> {
        if (!attacker.isAlive || !defender.isAlive) {
            return 0 to false
        }
        val atkAttr = buffLifecycleManager.computeEffectiveAttr(attacker)
        val defAttr = buffLifecycleManager.computeEffectiveAttr(defender)
        val sqrtTroops = sqrt(attacker.currentTroops.coerceAtLeast(1).toDouble())
        val baseCore = if (isTrueDamage) {
            sqrtTroops * (atkAttr.atk.toDouble() * factorX100 / 100.0) / 100.0
        } else {
            sqrtTroops * (atkAttr.atk.toDouble() * factorX100 / 100.0) / (defAttr.def.toDouble() + 100.0)
        }
        val counterBp = classCounterBonusBp(attacker.unitClass, defender.unitClass)
        val flankBp = flankingBonusBp(state, defender)
        val multiDecay = if (multiTargetIdx <= 0) {
            1.0
        } else {
            (1.0 - 0.15 * multiTargetIdx).coerceAtLeast(0.40)
        }
        val dmgUpMult = (10000 + atkAttr.dmgUpPct + counterBp + flankBp).coerceAtLeast(2500) / 10000.0
        val dmgDownMult = if (isTrueDamage) {
            1.0
        } else {
            (10000 - defAttr.dmgDownPct).coerceIn(2500, 15000) / 10000.0
        }
        val isCrit = !isTrueDamage && random.nextInt(10000) < atkAttr.critRatePct
        val critMult = if (isCrit) {
            atkAttr.critDmgPct.coerceAtLeast(12000) / 10000.0
        } else {
            1.0
        }
        val variance = 0.95 + random.nextDouble() * 0.10
        val finalDmg = (baseCore * dmgUpMult * dmgDownMult * multiDecay * critMult * variance)
            .toInt()
            .coerceAtLeast(1)

        var remaining = finalDmg
        if (!isTrueDamage && defender.shieldPool > 0) {
            val absorbed = minOf(defender.shieldPool, remaining)
            defender.shieldPool -= absorbed
            remaining -= absorbed
        }
        if (remaining > 0) {
            val (lightPct, heavyPct, _) = casualtyRatiosFor(state.battleKind, defender.side == 2)
            val actualLoss = minOf(remaining, defender.currentTroops)
            defender.applyCasualty(actualLoss, lightPct, heavyPct)
            attacker.totalKills += actualLoss
            attacker.totalDamageDealt += actualLoss.toLong()
        }
        return finalDmg to isCrit
    }

    /*
     功能：顺序执行单个技能挂载的全部原子效果（支持全部 9 种 ESlgEffectType）。
     */
    fun executeEffects(
        state: SlgBattleActorState,
        caster: SlgBattleUnit,
        primaryTarget: SlgBattleUnit?,
        selectedTargets: List<SlgBattleUnit>,
        skillCfg: SlgSkillConfig,
        effects: List<SlgSkillEffectConfig>,
        events: MutableList<SlgBattleEventFrame>,
        random: Random,
    ) {
        for (effect in effects) {
            val resolvedTargets = when (effect.targetOverride) {
                1 -> listOf(caster)
                2 -> if (primaryTarget != null && primaryTarget.isAlive) listOf(primaryTarget) else selectedTargets
                else -> selectedTargets
            }.filter { it.isAlive }
            if (resolvedTargets.isEmpty()) {
                continue
            }
            when (effect.effectType) {
                ESlgEffectType.direct_damage,
                ESlgEffectType.skill_damage,
                ESlgEffectType.true_damage -> {
                    val isTrue = effect.effectType == ESlgEffectType.true_damage
                    for ((idx, target) in resolvedTargets.withIndex()) {
                        val (dmg, crit) = applyDamage(
                            state = state,
                            attacker = caster,
                            defender = target,
                            factorX100 = effect.factorX100.coerceAtLeast(10),
                            isTrueDamage = isTrue,
                            multiTargetIdx = idx,
                            random = random,
                        )
                        events.add(
                            SlgBattleEventFrame.newBuilder()
                                .setEventType(4)
                                .setSourceId(caster.entityId)
                                .setTargetId(target.entityId)
                                .setSkillId(skillCfg.skillId)
                                .setValue(dmg)
                                .setCrit(crit)
                                .setAoeRadiusX100(skillCfg.aoeRadiusX100)
                                .setLabel(if (crit) "${skillCfg.name} 暴击" else skillCfg.name)
                                .build(),
                        )
                    }
                }
                ESlgEffectType.heal_light_wound -> {
                    for (target in resolvedTargets) {
                        val rawHeal = (sqrt(caster.currentTroops.coerceAtLeast(1).toDouble()) *
                            effect.factorX100 / 100.0).toInt().coerceAtLeast(1)
                        val restored = target.healLightWounded(rawHeal)
                        events.add(
                            SlgBattleEventFrame.newBuilder()
                                .setEventType(5)
                                .setSourceId(caster.entityId)
                                .setTargetId(target.entityId)
                                .setSkillId(skillCfg.skillId)
                                .setValue(restored)
                                .setAoeRadiusX100(skillCfg.aoeRadiusX100)
                                .setLabel(skillCfg.name)
                                .build(),
                        )
                    }
                }
                ESlgEffectType.add_shield -> {
                    for (target in resolvedTargets) {
                        val shieldGain = (sqrt(caster.currentTroops.coerceAtLeast(1).toDouble()) *
                            effect.factorX100 / 100.0).toInt().coerceAtLeast(10)
                        target.shieldPool = maxOf(target.shieldPool, shieldGain)
                        events.add(
                            SlgBattleEventFrame.newBuilder()
                                .setEventType(6)
                                .setSourceId(caster.entityId)
                                .setTargetId(target.entityId)
                                .setSkillId(skillCfg.skillId)
                                .setValue(shieldGain)
                                .setAoeRadiusX100(skillCfg.aoeRadiusX100)
                                .setLabel(skillCfg.name)
                                .build(),
                        )
                    }
                }
                ESlgEffectType.modify_rage -> {
                    for (target in resolvedTargets) {
                        target.rage = (target.rage + effect.valueParam).coerceIn(0, 1000)
                        events.add(
                            SlgBattleEventFrame.newBuilder()
                                .setEventType(4)
                                .setSourceId(caster.entityId)
                                .setTargetId(target.entityId)
                                .setSkillId(skillCfg.skillId)
                                .setValue(effect.valueParam)
                                .setLabel(if (effect.valueParam >= 0) "怒气+${effect.valueParam}" else "怒气${effect.valueParam}")
                                .build(),
                        )
                    }
                }
                ESlgEffectType.apply_buff -> {
                    val buffCfg = SlgSkillConfigModule.getBuff(effect.buffId)
                    if (buffCfg != null) {
                        for (target in resolvedTargets) {
                            buffLifecycleManager.applyBuff(caster, target, buffCfg, events)
                        }
                    }
                }
                ESlgEffectType.dispel_buff -> {
                    for (target in resolvedTargets) {
                        val removeDebuff = target.side == caster.side
                        val count = buffLifecycleManager.dispelBuffs(
                            target = target,
                            removeDebuff = removeDebuff,
                            maxCount = effect.valueParam.coerceAtLeast(1),
                        )
                        if (count > 0) {
                            events.add(
                                SlgBattleEventFrame.newBuilder()
                                    .setEventType(4)
                                    .setSourceId(caster.entityId)
                                    .setTargetId(target.entityId)
                                    .setSkillId(skillCfg.skillId)
                                    .setValue(count)
                                    .setLabel(if (removeDebuff) "净化" else "驱散")
                                    .build(),
                            )
                        }
                    }
                }
                ESlgEffectType.extra_attack -> {
                    for (target in resolvedTargets) {
                        val (dmg, crit) = applyDamage(
                            state = state,
                            attacker = caster,
                            defender = target,
                            factorX100 = effect.factorX100.coerceAtLeast(80),
                            isTrueDamage = false,
                            multiTargetIdx = 0,
                            random = random,
                        )
                        events.add(
                            SlgBattleEventFrame.newBuilder()
                                .setEventType(1)
                                .setSourceId(caster.entityId)
                                .setTargetId(target.entityId)
                                .setSkillId(skillCfg.skillId)
                                .setValue(dmg)
                                .setCrit(crit)
                                .setLabel("连击")
                                .build(),
                        )
                    }
                }
            }
        }
    }
}
