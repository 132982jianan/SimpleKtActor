package game.routing

import game.common.http.HttpEndpoint
import game.common.http.HttpHandlerRegistry
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import game.portal.modules.game.model.GameAddressResponse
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
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.apache.logging.log4j.Level
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.LoggerContext
import org.apache.logging.log4j.core.appender.AbstractAppender

class HttpControllerTest {
    @Test
    fun `Portal returns a flat address and omits fields while unavailable`() {
        val json = Json {
            explicitNulls = false
            encodeDefaults = true
        }
        val address = GameAddressResponse(ip = "127.0.0.1", port = 20100)
        assertEquals("""{"ip":"127.0.0.1","port":20100}""", json.encodeToString(address))
        assertEquals("{}", json.encodeToString(GameAddressResponse()))
    }

    @Serializable
    @Resource("/echo/{id}")
    class Path(val id: Int)

    @Serializable
    data class Value(val value: Int)

    @HttpEndpoint(HttpVerb.POST)
    object EchoController : IResourceHandler<Path, Value, List<Value>> {
        override suspend fun handlerCall(ctx: RoutingContext, path: Path, req: Value): List<Value> {
            return listOf(Value(path.id + req.value))
        }
    }

    @Serializable
    @Resource("/portal-mock")
    class PortalMockPath

    @HttpEndpoint(HttpVerb.GET)
    object PortalMockController : IResourceHandler<PortalMockPath, Unit, GameAddressResponse> {
        override suspend fun handlerCall(ctx: RoutingContext, path: PortalMockPath, req: Unit): GameAddressResponse {
            return GameAddressResponse(ip = "127.0.0.1", port = 20100)
        }
    }

    @Serializable
    @Resource("/fail-mock")
    class FailMockPath

    @HttpEndpoint(HttpVerb.GET)
    object FailMockController : IResourceHandler<FailMockPath, Unit, GameAddressResponse> {
        override suspend fun handlerCall(ctx: RoutingContext, path: FailMockPath, req: Unit): GameAddressResponse {
            throw IllegalStateException("mock failure")
        }
    }

    @Test
    fun `registry decodes path and JSON body and serializes typed list response`() = runBlocking(Dispatchers.IO) {
        val capturedHttpMessages = CopyOnWriteArrayList<String>()
        val loggerContext = LogManager.getContext(false) as LoggerContext
        val rootLoggerConfig = loggerContext.configuration.rootLogger
        val testAppender = object : AbstractAppender("HttpLogTestAppender", null, null, true, emptyArray()) {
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
            install(ContentNegotiation) { json(HttpHandlerRegistry.httpJson) }
            routing {
                assertFailsWith<IllegalArgumentException> {
                    HttpHandlerRegistry.install(this, listOf(EchoController, EchoController))
                }
                HttpHandlerRegistry.install(
                    this,
                    listOf(EchoController, PortalMockController, FailMockController),
                )
            }
        }
        server.startSuspend(wait = false)
        try {
            val port = server.engine.resolvedConnectors().single().port
            val client = HttpClient.newHttpClient()

            val echoTarget = URI("http://127.0.0.1:$port/echo/3")
            val postRequest = HttpRequest.newBuilder(echoTarget).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"value":4}""")).build()
            val postResult = client.send(postRequest, HttpResponse.BodyHandlers.ofString())
            assertEquals(200, postResult.statusCode())
            assertEquals("""[{"value":7}]""", postResult.body())

            val optionsRequest = HttpRequest.newBuilder(echoTarget)
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build()
            val preflight = client.send(optionsRequest, HttpResponse.BodyHandlers.discarding())
            assertEquals(204, preflight.statusCode())
            assertEquals("POST, OPTIONS", preflight.headers().firstValue("Access-Control-Allow-Methods").get())

            val portalRequest = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/portal-mock?client=web"))
                .GET().build()
            val portalResult = client.send(portalRequest, HttpResponse.BodyHandlers.ofString())
            assertEquals(200, portalResult.statusCode())
            assertEquals("""{"ip":"127.0.0.1","port":20100}""", portalResult.body())

            val failRequest = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/fail-mock"))
                .GET().build()
            val failResult = client.send(failRequest, HttpResponse.BodyHandlers.ofString())
            assertEquals(500, failResult.statusCode())

            assertEquals(3, capturedHttpMessages.size)
            assertTrue(capturedHttpMessages[0].startsWith("[HTTP] POST /echo/3 status=200 cost="))
            assertTrue(capturedHttpMessages[0].contains("""req={"path":{"id":3},"body":{"value":4}}"""))
            assertTrue(capturedHttpMessages[0].contains("""resp=[{"value":7}]"""))

            assertTrue(capturedHttpMessages[1].startsWith("[HTTP] GET /portal-mock status=200 cost="))
            assertTrue(capturedHttpMessages[1].contains("""req={"query":{"client":"web"}}"""))
            assertTrue(capturedHttpMessages[1].contains("""resp={"ip":"127.0.0.1","port":20100}"""))

            assertTrue(capturedHttpMessages[2].startsWith("[HTTP-ERR] GET /fail-mock status=500 cost="))
            assertTrue(capturedHttpMessages[2].contains("""req={}"""))
            assertTrue(capturedHttpMessages[2].contains("err=IllegalStateException: mock failure"))
        } finally {
            server.stopSuspend()
            rootLoggerConfig.removeAppender(testAppender.name)
            testAppender.stop()
            loggerContext.updateLoggers()
        }
    }
}
