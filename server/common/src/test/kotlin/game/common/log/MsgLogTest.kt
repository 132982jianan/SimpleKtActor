package game.common.log

import game.common.actor.Actor
import com.google.protobuf.ByteString
import game.common.actor.ActorIdBase
import game.common.actor.ActorManagerService
import game.common.actor.ActorStateBase
import game.common.context.NodeContext
import game.common.coroutine.Dispatcher
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.proto.ClientMsgProtocol
import game.common.rpc.RpcClientLoggingInterceptor
import game.common.rpc.RpcLogHeaders
import game.common.rpc.RpcServerLoggingInterceptor
import game.proto.AccountFailPush
import game.proto.AccountLoginReq
import game.proto.ErrorCode
import game.proto.GomokuMoveReq
import game.proto.GomokuMoveResp
import game.proto.LoginType
import game.proto.MsgId
import game.rpc.proto.AuctionInitAnswer
import game.rpc.proto.AuctionInitAsk
import game.rpc.proto.DaemonReloadConfigAnswer
import game.rpc.proto.DaemonReloadConfigAsk
import game.rpc.proto.DaemonRpcServiceGrpcKt
import io.github.oshai.kotlinlogging.Level
import io.grpc.ManagedChannelBuilder
import io.grpc.Metadata
import io.grpc.ServerBuilder
import io.grpc.ServerCall
import io.grpc.Status
import io.grpc.StatusException
import io.grpc.kotlin.CoroutineContextServerInterceptor
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.LoggerContext
import org.apache.logging.log4j.core.appender.AbstractAppender

class MsgLogTest {
    private data object MockAuctionActorId : ActorIdBase {
        override fun toString(): String = "AuctionActorId"
    }

    private class MockAuctionState : ActorStateBase<MockAuctionActorId>

    @Test
    fun `client message log formats pre-login and post-login identities`() {
        val loginReq = AccountLoginReq.newBuilder()
            .setLoginType(LoginType.LoginDebug)
            .setLoginName("alice")
            .build()
        val preLoginRecv = MsgLog.formatClientMessageLine(
            directionTag = "RECV",
            accountId = null,
            playerId = null,
            msgId = MsgId.MsgAccountLoginReq,
            message = loginReq,
            bodySize = loginReq.serializedSize,
        )
        assertTrue(preLoginRecv.startsWith("[RECV][-][-] MsgAccountLoginReq size="))
        assertTrue(preLoginRecv.contains("\"loginName\":\"alice\""))

        val failPush = AccountFailPush.newBuilder()
            .setCode(ErrorCode.LoginAlreadyLogin)
            .setMessage("already online")
            .build()
        val preLoginSend = MsgLog.formatClientMessageLine(
            directionTag = "SEND",
            accountId = null,
            playerId = null,
            msgId = MsgId.MsgAccountFailPush,
            message = failPush,
            bodySize = failPush.serializedSize,
        )
        assertTrue(preLoginSend.startsWith("[SEND][-][-] MsgAccountFailPush size="))
        assertTrue(preLoginSend.contains("\"code\":\"LoginAlreadyLogin\""))

        val accountStageRecv = MsgLog.formatClientMessageLine(
            directionTag = "RECV",
            accountId = "LoginDebug_alice",
            playerId = null,
            msgId = MsgId.MsgSectorListReq,
            message = ClientMsgProtocol.parseMessage(MsgId.MsgSectorListReq, ByteString.EMPTY),
            bodySize = 0,
        )
        assertEquals("[RECV][LoginDebug_alice][-] MsgSectorListReq size=0 msg={}", accountStageRecv)

        val moveReq = GomokuMoveReq.newBuilder().setX(7).setY(8).build()
        val inGameRecv = MsgLog.formatClientMessageLine(
            directionTag = "RECV",
            accountId = "LoginDebug_alice",
            playerId = 10001L,
            msgId = MsgId.MsgGomokuMoveReq,
            message = moveReq,
            bodySize = moveReq.serializedSize,
        )
        assertTrue(inGameRecv.startsWith("[RECV][LoginDebug_alice][10001] MsgGomokuMoveReq size="))
        assertTrue(inGameRecv.contains("\"x\":7"))
        assertTrue(inGameRecv.contains("\"y\":8"))

        val moveResp = GomokuMoveResp.newBuilder().setCode(ErrorCode.ErrOk).build()
        val largeSend = MsgLog.formatClientMessageLine(
            directionTag = "SEND",
            accountId = "LoginDebug_alice",
            playerId = 10001L,
            msgId = MsgId.MsgGomokuMoveResp,
            message = moveResp,
            bodySize = 8192,
        )
        assertEquals("[SEND][LoginDebug_alice][10001] MsgGomokuMoveResp size=8192", largeSend)
    }

    @Test
    fun `actor origin labels and log levels match expectations`() {
        assertEquals("AuctionActor", CallOrigin.formatActorLabel("AuctionActorId"))
        assertEquals("PlayerActor(10001)", CallOrigin.formatActorLabel("PlayerActorId(playerId=10001)"))
        assertEquals("AccountActor(LoginDebug_alice)", CallOrigin.formatActorLabel("AccountActorId(accountId=LoginDebug_alice)"))

        assertEquals(Level.TRACE, MsgLog.resolveClientMsgLogLevel(MsgId.MsgHeartBeatReq))
        assertEquals(Level.TRACE, MsgLog.resolveClientMsgLogLevel(MsgId.MsgHeartBeatResp))
        assertEquals(Level.INFO, MsgLog.resolveClientMsgLogLevel(MsgId.MsgGomokuMoveReq))
        assertEquals(Level.INFO, MsgLog.resolveClientMsgLogLevel(MsgId.MsgGomokuMoveResp))
        assertEquals(Level.DEBUG, MsgLog.resolveRpcLogLevel("DaemonRpcService/NodeStatus"))
        assertEquals(Level.INFO, MsgLog.resolveRpcLogLevel("CenterRpcService/JoinGomokuMatch"))
        assertEquals(Level.TRACE, MsgLog.resolveActorLogLevel("SessionClientMsgAsk"))
        assertEquals(Level.INFO, MsgLog.resolveActorLogLevel("AuctionInitAsk"))

        for (msgId in MsgId.values()) {
            if (msgId == MsgId.MsgNone || msgId == MsgId.UNRECOGNIZED) {
                continue
            }
            assertNotNull(ClientMsgProtocol.parseMessage(msgId, ByteString.EMPTY), "缺少解析器: $msgId")
        }
    }

    @Test
    fun `grpc and actor logs trace full caller-to-target flow`() = runBlocking {
        NodeContext.initIdentity(NodeKind.center, NodeId(1))
        val capturedRpcMessages = CopyOnWriteArrayList<String>()
        val capturedActorMessages = CopyOnWriteArrayList<String>()
        val loggerContext = LogManager.getContext(false) as LoggerContext
        val rootLoggerConfig = loggerContext.configuration.rootLogger
        val testAppender = object : AbstractAppender("FlowLogTestAppender", null, null, true, emptyArray()) {
            override fun append(event: LogEvent) {
                when (event.loggerName) {
                    "RpcMsg" -> capturedRpcMessages.add(event.message.formattedMessage)
                    "ActorMsg" -> capturedActorMessages.add(event.message.formattedMessage)
                }
            }
        }
        testAppender.start()
        rootLoggerConfig.addAppender(testAppender, org.apache.logging.log4j.Level.INFO, null)
        loggerContext.updateLoggers()

        val actorManagerService = ActorManagerService()
        actorManagerService.serve<MockAuctionActorId, MockAuctionState> {
            protoRequestSpawn<AuctionInitAsk, AuctionInitAnswer> { actor, spawning ->
                if (spawning) {
                    actor.state = MockAuctionState()
                }
                AuctionInitAnswer.newBuilder().setOk(true).build()
            }
        }

        var failNext = false
        val serviceImpl = object : DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineImplBase() {
            override suspend fun reloadConfig(request: DaemonReloadConfigAsk): DaemonReloadConfigAnswer {
                if (failNext) {
                    throw Status.INTERNAL.withDescription("boom").asRuntimeException()
                }
                actorManagerService.callProto<MockAuctionActorId, AuctionInitAsk, AuctionInitAnswer>(
                    MockAuctionActorId,
                    AuctionInitAsk.getDefaultInstance(),
                )
                return DaemonReloadConfigAnswer.newBuilder()
                    .setNodeKind("center")
                    .setNodeId(1)
                    .setOk(true)
                    .setMessage("reloaded")
                    .build()
            }
        }
        val grpcServer = ServerBuilder.forPort(0)
            .intercept(object : CoroutineContextServerInterceptor() {
                override fun coroutineContext(call: ServerCall<*, *>, headers: Metadata): CoroutineContext {
                    val sourceOrigin = headers.get(RpcLogHeaders.SOURCE_ORIGIN_KEY)?.takeIf { it.isNotBlank() }
                    val servicePrefix = RpcLogHeaders.extractServicePrefix(call.methodDescriptor.fullMethodName)
                    if (sourceOrigin != null) {
                        return Dispatcher.Actor + CallOriginContext(sourceOrigin, servicePrefix)
                    }
                    return Dispatcher.Actor
                }
            })
            .intercept(RpcServerLoggingInterceptor())
            .addService(serviceImpl)
            .build()
            .start()
        val channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpcServer.port)
            .usePlaintext()
            .intercept(RpcClientLoggingInterceptor("center1"))
            .build()
        try {
            // 1. 节点内启动流程：center1.CenterStart.start -> center1.AuctionActor
            withContext(CallOriginContext(CallOrigin.formatComponent("CenterStart.start"))) {
                val initAnswer = actorManagerService.callProto<MockAuctionActorId, AuctionInitAsk, AuctionInitAnswer>(
                    MockAuctionActorId,
                    AuctionInitAsk.getDefaultInstance(),
                )
                assertNotNull(initAnswer)
                assertTrue(initAnswer.ok)
            }
            assertTrue(capturedActorMessages.any {
                it.startsWith("[ACTOR-RECV][center1.CenterStart.start -> center1.AuctionActor] AuctionInitAsk ")
            })
            assertTrue(capturedActorMessages.any {
                it.startsWith("[ACTOR-SEND][center1.AuctionActor -> center1.CenterStart.start] AuctionInitAnswer cost=")
            })

            // 2. 跨节点 RPC + Actor 串联：game1.PlayerActor(10001) -> center1.DaemonRpcService/ReloadConfig -> center1.AuctionActor
            capturedRpcMessages.clear()
            capturedActorMessages.clear()
            val stub = DaemonRpcServiceGrpcKt.DaemonRpcServiceCoroutineStub(channel)
            val answer = withContext(CallOriginContext("game1.PlayerActor(10001)")) {
                stub.reloadConfig(DaemonReloadConfigAsk.getDefaultInstance())
            }
            assertTrue(answer.ok)

            assertTrue(capturedRpcMessages.any {
                it.startsWith("[RPC-SEND][game1.PlayerActor(10001) -> center1.DaemonRpcService/ReloadConfig] DaemonReloadConfigAsk ")
            })
            assertTrue(capturedRpcMessages.any {
                it.startsWith("[RPC-RECV][game1.PlayerActor(10001) -> center1.DaemonRpcService/ReloadConfig] DaemonReloadConfigAsk ")
            })
            assertTrue(capturedActorMessages.any {
                it.startsWith("[ACTOR-RECV][game1.PlayerActor(10001) -> center1.AuctionActor] AuctionInitAsk ")
            })
            assertTrue(capturedActorMessages.any {
                it.startsWith("[ACTOR-SEND][center1.AuctionActor -> game1.PlayerActor(10001)] AuctionInitAnswer cost=")
            })
            assertTrue(capturedRpcMessages.any {
                it.startsWith("[RPC-SEND][center1.DaemonRpcService/ReloadConfig -> game1.PlayerActor(10001)] DaemonReloadConfigAnswer cost=") &&
                    it.contains("\"message\":\"reloaded\"")
            })
            assertTrue(capturedRpcMessages.any {
                it.startsWith("[RPC-RECV][center1.DaemonRpcService/ReloadConfig -> game1.PlayerActor(10001)] DaemonReloadConfigAnswer cost=") &&
                    it.contains("\"ok\":true")
            })

            // 3. 异常路径：记录 [RPC-ERR]
            capturedRpcMessages.clear()
            failNext = true
            assertFailsWith<StatusException> {
                withContext(CallOriginContext("game1.PlayerActor(10001)")) {
                    stub.reloadConfig(DaemonReloadConfigAsk.getDefaultInstance())
                }
            }
            assertTrue(capturedRpcMessages.any {
                it.startsWith("[RPC-ERR][game1.PlayerActor(10001) -> center1.DaemonRpcService/ReloadConfig] cost=") &&
                    it.contains("status=INTERNAL")
            })
            assertFalse(capturedRpcMessages.any {
                it.startsWith("[RPC-RECV][center1.DaemonRpcService/ReloadConfig -> game1.PlayerActor(10001)]")
            })
        } finally {
            channel.shutdownNow()
            grpcServer.shutdownNow()
            rootLoggerConfig.removeAppender(testAppender.name)
            testAppender.stop()
            loggerContext.updateLoggers()
        }
    }

    @Test
    fun `http message log formats route params response error and truncation`() {
        val okLine = MsgLog.formatHttpLine(
            httpMethod = "GET",
            requestPath = "/game",
            statusCode = 200,
            costMillis = 2L,
            requestParams = "{}",
            responseBody = """{"ip":"127.0.0.1","port":20100}""",
        )
        assertEquals(
            """[HTTP] GET /game status=200 cost=2ms req={} resp={"ip":"127.0.0.1","port":20100}""",
            okLine,
        )

        val errLine = MsgLog.formatHttpErrorLine(
            httpMethod = "POST",
            requestPath = "/api/game-time/update",
            statusCode = 500,
            costMillis = 5L,
            requestParams = """{"body":{"action":"reset"}}""",
            exception = IllegalStateException("time sync failed"),
        )
        assertEquals(
            """[HTTP-ERR] POST /api/game-time/update status=500 cost=5ms req={"body":{"action":"reset"}} err=IllegalStateException: time sync failed""",
            errLine,
        )

        val longResponse = "x".repeat(5000)
        val truncatedLine = MsgLog.formatHttpLine(
            httpMethod = "GET",
            requestPath = "/api/config/global",
            statusCode = 200,
            costMillis = 1L,
            requestParams = "{}",
            responseBody = longResponse,
        )
        assertTrue(truncatedLine.contains("...(truncated,len=5000)"))
    }
}
