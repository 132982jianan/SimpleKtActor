package game.game.modules.auction

import game.common.actor.Actor
import game.common.modules.event.EventService
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.auction.manager.AuctionManager
import game.game.modules.event.model.PlayerLoginAfterSyncEventData
import game.game.modules.player.model.Player
import game.game.modules.player.actor.PlayerActor
import game.proto.AuctionBuyReq
import game.proto.AuctionCancelReq
import game.proto.AuctionCreateReq
import game.proto.AuctionListReq
import game.rpc.proto.GameAuctionSellerPayoutAnswer
import game.rpc.proto.GameAuctionSellerPayoutAsk

/*
 功能：Game 拍卖行领域唯一对外入口，处理拍卖列表、上架、下架、购买、在线自动结算与登录离线补偿。
 */
object AuctionService : IService {
    private val auctionManager: AuctionManager
        get() = SingletonFactory.getInst(AuctionManager::class.java)

    private val eventService: EventService
        get() = SingletonFactory.getInst(EventService::class.java)

    override fun onInit() {
        eventService.register(PlayerLoginAfterSyncEventData::class.java, this, ::onPlayerLoginAfterSync)
    }

    private suspend fun onPlayerLoginAfterSync(playerLoginAfterSyncEventData: PlayerLoginAfterSyncEventData) {
        if (playerLoginAfterSyncEventData.login) {
            auctionManager.handleLoginClaimPendingPayout(playerLoginAfterSyncEventData.player)
        }
    }

    /*
     功能：处理客户端查询拍卖市场、我的挂单与公共成交记录请求。
     */
    suspend fun handleAuctionList(player: Player, auctionListReq: AuctionListReq) {
        auctionManager.handleAuctionList(player, auctionListReq)
    }

    /*
     功能：处理客户端上架积分商品请求，预扣积分并在 Center 失败时回滚。
     */
    suspend fun handleAuctionCreate(player: Player, auctionCreateReq: AuctionCreateReq) {
        auctionManager.handleAuctionCreate(player, auctionCreateReq)
    }

    /*
     功能：处理客户端下架本人积分商品请求，确认移除后原路退回积分。
     */
    suspend fun handleAuctionCancel(player: Player, auctionCancelReq: AuctionCancelReq) {
        auctionManager.handleAuctionCancel(player, auctionCancelReq)
    }

    /*
     功能：处理客户端一口价购买积分商品请求，预扣豆子并成交后发放等额积分。
     */
    suspend fun handleAuctionBuy(player: Player, auctionBuyReq: AuctionBuyReq) {
        auctionManager.handleAuctionBuy(player, auctionBuyReq)
    }

    /*
     功能：在 PlayerActor 邮箱内处理 Center 推送的在线卖家成交自动到账收益。
     */
    suspend fun handleAuctionSellerPayout(
        playerActor: PlayerActor,
        gameAuctionSellerPayoutAsk: GameAuctionSellerPayoutAsk,
    ): GameAuctionSellerPayoutAnswer {
        return auctionManager.handleAuctionSellerPayout(playerActor, gameAuctionSellerPayoutAsk)
    }
}
