package game.game.modules.fish.manager

import game.common.context.NodeContext
import game.common.modules.fish.config.FishConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.FishFireReq
import game.proto.FishFireResp
import game.proto.FishJoinRoomReq
import game.proto.FishJoinRoomResp
import game.proto.FishLeaveRoomResp
import game.proto.FishRoomListReq
import game.proto.FishRoomListResp
import game.proto.FishSeatChangeReason
import game.proto.FishSitDownReq
import game.proto.FishSitDownResp
import game.proto.FishStandUpResp
import game.proto.FishSwitchCannonReq
import game.proto.FishSwitchCannonResp
import game.proto.FishTierListResp
import game.proto.GameType
import game.rpc.proto.CenterEnterFishRoomAsk
import game.rpc.proto.CenterFishRoomListAsk
import game.rpc.proto.CenterFishTierStatsAsk
import game.rpc.proto.CenterSyncFishRoomStatsAsk
import game.rpc.proto.FishRoomChatHistoryAsk
import game.rpc.proto.FishRoomChatSendAsk
import game.rpc.proto.FishRoomFireAsk
import game.rpc.proto.FishRoomJoinAsk
import game.rpc.proto.FishRoomLeaveAsk
import game.rpc.proto.FishRoomSitDownAsk
import game.rpc.proto.FishRoomStandUpAsk
import game.rpc.proto.FishRoomSwitchCannonAsk

/*
 功能：Game 捕鱼房间代理与 Seat-Escrow 弹药托管管理器（场次/房间查询、进房互斥、入座原子托管回滚、换座/起立/退房、开炮与房聊转发）。
 */
object FishRoomProxyManager : IService {
    private val fishProtoManager: FishProtoManager
        get() = SingletonFactory.getInst(FishProtoManager::class.java)

    private val fishSettleManager: FishSettleManager
        get() = SingletonFactory.getInst(FishSettleManager::class.java)

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：查询已启用捕鱼场次列表与各场次当前活跃房间数/人数概览。
     */
    suspend fun handleFishTierList(playerActor: PlayerActor) {
        // 1. 向 Center 查询各捕鱼场次的活跃房间数与在玩人数统计
        val playerActorState = playerActor.state
        val centerFishTierStatsAnswer = Cluster.callCenter { stub ->
            stub.fishTierStats(CenterFishTierStatsAsk.getDefaultInstance())
        }
        // 2. 组装场次概览与当前子弹/豆子余额并下发客户端
        val tiers = fishProtoManager.buildTierList(
            tierId2RoomCountMap = centerFishTierStatsAnswer?.tierId2RoomCountMapMap ?: emptyMap(),
            tierId2PlayerCountMap = centerFishTierStatsAnswer?.tierId2PlayerCountMapMap ?: emptyMap(),
        )
        playerService.postToClient(
            playerActorState,
            FishTierListResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .addAllTiers(tiers)
                .setFishBullets(playerActorState.dbPlayer.fishBullets)
                .setBeans(playerActorState.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：查询指定捕鱼场次的活跃房间列表（房号、座位数 x/4、观战数 y/10）。
     */
    suspend fun handleFishRoomList(playerActor: PlayerActor, fishRoomListReq: FishRoomListReq) {
        // 1. 校验请求的捕鱼场次是否有效且已启用
        val playerActorState = playerActor.state
        val tierConfig = FishConfigModule.getEnabledTier(fishRoomListReq.tierId)
        if (tierConfig == null) {
            playerService.postToClient(
                playerActorState,
                FishRoomListResp.newBuilder()
                    .setCode(ErrorCode.FishTierNotFound)
                    .setTierId(fishRoomListReq.tierId)
                    .build(),
            )
            return
        }
        // 2. 向 Center 查询该场次活跃房间列表并回发客户端
        val centerFishRoomListAnswer = Cluster.callCenter { stub ->
            stub.fishRoomList(
                CenterFishRoomListAsk.newBuilder()
                    .setTierId(tierConfig.tierId)
                    .build(),
            )
        }
        val fishRoomListResp = if (centerFishRoomListAnswer == null) {
            FishRoomListResp.newBuilder()
                .setCode(ErrorCode.ErrServerBusy)
                .setTierId(tierConfig.tierId)
                .build()
        } else {
            FishRoomListResp.newBuilder()
                .setCode(centerFishRoomListAnswer.code)
                .setTierId(tierConfig.tierId)
                .addAllRooms(centerFishRoomListAnswer.roomsList)
                .build()
        }
        playerService.postToClient(playerActorState, fishRoomListResp)
    }

    /*
     功能：校验跨玩法互斥后请求 Center 快速分房或进入指定房间，并调用 Room 观战入房接收全量快照。
     */
    suspend fun handleFishJoinRoom(playerActor: PlayerActor, fishJoinRoomReq: FishJoinRoomReq) {
        // 1. 校验跨玩法互斥（不可处于匹配队列或其他玩法房间中）
        val playerActorState = playerActor.state
        if (playerActorState.isInAnyMatchQueue) {
            playerService.postToClient(
                playerActorState,
                FishJoinRoomResp.newBuilder().setCode(ErrorCode.MatchAlreadyInQueue).build(),
            )
            return
        }
        if (playerActorState.roomId != null) {
            if (playerActorState.activeGameType != GameType.GameFishing ||
                (fishJoinRoomReq.roomId > 0L && playerActorState.roomId != fishJoinRoomReq.roomId)
            ) {
                playerService.postToClient(
                    playerActorState,
                    FishJoinRoomResp.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build(),
                )
                return
            }
        }

        // 2. 请求 Center 分配或定位目标捕鱼房间与所在 Room 节点
        val centerEnterFishRoomAnswer = Cluster.callCenter { stub ->
            stub.enterFishRoom(
                CenterEnterFishRoomAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setTierId(fishJoinRoomReq.tierId)
                    .setRoomId(fishJoinRoomReq.roomId)
                    .build(),
            )
        }
        if (centerEnterFishRoomAnswer == null || centerEnterFishRoomAnswer.code != ErrorCode.ErrOk) {
            playerService.postToClient(
                playerActorState,
                FishJoinRoomResp.newBuilder()
                    .setCode(centerEnterFishRoomAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .build(),
            )
            return
        }

        // 3. 调用目标 Room 执行观战入房，失败时异步通知 Center 撤销预登记路由
        val targetRoomId = centerEnterFishRoomAnswer.roomId
        val targetRoomNodeId = NodeId(centerEnterFishRoomAnswer.roomNodeId)
        val fishRoomJoinAnswer = Cluster.callFishScene(targetRoomNodeId) { stub ->
            stub.joinFishRoom(
                FishRoomJoinAsk.newBuilder()
                    .setRoomId(targetRoomId)
                    .setBrief(playerActorState.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .build(),
            )
        }
        if (fishRoomJoinAnswer == null || fishRoomJoinAnswer.code != ErrorCode.ErrOk) {
            // Room 加入失败时异步通知 Center 清理本次预登记的玩家路由
            Cluster.postCenter { stub ->
                stub.syncFishRoomStats(
                    CenterSyncFishRoomStatsAsk.newBuilder()
                        .setRoomId(targetRoomId)
                        .setSeatedCount(fishRoomJoinAnswer?.seatedCount ?: 0)
                        .setSpectatorCount(fishRoomJoinAnswer?.spectatorCount ?: 0)
                        .addRemovedPlayerIds(playerActorState.playerId)
                        .build(),
                )
            }
            playerService.postToClient(
                playerActorState,
                FishJoinRoomResp.newBuilder()
                    .setCode(fishRoomJoinAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .build(),
            )
            return
        }

        // 4. 绑定本地捕鱼房间状态为观战态并向客户端返回入房响应
        playerActorState.roomId = targetRoomId
        playerActorState.roomNodeId = targetRoomNodeId
        playerActorState.activeGameType = GameType.GameFishing
        playerActorState.fishSeat = -1
        playerActorState.fishEscrowBullets = 0L

        playerService.postToClient(
            playerActorState,
            FishJoinRoomResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRoomId(targetRoomId)
                .setTierId(centerEnterFishRoomAnswer.tierId)
                .build(),
        )
    }

    /*
     功能：处理玩家入座或换座；首次从观战入座时原子托管主档全部子弹至房间，若抢座失败则全额回滚零丢失。
     */
    suspend fun handleFishSitDown(playerActor: PlayerActor, fishSitDownReq: FishSitDownReq) {
        // 1. 校验玩家当前处于捕鱼房间中
        val playerActorState = playerActor.state
        val activeRoomId = playerActorState.roomId
        val activeRoomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                playerActorState,
                FishSitDownResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build(),
            )
            return
        }

        // 2. 首次从观战入座时先在本地串行划转主档子弹进入托管态，再向 Room 申请入座或换座
        val isNewSitDown = playerActorState.fishSeat < 0
        val bringInBullets = if (isNewSitDown) {
            playerActorState.dbPlayer.fishBullets.coerceAtLeast(0L)
        } else {
            0L
        }
        if (isNewSitDown && bringInBullets > 0L) {
            // Seat-Escrow 第一步：先在 PlayerActor 串行划转主档子弹进入托管态
            playerActorState.dbPlayer = playerActorState.dbPlayer.withFishBullets(0L)
        }

        val fishRoomSitDownAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.sitDown(
                FishRoomSitDownAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(playerActorState.playerId)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setBrief(playerActorState.dbPlayer.toBrief(online = true))
                    .setTargetSeat(fishSitDownReq.seat)
                    .setBringInBullets(bringInBullets)
                    .build(),
            )
        }

        // 3. 入座失败时全额回滚托管子弹，成功则更新座位与托管余额并立即存盘同步
        val fishSitDownResp = fishRoomSitDownAnswer?.response
        val sitSucceeded = fishRoomSitDownAnswer != null &&
            fishSitDownResp != null &&
            fishSitDownResp.code == ErrorCode.ErrOk &&
            (fishRoomSitDownAnswer.switchedSeat || fishRoomSitDownAnswer.acceptedBringIn)

        if (!sitSucceeded) {
            // Seat-Escrow 失败回滚：全额恢复被划转的子弹回主档
            if (isNewSitDown && bringInBullets > 0L) {
                playerActorState.dbPlayer = playerActorState.dbPlayer.withFishBullets(playerActorState.dbPlayer.fishBullets + bringInBullets)
            }
            val failFishSitDownResp = fishSitDownResp ?: FishSitDownResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
            playerService.postToClient(playerActorState, failFishSitDownResp)
            return
        }

        playerActorState.fishSeat = fishSitDownResp.seat
        playerActorState.fishEscrowBullets = fishSitDownResp.bullets
        playerService.saveChangedProfile(playerActorState)
        playerService.postPlayerInfoSync(playerActorState)
        playerService.postToClient(playerActorState, fishSitDownResp)
    }

    /*
     功能：处理在座玩家主动离座转为观战，回收剩余托管子弹与未入账收益并下发本场战报。
     */
    suspend fun handleFishStandUp(playerActor: PlayerActor) {
        // 1. 校验玩家当前处于捕鱼房间且已入座
        val playerActorState = playerActor.state
        val activeRoomId = playerActorState.roomId
        val activeRoomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                playerActorState,
                FishStandUpResp.newBuilder()
                    .setCode(ErrorCode.FishRoomNotFound)
                    .setFishBullets(playerActorState.dbPlayer.fishBullets)
                    .setBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (playerActorState.fishSeat < 0) {
            playerService.postToClient(
                playerActorState,
                FishStandUpResp.newBuilder()
                    .setCode(ErrorCode.FishNotSeated)
                    .setFishBullets(playerActorState.dbPlayer.fishBullets)
                    .setBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 2. 向 Room 申请离座并取回待结清子弹与捕鱼收益
        val fishRoomStandUpAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.standUp(
                FishRoomStandUpAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        if (fishRoomStandUpAnswer == null || fishRoomStandUpAnswer.code != ErrorCode.ErrOk) {
            playerService.postToClient(
                playerActorState,
                FishStandUpResp.newBuilder()
                    .setCode(fishRoomStandUpAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .setFishBullets(playerActorState.dbPlayer.fishBullets)
                    .setBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 3. 切回观战态、执行离座收益与余弹结算并下发离座响应
        playerActorState.fishSeat = -1
        playerActorState.fishEscrowBullets = 0L
        fishSettleManager.applySeatLeaveSettlement(
            playerActorState = playerActorState,
            roomId = activeRoomId,
            reason = FishSeatChangeReason.FishSeatStandUp,
            returnedBullets = fishRoomStandUpAnswer.returnedBullets,
            pendingBeans = fishRoomStandUpAnswer.pendingBeans,
            pendingCaught = fishRoomStandUpAnswer.pendingCaught,
            pendingBossCaught = fishRoomStandUpAnswer.pendingBossCaught,
            pendingBulletsFired = fishRoomStandUpAnswer.pendingBulletsFired,
            pendingMaxSingleReward = fishRoomStandUpAnswer.pendingMaxSingleReward,
            sessionStats = fishRoomStandUpAnswer.sessionStats,
        )

        playerService.postToClient(
            playerActorState,
            FishStandUpResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setFishBullets(playerActorState.dbPlayer.fishBullets)
                .setBeans(playerActorState.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：处理玩家主动退出捕鱼房间（若在座则同步结清托管子弹与收益，并解除跨玩法互斥）。
     */
    suspend fun handleFishLeaveRoom(playerActor: PlayerActor) {
        // 1. 若玩家已不在捕鱼房间则直接幂等返回当前余额
        val playerActorState = playerActor.state
        val activeRoomId = playerActorState.roomId
        val activeRoomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                playerActorState,
                FishLeaveRoomResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setFishBullets(playerActorState.dbPlayer.fishBullets)
                    .setBeans(playerActorState.dbPlayer.beans)
                    .build(),
            )
            return
        }

        // 2. 通知 Room 退出捕鱼房间并清理本地房间及座位绑定状态
        val fishRoomLeaveAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.leaveFishRoom(
                FishRoomLeaveAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }

        playerActorState.roomId = null
        playerActorState.roomNodeId = null
        playerActorState.activeGameType = GameType.GameUnknown
        playerActorState.fishSeat = -1
        playerActorState.fishEscrowBullets = 0L

        // 3. 若退房前在座则结清余弹与收益，否则兜底通知 Center 移除路由并下发退房响应
        if (fishRoomLeaveAnswer != null && fishRoomLeaveAnswer.wasSeated) {
            fishSettleManager.applySeatLeaveSettlement(
                playerActorState = playerActorState,
                roomId = activeRoomId,
                reason = FishSeatChangeReason.FishSeatLeaveRoom,
                returnedBullets = fishRoomLeaveAnswer.returnedBullets,
                pendingBeans = fishRoomLeaveAnswer.pendingBeans,
                pendingCaught = fishRoomLeaveAnswer.pendingCaught,
                pendingBossCaught = fishRoomLeaveAnswer.pendingBossCaught,
                pendingBulletsFired = fishRoomLeaveAnswer.pendingBulletsFired,
                pendingMaxSingleReward = fishRoomLeaveAnswer.pendingMaxSingleReward,
                sessionStats = fishRoomLeaveAnswer.sessionStats,
            )
        } else {
            // 兜底确保 Center 路由移除
            Cluster.postCenter { stub ->
                stub.syncFishRoomStats(
                    CenterSyncFishRoomStatsAsk.newBuilder()
                        .setRoomId(activeRoomId)
                        .addRemovedPlayerIds(playerActorState.playerId)
                        .build(),
                )
            }
        }

        playerService.postToClient(
            playerActorState,
            FishLeaveRoomResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setFishBullets(playerActorState.dbPlayer.fishBullets)
                .setBeans(playerActorState.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：转发切换炮台倍率请求至对应 Room 的 FishSceneActor。
     */
    suspend fun handleFishSwitchCannon(playerActor: PlayerActor, fishSwitchCannonReq: FishSwitchCannonReq) {
        // 1. 校验玩家当前处于捕鱼房间中
        val playerActorState = playerActor.state
        val activeRoomId = playerActorState.roomId
        val activeRoomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                playerActorState,
                FishSwitchCannonResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build(),
            )
            return
        }
        // 2. 转发切换炮台倍率请求至 Room 并回传响应
        val fishRoomSwitchCannonAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.switchCannon(
                FishRoomSwitchCannonAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(fishSwitchCannonReq)
                    .build(),
            )
        }
        val fishSwitchCannonResp = fishRoomSwitchCannonAnswer?.response
            ?: FishSwitchCannonResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, fishSwitchCannonResp)
    }

    /*
     功能：转发开炮请求至对应 Room 的 FishSceneActor 并刷新本地托管子弹镜像数。
     */
    suspend fun handleFishFire(playerActor: PlayerActor, fishFireReq: FishFireReq) {
        // 1. 校验玩家当前处于捕鱼房间中
        val playerActorState = playerActor.state
        val activeRoomId = playerActorState.roomId
        val activeRoomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                playerActorState,
                FishFireResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build(),
            )
            return
        }
        // 2. 转发开炮请求至 Room，成功时刷新本地托管子弹镜像数并下发响应
        val fishRoomFireAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.fire(
                FishRoomFireAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(fishFireReq)
                    .build(),
            )
        }
        val fishFireResp = fishRoomFireAnswer?.response
            ?: FishFireResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (fishFireResp.code == ErrorCode.ErrOk) {
            playerActorState.fishEscrowBullets = fishFireResp.remainBullets
        }
        playerService.postToClient(playerActorState, fishFireResp)
    }

    /*
     功能：转发读取捕鱼房间聊天历史请求至 Room。
     */
    suspend fun handleFishRoomChatHistory(playerActor: PlayerActor) {
        // 1. 校验玩家当前处于捕鱼房间中
        val playerActorState = playerActor.state
        val activeRoomId = playerActorState.roomId
        val activeRoomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                playerActorState,
                ChatHistoryResp.newBuilder()
                    .setCode(ErrorCode.ChatNotInRoom)
                    .setChannel(ChatChannel.ChatRoom)
                    .build(),
            )
            return
        }
        // 2. 向对应 Room 拉取捕鱼房间聊天历史并返回客户端
        val fishRoomChatHistoryAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.fishRoomChatHistory(
                FishRoomChatHistoryAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }
        val chatHistoryResp = fishRoomChatHistoryAnswer?.response ?: ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrServerBusy)
            .setChannel(ChatChannel.ChatRoom)
            .build()
        playerService.postToClient(playerActorState, chatHistoryResp)
    }

    /*
     功能：转发发送捕鱼房间聊天消息请求至 Room。
     */
    suspend fun handleFishRoomChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        // 1. 校验玩家当前处于捕鱼房间中
        val playerActorState = playerActor.state
        val activeRoomId = playerActorState.roomId
        val activeRoomNodeId = playerActorState.roomNodeId
        if (playerActorState.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                playerActorState,
                ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build(),
            )
            return
        }
        // 2. 转发聊天消息至对应 Room 并回传发送结果
        val fishRoomChatSendAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.fishRoomChatSend(
                FishRoomChatSendAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }
        val chatSendResp = fishRoomChatSendAnswer?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, chatSendResp)
    }
}
