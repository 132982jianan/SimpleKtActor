package game.room.modules.gomoku.model

import game.proto.GomokuMoveRecord
import game.proto.GomokuPieceColor

/*
 功能：标准 15×15 无禁手五子棋棋盘数据模型与胜负判定状态机（纯内存）。
 */
class GomokuBoard(val boardSize: Int) {
    // 棋盘格子一维数组（0=空 1=黑 2=白）
    val cells: IntArray = IntArray(boardSize * boardSize)

    // 当前累计落子手数
    var totalSteps: Int = 0
        private set

    // 最后一手落子记录
    var lastMove: GomokuMoveRecord? = null
        private set

    /*
     功能：校验落子坐标是否在棋盘边界内。
     */
    fun isInBounds(x: Int, y: Int): Boolean {
        return x in 0 until boardSize && y in 0 until boardSize
    }

    /*
     功能：获取指定坐标上的棋子颜色数值。
     */
    fun getCell(x: Int, y: Int): Int {
        return cells[y * boardSize + x]
    }

    /*
     功能：检查指定坐标是否为空格。
     */
    fun isEmpty(x: Int, y: Int): Boolean {
        return getCell(x, y) == GomokuPieceColor.GomokuPieceNone.number
    }

    /*
     功能：检查棋盘是否已满盘（225 格全部落子）。
     */
    fun isFull(): Boolean {
        return totalSteps >= cells.size
    }

    /*
     功能：执行落子并记录最后一手。
     */
    fun place(x: Int, y: Int, color: GomokuPieceColor, playerId: Long, timestamp: Long): GomokuMoveRecord {
        cells[y * boardSize + x] = color.number
        totalSteps++
        val record = GomokuMoveRecord.newBuilder()
            .setStep(totalSteps)
            .setX(x)
            .setY(y)
            .setColor(color)
            .setPlayerId(playerId)
            .setTimestamp(timestamp)
            .build()
        lastMove = record
        return record
    }

    /*
     功能：判定以指定坐标为中心在横/竖/双斜四个方向上是否形成连续 5 子及以上。
     */
    fun checkWinAt(x: Int, y: Int, color: GomokuPieceColor): Boolean {
        val target = color.number
        val directions = arrayOf(
            intArrayOf(1, 0),
            intArrayOf(0, 1),
            intArrayOf(1, 1),
            intArrayOf(1, -1),
        )
        for (dir in directions) {
            val dx = dir[0]
            val dy = dir[1]
            var count = 1
            count += countDirection(x, y, dx, dy, target)
            count += countDirection(x, y, -dx, -dy, target)
            if (count >= 5) {
                return true
            }
        }
        return false
    }

    private fun countDirection(startX: Int, startY: Int, dx: Int, dy: Int, target: Int): Int {
        var count = 0
        var cx = startX + dx
        var cy = startY + dy
        while (isInBounds(cx, cy) && getCell(cx, cy) == target) {
            count++
            cx += dx
            cy += dy
        }
        return count
    }

    /*
     功能：导出当前棋盘一维整数列表供快照下发。
     */
    fun toBoardList(): List<Int> {
        return cells.toList()
    }
}
