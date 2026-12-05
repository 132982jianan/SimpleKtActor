package game.common.mongo

/**
 * 独立 MongoDB 文档的主键契约。
 */
interface DbDocument<Id : Any> {
    val _id: Id
}
