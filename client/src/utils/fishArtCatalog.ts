import { tables } from '../config/globalConfig'
import type { FishCannonConfig, FishSpeciesConfig } from '../config/gen/schema'

export const fishSpeciesList: FishSpeciesConfig[] = tables.TbFishSpeciesConfig.getDataList()
export const fishCannonList: FishCannonConfig[] = [...tables.TbFishCannonConfig.getDataList()].sort(
  (a, b) => a.cannonLevel - b.cannonLevel,
)

const speciesMap = new Map<number, FishSpeciesConfig>(fishSpeciesList.map((s) => [s.speciesId, s]))
const cannonMap = new Map<number, FishCannonConfig>(fishCannonList.map((c) => [c.cannonLevel, c]))

export function getFishSpecies(speciesId: number): FishSpeciesConfig | undefined {
  return speciesMap.get(speciesId)
}

export function getFishCannon(cannonLevel: number): FishCannonConfig | undefined {
  return cannonMap.get(cannonLevel)
}

export function getAllowedCannons(minLevel: number, maxLevel: number): FishCannonConfig[] {
  return fishCannonList.filter((c) => c.cannonLevel >= minLevel && c.cannonLevel <= maxLevel)
}

export function drawFishBody(
  ctx: CanvasRenderingContext2D,
  speciesId: number,
  radius: number,
  animTimeSec: number,
  isFrozen: boolean,
  hitFlash: number,
) {
  const wag = isFrozen ? 0 : Math.sin(animTimeSec * 7.5) * 0.24
  ctx.save()

  switch (speciesId) {
    case 101:
      drawRoundCuteFish(ctx, radius, wag, '#7ff0e6', '#d8fffb', '#26949b')
      break
    case 102:
      drawClownFish(ctx, radius, wag)
      break
    case 103:
      drawBlueStripeFish(ctx, radius, wag)
      break
    case 104:
      drawAngelFish(ctx, radius, wag)
      break
    case 105:
      drawLanternFish(ctx, radius, wag, animTimeSec)
      break
    case 106:
      drawSpikyPuffer(ctx, radius, wag, '#ffe47a', '#f5a623', false)
      break
    case 107:
      drawStoneArmorFish(ctx, radius, wag)
      break
    case 108:
      drawMantaRay(ctx, radius, wag, animTimeSec, isFrozen)
      break
    case 109:
      drawSwordFish(ctx, radius, wag)
      break
    case 110:
      drawGoldenShark(ctx, radius, wag)
      break
    case 111:
      drawCrystalOctopus(ctx, radius, animTimeSec, isFrozen)
      break
    case 112:
      drawBlueWhaleBoss(ctx, radius, wag, animTimeSec)
      break
    case 201:
      drawElectricEel(ctx, radius, animTimeSec, isFrozen)
      break
    case 202:
      drawFreezeJellyfish(ctx, radius, animTimeSec, isFrozen)
      break
    case 203:
      drawSpikyPuffer(ctx, radius, wag, '#ff5b57', '#2b191d', true, animTimeSec)
      break
    default:
      drawRoundCuteFish(ctx, radius, wag, '#7dd3fc', '#e0f2fe', '#0284c7')
      break
  }

  if (isFrozen) {
    ctx.globalAlpha = 0.34
    ctx.fillStyle = '#bae6fd'
    ctx.beginPath()
    ctx.arc(0, 0, radius * 1.05, 0, Math.PI * 2)
    ctx.fill()
    ctx.globalAlpha = 0.7
    ctx.strokeStyle = '#e0f2fe'
    ctx.lineWidth = 2
    ctx.stroke()
  }

  if (hitFlash > 0) {
    ctx.globalAlpha = Math.min(0.75, hitFlash * 0.75)
    ctx.fillStyle = '#ffffff'
    ctx.beginPath()
    ctx.ellipse(0, 0, radius * 1.05, radius * 0.75, 0, 0, Math.PI * 2)
    ctx.fill()
  }

  ctx.restore()
}

function drawTail(ctx: CanvasRenderingContext2D, x: number, size: number, wag: number, color: string) {
  ctx.save()
  ctx.translate(x, 0)
  ctx.rotate(wag)
  ctx.fillStyle = color
  ctx.beginPath()
  ctx.moveTo(0, 0)
  ctx.lineTo(-size, -size * 0.72)
  ctx.quadraticCurveTo(-size * 0.68, 0, -size, size * 0.72)
  ctx.closePath()
  ctx.fill()
  ctx.restore()
}

function drawEye(ctx: CanvasRenderingContext2D, x: number, y: number, r: number) {
  ctx.fillStyle = '#ffffff'
  ctx.beginPath()
  ctx.arc(x, y, r, 0, Math.PI * 2)
  ctx.fill()
  ctx.fillStyle = '#0f172a'
  ctx.beginPath()
  ctx.arc(x + r * 0.25, y, r * 0.55, 0, Math.PI * 2)
  ctx.fill()
  ctx.fillStyle = '#ffffff'
  ctx.beginPath()
  ctx.arc(x + r * 0.4, y - r * 0.25, r * 0.22, 0, Math.PI * 2)
  ctx.fill()
}

function drawRoundCuteFish(
  ctx: CanvasRenderingContext2D,
  r: number,
  wag: number,
  body: string,
  belly: string,
  fin: string,
) {
  drawTail(ctx, -r * 0.85, r * 0.72, wag, fin)
  const grad = ctx.createLinearGradient(0, -r, 0, r)
  grad.addColorStop(0, body)
  grad.addColorStop(1, belly)
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.1, r * 0.78, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.strokeStyle = fin
  ctx.lineWidth = 1.6
  ctx.stroke()

  ctx.fillStyle = fin
  ctx.beginPath()
  ctx.ellipse(-r * 0.1, -r * 0.72, r * 0.35, r * 0.22, -0.3, 0, Math.PI * 2)
  ctx.fill()
  drawEye(ctx, r * 0.48, -r * 0.14, r * 0.24)
}

function drawClownFish(ctx: CanvasRenderingContext2D, r: number, wag: number) {
  drawTail(ctx, -r * 0.88, r * 0.75, wag, '#fb923c')
  ctx.fillStyle = '#ff6b2b'
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.15, r * 0.76, 0, 0, Math.PI * 2)
  ctx.fill()

  ctx.save()
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.15, r * 0.76, 0, 0, Math.PI * 2)
  ctx.clip()
  ctx.fillStyle = '#fff7ed'
  ctx.strokeStyle = '#1f2937'
  ctx.lineWidth = 2
  for (const sx of [-r * 0.35, r * 0.22]) {
    ctx.beginPath()
    ctx.rect(sx - r * 0.13, -r, r * 0.26, r * 2)
    ctx.fill()
    ctx.stroke()
  }
  ctx.restore()
  drawEye(ctx, r * 0.58, -r * 0.12, r * 0.22)
}

function drawBlueStripeFish(ctx: CanvasRenderingContext2D, r: number, wag: number) {
  drawTail(ctx, -r * 0.9, r * 0.78, wag, '#2563eb')
  const grad = ctx.createLinearGradient(0, -r * 0.8, 0, r * 0.8)
  grad.addColorStop(0, '#1d8ff2')
  grad.addColorStop(0.6, '#60c3ff')
  grad.addColorStop(1, '#eef9ff')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.18, r * 0.74, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.strokeStyle = '#1e40af'
  ctx.lineWidth = 1.8
  ctx.stroke()

  ctx.fillStyle = '#38bdf8'
  ctx.beginPath()
  ctx.moveTo(-r * 0.3, -r * 0.7)
  ctx.quadraticCurveTo(0, -r * 1.25, r * 0.35, -r * 0.64)
  ctx.closePath()
  ctx.fill()
  drawEye(ctx, r * 0.56, -r * 0.14, r * 0.21)
}

function drawAngelFish(ctx: CanvasRenderingContext2D, r: number, wag: number) {
  drawTail(ctx, -r * 0.75, r * 0.65, wag, '#38bdf8')
  const grad = ctx.createLinearGradient(-r, -r, r, r)
  grad.addColorStop(0, '#fde047')
  grad.addColorStop(0.55, '#38bdf8')
  grad.addColorStop(1, '#1d4ed8')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.moveTo(r * 1.05, 0)
  ctx.lineTo(-r * 0.35, -r * 1.28)
  ctx.lineTo(-r * 0.85, 0)
  ctx.lineTo(-r * 0.35, r * 1.28)
  ctx.closePath()
  ctx.fill()
  ctx.strokeStyle = '#fef08a'
  ctx.lineWidth = 2
  ctx.stroke()
  drawEye(ctx, r * 0.42, -r * 0.14, r * 0.19)
}

function drawLanternFish(ctx: CanvasRenderingContext2D, r: number, wag: number, t: number) {
  drawTail(ctx, -r * 0.92, r * 0.7, wag, '#4338ca')
  const grad = ctx.createRadialGradient(r * 0.2, -r * 0.2, r * 0.1, 0, 0, r * 1.1)
  grad.addColorStop(0, '#6366f1')
  grad.addColorStop(1, '#1e1b4b')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.05, r * 0.82, 0, 0, Math.PI * 2)
  ctx.fill()

  // 灯笼触须与发光球
  ctx.strokeStyle = '#c4b5fd'
  ctx.lineWidth = 2.5
  ctx.beginPath()
  ctx.moveTo(r * 0.35, -r * 0.7)
  ctx.quadraticCurveTo(r * 0.95, -r * 1.35, r * 1.25, -r * 0.55)
  ctx.stroke()

  const pulse = 0.85 + Math.sin(t * 6) * 0.15
  const glow = ctx.createRadialGradient(r * 1.25, -r * 0.55, 2, r * 1.25, -r * 0.55, r * 0.55 * pulse)
  glow.addColorStop(0, '#fef9c3')
  glow.addColorStop(0.5, 'rgba(250, 204, 21, 0.7)')
  glow.addColorStop(1, 'rgba(250, 204, 21, 0)')
  ctx.fillStyle = glow
  ctx.beginPath()
  ctx.arc(r * 1.25, -r * 0.55, r * 0.55 * pulse, 0, Math.PI * 2)
  ctx.fill()

  drawEye(ctx, r * 0.44, -r * 0.18, r * 0.2)
}

function drawSpikyPuffer(
  ctx: CanvasRenderingContext2D,
  r: number,
  wag: number,
  mainColor: string,
  accent: string,
  isBomb: boolean,
  t = 0,
) {
  const puff = isBomb ? 1 + Math.sin(t * 8) * 0.06 : 1
  ctx.scale(puff, puff)
  drawTail(ctx, -r * 0.88, r * 0.52, wag, accent)

  // 外围尖刺
  ctx.fillStyle = accent
  for (let i = 0; i < 12; i++) {
    const a = (i * Math.PI * 2) / 12
    ctx.beginPath()
    ctx.moveTo(Math.cos(a - 0.15) * r * 0.88, Math.sin(a - 0.15) * r * 0.88)
    ctx.lineTo(Math.cos(a) * r * 1.18, Math.sin(a) * r * 1.18)
    ctx.lineTo(Math.cos(a + 0.15) * r * 0.88, Math.sin(a + 0.15) * r * 0.88)
    ctx.closePath()
    ctx.fill()
  }

  ctx.fillStyle = mainColor
  ctx.beginPath()
  ctx.arc(0, 0, r * 0.92, 0, Math.PI * 2)
  ctx.fill()
  ctx.strokeStyle = accent
  ctx.lineWidth = 2.2
  ctx.stroke()

  if (isBomb) {
    // 警戒条纹与火花引信
    ctx.strokeStyle = '#fde047'
    ctx.lineWidth = 3
    ctx.beginPath()
    ctx.arc(0, 0, r * 0.55, -0.9, 0.9)
    ctx.stroke()
    ctx.fillStyle = '#fef08a'
    ctx.beginPath()
    ctx.arc(0, -r * 1.18, 5 + Math.sin(t * 18) * 2, 0, Math.PI * 2)
    ctx.fill()
  }
  drawEye(ctx, r * 0.42, -r * 0.18, r * 0.2)
}

function drawStoneArmorFish(ctx: CanvasRenderingContext2D, r: number, wag: number) {
  drawTail(ctx, -r * 0.95, r * 0.76, wag, '#475569')
  const grad = ctx.createLinearGradient(0, -r * 0.9, 0, r * 0.9)
  grad.addColorStop(0, '#94a3b8')
  grad.addColorStop(0.55, '#64748b')
  grad.addColorStop(1, '#cbd5e1')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.15, r * 0.82, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.strokeStyle = '#334155'
  ctx.lineWidth = 2.6
  ctx.stroke()

  // 石甲多边形板块高光
  ctx.strokeStyle = '#e2e8f0'
  ctx.lineWidth = 2
  for (const offset of [-r * 0.4, 0, r * 0.35]) {
    ctx.beginPath()
    ctx.moveTo(offset - r * 0.18, -r * 0.65)
    ctx.lineTo(offset + r * 0.16, -r * 0.25)
    ctx.lineTo(offset - r * 0.12, r * 0.28)
    ctx.stroke()
  }
  drawEye(ctx, r * 0.58, -r * 0.16, r * 0.19)
}

function drawMantaRay(ctx: CanvasRenderingContext2D, r: number, wag: number, t: number, isFrozen: boolean) {
  const flap = isFrozen ? 1 : 0.9 + Math.sin(t * 5) * 0.14
  ctx.strokeStyle = '#312e81'
  ctx.lineWidth = 3.5
  ctx.beginPath()
  ctx.moveTo(-r * 0.7, 0)
  ctx.quadraticCurveTo(-r * 1.4, wag * 40, -r * 1.75, wag * 60)
  ctx.stroke()

  const grad = ctx.createLinearGradient(-r, -r, r, r)
  grad.addColorStop(0, '#0d9488')
  grad.addColorStop(0.5, '#6366f1')
  grad.addColorStop(1, '#312e81')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.moveTo(r * 1.05, 0)
  ctx.quadraticCurveTo(r * 0.25, -r * 1.35 * flap, -r * 0.45, -r * 1.12 * flap)
  ctx.lineTo(-r * 0.85, 0)
  ctx.lineTo(-r * 0.45, r * 1.12 * flap)
  ctx.quadraticCurveTo(r * 0.25, r * 1.35 * flap, r * 1.05, 0)
  ctx.closePath()
  ctx.fill()
  ctx.strokeStyle = '#99f6e4'
  ctx.lineWidth = 2
  ctx.stroke()

  drawEye(ctx, r * 0.52, -r * 0.26, r * 0.13)
  drawEye(ctx, r * 0.52, r * 0.26, r * 0.13)
}

function drawSwordFish(ctx: CanvasRenderingContext2D, r: number, wag: number) {
  drawTail(ctx, -r * 1.1, r * 0.85, wag, '#1d4ed8')
  // 长剑吻部
  ctx.fillStyle = '#e2e8f0'
  ctx.beginPath()
  ctx.moveTo(r * 0.9, -r * 0.12)
  ctx.lineTo(r * 1.85, 0)
  ctx.lineTo(r * 0.9, r * 0.12)
  ctx.closePath()
  ctx.fill()

  const grad = ctx.createLinearGradient(0, -r * 0.6, 0, r * 0.6)
  grad.addColorStop(0, '#1e3a8a')
  grad.addColorStop(0.5, '#38bdf8')
  grad.addColorStop(1, '#f8fafc')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.25, r * 0.46, 0, 0, Math.PI * 2)
  ctx.fill()

  ctx.fillStyle = '#0284c7'
  ctx.beginPath()
  ctx.moveTo(-r * 0.4, -r * 0.42)
  ctx.lineTo(r * 0.15, -r * 1.15)
  ctx.lineTo(r * 0.42, -r * 0.4)
  ctx.closePath()
  ctx.fill()
  drawEye(ctx, r * 0.68, -r * 0.1, r * 0.16)
}

function drawGoldenShark(ctx: CanvasRenderingContext2D, r: number, wag: number) {
  drawTail(ctx, -r * 1.15, r * 0.92, wag, '#d97706')
  const grad = ctx.createLinearGradient(0, -r * 0.8, 0, r * 0.8)
  grad.addColorStop(0, '#f59e0b')
  grad.addColorStop(0.5, '#fde047')
  grad.addColorStop(1, '#fffbeb')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.32, r * 0.66, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.strokeStyle = '#b45309'
  ctx.lineWidth = 2.6
  ctx.stroke()

  // 标志性背鳍
  ctx.fillStyle = '#f59e0b'
  ctx.beginPath()
  ctx.moveTo(-r * 0.25, -r * 0.58)
  ctx.lineTo(-r * 0.05, -r * 1.32)
  ctx.lineTo(r * 0.35, -r * 0.55)
  ctx.closePath()
  ctx.fill()
  ctx.stroke()

  // 鳃裂与霸气眼神
  ctx.strokeStyle = '#92400e'
  ctx.lineWidth = 2.2
  for (let i = 0; i < 3; i++) {
    ctx.beginPath()
    ctx.moveTo(r * (0.25 + i * 0.12), -r * 0.15)
    ctx.lineTo(r * (0.22 + i * 0.12), r * 0.22)
    ctx.stroke()
  }
  drawEye(ctx, r * 0.78, -r * 0.18, r * 0.15)
}

function drawCrystalOctopus(ctx: CanvasRenderingContext2D, r: number, t: number, isFrozen: boolean) {
  // 6 条摆动触手
  for (let i = 0; i < 6; i++) {
    const baseY = ((i - 2.5) / 2.5) * r * 0.65
    const phase = isFrozen ? 0 : Math.sin(t * 6 + i * 1.1) * 14
    ctx.strokeStyle = i % 2 === 0 ? '#a855f7' : '#7e22ce'
    ctx.lineWidth = r * 0.16
    ctx.lineCap = 'round'
    ctx.beginPath()
    ctx.moveTo(-r * 0.2, baseY * 0.5)
    ctx.quadraticCurveTo(-r * 0.9, baseY + phase, -r * 1.45, baseY * 1.15 - phase * 0.6)
    ctx.stroke()
  }

  const grad = ctx.createRadialGradient(r * 0.3, -r * 0.2, r * 0.15, r * 0.1, 0, r * 0.95)
  grad.addColorStop(0, '#e879f9')
  grad.addColorStop(0.6, '#9333ea')
  grad.addColorStop(1, '#581c87')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.ellipse(r * 0.2, 0, r * 0.85, r * 0.72, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.strokeStyle = '#f5d0fe'
  ctx.lineWidth = 2.4
  ctx.stroke()

  drawEye(ctx, r * 0.45, -r * 0.22, r * 0.17)
  drawEye(ctx, r * 0.45, r * 0.22, r * 0.17)
}

function drawBlueWhaleBoss(ctx: CanvasRenderingContext2D, r: number, wag: number, t: number) {
  // Boss 光环
  const aura = ctx.createRadialGradient(0, 0, r * 0.5, 0, 0, r * 1.45)
  aura.addColorStop(0, 'rgba(56, 189, 248, 0.28)')
  aura.addColorStop(1, 'rgba(56, 189, 248, 0)')
  ctx.fillStyle = aura
  ctx.beginPath()
  ctx.arc(0, 0, r * 1.45, 0, Math.PI * 2)
  ctx.fill()

  drawTail(ctx, -r * 1.22, r * 0.95, wag * 0.75, '#0369a1')
  const grad = ctx.createLinearGradient(0, -r * 0.85, 0, r * 0.85)
  grad.addColorStop(0, '#0c4a6e')
  grad.addColorStop(0.55, '#0284c7')
  grad.addColorStop(1, '#e0f2fe')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.ellipse(0, 0, r * 1.38, r * 0.78, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.strokeStyle = '#7dd3fc'
  ctx.lineWidth = 3.2
  ctx.stroke()

  // 金色王者皇冠徽章
  ctx.fillStyle = '#facc15'
  ctx.strokeStyle = '#a16207'
  ctx.lineWidth = 2
  ctx.beginPath()
  ctx.moveTo(r * 0.2, -r * 0.72)
  ctx.lineTo(r * 0.32, -r * 1.08)
  ctx.lineTo(r * 0.48, -r * 0.82)
  ctx.lineTo(r * 0.64, -r * 1.1)
  ctx.lineTo(r * 0.76, -r * 0.72)
  ctx.closePath()
  ctx.fill()
  ctx.stroke()

  // 腹纹
  ctx.strokeStyle = 'rgba(255,255,255,0.55)'
  ctx.lineWidth = 2
  for (let i = -2; i <= 2; i++) {
    ctx.beginPath()
    ctx.arc(r * 0.25 + i * r * 0.2, r * 0.35, r * 0.14, 0, Math.PI)
    ctx.stroke()
  }

  // 头顶喷水光点
  const spout = Math.sin(t * 4) * 5
  ctx.fillStyle = 'rgba(186, 230, 253, 0.8)'
  ctx.beginPath()
  ctx.arc(r * 0.48, -r * 1.18 + spout, 6, 0, Math.PI * 2)
  ctx.fill()

  drawEye(ctx, r * 0.86, -r * 0.12, r * 0.14)
}

function drawElectricEel(ctx: CanvasRenderingContext2D, r: number, t: number, isFrozen: boolean) {
  const wave = isFrozen ? 0 : t * 9
  ctx.save()
  ctx.shadowColor = '#38bdf8'
  ctx.shadowBlur = 16
  ctx.strokeStyle = '#0ea5e9'
  ctx.lineWidth = r * 0.56
  ctx.lineCap = 'round'
  ctx.beginPath()
  for (let i = 0; i <= 10; i++) {
    const px = r * 1.1 - i * (r * 0.24)
    const py = Math.sin(wave + i * 0.65) * r * 0.34
    if (i === 0) ctx.moveTo(px, py)
    else ctx.lineTo(px, py)
  }
  ctx.stroke()

  ctx.strokeStyle = '#e0f2fe'
  ctx.lineWidth = r * 0.18
  ctx.stroke()
  ctx.restore()

  drawEye(ctx, r * 0.92, -r * 0.08, r * 0.16)
}

function drawFreezeJellyfish(ctx: CanvasRenderingContext2D, r: number, t: number, isFrozen: boolean) {
  const pulse = isFrozen ? 1 : 0.92 + Math.sin(t * 5) * 0.1
  // 飘逸触须
  for (let i = -2; i <= 2; i++) {
    const sy = i * r * 0.24
    const sway = isFrozen ? 0 : Math.sin(t * 6 + i) * 10
    ctx.strokeStyle = 'rgba(186, 230, 253, 0.85)'
    ctx.lineWidth = 3
    ctx.beginPath()
    ctx.moveTo(-r * 0.15, sy)
    ctx.quadraticCurveTo(-r * 0.75, sy + sway, -r * 1.35, sy - sway * 0.6)
    ctx.stroke()
  }

  // 半透明冰蓝伞盖
  ctx.save()
  ctx.scale(pulse, 1 / pulse)
  const grad = ctx.createRadialGradient(r * 0.3, 0, r * 0.1, 0, 0, r)
  grad.addColorStop(0, 'rgba(224, 242, 254, 0.95)')
  grad.addColorStop(0.6, 'rgba(56, 189, 248, 0.82)')
  grad.addColorStop(1, 'rgba(2, 132, 199, 0.75)')
  ctx.fillStyle = grad
  ctx.beginPath()
  ctx.arc(0, 0, r * 0.88, -Math.PI / 2, Math.PI / 2)
  ctx.closePath()
  ctx.fill()
  ctx.strokeStyle = '#ffffff'
  ctx.lineWidth = 2.2
  ctx.stroke()
  ctx.restore()
}

export function drawCannon(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  angle: number,
  cannonLevel: number,
  recoil: number,
  isMine: boolean,
) {
  ctx.save()
  ctx.translate(x, y)

  // 底座圆盘
  const baseGrad = ctx.createRadialGradient(0, 0, 4, 0, 0, 34)
  baseGrad.addColorStop(0, isMine ? '#fde68a' : '#94a3b8')
  baseGrad.addColorStop(1, isMine ? '#b45309' : '#334155')
  ctx.fillStyle = baseGrad
  ctx.beginPath()
  ctx.arc(0, 0, 30, 0, Math.PI * 2)
  ctx.fill()
  ctx.strokeStyle = isMine ? '#fef08a' : '#cbd5e1'
  ctx.lineWidth = 2.5
  ctx.stroke()

  ctx.rotate(angle)
  const kick = -recoil * 10
  ctx.translate(kick, 0)

  if (cannonLevel <= 1) {
    // 1x 轻型单管鱼叉
    ctx.fillStyle = '#38bdf8'
    ctx.strokeStyle = '#0c4a6e'
    ctx.lineWidth = 2
    ctx.beginPath()
    ctx.roundRect(0, -7, 46, 14, 5)
    ctx.fill()
    ctx.stroke()
    ctx.fillStyle = '#e0f2fe'
    ctx.beginPath()
    ctx.moveTo(46, -10)
    ctx.lineTo(60, 0)
    ctx.lineTo(46, 10)
    ctx.closePath()
    ctx.fill()
  } else if (cannonLevel === 2) {
    // 2x 双联劲射鱼叉
    ctx.fillStyle = '#2dd4bf'
    ctx.strokeStyle = '#115e59'
    ctx.lineWidth = 2
    ctx.beginPath()
    ctx.roundRect(0, -14, 48, 11, 4)
    ctx.roundRect(0, 3, 48, 11, 4)
    ctx.fill()
    ctx.stroke()
    ctx.fillStyle = '#fef08a'
    ctx.fillRect(10, -16, 12, 32)
  } else if (cannonLevel === 5) {
    // 5x 三连深海重炮
    ctx.fillStyle = '#a855f7'
    ctx.strokeStyle = '#581c87'
    ctx.lineWidth = 2
    ctx.beginPath()
    ctx.roundRect(0, -17, 46, 9, 4)
    ctx.roundRect(2, -5, 54, 10, 4)
    ctx.roundRect(0, 8, 46, 9, 4)
    ctx.fill()
    ctx.stroke()
    ctx.fillStyle = '#f0abfc'
    ctx.fillRect(8, -19, 14, 38)
  } else {
    // 10x 龙吟爆裂重炮
    const dragonGrad = ctx.createLinearGradient(0, -18, 60, 18)
    dragonGrad.addColorStop(0, '#f59e0b')
    dragonGrad.addColorStop(0.5, '#ef4444')
    dragonGrad.addColorStop(1, '#fef08a')
    ctx.fillStyle = dragonGrad
    ctx.strokeStyle = '#7c2d12'
    ctx.lineWidth = 2.4
    ctx.beginPath()
    ctx.roundRect(0, -18, 56, 36, 8)
    ctx.fill()
    ctx.stroke()
    ctx.fillStyle = '#fef9c3'
    ctx.beginPath()
    ctx.moveTo(56, -14)
    ctx.lineTo(68, 0)
    ctx.lineTo(56, 14)
    ctx.closePath()
    ctx.fill()
  }

  ctx.restore()
}
