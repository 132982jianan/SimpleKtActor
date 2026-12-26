package game.game.modules.ddz.manager

import game.common.db.DbDdzReplay
import game.common.modules.ddz.DdzReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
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
    suspend fun handleDdzReplayList(playerActor: PlayerActor) {
        // 1. 从归档服务查询该玩家近 72 小时内的斗地主回放并转换为摘要协议
        val playerActorState = playerActor.state
        val ddzReplayListResp = try {
            val replays = ddzReplayArchiveService.listForPlayer(playerActorState.playerId)
            val ddzReplayListRespBuilder = DdzReplayListResp.newBuilder().setCode(ErrorCode.ErrOk)
            for (replay in replays) {
                ddzReplayListRespBuilder.addGames(toSummaryProto(replay))
            }
            ddzReplayListRespBuilder.build()
        } catch (cancellationException: CancellationException) {
            throw cancellationException
        } catch (exception: Exception) {
            logger.error(exception) { "查询斗地主历史回放列表失败: playerId=${playerActorState.playerId}" }
            DdzReplayListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        // 2. 向客户端推送历史回放列表响应
        playerService.postToClient(playerActorState, ddzReplayListResp)
    }

    /*
     功能：按回放 ID 校验玩家参与身份与 72 小时有效期，组装完整明牌回放并推送给客户端。
     */
    suspend fun handleDdzReplayPlay(playerActor: PlayerActor, ddzReplayPlayReq: DdzReplayPlayReq) {
        // 1. 按回放 ID 查询并校验归属与有效期，存在时组装完整明牌回放协议
        val playerActorState = playerActor.state
        val replayId = ddzReplayPlayReq.replayId
        val ddzReplayPlayResp = try {
            val replay = ddzReplayArchiveService.findForPlayer(playerActorState.playerId, replayId)
            if (replay == null) {
                DdzReplayPlayResp.newBuilder()
                    .setCode(ErrorCode.DdzReplayUnavailable)
                    .setReplayId(replayId)
                    .build()
            } else {
                toPlayResponseProto(replay)
            }
        } catch (cancellationException: CancellationException) {
            throw cancellationException
        } catch (exception: Exception) {
            logger.error(exception) { "查询斗地主单局回放失败: replayId=$replayId, playerId=${playerActorState.playerId}" }
            DdzReplayPlayResp.newBuilder()
                .setCode(ErrorCode.ErrServerBusy)
                .setReplayId(replayId)
                .build()
        }
        // 2. 向客户端推送单局回放响应
        playerService.postToClient(playerActorState, ddzReplayPlayResp)
    }

    private fun toSummaryProto(replay: DbDdzReplay): DdzReplaySummary {
        // 1. 计算回放过期时间戳并填充牌局基础结算元数据
        val endedAtMillis = replay.endedAt.toEpochMilliseconds()
        val expiresAtMillis = endedAtMillis + DdzReplayArchiveService.retention.inWholeMilliseconds
        val ddzReplaySummaryBuilder = DdzReplaySummary.newBuilder()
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
        // 2. 逐座位填充三方玩家的身份与豆子/积分盈亏摘要
        for (seat in replay.players) {
            ddzReplaySummaryBuilder.addSeats(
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
        return ddzReplaySummaryBuilder.build()
    }

    private fun toPlayResponseProto(replay: DbDdzReplay): DdzReplayPlayResp {
        // 1. 填充牌局摘要、底牌与首叫座位基础信息
        val ddzReplayPlayRespBuilder = DdzReplayPlayResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setReplayId(replay._id)
            .setSummary(toSummaryProto(replay))
            .addAllBottomCards(replay.bottomCards)
            .setFirstBidSeat(replay.firstBidSeat)
        // 2. 填充三方初始明牌手牌列表
        for (hand in replay.initialHands) {
            ddzReplayPlayRespBuilder.addInitialHands(
                DdzReplayInitialHand.newBuilder()
                    .setSeat(hand.seat)
                    .addAllCards(hand.cards)
                    .build(),
            )
        }
        // 3. 按出牌顺序填充完整叫分与出牌动作流水
        for (action in replay.actions) {
            ddzReplayPlayRespBuilder.addActions(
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
        return ddzReplayPlayRespBuilder.build()
    }
}
