package game.slg.modules.battle.manager

import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.modules.slg.config.SlgSkillConfigModule
import game.common.service.IService
import game.common.xls.ESlgAttrType
import game.common.xls.ESlgBuffStackRule
import game.common.xls.ESlgBuffType
import game.common.xls.SlgBuffConfig
import game.proto.SlgBattleEventFrame
import game.slg.modules.battle.actor.SlgBattleActorState
import game.slg.modules.battle.model.SlgActiveBuff
import game.slg.modules.battle.model.SlgBattleUnit
import kotlin.math.sqrt

/*
 功能：SLG 战斗 Buff 生命周期管理器，负责四类叠层规则、控制态判定、有效属性聚合、每拍 DOT/HOT 结算与驱散净化。
 */
class SlgBuffLifecycleManager : IService {

    /*
     功能：向目标单位施加配置 Buff，严格按 Refresh/Stack/ReplaceHigher/Coexist 四类叠层规则合并。
     */
    fun applyBuff(
        caster: SlgBattleUnit,
        target: SlgBattleUnit,
        buffCfg: SlgBuffConfig,
        events: MutableList<SlgBattleEventFrame>,
    ) {
        // 1. 校验目标存活状态并计算施法者即时攻击快照
        if (!target.isAlive) {
            return
        }
        val casterEff = computeEffectiveAttr(caster)
        // 2. 按叠层规则查找目标身上已存在的同源或同 ID Buff
        val existing = when (buffCfg.stackRule) {
            ESlgBuffStackRule.coexist -> {
                target.activeBuffs.firstOrNull {
                    it.buffId == buffCfg.buffId && it.sourceEntityId == caster.entityId
                }
            }
            else -> {
                target.activeBuffs.firstOrNull { it.buffId == buffCfg.buffId }
            }
        }
        // 3. 依据 Refresh/Stack/ReplaceHigher/Coexist 规则合并或新增 Buff 实例
        if (existing != null) {
            when (buffCfg.stackRule) {
                ESlgBuffStackRule.refresh, ESlgBuffStackRule.coexist -> {
                    existing.remainRounds = maxOf(existing.remainRounds, buffCfg.durationRounds)
                }
                ESlgBuffStackRule.stack -> {
                    if (existing.stacks < existing.maxStacks) {
                        existing.stacks += 1
                    }
                    existing.remainRounds = maxOf(existing.remainRounds, buffCfg.durationRounds)
                }
                ESlgBuffStackRule.replace_higher -> {
                    val newWeight = kotlin.math.abs(buffCfg.attrValue) + buffCfg.tickFactorX100
                    val oldWeight = kotlin.math.abs(existing.attrValue) + existing.tickFactorX100
                    if (newWeight >= oldWeight) {
                        target.activeBuffs.remove(existing)
                        target.activeBuffs.add(buildActiveBuff(caster, casterEff.atk, buffCfg))
                    } else {
                        existing.remainRounds = maxOf(existing.remainRounds, buffCfg.durationRounds)
                    }
                }
                else -> {
                    existing.remainRounds = maxOf(existing.remainRounds, buffCfg.durationRounds)
                }
            }
        } else {
            target.activeBuffs.add(buildActiveBuff(caster, casterEff.atk, buffCfg))
        }
        // 4. 追加 Buff 挂载战斗事件帧
        events.add(
            SlgBattleEventFrame.newBuilder()
                .setEventType(if (buffCfg.buffType == ESlgBuffType.dot) 7 else 4)
                .setSourceId(caster.entityId)
                .setTargetId(target.entityId)
                .setValue(0)
                .setLabel(buffCfg.name)
                .build(),
        )
    }

    /*
     功能：按目标类型驱散敌方增益或净化己方减益，返回实际移除的 Buff 条数。
     */
    fun dispelBuffs(target: SlgBattleUnit, removeDebuff: Boolean, maxCount: Int): Int {
        // 1. 校验可驱散数量上限与当前 Buff 列表是否为空
        if (maxCount <= 0 || target.activeBuffs.isEmpty()) {
            return 0
        }
        // 2. 遍历移除匹配增益/减益类型且允许驱散的 Buff 并累计移除数
        var removed = 0
        val iterator = target.activeBuffs.iterator()
        while (iterator.hasNext() && removed < maxCount) {
            val buff = iterator.next()
            if (buff.dispellable && buff.isDebuff == removeDebuff) {
                iterator.remove()
                removed += 1
            }
        }
        return removed
    }

    /*
     功能：判断单位当前是否处于沉默态（禁止释放怒气主动大招）。
     */
    fun isSilenced(unit: SlgBattleUnit): Boolean {
        return unit.activeBuffs.any {
            it.buffType == ESlgBuffType.silence || it.buffType == ESlgBuffType.stun
        }
    }

    /*
     功能：判断单位当前是否处于缴械态（禁止发动普通攻击）。
     */
    fun isDisarmed(unit: SlgBattleUnit): Boolean {
        return unit.activeBuffs.any {
            it.buffType == ESlgBuffType.disarm || it.buffType == ESlgBuffType.stun
        }
    }

    /*
     功能：判断单位当前是否处于眩晕态（同时禁止普攻、主动技与移动）。
     */
    fun isStunned(unit: SlgBattleUnit): Boolean {
        return unit.activeBuffs.any { it.buffType == ESlgBuffType.stun }
    }

    /*
     功能：聚合单位基础属性快照与全部 ExtraAttr Buff，返回本拍即时有效属性。
     */
    fun computeEffectiveAttr(unit: SlgBattleUnit): SlgBattleAttrSnapshot {
        // 1. 从单位基础属性快照拷贝各维度初始值
        var atk = unit.baseAttr.atk
        var def = unit.baseAttr.def
        var hp = unit.baseAttr.hp
        var dmgUp = unit.baseAttr.dmgUpPct
        var dmgDown = unit.baseAttr.dmgDownPct
        var rageGain = unit.baseAttr.rageGainPct
        var critRate = unit.baseAttr.critRatePct
        var critDmg = unit.baseAttr.critDmgPct
        var marchSpeed = unit.baseAttr.marchSpeedPct

        // 2. 叠加全部活跃 ExtraAttr Buff 的层数加成
        for (buff in unit.activeBuffs) {
            if (buff.buffType != ESlgBuffType.extra_attr) {
                continue
            }
            val totalVal = buff.attrValue * buff.stacks
            when (buff.attrType) {
                ESlgAttrType.atk -> atk = (atk * (10000L + totalVal) / 10000L).coerceAtLeast(10L)
                ESlgAttrType.def -> def = (def * (10000L + totalVal) / 10000L).coerceAtLeast(10L)
                ESlgAttrType.hp -> hp = (hp * (10000L + totalVal) / 10000L).coerceAtLeast(10L)
                ESlgAttrType.march_speed -> marchSpeed += totalVal.toInt()
                ESlgAttrType.dmg_up -> dmgUp += totalVal.toInt()
                ESlgAttrType.dmg_down -> dmgDown += totalVal.toInt()
                ESlgAttrType.rage_gain -> rageGain += totalVal.toInt()
                ESlgAttrType.crit_rate -> critRate += totalVal.toInt()
                ESlgAttrType.crit_dmg -> critDmg += totalVal.toInt()
            }
        }
        // 3. 对各项属性做安全区间钳制并返回即时有效属性快照
        return unit.baseAttr.copy(
            atk = atk.coerceAtLeast(10L),
            def = def.coerceAtLeast(10L),
            hp = hp.coerceAtLeast(10L),
            marchSpeedPct = marchSpeed.coerceIn(-5000, 20000),
            dmgUpPct = dmgUp.coerceIn(-5000, 20000),
            dmgDownPct = dmgDown.coerceIn(-5000, 7500),
            rageGainPct = rageGain.coerceIn(-5000, 20000),
            critRatePct = critRate.coerceIn(0, 10000),
            critDmgPct = critDmg.coerceIn(10000, 40000),
        )
    }

    /*
     功能：1Hz 战斗阶段一，依次执行 DOT 灼烧/流血、HOT 持续回血、Buff 剩余拍数递减与过期移除。
     */
    fun processDotHotAndExpire(
        state: SlgBattleActorState,
        unit: SlgBattleUnit,
        lightPct: Int,
        heavyPct: Int,
        events: MutableList<SlgBattleEventFrame>,
    ) {
        // 1. 校验单位存活并获取当前有效防御属性
        if (!unit.isAlive) {
            return
        }
        val effAttr = computeEffectiveAttr(unit)
        val iterator = unit.activeBuffs.iterator()
        while (iterator.hasNext()) {
            val buff = iterator.next()
            // 2. 结算 DOT 持续伤害（优先抵扣护盾，再按战损配比扣兵并计入施法者统计）
            if (buff.buffType == ESlgBuffType.dot && unit.isAlive) {
                val baseDot = sqrt(buff.casterTroopsSnapshot.coerceAtLeast(1).toDouble()) *
                    (buff.casterAtkSnapshot.toDouble() * (buff.tickFactorX100 * buff.stacks) / 100.0) /
                    (effAttr.def.toDouble() + 100.0)
                val dmg = baseDot.toInt().coerceAtLeast(1)
                val absorbed = minOf(unit.shieldPool, dmg)
                unit.shieldPool -= absorbed
                val remainDmg = dmg - absorbed
                if (remainDmg > 0) {
                    val actualLoss = minOf(remainDmg, unit.currentTroops)
                    unit.applyCasualty(actualLoss, lightPct, heavyPct)
                    val caster = state.unitId2UnitMap[buff.sourceEntityId]
                    if (caster != null) {
                        caster.totalKills += actualLoss
                        caster.totalDamageDealt += actualLoss.toLong()
                    }
                }
                val buffName = SlgSkillConfigModule.getBuff(buff.buffId)?.name ?: "持续伤害"
                events.add(
                    SlgBattleEventFrame.newBuilder()
                        .setEventType(7)
                        .setSourceId(buff.sourceEntityId)
                        .setTargetId(unit.entityId)
                        .setValue(dmg)
                        .setLabel(buffName)
                        .build(),
                )
            // 3. 结算 HOT 持续治疗，按轻伤池恢复兵力并记录治疗事件帧
            } else if (buff.buffType == ESlgBuffType.hot && unit.isAlive) {
                val healRaw = (sqrt(unit.currentTroops.coerceAtLeast(1).toDouble()) *
                    (buff.tickFactorX100 * buff.stacks) / 100.0).toInt().coerceAtLeast(1)
                val restored = unit.healLightWounded(healRaw)
                if (restored > 0) {
                    events.add(
                        SlgBattleEventFrame.newBuilder()
                            .setEventType(5)
                            .setSourceId(buff.sourceEntityId)
                            .setTargetId(unit.entityId)
                            .setValue(restored)
                            .setLabel("持续治疗")
                            .build(),
                    )
                }
            }
            // 4. 递减剩余持续拍数并清理已过期 Buff
            buff.remainRounds -= 1
            if (buff.remainRounds <= 0) {
                iterator.remove()
            }
        }
    }

    private fun buildActiveBuff(caster: SlgBattleUnit, casterAtk: Long, cfg: SlgBuffConfig): SlgActiveBuff {
        // 1. 固化施法者攻击与兵力快照，构建新的活跃 Buff 实例
        return SlgActiveBuff(
            buffId = cfg.buffId,
            sourceEntityId = caster.entityId,
            buffType = cfg.buffType,
            isDebuff = cfg.isDebuff,
            stackRule = cfg.stackRule,
            maxStacks = cfg.maxStacks,
            stacks = 1,
            remainRounds = cfg.durationRounds,
            attrType = cfg.attrType,
            attrValue = cfg.attrValue,
            tickFactorX100 = cfg.tickFactorX100,
            dispellable = cfg.dispellable,
            casterAtkSnapshot = casterAtk,
            casterTroopsSnapshot = caster.currentTroops.coerceAtLeast(1),
        )
    }
}
