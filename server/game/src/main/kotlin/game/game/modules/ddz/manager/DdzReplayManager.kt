package game.game.modules.ddz.manager

import game.common.db.DbDdzReplay
import game.common.modules.ddz.DdzReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.proto.DdzPatternType
import game.proto.DdzReplayAction
import game.proto.DdzReplayActionKind
import game.proto.DdzReplayInitialHand
import game.proto.DdzReplayListResp
import game.proto.DdzReplayPlayReq
import game.proto.DdzReplayPlayResp
import game.proto.DdzReplaySeat
import game.proto.DdzReplaySummary
import game.proto.DdzSpringType
import game.proto.ErrorCode
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

/*
 功能：Game 斗地主 72 小时历史回放摘要查询与单局明牌回放协议组装管理器。
 */
object DdzReplayManager : IService {
    private val logger = KotlinLogging.logger {}

    private val ddzReplayArchiveService: DdzReplayArchiveService
        get() = SingletonFactory.getInst(DdzReplayArchiveService::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：查询玩家最近 72 逻辑小时内的斗地主牌局摘要列表并推送给客户端。
     */
    suspend fun handleDdzReplayList(player: Player) {
        val response = try {
            val replays = ddzReplayArchiveService.listForPlayer(player.playerId)
            val builder = DdzReplayListResp.newBuilder().setCode(ErrorCode.ErrOk)
            for (replay in replays) {
                builder.addGames(toSummaryProto(replay))
            }
            builder.build()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "查询斗地主历史回放列表失败: playerId=${player.playerId}" }
            DdzReplayListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        playerService.postToClient(player, response)
    }

    /*
     功能：按回放 ID 校验玩家参与身份与 72 小时有效期，组装完整明牌回放并推送给客户端。
     */
    suspend fun handleDdzReplayPlay(player: Player, request: DdzReplayPlayReq) {
        val replayId = request.replayId
        val response = try {
            val replay = ddzReplayArchiveService.findForPlayer(player.playerId, replayId)
            if (replay == null) {
                DdzReplayPlayResp.newBuilder()
                    .setCode(ErrorCode.DdzReplayUnavailable)
                    .setReplayId(replayId)
                    .build()
            } else {
                toPlayResponseProto(replay)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "查询斗地主单局回放失败: replayId=$replayId, playerId=${player.playerId}" }
            DdzReplayPlayResp.newBuilder()
                .setCode(ErrorCode.ErrServerBusy)
                .setReplayId(replayId)
                .build()
        }
        playerService.postToClient(player, response)
    }

    private fun toSummaryProto(replay: DbDdzReplay): DdzReplaySummary {
        val endedAtMillis = replay.endedAt.toEpochMilliseconds()
        val expiresAtMillis = endedAtMillis + DdzReplayArchiveService.retention.inWholeMilliseconds
        val builder = DdzReplaySummary.newBuilder()
            .setReplayId(replay._id)
            .setTierId(replay.tierId)
            .setTierName(replay.tierName)
            .setBaseScore(replay.baseScore)
            .setEndedAt(endedAtMillis)
            .setExpiresAt(expiresAtMillis)
            .setLandlordSeat(replay.landlordSeat)
            .setLandlordWon(replay.landlordWon)
            .setFinalMultiplier(replay.finalMultiplier)
            .setSpringType(DdzSpringType.forNumber(replay.springType) ?: DdzSpringType.DdzSpringNone)
        for (seat in replay.players) {
            builder.addSeats(
                DdzReplaySeat.newBuilder()
                    .setSeat(seat.seat)
                    .setPlayerId(seat.playerId)
                    .setNickname(seat.nickname)
                    .setIsLandlord(seat.isLandlord)
                    .setBeansDelta(seat.beansDelta)
                    .setScoreDelta(seat.scoreDelta)
                    .build(),
            )
        }
        return builder.build()
    }

    private fun toPlayResponseProto(replay: DbDdzReplay): DdzReplayPlayResp {
        val builder = DdzReplayPlayResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setReplayId(replay._id)
            .setSummary(toSummaryProto(replay))
            .addAllBottomCards(replay.bottomCards)
            .setFirstBidSeat(replay.firstBidSeat)
        for (hand in replay.initialHands) {
            builder.addInitialHands(
                DdzReplayInitialHand.newBuilder()
                    .setSeat(hand.seat)
                    .addAllCards(hand.cards)
                    .build(),
            )
        }
        for (action in replay.actions) {
            builder.addActions(
                DdzReplayAction.newBuilder()
                    .setKind(DdzReplayActionKind.forNumber(action.kind) ?: DdzReplayActionKind.DdzReplayUnknown)
                    .setSeat(action.seat)
                    .setBidScore(action.bidScore)
                    .addAllCards(action.cards)
                    .setPatternType(DdzPatternType.forNumber(action.patternType) ?: DdzPatternType.DdzPatternNone)
                    .setMultiplierAfter(action.multiplierAfter)
                    .setAutoTrustee(action.autoTrustee)
                    .build(),
            )
        }
        return builder.build()
    }
}
