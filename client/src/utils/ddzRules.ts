import { proto } from '../proto/game_proto'

export const SMALL_JOKER = 52
export const BIG_JOKER = 53
export const RANK_2 = 12
export const RANK_SMALL_JOKER = 13
export const RANK_BIG_JOKER = 14
export const MAX_CHAIN_RANK = 11

const RANK_LABELS = ['3', '4', '5', '6', '7', '8', '9', '10', 'J', 'Q', 'K', 'A', '2', '小王', '大王']
const SUIT_SYMBOLS = ['♦', '♣', '♥', '♠']

export interface DdzPatternResult {
  patternType: number
  mainRank: number
  chainLength: number
  cards: number[]
}

export function cardRank(cardId: number): number {
  if (cardId === SMALL_JOKER) return RANK_SMALL_JOKER
  if (cardId === BIG_JOKER) return RANK_BIG_JOKER
  return Math.floor(cardId / 4)
}

export function cardSuit(cardId: number): number {
  if (cardId >= SMALL_JOKER) return -1
  return cardId % 4
}

export function cardRankLabel(cardId: number): string {
  return RANK_LABELS[cardRank(cardId)] || '?'
}

export function cardSuitSymbol(cardId: number): string {
  const suit = cardSuit(cardId)
  return suit >= 0 ? SUIT_SYMBOLS[suit] : ''
}

export function isRedCard(cardId: number): boolean {
  if (cardId === BIG_JOKER) return true
  if (cardId === SMALL_JOKER) return false
  const suit = cardSuit(cardId)
  return suit === 0 || suit === 2
}

export function sortCardsDesc(cards: number[]): number[] {
  return [...cards].sort((a, b) => b - a)
}

export function patternLabel(patternType?: number | null): string {
  const P = proto.DdzPatternType
  switch (patternType) {
    case P.DdzPatternSingle: return '单张'
    case P.DdzPatternPair: return '对子'
    case P.DdzPatternTriple: return '三不带'
    case P.DdzPatternTripleWithOne: return '三带一'
    case P.DdzPatternTripleWithPair: return '三带二'
    case P.DdzPatternStraight: return '顺子'
    case P.DdzPatternDoubleStraight: return '连对'
    case P.DdzPatternAirplane: return '飞机'
    case P.DdzPatternAirplaneWithSingle: return '飞机带单'
    case P.DdzPatternAirplaneWithPair: return '飞机带对'
    case P.DdzPatternFourWithTwoSingle: return '四带二'
    case P.DdzPatternFourWithTwoPair: return '四带两对'
    case P.DdzPatternBomb: return '炸弹'
    case P.DdzPatternRocket: return '王炸'
    default: return ''
  }
}

function isValidCards(cards: number[]): boolean {
  if (!cards.length) return false
  const seen = new Set<number>()
  for (const c of cards) {
    if (c < 0 || c >= 54 || seen.has(c)) return false
    seen.add(c)
  }
  return true
}

function isConsecutive(asc: number[]): boolean {
  for (let i = 1; i < asc.length; i++) {
    if (asc[i] !== asc[i - 1] + 1) return false
  }
  return true
}

function orderByCore(sortedDesc: number[], coreRanks: Set<number>): number[] {
  const core: number[] = []
  const wings: number[] = []
  for (const c of sortedDesc) {
    if (coreRanks.has(cardRank(c))) core.push(c)
    else wings.push(c)
  }
  return [...core, ...wings]
}

function findHighestValidChainStart(
  rankCounts: Map<number, number>,
  chainLen: number,
  requirePairsLeft: boolean,
): number | null {
  let best: number | null = null
  for (let start = 0; start <= MAX_CHAIN_RANK - chainLen + 1; start++) {
    let ok = true
    for (let r = start; r < start + chainLen; r++) {
      if ((rankCounts.get(r) || 0) < 3) {
        ok = false
        break
      }
    }
    if (!ok) continue
    if (requirePairsLeft) {
      let evenOk = true
      for (const [r, cnt] of rankCounts.entries()) {
        const left = r >= start && r < start + chainLen ? cnt - 3 : cnt
        if (left % 2 !== 0) {
          evenOk = false
          break
        }
      }
      if (!evenOk) continue
    }
    best = start
  }
  return best
}

function findFourWithTwoPairRank(rankCounts: Map<number, number>): number | null {
  let best: number | null = null
  for (const [r, cnt] of rankCounts.entries()) {
    if (cnt !== 4) continue
    let ok = true
    for (const [or, oc] of rankCounts.entries()) {
      if (or !== r && oc % 2 !== 0) {
        ok = false
        break
      }
    }
    if (ok && (best === null || r > best)) best = r
  }
  return best
}

export function identifyAllPatterns(rawCards: number[]): DdzPatternResult[] {
  if (!isValidCards(rawCards)) return []
  const P = proto.DdzPatternType
  const sorted = sortCardsDesc(rawCards)
  const size = sorted.length
  const rankCounts = new Map<number, number>()
  for (const c of sorted) {
    const r = cardRank(c)
    rankCounts.set(r, (rankCounts.get(r) || 0) + 1)
  }
  const ascRanks = [...rankCounts.keys()].sort((a, b) => a - b)
  const results: DdzPatternResult[] = []

  if (size === 2 && rankCounts.has(RANK_SMALL_JOKER) && rankCounts.has(RANK_BIG_JOKER)) {
    return [{ patternType: P.DdzPatternRocket, mainRank: RANK_BIG_JOKER, chainLength: 1, cards: sorted }]
  }
  if (size === 1) {
    return [{ patternType: P.DdzPatternSingle, mainRank: ascRanks[0], chainLength: 1, cards: sorted }]
  }
  if (size === 2 && rankCounts.size === 1) {
    return [{ patternType: P.DdzPatternPair, mainRank: ascRanks[0], chainLength: 1, cards: sorted }]
  }
  if (size === 3 && rankCounts.size === 1) {
    return [{ patternType: P.DdzPatternTriple, mainRank: ascRanks[0], chainLength: 1, cards: sorted }]
  }
  if (size === 4 && rankCounts.size === 1) {
    return [{ patternType: P.DdzPatternBomb, mainRank: ascRanks[0], chainLength: 1, cards: sorted }]
  }
  if (size === 4 && rankCounts.size === 2) {
    const tr = ascRanks.find((r) => rankCounts.get(r) === 3)
    if (tr !== undefined) {
      results.push({ patternType: P.DdzPatternTripleWithOne, mainRank: tr, chainLength: 1, cards: orderByCore(sorted, new Set([tr])) })
    }
  }
  if (size === 5 && rankCounts.size === 2) {
    const tr = ascRanks.find((r) => rankCounts.get(r) === 3)
    const pr = ascRanks.find((r) => rankCounts.get(r) === 2)
    if (tr !== undefined && pr !== undefined) {
      results.push({ patternType: P.DdzPatternTripleWithPair, mainRank: tr, chainLength: 1, cards: orderByCore(sorted, new Set([tr])) })
    }
  }
  if (size >= 5 && rankCounts.size === size && ascRanks[ascRanks.length - 1] <= MAX_CHAIN_RANK && isConsecutive(ascRanks)) {
    results.push({ patternType: P.DdzPatternStraight, mainRank: ascRanks[0], chainLength: size, cards: sorted })
  }
  if (size >= 6 && size % 2 === 0) {
    const k = size / 2
    if (rankCounts.size === k && ascRanks[ascRanks.length - 1] <= MAX_CHAIN_RANK && [...rankCounts.values()].every((v) => v === 2) && isConsecutive(ascRanks)) {
      results.push({ patternType: P.DdzPatternDoubleStraight, mainRank: ascRanks[0], chainLength: k, cards: sorted })
    }
  }
  if (size >= 6 && size % 3 === 0) {
    const k = size / 3
    if (rankCounts.size === k && ascRanks[ascRanks.length - 1] <= MAX_CHAIN_RANK && [...rankCounts.values()].every((v) => v === 3) && isConsecutive(ascRanks)) {
      results.push({ patternType: P.DdzPatternAirplane, mainRank: ascRanks[0], chainLength: k, cards: sorted })
    }
  }
  if (size >= 10 && size % 5 === 0) {
    const k = size / 5
    const start = findHighestValidChainStart(rankCounts, k, true)
    if (start !== null) {
      const core = new Set<number>()
      for (let r = start; r < start + k; r++) core.add(r)
      results.push({ patternType: P.DdzPatternAirplaneWithPair, mainRank: start, chainLength: k, cards: orderByCore(sorted, core) })
    }
  }
  if (size === 8) {
    const fr = findFourWithTwoPairRank(rankCounts)
    if (fr !== null) {
      results.push({ patternType: P.DdzPatternFourWithTwoPair, mainRank: fr, chainLength: 1, cards: orderByCore(sorted, new Set([fr])) })
    }
  }
  if (size >= 8 && size % 4 === 0) {
    const k = size / 4
    const start = findHighestValidChainStart(rankCounts, k, false)
    if (start !== null) {
      const core = new Set<number>()
      for (let r = start; r < start + k; r++) core.add(r)
      results.push({ patternType: P.DdzPatternAirplaneWithSingle, mainRank: start, chainLength: k, cards: orderByCore(sorted, core) })
    }
  }
  if (size === 6) {
    const fr = [...ascRanks].reverse().find((r) => rankCounts.get(r) === 4)
    if (fr !== undefined) {
      results.push({ patternType: P.DdzPatternFourWithTwoSingle, mainRank: fr, chainLength: 1, cards: orderByCore(sorted, new Set([fr])) })
    }
  }
  return results
}

export function canBeat(current: DdzPatternResult, last: DdzPatternResult): boolean {
  const P = proto.DdzPatternType
  if (current.patternType === P.DdzPatternNone) return false
  if (current.patternType === P.DdzPatternRocket) return true
  if (last.patternType === P.DdzPatternRocket) return false
  if (current.patternType === P.DdzPatternBomb) {
    return last.patternType !== P.DdzPatternBomb || current.mainRank > last.mainRank
  }
  if (last.patternType === P.DdzPatternBomb) return false
  return (
    current.patternType === last.patternType &&
    current.chainLength === last.chainLength &&
    current.cards.length === last.cards.length &&
    current.mainRank > last.mainRank
  )
}

export function identifyForContext(rawCards: number[], last: DdzPatternResult | null): DdzPatternResult | null {
  const candidates = identifyAllPatterns(rawCards)
  if (!candidates.length) return null
  if (!last) return candidates[0]
  for (const c of candidates) {
    if (canBeat(c, last)) return c
  }
  return candidates[0]
}

function buildRankMapAsc(hand: number[]): Map<number, number[]> {
  const tmp = new Map<number, number[]>()
  for (const c of hand) {
    const r = cardRank(c)
    const list = tmp.get(r) || []
    list.push(c)
    tmp.set(r, list)
  }
  const ordered = new Map<number, number[]>()
  for (const r of [...tmp.keys()].sort((a, b) => a - b)) {
    ordered.set(r, sortCardsDesc(tmp.get(r)!))
  }
  return ordered
}

function pickSmallestSingles(rankMap: Map<number, number[]>, exclude: Set<number>, need: number): number[] {
  const out: number[] = []
  for (const pref of [1, 2, 3, 4]) {
    for (const [r, cards] of rankMap.entries()) {
      if (exclude.has(r) || cards.length !== pref) continue
      for (let i = cards.length - 1; i >= 0; i--) {
        out.push(cards[i])
        if (out.length === need) return out
      }
    }
  }
  return out
}

function pickSmallestPairs(rankMap: Map<number, number[]>, exclude: Set<number>, needPairs: number): number[] {
  const out: number[] = []
  for (const pref of [2, 3, 4]) {
    for (const [r, cards] of rankMap.entries()) {
      if (exclude.has(r) || cards.length !== pref) continue
      const pairs = Math.floor(cards.length / 2)
      for (let i = 0; i < pairs; i++) {
        out.push(cards[i * 2], cards[i * 2 + 1])
        if (out.length === needPairs * 2) return out
      }
    }
  }
  return out
}

export function findBeatCandidates(hand: number[], last: DdzPatternResult | null): number[][] {
  if (!hand.length) return []
  const P = proto.DdzPatternType
  const rankMap = buildRankMapAsc(hand)
  if (!last) {
    const minCard = Math.min(...hand)
    return [[minCard]]
  }
  if (last.patternType === P.DdzPatternRocket) return []

  const out: number[][] = []
  const addChains = (minRank: number, len: number, unit: number) => {
    for (let start = minRank + 1; start <= MAX_CHAIN_RANK - len + 1; start++) {
      const sel: number[] = []
      let ok = true
      for (let r = start; r < start + len; r++) {
        const c = rankMap.get(r)
        if (!c || c.length < unit) {
          ok = false
          break
        }
        sel.push(...c.slice(0, unit))
      }
      if (ok) out.push(sortCardsDesc(sel))
    }
  }

  switch (last.patternType) {
    case P.DdzPatternSingle:
      for (const pref of [1, 2, 3]) {
        for (const [r, c] of rankMap.entries()) {
          if (r > last.mainRank && c.length === pref) out.push([c[c.length - 1]])
        }
      }
      break
    case P.DdzPatternPair:
      for (const pref of [2, 3]) {
        for (const [r, c] of rankMap.entries()) {
          if (r > last.mainRank && c.length === pref) out.push(c.slice(0, 2))
        }
      }
      break
    case P.DdzPatternTriple:
      for (const [r, c] of rankMap.entries()) {
        if (r > last.mainRank && c.length === 3) out.push(c.slice(0, 3))
      }
      break
    case P.DdzPatternTripleWithOne:
      for (const [r, c] of rankMap.entries()) {
        if (r <= last.mainRank || c.length < 3) continue
        const w = pickSmallestSingles(rankMap, new Set([r]), 1)
        if (w.length === 1) out.push([...c.slice(0, 3), ...w])
      }
      break
    case P.DdzPatternTripleWithPair:
      for (const [r, c] of rankMap.entries()) {
        if (r <= last.mainRank || c.length < 3) continue
        const w = pickSmallestPairs(rankMap, new Set([r]), 1)
        if (w.length === 2) out.push([...c.slice(0, 3), ...w])
      }
      break
    case P.DdzPatternStraight:
      addChains(last.mainRank, last.chainLength, 1)
      break
    case P.DdzPatternDoubleStraight:
      addChains(last.mainRank, last.chainLength, 2)
      break
    case P.DdzPatternAirplane:
      addChains(last.mainRank, last.chainLength, 3)
      break
    case P.DdzPatternAirplaneWithSingle:
      for (let start = last.mainRank + 1; start <= MAX_CHAIN_RANK - last.chainLength + 1; start++) {
        const core = new Set<number>()
        const coreCards: number[] = []
        let ok = true
        for (let r = start; r < start + last.chainLength; r++) {
          const c = rankMap.get(r)
          if (!c || c.length < 3) { ok = false; break }
          core.add(r)
          coreCards.push(...c.slice(0, 3))
        }
        if (!ok) continue
        const wings = pickSmallestSingles(rankMap, core, last.chainLength)
        if (wings.length === last.chainLength) out.push([...sortCardsDesc(coreCards), ...wings])
      }
      break
    case P.DdzPatternAirplaneWithPair:
      for (let start = last.mainRank + 1; start <= MAX_CHAIN_RANK - last.chainLength + 1; start++) {
        const core = new Set<number>()
        const coreCards: number[] = []
        let ok = true
        for (let r = start; r < start + last.chainLength; r++) {
          const c = rankMap.get(r)
          if (!c || c.length < 3) { ok = false; break }
          core.add(r)
          coreCards.push(...c.slice(0, 3))
        }
        if (!ok) continue
        const wings = pickSmallestPairs(rankMap, core, last.chainLength)
        if (wings.length === last.chainLength * 2) out.push([...sortCardsDesc(coreCards), ...wings])
      }
      break
    case P.DdzPatternFourWithTwoSingle:
      for (const [r, c] of rankMap.entries()) {
        if (r <= last.mainRank || c.length < 4) continue
        const wings = pickSmallestSingles(rankMap, new Set([r]), 2)
        if (wings.length === 2) out.push([...c.slice(0, 4), ...wings])
      }
      break
    case P.DdzPatternFourWithTwoPair:
      for (const [r, c] of rankMap.entries()) {
        if (r <= last.mainRank || c.length < 4) continue
        const wings = pickSmallestPairs(rankMap, new Set([r]), 2)
        if (wings.length === 4) out.push([...c.slice(0, 4), ...wings])
      }
      break
    case P.DdzPatternBomb:
      for (const [r, c] of rankMap.entries()) {
        if (r > last.mainRank && c.length === 4) out.push(c.slice(0, 4))
      }
      break
  }

  if (last.patternType !== P.DdzPatternBomb) {
    for (const [, c] of rankMap.entries()) {
      if (c.length === 4) out.push(c.slice(0, 4))
    }
  }
  if (rankMap.has(RANK_SMALL_JOKER) && rankMap.has(RANK_BIG_JOKER)) {
    out.push([BIG_JOKER, SMALL_JOKER])
  }
  return out
}
