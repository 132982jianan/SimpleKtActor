package game.game.modules.mail.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mail.MailService
import game.game.modules.player.actor.PlayerActor
import game.proto.MailClaimReq

/*
 功能：处理客户端单封或一键领取全部可领邮件附件请求。
 */
object MsgMailClaimHandler : AbsPlayerRequestHandler<PlayerActor, MailClaimReq>() {
    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mailClaimReq: MailClaimReq) {
        mailService.handleMailClaim(playerActor, mailClaimReq)
    }
}
