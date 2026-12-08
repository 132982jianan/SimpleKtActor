package game.game

import game.game.modules.session.SessionService
import game.game.netty.GameWsServer
import game.common.CommonStart
import game.common.constant.PackageConstant
import game.common.context.NodeContext
import game.common.lifecycle.IServerStart
import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.modules.player.PlayerOnlineService
import game.common.nacos.NacosClient
import game.common.nacos.NodeId
import game.common.nacos.NodeKind
import game.common.rpc.RpcServer
import game.common.service.SingletonFactory
import game.game.modules.account.AccountService
import game.game.rpc.GameRpcImpl
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.withContext

/*
 功能：Game 大厅服唯一启动类，支持多实例端口自增与优雅停服。
 */
object GameStart : IServerStart {
    private val accountService: AccountService
        get() = SingletonFactory.getInst(AccountService::class.java)

    private val playerOnlineService: PlayerOnlineService
        get() = SingletonFactory.getInst(PlayerOnlineService::class.java)

    private val gameRpcImpl: GameRpcImpl
        get() = SingletonFactory.getInst(GameRpcImpl::class.java)

    private val sessionService: SessionService
        get() = SingletonFactory.getInst(SessionService::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 节点类型标识
    override val kind: NodeKind = NodeKind.game

    private var startedPlayerOnlineService: PlayerOnlineService? = null

    // 玩家长连接监听器
    private var wsServer: GameWsServer? = null

    // 节点间 RPC 服务
    private var rpcServer: RpcServer? = null

    override suspend fun start(nodeId: NodeId) {
        // step1: 初始化公共基础设施并装配 Game 业务组件（同步初始化 NodeContext）
        val nodeInfo = CommonStart.start(
            kind = NodeKind.game,
            nodeId = nodeId,
            PackageConstant.GAME_SERVICES,
        )

        // step2: 清理本 Game 上次运行残留的 Redis 在线玩家快照
        startedPlayerOnlineService = playerOnlineService
        playerOnlineService.clearGameOnlineSnapshot(nodeId.id)

        // step3: 启动处理账号、玩家会话与消息转发的 gRPC 服务
        val rpc = RpcServer(nodeInfo.privateRpcPort, gameRpcImpl)
        rpc.start()
        rpcServer = rpc

        // step4: 启动 Netty WebSocket 服务，开始接受客户端长连接
        val ws = GameWsServer(nodeId, CommonStart.netConfig.listenWsPort(nodeId), sessionService)
        wsServer = ws
        ws.start()

        // step5: 标记 gRPC 就绪并向 Nacos 注册本节点
        rpc.markReady()
        NacosClient.registerCurrentNode(nodeInfo)

        logger.info { "Game 节点启动完成: process=${nodeInfo.processName}, rpcPort=${nodeInfo.privateRpcPort}" }
    }

    override suspend fun stop() {
        // [BUGFIX] 使用 try/finally 保护节点停服流程，确保前置步骤（WS/账号/RPC 停止）异常时仍必然执行 CommonStart.stop() 释放基础设施。
        try {
            // step1: 从 Nacos 注销本 Game 节点
            NacosClient.deregisterCurrentNode()

            // step2: 停止接受新的客户端 WebSocket 连接
            wsServer?.stopAccepting()

            // step3: 以停服原因登出本节点全部在线账号
            withContext(CallOriginContext(CallOrigin.formatComponent("GameStart.stop"))) {
                try {
                    accountService.callAllAccountActorShutdown()
                } catch (_: IllegalStateException) {
                    // 未完成装配时忽略关闭
                }

                // step4: 关闭所有客户端会话并停止 WebSocket 服务
                if (wsServer != null) {
                    sessionService.callAllSessionActorShutdown()
                    wsServer?.stop()
                    wsServer = null
                }
            }

            // step5: 清理本 Game 在 Redis 中的在线玩家快照
            if (NodeContext.isIdentityInitialized()) {
                startedPlayerOnlineService?.clearGameOnlineSnapshot(NodeContext.selfNodeIdValue)
            }
            startedPlayerOnlineService = null

            // step6: 关闭节点间 gRPC 服务
            rpcServer?.stop()
            rpcServer = null
        } finally {
            // step7: 释放公共组件和基础设施资源
            CommonStart.stop()
        }

        logger.info { "Game 节点已停止" }
    }
}
