<template>
  <section class="auction" aria-label="松间拍卖行">
    <header class="banner" :style="{ backgroundImage: `url(${bannerImg})` }">
      <div class="banner-copy">
        <small>松间弈 <i>／</i> 积分互换</small>
        <h3>松间拍卖行</h3>
        <p>{{ minScore }}～{{ maxScore }} 积分自由上架 · 1:1 兑豆无手续费 · 成交自动入账</p>
      </div>
      <div class="banner-wallet">
        <div class="wallet-pill"><span>当前积分</span><b>{{ myScore }}</b></div>
        <div class="wallet-pill"><span>我的豆子</span><b class="beans">{{ myBeans }}</b></div>
      </div>
    </header>

    <div class="subbar">
      <div class="tabs-bar" role="tablist" aria-label="拍卖行分页">
        <button role="tab" :aria-selected="tab === 'market'" :class="{ active: tab === 'market' }" @click="switchTab('market')">
          拍卖市场 <small>{{ store.auctionItems.length }}</small>
        </button>
        <button role="tab" :aria-selected="tab === 'mine'" :class="{ active: tab === 'mine' }" @click="switchTab('mine')">
          我的上架 <small>{{ store.auctionMyItems.length }}/{{ maxListings }}</small>
        </button>
        <button role="tab" :aria-selected="tab === 'records'" :class="{ active: tab === 'records' }" @click="switchTab('records')">
          成交记录 <small>{{ store.auctionRecords.length }}</small>
        </button>
      </div>
      <div class="subbar-actions">
        <button v-if="tab !== 'mine'" class="gold-btn mini" @click="switchTab('mine')">
          + 我要上架
        </button>
        <button class="jade-btn mini" :disabled="store.auctionLoading" @click="refresh">
          {{ store.auctionLoading ? '刷新中…' : '刷新市场' }}
        </button>
      </div>
    </div>

    <div v-if="store.matching" class="notice-strip">
      正在匹配队列中，当前仅可浏览拍卖市场与成交记录，取消匹配后即可上架、购买或下架。
    </div>

    <!-- ==================== 页签 1：拍卖市场 ==================== -->
    <div v-if="tab === 'market'" class="pane">
      <div class="toolbar">
        <span class="sort-label">排序方式：</span>
        <div class="sort-group">
          <button v-for="opt in sortOptions" :key="opt.value" :class="{ active: store.auctionSortType === opt.value }" @click="changeSort(opt.value)">
            {{ opt.label }}
          </button>
        </div>
      </div>

      <p v-if="!store.auctionLoaded && store.auctionLoading" class="empty">正在读取拍卖市场…</p>
      <p v-else-if="!store.auctionItems.length" class="empty">当前暂无在售积分商品，去「我的上架」挂出第一单吧！</p>
      <div v-else class="shelf">
        <article v-for="item in store.auctionItems" :key="item.itemId" class="card" :class="tierClass(item.score ?? 0)">
          <div class="card-head">
            <small>{{ tierLabel(item.score ?? 0) }}</small>
            <span v-if="isMine(item)" class="mine-tag">我的</span>
          </div>
          <img class="art" :src="tierArt(item.score ?? 0)" alt="" />
          <div class="score-value"><b>{{ item.score }}</b> 积分</div>
          <div class="seller-line">卖家：{{ item.sellerNickname || '未知棋手' }}</div>
          <div class="time-line">{{ formatTime(item.createdAtMillis) }}</div>
          <button
            v-if="isMine(item)"
            class="jade-btn card-btn"
            @click="switchTab('mine')"
          >管理我的挂单</button>
          <button
            v-else
            class="gold-btn card-btn"
            :disabled="store.matching || store.auctionSubmitting || myBeansNum < (item.score ?? 0) || !!pendingBuy"
            @click="pendingBuy = item"
          >{{ myBeansNum < (item.score ?? 0) ? '豆子不足' : `花 ${item.score} 豆购买` }}</button>
        </article>
      </div>

      <div v-if="pendingBuy" class="confirm-bar" role="group" aria-label="确认购买">
        <div>
          <strong>确认购买「{{ pendingBuy.sellerNickname }}」的 {{ pendingBuy.score }} 积分商品？</strong>
          <p>将扣除您 <b>{{ pendingBuy.score }}</b> 豆并立即获得 <b>{{ pendingBuy.score }}</b> 积分，卖家将自动收到等额豆子。</p>
        </div>
        <button class="jade-btn action-btn" @click="pendingBuy = null">取消</button>
        <button class="gold-btn action-btn" :disabled="store.auctionSubmitting" @click="confirmBuy">确认购买</button>
      </div>
    </div>

    <!-- ==================== 页签 2：我的上架 ==================== -->
    <div v-else-if="tab === 'mine'" class="pane">
      <div class="create-box">
        <div class="create-preview">
          <img :src="tierArt(sellScore)" alt="" />
          <span>{{ tierLabel(sellScore) }}</span>
        </div>
        <div class="create-form">
          <div class="form-head">
            <h4>上架积分商品</h4>
            <span>已上架 <b>{{ store.auctionMyItems.length }}</b> / {{ maxListings }} 单</span>
          </div>
          <div class="quick-picks">
            <button v-for="preset in scorePresets" :key="preset" type="button" :class="{ active: sellScore === preset }" @click="sellScore = preset">
              {{ preset }} 积分
            </button>
          </div>
          <div class="slider-row">
            <input v-model.number="sellScore" type="range" :min="minScore" :max="maxScore" step="1" />
            <label class="num-input">
              <input v-model.number="sellScore" type="number" :min="minScore" :max="maxScore" />
              <span>积分</span>
            </label>
          </div>
          <p class="create-hint">
            上架立即预扣 <b>{{ normalizedSellScore }}</b> 积分（允许扣至 0 分）；售出后自动获得 <b>{{ normalizedSellScore }}</b> 豆，未售出前可随时下架退分。
          </p>
          <div class="create-actions">
            <button
              class="gold-btn submit-btn"
              :disabled="!canCreate"
              @click="submitCreate"
            >{{ createButtonText }}</button>
          </div>
        </div>
      </div>

      <h4 class="section-title">我当前上架中的商品</h4>
      <p v-if="!store.auctionMyItems.length" class="empty">您当前没有上架中的商品</p>
      <div v-else class="shelf">
        <article v-for="item in store.auctionMyItems" :key="item.itemId" class="card" :class="tierClass(item.score ?? 0)">
          <div class="card-head">
            <small>{{ tierLabel(item.score ?? 0) }}</small>
            <span class="mine-tag">在售中</span>
          </div>
          <img class="art" :src="tierArt(item.score ?? 0)" alt="" />
          <div class="score-value"><b>{{ item.score }}</b> 积分</div>
          <div class="seller-line">售出可得 {{ item.score }} 豆</div>
          <div class="time-line">上架于 {{ formatTime(item.createdAtMillis) }}</div>
          <button
            class="jade-btn card-btn"
            :disabled="store.matching || store.auctionSubmitting"
            @click="store.cancelAuctionItem(item.itemId || '')"
          >下架并退回积分</button>
        </article>
      </div>
    </div>

    <!-- ==================== 页签 3：公共成交记录 ==================== -->
    <div v-else class="pane">
      <p v-if="!store.auctionRecords.length" class="empty">全服暂未产生成交记录</p>
      <div v-else class="record-list">
        <div class="record-row head">
          <span>成交时间</span>
          <span>卖家</span>
          <span>买家</span>
          <span class="num-col">交易积分 / 豆子</span>
        </div>
        <div
          v-for="rec in store.auctionRecords"
          :key="rec.recordId"
          class="record-row"
          :class="{ related: isRecordMine(rec) }"
        >
          <span class="rec-time">{{ formatTime(rec.soldAtMillis) }}</span>
          <span class="rec-name">
            {{ rec.sellerNickname || '棋手' }}
            <em v-if="rec.sellerPlayerId === store.myPlayerId" class="role-badge sell">我售出</em>
          </span>
          <span class="rec-name">
            {{ rec.buyerNickname || '棋手' }}
            <em v-if="rec.buyerPlayerId === store.myPlayerId" class="role-badge buy">我买入</em>
          </span>
          <span class="num-col"><b>{{ rec.score }}</b> 积分 <i>⇄</i> <b class="beans">{{ String(rec.beans ?? rec.score ?? 0) }}</b> 豆</span>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { globalConfig } from '../config/globalConfig'
import type { ProtoView } from '../net/protoView'
import { proto } from '../proto/game_proto'
import { useGameStore } from '../stores/gameStore'
import bannerImg from '../assets/game/auction/banner.jpg'
import tierLowImg from '../assets/game/auction/tier_low.png'
import tierMidImg from '../assets/game/auction/tier_mid.svg'
import tierHighImg from '../assets/game/auction/tier_high.svg'

type AuctionItem = ProtoView<proto.IAuctionItem>
type AuctionRecord = ProtoView<proto.IAuctionRecord>

const store = useGameStore()
const tab = ref<'market' | 'mine' | 'records'>('market')
const minScore = computed(() => globalConfig.auctionMinScore || 10)
const maxScore = computed(() => globalConfig.auctionMaxScore || 50)
const maxListings = computed(() => globalConfig.auctionMaxListingsPerPlayer || 5)
const sellScore = ref(Math.min(Math.max(20, minScore.value), maxScore.value))
const pendingBuy = ref<AuctionItem | null>(null)

const myScore = computed(() => store.player?.score ?? 0)
const myBeans = computed(() => String(store.player?.beans ?? 0))
const myBeansNum = computed(() => Number(store.player?.beans ?? 0))

const scorePresets = computed(() => {
  const candidates = [minScore.value, 20, 30, 40, maxScore.value]
  return Array.from(new Set(candidates.filter(v => v >= minScore.value && v <= maxScore.value))).sort((a, b) => a - b)
})

const normalizedSellScore = computed(() => {
  const raw = Math.trunc(Number(sellScore.value) || 0)
  return Math.min(Math.max(raw, minScore.value), maxScore.value)
})

const canCreate = computed(() => {
  if (store.matching || store.auctionSubmitting) return false
  if (store.auctionMyItems.length >= maxListings.value) return false
  const val = Math.trunc(Number(sellScore.value) || 0)
  return val >= minScore.value && val <= maxScore.value && myScore.value >= val
})

const createButtonText = computed(() => {
  if (store.matching) return '匹配中不可上架'
  if (store.auctionSubmitting) return '处理中…'
  if (store.auctionMyItems.length >= maxListings.value) return `已达挂单上限 (${maxListings.value})`
  if (myScore.value < normalizedSellScore.value) return '积分不足'
  return `立即上架 ${normalizedSellScore.value} 积分`
})

const sortOptions = [
  { value: proto.AuctionSortType.AuctionSortNewest, label: '最新上架' },
  { value: proto.AuctionSortType.AuctionSortScoreAsc, label: '积分从低到高' },
  { value: proto.AuctionSortType.AuctionSortScoreDesc, label: '积分从高到低' },
]

const timeFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})

function formatTime(millis?: string | number | null): string {
  const n = Number(millis || 0)
  if (!n) return '--'
  return timeFormatter.format(n)
}

function tierArt(score: number): string {
  if (score >= 36) return tierHighImg
  if (score >= 21) return tierMidImg
  return tierLowImg
}

function tierLabel(score: number): string {
  if (score >= 36) return '翠玉金印'
  if (score >= 21) return '描金玉牌'
  return '青玉棋筹'
}

function tierClass(score: number): string {
  if (score >= 36) return 'tier-high'
  if (score >= 21) return 'tier-mid'
  return 'tier-low'
}

function isMine(item: AuctionItem): boolean {
  return !!item.sellerPlayerId && item.sellerPlayerId === store.myPlayerId
}

function isRecordMine(rec: AuctionRecord): boolean {
  return rec.sellerPlayerId === store.myPlayerId || rec.buyerPlayerId === store.myPlayerId
}

function switchTab(next: 'market' | 'mine' | 'records') {
  tab.value = next
  pendingBuy.value = null
  store.requestAuctionList(store.auctionSortType)
}

function changeSort(sortType: number) {
  pendingBuy.value = null
  store.requestAuctionList(sortType)
}

function refresh() {
  pendingBuy.value = null
  store.requestAuctionList(store.auctionSortType)
}

function submitCreate() {
  if (!canCreate.value) return
  sellScore.value = normalizedSellScore.value
  store.createAuctionItem(normalizedSellScore.value)
}

function confirmBuy() {
  if (!pendingBuy.value) return
  store.buyAuctionItem(pendingBuy.value.itemId || '', pendingBuy.value.score ?? 0)
  pendingBuy.value = null
}

watch(() => store.auctionItems, () => {
  if (pendingBuy.value && !store.auctionItems.some(i => i.itemId === pendingBuy.value?.itemId)) {
    pendingBuy.value = null
  }
})
</script>

<style scoped>
.auction { color: #f2e2be; display: grid; gap: 14px; }
.banner {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 18px 22px;
  border-radius: 8px;
  border: 1px solid #c9ab70;
  background-size: cover;
  background-position: center;
  box-shadow: inset 0 0 0 1px #f3d79644, 0 6px 18px #04101288;
  overflow: hidden;
}
.banner::before {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, #071b1db0, #082022cc 48%, #071b1db0);
}
.banner > * { position: relative; z-index: 1; }
.banner-copy small { color: #dec48e; font: 11px var(--display); letter-spacing: .16em; }
.banner-copy i { margin: 0 5px; color: #a78c5d; }
.banner-copy h3 { margin: 4px 0 4px; font: 600 26px var(--display); color: #fff2cf; letter-spacing: .1em; text-shadow: 0 2px 10px #031113; }
.banner-copy p { margin: 0; font-size: 12px; color: #c7d9ce; }
.banner-wallet { display: flex; gap: 10px; flex-wrap: wrap; }
.wallet-pill {
  background: #0a1f22d6;
  border: 1px solid #c6aa738c;
  border-radius: 8px;
  padding: 8px 14px;
  display: grid;
  gap: 2px;
  min-width: 96px;
  text-align: right;
}
.wallet-pill span { font-size: 11px; color: #b7c9be; }
.wallet-pill b { font: 600 20px Georgia, serif; color: #fff0c7; }
.wallet-pill b.beans { color: #f4d386; }

.subbar { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.subbar-actions { display: flex; align-items: center; gap: 8px; }
.tabs-bar { display: flex; gap: 8px; flex-wrap: wrap; }
.tabs-bar button {
  cursor: pointer;
  background: #10272a;
  border: 1px solid #6b8577;
  color: #cfe0d6;
  border-radius: 6px;
  padding: 7px 14px;
  font: 600 14px var(--display);
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.tabs-bar button small {
  background: #09191b;
  color: #e9cf96;
  padding: 1px 6px;
  border-radius: 10px;
  font: 11px sans-serif;
}
.tabs-bar button.active {
  background: linear-gradient(180deg, #275548, #193c33);
  border-color: #dfbe7e;
  color: #fff3d2;
  box-shadow: inset 0 0 0 1px #f4da9c44;
}

.gold-btn, .jade-btn {
  cursor: pointer;
  border: 1px solid #e2be74;
  background-size: 100% 100%;
  background-repeat: no-repeat;
  background-position: center;
  color: #fff6dc;
  font: 600 14px var(--display);
  letter-spacing: .08em;
  text-shadow: 0 1px 3px #1b0e03e6;
  padding: 10px 20px;
  border-radius: 7px;
  box-shadow: 0 3px 10px #04101288, inset 0 1px 0 #fff1c266;
  transition: filter .15s ease, transform .1s ease, box-shadow .15s ease;
}
.gold-btn {
  background-color: #8f6023;
  background-image: url('../assets/game/auction/btn_gold.svg'), linear-gradient(180deg, #b88438, #764d19);
}
.jade-btn {
  border-color: #c8ad73;
  background-color: #214e3f;
  background-image: url('../assets/game/auction/btn_jade.svg'), linear-gradient(180deg, #3c7760, #1b4538);
}
.gold-btn:hover:not(:disabled), .jade-btn:hover:not(:disabled) {
  filter: brightness(1.14);
  box-shadow: 0 4px 14px #d5a64a55, inset 0 1px 0 #fff4cf99;
}
.gold-btn:active:not(:disabled), .jade-btn:active:not(:disabled) { transform: translateY(1px); }
.gold-btn:disabled, .jade-btn:disabled { filter: grayscale(0.75) opacity(0.55); cursor: not-allowed; box-shadow: none; }
.mini { padding: 7px 15px; font-size: 13px; }

.notice-strip {
  background: #3d2c15cc;
  border: 1px solid #c99c52;
  color: #ffe7b8;
  border-radius: 6px;
  padding: 8px 12px;
  font-size: 12px;
}

.pane { display: grid; gap: 14px; }
.toolbar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.sort-label { font-size: 12px; color: #b7c8be; }
.sort-group { display: flex; gap: 6px; flex-wrap: wrap; }
.sort-group button {
  cursor: pointer;
  background: #102528;
  border: 1px solid #48645a;
  color: #c5d6cc;
  border-radius: 14px;
  padding: 4px 12px;
  font-size: 12px;
}
.sort-group button.active {
  background: #234c40;
  border-color: #d6b676;
  color: #fff0c7;
}

.empty {
  text-align: center;
  padding: 28px 12px;
  color: #b7c8be;
  font-size: 14px;
  background: #0d2023aa;
  border: 1px dashed #4a6b5f;
  border-radius: 8px;
  margin: 0;
}

.shelf {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.card {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 12px 10px 12px;
  border: 1px solid #c6aa73;
  border-radius: 7px;
  background: radial-gradient(ellipse at 50% 38%, #fff6df, #ede0c5 75%, #d2bc96);
  color: #44341c;
  box-shadow: inset 0 0 0 3px #efe3cb, inset 0 0 0 4px #bda57d;
}
.card.tier-high {
  border-color: #dca94c;
  box-shadow: inset 0 0 0 3px #f6e7c5, inset 0 0 0 4px #c8963e, 0 4px 14px #c7953844;
}
.card.tier-mid {
  box-shadow: inset 0 0 0 3px #ece7d4, inset 0 0 0 4px #8ba38a;
}
.card-head {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11px;
  color: #77603e;
}
.card-head small { font: 600 11px var(--display); letter-spacing: .12em; }
.mine-tag {
  background: #275847;
  color: #f7e6bd;
  padding: 1px 6px;
  border-radius: 10px;
  font-size: 10px;
}
.art {
  width: 100%;
  height: clamp(82px, 11vw, 126px);
  object-fit: contain;
  margin: 4px 0;
  filter: drop-shadow(0 4px 6px #3a260f33);
}
.score-value { font: 600 14px var(--display); color: #4d3919; }
.score-value b { font: 700 26px Georgia, serif; color: #7a4b14; }
.seller-line { font-size: 12px; color: #5f4f35; margin-top: 3px; max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.time-line { font-size: 11px; color: #837258; margin: 2px 0 10px; }
.card-btn { width: 96%; padding: 8px 6px; font-size: 13px; margin-top: auto; }

.confirm-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  border: 1px solid #d0b070;
  border-radius: 8px;
  padding: 14px 16px;
  background: linear-gradient(90deg, #173532, #1f433d);
}
.confirm-bar div { margin-right: auto; }
.confirm-bar strong { color: #fff2cf; font-size: 14px; }
.confirm-bar p { margin: 4px 0 0; font-size: 12px; color: #cfe0d5; }
.confirm-bar b { color: #f6d78e; }
.action-btn { padding: 8px 18px; font-size: 13px; white-space: nowrap; }

.create-box {
  display: grid;
  grid-template-columns: 150px 1fr;
  gap: 18px;
  align-items: center;
  padding: 16px 18px;
  border: 1px solid #b59965;
  border-radius: 8px;
  background: linear-gradient(135deg, #102a2be8, #193b37e8);
}
.create-preview {
  display: grid;
  justify-items: center;
  gap: 6px;
  background: radial-gradient(circle, #fff5dc, #e2d1b1);
  border: 1px solid #c6aa73;
  border-radius: 8px;
  padding: 12px 8px;
  color: #5b4420;
  font: 600 12px var(--display);
}
.create-preview img { width: 102px; height: 102px; object-fit: contain; }
.create-form { display: grid; gap: 10px; }
.form-head { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.form-head h4 { margin: 0; font: 600 18px var(--display); color: #fff0c8; }
.form-head span { font-size: 12px; color: #c4d5cb; }
.form-head b { color: #f6d78e; }
.quick-picks { display: flex; gap: 8px; flex-wrap: wrap; }
.quick-picks button {
  cursor: pointer;
  background: #0d2123;
  border: 1px solid #597669;
  color: #d6e4db;
  border-radius: 5px;
  padding: 5px 12px;
  font-size: 13px;
}
.quick-picks button.active {
  background: #285a4a;
  border-color: #e4c380;
  color: #fff2cf;
}
.slider-row { display: flex; align-items: center; gap: 12px; }
.slider-row input[type='range'] { flex: 1; accent-color: #d8ac56; }
.num-input {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  background: #0a1b1d;
  border: 1px solid #8c7750;
  border-radius: 6px;
  padding: 4px 10px;
}
.num-input input {
  width: 54px;
  background: transparent;
  border: 0;
  color: #fff0c6;
  font: 600 16px Georgia, serif;
  text-align: center;
}
.num-input input:focus { outline: none; }
.num-input span { font-size: 12px; color: #c6d6cd; }
.create-hint { margin: 0; font-size: 12px; color: #c6d8ce; }
.create-hint b { color: #f6d78e; }
.create-actions { display: flex; justify-content: flex-end; }
.submit-btn { min-width: 180px; padding: 10px 22px; font-size: 15px; }

.section-title { margin: 4px 0 0; font: 600 16px var(--display); color: #f3dbb0; letter-spacing: .06em; }

.record-list {
  border: 1px solid #5c786c;
  border-radius: 8px;
  overflow: hidden;
  background: #0d2124d9;
}
.record-row {
  display: grid;
  grid-template-columns: 118px 1fr 1fr 164px;
  gap: 10px;
  align-items: center;
  padding: 10px 14px;
  border-bottom: 1px solid #234242;
  font-size: 13px;
}
.record-row:last-child { border-bottom: 0; }
.record-row.head {
  background: #143033;
  color: #e4cc99;
  font: 600 13px var(--display);
}
.record-row.related { background: #1d3c3688; }
.rec-time { font-size: 12px; color: #aac0b6; font-variant-numeric: tabular-nums; }
.rec-name { display: flex; align-items: center; gap: 6px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.role-badge {
  font-style: normal;
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 10px;
  flex-shrink: 0;
}
.role-badge.sell { background: #8a5c22; color: #fff2cf; }
.role-badge.buy { background: #26604d; color: #e9faef; }
.num-col { text-align: right; font-variant-numeric: tabular-nums; }
.num-col i { color: #9c885f; font-style: normal; margin: 0 4px; }
.num-col b { color: #fff0c6; }
.num-col b.beans { color: #f4d386; }

@media (max-width: 720px) {
  .banner { flex-direction: column; align-items: flex-start; padding: 14px; }
  .shelf { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .create-box { grid-template-columns: 1fr; }
  .confirm-bar { flex-wrap: wrap; }
  .confirm-bar div { width: 100%; }
  .record-row { grid-template-columns: 88px 1fr 1fr 122px; font-size: 12px; padding: 8px 10px; }
}
</style>
