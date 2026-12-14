package game.game.modules.fish.manager

import game.game.modules.player.actor.PlayerActor
import game.common.context.NodeContext
import game.common.modules.fish.config.FishConfigModule
import game.common.nacos.NodeId
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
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
    suspend fun handleFishTierList(player: Player) {
        val statsAnswer = Cluster.callCenter { stub ->
            stub.fishTierStats(CenterFishTierStatsAsk.getDefaultInstance())
        }
        val tiers = fishProtoManager.buildTierList(
            tierId2RoomCountMap = statsAnswer?.tierId2RoomCountMapMap ?: emptyMap(),
            tierId2PlayerCountMap = statsAnswer?.tierId2PlayerCountMapMap ?: emptyMap(),
        )
        playerService.postToClient(
            player,
            FishTierListResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .addAllTiers(tiers)
                .setFishBullets(player.dbPlayer.fishBullets)
                .setBeans(player.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：查询指定捕鱼场次的活跃房间列表（房号、座位数 x/4、观战数 y/10）。
     */
    suspend fun handleFishRoomList(player: Player, request: FishRoomListReq) {
        val tierConfig = FishConfigModule.getEnabledTier(request.tierId)
        if (tierConfig == null) {
            playerService.postToClient(
                player,
                FishRoomListResp.newBuilder()
                    .setCode(ErrorCode.FishTierNotFound)
                    .setTierId(request.tierId)
                    .build(),
            )
            return
        }
        val listAnswer = Cluster.callCenter { stub ->
            stub.fishRoomList(
                CenterFishRoomListAsk.newBuilder()
                    .setTierId(tierConfig.tierId)
                    .build(),
            )
        }
        val response = if (listAnswer == null) {
            FishRoomListResp.newBuilder()
                .setCode(ErrorCode.ErrServerBusy)
                .setTierId(tierConfig.tierId)
                .build()
        } else {
            FishRoomListResp.newBuilder()
                .setCode(listAnswer.code)
                .setTierId(tierConfig.tierId)
                .addAllRooms(listAnswer.roomsList)
                .build()
        }
        playerService.postToClient(player, response)
    }

    /*
     功能：校验跨玩法互斥后请求 Center 快速分房或进入指定房间，并调用 Room 观战入房接收全量快照。
     */
    suspend fun handleFishJoinRoom(player: Player, request: FishJoinRoomReq) {
        if (player.isInAnyMatchQueue) {
            playerService.postToClient(
                player,
                FishJoinRoomResp.newBuilder().setCode(ErrorCode.MatchAlreadyInQueue).build(),
            )
            return
        }
        if (player.roomId != null) {
            if (player.activeGameType != GameType.GameFishing ||
                (request.roomId > 0L && player.roomId != request.roomId)
            ) {
                playerService.postToClient(
                    player,
                    FishJoinRoomResp.newBuilder().setCode(ErrorCode.MatchAlreadyInRoom).build(),
                )
                return
            }
        }

        val enterAnswer = Cluster.callCenter { stub ->
            stub.enterFishRoom(
                CenterEnterFishRoomAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setTierId(request.tierId)
                    .setRoomId(request.roomId)
                    .build(),
            )
        }
        if (enterAnswer == null || enterAnswer.code != ErrorCode.ErrOk) {
            playerService.postToClient(
                player,
                FishJoinRoomResp.newBuilder()
                    .setCode(enterAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .build(),
            )
            return
        }

        val targetRoomId = enterAnswer.roomId
        val targetRoomNodeId = NodeId(enterAnswer.roomNodeId)
        val joinAnswer = Cluster.callFishScene(targetRoomNodeId) { stub ->
            stub.joinFishRoom(
                FishRoomJoinAsk.newBuilder()
                    .setRoomId(targetRoomId)
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .build(),
            )
        }
        if (joinAnswer == null || joinAnswer.code != ErrorCode.ErrOk) {
            // Room 加入失败时异步通知 Center 清理本次预登记的玩家路由
            Cluster.postCenter { stub ->
                stub.syncFishRoomStats(
                    CenterSyncFishRoomStatsAsk.newBuilder()
                        .setRoomId(targetRoomId)
                        .setSeatedCount(joinAnswer?.seatedCount ?: 0)
                        .setSpectatorCount(joinAnswer?.spectatorCount ?: 0)
                        .addRemovedPlayerIds(player.playerId)
                        .build(),
                )
            }
            playerService.postToClient(
                player,
                FishJoinRoomResp.newBuilder()
                    .setCode(joinAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .build(),
            )
            return
        }

        player.roomId = targetRoomId
        player.roomNodeId = targetRoomNodeId
        player.activeGameType = GameType.GameFishing
        player.fishSeat = -1
        player.fishEscrowBullets = 0L

        playerService.postToClient(
            player,
            FishJoinRoomResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setRoomId(targetRoomId)
                .setTierId(enterAnswer.tierId)
                .build(),
        )
    }

    /*
     功能：处理玩家入座或换座；首次从观战入座时原子托管主档全部子弹至房间，若抢座失败则全额回滚零丢失。
     */
    suspend fun handleFishSitDown(player: Player, request: FishSitDownReq) {
        val activeRoomId = player.roomId
        val activeRoomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                player,
                FishSitDownResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build(),
            )
            return
        }

        val isNewSitDown = player.fishSeat < 0
        val bringInBullets = if (isNewSitDown) {
            player.dbPlayer.fishBullets.coerceAtLeast(0L)
        } else {
            0L
        }
        if (isNewSitDown && bringInBullets > 0L) {
            // Seat-Escrow 第一步：先在 PlayerActor 串行划转主档子弹进入托管态
            player.dbPlayer = player.dbPlayer.withFishBullets(0L)
        }

        val sitAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.sitDown(
                FishRoomSitDownAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(player.playerId)
                    .setGameNodeId(NodeContext.selfNodeIdValue)
                    .setBrief(player.dbPlayer.toBrief(online = true))
                    .setTargetSeat(request.seat)
                    .setBringInBullets(bringInBullets)
                    .build(),
            )
        }

        val resp = sitAnswer?.response
        val sitSucceeded = sitAnswer != null &&
            resp != null &&
            resp.code == ErrorCode.ErrOk &&
            (sitAnswer.switchedSeat || sitAnswer.acceptedBringIn)

        if (!sitSucceeded) {
            // Seat-Escrow 失败回滚：全额恢复被划转的子弹回主档
            if (isNewSitDown && bringInBullets > 0L) {
                player.dbPlayer = player.dbPlayer.withFishBullets(player.dbPlayer.fishBullets + bringInBullets)
            }
            val failResp = resp ?: FishSitDownResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
            playerService.postToClient(player, failResp)
            return
        }

        player.fishSeat = resp.seat
        player.fishEscrowBullets = resp.bullets
        playerService.saveChangedProfile(player)
        playerService.postPlayerInfoSync(player)
        playerService.postToClient(player, resp)
    }

    /*
     功能：处理在座玩家主动离座转为观战，回收剩余托管子弹与未入账收益并下发本场战报。
     */
    suspend fun handleFishStandUp(player: Player) {
        val activeRoomId = player.roomId
        val activeRoomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                player,
                FishStandUpResp.newBuilder()
                    .setCode(ErrorCode.FishRoomNotFound)
                    .setFishBullets(player.dbPlayer.fishBullets)
                    .setBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }
        if (player.fishSeat < 0) {
            playerService.postToClient(
                player,
                FishStandUpResp.newBuilder()
                    .setCode(ErrorCode.FishNotSeated)
                    .setFishBullets(player.dbPlayer.fishBullets)
                    .setBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        val standUpAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.standUp(
                FishRoomStandUpAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        if (standUpAnswer == null || standUpAnswer.code != ErrorCode.ErrOk) {
            playerService.postToClient(
                player,
                FishStandUpResp.newBuilder()
                    .setCode(standUpAnswer?.code ?: ErrorCode.ErrServerBusy)
                    .setFishBullets(player.dbPlayer.fishBullets)
                    .setBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        player.fishSeat = -1
        player.fishEscrowBullets = 0L
        fishSettleManager.applySeatLeaveSettlement(
            player = player,
            roomId = activeRoomId,
            reason = FishSeatChangeReason.FishSeatStandUp,
            returnedBullets = standUpAnswer.returnedBullets,
            pendingBeans = standUpAnswer.pendingBeans,
            pendingCaught = standUpAnswer.pendingCaught,
            pendingBossCaught = standUpAnswer.pendingBossCaught,
            pendingBulletsFired = standUpAnswer.pendingBulletsFired,
            pendingMaxSingleReward = standUpAnswer.pendingMaxSingleReward,
            sessionStats = standUpAnswer.sessionStats,
        )

        playerService.postToClient(
            player,
            FishStandUpResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setFishBullets(player.dbPlayer.fishBullets)
                .setBeans(player.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：处理玩家主动退出捕鱼房间（若在座则同步结清托管子弹与收益，并解除跨玩法互斥）。
     */
    suspend fun handleFishLeaveRoom(player: Player) {
        val activeRoomId = player.roomId
        val activeRoomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                player,
                FishLeaveRoomResp.newBuilder()
                    .setCode(ErrorCode.ErrOk)
                    .setFishBullets(player.dbPlayer.fishBullets)
                    .setBeans(player.dbPlayer.beans)
                    .build(),
            )
            return
        }

        val leaveAnswer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.leaveFishRoom(
                FishRoomLeaveAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }

        player.roomId = null
        player.roomNodeId = null
        player.activeGameType = GameType.GameUnknown
        player.fishSeat = -1
        player.fishEscrowBullets = 0L

        if (leaveAnswer != null && leaveAnswer.wasSeated) {
            fishSettleManager.applySeatLeaveSettlement(
                player = player,
                roomId = activeRoomId,
                reason = FishSeatChangeReason.FishSeatLeaveRoom,
                returnedBullets = leaveAnswer.returnedBullets,
                pendingBeans = leaveAnswer.pendingBeans,
                pendingCaught = leaveAnswer.pendingCaught,
                pendingBossCaught = leaveAnswer.pendingBossCaught,
                pendingBulletsFired = leaveAnswer.pendingBulletsFired,
                pendingMaxSingleReward = leaveAnswer.pendingMaxSingleReward,
                sessionStats = leaveAnswer.sessionStats,
            )
        } else {
            // 兜底确保 Center 路由移除
            Cluster.postCenter { stub ->
                stub.syncFishRoomStats(
                    CenterSyncFishRoomStatsAsk.newBuilder()
                        .setRoomId(activeRoomId)
                        .addRemovedPlayerIds(player.playerId)
                        .build(),
                )
            }
        }

        playerService.postToClient(
            player,
            FishLeaveRoomResp.newBuilder()
                .setCode(ErrorCode.ErrOk)
                .setFishBullets(player.dbPlayer.fishBullets)
                .setBeans(player.dbPlayer.beans)
                .build(),
        )
    }

    /*
     功能：转发切换炮台倍率请求至对应 Room 的 FishSceneActor。
     */
    suspend fun handleFishSwitchCannon(player: Player, request: FishSwitchCannonReq) {
        val activeRoomId = player.roomId
        val activeRoomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                player,
                FishSwitchCannonResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build(),
            )
            return
        }
        val answer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.switchCannon(
                FishRoomSwitchCannonAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val response = answer?.response
            ?: FishSwitchCannonResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发开炮请求至对应 Room 的 FishSceneActor 并刷新本地托管子弹镜像数。
     */
    suspend fun handleFishFire(player: Player, request: FishFireReq) {
        val activeRoomId = player.roomId
        val activeRoomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                player,
                FishFireResp.newBuilder().setCode(ErrorCode.FishRoomNotFound).build(),
            )
            return
        }
        val answer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.fire(
                FishRoomFireAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val response = answer?.response
            ?: FishFireResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        if (response.code == ErrorCode.ErrOk) {
            player.fishEscrowBullets = response.remainBullets
        }
        playerService.postToClient(player, response)
    }

    /*
     功能：转发读取捕鱼房间聊天历史请求至 Room。
     */
    suspend fun handleFishRoomChatHistory(player: Player) {
        val activeRoomId = player.roomId
        val activeRoomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                player,
                ChatHistoryResp.newBuilder()
                    .setCode(ErrorCode.ChatNotInRoom)
                    .setChannel(ChatChannel.ChatRoom)
                    .build(),
            )
            return
        }
        val answer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.fishRoomChatHistory(
                FishRoomChatHistoryAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }
        val response = answer?.response ?: ChatHistoryResp.newBuilder()
            .setCode(ErrorCode.ErrServerBusy)
            .setChannel(ChatChannel.ChatRoom)
            .build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发发送捕鱼房间聊天消息请求至 Room。
     */
    suspend fun handleFishRoomChatSend(player: Player, request: ChatSendReq) {
        val activeRoomId = player.roomId
        val activeRoomNodeId = player.roomNodeId
        if (player.activeGameType != GameType.GameFishing || activeRoomId == null || activeRoomNodeId == null) {
            playerService.postToClient(
                player,
                ChatSendResp.newBuilder().setCode(ErrorCode.ChatNotInRoom).build(),
            )
            return
        }
        val answer = Cluster.callFishScene(activeRoomNodeId) { stub ->
            stub.fishRoomChatSend(
                FishRoomChatSendAsk.newBuilder()
                    .setRoomId(activeRoomId)
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val response = answer?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }
}
