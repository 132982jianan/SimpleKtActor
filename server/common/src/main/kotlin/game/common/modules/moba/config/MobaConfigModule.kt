package game.common.modules.moba.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.MobaHeroConfig
import game.common.xls.MobaItemConfig
import game.common.xls.MobaModeConfig
import game.common.xls.MobaSkillConfig
import game.common.xls.Tables

/*
 功能：5v5 英雄峡谷（帧同步 MOBA）全套配置模块（模式经济、10 位英雄、40 个技能、12 件核心装备与全局时间参数），启动与热重载共用同一套加载校验。
 */
object MobaConfigModule : IConfigModule {
    const val MODE_BOT = 1
    const val MODE_CUSTOM = 2
    const val MODE_PVP_MATCH = 3

    const val CONFIG_VERSION = 1

    // 模式 ID -> 模式配置
    @Volatile
    var modeId2ModeConfigMap: Map<Int, MobaModeConfig> = emptyMap()
        private set

    // 按展示顺序排列的全部模式配置列表
    @Volatile
    var sortedModeList: List<MobaModeConfig> = emptyList()
        private set

    // 英雄 ID -> 英雄配置
    @Volatile
    var heroId2HeroConfigMap: Map<Int, MobaHeroConfig> = emptyMap()
        private set

    // 按英雄 ID 升序排列的全部英雄列表
    @Volatile
    var allHeroList: List<MobaHeroConfig> = emptyList()
        private set

    // 分路槽位(1上2野3中4射5辅) -> 推荐英雄列表
    @Volatile
    var roleSlot2HeroListMap: Map<Int, List<MobaHeroConfig>> = emptyMap()
        private set

    // 技能 ID -> 技能配置
    @Volatile
    var skillId2SkillConfigMap: Map<Int, MobaSkillConfig> = emptyMap()
        private set

    // 英雄 ID -> 4 槽位技能列表
    @Volatile
    var heroId2SkillListMap: Map<Int, List<MobaSkillConfig>> = emptyMap()
        private set

    // 装备 ID -> 装备配置
    @Volatile
    var itemId2ItemConfigMap: Map<Int, MobaItemConfig> = emptyMap()
        private set

    // 按展示顺序排列的装备列表
    @Volatile
    var sortedItemList: List<MobaItemConfig> = emptyList()
        private set

    // 盲选英雄倒计时秒数
    @Volatile
    var heroSelectSec: Int = 25
        private set

    // 3D 场景加载屏障最长等待秒数
    @Volatile
    var loadTimeoutSec: Int = 15
        private set

    // 断线自动切换确定性 AI 托管延迟秒数
    @Volatile
    var disconnectAiSec: Int = 5
        private set

    // 全员真人断线自动回收销毁秒数
    @Volatile
    var allOfflineDestroySec: Int = 60
        private set

    // 最早允许发起投降时间秒数
    @Volatile
    var surrenderMinSec: Int = 300
        private set

    // 决胜时刻触发时间秒数
    @Volatile
    var suddenDeathSec: Int = 900
        private set

    // 防僵局强制判胜时间秒数
    @Volatile
    var maxDurationSec: Int = 1500
        private set

    // 人机认输计入任务所需最短对局秒数
    @Volatile
    var taskMinDurationSec: Int = 120
        private set

    // 帧同步回放保留逻辑小时数
    @Volatile
    var replayRetentionHours: Int = 72
        private set

    override fun loadConfig(tables: Tables) {
        val modeConfigList = tables.tbMobaModeConfig.dataList
        require(modeConfigList.isNotEmpty()) { "英雄峡谷模式配置表不能为空" }
        require(modeConfigList.map { it.modeId }.distinct().size == modeConfigList.size) {
            "英雄峡谷模式配置存在重复 modeId"
        }
        val modeId2ModeConfigMapTmp = LinkedHashMap<Int, MobaModeConfig>(modeConfigList.size)
        for (modeConfig in modeConfigList) {
            require(
                modeConfig.modeId in setOf(MODE_BOT, MODE_CUSTOM, MODE_PVP_MATCH) &&
                    modeConfig.name.isNotBlank() &&
                    modeConfig.entryFeeBeans >= 0L &&
                    modeConfig.winRewardBeans >= 0L &&
                    modeConfig.dailyRewardLimit >= 0 &&
                    modeConfig.pvpMinHumans in 1..10 &&
                    modeConfig.pvpBotFillTimeoutSec >= 0,
            ) {
                "英雄峡谷模式配置无效: modeId=${modeConfig.modeId}"
            }
            modeId2ModeConfigMapTmp[modeConfig.modeId] = modeConfig
        }
        require(
            modeId2ModeConfigMapTmp.containsKey(MODE_BOT) &&
                modeId2ModeConfigMapTmp.containsKey(MODE_CUSTOM) &&
                modeId2ModeConfigMapTmp.containsKey(MODE_PVP_MATCH),
        ) {
            "英雄峡谷必须完整配置 3 种模式（1=快速人机, 2=好友约战, 3=5v5真人匹配）"
        }
        val sortedModeListTmp = modeConfigList.sortedWith(compareBy({ it.sortOrder }, { it.modeId }))

        val heroConfigList = tables.tbMobaHeroConfig.dataList
        require(heroConfigList.size >= 5) { "英雄峡谷至少需要配置 5 位英雄" }
        require(heroConfigList.map { it.heroId }.distinct().size == heroConfigList.size) {
            "英雄峡谷英雄配置存在重复 heroId"
        }
        val heroId2HeroConfigMapTmp = LinkedHashMap<Int, MobaHeroConfig>(heroConfigList.size)
        val roleSlot2HeroListMapTmp = LinkedHashMap<Int, MutableList<MobaHeroConfig>>()
        for (heroConfig in heroConfigList) {
            require(
                heroConfig.heroId > 0 &&
                    heroConfig.name.isNotBlank() &&
                    heroConfig.roleSlot in 1..5 &&
                    heroConfig.baseHp > 0 &&
                    heroConfig.moveSpeed > 0 &&
                    heroConfig.attackRange > 0 &&
                    heroConfig.attackIntervalMs in 200..3000,
            ) {
                "英雄峡谷英雄配置无效: heroId=${heroConfig.heroId}"
            }
            heroId2HeroConfigMapTmp[heroConfig.heroId] = heroConfig
            roleSlot2HeroListMapTmp.computeIfAbsent(heroConfig.roleSlot) { ArrayList() }.add(heroConfig)
        }
        val allHeroListTmp = heroConfigList.sortedBy { it.heroId }

        val skillConfigList = tables.tbMobaSkillConfig.dataList
        require(skillConfigList.isNotEmpty()) { "英雄峡谷技能配置表不能为空" }
        require(skillConfigList.map { it.skillId }.distinct().size == skillConfigList.size) {
            "英雄峡谷技能配置存在重复 skillId"
        }
        val skillId2SkillConfigMapTmp = LinkedHashMap<Int, MobaSkillConfig>(skillConfigList.size)
        val heroId2SkillListMapTmp = LinkedHashMap<Int, MutableList<MobaSkillConfig>>()
        for (skillConfig in skillConfigList) {
            require(
                skillConfig.skillId > 0 &&
                    heroId2HeroConfigMapTmp.containsKey(skillConfig.heroId) &&
                    skillConfig.slot in 0..3 &&
                    skillConfig.name.isNotBlank() &&
                    skillConfig.cooldownMs > 0,
            ) {
                "英雄峡谷技能配置无效: skillId=${skillConfig.skillId}"
            }
            skillId2SkillConfigMapTmp[skillConfig.skillId] = skillConfig
            heroId2SkillListMapTmp.computeIfAbsent(skillConfig.heroId) { ArrayList() }.add(skillConfig)
        }

        val itemConfigList = tables.tbMobaItemConfig.dataList
        require(itemConfigList.isNotEmpty()) { "英雄峡谷装备配置表不能为空" }
        require(itemConfigList.map { it.itemId }.distinct().size == itemConfigList.size) {
            "英雄峡谷装备配置存在重复 itemId"
        }
        val itemId2ItemConfigMapTmp = LinkedHashMap<Int, MobaItemConfig>(itemConfigList.size)
        for (itemConfig in itemConfigList) {
            require(
                itemConfig.itemId > 0 &&
                    itemConfig.name.isNotBlank() &&
                    itemConfig.price > 0,
            ) {
                "英雄峡谷装备配置无效: itemId=${itemConfig.itemId}"
            }
            itemId2ItemConfigMapTmp[itemConfig.itemId] = itemConfig
        }
        val sortedItemListTmp = itemConfigList.sortedWith(compareBy({ it.sortOrder }, { it.itemId }))

        val globalConfig = tables.tbGlobalConfig.data()
        val heroSelectSecTmp = globalConfig.mobaHeroSelectSec
        val loadTimeoutSecTmp = globalConfig.mobaLoadTimeoutSec
        val disconnectAiSecTmp = globalConfig.mobaDisconnectAiSec
        val allOfflineDestroySecTmp = globalConfig.mobaAllOfflineDestroySec
        val surrenderMinSecTmp = globalConfig.mobaSurrenderMinSec
        val suddenDeathSecTmp = globalConfig.mobaSuddenDeathSec
        val maxDurationSecTmp = globalConfig.mobaMaxDurationSec
        val taskMinDurationSecTmp = globalConfig.mobaTaskMinDurationSec
        val replayRetentionHoursTmp = globalConfig.mobaReplayRetentionHours

        require(heroSelectSecTmp in 5..120) { "英雄峡谷选人倒计时非法: $heroSelectSecTmp" }
        require(loadTimeoutSecTmp in 5..120) { "英雄峡谷加载超时非法: $loadTimeoutSecTmp" }
        require(disconnectAiSecTmp in 1..60) { "英雄峡谷断线托管延迟非法: $disconnectAiSecTmp" }
        require(allOfflineDestroySecTmp in 10..600) { "英雄峡谷全员离线销毁时长非法: $allOfflineDestroySecTmp" }
        require(surrenderMinSecTmp in 30..1200) { "英雄峡谷投降最早时间非法: $surrenderMinSecTmp" }
        require(suddenDeathSecTmp in 120..3600) { "英雄峡谷决胜时刻时间非法: $suddenDeathSecTmp" }
        require(maxDurationSecTmp > suddenDeathSecTmp) { "英雄峡谷防僵局时间必须大于决胜时刻: $maxDurationSecTmp" }
        require(taskMinDurationSecTmp in 0..600) { "英雄峡谷任务最短时长非法: $taskMinDurationSecTmp" }
        require(replayRetentionHoursTmp in 1..720) { "英雄峡谷回放保留时长非法: $replayRetentionHoursTmp" }

        modeId2ModeConfigMap = modeId2ModeConfigMapTmp
        sortedModeList = sortedModeListTmp
        heroId2HeroConfigMap = heroId2HeroConfigMapTmp
        allHeroList = allHeroListTmp
        roleSlot2HeroListMap = roleSlot2HeroListMapTmp.mapValues { (_, list) -> list.sortedBy { it.heroId } }
        skillId2SkillConfigMap = skillId2SkillConfigMapTmp
        heroId2SkillListMap = heroId2SkillListMapTmp.mapValues { (_, list) -> list.sortedBy { it.slot } }
        itemId2ItemConfigMap = itemId2ItemConfigMapTmp
        sortedItemList = sortedItemListTmp
        heroSelectSec = heroSelectSecTmp
        loadTimeoutSec = loadTimeoutSecTmp
        disconnectAiSec = disconnectAiSecTmp
        allOfflineDestroySec = allOfflineDestroySecTmp
        surrenderMinSec = surrenderMinSecTmp
        suddenDeathSec = suddenDeathSecTmp
        maxDurationSec = maxDurationSecTmp
        taskMinDurationSec = taskMinDurationSecTmp
        replayRetentionHours = replayRetentionHoursTmp
    }

    /*
     功能：按模式 ID 获取模式配置。
     */
    fun getModeConfig(modeId: Int): MobaModeConfig? {
        return modeId2ModeConfigMap[modeId]
    }

    /*
     功能：按英雄 ID 获取英雄配置。
     */
    fun getHeroConfig(heroId: Int): MobaHeroConfig? {
        return heroId2HeroConfigMap[heroId]
    }

    /*
     功能：校验英雄 ID 是否存在。
     */
    fun isValidHero(heroId: Int): Boolean {
        return heroId2HeroConfigMap.containsKey(heroId)
    }

    /*
     功能：为指定分路槽位挑选一名本队尚未选用的英雄（优先本分路推荐英雄，次选任意未用英雄）。
     */
    fun pickFallbackHeroForRole(roleSlot: Int, usedHeroIdSet: Set<Int>): Int {
        val roleCandidates = roleSlot2HeroListMap[roleSlot].orEmpty()
        for (heroConfig in roleCandidates) {
            if (heroConfig.heroId !in usedHeroIdSet) {
                return heroConfig.heroId
            }
        }
        for (heroConfig in allHeroList) {
            if (heroConfig.heroId !in usedHeroIdSet) {
                return heroConfig.heroId
            }
        }
        return allHeroList.firstOrNull()?.heroId ?: 101
    }
}
