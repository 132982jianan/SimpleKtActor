package game.game.modules.session

import game.common.actor.ActorManagerService
import game.common.constant.PackageConstant
import game.common.rpc.DaemonRpcImpl
import game.common.service.SingletonFactory
import game.common.service.registry.ServiceRegistry
import game.common.time.GameClock
import game.game.modules.actorHandler.SessionActorHandler
import game.game.modules.session.model.SessionActorId
import game.proto.ClientMsg
import game.proto.GameTimeSyncPush
import game.proto.MsgId
import game.rpc.proto.DaemonUpdateGameTimeAsk
import game.rpc.proto.SessionPushAnswer
import game.rpc.proto.SessionPushAsk
import io.netty.channel.embedded.EmbeddedChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class SessionGameTimeTest {
    private val channels = listOf(EmbeddedChannel(), EmbeddedChannel())
    private val daemon = DaemonRpcImpl()
    private val actors: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    @Test
    fun `daemon pushes advances and resets to every session without a heartbeat`() = runBlocking {
        val previousOffset = GameClock.gmTimeOffsetMillis()
        SingletonFactory.register(ServiceRegistry.scan(PackageConstant.COMMON_SERVICES, PackageConstant.GAME_SERVICES))
        try {
            GameClock.gmUpdateServerTimeOffset(0, forceReset = true)
            SessionActorHandler().registerHandlers()
            for ((index, channel) in channels.withIndex()) {
                SessionService.postSessionActorConnected(index.toLong() + 1, channel)
            }
            checkUpdate(86_400_000L, reset = false, expected = true)
            checkUpdate(1L, reset = false, expected = false)
            checkUpdate(0L, reset = true, expected = true)
        } finally {
            SessionService.callAllSessionActorShutdown()
            for (channel in channels) {
                channel.finishAndReleaseAll()
            }
            GameClock.gmUpdateServerTimeOffset(previousOffset, forceReset = true)
            SingletonFactory.clear()
        }
    }

    private suspend fun checkUpdate(offset: Long, reset: Boolean, expected: Boolean) {
        val before = GameClock.systemNowMillis()
        val result = daemon.updateGameTime(
            DaemonUpdateGameTimeAsk.newBuilder().setOffsetMillis(offset).setForceReset(reset).build(),
        )
        assertEquals(expected, result.applied)
        for ((index, channel) in channels.withIndex()) {
            // 此标记排在调时通知之后，收到应答即可检查该会话的全部下行消息。
            val marker = SessionPushAsk.newBuilder().setMsgId(MsgId.MsgNone).build()
            assertNotNull(actors.callProto<SessionActorId, SessionPushAsk, SessionPushAnswer>(
                SessionActorId(index.toLong() + 1), marker,
            ))
            if (expected) {
                val message = assertNotNull(channel.readOutbound<ClientMsg>())
                assertEquals(MsgId.MsgGameTimeSyncPush, message.msgId)
                val time = GameTimeSyncPush.parseFrom(message.body).serverTime
                assertTrue(time in (before + offset)..(GameClock.systemNowMillis() + offset))
            }
            assertEquals(MsgId.MsgNone, channel.readOutbound<ClientMsg>().msgId)
            assertNull(channel.readOutbound<ClientMsg>())
        }
    }
}
