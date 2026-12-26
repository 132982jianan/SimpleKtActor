package game.game.modules.slg.manager

import game.common.db.model.slg.SlgFormationData
import game.common.db.model.slg.SlgHeroData
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgHeroConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.item.ItemService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.rank.RankService
import game.proto.ErrorCode
import game.proto.SlgFormationPreset
import game.proto.SlgFormationSaveReq
import game.proto.SlgFormationSaveResp
import game.proto.SlgHeroSkillUpReq
import game.proto.SlgHeroSkillUpResp
import game.proto.SlgHeroStarUpReq
import game.proto.SlgHeroStarUpResp
import game.proto.SlgHeroUpgradeReq
import game.proto.SlgHeroUpgradeResp

/*
 功能：SLG 英雄招募、升级、升星、技能升级、实战共享经验与带兵预设编队管理器。
 */
object SlgHeroManager : IService {
    private const val MAX_HERO_LEVEL = 60
    private const val MAX_HERO_STAR = 5
    private const val MAX_SKILL_LEVEL = 5

    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    private val rankService: RankService
        get() = SingletonFactory.getInst(RankService::class.java)

    private val slgCityManager: SlgCityManager
        get() = SingletonFactory.getInst(SlgCityManager::class.java)

    private val slgAttrTableManager: SlgAttrTableManager
        get() = SingletonFactory.getInst(SlgAttrTableManager::class.java)

    /*
     功能：消耗英雄经验书提升英雄等级与统帅带兵上限。
     */
    suspend fun handleHeroUpgrade(playerActor: PlayerActor, slgHeroUpgradeReq: SlgHeroUpgradeReq): SlgHeroUpgradeResp {
        // 1. 校验英雄存在性、等级上限并扣除消耗的经验书
        val playerActorState = playerActor.state
        slgCityManager.ensureInitialized(playerActorState)
        val bookCount = slgHeroUpgradeReq.bookCount.coerceIn(1, 100)
        val heroData = playerActorState.dbPlayer.slgData.heroes[slgHeroUpgradeReq.heroId]
            ?: return SlgHeroUpgradeResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
        if (heroData.level >= MAX_HERO_LEVEL) {
            return SlgHeroUpgradeResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (!itemService.costItems(playerActorState, mapOf(SlgConfigModule.ITEM_HERO_EXP_BOOK to bookCount.toLong()))) {
            return SlgHeroUpgradeResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 结算经验升级、回写英雄数据，重算战力与榜单并返回最新面板
        val updatedHero = applyExpGain(heroData, bookCount * 500)
        val updatedHeroes = playerActorState.dbPlayer.slgData.heroes + (updatedHero.heroId to updatedHero)
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(heroes = updatedHeroes),
        )
        slgCityManager.recalculatePower(playerActorState)
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        return SlgHeroUpgradeResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHero(slgCityManager.toHeroProto(updatedHero))
            .setAttrs(slgAttrTableManager.buildAttrPanel(playerActorState.dbPlayer))
            .build()
    }

    /*
     功能：使用传说英雄信物招募未拥有英雄或为已有英雄升星突破。
     */
    suspend fun handleHeroStarUp(playerActor: PlayerActor, slgHeroStarUpReq: SlgHeroStarUpReq): SlgHeroStarUpResp {
        // 1. 校验英雄配置与星级上限，计算招募或升星所需的信物数量并扣减
        val playerActorState = playerActor.state
        slgCityManager.ensureInitialized(playerActorState)
        if (SlgHeroConfigModule.getConfig(slgHeroStarUpReq.heroId) == null) {
            return SlgHeroStarUpResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
        }
        val existingHero = playerActorState.dbPlayer.slgData.heroes[slgHeroStarUpReq.heroId]
        val tokenCost = if (existingHero == null) {
            3L
        } else {
            if (existingHero.star >= MAX_HERO_STAR) {
                return SlgHeroStarUpResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
            }
            existingHero.star * 2L
        }
        if (!itemService.costItems(playerActorState, mapOf(SlgConfigModule.ITEM_HERO_TOKEN to tokenCost))) {
            return SlgHeroStarUpResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 新建或升星英雄并写入主档，刷新战力榜后返回最新英雄与属性面板
        val nextHero = existingHero?.copy(star = existingHero.star + 1)
            ?: SlgHeroData(heroId = slgHeroStarUpReq.heroId, level = 1, star = 1)
        val updatedHeroes = playerActorState.dbPlayer.slgData.heroes + (nextHero.heroId to nextHero)
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(heroes = updatedHeroes),
        )
        slgCityManager.recalculatePower(playerActorState)
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        return SlgHeroStarUpResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHero(slgCityManager.toHeroProto(nextHero))
            .setAttrs(slgAttrTableManager.buildAttrPanel(playerActorState.dbPlayer))
            .build()
    }

    /*
     功能：消耗英雄信物提升英雄主动大招或被动技能等级。
     */
    suspend fun handleHeroSkillUp(playerActor: PlayerActor, slgHeroSkillUpReq: SlgHeroSkillUpReq): SlgHeroSkillUpResp {
        // 1. 校验英雄存在性、技能槽位与等级上限，并扣除对应数量的英雄信物
        val playerActorState = playerActor.state
        slgCityManager.ensureInitialized(playerActorState)
        val existingHero = playerActorState.dbPlayer.slgData.heroes[slgHeroSkillUpReq.heroId]
            ?: return SlgHeroSkillUpResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
        val currentSkillLevel = when (slgHeroSkillUpReq.skillSlot) {
            1 -> existingHero.activeSkillLv
            2 -> existingHero.passiveSkillLv
            else -> return SlgHeroSkillUpResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (currentSkillLevel >= MAX_SKILL_LEVEL) {
            return SlgHeroSkillUpResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (!itemService.costItems(playerActorState, mapOf(SlgConfigModule.ITEM_HERO_TOKEN to currentSkillLevel.toLong()))) {
            return SlgHeroSkillUpResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 提升目标技能等级、更新主档并同步战力与榜单后返回响应
        val nextHero = if (slgHeroSkillUpReq.skillSlot == 1) {
            existingHero.copy(activeSkillLv = existingHero.activeSkillLv + 1)
        } else {
            existingHero.copy(passiveSkillLv = existingHero.passiveSkillLv + 1)
        }
        val updatedHeroes = playerActorState.dbPlayer.slgData.heroes + (nextHero.heroId to nextHero)
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(heroes = updatedHeroes),
        )
        slgCityManager.recalculatePower(playerActorState)
        rankService.syncPlayerRank(playerActorState.dbPlayer)
        return SlgHeroSkillUpResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHero(slgCityManager.toHeroProto(nextHero))
            .setAttrs(slgAttrTableManager.buildAttrPanel(playerActorState.dbPlayer))
            .build()
    }

    /*
     功能：保存玩家的英雄带兵预设编队（支持 1~5 号槽位）。
     */
    fun handleFormationSave(playerActor: PlayerActor, slgFormationSaveReq: SlgFormationSaveReq): SlgFormationSaveResp {
        // 1. 校验槽位范围、出战英雄人数以及所有英雄均已拥有
        val playerActorState = playerActor.state
        slgCityManager.ensureInitialized(playerActorState)
        val formationPreset = slgFormationSaveReq.preset
        val slotIndex = formationPreset.slotIndex
        if (slotIndex !in 1..5 || formationPreset.heroIdsList.isEmpty() || formationPreset.heroIdsList.size > 3) {
            return SlgFormationSaveResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        val ownedHeroes = playerActorState.dbPlayer.slgData.heroes
        val distinctHeroes = formationPreset.heroIdsList.distinct()
        if (distinctHeroes.any { it !in ownedHeroes }) {
            return SlgFormationSaveResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
        }
        // 2. 清洗兵力配置并覆盖保存对应槽位的预设编队
        val cleanUnits = formationPreset.unitId2CountMapMap.filterValues { it > 0 }
        val newFormation = SlgFormationData(
            slotIndex = slotIndex,
            name = formationPreset.name.trim().ifEmpty { "编队$slotIndex" }.take(20),
            heroIds = distinctHeroes,
            unitId2CountMap = cleanUnits,
        )
        val updatedFormations = playerActorState.dbPlayer.slgData.formations + (slotIndex to newFormation)
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            slgData = playerActorState.dbPlayer.slgData.copy(formations = updatedFormations),
        )
        // 3. 组装按槽位排序的全部预设列表返回给客户端
        val responseBuilder = SlgFormationSaveResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (formation in updatedFormations.values.sortedBy { it.slotIndex }) {
            responseBuilder.addPresets(
                SlgFormationPreset.newBuilder()
                    .setSlotIndex(formation.slotIndex)
                    .setName(formation.name)
                    .addAllHeroIds(formation.heroIds)
                    .putAllUnitId2CountMap(formation.unitId2CountMap)
                    .build(),
            )
        }
        return responseBuilder.build()
    }

    /*
     功能：为参战英雄结算实战经验并自动升级。
     */
    fun grantBattleExp(playerActorState: PlayerActorState, heroIds: List<Int>, expGain: Int) {
        // 1. 遍历参战英雄逐一累加实战经验并触发升级
        if (expGain <= 0 || heroIds.isEmpty()) {
            return
        }
        val updatedHeroes = playerActorState.dbPlayer.slgData.heroes.toMutableMap()
        var changed = false
        for (heroId in heroIds) {
            val heroData = updatedHeroes[heroId] ?: continue
            val updatedHero = applyExpGain(heroData, expGain)
            if (updatedHero != heroData) {
                updatedHeroes[heroId] = updatedHero
                changed = true
            }
        }
        // 2. 若任意英雄经验或等级变化则回写主档并重算战力
        if (changed) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
                slgData = playerActorState.dbPlayer.slgData.copy(heroes = updatedHeroes),
            )
            slgCityManager.recalculatePower(playerActorState)
        }
    }

    /*
     功能：计算编队内全部出征英雄的总带兵容量上限。
     */
    fun calculateSquadLeadCapacity(playerActorState: PlayerActorState, heroIds: List<Int>): Int {
        var totalCapacity = 0
        for (heroId in heroIds) {
            val heroData = playerActorState.dbPlayer.slgData.heroes[heroId] ?: continue
            totalCapacity += SlgHeroConfigModule.calcLeadCapacity(heroId, heroData.level, heroData.star)
        }
        val warHallLevel = playerActorState.dbPlayer.slgData.buildings[14]?.level ?: 1
        totalCapacity += warHallLevel * 1000
        return totalCapacity.coerceAtLeast(2000)
    }

    private fun applyExpGain(heroData: SlgHeroData, expGain: Int): SlgHeroData {
        // 1. 累加经验并循环消耗升级阈值提升英雄等级
        var level = heroData.level
        var exp = heroData.exp + expGain
        while (level < MAX_HERO_LEVEL) {
            val requiredExp = level * 400
            if (exp >= requiredExp) {
                exp -= requiredExp
                level++
            } else {
                break
            }
        }
        // 2. 满级后溢出经验清零并返回更新后的英雄快照
        if (level >= MAX_HERO_LEVEL) {
            exp = 0
        }
        return heroData.copy(level = level, exp = exp)
    }
}
