package game.center

import game.center.modules.guild.actor.GuildActor
import game.common.actor.Actor
import game.center.modules.auction.AuctionService
import game.center.modules.guild.GuildService
import game.center.modules.mail.MailService
import game.center.modules.slgkvk.SlgKvkService
import game.center.rpc.CenterRpcImpl
import game.common.CommonStart
import game.common.constant.PackageConstant
import game.common.lifecycle.IServerStart
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.nacos.NacosClient
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.RpcServer
import game.common.service.SingletonFactory
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.withContext

/*
 功能：Center 中心服唯一启动类，承载匹配、房间路由、聊天、好友与公会全部领域服务。
 */
object CenterStart : IServerStart {
    private val guildService: GuildService
        get() = SingletonFactory.getInst(GuildService::class.java)

    private val auctionService: AuctionService
        get() = SingletonFactory.getInst(AuctionService::class.java)

    private val mailService: MailService
        get() = SingletonFactory.getInst(MailService::class.java)

    private val slgKvkService: SlgKvkService
        get() = SingletonFactory.getInst(SlgKvkService::class.java)

    private val centerRpcImpl: CenterRpcImpl
        get() = SingletonFactory.getInst(CenterRpcImpl::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 节点类型标识
    override val kind: NodeKind = NodeKind.center

    // 本节点 gRPC 服务实例
    private var rpcServer: RpcServer? = null

    override suspend fun start(nodeId: NodeId) {
        // step1: 初始化公共基础设施并装配 Center 业务组件
        val nodeInfo = CommonStart.start(
            kind = NodeKind.center,
            nodeId = nodeId,
            PackageConstant.CENTER_SERVICES,
        )

        // step2: 从 MongoDB 重建全局公会索引并拉起已有 GuildActor，初始化拍卖行在售商品与成交记录
        withContext(CallOriginContext(CallOrigin.formatComponent("CenterStart.start"))) {
            guildService.callGuildManagerActorInitFromDatabase()
            auctionService.callAuctionActorInitFromDatabase()
            mailService.callMailManagerActorInitFromDatabase()
            slgKvkService.callInitFromDatabase()
        }

        // step3: 启动匹配、房间路由与社交业务的 gRPC 服务
        val rpc = RpcServer(nodeInfo.privateRpcPort, centerRpcImpl)
        rpc.start()
        rpcServer = rpc

        // step4: 标记 gRPC 就绪并向 Nacos 注册本节点
        rpc.markReady()
        NacosClient.registerCurrentNode(nodeInfo)

        logger.info { "Center 节点启动完成: process=${nodeInfo.processName}, rpcPort=${nodeInfo.privateRpcPort}" }
    }

    override suspend fun stop() {
        // [BUGFIX] 使用 try/finally 保证 RPC 停止异常时仍执行 CommonStart.stop()（其中 ActorManagerService.onShutdown 会优雅排空 Center 全部 Actor）。
        try {
            // step1: 从 Nacos 注销本 Center 节点
            NacosClient.deregisterCurrentNode()

            // step2: 关闭节点间 gRPC 服务
            rpcServer?.stop()
            rpcServer = null
        } finally {
            // step3: 释放公共组件和基础设施资源
            CommonStart.stop()
        }

        logger.info { "Center 节点已停止" }
    }
}
