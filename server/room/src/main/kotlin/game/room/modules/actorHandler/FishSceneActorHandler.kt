package game.room.modules.actorHandler

import game.common.actor.Actor
import game.room.modules.fish.actor.FishSceneActor
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.room.modules.fish.FishSceneService
import game.room.modules.fish.actor.FishSceneActorId
import game.room.modules.fish.actor.FishSceneActorState
import game.rpc.proto.FishRoomAddSeatBulletsAnswer
import game.rpc.proto.FishRoomAddSeatBulletsAsk
import game.rpc.proto.FishRoomChatHistoryAnswer
import game.rpc.proto.FishRoomChatHistoryAsk
import game.rpc.proto.FishRoomChatSendAnswer
import game.rpc.proto.FishRoomChatSendAsk
import game.rpc.proto.FishRoomCreateAnswer
import game.rpc.proto.FishRoomCreateAsk
import game.rpc.proto.FishRoomFireAnswer
import game.rpc.proto.FishRoomFireAsk
import game.rpc.proto.FishRoomJoinAnswer
import game.rpc.proto.FishRoomJoinAsk
import game.rpc.proto.FishRoomLeaveAnswer
import game.rpc.proto.FishRoomLeaveAsk
import game.rpc.proto.FishRoomPlayerOfflineAnswer
import game.rpc.proto.FishRoomPlayerOfflineAsk
import game.rpc.proto.FishRoomPlayerReconnectAnswer
import game.rpc.proto.FishRoomPlayerReconnectAsk
import game.rpc.proto.FishRoomSitDownAnswer
import game.rpc.proto.FishRoomSitDownAsk
import game.rpc.proto.FishRoomStandUpAnswer
import game.rpc.proto.FishRoomStandUpAsk
import game.rpc.proto.FishRoomSwitchCannonAnswer
import game.rpc.proto.FishRoomSwitchCannonAsk
import game.rpc.proto.FishSceneShutdownAnswer
import game.rpc.proto.FishSceneShutdownAsk
import game.rpc.proto.FishSceneTickAnswer
import game.rpc.proto.FishSceneTickAsk

/*
 功能：FishSceneActor 的消息注册入口。
 */
class FishSceneActorHandler : IActorHandler {
    private val fishSceneService: FishSceneService
        get() = SingletonFactory.getInst(FishSceneService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<FishSceneActorId, FishSceneActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Room.FishSceneActor）玩家以观战态加入捕鱼房间并拉取全量快照。
            protoRequest<FishRoomJoinAsk, FishRoomJoinAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneJoin(fishSceneActor.state, this)
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）玩家主动离开捕鱼房间并结清托管子弹与未上报收益。
            protoRequest<FishRoomLeaveAsk, FishRoomLeaveAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneLeave(fishSceneActor.state, this)
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）玩家入座指定空位、一键入座或换座。
            protoRequest<FishRoomSitDownAsk, FishRoomSitDownAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneSitDown(fishSceneActor.state, this)
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）在座玩家主动离座转为观战并结清托管子弹。
            protoRequest<FishRoomStandUpAsk, FishRoomStandUpAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneStandUp(fishSceneActor.state, this)
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）切换当前座位炮台倍率。
            protoRequest<FishRoomSwitchCannonAsk, FishRoomSwitchCannonAnswer> { fishSceneActor ->
                val response = fishSceneService.handleFishSceneSwitchCannon(fishSceneActor.state, playerId, request)
                FishRoomSwitchCannonAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）在座玩家发射炮弹。
            protoRequest<FishRoomFireAsk, FishRoomFireAnswer> { fishSceneActor ->
                val response = fishSceneService.handleFishSceneFire(fishSceneActor.state, playerId, request)
                FishRoomFireAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）房内购买弹药直充当前在座弹夹。
            protoRequest<FishRoomAddSeatBulletsAsk, FishRoomAddSeatBulletsAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneAddSeatBullets(fishSceneActor.state, this)
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）读取捕鱼房间近期聊天历史。
            protoRequest<FishRoomChatHistoryAsk, FishRoomChatHistoryAnswer> { fishSceneActor ->
                val response = fishSceneService.handleFishSceneChatHistory(fishSceneActor.state)
                FishRoomChatHistoryAnswer.newBuilder().setResponse(response).build()
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）发送捕鱼房间聊天消息。
            protoRequest<FishRoomChatSendAsk, FishRoomChatSendAnswer> { fishSceneActor ->
                val response = fishSceneService.handleFishSceneChatSend(fishSceneActor.state, playerId, request)
                FishRoomChatSendAnswer.newBuilder().setResponse(response).build()
            }

            /*******************非玩家请求*******************/

            //功能：（Center.FishRoomMgrActor -> Room.FishSceneActor）创建纯内存捕鱼场景房间并启动 20Hz Tick。
            protoSpawn<FishRoomCreateAsk, FishRoomCreateAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneCreate(fishSceneActor, this)
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）恢复重连玩家路由并下发全量对齐快照。
            protoRequest<FishRoomPlayerReconnectAsk, FishRoomPlayerReconnectAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneReconnect(fishSceneActor.state, this)
            }

            //功能：（Game.PlayerActor -> Room.FishSceneActor）处理玩家断线（观战立即移出，在座进入 30s 重连保护）。
            protoRequest<FishRoomPlayerOfflineAsk, FishRoomPlayerOfflineAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneOffline(fishSceneActor.state, this)
            }

            //功能：（Room.FishSceneTickManager -> Room.FishSceneActor）驱动 20Hz 双时钟推进、刷鱼/鱼潮、碰撞与超时回收。
            protoRequest<FishSceneTickAsk, FishSceneTickAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneTick(fishSceneActor, tickSeq)
                FishSceneTickAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.RoomStart.stop -> Room.FishSceneActor）优雅停服全量结清在座托管子弹与收益并销毁 Actor。
            protoRequest<FishSceneShutdownAsk, FishSceneShutdownAnswer> { fishSceneActor ->
                fishSceneService.handleFishSceneShutdown(fishSceneActor)
                FishSceneShutdownAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
