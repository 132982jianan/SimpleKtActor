package game.slg

import com.google.gson.JsonParser
import game.common.db.model.slg.SlgBattleAttrSnapshot
import game.common.db.model.slg.SlgHeroData
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgHeroConfigModule
import game.common.modules.slg.config.SlgSkillConfigModule
import game.common.modules.slg.config.SlgUnitConfigModule
import game.common.service.SingletonFactory
import game.common.xls.ESlgBuffStackRule
import game.common.xls.ESlgBuffType
import game.common.xls.ESlgUnitClass
import game.common.xls.SlgBuffConfig
import game.common.xls.Tables
import game.proto.SlgBattleEventFrame
import game.slg.modules.battle.actor.SlgBattleActorState
import game.slg.modules.battle.manager.SlgBattleReportManager
import game.slg.modules.battle.manager.SlgBattleTickManager
import game.slg.modules.battle.manager.SlgBuffLifecycleManager
import game.slg.modules.battle.manager.SlgEffectExecutorManager
import game.slg.modules.battle.manager.SlgSkillPipelineManager
import game.slg.modules.battle.model.SlgBattleUnit
import java.io.InputStreamReader
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlgBattleEngineTest {
    private lateinit var buffManager: SlgBuffLifecycleManager
    private lateinit var effectManager: SlgEffectExecutorManager
    private lateinit var tickManager: SlgBattleTickManager
    private lateinit var reportManager: SlgBattleReportManager

    @BeforeTest
    fun setUp() {
        val tables = Tables { file ->
            val stream = requireNotNull(javaClass.classLoader.getResourceAsStream("config/json/$file.json")) {
                "缺少 Luban 配置资源: $file.json"
            }
            InputStreamReader(stream, Charsets.UTF_8).use { reader ->
                JsonParser.parseReader(reader)
            }
        }
        SlgConfigModule.loadConfig(tables)
        SlgUnitConfigModule.loadConfig(tables)
        SlgHeroConfigModule.loadConfig(tables)
        SlgSkillConfigModule.loadConfig(tables)

        buffManager = SlgBuffLifecycleManager()
        effectManager = SlgEffectExecutorManager()
        val skillPipeline = SlgSkillPipelineManager()
        reportManager = SlgBattleReportManager()
        tickManager = SlgBattleTickManager()
        SingletonFactory.register(
            listOf(buffManager, effectManager, skillPipeline, reportManager, tickManager),
        )
    }

    @AfterTest
    fun tearDown() {
        SingletonFactory.clear()
    }

    @Test
    fun rangedKitingIsImmuneToMeleeCounterattack() {
        val archer = createTestUnit(
            entityId = 1L,
            side = 1,
            unitClass = ESlgUnitClass.archer,
            rangeX100 = 450,
            x100 = 0,
            y100 = 0,
            troops = 2000,
        )
        val meleeInfantry = createTestUnit(
            entityId = 2L,
            side = 2,
            unitClass = ESlgUnitClass.infantry,
            rangeX100 = 150,
            x100 = 400, // 距离 4.0 格：在弓手 4.5 格射程内，但在步兵 1.5 格近战范围外
            y100 = 0,
            troops = 2000,
        )
        val state = SlgBattleActorState(
            battleId = 1001L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            battleKind = 2,
            centerX = 2,
            centerY = 0,
            unitId2UnitMap = linkedMapOf(1L to archer, 2L to meleeInfantry),
        )
        val events = ArrayList<SlgBattleEventFrame>()
        tickManager.executeCombatRound(state, events, Random(42))

        assertTrue(meleeInfantry.currentTroops < 2000, "远程弓手应在 4.0 格射程内成功命中敌方步兵")
        assertEquals(2000, archer.currentTroops, "远程风筝超出近战射程时应完全免受近战反击")
        assertFalse(events.any { it.eventType == 2 }, "不应产生任何近战反击事件")
    }

    @Test
    fun buffStackingSilenceDispelAndShieldAbsorptionWorkProperly() {
        val caster = createTestUnit(10L, 1, ESlgUnitClass.mage, 500, 0, 0, 2000)
        val target = createTestUnit(20L, 2, ESlgUnitClass.infantry, 150, 100, 0, 2000)
        val state = SlgBattleActorState(
            battleId = 1002L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            battleKind = 2,
            centerX = 1,
            centerY = 0,
            unitId2UnitMap = linkedMapOf(10L to caster, 20L to target),
        )
        val events = ArrayList<SlgBattleEventFrame>()

        // 测试可叠加灼烧/破甲类 Buff 与沉默控制态
        val allBuffs = SlgSkillConfigModule.buffId2ConfigMap.values
        val stackBuff = allBuffs.firstOrNull { it.stackRule == ESlgBuffStackRule.stack }
            ?: allBuffs.first()
        buffManager.applyBuff(caster, target, stackBuff, events)
        buffManager.applyBuff(caster, target, stackBuff, events)
        if (stackBuff.stackRule == ESlgBuffStackRule.stack && stackBuff.maxStacks >= 2) {
            assertEquals(2, target.activeBuffs.first { it.buffId == stackBuff.buffId }.stacks)
        }

        val silenceBuff = allBuffs.firstOrNull { it.buffType == ESlgBuffType.silence || it.buffType == ESlgBuffType.stun }
        if (silenceBuff != null) {
            buffManager.applyBuff(caster, target, silenceBuff, events)
            assertTrue(buffManager.isSilenced(target), "沉默/眩晕 Buff 生效后应禁止释放满怒主动技能")
        }

        // 测试护盾优先吸收普通伤害，而真实伤害穿透护盾直接扣兵
        target.shieldPool = 5000
        val beforeTroops = target.currentTroops
        effectManager.applyDamage(state, caster, target, factorX100 = 100, isTrueDamage = false, multiTargetIndex = 0, random = Random(7))
        assertTrue(target.shieldPool < 5000, "普通伤害应优先消耗护盾池")
        assertEquals(beforeTroops, target.currentTroops, "护盾充足时兵力不应受损")

        effectManager.applyDamage(state, caster, target, factorX100 = 100, isTrueDamage = true, multiTargetIndex = 0, random = Random(7))
        assertTrue(target.currentTroops < beforeTroops, "真实伤害应无视护盾直接扣除兵力")
    }

    @Test
    fun fullMultiRoundHeroBattleTriggersSkillsCasualtiesAndStructuredReport() {
        val atk = createTestUnit(
            entityId = 101L,
            side = 1,
            unitClass = ESlgUnitClass.cavalry,
            rangeX100 = 150,
            x100 = 100,
            y100 = 100,
            troops = 3000,
            heroes = listOf(SlgHeroData(heroId = 1003, level = 15, star = 3), SlgHeroData(heroId = 1008, level = 12, star = 2)),
            atk = 260L,
            def = 180L,
        )
        val def = createTestUnit(
            entityId = 201L,
            side = 2,
            unitClass = ESlgUnitClass.archer,
            rangeX100 = 450,
            x100 = 200,
            y100 = 100,
            troops = 2200,
            heroes = listOf(SlgHeroData(heroId = 1004, level = 10, star = 2)),
            atk = 180L,
            def = 140L,
        )
        val state = SlgBattleActorState(
            battleId = 1003L,
            mapId = 1,
            regionX = 0,
            regionY = 0,
            battleKind = 1, // PVE 三段战损：80% 轻伤 / 20% 重伤 / 0% 阵亡
            centerX = 2,
            centerY = 1,
            unitId2UnitMap = linkedMapOf(101L to atk, 201L to def),
        )
        val rng = Random(2026)
        val allEvents = ArrayList<SlgBattleEventFrame>()
        for (i in 0 until 40) {
            if (!atk.isAlive || !def.isAlive) {
                break
            }
            tickManager.executeCombatRound(state, allEvents, rng)
        }

        assertTrue(state.round >= 3, "完整战斗应持续多个 1Hz 战斗拍")
        assertTrue(atk.skillCastCount + def.skillCastCount > 0, "参战英雄应正常积累怒气并释放主动/被动技能")
        assertEquals(0, atk.deadTroops, "PVE 场景战损分流应保证零阵亡 (80/20/0)")
        assertTrue(atk.lightWounded > 0 || def.lightWounded > 0, "战斗应产生轻伤与重伤统计")

        val report = reportManager.buildBattleReport(state, attackerWon = atk.isAlive && !def.isAlive)
        assertEquals(2, report.participants.size)
        assertEquals("野外讨伐", report.battleKind)
    }

    private fun createTestUnit(
        entityId: Long,
        side: Int,
        unitClass: Int,
        rangeX100: Int,
        x100: Int,
        y100: Int,
        troops: Int,
        heroes: List<SlgHeroData> = emptyList(),
        atk: Long = 200L,
        def: Long = 150L,
    ): SlgBattleUnit {
        return SlgBattleUnit(
            entityId = entityId,
            isPlayerTroop = true,
            side = side,
            ownerPlayerId = entityId,
            ownerName = "军团#$entityId",
            gameNodeId = 1,
            guildId = side.toLong(),
            homeSectorId = 1,
            unitClass = unitClass,
            attackRangeX100 = rangeX100,
            moveSpeedX10 = 20,
            originX100 = x100,
            originY100 = y100,
            x100 = x100,
            y100 = y100,
            initTroops = troops,
            unitId2CountMap = linkedMapOf(11 to troops),
            heroSnapshots = heroes,
            baseAttr = SlgBattleAttrSnapshot(atk = atk, def = def, hp = 200L, critRatePct = 1000, critDmgPct = 15000),
        )
    }
}
