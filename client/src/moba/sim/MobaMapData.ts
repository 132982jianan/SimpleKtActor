// 5v5 标准紧凑三路召唤师峡谷地图拓扑（160m x 160m，定点数 0..160000）
// 左下蓝方(Team 1) <-> 右上红方(Team 2) 对角对称，三路兵线 + 斜向下沉河道 + 四片对称野区 + 双龙坑 + 战略草丛 + 岩壁障碍

import { distFp, fpClamp, isqrt } from './FixedMath';

export const MAP_SIZE_FP = 160_000;
export const MAP_HALF_FP = 80_000;
export const FOUNTAIN_RADIUS_FP = 12_000;

export const BLUE_FOUNTAIN = { x: 11_000, z: 149_000 };
export const RED_FOUNTAIN = { x: 149_000, z: 11_000 };

export const BLUE_NEXUS_POS = { x: 20_000, z: 140_000 };
export const RED_NEXUS_POS = { x: 140_000, z: 20_000 };

export interface PointFp {
  x: number;
  z: number;
}

// 蓝方出发的 5 位英雄出生点（泉水前方弧形列阵）
export const BLUE_SPAWN_POINTS: PointFp[] = [
  { x: 12_500, z: 142_000 }, // Top
  { x: 15_500, z: 143_500 }, // Jungle
  { x: 16_500, z: 146_000 }, // Mid
  { x: 18_500, z: 147_500 }, // ADC
  { x: 14_500, z: 149_000 }, // Support
];

// 红方出发的 5 位英雄出生点
export const RED_SPAWN_POINTS: PointFp[] = [
  { x: 147_500, z: 18_000 }, // Top
  { x: 144_500, z: 16_500 }, // Jungle
  { x: 143_500, z: 14_000 }, // Mid
  { x: 141_500, z: 12_500 }, // ADC
  { x: 145_500, z: 11_000 }, // Support
];

// 三路兵线航点（蓝方水晶 -> 红方水晶完全对称；蓝方顺行、红方反序行走）
export const LANE_WAYPOINTS: Record<number, PointFp[]> = {
  // 1 = Top 上路
  1: [
    { x: 20_000, z: 140_000 },
    { x: 16_000, z: 126_000 },
    { x: 14_000, z: 80_000 },
    { x: 15_000, z: 26_000 },
    { x: 26_000, z: 15_000 },
    { x: 80_000, z: 14_000 },
    { x: 126_000, z: 16_000 },
    { x: 140_000, z: 20_000 },
  ],
  // 2 = Mid 中路
  2: [
    { x: 20_000, z: 140_000 },
    { x: 32_000, z: 128_000 },
    { x: 56_000, z: 104_000 },
    { x: 80_000, z: 80_000 },
    { x: 104_000, z: 56_000 },
    { x: 128_000, z: 32_000 },
    { x: 140_000, z: 20_000 },
  ],
  // 3 = Bot 下路
  3: [
    { x: 20_000, z: 140_000 },
    { x: 34_000, z: 144_000 },
    { x: 80_000, z: 146_000 },
    { x: 134_000, z: 145_000 },
    { x: 145_000, z: 134_000 },
    { x: 146_000, z: 80_000 },
    { x: 144_000, z: 34_000 },
    { x: 140_000, z: 20_000 },
  ],
};

export interface TurretSpec {
  id: string;
  team: number; // 1=蓝 2=红
  lane: number; // 1=Top 2=Mid 3=Bot 0=Base
  tier: number; // 1=外塔 2=高地塔 3=门牙塔 4=水晶枢纽
  x: number;
  z: number;
  maxHp: number;
  attack: number;
  armor: number;
  rangeFp: number;
  prereqIds: string[]; // 前置防御塔 ID（高地/门牙满足任一即可；tier=4 水晶枢纽需全部门牙塔摧毁才可攻击）
}

// 每方 8 座防御塔 + 1 座水晶枢纽（总计 18 座建筑）
export const TURRET_SPECS: TurretSpec[] = [
  // ---- 蓝方 8 塔 + 1 水晶 ----
  { id: 'B_TOP_1', team: 1, lane: 1, tier: 1, x: 14_500, z: 62_000, maxHp: 2600, attack: 145, armor: 40, rangeFp: 11_500, prereqIds: [] },
  { id: 'B_TOP_2', team: 1, lane: 1, tier: 2, x: 15_500, z: 108_000, maxHp: 3100, attack: 165, armor: 50, rangeFp: 11_500, prereqIds: ['B_TOP_1'] },
  { id: 'B_MID_1', team: 1, lane: 2, tier: 1, x: 61_000, z: 99_000, maxHp: 2600, attack: 145, armor: 40, rangeFp: 11_500, prereqIds: [] },
  { id: 'B_MID_2', team: 1, lane: 2, tier: 2, x: 42_000, z: 118_000, maxHp: 3100, attack: 165, armor: 50, rangeFp: 11_500, prereqIds: ['B_MID_1'] },
  { id: 'B_BOT_1', team: 1, lane: 3, tier: 1, x: 98_000, z: 145_500, maxHp: 2600, attack: 145, armor: 40, rangeFp: 11_500, prereqIds: [] },
  { id: 'B_BOT_2', team: 1, lane: 3, tier: 2, x: 52_000, z: 144_500, maxHp: 3100, attack: 165, armor: 50, rangeFp: 11_500, prereqIds: ['B_BOT_1'] },
  { id: 'B_NEX_1', team: 1, lane: 0, tier: 3, x: 22_000, z: 128_000, maxHp: 2900, attack: 175, armor: 50, rangeFp: 11_500, prereqIds: ['B_TOP_2', 'B_MID_2', 'B_BOT_2'] },
  { id: 'B_NEX_2', team: 1, lane: 0, tier: 3, x: 32_000, z: 138_000, maxHp: 2900, attack: 175, armor: 50, rangeFp: 11_500, prereqIds: ['B_TOP_2', 'B_MID_2', 'B_BOT_2'] },
  { id: 'B_NEXUS', team: 1, lane: 0, tier: 4, x: BLUE_NEXUS_POS.x, z: BLUE_NEXUS_POS.z, maxHp: 4600, attack: 0, armor: 20, rangeFp: 0, prereqIds: ['B_NEX_1', 'B_NEX_2'] },

  // ---- 红方 8 塔 + 1 水晶 ----
  { id: 'R_TOP_1', team: 2, lane: 1, tier: 1, x: 62_000, z: 14_500, maxHp: 2600, attack: 145, armor: 40, rangeFp: 11_500, prereqIds: [] },
  { id: 'R_TOP_2', team: 2, lane: 1, tier: 2, x: 108_000, z: 15_500, maxHp: 3100, attack: 165, armor: 50, rangeFp: 11_500, prereqIds: ['R_TOP_1'] },
  { id: 'R_MID_1', team: 2, lane: 2, tier: 1, x: 99_000, z: 61_000, maxHp: 2600, attack: 145, armor: 40, rangeFp: 11_500, prereqIds: [] },
  { id: 'R_MID_2', team: 2, lane: 2, tier: 2, x: 118_000, z: 42_000, maxHp: 3100, attack: 165, armor: 50, rangeFp: 11_500, prereqIds: ['R_MID_1'] },
  { id: 'R_BOT_1', team: 2, lane: 3, tier: 1, x: 145_500, z: 98_000, maxHp: 2600, attack: 145, armor: 40, rangeFp: 11_500, prereqIds: [] },
  { id: 'R_BOT_2', team: 2, lane: 3, tier: 2, x: 144_500, z: 52_000, maxHp: 3100, attack: 165, armor: 50, rangeFp: 11_500, prereqIds: ['R_BOT_1'] },
  { id: 'R_NEX_1', team: 2, lane: 0, tier: 3, x: 138_000, z: 32_000, maxHp: 2900, attack: 175, armor: 50, rangeFp: 11_500, prereqIds: ['R_TOP_2', 'R_MID_2', 'R_BOT_2'] },
  { id: 'R_NEX_2', team: 2, lane: 0, tier: 3, x: 128_000, z: 22_000, maxHp: 2900, attack: 175, armor: 50, rangeFp: 11_500, prereqIds: ['R_TOP_2', 'R_MID_2', 'R_BOT_2'] },
  { id: 'R_NEXUS', team: 2, lane: 0, tier: 4, x: RED_NEXUS_POS.x, z: RED_NEXUS_POS.z, maxHp: 4600, attack: 0, armor: 20, rangeFp: 0, prereqIds: ['R_NEX_1', 'R_NEX_2'] },
];

export interface JungleCampSpec {
  campId: number;
  kind: 'blue_buff' | 'red_buff' | 'wolves' | 'raptors' | 'dragon' | 'baron';
  name: string;
  teamSide: number; // 1=蓝野区 2=红野区 0=中立龙坑
  x: number;
  z: number;
  maxHp: number;
  attack: number;
  gold: number;
  exp: number;
  radiusFp: number;
  firstSpawnSec: number;
  respawnSec: number;
}

export const JUNGLE_CAMP_SPECS: JungleCampSpec[] = [
  // 蓝方野区
  { campId: 1, kind: 'blue_buff', name: '苍蓝魔像', teamSide: 1, x: 40_000, z: 76_000, maxHp: 1350, attack: 58, gold: 130, exp: 160, radiusFp: 2200, firstSpawnSec: 10, respawnSec: 95 },
  { campId: 2, kind: 'wolves', name: '暗影三狼', teamSide: 1, x: 42_000, z: 96_000, maxHp: 950, attack: 44, gold: 95, exp: 120, radiusFp: 1800, firstSpawnSec: 10, respawnSec: 75 },
  { campId: 3, kind: 'red_buff', name: '绯红树怪', teamSide: 1, x: 84_000, z: 120_000, maxHp: 1350, attack: 60, gold: 130, exp: 160, radiusFp: 2200, firstSpawnSec: 10, respawnSec: 95 },
  { campId: 4, kind: 'raptors', name: '锋喙鸟群', teamSide: 1, x: 64_000, z: 118_000, maxHp: 920, attack: 44, gold: 95, exp: 120, radiusFp: 1800, firstSpawnSec: 10, respawnSec: 75 },
  // 红方野区
  { campId: 5, kind: 'blue_buff', name: '苍蓝魔像', teamSide: 2, x: 120_000, z: 84_000, maxHp: 1350, attack: 58, gold: 130, exp: 160, radiusFp: 2200, firstSpawnSec: 10, respawnSec: 95 },
  { campId: 6, kind: 'wolves', name: '暗影三狼', teamSide: 2, x: 118_000, z: 64_000, maxHp: 950, attack: 44, gold: 95, exp: 120, radiusFp: 1800, firstSpawnSec: 10, respawnSec: 75 },
  { campId: 7, kind: 'red_buff', name: '绯红树怪', teamSide: 2, x: 76_000, z: 40_000, maxHp: 1350, attack: 60, gold: 130, exp: 160, radiusFp: 2200, firstSpawnSec: 10, respawnSec: 95 },
  { campId: 8, kind: 'raptors', name: '锋喙鸟群', teamSide: 2, x: 96_000, z: 42_000, maxHp: 920, attack: 44, gold: 95, exp: 120, radiusFp: 1800, firstSpawnSec: 10, respawnSec: 75 },
  // 下河道元素小龙 & 上河道纳什男爵
  { campId: 9, kind: 'dragon', name: '元素巨龙', teamSide: 0, x: 108_000, z: 112_000, maxHp: 3800, attack: 115, gold: 260, exp: 260, radiusFp: 3000, firstSpawnSec: 90, respawnSec: 150 },
  { campId: 10, kind: 'baron', name: '纳什男爵', teamSide: 0, x: 52_000, z: 48_000, maxHp: 6200, attack: 165, gold: 380, exp: 380, radiusFp: 3400, firstSpawnSec: 360, respawnSec: 210 },
];

export interface BushZone {
  bushId: number;
  x: number;
  z: number;
  radiusFp: number;
}

// 12 簇战略草丛（河道草丛、边路草丛、野区入口草丛）
export const BUSH_ZONES: BushZone[] = [
  { bushId: 1, x: 67_000, z: 69_000, radiusFp: 4200 },   // 中路上河道草
  { bushId: 2, x: 93_000, z: 91_000, radiusFp: 4200 },   // 中路下河道草
  { bushId: 3, x: 24_000, z: 36_000, radiusFp: 4500 },   // 上路河道三角草
  { bushId: 4, x: 136_000, z: 124_000, radiusFp: 4500 }, // 下路河道三角草
  { bushId: 5, x: 11_000, z: 42_000, radiusFp: 4000 },   // 上路边草 1
  { bushId: 6, x: 42_000, z: 11_000, radiusFp: 4000 },   // 上路边草 2
  { bushId: 7, x: 118_000, z: 149_000, radiusFp: 4000 }, // 下路边草 1
  { bushId: 8, x: 149_000, z: 118_000, radiusFp: 4000 }, // 下路边草 2
  { bushId: 9, x: 49_000, z: 74_000, radiusFp: 3800 },   // 蓝野蓝 Buff 草
  { bushId: 10, x: 111_000, z: 86_000, radiusFp: 3800 }, // 红野蓝 Buff 草
  { bushId: 11, x: 86_000, z: 111_000, radiusFp: 3800 }, // 蓝野红 Buff 草
  { bushId: 12, x: 74_000, z: 49_000, radiusFp: 3800 },  // 红野红 Buff 草
];

export interface RockObstacle {
  x: number;
  z: number;
  radiusFp: number;
}

// 对称野区石壁障碍物（阻挡常规行走，闪现/DashBlink 可穿墙）
export const ROCK_OBSTACLES: RockObstacle[] = [
  // 上龙坑背面半圆岩壁
  { x: 43_000, z: 43_000, radiusFp: 5200 },
  { x: 45_000, z: 54_000, radiusFp: 4200 },
  { x: 55_000, z: 40_000, radiusFp: 4200 },
  // 下龙坑背面半圆岩壁
  { x: 117_000, z: 117_000, radiusFp: 5200 },
  { x: 115_000, z: 106_000, radiusFp: 4200 },
  { x: 105_000, z: 120_000, radiusFp: 4200 },
  // 蓝方野区隔墙
  { x: 31_000, z: 70_000, radiusFp: 5000 },
  { x: 54_000, z: 88_000, radiusFp: 4600 },
  { x: 74_000, z: 130_000, radiusFp: 5000 },
  { x: 96_000, z: 132_000, radiusFp: 4400 },
  // 红方野区对称隔墙
  { x: 129_000, z: 90_000, radiusFp: 5000 },
  { x: 106_000, z: 72_000, radiusFp: 4600 },
  { x: 86_000, z: 30_000, radiusFp: 5000 },
  { x: 64_000, z: 28_000, radiusFp: 4400 },
];

export function findBushIdAt(x: number, z: number): number {
  for (let i = 0; i < BUSH_ZONES.length; i++) {
    const b = BUSH_ZONES[i];
    const dx = x - b.x;
    const dz = z - b.z;
    if (dx * dx + dz * dz <= b.radiusFp * b.radiusFp) {
      return b.bushId;
    }
  }
  return 0;
}

// 确定性碰撞边界与石壁滑移推挤
export function resolveMapCollision(x: number, z: number, unitRadiusFp: number): PointFp {
  let rx = fpClamp(x, 4500, MAP_SIZE_FP - 4500);
  let rz = fpClamp(z, 4500, MAP_SIZE_FP - 4500);
  for (let i = 0; i < ROCK_OBSTACLES.length; i++) {
    const obs = ROCK_OBSTACLES[i];
    const minDist = obs.radiusFp + unitRadiusFp;
    const dx = rx - obs.x;
    const dz = rz - obs.z;
    const distSq = dx * dx + dz * dz;
    if (distSq < minDist * minDist) {
      const dist = isqrt(distSq);
      if (dist <= 1) {
        rx = obs.x + minDist;
      } else {
        rx = obs.x + Math.trunc((dx * minDist) / dist);
        rz = obs.z + Math.trunc((dz * minDist) / dist);
      }
    }
  }
  rx = fpClamp(rx, 4500, MAP_SIZE_FP - 4500);
  rz = fpClamp(rz, 4500, MAP_SIZE_FP - 4500);
  return { x: rx, z: rz };
}

export function isInFountain(team: number, x: number, z: number): boolean {
  const f = team === 1 ? BLUE_FOUNTAIN : RED_FOUNTAIN;
  return distFp(x, z, f.x, f.z) <= FOUNTAIN_RADIUS_FP;
}

// 商店可购买范围（覆盖整个己方高地水泉与基地广场，28m 半径，方便出泉水前/门牙塔内随时买装）
export function isInShopRange(team: number, x: number, z: number): boolean {
  const f = team === 1 ? BLUE_FOUNTAIN : RED_FOUNTAIN;
  return distFp(x, z, f.x, f.z) <= 28_000;
}

// 地形高度函数（返回世界米，供 Three.js 200x200 写实高度图地形与单位贴地共用）
export function sampleTerrainHeightMeters(worldX: number, worldZ: number): number {
  const x = Math.max(0, Math.min(160, worldX));
  const z = Math.max(0, Math.min(160, worldZ));

  // 1. 蓝方左下高地平台 (+2.2m) 与红方右上高地平台 (+2.2m)
  const distBlue = Math.hypot(x - 14, z - 146);
  const distRed = Math.hypot(x - 146, z - 14);
  let baseH = 0;
  if (distBlue < 38) {
    baseH = Math.max(baseH, smoothstep(38, 28, distBlue) * 2.2);
  }
  if (distRed < 38) {
    baseH = Math.max(baseH, smoothstep(38, 28, distRed) * 2.2);
  }

  // 2. 斜向下沉河道 (x ≈ z 直线，宽 ~14m，下沉 -1.45m)
  const riverDist = Math.abs(x - z) * 0.70710678;
  const alongRiver = (x + z) * 0.5;
  let riverDip = 0;
  if (alongRiver > 16 && alongRiver < 144 && riverDist < 11) {
    riverDip = smoothstep(11, 5.5, riverDist) * -1.45;
  }

  // 3. 双龙坑下凹岩盆 (-1.6m)
  const dragonDist = Math.hypot(x - 108, z - 112);
  const baronDist = Math.hypot(x - 52, z - 48);
  let pitDip = 0;
  if (dragonDist < 12) {
    pitDip = Math.min(pitDip, smoothstep(12, 6, dragonDist) * -1.55);
  }
  if (baronDist < 12.5) {
    pitDip = Math.min(pitDip, smoothstep(12.5, 6.5, baronDist) * -1.6);
  }

  // 4. 野区岩壁凸起 (+3.2m ~ +4.8m)
  let wallH = 0;
  for (let i = 0; i < ROCK_OBSTACLES.length; i++) {
    const obs = ROCK_OBSTACLES[i];
    const ox = obs.x / 1000;
    const oz = obs.z / 1000;
    const orad = obs.radiusFp / 1000;
    const d = Math.hypot(x - ox, z - oz);
    if (d < orad + 2.2) {
      const h = smoothstep(orad + 2.2, orad * 0.45, d) * 3.8;
      if (h > wallH) {
        wallH = h;
      }
    }
  }

  // 5. 地图四边陡峭群山边界
  const edgeDist = Math.min(x, 160 - x, z, 160 - z);
  const borderH = edgeDist < 6.5 ? smoothstep(6.5, 0.5, edgeDist) * 5.2 : 0;

  return baseH + riverDip + pitDip + wallH + borderH;
}

function smoothstep(edge0: number, edge1: number, x: number): number {
  const t = Math.max(0, Math.min(1, (x - edge0) / (edge1 - edge0)));
  return t * t * (3 - 2 * t);
}
