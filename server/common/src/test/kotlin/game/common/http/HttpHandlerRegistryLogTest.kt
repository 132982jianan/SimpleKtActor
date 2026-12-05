package game.common.http

import io.ktor.resources.Resource
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.resources.Resources
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.routing
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.apache.logging.log4j.Level
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.LoggerContext
import org.apache.logging.log4j.core.appender.AbstractAppender

class HttpHandlerRegistryLogTest {
    @Serializable
    @Resource("/echo/{id}")
    class EchoPath(val id: Int)

    @Serializable
    data class EchoBody(val value: Int)

    @HttpEndpoint(HttpVerb.POST)
    object EchoController : IResourceHandler<EchoPath, EchoBody, List<EchoBody>> {
        override suspend fun handlerCall(ctx: RoutingContext, path: EchoPath, req: EchoBody): List<EchoBody> {
            return listOf(EchoBody(path.id + req.value))
        }
    }

    @Serializable
    @Resource("/game-mock")
    class GameMockPath

    @Serializable
    data class GameMockResponse(val ip: String? = null, val port: Int? = null)

    @HttpEndpoint(HttpVerb.GET)
    object GameMockController : IResourceHandler<GameMockPath, Unit, GameMockResponse> {
        override suspend fun handlerCall(ctx: RoutingContext, path: GameMockPath, req: Unit): GameMockResponse {
            return GameMockResponse(ip = "127.0.0.1", port = 20100)
        }
    }

    @Serializable
    @Resource("/fail-mock")
    class FailMockPath

    @HttpEndpoint(HttpVerb.GET)
    object FailMockController : IResourceHandler<FailMockPath, Unit, GameMockResponse> {
        override suspend fun handlerCall(ctx: RoutingContext, path: FailMockPath, req: Unit): GameMockResponse {
            throw IllegalStateException("mock failure")
        }
    }

    @Test
    fun `http handler registry logs grouped route params response cost and errors`() = runBlocking(Dispatchers.IO) {
        val capturedHttpMessages = CopyOnWriteArrayList<String>()
        val loggerContext = LogManager.getContext(false) as LoggerContext
        val rootLoggerConfig = loggerContext.configuration.rootLogger
        val testAppender = object : AbstractAppender("CommonHttpLogTestAppender", null, null, true, emptyArray()) {
            override fun append(event: LogEvent) {
                if (event.loggerName == "HttpMsg") {
                    capturedHttpMessages.add(event.message.formattedMessage)
                }
            }
        }
        testAppender.start()
        rootLoggerConfig.addAppender(testAppender, Level.INFO, null)
        loggerContext.updateLoggers()

        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(Resources)
            install(ContentNegotiation) {
                json(HttpHandlerRegistry.httpJson)
            }
            routing {
                HttpHandlerRegistry.install(
                    this,
                    listOf(EchoController, GameMockController, FailMockController),
                )
            }
        }
        server.startSuspend(wait = false)
        try {
            val port = server.engine.resolvedConnectors().single().port
            val httpClient = HttpClient.newHttpClient()

            val postRequest = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/echo/3"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"value":4}"""))
                .build()
            val postResponse = httpClient.send(postRequest, HttpResponse.BodyHandlers.ofString())
            assertEquals(200, postResponse.statusCode())
            assertEquals("""[{"value":7}]""", postResponse.body())

            val optionsRequest = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/echo/3"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build()
            val preflightResponse = httpClient.send(optionsRequest, HttpResponse.BodyHandlers.discarding())
            assertEquals(204, preflightResponse.statusCode())

            val getRequest = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/game-mock?client=web"))
                .GET()
                .build()
            val getResponse = httpClient.send(getRequest, HttpResponse.BodyHandlers.ofString())
            assertEquals(200, getResponse.statusCode())
            assertEquals("""{"ip":"127.0.0.1","port":20100}""", getResponse.body())

            val failRequest = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/fail-mock"))
                .timeout(java.time.Duration.ofSeconds(3))
                .GET()
                .build()
            val failResponse = httpClient.send(failRequest, HttpResponse.BodyHandlers.ofString())
            assertEquals(500, failResponse.statusCode())

            assertEquals(3, capturedHttpMessages.size)
            assertTrue(capturedHttpMessages[0].startsWith("[HTTP] POST /echo/3 status=200 cost="))
            assertTrue(capturedHttpMessages[0].contains("ms req={\"path\":{\"id\":3},\"body\":{\"value\":4}}"))
            assertTrue(capturedHttpMessages[0].contains("""resp=[{"value":7}]"""))

            assertTrue(capturedHttpMessages[1].startsWith("[HTTP] GET /game-mock status=200 cost="))
            assertTrue(capturedHttpMessages[1].contains("ms req={\"query\":{\"client\":\"web\"}}"))
            assertTrue(capturedHttpMessages[1].contains("""resp={"ip":"127.0.0.1","port":20100}"""))

            assertTrue(capturedHttpMessages[2].startsWith("[HTTP-ERR] GET /fail-mock status=500 cost="))
            assertTrue(capturedHttpMessages[2].contains("ms req={}"))
            assertTrue(capturedHttpMessages[2].contains("err=IllegalStateException: mock failure"))
        } finally {
            server.stopSuspend(100, 500)
            rootLoggerConfig.removeAppender(testAppender.name)
            testAppender.stop()
            loggerContext.updateLoggers()
        }
    }
}
