package game.robot.client

import io.netty.buffer.ByteBuf
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.MessageToMessageCodec
import io.netty.handler.codec.http.websocketx.WebSocketClientProtocolHandler
import kotlinx.coroutines.CompletableDeferred
import java.security.KeyPair
import java.security.KeyPairGenerator
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/*
 * 功能：客户端侧 RSA/AES 混合加密编解码器，严格字节级对齐服务端 CryptServerCodec。
 * 1. WebSocket 握手完成后发送 X.509 DER 编码的 1024 位 RSA 公钥；
 * 2. 收到首帧 RSA/ECB/PKCS1Padding 加密的 128 位 AES 密钥后用私钥解密并完成握手；
 * 3. 握手完成后全部上下行帧使用 AES/ECB/PKCS5Padding 加解密。
 */
class CryptClientCodec(
    private val handshakeFuture: CompletableDeferred<Unit>,
) : MessageToMessageCodec<ByteBuf, ByteBuf>() {
    private val rsaKeyPair: KeyPair = KeyPairGenerator.getInstance("RSA").apply {
        initialize(1024)
    }.generateKeyPair()

    @Volatile
    private var aesKey: SecretKey? = null
    private val aesEncryptor: Cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
    private val aesDecryptor: Cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")

    /*
     * 功能：监听 WebSocket 握手完成事件并主动发送 RSA 公钥帧。
     */
    override fun userEventTriggered(channelHandlerContext: ChannelHandlerContext, event: Any) {
        if (event == WebSocketClientProtocolHandler.ClientHandshakeStateEvent.HANDSHAKE_COMPLETE) {
            sendRsaPublicKey(channelHandlerContext)
        }
        super.userEventTriggered(channelHandlerContext, event)
    }

    /*
     * 功能：主动写入 RSA X.509 公钥字节，供通道激活或单元测试直接触发握手。
     */
    fun sendRsaPublicKey(channelHandlerContext: ChannelHandlerContext) {
        val publicKeyBytes = rsaKeyPair.public.encoded
        channelHandlerContext.writeAndFlush(Unpooled.wrappedBuffer(publicKeyBytes))
    }

    /*
     * 功能：解密服务端下行的加密 AES 密钥或业务 AES 密文帧。
     */
    override fun decode(channelHandlerContext: ChannelHandlerContext, byteBuf: ByteBuf, out: MutableList<Any>) {
        val bytes = ByteArray(byteBuf.readableBytes())
        byteBuf.readBytes(bytes)
        if (bytes.isEmpty()) {
            return
        }

        if (aesKey == null) {
            try {
                val rsaCipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                rsaCipher.init(Cipher.DECRYPT_MODE, rsaKeyPair.private)
                val rawAesKey = rsaCipher.doFinal(bytes)
                val secretKey = SecretKeySpec(rawAesKey, "AES")
                aesEncryptor.init(Cipher.ENCRYPT_MODE, secretKey)
                aesDecryptor.init(Cipher.DECRYPT_MODE, secretKey)
                aesKey = secretKey
                handshakeFuture.complete(Unit)
            } catch (exception: Exception) {
                handshakeFuture.completeExceptionally(exception)
                channelHandlerContext.close()
            }
            return
        }

        val decryptedBytes = aesDecryptor.doFinal(bytes)
        out.add(Unpooled.wrappedBuffer(decryptedBytes))
    }

    /*
     * 功能：在握手完成后加密上行 Protobuf 帧；握手首包公钥帧直接明文透传。
     */
    override fun encode(channelHandlerContext: ChannelHandlerContext, byteBuf: ByteBuf, out: MutableList<Any>) {
        val currentAesKey = aesKey
        if (currentAesKey == null) {
            out.add(byteBuf.retain())
            return
        }
        val plainBytes = ByteArray(byteBuf.readableBytes())
        byteBuf.readBytes(plainBytes)
        val encryptedBytes = aesEncryptor.doFinal(plainBytes)
        out.add(Unpooled.wrappedBuffer(encryptedBytes))
    }

    override fun channelInactive(channelHandlerContext: ChannelHandlerContext) {
        if (!handshakeFuture.isCompleted) {
            handshakeFuture.completeExceptionally(IllegalStateException("WebSocket 在 RSA/AES 握手完成前断开"))
        }
        super.channelInactive(channelHandlerContext)
    }
}
