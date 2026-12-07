package game.room.modules.moba.model

/**
 * 5v5 英雄峡谷房间生命周期阶段。
 */
enum class MobaRoomPhase {
    HERO_SELECT,
    LOADING,
    RUNNING,
    SETTLING,
    CLOSED,
}
