package game.game.modules.moba.manager

import game.common.actor.Actor
import game.common.context.NodeContext
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.actor.PlayerActor
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.MobaCustomCreateReq
import game.proto.MobaCustomCreateResp
import game.proto.MobaCustomInviteReq
import game.proto.MobaCustomInviteResp
import game.proto.MobaCustomJoinReq
import game.proto.MobaCustomJoinResp
import game.proto.MobaCustomLeaveResp
import game.proto.MobaCustomLobbyPush
import game.proto.MobaCustomSettingReq
import game.proto.MobaCustomSettingResp
import game.proto.MobaCustomStartResp
import game.proto.MobaCustomSwitchSeatReq
import game.proto.MobaCustomSwitchSeatResp
import game.rpc.proto.CenterMobaCustomChatHistoryAsk
import game.rpc.proto.CenterMobaCustomChatSendAsk
import game.rpc.proto.CenterMobaCustomCreateAsk
import game.rpc.proto.CenterMobaCustomInviteAsk
import game.rpc.proto.CenterMobaCustomJoinAsk
import game.rpc.proto.CenterMobaCustomLeaveAsk
import game.rpc.proto.CenterMobaCustomSettingAsk
import game.rpc.proto.CenterMobaCustomStartAsk
import game.rpc.proto.CenterMobaCustomSwitchSeatAsk
import game.rpc.proto.GameMobaCustomLobbyLeftAsk
import game.rpc.proto.GameMobaInvitePushAsk

/*
 功能：好友约战备战厅 Game 侧代理管理器（建房、邀好友、进房/退房、换座、设置、开战、备战厅聊天与被踢清理）。
 */
object MobaCustomLobbyProxyManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：校验五玩法空闲态后向 Center 创建好友约战备战厅并标记本地 roomId=lobbyId（roomNodeId=null 标识约战厅态）。
     */
    suspend fun handleCustomCreate(player: Player, request: MobaCustomCreateReq) {
        // 1. 校验玩家当前未处于任何匹配队列或对局房间内
        if (player.isInAnyMatchQueue) {
            playerService.postToClient(player, MobaCustomCreateResp.newBuilder().setCode(ErrorCode.MatchAlreadyInQueue).build())
            return
        }
        if (player.roomId != null) {
            playerService.postToClient(player, MobaCustomCreateResp.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build())
            return
        }
        // 2. 请求 Center 创建好友约战备战厅
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomCreate(
                CenterMobaCustomCreateAsk.newBuilder()
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setAiDifficulty(request.aiDifficulty)
                    .build(),
            )
        }
        // 3. 建房成功时绑定本地约战态并回传响应
        val resp = answer?.response ?: MobaCustomCreateResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (resp.code == ErrorCode.ErrOk && resp.hasLobby()) {
            player.activeGameType = GameType.GameMoba
            player.roomId = resp.lobby.lobbyId
            player.roomNodeId = null
        }
        playerService.postToClient(player, resp)
    }

    /*
     功能：向 Center 发起邀请指定在线好友加入约战房。
     */
    suspend fun handleCustomInvite(player: Player, request: MobaCustomInviteReq) {
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomInvite(
                CenterMobaCustomInviteAsk.newBuilder()
                    .setInviterPlayerId(player.playerId)
                    .setTargetPlayerId(request.targetPlayerId)
                    .build(),
            )
        }
        val resp = answer?.response ?: MobaCustomInviteResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, resp)
    }

    /*
     功能：校验五玩法空闲态后加入好友约战房。
     */
    suspend fun handleCustomJoin(player: Player, request: MobaCustomJoinReq) {
        // 1. 校验玩家当前处于空闲态（未排队且未在房间内）
        if (player.isInAnyMatchQueue) {
            playerService.postToClient(player, MobaCustomJoinResp.newBuilder().setCode(ErrorCode.MatchAlreadyInQueue).build())
            return
        }
        if (player.roomId != null) {
            playerService.postToClient(player, MobaCustomJoinResp.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build())
            return
        }
        // 2. 请求 Center 加入目标约战备战厅
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomJoin(
                CenterMobaCustomJoinAsk.newBuilder()
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setLobbyId(request.lobbyId)
                    .build(),
            )
        }
        // 3. 加入成功时标记本地约战态并回传响应
        val resp = answer?.response ?: MobaCustomJoinResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (resp.code == ErrorCode.ErrOk && resp.hasLobby()) {
            player.activeGameType = GameType.GameMoba
            player.roomId = resp.lobby.lobbyId
            player.roomNodeId = null
        }
        playerService.postToClient(player, resp)
    }

    /*
     功能：主动退出好友约战备战厅并清空本地约战态。
     */
    suspend fun handleCustomLeave(player: Player) {
        // 1. 通知 Center 将玩家移出约战备战厅
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomLeave(
                CenterMobaCustomLeaveAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        // 2. 清理本地约战厅绑定态并回传退房响应
        val resp = answer?.response ?: MobaCustomLeaveResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (player.activeGameType == GameType.GameMoba && player.roomNodeId == null) {
            player.activeGameType = GameType.GameUnknown
            player.roomId = null
        }
        playerService.postToClient(player, resp)
    }

    /*
     功能：约战房内自由切换蓝/红阵营指定空位。
     */
    suspend fun handleCustomSwitchSeat(player: Player, request: MobaCustomSwitchSeatReq) {
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomSwitchSeat(
                CenterMobaCustomSwitchSeatAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setTargetSeat(request.targetSeat)
                    .build(),
            )
        }
        val resp = answer?.response ?: MobaCustomSwitchSeatResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, resp)
    }

    /*
     功能：房主调整约战房 AI 难度、踢人或移交房主。
     */
    suspend fun handleCustomSetting(player: Player, request: MobaCustomSettingReq) {
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomSetting(
                CenterMobaCustomSettingAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val resp = answer?.response ?: MobaCustomSettingResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, resp)
    }

    /*
     功能：房主启动好友约战（空位自动补 AI 并创建正式 MobaRoomActor）。
     */
    suspend fun handleCustomStart(player: Player) {
        // 1. 请求 Center 启动约战并分配正式 MOBA 房间
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomStart(
                CenterMobaCustomStartAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        // 2. 开战成功时将本地约战态升级为正式对局房间绑定并回传响应
        val resp = answer?.response ?: MobaCustomStartResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (resp.code == ErrorCode.ErrOk && resp.roomId > 0L && answer != null && answer.roomNodeId > 0) {
            player.activeGameType = GameType.GameMoba
            player.roomId = resp.roomId
            player.roomNodeId = NodeId(answer.roomNodeId)
        }
        playerService.postToClient(player, resp)
    }

    /*
     功能：在约战备战厅态读取全员聊天历史。
     */
    suspend fun handleCustomChatHistory(player: Player) {
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomChatHistory(
                CenterMobaCustomChatHistoryAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        val resp = answer?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, resp)
    }

    /*
     功能：在约战备战厅态发送全员聊天。
     */
    suspend fun handleCustomChatSend(player: Player, request: ChatSendReq) {
        val answer = Cluster.callCenter { stub ->
            stub.mobaCustomChatSend(
                CenterMobaCustomChatSendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val resp = answer?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, resp)
    }

    /*
     功能：在 PlayerActor 邮箱内转发 Center 下发的好友约战邀请弹窗给客户端。
     */
    fun applyCustomInvitePush(actor: PlayerActor, ask: GameMobaInvitePushAsk) {
        if (!actor.hasState()) {
            return
        }
        val state = actor.state.player
        // 若目标玩家此时已忙于对局或匹配，则静默忽略不打扰
        if (state.isInAnyMatchQueue || state.roomId != null) {
            return
        }
        playerService.postToClient(state, ask.invite)
    }

    /*
     功能：在 PlayerActor 邮箱内处理被房主踢出或备战厅解散通知，清空本地约战态并下发提示。
     */
    fun applyCustomLobbyLeft(actor: PlayerActor, ask: GameMobaCustomLobbyLeftAsk) {
        // 1. 校验 Actor 状态并清理对应约战备战厅绑定
        if (!actor.hasState()) {
            return
        }
        val state = actor.state.player
        if (state.activeGameType == GameType.GameMoba && state.roomNodeId == null && state.roomId == ask.lobbyId) {
            state.activeGameType = GameType.GameUnknown
            state.roomId = null
        }
        // 2. 推送备战厅解散或被踢提示给客户端
        playerService.postToClient(
            state,
            MobaCustomLobbyPush.newBuilder()
                .setDisbanded(true)
                .setNotice(ask.notice)
                .build(),
        )
    }
}
