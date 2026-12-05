package game.game.modules.replay

import game.common.modules.replay.ReplayArchiveService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.replay.manager.ReplayProtoManager
import game.proto.ErrorCode
import game.proto.ReplayPlayReq
import game.proto.ReplayPlayResp
import game.proto.ReplayListResp
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException

/*
 功能：Game 的回放领域入口，在当前玩家邮箱中处理历史列表和播放请求。
 */
object ReplayService : IService {
    private val logger = KotlinLogging.logger {}
    private val replayArchiveService: ReplayArchiveService
        get() = SingletonFactory.getInst(ReplayArchiveService::class.java)
    private val replayProtoManager: ReplayProtoManager
        get() = SingletonFactory.getInst(ReplayProtoManager::class.java)
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：根据当前会话的玩家 ID 查询未过期对局，向客户端发送按结束时间倒序的摘要。
     */
    suspend fun handleReplayList(player: Player) {
        val replayListResponse = try {
            replayProtoManager.toListResponse(replayArchiveService.listForPlayer(player.playerId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "读取对局历史失败: playerId=${player.playerId}" }
            ReplayListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        }
        playerService.postToClient(player, replayListResponse)
    }

    /*
     功能：按棋谱 ID 校验参赛身份和有效期，向当前玩家发送动作序列。
     */
    suspend fun handleReplayPlay(player: Player, replayPlayRequest: ReplayPlayReq) {
        val replayId = replayPlayRequest.replayId
        val replayPlayResponse = try {
            val dbReplay = replayArchiveService.findForPlayer(player.playerId, replayId)
            if (dbReplay == null) {
                ReplayPlayResp.newBuilder().setReplayId(replayId).setCode(ErrorCode.ReplayUnavailable).build()
            } else {
                replayProtoManager.toPlayResponse(dbReplay)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.error(failure) { "读取棋谱失败: replayId=${replayId}" }
            ReplayPlayResp.newBuilder().setReplayId(replayId).setCode(ErrorCode.ErrServerBusy).build()
        }
        playerService.postToClient(player, replayPlayResponse)
    }
}
