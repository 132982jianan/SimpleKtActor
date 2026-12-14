<template>
  <section class="shop" aria-label="豆子补给">
    <div class="bar"><span>松间弈 <i>／</i> 豆子补给</span><span>我的豆子 <b>{{ String(store.player?.beans ?? 0) }}</b></span></div>
    <p v-if="!store.shopShelf">正在读取商品…</p>
    <p v-else-if="!items.length">暂无上架商品</p>
    <div v-else class="shelf">
      <article v-for="item in items" :key="item.shopId!" class="item" :class="{ free: !item.priceFen, claimable: !item.priceFen && remaining(item) > 0 }">
        <div class="item-heading"><small>{{ itemTag(item) }}</small><h3>{{ item.name }}</h3></div>
        <img v-if="illustrations['../assets/game/shop/' + item.iconKey + '.webp']" :src="illustrations['../assets/game/shop/' + item.iconKey + '.webp']" alt="" />
        <div v-else-if="(item.rewardItemId ?? 0) > 0" class="item-emoji-art">{{ itemEmoji(getItemMeta(item.rewardItemId!).iconKey) }}</div>
        <img v-else :src="fallback" alt="" />
        <div class="amount" v-if="Number(item.beans ?? 0) > 0 && (item.rewardItemId ?? 0) > 0">
          <b>{{ String(item.beans) }}</b> 豆 + {{ getItemMeta(item.rewardItemId!).name }} ×{{ String(item.rewardItemCount ?? 1) }}
        </div>
        <div class="amount" v-else-if="(item.rewardItemId ?? 0) > 0">
          <b>×{{ String(item.rewardItemCount ?? 1) }}</b> {{ getItemMeta(item.rewardItemId!).name }}
        </div>
        <div class="amount" v-else><b>{{ String(item.beans) }}</b> 豆</div>
        <span class="limit">今日剩余 {{ remaining(item) }} / {{ item.dailyLimit }} 次</span>
        <button :disabled="!remaining(item) || store.shopBuying || !!offer" @click="choose(item)">{{
          !remaining(item) ? (item.priceFen ? '今日已购完' : '今日已领取') : (item.priceFen ? price(item.priceFen) : '免费领取')
        }}</button>
      </article>
    </div>
    <div v-if="offer" class="confirmation" role="group" aria-label="确认购买">
      <div><strong>购买「{{ offer.item.name }}」</strong><p>{{ price(offer.item.priceFen) }} · 到账 {{ rewardSummary(offer.item) }}，不会扣款。</p></div>
      <button @click="offer = null">取消</button><button class="confirm" @click="confirmBuy">确认购买</button>
    </div>
    <footer>每日上海时间 00:00 刷新限购</footer>
  </section>
</template>
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { ProtoView } from '../net/protoView'
import type { proto } from '../proto/game_proto'
import { useGameStore } from '../stores/gameStore'
import { getItemMeta, itemEmoji } from '../config/itemCatalog'
import fallback from '../assets/game/gift.webp'

type ShopItem = ProtoView<proto.IShopItem>
const store = useGameStore()
const items = computed(() => store.shopShelf?.items || [])
const illustrations = import.meta.glob<string>('../assets/game/shop/*.webp', { eager: true, import: 'default' })
const offer = ref<{ item: ShopItem; day: string } | null>(null)
const remaining = (item: ShopItem) => Math.max(0, (item.dailyLimit ?? 0) - (item.purchased ?? 0))
const price = (fen?: number | null) => '¥' + ((fen ?? 0) / 100).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
function itemTag(item: ShopItem): string {
  if (!item.priceFen) return '日 礼'
  if ((item.rewardItemId ?? 0) > 0) return '道 具'
  return '棋 资'
}
function rewardSummary(item: ShopItem): string {
  const parts: string[] = []
  if (Number(item.beans ?? 0) > 0) parts.push(`${item.beans} 豆`)
  if ((item.rewardItemId ?? 0) > 0 && Number(item.rewardItemCount ?? 0) > 0) {
    parts.push(`${getItemMeta(item.rewardItemId!).name} ×${item.rewardItemCount}`)
  }
  return parts.join(' + ') || '0 豆'
}
function choose(item: ShopItem) {
  const day = store.shopShelf?.day
  if (!day || !remaining(item)) return
  if (item.priceFen) {
    offer.value = { item, day }
  } else {
    store.buyShopItem(item, day)
  }
}
function confirmBuy() {
  if (offer.value) {
    store.buyShopItem(offer.value.item, offer.value.day)
    offer.value = null
  }
}
watch(() => store.shopShelf, () => { offer.value = null })
</script>
<style scoped>
.shop{color:#f1dfb9}.bar,.shop footer{display:flex;align-items:center;justify-content:space-between;gap:8px;color:#bccdc2;font-size:12px}.bar{margin-bottom:17px;letter-spacing:.08em}.bar i{margin:0 6px;color:#b0986e}.bar b{font:600 18px Georgia,serif;color:#f4d798;margin-left:5px}
.shelf{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px}.item{display:flex;flex-direction:column;align-items:center;position:relative;isolation:isolate;overflow:hidden;padding:16px 10px 12px;border:1px solid #c6aa73;border-radius:6px;background:radial-gradient(ellipse at 50% 42%,#fff5dc,#ecdfc5 75%,#d0ba94);color:#473920;box-shadow:inset 0 0 0 3px #eee2cb,inset 0 0 0 4px #bda57d}.item.free{box-shadow:inset 0 0 0 3px #e5e9d4,inset 0 0 0 4px #8aa287}.item.claimable{border-color:#f3cf76;box-shadow:inset 0 0 0 3px #f6f1d4,inset 0 0 0 4px #5f9d7d,0 0 18px #f3cf7655}.item.claimable button{background:linear-gradient(180deg,#47946d,#276750);border-color:#d8f5df;color:#fff9dc;box-shadow:0 0 14px #55c58f66;animation:shop-pulse 1.8s ease-in-out infinite}@keyframes shop-pulse{0%,100%{box-shadow:0 0 10px #55c58f55}50%{box-shadow:0 0 18px #86efacaa}}
.item-heading{text-align:center}.item-heading small{color:#786443;font:10px var(--display)}h3{font:600 clamp(17px,2vw,23px) var(--display);letter-spacing:.09em;color:#44351f;margin:3px 0}.item img{width:100%;height:clamp(84px,12vw,144px);object-fit:contain;margin:4px 0}.item-emoji-art{display:grid;place-items:center;width:100%;height:clamp(84px,12vw,144px);font-size:clamp(46px,6vw,72px);margin:4px 0}.amount{font:15px var(--display);color:#55411e;text-align:center}.amount b{font:600 24px Georgia,serif}.limit{font-size:12px;margin:5px 0 13px;color:#675c48}.item button,.confirmation button{cursor:pointer;border:1px solid #92703d;border-radius:4px;color:#fff1cc;background:linear-gradient(#85602e,#694a27);padding:8px;font:600 15px var(--display)}.item button{width:94%}.item.free button,.confirmation .confirm{background:linear-gradient(#376950,#214d42)}.item button:disabled{color:#756e60;background:#d3c9b6;border-color:#bbae96;cursor:default}.shop button:focus-visible{outline:3px solid #dd9933;outline-offset:2px}.shop footer{justify-content:center;flex-wrap:wrap;margin-top:18px;font-size:11px}.shop footer span{color:#aa9161;font-size:7px}
.confirmation{display:flex;align-items:center;gap:8px;border:1px solid #9b8255;padding:14px;margin-top:14px;background:#203d39}.confirmation div{margin-right:auto}.confirmation p{font-size:13px;margin:5px 0 0}.confirmation button{font-size:13px}
@media(max-width:680px){.shelf{grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}.item{padding:10px 7px}.item img{height:86px}.item button{font-size:13px}.bar{margin-bottom:10px}.confirmation{flex-wrap:wrap}.confirmation div{width:100%}.shop footer{margin-top:12px}}
</style>
