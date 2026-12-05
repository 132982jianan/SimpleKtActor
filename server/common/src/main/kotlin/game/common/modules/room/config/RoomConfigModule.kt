package game.common.modules.room.config

import game.common.modules.config.model.IConfigModule
import game.common.xls.Tables

object RoomConfigModule : IConfigModule {
    // 五子棋棋盘边长
    @Volatile
    var boardSize: Int = 0
        private set

    override fun loadConfig(tables: Tables) {
        val boardSizeTmp = tables.tbGlobalConfig.boardSize
        require(boardSizeTmp > 0) { "棋盘边长必须大于零" }
        boardSize = boardSizeTmp
    }
}
