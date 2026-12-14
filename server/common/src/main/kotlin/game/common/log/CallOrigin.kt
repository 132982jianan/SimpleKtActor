package game.common.log

import game.common.actor.Actor
import game.common.actor.ActorIdBase
import game.common.context.NodeContext

/*
 功能：维护并推断当前调用来源（如 game1.PlayerActor(10001)、center1.CenterStart.start），供 RPC 与 Actor 流向日志使用。
 */
object CallOrigin {
    private val threadOriginSnapshot: ThreadLocal<CallOriginSnapshot?> = ThreadLocal()
    private val stackWalker: StackWalker = StackWalker.getInstance()

    fun currentSnapshot(): CallOriginSnapshot? {
        return threadOriginSnapshot.get()
    }

    fun setThreadSnapshot(snapshot: CallOriginSnapshot?) {
        if (snapshot == null) {
            threadOriginSnapshot.remove()
        } else {
            threadOriginSnapshot.set(snapshot)
        }
    }

    fun currentNodeName(): String {
        return if (NodeContext.isIdentityInitialized()) {
            NodeContext.processName
        } else {
            "-"
        }
    }

    fun currentOrInfer(): String {
        val existingOrigin = threadOriginSnapshot.get()?.origin
        if (!existingOrigin.isNullOrBlank()) {
            return existingOrigin
        }
        return inferFromStack()
    }

    fun currentRpcServicePrefix(): String? {
        return threadOriginSnapshot.get()?.rpcServicePrefix
    }

    // [BUGFIX] 去掉 inline 修饰符，禁止调用方意外传入挂起 lambda 导致挂起跨线程恢复时污染其他线程的 ThreadLocal。
    fun <R> withComponentOrigin(componentMethod: String, block: () -> R): R {
        val previousSnapshot = currentSnapshot()
        setThreadSnapshot(CallOriginSnapshot(formatComponent(componentMethod)))
        return try {
            block()
        } finally {
            setThreadSnapshot(previousSnapshot)
        }
    }

    fun formatComponent(componentName: String): String {
        val nodeName = currentNodeName()
        if (nodeName == "-") {
            return componentName
        }
        return "$nodeName.$componentName"
    }

    fun formatActor(actorId: ActorIdBase): String {
        val actorLabel = formatActorLabel(actorId.toString())
        val nodeName = currentNodeName()
        if (nodeName == "-") {
            return actorLabel
        }
        return "$nodeName.$actorLabel"
    }

    fun formatActorLabel(rawActorIdText: String): String {
        val openParenIndex = rawActorIdText.indexOf('(')
        if (openParenIndex < 0) {
            return rawActorIdText.removeSuffix("Id")
        }
        val typePrefix = rawActorIdText.substring(0, openParenIndex).removeSuffix("Id")
        val closeParenIndex = rawActorIdText.lastIndexOf(')')
        if (closeParenIndex <= openParenIndex) {
            return typePrefix
        }
        val innerArgs = rawActorIdText.substring(openParenIndex + 1, closeParenIndex)
        if (!innerArgs.contains(',')) {
            val equalIndex = innerArgs.indexOf('=')
            if (equalIndex >= 0) {
                val singleValue = innerArgs.substring(equalIndex + 1)
                return "$typePrefix($singleValue)"
            }
        }
        return "$typePrefix($innerArgs)"
    }

    private fun inferFromStack(): String {
        val inferredFrame = stackWalker.walk { stream ->
            stream.filter { frame -> isBusinessFrame(frame.className) }
                .findFirst()
                .map { frame -> formatStackFrame(frame.className, frame.methodName) }
                .orElse(null)
        }
        if (inferredFrame == null) {
            return currentNodeName()
        }
        return formatComponent(inferredFrame)
    }

    private fun isBusinessFrame(className: String): Boolean {
        if (!className.startsWith("game.")) {
            return false
        }
        if (className.startsWith("game.common.log.") ||
            className.startsWith("game.common.actor.") ||
            className.startsWith("game.common.rpc.") ||
            className.startsWith("game.common.service.")
        ) {
            return false
        }
        return true
    }

    private fun formatStackFrame(className: String, methodName: String): String {
        val simpleName = className.substringAfterLast('.').substringBefore('$')
        if (methodName == "invokeSuspend" || methodName == "invoke" || methodName.contains('$')) {
            return simpleName
        }
        return "$simpleName.$methodName"
    }
}
