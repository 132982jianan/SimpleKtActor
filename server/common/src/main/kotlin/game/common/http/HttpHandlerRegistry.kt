package game.common.http

import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.resources.Resources
import io.ktor.server.resources.handle
import io.ktor.server.resources.resource
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.method
import io.ktor.server.routing.options
import io.ktor.util.reflect.TypeInfo
import kotlin.reflect.KType
import kotlin.reflect.full.allSupertypes
import kotlin.reflect.jvm.jvmErasure
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer

object HttpHandlerRegistry {
    private data class Binding(
        val method: HttpVerb,
        val path: String,
        val resource: KSerializer<Any>,
        val request: KType,
        val response: KType,
        val controller: IResourceHandler<Any, Any, Any>,
    )

    @Suppress("UNCHECKED_CAST")
    fun install(root: Route, controllers: List<IResourceHandler<*, *, *>>) {
        val resources = root.plugin(Resources).resourcesFormat
        val bindings = controllers.map { controller ->
            val endpoint = requireNotNull(controller.javaClass.getAnnotation(HttpEndpoint::class.java)) {
                "Controller 缺少 @HttpEndpoint：${controller.javaClass.name}"
            }
            val contract = controller::class.allSupertypes.single { it.classifier == IResourceHandler::class }
            val (path, req, rep) = contract.arguments.map { requireNotNull(it.type) }
            val resource = serializer(path) as KSerializer<Any>
            require(endpoint.method != HttpVerb.GET || req.classifier == Unit::class) {
                "GET Controller 不能声明请求体：${controller.javaClass.name}"
            }
            Binding(endpoint.method, resources.encodeToPathPattern(resource), resource, req, rep,
                controller as IResourceHandler<Any, Any, Any>)
        }
        val unique = mutableSetOf<Pair<HttpVerb, String>>()
        for (binding in bindings) {
            require(unique.add(binding.method to binding.path)) {
                "HTTP 路由重复：${binding.method} ${binding.path}"
            }
        }

        for ((path, routes) in bindings.groupBy { it.path }) {
            val methods = (routes.map { it.method.name } + "OPTIONS").joinToString(", ")
            root.options(path) {
                addCorsHeaders(call, methods)
                call.respond(HttpStatusCode.NoContent)
            }
            for (binding in routes) {
                root.resource(binding.resource) {
                    method(HttpMethod.parse(binding.method.name)) {
                        handle(binding.resource) { resource ->
                            addCorsHeaders(call, methods)
                            call.response.header(HttpHeaders.CacheControl, "no-store")
                            val req = if (binding.request.classifier == Unit::class) {
                                Unit
                            } else {
                                call.receive<Any>(TypeInfo(binding.request.jvmErasure, binding.request))
                            }
                            val controllerOrigin = CallOrigin.formatComponent(binding.controller.javaClass.simpleName)
                            val result = withContext(CallOriginContext(controllerOrigin)) {
                                binding.controller.handlerCall(this@handle, resource, req)
                            }
                            call.respond(result, TypeInfo(binding.response.jvmErasure, binding.response))
                        }
                    }
                }
            }
        }
    }

    private fun addCorsHeaders(call: ApplicationCall, methods: String) {
        call.response.header(HttpHeaders.AccessControlAllowOrigin, "*")
        call.response.header(HttpHeaders.AccessControlAllowMethods, methods)
        call.response.header(HttpHeaders.AccessControlAllowHeaders, "Content-Type, Authorization")
    }
}
