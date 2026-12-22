package game.center.modules.actorHandler

import game.center.modules.mobaroommgr.MobaRoomRouteService
import game.center.modules.mobaroommgr.actor.MobaRoomMgrActorId
import game.center.modules.mobaroommgr.actor.MobaRoomMgrActorState
import game.common.actor.ActorManagerService
import game.common.service.IActorHandler
import game.common.service.SingletonFactory
import game.rpc.proto.CenterMobaCustomChatHistoryAnswer
import game.rpc.proto.CenterMobaCustomChatHistoryAsk
import game.rpc.proto.CenterMobaCustomChatSendAnswer
import game.rpc.proto.CenterMobaCustomChatSendAsk
import game.rpc.proto.CenterMobaCustomCreateAnswer
import game.rpc.proto.CenterMobaCustomCreateAsk
import game.rpc.proto.CenterMobaCustomInviteAnswer
import game.rpc.proto.CenterMobaCustomInviteAsk
import game.rpc.proto.CenterMobaCustomJoinAnswer
import game.rpc.proto.CenterMobaCustomJoinAsk
import game.rpc.proto.CenterMobaCustomLeaveAnswer
import game.rpc.proto.CenterMobaCustomLeaveAsk
import game.rpc.proto.CenterMobaCustomSettingAnswer
import game.rpc.proto.CenterMobaCustomSettingAsk
import game.rpc.proto.CenterMobaCustomStartAnswer
import game.rpc.proto.CenterMobaCustomStartAsk
import game.rpc.proto.CenterMobaCustomSwitchSeatAnswer
import game.rpc.proto.CenterMobaCustomSwitchSeatAsk
import game.rpc.proto.CenterMobaRoomFinishedAnswer
import game.rpc.proto.CenterMobaRoomFinishedAsk
import game.rpc.proto.CenterMobaStartBotAnswer
import game.rpc.proto.CenterMobaStartBotAsk
import game.rpc.proto.MobaRoomMgrQueryPlayerAnswer
import game.rpc.proto.MobaRoomMgrQueryPlayerAsk
import game.rpc.proto.MobaRoomMgrRegisterAnswer
import game.rpc.proto.MobaRoomMgrRegisterAsk

/*
 功能：Center MobaRoomMgrActor 的消息注册入口（好友约战备战厅与 MOBA 对局路由）。
 */
class MobaRoomMgrActorHandler : IActorHandler {
    private val mobaRoomRouteService: MobaRoomRouteService
        get() = SingletonFactory.getInst(MobaRoomRouteService::class.java)

    private val actorManagerService: ActorManagerService
        get() = SingletonFactory.getInst(ActorManagerService::class.java)

    override fun registerHandlers() {
        actorManagerService.serve<MobaRoomMgrActorId, MobaRoomMgrActorState> {

            /*******************玩家请求*******************/

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）开启快速人机 1v9 秒建房。
            protoRequestSpawn<CenterMobaStartBotAsk, CenterMobaStartBotAnswer> { actor ->
                mobaRoomRouteService.handleMobaRoomMgrStartBotGame(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）创建好友约战备战厅。
            protoRequestSpawn<CenterMobaCustomCreateAsk, CenterMobaCustomCreateAnswer> { actor ->
                mobaRoomRouteService.handleCustomCreate(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）邀请指定在线好友加入约战备战厅。
            protoRequestSpawn<CenterMobaCustomInviteAsk, CenterMobaCustomInviteAnswer> { actor ->
                mobaRoomRouteService.handleCustomInvite(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）接受邀请或凭房号加入约战备战厅。
            protoRequestSpawn<CenterMobaCustomJoinAsk, CenterMobaCustomJoinAnswer> { actor ->
                mobaRoomRouteService.handleCustomJoin(actor, this)
            }

            //功能：（主动退出由 Game.PlayerActor -> Center.MobaRoomMgrActor；离线由 Game.PlayerActor -> Center.CenterRpcImpl.playerOffline -> Center.MobaRoomMgrActor）退出好友约战备战厅。
            protoRequestSpawn<CenterMobaCustomLeaveAsk, CenterMobaCustomLeaveAnswer> { actor ->
                mobaRoomRouteService.handleCustomLeave(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）约战备战厅内自由切换蓝红阵营席位。
            protoRequestSpawn<CenterMobaCustomSwitchSeatAsk, CenterMobaCustomSwitchSeatAnswer> { actor ->
                mobaRoomRouteService.handleCustomSwitchSeat(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）房主调整约战房 AI 难度、踢人或移交房主。
            protoRequestSpawn<CenterMobaCustomSettingAsk, CenterMobaCustomSettingAnswer> { actor ->
                mobaRoomRouteService.handleCustomSetting(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）房主启动约战（空位补 AI 并创建 Room）。
            protoRequestSpawn<CenterMobaCustomStartAsk, CenterMobaCustomStartAnswer> { actor ->
                mobaRoomRouteService.handleCustomStart(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）读取好友约战备战厅聊天历史。
            protoRequestSpawn<CenterMobaCustomChatHistoryAsk, CenterMobaCustomChatHistoryAnswer> { actor ->
                mobaRoomRouteService.handleCustomChatHistory(actor, this)
            }

            //功能：（Game.PlayerActor -> Center.MobaRoomMgrActor）发送好友约战备战厅全员聊天。
            protoRequestSpawn<CenterMobaCustomChatSendAsk, CenterMobaCustomChatSendAnswer> { actor ->
                mobaRoomRouteService.handleCustomChatSend(actor, this)
            }

            /*******************非玩家请求*******************/

            //功能：（Center.MobaMatchActor -> Center.MobaRoomMgrActor）登记新建 5v5 匹配对局路由。
            protoRequestSpawn<MobaRoomMgrRegisterAsk, MobaRoomMgrRegisterAnswer> { actor ->
                mobaRoomRouteService.handleMobaRoomMgrRegister(actor, this)
            }

            //功能：（Center 各玩法匹配 Actor / CenterRpcImpl -> Center.MobaRoomMgrActor）查询玩家是否在 MOBA 房间或约战厅中。
            protoRequestSpawn<MobaRoomMgrQueryPlayerAsk, MobaRoomMgrQueryPlayerAnswer> { actor ->
                mobaRoomRouteService.handleMobaRoomMgrQueryPlayer(actor, this)
            }

            //功能：（Room.MobaRoomActor -> Center.MobaRoomMgrActor）对局结束后注销 MOBA 房间路由。
            protoRequestSpawn<CenterMobaRoomFinishedAsk, CenterMobaRoomFinishedAnswer> { actor ->
                mobaRoomRouteService.handleMobaRoomMgrRoomFinished(actor, this)
            }
        }
    }
}
