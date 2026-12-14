package game.game.modules.task

import game.common.xls.ETaskType
import game.game.modules.event.model.IPlayerEventData
import game.game.modules.event.model.PlayerAuctionTradedEventData
import game.game.modules.event.model.PlayerBallStatsEventData
import game.game.modules.event.model.PlayerFishCaughtEventData
import game.game.modules.event.model.PlayerGameSettledEventData
import game.game.modules.event.model.PlayerMobaStatsEventData
import game.game.modules.event.model.PlayerSentGiftsEventData
import game.game.modules.task.enums.EnumOperator
import game.game.modules.task.enums.EnumTaskProgressUpdate

/**
 * 计数型任务配置枚举：根据玩家业务事件提取本次增量，按更新规则推进进度。
 */
enum class EnumTaskTimesCenter(
    val eTaskType: Int,
    val eventClass: Class<out IPlayerEventData>,
    val processor: (IPlayerEventData) -> Long,
    val updateRule: EnumTaskProgressUpdate,
    val enumOperator: EnumOperator,
) {
    // 累计完成 X 局有效对局：每次满足条件的对局结算计 1 次。
    PLAY_GAME_NUM(
        eTaskType = ETaskType.play_game_num,
        eventClass = PlayerGameSettledEventData::class.java,
        processor = { eventData ->
            val gameSettledEvent = eventData as PlayerGameSettledEventData
            if (gameSettledEvent.isEligible()) {
                1L
            } else {
                0L
            }
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计赢得 X 局有效对局：有效对局且胜方（outcome == 1）计 1 次。
    WIN_GAME_NUM(
        eTaskType = ETaskType.win_game_num,
        eventClass = PlayerGameSettledEventData::class.java,
        processor = { eventData ->
            val gameSettledEvent = eventData as PlayerGameSettledEventData
            if (gameSettledEvent.isEligible() && gameSettledEvent.outcome == 1) {
                1L
            } else {
                0L
            }
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计向好友成功送礼 X 次：按 Center 确认送出的实际份数计入。
    SEND_GIFT_NUM(
        eTaskType = ETaskType.send_gift_num,
        eventClass = PlayerSentGiftsEventData::class.java,
        processor = { eventData ->
            val sentGiftsEvent = eventData as PlayerSentGiftsEventData
            sentGiftsEvent.sentCount.toLong()
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计完成 X 次拍卖行交易：买家购入成交或卖家售出自动到账结算均计入。
    AUCTION_TRADE_NUM(
        eTaskType = ETaskType.auction_trade_num,
        eventClass = PlayerAuctionTradedEventData::class.java,
        processor = { eventData ->
            val auctionTradedEvent = eventData as PlayerAuctionTradedEventData
            auctionTradedEvent.tradeCount.toLong()
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计捕鱼捕获 X 条鱼：按服务端权威批量上报的实际捕获条数计入。
    FISH_CATCH_NUM(
        eTaskType = ETaskType.fish_catch_num,
        eventClass = PlayerFishCaughtEventData::class.java,
        processor = { eventData ->
            val fishCaughtEvent = eventData as PlayerFishCaughtEventData
            fishCaughtEvent.caughtCount.toLong()
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计捕鱼击杀 X 条巨型/Boss 鱼：按服务端权威批量上报的实际 Boss 击杀数计入。
    FISH_BOSS_KILL_NUM(
        eTaskType = ETaskType.fish_boss_kill_num,
        eventClass = PlayerFishCaughtEventData::class.java,
        processor = { eventData ->
            val fishCaughtEvent = eventData as PlayerFishCaughtEventData
            fishCaughtEvent.bossCaughtCount.toLong()
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计在英雄峡谷获得 X 次击杀或助攻。
    MOBA_KILL_ASSIST_NUM(
        eTaskType = ETaskType.moba_kill_assist_num,
        eventClass = PlayerMobaStatsEventData::class.java,
        processor = { eventData ->
            val mobaEvent = eventData as PlayerMobaStatsEventData
            mobaEvent.killAssistCount.toLong()
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计在英雄峡谷推倒 X 座敌方防御塔。
    MOBA_TOWER_DESTROY_NUM(
        eTaskType = ETaskType.moba_tower_destroy_num,
        eventClass = PlayerMobaStatsEventData::class.java,
        processor = { eventData ->
            val mobaEvent = eventData as PlayerMobaStatsEventData
            mobaEvent.towersDestroyed.toLong()
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计在球球大作战吞噬击败 X 名对手。
    BALL_KILL_NUM(
        eTaskType = ETaskType.ball_kill_num,
        eventClass = PlayerBallStatsEventData::class.java,
        processor = { eventData ->
            val ballEvent = eventData as PlayerBallStatsEventData
            ballEvent.killCount.toLong()
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),

    // 累计在球球大作战局终获得 X 次前 3 名。
    BALL_TOP3_NUM(
        eTaskType = ETaskType.ball_top3_num,
        eventClass = PlayerBallStatsEventData::class.java,
        processor = { eventData ->
            val ballEvent = eventData as PlayerBallStatsEventData
            ballEvent.top3Count.toLong()
        },
        updateRule = EnumTaskProgressUpdate.ADD,
        enumOperator = EnumOperator.GE,
    ),
}
