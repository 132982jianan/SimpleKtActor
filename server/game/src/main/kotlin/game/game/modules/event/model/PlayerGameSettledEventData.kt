package game.game.modules.event.model

import game.common.xls.EGameType
import game.game.modules.player.actor.PlayerActorState
import game.proto.GomokuGameOverReason
import game.rpc.proto.GameBallSettleAsk
import game.rpc.proto.GameDdzSettleAsk
import game.rpc.proto.GameGomokuSettleAsk
import game.rpc.proto.GameMjSettleAsk
import game.rpc.proto.GameMobaSettleAsk

/**
 * 统一跨玩法对局结算业务事件（兼容五子棋、斗地主及后续扩展玩法）；在线结算携带 PlayerActorState，离线结算时为空。
 */
data class PlayerGameSettledEventData(
    override val playerActorState: PlayerActorState?,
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
            playerActorState: PlayerActorState?,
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
                playerActorState = playerActorState,
                gameType = EGameType.gomoku,
                replayId = settlement.replayId,
                endedAtMillis = settlement.endedAtMillis,
                outcome = settlement.outcome,
                eligible = gomokuEligible,
                nowMillis = nowMillis,
            )
        }

        fun fromDdz(
            playerActorState: PlayerActorState?,
            settlement: GameDdzSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            return PlayerGameSettledEventData(
                playerActorState = playerActorState,
                gameType = EGameType.ddz,
                replayId = settlement.replayId,
                endedAtMillis = settlement.endedAtMillis,
                outcome = if (settlement.won) 1 else 2,
                eligible = settlement.replayId > 0L && settlement.endedAtMillis > 0L,
                nowMillis = nowMillis,
            )
        }

        fun fromMahjong(
            playerActorState: PlayerActorState?,
            settlement: GameMjSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            return PlayerGameSettledEventData(
                playerActorState = playerActorState,
                gameType = EGameType.mahjong,
                replayId = settlement.replayId,
                endedAtMillis = settlement.endedAtMillis,
                outcome = settlement.outcome,
                eligible = settlement.replayId > 0L && settlement.endedAtMillis > 0L,
                nowMillis = nowMillis,
            )
        }

        fun fromMoba(
            playerActorState: PlayerActorState?,
            settlement: GameMobaSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            return PlayerGameSettledEventData(
                playerActorState = playerActorState,
                gameType = EGameType.moba,
                replayId = settlement.replayId,
                endedAtMillis = settlement.endedAtMillis,
                outcome = if (settlement.won) 1 else 2,
                eligible = settlement.replayId > 0L && settlement.endedAtMillis > 0L,
                nowMillis = nowMillis,
            )
        }

        fun fromBall(
            playerActorState: PlayerActorState?,
            settlement: GameBallSettleAsk,
            nowMillis: Long,
        ): PlayerGameSettledEventData {
            val endedAt = if (settlement.endedAtMillis > 0L) settlement.endedAtMillis else nowMillis
            return PlayerGameSettledEventData(
                playerActorState = playerActorState,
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
