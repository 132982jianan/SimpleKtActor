package game.common.nacos

import kotlinx.serialization.Serializable

/**
 * 服务端节点类型枚举（六类节点：五类业务节点和 Insight 运维节点）。
 */
@Serializable
enum class NodeKind {
    portal,
    game,
    center,
    room,
    slg,
    insight;

    companion object {
        fun fromString(value: String): NodeKind {
            return entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
                ?: throw IllegalArgumentException("未知节点类型: $value，可选值: ${entries.joinToString()}")
        }
    }
}
