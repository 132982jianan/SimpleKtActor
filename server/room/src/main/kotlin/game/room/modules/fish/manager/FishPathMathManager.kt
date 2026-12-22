package game.room.modules.fish.manager

import game.common.service.IService
import game.proto.FishPathType
import game.room.modules.fish.model.FishEntityState
import game.room.modules.fish.model.FishPoint2D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/*
 功能：捕鱼 1280x720 逻辑坐标系纯函数数学引擎（确定性路径求值、炮台锚点与射角约束、线段-圆碰撞判定），与前端 fishPathMath.ts 逐公式对齐。
 */
object FishPathMathManager : IService {
    const val CANVAS_WIDTH = 1280.0
    const val CANVAS_HEIGHT = 720.0
    const val BARREL_LENGTH = 54.0

    private val MIN_BOTTOM_ANGLE = Math.toRadians(-168.0)
    private val MAX_BOTTOM_ANGLE = Math.toRadians(-12.0)
    private val MIN_TOP_ANGLE = Math.toRadians(12.0)
    private val MAX_TOP_ANGLE = Math.toRadians(168.0)

    /*
     功能：获取指定座位（0..3）在 1280x720 逻辑画布上的炮台锚点坐标。
     */
    fun getSeatAnchor(seat: Int): FishPoint2D {
        return when (seat) {
            0 -> FishPoint2D(340.0, 692.0)
            1 -> FishPoint2D(940.0, 692.0)
            2 -> FishPoint2D(340.0, 28.0)
            3 -> FishPoint2D(940.0, 28.0)
            else -> FishPoint2D(340.0, 692.0)
        }
    }

    /*
     功能：获取指定座位的默认炮口朝向角（弧度）。
     */
    fun getDefaultSeatAngle(seat: Int): Float {
        return if (seat == 0 || seat == 1) {
            (-PI / 2.0).toFloat()
        } else {
            (PI / 2.0).toFloat()
        }
    }

    /*
     功能：将客户端请求的射击角度规范化并钳制在对应座位的合法海域射角范围内。
     */
    fun clampSeatAngle(seat: Int, rawAngle: Double): Double {
        // 1. 过滤非有限非法角度并将弧度规范化到 [-PI, PI] 区间
        if (!rawAngle.isFinite()) {
            return getDefaultSeatAngle(seat).toDouble()
        }
        var normalized = rawAngle
        while (normalized > PI) {
            normalized -= 2.0 * PI
        }
        while (normalized < -PI) {
            normalized += 2.0 * PI
        }
        // 2. 按底部/顶部座位分别钳制到合法朝海射角范围
        return if (seat == 0 || seat == 1) {
            normalized.coerceIn(MIN_BOTTOM_ANGLE, MAX_BOTTOM_ANGLE)
        } else {
            normalized.coerceIn(MIN_TOP_ANGLE, MAX_TOP_ANGLE)
        }
    }

    /*
     功能：根据座位锚点与发射角度计算炮口前沿子弹出生坐标。
     */
    fun computeBarrelTip(seat: Int, angleRad: Double): FishPoint2D {
        val anchor = getSeatAnchor(seat)
        val tipX = (anchor.x + cos(angleRad) * BARREL_LENGTH).coerceIn(4.0, CANVAS_WIDTH - 4.0)
        val tipY = (anchor.y + sin(angleRad) * BARREL_LENGTH).coerceIn(4.0, CANVAS_HEIGHT - 4.0)
        return FishPoint2D(tipX, tipY)
    }

    /*
     功能：计算某条鱼在指定运动时间轴 motionTimeMs 处的归一化进度 u（<0 未进场，>=1 已游离）。
     */
    fun computeProgress(fish: FishEntityState, motionTimeMs: Long): Double {
        if (fish.durationMs <= 0) {
            return 1.0
        }
        return (motionTimeMs - fish.spawnMotionTimeMs).toDouble() / fish.durationMs.toDouble()
    }

    /*
     功能：在给定运动时间轴 motionTimeMs 处对鱼的确定性参数路径求值，返回当前逻辑坐标。
     */
    fun evaluateFishPosition(fish: FishEntityState, motionTimeMs: Long): FishPoint2D {
        val rawU = computeProgress(fish, motionTimeMs)
        val progress = rawU.coerceIn(0.0, 1.0)
        return evaluatePathPosition(fish.pathType, fish.points, fish.params, progress)
    }

    /*
     功能：按四种确定性路径方程对归一化进度 u ∈ [0, 1] 求值，公式与前端严格一致。
     */
    fun evaluatePathPosition(
        pathType: FishPathType,
        points: List<FishPoint2D>,
        params: List<Double>,
        progress: Double,
    ): FishPoint2D {
        // 1. 将路径进度参数钳制到 [0, 1] 区间
        val u = progress.coerceIn(0.0, 1.0)
        // 2. 按路径类型（直线/三次贝塞尔/正弦波/圆弧）代入参数方程求值
        return when (pathType) {
            FishPathType.FishPathLinear -> {
                if (points.size < 2) {
                    points.firstOrNull() ?: FishPoint2D(0.0, 0.0)
                } else {
                    val p0 = points[0]
                    val p1 = points[1]
                    FishPoint2D(
                        x = (1.0 - u) * p0.x + u * p1.x,
                        y = (1.0 - u) * p0.y + u * p1.y,
                    )
                }
            }
            FishPathType.FishPathCubicBezier -> {
                if (points.size < 4) {
                    points.firstOrNull() ?: FishPoint2D(0.0, 0.0)
                } else {
                    val p0 = points[0]
                    val p1 = points[1]
                    val p2 = points[2]
                    val p3 = points[3]
                    val inv = 1.0 - u
                    val inv2 = inv * inv
                    val inv3 = inv2 * inv
                    val u2 = u * u
                    val u3 = u2 * u
                    FishPoint2D(
                        x = inv3 * p0.x + 3.0 * inv2 * u * p1.x + 3.0 * inv * u2 * p2.x + u3 * p3.x,
                        y = inv3 * p0.y + 3.0 * inv2 * u * p1.y + 3.0 * inv * u2 * p2.y + u3 * p3.y,
                    )
                }
            }
            FishPathType.FishPathSineWave -> {
                if (points.size < 2) {
                    points.firstOrNull() ?: FishPoint2D(0.0, 0.0)
                } else {
                    val p0 = points[0]
                    val p1 = points[1]
                    val dx = p1.x - p0.x
                    val dy = p1.y - p0.y
                    val length = hypot(dx, dy)
                    val baseX = p0.x + u * dx
                    val baseY = p0.y + u * dy
                    if (length < 1e-6) {
                        FishPoint2D(baseX, baseY)
                    } else {
                        val normalX = -dy / length
                        val normalY = dx / length
                        val amplitude = params.getOrElse(0) { 40.0 }
                        val frequency = params.getOrElse(1) { 2.0 }
                        val phase = params.getOrElse(2) { 0.0 }
                        val waveOffset = amplitude * sin(2.0 * PI * frequency * u + phase)
                        FishPoint2D(
                            x = baseX + normalX * waveOffset,
                            y = baseY + normalY * waveOffset,
                        )
                    }
                }
            }
            FishPathType.FishPathArc -> {
                val center = points.firstOrNull() ?: FishPoint2D(CANVAS_WIDTH / 2.0, CANVAS_HEIGHT / 2.0)
                val radius = params.getOrElse(0) { 220.0 }
                val startAngle = params.getOrElse(1) { 0.0 }
                val sweepAngle = params.getOrElse(2) { 2.0 * PI }
                val theta = startAngle + u * sweepAngle
                FishPoint2D(
                    x = center.x + radius * cos(theta),
                    y = center.y + radius * sin(theta),
                )
            }
            else -> points.firstOrNull() ?: FishPoint2D(0.0, 0.0)
        }
    }

    /*
     功能：计算点 C 到线段 AB 的最短距离平方（用于高速子弹防穿鱼碰撞检测）。
     */
    fun pointToSegmentDistSq(
        ax: Double,
        ay: Double,
        bx: Double,
        by: Double,
        cx: Double,
        cy: Double,
    ): Double {
        // 1. 计算线段向量及长度平方，退化为单点时直接返回点到点距离平方
        val abx = bx - ax
        val aby = by - ay
        val abLenSq = abx * abx + aby * aby
        if (abLenSq <= 1e-9) {
            val dx = cx - ax
            val dy = cy - ay
            return dx * dx + dy * dy
        }
        // 2. 将点 C 投影到线段 AB 上并钳制参数 t ∈ [0, 1]，求到最近点的距离平方
        val t = (((cx - ax) * abx + (cy - ay) * aby) / abLenSq).coerceIn(0.0, 1.0)
        val closestX = ax + t * abx
        val closestY = ay + t * aby
        val dx = cx - closestX
        val dy = cy - closestY
        return dx * dx + dy * dy
    }

    /*
     功能：判断逻辑坐标是否仍在可见海域外扩安全盒内（允许鱼进出边缘时仍可命中边缘内鱼体）。
     */
    fun isInsideHittableBounds(position: FishPoint2D, radius: Double): Boolean {
        return position.x + radius >= 0.0 &&
            position.x - radius <= CANVAS_WIDTH &&
            position.y + radius >= 0.0 &&
            position.y - radius <= CANVAS_HEIGHT
    }
}
