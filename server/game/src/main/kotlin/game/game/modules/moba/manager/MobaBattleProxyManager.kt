package game.game.modules.moba.manager

import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GameType
import game.proto.MobaFrameInputReq
import game.proto.MobaFrameInputResp
import game.proto.MobaLoadProgressReq
import game.proto.MobaLoadProgressResp
import game.proto.MobaPickHeroReq
import game.proto.MobaPickHeroResp
import game.proto.MobaReportResultReq
import game.proto.MobaReportResultResp
import game.proto.MobaStateHashReq
import game.proto.MobaStateHashResp
import game.proto.MobaSurrenderReq
import game.proto.MobaSurrenderResp
import game.proto.MobaSyncFramesReq
import game.proto.MobaSyncFramesResp
import game.rpc.proto.MobaRoomChatHistoryAsk
import game.rpc.proto.MobaRoomChatSendAsk
import game.rpc.proto.MobaRoomFrameInputAsk
import game.rpc.proto.MobaRoomLoadProgressAsk
import game.rpc.proto.MobaRoomPickHeroAsk
import game.rpc.proto.MobaRoomReportResultAsk
import game.rpc.proto.MobaRoomStateHashAsk
import game.rpc.proto.MobaRoomSurrenderAsk
import game.rpc.proto.MobaRoomSyncFramesAsk

/*
 功能：英雄峡谷选人、加载、20Hz 帧指令、哈希监测、重连追帧、投降、终局上报与双频道房间聊天转发管理器。
 */
object MobaBattleProxyManager : IService {
    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val mobaCustomLobbyProxyManager: MobaCustomLobbyProxyManager
        get() = SingletonFactory.getInst(MobaCustomLobbyProxyManager::class.java)

    private fun resolveActiveMobaRoom(playerActorState: PlayerActorState): Pair<Long, NodeId>? {
        val roomId = playerActorState.roomId
        val roomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameMoba || roomId == null || roomNodeId == null) {
            return null
        }
        return roomId to roomNodeId
    }

    /*
     功能：转发盲选英雄与锁定请求至 MobaRoomActor。
     */
    suspend fun handlePickHero(playerActor: PlayerActor, mobaPickHeroReq: MobaPickHeroReq) {
        // 1. 解析玩家当前所在的 MOBA 房间与目标节点
        val playerActorState = playerActor.state
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(playerActorState, MobaPickHeroResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
            return
        }
        // 2. 转发选人锁定请求至对应 MobaRoom 节点并回传响应
        val mobaRoomPickHeroAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.pickHero(
                MobaRoomPickHeroAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mobaPickHeroReq)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomPickHeroAnswer?.response ?: MobaPickHeroResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
        )
    }

    /*
     功能：转发 3D 场景加载进度与就绪请求至 MobaRoomActor。
     */
    suspend fun handleLoadProgress(playerActor: PlayerActor, mobaLoadProgressReq: MobaLoadProgressReq) {
        // 1. 解析玩家当前所在的 MOBA 房间与目标节点
        val playerActorState = playerActor.state
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(playerActorState, MobaLoadProgressResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
            return
        }
        // 2. 转发加载进度上报至 MobaRoom 节点并回传响应
        val mobaRoomLoadProgressAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.reportLoadProgress(
                MobaRoomLoadProgressAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mobaLoadProgressReq)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomLoadProgressAnswer?.response ?: MobaLoadProgressResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
        )
    }

    /*
     功能：低延迟转发局内确定性帧同步操作指令至 MobaRoomActor。
     */
    suspend fun handleFrameInput(playerActor: PlayerActor, mobaFrameInputReq: MobaFrameInputReq) {
        // 1. 解析玩家当前所在的 MOBA 房间与目标节点
        val playerActorState = playerActor.state
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(playerActorState, MobaFrameInputResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
            return
        }
        // 2. 转发帧同步操作输入至 MobaRoom 节点并回传响应
        val mobaRoomFrameInputAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.submitFrameInput(
                MobaRoomFrameInputAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mobaFrameInputReq)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomFrameInputAnswer?.response ?: MobaFrameInputResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
        )
    }

    /*
     功能：转发每 2s 逻辑核状态哈希抽检请求至 MobaRoomActor。
     */
    suspend fun handleStateHash(playerActor: PlayerActor, mobaStateHashReq: MobaStateHashReq) {
        // 1. 解析玩家当前所在的 MOBA 房间与目标节点
        val playerActorState = playerActor.state
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(playerActorState, MobaStateHashResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
            return
        }
        // 2. 转发状态哈希抽检请求至 MobaRoom 节点并回传响应
        val mobaRoomStateHashAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.reportStateHash(
                MobaRoomStateHashAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mobaStateHashReq)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomStateHashAnswer?.response ?: MobaStateHashResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
        )
    }

    /*
     功能：转发重连或丢包补帧的分页稀疏历史帧拉取请求至 MobaRoomActor。
     */
    suspend fun handleSyncFrames(playerActor: PlayerActor, mobaSyncFramesReq: MobaSyncFramesReq) {
        // 1. 解析玩家当前所在的 MOBA 房间与目标节点
        val playerActorState = playerActor.state
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(playerActorState, MobaSyncFramesResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
            return
        }
        // 2. 转发历史帧补帧请求至 MobaRoom 节点并回传响应
        val mobaRoomSyncFramesAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.syncFrames(
                MobaRoomSyncFramesAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mobaSyncFramesReq)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomSyncFramesAnswer?.response ?: MobaSyncFramesResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
        )
    }

    /*
     功能：转发发起投降、投降表决或人机认输请求至 MobaRoomActor。
     */
    suspend fun handleSurrender(playerActor: PlayerActor, mobaSurrenderReq: MobaSurrenderReq) {
        // 1. 解析玩家当前所在的 MOBA 房间与目标节点
        val playerActorState = playerActor.state
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(playerActorState, MobaSurrenderResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
            return
        }
        // 2. 转发投降或认输请求至 MobaRoom 节点并回传响应
        val mobaRoomSurrenderAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.surrender(
                MobaRoomSurrenderAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mobaSurrenderReq)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomSurrenderAnswer?.response ?: MobaSurrenderResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
        )
    }

    /*
     功能：转发客户端终局结果与战绩上报请求至 MobaRoomActor。
     */
    suspend fun handleReportResult(playerActor: PlayerActor, mobaReportResultReq: MobaReportResultReq) {
        // 1. 解析玩家当前所在的 MOBA 房间与目标节点
        val playerActorState = playerActor.state
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(playerActorState, MobaReportResultResp.newBuilder().setCode(ErrorCode.MobaRoomNotFound).build())
            return
        }
        // 2. 转发终局战绩上报请求至 MobaRoom 节点并回传响应
        val mobaRoomReportResultAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.reportResult(
                MobaRoomReportResultAsk.newBuilder()
                    .setRoomId(roomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mobaReportResultReq)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomReportResultAnswer?.response ?: MobaReportResultResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
        )
    }

    /*
     功能：读取英雄峡谷房间或约战备战厅的聊天历史（支持 ChatRoom 与 ChatTeam）。
     */
    suspend fun handleRoomChatHistory(playerActor: PlayerActor, chatChannel: ChatChannel) {
        // 1. 尚在好友约战备战厅时直接转交 Center 查询聊天历史
        val playerActorState = playerActor.state
        if (playerActorState.activeGameType == GameType.GameMoba && playerActorState.roomId != null && playerActorState.roomNodeId == null) {
            mobaCustomLobbyProxyManager.handleCustomChatHistory(playerActor)
            return
        }
        // 2. 解析正式对局房间与目标节点
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(
                playerActorState,
                ChatHistoryResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).setChannel(chatChannel).build(),
            )
            return
        }
        // 3. 向 MobaRoom 拉取指定频道历史并回传客户端
        val mobaRoomChatHistoryAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.mobaRoomChatHistory(
                MobaRoomChatHistoryAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setChannel(chatChannel)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomChatHistoryAnswer?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy).setChannel(chatChannel).build(),
        )
    }

    /*
     功能：发送英雄峡谷房间全员或队内聊天消息（约战厅态转发 Center，对局态转发 Room）。
     */
    suspend fun handleRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        // 1. 尚在好友约战备战厅时直接转交 Center 发送聊天
        val playerActorState = playerActor.state
        if (playerActorState.activeGameType == GameType.GameMoba && playerActorState.roomId != null && playerActorState.roomNodeId == null) {
            mobaCustomLobbyProxyManager.handleCustomChatSend(playerActor, chatSendReq)
            return
        }
        // 2. 解析正式对局房间与目标节点
        val (roomId, roomNodeId) = resolveActiveMobaRoom(playerActorState) ?: run {
            playerService.postToClient(playerActorState, ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build())
            return
        }
        // 3. 向 MobaRoom 转发聊天消息并回传发送结果
        val mobaRoomChatSendAnswer = Cluster.callMobaRoom(roomNodeId) { stub ->
            stub.mobaRoomChatSend(
                MobaRoomChatSendAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRoomId(roomId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }
        playerService.postToClient(
            playerActorState,
            mobaRoomChatSendAnswer?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build(),
        )
    }
}
