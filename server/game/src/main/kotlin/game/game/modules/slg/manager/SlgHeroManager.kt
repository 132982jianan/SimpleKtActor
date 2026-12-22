package game.game.modules.slg.manager

import game.common.db.model.slg.SlgFormationData
import game.common.db.model.slg.SlgHeroData
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgHeroConfigModule
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.item.ItemService
import game.game.modules.player.model.Player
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
    suspend fun handleHeroUpgrade(player: Player, request: SlgHeroUpgradeReq): SlgHeroUpgradeResp {
        // 1. 校验英雄存在性、等级上限并扣除消耗的经验书
        slgCityManager.ensureInitialized(player)
        val bookCount = request.bookCount.coerceIn(1, 100)
        val hero = player.dbPlayer.slgData.heroes[request.heroId]
            ?: return SlgHeroUpgradeResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
        if (hero.level >= MAX_HERO_LEVEL) {
            return SlgHeroUpgradeResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (!itemService.costItems(player, mapOf(SlgConfigModule.ITEM_HERO_EXP_BOOK to bookCount.toLong()))) {
            return SlgHeroUpgradeResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 结算经验升级、回写英雄数据，重算战力与榜单并返回最新面板
        val updatedHero = applyExpGain(hero, bookCount * 500)
        val updatedHeroes = player.dbPlayer.slgData.heroes + (updatedHero.heroId to updatedHero)
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(heroes = updatedHeroes),
        )
        slgCityManager.recalculatePower(player)
        rankService.syncPlayerRank(player.dbPlayer)
        return SlgHeroUpgradeResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHero(slgCityManager.toHeroProto(updatedHero))
            .setAttrs(slgAttrTableManager.buildAttrPanel(player.dbPlayer))
            .build()
    }

    /*
     功能：使用传说英雄信物招募未拥有英雄或为已有英雄升星突破。
     */
    suspend fun handleHeroStarUp(player: Player, request: SlgHeroStarUpReq): SlgHeroStarUpResp {
        // 1. 校验英雄配置与星级上限，计算招募或升星所需的信物数量并扣减
        slgCityManager.ensureInitialized(player)
        if (SlgHeroConfigModule.getConfig(request.heroId) == null) {
            return SlgHeroStarUpResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
        }
        val existing = player.dbPlayer.slgData.heroes[request.heroId]
        val tokenCost = if (existing == null) {
            3L
        } else {
            if (existing.star >= MAX_HERO_STAR) {
                return SlgHeroStarUpResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
            }
            existing.star * 2L
        }
        if (!itemService.costItems(player, mapOf(SlgConfigModule.ITEM_HERO_TOKEN to tokenCost))) {
            return SlgHeroStarUpResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 新建或升星英雄并写入主档，刷新战力榜后返回最新英雄与属性面板
        val nextHero = existing?.copy(star = existing.star + 1)
            ?: SlgHeroData(heroId = request.heroId, level = 1, star = 1)
        val updatedHeroes = player.dbPlayer.slgData.heroes + (nextHero.heroId to nextHero)
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(heroes = updatedHeroes),
        )
        slgCityManager.recalculatePower(player)
        rankService.syncPlayerRank(player.dbPlayer)
        return SlgHeroStarUpResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHero(slgCityManager.toHeroProto(nextHero))
            .setAttrs(slgAttrTableManager.buildAttrPanel(player.dbPlayer))
            .build()
    }

    /*
     功能：消耗英雄信物提升英雄主动大招或被动技能等级。
     */
    suspend fun handleHeroSkillUp(player: Player, request: SlgHeroSkillUpReq): SlgHeroSkillUpResp {
        // 1. 校验英雄存在性、技能槽位与等级上限，并扣除对应数量的英雄信物
        slgCityManager.ensureInitialized(player)
        val existing = player.dbPlayer.slgData.heroes[request.heroId]
            ?: return SlgHeroSkillUpResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
        val currentSkillLv = when (request.skillSlot) {
            1 -> existing.activeSkillLv
            2 -> existing.passiveSkillLv
            else -> return SlgHeroSkillUpResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (currentSkillLv >= MAX_SKILL_LEVEL) {
            return SlgHeroSkillUpResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        if (!itemService.costItems(player, mapOf(SlgConfigModule.ITEM_HERO_TOKEN to currentSkillLv.toLong()))) {
            return SlgHeroSkillUpResp.newBuilder().setCode(ErrorCode.ItemNotEnough).build()
        }
        // 2. 提升目标技能等级、更新主档并同步战力与榜单后返回响应
        val nextHero = if (request.skillSlot == 1) {
            existing.copy(activeSkillLv = existing.activeSkillLv + 1)
        } else {
            existing.copy(passiveSkillLv = existing.passiveSkillLv + 1)
        }
        val updatedHeroes = player.dbPlayer.slgData.heroes + (nextHero.heroId to nextHero)
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(heroes = updatedHeroes),
        )
        slgCityManager.recalculatePower(player)
        rankService.syncPlayerRank(player.dbPlayer)
        return SlgHeroSkillUpResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setHero(slgCityManager.toHeroProto(nextHero))
            .setAttrs(slgAttrTableManager.buildAttrPanel(player.dbPlayer))
            .build()
    }

    /*
     功能：保存玩家的英雄带兵预设编队（支持 1~5 号槽位）。
     */
    fun handleFormationSave(player: Player, request: SlgFormationSaveReq): SlgFormationSaveResp {
        // 1. 校验槽位范围、出战英雄人数以及所有英雄均已拥有
        slgCityManager.ensureInitialized(player)
        val preset = request.preset
        val slot = preset.slotIndex
        if (slot !in 1..5 || preset.heroIdsList.isEmpty() || preset.heroIdsList.size > 3) {
            return SlgFormationSaveResp.newBuilder().setCode(ErrorCode.ErrInvalidParam).build()
        }
        val ownedHeroes = player.dbPlayer.slgData.heroes
        val distinctHeroes = preset.heroIdsList.distinct()
        if (distinctHeroes.any { it !in ownedHeroes }) {
            return SlgFormationSaveResp.newBuilder().setCode(ErrorCode.SlgHeroNotFound).build()
        }
        // 2. 清洗兵力配置并覆盖保存对应槽位的预设编队
        val cleanUnits = preset.unitId2CountMapMap.filterValues { it > 0 }
        val newFormation = SlgFormationData(
            slotIndex = slot,
            name = preset.name.trim().ifEmpty { "编队$slot" }.take(20),
            heroIds = distinctHeroes,
            unitId2CountMap = cleanUnits,
        )
        val updatedFormations = player.dbPlayer.slgData.formations + (slot to newFormation)
        player.dbPlayer = player.dbPlayer.copy(
            slgData = player.dbPlayer.slgData.copy(formations = updatedFormations),
        )
        // 3. 组装按槽位排序的全部预设列表返回给客户端
        val respBuilder = SlgFormationSaveResp.newBuilder().setCode(ErrorCode.ErrOk)
        for (item in updatedFormations.values.sortedBy { it.slotIndex }) {
            respBuilder.addPresets(
                SlgFormationPreset.newBuilder()
                    .setSlotIndex(item.slotIndex)
                    .setName(item.name)
                    .addAllHeroIds(item.heroIds)
                    .putAllUnitId2CountMap(item.unitId2CountMap)
                    .build(),
            )
        }
        return respBuilder.build()
    }

    /*
     功能：为参战英雄结算实战经验并自动升级。
     */
    fun grantBattleExp(player: Player, heroIds: List<Int>, expGain: Int) {
        // 1. 遍历参战英雄逐一累加实战经验并触发升级
        if (expGain <= 0 || heroIds.isEmpty()) {
            return
        }
        val heroesTmp = player.dbPlayer.slgData.heroes.toMutableMap()
        var changed = false
        for (heroId in heroIds) {
            val hero = heroesTmp[heroId] ?: continue
            val next = applyExpGain(hero, expGain)
            if (next != hero) {
                heroesTmp[heroId] = next
                changed = true
            }
        }
        // 2. 若任意英雄经验或等级变化则回写主档并重算战力
        if (changed) {
            player.dbPlayer = player.dbPlayer.copy(
                slgData = player.dbPlayer.slgData.copy(heroes = heroesTmp),
            )
            slgCityManager.recalculatePower(player)
        }
    }

    /*
     功能：计算编队内全部出征英雄的总带兵容量上限。
     */
    fun calculateSquadLeadCapacity(player: Player, heroIds: List<Int>): Int {
        var total = 0
        for (heroId in heroIds) {
            val hero = player.dbPlayer.slgData.heroes[heroId] ?: continue
            total += SlgHeroConfigModule.calcLeadCapacity(heroId, hero.level, hero.star)
        }
        val warHallLevel = player.dbPlayer.slgData.buildings[14]?.level ?: 1
        total += warHallLevel * 1000
        return total.coerceAtLeast(2000)
    }

    private fun applyExpGain(hero: SlgHeroData, expGain: Int): SlgHeroData {
        // 1. 累加经验并循环消耗升级阈值提升英雄等级
        var level = hero.level
        var exp = hero.exp + expGain
        while (level < MAX_HERO_LEVEL) {
            val need = level * 400
            if (exp >= need) {
                exp -= need
                level++
            } else {
                break
            }
        }
        // 2. 满级后溢出经验清零并返回更新后的英雄快照
        if (level >= MAX_HERO_LEVEL) {
            exp = 0
        }
        return hero.copy(level = level, exp = exp)
    }
}
