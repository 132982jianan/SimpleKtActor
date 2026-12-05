package game.game.modules.activity.manager

import game.common.db.DbPlayer
import game.common.db.model.activity.ActivityBasic
import game.common.db.model.activity.BaseActivityData
import game.common.service.IService
import game.common.service.SingletonFactory
import game.game.modules.activity.enums.EnumActivityGenre
import game.game.modules.activity.interfaces.IActivityModule
import game.proto.ActivityView
import kotlin.reflect.KClass
import kotlinx.serialization.SerialName

/**
 * 活动模板工厂（参考 SLM ActivityFactory）：统一注册、校验并分发各活动模板的生命周期与视图组装。
 */
object ActivityFactory : IService {
    private var genre2ModuleMap: Map<EnumActivityGenre, IActivityModule<BaseActivityData>> = emptyMap()
    private var dataClass2ModuleMap: Map<KClass<out BaseActivityData>, IActivityModule<BaseActivityData>> = emptyMap()

    override fun onInit() {
        reloadModules()
    }

    @Suppress("UNCHECKED_CAST")
    fun reloadModules() {
        val discoveredModules = SingletonFactory.getInstances(IActivityModule::class.java)
        val genreMapTmp = LinkedHashMap<EnumActivityGenre, IActivityModule<BaseActivityData>>()
        val classMapTmp = LinkedHashMap<KClass<out BaseActivityData>, IActivityModule<BaseActivityData>>()

        for (rawModule in discoveredModules) {
            val module = rawModule as IActivityModule<BaseActivityData>
            val serialName = module.dataClass.annotations
                .filterIsInstance<SerialName>()
                .firstOrNull()
                ?.value
            requireNotNull(serialName) {
                "活动存档类 ${module.dataClass.simpleName} 缺少 @SerialName 注解"
            }
            require(serialName == module.genre.serialName) {
                "活动存档类 ${module.dataClass.simpleName} 的 @SerialName='$serialName' 与 ${module.genre.name} 不匹配"
            }
            require(genreMapTmp.putIfAbsent(module.genre, module) == null) {
                "重复注册活动模板：genre=${module.genre}"
            }
            require(classMapTmp.putIfAbsent(module.dataClass, module) == null) {
                "重复注册活动存档类型：dataClass=${module.dataClass.simpleName}"
            }
        }

        genre2ModuleMap = genreMapTmp.toMap()
        dataClass2ModuleMap = classMapTmp.toMap()
    }

    fun newActivity(genre: EnumActivityGenre, basic: ActivityBasic): BaseActivityData? {
        val module = genre2ModuleMap[genre] ?: return null
        return module.newActivity(basic)
    }

    fun matchesGenre(genre: EnumActivityGenre, data: BaseActivityData): Boolean {
        val expectedModule = genre2ModuleMap[genre] ?: return false
        val actualModule = dataClass2ModuleMap[data::class] ?: return false
        return expectedModule === actualModule
    }

    fun onOpenActivity(profile: DbPlayer, data: BaseActivityData, nowMillis: Long): BaseActivityData {
        val module = dataClass2ModuleMap[data::class] ?: return data
        return module.onOpenActivity(profile, data, nowMillis)
    }

    fun onCloseActivity(profile: DbPlayer, data: BaseActivityData, nowMillis: Long) {
        val module = dataClass2ModuleMap[data::class] ?: return
        module.onCloseActivity(profile, data, nowMillis)
    }

    fun onRefresh(profile: DbPlayer, data: BaseActivityData, nowMillis: Long): BaseActivityData {
        val module = dataClass2ModuleMap[data::class] ?: return data
        return module.onRefresh(profile, data, nowMillis)
    }

    fun fillViewBuilder(
        builder: ActivityView.Builder,
        profile: DbPlayer,
        data: BaseActivityData,
        nowMillis: Long,
    ) {
        val module = dataClass2ModuleMap[data::class] ?: return
        module.fillViewBuilder(builder, profile, data, nowMillis)
    }
}
