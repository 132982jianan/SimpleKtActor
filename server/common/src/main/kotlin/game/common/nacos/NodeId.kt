package game.common.nacos

import kotlinx.serialization.Serializable

/**
 * 进程级节点 ID（同类型节点从 1 开始自增，对应端口号自增规则）。
 */
@Serializable
data class NodeId(val id: Int) : Comparable<NodeId> {
    init {
        require(id >= 1) { "NodeId 必须 >= 1，当前值: $id" }
    }

    override fun compareTo(other: NodeId): Int {
        return id.compareTo(other.id)
    }

    override fun toString(): String {
        return id.toString()
    }

    companion object {
        fun parse(raw: String): NodeId {
            val parsed = raw.trim().toIntOrNull()
                ?: throw IllegalArgumentException("非法 NodeId: $raw")
            return NodeId(parsed)
        }
    }
}
