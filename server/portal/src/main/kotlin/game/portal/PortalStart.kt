package game.portal

import game.common.CommonStart
import game.common.constant.PackageConstant
import game.common.http.KtorHttpServer
import game.common.lifecycle.IServerStart
import game.common.nacos.NacosClient
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.RpcServer
import io.github.oshai.kotlinlogging.KotlinLogging

/*
 功能：Portal 入口服唯一启动类，提供 Ktor HTTP GET /game 接口与通用 Daemon RPC。
 */
object PortalStart : IServerStart {
    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 节点类型标识
    override val kind: NodeKind = NodeKind.portal

    // 本节点 gRPC 服务实例
    private var rpcServer: RpcServer? = null

    // Ktor HTTP 服务实例
    private var httpServer: KtorHttpServer? = null

    override suspend fun start(nodeId: NodeId) {
        // step1: 初始化公共基础设施并装配 Portal 业务组件
        val nodeInfo = CommonStart.start(
            kind = NodeKind.portal,
            nodeId = nodeId,
            PackageConstant.PORTAL_SERVICES,
        )

        // step2: 按节点编号计算 Portal 的 HTTP 监听端口
        val listenPort = CommonStart.netConfig.listenHttpPort(NodeKind.portal, nodeId)

        // step3: 启动本节点的公共运维 gRPC 服务
        val rpc = RpcServer(nodeInfo.privateRpcPort)
        rpc.start()
        rpcServer = rpc

        // step4: 启动 Ktor HTTP 服务并注册本节点 Controller
        val server = KtorHttpServer(listenPort)
        server.start()
        httpServer = server

        // step5: 标记 gRPC 就绪并向 Nacos 注册本节点
        rpc.markReady()
        NacosClient.registerCurrentNode(nodeInfo)

        logger.info {
            "Portal 节点启动完成: process=${nodeInfo.processName}, httpPort=$listenPort, rpcPort=${nodeInfo.privateRpcPort}"
        }
    }

    override suspend fun stop() {
        // [BUGFIX] 使用 try/finally 保证 HTTP/RPC 停止异常时仍必然执行 CommonStart.stop() 释放基础设施。
        try {
            // step1: 从 Nacos 注销本 Portal 节点
            NacosClient.deregisterCurrentNode()

            // step2: 停止对外提供 HTTP 接口的 Ktor 服务
            httpServer?.stop()
            httpServer = null

            // step3: 关闭节点间 gRPC 服务
            rpcServer?.stop()
            rpcServer = null
        } finally {
            // step4: 释放公共组件和基础设施资源
            CommonStart.stop()
        }

        logger.info { "Portal 节点已停止" }
    }
}
