package game.room.logic

import game.proto.GomokuPieceColor
import game.room.modules.gomoku.model.GomokuBoard
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 15×15 无禁手五子棋胜负判定与边界检查单元测试。
 */
class GomokuBoardTest {
    @Test
    fun `horizontal five in a row wins`() {
        val board = GomokuBoard(15)
        for (x in 3..6) {
            board.place(x, 7, GomokuPieceColor.GomokuPieceBlack, 1L, 1000L + x)
            assertFalse(board.checkWinAt(x, 7, GomokuPieceColor.GomokuPieceBlack))
        }
        board.place(7, 7, GomokuPieceColor.GomokuPieceBlack, 1L, 2000L)
        assertTrue(board.checkWinAt(7, 7, GomokuPieceColor.GomokuPieceBlack))
    }

    @Test
    fun `diagonal five in a row wins`() {
        val board = GomokuBoard(15)
        for (i in 0..3) {
            board.place(2 + i, 2 + i, GomokuPieceColor.GomokuPieceWhite, 2L, 1000L + i)
            assertFalse(board.checkWinAt(2 + i, 2 + i, GomokuPieceColor.GomokuPieceWhite))
        }
        board.place(6, 6, GomokuPieceColor.GomokuPieceWhite, 2L, 2000L)
        assertTrue(board.checkWinAt(6, 6, GomokuPieceColor.GomokuPieceWhite))
    }

    @Test
    fun `anti-diagonal and bounds checks`() {
        val board = GomokuBoard(15)
        assertFalse(board.isInBounds(-1, 0))
        assertFalse(board.isInBounds(15, 0))
        assertTrue(board.isInBounds(0, 14))
        for (i in 0..4) {
            board.place(10 - i, 4 + i, GomokuPieceColor.GomokuPieceBlack, 1L, 1000L + i)
        }
        assertTrue(board.checkWinAt(6, 8, GomokuPieceColor.GomokuPieceBlack))
    }
}
