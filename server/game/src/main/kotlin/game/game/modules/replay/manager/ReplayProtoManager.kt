package game.game.modules.replay.manager

import game.common.db.DbReplay
import game.common.modules.replay.ReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ReplayAction
import game.proto.ReplayPlayResp
import game.proto.ReplayListResp
import game.proto.ReplaySeat
import game.proto.ReplaySummary

/*
 功能：组装对局摘要和回放动作对应的客户端协议。
 */
object ReplayProtoManager : IService {
    private val replayArchiveService: ReplayArchiveService
        get() = SingletonFactory.getInst(ReplayArchiveService::class.java)

    /*
     功能：将当前玩家可查看的棋谱摘要组装成历史列表响应。
     */
    fun toListResponse(playerReplays: List<DbReplay>): ReplayListResp =
        ReplayListResp.newBuilder().addAllGames(playerReplays.map(::toSummary)).build()

    /*
     功能：按落子和其他动作在对局中的原始顺序组装播放响应。
     */
    fun toPlayResponse(dbReplay: DbReplay): ReplayPlayResp =
        ReplayPlayResp.newBuilder().setReplayId(dbReplay._id)
            .addAllActions(dbReplay.actions.map { recordedAction ->
                ReplayAction.newBuilder().setKindValue(recordedAction.kind).setColorValue(recordedAction.color)
                    .setX(recordedAction.x).setY(recordedAction.y).build()
            }).build()

    /*
     功能：组装棋谱编号、双方执子、结束时间、手数和结果。
     */
    private fun toSummary(dbReplay: DbReplay): ReplaySummary =
        ReplaySummary.newBuilder().setReplayId(dbReplay._id).setBoardSize(dbReplay.boardSize)
            .setEndedAt(dbReplay.endedAt.toEpochMilliseconds())
            .setExpiresAt((dbReplay.endedAt + replayArchiveService.retention).toEpochMilliseconds())
            .setMoveCount(dbReplay.moveCount).setWinnerValue(dbReplay.winnerColor).setReasonValue(dbReplay.endReason)
            .addAllPlayers(dbReplay.players.map { participant ->
                ReplaySeat.newBuilder().setPlayerId(participant.playerId)
                    .setNickname(participant.nickname).setColorValue(participant.color).build()
            }).build()
}
