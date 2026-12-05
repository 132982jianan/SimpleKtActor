package game.common.modules.event.model

import game.common.modules.event.model.IEventData

/*
 功能：保存订阅者类型和在发布者协程中执行的挂起监听。
 */
data class EventListener(
    // 订阅者的实际类型，用于重复订阅校验及异常定位。
    val subscriberClass: Class<*>,
    // 在发布者当前协程中逐个等待的业务回调。
    val handler: suspend (IEventData) -> Unit
)
