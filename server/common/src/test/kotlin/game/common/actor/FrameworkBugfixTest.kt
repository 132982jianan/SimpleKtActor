package game.common.actor

import game.common.coroutine.Dispatcher
import game.common.netty.CryptServerCodec
import game.common.time.GameClock
import game.rpc.proto.AuctionInitAnswer
import game.rpc.proto.AuctionInitAsk
import game.rpc.proto.SessionConnectedAnswer
import game.rpc.proto.SessionConnectedAsk
import game.rpc.proto.SessionShutdownAnswer
import game.rpc.proto.SessionShutdownAsk
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.channel.embedded.EmbeddedChannel
import java.security.KeyPairGenerator
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class FrameworkBugfixTest {
    private data class TestActorId(val id: Long) : ActorIdBase
    private data class TestActorState(var value: Int) : ActorStateBase<TestActorId>

    @Test
    fun `failed spawn closes actor instead of leaving zombie`() = runBlocking {
        val manager = ActorManagerService()
        val attempt = AtomicInteger(0)
        manager.serve<TestActorId, TestActorState> {
            protoRequestSpawn<AuctionInitAsk, AuctionInitAnswer> { actor, _ ->
                val count = attempt.incrementAndGet()
                if (count == 1) {
                    throw IllegalStateException("模拟首次初始化失败")
                }
                actor.state = TestActorState(count)
                AuctionInitAnswer.newBuilder().setOk(true).build()
            }
        }

        val actorId = TestActorId(1L)
        assertFailsWith<IllegalStateException> {
            manager.callProto<TestActorId, AuctionInitAsk, AuctionInitAnswer>(actorId, AuctionInitAsk.getDefaultInstance())
        }

        val retryAnswer = manager.callProto<TestActorId, AuctionInitAsk, AuctionInitAnswer>(
            actorId,
            AuctionInitAsk.getDefaultInstance(),
        )
        assertNotNull(retryAnswer)
        assertTrue(retryAnswer.ok)
        assertEquals(2, attempt.get())

        manager.onShutdown()
    }

    @Test
    fun `requestSpawn waits for closing actor instead of failing during close window`() = runBlocking {
        val manager = ActorManagerService()
        val closeHookStarted = CompletableDeferred<Unit>()
        val allowCloseHookFinish = CompletableDeferred<Unit>()
        val closeHookFinished = AtomicBoolean(false)
        val spawnCount = AtomicInteger(0)

        manager.serve<TestActorId, TestActorState> {
            protoRequestSpawn<AuctionInitAsk, AuctionInitAnswer> { actor, spawning ->
                if (spawning) {
                    val seq = spawnCount.incrementAndGet()
                    actor.state = TestActorState(seq)
                    if (seq == 1) {
                        actor.onClose {
                            closeHookStarted.complete(Unit)
                            allowCloseHookFinish.await()
                            closeHookFinished.set(true)
                        }
                    }
                }
                AuctionInitAnswer.newBuilder().setOk(true).build()
            }
            protoRequest<SessionShutdownAsk, SessionShutdownAnswer> { actor ->
                actor.close()
                SessionShutdownAnswer.newBuilder().setOk(true).build()
            }
        }

        val actorId = TestActorId(2L)
        val first = manager.callProto<TestActorId, AuctionInitAsk, AuctionInitAnswer>(
            actorId,
            AuctionInitAsk.getDefaultInstance(),
        )
        assertNotNull(first)
        assertTrue(first.ok)

        // 触发关闭，让旧 Actor 停在 closeHook 中（仍处于 Map 移除前的关闭窗口）
        manager.postProto(actorId, SessionShutdownAsk.getDefaultInstance())
        withTimeout(3_000L) { closeHookStarted.await() }

        // 在关闭窗口期并发发起新的 requestSpawn
        val respawnDeferred = async {
            manager.callProto<TestActorId, AuctionInitAsk, AuctionInitAnswer>(
                actorId,
                AuctionInitAsk.getDefaultInstance(),
            )
        }
        delay(50)
        // 旧 Actor 钩子未完成前，新 Actor 不应抢先启动
        assertEquals(1, spawnCount.get())

        allowCloseHookFinish.complete(Unit)
        val respawnAnswer = withTimeout(3_000L) { respawnDeferred.await() }
        assertNotNull(respawnAnswer)
        assertTrue(respawnAnswer.ok)
        assertTrue(closeHookFinished.get())
        assertEquals(2, spawnCount.get())

        manager.onShutdown()
    }

    @Test
    fun `actor close hook runs under NonCancellable even on shutdown cancellation`() = runBlocking {
        val manager = ActorManagerService()
        val hookExecuted = CompletableDeferred<Boolean>()
        manager.serve<TestActorId, TestActorState> {
            protoRequestSpawn<AuctionInitAsk, AuctionInitAnswer> { actor, spawning ->
                if (spawning) {
                    actor.state = TestActorState(1)
                    actor.onClose {
                        delay(30)
                        hookExecuted.complete(true)
                    }
                }
                AuctionInitAnswer.newBuilder().setOk(true).build()
            }
        }

        val actorId = TestActorId(3L)
        assertNotNull(
            manager.callProto<TestActorId, AuctionInitAsk, AuctionInitAnswer>(actorId, AuctionInitAsk.getDefaultInstance()),
        )
        manager.onShutdown()
        assertTrue(withTimeout(3_000L) { hookExecuted.await() })
    }

    @Test
    fun `actor registry rejects duplicate ask and duplicate group and invalid bounded suspend config`() {
        val manager = ActorManagerService()
        assertFailsWith<IllegalArgumentException> {
            manager.serve<TestActorId, TestActorState> {
                protoRequest<SessionShutdownAsk, SessionShutdownAnswer> { SessionShutdownAnswer.getDefaultInstance() }
                protoRequest<SessionShutdownAsk, SessionShutdownAnswer> { SessionShutdownAnswer.getDefaultInstance() }
            }
        }
        assertFailsWith<IllegalArgumentException> {
            manager.serve<TestActorId, TestActorState> {
                protoRequest<SessionShutdownAsk, AuctionInitAnswer> { AuctionInitAnswer.getDefaultInstance() }
            }
        }
        assertFailsWith<IllegalArgumentException> {
            manager.serve<TestActorId, TestActorState>(capacity = 16, onBufferOverflow = BufferOverflow.SUSPEND) {
                protoSpawn<SessionConnectedAsk, SessionConnectedAnswer> { SessionConnectedAnswer.getDefaultInstance() }
            }
        }
        manager.serve<TestActorId, TestActorState> {
            protoSpawn<SessionConnectedAsk, SessionConnectedAnswer> { SessionConnectedAnswer.getDefaultInstance() }
        }
        assertFailsWith<IllegalArgumentException> {
            manager.serve<TestActorId, TestActorState> {
                protoSpawn<SessionConnectedAsk, SessionConnectedAnswer> { SessionConnectedAnswer.getDefaultInstance() }
            }
        }
    }

    @Test
    fun `single-arg protoRequestSpawn spawns once and handles subsequent requests`() = runBlocking {
        val manager = ActorManagerService()
        val initCount = AtomicInteger(0)

        manager.serve<TestActorId, TestActorState> {
            protoRequestSpawn<AuctionInitAsk, AuctionInitAnswer> { actor ->
                if (!actor.hasState()) {
                    initCount.incrementAndGet()
                    actor.state = TestActorState(0)
                }
                actor.state.value += 1
                AuctionInitAnswer.newBuilder().setOk(actor.state.value > 0).build()
            }
        }

        val actorId = TestActorId(101L)
        assertTrue(manager.callProto<TestActorId, AuctionInitAsk, AuctionInitAnswer>(actorId, AuctionInitAsk.getDefaultInstance())!!.ok)
        assertTrue(manager.callProto<TestActorId, AuctionInitAsk, AuctionInitAnswer>(actorId, AuctionInitAsk.getDefaultInstance())!!.ok)
        assertEquals(1, initCount.get())

        manager.onShutdown()
    }

    @Test
    fun `dispatcher pool sizes match core and allow core thread timeout`() {
        assertEquals(Dispatcher.actorExecutor.corePoolSize, Dispatcher.actorExecutor.maximumPoolSize)
        assertTrue(Dispatcher.actorExecutor.allowsCoreThreadTimeOut())
        assertEquals(Dispatcher.schedulerExecutor.corePoolSize, Dispatcher.schedulerExecutor.maximumPoolSize)
        assertTrue(Dispatcher.schedulerExecutor.allowsCoreThreadTimeOut())
    }

    @Test
    fun `game clock concurrent offset updates never roll back`() = runBlocking(Dispatchers.Default) {
        GameClock.gmUpdateServerTimeOffset(0L, forceReset = true)
        try {
            val offsets = (1L..500L).map { it * 1_000L }.shuffled()
            offsets.map { offset ->
                async { GameClock.gmUpdateServerTimeOffset(offset, forceReset = false) }
            }.awaitAll()
            assertEquals(500_000L, GameClock.gmTimeOffsetMillis())
            assertFalse(GameClock.gmUpdateServerTimeOffset(100_000L, forceReset = false))
            assertEquals(500_000L, GameClock.gmTimeOffsetMillis())
        } finally {
            GameClock.gmUpdateServerTimeOffset(0L, forceReset = true)
        }
    }

    private fun newChannelLifecycleTracker(
        activeCount: AtomicInteger,
        inactiveCount: AtomicInteger,
    ): ChannelInboundHandlerAdapter {
        return object : ChannelInboundHandlerAdapter() {
            override fun channelActive(ctx: ChannelHandlerContext) {
                activeCount.incrementAndGet()
            }

            override fun channelInactive(ctx: ChannelHandlerContext) {
                inactiveCount.incrementAndGet()
            }
        }
    }

    @Test
    fun `crypt server codec suppresses pre-handshake channelInactive and rejects weak rsa key`() {
        val activeCount = AtomicInteger(0)
        val inactiveCount = AtomicInteger(0)

        // 未完成握手即断开：channelActive 与 channelInactive 均不应向下游传播
        val channelBeforeHandshake = EmbeddedChannel(
            CryptServerCodec(),
            newChannelLifecycleTracker(activeCount, inactiveCount),
        )
        channelBeforeHandshake.close().syncUninterruptibly()
        assertEquals(0, activeCount.get())
        assertEquals(0, inactiveCount.get())

        // 发送过短 RSA 公钥（512 bit）应拒绝并关闭连接，且不触发下游 active/inactive
        val weakKeyGen = KeyPairGenerator.getInstance("RSA").apply { initialize(512) }
        val weakPubBytes = weakKeyGen.generateKeyPair().public.encoded
        val weakChannel = EmbeddedChannel(
            CryptServerCodec(),
            newChannelLifecycleTracker(activeCount, inactiveCount),
        )
        weakChannel.writeInbound(Unpooled.wrappedBuffer(weakPubBytes))
        assertFalse(weakChannel.isOpen)
        assertEquals(0, activeCount.get())
        assertEquals(0, inactiveCount.get())

        // 正常 2048 bit RSA 握手完成后，断开应正常成对触发 active 与 inactive
        val validKeyGen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val validPubBytes = validKeyGen.generateKeyPair().public.encoded
        val validChannel = EmbeddedChannel(
            CryptServerCodec(),
            newChannelLifecycleTracker(activeCount, inactiveCount),
        )
        validChannel.writeInbound(Unpooled.wrappedBuffer(validPubBytes))
        assertTrue(validChannel.isOpen)
        assertEquals(1, activeCount.get())
        assertEquals(0, inactiveCount.get())
        validChannel.close().syncUninterruptibly()
        assertEquals(1, inactiveCount.get())
    }
}
