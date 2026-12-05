package game.common.modules.config.annotation

/** 有依赖的配置模块可指定加载顺序，数值较小的模块先执行。 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class ConfigModule(val order: Int)
