package game.room.modules.mj

import game.room.modules.mj.actor.MjRoomActor
import game.common.actor.Actor
import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.MjChiReq
import game.proto.MjChiResp
import game.proto.MjDiscardReq
import game.proto.MjDiscardResp
import game.proto.MjGangReq
import game.proto.MjGangResp
import game.proto.MjHuResp
import game.proto.MjPassResp
import game.proto.MjPengResp
import game.proto.MjPhase
import game.proto.MjTrusteeReq
import game.proto.MjTrusteeResp
import game.room.modules.mj.manager.MjRoomActorManager
import game.room.modules.mj.manager.MjRoomClaimManager
import game.room.modules.mj.manager.MjRoomLifecycleManager
import game.room.modules.mj.manager.MjRoomPlayManager
import game.room.modules.mj.manager.MjRoomTimerManager
import game.room.modules.mj.actor.MjRoomActorId
import game.room.modules.mj.actor.MjRoomActorState
import game.rpc.proto.MjRoomChatHistoryAnswer
import game.rpc.proto.MjRoomChatHistoryAsk
import game.rpc.proto.MjRoomChatSendAnswer
import game.rpc.proto.MjRoomChatSendAsk
import game.rpc.proto.MjRoomChiAnswer
import game.rpc.proto.MjRoomChiAsk
import game.rpc.proto.MjRoomCreateAnswer
import game.rpc.proto.MjRoomCreateAsk
import game.rpc.proto.MjRoomDiscardAnswer
import game.rpc.proto.MjRoomDiscardAsk
import game.rpc.proto.MjRoomGangAnswer
import game.rpc.proto.MjRoomGangAsk
import game.rpc.proto.MjRoomHuAnswer
import game.rpc.proto.MjRoomHuAsk
import game.rpc.proto.MjRoomPassAnswer
import game.rpc.proto.MjRoomPassAsk
import game.rpc.proto.MjRoomPengAnswer
import game.rpc.proto.MjRoomPengAsk
import game.rpc.proto.MjRoomPlayerOfflineAnswer
import game.rpc.proto.MjRoomPlayerOfflineAsk
import game.rpc.proto.MjRoomPlayerReconnectAnswer
import game.rpc.proto.MjRoomPlayerReconnectAsk
import game.rpc.proto.MjRoomTrusteeAnswer
import game.rpc.proto.MjRoomTrusteeAsk

/*
 功能：Room 节点经典大众麻将玩法领域的唯一对外服务入口。
 */
object MjRoomService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val mjRoomActorManager: MjRoomActorManager
        get() = SingletonFactory.getInst(MjRoomActorManager::class.java)

    private val mjRoomLifecycleManager: MjRoomLifecycleManager
        get() = SingletonFactory.getInst(MjRoomLifecycleManager::class.java)

    private val mjRoomPlayManager: MjRoomPlayManager
        get() = SingletonFactory.getInst(MjRoomPlayManager::class.java)

    private val mjRoomClaimManager: MjRoomClaimManager
        get() = SingletonFactory.getInst(MjRoomClaimManager::class.java)

    private val mjRoomTimerManager: MjRoomTimerManager
        get() = SingletonFactory.getInst(MjRoomTimerManager::class.java)

    // ==================== 外部投递至 MjRoomActor ====================

    /*
     功能：向 MjRoomActor 投递建房请求，创建纯内存四人麻将房间。
     */
    suspend fun callMjRoomActorCreate(mjRoomCreateAsk: MjRoomCreateAsk): MjRoomCreateAnswer {
        return mjRoomActorManager.callMjRoomActorCreate(mjRoomCreateAsk)
    }

    /*
     功能：向 MjRoomActor 投递玩家断线重连请求。
     */
    suspend fun callMjRoomActorPlayerReconnect(mjRoomPlayerReconnectAsk: MjRoomPlayerReconnectAsk): MjRoomPlayerReconnectAnswer {
        return mjRoomActorManager.callMjRoomActorPlayerReconnect(mjRoomPlayerReconnectAsk)
    }

    /*
     功能：向 MjRoomActor 投递玩家离线通知请求。
     */
    suspend fun callMjRoomActorPlayerOffline(mjRoomPlayerOfflineAsk: MjRoomPlayerOfflineAsk): MjRoomPlayerOfflineAnswer {
        return mjRoomActorManager.callMjRoomActorPlayerOffline(mjRoomPlayerOfflineAsk)
    }

    /*
     功能：停服时向本节点全部活跃 MjRoomActor 广播关闭通知。
     */
    suspend fun callAllMjRoomActorShutdown() {
        mjRoomActorManager.callAllMjRoomActorShutdown()
    }

    /*
     功能：将麻将出牌请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorDiscard(mjRoomDiscardAsk: MjRoomDiscardAsk): MjRoomDiscardAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomDiscardAsk.roomId), mjRoomDiscardAsk)
            ?: MjRoomDiscardAnswer.newBuilder()
                .setResponse(MjDiscardResp.newBuilder().setCode(ErrorCode.MjRoomNotFound))
                .build()
    }

    /*
     功能：将麻将吃牌请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorChi(mjRoomChiAsk: MjRoomChiAsk): MjRoomChiAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomChiAsk.roomId), mjRoomChiAsk)
            ?: MjRoomChiAnswer.newBuilder()
                .setResponse(MjChiResp.newBuilder().setCode(ErrorCode.MjRoomNotFound))
                .build()
    }

    /*
     功能：将麻将碰牌请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorPeng(mjRoomPengAsk: MjRoomPengAsk): MjRoomPengAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomPengAsk.roomId), mjRoomPengAsk)
            ?: MjRoomPengAnswer.newBuilder()
                .setResponse(MjPengResp.newBuilder().setCode(ErrorCode.MjRoomNotFound))
                .build()
    }

    /*
     功能：将麻将杠牌请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorGang(mjRoomGangAsk: MjRoomGangAsk): MjRoomGangAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomGangAsk.roomId), mjRoomGangAsk)
            ?: MjRoomGangAnswer.newBuilder()
                .setResponse(MjGangResp.newBuilder().setCode(ErrorCode.MjRoomNotFound))
                .build()
    }

    /*
     功能：将麻将胡牌请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorHu(mjRoomHuAsk: MjRoomHuAsk): MjRoomHuAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomHuAsk.roomId), mjRoomHuAsk)
            ?: MjRoomHuAnswer.newBuilder()
                .setResponse(MjHuResp.newBuilder().setCode(ErrorCode.MjRoomNotFound))
                .build()
    }

    /*
     功能：将麻将过牌请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorPass(mjRoomPassAsk: MjRoomPassAsk): MjRoomPassAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomPassAsk.roomId), mjRoomPassAsk)
            ?: MjRoomPassAnswer.newBuilder()
                .setResponse(MjPassResp.newBuilder().setCode(ErrorCode.MjRoomNotFound))
                .build()
    }

    /*
     功能：将麻将托管状态切换请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorTrustee(mjRoomTrusteeAsk: MjRoomTrusteeAsk): MjRoomTrusteeAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomTrusteeAsk.roomId), mjRoomTrusteeAsk)
            ?: MjRoomTrusteeAnswer.newBuilder()
                .setResponse(MjTrusteeResp.newBuilder().setCode(ErrorCode.MjRoomNotFound))
                .build()
    }

    /*
     功能：将读取麻将房间聊天历史请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorChatHistory(mjRoomChatHistoryAsk: MjRoomChatHistoryAsk): MjRoomChatHistoryAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomChatHistoryAsk.roomId), mjRoomChatHistoryAsk)
            ?: MjRoomChatHistoryAnswer.newBuilder()
                .setResponse(ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(ChatChannel.ChatRoom))
                .build()
    }

    /*
     功能：将发送麻将房间聊天消息请求交给对应 MjRoomActor 串行处理。
     */
    suspend fun callMjRoomActorChatSend(mjRoomChatSendAsk: MjRoomChatSendAsk): MjRoomChatSendAnswer {
        return actorManagerService.callProto(MjRoomActorId(mjRoomChatSendAsk.roomId), mjRoomChatSendAsk)
            ?: MjRoomChatSendAnswer.newBuilder()
                .setResponse(ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom))
                .build()
    }

    // ==================== MjRoomActor 邮箱内同步处理入口 ====================

    /*
     功能：在 MjRoomActor 邮箱内初始化四家座位、洗牌发牌并开启首回合出牌倒计时。
     */
    suspend fun handleMjRoomCreate(
        mjRoomActor: MjRoomActor,
        mjRoomCreateAsk: MjRoomCreateAsk,
    ): MjRoomCreateAnswer {
        return mjRoomLifecycleManager.handleCreate(mjRoomActor, mjRoomCreateAsk)
    }

    /*
     功能：在 MjRoomActor 邮箱内恢复重连玩家路由、解除托管并私发防透视全量快照。
     */
    fun handleMjRoomPlayerReconnect(
        mjRoomActor: MjRoomActor,
        mjRoomPlayerReconnectAsk: MjRoomPlayerReconnectAsk,
    ): MjRoomPlayerReconnectAnswer {
        return mjRoomLifecycleManager.handleReconnect(mjRoomActor, mjRoomPlayerReconnectAsk)
    }

    /*
     功能：在 MjRoomActor 邮箱内标记玩家离线并开启托管代打。
     */
    fun handleMjRoomPlayerOffline(
        mjRoomActor: MjRoomActor,
        mjRoomPlayerOfflineAsk: MjRoomPlayerOfflineAsk,
    ): MjRoomPlayerOfflineAnswer {
        return mjRoomLifecycleManager.handleOffline(mjRoomActor, mjRoomPlayerOfflineAsk)
    }

    /*
     功能：在 MjRoomActor 邮箱内校验并执行玩家出牌逻辑。
     */
    fun handleMjRoomDiscard(
        mjRoomActor: MjRoomActor,
        playerId: Long,
        mjDiscardReq: MjDiscardReq,
    ): MjDiscardResp {
        return mjRoomPlayManager.handleDiscard(mjRoomActor, playerId, mjDiscardReq)
    }

    /*
     功能：在 MjRoomActor 邮箱内校验并执行玩家吃牌逻辑。
     */
    fun handleMjRoomChi(
        mjRoomActor: MjRoomActor,
        playerId: Long,
        mjChiReq: MjChiReq,
    ): MjChiResp {
        return mjRoomClaimManager.handleChi(mjRoomActor, playerId, mjChiReq)
    }

    /*
     功能：在 MjRoomActor 邮箱内校验并执行玩家碰牌逻辑。
     */
    fun handleMjRoomPeng(
        mjRoomActor: MjRoomActor,
        playerId: Long,
    ): MjPengResp {
        return mjRoomClaimManager.handlePeng(mjRoomActor, playerId)
    }

    /*
     功能：在 MjRoomActor 邮箱内按当前阶段分流直杠（响应窗）与暗杠/补杠（出牌期）。
     */
    fun handleMjRoomGang(
        mjRoomActor: MjRoomActor,
        playerId: Long,
        mjGangReq: MjGangReq,
    ): MjGangResp {
        val phase = mjRoomActor.state.phase
        return if (phase == MjPhase.MjPhaseClaimWindow) {
            mjRoomClaimManager.handleZhiGang(mjRoomActor, playerId)
        } else {
            mjRoomPlayManager.handleSelfGang(mjRoomActor, playerId, mjGangReq)
        }
    }

    /*
     功能：在 MjRoomActor 邮箱内按当前阶段分流自摸胡（出牌期）与点炮胡/抢杠胡（响应窗）。
     */
    fun handleMjRoomHu(
        mjRoomActor: MjRoomActor,
        playerId: Long,
    ): MjHuResp {
        val phase = mjRoomActor.state.phase
        return if (phase == MjPhase.MjPhaseWaitDiscard) {
            mjRoomPlayManager.handleSelfHu(mjRoomActor, playerId)
        } else {
            mjRoomClaimManager.handleClaimHu(mjRoomActor, playerId)
        }
    }

    /*
     功能：在 MjRoomActor 邮箱内校验并执行玩家过牌逻辑。
     */
    fun handleMjRoomPass(
        mjRoomActor: MjRoomActor,
        playerId: Long,
    ): MjPassResp {
        return mjRoomClaimManager.handlePass(mjRoomActor, playerId)
    }

    /*
     功能：在 MjRoomActor 邮箱内处理玩家手动开启或取消托管。
     */
    fun handleMjRoomTrustee(
        state: MjRoomActorState,
        playerId: Long,
        mjTrusteeReq: MjTrusteeReq,
    ): MjTrusteeResp {
        return mjRoomPlayManager.handleTrustee(state, playerId, mjTrusteeReq)
    }

    /*
     功能：在 MjRoomActor 邮箱内返回麻将房间近期聊天记录。
     */
    fun handleMjRoomChatHistory(state: MjRoomActorState): ChatHistoryResp {
        return mjRoomLifecycleManager.handleRoomChatHistory(state)
    }

    /*
     功能：在 MjRoomActor 邮箱内校验并广播麻将房间聊天消息。
     */
    fun handleMjRoomChatSend(
        state: MjRoomActorState,
        playerId: Long,
        chatSendReq: ChatSendReq,
    ): ChatSendResp {
        return mjRoomLifecycleManager.handleRoomChatSend(state, playerId, chatSendReq)
    }

    /*
     功能：在 MjRoomActor 邮箱内处理轮次/响应窗口倒计时超时或托管代打消息。
     */
    fun handleMjRoomTurnTimeout(
        mjRoomActor: MjRoomActor,
        turnSeq: Int,
    ) {
        mjRoomTimerManager.handleTurnTimeout(mjRoomActor, turnSeq)
    }

    /*
     功能：在 MjRoomActor 邮箱内取消倒计时任务并关闭当前房间 Actor。
     */
    fun handleMjRoomShutdown(mjRoomActor: MjRoomActor) {
        if (mjRoomActor.hasState()) {
            mjRoomActor.state.cancelTurnTimer()
        }
        mjRoomActor.close()
    }
}
