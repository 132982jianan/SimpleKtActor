package game.room.rpc

import game.common.service.IService
import game.common.service.SingletonFactory
import game.room.modules.ball.BallRoomService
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
import game.rpc.proto.BallRoomRpcServiceGrpcKt
import game.rpc.proto.BallRoomSplitAnswer
import game.rpc.proto.BallRoomSplitAsk

/*
 功能：Room 节点球球大作战独立 gRPC 服务端实现，零 Bean 转换直接透传至 BallRoomService。
 */
class BallRoomRpcImpl : BallRoomRpcServiceGrpcKt.BallRoomRpcServiceCoroutineImplBase(), IService {
    private val ballRoomService: BallRoomService
        get() = SingletonFactory.getInst(BallRoomService::class.java)

    /*
     功能：受理 Center 创建球球大作战纯内存房间请求。
     */
    override suspend fun createBallRoom(ballRoomCreateAsk: BallRoomCreateAsk): BallRoomCreateAnswer {
        return ballRoomService.callCreateRoom(ballRoomCreateAsk)
    }

    /*
     功能：受理 Game 转发的玩家球球移动方向输入请求。
     */
    override suspend fun moveDir(ballRoomMoveDirAsk: BallRoomMoveDirAsk): BallRoomMoveDirAnswer {
        return ballRoomService.callMoveDir(ballRoomMoveDirAsk)
    }

    /*
     功能：受理 Game 转发的玩家 Space 分身弹射请求。
     */
    override suspend fun split(ballRoomSplitAsk: BallRoomSplitAsk): BallRoomSplitAnswer {
        return ballRoomService.callSplit(ballRoomSplitAsk)
    }

    /*
     功能：受理 Game 转发的玩家 W 吐孢子请求。
     */
    override suspend fun eject(ballRoomEjectAsk: BallRoomEjectAsk): BallRoomEjectAnswer {
        return ballRoomService.callEject(ballRoomEjectAsk)
    }

    /*
     功能：受理 Game 转发的玩家主动退出球球房间请求。
     */
    override suspend fun leaveRoom(ballRoomLeaveAsk: BallRoomLeaveAsk): BallRoomLeaveAnswer {
        return ballRoomService.callLeaveRoom(ballRoomLeaveAsk)
    }

    /*
     功能：受理 Game 转发的玩家断线重连恢复球球房间请求。
     */
    override suspend fun playerReconnect(ballRoomReconnectAsk: BallRoomReconnectAsk): BallRoomReconnectAnswer {
        return ballRoomService.callReconnect(ballRoomReconnectAsk)
    }

    /*
     功能：受理 Game 转发的玩家断线切入 AI 保命托管通知。
     */
    override suspend fun playerDisconnect(ballRoomDisconnectAsk: BallRoomDisconnectAsk): BallRoomDisconnectAnswer {
        return ballRoomService.callDisconnect(ballRoomDisconnectAsk)
    }

    /*
     功能：受理 Game 转发的查询球球房间聊天历史请求。
     */
    override suspend fun ballRoomChatHistory(ballRoomChatHistoryAsk: BallRoomChatHistoryAsk): BallRoomChatHistoryAnswer {
        return ballRoomService.callChatHistory(ballRoomChatHistoryAsk)
    }

    /*
     功能：受理 Game 转发的发送球球房间聊天消息请求。
     */
    override suspend fun ballRoomChatSend(ballRoomChatSendAsk: BallRoomChatSendAsk): BallRoomChatSendAnswer {
        return ballRoomService.callChatSend(ballRoomChatSendAsk)
    }
}
