package game.game.modules.player.manager

import com.google.protobuf.ByteString
import com.google.protobuf.Message
import game.common.db.DbPlayer
import game.common.modules.event.EventService
import game.common.proto.ClientMsgProtocol
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerLoginAfterSyncEventData
import game.game.modules.event.model.PlayerLoginEventData
import game.game.modules.player.model.Player
import game.game.modules.session.SessionService
import game.proto.MsgId
import game.proto.PlayerDayChangedPush
import game.proto.PlayerInfoPush
import game.rpc.proto.CenterUpdateBriefAsk
import game.rpc.proto.SessionPushAsk

/*
 功能：负责玩家资料推送、客户端消息转发以及向 Center 同步玩家简要信息和跨日通知。
 */
object PlayerSyncManager : IService {
    private val sessionService: SessionService
        get() = SingletonFactory.getInst(SessionService::class.java)

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        eventService.register(PlayerLoginEventData::class.java, this, ::onPlayerLogin)
        eventService.register(PlayerLoginAfterSyncEventData::class.java, this, ::onPlayerLoginAfterSync)
    }

    private suspend fun onPlayerLogin(event: PlayerLoginEventData) {
        if (!event.login) {
            val push = PlayerDayChangedPush.newBuilder()
                .setServerTime(event.now)
                .setPlayer(event.player.dbPlayer.toBrief(online = true))
                .build()
            postToClient(event.player, push)
        }
    }

    private suspend fun onPlayerLoginAfterSync(event: PlayerLoginAfterSyncEventData) {
        if (!event.login) {
            postCenterUpdatePlayerBrief(event.player.dbPlayer, online = true)
        }
    }


    /*
     功能：将玩家简要资料和在线状态同步给 Center。
     */
    fun postCenterUpdatePlayerBrief(dbPlayer: DbPlayer, online: Boolean) {
        Cluster.postCenter { stub ->
            stub.updatePlayerBrief(
                CenterUpdateBriefAsk.newBuilder()
                    .setBrief(dbPlayer.toBrief(online))
                    .build(),
            )
        }
    }

    /*
     功能：向当前客户端推送最新的玩家资料与资产。
     */
    fun postPlayerInfoSync(player: Player) {
        postToClient(
            player,
            PlayerInfoPush.newBuilder()
                .setPlayer(player.dbPlayer.toBrief(online = true))
                .build(),
        )
    }

    /*
     功能：将业务响应或推送发送给玩家当前绑定的客户端连接。
     */
    fun postToClient(player: Player, message: Message) {
        postBytesToClient(player, ClientMsgProtocol.resolveOutboundMsgId(message), message.toByteString())
    }

    /*
     功能：将已编码的跨节点消息按原协议号转发给客户端。
     */
    fun postBytesToClient(player: Player, msgId: MsgId, body: ByteString) {
        sessionService.postSessionActorPush(
            SessionPushAsk.newBuilder()
                .setSessionId(player.sessionId)
                .setMsgId(msgId)
                .setBody(body)
                .setAccountId(player.dbPlayer.accountId)
                .setPlayerId(player.playerId)
                .build(),
        )
    }
}
