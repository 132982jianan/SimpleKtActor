package game.room.logic

import game.common.modules.config.manager.ConfigManager
import game.common.modules.config.module.GlobalConfigModule
import game.common.modules.room.config.RoomConfigModule
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class RoomConfigModuleTest {
    @Test
    fun `room board size is loaded from common without scanning the room node`() = runBlocking {
        ConfigManager().load()
        assertEquals(GlobalConfigModule.global.boardSize, RoomConfigModule.boardSize)
    }
}
