package game.common.constant

/*
 功能：各服务模块单例扫描包路径常量，禁止使用字符串拼接。
 */
object PackageConstant {
    // Common 公共模块单例生命周期组件扫描包
    const val COMMON_SERVICES = "game.common"

    // Portal 入口服单例生命周期组件扫描包
    const val PORTAL_SERVICES = "game.portal"

    // Game 大厅服单例生命周期组件扫描包
    const val GAME_SERVICES = "game.game"

    // Center 中心服单例生命周期组件扫描包
    const val CENTER_SERVICES = "game.center"

    // Room 房间服单例生命周期组件扫描包
    const val ROOM_SERVICES = "game.room"

    // SLG 大地图服单例生命周期组件扫描包
    const val SLG_SERVICES = "game.slg"

    // Insight 运维服单例生命周期组件扫描包
    const val INSIGHT_SERVICES = "game.insight"
}
