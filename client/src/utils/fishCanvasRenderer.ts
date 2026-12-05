import {
  FISH_CANVAS_HEIGHT,
  FISH_CANVAS_WIDTH,
  evaluateFishPose,
  getSeatAnchor,
} from './fishPathMath'
import { drawCannon, drawFishBody, getFishSpecies } from './fishArtCatalog'
import type { useFishStore } from '../stores/fishStore'

interface AmbientBubble {
  x: number
  y: number
  r: number
  speed: number
  wobble: number
}

const ambientBubbles: AmbientBubble[] = Array.from({ length: 28 }, (_, i) => ({
  x: ((i * 97) % FISH_CANVAS_WIDTH) + 12,
  y: (i * 53) % FISH_CANVAS_HEIGHT,
  r: 2.5 + (i % 4) * 1.4,
  speed: 22 + (i % 5) * 9,
  wobble: i * 0.7,
}))

export function renderFishSceneFrame(
  ctx: CanvasRenderingContext2D,
  fishStore: ReturnType<typeof useFishStore>,
  myPlayerId: string,
  perfNowMs: number,
) {
  const clock = fishStore.getClockState()
  const animSec = perfNowMs / 1000

  ctx.save()

  // ==================== 1. 清新青绿卡通海底环境层 ====================
  const bg = ctx.createLinearGradient(0, 0, 0, FISH_CANVAS_HEIGHT)
  bg.addColorStop(0, '#0f768d')
  bg.addColorStop(0.45, '#0b5c74')
  bg.addColorStop(1, '#083c52')
  ctx.fillStyle = bg
  ctx.fillRect(0, 0, FISH_CANVAS_WIDTH, FISH_CANVAS_HEIGHT)

  // 动态柔和日光水波焦散（caustics）
  ctx.save()
  ctx.globalAlpha = 0.12
  for (let i = 0; i < 6; i++) {
    const rayX = 140 + i * 210 + Math.sin(animSec * 0.5 + i) * 32
    const rayGrad = ctx.createLinearGradient(rayX, 0, rayX + 80, FISH_CANVAS_HEIGHT * 0.78)
    rayGrad.addColorStop(0, '#a5f3fc')
    rayGrad.addColorStop(1, 'rgba(165, 243, 252, 0)')
    ctx.fillStyle = rayGrad
    ctx.beginPath()
    ctx.moveTo(rayX - 36, 0)
    ctx.lineTo(rayX + 42, 0)
    ctx.lineTo(rayX + 140, FISH_CANVAS_HEIGHT * 0.8)
    ctx.lineTo(rayX - 10, FISH_CANVAS_HEIGHT * 0.8)
    ctx.closePath()
    ctx.fill()
  }
  ctx.restore()

  // 底部礁石与随水流正弦摇曳的水草
  drawSeabedDecor(ctx, animSec)

  // 缓慢上浮的环境气泡
  ctx.save()
  for (const b of ambientBubbles) {
    const by = (b.y - animSec * b.speed) % FISH_CANVAS_HEIGHT
    const drawY = by < 0 ? by + FISH_CANVAS_HEIGHT : by
    const drawX = b.x + Math.sin(animSec * 1.4 + b.wobble) * 10
    ctx.strokeStyle = 'rgba(207, 250, 254, 0.34)'
    ctx.lineWidth = 1.2
    ctx.beginPath()
    ctx.arc(drawX, drawY, b.r, 0, Math.PI * 2)
    ctx.stroke()
  }
  ctx.restore()

  // ==================== 2. 鱼群动画层与实时血条 ====================
  let topBossFish: { name: string; hp: number; maxHp: number } | null = null

  for (const fish of fishStore.renderFishes.values()) {
    const pose = evaluateFishPose(fish.path, fish.spawnMotionTimeMs, fish.durationMs, clock.motionTimeMs)
    if (pose.progress < -0.02 || pose.progress > 1.02) {
      continue
    }
    const species = getFishSpecies(fish.speciesId)
    const radius = species?.radius ?? 24
    const shakeX = fish.hitFlash > 0 ? (Math.random() - 0.5) * 4 : 0
    const shakeY = fish.hitFlash > 0 ? (Math.random() - 0.5) * 4 : 0

    ctx.save()
    ctx.translate(pose.x + shakeX, pose.y + shakeY)
    ctx.rotate(pose.heading)
    // 当鱼向左游动时垂直镜像，避免鱼肚子朝天
    if (Math.cos(pose.heading) < 0) {
      ctx.scale(1, -1)
    }
    drawFishBody(ctx, fish.speciesId, radius, animSec, clock.isFrozen, fish.hitFlash)
    ctx.restore()

    // 血条渲染（复刻清爽扁平进度血条风格）
    const hpBarMode = species?.hpBarMode ?? 1
    if (hpBarMode === 3) {
      topBossFish = { name: species?.name || '深海蓝鲸 Boss', hp: fish.hp, maxHp: fish.maxHp }
    }
    const showHpBar = hpBarMode >= 2 || fish.hp < fish.maxHp
    if (showHpBar && fish.maxHp > 0) {
      drawFishHpBar(ctx, pose.x, pose.y - radius - 14, Math.max(42, radius * 1.5), fish.hp, fish.maxHp, !!species?.isBoss)
    }
  }

  // ==================== 3. 在飞子弹层 ====================
  for (const bullet of fishStore.renderBullets.values()) {
    drawBullet(ctx, bullet.x, bullet.y, bullet.vx, bullet.vy, bullet.cannonLevel)
  }

  // ==================== 4. 4 座位炮台层 ====================
  for (const seat of fishStore.seats) {
    const idx = seat.seat ?? 0
    if (!seat.playerId || seat.playerId === '0') {
      continue
    }
    const anchor = getSeatAnchor(idx)
    const angle = fishStore.seatLocalAimAngles[idx] ?? Number(seat.aimAngle || 0)
    const isMine = String(seat.playerId) === myPlayerId

    // 为本方在座炮台绘制柔和虚线瞄准指引线
    if (isMine && seat.online) {
      ctx.save()
      ctx.setLineDash([7, 9])
      ctx.strokeStyle = 'rgba(254, 240, 138, 0.32)'
      ctx.lineWidth = 2
      ctx.beginPath()
      ctx.moveTo(anchor.x, anchor.y)
      ctx.lineTo(anchor.x + Math.cos(angle) * 260, anchor.y + Math.sin(angle) * 260)
      ctx.stroke()
      ctx.restore()
    }

    drawCannon(
      ctx,
      anchor.x,
      anchor.y,
      angle,
      seat.cannonLevel || 1,
      fishStore.seatRecoils[idx] || 0,
      isMine,
    )
  }

  // ==================== 5. 打击与特技特效层 ====================
  // 命中/反弹/炸弹波纹环
  for (const ring of fishStore.ringBursts) {
    const t = Math.min(1, ring.ageMs / ring.durationMs)
    ctx.save()
    ctx.globalAlpha = 1 - t
    ctx.strokeStyle = ring.color
    ctx.lineWidth = 3.5 * (1 - t * 0.5)
    ctx.beginPath()
    ctx.arc(ring.x, ring.y, 8 + ring.maxRadius * t, 0, Math.PI * 2)
    ctx.stroke()
    ctx.restore()
  }

  // 闪电电鳗锯齿亮蓝电弧链
  for (const arc of fishStore.lightningArcs) {
    const alpha = 1 - arc.ageMs / arc.durationMs
    ctx.save()
    ctx.globalAlpha = alpha
    ctx.strokeStyle = '#38bdf8'
    ctx.shadowColor = '#7dd3fc'
    ctx.shadowBlur = 14
    ctx.lineWidth = 3.5
    for (const target of arc.targets) {
      drawJaggedLightning(ctx, arc.originX, arc.originY, target.x, target.y)
    }
    ctx.strokeStyle = '#ffffff'
    ctx.lineWidth = 1.4
    for (const target of arc.targets) {
      drawJaggedLightning(ctx, arc.originX, arc.originY, target.x, target.y)
    }
    ctx.restore()
  }

  // 飞向炮台的金豆抛物线
  for (const coin of fishStore.flyingCoins) {
    if (coin.ageMs < 0) continue
    const t = Math.min(1, coin.ageMs / coin.durationMs)
    const ease = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2
    const cx = coin.startX + (coin.targetX - coin.startX) * ease
    const cy = coin.startY + (coin.targetY - coin.startY) * ease - Math.sin(t * Math.PI) * 75
    ctx.save()
    ctx.fillStyle = '#facc15'
    ctx.strokeStyle = '#92400e'
    ctx.lineWidth = 1.8
    ctx.beginPath()
    ctx.arc(cx, cy, 8, 0, Math.PI * 2)
    ctx.fill()
    ctx.stroke()
    ctx.fillStyle = '#fef9c3'
    ctx.beginPath()
    ctx.arc(cx - 2, cy - 2, 2.5, 0, Math.PI * 2)
    ctx.fill()
    ctx.restore()
  }

  // 捕获飘字（+78 豆）
  for (const ft of fishStore.floatingTexts) {
    const t = Math.min(1, ft.ageMs / ft.durationMs)
    ctx.save()
    ctx.globalAlpha = t < 0.7 ? 1 : (1 - t) / 0.3
    ctx.font = ft.big ? '700 22px "PingFang SC", sans-serif' : '700 16px "PingFang SC", sans-serif'
    ctx.textAlign = 'center'
    ctx.strokeStyle = 'rgba(15, 23, 42, 0.85)'
    ctx.lineWidth = 4
    ctx.strokeText(ft.text, ft.x, ft.y - t * 44)
    ctx.fillStyle = ft.color
    ctx.fillText(ft.text, ft.x, ft.y - t * 44)
    ctx.restore()
  }

  // ==================== 6. 冰冻霜边、顶部 Boss 大血条与鱼潮预警 ====================
  if (clock.isFrozen) {
    ctx.save()
    const frostGrad = ctx.createRadialGradient(
      FISH_CANVAS_WIDTH / 2,
      FISH_CANVAS_HEIGHT / 2,
      FISH_CANVAS_HEIGHT * 0.35,
      FISH_CANVAS_WIDTH / 2,
      FISH_CANVAS_HEIGHT / 2,
      FISH_CANVAS_WIDTH * 0.65,
    )
    frostGrad.addColorStop(0, 'rgba(186, 230, 253, 0)')
    frostGrad.addColorStop(1, 'rgba(125, 211, 252, 0.34)')
    ctx.fillStyle = frostGrad
    ctx.fillRect(0, 0, FISH_CANVAS_WIDTH, FISH_CANVAS_HEIGHT)
    ctx.strokeStyle = 'rgba(224, 242, 254, 0.72)'
    ctx.lineWidth = 10
    ctx.strokeRect(5, 5, FISH_CANVAS_WIDTH - 10, FISH_CANVAS_HEIGHT - 10)
    ctx.restore()
  }

  if (topBossFish) {
    drawTopBossBar(ctx, topBossFish.name, topBossFish.hp, topBossFish.maxHp)
  }

  if (fishStore.tidePhase === 1) {
    ctx.save()
    const pulse = 0.85 + Math.sin(animSec * 8) * 0.15
    ctx.globalAlpha = pulse
    ctx.fillStyle = 'rgba(8, 47, 73, 0.78)'
    ctx.fillRect(0, FISH_CANVAS_HEIGHT / 2 - 44, FISH_CANVAS_WIDTH, 88)
    ctx.font = '700 38px "PingFang SC", sans-serif'
    ctx.textAlign = 'center'
    ctx.fillStyle = '#fde047'
    ctx.fillText('🌊 鱼潮来袭！高收益编队即将登场！', FISH_CANVAS_WIDTH / 2, FISH_CANVAS_HEIGHT / 2 + 13)
    ctx.restore()
  }

  ctx.restore()
}

function drawSeabedDecor(ctx: CanvasRenderingContext2D, t: number) {
  ctx.save()
  // 左下、右下珊瑚剪影
  ctx.fillStyle = 'rgba(13, 148, 136, 0.28)'
  ctx.beginPath()
  ctx.arc(46, FISH_CANVAS_HEIGHT + 24, 120, Math.PI, Math.PI * 2)
  ctx.arc(1234, FISH_CANVAS_HEIGHT + 24, 130, Math.PI, Math.PI * 2)
  ctx.fill()

  // 摇曳水草
  const grassBases = [40, 74, 110, 1170, 1208, 1244]
  for (let i = 0; i < grassBases.length; i++) {
    const bx = grassBases[i]
    const h = 85 + (i % 3) * 28
    const sway = Math.sin(t * 2 + i * 0.9) * 16
    ctx.strokeStyle = i % 2 === 0 ? 'rgba(45, 212, 191, 0.34)' : 'rgba(16, 185, 129, 0.3)'
    ctx.lineWidth = 7
    ctx.lineCap = 'round'
    ctx.beginPath()
    ctx.moveTo(bx, FISH_CANVAS_HEIGHT)
    ctx.quadraticCurveTo(bx + sway, FISH_CANVAS_HEIGHT - h * 0.55, bx + sway * 1.3, FISH_CANVAS_HEIGHT - h)
    ctx.stroke()
  }
  ctx.restore()
}

function drawFishHpBar(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  width: number,
  hp: number,
  maxHp: number,
  isBoss: boolean,
) {
  const ratio = Math.max(0, Math.min(1, hp / maxHp))
  const height = isBoss ? 8 : 6
  const left = x - width / 2
  ctx.save()
  ctx.fillStyle = 'rgba(15, 23, 42, 0.72)'
  ctx.beginPath()
  ctx.roundRect(left - 1, y - 1, width + 2, height + 2, 4)
  ctx.fill()
  ctx.fillStyle = ratio > 0.5 ? '#34d399' : ratio > 0.25 ? '#fbbf24' : '#f87171'
  if (ratio > 0) {
    ctx.beginPath()
    ctx.roundRect(left, y, width * ratio, height, 3)
    ctx.fill()
  }
  ctx.restore()
}

function drawTopBossBar(ctx: CanvasRenderingContext2D, name: string, hp: number, maxHp: number) {
  const w = 440
  const x = (FISH_CANVAS_WIDTH - w) / 2
  const y = 78
  const ratio = Math.max(0, Math.min(1, hp / maxHp))
  ctx.save()
  ctx.fillStyle = 'rgba(15, 23, 42, 0.82)'
  ctx.beginPath()
  ctx.roundRect(x - 16, y - 24, w + 32, 46, 12)
  ctx.fill()
  ctx.strokeStyle = '#facc15'
  ctx.lineWidth = 1.6
  ctx.stroke()

  ctx.font = '700 14px "PingFang SC", sans-serif'
  ctx.fillStyle = '#fef08a'
  ctx.textAlign = 'left'
  ctx.fillText(`👑 ${name}`, x, y - 6)
  ctx.textAlign = 'right'
  ctx.fillStyle = '#e0f2fe'
  ctx.fillText(`${hp} / ${maxHp}`, x + w, y - 6)

  ctx.fillStyle = '#1e293b'
  ctx.beginPath()
  ctx.roundRect(x, y + 2, w, 12, 6)
  ctx.fill()
  const grad = ctx.createLinearGradient(x, y, x + w, y)
  grad.addColorStop(0, '#ef4444')
  grad.addColorStop(0.5, '#f59e0b')
  grad.addColorStop(1, '#fde047')
  ctx.fillStyle = grad
  if (ratio > 0) {
    ctx.beginPath()
    ctx.roundRect(x, y + 2, w * ratio, 12, 6)
    ctx.fill()
  }
  ctx.restore()
}

function drawBullet(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  vx: number,
  vy: number,
  cannonLevel: number,
) {
  const angle = Math.atan2(vy, vx)
  ctx.save()
  ctx.translate(x, y)
  ctx.rotate(angle)

  // 气泡尾迹
  ctx.fillStyle = 'rgba(224, 242, 254, 0.45)'
  ctx.beginPath()
  ctx.arc(-14, 0, 3, 0, Math.PI * 2)
  ctx.arc(-22, 2, 2, 0, Math.PI * 2)
  ctx.fill()

  if (cannonLevel <= 1) {
    ctx.fillStyle = '#38bdf8'
    ctx.beginPath()
    ctx.ellipse(0, 0, 10, 4.5, 0, 0, Math.PI * 2)
    ctx.fill()
  } else if (cannonLevel === 2) {
    ctx.fillStyle = '#2dd4bf'
    ctx.beginPath()
    ctx.ellipse(0, -4, 11, 4, 0, 0, Math.PI * 2)
    ctx.ellipse(0, 4, 11, 4, 0, 0, Math.PI * 2)
    ctx.fill()
  } else if (cannonLevel === 5) {
    ctx.fillStyle = '#c084fc'
    ctx.shadowColor = '#a855f7'
    ctx.shadowBlur = 10
    ctx.beginPath()
    ctx.ellipse(0, 0, 14, 7, 0, 0, Math.PI * 2)
    ctx.fill()
  } else {
    ctx.fillStyle = '#fb923c'
    ctx.shadowColor = '#f59e0b'
    ctx.shadowBlur = 14
    ctx.beginPath()
    ctx.ellipse(0, 0, 17, 9, 0, 0, Math.PI * 2)
    ctx.fill()
    ctx.fillStyle = '#fef08a'
    ctx.beginPath()
    ctx.ellipse(3, 0, 8, 4.5, 0, 0, Math.PI * 2)
    ctx.fill()
  }
  ctx.restore()
}

function drawJaggedLightning(
  ctx: CanvasRenderingContext2D,
  x1: number,
  y1: number,
  x2: number,
  y2: number,
) {
  ctx.beginPath()
  ctx.moveTo(x1, y1)
  const segments = 5
  for (let i = 1; i < segments; i++) {
    const t = i / segments
    const jx = x1 + (x2 - x1) * t + (Math.random() - 0.5) * 26
    const jy = y1 + (y2 - y1) * t + (Math.random() - 0.5) * 26
    ctx.lineTo(jx, jy)
  }
  ctx.lineTo(x2, y2)
  ctx.stroke()
}
