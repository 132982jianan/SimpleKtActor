import itemListJson from './json/tbitemconfig.json'

export interface ItemConfigMeta {
  itemId: number
  name: string
  desc: string
  iconKey: string
  itemType: number // 0=currency 1=bean_chest 2=fish_bullet_pack 3=ball_mass_boost 4=composite_chest 5=collectible
  quality: number // 1=white 2=green 3=blue 4=purple 5=gold
  usable: boolean
  maxStack: number
  effectParam1: number
  effectParam2: number
  bonusItemId: number
  bonusItemCount: number
  sortOrder: number
}

export const ITEM_ID_BEANS = 1
export const ITEM_ID_FISH_BULLETS = 2
export const ITEM_ID_BALL_BOOST = 30001

export const allItemConfigs: ItemConfigMeta[] = (itemListJson as ItemConfigMeta[]).slice().sort((a, b) => a.sortOrder - b.sortOrder)

export const itemConfigById: Record<number, ItemConfigMeta> = Object.fromEntries(
  allItemConfigs.map((item) => [item.itemId, item]),
)

export function getItemMeta(itemId: number): ItemConfigMeta {
  return (
    itemConfigById[itemId] ?? {
      itemId,
      name: `道具 #${itemId}`,
      desc: '通用道具',
      iconKey: 'default',
      itemType: 5,
      quality: 1,
      usable: false,
      maxStack: 999999999,
      effectParam1: 0,
      effectParam2: 0,
      bonusItemId: 0,
      bonusItemCount: 0,
      sortOrder: 999,
    }
  )
}

export function qualityLabel(quality: number): string {
  switch (quality) {
    case 5:
      return '传说'
    case 4:
      return '史诗'
    case 3:
      return '精良'
    case 2:
      return '优秀'
    default:
      return '普通'
  }
}

export function qualityColor(quality: number): string {
  switch (quality) {
    case 5:
      return '#f59e0b'
    case 4:
      return '#a855f7'
    case 3:
      return '#38bdf8'
    case 2:
      return '#22c55e'
    default:
      return '#cbd5e1'
  }
}

export function itemEmoji(iconKey: string): string {
  switch (iconKey) {
    case 'beans':
      return '🪙'
    case 'fish_bullet':
      return '🎯'
    case 'bean_pouch':
      return '👝'
    case 'wood_chest':
      return '📦'
    case 'silver_chest':
      return '🧰'
    case 'gold_chest':
      return '👑'
    case 'fish_ammo_sm':
      return '🔋'
    case 'fish_ammo_lg':
      return '⚡'
    case 'ball_boost':
      return '🚀'
    case 'moon_badge':
      return '🌙'
    default:
      return '🎁'
  }
}
