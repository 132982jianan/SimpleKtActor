import * as THREE from 'three'

const WAN_NUMS = ['一', '二', '三', '四', '伍', '六', '七', '八', '九']
const WIND_CHARS = ['東', '南', '西', '北']

const C_GREEN = '#118038'
const C_RED = '#c81e1e'
const C_NAVY = '#18365b'

const faceTextureCache = new Map<number, THREE.CanvasTexture>()
let blankFaceTexture: THREE.CanvasTexture | null = null

function drawCirclePip(ctx: CanvasRenderingContext2D, x: number, y: number, r: number, color: string) {
  ctx.beginPath()
  ctx.arc(x, y, r, 0, Math.PI * 2)
  ctx.fillStyle = color
  ctx.fill()

  ctx.beginPath()
  ctx.arc(x, y, r * 0.68, 0, Math.PI * 2)
  ctx.fillStyle = '#ffffff'
  ctx.fill()

  ctx.beginPath()
  ctx.arc(x, y, r * 0.45, 0, Math.PI * 2)
  ctx.fillStyle = color
  ctx.fill()

  ctx.beginPath()
  ctx.arc(x, y, r * 0.18, 0, Math.PI * 2)
  ctx.fillStyle = '#ffffff'
  ctx.fill()
}

function drawRoundedRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
) {
  const rad = Math.min(r, w / 2, h / 2)
  ctx.beginPath()
  ctx.moveTo(x + rad, y)
  ctx.arcTo(x + w, y, x + w, y + h, rad)
  ctx.arcTo(x + w, y + h, x, y + h, rad)
  ctx.arcTo(x, y + h, x, y, rad)
  ctx.arcTo(x, y, x + w, y, rad)
  ctx.closePath()
}

function drawBambooStick(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  color: string,
  rotDeg = 0,
) {
  ctx.save()
  ctx.translate(x, y)
  if (rotDeg) ctx.rotate((rotDeg * Math.PI) / 180)

  drawRoundedRect(ctx, -w / 2, -h / 2, w, h, w * 0.45)
  ctx.fillStyle = color
  ctx.fill()

  drawRoundedRect(ctx, -w * 0.16, -h * 0.36, w * 0.32, h * 0.72, w * 0.16)
  ctx.fillStyle = 'rgba(255,255,255,0.48)'
  ctx.fill()

  ctx.beginPath()
  ctx.moveTo(-w * 0.48, 0)
  ctx.lineTo(w * 0.48, 0)
  ctx.strokeStyle = '#ffffff'
  ctx.lineWidth = Math.max(2, w * 0.22)
  ctx.lineCap = 'round'
  ctx.stroke()
  ctx.restore()
}

function drawTileArtwork(ctx: CanvasRenderingContext2D, tile: number) {
  // Logical coordinate system matches 64 x 88, scaled 4x -> 256 x 352
  ctx.save()
  ctx.scale(4, 4)

  // Ivory glossy face background with subtle border inset
  const bgGrad = ctx.createLinearGradient(0, 0, 0, 88)
  bgGrad.addColorStop(0, '#ffffff')
  bgGrad.addColorStop(0.68, '#f5f8fb')
  bgGrad.addColorStop(1, '#e4ebf2')
  ctx.fillStyle = bgGrad
  ctx.fillRect(0, 0, 64, 88)

  // Subtle recessed inner bevel
  drawRoundedRect(ctx, 2.5, 2.5, 59, 83, 5)
  ctx.strokeStyle = 'rgba(180, 196, 212, 0.55)'
  ctx.lineWidth = 1.1
  ctx.stroke()

  if (tile >= 0 && tile <= 8) {
    // 万子
    ctx.textAlign = 'center'
    ctx.textBaseline = 'alphabetic'
    ctx.font = '900 32px "STKaiti", "KaiTi", "BiauKai", "Noto Serif CJK SC", serif'
    ctx.fillStyle = '#141b26'
    ctx.fillText(WAN_NUMS[tile], 32, 37)

    ctx.font = '900 35px "STKaiti", "KaiTi", "BiauKai", "Noto Serif CJK SC", serif'
    ctx.fillStyle = C_RED
    ctx.fillText('萬', 32, 76)
  } else if (tile === 9) {
    // 一筒
    ctx.beginPath()
    ctx.arc(32, 44, 24, 0, Math.PI * 2)
    ctx.fillStyle = '#136f5a'
    ctx.fill()
    ctx.lineWidth = 2
    ctx.strokeStyle = '#0d4f40'
    ctx.stroke()

    ctx.beginPath()
    ctx.arc(32, 44, 19, 0, Math.PI * 2)
    ctx.fillStyle = '#f8fafc'
    ctx.fill()

    ctx.save()
    ctx.setLineDash([5, 3])
    ctx.beginPath()
    ctx.arc(32, 44, 16, 0, Math.PI * 2)
    ctx.strokeStyle = '#137a3c'
    ctx.lineWidth = 2.2
    ctx.stroke()
    ctx.restore()

    ctx.beginPath()
    ctx.arc(32, 44, 11.5, 0, Math.PI * 2)
    ctx.fillStyle = C_RED
    ctx.fill()

    ctx.beginPath()
    ctx.arc(32, 44, 6.5, 0, Math.PI * 2)
    ctx.fillStyle = '#fff7ed'
    ctx.fill()

    ctx.beginPath()
    ctx.arc(32, 44, 3.2, 0, Math.PI * 2)
    ctx.fillStyle = C_RED
    ctx.fill()
  } else if (tile >= 10 && tile <= 17) {
    const pips: [number, number, number, string][] =
      tile === 10
        ? [
            [32, 26, 12.5, C_GREEN],
            [32, 62, 12.5, C_NAVY],
          ]
        : tile === 11
          ? [
              [20, 21, 10.2, C_GREEN],
              [32, 44, 10.2, C_RED],
              [44, 67, 10.2, C_NAVY],
            ]
          : tile === 12
            ? [
                [20, 25, 10.8, C_NAVY],
                [44, 25, 10.8, C_GREEN],
                [20, 63, 10.8, C_GREEN],
                [44, 63, 10.8, C_NAVY],
              ]
            : tile === 13
              ? [
                  [19, 22, 9.4, C_NAVY],
                  [45, 22, 9.4, C_GREEN],
                  [32, 44, 9.4, C_RED],
                  [19, 66, 9.4, C_GREEN],
                  [45, 66, 9.4, C_NAVY],
                ]
              : tile === 14
                ? [
                    [20, 20, 9.4, C_GREEN],
                    [44, 20, 9.4, C_GREEN],
                    [20, 50, 9.4, C_RED],
                    [44, 50, 9.4, C_RED],
                    [20, 71, 9.4, C_RED],
                    [44, 71, 9.4, C_RED],
                  ]
                : tile === 15
                  ? [
                      [16, 17, 8.2, C_GREEN],
                      [32, 24, 8.2, C_GREEN],
                      [48, 31, 8.2, C_GREEN],
                      [20, 53, 8.8, C_RED],
                      [44, 53, 8.8, C_RED],
                      [20, 72, 8.8, C_RED],
                      [44, 72, 8.8, C_RED],
                    ]
                  : tile === 16
                    ? [
                        [20, 16, 8.2, C_NAVY],
                        [44, 16, 8.2, C_NAVY],
                        [20, 34.5, 8.2, C_NAVY],
                        [44, 34.5, 8.2, C_NAVY],
                        [20, 53.5, 8.2, C_NAVY],
                        [44, 53.5, 8.2, C_NAVY],
                        [20, 72, 8.2, C_NAVY],
                        [44, 72, 8.2, C_NAVY],
                      ]
                    : [
                        [15, 20, 7.6, C_NAVY],
                        [32, 20, 7.6, C_NAVY],
                        [49, 20, 7.6, C_NAVY],
                        [15, 44, 7.6, C_RED],
                        [32, 44, 7.6, C_RED],
                        [49, 44, 7.6, C_RED],
                        [15, 68, 7.6, C_GREEN],
                        [32, 68, 7.6, C_GREEN],
                        [49, 68, 7.6, C_GREEN],
                      ]
    for (const [x, y, r, color] of pips) {
      drawCirclePip(ctx, x, y, r, color)
    }
  } else if (tile === 18) {
    // 一条：幺鸡
    ctx.beginPath()
    ctx.ellipse(32, 54, 13, 18, 0, 0, Math.PI * 2)
    ctx.fillStyle = '#14803c'
    ctx.fill()

    ctx.beginPath()
    ctx.ellipse(32, 56, 8.5, 12, 0, 0, Math.PI * 2)
    ctx.fillStyle = '#e6f7ec'
    ctx.fill()

    ctx.beginPath()
    ctx.moveTo(21, 50)
    ctx.bezierCurveTo(14, 58, 17, 72, 26, 76)
    ctx.lineTo(29, 66)
    ctx.closePath()
    ctx.fillStyle = '#116932'
    ctx.fill()

    ctx.beginPath()
    ctx.moveTo(43, 50)
    ctx.bezierCurveTo(50, 58, 47, 72, 38, 76)
    ctx.lineTo(35, 66)
    ctx.closePath()
    ctx.fillStyle = '#116932'
    ctx.fill()

    ctx.beginPath()
    ctx.moveTo(26, 71)
    ctx.lineTo(32, 82)
    ctx.lineTo(38, 71)
    ctx.closePath()
    ctx.fillStyle = C_RED
    ctx.fill()

    ctx.beginPath()
    ctx.arc(32, 27, 10.5, 0, Math.PI * 2)
    ctx.fillStyle = '#14803c'
    ctx.fill()

    ctx.beginPath()
    ctx.moveTo(29, 18)
    ctx.lineTo(32, 10)
    ctx.lineTo(35, 18)
    ctx.closePath()
    ctx.fillStyle = C_RED
    ctx.fill()

    ctx.beginPath()
    ctx.moveTo(32, 28)
    ctx.lineTo(45, 25)
    ctx.lineTo(36, 33)
    ctx.closePath()
    ctx.fillStyle = '#d97706'
    ctx.fill()

    ctx.beginPath()
    ctx.arc(29, 25, 2.6, 0, Math.PI * 2)
    ctx.fillStyle = '#ffffff'
    ctx.fill()

    ctx.beginPath()
    ctx.arc(29, 25, 1.2, 0, Math.PI * 2)
    ctx.fillStyle = '#111827'
    ctx.fill()

    ctx.beginPath()
    ctx.moveTo(26, 49)
    ctx.quadraticCurveTo(32, 54, 38, 49)
    ctx.strokeStyle = C_RED
    ctx.lineWidth = 2.4
    ctx.lineCap = 'round'
    ctx.stroke()
  } else if (tile >= 19 && tile <= 26) {
    const sticks: [number, number, number, number, string, number?][] =
      tile === 19
        ? [
            [32, 26, 9, 28, C_GREEN],
            [32, 62, 9, 28, C_GREEN],
          ]
        : tile === 20
          ? [
              [32, 26, 8.5, 27, C_GREEN],
              [20, 62, 8.5, 27, C_GREEN],
              [44, 62, 8.5, 27, C_GREEN],
            ]
          : tile === 21
            ? [
                [21, 26, 8.5, 27, C_GREEN],
                [43, 26, 8.5, 27, C_GREEN],
                [21, 62, 8.5, 27, C_GREEN],
                [43, 62, 8.5, 27, C_GREEN],
              ]
            : tile === 22
              ? [
                  [17, 25, 7.8, 26, C_GREEN],
                  [47, 25, 7.8, 26, C_GREEN],
                  [32, 44, 7.8, 26, C_RED],
                  [17, 63, 7.8, 26, C_GREEN],
                  [47, 63, 7.8, 26, C_GREEN],
                ]
              : tile === 23
                ? [
                    [17, 26, 7.6, 27, C_GREEN],
                    [32, 26, 7.6, 27, C_GREEN],
                    [47, 26, 7.6, 27, C_GREEN],
                    [17, 62, 7.6, 27, C_GREEN],
                    [32, 62, 7.6, 27, C_GREEN],
                    [47, 62, 7.6, 27, C_GREEN],
                  ]
                : tile === 24
                  ? [
                      [32, 19, 7.4, 20, C_RED],
                      [17, 45, 7.4, 20, C_GREEN],
                      [32, 45, 7.4, 20, C_GREEN],
                      [47, 45, 7.4, 20, C_GREEN],
                      [17, 69, 7.4, 20, C_GREEN],
                      [32, 69, 7.4, 20, C_GREEN],
                      [47, 69, 7.4, 20, C_GREEN],
                    ]
                  : tile === 25
                    ? [
                        [16, 23, 6.8, 23, C_GREEN],
                        [32, 23, 6.8, 23, C_GREEN],
                        [48, 23, 6.8, 23, C_GREEN],
                        [24, 44, 6.6, 22, C_GREEN, 26],
                        [40, 44, 6.6, 22, C_GREEN, -26],
                        [16, 65, 6.8, 23, C_GREEN],
                        [32, 65, 6.8, 23, C_GREEN],
                        [48, 65, 6.8, 23, C_GREEN],
                      ]
                    : [
                        [16, 20, 7.2, 20, C_GREEN],
                        [32, 20, 7.2, 20, C_RED],
                        [48, 20, 7.2, 20, C_GREEN],
                        [16, 44, 7.2, 20, C_GREEN],
                        [32, 44, 7.2, 20, C_RED],
                        [48, 44, 7.2, 20, C_GREEN],
                        [16, 68, 7.2, 20, C_GREEN],
                        [32, 68, 7.2, 20, C_RED],
                        [48, 68, 7.2, 20, C_GREEN],
                      ]
    for (const [x, y, w, h, color, rot] of sticks) {
      drawBambooStick(ctx, x, y, w, h, color, rot)
    }
  } else if (tile >= 27 && tile <= 30) {
    ctx.textAlign = 'center'
    ctx.textBaseline = 'alphabetic'
    ctx.font = '900 46px "STKaiti", "KaiTi", "BiauKai", "Noto Serif CJK SC", serif'
    ctx.fillStyle = '#172030'
    ctx.fillText(WIND_CHARS[tile - 27], 32, 61)
  } else if (tile === 31) {
    ctx.textAlign = 'center'
    ctx.textBaseline = 'alphabetic'
    ctx.font = '900 46px "STKaiti", "KaiTi", "BiauKai", "Noto Serif CJK SC", serif'
    ctx.fillStyle = C_RED
    ctx.fillText('中', 32, 62)
  } else if (tile === 32) {
    ctx.textAlign = 'center'
    ctx.textBaseline = 'alphabetic'
    ctx.font = '900 46px "STKaiti", "KaiTi", "BiauKai", "Noto Serif CJK SC", serif'
    ctx.fillStyle = C_GREEN
    ctx.fillText('發', 32, 61)
  } else if (tile === 33) {
    drawRoundedRect(ctx, 11, 13, 42, 62, 4)
    ctx.strokeStyle = '#1d4ed8'
    ctx.lineWidth = 3.6
    ctx.stroke()

    drawRoundedRect(ctx, 16, 18, 32, 52, 2)
    ctx.strokeStyle = '#3b82f6'
    ctx.lineWidth = 1.6
    ctx.stroke()

    ctx.beginPath()
    ctx.moveTo(16, 25)
    ctx.lineTo(23, 18)
    ctx.moveTo(48, 25)
    ctx.lineTo(41, 18)
    ctx.moveTo(16, 63)
    ctx.lineTo(23, 70)
    ctx.moveTo(48, 63)
    ctx.lineTo(41, 70)
    ctx.strokeStyle = '#1d4ed8'
    ctx.lineWidth = 1.8
    ctx.stroke()
  }

  ctx.restore()
}

export function getTileFaceTexture(tile: number, maxAnisotropy = 8): THREE.CanvasTexture {
  if (tile < 0 || tile > 33) {
    if (!blankFaceTexture) {
      const canvas = document.createElement('canvas')
      canvas.width = 128
      canvas.height = 176
      const ctx = canvas.getContext('2d')!
      ctx.fillStyle = '#f5f8fb'
      ctx.fillRect(0, 0, 128, 176)
      blankFaceTexture = new THREE.CanvasTexture(canvas)
      blankFaceTexture.colorSpace = THREE.SRGBColorSpace
    }
    return blankFaceTexture
  }

  const cached = faceTextureCache.get(tile)
  if (cached) return cached

  const canvas = document.createElement('canvas')
  canvas.width = 256
  canvas.height = 352
  const ctx = canvas.getContext('2d')!
  drawTileArtwork(ctx, tile)

  const tex = new THREE.CanvasTexture(canvas)
  tex.colorSpace = THREE.SRGBColorSpace
  tex.anisotropy = maxAnisotropy
  tex.needsUpdate = true
  faceTextureCache.set(tile, tex)
  return tex
}

/**
 * 动态绘制中央 3D 方位倒计时罗盘顶面贴图（1:1 复刻参考图银灰斜边金属盘 + 亮金色方位块 + 蓝色数字屏）
 */
export function drawCompassCanvas(
  canvas: HTMLCanvasElement,
  params: {
    winds: [string, string, string, string] // [bottom, right, top, left]
    activeRel: number // 0=bottom, 1=right, 2=top, 3=left, -1=none
    countdownText: string
    urgent: boolean
    wallRemain: number
  },
) {
  const ctx = canvas.getContext('2d')!
  const S = canvas.width
  const C = S / 2
  ctx.clearRect(0, 0, S, S)

  // 外圈金属斜边方框
  const frameGrad = ctx.createLinearGradient(0, 0, S, S)
  frameGrad.addColorStop(0, '#728aa0')
  frameGrad.addColorStop(0.5, '#3b4f64')
  frameGrad.addColorStop(1, '#263547')
  drawRoundedRect(ctx, 8, 8, S - 16, S - 16, 36)
  ctx.fillStyle = frameGrad
  ctx.fill()
  ctx.lineWidth = 6
  ctx.strokeStyle = '#9bb2c7'
  ctx.stroke()

  // 内底盘
  drawRoundedRect(ctx, 26, 26, S - 52, S - 52, 24)
  ctx.fillStyle = '#1b2838'
  ctx.fill()

  // 四个梯形方位扇区: 0=bottom, 1=right, 2=top, 3=left
  const inner = 28
  const outer = S - 28
  const polygons: [number, number][][] = [
    // bottom
    [
      [inner, outer],
      [outer, outer],
      [C, C],
    ],
    // right
    [
      [outer, inner],
      [outer, outer],
      [C, C],
    ],
    // top
    [
      [inner, inner],
      [outer, inner],
      [C, C],
    ],
    // left
    [
      [inner, inner],
      [inner, outer],
      [C, C],
    ],
  ]

  const labelPos: { x: number; y: number; rot: number }[] = [
    { x: C, y: S - 64, rot: 0 }, // bottom
    { x: S - 64, y: C, rot: -Math.PI / 2 }, // right
    { x: C, y: 64, rot: Math.PI }, // top
    { x: 64, y: C, rot: Math.PI / 2 }, // left
  ]

  for (let i = 0; i < 4; i++) {
    const lit = params.activeRel === i
    const pts = polygons[i]
    ctx.save()
    ctx.beginPath()
    ctx.moveTo(pts[0][0], pts[0][1])
    ctx.lineTo(pts[1][0], pts[1][1])
    ctx.lineTo(pts[2][0], pts[2][1])
    ctx.closePath()

    if (lit) {
      const g = ctx.createRadialGradient(C, C, 40, C, C, 240)
      g.addColorStop(0, '#ffea75')
      g.addColorStop(0.55, '#f2b01e')
      g.addColorStop(1, '#c97a08')
      ctx.fillStyle = g
      ctx.fill()
      ctx.lineWidth = 6
      ctx.strokeStyle = '#fff199'
      ctx.stroke()
    } else {
      const g = ctx.createRadialGradient(C, C, 30, C, C, 240)
      g.addColorStop(0, '#365678')
      g.addColorStop(1, '#263b54')
      ctx.fillStyle = g
      ctx.fill()
      ctx.lineWidth = 4
      ctx.strokeStyle = '#172434'
      ctx.stroke()
    }

    // 方位字（东/南/西/北）
    const lp = labelPos[i]
    ctx.translate(lp.x, lp.y)
    ctx.rotate(lp.rot)
    ctx.font = '900 46px "STKaiti", "KaiTi", "PingFang SC", serif'
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    ctx.fillStyle = lit ? '#fffef0' : '#96aec8'
    if (lit) {
      ctx.shadowColor = 'rgba(255, 224, 102, 0.9)'
      ctx.shadowBlur = 12
    }
    ctx.fillText(params.winds[i], 0, 0)
    ctx.restore()
  }

  // 外发光高亮边（指示当前出牌方位）
  if (params.activeRel >= 0 && params.activeRel <= 3) {
    ctx.save()
    ctx.strokeStyle = '#ffe55c'
    ctx.lineWidth = 9
    ctx.shadowColor = '#ffd524'
    ctx.shadowBlur = 16
    ctx.beginPath()
    if (params.activeRel === 0) {
      ctx.moveTo(46, outer - 2)
      ctx.lineTo(S - 46, outer - 2)
    } else if (params.activeRel === 1) {
      ctx.moveTo(outer - 2, 46)
      ctx.lineTo(outer - 2, S - 46)
    } else if (params.activeRel === 2) {
      ctx.moveTo(46, inner + 2)
      ctx.lineTo(S - 46, inner + 2)
    } else if (params.activeRel === 3) {
      ctx.moveTo(inner + 2, 46)
      ctx.lineTo(inner + 2, S - 46)
    }
    ctx.stroke()
    ctx.restore()
  }

  // 中心圆形深色 LCD 屏幕
  ctx.beginPath()
  ctx.arc(C, C, 102, 0, Math.PI * 2)
  ctx.fillStyle = '#091522'
  ctx.fill()
  ctx.lineWidth = 7
  ctx.strokeStyle = '#627d98'
  ctx.stroke()

  ctx.beginPath()
  ctx.arc(C, C, 92, 0, Math.PI * 2)
  const lcdGrad = ctx.createRadialGradient(C, C - 18, 12, C, C, 92)
  lcdGrad.addColorStop(0, '#102d47')
  lcdGrad.addColorStop(1, '#071422')
  ctx.fillStyle = lcdGrad
  ctx.fill()

  // 发光数字倒计时
  ctx.save()
  ctx.font = '800 84px "Consolas", "Courier New", monospace'
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillStyle = params.urgent ? '#ff6b6b' : '#58d8ff'
  ctx.shadowColor = params.urgent ? 'rgba(255, 80, 80, 0.9)' : 'rgba(64, 210, 255, 0.9)'
  ctx.shadowBlur = 16
  ctx.fillText(params.countdownText, C, C - 6)
  ctx.restore()

  // 余牌数量微标
  ctx.font = '700 24px "Microsoft YaHei", sans-serif'
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillStyle = '#9fe7e0'
  ctx.fillText(`余 ${params.wallRemain} 张`, C, C + 56)
}
