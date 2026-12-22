package game.game.modules.mail.manager

import game.common.modules.ball.config.BallConfigModule
import game.common.modules.mail.config.MailConfigModule
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.model.Player
import game.proto.ErrorCode
import game.proto.MailDeleteReq
import game.proto.MailDeleteResp
import game.proto.MailListResp
import game.proto.MailLockReq
import game.proto.MailLockResp
import game.proto.MailMarkReq
import game.proto.MailMarkResp
import game.proto.MailReadReq
import game.proto.MailReadResp
import game.proto.MailRewardItem
import game.rpc.proto.CenterMailDeleteAsk
import game.rpc.proto.CenterMailListAsk
import game.rpc.proto.CenterMailLockAsk
import game.rpc.proto.CenterMailMarkAsk
import game.rpc.proto.CenterMailReadAsk
import game.rpc.proto.CenterMailSendPlayerAsk
import game.rpc.proto.CenterMailSummaryAsk

/*
 功能：Game 侧邮件转发网关管理器，负责登录红点同步、新角色欢迎邮件投递及读/锁/藏/删请求转发。
 */
object MailGatewayManager : IService {
    private const val WELCOME_BEAN_POUCH_ITEM_ID = 10001

    private val playerService: PlayerService
        get() = SingletonFactory.getInst(PlayerService::class.java)

    /*
     功能：新角色首次建档时向 Center 发送 welcome_new_player 欢迎邮件（附赠小型豆子袋×2 + 球球质量加成券×2）。
     */
    suspend fun sendWelcomeMailForNewPlayer(playerId: Long) {
        // 1. 组装新角色欢迎邮件模板与附赠道具附件并调用 Center 投递
        Cluster.callCenter { stub ->
            stub.mailSendPlayer(
                CenterMailSendPlayerAsk.newBuilder()
                    .addTargetPlayerIds(playerId)
                    .setTemplateKey(MailConfigModule.TEMPLATE_WELCOME_NEW_PLAYER)
                    .addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(WELCOME_BEAN_POUCH_ITEM_ID)
                            .setCount(2L)
                            .build(),
                    )
                    .addRewards(
                        MailRewardItem.newBuilder()
                            .setItemId(BallConfigModule.BOOST_VOUCHER_ITEM_ID)
                            .setCount(2L)
                            .build(),
                    )
                    .build(),
            )
        }
    }

    /*
     功能：登录同步邮箱红点摘要（自动合并全服邮件并更新玩家拉取游标）。
     */
    suspend fun syncSummaryOnLogin(player: Player) {
        // 1. 携带创角时间与全服邮件游标向 Center 查询并合并邮件红点摘要
        val dbPlayer = player.dbPlayer
        val answer = Cluster.callCenter { stub ->
            stub.mailSummary(
                CenterMailSummaryAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setPlayerCreatedAtMs(dbPlayer.createdAt.toEpochMilliseconds())
                    .setLastPulledGlobalMailId(dbPlayer.lastPulledGlobalMailId)
                    .build(),
            )
        } ?: return
        // 2. 推进本地全服邮件拉取游标并下发邮箱红点摘要给客户端
        if (answer.newLastPulledGlobalMailId > player.dbPlayer.lastPulledGlobalMailId) {
            player.dbPlayer = player.dbPlayer.copy(lastPulledGlobalMailId = answer.newLastPulledGlobalMailId)
        }
        if (answer.hasSummary()) {
            playerService.postToClient(player, answer.summary)
        }
    }

    /*
     功能：转发查询个人收件箱邮件列表请求至 Center，同步更新全服拉取游标并回包客户端。
     */
    suspend fun handleMailList(player: Player) {
        // 1. 向 Center 查询个人收件箱列表并自动合并最新全服邮件
        val dbPlayer = player.dbPlayer
        val answer = Cluster.callCenter { stub ->
            stub.mailList(
                CenterMailListAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setPlayerCreatedAtMs(dbPlayer.createdAt.toEpochMilliseconds())
                    .setLastPulledGlobalMailId(dbPlayer.lastPulledGlobalMailId)
                    .build(),
            )
        }
        if (answer == null || !answer.hasResponse()) {
            playerService.postToClient(player, MailListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
            return
        }
        // 2. 更新全服邮件拉取游标并向客户端返回邮件列表响应
        if (answer.newLastPulledGlobalMailId > player.dbPlayer.lastPulledGlobalMailId) {
            player.dbPlayer = player.dbPlayer.copy(lastPulledGlobalMailId = answer.newLastPulledGlobalMailId)
        }
        playerService.postToClient(player, answer.response)
    }

    /*
     功能：转发标记邮件已读请求至 Center 并回包客户端。
     */
    suspend fun handleMailRead(player: Player, request: MailReadReq) {
        val answer = Cluster.callCenter { stub ->
            stub.mailRead(
                CenterMailReadAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val response = answer?.response ?: MailReadResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发切换邮件锁定/解锁状态请求至 Center 并回包客户端。
     */
    suspend fun handleMailLock(player: Player, request: MailLockReq) {
        val answer = Cluster.callCenter { stub ->
            stub.mailLock(
                CenterMailLockAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val response = answer?.response ?: MailLockResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发切换邮件收藏星标状态请求至 Center 并回包客户端。
     */
    suspend fun handleMailMark(player: Player, request: MailMarkReq) {
        val answer = Cluster.callCenter { stub ->
            stub.mailMark(
                CenterMailMarkAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val response = answer?.response ?: MailMarkResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }

    /*
     功能：转发删除单封或一键删除邮件请求至 Center 并回包客户端。
     */
    suspend fun handleMailDelete(player: Player, request: MailDeleteReq) {
        val answer = Cluster.callCenter { stub ->
            stub.mailDelete(
                CenterMailDeleteAsk.newBuilder()
                    .setPlayerId(player.playerId)
                    .setRequest(request)
                    .build(),
            )
        }
        val response = answer?.response ?: MailDeleteResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(player, response)
    }
}
