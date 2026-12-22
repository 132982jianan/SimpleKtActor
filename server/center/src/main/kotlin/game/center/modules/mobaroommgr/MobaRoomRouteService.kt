package game.center.modules.mobaroommgr

import game.center.modules.mobaroommgr.actor.MobaRoomMgrActor
import game.center.modules.mobaroommgr.manager.MobaCustomLobbyManager
import game.center.modules.mobaroommgr.manager.MobaRoomMgrActorManager
import game.center.modules.mobaroommgr.actor.MobaRoomMgrActorId
import game.center.modules.mobaroommgr.actor.MobaRoomMgrActorState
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
    suspend fun callMobaRoomMgrActorRegisterRoom(
        mobaRoomMgrRegisterAsk: MobaRoomMgrRegisterAsk,
    ): MobaRoomMgrRegisterAnswer {
        return mobaRoomMgrActorManager.callRegisterRoom(mobaRoomMgrRegisterAsk)
    }

    /*
     功能：查询玩家是否处于英雄峡谷对局房间或约战备战厅。
     */
    suspend fun callMobaRoomMgrActorQueryPlayerRoom(
        mobaRoomMgrQueryPlayerAsk: MobaRoomMgrQueryPlayerAsk,
    ): MobaRoomMgrQueryPlayerAnswer {
        return mobaRoomMgrActorManager.callQueryPlayerRoom(mobaRoomMgrQueryPlayerAsk)
    }

    /*
     功能：注销已结束英雄峡谷房间的路由索引。
     */
    suspend fun callMobaRoomMgrActorRoomFinished(
        centerMobaRoomFinishedAsk: CenterMobaRoomFinishedAsk,
    ): CenterMobaRoomFinishedAnswer {
        return mobaRoomMgrActorManager.callRoomFinished(centerMobaRoomFinishedAsk)
    }

    /*
     功能：开启快速人机 1v9 对局。
     */
    suspend fun callMobaRoomMgrActorStartBotGame(
        centerMobaStartBotAsk: CenterMobaStartBotAsk,
    ): CenterMobaStartBotAnswer {
        return mobaRoomMgrActorManager.callStartBotGame(centerMobaStartBotAsk)
    }

    /*
     功能：创建好友约战备战厅。
     */
    suspend fun callCustomCreate(centerMobaCustomCreateAsk: CenterMobaCustomCreateAsk): CenterMobaCustomCreateAnswer {
        return mobaCustomLobbyManager.callCustomCreate(centerMobaCustomCreateAsk)
    }

    /*
     功能：邀请在线好友加入约战房。
     */
    suspend fun callCustomInvite(centerMobaCustomInviteAsk: CenterMobaCustomInviteAsk): CenterMobaCustomInviteAnswer {
        return mobaCustomLobbyManager.callCustomInvite(centerMobaCustomInviteAsk)
    }

    /*
     功能：加入好友约战房。
     */
    suspend fun callCustomJoin(centerMobaCustomJoinAsk: CenterMobaCustomJoinAsk): CenterMobaCustomJoinAnswer {
        return mobaCustomLobbyManager.callCustomJoin(centerMobaCustomJoinAsk)
    }

    /*
     功能：退出好友约战房。
     */
    suspend fun callCustomLeave(centerMobaCustomLeaveAsk: CenterMobaCustomLeaveAsk): CenterMobaCustomLeaveAnswer {
        return mobaCustomLobbyManager.callCustomLeave(centerMobaCustomLeaveAsk)
    }

    /*
     功能：约战房内自由换座换阵营。
     */
    suspend fun callCustomSwitchSeat(
        centerMobaCustomSwitchSeatAsk: CenterMobaCustomSwitchSeatAsk,
    ): CenterMobaCustomSwitchSeatAnswer {
        return mobaCustomLobbyManager.callCustomSwitchSeat(centerMobaCustomSwitchSeatAsk)
    }

    /*
     功能：房主调整约战房设置（AI 难度/踢人/移交房主）。
     */
    suspend fun callCustomSetting(
        centerMobaCustomSettingAsk: CenterMobaCustomSettingAsk,
    ): CenterMobaCustomSettingAnswer {
        return mobaCustomLobbyManager.callCustomSetting(centerMobaCustomSettingAsk)
    }

    /*
     功能：房主启动好友约战进入盲选。
     */
    suspend fun callCustomStart(centerMobaCustomStartAsk: CenterMobaCustomStartAsk): CenterMobaCustomStartAnswer {
        return mobaCustomLobbyManager.callCustomStart(centerMobaCustomStartAsk)
    }

    /*
     功能：读取约战备战厅聊天历史。
     */
    suspend fun callCustomChatHistory(
        centerMobaCustomChatHistoryAsk: CenterMobaCustomChatHistoryAsk,
    ): CenterMobaCustomChatHistoryAnswer {
        return mobaCustomLobbyManager.callCustomChatHistory(centerMobaCustomChatHistoryAsk)
    }

    /*
     功能：发送约战备战厅全员聊天。
     */
    suspend fun callCustomChatSend(
        centerMobaCustomChatSendAsk: CenterMobaCustomChatSendAsk,
    ): CenterMobaCustomChatSendAnswer {
        return mobaCustomLobbyManager.callCustomChatSend(centerMobaCustomChatSendAsk)
    }

    // ==================== Actor 邮箱内部执行方法 ====================

    /*
     功能：在 MobaRoomMgrActor 邮箱内登记新建对局路由。
     */
    fun handleMobaRoomMgrRegister(
        mobaRoomMgrActor: MobaRoomMgrActor,
        mobaRoomMgrRegisterAsk: MobaRoomMgrRegisterAsk,
    ): MobaRoomMgrRegisterAnswer {
        return mobaRoomMgrActorManager.handleRegisterRoom(mobaRoomMgrActor, mobaRoomMgrRegisterAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内查询玩家路由。
     */
    fun handleMobaRoomMgrQueryPlayer(
        mobaRoomMgrActor: MobaRoomMgrActor,
        mobaRoomMgrQueryPlayerAsk: MobaRoomMgrQueryPlayerAsk,
    ): MobaRoomMgrQueryPlayerAnswer {
        return mobaRoomMgrActorManager.handleQueryPlayerRoom(mobaRoomMgrActor, mobaRoomMgrQueryPlayerAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内清理已结束对局路由。
     */
    fun handleMobaRoomMgrRoomFinished(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaRoomFinishedAsk: CenterMobaRoomFinishedAsk,
    ): CenterMobaRoomFinishedAnswer {
        return mobaRoomMgrActorManager.handleRoomFinished(mobaRoomMgrActor, centerMobaRoomFinishedAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内处理快速人机秒开。
     */
    suspend fun handleMobaRoomMgrStartBotGame(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaStartBotAsk: CenterMobaStartBotAsk,
    ): CenterMobaStartBotAnswer {
        return mobaRoomMgrActorManager.handleStartBotGame(mobaRoomMgrActor, centerMobaStartBotAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内创建约战备战厅。
     */
    suspend fun handleCustomCreate(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomCreateAsk: CenterMobaCustomCreateAsk,
    ): CenterMobaCustomCreateAnswer {
        return mobaCustomLobbyManager.handleCustomCreate(mobaRoomMgrActor, centerMobaCustomCreateAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内邀请在线好友。
     */
    suspend fun handleCustomInvite(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomInviteAsk: CenterMobaCustomInviteAsk,
    ): CenterMobaCustomInviteAnswer {
        return mobaCustomLobbyManager.handleCustomInvite(mobaRoomMgrActor, centerMobaCustomInviteAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内加入约战备战厅。
     */
    suspend fun handleCustomJoin(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomJoinAsk: CenterMobaCustomJoinAsk,
    ): CenterMobaCustomJoinAnswer {
        return mobaCustomLobbyManager.handleCustomJoin(mobaRoomMgrActor, centerMobaCustomJoinAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内退出约战备战厅。
     */
    fun handleCustomLeave(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomLeaveAsk: CenterMobaCustomLeaveAsk,
    ): CenterMobaCustomLeaveAnswer {
        return mobaCustomLobbyManager.handleCustomLeave(mobaRoomMgrActor, centerMobaCustomLeaveAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内切换蓝红阵营席位。
     */
    fun handleCustomSwitchSeat(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomSwitchSeatAsk: CenterMobaCustomSwitchSeatAsk,
    ): CenterMobaCustomSwitchSeatAnswer {
        return mobaCustomLobbyManager.handleCustomSwitchSeat(mobaRoomMgrActor, centerMobaCustomSwitchSeatAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内调整约战设置。
     */
    fun handleCustomSetting(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomSettingAsk: CenterMobaCustomSettingAsk,
    ): CenterMobaCustomSettingAnswer {
        return mobaCustomLobbyManager.handleCustomSetting(mobaRoomMgrActor, centerMobaCustomSettingAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内启动好友约战对局。
     */
    suspend fun handleCustomStart(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomStartAsk: CenterMobaCustomStartAsk,
    ): CenterMobaCustomStartAnswer {
        return mobaCustomLobbyManager.handleCustomStart(mobaRoomMgrActor, centerMobaCustomStartAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内读取约战厅聊天历史。
     */
    fun handleCustomChatHistory(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomChatHistoryAsk: CenterMobaCustomChatHistoryAsk,
    ): CenterMobaCustomChatHistoryAnswer {
        return mobaCustomLobbyManager.handleCustomChatHistory(mobaRoomMgrActor, centerMobaCustomChatHistoryAsk)
    }

    /*
     功能：在 MobaRoomMgrActor 邮箱内发送约战厅全员聊天。
     */
    fun handleCustomChatSend(
        mobaRoomMgrActor: MobaRoomMgrActor,
        centerMobaCustomChatSendAsk: CenterMobaCustomChatSendAsk,
    ): CenterMobaCustomChatSendAnswer {
        return mobaCustomLobbyManager.handleCustomChatSend(mobaRoomMgrActor, centerMobaCustomChatSendAsk)
    }
}
