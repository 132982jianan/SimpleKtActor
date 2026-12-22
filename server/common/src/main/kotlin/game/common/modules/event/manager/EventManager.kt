package game.common.modules.event.manager

import game.common.modules.event.model.IEventData
import game.common.modules.event.model.EventListener
import game.common.service.IService
import game.common.service.EServiceOrder
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/*
 功能：按注册顺序在发布者协程中串行执行事件，保留挂起、异常和取消传播。
 */
object EventManager : IService {
    // 事件注册与分发日志。
    private val logger = KotlinLogging.logger {}

    // 事件类型对应的不可变监听快照，注册时整体替换，业务回调在锁外执行。
    private val eventClass2ListenerListMap = mutableMapOf<Class<out IEventData>, List<EventListener>>()

    /*
     功能：使事件运行时先于业务组件进入生命周期，最后释放订阅引用。
     */
    override fun getOrder(): Int {
        return EServiceOrder.EVENT_SERVICE.ordinal
    }

    /*
     功能：在全部订阅完成后输出监听数量摘要。
     */
    override suspend fun onAfterInit() {
        val listenerCount = synchronized(eventClass2ListenerListMap) {
            eventClass2ListenerListMap.values.sumOf { it.size }
        }
        logger.info { "事件注册完成：监听数量=$listenerCount" }
    }

    /*
     功能：业务组件停止后清理订阅，释放监听持有的对象引用。
     */
    override suspend fun onShutdown() {
        synchronized(eventClass2ListenerListMap) {
            eventClass2ListenerListMap.clear()
        }
    }

    /*
     功能：登记强类型监听，拒绝同一订阅者类型重复订阅同一事件。
     */
    fun <T : IEventData> register(
        eventClass: Class<T>,
        subscriber: Any,
        handler: suspend (T) -> Unit
    ) {
        synchronized(eventClass2ListenerListMap) {
            val listeners = eventClass2ListenerListMap[eventClass].orEmpty()
            check(listeners.none { it.subscriberClass == subscriber.javaClass }) {
                "事件重复注册：事件=${eventClass.name}，订阅者=${subscriber.javaClass.name}"
            }
            val listener = EventListener(subscriber.javaClass) { event ->
                handler(eventClass.cast(event))
            }
            eventClass2ListenerListMap[eventClass] = listeners + listener
        }
    }

    /*
     功能：串行等待全部监听；默认传播失败，指定失败处理时继续后续监听，取消始终向上传播。
     */
    suspend fun sendEventData(
        event: IEventData,
        onListenerFailure: ((Class<*>, Exception) -> Unit)? = null
    ) {
        // 1. 加锁读取当前事件类型对应的不可变监听快照
        val listeners = synchronized(eventClass2ListenerListMap) {
            eventClass2ListenerListMap[event.javaClass].orEmpty()
        }
        // 2. 按注册顺序在发布者协程内串行执行各监听，检查协程取消状态
        for (listener in listeners) {
            currentCoroutineContext().ensureActive()
            try {
                listener.handler(event)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                // 3. 记录监听异常，未提供失败回调时向上抛出，否则通知回调并继续后续监听
                logger.error(failure) {
                    "事件监听失败：事件=${event.javaClass.name}，订阅者=${listener.subscriberClass.name}"
                }
                if (onListenerFailure == null) {
                    throw failure
                }
                onListenerFailure(listener.subscriberClass, failure)
            }
        }
    }
}
