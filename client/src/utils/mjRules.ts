import { proto } from '../proto/game_proto'
import type { ProtoView } from '../net/protoView'

export interface MjTileFace {
  tile: number
  suit: 'wan' | 'tong' | 'tiao' | 'feng' | 'jian'
  topLabel: string
  bottomLabel: string
  fullName: string
  accent: 'red' | 'blue' | 'green' | 'ink'
}

const CN_NUMS = ['一', '二', '三', '四', '五', '六', '七', '八', '九']
const WIND_NAMES = ['东', '南', '西', '北']
const DRAGON_NAMES = ['中', '发', '白']

export function getTileFace(tile: number): MjTileFace {
  if (tile >= 0 && tile <= 8) {
    const num = CN_NUMS[tile]
    return {
      tile,
      suit: 'wan',
      topLabel: num,
      bottomLabel: '万',
      fullName: `${num}万`,
      accent: 'red',
    }
  }
  if (tile >= 9 && tile <= 17) {
    const num = CN_NUMS[tile - 9]
    return {
      tile,
      suit: 'tong',
      topLabel: String(tile - 8),
      bottomLabel: '筒',
      fullName: `${num}筒`,
      accent: 'blue',
    }
  }
  if (tile >= 18 && tile <= 26) {
    const num = CN_NUMS[tile - 18]
    return {
      tile,
      suit: 'tiao',
      topLabel: String(tile - 17),
      bottomLabel: '条',
      fullName: `${num}条`,
      accent: 'green',
    }
  }
  if (tile >= 27 && tile <= 30) {
    const wind = WIND_NAMES[tile - 27]
    return {
      tile,
      suit: 'feng',
      topLabel: wind,
      bottomLabel: '风',
      fullName: `${wind}风`,
      accent: 'ink',
    }
  }
  if (tile >= 31 && tile <= 33) {
    const idx = tile - 31
    const name = DRAGON_NAMES[idx]
    return {
      tile,
      suit: 'jian',
      topLabel: name,
      bottomLabel: '',
      fullName: idx === 0 ? '红中' : idx === 1 ? '发财' : '白板',
      accent: idx === 0 ? 'red' : idx === 1 ? 'green' : 'blue',
    }
  }
  return {
    tile: -1,
    suit: 'jian',
    topLabel: '?',
    bottomLabel: '',
    fullName: '暗牌',
    accent: 'ink',
  }
}

export function tileShortName(tile: number): string {
  return getTileFace(tile).fullName
}

export function fanTypeLabel(fanType?: number | null): string {
  const F = proto.MjFanType
  switch (fanType) {
    case F.MjFanPingHu: return '平胡'
    case F.MjFanZiMo: return '自摸'
    case F.MjFanMenQing: return '门前清'
    case F.MjFanDuanYaoJiu: return '断幺九'
    case F.MjFanJianKe: return '箭刻'
    case F.MjFanMingGang: return '明杠'
    case F.MjFanAnGang: return '暗杠'
    case F.MjFanGangShangKaiHua: return '杠上开花'
    case F.MjFanQiangGangHu: return '抢杠胡'
    case F.MjFanHaiDiLaoYue: return '海底捞月'
    case F.MjFanPengPengHu: return '碰碰胡'
    case F.MjFanHunYiSe: return '混一色'
    case F.MjFanYiTiaoLong: return '一条龙'
    case F.MjFanQiDui: return '七对'
    case F.MjFanHaoHuaQiDui: return '豪华七对'
    case F.MjFanQingYiSe: return '清一色'
    case F.MjFanXiaoSanYuan: return '小三元'
    case F.MjFanDaSanYuan: return '大三元'
    case F.MjFanShiSanYao: return '十三幺'
    case F.MjFanTianHu: return '天胡'
    case F.MjFanDiHu: return '地胡'
    default: return '番型'
  }
}

export function endTypeLabel(endType?: number | null): string {
  const E = proto.MjEndType
  switch (endType) {
    case E.MjEndZiMo: return '自摸胡牌'
    case E.MjEndDianPaoSingle: return '点炮胡牌'
    case E.MjEndDianPaoMulti: return '一炮多响'
    case E.MjEndQiangGangHu: return '抢杠胡'
    case E.MjEndDraw: return '荒庄流局'
    default: return '牌局结束'
  }
}

export function meldTypeLabel(meldType?: number | null): string {
  const M = proto.MjMeldType
  switch (meldType) {
    case M.MjMeldChi: return '吃'
    case M.MjMeldPeng: return '碰'
    case M.MjMeldZhiGang: return '直杠'
    case M.MjMeldBuGang: return '补杠'
    case M.MjMeldAnGang: return '暗杠'
    default: return ''
  }
}

export function sortTilesAsc(tiles: number[]): number[] {
  return [...tiles].sort((a, b) => a - b)
}

const ORPHAN_TILES = [0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33]

function buildCounts(tiles: number[]): number[] {
  const counts = new Array<number>(34).fill(0)
  for (const t of tiles) {
    if (t >= 0 && t < 34) counts[t] += 1
  }
  return counts
}

function isThirteenOrphans(counts: number[]): boolean {
  let total = 0
  for (let i = 0; i < 34; i++) total += counts[i]
  if (total !== 14) return false
  let orphanSum = 0
  for (const t of ORPHAN_TILES) {
    if (counts[t] < 1) return false
    orphanSum += counts[t]
  }
  return orphanSum === 14
}

function countSevenPairsFours(counts: number[]): number {
  let total = 0
  let fours = 0
  for (let i = 0; i < 34; i++) {
    const c = counts[i]
    if (c === 1 || c === 3) return -1
    if (c === 4) fours += 1
    total += c
  }
  return total === 14 ? fours : -1
}

function canDecomposeSuit(counts: number[], start: number, end: number): boolean {
  let first = -1
  for (let i = start; i <= end; i++) {
    if (counts[i] > 0) {
      first = i
      break
    }
  }
  if (first < 0) return true
  if (counts[first] >= 3) {
    counts[first] -= 3
    const ok = canDecomposeSuit(counts, first, end)
    counts[first] += 3
    if (ok) return true
  }
  if (first + 2 <= end && counts[first + 1] > 0 && counts[first + 2] > 0) {
    counts[first] -= 1
    counts[first + 1] -= 1
    counts[first + 2] -= 1
    const ok = canDecomposeSuit(counts, first, end)
    counts[first] += 1
    counts[first + 1] += 1
    counts[first + 2] += 1
    if (ok) return true
  }
  return false
}

function canDecomposeAllSuits(counts: number[]): boolean {
  for (let h = 27; h <= 33; h++) {
    if (counts[h] !== 0 && counts[h] !== 3) return false
  }
  for (let s = 0; s < 3; s++) {
    const base = s * 9
    let sum = 0
    for (let o = 0; o < 9; o++) sum += counts[base + o]
    if (sum % 3 !== 0) return false
    if (sum > 0 && !canDecomposeSuit(counts, base, base + 8)) return false
  }
  return true
}

export function canHuLocal(handCardsWithWin: number[], meldCount: number): boolean {
  const expected = (4 - meldCount) * 3 + 2
  if (meldCount > 4 || handCardsWithWin.length !== expected) return false
  const counts = buildCounts(handCardsWithWin)
  if (meldCount === 0) {
    if (isThirteenOrphans(counts)) return true
    if (countSevenPairsFours(counts) >= 0) return true
  }
  for (let pair = 0; pair < 34; pair++) {
    if (counts[pair] < 2) continue
    counts[pair] -= 2
    const ok = canDecomposeAllSuits(counts)
    counts[pair] += 2
    if (ok) return true
  }
  return false
}

function isTerminalOrHonor(tile: number): boolean {
  if (tile >= 27) return true
  const mod = tile % 9
  return mod === 0 || mod === 8
}

function estimateBaseFan(handWithWin: number[], melds: ProtoView<proto.IMjMeld>[]): number {
  const counts = buildCounts(handWithWin)
  const allTiles: number[] = [...handWithWin]
  for (const m of melds) {
    if (m.tiles?.length) allTiles.push(...m.tiles)
  }
  const suits = new Set<number>()
  let hasHonor = false
  let duanYao = true
  for (const t of allTiles) {
    if (t < 27) suits.add(Math.floor(t / 9))
    else hasHonor = true
    if (isTerminalOrHonor(t)) duanYao = false
  }
  const qingYiSe = suits.size === 1 && !hasHonor
  const hunYiSe = suits.size === 1 && hasHonor
  const menQing = melds.every((m) => m.meldType === proto.MjMeldType.MjMeldAnGang)
  const mingGang = melds.filter((m) =>
    m.meldType === proto.MjMeldType.MjMeldZhiGang || m.meldType === proto.MjMeldType.MjMeldBuGang,
  ).length
  const anGang = melds.filter((m) => m.meldType === proto.MjMeldType.MjMeldAnGang).length

  let fan = 0
  if (melds.length === 0 && isThirteenOrphans(counts)) {
    return 4
  }
  if (melds.length === 0) {
    const fours = countSevenPairsFours(counts)
    if (fours >= 0) {
      fan = fours === 0 ? 2 : 3 + (fours - 1)
      if (qingYiSe) fan += 3
      else if (hunYiSe) fan += 2
      if (duanYao) fan += 1
      return fan
    }
  }
  if (qingYiSe) fan += 3
  else if (hunYiSe) fan += 2
  if (duanYao) fan += 1
  if (menQing) fan += 1
  fan += mingGang + anGang * 2
  return fan
}

export interface MjTingCandidate {
  tile: number
  remainCount: number
  estFan: number
}

/**
 * 合法无作弊听牌推导：仅统计己方暗手牌 + 四家公开牌河 + 四家公开副露计算余张，绝不读取他人暗手或牌墙。
 */
export function computeTingAfterDiscard(
  myHand: number[],
  discardTile: number,
  myMelds: ProtoView<proto.IMjMeld>[],
  allSeats: ProtoView<proto.IMjSeatInfo>[],
): MjTingCandidate[] {
  const remainHand = [...myHand]
  const removeIdx = remainHand.indexOf(discardTile)
  if (removeIdx < 0) return []
  remainHand.splice(removeIdx, 1)

  const expectedWithoutWin = (4 - myMelds.length) * 3 + 1
  if (remainHand.length !== expectedWithoutWin) return []

  const visibleCounts = new Array<number>(34).fill(0)
  for (const t of myHand) {
    if (t >= 0 && t < 34) visibleCounts[t] += 1
  }
  for (const seat of allSeats) {
    for (const d of seat.discards || []) {
      if (d >= 0 && d < 34) visibleCounts[d] += 1
    }
    for (const m of seat.melds || []) {
      for (const mt of m.tiles || []) {
        if (mt >= 0 && mt < 34) visibleCounts[mt] += 1
      }
    }
  }

  const results: MjTingCandidate[] = []
  const probe = [...remainHand, 0]
  for (let cand = 0; cand < 34; cand++) {
    probe[expectedWithoutWin] = cand
    if (canHuLocal(probe, myMelds.length)) {
      const remainCount = Math.max(0, 4 - visibleCounts[cand])
      results.push({
        tile: cand,
        remainCount,
        estFan: estimateBaseFan(probe, myMelds),
      })
    }
  }
  return results
}
