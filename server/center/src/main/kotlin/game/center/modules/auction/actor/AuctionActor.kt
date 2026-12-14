package game.center.modules.auction.actor

import game.common.actor.Actor

/*
 功能：全局拍卖行单例 Actor 类型别名，串行仲裁在售商品上架、购买、下架与成交记录。
 */
typealias AuctionActor = Actor<AuctionActorId, AuctionActorState>
