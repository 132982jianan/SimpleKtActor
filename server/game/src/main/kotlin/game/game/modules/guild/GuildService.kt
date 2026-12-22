package game.game.modules.guild

import game.common.actor.Actor
import game.proto.GuildInfoPush
import game.common.modules.event.EventService
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.game.modules.player.actor.PlayerActor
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
            playerService.postToClient(
                playerSyncModuleDataEventData.player,
                GuildInfoPush.newBuilder().setInfo(queryGuildInfo(playerSyncModuleDataEventData.player)).build(),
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
        val player = playerActor.state.player
        player.dbPlayer = player.dbPlayer.copy(
            guildId = gameGuildChangedAsk.guildId,
            guildName = gameGuildChangedAsk.guildName,
        )

        // 2. 同步最新玩家资料到客户端并刷新 SLG 大地图主城联盟归属
        playerService.postPlayerInfoSync(player)
        slgService.syncCityStateToSlg(player)
    }

    /*
     功能：通过 Center 的 GuildChatHistory RPC 处理读取公会聊天历史，将结果返回当前玩家。
     */
    suspend fun handleGuildChatHistory(player: Player) {
        val chatHistoryResp = Cluster.callCenter { centerStub ->
            centerStub.guildChatHistory(
                CenterGuildChatHistoryAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }?.response ?: ChatHistoryResp.newBuilder().setCode(ErrorCode.ErrServerBusy).setChannel(ChatChannel.ChatGuild).build()
        playerService.postToClient(player, chatHistoryResp)
    }

    /*
     功能：通过 Center 的 GuildChatSend RPC 处理发送公会聊天消息，将结果返回当前玩家。
     */
    suspend fun handleGuildChatSend(player: Player, chatSendReq: ChatSendReq) {
        val chatSendResp = Cluster.callCenter { centerStub ->
            centerStub.guildChatSend(
                CenterGuildChatSendAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(chatSendReq)
                    .build(),
            )
        }?.response ?: ChatSendResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, chatSendResp)
    }

    /*
     功能：通过 Center 的 GuildApply RPC 处理申请加入公会，将结果返回当前玩家。
     */
    suspend fun handleGuildApply(player: Player, guildApplyReq: GuildApplyReq) {
        val guildApplyResp = Cluster.callCenter { centerStub ->
            centerStub.guildApply(
                CenterGuildApplyAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildApplyReq)
                    .build(),
            )
        }?.response ?: GuildApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildApplyResp)
    }

    /*
     功能：通过 Center 的 GuildCreate RPC 处理创建公会，将结果返回当前玩家。
     */
    suspend fun handleGuildCreate(player: Player, guildCreateReq: GuildCreateReq) {
        val guildCreateResp = Cluster.callCenter { centerStub ->
            centerStub.guildCreate(
                CenterGuildCreateAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildCreateReq)
                    .build(),
            )
        }?.response ?: GuildCreateResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildCreateResp)
    }

    /*
     功能：通过 Center 的 GuildDisband RPC 处理解散公会，将结果返回当前玩家。
     */
    suspend fun handleGuildDisband(player: Player) {
        val guildDisbandResp = Cluster.callCenter { centerStub ->
            centerStub.guildDisband(
                CenterGuildDisbandAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }?.response ?: GuildDisbandResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildDisbandResp)
    }

    /*
     功能：通过 Center 的 GuildHandleApply RPC 处理审批入会申请，将结果返回当前玩家。
     */
    suspend fun handleGuildHandleApply(player: Player, guildHandleApplyReq: GuildHandleApplyReq) {
        val guildHandleApplyResp = Cluster.callCenter { centerStub ->
            centerStub.guildHandleApply(
                CenterGuildHandleApplyAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildHandleApplyReq)
                    .build(),
            )
        }?.response ?: GuildHandleApplyResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildHandleApplyResp)
    }

    /*
     功能：通过 Center 的 GuildInfo RPC 处理查询我的公会详情，将结果返回当前玩家。
     */
    suspend fun handleGuildInfo(player: Player) {
        playerService.postToClient(player, queryGuildInfo(player))
    }

    private suspend fun queryGuildInfo(player: Player): GuildInfoResp {
        return Cluster.callCenter { centerStub ->
            centerStub.guildInfo(
                CenterGuildInfoAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }?.response ?: GuildInfoResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
    }

    /*
     功能：通过 Center 的 GuildKick RPC 处理踢出公会成员，将结果返回当前玩家。
     */
    suspend fun handleGuildKick(player: Player, guildKickReq: GuildKickReq) {
        val guildKickResp = Cluster.callCenter { centerStub ->
            centerStub.guildKick(
                CenterGuildKickAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildKickReq)
                    .build(),
            )
        }?.response ?: GuildKickResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildKickResp)
    }

    /*
     功能：通过 Center 的 GuildLeave RPC 处理主动退出公会，将结果返回当前玩家。
     */
    suspend fun handleGuildLeave(player: Player) {
        val guildLeaveResp = Cluster.callCenter { centerStub ->
            centerStub.guildLeave(
                CenterGuildLeaveAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .build(),
            )
        }?.response ?: GuildLeaveResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildLeaveResp)
    }

    /*
     功能：通过 Center 的 GuildList RPC 处理获取公会列表或搜索，将结果返回当前玩家。
     */
    suspend fun handleGuildList(player: Player, guildListReq: GuildListReq) {
        val guildListResp = Cluster.callCenter { centerStub ->
            centerStub.guildList(
                CenterGuildListAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildListReq)
                    .build(),
            )
        }?.response ?: GuildListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildListResp)
    }

    /*
     功能：通过 Center 的 GuildSetRole RPC 处理设置成员职级，将结果返回当前玩家。
     */
    suspend fun handleGuildSetRole(player: Player, guildSetRoleReq: GuildSetRoleReq) {
        val guildSetRoleResp = Cluster.callCenter { centerStub ->
            centerStub.guildSetRole(
                CenterGuildSetRoleAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildSetRoleReq)
                    .build(),
            )
        }?.response ?: GuildSetRoleResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildSetRoleResp)
    }

    /*
     功能：通过 Center 的 GuildTransfer RPC 处理转让会长，将结果返回当前玩家。
     */
    suspend fun handleGuildTransfer(player: Player, guildTransferReq: GuildTransferReq) {
        val guildTransferResp = Cluster.callCenter { centerStub ->
            centerStub.guildTransfer(
                CenterGuildTransferAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildTransferReq)
                    .build(),
            )
        }?.response ?: GuildTransferResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildTransferResp)
    }

    /*
     功能：通过 Center 的 GuildUpdateNotice RPC 处理修改公会公告，将结果返回当前玩家。
     */
    suspend fun handleGuildUpdateNotice(player: Player, guildUpdateNoticeReq: GuildUpdateNoticeReq) {
        val guildUpdateNoticeResp = Cluster.callCenter { centerStub ->
            centerStub.guildUpdateNotice(
                CenterGuildUpdateNoticeAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildUpdateNoticeReq)
                    .build(),
            )
        }?.response ?: GuildUpdateNoticeResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildUpdateNoticeResp)
    }

    /*
     功能：通过 Center 的 GuildUpdateSetting RPC 处理修改公会设置，将结果返回当前玩家。
     */
    suspend fun handleGuildUpdateSetting(player: Player, guildUpdateSettingReq: GuildUpdateSettingReq) {
        val guildUpdateSettingResp = Cluster.callCenter { centerStub ->
            centerStub.guildUpdateSetting(
                CenterGuildUpdateSettingAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(guildUpdateSettingReq)
                    .build(),
            )
        }?.response ?: GuildUpdateSettingResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, guildUpdateSettingResp)
    }
}
