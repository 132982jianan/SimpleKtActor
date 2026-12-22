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
        val table = SlgAttrTable()
        val slg = dbPlayer.slgData

        // 1. 建筑来源
        for ((buildingType, buildingData) in slg.buildings) {
            val cfg = SlgBuildingConfigModule.getConfig(buildingType, buildingData.level) ?: continue
            table.setEntry(cfg.attrType, EnumSlgAttrSource.BUILDING, "build_$buildingType", cfg.attrValue)
        }

        // 2. 学院科技来源
        for ((techId, techLevel) in slg.techLevels) {
            if (techLevel <= 0) {
                continue
            }
            val cfg = SlgTechConfigModule.getConfig(techId) ?: continue
            table.setEntry(cfg.attrType, EnumSlgAttrSource.TECH, "tech_$techId", cfg.attrValuePerLv * techLevel)
        }

        // 3. 英雄来源（已拥有英雄提供全局统御光环）
        for ((heroId, heroData) in slg.heroes) {
            val cfg = SlgHeroConfigModule.getConfig(heroId) ?: continue
            val atkBonus = (cfg.baseAtk + (heroData.level - 1) * 4 + (heroData.star - 1) * 18) / 4L
            val defBonus = (cfg.baseDef + (heroData.level - 1) * 4 + (heroData.star - 1) * 16) / 4L
            val hpBonus = (cfg.baseHp + (heroData.level - 1) * 6 + (heroData.star - 1) * 20) / 4L
            table.setEntry(ESlgAttrType.atk, EnumSlgAttrSource.HERO, "hero_${heroId}_atk", atkBonus)
            table.setEntry(ESlgAttrType.def, EnumSlgAttrSource.HERO, "hero_${heroId}_def", defBonus)
            table.setEntry(ESlgAttrType.hp, EnumSlgAttrSource.HERO, "hero_${heroId}_hp", hpBonus)
        }

        // 4. 联盟科技来源
        for ((techId, techLevel) in guildTechLevels) {
            if (techLevel <= 0) {
                continue
            }
            val cfg = SlgTechConfigModule.getConfig(techId) ?: continue
            table.setEntry(cfg.attrType, EnumSlgAttrSource.ALLIANCE_TECH, "gtech_$techId", cfg.attrValuePerLv * techLevel)
        }

        // 5. 王座/领地增益来源
        for ((attrType, value) in kingdomBuffAttrs) {
            table.setEntry(attrType, EnumSlgAttrSource.KINGDOM_BUFF, "kingdom_$attrType", value)
        }

        return table
    }

    /*
     功能：计算玩家 SLG 综合战力（建筑 + 科技 + 英雄 + 空闲与在外部队近似战力）。
     */
    fun calculateTotalPower(dbPlayer: DbPlayer): Long {
        // 1. 累加全部内城建筑等级提供的战力
        val slg = dbPlayer.slgData
        var power = 0L

        for ((buildingType, buildingData) in slg.buildings) {
            val cfg = SlgBuildingConfigModule.getConfig(buildingType, buildingData.level)
            if (cfg != null) {
                power += cfg.power
            }
        }

        // 2. 累加已研究学院科技战力
        for ((techId, level) in slg.techLevels) {
            val cfg = SlgTechConfigModule.getConfig(techId)
            if (cfg != null && level > 0) {
                power += cfg.powerPerLv * level
            }
        }

        // 3. 累加已拥有英雄的星级、等级与技能战力
        for ((heroId, heroData) in slg.heroes) {
            val cfg = SlgHeroConfigModule.getConfig(heroId)
            if (cfg != null) {
                power += 400L * heroData.star + 80L * heroData.level + 120L * (heroData.activeSkillLv + heroData.passiveSkillLv)
            }
        }

        // 4. 累加城内待命兵力对应的军团战力
        for ((unitId, count) in slg.idleTroops) {
            val cfg = SlgUnitConfigModule.getConfig(unitId)
            if (cfg != null && count > 0) {
                power += cfg.power.toLong() * count
            }
        }

        return power
    }

    /*
     功能：组装客户端展示用的综合属性与战力面板 Protobuf。
     */
    fun buildAttrPanel(
        dbPlayer: DbPlayer,
        guildTechLevels: Map<Int, Int> = emptyMap(),
    ): SlgAttrPanel {
        // 1. 重建分来源属性表并计算总战力、队列上限、医院与仓库保护容量
        val table = rebuildAttrTable(dbPlayer, guildTechLevels)
        val totalPower = calculateTotalPower(dbPlayer)
        val marchQueueLimit = table.getTotal(ESlgAttrType.march_queue_limit).toInt().coerceIn(2, 5)
        val hospitalCap = table.getTotal(ESlgAttrType.hospital_cap).toInt().coerceAtLeast(5000)
        val warehouseLevel = dbPlayer.slgData.buildings[12]?.level ?: 1
        val warehouseProtectCap = SlgBuildingConfigModule.getConfig(12, warehouseLevel)?.protectCap ?: 20000L

        val builder = SlgAttrPanel.newBuilder()
            .setTotalPower(totalPower)
            .setMarchQueueLimit(marchQueueLimit)
            .setHospitalCap(hospitalCap)
            .setWarehouseProtectCap(warehouseProtectCap)

        // 2. 按属性类型排序并拆解各来源明细填入面板响应
        for (attrType in table.allAttrTypes().sorted()) {
            builder.addEntries(
                SlgAttrSourceEntry.newBuilder()
                    .setAttrType(attrType)
                    .setTotalValue(table.getTotal(attrType))
                    .setFromBuild(table.getBySource(attrType, EnumSlgAttrSource.BUILDING))
                    .setFromTech(table.getBySource(attrType, EnumSlgAttrSource.TECH))
                    .setFromHero(table.getBySource(attrType, EnumSlgAttrSource.HERO))
                    .setFromGuild(table.getBySource(attrType, EnumSlgAttrSource.ALLIANCE_TECH))
                    .setFromBuff(
                        table.getBySource(attrType, EnumSlgAttrSource.ITEM_BUFF) +
                            table.getBySource(attrType, EnumSlgAttrSource.KINGDOM_BUFF),
                    )
                    .build(),
            )
        }
        return builder.build()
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
        val table = rebuildAttrTable(dbPlayer, guildTechLevels)

        // 按出征兵力加权计算兵种基础三维
        var totalTroops = 0L
        var weightedAtk = 0L
        var weightedDef = 0L
        var weightedHp = 0L
        for ((unitId, count) in unitId2CountMap) {
            if (count <= 0) {
                continue
            }
            val unitCfg = SlgUnitConfigModule.getConfig(unitId) ?: continue
            totalTroops += count
            weightedAtk += unitCfg.atk.toLong() * count
            weightedDef += unitCfg.def.toLong() * count
            weightedHp += unitCfg.hp.toLong() * count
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
            val heroCfg = SlgHeroConfigModule.getConfig(heroId) ?: continue
            squadHeroAtk += heroCfg.baseAtk + (heroData.level - 1) * 5L + (heroData.star - 1) * 20L
            squadHeroDef += heroCfg.baseDef + (heroData.level - 1) * 5L + (heroData.star - 1) * 18L
            squadHeroHp += heroCfg.baseHp + (heroData.level - 1) * 8L + (heroData.star - 1) * 25L
            if (heroCfg.specialtyClass == 0 || heroCfg.specialtyClass == primaryClass) {
                specialtyDmgUp += 600 // +6% 兵种专精增伤
            }
        }

        // 3. 合并最终三维与各项百分比加成并冻结为不可变战斗快照
        val finalAtk = (baseUnitAtk * 4L + table.getTotal(ESlgAttrType.atk) + squadHeroAtk).coerceAtLeast(50L)
        val finalDef = (baseUnitDef * 4L + table.getTotal(ESlgAttrType.def) + squadHeroDef).coerceAtLeast(50L)
        val finalHp = (baseUnitHp * 4L + table.getTotal(ESlgAttrType.hp) + squadHeroHp).coerceAtLeast(200L)

        return SlgBattleAttrSnapshot(
            atk = finalAtk,
            def = finalDef,
            hp = finalHp,
            marchSpeedPct = table.getTotal(ESlgAttrType.march_speed).toInt(),
            gatherSpeedPct = table.getTotal(ESlgAttrType.gather_speed).toInt(),
            loadCapPct = table.getTotal(ESlgAttrType.load_cap).toInt(),
            dmgUpPct = table.getTotal(ESlgAttrType.dmg_up).toInt() + specialtyDmgUp,
            dmgDownPct = table.getTotal(ESlgAttrType.dmg_down).toInt(),
            rageGainPct = table.getTotal(ESlgAttrType.rage_gain).toInt(),
            critRatePct = (500 + table.getTotal(ESlgAttrType.crit_rate).toInt()).coerceIn(0, 7500),
            critDmgPct = (15000 + table.getTotal(ESlgAttrType.crit_dmg).toInt()).coerceIn(12000, 30000),
        )
    }

    /*
     功能：将不可变属性快照转换为跨进程 gRPC Protobuf。
     */
    fun toProto(snapshot: SlgBattleAttrSnapshot): SlgBattleAttrProto {
        // 1. 将冻结战斗属性快照逐字段拷贝到 gRPC Protobuf 结构
        return SlgBattleAttrProto.newBuilder()
            .setAtk(snapshot.atk)
            .setDef(snapshot.def)
            .setHp(snapshot.hp)
            .setMarchSpeedPct(snapshot.marchSpeedPct)
            .setGatherSpeedPct(snapshot.gatherSpeedPct)
            .setLoadCapPct(snapshot.loadCapPct)
            .setDmgUpPct(snapshot.dmgUpPct)
            .setDmgDownPct(snapshot.dmgDownPct)
            .setRageGainPct(snapshot.rageGainPct)
            .setCritRatePct(snapshot.critRatePct)
            .setCritDmgPct(snapshot.critDmgPct)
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
            val cfg = SlgUnitConfigModule.getConfig(unitId) ?: continue
            class2CountMap[cfg.unitClass] = (class2CountMap[cfg.unitClass] ?: 0) + count
        }
        return class2CountMap.maxByOrNull { it.value }?.key ?: 1
    }
}
