package game.game.modules.mail.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mail.MailService
import game.game.modules.player.actor.PlayerActor
import game.proto.MailMarkReq

/*
 功能：处理客户端切换指定邮件收藏星标状态请求。
 */
object MsgMailMarkHandler : AbsPlayerRequestHandler<PlayerActor, MailMarkReq>() {
    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, mailMarkReq: MailMarkReq) {
        mailService.handleMailMark(playerActor, mailMarkReq)
    }
}
