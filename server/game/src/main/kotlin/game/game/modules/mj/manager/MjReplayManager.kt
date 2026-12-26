package game.game.modules.mj.manager

import game.common.db.DbMjReplay
import game.common.modules.mj.MjReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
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
    suspend fun handleMjReplayList(playerActor: PlayerActor) {
        // 1. 查询玩家有效期内麻将回放并转换为摘要列表响应
        val playerActorState = playerActor.state
        val mjReplayListResp = try {
            val replays = mjReplayArchiveService.listForPlayer(playerActorState.playerId)
            val responseBuilder = MjReplayListResp.newBuilder().setCode(ErrorCode.ErrOk)
            for (replay in replays) {
                responseBuilder.addGames(toSummaryProto(replay))
            }
            responseBuilder.build()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            logger.error(exception) { "查询麻将历史回放列表失败: playerId=${playerActorState.playerId}" }
            MjReplayListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        // 2. 推送回放摘要列表给客户端
        playerService.postToClient(playerActorState, mjReplayListResp)
    }

    /*
     功能：按回放 ID 校验玩家参与身份与 72 小时有效期，组装 4 家明牌完整回放并推送给客户端。
     */
    suspend fun handleMjReplayPlay(playerActor: PlayerActor, mjReplayPlayReq: MjReplayPlayReq) {
        // 1. 按回放 ID 校验玩家权限及有效期并构建单局回放响应
        val playerActorState = playerActor.state
        val replayId = mjReplayPlayReq.replayId
        val mjReplayPlayResp = try {
            val replay = mjReplayArchiveService.findForPlayer(playerActorState.playerId, replayId)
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
        } catch (exception: Exception) {
            logger.error(exception) { "查询麻将单局回放失败: replayId=$replayId, playerId=${playerActorState.playerId}" }
            MjReplayPlayResp.newBuilder()
                .setCode(ErrorCode.ErrServerBusy)
                .setReplayId(replayId)
                .build()
        }
        // 2. 推送单局回放数据给客户端
        playerService.postToClient(playerActorState, mjReplayPlayResp)
    }

    private fun toSummaryProto(replay: DbMjReplay): MjReplaySummary {
        // 1. 计算终局与过期时间戳并填充牌局基础摘要字段
        val endedAtMillis = replay.endedAt.toEpochMilliseconds()
        val expiresAtMillis = endedAtMillis + MjReplayArchiveService.retention.inWholeMilliseconds
        val summaryBuilder = MjReplaySummary.newBuilder()
            .setReplayId(replay._id)
            .setTierId(replay.tierId)
            .setTierName(replay.tierName)
            .setBaseScore(replay.baseScore)
            .setEndedAt(endedAtMillis)
            .setExpiresAt(expiresAtMillis)
            .setDealerSeat(replay.dealerSeat)
            .setEndType(MjEndType.forNumber(replay.endType) ?: MjEndType.MjEndUnknown)
            .setMaxMultiplier(replay.maxMultiplier)
        // 2. 遍历四家座位结算记录并追加到摘要协议
        for (seat in replay.players) {
            summaryBuilder.addSeats(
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
        return summaryBuilder.build()
    }

    private fun toPlayResponseProto(replay: DbMjReplay): MjReplayPlayResp {
        // 1. 组装回放响应头、摘要及初始牌墙余量
        val responseBuilder = MjReplayPlayResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setReplayId(replay._id)
            .setSummary(toSummaryProto(replay))
            .setInitialWallCount(replay.initialWallCount)
        // 2. 填充四家开局明牌手牌
        for (hand in replay.initialHands) {
            responseBuilder.addInitialHands(
                MjReplayInitialHand.newBuilder()
                    .setSeat(hand.seat)
                    .addAllCards(hand.cards)
                    .build(),
            )
        }
        // 3. 顺序填充整局摸打吃碰杠胡动作序列
        for (action in replay.actions) {
            responseBuilder.addActions(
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
        return responseBuilder.build()
    }
}
