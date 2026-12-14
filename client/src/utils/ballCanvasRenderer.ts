import { proto } from '../proto/game_proto'
import type { BallFloatPopup, BallRenderEntity, BallVisualParticle } from '../stores/ballStore'

const CELL_PALETTE = [
  ['#38bdf8', '#0284c7'],
  ['#f472b6', '#db2777'],
  ['#a78bfa', '#7c3aed'],
  ['#fb923c', '#ea580c'],
  ['#34d399', '#059669'],
  ['#facc15', '#ca8a04'],
  ['#f87171', '#dc2626'],
  ['#22d3ee', '#0891b2'],
  ['#c084fc', '#9333ea'],
  ['#4ade80', '#16a34a'],
  ['#fb7185', '#e11d48'],
  ['#60a5fa', '#2563eb'],
  ['#fbbf24', '#d97706'],
  ['#2dd4bf', '#0d9488'],
  ['#818cf8', '#4f46e5'],
  ['#e879f9', '#c026d3'],
]

const FOOD_COLORS = [
  '#38bdf8', '#f472b6', '#a78bfa', '#fb923c', '#34d399', '#facc15',
  '#f87171', '#22d3ee', '#c084fc', '#4ade80', '#fb7185', '#fbbf24',
]

export interface BallCameraState {
  x: number
  y: number
  zoom: number
  initialized: boolean
}

export function createBallCamera(mapSize: number): BallCameraState {
  return {
    x: mapSize * 0.5,
    y: mapSize * 0.5,
    zoom: 0.9,
    initialized: false,
  }
}

export function renderBallBattleFrame(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  mapSize: number,
  myPlayerId: string,
  entityMap: Map<string, BallRenderEntity>,
  particles: BallVisualParticle[],
  popups: BallFloatPopup[],
  leaderDot: { x: number; y: number } | null,
  virusDots: Array<{ x: number; y: number }>,
  camera: BallCameraState,
  dtMs: number,
  nowPerf: number,
) {
  const dtSec = Math.min(0.08, Math.max(0.001, dtMs / 1000))
  const lerpFactor = 1 - Math.exp(-14 * dtSec)

  // 1. 60fps 速度外推 + 指数衰减纠偏插值，并计算己方多球加权质心
  let sumX = 0
  let sumY = 0
  let sumMass = 0
  let minX = Infinity
  let maxX = -Infinity
  let minY = Infinity
  let maxY = -Infinity
  let myAliveCount = 0

  const cells: BallRenderEntity[] = []
  const foods: BallRenderEntity[] = []
  const spores: BallRenderEntity[] = []
  const viruses: BallRenderEntity[] = []

  for (const ent of entityMap.values()) {
    if (ent.type === proto.BallEntityType.BallEntityCell || ent.type === proto.BallEntityType.BallEntitySpore) {
      const elapsedSec = Math.min(0.14, Math.max(0, (nowPerf - ent.lastUpdateMs) / 1000))
      const predictedX = ent.serverX + ent.vx * elapsedSec
      const predictedY = ent.serverY + ent.vy * elapsedSec
      const jumpDist = Math.hypot(predictedX - ent.renderX, predictedY - ent.renderY)
      if (jumpDist > 360) {
        ent.renderX = predictedX
        ent.renderY = predictedY
      } else {
        ent.renderX += (predictedX - ent.renderX) * lerpFactor
        ent.renderY += (predictedY - ent.renderY) * lerpFactor
      }
      ent.renderRadius += (ent.serverRadius - ent.renderRadius) * lerpFactor
    } else {
      ent.renderX = ent.serverX
      ent.renderY = ent.serverY
      ent.renderRadius += (ent.serverRadius - ent.renderRadius) * lerpFactor
    }

    if (ent.type === proto.BallEntityType.BallEntityCell) {
      cells.push(ent)
      if (ent.ownerId === myPlayerId) {
        const w = Math.max(1, ent.mass)
        sumX += ent.renderX * w
        sumY += ent.renderY * w
        sumMass += w
        if (ent.renderX - ent.renderRadius < minX) minX = ent.renderX - ent.renderRadius
        if (ent.renderX + ent.renderRadius > maxX) maxX = ent.renderX + ent.renderRadius
        if (ent.renderY - ent.renderRadius < minY) minY = ent.renderY - ent.renderRadius
        if (ent.renderY + ent.renderRadius > maxY) maxY = ent.renderY + ent.renderRadius
        myAliveCount++
      }
    } else if (ent.type === proto.BallEntityType.BallEntityFood) {
      foods.push(ent)
    } else if (ent.type === proto.BallEntityType.BallEntitySpore) {
      spores.push(ent)
    } else if (ent.type === proto.BallEntityType.BallEntityVirus) {
      viruses.push(ent)
    }
  }

  // 2. 平滑相机跟随与随总质量动态缩放
  if (myAliveCount > 0) {
    const targetCamX = sumX / sumMass
    const targetCamY = sumY / sumMass
    const spreadSpan = Math.max(maxX - minX, maxY - minY)
    const desiredViewWidth = Math.min(2500, Math.max(1080, 920 + 42 * Math.sqrt(sumMass) + spreadSpan * 0.55))
    const targetZoom = Math.min(1.18, Math.max(0.42, Math.min(width, height * 1.45) / desiredViewWidth))
    if (!camera.initialized) {
      camera.x = targetCamX
      camera.y = targetCamY
      camera.zoom = targetZoom
      camera.initialized = true
    } else {
      const camLerp = 1 - Math.exp(-8 * dtSec)
      camera.x += (targetCamX - camera.x) * camLerp
      camera.y += (targetCamY - camera.y) * camLerp
      camera.zoom += (targetZoom - camera.zoom) * (1 - Math.exp(-4.5 * dtSec))
    }
  }

  // 3. 深空霓虹微网格背景
  ctx.save()
  const bgGrad = ctx.createRadialGradient(width * 0.5, height * 0.5, 40, width * 0.5, height * 0.5, Math.max(width, height) * 0.78)
  bgGrad.addColorStop(0, '#0f1c38')
  bgGrad.addColorStop(1, '#060b18')
  ctx.fillStyle = bgGrad
  ctx.fillRect(0, 0, width, height)

  ctx.translate(width * 0.5, height * 0.5)
  ctx.scale(camera.zoom, camera.zoom)
  ctx.translate(-camera.x, -camera.y)

  const halfWorldW = (width * 0.5) / camera.zoom + 120
  const halfWorldH = (height * 0.5) / camera.zoom + 120
  const gridStep = 100
  const startX = Math.max(0, Math.floor((camera.x - halfWorldW) / gridStep) * gridStep)
  const endX = Math.min(mapSize, Math.ceil((camera.x + halfWorldW) / gridStep) * gridStep)
  const startY = Math.max(0, Math.floor((camera.y - halfWorldH) / gridStep) * gridStep)
  const endY = Math.min(mapSize, Math.ceil((camera.y + halfWorldH) / gridStep) * gridStep)

  // 次级 100 单位背景网格 + 主级 200 单位 AOI 空间桶网格（清晰可见，增强移动速度感，致敬 MoonDemo 经典网格）
  ctx.strokeStyle = 'rgba(148, 197, 255, 0.22)'
  ctx.lineWidth = Math.max(1, 1.1 / camera.zoom)
  ctx.beginPath()
  for (let gx = startX; gx <= endX; gx += gridStep) {
    if (gx % 200 === 0) continue
    ctx.moveTo(gx, startY)
    ctx.lineTo(gx, endY)
  }
  for (let gy = startY; gy <= endY; gy += gridStep) {
    if (gy % 200 === 0) continue
    ctx.moveTo(startX, gy)
    ctx.lineTo(endX, gy)
  }
  ctx.stroke()

  ctx.strokeStyle = 'rgba(186, 230, 253, 0.42)'
  ctx.lineWidth = Math.max(1.3, 1.6 / camera.zoom)
  ctx.beginPath()
  for (let gx = startX; gx <= endX; gx += gridStep) {
    if (gx % 200 !== 0) continue
    ctx.moveTo(gx, startY)
    ctx.lineTo(gx, endY)
  }
  for (let gy = startY; gy <= endY; gy += gridStep) {
    if (gy % 200 !== 0) continue
    ctx.moveTo(startX, gy)
    ctx.lineTo(endX, gy)
  }
  ctx.stroke()

  // 4. 发光地图边界警示线
  ctx.save()
  ctx.strokeStyle = '#38bdf8'
  ctx.shadowColor = '#38bdf8'
  ctx.shadowBlur = 18
  ctx.lineWidth = 5
  ctx.strokeRect(0, 0, mapSize, mapSize)
  ctx.restore()

  // 5. 多边形呼吸彩豆食物
  const tSec = nowPerf * 0.001
  for (const f of foods) {
    const sides = 3 + (f.colorIndex % 3)
    const color = FOOD_COLORS[f.colorIndex % FOOD_COLORS.length]
    const angle = f.spinSeed + tSec * 0.9
    const r = f.renderRadius * (0.92 + 0.1 * Math.sin(tSec * 3.2 + f.spinSeed))
    ctx.fillStyle = color
    ctx.beginPath()
    for (let s = 0; s < sides; s++) {
      const a = angle + (Math.PI * 2 * s) / sides
      const px = f.renderX + Math.cos(a) * r
      const py = f.renderY + Math.sin(a) * r
      if (s === 0) ctx.moveTo(px, py)
      else ctx.lineTo(px, py)
    }
    ctx.closePath()
    ctx.fill()
  }

  // 6. 玩家 W 吐出的孢子
  for (const sp of spores) {
    const [light, dark] = CELL_PALETTE[sp.colorIndex % CELL_PALETTE.length]
    const g = ctx.createRadialGradient(
      sp.renderX - sp.renderRadius * 0.3,
      sp.renderY - sp.renderRadius * 0.3,
      2,
      sp.renderX,
      sp.renderY,
      sp.renderRadius,
    )
    g.addColorStop(0, '#ffffff')
    g.addColorStop(0.35, light)
    g.addColorStop(1, dark)
    ctx.fillStyle = g
    ctx.beginPath()
    ctx.arc(sp.renderX, sp.renderY, sp.renderRadius, 0, Math.PI * 2)
    ctx.fill()
  }

  // 7. 玩家分身球按半径从小到大绘制（大球视觉覆盖小球）
  cells.sort((a, b) => a.renderRadius - b.renderRadius)
  for (const c of cells) {
    const [light, dark] = CELL_PALETTE[c.colorIndex % CELL_PALETTE.length]
    const r = c.renderRadius
    const grad = ctx.createRadialGradient(c.renderX - r * 0.3, c.renderY - r * 0.3, r * 0.12, c.renderX, c.renderY, r)
    grad.addColorStop(0, '#ffffff')
    grad.addColorStop(0.28, light)
    grad.addColorStop(1, dark)

    ctx.save()
    ctx.fillStyle = grad
    ctx.beginPath()
    ctx.arc(c.renderX, c.renderY, r, 0, Math.PI * 2)
    ctx.fill()

    ctx.lineWidth = c.ownerId === myPlayerId ? 4 : 2.5
    ctx.strokeStyle = c.ownerId === myPlayerId ? 'rgba(255,255,255,0.9)' : 'rgba(255,255,255,0.35)'
    ctx.stroke()

    // 2.5s 出生无敌保护盾脉冲光环
    if (c.shielded) {
      const pulse = 0.55 + 0.35 * Math.sin(tSec * 9)
      ctx.strokeStyle = `rgba(56, 189, 248, ${pulse})`
      ctx.lineWidth = 4
      ctx.setLineDash([10, 7])
      ctx.beginPath()
      ctx.arc(c.renderX, c.renderY, r + 9, 0, Math.PI * 2)
      ctx.stroke()
      ctx.setLineDash([])
    }

    // 昵称与实时质量数值
    if (r >= 22) {
      const nameSize = Math.max(12, Math.min(28, r * 0.34))
      ctx.fillStyle = '#ffffff'
      ctx.font = `700 ${nameSize}px "Segoe UI", "PingFang SC", sans-serif`
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.shadowColor = 'rgba(0,0,0,0.75)'
      ctx.shadowBlur = 4
      ctx.fillText(c.ownerName || '球手', c.renderX, c.renderY - nameSize * 0.25, r * 1.65)

      const massSize = Math.max(10, Math.min(20, r * 0.24))
      ctx.font = `600 ${massSize}px Georgia, serif`
      ctx.fillStyle = '#e0f2fe'
      ctx.fillText(String(c.mass), c.renderX, c.renderY + nameSize * 0.55)
    }
    ctx.restore()
  }

  // 8. 绿色荆棘刺球（绘制在小球之上、大球可清晰感知的半透明锯齿护盾）
  for (const v of viruses) {
    const spikes = 20
    const outerR = v.renderRadius * (1.03 + 0.03 * Math.sin(tSec * 4 + v.spinSeed))
    const innerR = v.renderRadius * 0.86
    const rot = tSec * 0.25 + v.spinSeed

    ctx.save()
    ctx.beginPath()
    for (let i = 0; i < spikes * 2; i++) {
      const ang = rot + (Math.PI * i) / spikes
      const rad = i % 2 === 0 ? outerR : innerR
      const px = v.renderX + Math.cos(ang) * rad
      const py = v.renderY + Math.sin(ang) * rad
      if (i === 0) ctx.moveTo(px, py)
      else ctx.lineTo(px, py)
    }
    ctx.closePath()
    ctx.fillStyle = 'rgba(34, 197, 94, 0.72)'
    ctx.fill()
    ctx.lineWidth = 3
    ctx.strokeStyle = '#86efac'
    ctx.shadowColor = '#22c55e'
    ctx.shadowBlur = 12
    ctx.stroke()
    ctx.restore()
  }

  // 9. 吞噬与炸刺粒子特效
  for (let i = particles.length - 1; i >= 0; i--) {
    const p = particles[i]
    p.ageMs += dtMs
    if (p.ageMs >= p.durationMs) {
      particles.splice(i, 1)
      continue
    }
    p.x += p.vx * dtSec
    p.y += p.vy * dtSec
    p.vx *= 0.94
    p.vy *= 0.94
    const alpha = 1 - p.ageMs / p.durationMs
    ctx.globalAlpha = alpha
    ctx.fillStyle = p.color
    ctx.beginPath()
    ctx.arc(p.x, p.y, p.radius * (0.4 + 0.6 * alpha), 0, Math.PI * 2)
    ctx.fill()
  }
  ctx.globalAlpha = 1

  // 10. 飘字反馈
  for (let i = popups.length - 1; i >= 0; i--) {
    const pop = popups[i]
    pop.ageMs += dtMs
    if (pop.ageMs >= pop.durationMs) {
      popups.splice(i, 1)
      continue
    }
    const progress = pop.ageMs / pop.durationMs
    ctx.save()
    ctx.globalAlpha = 1 - progress
    ctx.font = '700 22px "Segoe UI", sans-serif'
    ctx.fillStyle = pop.color
    ctx.textAlign = 'center'
    ctx.shadowColor = 'rgba(0,0,0,0.8)'
    ctx.shadowBlur = 4
    ctx.fillText(pop.text, pop.x, pop.y - progress * 56)
    ctx.restore()
  }

  ctx.restore()

  // 11. 左下角实时缩略小地图
  const miniSize = 140
  const miniX = 18
  const miniY = height - miniSize - 74
  if (miniY > 80) {
    ctx.save()
    ctx.fillStyle = 'rgba(15, 23, 42, 0.76)'
    ctx.strokeStyle = 'rgba(56, 189, 248, 0.45)'
    ctx.lineWidth = 1.5
    ctx.beginPath()
    ctx.roundRect(miniX, miniY, miniSize, miniSize, 10)
    ctx.fill()
    ctx.stroke()

    // 绿刺分布点
    ctx.fillStyle = 'rgba(74, 222, 128, 0.65)'
    for (const vd of virusDots) {
      const mx = miniX + (vd.x / mapSize) * miniSize
      const my = miniY + (vd.y / mapSize) * miniSize
      ctx.beginPath()
      ctx.arc(mx, my, 2.2, 0, Math.PI * 2)
      ctx.fill()
    }

    // 第 1 名皇冠红金点
    if (leaderDot) {
      const lx = miniX + (leaderDot.x / mapSize) * miniSize
      const ly = miniY + (leaderDot.y / mapSize) * miniSize
      ctx.fillStyle = '#f59e0b'
      ctx.beginPath()
      ctx.arc(lx, ly, 4.2, 0, Math.PI * 2)
      ctx.fill()
    }

    // 己方分身蓝点
    ctx.fillStyle = '#38bdf8'
    for (const c of cells) {
      if (c.ownerId !== myPlayerId) continue
      const mx = miniX + (c.renderX / mapSize) * miniSize
      const my = miniY + (c.renderY / mapSize) * miniSize
      ctx.beginPath()
      ctx.arc(mx, my, 3.6, 0, Math.PI * 2)
      ctx.fill()
    }
    ctx.restore()
  }
}
