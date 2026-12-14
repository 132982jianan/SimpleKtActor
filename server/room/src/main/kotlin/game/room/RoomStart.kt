package game.room

import game.common.actor.Actor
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
import game.room.modules.ball.BallRoomService
import game.room.modules.ddz.DdzRoomService
import game.room.modules.fish.FishSceneService
import game.room.modules.gomoku.GomokuRoomService
import game.room.modules.mj.MjRoomService
import game.room.modules.moba.MobaRoomService
import game.room.rpc.BallRoomRpcImpl
import game.room.rpc.DdzRoomRpcImpl
import game.room.rpc.FishSceneRpcImpl
import game.room.rpc.GomokuRoomRpcImpl
import game.room.rpc.MjRoomRpcImpl
import game.room.rpc.MobaRoomRpcImpl
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.withContext

/*
 功能：Room 房间服唯一启动类，纯内存平行承载五子棋、斗地主、经典麻将与多人捕鱼四个子游戏，支持多实例端口自增。
 */
object RoomStart : IServerStart {
    private val gomokuRoomService: GomokuRoomService
        get() = SingletonFactory.getInst(GomokuRoomService::class.java)

    private val ddzRoomService: DdzRoomService
        get() = SingletonFactory.getInst(DdzRoomService::class.java)

    private val mjRoomService: MjRoomService
        get() = SingletonFactory.getInst(MjRoomService::class.java)

    private val fishSceneService: FishSceneService
        get() = SingletonFactory.getInst(FishSceneService::class.java)

    private val mobaRoomService: MobaRoomService
        get() = SingletonFactory.getInst(MobaRoomService::class.java)

    private val ballRoomService: BallRoomService
        get() = SingletonFactory.getInst(BallRoomService::class.java)

    private val gomokuRoomRpcImpl: GomokuRoomRpcImpl
        get() = SingletonFactory.getInst(GomokuRoomRpcImpl::class.java)

    private val ddzRoomRpcImpl: DdzRoomRpcImpl
        get() = SingletonFactory.getInst(DdzRoomRpcImpl::class.java)

    private val mjRoomRpcImpl: MjRoomRpcImpl
        get() = SingletonFactory.getInst(MjRoomRpcImpl::class.java)

    private val fishSceneRpcImpl: FishSceneRpcImpl
        get() = SingletonFactory.getInst(FishSceneRpcImpl::class.java)

    private val mobaRoomRpcImpl: MobaRoomRpcImpl
        get() = SingletonFactory.getInst(MobaRoomRpcImpl::class.java)

    private val ballRoomRpcImpl: BallRoomRpcImpl
        get() = SingletonFactory.getInst(BallRoomRpcImpl::class.java)

    // 模块日志
    private val logger = KotlinLogging.logger {}

    // 节点类型标识
    override val kind: NodeKind = NodeKind.room

    // 本节点 gRPC 服务实例
    private var rpcServer: RpcServer? = null

    override suspend fun start(nodeId: NodeId) {
        // step1: 初始化公共基础设施并装配 Room 业务组件（同步初始化 NodeContext）
        val nodeInfo = CommonStart.start(
            kind = NodeKind.room,
            nodeId = nodeId,
            PackageConstant.ROOM_SERVICES,
        )

        // step2: 启动多玩法对局 gRPC 服务（同时挂载五子棋、斗地主、经典大众麻将、多人在线捕鱼、5v5 英雄峡谷与球球大作战 6 套独立服务）
        val rpc = RpcServer(nodeInfo.privateRpcPort, gomokuRoomRpcImpl, ddzRoomRpcImpl, mjRoomRpcImpl, fishSceneRpcImpl, mobaRoomRpcImpl, ballRoomRpcImpl)
        rpc.start()
        rpcServer = rpc

        // step3: 标记 gRPC 就绪并向 Nacos 注册本节点
        rpc.markReady()
        NacosClient.registerCurrentNode(nodeInfo)

        logger.info { "Room 节点启动完成: process=${nodeInfo.processName}, rpcPort=${nodeInfo.privateRpcPort}" }
    }

    override suspend fun stop() {
        // [BUGFIX] 使用 try/finally 保证玩法房间/RPC 关闭异常时仍必然执行 CommonStart.stop() 释放公共资源。
        try {
            // step1: 从 Nacos 注销本 Room 节点
            NacosClient.deregisterCurrentNode()

            // step2: 通知本节点全部四玩法房间/场景 Actor 结束运行
            withContext(CallOriginContext(CallOrigin.formatComponent("RoomStart.stop"))) {
                try {
                    gomokuRoomService.callAllGomokuRoomActorShutdown()
                } catch (_: IllegalStateException) {
                    // 未完成装配时忽略关闭
                }
                try {
                    ddzRoomService.callAllDdzRoomActorShutdown()
                } catch (_: IllegalStateException) {
                    // 未完成装配时忽略关闭
                }
                try {
                    mjRoomService.callAllMjRoomActorShutdown()
                } catch (_: IllegalStateException) {
                    // 未完成装配时忽略关闭
                }
                try {
                    fishSceneService.callAllFishSceneShutdown()
                } catch (_: IllegalStateException) {
                    // 未完成装配时忽略关闭
                }
                try {
                    mobaRoomService.callAllMobaRoomActorShutdown()
                } catch (_: IllegalStateException) {
                    // 未完成装配时忽略关闭
                }
                try {
                    ballRoomService.callAllBallRoomActorShutdown()
                } catch (_: IllegalStateException) {
                    // 未完成装配时忽略关闭
                }
            }

            // step3: 关闭节点间 gRPC 服务
            rpcServer?.stop()
            rpcServer = null
        } finally {
            // step4: 释放公共组件和基础设施资源
            CommonStart.stop()
        }

        logger.info { "Room 节点已停止" }
    }
}
