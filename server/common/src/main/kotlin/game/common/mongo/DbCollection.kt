package game.common.mongo

import com.mongodb.MongoCommandException
import com.mongodb.MongoException
import com.mongodb.client.model.Filters
import com.mongodb.client.model.FindOneAndUpdateOptions
import com.mongodb.client.model.IndexOptions
import com.mongodb.client.model.Indexes
import com.mongodb.client.model.Projections
import com.mongodb.client.model.ReplaceOptions
import com.mongodb.client.model.ReturnDocument
import com.mongodb.client.model.UpdateOptions
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.client.coroutine.MongoCollection
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import kotlin.reflect.KProperty1
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList
import org.bson.BsonDocument
import org.bson.conversions.Bson

/**
 * SLM 风格泛型 MongoDB 集合封装，提供类型安全的协程 CRUD 与原子条件更新操作。
 */
class DbCollection<Id : Any, Data : DbDocument<Id>>(
    private val mongoCollection: MongoCollection<Data>,
) {
    suspend fun findOne(id: Id): Data? {
        return mongoCollection.find(Filters.eq("_id", id)).firstOrNull()
    }

    /** 仅在新建文档或已有文档缺少该字段时赋值。 */
    suspend fun <TV> setOnce(id: Id, field: KProperty1<Data, TV>, value: TV): Boolean {
        val filter = Filters.eq("_id", id)
        // [BUGFIX] 修复多节点并发起服时同时 upsert 同一 _id 触发 MongoDB E11000 主键冲突崩溃的 Bug，
        // 以及字段存在但值为 null（如 DbGlobal.firstOpenAt）时 Filters.exists(false) 不匹配导致初始化失败的 Bug。
        val upsertResult = try {
            mongoCollection.updateOne(filter, Updates.setOnInsert(field.name, value), UpdateOptions().upsert(true))
        } catch (mongoException: MongoException) {
            if (mongoException.code == 11000) {
                null
            } else {
                throw mongoException
            }
        }
        if (upsertResult?.upsertedId != null) {
            return true
        }
        val updateResult = mongoCollection.updateOne(
            Filters.and(filter, eqOrNull(field.name, null)),
            Updates.set(field.name, value),
        )
        return updateResult.modifiedCount > 0
    }

    /** 原子递增 Map 中指定的计数器，只读取本次写入后的计数。 */
    suspend fun <TK : Any> inc(id: Id, field: KProperty1<Data, Map<TK, Long>>, key: TK, value: Long): Long {
        val fieldName = "${field.name}.$key"
        val options = FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER)
            .projection(Projections.include(fieldName))
        // [BUGFIX] 捕获文档首次并发 upsert 时可能出现的 MongoDB E11000 冲突并重试一次，确保原子递增稳定成功。
        val updatedDocument = try {
            mongoCollection.withDocumentClass<BsonDocument>().findOneAndUpdate(
                Filters.eq("_id", id),
                Updates.inc(fieldName, value),
                options,
            )
        } catch (mongoException: MongoException) {
            if (mongoException.code == 11000) {
                mongoCollection.withDocumentClass<BsonDocument>().findOneAndUpdate(
                    Filters.eq("_id", id),
                    Updates.inc(fieldName, value),
                    options,
                )
            } else {
                throw mongoException
            }
        }
        return checkNotNull(updatedDocument).getDocument(field.name).getInt64(key.toString()).value
    }

    suspend fun findFirst(filter: Bson): Data? = mongoCollection.find(filter).firstOrNull()

    suspend fun findSorted(filter: Bson, sort: Bson, projection: Bson): List<Data> =
        mongoCollection.find(filter).sort(sort).projection(projection).toList()

    suspend fun findSortedLimit(filter: Bson, sort: Bson, limit: Int): List<Data> {
        return mongoCollection.find(filter).sort(sort).limit(limit).toList()
    }

    suspend fun findMany(filter: Bson): List<Data> {
        return mongoCollection.find(filter).toList()
    }

    suspend fun <TV> updateFieldByIds(ids: Collection<Id>, field: KProperty1<Data, TV>, value: TV): Long {
        if (ids.isEmpty()) {
            return 0L
        }
        val updateResult = mongoCollection.updateMany(
            Filters.`in`("_id", ids),
            Updates.set(field.name, value),
        )
        return updateResult.modifiedCount
    }

    suspend fun deleteMany(filter: Bson): Long = mongoCollection.deleteMany(filter).deletedCount

    suspend fun createIndex(indexKeys: Bson) {
        mongoCollection.createIndex(indexKeys)
    }

    suspend fun createIndex(indexKeys: Bson, options: IndexOptions) {
        mongoCollection.createIndex(indexKeys, options)
    }

    suspend fun findAll(): List<Data> {
        return mongoCollection.find().toList()
    }

    suspend fun findManyByIds(ids: Collection<Id>): List<Data> {
        if (ids.isEmpty()) {
            return emptyList()
        }
        return mongoCollection.find(Filters.`in`("_id", ids)).toList()
    }

    suspend fun search(field: KProperty1<Data, *>, value: Any): List<Data> {
        return mongoCollection.find(Filters.eq(field.name, value)).toList()
    }

    suspend fun searchRegex(field: KProperty1<Data, String>, pattern: String, limit: Int = 20): List<Data> {
        return mongoCollection.find(Filters.regex(field.name, pattern, "i")).limit(limit).toList()
    }

    /**
     * 插入新文档，主键冲突（errorCode = 11000）时返回 false 而非抛异常。
     */
    suspend fun insert(data: Data): Boolean {
        return try {
            mongoCollection.insertOne(data)
            true
        } catch (mongoException: MongoException) {
            if (mongoException.code == 11000) {
                false
            } else {
                throw mongoException
            }
        }
    }

    /**
     * 全量替换（upsert = true）。
     */
    suspend fun replace(data: Data): Boolean {
        val replaceResult = mongoCollection.replaceOne(
            Filters.eq("_id", data._id),
            data,
            ReplaceOptions().upsert(true),
        )
        return replaceResult.wasAcknowledged()
    }

    /**
     * 带条件乐观锁的全量替换（upsert = false）。
     */
    suspend fun replaceOne(
        field1: KProperty1<Data, *>,
        comp1: Any?,
        field2: KProperty1<Data, *>,
        comp2: Any?,
        data: Data,
    ): Boolean {
        val filter = Filters.and(
            Filters.eq("_id", data._id),
            eqOrNull(field1.name, comp1),
            eqOrNull(field2.name, comp2),
        )
        val replaceResult = mongoCollection.replaceOne(filter, data, ReplaceOptions().upsert(false))
        return replaceResult.matchedCount > 0L
    }

    suspend fun delete(id: Id): Boolean {
        val deleteResult = mongoCollection.deleteOne(Filters.eq("_id", id))
        return deleteResult.deletedCount > 0L
    }

    /**
     * 严格对齐 SLM AccountLogin 原子占位查询：
     * 条件：_id == id AND (field1 == comp1 OR field1 为 null/不存在)
     * 动作：设置 field1 = set1, field2 = set2，返回更新后的文档。
     */
    suspend fun findOneNullAndUpdate(
        id: Id,
        field1: KProperty1<Data, *>,
        comp1: Any,
        set1: Any,
        field2: KProperty1<Data, *>,
        set2: Any,
    ): Data? {
        val filter = Filters.and(
            Filters.eq("_id", id),
            Filters.or(
                Filters.eq(field1.name, comp1),
                Filters.eq(field1.name, null),
                Filters.exists(field1.name, false),
            ),
        )
        val update = Updates.combine(
            Updates.set(field1.name, set1),
            Updates.set(field2.name, set2),
        )
        return mongoCollection.findOneAndUpdate(
            filter,
            update,
            FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER).upsert(false),
        )
    }

    /**
     * 条件原子更新（值为 null 时使用 $unset），用于清理过期占位等场景。
     */
    suspend fun findOneAndUpdate(
        id: Id,
        field1: KProperty1<Data, *>,
        comp1: Any?,
        set1: Any?,
        field2: KProperty1<Data, *>,
        comp2: Any?,
        set2: Any?,
    ): Data? {
        val filter = Filters.and(
            Filters.eq("_id", id),
            eqOrNull(field1.name, comp1),
            eqOrNull(field2.name, comp2),
        )
        val updates = mutableListOf<Bson>()
        if (set1 == null) {
            updates.add(Updates.unset(field1.name))
        } else {
            updates.add(Updates.set(field1.name, set1))
        }
        if (set2 == null) {
            updates.add(Updates.unset(field2.name))
        } else {
            updates.add(Updates.set(field2.name, set2))
        }
        return mongoCollection.findOneAndUpdate(
            filter,
            Updates.combine(updates),
            FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER).upsert(false),
        )
    }

    suspend fun createIndex(field: KProperty1<Data, *>) {
        mongoCollection.createIndex(Indexes.ascending(field.name))
    }

    suspend fun createUniqueIndex(field: KProperty1<Data, *>) {
        mongoCollection.createIndex(Indexes.ascending(field.name), IndexOptions().unique(true))
    }

    private fun eqOrNull(fieldName: String, value: Any?): Bson {
        if (value == null) {
            return Filters.or(
                Filters.eq(fieldName, null),
                Filters.exists(fieldName, false),
            )
        }
        return Filters.eq(fieldName, value)
    }

    companion object {
        suspend inline fun <Id : Any, reified Data : DbDocument<Id>> create(
            database: MongoDatabase,
            collectionName: String = Data::class.simpleName!!.removePrefix("Db"),
        ): DbCollection<Id, Data> {
            try {
                database.createCollection(collectionName)
            } catch (mongoCommandException: MongoCommandException) {
                // MongoDB 5.0 在重复启动或其他节点抢先创建集合时返回 NamespaceExists。
                if (mongoCommandException.errorCode != 48) {
                    throw mongoCommandException
                }
            }
            return DbCollection(database.getCollection<Data>(collectionName))
        }
    }
}
