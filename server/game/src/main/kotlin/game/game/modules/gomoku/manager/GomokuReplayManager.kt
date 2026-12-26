package game.game.modules.gomoku.manager

import game.common.modules.gomoku.GomokuReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.proto.ErrorCode
import game.proto.GomokuReplayListResp
import game.proto.GomokuReplayPlayReq
import game.proto.GomokuReplayPlayResp
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

/*
 功能：Game 侧五子棋 72 小时棋谱列表与播放查询管理器。
 */
object GomokuReplayManager : IService {
    private val logger = KotlinLogging.logger {}

    private val gomokuReplayArchiveService: GomokuReplayArchiveService
        get() = SingletonFactory.getInst(GomokuReplayArchiveService::class.java)

    private val gomokuReplayProtoManager: GomokuReplayProtoManager
        get() = SingletonFactory.getInst(GomokuReplayProtoManager::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：根据当前会话的玩家 ID 查询未过期五子棋对局，向客户端发送按结束时间倒序的摘要。
     */
    suspend fun handleGomokuReplayList(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val replayListResponse = try {
            gomokuReplayProtoManager.toListResponse(gomokuReplayArchiveService.listForPlayer(playerActorState.playerId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "读取五子棋对局历史失败: playerId=${playerActorState.playerId}" }
            GomokuReplayListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        playerService.postToClient(playerActorState, replayListResponse)
    }

    /*
     功能：按五子棋棋谱 ID 校验参赛身份和有效期，向当前玩家发送动作序列。
     */
    suspend fun handleGomokuReplayPlay(playerActor: PlayerActor, replayPlayRequest: GomokuReplayPlayReq) {
        // 1. 按棋谱 ID 查询并校验参赛身份与有效期，转换完整回放动作响应
        val playerActorState = playerActor.state
        val replayId = replayPlayRequest.replayId
        val replayPlayResponse = try {
            val dbReplay = gomokuReplayArchiveService.findForPlayer(playerActorState.playerId, replayId)
            if (dbReplay == null) {
                GomokuReplayPlayResp.newBuilder().setReplayId(replayId).setCode(ErrorCode.GomokuReplayUnavailable).build()
            } else {
                gomokuReplayProtoManager.toPlayResponse(dbReplay)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "读取五子棋棋谱失败: replayId=$replayId" }
            GomokuReplayPlayResp.newBuilder().setReplayId(replayId).setCode(ErrorCode.ErrServerBusy).build()
        }
        // 2. 向客户端推送五子棋单局回放响应
        playerService.postToClient(playerActorState, replayPlayResponse)
    }
}
