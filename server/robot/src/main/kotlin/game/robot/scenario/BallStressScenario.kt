package game.robot.scenario

import game.proto.AccountFailPush
import game.proto.AccountLoginReq
import game.proto.AccountLoginResp
import game.proto.BallEjectReq
import game.proto.BallGameOverPush
import game.proto.BallMatchStartReq
import game.proto.BallMatchStartResp
import game.proto.BallMatchSuccessPush
import game.proto.BallMoveDirReq
import game.proto.BallRoomSnapshotPush
import game.proto.BallSplitReq
import game.proto.BallTierListReq
import game.proto.ClientMsg
import game.proto.ErrorCode
import game.proto.LoginType
import game.proto.MailClaimReq
import game.proto.MailClaimResp
import game.proto.MailDeleteReq
import game.proto.MailListReq
import game.proto.MailListResp
import game.proto.MsgId
import game.proto.PlayerLoginReq
import game.proto.PlayerLoginResp
import game.proto.SectorListReq
import game.robot.client.RobotSessionState
import game.robot.client.RobotWsClient
import io.github.oshai.kotlinlogging.KotlinLogging
import io.netty.channel.EventLoopGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val logger = KotlinLogging.logger {}

/*
 * 功能：复刻 MoonDemo robot.lua 的球球大作战全链路压测场景：
 * 自动执行 Portal 寻址 -> WS/RSA/AES 握手 -> 账号与角色登录 -> 邮件查领删 -> 球球匹配 -> 持续移动/分身/吐孢子与自动续局。
 */
class BallStressScenario(
    private val eventLoopGroup: EventLoopGroup,
    private val scope: CoroutineScope,
    private val portalUrl: String,
    private val directWsUrl: String?,
    private val tierId: Int,
    private val metrics: StressMetricsReporter,
) {
    /*
     * 功能：运行单个机器人的全生命周期压测，直到到达目标持续时长或协程取消。
     */
    suspend fun runRobot(robotIndex: Int, prefix: String, durationSec: Int) {
        val state = RobotSessionState(robotIndex = robotIndex, loginName = "${prefix}_${robotIndex}")
        val disconnected = AtomicBoolean(false)
        val loginStartMs = System.currentTimeMillis()
        lateinit var client: RobotWsClient

        client = RobotWsClient(
            eventLoopGroup = eventLoopGroup,
            scope = scope,
            onMessage = { msg ->
                handleIncomingMessage(msg, state, client, loginStartMs)
            },
            onDisconnect = { cause ->
                if (disconnected.compareAndSet(false, true)) {
                    metrics.onDisconnected(state.loggedIn, state.inBallRoom)
                    if (cause != null) {
                        logger.debug { "机器人 ${state.loginName} 连接异常断开: ${cause.message}" }
                    }
                }
            },
        )

        try {
            val wsUrl = if (!directWsUrl.isNullOrBlank()) {
                directWsUrl
            } else {
                RobotWsClient.fetchGameWsUrl(portalUrl)
            }
            client.connect(wsUrl)
            metrics.onConnected()
        } catch (ex: Exception) {
            metrics.onConnectFailure()
            logger.warn { "机器人 ${state.loginName} 连接失败: ${ex.message}" }
            client.close()
            return
        }

        // 启动账号登录流程
        client.sendProto(
            MsgId.MsgAccountLoginReq,
            AccountLoginReq.newBuilder()
                .setLoginType(LoginType.LoginDebug)
                .setLoginName(state.loginName)
                .setToken("")
                .build(),
        )

        val endAtMs = System.currentTimeMillis() + durationSec * 1000L
        var stepCounter = 0
        while (scope.isActive && System.currentTimeMillis() < endAtMs && client.isConnected()) {
            delay(250L)
            stepCounter++
            if (state.inBallRoom && state.ballRoomId > 0L) {
                driveBallActions(state, client, stepCounter)
            } else if (state.loggedIn && !state.matchingBall && stepCounter % 16 == 0) {
                requestBallMatch(state, client)
            }
        }

        if (disconnected.compareAndSet(false, true)) {
            metrics.onDisconnected(state.loggedIn, state.inBallRoom)
        }
        client.close()
    }

    private fun handleIncomingMessage(
        msg: ClientMsg,
        state: RobotSessionState,
        client: RobotWsClient,
        loginStartMs: Long,
    ) {
        when (msg.msgId) {
            MsgId.MsgAccountLoginResp -> {
                val resp = AccountLoginResp.parseFrom(msg.body)
                state.accountId = resp.accountId
                client.sendProto(MsgId.MsgSectorListReq, SectorListReq.getDefaultInstance())
            }
            MsgId.MsgAccountFailPush -> {
                val push = AccountFailPush.parseFrom(msg.body)
                metrics.recordError(push.code)
            }
            MsgId.MsgSectorListResp -> {
                client.sendProto(
                    MsgId.MsgPlayerLoginReq,
                    PlayerLoginReq.newBuilder().setSectorId(1).build(),
                )
            }
            MsgId.MsgPlayerLoginResp -> {
                val resp = PlayerLoginResp.parseFrom(msg.body)
                if (resp.code != ErrorCode.ErrOk) {
                    metrics.recordError(resp.code)
                    return
                }
                if (!state.loggedIn) {
                    state.loggedIn = true
                    state.playerId = resp.player.playerId
                    metrics.onLoginSuccess(System.currentTimeMillis() - loginStartMs)
                }
                if (!state.mailChecked) {
                    state.mailChecked = true
                    client.sendProto(MsgId.MsgMailListReq, MailListReq.getDefaultInstance())
                }
                client.sendProto(MsgId.MsgBallTierListReq, BallTierListReq.getDefaultInstance())
                requestBallMatch(state, client)
            }
            MsgId.MsgMailListResp -> {
                val resp = MailListResp.parseFrom(msg.body)
                if (resp.code != ErrorCode.ErrOk) {
                    metrics.recordError(resp.code)
                    return
                }
                if (resp.unclaimedCount > 0) {
                    client.sendProto(MsgId.MsgMailClaimReq, MailClaimReq.getDefaultInstance())
                }
            }
            MsgId.MsgMailClaimResp -> {
                val resp = MailClaimResp.parseFrom(msg.body)
                if (resp.code == ErrorCode.ErrOk) {
                    metrics.onMailClaimed(resp.updatedMailsCount)
                    client.sendProto(MsgId.MsgMailDeleteReq, MailDeleteReq.getDefaultInstance())
                } else {
                    metrics.recordError(resp.code)
                }
            }
            MsgId.MsgBallMatchStartResp -> {
                val resp = BallMatchStartResp.parseFrom(msg.body)
                if (resp.code == ErrorCode.ErrOk) {
                    state.matchingBall = true
                } else {
                    state.matchingBall = false
                    metrics.recordError(resp.code)
                }
            }
            MsgId.MsgBallMatchSuccessPush -> {
                val push = BallMatchSuccessPush.parseFrom(msg.body)
                enterBallRoom(state, push.roomId)
            }
            MsgId.MsgBallRoomSnapshotPush -> {
                val snap = BallRoomSnapshotPush.parseFrom(msg.body)
                enterBallRoom(state, snap.roomId)
            }
            MsgId.MsgBallAoiSyncPush -> {
                metrics.onAoiFrame()
            }
            MsgId.MsgBallRankSyncPush -> {
                metrics.onRankSync()
            }
            MsgId.MsgBallGameOverPush -> {
                BallGameOverPush.parseFrom(msg.body)
                if (state.inBallRoom) {
                    state.inBallRoom = false
                    state.ballRoomId = 0L
                    metrics.onLeaveRoom()
                }
                metrics.onGameFinished()
                state.matchingBall = false
                requestBallMatch(state, client)
            }
            else -> {
                // 其余常规推送无需压测脚本额外响应
            }
        }
    }

    private fun enterBallRoom(state: RobotSessionState, roomId: Long) {
        state.matchingBall = false
        state.ballRoomId = roomId
        if (!state.inBallRoom) {
            state.inBallRoom = true
            state.dirAngleRad = Random.nextDouble(0.0, Math.PI * 2.0)
            metrics.onEnterRoom()
        }
    }

    private fun requestBallMatch(state: RobotSessionState, client: RobotWsClient) {
        state.matchingBall = true
        client.sendProto(
            MsgId.MsgBallMatchStartReq,
            BallMatchStartReq.newBuilder()
                .setTierId(tierId)
                .setUseBoostVoucher(false)
                .build(),
        )
    }

    private fun driveBallActions(state: RobotSessionState, client: RobotWsClient, stepCounter: Int) {
        // 每 0.75 秒随机微调方向角，模拟玩家平滑游走
        if (stepCounter % 3 == 0) {
            state.dirAngleRad += Random.nextDouble(-0.9, 0.9)
        }
        val dx = cos(state.dirAngleRad).toFloat()
        val dy = sin(state.dirAngleRad).toFloat()
        client.sendProto(
            MsgId.MsgBallMoveDirReq,
            BallMoveDirReq.newBuilder()
                .setRoomId(state.ballRoomId)
                .setDirX(dx)
                .setDirY(dy)
                .setSpeedRatio(1.0f)
                .build(),
        )
        metrics.onMoveSent()

        // 每 6 秒概率触发一次分身冲刺
        if (stepCounter % 24 == 0 && Random.nextInt(100) < 40) {
            client.sendProto(
                MsgId.MsgBallSplitReq,
                BallSplitReq.newBuilder().setRoomId(state.ballRoomId).build(),
            )
            metrics.onSplitSent()
        }

        // 每 4 秒概率触发一次吐孢子
        if (stepCounter % 16 == 8 && Random.nextInt(100) < 35) {
            client.sendProto(
                MsgId.MsgBallEjectReq,
                BallEjectReq.newBuilder().setRoomId(state.ballRoomId).build(),
            )
            metrics.onEjectSent()
        }
    }
}
