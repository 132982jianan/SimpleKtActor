package game.game.modules.mail.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mail.MailService
import game.game.modules.player.model.Player
import game.proto.MailDeleteReq

/*
 功能：处理客户端单删或一键删除已读已领未锁定邮件请求。
 */
object MsgMailDeleteHandler : AbsPlayerRequestHandler<Player, MailDeleteReq>() {
    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mailDeleteReq: MailDeleteReq) {
        mailService.handleMailDelete(player, mailDeleteReq)
    }
}
