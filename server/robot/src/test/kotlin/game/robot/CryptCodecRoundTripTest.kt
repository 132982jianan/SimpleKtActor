package game.robot

import game.common.netty.CryptServerCodec
import game.proto.ClientMsg
import game.proto.HeartBeatReq
import game.proto.HeartBeatResp
import game.proto.MsgId
import game.robot.client.CryptClientCodec
import io.netty.buffer.ByteBuf
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.protobuf.ProtobufDecoder
import io.netty.handler.codec.protobuf.ProtobufEncoder
import io.netty.handler.codec.protobuf.ProtobufVarint32FrameDecoder
import io.netty.handler.codec.protobuf.ProtobufVarint32LengthFieldPrepender
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/*
 * 功能：验证压测机器人 CryptClientCodec 与服务端 CryptServerCodec 的 RSA/AES 握手及双向 ClientMsg 加解密字节级一致性。
 */
class CryptCodecRoundTripTest {
    @Test
    fun rsaAesHandshakeAndBidirectionalClientMsgRoundTrip() {
        val handshakeFuture = CompletableDeferred<Unit>()
        val clientCodec = CryptClientCodec(handshakeFuture)
        val clientChannel = EmbeddedChannel(
            ProtobufVarint32FrameDecoder(),
            ProtobufVarint32LengthFieldPrepender(),
            clientCodec,
            ProtobufDecoder(ClientMsg.getDefaultInstance()),
            ProtobufEncoder(),
        )
        val serverChannel = EmbeddedChannel(
            ProtobufVarint32FrameDecoder(),
            ProtobufVarint32LengthFieldPrepender(),
            CryptServerCodec(),
            ProtobufDecoder(ClientMsg.getDefaultInstance()),
            ProtobufEncoder(),
        )

        // 1. 客户端发送 X.509 RSA 公钥帧 -> 服务端生成 AES-128 密钥并返回 RSA 密文
        clientCodec.sendRsaPublicKey(clientChannel.pipeline().context(clientCodec))
        val pubKeyWire = clientChannel.readOutbound<ByteBuf>()
        assertTrue(pubKeyWire != null && pubKeyWire.readableBytes() > 0)

        serverChannel.writeInbound(pubKeyWire)
        val encryptedAesWire = serverChannel.readOutbound<ByteBuf>()
        assertTrue(encryptedAesWire != null && encryptedAesWire.readableBytes() > 0)

        // 2. 客户端解密 AES-128 密钥完成握手
        clientChannel.writeInbound(encryptedAesWire)
        assertTrue(handshakeFuture.isCompleted)

        // 3. 客户端加密发送 HeartBeatReq -> 服务端解密还原
        val reqBody = HeartBeatReq.newBuilder().setClientTime(1760000000000L).build()
        val reqPacket = ClientMsg.newBuilder()
            .setMsgId(MsgId.MsgHeartBeatReq)
            .setBody(reqBody.toByteString())
            .build()
        clientChannel.writeOutbound(reqPacket)
        val clientEncryptedWire = clientChannel.readOutbound<ByteBuf>()
        assertTrue(clientEncryptedWire != null)

        serverChannel.writeInbound(clientEncryptedWire)
        val serverReceived = serverChannel.readInbound<ClientMsg>()
        assertEquals(MsgId.MsgHeartBeatReq, serverReceived.msgId)
        assertEquals(1760000000000L, HeartBeatReq.parseFrom(serverReceived.body).clientTime)

        // 4. 服务端加密回写 HeartBeatResp -> 客户端解密还原
        val respBody = HeartBeatResp.newBuilder().setServerTime(1760000000123L).build()
        val respPacket = ClientMsg.newBuilder()
            .setMsgId(MsgId.MsgHeartBeatResp)
            .setBody(respBody.toByteString())
            .build()
        serverChannel.writeOutbound(respPacket)
        val serverEncryptedWire = serverChannel.readOutbound<ByteBuf>()
        assertTrue(serverEncryptedWire != null)

        clientChannel.writeInbound(serverEncryptedWire)
        val clientReceived = clientChannel.readInbound<ClientMsg>()
        assertEquals(MsgId.MsgHeartBeatResp, clientReceived.msgId)
        assertEquals(1760000000123L, HeartBeatResp.parseFrom(clientReceived.body).serverTime)

        clientChannel.finishAndReleaseAll()
        serverChannel.finishAndReleaseAll()
    }
}
