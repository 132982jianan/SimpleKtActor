import { proto } from '../proto/game_proto'
import type { ProtoView } from '../net/protoView'
import type { SlgBattleRenderFrame } from '../stores/slgStore'

/**
 * 确定性前端地形查询（与服务端 SlgTerrainMap.kt 算法 100% 镜像，零流量渲染 600×600 山河/森林/石桥/大道）。
 */
export function sampleTerrainType(x: number, y: number, mapSize = 600): number {
  const center = mapSize / 2
  const dx = x - center
  const dy = y - center
  const cheb = Math.max(Math.abs(dx), Math.abs(dy))
  if (cheb <= 14) return 0
  if (Math.abs(dx) <= 2 || Math.abs(dy) <= 2) return 5
  const radial = Math.hypot(dx, dy)
  const angle = Math.atan2(dy, dx)
  const meander = Math.sin(angle * 4.0) * 10.0 + Math.cos(angle * 3.0) * 6.0
  const onInnerRiver = Math.abs(radial - (88.0 + meander)) < 2.3
  const onOuterRiver = Math.abs(radial - (195.0 - meander * 0.8)) < 2.2
  if (onInnerRiver || onOuterRiver) {
    return Math.abs(Math.abs(dx) - Math.abs(dy)) <= 4 ? 4 : 3
  }
  const noise = Math.sin(x * 0.055 + y * 0.032) * Math.cos(x * 0.028 - y * 0.061)
  if (noise > 0.78 && cheb >= 35 && cheb <= center - 20) return 2
  if (noise < -0.35) return 1
  return 0
}

export interface SlgCameraState {
  centerX: number
  centerY: number
  zoom: number
  targetZoom: number
}

export interface SlgSpriteAtlas {
  castle?: HTMLImageElement
  wonder?: HTMLImageElement
  dragonLair?: HTMLImageElement
  farm?: HTMLImageElement
  wood?: HTMLImageElement
  stone?: HTMLImageElement
  gold?: HTMLImageElement
  barbarian?: HTMLImageElement
  wall?: HTMLImageElement
  embassy?: HTMLImageElement
  mage?: HTMLImageElement
  academy?: HTMLImageElement
  envTrees?: HTMLImageElement
  envMountain?: HTMLImageElement
  unitInfantry?: HTMLImageElement
  unitCavalry?: HTMLImageElement
  unitArcher?: HTMLImageElement
  unitMage?: HTMLImageElement
  unitInfantryWalk?: HTMLImageElement
  unitCavalryWalk?: HTMLImageElement
  unitArcherWalk?: HTMLImageElement
  unitMageWalk?: HTMLImageElement
  unitInfantryWalkBack?: HTMLImageElement
  unitCavalryWalkBack?: HTMLImageElement
  unitArcherWalkBack?: HTMLImageElement
  unitMageWalkBack?: HTMLImageElement
  unitInfantryAttack?: HTMLImageElement
  unitCavalryAttack?: HTMLImageElement
  unitArcherAttack?: HTMLImageElement
  unitMageAttack?: HTMLImageElement
}

export interface SlgRenderInput {
  ctx: CanvasRenderingContext2D
  width: number
  height: number
  mapSize: number
  camera: SlgCameraState
  nowMs: number
  serverTimeOffsetMs?: number
  myPlayerId: string
  myGuildId: string
  selectedObjId: string | null
  selectedTroopId: string | null
  objs: ProtoView<proto.ISlgMapObjBrief>[]
  troops: ProtoView<proto.ISlgTroopBrief>[]
  troopSyncAtMs?: Record<string, number>
  lines: ProtoView<proto.ISlgMarchLine>[]
  battles: SlgBattleRenderFrame[]
  macro: ProtoView<proto.ISlgMacroMapPush> | null
  sprites: SlgSpriteAtlas
  showGridCoords?: boolean
  searchBeacon?: { objId: string; x: number; y: number; name: string; setAtMs: number } | null
  selectedTile?: { x: number; y: number } | null
}

interface SmoothTroopPose {
  wx: number
  wy: number
  segIdx: number
  headingWorldDx: number
  headingWorldDy: number
  hasPath: boolean
}

const troopVisualPosMap = new Map<string, { wx: number; wy: number; lastSeenMs: number }>()
let lastRenderFrameMs = 0

const TILE_W = 54
const TILE_H = 32

/** 稳定哈希 [0, 1) — 世界坐标确定性随机，永不随缩放/视口奇偶变化 */
function hash2d(x: number, y: number): number {
  const s = Math.sin(x * 127.1 + y * 311.7) * 43758.5453123
  return s - Math.floor(s)
}

/** 2.5D 菱形等距世界坐标 -> 屏幕坐标 */
export function worldToScreen(
  wx: number,
  wy: number,
  cam: SlgCameraState,
  width: number,
  height: number,
): { sx: number; sy: number } {
  const dx = wx - cam.centerX
  const dy = wy - cam.centerY
  const sx = width * 0.5 + (dx - dy) * (TILE_W * 0.5) * cam.zoom
  const sy = height * 0.5 + (dx + dy) * (TILE_H * 0.5) * cam.zoom
  return { sx, sy }
}

/** 屏幕坐标 -> 2.5D 等距世界坐标 */
export function screenToWorld(
  sx: number,
  sy: number,
  cam: SlgCameraState,
  width: number,
  height: number,
): { wx: number; wy: number } {
  const rx = (sx - width * 0.5) / (TILE_W * 0.5 * cam.zoom)
  const ry = (sy - height * 0.5) / (TILE_H * 0.5 * cam.zoom)
  const dx = (rx + ry) * 0.5
  const dy = (ry - rx) * 0.5
  return { wx: cam.centerX + dx, wy: cam.centerY + dy }
}

/** 计算当前屏幕对应的世界视口包围盒（用于向 SLG 节点上报 AOI 视口） */
export function computeVisibleWorldBounds(
  cam: SlgCameraState,
  width: number,
  height: number,
  mapSize = 600,
): { minX: number; minY: number; maxX: number; maxY: number } {
  const corners = [
    screenToWorld(0, 0, cam, width, height),
    screenToWorld(width, 0, cam, width, height),
    screenToWorld(0, height, cam, width, height),
    screenToWorld(width, height, cam, width, height),
  ]
  let minX = mapSize
  let minY = mapSize
  let maxX = 0
  let maxY = 0
  for (const c of corners) {
    if (c.wx < minX) minX = c.wx
    if (c.wy < minY) minY = c.wy
    if (c.wx > maxX) maxX = c.wx
    if (c.wy > maxY) maxY = c.wy
  }
  return {
    minX: Math.max(0, Math.floor(minX) - 6),
    minY: Math.max(0, Math.floor(minY) - 6),
    maxX: Math.min(mapSize - 1, Math.ceil(maxX) + 6),
    maxY: Math.min(mapSize - 1, Math.ceil(maxY) + 6),
  }
}

/**
 * 7 层 2.5D 万国觉醒风无闪烁大地图权威渲染器：
 * - 彻底摒弃按帧步进的格子棋盘重绘，采用平滑暖橄榄草坪 + 固定世界格点有机沙土/生态斑块 + 矢量平滑蜿蜒河流与大道；
 * - 所有山脉与森林均使用固定世界锚点的 2.5D 手绘透明精灵，无极缩放全程零闪烁；
 * - 所有建筑与资源点均使用 2.5D 透明精灵 + 左下斜向柔和投影 + 万国觉醒风斜角铭牌与六边形银灰等级徽标；
 * - 行军线采用流动方向尖箭头（>>>> / <<<<），部队采用真实 2.5D 兵种编队精灵并自动按行军朝向左右翻转。
 */
export function renderSlgWorldFrame(input: SlgRenderInput) {
  const { ctx, width, height, camera } = input
  ctx.save()

  const zoom = camera.zoom
  // 战术视野与战略沙盘平滑交叉淡入淡出（彻底杜绝 0.34 硬切闪屏）
  const tacticalAlpha = Math.max(0, Math.min(1, (zoom - 0.25) / 0.14))
  const macroAlpha = Math.max(0, Math.min(1, (0.37 - zoom) / 0.14))

  if (tacticalAlpha > 0.01) {
    ctx.save()
    ctx.globalAlpha = tacticalAlpha
    const smoothPoses = resolveSmoothTroopPoses(input)
    renderSmoothMeadowGround(input)
    renderSmoothRiversAndRoads(input)
    renderTerritoryLayer(input)
    if (input.showGridCoords) {
      renderGridCoordsBaseLayer(input)
    }
    renderWorldSceneryAndObjectsLayer(input)
    renderMarchLinesLayer(input, smoothPoses)
    renderTroopsLayer(input, smoothPoses)
    renderBattleVfxLayer(input)
    if (input.searchBeacon) {
      renderSearchBeaconOverlay(input)
    }
    if (input.selectedTile) {
      renderSelectedTilePreview(input)
    }
    if (input.showGridCoords) {
      renderGridCoordsTopOverlay(input, smoothPoses)
    }
    ctx.restore()
  }

  if (macroAlpha > 0.01) {
    ctx.save()
    ctx.globalAlpha = macroAlpha
    renderMacroStrategicMap(input)
    ctx.restore()
  }

  // 轻微柔和的云雾过渡层（仅在切换区间极低透明度过渡，不遮挡、不闪烁）
  if (zoom >= 0.24 && zoom <= 0.44) {
    const mid = 1 - Math.abs(zoom - 0.34) / 0.10
    const mistAlpha = Math.max(0, mid) * 0.24
    if (mistAlpha > 0.01) {
      const g = ctx.createRadialGradient(
        width * 0.5,
        height * 0.5,
        Math.min(width, height) * 0.12,
        width * 0.5,
        height * 0.5,
        Math.max(width, height) * 0.72,
      )
      g.addColorStop(0, `rgba(241, 245, 232, ${mistAlpha * 0.5})`)
      g.addColorStop(1, `rgba(225, 234, 210, ${mistAlpha})`)
      ctx.fillStyle = g
      ctx.fillRect(0, 0, width, height)
    }
  }

  ctx.restore()
}

/**
 * Layer 1A: 万国觉醒风平滑 sunlit 暖橄榄草坪底色 + 固定世界坐标锚定的有机草地/沙土地貌斑块（零格子闪烁！）
 */
function renderSmoothMeadowGround(input: SlgRenderInput) {
  const { ctx, width, height, camera, mapSize } = input

  // 温暖干净的日光橄榄草绿底色（对标万国觉醒参考图 #92ad65 ~ #85a158）
  const baseGrad = ctx.createLinearGradient(0, 0, width * 0.35, height)
  baseGrad.addColorStop(0, '#96b16a')
  baseGrad.addColorStop(0.55, '#8ca85f')
  baseGrad.addColorStop(1, '#829e57')
  ctx.fillStyle = baseGrad
  ctx.fillRect(0, 0, width, height)

  const bounds = computeVisibleWorldBounds(camera, width, height, mapSize)

  // 固定世界晶格 stride=16（绝不随 zoom 奇偶变化！缩放时绝对静止不跳动）
  const patchStride = 16
  const startX = Math.floor(bounds.minX / patchStride) * patchStride
  const startY = Math.floor(bounds.minY / patchStride) * patchStride

  for (let wy = startY; wy <= bounds.maxY + patchStride; wy += patchStride) {
    for (let wx = startX; wx <= bounds.maxX + patchStride; wx += patchStride) {
      const h1 = hash2d(wx, wy)
      const h2 = hash2d(wx + 37, wy + 91)
      const px = wx + (h1 - 0.5) * patchStride * 0.7
      const py = wy + (h2 - 0.5) * patchStride * 0.7
      const { sx, sy } = worldToScreen(px, py, camera, width, height)
      const rx = (4.8 + h1 * 5.2) * TILE_W * 0.5 * camera.zoom
      const ry = (4.8 + h2 * 4.4) * TILE_H * 0.5 * camera.zoom
      if (sx + rx < 0 || sx - rx > width || sy + ry < 0 || sy - ry > height) continue

      const t = sampleTerrainType(Math.round(px), Math.round(py), mapSize)
      let c0: string
      let c1: string
      if (t === 1) {
        // 森林区柔和深翠林地底色
        c0 = 'rgba(104, 136, 68, 0.34)'
        c1 = 'rgba(104, 136, 68, 0)'
      } else if (t === 2) {
        // 山麓岩土暖灰底色
        c0 = 'rgba(145, 138, 112, 0.42)'
        c1 = 'rgba(145, 138, 112, 0)'
      } else if (h1 > 0.68) {
        // 万国觉醒风格的柔和暖沙土斑块
        c0 = 'rgba(186, 170, 122, 0.28)'
        c1 = 'rgba(186, 170, 122, 0)'
      } else if (h1 < 0.34) {
        // 阳光照耀的亮嫩绿草坪块
        c0 = 'rgba(164, 192, 108, 0.28)'
        c1 = 'rgba(164, 192, 108, 0)'
      } else {
        continue
      }

      ctx.save()
      ctx.translate(sx, sy)
      ctx.scale(1, ry / Math.max(1, rx))
      const g = ctx.createRadialGradient(0, 0, rx * 0.12, 0, 0, rx)
      g.addColorStop(0, c0)
      g.addColorStop(1, c1)
      ctx.fillStyle = g
      ctx.beginPath()
      ctx.arc(0, 0, rx, 0, Math.PI * 2)
      ctx.fill()
      ctx.restore()
    }
  }
}

/**
 * Layer 1B: 连续平滑矢量河流、帝国石板大道与石桥（与 SlgTerrainMap.kt 参数方程 100% 同步，任意缩放无锯齿无闪烁）
 */
function renderSmoothRiversAndRoads(input: SlgRenderInput) {
  const { ctx, width, height, camera, mapSize, nowMs } = input
  const center = mapSize / 2
  const z = camera.zoom

  // 1) 东西 / 南北帝国古道
  const drawImperialRoad = (x0: number, y0: number, x1: number, y1: number) => {
    const p0 = worldToScreen(x0, y0, camera, width, height)
    const p1 = worldToScreen(x1, y1, camera, width, height)
    ctx.save()
    ctx.lineCap = 'round'
    // 泥土路缘
    ctx.strokeStyle = 'rgba(155, 141, 102, 0.55)'
    ctx.lineWidth = Math.max(4, 34 * z)
    ctx.beginPath()
    ctx.moveTo(p0.sx, p0.sy)
    ctx.lineTo(p1.sx, p1.sy)
    ctx.stroke()
    // 暖沙石路心
    ctx.strokeStyle = 'rgba(196, 180, 136, 0.65)'
    ctx.lineWidth = Math.max(2, 20 * z)
    ctx.beginPath()
    ctx.moveTo(p0.sx, p0.sy)
    ctx.lineTo(p1.sx, p1.sy)
    ctx.stroke()
    ctx.restore()
  }
  drawImperialRoad(16, center, mapSize - 16, center)
  drawImperialRoad(center, 16, center, mapSize - 16)

  // 2) 内环 & 外环蜿蜒护城大河（矢量闭环平滑绘制）
  const drawRiverRing = (baseRadius: number, meanderSign: number) => {
    const segments = 160
    ctx.save()
    ctx.beginPath()
    for (let i = 0; i <= segments; i++) {
      const angle = (i / segments) * Math.PI * 2
      const meander = Math.sin(angle * 4.0) * 10.0 + Math.cos(angle * 3.0) * 6.0
      const r = baseRadius + meander * meanderSign
      const wx = center + Math.cos(angle) * r
      const wy = center + Math.sin(angle) * r
      const pt = worldToScreen(wx, wy, camera, width, height)
      if (i === 0) ctx.moveTo(pt.sx, pt.sy)
      else ctx.lineTo(pt.sx, pt.sy)
    }
    ctx.closePath()
    ctx.lineJoin = 'round'

    // 河岸浅沙滩
    ctx.strokeStyle = 'rgba(189, 175, 128, 0.82)'
    ctx.lineWidth = Math.max(5, 44 * z)
    ctx.stroke()
    // 浅水碧绿带
    ctx.strokeStyle = '#5ab0c0'
    ctx.lineWidth = Math.max(3.5, 31 * z)
    ctx.stroke()
    // 深水蔚蓝河心
    ctx.strokeStyle = '#338bb3'
    ctx.lineWidth = Math.max(2, 19 * z)
    ctx.stroke()

    // 柔和流动水波光纹
    if (z >= 0.45) {
      ctx.strokeStyle = 'rgba(204, 244, 255, 0.38)'
      ctx.lineWidth = Math.max(1.2, 3.2 * z)
      ctx.setLineDash([14 * z, 22 * z])
      ctx.lineDashOffset = -(nowMs * 0.015) % (36 * z)
      ctx.stroke()
    }
    ctx.restore()

    // 4 座对角线石桥（45°, 135°, 225°, 315°）
    const bridgeAngles = [Math.PI * 0.25, Math.PI * 0.75, Math.PI * 1.25, Math.PI * 1.75]
    for (const angle of bridgeAngles) {
      const meander = Math.sin(angle * 4.0) * 10.0 + Math.cos(angle * 3.0) * 6.0
      const r = baseRadius + meander * meanderSign
      const pIn = worldToScreen(center + Math.cos(angle) * (r - 4.2), center + Math.sin(angle) * (r - 4.2), camera, width, height)
      const pOut = worldToScreen(center + Math.cos(angle) * (r + 4.2), center + Math.sin(angle) * (r + 4.2), camera, width, height)
      ctx.save()
      ctx.lineCap = 'butt'
      ctx.strokeStyle = '#7c6f58'
      ctx.lineWidth = Math.max(4, 26 * z)
      ctx.beginPath()
      ctx.moveTo(pIn.sx, pIn.sy)
      ctx.lineTo(pOut.sx, pOut.sy)
      ctx.stroke()

      ctx.strokeStyle = '#c9b896'
      ctx.lineWidth = Math.max(2.5, 18 * z)
      ctx.beginPath()
      ctx.moveTo(pIn.sx, pIn.sy)
      ctx.lineTo(pOut.sx, pOut.sy)
      ctx.stroke()
      ctx.restore()
    }
  }

  drawRiverRing(88.0, 1.0)
  drawRiverRing(195.0, -0.8)
}

/**
 * Layer 2: 联盟领地边界（万国觉醒风醒目红/青光带边界，干净通透）
 */
function renderTerritoryLayer(input: SlgRenderInput) {
  const { ctx, width, height, camera, objs, myGuildId } = input
  for (const obj of objs) {
    if (obj.objType !== 8 && obj.objType !== 9) continue
    const radius = obj.objType === 9 ? 5.5 : 3.5
    const { sx, sy } = worldToScreen(Number(obj.x), Number(obj.y), camera, width, height)
    const rx = radius * TILE_W * 0.5 * camera.zoom
    const ry = radius * TILE_H * 0.5 * camera.zoom
    const isMine = myGuildId && String(obj.guildId) === myGuildId
    ctx.save()
    ctx.beginPath()
    ctx.moveTo(sx, sy - ry)
    ctx.lineTo(sx + rx, sy)
    ctx.lineTo(sx, sy + ry)
    ctx.lineTo(sx - rx, sy)
    ctx.closePath()
    ctx.fillStyle = isMine ? 'rgba(56, 189, 248, 0.10)' : 'rgba(239, 68, 68, 0.08)'
    ctx.fill()
    // 外缘柔光边
    ctx.lineWidth = Math.max(2, 5 * camera.zoom)
    ctx.strokeStyle = isMine ? 'rgba(56, 189, 248, 0.28)' : 'rgba(239, 68, 68, 0.28)'
    ctx.stroke()
    // 锐利主界线
    ctx.lineWidth = Math.max(1.4, 2.4 * camera.zoom)
    ctx.strokeStyle = isMine ? 'rgba(56, 189, 248, 0.92)' : 'rgba(239, 68, 68, 0.88)'
    ctx.stroke()
    ctx.restore()
  }
}

interface DepthItem {
  depth: number
  kind: 'tree' | 'mountain' | 'obj'
  wx: number
  wy: number
  scaleVar?: number
  flip?: boolean
  obj?: ProtoView<proto.ISlgMapObjBrief>
}

/**
 * Layer 3: 统一深度排序绘制森林群、山脉与大地图全部 2.5D 建筑实体（自然前后遮挡 + 零闪烁！）
 */
function renderWorldSceneryAndObjectsLayer(input: SlgRenderInput) {
  const { ctx, width, height, camera, mapSize, objs, selectedObjId, myPlayerId, myGuildId, sprites, nowMs } = input
  const bounds = computeVisibleWorldBounds(camera, width, height, mapSize)
  const items: DepthItem[] = []

  // 建立实体占据位置快速索引，避免树木或山峰盖在城堡/资源点正上方
  const objCoords = objs.map(o => ({ x: Number(o.x), y: Number(o.y) }))
  const isNearAnyObj = (wx: number, wy: number, minDist = 3.2) => {
    for (let i = 0; i < objCoords.length; i++) {
      if (Math.abs(objCoords[i].x - wx) < minDist && Math.abs(objCoords[i].y - wy) < minDist) return true
    }
    return false
  }

  // 1) 固定世界格点采集森林簇 & 山脉群（固定步长 stride=7，绝不因缩放变化步长！）
  if (camera.zoom >= 0.32) {
    const stride = 7
    const startX = Math.floor(bounds.minX / stride) * stride
    const startY = Math.floor(bounds.minY / stride) * stride
    for (let wy = startY; wy <= bounds.maxY; wy += stride) {
      for (let wx = startX; wx <= bounds.maxX; wx += stride) {
        const h1 = hash2d(wx, wy)
        const h2 = hash2d(wx + 19, wy + 53)
        const jx = wx + (h1 - 0.5) * 3.8
        const jy = wy + (h2 - 0.5) * 3.8
        if (jx < 4 || jy < 4 || jx > mapSize - 4 || jy > mapSize - 4) continue
        const t = sampleTerrainType(Math.round(jx), Math.round(jy), mapSize)
        if (t !== 1 && t !== 2) continue
        if (isNearAnyObj(jx, jy, t === 2 ? 4.2 : 3.2)) continue

        items.push({
          depth: jx + jy,
          kind: t === 2 ? 'mountain' : 'tree',
          wx: jx,
          wy: jy,
          scaleVar: 0.85 + h1 * 0.35,
          flip: h2 > 0.5,
        })
      }
    }
  }

  // 2) 加入所有真实世界实体
  for (const obj of objs) {
    const ox = Number(obj.x)
    const oy = Number(obj.y)
    items.push({
      depth: ox + oy,
      kind: 'obj',
      wx: ox,
      wy: oy,
      obj,
    })
  }

  // 按等距深度 (x + y) 从远到近统一绘制
  items.sort((a, b) => a.depth - b.depth)

  for (const item of items) {
    const { sx, sy } = worldToScreen(item.wx, item.wy, camera, width, height)
    if (sx < -170 || sx > width + 170 || sy < -170 || sy > height + 170) continue

    if (item.kind === 'tree') {
      drawTreeCluster(ctx, sx, sy, camera.zoom * (item.scaleVar ?? 1), !!item.flip, sprites)
    } else if (item.kind === 'mountain') {
      drawMountainCluster(ctx, sx, sy, camera.zoom * (item.scaleVar ?? 1), !!item.flip, sprites)
    } else if (item.obj) {
      drawMapObject(
        ctx,
        sx,
        sy,
        camera,
        item.obj,
        selectedObjId,
        myPlayerId,
        myGuildId,
        sprites,
        nowMs,
        input.serverTimeOffsetMs ?? 0,
      )
    }
  }
}

function drawTreeCluster(
  ctx: CanvasRenderingContext2D,
  sx: number,
  sy: number,
  scale: number,
  flip: boolean,
  sprites: SlgSpriteAtlas,
) {
  // 左下角柔和斜投影（万国觉醒日光方向：右上光照 -> 左下投影）
  ctx.save()
  ctx.translate(sx - 12 * scale, sy + 6 * scale)
  ctx.rotate(-0.22)
  ctx.fillStyle = 'rgba(30, 48, 18, 0.26)'
  ctx.beginPath()
  ctx.ellipse(0, 0, 34 * scale, 15 * scale, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.restore()

  const img = sprites.envTrees
  if (img?.complete && img.naturalWidth > 0) {
    const w = 98 * scale
    const h = (img.naturalHeight / img.naturalWidth) * w
    ctx.save()
    ctx.translate(sx, sy)
    if (flip) ctx.scale(-1, 1)
    ctx.drawImage(img, -w * 0.5, -h * 0.80, w, h)
    ctx.restore()
  } else {
    // 兜底柔和手绘树冠（绝不使用尖锐三角形）
    ctx.fillStyle = '#3b7229'
    ctx.beginPath()
    ctx.arc(sx, sy - 10 * scale, 14 * scale, 0, Math.PI * 2)
    ctx.fill()
    ctx.fillStyle = '#5c9c3a'
    ctx.beginPath()
    ctx.arc(sx + 4 * scale, sy - 14 * scale, 9 * scale, 0, Math.PI * 2)
    ctx.fill()
  }
}

function drawMountainCluster(
  ctx: CanvasRenderingContext2D,
  sx: number,
  sy: number,
  scale: number,
  flip: boolean,
  sprites: SlgSpriteAtlas,
) {
  ctx.save()
  ctx.translate(sx - 18 * scale, sy + 9 * scale)
  ctx.rotate(-0.20)
  ctx.fillStyle = 'rgba(32, 42, 24, 0.30)'
  ctx.beginPath()
  ctx.ellipse(0, 0, 52 * scale, 22 * scale, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.restore()

  const img = sprites.envMountain
  if (img?.complete && img.naturalWidth > 0) {
    const w = 136 * scale
    const h = (img.naturalHeight / img.naturalWidth) * w
    ctx.save()
    ctx.translate(sx, sy)
    if (flip) ctx.scale(-1, 1)
    ctx.drawImage(img, -w * 0.5, -h * 0.78, w, h)
    ctx.restore()
  }
}

/**
 * 绘制单个大地图 2.5D 建筑实体：
 * 1) 左下角日光斜投影 + 底部接触阴影（呈现极佳的 3D 立体悬浮感，对标用户放大参考图）；
 * 2) 全部 13 类实体均映射到高清 2.5D 透明精灵；
 * 3) 万国觉醒风尖角深橄榄铭牌 + 正下方银白金属六边形等级徽章！
 */
function formatCanvasDuration(totalSec: number): string {
  const sec = Math.max(0, Math.floor(totalSec))
  const h = Math.floor(sec / 3600)
  const m = Math.floor((sec % 3600) / 60)
  const s = sec % 60
  const pad = (v: number) => String(v).padStart(2, '0')
  if (h > 0) return `${pad(h)}:${pad(m)}:${pad(s)}`
  return `${pad(m)}:${pad(s)}`
}

function drawMapObject(
  ctx: CanvasRenderingContext2D,
  sx: number,
  sy: number,
  camera: SlgCameraState,
  obj: ProtoView<proto.ISlgMapObjBrief>,
  selectedObjId: string | null,
  myPlayerId: string,
  myGuildId: string,
  sprites: SlgSpriteAtlas,
  nowMs: number,
  serverTimeOffsetMs = 0,
) {
  const isSelected = selectedObjId === String(obj.objId)
  const objType = Number(obj.objType || 1)
  const fp = Number(obj.footprint || 1)
  const scale = camera.zoom * (0.76 + fp * 0.22)
  const serverNowMs = nowMs + serverTimeOffsetMs
  const isMyCity = objType === 1 && String(obj.ownerPlayerId) === myPlayerId && myPlayerId !== ''
  const isAllyCity = objType === 1 && !isMyCity && Boolean(myGuildId) && String(obj.guildId) === myGuildId
  const isEnemyCity = objType === 1 && !isMyCity && !isAllyCity

  // 1) 万国觉醒式左下斜向日光投射影 + 底部紧贴接触阴影（干净通透的立体感！）
  ctx.save()
  ctx.translate(sx - 16 * scale, sy + 7 * scale)
  ctx.rotate(-0.28)
  ctx.fillStyle = 'rgba(26, 40, 16, 0.34)'
  ctx.beginPath()
  ctx.ellipse(0, 0, 32 * scale, 15 * scale, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.restore()

  ctx.fillStyle = 'rgba(18, 28, 12, 0.28)'
  ctx.beginPath()
  ctx.ellipse(sx, sy + 4 * scale, 26 * scale, 12 * scale, 0, 0, Math.PI * 2)
  ctx.fill()

  // 选中呼吸金环
  if (isSelected) {
    const pulse = 1 + Math.sin(nowMs * 0.008) * 0.06
    ctx.save()
    ctx.strokeStyle = '#fde047'
    ctx.lineWidth = Math.max(2, 2.8 * camera.zoom)
    ctx.beginPath()
    ctx.ellipse(sx, sy + 4 * scale, 35 * scale * pulse, 18 * scale * pulse, 0, 0, Math.PI * 2)
    ctx.stroke()
    ctx.restore()
  }

  // 阵营识别底座光环（敌方主城鲜红、同盟盟友天蓝，一眼分辨敌我）
  if (isEnemyCity || isAllyCity) {
    ctx.save()
    ctx.fillStyle = isEnemyCity ? 'rgba(239, 68, 68, 0.16)' : 'rgba(56, 189, 248, 0.16)'
    ctx.strokeStyle = isEnemyCity ? 'rgba(248, 113, 113, 0.78)' : 'rgba(56, 189, 248, 0.78)'
    ctx.lineWidth = Math.max(1.5, 2.2 * camera.zoom)
    ctx.beginPath()
    ctx.ellipse(sx, sy + 4 * scale, 31 * scale, 15 * scale, 0, 0, Math.PI * 2)
    ctx.fill()
    ctx.stroke()
    ctx.restore()
  }

  // 主城和平护盾：先绘制底座地面光环（位于城堡背后，形成前后遮挡的真 3D 空间包裹感）
  const shieldEndMs = Number(obj.shieldEndTimeMs || 0)
  const hasPeaceShield = objType === 1 && shieldEndMs > serverNowMs
  if (hasPeaceShield) {
    drawPeaceShieldBackRing(ctx, sx, sy, scale, nowMs)
  }

  // 2) 实体 2.5D 高清透明精灵
  ctx.save()
  if (obj.crossShadow) ctx.globalAlpha = 0.54

  const { img, baseWidth, anchorY } = resolveObjSprite(objType, sprites)
  if (img?.complete && img.naturalWidth > 0) {
    const drawW = baseWidth * scale
    const drawH = (img.naturalHeight / img.naturalWidth) * drawW
    ctx.drawImage(img, sx - drawW * 0.5, sy - drawH * anchorY, drawW, drawH)
  } else {
    // 精灵加载前的极简柔和兜底（不会出现大红大绿几何色块）
    ctx.fillStyle = '#d6c39c'
    ctx.beginPath()
    ctx.ellipse(sx, sy - 8 * scale, 18 * scale, 12 * scale, 0, 0, Math.PI * 2)
    ctx.fill()
  }

  // 主城 3D 立体菲涅尔能量穹顶护盾（完整包裹城堡尖顶与城墙 + 六边形蜂窝扫光 + 玻璃弧面高光 + 上升护盾粒子）
  if (hasPeaceShield) {
    drawPeaceShieldFrontDome(ctx, sx, sy, scale, nowMs)
    // 护盾穹顶上方紧凑剩余倒计时胶囊
    if (camera.zoom >= 0.58) {
      const remainSec = Math.max(1, Math.ceil((shieldEndMs - serverNowMs) / 1000))
      const shieldText = `🛡 ${formatCanvasDuration(remainSec)}`
      const fSize = Math.max(9, Math.round(10 * Math.min(camera.zoom, 1.15)))
      ctx.save()
      ctx.font = `800 ${fSize}px ui-monospace, SFMono-Regular, Consolas, monospace`
      const tw = ctx.measureText(shieldText).width
      const pw = tw + 12
      const ph = fSize + 6
      const py = sy - 74 * scale
      ctx.fillStyle = 'rgba(8, 36, 56, 0.88)'
      roundRect(ctx, sx - pw * 0.5, py, pw, ph, ph * 0.5)
      ctx.fill()
      ctx.strokeStyle = 'rgba(125, 211, 252, 0.85)'
      ctx.lineWidth = 1.2
      ctx.stroke()
      ctx.fillStyle = '#e0f2fe'
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillText(shieldText, sx, py + ph * 0.53)
      ctx.restore()
    }
  }

  // 主城城墙耐久血条（仅受损或燃烧时在城堡上方显示，平时满血保持画面干净）
  const wallRatio = Math.max(0, Math.min(1, Number(obj.hpRatioPermille ?? 1000) / 1000))
  if (objType === 1 && (wallRatio < 0.999 || obj.burning) && camera.zoom >= 0.52) {
    const barW = Math.max(52, 58 * Math.min(camera.zoom, 1.25))
    const barH = 7
    const bx = sx - barW * 0.5
    const by = sy - (hasPeaceShield ? 84 : 62) * scale
    ctx.save()
    ctx.fillStyle = 'rgba(15, 23, 42, 0.9)'
    roundRect(ctx, bx, by, barW, barH, 3.5)
    ctx.fill()
    ctx.strokeStyle = obj.burning ? 'rgba(251, 146, 60, 0.9)' : 'rgba(255, 255, 255, 0.25)'
    ctx.lineWidth = 1
    ctx.stroke()
    const fillColor = wallRatio > 0.5 ? '#4ade80' : wallRatio > 0.25 ? '#f59e0b' : '#ef4444'
    if (wallRatio > 0.005) {
      ctx.fillStyle = fillColor
      roundRect(ctx, bx + 1, by + 1, Math.max(3, (barW - 2) * wallRatio), barH - 2, 2.5)
      ctx.fill()
    }
    if (obj.burning) {
      ctx.font = '700 10px "PingFang SC", "Microsoft YaHei", sans-serif'
      ctx.fillStyle = '#fb923c'
      ctx.textAlign = 'center'
      ctx.textBaseline = 'bottom'
      ctx.fillText(`🔥 ${Math.round(wallRatio * 100)}%`, sx, by - 2)
    }
    ctx.restore()
  }

  // 主城燃烧火焰粒子
  if (obj.burning) {
    const flicker = Math.sin(nowMs * 0.015 + Number(obj.x)) * 3 * scale
    ctx.fillStyle = 'rgba(249, 115, 22, 0.88)'
    ctx.beginPath()
    ctx.arc(sx + 8 * scale, sy - 24 * scale + flicker * 0.3, 7 * scale, 0, Math.PI * 2)
    ctx.fill()
  }
  ctx.restore()

  // 3) 万国觉醒风尖角铭牌（己方翠绿 / 同盟天蓝 / 敌对鲜红）+ 正下方银白金属六边形等级徽标
  if (camera.zoom >= 0.52) {
    const rawName = (obj.name || '').replace(/^Lv\.\d+\s*/i, '') || defaultObjName(objType)
    const baseName = obj.guildName ? `[${obj.guildName}]${rawName}` : rawName
    const displayName = isEnemyCity ? `⚔ ${baseName}` : baseName
    const levelText = String(Math.max(1, Number(obj.level || 1)))

    const fontSize = Math.max(10, Math.round(11.5 * Math.min(camera.zoom, 1.22)))
    ctx.save()
    ctx.font = `700 ${fontSize}px "PingFang SC", "Microsoft YaHei", sans-serif`
    const textW = ctx.measureText(displayName).width
    const ribbonW = Math.max(54, textW + 22)
    const ribbonH = fontSize + 7
    const tip = ribbonH * 0.42
    const ry = sy + (hasPeaceShield ? 21 : 9) * scale

    // 尖角六边形飘带底板（对标用户放大截图 media_1797313146247_4bfb6988.png）
    ctx.beginPath()
    ctx.moveTo(sx - ribbonW * 0.5 + tip, ry)
    ctx.lineTo(sx + ribbonW * 0.5 - tip, ry)
    ctx.lineTo(sx + ribbonW * 0.5, ry + ribbonH * 0.5)
    ctx.lineTo(sx + ribbonW * 0.5 - tip, ry + ribbonH)
    ctx.lineTo(sx - ribbonW * 0.5 + tip, ry + ribbonH)
    ctx.lineTo(sx - ribbonW * 0.5, ry + ribbonH * 0.5)
    ctx.closePath()

    ctx.fillStyle = isEnemyCity
      ? 'rgba(118, 20, 20, 0.92)'
      : isAllyCity
        ? 'rgba(14, 52, 78, 0.90)'
        : objType === 6 || objType === 7
          ? 'rgba(66, 20, 18, 0.88)'
          : objType === 12
            ? 'rgba(72, 48, 12, 0.92)'
            : 'rgba(34, 42, 24, 0.86)'
    ctx.fill()
    ctx.strokeStyle = isMyCity
      ? 'rgba(110, 231, 67, 0.65)'
      : isAllyCity
        ? 'rgba(56, 189, 248, 0.78)'
        : isEnemyCity
          ? 'rgba(248, 113, 113, 0.85)'
          : objType === 12
            ? 'rgba(251, 191, 36, 0.75)'
            : 'rgba(18, 24, 14, 0.75)'
    ctx.lineWidth = isEnemyCity || isAllyCity ? 1.4 : 1
    ctx.stroke()

    // 铭牌文字（己方翠绿、盟友天蓝、敌对领主亮红、野怪红橙、其余亮白）
    ctx.fillStyle = isMyCity
      ? '#6ee743'
      : isAllyCity
        ? '#67e8f9'
        : isEnemyCity
          ? '#fecaca'
          : objType === 6 || objType === 7
            ? '#fca5a5'
            : objType === 12
              ? '#fde047'
              : '#f8fafc'
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    ctx.fillText(displayName, sx, ry + ribbonH * 0.52)

    // 正下方银白金属六边形等级徽章（紧贴铭牌底边！）
    const hexW = Math.max(20, levelText.length * 7 + 14)
    const hexH = Math.max(13, Math.round(fontSize * 1.15))
    const hx = sx
    const hy = ry + ribbonH - 1
    const hTip = hexH * 0.38

    const hexGrad = ctx.createLinearGradient(hx, hy, hx, hy + hexH)
    hexGrad.addColorStop(0, '#ffffff')
    hexGrad.addColorStop(0.55, '#e2e8f0')
    hexGrad.addColorStop(1, '#94a3b8')

    ctx.beginPath()
    ctx.moveTo(hx - hexW * 0.5 + hTip, hy)
    ctx.lineTo(hx + hexW * 0.5 - hTip, hy)
    ctx.lineTo(hx + hexW * 0.5, hy + hexH * 0.5)
    ctx.lineTo(hx + hexW * 0.5 - hTip, hy + hexH)
    ctx.lineTo(hx - hexW * 0.5 + hTip, hy + hexH)
    ctx.lineTo(hx - hexW * 0.5, hy + hexH * 0.5)
    ctx.closePath()
    ctx.fillStyle = hexGrad
    ctx.fill()
    ctx.strokeStyle = '#334155'
    ctx.lineWidth = 1.1
    ctx.stroke()

    ctx.fillStyle = '#0f172a'
    ctx.font = `800 ${Math.max(9, fontSize - 1)}px "Segoe UI", sans-serif`
    ctx.fillText(levelText, hx, hy + hexH * 0.54)
    ctx.restore()
  }
}

/**
 * 3D 和平护盾底层：贴地等距能量基座环（画在城堡精灵之后，后半弧自然被城墙遮挡，形成真实 3D 环绕透视）
 */
function drawPeaceShieldBackRing(
  ctx: CanvasRenderingContext2D,
  sx: number,
  sy: number,
  scale: number,
  nowMs: number,
) {
  const baseCy = sy - 2 * scale
  const rx = 56 * scale
  const ry = 25 * scale
  const breathe = 0.85 + Math.sin(nowMs * 0.003) * 0.15

  ctx.save()
  // 贴地外扩散柔和青色能量光晕
  ctx.translate(sx, baseCy)
  ctx.scale(1, ry / rx)
  const aura = ctx.createRadialGradient(0, 0, rx * 0.55, 0, 0, rx * 1.18)
  aura.addColorStop(0, 'rgba(56, 189, 248, 0.02)')
  aura.addColorStop(0.74, `rgba(34, 211, 238, ${0.22 * breathe})`)
  aura.addColorStop(0.90, `rgba(125, 211, 252, ${0.42 * breathe})`)
  aura.addColorStop(1, 'rgba(14, 165, 233, 0)')
  ctx.fillStyle = aura
  ctx.beginPath()
  ctx.arc(0, 0, rx * 1.18, 0, Math.PI * 2)
  ctx.fill()

  // 贴地缓慢旋转符文能量虚线环
  ctx.rotate((nowMs * 0.00045) % (Math.PI * 2))
  ctx.strokeStyle = `rgba(186, 230, 253, ${0.52 * breathe})`
  ctx.lineWidth = Math.max(1.2, 2.2 * scale)
  ctx.setLineDash([10 * scale, 8 * scale])
  ctx.beginPath()
  ctx.arc(0, 0, rx * 0.96, 0, Math.PI * 2)
  ctx.stroke()
  ctx.restore()
}

/**
 * 3D 和平护盾前层：完整罩住城堡尖顶的半球能量穹顶 + 菲涅尔边缘反光 + 六边形蜂窝扫光波 + 弧面玻璃高光 + 上升粒子
 */
function drawPeaceShieldFrontDome(
  ctx: CanvasRenderingContext2D,
  sx: number,
  sy: number,
  scale: number,
  nowMs: number,
) {
  const baseCy = sy - 2 * scale
  const rx = 56 * scale
  const baseRy = 25 * scale
  const archRy = 74 * scale // 顶部高达 sy - 76*scale，完整罩住主城最高尖塔与旗帜
  const breathe = 0.9 + Math.sin(nowMs * 0.0032) * 0.1

  const traceDomePath = () => {
    ctx.beginPath()
    // 上半球穹顶弧（左 -> 顶 -> 右）
    ctx.ellipse(sx, baseCy, rx, archRy, 0, Math.PI, Math.PI * 2, false)
    // 下方等距贴地前缘（右 -> 前 -> 左）
    ctx.ellipse(sx, baseCy, rx, baseRy, 0, 0, Math.PI, false)
    ctx.closePath()
  }

  ctx.save()
  // 1) 裁剪到 3D 穹顶轮廓内部
  traceDomePath()
  ctx.clip()

  // 2) 菲涅尔（Fresnel）3D 透明玻璃边缘发光：中心极清透让城堡清晰明亮，四周弧面呈立体冰青反光
  const domeCenterY = baseCy - archRy * 0.34
  const fresnel = ctx.createRadialGradient(
    sx + rx * 0.06,
    domeCenterY - archRy * 0.05,
    rx * 0.15,
    sx,
    domeCenterY,
    archRy * 1.05,
  )
  fresnel.addColorStop(0, 'rgba(224, 242, 254, 0.02)')
  fresnel.addColorStop(0.52, 'rgba(56, 189, 248, 0.07)')
  fresnel.addColorStop(0.78, `rgba(34, 211, 238, ${0.24 * breathe})`)
  fresnel.addColorStop(0.93, `rgba(125, 211, 252, ${0.46 * breathe})`)
  fresnel.addColorStop(1, `rgba(224, 242, 254, ${0.65 * breathe})`)
  ctx.fillStyle = fresnel
  ctx.fillRect(sx - rx - 4, baseCy - archRy - 4, (rx + 4) * 2, archRy + baseRy + 8)

  // 3) 3D 曲面能量网格（六边形蜂窝感纬线 + 经线，赋予能量盾真实立体曲率）
  ctx.strokeStyle = 'rgba(186, 230, 253, 0.16)'
  ctx.lineWidth = Math.max(0.7, 1.0 * scale)
  // 3 道水平曲面纬环
  const latRatios = [0.28, 0.56, 0.80]
  for (const lr of latRatios) {
    const ly = baseCy - archRy * lr
    const lrx = rx * Math.sqrt(Math.max(0.05, 1 - lr * lr))
    const lry = baseRy * (1 - lr * 0.45) * 0.55
    ctx.beginPath()
    ctx.ellipse(sx, ly, lrx, lry, 0, 0, Math.PI, false)
    ctx.stroke()
  }
  // 3 道纵向曲面经弧
  for (const mRatio of [-0.48, 0, 0.48]) {
    ctx.beginPath()
    ctx.moveTo(sx + rx * mRatio, baseCy + baseRy * Math.sqrt(1 - mRatio * mRatio))
    ctx.quadraticCurveTo(sx + rx * mRatio * 1.12, baseCy - archRy * 0.55, sx, baseCy - archRy)
    ctx.stroke()
  }

  // 4) 由下而上周期性扫过的护盾能量波纹（每 3.2 秒自基座升腾至穹顶）
  const waveT = (nowMs % 3200) / 3200
  const waveY = baseCy + baseRy * 0.6 - waveT * (archRy + baseRy * 0.9)
  const waveH = 22 * scale
  const waveGrad = ctx.createLinearGradient(sx, waveY - waveH, sx, waveY + waveH)
  const waveAlpha = Math.sin(waveT * Math.PI) * 0.38
  waveGrad.addColorStop(0, 'rgba(186, 230, 253, 0)')
  waveGrad.addColorStop(0.5, `rgba(224, 242, 254, ${waveAlpha})`)
  waveGrad.addColorStop(1, 'rgba(56, 189, 248, 0)')
  ctx.fillStyle = waveGrad
  ctx.fillRect(sx - rx, waveY - waveH, rx * 2, waveH * 2)

  // 5) 弧面玻璃镜面高光月牙（右上日光主高光 + 小反光点，立刻拉出饱满 3D 球面质感！）
  ctx.save()
  ctx.translate(sx + rx * 0.34, baseCy - archRy * 0.54)
  ctx.rotate(0.52)
  const specGrad = ctx.createRadialGradient(0, 0, 1, 0, 0, 22 * scale)
  specGrad.addColorStop(0, 'rgba(255, 255, 255, 0.58)')
  specGrad.addColorStop(0.55, 'rgba(224, 242, 254, 0.22)')
  specGrad.addColorStop(1, 'rgba(224, 242, 254, 0)')
  ctx.fillStyle = specGrad
  ctx.beginPath()
  ctx.ellipse(0, 0, 18 * scale, 7 * scale, 0, 0, Math.PI * 2)
  ctx.fill()
  ctx.restore()

  ctx.fillStyle = 'rgba(255, 255, 255, 0.45)'
  ctx.beginPath()
  ctx.ellipse(sx + rx * 0.54, baseCy - archRy * 0.32, 3.8 * scale, 2.2 * scale, 0.7, 0, Math.PI * 2)
  ctx.fill()

  // 6) 穹顶内部缓缓上升的 7 颗护盾微光粒子
  for (let i = 0; i < 7; i++) {
    const pT = ((nowMs * 0.00028 + i * 0.143) % 1)
    const angle = i * 1.9 + nowMs * 0.0006
    const pY = baseCy + baseRy * 0.4 - pT * (archRy * 0.92)
    const heightRatio = Math.max(0, Math.min(0.95, (baseCy - pY) / archRy))
    const maxR = rx * Math.sqrt(Math.max(0.08, 1 - heightRatio * heightRatio)) * 0.85
    const pX = sx + Math.cos(angle) * maxR
    const pAlpha = Math.sin(pT * Math.PI) * 0.85
    ctx.fillStyle = `rgba(224, 242, 254, ${pAlpha})`
    ctx.beginPath()
    ctx.arc(pX, pY, (1.4 + (i % 2) * 0.8) * scale, 0, Math.PI * 2)
    ctx.fill()
  }
  ctx.restore()

  // 7) 穹顶外轮廓双层发光描边（外层青光晕 + 内层冰白锐边）
  ctx.save()
  traceDomePath()
  ctx.strokeStyle = `rgba(56, 189, 248, ${0.42 * breathe})`
  ctx.lineWidth = Math.max(3.2, 5.2 * scale)
  ctx.stroke()

  traceDomePath()
  ctx.strokeStyle = `rgba(224, 242, 254, ${0.88 * breathe})`
  ctx.lineWidth = Math.max(1.2, 1.9 * scale)
  ctx.stroke()

  // 前方贴地接触亮弧（从右到左绕过城堡大门台阶前方，强化“罩在城堡外面”的前后立体层次）
  ctx.beginPath()
  ctx.ellipse(sx, baseCy, rx * 0.99, baseRy * 0.99, 0, 0.08 * Math.PI, 0.92 * Math.PI, false)
  ctx.strokeStyle = `rgba(186, 230, 253, ${0.92 * breathe})`
  ctx.lineWidth = Math.max(1.6, 2.6 * scale)
  ctx.stroke()
  ctx.restore()
}

function resolveObjSprite(
  objType: number,
  sprites: SlgSpriteAtlas,
): { img?: HTMLImageElement; baseWidth: number; anchorY: number } {
  switch (objType) {
    case 1: return { img: sprites.castle, baseWidth: 96, anchorY: 0.78 }
    case 2: return { img: sprites.farm, baseWidth: 74, anchorY: 0.78 }
    case 3: return { img: sprites.wood, baseWidth: 76, anchorY: 0.78 }
    case 4: return { img: sprites.stone, baseWidth: 74, anchorY: 0.78 }
    case 5: return { img: sprites.gold, baseWidth: 76, anchorY: 0.78 }
    case 6: return { img: sprites.barbarian, baseWidth: 82, anchorY: 0.78 }
    case 7: return { img: sprites.dragonLair, baseWidth: 108, anchorY: 0.78 }
    case 8:
    case 9: return { img: sprites.embassy, baseWidth: 84, anchorY: 0.78 }
    case 10: return { img: sprites.wall, baseWidth: 102, anchorY: 0.78 }
    case 11: return { img: sprites.mage, baseWidth: 86, anchorY: 0.78 }
    case 12: return { img: sprites.wonder, baseWidth: 132, anchorY: 0.80 }
    default: return { img: sprites.academy, baseWidth: 78, anchorY: 0.78 }
  }
}

function defaultObjName(objType: number): string {
  const names: Record<number, string> = {
    1: '领主城堡',
    2: '丰饶农田',
    3: '古林伐木场',
    4: '晶石矿脉',
    5: '皇家金矿',
    6: '荒野蛮族',
    7: '暗焰龙巢',
    8: '联盟旗帜',
    9: '联盟要塞',
    10: '帝国关隘',
    11: '远古圣坛',
    12: '失落王座',
    13: '神秘遗迹',
  }
  return names[objType] || '战略据点'
}

/**
 * 60fps 丝滑行军插值器：
 * 后端 Region 以 2Hz (500ms) 推权威坐标，前端利用折线路径 waypoints + departTimeMs/arriveTimeMs + 服务端时钟偏移做连续弧长外推，
 * 再叠加指数平滑阻尼（dt 自适应），行军、加速、中途改道与撤军全程 60fps 丝滑推进，彻底消除 500ms 一顿一顿的卡顿感。
 */
/** 计算客户端 60fps 插值的目标停靠半径（严格使用 proto.SlgMarchType 枚举，与服务端 SlgRegionManager.resolveMarchStopDistX100 逐格对齐） */
function computeClientStopDistTiles(t: ProtoView<proto.ISlgTroopBrief>): number {
  const state = Number(t.state || 0)
  const marchType = Number(t.marchType || 0)
  const M = proto.SlgMarchType
  // 返城(SlgTroopReturning=6) 或 野外扎营 直达落点
  if (state === proto.SlgTroopState.SlgTroopReturning || marchType === M.SlgMarchMoveAndCamp) {
    return 0
  }
  // 战斗类出征：远程按射程内缘(弓4.2/法4.7格)，近战按1.8格
  if (
    marchType === M.SlgMarchAttackMonster ||
    marchType === M.SlgMarchAttackTroop ||
    marchType === M.SlgMarchAttackCity ||
    marchType === M.SlgMarchAttackBuilding ||
    marchType === M.SlgMarchRallyStart ||
    marchType === M.SlgMarchRallyIntercept
  ) {
    const rangeX100 = Number(t.attackRangeX100 || 150)
    return rangeX100 > 200 ? Math.max(2.2, (rangeX100 - 30) / 100) : Math.max(1.5, rangeX100 / 100) + 0.3
  }
  // 采集：直达资源点门口即进入建筑并隐藏兵模；探索/侦查停在外侧 1.2 格
  if (marchType === M.SlgMarchGatherResource) {
    return 0.55
  }
  if (marchType === M.SlgMarchExploreDiscovery || marchType === M.SlgMarchScout) {
    return 1.2
  }
  return 0
}

function samplePolylineAtProgress(
  wps: ProtoView<proto.ISlgTilePos>[],
  progress: number,
  stopDistTiles = 0,
): { wx: number; wy: number; segIdx: number; dx: number; dy: number } {
  let totalLen = 0
  const segLens: number[] = []
  for (let i = 0; i < wps.length - 1; i++) {
    const len = Math.hypot(Number(wps[i + 1].x) - Number(wps[i].x), Number(wps[i + 1].y) - Number(wps[i].y))
    segLens.push(len)
    totalLen += len
  }
  if (totalLen <= 0.0001) {
    return { wx: Number(wps[0].x), wy: Number(wps[0].y), segIdx: 0, dx: 1, dy: 0 }
  }
  const effectiveLen = Math.max(0.2, totalLen - stopDistTiles)
  const targetDist = Math.max(0, Math.min(1, progress)) * effectiveLen
  let acc = 0
  for (let i = 0; i < segLens.length; i++) {
    const len = segLens[i]
    const x0 = Number(wps[i].x)
    const y0 = Number(wps[i].y)
    const x1 = Number(wps[i + 1].x)
    const y1 = Number(wps[i + 1].y)
    if (acc + len >= targetDist || i === segLens.length - 1) {
      const localT = len > 0.0001 ? Math.max(0, Math.min(1, (targetDist - acc) / len)) : 1
      return {
        wx: x0 + (x1 - x0) * localT,
        wy: y0 + (y1 - y0) * localT,
        segIdx: i,
        dx: x1 - x0,
        dy: y1 - y0,
      }
    }
    acc += len
  }
  const last = wps[wps.length - 1]
  const prev = wps[wps.length - 2]
  return {
    wx: Number(last.x),
    wy: Number(last.y),
    segIdx: wps.length - 2,
    dx: Number(last.x) - Number(prev.x),
    dy: Number(last.y) - Number(prev.y),
  }
}

function resolveSmoothTroopPoses(input: SlgRenderInput): Map<string, SmoothTroopPose> {
  const { troops, lines, nowMs } = input
  const serverOffsetMs = input.serverTimeOffsetMs ?? 0
  const estServerNow = nowMs + serverOffsetMs
  const dtSec = lastRenderFrameMs > 0 ? Math.min(0.1, Math.max(0.001, (nowMs - lastRenderFrameMs) / 1000)) : 0.016
  lastRenderFrameMs = nowMs

  const lineByTroopId = new Map<string, ProtoView<proto.ISlgMarchLine>>()
  for (const l of lines) {
    lineByTroopId.set(String(l.troopId), l)
  }

  const result = new Map<string, SmoothTroopPose>()
  const activeIds = new Set<string>()
  const smoothFactor = 1 - Math.exp(-dtSec * 15)

  for (const t of troops) {
    const tid = String(t.troopId)
    activeIds.add(tid)
    const rawWx = Number(t.curX ?? 0) / 100
    const rawWy = Number(t.curY ?? 0) / 100
    const state = Number(t.state || 0)
    const isMoving = state === 1 || state === 6

    const line = lineByTroopId.get(tid)
    const wps = (t.waypoints && t.waypoints.length >= 2)
      ? t.waypoints
      : (line?.waypoints && line.waypoints.length >= 2 ? line.waypoints : null)
    const departMs = Number(t.departTimeMs || line?.departTimeMs || 0)
    const arriveMs = Number(t.arriveTimeMs || line?.arriveTimeMs || 0)

    let targetWx = rawWx
    let targetWy = rawWy
    let segIdx = 0
    let headingWorldDx = Number(t.targetX ?? rawWx) - rawWx
    let headingWorldDy = Number(t.targetY ?? rawWy) - rawWy
    let hasPath = false

    if (isMoving && wps && arriveMs > departMs && departMs > 0) {
      const progress = Math.max(0, Math.min(1, (estServerNow - departMs) / (arriveMs - departMs)))
      const stopDistTiles = computeClientStopDistTiles(t)
      const sampled = samplePolylineAtProgress(wps, progress, stopDistTiles)
      // 若预测点与服务端最近 2Hz 坐标偏差在合理范围，则完全信任 60fps 连续弧长位置；否则平滑锚回
      if (Math.hypot(sampled.wx - rawWx, sampled.wy - rawWy) <= 8.5) {
        targetWx = sampled.wx
        targetWy = sampled.wy
      }
      segIdx = sampled.segIdx
      headingWorldDx = sampled.dx
      headingWorldDy = sampled.dy
      hasPath = true
    }

    const prev = troopVisualPosMap.get(tid)
    let visWx = targetWx
    let visWy = targetWy
    if (prev && Math.hypot(targetWx - prev.wx, targetWy - prev.wy) <= 14) {
      visWx = prev.wx + (targetWx - prev.wx) * smoothFactor
      visWy = prev.wy + (targetWy - prev.wy) * smoothFactor
    }
    troopVisualPosMap.set(tid, { wx: visWx, wy: visWy, lastSeenMs: nowMs })
    result.set(tid, { wx: visWx, wy: visWy, segIdx, headingWorldDx, headingWorldDy, hasPath })
  }

  // 清理已离场部队的插值缓存
  for (const [tid, entry] of troopVisualPosMap) {
    if (!activeIds.has(tid) && nowMs - entry.lastSeenMs > 5000) {
      troopVisualPosMap.delete(tid)
    }
  }
  return result
}

/**
 * Layer 4: 流动方向尖箭头行军线（>>>> / <<<<，严格沿行军方向滚动，并从部队实时插值脚下往前延伸！）
 */
function renderMarchLinesLayer(input: SlgRenderInput, smoothPoses: Map<string, SmoothTroopPose>) {
  const { ctx, width, height, camera, lines, nowMs, myPlayerId, myGuildId } = input
  const z = camera.zoom

  for (const line of lines) {
    const wps = line.waypoints ?? []
    if (wps.length < 2) continue

    const isMine = String(line.ownerPlayerId) === myPlayerId
    const isAlly = !isMine && myGuildId && String(line.guildId) === myGuildId

    let color = '#4ade80' // 己方翠绿
    let glow = 'rgba(22, 163, 74, 0.36)'
    if (line.lineStyle === 6 && !isMine) {
      color = '#f87171' // 敌袭绯红
      glow = 'rgba(220, 38, 38, 0.38)'
    } else if (line.lineStyle === 3) {
      color = '#fbbf24' // 集结琥珀金
      glow = 'rgba(217, 119, 6, 0.36)'
    } else if (line.lineStyle === 4) {
      color = '#fcd34d' // 商队暖金
      glow = 'rgba(234, 179, 8, 0.32)'
    } else if (line.lineStyle === 5) {
      color = '#67e8f9' // 斥候青白
      glow = 'rgba(6, 182, 212, 0.32)'
    } else if (isAlly) {
      color = '#38bdf8' // 盟友天蓝
      glow = 'rgba(14, 165, 233, 0.34)'
    } else if (!isMine) {
      color = '#f87171' // 敌对领主绯红
      glow = 'rgba(220, 38, 38, 0.36)'
    }

    // 若部队当前在视野内，行军箭头从部队 60fps 实时位置出发指向前方终点（身后的轨迹自然消退，更像万国觉醒！）
    const pose = smoothPoses.get(String(line.troopId))
    const activeWorldPts: Array<{ x: number; y: number }> = pose && pose.hasPath
      ? [
          { x: pose.wx, y: pose.wy },
          ...wps.slice(Math.min(pose.segIdx + 1, wps.length - 1)).map(wp => ({ x: Number(wp.x), y: Number(wp.y) })),
        ]
      : wps.map(wp => ({ x: Number(wp.x), y: Number(wp.y) }))
    if (activeWorldPts.length < 2) continue

    const screenPts = activeWorldPts.map(wp => worldToScreen(wp.x, wp.y, camera, width, height))

    ctx.save()
    // 1) 柔和发光底轨（在阳光草坪上清晰醒目，不突兀）
    ctx.beginPath()
    screenPts.forEach((pt, idx) => {
      if (idx === 0) ctx.moveTo(pt.sx, pt.sy)
      else ctx.lineTo(pt.sx, pt.sy)
    })
    ctx.lineCap = 'round'
    ctx.lineJoin = 'round'
    ctx.strokeStyle = glow
    ctx.lineWidth = Math.max(5, 8.5 * z)
    ctx.stroke()

    ctx.strokeStyle = 'rgba(15, 23, 42, 0.42)'
    ctx.lineWidth = Math.max(2, 3.2 * z)
    ctx.stroke()

    // 2) 沿方向流动的 >>>> 尖箭头序列
    const spacing = Math.max(18, 26 * Math.min(z, 1.35))
    const chevronSize = Math.max(5.5, 7.5 * Math.min(z, 1.3))
    const speedPxPerMs = 0.045
    const phase = (nowMs * speedPxPerMs) % spacing

    for (let i = 0; i < screenPts.length - 1; i++) {
      const a = screenPts[i]
      const b = screenPts[i + 1]
      const dx = b.sx - a.sx
      const dy = b.sy - a.sy
      const segLen = Math.hypot(dx, dy)
      if (segLen < 8) continue
      const angle = Math.atan2(dy, dx)
      const ux = dx / segLen
      const uy = dy / segLen

      for (let dist = phase; dist < segLen - 8; dist += spacing) {
        const px = a.sx + ux * dist
        const py = a.sy + uy * dist
        if (px < -30 || px > width + 30 || py < -30 || py > height + 30) continue

        ctx.save()
        ctx.translate(px, py)
        ctx.rotate(angle)

        // 深色描边 + 明亮尖箭头 (>)
        ctx.beginPath()
        ctx.moveTo(-chevronSize * 0.72, -chevronSize * 0.75)
        ctx.lineTo(chevronSize * 0.65, 0)
        ctx.lineTo(-chevronSize * 0.72, chevronSize * 0.75)
        ctx.lineCap = 'round'
        ctx.lineJoin = 'round'
        ctx.strokeStyle = 'rgba(15, 23, 42, 0.82)'
        ctx.lineWidth = Math.max(3.6, 5.0 * Math.min(z, 1.25))
        ctx.stroke()

        ctx.strokeStyle = color
        ctx.lineWidth = Math.max(2.0, 2.8 * Math.min(z, 1.25))
        ctx.stroke()
        ctx.restore()
      }
    }

    // 3) 目的地脉冲落点光圈
    const dest = screenPts[screenPts.length - 1]
    const ringPulse = 1 + Math.sin(nowMs * 0.008) * 0.16
    ctx.strokeStyle = color
    ctx.lineWidth = 2
    ctx.beginPath()
    ctx.ellipse(dest.sx, dest.sy, 11 * Math.min(z, 1.2) * ringPulse, 6.5 * Math.min(z, 1.2) * ringPulse, 0, 0, Math.PI * 2)
    ctx.stroke()
    ctx.fillStyle = color
    ctx.beginPath()
    ctx.arc(dest.sx, dest.sy, 3, 0, Math.PI * 2)
    ctx.fill()

    ctx.restore()
  }
}

/**
 * Layer 5: 真实 2.5D 兵种行军编队（60fps 丝滑插值位置 + 步/骑/弓/法 3D 精灵 + 自动朝向翻转 + 行军律动 + 兵力标牌）
 */
function renderTroopsLayer(input: SlgRenderInput, smoothPoses: Map<string, SmoothTroopPose>) {
  const { ctx, width, height, camera, troops, battles, selectedTroopId, myPlayerId, myGuildId, sprites, nowMs } = input
  const unitNames = ['', '步兵团', '骑兵团', '弓兵团', '法术团']

  // 建立战场敌对目标实时坐标索引（确保战斗中部队 100% 精准面向对手攻击，绝不背对或斜看）
  const battleEnemyPosByTroopId = new Map<string, { wx: number; wy: number }>()
  for (const b of battles) {
    for (const u of b.units) {
      const opp = b.units.find(other => other.side !== u.side && Number(other.currentTroops || 0) > 0)
        ?? b.units.find(other => other.side !== u.side)
      if (opp) {
        battleEnemyPosByTroopId.set(String(u.unitEntityId), {
          wx: Number(opp.x100) / 100,
          wy: Number(opp.y100) / 100,
        })
      }
    }
  }

  // 按实时插值深度排序绘制部队
  const sortedTroops = [...troops].sort((a, b) => {
    const pa = smoothPoses.get(String(a.troopId))
    const pb = smoothPoses.get(String(b.troopId))
    const da = pa ? pa.wx + pa.wy : (Number(a.curX ?? 0) + Number(a.curY ?? 0)) / 100
    const db = pb ? pb.wx + pb.wy : (Number(b.curX ?? 0) + Number(b.curY ?? 0)) / 100
    return da - db
  })

  for (const t of sortedTroops) {
    const troopId = String(t.troopId)
    const stateNum = Number(t.state || 0)
    const isMine = String(t.ownerPlayerId) === myPlayerId
    const isAlly = !isMine && Boolean(myGuildId) && String(t.guildId) === myGuildId
    const isSelected = selectedTroopId === troopId
    const scale = Math.max(0.55, camera.zoom)
    const uClass = Number(t.primaryUnitClass || 1)
    const cur = Number(t.currentTroops ?? 0)

    // 采集中 / 驻防中：士兵进入资源点或建筑内部并隐藏兵模，仅在目标点绘制柔和采集特效、实时已采量与进度条
    if (stateNum === proto.SlgTroopState.SlgTroopGathering) {
      const gx = Number(t.targetX || (Number(t.curX ?? 0) / 100))
      const gy = Number(t.targetY || (Number(t.curY ?? 0) / 100))
      const gPt = worldToScreen(gx, gy, camera, width, height)
      if (gPt.sx >= -120 && gPt.sx <= width + 120 && gPt.sy >= -120 && gPt.sy <= height + 120) {
        const syncedAt = input.troopSyncAtMs?.[troopId] ?? nowMs
        const elapsedSec = Math.max(0, Math.min(30, (nowMs - syncedAt) / 1000))
        const ratePerMin = Number(t.gatherRatePerMin ?? 0)
        const baseCarried = Number(t.carriedAmount ?? 0)
        const loadCap = Number(t.loadCap ?? 0)
        const liveCarried = loadCap > 0
          ? Math.min(loadCap, Math.floor(baseCarried + (ratePerMin / 60) * elapsedSec))
          : Math.floor(baseCarried + (ratePerMin / 60) * elapsedSec)
        drawGatheringNodeVfx(
          ctx,
          gPt.sx,
          gPt.sy,
          scale,
          isMine,
          isAlly,
          isSelected,
          cur,
          Number(t.carriedResourceItemId ?? 0),
          liveCarried,
          loadCap,
          nowMs,
          camera.zoom,
        )
      }
      continue
    }

    const pose = smoothPoses.get(troopId)
    const wx = pose ? pose.wx : Number(t.curX ?? 0) / 100
    const wy = pose ? pose.wy : Number(t.curY ?? 0) / 100
    const { sx, sy } = worldToScreen(wx, wy, camera, width, height)
    if (sx < -110 || sx > width + 110 || sy < -110 || sy > height + 110) continue

    const isMoving = stateNum === proto.SlgTroopState.SlgTroopMarching || stateNum === proto.SlgTroopState.SlgTroopReturning
    const isFighting = stateNum === proto.SlgTroopState.SlgTroopFighting

    // 计算真实等距 2D 屏幕朝向向量（战斗时优先锁向敌方真实坐标，行军时沿路径当前段）
    let hWorldDx = pose ? pose.headingWorldDx : (Number(t.targetX ?? wx) - wx)
    let hWorldDy = pose ? pose.headingWorldDy : (Number(t.targetY ?? wy) - wy)
    let targetScreenPt: { sx: number; sy: number } | null = null
    if (isFighting) {
      const enemyPos = battleEnemyPosByTroopId.get(troopId)
      const twx = enemyPos ? enemyPos.wx : Number(t.targetX ?? wx)
      const twy = enemyPos ? enemyPos.wy : Number(t.targetY ?? wy)
      if (Math.hypot(twx - wx, twy - wy) > 0.05) {
        hWorldDx = twx - wx
        hWorldDy = twy - wy
      }
      targetScreenPt = worldToScreen(twx, twy, camera, width, height)
    }

    const screenDx = (hWorldDx - hWorldDy) * (TILE_W * 0.5)
    const screenDy = (hWorldDx + hWorldDy) * (TILE_H * 0.5)
    const screenLen = Math.hypot(screenDx, screenDy)
    const ux = screenLen > 0.01 ? screenDx / screenLen : 1
    const uy = screenLen > 0.01 ? screenDy / screenLen : 0
    const facingLeft = ux < -0.08
    const facingUp = uy < -0.18

    // 1) 己方/盟友/敌方脚底阵营光环（脚踏实地，绝不上下弹跳）
    ctx.save()
    const ringColor = isSelected ? '#fde047' : isMine ? '#4ade80' : isAlly ? '#38bdf8' : '#f87171'
    ctx.strokeStyle = ringColor
    ctx.lineWidth = isSelected ? 2.6 : 1.8
    ctx.beginPath()
    ctx.ellipse(sx, sy + 4 * scale, (isSelected ? 33 : 27) * scale, (isSelected ? 16 : 12.5) * scale, 0, 0, Math.PI * 2)
    ctx.stroke()

    // 2) 选择对应动作与视角序列图（战斗用专属 4 帧攻击动作；行军按上下象限切正/背 3/4 视角 + 左右镜像实现全 4 向朝向）
    const walkFront = uClass === 2
      ? sprites.unitCavalryWalk
      : uClass === 3
        ? sprites.unitArcherWalk
        : uClass === 4
          ? sprites.unitMageWalk
          : sprites.unitInfantryWalk
    const walkBack = uClass === 2
      ? sprites.unitCavalryWalkBack
      : uClass === 3
        ? sprites.unitArcherWalkBack
        : uClass === 4
          ? sprites.unitMageWalkBack
          : sprites.unitInfantryWalkBack
    const attackSheet = uClass === 2
      ? sprites.unitCavalryAttack
      : uClass === 3
        ? sprites.unitArcherAttack
        : uClass === 4
          ? sprites.unitMageAttack
          : sprites.unitInfantryAttack
    const fallbackImg = uClass === 2
      ? sprites.unitCavalry
      : uClass === 3
        ? sprites.unitArcher
        : uClass === 4
          ? sprites.unitMage
          : sprites.unitInfantry

    const activeSheet = isFighting && attackSheet?.complete && attackSheet.naturalWidth >= 1024
      ? attackSheet
      : (facingUp && walkBack?.complete && walkBack.naturalWidth >= 1024 ? walkBack : walkFront)

    if (activeSheet?.complete && activeSheet.naturalWidth >= 1024 && activeSheet.naturalHeight > 0) {
      drawWalkingSquad(
        ctx,
        activeSheet,
        sx,
        sy,
        scale,
        uClass,
        ux,
        uy,
        facingLeft,
        isMoving,
        isFighting,
        targetScreenPt,
        nowMs,
        Number(t.troopId) || 0,
      )
    } else if (fallbackImg?.complete && fallbackImg.naturalWidth > 0) {
      const drawW = 66 * scale
      const drawH = (fallbackImg.naturalHeight / fallbackImg.naturalWidth) * drawW
      ctx.save()
      ctx.translate(sx, sy)
      if (facingLeft) ctx.scale(-1, 1)
      ctx.drawImage(fallbackImg, -drawW * 0.5, -drawH * 0.84, drawW, drawH)
      ctx.restore()
    } else {
      ctx.fillStyle = ringColor
      ctx.beginPath()
      ctx.arc(sx, sy - 10 * scale, 12 * scale, 0, Math.PI * 2)
      ctx.fill()
    }

    // 3) 精致血条 + 部队兵种/兵力/8向箭头铭牌（贴地平移，不跳动；交战中由战斗层统一绘制血条+怒气条）
    const max = Math.max(1, Number(t.maxTroops ?? 1))
    const barW = Math.max(46, 54 * Math.min(camera.zoom, 1.25))
    const barY = sy - 58 * scale

    if (!isFighting) {
      ctx.fillStyle = 'rgba(15, 23, 42, 0.88)'
      roundRect(ctx, sx - barW * 0.5, barY, barW, 6, 3)
      ctx.fill()
      ctx.fillStyle = isMine ? '#4ade80' : isAlly ? '#38bdf8' : '#f87171'
      roundRect(ctx, sx - barW * 0.5 + 1, barY + 1, Math.max(2, (barW - 2) * Math.min(1, cur / max)), 4, 2)
      ctx.fill()
    }

    if (camera.zoom >= 0.58) {
      const dirMark = isMoving ? `${resolveEightWayArrow(ux, uy)} ` : isFighting ? '⚔ ' : ''
      const badgeText = `${dirMark}${unitNames[uClass] || '军团'} · ${cur.toLocaleString()}`
      const fSize = Math.max(9, Math.round(10 * Math.min(camera.zoom, 1.2)))
      ctx.font = `700 ${fSize}px "PingFang SC", "Microsoft YaHei", sans-serif`
      const tw = ctx.measureText(badgeText).width
      const pw = tw + 12
      const ph = fSize + 6
      const py = isFighting ? (barY - ph - 16) : (barY - ph - 3)

      ctx.fillStyle = 'rgba(20, 28, 18, 0.86)'
      roundRect(ctx, sx - pw * 0.5, py, pw, ph, 5)
      ctx.fill()
      ctx.strokeStyle = isMine ? 'rgba(74, 222, 128, 0.6)' : isAlly ? 'rgba(56, 189, 248, 0.6)' : 'rgba(248, 113, 113, 0.6)'
      ctx.lineWidth = 1
      ctx.stroke()

      ctx.fillStyle = isMine ? '#bbf7d0' : isAlly ? '#bae6fd' : '#fecaca'
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillText(badgeText, sx, py + ph * 0.52)
    }

    ctx.restore()
  }
}

function resolveEightWayArrow(ux: number, uy: number): string {
  const deg = (Math.atan2(uy, ux) * 180) / Math.PI
  if (deg >= -22.5 && deg < 22.5) return '▶'
  if (deg >= 22.5 && deg < 67.5) return '↘'
  if (deg >= 67.5 && deg < 112.5) return '▼'
  if (deg >= 112.5 && deg < 157.5) return '↙'
  if (deg >= -67.5 && deg < -22.5) return '↗'
  if (deg >= -112.5 && deg < -67.5) return '▲'
  if (deg >= -157.5 && deg < -112.5) return '↖'
  return '◀'
}

/**
 * 资源点采集中特效：士兵进入矿点/农田后隐藏兵模，仅在建筑本身叠加旋转采集光环 + 上升丰收粒子 + 悬浮采集进度铭牌。
 */
function resolveResourceEmoji(itemId: number): string {
  if (itemId === 50001) return '🌾'
  if (itemId === 50002) return '🪵'
  if (itemId === 50003) return '🪨'
  if (itemId === 50004) return '🪙'
  return '⛏'
}

function formatCompactGather(n: number): string {
  if (n >= 10000) return `${(n / 1000).toFixed(1)}k`
  return n.toLocaleString()
}

function drawGatheringNodeVfx(
  ctx: CanvasRenderingContext2D,
  sx: number,
  sy: number,
  scale: number,
  isMine: boolean,
  isAlly: boolean,
  isSelected: boolean,
  troopCount: number,
  resourceItemId: number,
  carriedAmount: number,
  loadCap: number,
  nowMs: number,
  zoom: number,
) {
  const accent = isSelected ? '#fde047' : isMine ? '#4ade80' : isAlly ? '#38bdf8' : '#f87171'
  const glow = isMine ? 'rgba(74, 222, 128, 0.28)' : isAlly ? 'rgba(56, 189, 248, 0.28)' : 'rgba(248, 113, 113, 0.28)'

  ctx.save()
  // 1) 资源点底座缓慢旋转采集光环
  ctx.save()
  ctx.translate(sx, sy + 4 * scale)
  ctx.scale(1, 0.48)
  const aura = ctx.createRadialGradient(0, 0, 14 * scale, 0, 0, 44 * scale)
  aura.addColorStop(0, 'rgba(250, 204, 21, 0)')
  aura.addColorStop(0.7, glow)
  aura.addColorStop(1, 'rgba(250, 204, 21, 0)')
  ctx.fillStyle = aura
  ctx.beginPath()
  ctx.arc(0, 0, 44 * scale, 0, Math.PI * 2)
  ctx.fill()

  ctx.rotate((nowMs * 0.0012) % (Math.PI * 2))
  ctx.strokeStyle = accent
  ctx.lineWidth = Math.max(1.6, 2.4 * scale)
  ctx.setLineDash([10 * scale, 7 * scale])
  ctx.beginPath()
  ctx.arc(0, 0, 36 * scale, 0, Math.PI * 2)
  ctx.stroke()
  ctx.restore()

  // 2) 资源建筑上空缓慢飘起的 6 颗丰收微光粒子
  for (let i = 0; i < 6; i++) {
    const t = ((nowMs * 0.00055 + i * 0.166) % 1)
    const angle = i * 1.15 + nowMs * 0.001
    const px = sx + Math.cos(angle) * (12 + (i % 3) * 7) * scale
    const py = sy - 6 * scale - t * 44 * scale
    const a = Math.sin(t * Math.PI) * 0.9
    ctx.fillStyle = i % 2 === 0 ? `rgba(253, 224, 71, ${a.toFixed(2)})` : `rgba(134, 239, 172, ${a.toFixed(2)})`
    ctx.beginPath()
    ctx.arc(px, py, (1.8 + (i % 2) * 1.1) * scale, 0, Math.PI * 2)
    ctx.fill()
  }

  // 3) 建筑顶部轻摇悬浮的“⛏ 采集中 + 资源量 + 进度条”状态标牌
  if (zoom >= 0.5) {
    const floatBob = Math.sin(nowMs * 0.004) * 2.5 * scale
    const resEmoji = resolveResourceEmoji(resourceItemId)
    const hasProgress = loadCap > 0
    const progressRatio = hasProgress ? Math.max(0, Math.min(1, carriedAmount / loadCap)) : 0
    const label = hasProgress
      ? `${resEmoji} ${formatCompactGather(carriedAmount)} / ${formatCompactGather(loadCap)} · ${Math.round(progressRatio * 100)}%`
      : `⛏ 采集中 · ${troopCount.toLocaleString()}`
    const fSize = Math.max(9, Math.round(10.5 * Math.min(zoom, 1.2)))
    ctx.font = `800 ${fSize}px "PingFang SC", "Microsoft YaHei", sans-serif`
    const tw = ctx.measureText(label).width
    const pw = Math.max(tw + 16, hasProgress ? 96 : 0)
    const ph = hasProgress ? (fSize + 15) : (fSize + 8)
    const py = sy - 62 * scale + floatBob

    ctx.fillStyle = 'rgba(18, 28, 16, 0.92)'
    roundRect(ctx, sx - pw * 0.5, py, pw, ph, hasProgress ? 8 : ph * 0.5)
    ctx.fill()
    ctx.strokeStyle = accent
    ctx.lineWidth = 1.4
    ctx.stroke()

    ctx.fillStyle = '#fef08a'
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    ctx.fillText(label, sx, py + (hasProgress ? fSize * 0.72 : ph * 0.53))

    if (hasProgress) {
      const barW = pw - 14
      const barH = 4
      const bx = sx - barW * 0.5
      const by = py + ph - 7
      ctx.fillStyle = 'rgba(255, 255, 255, 0.16)'
      roundRect(ctx, bx, by, barW, barH, 2)
      ctx.fill()
      if (progressRatio > 0.005) {
        ctx.fillStyle = accent
        roundRect(ctx, bx, by, Math.max(4, barW * progressRatio), barH, 2)
        ctx.fill()
      }
    }
  }
  ctx.restore()
}

/**
 * 3 人 2D 向量对齐楔形方阵 + 4 帧行走/奔跑 & 4 帧专属攻击动作渲染器：
 * - 行军：自动按上/下象限切换背影/正面序列帧 + 2D 向量楔形排布 + 沿反方向扬尘；
 * - 战斗：步兵挥剑劈斩(+剑气弧)、骑兵长枪突刺(+冲锋光锥)、弓兵拉弓射箭(+抛物线箭雨)、法师举杖施法(+奥术法阵与飞弹)！
 */
function drawWalkingSquad(
  ctx: CanvasRenderingContext2D,
  sheet: HTMLImageElement,
  sx: number,
  sy: number,
  scale: number,
  unitClass: number,
  ux: number,
  uy: number,
  facingLeft: boolean,
  isMoving: boolean,
  isFighting: boolean,
  targetScreenPt: { sx: number; sy: number } | null,
  nowMs: number,
  troopSeed: number,
) {
  const isCavalry = unitClass === 2
  const cellW = sheet.naturalWidth / 4
  const cellH = sheet.naturalHeight
  const memberSize = (isCavalry ? 56 : 48) * scale
  const footAnchorRatio = 242 / 256

  // 垂直于行进/攻击方向的侧翼向量（保持等距扁平透视感）
  const px = -uy
  const py = ux
  const fwdDist = (isCavalry ? 12 : 10) * scale
  const backDist = (isCavalry ? 13 : 11) * scale
  const flankSpread = (isCavalry ? 13 : 11) * scale

  // 3 人楔形小队：领队永远在行进/迎敌最前方，两名侧翼在后方展开，并按屏幕 Y 实时深度排序
  const members = [
    {
      mx: sx + ux * fwdDist,
      my: sy + uy * fwdDist * 0.72,
      phase: 0.0,
    },
    {
      mx: sx - ux * backDist + px * flankSpread,
      my: sy - uy * backDist * 0.72 + py * flankSpread * 0.62,
      phase: 0.34,
    },
    {
      mx: sx - ux * backDist - px * flankSpread,
      my: sy - uy * backDist * 0.72 - py * flankSpread * 0.62,
      phase: 0.67,
    },
  ].sort((a, b) => a.my - b.my)

  const walkFps = isCavalry ? 8.8 : 7.4
  const walkBase = (nowMs / 1000) * walkFps + (troopSeed % 11) * 0.37
  // 战斗动作节拍：每 ~0.88s 完成一次完整 4 帧起手->蓄力/拉弓->劈斩/放箭/施法->收招循环
  const attackCycleHz = unitClass === 2 ? 1.25 : unitClass === 3 ? 1.15 : 1.18
  const attackBase = (nowMs / 1000) * attackCycleHz + (troopSeed % 7) * 0.19

  for (let i = 0; i < members.length; i++) {
    const m = members[i]

    // 1) 每名士兵脚底独立接触阴影（紧贴地面，永不离地）
    ctx.fillStyle = 'rgba(20, 32, 14, 0.34)'
    ctx.beginPath()
    ctx.ellipse(
      m.mx - ux * 3 * scale,
      m.my + 1.5 * scale,
      (isCavalry ? 15 : 10) * scale,
      (isCavalry ? 6 : 4.5) * scale,
      0,
      0,
      Math.PI * 2,
    )
    ctx.fill()

    // 2) 行走时的脚后跟扬尘（严格沿行进反方向 -ux/-uy 飘散）
    if (isMoving) {
      const dustPhase = (walkBase * 0.25 + m.phase) % 1
      const dustX = m.mx - ux * (4 + dustPhase * 13) * scale
      const dustY = m.my - uy * (3 + dustPhase * 9) * scale - dustPhase * 2.5 * scale
      const dustAlpha = Math.sin(dustPhase * Math.PI) * 0.38
      if (dustAlpha > 0.03) {
        ctx.fillStyle = `rgba(226, 214, 178, ${dustAlpha.toFixed(3)})`
        ctx.beginPath()
        ctx.arc(dustX, dustY, (2.2 + dustPhase * 2.4) * scale, 0, Math.PI * 2)
        ctx.fill()
      }
    }

    // 3) 法师战斗吟唱时的脚底奥术法阵微光
    let frameIdx = 1
    let lungeX = 0
    let lungeY = 0
    let strikeProgress = -1

    if (isMoving) {
      frameIdx = Math.floor(walkBase + m.phase * 4) & 3
    } else if (isFighting) {
      const cyc = (attackBase + m.phase) % 1
      // 0..0.22: Frame 0 起手；0.22..0.52: Frame 1 蓄力/拉弓/高举法杖；0.52..0.78: Frame 2 劈斩/放箭/施法爆发；0.78..1.0: Frame 3 收招
      if (cyc < 0.22) {
        frameIdx = 0
      } else if (cyc < 0.52) {
        frameIdx = 1
        // 蓄力微小后撤
        const backPull = Math.sin(((cyc - 0.22) / 0.30) * Math.PI) * (unitClass === 3 ? 1.5 : 2.2) * scale
        lungeX = -ux * backPull
        lungeY = -uy * backPull * 0.65
      } else if (cyc < 0.78) {
        frameIdx = 2
        strikeProgress = (cyc - 0.52) / 0.26
        const pushAmt = Math.sin(strikeProgress * Math.PI) * (unitClass === 2 ? 7.5 : unitClass === 1 ? 5.5 : 2.0) * scale
        lungeX = ux * pushAmt
        lungeY = uy * pushAmt * 0.65
      } else {
        frameIdx = 3
      }

      if (unitClass === 4 && (frameIdx === 1 || frameIdx === 2)) {
        const pulse = 0.5 + 0.5 * Math.sin(nowMs * 0.015 + i)
        ctx.save()
        ctx.strokeStyle = `rgba(56, 189, 248, ${(0.35 + pulse * 0.4).toFixed(2)})`
        ctx.lineWidth = 1.6 * scale
        ctx.beginPath()
        ctx.ellipse(m.mx, m.my + 1 * scale, 13 * scale, 6 * scale, 0, 0, Math.PI * 2)
        ctx.stroke()
        ctx.restore()
      }
    }

    // 4) 绘制当前帧士兵精灵
    ctx.save()
    ctx.translate(m.mx + lungeX, m.my + lungeY)
    if (facingLeft) ctx.scale(-1, 1)
    ctx.drawImage(
      sheet,
      frameIdx * cellW,
      0,
      cellW,
      cellH,
      -memberSize * 0.5,
      -memberSize * footAnchorRatio,
      memberSize,
      memberSize,
    )
    ctx.restore()

    // 5) 爆发帧兵种专属攻击特效（剑气斩击 / 枪锋突刺 / 抛物线箭矢 / 飞驰奥术球）
    if (isFighting && strikeProgress >= 0) {
      drawUnitStrikeVfx(
        ctx,
        unitClass,
        m.mx + lungeX,
        m.my + lungeY - 18 * scale,
        ux,
        uy,
        targetScreenPt,
        strikeProgress,
        scale,
      )
    }
  }
}

/**
 * 与 4 帧战斗动作爆发帧精确同步的兵种攻击特效：
 * 1=步兵月牙剑气斩、2=骑兵长枪突刺光锥、3=弓兵抛物线箭矢、4=法师发光奥术飞弹。
 */
function drawUnitStrikeVfx(
  ctx: CanvasRenderingContext2D,
  unitClass: number,
  originX: number,
  originY: number,
  ux: number,
  uy: number,
  targetPt: { sx: number; sy: number } | null,
  t: number,
  scale: number,
) {
  const angle = Math.atan2(uy, ux)
  const alpha = Math.sin(t * Math.PI)
  if (alpha <= 0.04) return

  ctx.save()
  if (unitClass === 1) {
    // 步兵：月牙白金斩击剑气弧
    ctx.translate(originX + ux * 16 * scale, originY + uy * 12 * scale)
    ctx.rotate(angle)
    ctx.strokeStyle = `rgba(254, 249, 195, ${(alpha * 0.95).toFixed(2)})`
    ctx.lineWidth = (3.4 - t * 1.4) * scale
    ctx.lineCap = 'round'
    ctx.beginPath()
    ctx.arc(-4 * scale, 0, (12 + t * 7) * scale, -0.95 + t * 0.4, 0.75 + t * 0.35)
    ctx.stroke()
  } else if (unitClass === 2) {
    // 骑兵：锐利蓝金长枪突刺冲击线
    ctx.translate(originX + ux * 14 * scale, originY + uy * 10 * scale)
    ctx.rotate(angle)
    const len = (18 + t * 18) * scale
    const grad = ctx.createLinearGradient(0, 0, len, 0)
    grad.addColorStop(0, 'rgba(125, 211, 252, 0)')
    grad.addColorStop(0.6, `rgba(186, 230, 253, ${(alpha * 0.9).toFixed(2)})`)
    grad.addColorStop(1, `rgba(254, 240, 138, ${alpha.toFixed(2)})`)
    ctx.strokeStyle = grad
    ctx.lineWidth = 3.2 * scale
    ctx.beginPath()
    ctx.moveTo(0, 0)
    ctx.lineTo(len, 0)
    ctx.stroke()
  } else if (unitClass === 3 && targetPt) {
    // 弓兵：真实抛物线弧线箭矢飞向敌方目标（含箭羽尾迹与命中火花）
    const tx = targetPt.sx
    const ty = targetPt.sy - 18 * scale
    const dist = Math.hypot(tx - originX, ty - originY)
    const arcH = Math.min(46 * scale, Math.max(14 * scale, dist * 0.24))
    const px = originX + (tx - originX) * t
    const py = originY + (ty - originY) * t - 4 * arcH * t * (1 - t)
    const prevT = Math.max(0, t - 0.14)
    const prevX = originX + (tx - originX) * prevT
    const prevY = originY + (ty - originY) * prevT - 4 * arcH * prevT * (1 - prevT)
    const aAngle = Math.atan2(py - prevY, px - prevX)

    // 淡白羽流轨迹
    ctx.strokeStyle = `rgba(254, 249, 195, ${(alpha * 0.55).toFixed(2)})`
    ctx.lineWidth = 1.6 * scale
    ctx.beginPath()
    ctx.moveTo(prevX, prevY)
    ctx.lineTo(px, py)
    ctx.stroke()

    // 实体木杆箭矢 + 亮白箭簇
    ctx.translate(px, py)
    ctx.rotate(aAngle)
    ctx.strokeStyle = '#fde68a'
    ctx.lineWidth = 2.0 * scale
    ctx.beginPath()
    ctx.moveTo(-9 * scale, 0)
    ctx.lineTo(5 * scale, 0)
    ctx.stroke()
    ctx.fillStyle = '#ffffff'
    ctx.beginPath()
    ctx.moveTo(7 * scale, 0)
    ctx.lineTo(2 * scale, -2.5 * scale)
    ctx.lineTo(2 * scale, 2.5 * scale)
    ctx.closePath()
    ctx.fill()
  } else if (unitClass === 4 && targetPt) {
    // 法师：高能青蓝奥术能量球抛射 + 拖尾光斑 + 命中爆裂环
    const tx = targetPt.sx
    const ty = targetPt.sy - 18 * scale
    const arcH = 22 * scale
    const px = originX + (tx - originX) * t
    const py = originY + (ty - originY) * t - 4 * arcH * t * (1 - t)
    const prevT = Math.max(0, t - 0.18)
    const prevX = originX + (tx - originX) * prevT
    const prevY = originY + (ty - originY) * prevT - 4 * arcH * prevT * (1 - prevT)

    const trail = ctx.createLinearGradient(prevX, prevY, px, py)
    trail.addColorStop(0, 'rgba(56, 189, 248, 0)')
    trail.addColorStop(1, `rgba(125, 211, 252, ${(alpha * 0.85).toFixed(2)})`)
    ctx.strokeStyle = trail
    ctx.lineWidth = 4.2 * scale
    ctx.lineCap = 'round'
    ctx.beginPath()
    ctx.moveTo(prevX, prevY)
    ctx.lineTo(px, py)
    ctx.stroke()

    const orb = ctx.createRadialGradient(px, py, 0.5, px, py, 7.5 * scale)
    orb.addColorStop(0, '#ffffff')
    orb.addColorStop(0.45, '#38bdf8')
    orb.addColorStop(1, 'rgba(56, 189, 248, 0)')
    ctx.fillStyle = orb
    ctx.beginPath()
    ctx.arc(px, py, 7.5 * scale, 0, Math.PI * 2)
    ctx.fill()

    if (t > 0.82) {
      const burst = (t - 0.82) / 0.18
      ctx.strokeStyle = `rgba(186, 230, 253, ${((1 - burst) * 0.9).toFixed(2)})`
      ctx.lineWidth = 2 * scale
      ctx.beginPath()
      ctx.arc(tx, ty, (6 + burst * 14) * scale, 0, Math.PI * 2)
      ctx.stroke()
    }
  }
  ctx.restore()
}

function renderBattleVfxLayer(input: SlgRenderInput) {
  const { ctx, width, height, camera, battles, nowMs } = input
  for (const battle of battles) {
    const ageMs = Math.max(0, nowMs - battle.receivedAtMs)
    const unitPosMap = new Map<string, { sx: number; sy: number }>()

    for (const u of battle.units) {
      const { sx, sy } = worldToScreen(Number(u.x100) / 100, Number(u.y100) / 100, camera, width, height)
      unitPosMap.set(String(u.unitEntityId), { sx, sy })

      // 战斗已结束或该单位已阵亡（currentTroops <= 0）：立即隐藏血条/怒气条/Buff，避免怪物消失后空血条悬空残留
      if (battle.finished || Number(u.currentTroops ?? 0) <= 0) {
        continue
      }

      const bw = 54 * Math.min(camera.zoom, 1.3)
      const ratio = Math.max(0, Math.min(1, Number(u.currentTroops) / Math.max(1, Number(u.maxTroops))))
      const rageRatio = Math.max(0, Math.min(1, Number(u.rage) / 1000))
      const topY = sy - 64 * camera.zoom

      ctx.fillStyle = 'rgba(15, 23, 42, 0.9)'
      ctx.fillRect(sx - bw * 0.5, topY, bw, 11)
      ctx.fillStyle = u.side === 1 ? '#22c55e' : '#ef4444'
      ctx.fillRect(sx - bw * 0.5 + 1, topY + 1, (bw - 2) * ratio, 5)
      if (Number(u.shieldPool) > 0) {
        ctx.fillStyle = '#38bdf8'
        ctx.fillRect(sx - bw * 0.5 + 1, topY + 1, Math.min(bw - 2, (bw - 2) * 0.35), 2.5)
      }
      ctx.fillStyle = '#f59e0b'
      ctx.fillRect(sx - bw * 0.5 + 1, topY + 7, (bw - 2) * rageRatio, 3)

      if (u.buffs && u.buffs.length > 0) {
        let bx = sx - bw * 0.5
        for (const bf of u.buffs.slice(0, 4)) {
          ctx.fillStyle = bf.isDebuff ? '#dc2626' : '#2563eb'
          ctx.beginPath()
          ctx.arc(bx + 4, topY - 6, 4, 0, Math.PI * 2)
          ctx.fill()
          bx += 10
        }
      }
    }

    const floatY = (ageMs / 1000) * 28
    const alpha = Math.max(0, 1 - ageMs / 1200)
    if (alpha <= 0.02) continue

    ctx.save()
    ctx.globalAlpha = alpha
    const textStackByTarget = new Map<string, number>()
    for (const ev of battle.events.slice(0, 14)) {
      const targetKey = String(ev.targetId)
      const dst = unitPosMap.get(targetKey)
      // 抛射箭矢/法球已由兵种攻击动作帧精确同步绘制，此处仅对受击点绘制命中火花与技能 AoE 圈，并错层排布飘字避免重叠
      if (ev.eventType === 3 && dst && ageMs < 420) {
        const sparkT = ageMs / 420
        ctx.strokeStyle = `rgba(254, 240, 138, ${((1 - sparkT) * 0.85).toFixed(2)})`
        ctx.lineWidth = 2
        ctx.beginPath()
        ctx.arc(dst.sx, dst.sy - 16 * camera.zoom, (5 + sparkT * 12) * camera.zoom, 0, Math.PI * 2)
        ctx.stroke()
      }
      if (ev.eventType === 4 && Number(ev.aoeRadiusX100) > 0 && dst) {
        const rad = (Number(ev.aoeRadiusX100) / 100) * TILE_W * 0.38 * camera.zoom
        ctx.strokeStyle = 'rgba(251, 146, 60, 0.92)'
        ctx.fillStyle = 'rgba(251, 146, 60, 0.24)'
        ctx.lineWidth = 2.2
        ctx.beginPath()
        ctx.ellipse(dst.sx, dst.sy, rad, rad * 0.6, 0, 0, Math.PI * 2)
        ctx.fill()
        ctx.stroke()
      }
      if (dst && (Number(ev.value) > 0 || ev.label)) {
        const stackIdx = textStackByTarget.get(targetKey) ?? 0
        textStackByTarget.set(targetKey, stackIdx + 1)
        const text = ev.eventType === 5
          ? `+${ev.value} 治疗`
          : ev.eventType === 6
            ? `+${ev.value} 护盾`
            : ev.value
              ? `-${ev.value}${ev.crit ? '!' : ''}${ev.label ? ` ${ev.label}` : ''}`
              : (ev.label || '')
        const ty = dst.sy - 72 * camera.zoom - floatY - stackIdx * 17
        ctx.font = ev.crit ? '800 15px sans-serif' : '700 12px sans-serif'
        ctx.textAlign = 'center'
        ctx.strokeStyle = 'rgba(15, 23, 42, 0.88)'
        ctx.lineWidth = 3
        ctx.strokeText(text, dst.sx, ty)
        ctx.fillStyle = ev.eventType === 5 ? '#4ade80' : ev.eventType === 6 ? '#38bdf8' : ev.crit ? '#fde047' : '#f87171'
        ctx.fillText(text, dst.sx, ty)
      }
    }
    ctx.restore()
  }
}

function renderMacroStrategicMap(input: SlgRenderInput) {
  const { ctx, width, height, mapSize, macro, nowMs } = input
  // 温暖羊皮纸远景战略底色
  const bg = ctx.createRadialGradient(width * 0.5, height * 0.5, 40, width * 0.5, height * 0.5, Math.max(width, height) * 0.7)
  bg.addColorStop(0, '#465f3a')
  bg.addColorStop(1, '#263822')
  ctx.fillStyle = bg
  ctx.fillRect(0, 0, width, height)

  const pad = 54
  const size = Math.min(width - pad * 2, height - pad * 2)
  const ox = (width - size) * 0.5
  const oy = (height - size) * 0.5

  ctx.fillStyle = '#3c5532'
  roundRect(ctx, ox, oy, size, size, 18)
  ctx.fill()
  ctx.strokeStyle = 'rgba(232, 198, 114, 0.8)'
  ctx.lineWidth = 3
  ctx.stroke()

  const cx = ox + size * 0.5
  const cy = oy + size * 0.5
  const rings = [
    { r: size * 0.44, color: 'rgba(130, 174, 88, 0.28)' },
    { r: size * 0.28, color: 'rgba(56, 189, 248, 0.16)' },
    { r: size * 0.12, color: 'rgba(251, 191, 36, 0.24)' },
  ]
  for (const ring of rings) {
    ctx.beginPath()
    ctx.arc(cx, cy, ring.r, 0, Math.PI * 2)
    ctx.fillStyle = ring.color
    ctx.fill()
    ctx.strokeStyle = 'rgba(245, 208, 120, 0.42)'
    ctx.lineWidth = 1.4
    ctx.stroke()
  }

  for (const t of macro?.territories ?? []) {
    const tx = ox + (Number(t.centerX) / mapSize) * size
    const ty = oy + (Number(t.centerY) / mapSize) * size
    const tr = Math.max(14, (Number(t.radius || 30) / mapSize) * size)
    ctx.fillStyle = 'rgba(56, 189, 248, 0.30)'
    ctx.beginPath()
    ctx.arc(tx, ty, tr, 0, Math.PI * 2)
    ctx.fill()
    ctx.strokeStyle = 'rgba(125, 211, 252, 0.7)'
    ctx.lineWidth = 1.4
    ctx.stroke()
    ctx.fillStyle = '#f0f9ff'
    ctx.font = '700 11px "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.textAlign = 'center'
    ctx.fillText(t.guildName || '联盟领地', tx, ty)
  }

  const pulse = 1 + Math.sin(nowMs * 0.006) * 0.15
  for (const h of macro?.hotspots ?? []) {
    const hx = ox + (Number(h.x) / mapSize) * size
    const hy = oy + (Number(h.y) / mapSize) * size
    const color = h.hotspotType === 1
      ? '#fbbf24'
      : h.hotspotType === 2
        ? '#cbd5e1'
        : h.hotspotType === 5
          ? '#4ade80'
          : '#c084fc'
    ctx.fillStyle = color
    ctx.beginPath()
    ctx.arc(hx, hy, (h.hotspotType === 1 ? 8.5 : 5.5) * pulse, 0, Math.PI * 2)
    ctx.fill()
    ctx.strokeStyle = '#0f172a'
    ctx.lineWidth = 1.2
    ctx.stroke()
    ctx.font = '700 11px "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.fillStyle = '#fef3c7'
    ctx.textAlign = 'center'
    ctx.fillText(h.label || '', hx, hy - 11)
  }
}

function roundRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
) {
  const radius = Math.max(0, Math.min(r, w * 0.5, h * 0.5))
  ctx.beginPath()
  ctx.moveTo(x + radius, y)
  ctx.lineTo(x + w - radius, y)
  ctx.quadraticCurveTo(x + w, y, x + w, y + radius)
  ctx.lineTo(x + w, y + h - radius)
  ctx.quadraticCurveTo(x + w, y + h, x + w - radius, y + h)
  ctx.lineTo(x + radius, y + h)
  ctx.quadraticCurveTo(x, y + h, x, y + h - radius)
  ctx.lineTo(x, y + radius)
  ctx.quadraticCurveTo(x, y, x + radius, y)
  ctx.closePath()
}

function resolveFootprintDebugColor(objType: number): { fill: string; stroke: string; badge: string } {
  if (objType === 1) return { fill: 'rgba(56, 189, 248, 0.24)', stroke: '#38bdf8', badge: '#bae6fd' }
  if (objType >= 2 && objType <= 5) return { fill: 'rgba(74, 222, 128, 0.24)', stroke: '#4ade80', badge: '#bbf7d0' }
  if (objType === 6 || objType === 7) return { fill: 'rgba(248, 113, 113, 0.25)', stroke: '#f87171', badge: '#fecaca' }
  if (objType === 13) return { fill: 'rgba(192, 132, 252, 0.25)', stroke: '#c084fc', badge: '#e9d5ff' }
  return { fill: 'rgba(251, 191, 36, 0.24)', stroke: '#fbbf24', badge: '#fef08a' }
}

function traceTileRectDiamond(
  ctx: CanvasRenderingContext2D,
  x0: number,
  y0: number,
  wTiles: number,
  hTiles: number,
  camera: SlgCameraState,
  width: number,
  height: number,
) {
  const p0 = worldToScreen(x0, y0, camera, width, height)
  const p1 = worldToScreen(x0 + wTiles, y0, camera, width, height)
  const p2 = worldToScreen(x0 + wTiles, y0 + hTiles, camera, width, height)
  const p3 = worldToScreen(x0, y0 + hTiles, camera, width, height)
  ctx.beginPath()
  ctx.moveTo(p0.sx, p0.sy)
  ctx.lineTo(p1.sx, p1.sy)
  ctx.lineTo(p2.sx, p2.sy)
  ctx.lineTo(p3.sx, p3.sy)
  ctx.closePath()
}

/**
 * 调试/战术网格底层：绘制视野内等距 1×1 格线、格点坐标与实体逐格占格高亮（与服务端 placeObjInState 100% 一致）
 */
function renderGridCoordsBaseLayer(input: SlgRenderInput) {
  const { ctx, width, height, camera, mapSize, objs } = input
  const bounds = computeVisibleWorldBounds(camera, width, height, mapSize)
  const minX = Math.max(0, bounds.minX)
  const maxX = Math.min(mapSize - 1, bounds.maxX)
  const minY = Math.max(0, bounds.minY)
  const maxY = Math.min(mapSize - 1, bounds.maxY)

  ctx.save()

  // 1) 等距网格线（大视野自动抽稀，防止卡顿和糊成一片）
  const lineStep = camera.zoom >= 0.48 ? 1 : 5
  const startLineX = Math.floor(minX / lineStep) * lineStep
  const startLineY = Math.floor(minY / lineStep) * lineStep

  for (let x = startLineX; x <= maxX + 1; x += lineStep) {
    const major = x % 5 === 0
    const a = worldToScreen(x - 0.5, minY - 0.5, camera, width, height)
    const b = worldToScreen(x - 0.5, maxY + 0.5, camera, width, height)
    ctx.strokeStyle = major ? 'rgba(15, 23, 42, 0.38)' : 'rgba(15, 23, 42, 0.18)'
    ctx.lineWidth = major ? 1.2 : 0.8
    ctx.beginPath()
    ctx.moveTo(a.sx, a.sy)
    ctx.lineTo(b.sx, b.sy)
    ctx.stroke()
  }
  for (let y = startLineY; y <= maxY + 1; y += lineStep) {
    const major = y % 5 === 0
    const a = worldToScreen(minX - 0.5, y - 0.5, camera, width, height)
    const b = worldToScreen(maxX + 0.5, y - 0.5, camera, width, height)
    ctx.strokeStyle = major ? 'rgba(15, 23, 42, 0.38)' : 'rgba(15, 23, 42, 0.18)'
    ctx.lineWidth = major ? 1.2 : 0.8
    ctx.beginPath()
    ctx.moveTo(a.sx, a.sy)
    ctx.lineTo(b.sx, b.sy)
    ctx.stroke()
  }

  // 2) 静态实体逐格占格高亮（obj.x .. obj.x + footprint - 1, obj.y .. obj.y + footprint - 1）
  for (const obj of objs) {
    const ox = Number(obj.x ?? 0)
    const oy = Number(obj.y ?? 0)
    const fp = Math.max(1, Number(obj.footprint || 1))
    if (ox + fp < minX || ox > maxX || oy + fp < minY || oy > maxY) continue
    const palette = resolveFootprintDebugColor(Number(obj.objType || 0))
    for (let dy = 0; dy < fp; dy++) {
      for (let dx = 0; dx < fp; dx++) {
        traceTileRectDiamond(ctx, ox + dx - 0.5, oy + dy - 0.5, 1, 1, camera, width, height)
        ctx.fillStyle = palette.fill
        ctx.fill()
        ctx.strokeStyle = palette.stroke
        ctx.lineWidth = 1.1
        ctx.stroke()
      }
    }
  }

  // 3) 格点坐标文本（按缩放自适应步长，保证清爽可读不叠字）
  const labelStep = camera.zoom >= 1.05 ? 1 : camera.zoom >= 0.72 ? 2 : camera.zoom >= 0.48 ? 5 : 10
  const startLabelX = Math.floor(minX / labelStep) * labelStep
  const startLabelY = Math.floor(minY / labelStep) * labelStep
  const fSize = Math.max(8, Math.min(11, Math.round(9.5 * camera.zoom)))
  ctx.font = `700 ${fSize}px ui-monospace, SFMono-Regular, Consolas, monospace`
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'

  for (let ty = startLabelY; ty <= maxY; ty += labelStep) {
    for (let tx = startLabelX; tx <= maxX; tx += labelStep) {
      const pt = worldToScreen(tx, ty, camera, width, height)
      if (pt.sx < -40 || pt.sx > width + 40 || pt.sy < -20 || pt.sy > height + 20) continue
      const text = `${tx},${ty}`
      ctx.fillStyle = 'rgba(15, 23, 42, 0.58)'
      ctx.fillText(text, pt.sx + 0.8, pt.sy + 0.8)
      ctx.fillStyle = 'rgba(255, 255, 255, 0.82)'
      ctx.fillText(text, pt.sx, pt.sy)
    }
  }

  ctx.restore()
}

/**
 * 调试/战术网格顶层：在建筑与部队上方绘制外框占格边界、占格尺寸标签与部队当前落点格
 */
function renderGridCoordsTopOverlay(input: SlgRenderInput, smoothPoses: Map<string, SmoothTroopPose>) {
  const { ctx, width, height, camera, mapSize, objs, troops } = input
  const bounds = computeVisibleWorldBounds(camera, width, height, mapSize)
  const minX = Math.max(0, bounds.minX)
  const maxX = Math.min(mapSize - 1, bounds.maxX)
  const minY = Math.max(0, bounds.minY)
  const maxY = Math.min(mapSize - 1, bounds.maxY)

  ctx.save()

  // 1) 每个实体的整体占格外轮廓 + "(x,y) · fp×fp" 标牌
  for (const obj of objs) {
    const ox = Number(obj.x ?? 0)
    const oy = Number(obj.y ?? 0)
    const fp = Math.max(1, Number(obj.footprint || 1))
    if (ox + fp < minX || ox > maxX || oy + fp < minY || oy > maxY) continue
    const palette = resolveFootprintDebugColor(Number(obj.objType || 0))

    traceTileRectDiamond(ctx, ox - 0.5, oy - 0.5, fp, fp, camera, width, height)
    ctx.strokeStyle = palette.stroke
    ctx.lineWidth = 2
    ctx.setLineDash([5, 3])
    ctx.stroke()
    ctx.setLineDash([])

    if (camera.zoom >= 0.55) {
      const centerPt = worldToScreen(ox + (fp - 1) * 0.5, oy + (fp - 1) * 0.5, camera, width, height)
      if (centerPt.sx < -80 || centerPt.sx > width + 80 || centerPt.sy < -40 || centerPt.sy > height + 40) continue
      const tag = fp > 1
        ? `(${ox},${oy})~(${ox + fp - 1},${oy + fp - 1}) · ${fp}×${fp}`
        : `(${ox},${oy}) · 1×1`
      ctx.font = '700 10px ui-monospace, SFMono-Regular, Consolas, monospace'
      const tw = ctx.measureText(tag).width
      const pw = tw + 10
      const ph = 16
      const py = centerPt.sy + 26 * Math.max(0.65, camera.zoom)
      ctx.fillStyle = 'rgba(15, 23, 42, 0.86)'
      roundRect(ctx, centerPt.sx - pw * 0.5, py, pw, ph, 4)
      ctx.fill()
      ctx.strokeStyle = palette.stroke
      ctx.lineWidth = 1
      ctx.stroke()
      ctx.fillStyle = palette.badge
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillText(tag, centerPt.sx, py + ph * 0.53)
    }
  }

  // 2) 每支部队当前落点格高亮 + 精确坐标标签
  for (const t of troops) {
    const troopId = String(t.troopId)
    const stateNum = Number(t.state || 0)
    const pose = smoothPoses.get(troopId)
    const wx = stateNum === proto.SlgTroopState.SlgTroopGathering
      ? Number(t.targetX || (Number(t.curX ?? 0) / 100))
      : (pose ? pose.wx : Number(t.curX ?? 0) / 100)
    const wy = stateNum === proto.SlgTroopState.SlgTroopGathering
      ? Number(t.targetY || (Number(t.curY ?? 0) / 100))
      : (pose ? pose.wy : Number(t.curY ?? 0) / 100)
    const tileX = Math.round(wx)
    const tileY = Math.round(wy)
    if (tileX < minX || tileX > maxX || tileY < minY || tileY > maxY) continue

    traceTileRectDiamond(ctx, tileX - 0.5, tileY - 0.5, 1, 1, camera, width, height)
    ctx.fillStyle = 'rgba(250, 204, 21, 0.22)'
    ctx.fill()
    ctx.strokeStyle = '#fde047'
    ctx.lineWidth = 2
    ctx.stroke()

    if (camera.zoom >= 0.55) {
      const pt = worldToScreen(wx, wy, camera, width, height)
      const tag = `部队 格(${tileX},${tileY}) [${wx.toFixed(1)},${wy.toFixed(1)}]`
      ctx.font = '700 10px ui-monospace, SFMono-Regular, Consolas, monospace'
      const tw = ctx.measureText(tag).width
      const pw = tw + 10
      const ph = 16
      const py = pt.sy + 14 * Math.max(0.65, camera.zoom)
      ctx.fillStyle = 'rgba(28, 25, 23, 0.88)'
      roundRect(ctx, pt.sx - pw * 0.5, py, pw, ph, 4)
      ctx.fill()
      ctx.strokeStyle = '#fde047'
      ctx.lineWidth = 1
      ctx.stroke()
      ctx.fillStyle = '#fef08a'
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillText(tag, pt.sx, py + ph * 0.53)
    }
  }

  ctx.restore()
}

/**
 * 雷达搜索定位高亮：在搜索到的目标头顶绘制醒目跳动的金色向下箭头 + 地面脉冲定位光环
 */
function renderSearchBeaconOverlay(input: SlgRenderInput) {
  const { ctx, width, height, camera, searchBeacon, nowMs } = input
  if (!searchBeacon) return
  const { sx, sy } = worldToScreen(searchBeacon.x, searchBeacon.y, camera, width, height)
  if (sx < -120 || sx > width + 120 || sy < -160 || sy > height + 120) return

  const scale = Math.max(0.75, Math.min(1.4, camera.zoom))
  const pulse = (nowMs % 1200) / 1200
  const bob = Math.sin(nowMs * 0.0085) * 7 * scale

  ctx.save()

  // 1) 地面呼吸脉冲金色定位光环
  ctx.save()
  ctx.translate(sx, sy + 4 * scale)
  ctx.scale(1, 0.48)
  const rOuter = (26 + pulse * 34) * scale
  ctx.strokeStyle = `rgba(253, 224, 71, ${((1 - pulse) * 0.92).toFixed(2)})`
  ctx.lineWidth = Math.max(2, 3 * scale)
  ctx.beginPath()
  ctx.arc(0, 0, rOuter, 0, Math.PI * 2)
  ctx.stroke()

  ctx.strokeStyle = 'rgba(250, 204, 21, 0.9)'
  ctx.lineWidth = Math.max(1.8, 2.5 * scale)
  ctx.beginPath()
  ctx.arc(0, 0, 26 * scale, 0, Math.PI * 2)
  ctx.stroke()
  ctx.restore()

  // 2) 目标正上方立体金色向下箭头（带柔光与平滑上下弹跳）
  const tipY = sy - 70 * scale + bob
  const shaftW = 9 * scale
  const shaftH = 18 * scale
  const headW = 20 * scale
  const headH = 18 * scale

  ctx.save()
  ctx.shadowColor = 'rgba(250, 204, 21, 0.85)'
  ctx.shadowBlur = 14 * scale

  ctx.beginPath()
  ctx.moveTo(sx, tipY)
  ctx.lineTo(sx - headW, tipY - headH)
  ctx.lineTo(sx - shaftW, tipY - headH)
  ctx.lineTo(sx - shaftW, tipY - headH - shaftH)
  ctx.lineTo(sx + shaftW, tipY - headH - shaftH)
  ctx.lineTo(sx + shaftW, tipY - headH)
  ctx.lineTo(sx + headW, tipY - headH)
  ctx.closePath()

  const grad = ctx.createLinearGradient(sx, tipY - headH - shaftH, sx, tipY)
  grad.addColorStop(0, '#fef08a')
  grad.addColorStop(0.55, '#facc15')
  grad.addColorStop(1, '#ea580c')
  ctx.fillStyle = grad
  ctx.fill()

  ctx.lineWidth = Math.max(2, 2.4 * scale)
  ctx.strokeStyle = '#451a03'
  ctx.stroke()

  // 顶部微高光
  ctx.shadowBlur = 0
  ctx.fillStyle = 'rgba(255, 255, 255, 0.55)'
  ctx.fillRect(sx - shaftW * 0.55, tipY - headH - shaftH + 2.5 * scale, shaftW * 1.1, 3.5 * scale)
  ctx.restore()

  ctx.restore()
}

/**
 * 点击空地后的 2×2 定点迁城/扎营选格预览框
 */
function renderSelectedTilePreview(input: SlgRenderInput) {
  const { ctx, width, height, camera, selectedTile, nowMs } = input
  if (!selectedTile) return
  const pulse = 0.72 + Math.sin(nowMs * 0.008) * 0.22
  ctx.save()
  // 1) 主城 2×2 落脚范围预览
  traceTileRectDiamond(ctx, selectedTile.x - 0.5, selectedTile.y - 0.5, 2, 2, camera, width, height)
  ctx.fillStyle = `rgba(250, 204, 21, ${(0.18 * pulse).toFixed(2)})`
  ctx.fill()
  ctx.strokeStyle = `rgba(253, 224, 71, ${pulse.toFixed(2)})`
  ctx.lineWidth = 2.2
  ctx.setLineDash([6, 4])
  ctx.stroke()
  ctx.setLineDash([])

  // 2) 锚点 1×1 格高亮
  traceTileRectDiamond(ctx, selectedTile.x - 0.5, selectedTile.y - 0.5, 1, 1, camera, width, height)
  ctx.strokeStyle = '#fef08a'
  ctx.lineWidth = 1.6
  ctx.stroke()

  const pt = worldToScreen(selectedTile.x, selectedTile.y, camera, width, height)
  ctx.font = '800 11px ui-monospace, SFMono-Regular, Consolas, monospace'
  const label = `📍 (${selectedTile.x}, ${selectedTile.y}) · 2×2`
  const tw = ctx.measureText(label).width
  const pw = tw + 12
  const ph = 18
  const py = pt.sy - 32 * Math.max(0.7, camera.zoom)
  ctx.fillStyle = 'rgba(20, 28, 16, 0.92)'
  roundRect(ctx, pt.sx - pw * 0.5, py, pw, ph, 5)
  ctx.fill()
  ctx.strokeStyle = '#fde047'
  ctx.lineWidth = 1.2
  ctx.stroke()
  ctx.fillStyle = '#fef08a'
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.fillText(label, pt.sx, py + ph * 0.54)
  ctx.restore()
}
