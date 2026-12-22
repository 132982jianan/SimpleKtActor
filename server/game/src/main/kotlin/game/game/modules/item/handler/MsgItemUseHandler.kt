package game.game.modules.item.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.item.ItemService
import game.game.modules.player.model.Player
import game.proto.ItemUseReq

/*
 功能：处理客户端使用指定背包道具请求。
 */
object MsgItemUseHandler : AbsPlayerRequestHandler<Player, ItemUseReq>() {
    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    override suspend fun handlePlayerRequest(player: Player, itemUseReq: ItemUseReq) {
        itemService.handleItemUse(player, itemUseReq)
    }
}
