package game.common.service

/**
 * 注册一个业务 Actor 的消息，包括客户端上行请求、服务端调用和生命周期事件。
 * 生命周期先初始化组件，再统一注册邮箱消息，之后节点才开始接收流量。
 */
interface IActorHandler : IService {
    fun registerHandlers()

    override suspend fun onAfterInit() {
        registerHandlers()
    }
}
