package game.game.modules.gomoku.manager

import game.common.db.DbGomokuReplay
import game.common.modules.gomoku.GomokuReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.GomokuReplayAction
import game.proto.GomokuReplayListResp
import game.proto.GomokuReplayPlayResp
import game.proto.GomokuReplaySeat
import game.proto.GomokuReplaySummary

/*
 功能：组装五子棋对局摘要和回放动作对应的客户端协议。
 */
object GomokuReplayProtoManager : IService {
    private val gomokuReplayArchiveService: GomokuReplayArchiveService
        get() = SingletonFactory.getInst(GomokuReplayArchiveService::class.java)

    /*
     功能：将当前玩家可查看的五子棋棋谱摘要组装成历史列表响应。
     */
    fun toListResponse(playerReplays: List<DbGomokuReplay>): GomokuReplayListResp =
        GomokuReplayListResp.newBuilder().addAllGames(playerReplays.map(::toSummary)).build()

    /*
     功能：按落子和其他动作在对局中的原始顺序组装五子棋播放响应。
     */
    fun toPlayResponse(dbReplay: DbGomokuReplay): GomokuReplayPlayResp =
        GomokuReplayPlayResp.newBuilder().setReplayId(dbReplay._id)
            .addAllActions(dbReplay.actions.map { recordedAction ->
                GomokuReplayAction.newBuilder()
                    .setKindValue(recordedAction.kind)
                    .setColorValue(recordedAction.color)
                    .setX(recordedAction.x)
                    .setY(recordedAction.y)
                    .build()
            }).build()

    /*
     功能：组装五子棋棋谱编号、双方执子、结束时间、手数和结果。
     */
    private fun toSummary(dbReplay: DbGomokuReplay): GomokuReplaySummary =
        // 1. 组装棋谱基础信息、过期时间及胜负结局，并映射双方执子座位列表
        GomokuReplaySummary.newBuilder()
            .setReplayId(dbReplay._id)
            .setBoardSize(dbReplay.boardSize)
            .setEndedAt(dbReplay.endedAt.toEpochMilliseconds())
            .setExpiresAt((dbReplay.endedAt + gomokuReplayArchiveService.retention).toEpochMilliseconds())
            .setMoveCount(dbReplay.moveCount)
            .setWinnerValue(dbReplay.winnerColor)
            .setReasonValue(dbReplay.endReason)
            .addAllPlayers(dbReplay.players.map { participant ->
                GomokuReplaySeat.newBuilder()
                    .setPlayerId(participant.playerId)
                    .setNickname(participant.nickname)
                    .setColorValue(participant.color)
                    .build()
            }).build()
}
