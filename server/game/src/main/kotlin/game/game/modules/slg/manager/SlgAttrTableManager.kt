package game.game.modules.slg.manager

import game.common.db.DbPlayer
import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.modules.slg.config.SlgBuildingConfigModule
import game.common.modules.slg.config.SlgHeroConfigModule
import game.common.modules.slg.config.SlgTechConfigModule
import game.common.modules.slg.config.SlgUnitConfigModule
import game.common.service.IService
import game.common.xls.ESlgAttrType
import game.game.modules.slg.model.EnumSlgAttrSource
import game.game.modules.slg.model.SlgAttrTable
import game.proto.SlgAttrPanel
import game.proto.SlgAttrSourceEntry
import game.rpc.proto.SlgBattleAttrProto

/*
 功能：SLG 分来源属性聚合与战力计算管理器（参考 AgeOfSea AbsAttributeTable），按六大来源精确重建并生成出征冻结战斗快照。
 */
object SlgAttrTableManager : IService {
    /*
     功能：根据玩家当前建筑、科技、英雄与联盟科技构建完整的三维分来源属性表。
     */
    fun rebuildAttrTable(
        dbPlayer: DbPlayer,
        guildTechLevels: Map<Int, Int> = emptyMap(),
        kingdomBuffAttrs: Map<Int, Long> = emptyMap(),
    ): SlgAttrTable {
        val slgAttrTable = SlgAttrTable()
        val slgPlayerData = dbPlayer.slgData

        // 1. 建筑来源
        for ((buildingType, buildingData) in slgPlayerData.buildings) {
            val buildingConfig = SlgBuildingConfigModule.getConfig(buildingType, buildingData.level) ?: continue
            slgAttrTable.setEntry(buildingConfig.attrType, EnumSlgAttrSource.BUILDING, "build_$buildingType", buildingConfig.attrValue)
        }

        // 2. 学院科技来源
        for ((techId, techLevel) in slgPlayerData.techLevels) {
            if (techLevel <= 0) {
                continue
            }
            val techConfig = SlgTechConfigModule.getConfig(techId) ?: continue
            slgAttrTable.setEntry(techConfig.attrType, EnumSlgAttrSource.TECH, "tech_$techId", techConfig.attrValuePerLv * techLevel)
        }

        // 3. 英雄来源（已拥有英雄提供全局统御光环）
        for ((heroId, heroData) in slgPlayerData.heroes) {
            val heroConfig = SlgHeroConfigModule.getConfig(heroId) ?: continue
            val atkBonus = (heroConfig.baseAtk + (heroData.level - 1) * 4 + (heroData.star - 1) * 18) / 4L
            val defBonus = (heroConfig.baseDef + (heroData.level - 1) * 4 + (heroData.star - 1) * 16) / 4L
            val hpBonus = (heroConfig.baseHp + (heroData.level - 1) * 6 + (heroData.star - 1) * 20) / 4L
            slgAttrTable.setEntry(ESlgAttrType.atk, EnumSlgAttrSource.HERO, "hero_${heroId}_atk", atkBonus)
            slgAttrTable.setEntry(ESlgAttrType.def, EnumSlgAttrSource.HERO, "hero_${heroId}_def", defBonus)
            slgAttrTable.setEntry(ESlgAttrType.hp, EnumSlgAttrSource.HERO, "hero_${heroId}_hp", hpBonus)
        }

        // 4. 联盟科技来源
        for ((techId, techLevel) in guildTechLevels) {
            if (techLevel <= 0) {
                continue
            }
            val guildTechConfig = SlgTechConfigModule.getConfig(techId) ?: continue
            slgAttrTable.setEntry(guildTechConfig.attrType, EnumSlgAttrSource.ALLIANCE_TECH, "gtech_$techId", guildTechConfig.attrValuePerLv * techLevel)
        }

        // 5. 王座/领地增益来源
        for ((attrType, attrValue) in kingdomBuffAttrs) {
            slgAttrTable.setEntry(attrType, EnumSlgAttrSource.KINGDOM_BUFF, "kingdom_$attrType", attrValue)
        }

        return slgAttrTable
    }

    /*
     功能：计算玩家 SLG 综合战力（建筑 + 科技 + 英雄 + 空闲与在外部队近似战力）。
     */
    fun calculateTotalPower(dbPlayer: DbPlayer): Long {
        // 1. 累加全部内城建筑等级提供的战力
        val slgPlayerData = dbPlayer.slgData
        var totalPower = 0L

        for ((buildingType, buildingData) in slgPlayerData.buildings) {
            val buildingConfig = SlgBuildingConfigModule.getConfig(buildingType, buildingData.level)
            if (buildingConfig != null) {
                totalPower += buildingConfig.power
            }
        }

        // 2. 累加已研究学院科技战力
        for ((techId, techLevel) in slgPlayerData.techLevels) {
            val techConfig = SlgTechConfigModule.getConfig(techId)
            if (techConfig != null && techLevel > 0) {
                totalPower += techConfig.powerPerLv * techLevel
            }
        }

        // 3. 累加已拥有英雄的星级、等级与技能战力
        for ((heroId, heroData) in slgPlayerData.heroes) {
            val heroConfig = SlgHeroConfigModule.getConfig(heroId)
            if (heroConfig != null) {
                totalPower += 400L * heroData.star + 80L * heroData.level + 120L * (heroData.activeSkillLv + heroData.passiveSkillLv)
            }
        }

        // 4. 累加城内待命兵力对应的军团战力
        for ((unitId, count) in slgPlayerData.idleTroops) {
            val unitConfig = SlgUnitConfigModule.getConfig(unitId)
            if (unitConfig != null && count > 0) {
                totalPower += unitConfig.power.toLong() * count
            }
        }

        return totalPower
    }

    /*
     功能：组装客户端展示用的综合属性与战力面板 Protobuf。
     */
    fun buildAttrPanel(
        dbPlayer: DbPlayer,
        guildTechLevels: Map<Int, Int> = emptyMap(),
    ): SlgAttrPanel {
        // 1. 重建分来源属性表并计算总战力、队列上限、医院与仓库保护容量
        val slgAttrTable = rebuildAttrTable(dbPlayer, guildTechLevels)
        val totalPower = calculateTotalPower(dbPlayer)
        val marchQueueLimit = slgAttrTable.getTotal(ESlgAttrType.march_queue_limit).toInt().coerceIn(2, 5)
        val hospitalCapacity = slgAttrTable.getTotal(ESlgAttrType.hospital_cap).toInt().coerceAtLeast(5000)
        val warehouseLevel = dbPlayer.slgData.buildings[12]?.level ?: 1
        val warehouseProtectCapacity = SlgBuildingConfigModule.getConfig(12, warehouseLevel)?.protectCap ?: 20000L

        val slgAttrPanelBuilder = SlgAttrPanel.newBuilder()
            .setTotalPower(totalPower)
            .setMarchQueueLimit(marchQueueLimit)
            .setHospitalCap(hospitalCapacity)
            .setWarehouseProtectCap(warehouseProtectCapacity)

        // 2. 按属性类型排序并拆解各来源明细填入面板响应
        for (attrType in slgAttrTable.allAttrTypes().sorted()) {
            slgAttrPanelBuilder.addEntries(
                SlgAttrSourceEntry.newBuilder()
                    .setAttrType(attrType)
                    .setTotalValue(slgAttrTable.getTotal(attrType))
                    .setFromBuild(slgAttrTable.getBySource(attrType, EnumSlgAttrSource.BUILDING))
                    .setFromTech(slgAttrTable.getBySource(attrType, EnumSlgAttrSource.TECH))
                    .setFromHero(slgAttrTable.getBySource(attrType, EnumSlgAttrSource.HERO))
                    .setFromGuild(slgAttrTable.getBySource(attrType, EnumSlgAttrSource.ALLIANCE_TECH))
                    .setFromBuff(
                        slgAttrTable.getBySource(attrType, EnumSlgAttrSource.ITEM_BUFF) +
                            slgAttrTable.getBySource(attrType, EnumSlgAttrSource.KINGDOM_BUFF),
                    )
                    .build(),
            )
        }
        return slgAttrPanelBuilder.build()
    }

    /*
     功能：部队出征时将全局属性、主副将专属属性与兵种三维合并冻结为不可变战斗属性快照。
     */
    fun buildBattleAttrSnapshot(
        dbPlayer: DbPlayer,
        heroIds: List<Int>,
        unitId2CountMap: Map<Int, Int>,
        guildTechLevels: Map<Int, Int> = emptyMap(),
    ): SlgBattleAttrSnapshot {
        // 1. 重建玩家全局属性表并按出征兵力加权计算兵种基础三维
        val slgAttrTable = rebuildAttrTable(dbPlayer, guildTechLevels)

        // 按出征兵力加权计算兵种基础三维
        var totalTroops = 0L
        var weightedAtk = 0L
        var weightedDef = 0L
        var weightedHp = 0L
        for ((unitId, count) in unitId2CountMap) {
            if (count <= 0) {
                continue
            }
            val unitConfig = SlgUnitConfigModule.getConfig(unitId) ?: continue
            totalTroops += count
            weightedAtk += unitConfig.atk.toLong() * count
            weightedDef += unitConfig.def.toLong() * count
            weightedHp += unitConfig.hp.toLong() * count
        }
        val baseUnitAtk = if (totalTroops > 0) weightedAtk / totalTroops else 25L
        val baseUnitDef = if (totalTroops > 0) weightedDef / totalTroops else 20L
        val baseUnitHp = if (totalTroops > 0) weightedHp / totalTroops else 120L

        // 2. 叠加出征主副将专属三维及与主导兵种匹配的专精增伤
        // 叠加本队出征主副将专属属性与兵种专精加成
        var squadHeroAtk = 0L
        var squadHeroDef = 0L
        var squadHeroHp = 0L
        var specialtyDmgUp = 0
        val primaryClass = resolvePrimaryUnitClass(unitId2CountMap)
        for (heroId in heroIds) {
            val heroData = dbPlayer.slgData.heroes[heroId] ?: continue
            val heroConfig = SlgHeroConfigModule.getConfig(heroId) ?: continue
            squadHeroAtk += heroConfig.baseAtk + (heroData.level - 1) * 5L + (heroData.star - 1) * 20L
            squadHeroDef += heroConfig.baseDef + (heroData.level - 1) * 5L + (heroData.star - 1) * 18L
            squadHeroHp += heroConfig.baseHp + (heroData.level - 1) * 8L + (heroData.star - 1) * 25L
            if (heroConfig.specialtyClass == 0 || heroConfig.specialtyClass == primaryClass) {
                specialtyDmgUp += 600 // +6% 兵种专精增伤
            }
        }

        // 3. 合并最终三维与各项百分比加成并冻结为不可变战斗快照
        val finalAtk = (baseUnitAtk * 4L + slgAttrTable.getTotal(ESlgAttrType.atk) + squadHeroAtk).coerceAtLeast(50L)
        val finalDef = (baseUnitDef * 4L + slgAttrTable.getTotal(ESlgAttrType.def) + squadHeroDef).coerceAtLeast(50L)
        val finalHp = (baseUnitHp * 4L + slgAttrTable.getTotal(ESlgAttrType.hp) + squadHeroHp).coerceAtLeast(200L)

        return SlgBattleAttrSnapshot(
            atk = finalAtk,
            def = finalDef,
            hp = finalHp,
            marchSpeedPct = slgAttrTable.getTotal(ESlgAttrType.march_speed).toInt(),
            gatherSpeedPct = slgAttrTable.getTotal(ESlgAttrType.gather_speed).toInt(),
            loadCapPct = slgAttrTable.getTotal(ESlgAttrType.load_cap).toInt(),
            dmgUpPct = slgAttrTable.getTotal(ESlgAttrType.dmg_up).toInt() + specialtyDmgUp,
            dmgDownPct = slgAttrTable.getTotal(ESlgAttrType.dmg_down).toInt(),
            rageGainPct = slgAttrTable.getTotal(ESlgAttrType.rage_gain).toInt(),
            critRatePct = (500 + slgAttrTable.getTotal(ESlgAttrType.crit_rate).toInt()).coerceIn(0, 7500),
            critDmgPct = (15000 + slgAttrTable.getTotal(ESlgAttrType.crit_dmg).toInt()).coerceIn(12000, 30000),
        )
    }

    /*
     功能：将不可变属性快照转换为跨进程 gRPC Protobuf。
     */
    fun toProto(slgBattleAttrSnapshot: SlgBattleAttrSnapshot): SlgBattleAttrProto {
        // 1. 将冻结战斗属性快照逐字段拷贝到 gRPC Protobuf 结构
        return SlgBattleAttrProto.newBuilder()
            .setAtk(slgBattleAttrSnapshot.atk)
            .setDef(slgBattleAttrSnapshot.def)
            .setHp(slgBattleAttrSnapshot.hp)
            .setMarchSpeedPct(slgBattleAttrSnapshot.marchSpeedPct)
            .setGatherSpeedPct(slgBattleAttrSnapshot.gatherSpeedPct)
            .setLoadCapPct(slgBattleAttrSnapshot.loadCapPct)
            .setDmgUpPct(slgBattleAttrSnapshot.dmgUpPct)
            .setDmgDownPct(slgBattleAttrSnapshot.dmgDownPct)
            .setRageGainPct(slgBattleAttrSnapshot.rageGainPct)
            .setCritRatePct(slgBattleAttrSnapshot.critRatePct)
            .setCritDmgPct(slgBattleAttrSnapshot.critDmgPct)
            .build()
    }

    /*
     功能：按出征兵力占比判定编队的主导兵种类别（1步 2骑 3弓 4法）。
     */
    fun resolvePrimaryUnitClass(unitId2CountMap: Map<Int, Int>): Int {
        val class2CountMap = LinkedHashMap<Int, Int>()
        for ((unitId, count) in unitId2CountMap) {
            if (count <= 0) {
                continue
            }
            val unitConfig = SlgUnitConfigModule.getConfig(unitId) ?: continue
            class2CountMap[unitConfig.unitClass] = (class2CountMap[unitConfig.unitClass] ?: 0) + count
        }
        return class2CountMap.maxByOrNull { it.value }?.key ?: 1
    }
}
