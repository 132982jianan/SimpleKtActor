package game.game.modules.mj.manager

import game.common.db.DbMjReplay
import game.common.modules.mj.MjReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.proto.ErrorCode
import game.proto.MjEndType
import game.proto.MjReplayAction
import game.proto.MjReplayActionKind
import game.proto.MjReplayInitialHand
import game.proto.MjReplayListResp
import game.proto.MjReplayPlayReq
import game.proto.MjReplayPlayResp
import game.proto.MjReplaySeat
import game.proto.MjReplaySummary
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

/*
 功能：Game 经典麻将 72 小时历史回放摘要查询与单局 4 家明牌回放协议组装管理器。
 */
object MjReplayManager : IService {
    private val logger = KotlinLogging.logger {}

    private val mjReplayArchiveService: MjReplayArchiveService
        get() = SingletonFactory.getInst(MjReplayArchiveService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：查询玩家最近 72 逻辑小时内的麻将牌局摘要列表并推送给客户端。
     */
    suspend fun handleMjReplayList(player: Player) {
        val response = try {
            val replays = mjReplayArchiveService.listForPlayer(player.playerId)
            val builder = MjReplayListResp.newBuilder().setCode(ErrorCode.ErrOk)
            for (replay in replays) {
                builder.addGames(toSummaryProto(replay))
            }
            builder.build()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "查询麻将历史回放列表失败: playerId=${player.playerId}" }
            MjReplayListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        playerService.postToClient(player, response)
    }

    /*
     功能：按回放 ID 校验玩家参与身份与 72 小时有效期，组装 4 家明牌完整回放并推送给客户端。
     */
    suspend fun handleMjReplayPlay(player: Player, request: MjReplayPlayReq) {
        val replayId = request.replayId
        val response = try {
            val replay = mjReplayArchiveService.findForPlayer(player.playerId, replayId)
            if (replay == null) {
                MjReplayPlayResp.newBuilder()
                    .setCode(ErrorCode.MjReplayUnavailable)
                    .setReplayId(replayId)
                    .build()
            } else {
                toPlayResponseProto(replay)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "查询麻将单局回放失败: replayId=$replayId, playerId=${player.playerId}" }
            MjReplayPlayResp.newBuilder()
                .setCode(ErrorCode.ErrServerBusy)
                .setReplayId(replayId)
                .build()
        }
        playerService.postToClient(player, response)
    }

    private fun toSummaryProto(replay: DbMjReplay): MjReplaySummary {
        val endedAtMillis = replay.endedAt.toEpochMilliseconds()
        val expiresAtMillis = endedAtMillis + MjReplayArchiveService.retention.inWholeMilliseconds
        val builder = MjReplaySummary.newBuilder()
            .setReplayId(replay._id)
            .setTierId(replay.tierId)
            .setTierName(replay.tierName)
            .setBaseScore(replay.baseScore)
            .setEndedAt(endedAtMillis)
            .setExpiresAt(expiresAtMillis)
            .setDealerSeat(replay.dealerSeat)
            .setEndType(MjEndType.forNumber(replay.endType) ?: MjEndType.MjEndUnknown)
            .setMaxMultiplier(replay.maxMultiplier)
        for (seat in replay.players) {
            builder.addSeats(
                MjReplaySeat.newBuilder()
                    .setSeat(seat.seat)
                    .setPlayerId(seat.playerId)
                    .setNickname(seat.nickname)
                    .setIsWinner(seat.isWinner)
                    .setOutcome(seat.outcome)
                    .setTotalFan(seat.totalFan)
                    .setFinalMultiplier(seat.finalMultiplier)
                    .setBeansDelta(seat.beansDelta)
                    .setScoreDelta(seat.scoreDelta)
                    .build(),
            )
        }
        return builder.build()
    }

    private fun toPlayResponseProto(replay: DbMjReplay): MjReplayPlayResp {
        val builder = MjReplayPlayResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setReplayId(replay._id)
            .setSummary(toSummaryProto(replay))
            .setInitialWallCount(replay.initialWallCount)
        for (hand in replay.initialHands) {
            builder.addInitialHands(
                MjReplayInitialHand.newBuilder()
                    .setSeat(hand.seat)
                    .addAllCards(hand.cards)
                    .build(),
            )
        }
        for (action in replay.actions) {
            builder.addActions(
                MjReplayAction.newBuilder()
                    .setKind(MjReplayActionKind.forNumber(action.kind) ?: MjReplayActionKind.MjReplayUnknown)
                    .setSeat(action.seat)
                    .setTile(action.tile)
                    .addAllMeldTiles(action.meldTiles)
                    .setFromSeat(action.fromSeat)
                    .setAutoTrustee(action.autoTrustee)
                    .setWallRemainAfter(action.wallRemainAfter)
                    .build(),
            )
        }
        return builder.build()
    }
}
