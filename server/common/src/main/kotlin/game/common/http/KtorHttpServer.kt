package game.common.http

import io.ktor.server.resources.Resources
import game.common.service.SingletonFactory
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

/** Portal 和 Insight 共用的 HTTP 监听器，只安装本节点已装配的 Controller。 */
class KtorHttpServer(port: Int) {
    private val embeddedHttpServer = embeddedServer(Netty, port = port) {
        install(Resources)
        install(ContentNegotiation) {
            json(Json {
                encodeDefaults = true
                ignoreUnknownKeys = true
                explicitNulls = false
            })
        }
        routing {
            HttpHandlerRegistry.install(this, SingletonFactory.getInstances(IResourceHandler::class.java))
        }
    }

    suspend fun start() {
        embeddedHttpServer.startSuspend(wait = false)
    }

    suspend fun stop() {
        embeddedHttpServer.stopSuspend(1000L, 3000L)
    }
}
