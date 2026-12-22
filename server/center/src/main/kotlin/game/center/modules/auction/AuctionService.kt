package game.center.modules.auction

import game.center.modules.auction.actor.AuctionActor
import game.center.modules.auction.manager.AuctionActorManager
import game.center.modules.auction.actor.AuctionActorId
import game.center.modules.auction.actor.AuctionActorState
import game.common.actor.Actor
import game.common.service.IService
import game.common.service.SingletonFactory
import game.rpc.proto.AuctionFinishPayoutAnswer
import game.rpc.proto.AuctionFinishPayoutAsk
import game.rpc.proto.AuctionInitAnswer
import game.rpc.proto.CenterAuctionBuyAnswer
import game.rpc.proto.CenterAuctionBuyAsk
import game.rpc.proto.CenterAuctionCancelAnswer
import game.rpc.proto.CenterAuctionCancelAsk
import game.rpc.proto.CenterAuctionClaimPendingAnswer
import game.rpc.proto.CenterAuctionClaimPendingAsk
import game.rpc.proto.CenterAuctionConfirmPendingAnswer
import game.rpc.proto.CenterAuctionConfirmPendingAsk
import game.rpc.proto.CenterAuctionCreateAnswer
import game.rpc.proto.CenterAuctionCreateAsk
import game.rpc.proto.CenterAuctionListAnswer
import game.rpc.proto.CenterAuctionListAsk

/*
 功能：Center 拍卖行领域唯一对外服务入口，对外转发至 AuctionActorManager 执行串行裁决与持久化。
 */
object AuctionService : IService {
    private val auctionActorManager: AuctionActorManager
        get() = SingletonFactory.getInst(AuctionActorManager::class.java)

    /*
     功能：Center 启动时从 MongoDB 初始化 AuctionActor 的在售商品与成交历史缓存。
     */
    suspend fun callAuctionActorInitFromDatabase() {
        auctionActorManager.callAuctionActorInitFromDatabase()
    }

    /*
     功能：向 AuctionActor 查询拍卖市场、我的挂单与公共成交记录。
     */
    suspend fun callAuctionActorList(centerAuctionListAsk: CenterAuctionListAsk): CenterAuctionListAnswer {
        return auctionActorManager.callAuctionActorList(centerAuctionListAsk)
    }

    /*
     功能：向 AuctionActor 登记上架积分商品。
     */
    suspend fun callAuctionActorCreate(centerAuctionCreateAsk: CenterAuctionCreateAsk): CenterAuctionCreateAnswer {
        return auctionActorManager.callAuctionActorCreate(centerAuctionCreateAsk)
    }

    /*
     功能：向 AuctionActor 申请下架卖家自己的在售商品。
     */
    suspend fun callAuctionActorCancel(centerAuctionCancelAsk: CenterAuctionCancelAsk): CenterAuctionCancelAnswer {
        return auctionActorManager.callAuctionActorCancel(centerAuctionCancelAsk)
    }

    /*
     功能：向 AuctionActor 原子购买商品并在成交后触发在线卖家自动到账派发。
     */
    suspend fun callAuctionActorBuy(centerAuctionBuyAsk: CenterAuctionBuyAsk): CenterAuctionBuyAnswer {
        return auctionActorManager.callAuctionActorBuy(centerAuctionBuyAsk)
    }

    /*
     功能：向 AuctionActor 认领卖家离线期间尚未入账的成交收益列表。
     */
    suspend fun callAuctionActorClaimPending(
        centerAuctionClaimPendingAsk: CenterAuctionClaimPendingAsk,
    ): CenterAuctionClaimPendingAnswer {
        return auctionActorManager.callAuctionActorClaimPending(centerAuctionClaimPendingAsk)
    }

    /*
     功能：向 AuctionActor 确认离线收益入账结果。
     */
    suspend fun callAuctionActorConfirmPending(
        centerAuctionConfirmPendingAsk: CenterAuctionConfirmPendingAsk,
    ): CenterAuctionConfirmPendingAnswer {
        return auctionActorManager.callAuctionActorConfirmPending(centerAuctionConfirmPendingAsk)
    }

    /*
     功能：在 AuctionActor 邮箱内加载 MongoDB 拍卖行状态。
     */
    suspend fun handleAuctionInit(auctionActor: AuctionActor): AuctionInitAnswer {
        return auctionActorManager.handleAuctionInit(auctionActor)
    }

    /*
     功能：在 AuctionActor 邮箱内处理查询拍卖行列表与成交记录。
     */
    suspend fun handleAuctionList(
        auctionActor: AuctionActor,
        centerAuctionListAsk: CenterAuctionListAsk,
    ): CenterAuctionListAnswer {
        return auctionActorManager.handleAuctionList(auctionActor, centerAuctionListAsk)
    }

    /*
     功能：在 AuctionActor 邮箱内处理上架积分商品。
     */
    suspend fun handleAuctionCreate(
        auctionActor: AuctionActor,
        centerAuctionCreateAsk: CenterAuctionCreateAsk,
    ): CenterAuctionCreateAnswer {
        return auctionActorManager.handleAuctionCreate(auctionActor, centerAuctionCreateAsk)
    }

    /*
     功能：在 AuctionActor 邮箱内处理主动下架商品。
     */
    suspend fun handleAuctionCancel(
        auctionActor: AuctionActor,
        centerAuctionCancelAsk: CenterAuctionCancelAsk,
    ): CenterAuctionCancelAnswer {
        return auctionActorManager.handleAuctionCancel(auctionActor, centerAuctionCancelAsk)
    }

    /*
     功能：在 AuctionActor 邮箱内处理一口价购买积分商品。
     */
    suspend fun handleAuctionBuy(
        auctionActor: AuctionActor,
        centerAuctionBuyAsk: CenterAuctionBuyAsk,
    ): CenterAuctionBuyAnswer {
        return auctionActorManager.handleAuctionBuy(auctionActor, centerAuctionBuyAsk)
    }

    /*
     功能：在 AuctionActor 邮箱内处理玩家登录认领离线未结算收益。
     */
    suspend fun handleAuctionClaimPending(
        auctionActor: AuctionActor,
        centerAuctionClaimPendingAsk: CenterAuctionClaimPendingAsk,
    ): CenterAuctionClaimPendingAnswer {
        return auctionActorManager.handleAuctionClaimPending(auctionActor, centerAuctionClaimPendingAsk)
    }

    /*
     功能：在 AuctionActor 邮箱内处理离线收益入账确认。
     */
    suspend fun handleAuctionConfirmPending(
        auctionActor: AuctionActor,
        centerAuctionConfirmPendingAsk: CenterAuctionConfirmPendingAsk,
    ): CenterAuctionConfirmPendingAnswer {
        return auctionActorManager.handleAuctionConfirmPending(auctionActor, centerAuctionConfirmPendingAsk)
    }

    /*
     功能：在 AuctionActor 邮箱内处理在线收益派发结果回写。
     */
    suspend fun handleAuctionFinishPayout(
        auctionActor: AuctionActor,
        auctionFinishPayoutAsk: AuctionFinishPayoutAsk,
    ): AuctionFinishPayoutAnswer {
        return auctionActorManager.handleAuctionFinishPayout(auctionActor, auctionFinishPayoutAsk)
    }
}
