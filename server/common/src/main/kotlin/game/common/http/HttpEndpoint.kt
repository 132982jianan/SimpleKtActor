package game.common.http

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class HttpEndpoint(val method: HttpVerb)
