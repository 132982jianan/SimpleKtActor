package game.common.http

import game.common.log.CallOrigin
import game.common.log.CallOriginContext
import game.common.log.MsgLog
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.request.path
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.serializer

object HttpHandlerRegistry {
    val httpJson: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private data class Binding(
        val method: HttpVerb,
        val path: String,
        val resource: KSerializer<Any>,
        val request: KType,
        val response: KType,
        val requestSerializer: KSerializer<Any?>?,
        val responseSerializer: KSerializer<Any?>?,
        val controller: IResourceHandler<Any, Any, Any>,
    )

    @Suppress("UNCHECKED_CAST")
    fun install(root: Route, controllers: List<IResourceHandler<*, *, *>>) {
        val resources = root.plugin(Resources).resourcesFormat
        val bindings = controllers.map { controller ->
            val httpEndpoint = requireNotNull(controller.javaClass.getAnnotation(HttpEndpoint::class.java)) {
                "Controller 缺少 @HttpEndpoint：${controller.javaClass.name}"
            }
            val handlerContract = controller::class.allSupertypes.single { it.classifier == IResourceHandler::class }
            val (pathType, requestType, responseType) = handlerContract.arguments.map { requireNotNull(it.type) }
            val resourceSerializer = serializer(pathType) as KSerializer<Any>
            require(httpEndpoint.method != HttpVerb.GET || requestType.classifier == Unit::class) {
                "GET Controller 不能声明请求体：${controller.javaClass.name}"
            }
            val requestSerializer = if (requestType.classifier == Unit::class) {
                null
            } else {
                runCatching { serializer(requestType) }.getOrNull()
            }
            val responseSerializer = if (responseType.classifier == Unit::class) {
                null
            } else {
                runCatching { serializer(responseType) }.getOrNull()
            }
            Binding(
                method = httpEndpoint.method,
                path = resources.encodeToPathPattern(resourceSerializer),
                resource = resourceSerializer,
                request = requestType,
                response = responseType,
                requestSerializer = requestSerializer,
                responseSerializer = responseSerializer,
                controller = controller as IResourceHandler<Any, Any, Any>,
            )
        }
        val uniqueRouteSet = mutableSetOf<Pair<HttpVerb, String>>()
        for (binding in bindings) {
            require(uniqueRouteSet.add(binding.method to binding.path)) {
                "HTTP 路由重复：${binding.method} ${binding.path}"
            }
        }

        for ((path, routeBindings) in bindings.groupBy { it.path }) {
            val allowedMethods = (routeBindings.map { it.method.name } + "OPTIONS").joinToString(", ")
            root.options(path) {
                addCorsHeaders(call, allowedMethods)
                call.respond(HttpStatusCode.NoContent)
            }
            for (binding in routeBindings) {
                root.resource(binding.resource) {
                    method(HttpMethod.parse(binding.method.name)) {
                        handle(binding.resource) { resource ->
                            addCorsHeaders(call, allowedMethods)
                            call.response.header(HttpHeaders.CacheControl, "no-store")
                            val startNanos = System.nanoTime()
                            val requestPath = call.request.path()
                            var requestBody: Any = Unit
                            try {
                                requestBody = if (binding.request.classifier == Unit::class) {
                                    Unit
                                } else {
                                    call.receive<Any>(TypeInfo(binding.request.jvmErasure, binding.request))
                                }
                                val controllerOrigin = CallOrigin.formatComponent(binding.controller.javaClass.simpleName)
                                val responseBody = withContext(CallOriginContext(controllerOrigin)) {
                                    binding.controller.handlerCall(this@handle, resource, requestBody)
                                }
                                // [BUGFIX] 修复原先在 call.respond() 之前就打印成功 [HTTP] 日志的 Bug：
                                // 若响应序列化或写回失败，旧代码会同时输出虚假的 200 成功日志与 [HTTP-ERR] 错误日志。
                                call.respond(responseBody, TypeInfo(binding.response.jvmErasure, binding.response))
                                val costMillis = (System.nanoTime() - startNanos) / 1_000_000L
                                val statusCode = call.response.status()?.value ?: HttpStatusCode.OK.value
                                if (MsgLog.isHttpInfoEnabled()) {
                                    MsgLog.logHttp(
                                        httpMethod = binding.method.name,
                                        requestPath = requestPath,
                                        statusCode = statusCode,
                                        costMillis = costMillis,
                                        requestParams = formatRequestParams(call, binding, resource, requestBody),
                                        responseBody = formatResponseBody(binding, responseBody),
                                    )
                                }
                            } catch (cancellationException: CancellationException) {
                                throw cancellationException
                            } catch (exception: Throwable) {
                                val costMillis = (System.nanoTime() - startNanos) / 1_000_000L
                                val errorStatusCode = resolveErrorStatusCode(call, exception)
                                MsgLog.logHttpError(
                                    httpMethod = binding.method.name,
                                    requestPath = requestPath,
                                    statusCode = errorStatusCode,
                                    costMillis = costMillis,
                                    requestParams = formatRequestParams(call, binding, resource, requestBody),
                                    exception = exception,
                                )
                                throw exception
                            }
                        }
                    }
                }
            }
        }
    }

    private fun formatRequestParams(
        applicationCall: ApplicationCall,
        binding: Binding,
        resource: Any,
        requestBody: Any,
    ): String {
        val queryJsonObject = buildQueryJsonObject(applicationCall)
        val pathJsonObject = buildPathJsonObject(binding, resource, queryJsonObject.keys)
        val bodyJsonElement = buildRequestBodyElement(binding, requestBody)
        val sectionName2ElementMap = linkedMapOf<String, JsonElement>()
        if (pathJsonObject.isNotEmpty()) {
            sectionName2ElementMap["path"] = pathJsonObject
        }
        if (queryJsonObject.isNotEmpty()) {
            sectionName2ElementMap["query"] = queryJsonObject
        }
        if (bodyJsonElement != null) {
            sectionName2ElementMap["body"] = bodyJsonElement
        }
        return httpJson.encodeToString(JsonObject.serializer(), JsonObject(sectionName2ElementMap))
    }

    private fun buildQueryJsonObject(applicationCall: ApplicationCall): JsonObject {
        val queryEntries = applicationCall.request.queryParameters.entries()
        if (queryEntries.isEmpty()) {
            return JsonObject(emptyMap())
        }
        val queryParamName2ElementMap = linkedMapOf<String, JsonElement>()
        for ((paramName, paramValues) in queryEntries) {
            queryParamName2ElementMap[paramName] = if (paramValues.size <= 1) {
                JsonPrimitive(paramValues.firstOrNull().orEmpty())
            } else {
                JsonArray(paramValues.map { JsonPrimitive(it) })
            }
        }
        return JsonObject(queryParamName2ElementMap)
    }

    private fun buildPathJsonObject(
        binding: Binding,
        resource: Any,
        queryParamNames: Set<String>,
    ): JsonObject {
        val encodedResource = runCatching {
            httpJson.encodeToJsonElement(binding.resource, resource)
        }.getOrNull()
        if (encodedResource !is JsonObject || encodedResource.isEmpty()) {
            return JsonObject(emptyMap())
        }
        val pathParamName2ElementMap = linkedMapOf<String, JsonElement>()
        for ((paramName, paramElement) in encodedResource) {
            if (paramName !in queryParamNames) {
                pathParamName2ElementMap[paramName] = paramElement
            }
        }
        return JsonObject(pathParamName2ElementMap)
    }

    private fun buildRequestBodyElement(binding: Binding, requestBody: Any): JsonElement? {
        if (requestBody === Unit) {
            return null
        }
        val requestSerializer = binding.requestSerializer
        if (requestSerializer != null) {
            val encodedBody = runCatching {
                httpJson.encodeToJsonElement(requestSerializer, requestBody)
            }.getOrNull()
            if (encodedBody != null) {
                return encodedBody
            }
        }
        return JsonPrimitive(requestBody.toString())
    }

    private fun formatResponseBody(binding: Binding, responseBody: Any): String {
        if (responseBody === Unit) {
            return "{}"
        }
        val responseSerializer = binding.responseSerializer
        if (responseSerializer != null) {
            val encodedResponse = runCatching {
                httpJson.encodeToString(responseSerializer, responseBody)
            }.getOrNull()
            if (encodedResponse != null) {
                return encodedResponse
            }
        }
        return responseBody.toString()
    }

    private fun resolveErrorStatusCode(applicationCall: ApplicationCall, exception: Throwable): Int {
        val existingStatus = applicationCall.response.status()
        if (existingStatus != null) {
            return existingStatus.value
        }
        return when (exception) {
            is BadRequestException,
            is ContentTransformationException,
            -> {
                HttpStatusCode.BadRequest.value
            }
            is NotFoundException -> {
                HttpStatusCode.NotFound.value
            }
            // [BUGFIX] 补充 415 状态码映射，修复缺少/错误 Content-Type 时错误日志被记为 500 的问题。
            is UnsupportedMediaTypeException -> {
                HttpStatusCode.UnsupportedMediaType.value
            }
            else -> {
                HttpStatusCode.InternalServerError.value
            }
        }
    }

    private fun addCorsHeaders(applicationCall: ApplicationCall, allowedMethods: String) {
        applicationCall.response.header(HttpHeaders.AccessControlAllowOrigin, "*")
        applicationCall.response.header(HttpHeaders.AccessControlAllowMethods, allowedMethods)
        applicationCall.response.header(HttpHeaders.AccessControlAllowHeaders, "Content-Type, Authorization")
    }
}
