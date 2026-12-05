package game.common.log

/*
 功能：当前执行上下文中的调用来源快照，用于自动拼接“来源节点.发送方 -> 目标节点.接收方”日志流向。
 */
data class CallOriginSnapshot(
    val origin: String,
    val rpcServicePrefix: String? = null,
)
