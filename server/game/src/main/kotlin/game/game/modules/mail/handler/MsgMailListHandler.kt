package game.game.modules.mail.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.mail.MailService
import game.game.modules.player.model.Player
import game.proto.MailListReq

/*
 功能：处理客户端拉取个人收件箱邮件列表请求。
 */
object MsgMailListHandler : AbsPlayerRequestHandler<Player, MailListReq>() {
    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    override suspend fun handlePlayerRequest(player: Player, mailListReq: MailListReq) {
        mailService.handleMailList(player)
    }
}
