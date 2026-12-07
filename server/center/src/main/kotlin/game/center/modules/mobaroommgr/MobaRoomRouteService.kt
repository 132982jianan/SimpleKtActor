package game.center.modules.mobaroommgr

import game.center.modules.mobaroommgr.manager.MobaCustomLobbyManager
import game.center.modules.mobaroommgr.manager.MobaRoomMgrActorManager
import game.center.modules.mobaroommgr.model.MobaRoomMgrActorId
import game.center.modules.mobaroommgr.model.MobaRoomMgrActorState
import game.common.actor.Actor
import game.common.service.IService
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
 功能：Center 英雄峡谷房间路由与好友约战备战厅领域的唯一对外服务入口。
 */
object MobaRoomRouteService : IService {
    private val mobaRoomMgrActorManager: MobaRoomMgrActorManager
        get() = SingletonFactory.getInst(MobaRoomMgrActorManager::class.java)

    private val mobaCustomLobbyManager: MobaCustomLobbyManager
        get() = SingletonFactory.getInst(MobaCustomLobbyManager::class.java)

    /*
     功能：向 MobaRoomMgrActor 登记新建对局路由索引。
     */
    suspend fun callMobaRoomMgrActorRegisterRoom(request: MobaRoomMgrRegisterAsk): MobaRoomMgrRegisterAnswer {
        return mobaRoomMgrActorManager.callRegisterRoom(request)
    }

    /*
     功能：查询玩家是否处于英雄峡谷对局房间或约战备战厅。
     */
    suspend fun callMobaRoomMgrActorQueryPlayerRoom(request: MobaRoomMgrQueryPlayerAsk): MobaRoomMgrQueryPlayerAnswer {
        return mobaRoomMgrActorManager.callQueryPlayerRoom(request)
    }

    /*
     功能：注销已结束英雄峡谷房间的路由索引。
     */
    suspend fun callMobaRoomMgrActorRoomFinished(request: CenterMobaRoomFinishedAsk): CenterMobaRoomFinishedAnswer {
        return mobaRoomMgrActorManager.callRoomFinished(request)
    }

    /*
     功能：开启快速人机 1v9 对局。
     */
    suspend fun callMobaRoomMgrActorStartBotGame(request: CenterMobaStartBotAsk): CenterMobaStartBotAnswer {
        return mobaRoomMgrActorManager.callStartBotGame(request)
    }

    /*
     功能：创建好友约战备战厅。
     */
    suspend fun callCustomCreate(request: CenterMobaCustomCreateAsk): CenterMobaCustomCreateAnswer {
        return mobaCustomLobbyManager.callCustomCreate(request)
    }

    /*
     功能：邀请在线好友加入约战房。
     */
    suspend fun callCustomInvite(request: CenterMobaCustomInviteAsk): CenterMobaCustomInviteAnswer {
        return mobaCustomLobbyManager.callCustomInvite(request)
    }

    /*
     功能：加入好友约战房。
     */
    suspend fun callCustomJoin(request: CenterMobaCustomJoinAsk): CenterMobaCustomJoinAnswer {
        return mobaCustomLobbyManager.callCustomJoin(request)
    }

    /*
     功能：退出好友约战房。
     */
    suspend fun callCustomLeave(request: CenterMobaCustomLeaveAsk): CenterMobaCustomLeaveAnswer {
        return mobaCustomLobbyManager.callCustomLeave(request)
    }

    /*
     功能：约战房内自由换座换阵营。
     */
    suspend fun callCustomSwitchSeat(request: CenterMobaCustomSwitchSeatAsk): CenterMobaCustomSwitchSeatAnswer {
        return mobaCustomLobbyManager.callCustomSwitchSeat(request)
    }

    /*
     功能：房主调整约战房设置（AI 难度/踢人/移交房主）。
     */
    suspend fun callCustomSetting(request: CenterMobaCustomSettingAsk): CenterMobaCustomSettingAnswer {
        return mobaCustomLobbyManager.callCustomSetting(request)
    }

    /*
     功能：房主启动好友约战进入盲选。
     */
    suspend fun callCustomStart(request: CenterMobaCustomStartAsk): CenterMobaCustomStartAnswer {
        return mobaCustomLobbyManager.callCustomStart(request)
    }

    /*
     功能：读取约战备战厅聊天历史。
     */
    suspend fun callCustomChatHistory(request: CenterMobaCustomChatHistoryAsk): CenterMobaCustomChatHistoryAnswer {
        return mobaCustomLobbyManager.callCustomChatHistory(request)
    }

    /*
     功能：发送约战备战厅全员聊天。
     */
    suspend fun callCustomChatSend(request: CenterMobaCustomChatSendAsk): CenterMobaCustomChatSendAnswer {
        return mobaCustomLobbyManager.callCustomChatSend(request)
    }

    // ==================== Actor 邮箱内部执行方法 ====================

    /*
     功能：在 MobaRoomMgrActor 邮箱内登记新建对局路由。
     */
    fun handleMobaRoomMgrRegister(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: MobaRoomMgrRegisterAsk,
        spawning: Boolean,
    ): MobaRoomMgrRegisterAnswer {
        return mobaRoomMgrActorManager.handleRegisterRoom(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内查询玩家路由。
     */
    fun handleMobaRoomMgrQueryPlayer(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: MobaRoomMgrQueryPlayerAsk,
        spawning: Boolean,
    ): MobaRoomMgrQueryPlayerAnswer {
        return mobaRoomMgrActorManager.handleQueryPlayerRoom(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内清理已结束对局路由。
     */
    fun handleMobaRoomMgrRoomFinished(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaRoomFinishedAsk,
        spawning: Boolean,
    ): CenterMobaRoomFinishedAnswer {
        return mobaRoomMgrActorManager.handleRoomFinished(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内处理快速人机秒开。
     */
    suspend fun handleMobaRoomMgrStartBotGame(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaStartBotAsk,
        spawning: Boolean,
    ): CenterMobaStartBotAnswer {
        return mobaRoomMgrActorManager.handleStartBotGame(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内创建约战备战厅。
     */
    suspend fun handleCustomCreate(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomCreateAsk,
        spawning: Boolean,
    ): CenterMobaCustomCreateAnswer {
        return mobaCustomLobbyManager.handleCustomCreate(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内邀请在线好友。
     */
    suspend fun handleCustomInvite(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomInviteAsk,
        spawning: Boolean,
    ): CenterMobaCustomInviteAnswer {
        return mobaCustomLobbyManager.handleCustomInvite(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内加入约战备战厅。
     */
    suspend fun handleCustomJoin(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomJoinAsk,
        spawning: Boolean,
    ): CenterMobaCustomJoinAnswer {
        return mobaCustomLobbyManager.handleCustomJoin(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内退出约战备战厅。
     */
    fun handleCustomLeave(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomLeaveAsk,
        spawning: Boolean,
    ): CenterMobaCustomLeaveAnswer {
        return mobaCustomLobbyManager.handleCustomLeave(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内切换蓝红阵营席位。
     */
    fun handleCustomSwitchSeat(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomSwitchSeatAsk,
        spawning: Boolean,
    ): CenterMobaCustomSwitchSeatAnswer {
        return mobaCustomLobbyManager.handleCustomSwitchSeat(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内调整约战设置。
     */
    fun handleCustomSetting(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomSettingAsk,
        spawning: Boolean,
    ): CenterMobaCustomSettingAnswer {
        return mobaCustomLobbyManager.handleCustomSetting(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内启动好友约战对局。
     */
    suspend fun handleCustomStart(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomStartAsk,
        spawning: Boolean,
    ): CenterMobaCustomStartAnswer {
        return mobaCustomLobbyManager.handleCustomStart(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内读取约战厅聊天历史。
     */
    fun handleCustomChatHistory(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomChatHistoryAsk,
        spawning: Boolean,
    ): CenterMobaCustomChatHistoryAnswer {
        return mobaCustomLobbyManager.handleCustomChatHistory(actor, request, spawning)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内发送约战厅全员聊天。
     */
    fun handleCustomChatSend(
        actor: Actor<MobaRoomMgrActorId, MobaRoomMgrActorState>,
        request: CenterMobaCustomChatSendAsk,
        spawning: Boolean,
    ): CenterMobaCustomChatSendAnswer {
        return mobaCustomLobbyManager.handleCustomChatSend(actor, request, spawning)
    }
}
