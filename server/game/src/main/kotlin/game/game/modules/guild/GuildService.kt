package game.game.modules.guild

import game.common.modules.event.EventService
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
import game.game.modules.slg.SlgService
import game.proto.ChatChannel
import game.proto.ChatHistoryResp
import game.proto.ChatSendReq
import game.proto.ChatSendResp
import game.proto.ErrorCode
import game.proto.GuildApplyReq
import game.proto.GuildApplyResp
import game.proto.GuildCreateReq
import game.proto.GuildCreateResp
import game.proto.GuildDisbandResp
import game.proto.GuildHandleApplyReq
import game.proto.GuildHandleApplyResp
import game.proto.GuildInfoPush
import game.proto.GuildInfoResp
import game.proto.GuildKickReq
import game.proto.GuildKickResp
import game.proto.GuildLeaveResp
import game.proto.GuildListReq
import game.proto.GuildListResp
import game.proto.GuildSetRoleReq
import game.proto.GuildSetRoleResp
import game.proto.GuildTransferReq
import game.proto.GuildTransferResp
import game.proto.GuildUpdateNoticeReq
import game.proto.GuildUpdateNoticeResp
import game.proto.GuildUpdateSettingReq
import game.proto.GuildUpdateSettingResp
import game.rpc.proto.CenterGuildApplyAsk
import game.rpc.proto.CenterGuildChatHistoryAsk
import game.rpc.proto.CenterGuildChatSendAsk
import game.rpc.proto.CenterGuildCreateAsk
import game.rpc.proto.CenterGuildDisbandAsk
import game.rpc.proto.CenterGuildHandleApplyAsk
import game.rpc.proto.CenterGuildInfoAsk
import game.rpc.proto.CenterGuildKickAsk
import game.rpc.proto.CenterGuildLeaveAsk
import game.rpc.proto.CenterGuildListAsk
import game.rpc.proto.CenterGuildSetRoleAsk
import game.rpc.proto.CenterGuildTransferAsk
import game.rpc.proto.CenterGuildUpdateNoticeAsk
import game.rpc.proto.CenterGuildUpdateSettingAsk
import game.rpc.proto.GameGuildChangedAsk

/*
 功能：公会领域入口服务，代理公会管理与公会聊天请求，并同步在线玩家的公会归属变更。
 */
object GuildService : IService {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private suspend fun onPlayerSyncModuleData(playerSyncModuleDataEventData: PlayerSyncModuleDataEventData) {
        if (playerSyncModuleDataEventData.login) {
            val playerActorState = playerSyncModuleDataEventData.playerActorState
            playerService.postToClient(
                playerActorState,
                GuildInfoPush.newBuilder().setInfo(queryGuildInfo(playerActorState)).build(),
            )
        }
    }

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    private val slgService: SlgService
        get() = SingletonFactory.getInst(SlgService::class.java)

    /*
     功能：将公会变更写入在线玩家主档、推送最新资料并立即同步 SLG 大地图主城联盟归属。
     */
    suspend fun syncPlayerGuild(
        playerActor: PlayerActor,
        gameGuildChangedAsk: GameGuildChangedAsk,
    ) {
        // 1. 校验玩家 Actor 在线态并更新主档中的公会 ID 与名称
        if (!playerActor.hasState()) {
            return
        }
        val playerActorState = playerActor.state
        playerActorState.dbPlayer = playerActorState.dbPlayer.copy(
            guildId = gameGuildChangedAsk.guildId,
            guildName = gameGuildChangedAsk.guildName,
        )

        // 2. 同步最新玩家资料到客户端并刷新 SLG 大地图主城联盟归属
        playerService.postPlayerInfoSync(playerActorState)
        slgService.syncCityStateToSlg(playerActorState)
    }

    /*
     功能：通过 Center 的 GuildChatHistory RPC 处理读取公会聊天历史，将结果返回当前玩家。
     */
    suspend fun handleGuildChatHistory(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val chatHistoryResp = Cluster.callCenter { centerStub ->
            centerStub.guildChatHistory(
                CenterGuildChatHistoryAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy).setChannel(ChatChannel.ChatGuild).build()
        playerService.postToClient(playerActorState, chatHistoryResp)
    }

    /*
     功能：通过 Center 的 GuildChatSend RPC 处理发送公会聊天消息，将结果返回当前玩家。
     */
    suspend fun handleGuildChatSend(playerActor: PlayerActor, chatSendReq: ChatSendReq) {
        val playerActorState = playerActor.state
        val chatSendResp = Cluster.callCenter { centerStub ->
            centerStub.guildChatSend(
                CenterGuildChatSendAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, chatSendResp)
    }

    /*
     功能：通过 Center 的 GuildApply RPC 处理申请加入公会，将结果返回当前玩家。
     */
    suspend fun handleGuildApply(playerActor: PlayerActor, guildApplyReq: GuildApplyReq) {
        val playerActorState = playerActor.state
        val guildApplyResp = Cluster.callCenter { centerStub ->
            centerStub.guildApply(
                CenterGuildApplyAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildApplyReq)
                    .build(),
            )
        }?.response ?: GuildApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildApplyResp)
    }

    /*
     功能：通过 Center 的 GuildCreate RPC 处理创建公会，将结果返回当前玩家。
     */
    suspend fun handleGuildCreate(playerActor: PlayerActor, guildCreateReq: GuildCreateReq) {
        val playerActorState = playerActor.state
        val guildCreateResp = Cluster.callCenter { centerStub ->
            centerStub.guildCreate(
                CenterGuildCreateAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildCreateReq)
                    .build(),
            )
        }?.response ?: GuildCreateResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildCreateResp)
    }

    /*
     功能：通过 Center 的 GuildDisband RPC 处理解散公会，将结果返回当前玩家。
     */
    suspend fun handleGuildDisband(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val guildDisbandResp = Cluster.callCenter { centerStub ->
            centerStub.guildDisband(
                CenterGuildDisbandAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }?.response ?: GuildDisbandResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildDisbandResp)
    }

    /*
     功能：通过 Center 的 GuildHandleApply RPC 处理审批入会申请，将结果返回当前玩家。
     */
    suspend fun handleGuildHandleApply(playerActor: PlayerActor, guildHandleApplyReq: GuildHandleApplyReq) {
        val playerActorState = playerActor.state
        val guildHandleApplyResp = Cluster.callCenter { centerStub ->
            centerStub.guildHandleApply(
                CenterGuildHandleApplyAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildHandleApplyReq)
                    .build(),
            )
        }?.response ?: GuildHandleApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildHandleApplyResp)
    }

    /*
     功能：通过 Center 的 GuildInfo RPC 处理查询我的公会详情，将结果返回当前玩家。
     */
    suspend fun handleGuildInfo(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        playerService.postToClient(playerActorState, queryGuildInfo(playerActorState))
    }

    private suspend fun queryGuildInfo(playerActorState: PlayerActorState): GuildInfoResp {
        return Cluster.callCenter { centerStub ->
            centerStub.guildInfo(
                CenterGuildInfoAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }?.response ?: GuildInfoResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：通过 Center 的 GuildKick RPC 处理踢出公会成员，将结果返回当前玩家。
     */
    suspend fun handleGuildKick(playerActor: PlayerActor, guildKickReq: GuildKickReq) {
        val playerActorState = playerActor.state
        val guildKickResp = Cluster.callCenter { centerStub ->
            centerStub.guildKick(
                CenterGuildKickAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildKickReq)
                    .build(),
            )
        }?.response ?: GuildKickResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildKickResp)
    }

    /*
     功能：通过 Center 的 GuildLeave RPC 处理主动退出公会，将结果返回当前玩家。
     */
    suspend fun handleGuildLeave(playerActor: PlayerActor) {
        val playerActorState = playerActor.state
        val guildLeaveResp = Cluster.callCenter { centerStub ->
            centerStub.guildLeave(
                CenterGuildLeaveAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .build(),
            )
        }?.response ?: GuildLeaveResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildLeaveResp)
    }

    /*
     功能：通过 Center 的 GuildList RPC 处理获取公会列表或搜索，将结果返回当前玩家。
     */
    suspend fun handleGuildList(playerActor: PlayerActor, guildListReq: GuildListReq) {
        val playerActorState = playerActor.state
        val guildListResp = Cluster.callCenter { centerStub ->
            centerStub.guildList(
                CenterGuildListAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildListReq)
                    .build(),
            )
        }?.response ?: GuildListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildListResp)
    }

    /*
     功能：通过 Center 的 GuildSetRole RPC 处理设置成员职级，将结果返回当前玩家。
     */
    suspend fun handleGuildSetRole(playerActor: PlayerActor, guildSetRoleReq: GuildSetRoleReq) {
        val playerActorState = playerActor.state
        val guildSetRoleResp = Cluster.callCenter { centerStub ->
            centerStub.guildSetRole(
                CenterGuildSetRoleAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildSetRoleReq)
                    .build(),
            )
        }?.response ?: GuildSetRoleResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildSetRoleResp)
    }

    /*
     功能：通过 Center 的 GuildTransfer RPC 处理转让会长，将结果返回当前玩家。
     */
    suspend fun handleGuildTransfer(playerActor: PlayerActor, guildTransferReq: GuildTransferReq) {
        val playerActorState = playerActor.state
        val guildTransferResp = Cluster.callCenter { centerStub ->
            centerStub.guildTransfer(
                CenterGuildTransferAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildTransferReq)
                    .build(),
            )
        }?.response ?: GuildTransferResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildTransferResp)
    }

    /*
     功能：通过 Center 的 GuildUpdateNotice RPC 处理修改公会公告，将结果返回当前玩家。
     */
    suspend fun handleGuildUpdateNotice(playerActor: PlayerActor, guildUpdateNoticeReq: GuildUpdateNoticeReq) {
        val playerActorState = playerActor.state
        val guildUpdateNoticeResp = Cluster.callCenter { centerStub ->
            centerStub.guildUpdateNotice(
                CenterGuildUpdateNoticeAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildUpdateNoticeReq)
                    .build(),
            )
        }?.response ?: GuildUpdateNoticeResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildUpdateNoticeResp)
    }

    /*
     功能：通过 Center 的 GuildUpdateSetting RPC 处理修改公会设置，将结果返回当前玩家。
     */
    suspend fun handleGuildUpdateSetting(playerActor: PlayerActor, guildUpdateSettingReq: GuildUpdateSettingReq) {
        val playerActorState = playerActor.state
        val guildUpdateSettingResp = Cluster.callCenter { centerStub ->
            centerStub.guildUpdateSetting(
                CenterGuildUpdateSettingAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(guildUpdateSettingReq)
                    .build(),
            )
        }?.response ?: GuildUpdateSettingResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, guildUpdateSettingResp)
    }
}
