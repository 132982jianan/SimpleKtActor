package game.room.modules.actorHandler

import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.room.modules.ball.BallRoomService
import game.room.modules.ball.actor.BallRoomActorId
import game.room.modules.ball.actor.BallRoomActorState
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
import game.rpc.proto.BallRoomShutdownAnswer
import game.rpc.proto.BallRoomShutdownAsk
import game.rpc.proto.BallRoomSplitAnswer
import game.rpc.proto.BallRoomSplitAsk
import game.rpc.proto.BallRoomTickAnswer
import game.rpc.proto.BallRoomTickAsk

/*
 功能：球球大作战 BallRoomActor 的消息注册入口。
 */
class BallRoomActorHandler : IActorHandler {
    private val ballRoomService: BallRoomService
        get() = SingletonFactory.getInst(BallRoomService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<BallRoomActorId, BallRoomActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Room.BallRoomActor）处理玩家高频转向输入向量。
            protoRequest<BallRoomMoveDirAsk, BallRoomMoveDirAnswer> { actor ->
                ballRoomService.handleBallRoomMoveDir(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.BallRoomActor）处理玩家触发 Space 分身弹射。
            protoRequest<BallRoomSplitAsk, BallRoomSplitAnswer> { actor ->
                ballRoomService.handleBallRoomSplit(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.BallRoomActor）处理玩家触发 W 吐孢子。
            protoRequest<BallRoomEjectAsk, BallRoomEjectAnswer> { actor ->
                ballRoomService.handleBallRoomEject(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.BallRoomActor）处理玩家主动退出当前球球房间。
            protoRequest<BallRoomLeaveAsk, BallRoomLeaveAnswer> { actor ->
                ballRoomService.handleBallRoomLeave(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.BallRoomActor）查询球球房间聊天历史。
            protoRequest<BallRoomChatHistoryAsk, BallRoomChatHistoryAnswer> { actor ->
                ballRoomService.handleBallRoomChatHistory(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.BallRoomActor）发送球球房间聊天消息。
            protoRequest<BallRoomChatSendAsk, BallRoomChatSendAnswer> { actor ->
                ballRoomService.handleBallRoomChatSend(actor, this)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.BallMatchActor -> Room.BallRoomActor）创建纯内存球球房间并启动 20Hz 物理与 AOI 引擎。
            protoRequestSpawn<BallRoomCreateAsk, BallRoomCreateAnswer> { actor ->
                ballRoomService.handleBallRoomCreate(actor, this)
            }

            //功能：（Room.BallRoomLifecycleManager 定时器 -> Room.BallRoomActor）执行 20Hz 物理、AI、碰撞与 10Hz AOI 同步拍。
            protoRequest<BallRoomTickAsk, BallRoomTickAnswer> { actor ->
                ballRoomService.handleBallRoomTick(actor, this)
                BallRoomTickAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Game.PlayerActor -> Room.BallRoomActor）玩家断线重连恢复控制权并下发全量 AOI 快照。
            protoRequest<BallRoomReconnectAsk, BallRoomReconnectAnswer> { actor ->
                ballRoomService.handleBallRoomReconnect(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.BallRoomActor）玩家断线切入 AI 保命托管模式。
            protoRequest<BallRoomDisconnectAsk, BallRoomDisconnectAnswer> { actor ->
                ballRoomService.handleBallRoomDisconnect(actor, this)
            }

            //功能：（RoomStart.stop -> Room.BallRoomActor）节点停服时安全销毁房间并对未完赛赏金场全额退费。
            protoRequest<BallRoomShutdownAsk, BallRoomShutdownAnswer> { actor ->
                ballRoomService.handleBallRoomShutdown(actor, this)
                BallRoomShutdownAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
