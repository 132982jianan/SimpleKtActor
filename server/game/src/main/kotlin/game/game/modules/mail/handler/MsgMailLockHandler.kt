package game.game.modules.mail.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mail.MailService
import game.game.modules.player.model.Player
import game.proto.MailLockReq

/*
 功能：处理客户端切换指定邮件锁定/解锁状态请求。
 */
object MsgMailLockHandler : AbsPlayerRequestHandler<Player, MailLockReq>() {
    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mailLockReq: MailLockReq) {
        mailService.handleMailLock(player, mailLockReq)
    }
}
