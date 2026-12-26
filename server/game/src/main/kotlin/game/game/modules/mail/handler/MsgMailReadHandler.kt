package game.game.modules.mail.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mail.MailService
import game.game.modules.player.actor.PlayerActor
import game.proto.MailReadReq

/*
 功能：处理客户端标记指定邮件已读请求。
 */
object MsgMailReadHandler : AbsPlayerRequestHandler<PlayerActor, MailReadReq>() {
    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mailReadReq: MailReadReq) {
        mailService.handleMailRead(playerActor, mailReadReq)
    }
}
