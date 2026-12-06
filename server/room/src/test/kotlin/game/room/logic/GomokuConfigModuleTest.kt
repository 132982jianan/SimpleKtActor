package game.room.logic

import game.common.modules.config.manager.ConfigManager
import game.common.modules.config.module.GlobalConfigModule
import game.common.modules.gomoku.config.GomokuConfigModule
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class GomokuConfigModuleTest {
    @Test
    fun `gomoku board size is loaded from common without scanning the room node`() = runBlocking {
        ConfigManager().load()
        assertEquals(GlobalConfigModule.global.boardSize, GomokuConfigModule.boardSize)
    }
}
