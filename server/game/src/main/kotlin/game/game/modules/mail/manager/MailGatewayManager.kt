package game.game.modules.mail.manager

import game.common.modules.ball.config.BallConfigModule
import game.common.modules.mail.config.MailConfigModule
import game.common.rpc.Cluster
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.player.PlayerService
import game.game.modules.player.actor.PlayerActor
import game.game.modules.player.actor.PlayerActorState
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
        Cluster.callCenter { centerStub ->
            centerStub.mailSendPlayer(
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
    suspend fun syncSummaryOnLogin(playerActorState: PlayerActorState) {
        // 1. 携带创角时间与全服邮件游标向 Center 查询并合并邮件红点摘要
        val dbPlayer = playerActorState.dbPlayer
        val centerMailSummaryAnswer = Cluster.callCenter { centerStub ->
            centerStub.mailSummary(
                CenterMailSummaryAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setPlayerCreatedAtMs(dbPlayer.createdAt.toEpochMilliseconds())
                    .setLastPulledGlobalMailId(dbPlayer.lastPulledGlobalMailId)
                    .build(),
            )
        } ?: return
        // 2. 推进本地全服邮件拉取游标并下发邮箱红点摘要给客户端
        if (centerMailSummaryAnswer.newLastPulledGlobalMailId > playerActorState.dbPlayer.lastPulledGlobalMailId) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(lastPulledGlobalMailId = centerMailSummaryAnswer.newLastPulledGlobalMailId)
        }
        if (centerMailSummaryAnswer.hasSummary()) {
            playerService.postToClient(playerActorState, centerMailSummaryAnswer.summary)
        }
    }

    /*
     功能：转发查询个人收件箱邮件列表请求至 Center，同步更新全服拉取游标并回包客户端。
     */
    suspend fun handleMailList(playerActor: PlayerActor) {
        // 1. 向 Center 查询个人收件箱列表并自动合并最新全服邮件
        val playerActorState = playerActor.state
        val dbPlayer = playerActorState.dbPlayer
        val centerMailListAnswer = Cluster.callCenter { centerStub ->
            centerStub.mailList(
                CenterMailListAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setPlayerCreatedAtMs(dbPlayer.createdAt.toEpochMilliseconds())
                    .setLastPulledGlobalMailId(dbPlayer.lastPulledGlobalMailId)
                    .build(),
            )
        }
        if (centerMailListAnswer == null || !centerMailListAnswer.hasResponse()) {
            playerService.postToClient(playerActorState, MailListResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build())
            return
        }
        // 2. 更新全服邮件拉取游标并向客户端返回邮件列表响应
        if (centerMailListAnswer.newLastPulledGlobalMailId > playerActorState.dbPlayer.lastPulledGlobalMailId) {
            playerActorState.dbPlayer = playerActorState.dbPlayer.copy(lastPulledGlobalMailId = centerMailListAnswer.newLastPulledGlobalMailId)
        }
        playerService.postToClient(playerActorState, centerMailListAnswer.response)
    }

    /*
     功能：转发标记邮件已读请求至 Center 并回包客户端。
     */
    suspend fun handleMailRead(playerActor: PlayerActor, mailReadReq: MailReadReq) {
        val playerActorState = playerActor.state
        val centerMailReadAnswer = Cluster.callCenter { centerStub ->
            centerStub.mailRead(
                CenterMailReadAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mailReadReq)
                    .build(),
            )
        }
        val mailReadResp = centerMailReadAnswer?.response ?: MailReadResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, mailReadResp)
    }

    /*
     功能：转发切换邮件锁定/解锁状态请求至 Center 并回包客户端。
     */
    suspend fun handleMailLock(playerActor: PlayerActor, mailLockReq: MailLockReq) {
        val playerActorState = playerActor.state
        val centerMailLockAnswer = Cluster.callCenter { centerStub ->
            centerStub.mailLock(
                CenterMailLockAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mailLockReq)
                    .build(),
            )
        }
        val mailLockResp = centerMailLockAnswer?.response ?: MailLockResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, mailLockResp)
    }

    /*
     功能：转发切换邮件收藏星标状态请求至 Center 并回包客户端。
     */
    suspend fun handleMailMark(playerActor: PlayerActor, mailMarkReq: MailMarkReq) {
        val playerActorState = playerActor.state
        val centerMailMarkAnswer = Cluster.callCenter { centerStub ->
            centerStub.mailMark(
                CenterMailMarkAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mailMarkReq)
                    .build(),
            )
        }
        val mailMarkResp = centerMailMarkAnswer?.response ?: MailMarkResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, mailMarkResp)
    }

    /*
     功能：转发删除单封或一键删除邮件请求至 Center 并回包客户端。
     */
    suspend fun handleMailDelete(playerActor: PlayerActor, mailDeleteReq: MailDeleteReq) {
        val playerActorState = playerActor.state
        val centerMailDeleteAnswer = Cluster.callCenter { centerStub ->
            centerStub.mailDelete(
                CenterMailDeleteAsk.newBuilder()
                    .setPlayerId(playerActorState.playerId)
                    .setRequest(mailDeleteReq)
                    .build(),
            )
        }
        val mailDeleteResp = centerMailDeleteAnswer?.response ?: MailDeleteResp.newBuilder().setCode(ErrorCode.ErrServerBusy).build()
        playerService.postToClient(playerActorState, mailDeleteResp)
    }
}
