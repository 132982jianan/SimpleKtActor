package game.room.modules.moba.manager

import game.room.modules.moba.actor.MobaRoomActor
import game.common.actor.Actor
import game.common.db.DbMobaReplay
import game.common.db.model.MobaReplayPlayerSettle
import game.common.db.model.MobaReplaySeat
import game.common.modules.moba.MobaReplayArchiveService
import game.common.modules.moba.config.MobaConfigModule
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.common.time.GameClock
import game.proto.MobaEndReason
import game.proto.MobaGameOverPush
import game.proto.MobaModeType
import game.proto.MobaPlayerBattleStats
import game.proto.MobaPlayerSettleInfo
import game.room.modules.moba.actor.MobaRoomActorId
import game.room.modules.moba.actor.MobaRoomActorState
import game.room.modules.moba.model.MobaRoomPhase
import game.room.modules.moba.model.MobaSeatState
import game.rpc.proto.CenterMobaRoomFinishedAsk
import game.rpc.proto.GameMobaSettleAsk
import game.rpc.proto.GameMobaSettleAnswer
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：英雄峡谷终局结算编排、MVP 评选、稀疏帧流 GZIP 归档至 DbMobaReplay、Game 结算通知与 Center 路由清理管理器。
 */
object MobaReplayArchiveManager : IService {
    private val logger = KotlinLogging.logger {}

    private val mobaReplayArchiveService: MobaReplayArchiveService
        get() = SingletonFactory.getInst(MobaReplayArchiveService::class.java)

    private val mobaRoomBroadcastManager: MobaRoomBroadcastManager
        get() = SingletonFactory.getInst(MobaRoomBroadcastManager::class.java)

    /*
     功能：锁定终局胜负，依次完成 MVP 评定、各真人 Game 结算、稀疏帧 GZIP 落库 DbMobaReplay、广播终局面板与释放路由。
     */
    suspend fun finalizeAndArchive(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
        winnerTeam: Int,
        endReason: MobaEndReason,
        statsList: List<MobaPlayerBattleStats>,
    ) {
        if (state.closed) {
            return
        }
        state.phase = MobaRoomPhase.CLOSED
        state.cancelAllTimers()

        val totalFrames = state.currentFrame.coerceAtLeast(0)
        val durationSec = totalFrames / 20
        val finishedAtInstant = GameClock.now()
        val finishedAtMillis = finishedAtInstant.toEpochMilliseconds()
        val seatIndex2StatsMap = statsList.associateBy { it.seat }

        // 1. 评定 MVP（优先从获胜阵营按综合评分选出）
        val mvpSeatState = pickMvpSeat(state, winnerTeam, seatIndex2StatsMap)
        val mvpSeatIndex = mvpSeatState?.seat ?: -1
        val mvpPlayerId = if (mvpSeatState != null && !mvpSeatState.isBot) mvpSeatState.playerId else 0L

        // 2. 向各真人所属 Game 节点发送终局结算并收集最新豆子与积分明细
        val playerId2SettleAnswerMap = LinkedHashMap<Long, GameMobaSettleAnswer>()
        for (seatState in state.humanSeats()) {
            val battleStats = seatIndex2StatsMap[seatState.seat]
            val gameMobaSettleAsk = GameMobaSettleAsk.newBuilder()
                .setPlayerId(seatState.playerId)
                .setRoomId(state.roomId)
                .setReplayId(state.replayId)
                .setEndedAtMillis(finishedAtMillis)
                .setModeType(state.modeType)
                .setEndReason(endReason)
                .setDurationSec(durationSec)
                .setWon(seatState.team == winnerTeam)
                .setIsMvp(seatState.seat == mvpSeatIndex)
                .setKills(battleStats?.kills ?: 0)
                .setDeaths(battleStats?.deaths ?: 0)
                .setAssists(battleStats?.assists ?: 0)
                .setTowersDestroyed(battleStats?.towersDestroyed ?: 0)
                .setRefundEntryFee(false)
                .build()
            val targetNodeId = seatState.gameNodeId
            val settleAnswer = if (targetNodeId != null) {
                Cluster.callGame(targetNodeId) { stub ->
                    stub.notifyMobaGameSettle(gameMobaSettleAsk)
                }
            } else {
                null
            }
            if (settleAnswer != null) {
                playerId2SettleAnswerMap[seatState.playerId] = settleAnswer
            }
        }

        // 3. 构造 10 名席位终局明细与持久化对象
        val sortedSeats = state.seats.sortedBy { it.seat }
        val replaySeatList = ArrayList<MobaReplaySeat>(sortedSeats.size)
        val replaySettleList = ArrayList<MobaReplayPlayerSettle>(sortedSeats.size)
        val protoSettleList = ArrayList<MobaPlayerSettleInfo>(sortedSeats.size)

        for (seatState in sortedSeats) {
            val head = seatState.headProfile()
            replaySeatList.add(
                MobaReplaySeat(
                    seat = seatState.seat,
                    team = seatState.team,
                    roleSlot = seatState.roleSlot,
                    isBot = seatState.isBot,
                    playerId = seatState.playerId,
                    nickname = seatState.nickname(),
                    avatarId = head.avatarId,
                    frameId = head.frameId,
                    heroId = seatState.heroId,
                    summonerD = seatState.summonerD,
                    summonerF = seatState.summonerF,
                ),
            )
            val battleStats = seatIndex2StatsMap[seatState.seat]
            val settleAnswer = if (!seatState.isBot) playerId2SettleAnswerMap[seatState.playerId] else null
            val settleModel = MobaReplayPlayerSettle(
                seat = seatState.seat,
                team = seatState.team,
                isBot = seatState.isBot,
                playerId = seatState.playerId,
                nickname = seatState.nickname(),
                avatarId = head.avatarId,
                frameId = head.frameId,
                heroId = seatState.heroId,
                heroLevel = (battleStats?.heroLevel ?: 1).coerceIn(1, 10),
                kills = battleStats?.kills ?: 0,
                deaths = battleStats?.deaths ?: 0,
                assists = battleStats?.assists ?: 0,
                creepScore = battleStats?.creepScore ?: 0,
                totalGold = battleStats?.totalGold ?: 0,
                heroDamage = battleStats?.heroDamage ?: 0,
                towersDestroyed = battleStats?.towersDestroyed ?: 0,
                items = battleStats?.itemsList ?: emptyList(),
                isMvp = seatState.seat == mvpSeatIndex,
                beansDelta = settleAnswer?.beansDelta ?: 0L,
                scoreDelta = settleAnswer?.scoreDelta ?: 0,
                newBeans = settleAnswer?.newBeans ?: seatState.brief.beans,
                newScore = settleAnswer?.newScore ?: seatState.brief.score,
            )
            replaySettleList.add(settleModel)
            protoSettleList.add(settleModel.toProto())
        }

        // 4. 压缩稀疏指令帧并归档至 DbMobaReplay（72 小时保留）
        val humanPlayerIds = state.humanSeats().map { it.playerId }
        try {
            val sparseProtoFrames = state.sparseRecordedFrameList.map { it.toProto() }
            val compressedPayload = mobaReplayArchiveService.compressSparseFrames(sparseProtoFrames)
            val dbMobaReplay = DbMobaReplay(
                _id = state.replayId,
                roomId = state.roomId,
                modeType = state.modeType.number,
                aiDifficulty = state.aiDifficulty.number,
                matchSeed = state.matchSeed,
                tickMs = 50,
                configVersion = MobaConfigModule.CONFIG_VERSION,
                totalFrames = totalFrames,
                durationSec = durationSec,
                winnerTeam = winnerTeam,
                endReason = endReason.number,
                mvpPlayerId = mvpPlayerId,
                mvpSeat = mvpSeatIndex,
                humanPlayerIds = humanPlayerIds,
                seats = replaySeatList,
                settleList = replaySettleList,
                sparseFramesPayload = compressedPayload,
                finishedAt = finishedAtInstant,
            )
            mobaReplayArchiveService.archiveFinishedGame(dbMobaReplay)
            logger.info {
                "英雄峡谷帧同步回放已归档: replayId=${state.replayId}, totalFrames=$totalFrames, sparseFrames=${sparseProtoFrames.size}, gzipBytes=${compressedPayload.size}"
            }
        } catch (exception: Exception) {
            logger.error(exception) { "归档英雄峡谷帧同步回放失败: roomId=${state.roomId}, replayId=${state.replayId}" }
        }

        // 5. 广播终局战绩面板给所有在线真人
        val gameOverPush = MobaGameOverPush.newBuilder()
            .setRoomId(state.roomId)
            .setReplayId(state.replayId)
            .setModeType(state.modeType)
            .setWinnerTeam(winnerTeam)
            .setEndReason(endReason)
            .setDurationSec(durationSec)
            .setTotalFrames(totalFrames)
            .setMvpSeat(mvpSeatIndex)
            .setMvpPlayerId(mvpPlayerId)
            .addAllSettleList(protoSettleList)
            .build()
        mobaRoomBroadcastManager.broadcastToAllHumans(state, gameOverPush)

        // 6. 通知 Center 释放对局路由并关闭 Actor
        notifyCenterRoomFinished(state.roomId, humanPlayerIds)
        mobaRoomActor.close()
    }

    /*
     功能：全员真人离线超 60 秒时回收销毁房间并通知 Center 清理路由。
     */
    suspend fun abortAllOffline(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
    ) {
        // 1. 幂等关闭房间状态并取消全部阶段与帧同步计时器
        if (state.closed) {
            return
        }
        state.phase = MobaRoomPhase.CLOSED
        state.cancelAllTimers()
        // 2. 通知 Center 注销全员路由并关闭房间 Actor
        val humanPlayerIds = state.humanSeats().map { it.playerId }
        notifyCenterRoomFinished(state.roomId, humanPlayerIds)
        logger.info { "英雄峡谷全员离线超限自动销毁: roomId=${state.roomId}, humans=${humanPlayerIds.size}" }
        mobaRoomActor.close()
    }

    /*
     功能：Room 优雅停服时安全中止房间；若为 5v5 真人匹配未完局则退还入场豆。
     */
    suspend fun handleRoomShutdown(
        mobaRoomActor: MobaRoomActor,
        state: MobaRoomActorState,
        reason: String,
    ) {
        // 1. 幂等标记房间关闭并取消全部计时器
        if (state.closed) {
            return
        }
        state.phase = MobaRoomPhase.CLOSED
        state.cancelAllTimers()
        // 2. 通知各真人所属 Game 节点安全终止对局（5v5 匹配场同步退还入场豆）
        val refundEntry = state.modeType == MobaModeType.MobaModePvpMatch
        val nowMillis = GameClock.nowMillis()
        for (seatState in state.humanSeats()) {
            val targetNodeId = seatState.gameNodeId ?: continue
            Cluster.callGame(targetNodeId) { stub ->
                    stub.notifyMobaGameSettle(
                        GameMobaSettleAsk.newBuilder()
                            .setPlayerId(seatState.playerId)
                            .setRoomId(state.roomId)
                            .setReplayId(0L)
                            .setEndedAtMillis(nowMillis)
                            .setModeType(state.modeType)
                            .setEndReason(MobaEndReason.MobaEndAllOffline)
                            .setDurationSec(state.currentFrame.coerceAtLeast(0) / 20)
                            .setWon(false)
                        .setRefundEntryFee(refundEntry)
                        .build(),
                )
            }
        }
        // 3. 通知 Center 释放房间路由并关闭 Actor
        notifyCenterRoomFinished(state.roomId, state.humanSeats().map { it.playerId })
        logger.info { "Room 停服安全中止英雄峡谷房间: roomId=${state.roomId}, reason=$reason, refundEntry=$refundEntry" }
        mobaRoomActor.close()
    }

    private fun pickMvpSeat(
        state: MobaRoomActorState,
        winnerTeam: Int,
        seatIndex2StatsMap: Map<Int, MobaPlayerBattleStats>,
    ): MobaSeatState? {
        // 1. 优先限定在获胜阵营内筛选候选席位（无则退回全员）
        val candidates = state.seats.filter { it.team == winnerTeam }.ifEmpty { state.seats }
        // 2. 按 KDA、推塔与英雄伤害加权评分挑选最高分席位（同分优先真人）
        return candidates.maxByOrNull { seatState ->
            val stats = seatIndex2StatsMap[seatState.seat]
            val kdaScore = if (stats != null) {
                stats.kills * 3.0 + stats.assists * 2.0 + stats.towersDestroyed * 3.0 - stats.deaths * 1.5 + stats.heroDamage / 1000.0
            } else {
                0.0
            }
            // 同分时优先真人席位
            kdaScore + if (!seatState.isBot) 0.01 else 0.0
        }
    }

    private fun notifyCenterRoomFinished(roomId: Long, humanPlayerIds: List<Long>) {
        Cluster.postCenter { stub ->
            stub.mobaRoomFinished(
                CenterMobaRoomFinishedAsk.newBuilder()
                    .setRoomId(roomId)
                    .addAllPlayerIds(humanPlayerIds)
                    .build(),
            )
        }
    }
}
