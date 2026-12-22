package game.common.mongo

import game.common.mongo.codec.InstantCodec
import org.bson.codecs.configuration.CodecRegistries
import com.mongodb.ConnectionString
import com.mongodb.MongoClientSettings
import com.mongodb.kotlin.client.coroutine.MongoClient
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import game.common.config.ConfigLoader
import game.common.config.MongoConfig
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.TimeUnit

private val logger = KotlinLogging.logger {}

/**
 * MongoDB 5.0 协程客户端管理（mongodb-driver-kotlin-coroutine + bson-kotlinx 5.5.1）。
 */
object Mongo {
    private var mongoClient: MongoClient? = null
    private var mongoDatabase: MongoDatabase? = null

    fun init(mongoConfig: MongoConfig = ConfigLoader.load<MongoConfig>("mongo").withEnvOverrides()) {
        val clientSettings = MongoClientSettings.builder()
            .codecRegistry(
                CodecRegistries.fromRegistries(
                    CodecRegistries.fromCodecs(InstantCodec()),
                    MongoClientSettings.getDefaultCodecRegistry(),
                ),
            )
            .applyConnectionString(ConnectionString(mongoConfig.uri))
            .applyToConnectionPoolSettings { connectionPoolBuilder ->
                connectionPoolBuilder.maxSize(100)
                connectionPoolBuilder.minSize(5)
                connectionPoolBuilder.maxConnecting(10)
                connectionPoolBuilder.maxWaitTime(5, TimeUnit.SECONDS)
                connectionPoolBuilder.maxConnectionIdleTime(30, TimeUnit.SECONDS)
                connectionPoolBuilder.maxConnectionLifeTime(1800, TimeUnit.SECONDS)
            }
            .applyToSocketSettings { socketSettingsBuilder ->
                socketSettingsBuilder.connectTimeout(10, TimeUnit.SECONDS)
                socketSettingsBuilder.readTimeout(30, TimeUnit.SECONDS)
            }
            .build()

        val createdMongoClient = MongoClient.create(clientSettings)
        mongoClient = createdMongoClient
        mongoDatabase = createdMongoClient.getDatabase(mongoConfig.database)
        logger.info { "MongoDB 初始化完成: uri=${mongoConfig.uri}, database=${mongoConfig.database}" }
    }

    fun getDatabase(): MongoDatabase {
        return mongoDatabase ?: throw IllegalStateException("Mongo 未初始化")
    }

    fun close() {
        try {
            mongoClient?.close()
            logger.info { "MongoDB 连接已关闭" }
        } catch (exception: Exception) {
            logger.warn(exception) { "关闭 MongoDB 连接异常" }
        }
    }
}
