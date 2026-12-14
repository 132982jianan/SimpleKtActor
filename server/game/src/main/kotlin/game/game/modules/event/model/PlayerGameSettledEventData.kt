package game.game.modules.event.model

import game.common.xls.EGameType
import game.game.modules.player.model.Player
import game.proto.GomokuGameOverReason
import game.rpc.proto.GameBallSettleAsk
import game.rpc.proto.GameDdzSettleAsk
import game.rpc.proto.GameGomokuSettleAsk
import game.rpc.proto.GameMjSettleAsk
import game.rpc.proto.GameMobaSettleAsk

/**
 * 统一跨玩法对局结算业务事件（兼容五子棋、斗地主及后续扩展玩法）；在线结算携带 Player，离线结算时 player 为空。
 */
data class PlayerGameSettledEventData(
    override val player: Player?,
    val gameType: Int,
    val replayId: Long,
    val endedAtMillis: Long,
    val outcome: Int,
    val eligible: Boolean,
    val nowMillis: Long,
) : IPlayerEventData {
    override val eventTimeMillis: Long
        get() = endedAtMillis

    val dedupKey: String
        get() = "$gameType:$replayId"

    fun isEligible(): Boolean {
        return eligible && replayId > 0L && endedAtMillis > 0L
    }

    companion object {
        fun fromGomoku(
            player: Player?,
            settlement: GameGomokuSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            val gomokuEligible = if (settlement.replayId <= 0L || settlement.endedAtMillis <= 0L) {
                false
            } else {
                when (settlement.reason) {
                    GomokuGameOverReason.GomokuGameOverFiveInRow, GomokuGameOverReason.GomokuGameOverBoardFull -> {
                        true
                    }
                    GomokuGameOverReason.GomokuGameOverResign, GomokuGameOverReason.GomokuGameOverDrawAgree -> {
                        settlement.moveCount / 2 >= settlement.taskMinMovesPerPlayer
                    }
                    else -> {
                        false
                    }
                }
            }
            return PlayerGameSettledEventData(
                player = player,
                gameType = EGameType.gomoku,
                replayId = settlement.replayId,
                endedAtMillis = settlement.endedAtMillis,
                outcome = settlement.outcome,
                eligible = gomokuEligible,
                nowMillis = nowMillis,
            )
        }

        fun fromDdz(
            player: Player?,
            settlement: GameDdzSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            return PlayerGameSettledEventData(
                player = player,
                gameType = EGameType.ddz,
                replayId = settlement.replayId,
                endedAtMillis = settlement.endedAtMillis,
                outcome = if (settlement.won) 1 else 2,
                eligible = settlement.replayId > 0L && settlement.endedAtMillis > 0L,
                nowMillis = nowMillis,
            )
        }

        fun fromMahjong(
            player: Player?,
            settlement: GameMjSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            return PlayerGameSettledEventData(
                player = player,
                gameType = EGameType.mahjong,
                replayId = settlement.replayId,
                endedAtMillis = settlement.endedAtMillis,
                outcome = settlement.outcome,
                eligible = settlement.replayId > 0L && settlement.endedAtMillis > 0L,
                nowMillis = nowMillis,
            )
        }

        fun fromMoba(
            player: Player?,
            settlement: GameMobaSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            return PlayerGameSettledEventData(
                player = player,
                gameType = EGameType.moba,
                replayId = settlement.replayId,
                endedAtMillis = settlement.endedAtMillis,
                outcome = if (settlement.won) 1 else 2,
                eligible = settlement.replayId > 0L && settlement.endedAtMillis > 0L,
                nowMillis = nowMillis,
            )
        }

        fun fromBall(
            player: Player?,
            settlement: GameBallSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            val endedAt = if (settlement.endedAtMillis > 0L) settlement.endedAtMillis else nowMillis
            return PlayerGameSettledEventData(
                player = player,
                gameType = EGameType.ball,
                replayId = settlement.roomId,
                endedAtMillis = endedAt,
                outcome = if (settlement.rank in 1..3) 1 else 2,
                eligible = settlement.roomId > 0L && !settlement.refundEntryFee,
                nowMillis = nowMillis,
            )
        }
    }
}
