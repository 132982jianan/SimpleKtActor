package game.common.modules.event

import game.common.modules.event.model.IEventData
import game.common.service.SingletonFactory
import game.common.modules.event.manager.EventManager
import game.common.service.IService
import game.common.service.EServiceOrder

/*
 功能：事件运行时唯一入口，提供强类型注册和挂起串行发布。
 */
object EventService : IService {
    // 在统一装配阶段取得事件分发实现。
    private val eventManager: EventManager
        get() = SingletonFactory.getInst(EventManager::class.java)

    /*
     功能：在业务组件注册事件前完成事件入口装配。
     */
    override fun getOrder(): Int {
        return EServiceOrder.EVENT_SERVICE.ordinal
    }

    /*
     功能：注册由当前业务组件接收的强类型挂起监听。
     */
    fun <T : IEventData> register(
        eventClass: Class<T>,
        subscriber: Any,
        handler: suspend (T) -> Unit
    ) {
        eventManager.register(eventClass, subscriber, handler)
    }

    /*
     功能：在当前协程中串行等待事件监听；指定失败处理时逐个隔离业务异常，取消仍向上传播。
     */
    suspend fun sendEventData(
        event: IEventData,
        onListenerFailure: ((Class<*>, Exception) -> Unit)? = null
    ) {
        eventManager.sendEventData(event, onListenerFailure)
    }
}
