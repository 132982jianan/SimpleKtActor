package game.robot.client

/*
 * 功能：单个压测机器人的运行时状态快照。
 */
class RobotSessionState(
    val robotIndex: Int,
    val loginName: String,
) {
    @Volatile
    var accountId: String = ""

    @Volatile
    var playerId: Long = 0L

    @Volatile
    var loggedIn: Boolean = false

    @Volatile
    var inBallRoom: Boolean = false

    @Volatile
    var ballRoomId: Long = 0L

    @Volatile
    var matchingBall: Boolean = false

    @Volatile
    var mailChecked: Boolean = false

    @Volatile
    var dirAngleRad: Double = 0.0
}
