package game.routing

import game.common.classScan.ClassScanUtil
import game.common.modules.config.model.IConfigModule
import game.common.modules.config.registry.ModuleConfigRegistry
import game.common.nacos.NodeKind
import game.common.service.IActorHandler
import game.common.service.registry.ServiceRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DomainServiceBoundaryTest {
    @Test
    fun `all Luban config modules belong to common and are discovered by every node`() {
        val implementations = ClassScanUtil.scanClassList("game", IConfigModule::class.java)
        val commonArtifact = IConfigModule::class.java.protectionDomain.codeSource.location
        for (module in implementations) {
            assertTrue(module.packageName.startsWith("game.common.modules."), module.name)
            assertEquals(commonArtifact, module.protectionDomain.codeSource.location, module.name)
        }
        assertEquals(implementations.toSet(), ModuleConfigRegistry.scan().map { it.javaClass }.toSet())
    }

    @Test
    fun `actor handlers are grouped under the node that registers them`() {
        for (node in NodeKind.entries) {
            val nodePackage = "game.${node.name}"
            for (handler in ServiceRegistry.scan(nodePackage).filterIsInstance<IActorHandler>()) {
                assertEquals("$nodePackage.modules.actorHandler", handler.javaClass.packageName, handler.javaClass.name)
            }
        }
    }

    @Test
    fun `domain managers are dependencies only of their own service and managers`() {
        val managerPackage = Regex("""^(game\.\w+\.modules\.\w+)\.manager(?:\.|$)""")
        val violations = mutableListOf<String>()
        for (node in listOf("common", "portal", "game", "center", "room", "slg", "insight")) {
            for (component in ServiceRegistry.scan("game.$node")) {
                val owner = component.javaClass
                // Kotlin 的 get() 延迟依赖没有字段；同时检查 getter 和普通字段。
                val dependencies = owner.declaredFields.map { it.type } +
                    owner.declaredMethods.map { it.returnType }
                for (dependency in dependencies.distinct()) {
                    val domain = managerPackage.find(dependency.packageName)?.groupValues?.get(1) ?: continue
                    val sameDomainService = owner.packageName == domain && owner.simpleName.endsWith("Service")
                    val sameDomainManager = owner.packageName == "$domain.manager"
                    if (!sameDomainService && !sameDomainManager) {
                        violations.add("${owner.name} -> ${dependency.name}")
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), violations.joinToString("\n"))
    }
}
