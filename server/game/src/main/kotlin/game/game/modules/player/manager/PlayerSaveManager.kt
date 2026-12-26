package game.game.modules.player.manager

import game.common.actor.ActorManagerService
import game.common.coroutine.Dispatcher
import game.common.db.DbPlayer
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.mongo.Db
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.rpc.proto.PlayerSaveProfileAsk
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 在线主档由 PlayerActor 独占；定时器只发消息，不读取玩家状态。 */
class PlayerSaveManager : IService {
    private val logger = KotlinLogging.logger {}
    private val saveInterval = 5.minutes
    private val maxLogoutSaveRetries = 5
    private val logoutRetryDelay = 5.seconds
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    /*
     功能：从玩家上线开始每五分钟投递一次存盘检查，Actor 关闭时取消定时任务。
     */
    fun scheduleProfileSave(playerActor: PlayerActor) {
        val playerActorId = playerActor.actorId
        val timer = CoroutineScope(Dispatcher.Scheduler).launch(
            CallOriginContext(CallOrigin.formatComponent("PlayerSaveManager")),
        ) {
            while (isActive) {
                delay(saveInterval)
                actorManagerService.postProto(playerActorId, PlayerSaveProfileAsk.getDefaultInstance())
            }
        }
        playerActor.onClose { timer.cancel() }
    }

    /*
     功能：在玩家邮箱内保存已变更的主档，失败时保留未保存的快照供下次重试。
     */
    suspend fun saveChangedProfile(playerActorState: PlayerActorState) {
        playerActorState.saveIfChanged(Db.dbPlayer::replace)
    }

    /*
     功能：下线时强制写入最终快照。Mongo 暂时不可用时最多重试 5 次，全部失败则打印错误日志并结束重试。
     */
    suspend fun saveProfileOnLogout(
        playerActorState: PlayerActorState,
        persist: suspend (DbPlayer) -> Boolean = Db.dbPlayer::replace,
        retryDelay: Duration = logoutRetryDelay,
    ): Boolean {
        // 1. 按最大重试次数循环尝试将玩家最终主档落库
        for (retry in 0..maxLogoutSaveRetries) {
            try {
                playerActorState.saveProfile(persist)
                return true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                // 2. 发生异常时在未达上限前延时重试，耗尽后记录错误并放弃
                if (retry < maxLogoutSaveRetries) {
                    val nextRetry = retry + 1
                    logger.warn(exception) {
                        "下线存盘失败，${retryDelay.inWholeSeconds} 秒后进行第 $nextRetry/$maxLogoutSaveRetries 次重试：playerId=${playerActorState.playerId}"
                    }
                    delay(retryDelay)
                } else {
                    logger.error(exception) {
                        "下线存盘重试 $maxLogoutSaveRetries 次后仍失败，放弃保存：playerId=${playerActorState.playerId}"
                    }
                }
            }
        }
        return false
    }
}
