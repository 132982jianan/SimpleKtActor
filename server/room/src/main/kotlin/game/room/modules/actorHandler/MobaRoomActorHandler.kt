package game.room.modules.actorHandler

import game.room.modules.moba.actor.MobaRoomActor
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.room.modules.moba.MobaRoomService
import game.room.modules.moba.actor.MobaRoomActorId
import game.room.modules.moba.actor.MobaRoomActorState
import game.rpc.proto.MobaLockstepTickAnswer
import game.rpc.proto.MobaLockstepTickAsk
import game.rpc.proto.MobaPhaseTimeoutAnswer
import game.rpc.proto.MobaPhaseTimeoutAsk
import game.rpc.proto.MobaResultWindowTimeoutAnswer
import game.rpc.proto.MobaResultWindowTimeoutAsk
import game.rpc.proto.MobaRoomChatHistoryAnswer
import game.rpc.proto.MobaRoomChatHistoryAsk
import game.rpc.proto.MobaRoomChatSendAnswer
import game.rpc.proto.MobaRoomChatSendAsk
import game.rpc.proto.MobaRoomCreateAnswer
import game.rpc.proto.MobaRoomCreateAsk
import game.rpc.proto.MobaRoomFrameInputAnswer
import game.rpc.proto.MobaRoomFrameInputAsk
import game.rpc.proto.MobaRoomLoadProgressAnswer
import game.rpc.proto.MobaRoomLoadProgressAsk
import game.rpc.proto.MobaRoomPickHeroAnswer
import game.rpc.proto.MobaRoomPickHeroAsk
import game.rpc.proto.MobaRoomPlayerOfflineAnswer
import game.rpc.proto.MobaRoomPlayerOfflineAsk
import game.rpc.proto.MobaRoomPlayerReconnectAnswer
import game.rpc.proto.MobaRoomPlayerReconnectAsk
import game.rpc.proto.MobaRoomReportResultAnswer
import game.rpc.proto.MobaRoomReportResultAsk
import game.rpc.proto.MobaRoomShutdownAnswer
import game.rpc.proto.MobaRoomShutdownAsk
import game.rpc.proto.MobaRoomStateHashAnswer
import game.rpc.proto.MobaRoomStateHashAsk
import game.rpc.proto.MobaRoomSurrenderAnswer
import game.rpc.proto.MobaRoomSurrenderAsk
import game.rpc.proto.MobaRoomSyncFramesAnswer
import game.rpc.proto.MobaRoomSyncFramesAsk

/*
 功能：MobaRoomActor 的消息注册入口。
 */
class MobaRoomActorHandler : IActorHandler {
    private val mobaRoomService: MobaRoomService
        get() = SingletonFactory.getInst(MobaRoomService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MobaRoomActorId, MobaRoomActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）盲选阶段选择英雄、切换召唤师技能或锁定。
            protoRequest<MobaRoomPickHeroAsk, MobaRoomPickHeroAnswer> { actor ->
                mobaRoomService.handleMobaRoomPickHero(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）上报 3D 场景加载进度与就绪。
            protoRequest<MobaRoomLoadProgressAsk, MobaRoomLoadProgressAnswer> { actor ->
                mobaRoomService.handleMobaRoomLoadProgress(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）提交局内确定性帧同步操作指令。
            protoRequest<MobaRoomFrameInputAsk, MobaRoomFrameInputAnswer> { actor ->
                mobaRoomService.handleMobaRoomFrameInput(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）每 2 秒上报逻辑核状态哈希进行一致性抽检。
            protoRequest<MobaRoomStateHashAsk, MobaRoomStateHashAnswer> { actor ->
                mobaRoomService.handleMobaRoomStateHash(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）断线重连或补帧分页拉取稀疏历史帧流。
            protoRequest<MobaRoomSyncFramesAsk, MobaRoomSyncFramesAnswer> { actor ->
                mobaRoomService.handleMobaRoomSyncFrames(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）发起投降、投降表决或快速人机主动认输。
            protoRequest<MobaRoomSurrenderAsk, MobaRoomSurrenderAnswer> { actor ->
                mobaRoomService.handleMobaRoomSurrender(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）上报客户端终局判定结果与 10 人战绩统计。
            protoRequest<MobaRoomReportResultAsk, MobaRoomReportResultAnswer> { actor ->
                mobaRoomService.handleMobaRoomReportResult(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）读取英雄峡谷房间全员或队内聊天历史。
            protoRequest<MobaRoomChatHistoryAsk, MobaRoomChatHistoryAnswer> { actor ->
                mobaRoomService.handleMobaRoomChatHistory(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）发送英雄峡谷房间全员或队内聊天消息。
            protoRequest<MobaRoomChatSendAsk, MobaRoomChatSendAnswer> { actor ->
                mobaRoomService.handleMobaRoomChatSend(actor, this)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.MobaMatchActor / Center.MobaRoomMgrActor -> Room.MobaRoomActor）创建纯内存英雄峡谷房间并进入盲选阶段。
            protoRequestSpawn<MobaRoomCreateAsk, MobaRoomCreateAnswer> { actor ->
                mobaRoomService.handleMobaRoomCreate(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）玩家断线重连恢复英雄峡谷房间。
            protoRequest<MobaRoomPlayerReconnectAsk, MobaRoomPlayerReconnectAnswer> { actor ->
                mobaRoomService.handleMobaRoomPlayerReconnect(actor, this)
            }

            //功能：（Game.PlayerActor -> Room.MobaRoomActor）通知玩家断线，启动 5s AI 托管计时。
            protoRequest<MobaRoomPlayerOfflineAsk, MobaRoomPlayerOfflineAnswer> { actor ->
                mobaRoomService.handleMobaRoomPlayerOffline(actor, this)
            }

            //功能：（Room.MobaRoomPhaseManager -> Room.MobaRoomActor）处理盲选或加载阶段超时自动推进。
            protoRequest<MobaPhaseTimeoutAsk, MobaPhaseTimeoutAnswer> { actor ->
                mobaRoomService.handleMobaRoomPhaseTimeout(actor, phaseSeq)
                MobaPhaseTimeoutAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.MobaLockstepTickManager -> Room.MobaRoomActor）执行 20Hz 防积压单拍封帧与聚包广播。
            protoRequest<MobaLockstepTickAsk, MobaLockstepTickAnswer> { actor ->
                mobaRoomService.handleMobaRoomLockstepTick(actor, tickSeq)
                MobaLockstepTickAnswer.newBuilder().setOk(true).build()
            }

            //功能：（Room.MobaConsensusManager -> Room.MobaRoomActor）处理多端终局结果 3s 汇总窗超时裁决。
            protoRequest<MobaResultWindowTimeoutAsk, MobaResultWindowTimeoutAnswer> { actor ->
                mobaRoomService.handleMobaRoomResultWindowTimeout(actor)
                MobaResultWindowTimeoutAnswer.newBuilder().setOk(true).build()
            }

            //功能：（RoomStart.stop -> Room.MobaRoomActor）优雅停服时安全关闭全部英雄峡谷房间。
            protoRequest<MobaRoomShutdownAsk, MobaRoomShutdownAnswer> { actor ->
                mobaRoomService.handleMobaRoomShutdown(actor, reason)
                MobaRoomShutdownAnswer.newBuilder().setOk(true).build()
            }
        }
    }
}
