package game.common.log

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement

/*
 功能：在协程挂起恢复与线程切换时自动同步 CallOrigin ThreadLocal 的上下文元素。
 */
class CallOriginContext(
    val origin: String,
    val rpcServicePrefix: String? = null,
) : ThreadContextElement<CallOriginSnapshot?>, AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CallOriginContext>

    override fun updateThreadContext(context: CoroutineContext): CallOriginSnapshot? {
        val previousSnapshot = CallOrigin.currentSnapshot()
        CallOrigin.setThreadSnapshot(CallOriginSnapshot(origin, rpcServicePrefix))
        return previousSnapshot
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: CallOriginSnapshot?) {
        CallOrigin.setThreadSnapshot(oldState)
    }
}
