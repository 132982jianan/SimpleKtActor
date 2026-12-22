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
        val sessionState = RobotSessionState(robotIndex = robotIndex, loginName = "${prefix}_${robotIndex}")
        val disconnected = AtomicBoolean(false)
        val loginStartMs = System.currentTimeMillis()
        lateinit var client: RobotWsClient

        client = RobotWsClient(
            eventLoopGroup = eventLoopGroup,
            scope = scope,
            onMessage = { clientMsg ->
                handleIncomingMessage(clientMsg, sessionState, client, loginStartMs)
            },
            onDisconnect = { cause ->
                if (disconnected.compareAndSet(false, true)) {
                    metrics.onDisconnected(sessionState.loggedIn, sessionState.inBallRoom)
                    if (cause != null) {
                        logger.debug { "机器人 ${sessionState.loginName} 连接异常断开: ${cause.message}" }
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
        } catch (exception: Exception) {
            metrics.onConnectFailure()
            logger.warn { "机器人 ${sessionState.loginName} 连接失败: ${exception.message}" }
            client.close()
            return
        }

        // 启动账号登录流程
        client.sendProto(
            MsgId.MsgAccountLoginReq,
            AccountLoginReq.newBuilder()
                .setLoginType(LoginType.LoginDebug)
                .setLoginName(sessionState.loginName)
                .setToken("")
                .build(),
        )

        val endAtMs = System.currentTimeMillis() + durationSec * 1000L
        var stepCounter = 0
        while (scope.isActive && System.currentTimeMillis() < endAtMs && client.isConnected()) {
            delay(250L)
            stepCounter++
            if (sessionState.inBallRoom && sessionState.ballRoomId > 0L) {
                driveBallActions(sessionState, client, stepCounter)
            } else if (sessionState.loggedIn && !sessionState.matchingBall && stepCounter % 16 == 0) {
                requestBallMatch(sessionState, client)
            }
        }

        if (disconnected.compareAndSet(false, true)) {
            metrics.onDisconnected(sessionState.loggedIn, sessionState.inBallRoom)
        }
        client.close()
    }

    private fun handleIncomingMessage(
        clientMsg: ClientMsg,
        sessionState: RobotSessionState,
        client: RobotWsClient,
        loginStartMs: Long,
    ) {
        when (clientMsg.msgId) {
            MsgId.MsgAccountLoginResp -> {
                val accountLoginResp = AccountLoginResp.parseFrom(clientMsg.body)
                sessionState.accountId = accountLoginResp.accountId
                client.sendProto(MsgId.MsgSectorListReq, SectorListReq.getDefaultInstance())
            }
            MsgId.MsgAccountFailPush -> {
                val accountFailPush = AccountFailPush.parseFrom(clientMsg.body)
                metrics.recordError(accountFailPush.code)
            }
            MsgId.MsgSectorListResp -> {
                client.sendProto(
                    MsgId.MsgPlayerLoginReq,
                    PlayerLoginReq.newBuilder().setSectorId(1).build(),
                )
            }
            MsgId.MsgPlayerLoginResp -> {
                val playerLoginResp = PlayerLoginResp.parseFrom(clientMsg.body)
                if (playerLoginResp.code != ErrorCode.ErrOk) {
                    metrics.recordError(playerLoginResp.code)
                    return
                }
                if (!sessionState.loggedIn) {
                    sessionState.loggedIn = true
                    sessionState.playerId = playerLoginResp.player.playerId
                    metrics.onLoginSuccess(System.currentTimeMillis() - loginStartMs)
                }
                if (!sessionState.mailChecked) {
                    sessionState.mailChecked = true
                    client.sendProto(MsgId.MsgMailListReq, MailListReq.getDefaultInstance())
                }
                client.sendProto(MsgId.MsgBallTierListReq, BallTierListReq.getDefaultInstance())
                requestBallMatch(sessionState, client)
            }
            MsgId.MsgMailListResp -> {
                val mailListResp = MailListResp.parseFrom(clientMsg.body)
                if (mailListResp.code != ErrorCode.ErrOk) {
                    metrics.recordError(mailListResp.code)
                    return
                }
                if (mailListResp.unclaimedCount > 0) {
                    client.sendProto(MsgId.MsgMailClaimReq, MailClaimReq.getDefaultInstance())
                }
            }
            MsgId.MsgMailClaimResp -> {
                val mailClaimResp = MailClaimResp.parseFrom(clientMsg.body)
                if (mailClaimResp.code == ErrorCode.ErrOk) {
                    metrics.onMailClaimed(mailClaimResp.updatedMailsCount)
                    client.sendProto(MsgId.MsgMailDeleteReq, MailDeleteReq.getDefaultInstance())
                } else {
                    metrics.recordError(mailClaimResp.code)
                }
            }
            MsgId.MsgBallMatchStartResp -> {
                val ballMatchStartResp = BallMatchStartResp.parseFrom(clientMsg.body)
                if (ballMatchStartResp.code == ErrorCode.ErrOk) {
                    sessionState.matchingBall = true
                } else {
                    sessionState.matchingBall = false
                    metrics.recordError(ballMatchStartResp.code)
                }
            }
            MsgId.MsgBallMatchSuccessPush -> {
                val ballMatchSuccessPush = BallMatchSuccessPush.parseFrom(clientMsg.body)
                enterBallRoom(sessionState, ballMatchSuccessPush.roomId)
            }
            MsgId.MsgBallRoomSnapshotPush -> {
                val ballRoomSnapshotPush = BallRoomSnapshotPush.parseFrom(clientMsg.body)
                enterBallRoom(sessionState, ballRoomSnapshotPush.roomId)
            }
            MsgId.MsgBallAoiSyncPush -> {
                metrics.onAoiFrame()
            }
            MsgId.MsgBallRankSyncPush -> {
                metrics.onRankSync()
            }
            MsgId.MsgBallGameOverPush -> {
                BallGameOverPush.parseFrom(clientMsg.body)
                if (sessionState.inBallRoom) {
                    sessionState.inBallRoom = false
                    sessionState.ballRoomId = 0L
                    metrics.onLeaveRoom()
                }
                metrics.onGameFinished()
                sessionState.matchingBall = false
                requestBallMatch(sessionState, client)
            }
            else -> {
                // 其余常规推送无需压测脚本额外响应
            }
        }
    }

    private fun enterBallRoom(sessionState: RobotSessionState, roomId: Long) {
        sessionState.matchingBall = false
        sessionState.ballRoomId = roomId
        if (!sessionState.inBallRoom) {
            sessionState.inBallRoom = true
            sessionState.dirAngleRad = Random.nextDouble(0.0, Math.PI * 2.0)
            metrics.onEnterRoom()
        }
    }

    private fun requestBallMatch(sessionState: RobotSessionState, client: RobotWsClient) {
        sessionState.matchingBall = true
        client.sendProto(
            MsgId.MsgBallMatchStartReq,
            BallMatchStartReq.newBuilder()
                .setTierId(tierId)
                .setUseBoostVoucher(false)
                .build(),
        )
    }

    private fun driveBallActions(sessionState: RobotSessionState, client: RobotWsClient, stepCounter: Int) {
        // 每 0.75 秒随机微调方向角，模拟玩家平滑游走
        if (stepCounter % 3 == 0) {
            sessionState.dirAngleRad += Random.nextDouble(-0.9, 0.9)
        }
        val dx = cos(sessionState.dirAngleRad).toFloat()
        val dy = sin(sessionState.dirAngleRad).toFloat()
        client.sendProto(
            MsgId.MsgBallMoveDirReq,
            BallMoveDirReq.newBuilder()
                .setRoomId(sessionState.ballRoomId)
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
                BallSplitReq.newBuilder().setRoomId(sessionState.ballRoomId).build(),
            )
            metrics.onSplitSent()
        }

        // 每 4 秒概率触发一次吐孢子
        if (stepCounter % 16 == 8 && Random.nextInt(100) < 35) {
            client.sendProto(
                MsgId.MsgBallEjectReq,
                BallEjectReq.newBuilder().setRoomId(sessionState.ballRoomId).build(),
            )
            metrics.onEjectSent()
        }
    }
}
