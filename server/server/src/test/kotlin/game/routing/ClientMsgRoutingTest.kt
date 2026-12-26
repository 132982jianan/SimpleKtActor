package game.routing

import game.center.rpc.CenterRpcImpl
import game.common.actor.Actor
import game.common.proto.ClientMsgProtocol
import game.common.service.SingletonFactory
import game.common.service.registry.ServiceRegistry
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.clientMessage.registry.PlayerRequestRegistry
import game.game.modules.account.actor.AccountActor
import game.game.modules.player.actor.PlayerActor
import game.game.modules.session.actor.SessionActor
import game.proto.*
import game.rpc.proto.CenterChatHistoryAsk
import game.rpc.proto.CenterGuildInfoAsk
import game.rpc.proto.CenterGuildListAsk
import game.rpc.proto.CenterRpcServiceGrpc
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class ClientMsgRoutingTest {
    @Test
    fun everyClientRequestHasExactlyOneEntryInGame() {
        val components = ServiceRegistry.scan("game.common", "game.game")
        SingletonFactory.register(components)
        try {
            components.forEach { it.onInit() }
            val handlers = components.filterIsInstance<AbsPlayerRequestHandler<*, *>>()
            val requests = MsgId.values().filter(ClientMsgProtocol::isRequest)
            assertEquals(requests.toSet(), handlers.map { it.msgId }.toSet())
            assertEquals(requests.size, handlers.size)
            val registry = SingletonFactory.getInst(PlayerRequestRegistry::class.java)
            for (id in requests) {
                when (id) {
                    MsgId.MsgHeartBeatReq, MsgId.MsgAccountLoginReq -> {
                        assertNotNull(registry.find<SessionActor>(id))
                    }
                    MsgId.MsgSectorListReq, MsgId.MsgPlayerLoginReq -> {
                        assertNotNull(registry.find<AccountActor>(id))
                    }
                    else -> {
                        val handler = assertNotNull(registry.find<PlayerActor>(id))
                        if (id.name.startsWith("MsgGuild") || id.name.startsWith("MsgFriend")) {
                            val domain = if (id.name.startsWith("MsgGuild")) "guild" else "friend"
                            assertEquals("game.game.modules.$domain.handler", handler.javaClass.packageName)
                        }
                    }
                }
            }
            assertNull(registry.find<PlayerActor>(MsgId.MsgPlayerLoginReq))
        } finally {
            SingletonFactory.clear()
        }
    }

    @Test
    fun centerAnswersContainTheTypedClientResponse() = runBlocking {
        val components = ServiceRegistry.scan("game.common", "game.center")
        SingletonFactory.register(components)
        try {
            components.forEach { it.onInit() }
            components.forEach { it.onAfterInit() }
            assertTrue(components.none { it is AbsPlayerRequestHandler<*, *> })
            val rpc = SingletonFactory.getInst(CenterRpcImpl::class.java)
            val chat = rpc.chatHistory(CenterChatHistoryAsk.newBuilder().setPlayerId(1)
                .setRequest(ChatHistoryReq.newBuilder().setChannel(ChatChannel.ChatWorld)).build())
            assertTrue(chat.hasResponse())
            assertEquals(ErrorCode.ErrOk, chat.response.code)
            assertEquals(ChatChannel.ChatWorld, chat.response.channel)
            val guild = rpc.guildInfo(CenterGuildInfoAsk.newBuilder().setPlayerId(1).build())
            assertTrue(guild.hasResponse())
            assertEquals(ErrorCode.ErrOk, guild.response.code)
            assertFalse(guild.response.hasGuild())

            val method = CenterRpcServiceGrpc.getGuildListMethod()
            val ask = CenterGuildListAsk.newBuilder().setPlayerId(1)
                .setRequest(GuildListReq.newBuilder().setKeyword("test")).build()
            val answer = rpc.guildList(method.parseRequest(ask.toByteString().newInput()))
            val decoded = method.parseResponse(answer.toByteString().newInput())
            assertTrue(decoded.hasResponse())
            assertEquals(ErrorCode.ErrOk, decoded.response.code)
            assertEquals(MsgId.MsgGuildListResp, ClientMsgProtocol.resolveOutboundMsgId(decoded.response))
        } finally {
            SingletonFactory.clear()
        }
    }

    @Test
    fun invalidRequestKeepsItsResponseTypeAndBalance() {
        val reply = ClientMsgProtocol.buildInvalidRequestReply(MsgId.MsgFriendSendGiftReq, remainBeans = 980)
        assertEquals(MsgId.MsgFriendSendGiftResp, reply.msgId)
        val gift = FriendSendGiftResp.parseFrom(reply.body)
        assertEquals(980L, gift.remainBeans)
        assertEquals(ErrorCode.ErrInvalidParam, gift.code)
    }
}
