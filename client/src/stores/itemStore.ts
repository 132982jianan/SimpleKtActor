import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView } from '../net/protoView'
import { errorCodeText } from '../net/errorText'
import { allItemConfigs, getItemMeta, ITEM_ID_BEANS, ITEM_ID_FISH_BULLETS, type ItemConfigMeta } from '../config/itemCatalog'
import { useGameStore } from './gameStore'

export interface BagSlotView {
  itemId: number
  count: number
  meta: ItemConfigMeta
}

export interface LastUseBanner {
  itemName: string
  gainedBeans: number
  gainedFishBullets: number
  activeBallBoostMass: number
  gainedItems: Array<{ itemId: number; name: string; count: number }>
}

export const useItemStore = defineStore('item', () => {
  const gameStore = useGameStore()

  const itemCountMap = ref<Record<number, number>>({})
  const pendingBallBoostMass = ref(0)
  const loading = ref(false)
  const using = ref(false)
  const lastUseBanner = ref<LastUseBanner | null>(null)

  const slots = computed<BagSlotView[]>(() => {
    const list: BagSlotView[] = []
    for (const [idStr, count] of Object.entries(itemCountMap.value)) {
      const itemId = Number(idStr)
      if (count > 0) {
        list.push({
          itemId,
          count,
          meta: getItemMeta(itemId),
        })
      }
    }
    list.sort((a, b) => a.meta.sortOrder - b.meta.sortOrder || a.itemId - b.itemId)
    return list
  })

  const usableItemCount = computed(() =>
    slots.value.filter((slot) => slot.meta.usable).reduce((sum, slot) => sum + slot.count, 0),
  )

  function getCount(itemId: number): number {
    return itemCountMap.value[itemId] ?? 0
  }

  function syncCurrenciesFromPlayerBrief() {
    const p = gameStore.player
    if (!p) return
    const next = { ...itemCountMap.value }
    const beans = Number(p.beans ?? 0)
    const bullets = Number(p.fishBullets ?? 0)
    if (beans > 0) {
      next[ITEM_ID_BEANS] = beans
    } else {
      delete next[ITEM_ID_BEANS]
    }
    if (bullets > 0) {
      next[ITEM_ID_FISH_BULLETS] = bullets
    } else {
      delete next[ITEM_ID_FISH_BULLETS]
    }
    itemCountMap.value = next
    if (typeof p.pendingBallBoostMass === 'number') {
      pendingBallBoostMass.value = p.pendingBallBoostMass
    }
  }

  watch(
    () => [gameStore.player?.beans, gameStore.player?.fishBullets, gameStore.player?.pendingBallBoostMass],
    () => {
      syncCurrenciesFromPlayerBrief()
    },
    { immediate: true },
  )

  function applyFullList(entries: Array<{ itemId?: number | null; count?: string | number | null }> | undefined, boostMass: number) {
    const next: Record<number, number> = {}
    if (entries) {
      for (const entry of entries) {
        const id = Number(entry.itemId ?? 0)
        const cnt = Number(entry.count ?? 0)
        if (id > 0 && cnt > 0) {
          next[id] = cnt
        }
      }
    }
    itemCountMap.value = next
    pendingBallBoostMass.value = boostMass
  }

  function applyDelta(entries: Array<{ itemId?: number | null; count?: string | number | null }> | undefined, boostMass: number) {
    const next = { ...itemCountMap.value }
    if (entries) {
      for (const entry of entries) {
        const id = Number(entry.itemId ?? 0)
        const cnt = Number(entry.count ?? 0)
        if (id <= 0) continue
        if (cnt <= 0) {
          delete next[id]
        } else {
          next[id] = cnt
        }
      }
    }
    itemCountMap.value = next
    pendingBallBoostMass.value = boostMass
  }

  function requestList() {
    loading.value = true
    gameStore.sendProto(proto.MsgId.MsgItemListReq, proto.ItemListReq.encode({}).finish())
  }

  function useItem(itemId: number, count = 1) {
    if (using.value || count <= 0) return
    using.value = true
    lastUseBanner.value = null
    gameStore.sendProto(
      proto.MsgId.MsgItemUseReq,
      proto.ItemUseReq.encode({ itemId, count }).finish(),
    )
  }

  function reset() {
    itemCountMap.value = {}
    pendingBallBoostMass.value = 0
    loading.value = false
    using.value = false
    lastUseBanner.value = null
  }

  gameStore.registerResetListener(reset)

  gameStore.registerMessageListener((msgId, body) => {
    switch (msgId) {
      case proto.MsgId.MsgItemListPush: {
        const push = decodeView(proto.ItemListPush, body)
        applyFullList(push.items, push.pendingBallBoostMass ?? 0)
        break
      }
      case proto.MsgId.MsgItemListResp: {
        loading.value = false
        const resp = decodeView(proto.ItemListResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        applyFullList(resp.items, resp.pendingBallBoostMass ?? 0)
        break
      }
      case proto.MsgId.MsgItemUpdatePush: {
        const push = decodeView(proto.ItemUpdatePush, body)
        applyDelta(push.changedItems, push.pendingBallBoostMass ?? pendingBallBoostMass.value)
        break
      }
      case proto.MsgId.MsgItemUseResp: {
        using.value = false
        const resp = decodeView(proto.ItemUseResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        const meta = getItemMeta(resp.itemId ?? 0)
        const gainedBeans = Number(resp.gainedBeans ?? 0)
        const gainedFishBullets = Number(resp.gainedFishBullets ?? 0)
        const activeBoost = resp.activeBallBoostMass ?? 0
        const gainedItems = (resp.gainedItems ?? []).map((it) => ({
          itemId: Number(it.itemId ?? 0),
          name: getItemMeta(Number(it.itemId ?? 0)).name,
          count: Number(it.count ?? 0),
        }))
        lastUseBanner.value = {
          itemName: meta.name,
          gainedBeans,
          gainedFishBullets,
          activeBallBoostMass: activeBoost,
          gainedItems,
        }
        const parts: string[] = []
        if (gainedBeans > 0) parts.push(`欢乐豆 +${gainedBeans}`)
        if (gainedFishBullets > 0) parts.push(`捕鱼子弹 +${gainedFishBullets}`)
        if (meta.itemType === 3 && activeBoost > 0) parts.push(`下局球球首命质量 +${activeBoost}`)
        for (const sub of gainedItems) {
          parts.push(`${sub.name} ×${sub.count}`)
        }
        gameStore.showToast(`使用「${meta.name}」成功：${parts.join('、') || '已生效'}`)
        break
      }
    }
  })

  return {
    allItemConfigs,
    itemCountMap,
    pendingBallBoostMass,
    slots,
    usableItemCount,
    loading,
    using,
    lastUseBanner,
    getCount,
    requestList,
    useItem,
  }
})
