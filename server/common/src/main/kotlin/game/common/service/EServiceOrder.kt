package game.common.service

/*
 功能：只声明必须提前初始化的组件顺序，其余组件统一使用 DEFAULT。
 */
enum class EServiceOrder {
    // 基础设施与配置服务优先初始化
    CONFIG_SERVICE,

    // 事件组件在业务订阅者之后关闭。
    EVENT_SERVICE,

    // 普通 Service 和 Manager 默认按类名稳定排序
    DEFAULT,
}
