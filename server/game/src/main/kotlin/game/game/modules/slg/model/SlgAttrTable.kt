package game.game.modules.slg.model

/**
 * 玩家内存三维分来源属性聚合表：attrType -> source -> sourceKey -> attrValue。
 * 按 (source, sourceKey) 精准替换旧条目，杜绝重复叠加与卸载残留。
 */
class SlgAttrTable {
    // attrType -> (source -> (sourceKey -> value))
    private val attrType2SourceBucketMap = LinkedHashMap<Int, LinkedHashMap<EnumSlgAttrSource, LinkedHashMap<String, Long>>>()

    fun clearSource(source: EnumSlgAttrSource) {
        for (sourceMap in attrType2SourceBucketMap.values) {
            sourceMap.remove(source)
        }
    }

    fun setEntry(attrType: Int, source: EnumSlgAttrSource, sourceKey: String, value: Long) {
        val sourceMap = attrType2SourceBucketMap.computeIfAbsent(attrType) { LinkedHashMap() }
        val keyMap = sourceMap.computeIfAbsent(source) { LinkedHashMap() }
        if (value == 0L) {
            keyMap.remove(sourceKey)
        } else {
            keyMap[sourceKey] = value
        }
    }

    fun removeEntry(attrType: Int, source: EnumSlgAttrSource, sourceKey: String) {
        attrType2SourceBucketMap[attrType]?.get(source)?.remove(sourceKey)
    }

    fun getTotal(attrType: Int): Long {
        val sourceMap = attrType2SourceBucketMap[attrType] ?: return 0L
        var sum = 0L
        for (keyMap in sourceMap.values) {
            for (v in keyMap.values) {
                sum += v
            }
        }
        return sum
    }

    fun getBySource(attrType: Int, source: EnumSlgAttrSource): Long {
        val keyMap = attrType2SourceBucketMap[attrType]?.get(source) ?: return 0L
        var sum = 0L
        for (v in keyMap.values) {
            sum += v
        }
        return sum
    }

    fun allAttrTypes(): Set<Int> {
        return attrType2SourceBucketMap.keys.toSet()
    }
}
