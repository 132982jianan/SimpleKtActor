package game.game.modules.mail

import game.common.modules.event.EventService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.event.model.PlayerSyncModuleDataEventData
import game.game.modules.mail.manager.MailClaimManager
import game.game.modules.mail.manager.MailGatewayManager
import game.game.modules.player.actor.PlayerActor
import game.proto.MailClaimReq
import game.proto.MailDeleteReq
import game.proto.MailLockReq
import game.proto.MailMarkReq
import game.proto.MailReadReq

/*
 功能：Game 通用邮件领域唯一对外入口，处理登录红点同步、新号欢迎邮件、读/锁/藏/删转发与两阶段无锁领奖。
 */
object MailService : IService {
    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    private val mailGatewayManager: MailGatewayManager
        get() = SingletonFactory.getInst(MailGatewayManager::class.java)

    private val mailClaimManager: MailClaimManager
        get() = SingletonFactory.getInst(MailClaimManager::class.java)

    override fun onInit() {
        eventService.register(PlayerSyncModuleDataEventData::class.java, this, ::onPlayerSyncModuleData)
    }

    private suspend fun onPlayerSyncModuleData(playerSyncModuleDataEventData: PlayerSyncModuleDataEventData) {
        if (playerSyncModuleDataEventData.login) {
            mailGatewayManager.syncSummaryOnLogin(playerSyncModuleDataEventData.playerActorState)
        }
    }

    /*
     功能：新角色首次建档时触发投递新手欢迎邮件。
     */
    suspend fun sendWelcomeMailForNewPlayer(playerId: Long) {
        mailGatewayManager.sendWelcomeMailForNewPlayer(playerId)
    }

    /*
     功能：处理客户端查询个人收件箱邮件列表请求。
     */
    suspend fun handleMailList(playerActor: PlayerActor) {
        mailGatewayManager.handleMailList(playerActor)
    }

    /*
     功能：处理客户端标记邮件已读请求。
     */
    suspend fun handleMailRead(playerActor: PlayerActor, mailReadReq: MailReadReq) {
        mailGatewayManager.handleMailRead(playerActor, mailReadReq)
    }

    /*
     功能：处理客户端切换邮件锁定/解锁状态请求。
     */
    suspend fun handleMailLock(playerActor: PlayerActor, mailLockReq: MailLockReq) {
        mailGatewayManager.handleMailLock(playerActor, mailLockReq)
    }

    /*
     功能：处理客户端切换邮件收藏星标状态请求。
     */
    suspend fun handleMailMark(playerActor: PlayerActor, mailMarkReq: MailMarkReq) {
        mailGatewayManager.handleMailMark(playerActor, mailMarkReq)
    }

    /*
     功能：处理客户端单封或一键领取邮件附件请求。
     */
    suspend fun handleMailClaim(playerActor: PlayerActor, mailClaimReq: MailClaimReq) {
        mailClaimManager.handleMailClaim(playerActor, mailClaimReq)
    }

    /*
     功能：处理客户端单删或一键删除邮件请求。
     */
    suspend fun handleMailDelete(playerActor: PlayerActor, mailDeleteReq: MailDeleteReq) {
        mailGatewayManager.handleMailDelete(playerActor, mailDeleteReq)
    }
}
