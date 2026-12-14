package game.room.modules.ball

import game.common.actor.ActorManagerService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.ball.actor.BallRoomActor
import game.room.modules.ball.actor.BallRoomActorId
import game.room.modules.ball.manager.BallRoomLifecycleManager
import game.rpc.proto.BallRoomChatHistoryAnswer
import game.rpc.proto.BallRoomChatHistoryAsk
import game.rpc.proto.BallRoomChatSendAnswer
import game.rpc.proto.BallRoomChatSendAsk
import game.rpc.proto.BallRoomCreateAnswer
import game.rpc.proto.BallRoomCreateAsk
import game.rpc.proto.BallRoomDisconnectAnswer
import game.rpc.proto.BallRoomDisconnectAsk
import game.rpc.proto.BallRoomEjectAnswer
import game.rpc.proto.BallRoomEjectAsk
import game.rpc.proto.BallRoomLeaveAnswer
import game.rpc.proto.BallRoomLeaveAsk
import game.rpc.proto.BallRoomMoveDirAnswer
import game.rpc.proto.BallRoomMoveDirAsk
import game.rpc.proto.BallRoomReconnectAnswer
import game.rpc.proto.BallRoomReconnectAsk
import game.rpc.proto.BallRoomShutdownAsk
import game.rpc.proto.BallRoomSplitAnswer
import game.rpc.proto.BallRoomSplitAsk
import game.rpc.proto.BallRoomTickAsk

/*
 功能：Room 节点球球大作战领域唯一对外入口，供 BallRoomRpcImpl、BallRoomActorHandler 与 RoomStart 统一调用。
 */
object BallRoomService : IService {
    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    private val lifecycleManager: BallRoomLifecycleManager
        get() = SingletonFactory.getInst(BallRoomLifecycleManager::class.java)

    /*
     功能：创建纯内存球球房间并启动 20Hz 物理与动态网格 AOI 引擎。
     */
    suspend fun callCreateRoom(ask: BallRoomCreateAsk): BallRoomCreateAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomCreateAnswer.newBuilder().setOk(false).setMessage("球球房间创建超时").build()
    }

    /*
     功能：投递玩家转向输入至指定 BallRoomActor。
     */
    suspend fun callMoveDir(ask: BallRoomMoveDirAsk): BallRoomMoveDirAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomMoveDirAnswer.getDefaultInstance()
    }

    /*
     功能：投递玩家 Space 分身弹射请求至指定 BallRoomActor。
     */
    suspend fun callSplit(ask: BallRoomSplitAsk): BallRoomSplitAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomSplitAnswer.getDefaultInstance()
    }

    /*
     功能：投递玩家 W 吐孢子请求至指定 BallRoomActor。
     */
    suspend fun callEject(ask: BallRoomEjectAsk): BallRoomEjectAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomEjectAnswer.getDefaultInstance()
    }

    /*
     功能：投递玩家主动离房请求至指定 BallRoomActor。
     */
    suspend fun callLeaveRoom(ask: BallRoomLeaveAsk): BallRoomLeaveAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomLeaveAnswer.getDefaultInstance()
    }

    /*
     功能：投递玩家断线重连请求至指定 BallRoomActor。
     */
    suspend fun callReconnect(ask: BallRoomReconnectAsk): BallRoomReconnectAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomReconnectAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：投递玩家断线切入 AI 保命托管通知至指定 BallRoomActor。
     */
    suspend fun callDisconnect(ask: BallRoomDisconnectAsk): BallRoomDisconnectAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomDisconnectAnswer.newBuilder().setOk(false).build()
    }

    /*
     功能：查询指定球球房间聊天历史。
     */
    suspend fun callChatHistory(ask: BallRoomChatHistoryAsk): BallRoomChatHistoryAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomChatHistoryAnswer.getDefaultInstance()
    }

    /*
     功能：在指定球球房间内发送房间聊天消息。
     */
    suspend fun callChatSend(ask: BallRoomChatSendAsk): BallRoomChatSendAnswer {
        return actorManagerService.callProto(BallRoomActorId(ask.roomId), ask)
            ?: BallRoomChatSendAnswer.getDefaultInstance()
    }

    /*
     功能：Room 节点停服时广播关闭全部进行中的 BallRoomActor 并安全退费。
     */
    suspend fun callAllBallRoomActorShutdown() {
        actorManagerService.finalizeProto(
            BallRoomActorId::class,
            BallRoomShutdownAsk.newBuilder().setReason("room_shutdown").build(),
        )
    }

    // ==================== BallRoomActor 邮箱内处理入口 ====================

    /*
     功能：在 BallRoomActor 邮箱内执行开房初始化。
     */
    fun handleBallRoomCreate(actor: BallRoomActor, ask: BallRoomCreateAsk): BallRoomCreateAnswer {
        return lifecycleManager.handleCreateRoom(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内执行单拍 20Hz 权威物理与 AOI 同步。
     */
    suspend fun handleBallRoomTick(actor: BallRoomActor, ask: BallRoomTickAsk) {
        lifecycleManager.handleTick(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理转向输入。
     */
    fun handleBallRoomMoveDir(actor: BallRoomActor, ask: BallRoomMoveDirAsk): BallRoomMoveDirAnswer {
        return lifecycleManager.handleMoveDir(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理 Space 分身弹射。
     */
    fun handleBallRoomSplit(actor: BallRoomActor, ask: BallRoomSplitAsk): BallRoomSplitAnswer {
        return lifecycleManager.handleSplit(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理 W 吐孢子。
     */
    fun handleBallRoomEject(actor: BallRoomActor, ask: BallRoomEjectAsk): BallRoomEjectAnswer {
        return lifecycleManager.handleEject(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理玩家主动退房。
     */
    suspend fun handleBallRoomLeave(actor: BallRoomActor, ask: BallRoomLeaveAsk): BallRoomLeaveAnswer {
        return lifecycleManager.handleLeaveRoom(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理玩家断线重连恢复。
     */
    fun handleBallRoomReconnect(actor: BallRoomActor, ask: BallRoomReconnectAsk): BallRoomReconnectAnswer {
        return lifecycleManager.handleReconnect(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理玩家断线切入 AI 保命托管。
     */
    fun handleBallRoomDisconnect(actor: BallRoomActor, ask: BallRoomDisconnectAsk): BallRoomDisconnectAnswer {
        return lifecycleManager.handleDisconnect(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理读取房间聊天历史。
     */
    fun handleBallRoomChatHistory(actor: BallRoomActor, ask: BallRoomChatHistoryAsk): BallRoomChatHistoryAnswer {
        return lifecycleManager.handleChatHistory(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理发送房间聊天消息。
     */
    fun handleBallRoomChatSend(actor: BallRoomActor, ask: BallRoomChatSendAsk): BallRoomChatSendAnswer {
        return lifecycleManager.handleChatSend(actor, ask)
    }

    /*
     功能：在 BallRoomActor 邮箱内处理停服安全退费与销毁。
     */
    suspend fun handleBallRoomShutdown(actor: BallRoomActor, ask: BallRoomShutdownAsk) {
        lifecycleManager.handleShutdown(actor, ask)
    }
}
