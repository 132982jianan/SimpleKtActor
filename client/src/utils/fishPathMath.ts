import { proto } from '../proto/game_proto'

export const FISH_CANVAS_WIDTH = 1280
export const FISH_CANVAS_HEIGHT = 720
export const FISH_BARREL_LENGTH = 54
export const FISH_BULLET_MAX_LIFETIME_MS = 8000

export interface FishPoint2D {
  x: number
  y: number
}

export interface FishPathLike {
  pathType?: number | null
  points?: Array<{ x?: number | null; y?: number | null }> | null
  params?: number[] | null
}

const MIN_BOTTOM_ANGLE = (-168 * Math.PI) / 180
const MAX_BOTTOM_ANGLE = (-12 * Math.PI) / 180
const MIN_TOP_ANGLE = (12 * Math.PI) / 180
const MAX_TOP_ANGLE = (168 * Math.PI) / 180

export function getSeatAnchor(seat: number): FishPoint2D {
  switch (seat) {
    case 0:
      return { x: 340, y: 692 }
    case 1:
      return { x: 940, y: 692 }
    case 2:
      return { x: 340, y: 28 }
    case 3:
      return { x: 940, y: 28 }
    default:
      return { x: 340, y: 692 }
  }
}

export function getDefaultSeatAngle(seat: number): number {
  return seat === 0 || seat === 1 ? -Math.PI / 2 : Math.PI / 2
}

export function clampSeatAngle(seat: number, rawAngle: number): number {
  if (!Number.isFinite(rawAngle)) {
    return getDefaultSeatAngle(seat)
  }
  let normalized = rawAngle
  while (normalized > Math.PI) normalized -= 2 * Math.PI
  while (normalized < -Math.PI) normalized += 2 * Math.PI
  if (seat === 0 || seat === 1) {
    return Math.max(MIN_BOTTOM_ANGLE, Math.min(MAX_BOTTOM_ANGLE, normalized))
  }
  return Math.max(MIN_TOP_ANGLE, Math.min(MAX_TOP_ANGLE, normalized))
}

export function computeBarrelTip(seat: number, angleRad: number): FishPoint2D {
  const anchor = getSeatAnchor(seat)
  return {
    x: Math.max(4, Math.min(FISH_CANVAS_WIDTH - 4, anchor.x + Math.cos(angleRad) * FISH_BARREL_LENGTH)),
    y: Math.max(4, Math.min(FISH_CANVAS_HEIGHT - 4, anchor.y + Math.sin(angleRad) * FISH_BARREL_LENGTH)),
  }
}

export function evaluatePathPosition(path: FishPathLike | null | undefined, progress: number): FishPoint2D {
  const u = Math.max(0, Math.min(1, progress))
  const points = path?.points || []
  const params = path?.params || []
  const type = path?.pathType ?? 0
  const pt = (idx: number): FishPoint2D => ({
    x: Number(points[idx]?.x ?? 0),
    y: Number(points[idx]?.y ?? 0),
  })

  switch (type) {
    case proto.FishPathType.FishPathLinear: {
      if (points.length < 2) return pt(0)
      const p0 = pt(0)
      const p1 = pt(1)
      return {
        x: (1 - u) * p0.x + u * p1.x,
        y: (1 - u) * p0.y + u * p1.y,
      }
    }
    case proto.FishPathType.FishPathCubicBezier: {
      if (points.length < 4) return pt(0)
      const p0 = pt(0)
      const p1 = pt(1)
      const p2 = pt(2)
      const p3 = pt(3)
      const inv = 1 - u
      const inv2 = inv * inv
      const inv3 = inv2 * inv
      const u2 = u * u
      const u3 = u2 * u
      return {
        x: inv3 * p0.x + 3 * inv2 * u * p1.x + 3 * inv * u2 * p2.x + u3 * p3.x,
        y: inv3 * p0.y + 3 * inv2 * u * p1.y + 3 * inv * u2 * p2.y + u3 * p3.y,
      }
    }
    case proto.FishPathType.FishPathSineWave: {
      if (points.length < 2) return pt(0)
      const p0 = pt(0)
      const p1 = pt(1)
      const dx = p1.x - p0.x
      const dy = p1.y - p0.y
      const length = Math.hypot(dx, dy)
      const baseX = p0.x + u * dx
      const baseY = p0.y + u * dy
      if (length < 1e-6) {
        return { x: baseX, y: baseY }
      }
      const normalX = -dy / length
      const normalY = dx / length
      const amplitude = Number(params[0] ?? 40)
      const frequency = Number(params[1] ?? 2)
      const phase = Number(params[2] ?? 0)
      const waveOffset = amplitude * Math.sin(2 * Math.PI * frequency * u + phase)
      return {
        x: baseX + normalX * waveOffset,
        y: baseY + normalY * waveOffset,
      }
    }
    case proto.FishPathType.FishPathArc: {
      const center = points.length > 0 ? pt(0) : { x: FISH_CANVAS_WIDTH / 2, y: FISH_CANVAS_HEIGHT / 2 }
      const radius = Number(params[0] ?? 220)
      const startAngle = Number(params[1] ?? 0)
      const sweepAngle = Number(params[2] ?? 2 * Math.PI)
      const theta = startAngle + u * sweepAngle
      return {
        x: center.x + radius * Math.cos(theta),
        y: center.y + radius * Math.sin(theta),
      }
    }
    default:
      return pt(0)
  }
}

export function evaluateFishPose(
  path: FishPathLike | null | undefined,
  spawnMotionTimeMs: number,
  durationMs: number,
  motionTimeMs: number,
): { x: number; y: number; heading: number; progress: number } {
  const progress = durationMs > 0 ? (motionTimeMs - spawnMotionTimeMs) / durationMs : 1
  const clamped = Math.max(0, Math.min(1, progress))
  const curr = evaluatePathPosition(path, clamped)
  const eps = 0.004
  const nextU = Math.min(1, clamped + eps)
  const prevU = Math.max(0, clamped - eps)
  const pNext = evaluatePathPosition(path, nextU)
  const pPrev = evaluatePathPosition(path, prevU)
  const dx = pNext.x - pPrev.x
  const dy = pNext.y - pPrev.y
  const heading = Math.hypot(dx, dy) > 1e-5 ? Math.atan2(dy, dx) : 0
  return { x: curr.x, y: curr.y, heading, progress }
}

export function advanceBulletClient(
  bullet: { x: number; y: number; vx: number; vy: number; bouncesLeft: number; spawnSceneTimeMs: number },
  dtSec: number,
  sceneTimeMs: number,
): { alive: boolean; bounced: boolean; bounceX: number; bounceY: number } {
  if (sceneTimeMs - bullet.spawnSceneTimeMs >= FISH_BULLET_MAX_LIFETIME_MS) {
    return { alive: false, bounced: false, bounceX: bullet.x, bounceY: bullet.y }
  }
  let nextX = bullet.x + bullet.vx * dtSec
  let nextY = bullet.y + bullet.vy * dtSec
  let bounced = false
  let bounceX = nextX
  let bounceY = nextY
  let guard = 0

  while ((nextX < 0 || nextX > FISH_CANVAS_WIDTH || nextY < 0 || nextY > FISH_CANVAS_HEIGHT) && guard < 4) {
    guard++
    if (nextX < 0) {
      nextX = -nextX
      bullet.vx = -bullet.vx
      bullet.bouncesLeft--
      bounced = true
      bounceX = 4
      bounceY = Math.max(4, Math.min(FISH_CANVAS_HEIGHT - 4, nextY))
    } else if (nextX > FISH_CANVAS_WIDTH) {
      nextX = 2 * FISH_CANVAS_WIDTH - nextX
      bullet.vx = -bullet.vx
      bullet.bouncesLeft--
      bounced = true
      bounceX = FISH_CANVAS_WIDTH - 4
      bounceY = Math.max(4, Math.min(FISH_CANVAS_HEIGHT - 4, nextY))
    }
    if (nextY < 0) {
      nextY = -nextY
      bullet.vy = -bullet.vy
      bullet.bouncesLeft--
      bounced = true
      bounceX = Math.max(4, Math.min(FISH_CANVAS_WIDTH - 4, nextX))
      bounceY = 4
    } else if (nextY > FISH_CANVAS_HEIGHT) {
      nextY = 2 * FISH_CANVAS_HEIGHT - nextY
      bullet.vy = -bullet.vy
      bullet.bouncesLeft--
      bounced = true
      bounceX = Math.max(4, Math.min(FISH_CANVAS_WIDTH - 4, nextX))
      bounceY = FISH_CANVAS_HEIGHT - 4
    }
    if (bullet.bouncesLeft < 0) {
      return { alive: false, bounced, bounceX, bounceY }
    }
  }

  bullet.x = Math.max(0, Math.min(FISH_CANVAS_WIDTH, nextX))
  bullet.y = Math.max(0, Math.min(FISH_CANVAS_HEIGHT, nextY))
  return { alive: true, bounced, bounceX, bounceY }
}
