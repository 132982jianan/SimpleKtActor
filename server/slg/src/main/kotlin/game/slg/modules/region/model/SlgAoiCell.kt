package game.slg.modules.region.model

/**
 * 20×20 空间 AOI 桶（每个 100×100 Region 内部包含 5×5=25 个桶），
 * 同时维护静态实体、活跃部队、在线观察者与途径本桶的长距离行军线（双维度 AOI）。
 */
class SlgAoiCell(
    val cellX: Int,
    val cellY: Int,
) {
    val objectIds: MutableSet<Long> = linkedSetOf()
    val troopIds: MutableSet<Long> = linkedSetOf()
    val passingLineIds: MutableSet<Long> = linkedSetOf()
    val watcherPlayerIds: MutableSet<Long> = linkedSetOf()
}
