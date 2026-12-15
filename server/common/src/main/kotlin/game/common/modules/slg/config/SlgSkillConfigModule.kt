package game.common.modules.slg.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.SlgBuffConfig
import game.common.xls.SlgSkillConfig
import game.common.xls.SlgSkillEffectConfig
import game.common.xls.Tables

/*
 功能：SLG 三层战斗配置模块（Skill -> Effect -> Buff），统一加载并校验技能、原子效果与 Buff 关联引用。
 */
object SlgSkillConfigModule : IConfigModule {
    // 技能 ID -> 技能配置
    @Volatile
    var skillId2ConfigMap: Map<Int, SlgSkillConfig> = emptyMap()
        private set

    // 技能 ID -> 解析后的有序原子效果 ID 列表
    @Volatile
    var skillId2EffectIdListMap: Map<Int, List<Int>> = emptyMap()
        private set

    // 效果 ID -> 原子效果配置
    @Volatile
    var effectId2ConfigMap: Map<Int, SlgSkillEffectConfig> = emptyMap()
        private set

    // Buff ID -> Buff 配置
    @Volatile
    var buffId2ConfigMap: Map<Int, SlgBuffConfig> = emptyMap()
        private set

    override fun loadConfig(tables: Tables) {
        val buffList = tables.tbSlgBuffConfig.dataList
        require(buffList.isNotEmpty()) { "SLG Buff 配置表不能为空" }
        val buffId2ConfigMapTmp = LinkedHashMap<Int, SlgBuffConfig>(buffList.size)
        for (buffCfg in buffList) {
            require(buffCfg.buffId > 0 && buffCfg.durationRounds > 0 && buffCfg.maxStacks > 0) {
                "SLG Buff 配置非法: buffId=${buffCfg.buffId}"
            }
            buffId2ConfigMapTmp[buffCfg.buffId] = buffCfg
        }

        val effectList = tables.tbSlgSkillEffectConfig.dataList
        require(effectList.isNotEmpty()) { "SLG 技能原子效果配置表不能为空" }
        val effectId2ConfigMapTmp = LinkedHashMap<Int, SlgSkillEffectConfig>(effectList.size)
        for (effectCfg in effectList) {
            require(effectCfg.effectId > 0) { "SLG 效果配置非法: effectId=${effectCfg.effectId}" }
            if (effectCfg.buffId > 0) {
                require(buffId2ConfigMapTmp.containsKey(effectCfg.buffId)) {
                    "SLG 效果引用了不存在的 buffId: effectId=${effectCfg.effectId}, buffId=${effectCfg.buffId}"
                }
            }
            effectId2ConfigMapTmp[effectCfg.effectId] = effectCfg
        }

        val skillList = tables.tbSlgSkillConfig.dataList
        require(skillList.isNotEmpty()) { "SLG 技能配置表不能为空" }
        val skillId2ConfigMapTmp = LinkedHashMap<Int, SlgSkillConfig>(skillList.size)
        val skillId2EffectIdListMapTmp = LinkedHashMap<Int, List<Int>>(skillList.size)
        for (skillCfg in skillList) {
            require(skillCfg.skillId > 0 && skillCfg.name.isNotBlank()) {
                "SLG 技能配置非法: skillId=${skillCfg.skillId}"
            }
            val parsedEffectIds = skillCfg.effectIds
                .split(",")
                .mapNotNull { token -> token.trim().toIntOrNull() }
            require(parsedEffectIds.isNotEmpty()) { "SLG 技能至少需关联 1 个效果: skillId=${skillCfg.skillId}" }
            for (effectId in parsedEffectIds) {
                require(effectId2ConfigMapTmp.containsKey(effectId)) {
                    "SLG 技能引用了不存在的 effectId: skillId=${skillCfg.skillId}, effectId=$effectId"
                }
            }
            skillId2ConfigMapTmp[skillCfg.skillId] = skillCfg
            skillId2EffectIdListMapTmp[skillCfg.skillId] = parsedEffectIds
        }

        buffId2ConfigMap = buffId2ConfigMapTmp
        effectId2ConfigMap = effectId2ConfigMapTmp
        skillId2ConfigMap = skillId2ConfigMapTmp
        skillId2EffectIdListMap = skillId2EffectIdListMapTmp
    }

    /*
     功能：按技能 ID 获取技能配置。
     */
    fun getSkill(skillId: Int): SlgSkillConfig? {
        return skillId2ConfigMap[skillId]
    }

    /*
     功能：按技能 ID 获取有序原子效果配置列表。
     */
    fun getSkillEffects(skillId: Int): List<SlgSkillEffectConfig> {
        val effectIds = skillId2EffectIdListMap[skillId] ?: return emptyList()
        return effectIds.mapNotNull { effectId2ConfigMap[it] }
    }

    /*
     功能：按 Buff ID 获取 Buff 配置。
     */
    fun getBuff(buffId: Int): SlgBuffConfig? {
        return buffId2ConfigMap[buffId]
    }
}
