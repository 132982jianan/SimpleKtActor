<template>
  <div ref="containerRef" class="mj-3d-host" aria-label="3D 麻将牌桌"></div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import * as THREE from 'three'
import feltUrl from '../../assets/mj/mj_felt_medallion.jpg'
import mahoganyUrl from '../../assets/mj/mj_mahogany_wood.jpg'
import carpetUrl from '../../assets/mj/mj_brocade_carpet.jpg'
import { drawCompassCanvas, getTileFaceTexture } from '../../utils/mjTileTextures'

export interface Mj3dMeld {
  tiles: number[]
  anGangHidden?: boolean
}

export interface Mj3dSeatView {
  /** 绝对座位号 0..3 */
  seat: number
  /** 暗手张数（正常对局对家/左右家使用） */
  handCount: number
  /** 明牌手牌（回放模式或摊牌时展示） */
  openHand?: number[]
  /** 刚摸到的牌（若存在则在手牌末尾留出间距） */
  drawnTile?: number
  /** 是否在暗手末尾额外空出一张摸牌间隔（正常对局轮到该家出牌时） */
  hasDrawnGap?: boolean
  /** 副露列表 */
  melds: Mj3dMeld[]
  /** 牌河列表 */
  discards: number[]
}

const props = withDefaults(
  defineProps<{
    /** 按相对视角顺序传入：[0]=下方(我), [1]=右侧(下家), [2]=上方(对家), [3]=左侧(上家) */
    seats: [Mj3dSeatView, Mj3dSeatView, Mj3dSeatView, Mj3dSeatView]
    /** 当前行动方的相对索引 0..3，-1 表示无 */
    activeRel: number
    /** 四个相对方位的门风字：[bottom, right, top, left] */
    winds: [string, string, string, string]
    /** 中央罗盘倒计时文字（如 '08' 或 '--'） */
    countdownText: string
    /** 倒计时是否紧迫（红字） */
    countdownUrgent?: boolean
    /** 剩余牌墙张数 */
    wallRemain: number
    /** 最近打出的牌（相对索引与牌河下标） */
    latestDiscardRel?: number
    latestDiscardIdx?: number
    /** 是否四家明牌展示（回放模式为 true） */
    revealAllHands?: boolean
    /** 牌桌中央暗纹标题（如 '经典大众麻将 · 初级场'） */
    tableWatermark?: string
  }>(),
  {
    countdownUrgent: false,
    latestDiscardRel: -1,
    latestDiscardIdx: -1,
    revealAllHands: false,
    tableWatermark: '',
  },
)

const containerRef = ref<HTMLElement | null>(null)

// Three.js 核心句柄
let renderer: THREE.WebGLRenderer | null = null
let scene: THREE.Scene | null = null
let camera: THREE.PerspectiveCamera | null = null
let dynamicGroup: THREE.Group | null = null
let beaconMesh: THREE.Mesh | null = null
let beaconRingMesh: THREE.Mesh | null = null
let beaconBaseY = 0.65
let compassCanvas: HTMLCanvasElement | null = null
let compassTex: THREE.CanvasTexture | null = null
let watermarkCanvas: HTMLCanvasElement | null = null
let watermarkTex: THREE.CanvasTexture | null = null
let resizeObserver: ResizeObserver | null = null
let animId = 0

// 共享几何与基础材质（避免重复分配 GPU 资源）
const TW = 0.62
const TH = 0.86
const T_IVORY_D = 0.28
const T_BACK_D = 0.15
const T_TOTAL_D = T_IVORY_D + T_BACK_D

let ivoryGeo: THREE.BoxGeometry | null = null
let backGeo: THREE.BoxGeometry | null = null
let ivorySideMat: THREE.MeshStandardMaterial | null = null
let greenBackMat: THREE.MeshStandardMaterial | null = null
let highlightRingGeo: THREE.RingGeometry | null = null
let highlightRingMat: THREE.MeshBasicMaterial | null = null
const tileFaceMatCache = new Map<number, THREE.MeshStandardMaterial[]>()
const loadedTextures: THREE.Texture[] = []

function ensureSharedResources(maxAnisotropy: number) {
  if (!ivoryGeo) {
    ivoryGeo = new THREE.BoxGeometry(TW, TH, T_IVORY_D)
  }
  if (!backGeo) {
    backGeo = new THREE.BoxGeometry(TW, TH, T_BACK_D)
  }
  if (!ivorySideMat) {
    ivorySideMat = new THREE.MeshStandardMaterial({
      color: 0xf4f6f8,
      roughness: 0.22,
      metalness: 0.04,
    })
  }
  if (!greenBackMat) {
    greenBackMat = new THREE.MeshStandardMaterial({
      color: 0x2bc92e,
      emissive: 0x0a3d0c,
      emissiveIntensity: 0.24,
      roughness: 0.18,
      metalness: 0.05,
    })
  }
  if (!highlightRingGeo) {
    highlightRingGeo = new THREE.RingGeometry(0.32, 0.42, 24)
  }
  if (!highlightRingMat) {
    highlightRingMat = new THREE.MeshBasicMaterial({
      color: 0xffc83d,
      side: THREE.DoubleSide,
      transparent: true,
      opacity: 0.9,
    })
  }
  // 预热基础空白牌面材质
  getTileMaterials(-1, maxAnisotropy)
}

function getTileMaterials(tile: number, maxAnisotropy: number): THREE.MeshStandardMaterial[] {
  const key = tile >= 0 && tile <= 33 ? tile : -1
  const cached = tileFaceMatCache.get(key)
  if (cached) return cached

  const faceTex = getTileFaceTexture(key, maxAnisotropy)
  const faceMat = new THREE.MeshStandardMaterial({
    map: faceTex,
    roughness: 0.18,
    metalness: 0.03,
  })
  const mats = [
    ivorySideMat!,
    ivorySideMat!,
    ivorySideMat!,
    ivorySideMat!,
    faceMat, // +Z 正面花纹
    ivorySideMat!,
  ]
  tileFaceMatCache.set(key, mats)
  return mats
}

/**
 * 构建单张 3D 双层麻将牌（白瓷主体 + 翡翠绿背层）
 * 本地坐标：正面朝 +Z，翡翠绿牌背朝 -Z，牌顶朝 +Y
 */
function createTileMesh(tile: number, scale = 1, maxAnisotropy = 8): THREE.Group {
  const group = new THREE.Group()

  const ivory = new THREE.Mesh(ivoryGeo!, getTileMaterials(tile, maxAnisotropy))
  ivory.position.z = T_BACK_D / 2
  ivory.castShadow = true
  ivory.receiveShadow = true

  const back = new THREE.Mesh(backGeo!, greenBackMat!)
  back.position.z = -T_IVORY_D / 2
  back.castShadow = true
  back.receiveShadow = true

  group.add(ivory)
  group.add(back)
  if (scale !== 1) {
    group.scale.setScalar(scale)
  }
  return group
}

/**
 * 摆放一张站立的暗手牌
 * rel: 1=右侧(牌面朝+X, 绿背朝中央-X), 2=上方(牌面朝-Z, 绿背朝中央+Z), 3=左侧(牌面朝-X, 绿背朝中央+X)
 */
function placeStandingConcealedTile(rel: 1 | 2 | 3, x: number, z: number, scale = 1, maxAniso = 8) {
  const mesh = createTileMesh(-1, scale, maxAniso)
  const y = (TH * scale) / 2
  mesh.position.set(x, y, z)
  if (rel === 2) {
    mesh.rotation.y = Math.PI
  } else if (rel === 3) {
    mesh.rotation.y = -Math.PI / 2
  } else if (rel === 1) {
    mesh.rotation.y = Math.PI / 2
  }
  dynamicGroup!.add(mesh)
}

/**
 * 摆放一张平躺的麻将牌（牌河 / 副露 / 回放明牌手牌）
 * faceDown=true 时绿背朝上（用于暗杠）
 * forceUprightTop=true 时对家牌面正向朝我方（提升读牌体验）
 */
function placeFlatTile(
  tile: number,
  rel: 0 | 1 | 2 | 3,
  x: number,
  z: number,
  options?: {
    scale?: number
    faceDown?: boolean
    isLatest?: boolean
    isHighlight?: boolean
    uprightTop?: boolean
    maxAniso?: number
  },
) {
  const scale = options?.scale ?? 1
  const faceDown = options?.faceDown ?? false
  const maxAniso = options?.maxAniso ?? 8
  const mesh = createTileMesh(faceDown ? -1 : tile, scale, maxAniso)
  const y = (T_TOTAL_D * scale) / 2 + 0.01

  mesh.rotation.order = 'YXZ'
  mesh.rotation.x = faceDown ? Math.PI / 2 : -Math.PI / 2

  if (rel === 0) {
    mesh.rotation.y = 0
  } else if (rel === 1) {
    mesh.rotation.y = Math.PI / 2
  } else if (rel === 2) {
    mesh.rotation.y = options?.uprightTop ? 0 : Math.PI
  } else if (rel === 3) {
    mesh.rotation.y = -Math.PI / 2
  }

  mesh.position.set(x, y, z)
  dynamicGroup!.add(mesh)

  if (options?.isHighlight) {
    const ring = new THREE.Mesh(highlightRingGeo!, highlightRingMat!)
    ring.rotation.x = -Math.PI / 2
    ring.position.set(x, y + (T_TOTAL_D * scale) / 2 + 0.025, z)
    dynamicGroup!.add(ring)
  }

  if (options?.isLatest && beaconMesh && beaconRingMesh) {
    beaconBaseY = y + (T_TOTAL_D * scale) / 2 + 0.62
    beaconMesh.position.set(x, beaconBaseY, z)
    beaconMesh.visible = true
    beaconRingMesh.position.set(x, y + (T_TOTAL_D * scale) / 2 + 0.03, z)
    beaconRingMesh.visible = true
  }
}

function updateWatermarkTexture() {
  if (!watermarkCanvas || !watermarkTex) return
  const ctx = watermarkCanvas.getContext('2d')!
  ctx.clearRect(0, 0, watermarkCanvas.width, watermarkCanvas.height)
  const text = props.tableWatermark?.trim()
  if (text) {
    ctx.font = '700 40px "Microsoft YaHei", "PingFang SC", sans-serif'
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    ctx.fillStyle = 'rgba(4, 48, 56, 0.52)'
    ctx.fillText(text, watermarkCanvas.width / 2, watermarkCanvas.height / 2)
  }
  watermarkTex.needsUpdate = true
}

function updateCompassTexture() {
  if (!compassCanvas || !compassTex) return
  drawCompassCanvas(compassCanvas, {
    winds: props.winds,
    activeRel: props.activeRel,
    countdownText: props.countdownText,
    urgent: !!props.countdownUrgent,
    wallRemain: props.wallRemain,
  })
  compassTex.needsUpdate = true
}

function rebuildDynamicTiles() {
  if (!dynamicGroup || !renderer) return
  const maxAniso = Math.min(8, renderer.capabilities.getMaxAnisotropy())

  while (dynamicGroup.children.length > 0) {
    dynamicGroup.remove(dynamicGroup.children[0])
  }
  if (beaconMesh) beaconMesh.visible = false
  if (beaconRingMesh) beaconRingMesh.visible = false

  const [botSeat, rightSeat, topSeat, leftSeat] = props.seats

  // ==================== 1. 四家牌河（围绕中央罗盘 6张/行） ====================
  const riverScale = 0.88
  const rStepAlong = TW * riverScale + 0.045 // ~0.59
  const rStepRow = TH * riverScale + 0.055   // ~0.81
  const perRow = 6

  // 下方牌河 (rel=0)：从 z=1.92 向下展开
  botSeat.discards.forEach((tile, idx) => {
    const row = Math.floor(idx / perRow)
    const col = idx % perRow
    const x = (col - (perRow - 1) / 2) * rStepAlong
    const z = 1.92 + row * rStepRow
    placeFlatTile(tile, 0, x, z, {
      scale: riverScale,
      isLatest: props.latestDiscardRel === 0 && props.latestDiscardIdx === idx,
      maxAniso,
    })
  })

  // 上方牌河 (rel=2)：从 z=-1.92 向上展开（按我方视觉正向显示便于辨认，也可清晰区分方位）
  topSeat.discards.forEach((tile, idx) => {
    const row = Math.floor(idx / perRow)
    const col = idx % perRow
    // 从右往左排，符合真实麻将对家出牌习惯
    const x = ((perRow - 1) / 2 - col) * rStepAlong
    const z = -1.92 - row * rStepRow
    placeFlatTile(tile, 2, x, z, {
      scale: riverScale,
      uprightTop: true,
      isLatest: props.latestDiscardRel === 2 && props.latestDiscardIdx === idx,
      maxAniso,
    })
  })

  // 左侧牌河 (rel=3)：从 x=-1.92 向左展开（每列从上到下 6 张，牌面向右旋转90度）
  leftSeat.discards.forEach((tile, idx) => {
    const row = Math.floor(idx / perRow)
    const col = idx % perRow
    const x = -1.96 - row * rStepRow
    const z = (col - (perRow - 1) / 2) * rStepAlong
    placeFlatTile(tile, 3, x, z, {
      scale: riverScale,
      isLatest: props.latestDiscardRel === 3 && props.latestDiscardIdx === idx,
      maxAniso,
    })
  })

  // 右侧牌河 (rel=1)：从 x=+1.92 向右展开（每列从下到上 6 张，牌面向左旋转-90度）
  rightSeat.discards.forEach((tile, idx) => {
    const row = Math.floor(idx / perRow)
    const col = idx % perRow
    const x = 1.96 + row * rStepRow
    const z = ((perRow - 1) / 2 - col) * rStepAlong
    placeFlatTile(tile, 1, x, z, {
      scale: riverScale,
      isLatest: props.latestDiscardRel === 1 && props.latestDiscardIdx === idx,
      maxAniso,
    })
  })

  // ==================== 2. 对家（上方 rel=2）手牌与副露 ====================
  const topScale = props.revealAllHands ? 0.92 : 0.96
  const topStep = TW * topScale + 0.03
  const topZ = -6.08
  const topMeldsWidth = topSeat.melds.reduce((acc, m) => acc + m.tiles.length * (TW * 0.84 + 0.025) + 0.28, 0)

  if (props.revealAllHands && topSeat.openHand) {
    const tiles = topSeat.openHand
    const drawn = topSeat.drawnTile ?? -1
    const mainList = [...tiles]
    let separatedDrawn = -1
    if (drawn >= 0) {
      const idx = mainList.lastIndexOf(drawn)
      if (idx >= 0) {
        mainList.splice(idx, 1)
        separatedDrawn = drawn
      }
    }
    const handW = mainList.length * topStep + (separatedDrawn >= 0 ? topStep + 0.3 : 0)
    const totalW = handW + (topMeldsWidth > 0 ? topMeldsWidth + 0.35 : 0)
    let cursorX = -totalW / 2 + (TW * topScale) / 2

    for (const t of mainList) {
      placeFlatTile(t, 2, cursorX, topZ, { scale: topScale, uprightTop: true, maxAniso })
      cursorX += topStep
    }
    if (separatedDrawn >= 0) {
      cursorX += 0.3
      placeFlatTile(separatedDrawn, 2, cursorX, topZ, {
        scale: topScale,
        uprightTop: true,
        isHighlight: props.activeRel === 2,
        maxAniso,
      })
      cursorX += topStep
    }
    if (topSeat.melds.length) {
      cursorX += 0.35
      for (const m of topSeat.melds) {
        for (const mt of m.tiles) {
          placeFlatTile(mt, 2, cursorX, topZ, {
            scale: 0.84,
            faceDown: !!m.anGangHidden,
            uprightTop: true,
            maxAniso,
          })
          cursorX += TW * 0.84 + 0.025
        }
        cursorX += 0.28
      }
    }
  } else {
    const count = Math.min(topSeat.handCount, 14)
    const hasGap = !!topSeat.hasDrawnGap && count > 1
    const handW = count * topStep + (hasGap ? 0.28 : 0)
    const totalW = handW + (topMeldsWidth > 0 ? topMeldsWidth + 0.35 : 0)
    let cursorX = -totalW / 2 + (TW * topScale) / 2

    for (let i = 0; i < count; i++) {
      if (hasGap && i === count - 1) cursorX += 0.28
      placeStandingConcealedTile(2, cursorX, topZ, topScale, maxAniso)
      cursorX += topStep
    }
    if (topSeat.melds.length) {
      cursorX += 0.35
      for (const m of topSeat.melds) {
        const tilesToDraw = m.tiles.length ? m.tiles : [-1, -1, -1, -1]
        for (const mt of tilesToDraw) {
          placeFlatTile(mt, 2, cursorX, topZ + 0.08, {
            scale: 0.84,
            faceDown: !!m.anGangHidden && mt < 0,
            uprightTop: true,
            maxAniso,
          })
          cursorX += TW * 0.84 + 0.025
        }
        cursorX += 0.28
      }
    }
  }

  // ==================== 3. 上家（左侧 rel=3）手牌与副露 ====================
  const sideScale = props.revealAllHands ? 0.92 : 0.98
  const sideStep = TW * sideScale + 0.03
  const leftX = -6.08
  const leftMeldsLen = leftSeat.melds.reduce((acc, m) => acc + (m.tiles.length || 4) * (TW * 0.84 + 0.025) + 0.26, 0)

  if (props.revealAllHands && leftSeat.openHand) {
    const tiles = leftSeat.openHand
    const drawn = leftSeat.drawnTile ?? -1
    const mainList = [...tiles]
    let separatedDrawn = -1
    if (drawn >= 0) {
      const idx = mainList.lastIndexOf(drawn)
      if (idx >= 0) {
        mainList.splice(idx, 1)
        separatedDrawn = drawn
      }
    }
    const handLen = mainList.length * sideStep + (separatedDrawn >= 0 ? sideStep + 0.28 : 0)
    const totalLen = handLen + (leftMeldsLen > 0 ? leftMeldsLen + 0.32 : 0)
    let cursorZ = -totalLen / 2 + (TW * sideScale) / 2

    // 副露排在上方，手牌排在下方
    for (const m of leftSeat.melds) {
      for (const mt of m.tiles) {
        placeFlatTile(mt, 3, leftX, cursorZ, {
          scale: 0.84,
          faceDown: !!m.anGangHidden,
          maxAniso,
        })
        cursorZ += TW * 0.84 + 0.025
      }
      cursorZ += 0.26
    }
    if (leftSeat.melds.length) cursorZ += 0.32

    for (const t of mainList) {
      placeFlatTile(t, 3, leftX, cursorZ, { scale: sideScale, maxAniso })
      cursorZ += sideStep
    }
    if (separatedDrawn >= 0) {
      cursorZ += 0.28
      placeFlatTile(separatedDrawn, 3, leftX, cursorZ, {
        scale: sideScale,
        isHighlight: props.activeRel === 3,
        maxAniso,
      })
    }
  } else {
    const count = Math.min(leftSeat.handCount, 14)
    const hasGap = !!leftSeat.hasDrawnGap && count > 1
    const handLen = count * sideStep + (hasGap ? 0.26 : 0)
    const totalLen = handLen + (leftMeldsLen > 0 ? leftMeldsLen + 0.32 : 0)
    let cursorZ = -totalLen / 2 + (TW * sideScale) / 2

    for (const m of leftSeat.melds) {
      const tilesToDraw = m.tiles.length ? m.tiles : [-1, -1, -1, -1]
      for (const mt of tilesToDraw) {
        placeFlatTile(mt, 3, leftX + 0.08, cursorZ, {
          scale: 0.84,
          faceDown: !!m.anGangHidden && mt < 0,
          maxAniso,
        })
        cursorZ += TW * 0.84 + 0.025
      }
      cursorZ += 0.26
    }
    if (leftSeat.melds.length) cursorZ += 0.32

    for (let i = 0; i < count; i++) {
      if (hasGap && i === count - 1) cursorZ += 0.26
      placeStandingConcealedTile(3, leftX, cursorZ, sideScale, maxAniso)
      cursorZ += sideStep
    }
  }

  // ==================== 4. 下家（右侧 rel=1）手牌与副露 ====================
  const rightX = 6.08
  const rightMeldsLen = rightSeat.melds.reduce((acc, m) => acc + (m.tiles.length || 4) * (TW * 0.84 + 0.025) + 0.26, 0)

  if (props.revealAllHands && rightSeat.openHand) {
    const tiles = rightSeat.openHand
    const drawn = rightSeat.drawnTile ?? -1
    const mainList = [...tiles]
    let separatedDrawn = -1
    if (drawn >= 0) {
      const idx = mainList.lastIndexOf(drawn)
      if (idx >= 0) {
        mainList.splice(idx, 1)
        separatedDrawn = drawn
      }
    }
    const handLen = mainList.length * sideStep + (separatedDrawn >= 0 ? sideStep + 0.28 : 0)
    const totalLen = handLen + (rightMeldsLen > 0 ? rightMeldsLen + 0.32 : 0)
    let cursorZ = totalLen / 2 - (TW * sideScale) / 2

    // 副露排在下方，手牌向上排列（与上家中心对称）
    for (const m of rightSeat.melds) {
      for (const mt of m.tiles) {
        placeFlatTile(mt, 1, rightX, cursorZ, {
          scale: 0.84,
          faceDown: !!m.anGangHidden,
          maxAniso,
        })
        cursorZ -= TW * 0.84 + 0.025
      }
      cursorZ -= 0.26
    }
    if (rightSeat.melds.length) cursorZ -= 0.32

    for (const t of mainList) {
      placeFlatTile(t, 1, rightX, cursorZ, { scale: sideScale, maxAniso })
      cursorZ -= sideStep
    }
    if (separatedDrawn >= 0) {
      cursorZ -= 0.28
      placeFlatTile(separatedDrawn, 1, rightX, cursorZ, {
        scale: sideScale,
        isHighlight: props.activeRel === 1,
        maxAniso,
      })
    }
  } else {
    const count = Math.min(rightSeat.handCount, 14)
    const hasGap = !!rightSeat.hasDrawnGap && count > 1
    const handLen = count * sideStep + (hasGap ? 0.26 : 0)
    const totalLen = handLen + (rightMeldsLen > 0 ? rightMeldsLen + 0.32 : 0)
    let cursorZ = totalLen / 2 - (TW * sideScale) / 2

    for (const m of rightSeat.melds) {
      const tilesToDraw = m.tiles.length ? m.tiles : [-1, -1, -1, -1]
      for (const mt of tilesToDraw) {
        placeFlatTile(mt, 1, rightX - 0.08, cursorZ, {
          scale: 0.84,
          faceDown: !!m.anGangHidden && mt < 0,
          maxAniso,
        })
        cursorZ -= TW * 0.84 + 0.025
      }
      cursorZ -= 0.26
    }
    if (rightSeat.melds.length) cursorZ -= 0.32

    for (let i = 0; i < count; i++) {
      if (hasGap && i === count - 1) cursorZ -= 0.26
      placeStandingConcealedTile(1, rightX, cursorZ, sideScale, maxAniso)
      cursorZ -= sideStep
    }
  }
}

function updateCameraForSize(width: number, height: number) {
  if (!camera || !renderer) return
  const safeH = Math.max(height, 1)
  const aspect = width / safeH
  camera.aspect = aspect
  // 宽屏 16:9 完整呈现梯形桌台 + 左右红木边框 + 两侧紫红锦缎；窄屏自动拉远确保左右两家 100% 可见
  const distFactor = aspect < 1.56 ? Math.min(1.55, 1.56 / Math.max(aspect, 0.8)) : 1
  camera.position.set(0, 15.1 * distFactor, 12.6 * distFactor)
  camera.lookAt(0, -0.35, 1.05)
  camera.updateProjectionMatrix()
  renderer.setSize(width, safeH, false)
}

function buildStaticScene(maxAniso: number) {
  scene = new THREE.Scene()
  scene.background = new THREE.Color(0x280d18)

  const texLoader = new THREE.TextureLoader()
  const loadTex = (url: string, repeatX = 1, repeatY = 1) => {
    const tex = texLoader.load(url)
    tex.colorSpace = THREE.SRGBColorSpace
    tex.anisotropy = maxAniso
    if (repeatX > 1 || repeatY > 1) {
      tex.wrapS = THREE.RepeatWrapping
      tex.wrapT = THREE.RepeatWrapping
      tex.repeat.set(repeatX, repeatY)
    }
    loadedTextures.push(tex)
    return tex
  }

  // 光源系统：柔和天顶漫反射 + 主暖光投影 + 青绿边缘补光
  const hemi = new THREE.HemisphereLight(0xf3fcff, 0x3b1725, 1.05)
  scene.add(hemi)

  const keyLight = new THREE.DirectionalLight(0xfff6e5, 1.38)
  keyLight.position.set(2.8, 18.5, 9.2)
  keyLight.castShadow = true
  keyLight.shadow.mapSize.set(2048, 2048)
  keyLight.shadow.camera.near = 6
  keyLight.shadow.camera.far = 36
  keyLight.shadow.camera.left = -9.5
  keyLight.shadow.camera.right = 9.5
  keyLight.shadow.camera.top = 9.5
  keyLight.shadow.camera.bottom = -9.5
  keyLight.shadow.bias = -0.0005
  scene.add(keyLight)

  const rimLight = new THREE.DirectionalLight(0x9cecf2, 0.48)
  rimLight.position.set(-7.5, 10.5, -8.5)
  scene.add(rimLight)

  // 1. 外围紫红锦缎地毯（无缝铺满任意宽屏）
  const carpetTex = loadTex(carpetUrl, 4, 4)
  const carpetMesh = new THREE.Mesh(
    new THREE.PlaneGeometry(54, 54),
    new THREE.MeshStandardMaterial({
      map: carpetTex,
      roughness: 0.88,
      metalness: 0.04,
    }),
  )
  carpetMesh.rotation.x = -Math.PI / 2
  carpetMesh.position.y = -0.34
  carpetMesh.receiveShadow = true
  scene.add(carpetMesh)

  // 2. 桌底阴影底座
  const tableBase = new THREE.Mesh(
    new THREE.BoxGeometry(17.2, 0.55, 17.2),
    new THREE.MeshStandardMaterial({ color: 0x260b07, roughness: 0.7 }),
  )
  tableBase.position.y = -0.3
  scene.add(tableBase)

  // 3. 湖蓝青翠绒布牌桌面（含中央祥云团龙暗纹）
  const feltSize = 14.4
  const feltTex = loadTex(feltUrl)
  const feltMesh = new THREE.Mesh(
    new THREE.PlaneGeometry(feltSize, feltSize),
    new THREE.MeshStandardMaterial({
      map: feltTex,
      roughness: 0.84,
      metalness: 0.03,
    }),
  )
  feltMesh.rotation.x = -Math.PI / 2
  feltMesh.position.y = 0
  feltMesh.receiveShadow = true
  scene.add(feltMesh)

  // 牌桌暗纹场次文字（参考图中央上方柔和水印）
  watermarkCanvas = document.createElement('canvas')
  watermarkCanvas.width = 768
  watermarkCanvas.height = 128
  watermarkTex = new THREE.CanvasTexture(watermarkCanvas)
  watermarkTex.colorSpace = THREE.SRGBColorSpace
  watermarkTex.anisotropy = maxAniso
  updateWatermarkTexture()
  const wmPlane = new THREE.Mesh(
    new THREE.PlaneGeometry(5.6, 0.92),
    new THREE.MeshBasicMaterial({ map: watermarkTex, transparent: true, depthWrite: false }),
  )
  wmPlane.rotation.x = -Math.PI / 2
  wmPlane.position.set(0, 0.008, -1.68)
  scene.add(wmPlane)

  // 4. 红木烤漆四边框（还原参考图光泽红木斜边桌框）
  const woodTexH = loadTex(mahoganyUrl, 2.2, 1)
  const woodTexV = loadTex(mahoganyUrl, 1, 2.2)
  const woodMatH = new THREE.MeshStandardMaterial({
    map: woodTexH,
    color: 0xffe4cf,
    roughness: 0.22,
    metalness: 0.06,
  })
  const woodMatV = new THREE.MeshStandardMaterial({
    map: woodTexV,
    color: 0xffe4cf,
    roughness: 0.22,
    metalness: 0.06,
  })
  const trimGoldMat = new THREE.MeshStandardMaterial({
    color: 0xc2984b,
    roughness: 0.34,
    metalness: 0.65,
  })

  const railW = 1.24
  const railH = 0.56
  const halfFelt = feltSize / 2
  const outerSpan = feltSize + railW * 2

  // 上/下红木横栏
  const topRail = new THREE.Mesh(new THREE.BoxGeometry(outerSpan, railH, railW), woodMatH)
  topRail.position.set(0, railH / 2 - 0.14, -(halfFelt + railW / 2))
  topRail.castShadow = true
  topRail.receiveShadow = true
  scene.add(topRail)

  const botRail = new THREE.Mesh(new THREE.BoxGeometry(outerSpan, railH, railW), woodMatH)
  botRail.position.set(0, railH / 2 - 0.14, halfFelt + railW / 2)
  botRail.castShadow = true
  botRail.receiveShadow = true
  scene.add(botRail)

  // 左/右红木纵栏
  const leftRail = new THREE.Mesh(new THREE.BoxGeometry(railW, railH, feltSize), woodMatV)
  leftRail.position.set(-(halfFelt + railW / 2), railH / 2 - 0.14, 0)
  leftRail.castShadow = true
  leftRail.receiveShadow = true
  scene.add(leftRail)

  const rightRail = new THREE.Mesh(new THREE.BoxGeometry(railW, railH, feltSize), woodMatV)
  rightRail.position.set(halfFelt + railW / 2, railH / 2 - 0.14, 0)
  rightRail.castShadow = true
  rightRail.receiveShadow = true
  scene.add(rightRail)

  // 内框精致细金边压条
  const innerLine = 0.07
  const innerH = 0.06
  const topTrim = new THREE.Mesh(new THREE.BoxGeometry(feltSize + innerLine, innerH, innerLine), trimGoldMat)
  topTrim.position.set(0, innerH / 2, -halfFelt)
  scene.add(topTrim)

  const botTrim = new THREE.Mesh(new THREE.BoxGeometry(feltSize + innerLine, innerH, innerLine), trimGoldMat)
  botTrim.position.set(0, innerH / 2, halfFelt)
  scene.add(botTrim)

  const leftTrim = new THREE.Mesh(new THREE.BoxGeometry(innerLine, innerH, feltSize), trimGoldMat)
  leftTrim.position.set(-halfFelt, innerH / 2, 0)
  scene.add(leftTrim)

  const rightTrim = new THREE.Mesh(new THREE.BoxGeometry(innerLine, innerH, feltSize), trimGoldMat)
  rightTrim.position.set(halfFelt, innerH / 2, 0)
  scene.add(rightTrim)

  // 5. 中央 3D 金属风向倒计时罗盘
  compassCanvas = document.createElement('canvas')
  compassCanvas.width = 512
  compassCanvas.height = 512
  compassTex = new THREE.CanvasTexture(compassCanvas)
  compassTex.colorSpace = THREE.SRGBColorSpace
  compassTex.anisotropy = maxAniso
  updateCompassTexture()

  const compassSideMat = new THREE.MeshStandardMaterial({
    color: 0x3b4e63,
    roughness: 0.35,
    metalness: 0.6,
  })
  const compassTopMat = new THREE.MeshStandardMaterial({
    map: compassTex,
    roughness: 0.28,
    metalness: 0.22,
  })
  const compassMesh = new THREE.Mesh(new THREE.BoxGeometry(2.58, 0.16, 2.58), [
    compassSideMat,
    compassSideMat,
    compassTopMat, // +Y 顶面
    compassSideMat,
    compassSideMat,
    compassSideMat,
  ])
  compassMesh.position.set(0, 0.08, 0)
  compassMesh.castShadow = true
  compassMesh.receiveShadow = true
  scene.add(compassMesh)

  // 6. 最新出牌高亮指示锥 + 光环
  const coneGeo = new THREE.ConeGeometry(0.18, 0.42, 4)
  const coneMat = new THREE.MeshStandardMaterial({
    color: 0xffcf33,
    emissive: 0xe68a00,
    emissiveIntensity: 0.65,
    roughness: 0.25,
    metalness: 0.4,
  })
  beaconMesh = new THREE.Mesh(coneGeo, coneMat)
  beaconMesh.rotation.x = Math.PI // 尖端朝下指向最新出牌
  beaconMesh.visible = false
  scene.add(beaconMesh)

  beaconRingMesh = new THREE.Mesh(
    new THREE.RingGeometry(0.35, 0.46, 28),
    new THREE.MeshBasicMaterial({
      color: 0xffd54a,
      side: THREE.DoubleSide,
      transparent: true,
      opacity: 0.92,
    }),
  )
  beaconRingMesh.rotation.x = -Math.PI / 2
  beaconRingMesh.visible = false
  scene.add(beaconRingMesh)

  // 7. 动态麻将牌容器组
  dynamicGroup = new THREE.Group()
  scene.add(dynamicGroup)
}

function startRenderLoop() {
  const clock = new THREE.Clock()
  const animate = () => {
    animId = window.requestAnimationFrame(animate)
    if (!renderer || !scene || !camera) return
    const t = clock.getElapsedTime()
    if (beaconMesh && beaconMesh.visible) {
      beaconMesh.position.y = beaconBaseY + Math.sin(t * 5.2) * 0.14
      beaconMesh.rotation.y = t * 2.2
    }
    if (beaconRingMesh && beaconRingMesh.visible) {
      const s = 1 + Math.sin(t * 5.2) * 0.1
      beaconRingMesh.scale.set(s, s, 1)
    }
    renderer.render(scene, camera)
  }
  animate()
}

onMounted(() => {
  const host = containerRef.value
  if (!host) return

  renderer = new THREE.WebGLRenderer({
    antialias: true,
    alpha: false,
    powerPreference: 'high-performance',
  })
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
  renderer.shadowMap.enabled = true
  renderer.shadowMap.type = THREE.PCFSoftShadowMap
  renderer.toneMapping = THREE.ACESFilmicToneMapping
  renderer.toneMappingExposure = 1.06

  host.appendChild(renderer.domElement)
  const maxAniso = Math.min(8, renderer.capabilities.getMaxAnisotropy())

  ensureSharedResources(maxAniso)
  camera = new THREE.PerspectiveCamera(36, 16 / 9, 0.5, 100)
  buildStaticScene(maxAniso)
  updateCameraForSize(host.clientWidth || window.innerWidth, host.clientHeight || window.innerHeight)
  rebuildDynamicTiles()
  startRenderLoop()

  resizeObserver = new ResizeObserver((entries) => {
    for (const entry of entries) {
      const { width, height } = entry.contentRect
      if (width > 0 && height > 0) {
        updateCameraForSize(width, height)
      }
    }
  })
  resizeObserver.observe(host)
})

watch(
  () => [props.seats, props.latestDiscardRel, props.latestDiscardIdx, props.revealAllHands, props.activeRel],
  () => {
    rebuildDynamicTiles()
  },
  { deep: true },
)

watch(
  () => [props.winds, props.activeRel, props.countdownText, props.countdownUrgent, props.wallRemain],
  () => {
    updateCompassTexture()
  },
  { deep: true },
)

watch(
  () => props.tableWatermark,
  () => {
    updateWatermarkTexture()
  },
)

onUnmounted(() => {
  if (animId) window.cancelAnimationFrame(animId)
  resizeObserver?.disconnect()
  compassTex?.dispose()
  watermarkTex?.dispose()
  for (const tex of loadedTextures) tex.dispose()
  loadedTextures.length = 0
  if (renderer) {
    renderer.dispose()
    renderer.domElement.remove()
    renderer = null
  }
  scene = null
  camera = null
  dynamicGroup = null
})
</script>

<style scoped>
.mj-3d-host {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  overflow: hidden;
  z-index: 0;
}
.mj-3d-host :deep(canvas) {
  display: block;
  width: 100% !important;
  height: 100% !important;
}
</style>
