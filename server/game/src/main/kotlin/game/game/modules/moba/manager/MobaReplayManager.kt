package game.game.modules.moba.manager

import game.common.modules.moba.MobaReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.proto.ErrorCode
import game.proto.MobaEndReason
import game.proto.MobaReplayListResp
import game.proto.MobaReplayPlayReq
import game.proto.MobaReplayPlayResp

/*
 功能：英雄峡谷 72 小时帧同步回放列表查询与鉴权拉取完整稀疏帧流管理器。
 */
object MobaReplayManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val mobaReplayArchiveService: MobaReplayArchiveService
        get() = SingletonFactory.getInst(MobaReplayArchiveService::class.java)

    private val mobaProtoManager: MobaProtoManager
        get() = SingletonFactory.getInst(MobaProtoManager::class.java)

    /*
     功能：查询本人最近 72 逻辑小时内的全部英雄峡谷对局摘要列表。
     */
    suspend fun handleReplayList(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val replayDocuments = mobaReplayArchiveService.listForPlayer(playerActorState.playerId)
        val summaries = replayDocuments.map { replayDocument ->
            mobaProtoManager.buildReplaySummary(replayDocument, playerActorState.playerId)
        }
        playerService.postToClient(
            playerActorState,
            MobaReplayListResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .addAllReplays(summaries)
                .build(),
        )
    }

    /*
     功能：校验参与者身份与 72 小时有效期后，解压并返回指定回放的开局快照与全量稀疏帧流。
     */
    suspend fun handleReplayPlay(playerActor: PlayerActor, mobaReplayPlayReq: MobaReplayPlayReq) {
        // 1. 按玩家权限与 72 小时有效期查询回放文档
        val playerActorState = playerActor.state
        val replayDocument = mobaReplayArchiveService.findForPlayer(playerActorState.playerId, mobaReplayPlayReq.replayId)
        if (replayDocument == null) {
            playerService.postToClient(
                playerActorState,
                MobaReplayPlayResp.newBuilder().setCode(ErrorCode.MobaReplayUnavailable).build(),
            )
            return
        }
        // 2. 解压稀疏帧流并组装完整回放播放响应
        val sparseFrames = mobaReplayArchiveService.decompressSparseFrames(replayDocument.sparseFramesPayload)
        val mobaReplayPlayResp = MobaReplayPlayResp.newBuilder()
            .setCode(ErrorCode.ErrOk)
            .setMatchInit(mobaProtoManager.buildReplayMatchInit(replayDocument))
            .setTotalFrames(replayDocument.totalFrames)
            .setDurationSec(replayDocument.durationSec)
            .setWinnerTeam(replayDocument.winnerTeam)
            .setEndReason(MobaEndReason.forNumber(replayDocument.endReason) ?: MobaEndReason.MobaEndUnknown)
            .setFinishedAtMs(replayDocument.finishedAt.toEpochMilliseconds())
            .setMvpPlayerId(replayDocument.mvpPlayerId)
            .setMvpSeat(replayDocument.mvpSeat)
            .addAllSettleList(replayDocument.settleList.sortedBy { it.seat }.map { it.toProto() })
            .addAllSparseFrames(sparseFrames)
            .build()
        // 3. 推送回放详情给客户端
        playerService.postToClient(playerActorState, mobaReplayPlayResp)
    }
}
