package game.game.modules.slg

import com.google.gson.JsonParser
import game.common.modules.slg.config.SlgBuildingConfigModule
import game.common.modules.slg.config.SlgConfigModule
import game.common.modules.slg.config.SlgHeroConfigModule
import game.common.modules.slg.config.SlgTechConfigModule
import game.common.modules.slg.config.SlgUnitConfigModule
import game.common.xls.ESlgAttrType
import game.common.xls.ESlgUnitClass
import game.common.xls.Tables
import game.game.modules.slg.model.EnumSlgAttrSource
import game.game.modules.slg.model.SlgAttrTable
import java.io.InputStreamReader
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SlgCityAndAttrTest {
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
        SlgBuildingConfigModule.loadConfig(tables)
        SlgTechConfigModule.loadConfig(tables)
        SlgUnitConfigModule.loadConfig(tables)
        SlgHeroConfigModule.loadConfig(tables)
    }

    @Test
    fun attrTableSupportsMonotonicSourceUpdateAndZeroResidue() {
        val table = SlgAttrTable()
        table.setEntry(ESlgAttrType.atk, EnumSlgAttrSource.BUILDING, "b1", 100L)
        table.setEntry(ESlgAttrType.def, EnumSlgAttrSource.BUILDING, "b1", 80L)
        table.setEntry(ESlgAttrType.atk, EnumSlgAttrSource.TECH, "t1", 50L)
        table.setEntry(ESlgAttrType.march_speed, EnumSlgAttrSource.TECH, "t2", 1200L)
        table.setEntry(ESlgAttrType.atk, EnumSlgAttrSource.HERO, "h1001", 200L)
        table.setEntry(ESlgAttrType.dmg_up, EnumSlgAttrSource.HERO, "h1001", 500L)

        assertEquals(350L, table.getTotal(ESlgAttrType.atk))
        assertEquals(80L, table.getTotal(ESlgAttrType.def))
        assertEquals(1200L, table.getTotal(ESlgAttrType.march_speed))
        assertEquals(500L, table.getTotal(ESlgAttrType.dmg_up))

        // 覆盖替换同一来源不得残留旧加成
        table.clearSource(EnumSlgAttrSource.HERO)
        table.setEntry(ESlgAttrType.atk, EnumSlgAttrSource.HERO, "h1001", 120L)
        assertEquals(270L, table.getTotal(ESlgAttrType.atk))
        assertEquals(0L, table.getTotal(ESlgAttrType.dmg_up))

        // 清空来源应精确归零该来源贡献
        table.clearSource(EnumSlgAttrSource.TECH)
        assertEquals(220L, table.getTotal(ESlgAttrType.atk))
        assertEquals(0L, table.getTotal(ESlgAttrType.march_speed))
    }

    @Test
    fun heroLeadCapacityAndUnitClassCounterFollowConfigRules() {
        val lv1Cap = SlgHeroConfigModule.calcLeadCapacity(1001, level = 1, star = 1)
        val lv10Cap = SlgHeroConfigModule.calcLeadCapacity(1001, level = 10, star = 3)
        assertTrue(lv10Cap > lv1Cap, "英雄升级升星后带兵容量应严格提升")

        assertEquals(11500, SlgUnitConfigModule.counterMultiplierBp(ESlgUnitClass.infantry, ESlgUnitClass.cavalry))
        assertEquals(11500, SlgUnitConfigModule.counterMultiplierBp(ESlgUnitClass.cavalry, ESlgUnitClass.archer))
        assertEquals(11500, SlgUnitConfigModule.counterMultiplierBp(ESlgUnitClass.cavalry, ESlgUnitClass.mage))
        assertEquals(11500, SlgUnitConfigModule.counterMultiplierBp(ESlgUnitClass.archer, ESlgUnitClass.infantry))
        assertEquals(11500, SlgUnitConfigModule.counterMultiplierBp(ESlgUnitClass.mage, ESlgUnitClass.infantry))
        assertEquals(10000, SlgUnitConfigModule.counterMultiplierBp(ESlgUnitClass.infantry, ESlgUnitClass.infantry))
    }
}
