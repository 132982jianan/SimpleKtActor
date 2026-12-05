package game.routing

import kotlinx.serialization.json.Json
import game.portal.modules.game.model.GameAddressResponse
import game.common.http.HttpEndpoint
import game.common.http.HttpHandlerRegistry
import game.common.http.HttpVerb
import game.common.http.IResourceHandler
import io.ktor.resources.Resource
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.resources.Resources
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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

    @Test
    fun `registry decodes path and JSON body and serializes typed list response`() = runBlocking {
        val server = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
            install(Resources)
            install(ContentNegotiation) { json() }
            routing {
                assertFailsWith<IllegalArgumentException> {
                    HttpHandlerRegistry.install(this, listOf(EchoController, EchoController))
                }
                HttpHandlerRegistry.install(this, listOf(EchoController))
            }
        }
        server.startSuspend(wait = false)
        try {
            val port = server.engine.resolvedConnectors().single().port
            val target = URI("http://127.0.0.1:$port/echo/3")
            val client = HttpClient.newHttpClient()
            val post = HttpRequest.newBuilder(target).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"value":4}""")).build()
            val result = client.send(post, HttpResponse.BodyHandlers.ofString())
            assertEquals(200, result.statusCode())
            assertEquals("""[{"value":7}]""", result.body())
            val options = HttpRequest.newBuilder(target).method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build()
            val preflight = client.send(options, HttpResponse.BodyHandlers.discarding())
            assertEquals(204, preflight.statusCode())
            assertEquals("POST, OPTIONS", preflight.headers().firstValue("Access-Control-Allow-Methods").get())
        } finally {
            server.stopSuspend()
        }
    }
}
