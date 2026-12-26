package game.game.modules.item.handler

import game.common.service.SingletonFactory
import game.game.clientMessage.handler.AbsPlayerRequestHandler
import game.game.modules.item.ItemService
import game.game.modules.player.actor.PlayerActor
import game.proto.ItemListReq

/*
 功能：处理客户端查询个人道具背包列表请求。
 */
object MsgItemListHandler : AbsPlayerRequestHandler<PlayerActor, ItemListReq>() {
    private val itemService: ItemService
        get() = SingletonFactory.getInst(ItemService::class.java)

    override suspend fun handlePlayerRequest(playerActor: PlayerActor, itemListReq: ItemListReq) {
        itemService.handleItemList(playerActor)
    }
}
