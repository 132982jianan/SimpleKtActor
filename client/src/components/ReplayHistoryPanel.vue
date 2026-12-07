<template>
  <section class="history" aria-label="对局历史">
    <nav class="game-tabs" aria-label="玩法筛选">
      <button :class="{ active: tab === 'gomoku' }" @click="switchTab('gomoku')">经典五子棋</button>
      <button :class="{ active: tab === 'ddz' }" @click="switchTab('ddz')">欢乐斗地主</button>
      <button :class="{ active: tab === 'mj' }" @click="switchTab('mj')">经典麻将</button>
      <button :class="{ active: tab === 'moba' }" @click="switchTab('moba')">5v5 英雄峡谷</button>
    </nav>

    <!-- 五子棋历史页签 -->
    <template v-if="tab === 'gomoku'">
      <template v-if="!history.selectedGame">
        <header class="intro">
          <div><small>松间游艺 · 棋谱</small><h3>五子棋近期对局</h3><p>收录最近 72 小时内结束的对局</p></div>
          <span class="count">{{ history.games.length }} 局</span>
        </header>
        <p v-if="history.loading" role="status">正在读取棋谱…</p>
        <p v-else-if="history.error" role="alert">{{ history.error }} <button class="link" @click="history.list()">刷新列表</button></p>
        <div v-if="!history.loading && !history.games.length" class="empty"><img :src="historyIcon" alt="" /><strong>暂无五子棋对局</strong><p>完成一局后，双方都可以在这里回看棋谱。</p></div>
        <ul v-else class="games">
          <li v-for="game in history.games" :key="game.replayId!">
            <span class="result" :class="outcome(game)">{{ resultLabel(game) }}</span>
            <div class="match"><strong>{{ opponent(game) }}</strong><small>{{ myColor(game) }} · {{ game.moveCount }} 手 · {{ reason(game.reason) }}</small></div>
            <time>{{ dateText(game.endedAt) }}</time>
            <button class="open" :aria-label="'回放与' + opponent(game) + '的对局'" @click="history.openGame(game)">回放 <span>›</span></button>
          </li>
        </ul>
      </template>
      <template v-else>
        <div class="replay-top"><button class="link" @click="history.list()">‹ 返回历史</button><time>{{ dateText(history.selectedGame.endedAt) }}</time></div>
        <p v-if="history.loading" role="status">正在读取对局步骤…</p>
        <div v-else-if="history.playResponse" class="viewer">
          <div class="board-column">
            <div class="players"><div v-for="seat in history.selectedGame.players" :key="seat.playerId!"><i :class="{ white: seat.color === white }"></i><span>{{ seat.nickname }}<small>{{ seat.color === white ? '执白' : '执黑' }}{{ seat.playerId === store.myPlayerId ? ' · 我' : '' }}</small></span></div></div>
            <GomokuBoard :board-size="size" :cells="board" :last-move="lastMove" />
          </div>
          <aside class="playback">
            <small>棋谱回放</small><h3>{{ finished ? '已至终局' : paused ? '已暂停' : '正在播放' }}</h3>
            <p class="counter">第 <b>{{ step }}</b> 步 / 共 {{ actions.length }} 步</p>
            <progress :value="step" :max="actions.length || 1" aria-label="回放进度"></progress>
            <p class="action" aria-live="polite">{{ currentAction }}</p>
            <p v-if="finished" class="ending">{{ endText }}</p>
            <button class="control" @click="toggle">{{ finished ? '重新播放' : paused ? '继续' : '暂停' }}</button>
          </aside>
        </div>
      </template>
    </template>

    <!-- 斗地主历史页签 -->
    <template v-else-if="tab === 'ddz'">
      <template v-if="!ddz.selectedReplay">
        <header class="intro">
          <div><small>松间游艺 · 牌局</small><h3>斗地主近期对局</h3><p>收录最近 72 小时内结束的明牌牌局</p></div>
          <span class="count">{{ ddz.replayGames.length }} 局</span>
        </header>
        <p v-if="ddz.replayLoading" role="status">正在读取斗地主牌局…</p>
        <p v-else-if="ddz.replayError" role="alert">{{ ddz.replayError }} <button class="link" @click="ddz.requestReplayList()">刷新列表</button></p>
        <div v-if="!ddz.replayLoading && !ddz.replayGames.length" class="empty"><img :src="historyIcon" alt="" /><strong>暂无斗地主对局</strong><p>完成一局斗地主后，可在此开启三家明牌复盘。</p></div>
        <ul v-else class="games">
          <li v-for="game in ddz.replayGames" :key="game.replayId!">
            <span class="result" :class="ddzOutcome(game)">{{ ddzOutcome(game) === 'win' ? '胜' : '负' }}</span>
            <div class="match">
              <strong>{{ game.tierName }} · {{ ddzMyRole(game) }} · ×{{ game.finalMultiplier }} 倍</strong>
              <small>
                豆 {{ ddzMyBeansDelta(game) }} · 积分 {{ ddzMyScoreDelta(game) }}
                <template v-if="game.springType === proto.DdzSpringType.DdzSpringLandlord"> · 春天</template>
                <template v-else-if="game.springType === proto.DdzSpringType.DdzSpringFarmer"> · 反春</template>
              </small>
            </div>
            <time>{{ dateText(game.endedAt) }}</time>
            <button class="open" @click="ddz.openReplay(game)">明牌复盘 <span>›</span></button>
          </li>
        </ul>
      </template>
      <template v-else>
        <div class="replay-top">
          <button class="link" @click="ddz.requestReplayList()">‹ 返回斗地主历史</button>
          <time>{{ dateText(ddz.selectedReplay.endedAt) }}</time>
        </div>
        <p v-if="ddz.replayLoading" role="status">正在读取明牌回放步骤…</p>
        <DdzReplayPlayer
          v-else-if="ddz.replayPlayResp"
          :replay="ddz.replayPlayResp"
          :summary="ddz.selectedReplay"
          @back="ddz.requestReplayList()"
        />
      </template>
    </template>

    <!-- 经典麻将历史页签 -->
    <template v-else-if="tab === 'mj'">
      <template v-if="!mj.selectedReplay">
        <header class="intro">
          <div><small>松间游艺 · 雀局</small><h3>经典麻将近期对局</h3><p>收录最近 72 小时内结束的四家明牌牌局</p></div>
          <span class="count">{{ mj.replayGames.length }} 局</span>
        </header>
        <p v-if="mj.replayLoading" role="status">正在读取麻将牌局…</p>
        <p v-else-if="mj.replayError" role="alert">{{ mj.replayError }} <button class="link" @click="mj.requestReplayList()">刷新列表</button></p>
        <div v-if="!mj.replayLoading && !mj.replayGames.length" class="empty"><img :src="historyIcon" alt="" /><strong>暂无麻将对局</strong><p>完成一局经典麻将后，可在此开启四家明牌逐步复盘。</p></div>
        <ul v-else class="games">
          <li v-for="game in mj.replayGames" :key="game.replayId!">
            <span class="result" :class="mjOutcome(game)">{{ mjOutcomeLabel(game) }}</span>
            <div class="match">
              <strong>
                {{ game.tierName }} · {{ endTypeLabel(game.endType) }}
                <template v-if="(game.maxMultiplier ?? 0) > 0"> · 最高 ×{{ game.maxMultiplier }} 倍</template>
              </strong>
              <small>豆 {{ mjMyBeansDelta(game) }} · 积分 {{ mjMyScoreDelta(game) }}</small>
            </div>
            <time>{{ dateText(game.endedAt) }}</time>
            <button class="open" @click="mj.openReplay(game)">明牌复盘 <span>›</span></button>
          </li>
        </ul>
      </template>
      <template v-else>
        <div class="replay-top">
          <button class="link" @click="mj.requestReplayList()">‹ 返回麻将历史</button>
          <time>{{ dateText(mj.selectedReplay.endedAt) }}</time>
        </div>
        <p v-if="mj.replayLoading" role="status">正在读取四家明牌回放步骤…</p>
        <MjReplayPlayer
          v-else-if="mj.replayPlayResp"
          :replay="mj.replayPlayResp"
          :summary="mj.selectedReplay"
          @back="mj.requestReplayList()"
        />
      </template>
    </template>

    <!-- 5v5 英雄峡谷历史页签 -->
    <template v-else>
      <template v-if="!moba.selectedReplay">
        <header class="intro">
          <div><small>松间游艺 · 峡谷</small><h3>5v5 英雄峡谷近期对局</h3><p>收录最近 72 小时内结束的帧同步 3D 对局回放</p></div>
          <span class="count">{{ moba.replayList.length }} 局</span>
        </header>
        <p v-if="moba.replayLoading" role="status">正在读取英雄峡谷战绩…</p>
        <p v-else-if="moba.replayError" role="alert">{{ moba.replayError }} <button class="link" @click="moba.requestReplayList()">刷新列表</button></p>
        <div v-if="!moba.replayLoading && !moba.replayList.length" class="empty"><img :src="historyIcon" alt="" /><strong>暂无英雄峡谷对局</strong><p>完成一局人机、约战或 5v5 匹配后，可在此自由切换视角进行 3D 帧同步复盘。</p></div>
        <ul v-else class="games">
          <li v-for="game in moba.replayList" :key="game.replayId!">
            <span class="result" :class="game.myWon ? 'win' : 'loss'">{{ game.myWon ? '胜' : '负' }}</span>
            <div class="match">
              <strong>
                {{ mobaModeLabel(game.modeType) }} · {{ getHeroDef(game.myHeroId || 101).name }}
                <template v-if="game.myMvp"> · MVP</template>
              </strong>
              <small>
                KDA {{ game.myKills ?? 0 }}/{{ game.myDeaths ?? 0 }}/{{ game.myAssists ?? 0 }} ·
                比分 蓝 {{ game.blueKills ?? 0 }} : {{ game.redKills ?? 0 }} 红 ·
                时长 {{ Math.floor(Number(game.durationSec ?? 0) / 60) }}分{{ Number(game.durationSec ?? 0) % 60 }}秒
              </small>
            </div>
            <time>{{ dateText(game.finishedAtMs) }}</time>
            <button class="open" @click="moba.openReplay(game)">3D 复盘 <span>›</span></button>
          </li>
        </ul>
      </template>
      <template v-else>
        <div class="replay-top">
          <button class="link" @click="moba.requestReplayList()">‹ 返回英雄峡谷历史</button>
          <time>{{ dateText(moba.selectedReplay.finishedAtMs) }}</time>
        </div>
        <p v-if="moba.replayLoading" role="status">正在解压全量稀疏帧流…</p>
        <p v-else-if="moba.replayError" role="alert">
          {{ moba.replayError }}
          <button class="link" @click="moba.requestReplayList()">返回列表</button>
        </p>
      </template>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { proto } from '../proto/game_proto'
import type { ProtoView } from '../net/protoView'
import { useGameStore } from '../stores/gameStore'
import { useDdzStore } from '../stores/ddzStore'
import { useMjStore } from '../stores/mjStore'
import { useMobaStore } from '../stores/mobaStore'
import { endTypeLabel } from '../utils/mjRules'
import { getHeroDef } from '../moba/sim/MobaConfigData'
import GomokuBoard from './gomoku/GomokuBoard.vue'
import DdzReplayPlayer from './ddz/DdzReplayPlayer.vue'
import MjReplayPlayer from './mj/MjReplayPlayer.vue'
import historyIcon from '../assets/game/history.svg'

type Summary = ProtoView<proto.IGomokuReplaySummary>
type DdzSummary = ProtoView<proto.IDdzReplaySummary>
type MjSummary = ProtoView<proto.IMjReplaySummary>

const store = useGameStore()
const ddz = useDdzStore()
const mj = useMjStore()
const moba = useMobaStore()
const history = store.replayHistory

const tab = ref<'gomoku' | 'ddz' | 'mj' | 'moba'>(moba.replayList.length > 0 && !history.selectedGame && !ddz.selectedReplay && !mj.selectedReplay ? 'moba' : 'gomoku')
const white = proto.GomokuPieceColor.GomokuPieceWhite
const step = ref(0), paused = ref(false)
let timer: number | undefined
const size = computed(() => history.selectedGame?.boardSize || 15)
const actions = computed(() => history.playResponse?.actions || [])
const finished = computed(() => step.value >= actions.value.length)
const board = ref<number[]>([]), lastMove = ref<{x:number; y:number} | null>(null)
const side = (color?: number | null) => color === white ? '白方' : '黑方'
const self = (game: Summary) => game.players?.find(seat => seat.playerId === store.myPlayerId)
const opponent = (game: Summary) => game.players?.find(seat => seat.playerId !== store.myPlayerId)?.nickname || '对手'
const myColor = (game: Summary) => self(game)?.color === white ? '我执白' : '我执黑'
const outcome = (game: Summary) => !game.winner ? 'draw' : game.winner === self(game)?.color ? 'win' : 'loss'
const resultLabel = (game: Summary) => ({win:'胜',loss:'负',draw:'和'})[outcome(game)]
const reason = (kind?: number | null) => ({
  [proto.GomokuGameOverReason.GomokuGameOverFiveInRow]:'五子连珠', [proto.GomokuGameOverReason.GomokuGameOverResign]:'认输',
  [proto.GomokuGameOverReason.GomokuGameOverDrawAgree]:'协议和棋', [proto.GomokuGameOverReason.GomokuGameOverBoardFull]:'满盘和棋',
}[Number(kind)] || '终局')
const formatter = new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'})
const dateText = (time: Summary['endedAt'] | DdzSummary['endedAt']) => formatter.format(Number(time))
const endText = computed(() => {
  const game = history.selectedGame
  return game ? (game.winner ? side(game.winner) + '获胜' : '本局和棋') + ' · ' + reason(game.reason) : ''
})
const currentAction = computed(() => {
  const action = actions.value[step.value - 1]
  if (!action) return '开局 · 等待第一步'
  const label = side(action.color)
  switch (action.kind) {
    case proto.GomokuReplayActionKind.GomokuReplayMove: return label + '落子 · ' + String.fromCharCode(65 + (action.x ?? 0)) + ((action.y ?? 0) + 1)
    case proto.GomokuReplayActionKind.GomokuReplayOfferDraw: return label + '发起求和'
    case proto.GomokuReplayActionKind.GomokuReplayRejectDraw: return label + '拒绝求和'
    case proto.GomokuReplayActionKind.GomokuReplayAcceptDraw: return label + '同意求和'
    case proto.GomokuReplayActionKind.GomokuReplayResign: return label + '认输'
    default: return '对局动作'
  }
})

function ddzSelfSeat(game: DdzSummary) {
  return game.seats?.find((s) => s.playerId === store.myPlayerId)
}
function ddzMyRole(game: DdzSummary): string {
  return ddzSelfSeat(game)?.isLandlord ? '我做地主' : '我做农民'
}
function ddzOutcome(game: DdzSummary): 'win' | 'loss' {
  const me = ddzSelfSeat(game)
  if (!me) return 'loss'
  return me.isLandlord ? (game.landlordWon ? 'win' : 'loss') : (game.landlordWon ? 'loss' : 'win')
}
function ddzMyBeansDelta(game: DdzSummary): string {
  const val = Number(ddzSelfSeat(game)?.beansDelta ?? 0)
  return (val >= 0 ? '+' : '') + String(val)
}
function ddzMyScoreDelta(game: DdzSummary): string {
  const val = Number(ddzSelfSeat(game)?.scoreDelta ?? 0)
  return (val >= 0 ? '+' : '') + String(val)
}

function mjSelfSeat(game: MjSummary) {
  return game.seats?.find((s) => s.playerId === store.myPlayerId)
}
function mjOutcome(game: MjSummary): 'win' | 'loss' | 'draw' {
  const me = mjSelfSeat(game)
  if (!me || me.outcome === 3) return 'draw'
  return me.outcome === 1 ? 'win' : 'loss'
}
function mjOutcomeLabel(game: MjSummary): string {
  return ({ win: '胜', loss: '负', draw: '平' })[mjOutcome(game)]
}
function mjMyBeansDelta(game: MjSummary): string {
  const val = Number(mjSelfSeat(game)?.beansDelta ?? 0)
  return (val >= 0 ? '+' : '') + String(val)
}
function mjMyScoreDelta(game: MjSummary): string {
  const val = Number(mjSelfSeat(game)?.scoreDelta ?? 0)
  return (val >= 0 ? '+' : '') + String(val)
}

function mobaModeLabel(modeType?: number | null): string {
  if (modeType === proto.MobaModeType.MobaModeBot) return '快速人机'
  if (modeType === proto.MobaModeType.MobaModeCustom) return '好友约战'
  if (modeType === proto.MobaModeType.MobaModePvpMatch) return '5v5 排位'
  return '英雄峡谷'
}

function switchTab(next: 'gomoku' | 'ddz' | 'mj' | 'moba') {
  if (tab.value === next) return
  stop()
  tab.value = next
  if (next === 'gomoku') {
    history.list()
  } else if (next === 'ddz') {
    ddz.requestReplayList()
  } else if (next === 'mj') {
    mj.requestReplayList()
  } else {
    moba.requestReplayList()
  }
}

function stop() { window.clearTimeout(timer); timer = undefined }
function schedule() {
  stop()
  if (paused.value || finished.value || !history.playResponse) return
  timer = window.setTimeout(() => {
    const action = actions.value[step.value]
    if (action?.kind === proto.GomokuReplayActionKind.GomokuReplayMove) {
      const x = action.x ?? 0, y = action.y ?? 0
      board.value[y * size.value + x] = action.color || 0
      lastMove.value = { x, y }
    }
    step.value++
    schedule()
  }, 1000)
}
function restart() {
  stop()
  step.value = 0
  paused.value = false
  board.value = Array(size.value * size.value).fill(0)
  lastMove.value = null
  schedule()
}
function toggle() {
  if (finished.value) { restart(); return }
  paused.value = !paused.value
  schedule()
}
watch(() => history.playResponse, restart, { flush: 'sync' })
onMounted(() => history.list())
onUnmounted(() => { stop(); history.close(); ddz.closeReplay(); mj.closeReplay(); if (!moba.replayPlayResp) moba.closeReplay() })
</script>

<style scoped>
.history{color:#e9e5d6}
.game-tabs{display:flex;gap:8px;margin-bottom:14px;border-bottom:1px solid #967d554a;padding-bottom:10px}
.game-tabs button{background:#12272c;border:1px solid #8d7b5655;color:#c9d6cd;padding:7px 18px;border-radius:6px;font:600 15px var(--display);cursor:pointer}
.game-tabs button.active{background:linear-gradient(100deg,#b99755,#ebd296);color:#2b2214;border-color:#ebd296}
.intro,.replay-top,.games li,.players,.players>div{display:flex;align-items:center}.intro,.replay-top{justify-content:space-between;gap:10px}.intro{padding:3px 0 16px}.history small,.history time,.history p{color:#b5c6bb}.intro small,.playback>small{font:12px var(--display);letter-spacing:.18em;color:#d4b883}.history h3{font:600 26px var(--display);color:#f0d8aa;margin:5px 0}.intro p,.empty p{font-size:13px;margin:4px 0}.count,.result{border:1px solid #ae946470;border-radius:4px;padding:5px 10px;color:#e5cf9f}.games{padding:0;margin:0;list-style:none;max-height:52vh;overflow:auto}.games li{gap:14px;padding:13px 6px;border-top:1px solid #967d554a}.result{font:600 20px var(--display);padding:6px 12px}.win{background:rgba(74,222,128,.16);color:#4ade80;border-color:rgba(74,222,128,.48)}.loss{background:rgba(248,113,113,.16);color:#f87171;border-color:rgba(248,113,113,.48)}.draw{background:rgba(226,200,143,.14);color:#e5cf9f;border-color:rgba(226,200,143,.42)}.match{display:grid;gap:5px;min-width:0}.match strong{overflow-wrap:anywhere}.match small,.history time{font-size:12px}.games time{margin-left:auto}.open,.control{border-radius:4px;border:1px solid #c7aa77;background:linear-gradient(#e4ce94,#c6a260);color:#362e20;padding:8px 14px;font-weight:600;cursor:pointer}.open span{margin-left:4px}.empty{display:grid;justify-items:center;padding:30px 12px;text-align:center}.empty img{width:62px;margin-bottom:12px}.empty strong{font:20px var(--display);color:#e4cda3}.link{background:none;color:#e3c48e;border:0;padding:5px 0;cursor:pointer}.viewer{display:grid;grid-template-columns:minmax(0,1.8fr) minmax(170px,1fr);gap:22px;align-items:center;margin-top:12px}.board-column{min-width:0}.players{justify-content:space-between;gap:8px;padding-bottom:10px}.players>div{gap:7px;font-size:13px}.players small{display:block;font-size:11px}.players i{width:18px;height:18px;background:radial-gradient(at 30% 20%,#6b6d63,#161511);border-radius:50%;border:1px solid #9f9989}.players i.white{background:radial-gradient(at 30% 20%,#fff,#c1bcac)}.playback{padding:16px;border-left:1px solid #b59a655e}.playback .action{font:20px var(--display);color:#ffdfac;min-height:1.6em}.counter{font-size:13px}.counter b{font:24px Georgia;color:#efce8c}progress{width:100%;height:5px;accent-color:#cba770}.ending{font-size:14px}.control{min-width:104px}.history button:focus-visible{outline:2px solid #ffd387;outline-offset:3px}
@media(max-width:650px){.viewer{grid-template-columns:1fr;gap:8px}.playback{border:1px solid #b59a655e;padding:10px 12px;display:grid;grid-template-columns:1fr auto;align-items:center;gap:3px 12px}.playback h3{font-size:19px}.playback>small{display:none}.playback progress,.playback .ending{grid-column:1/-1}.playback p{margin:4px 0}.games li{display:grid;grid-template-columns:auto 1fr auto;gap:5px 10px}.games time{grid-column:2;grid-row:2;margin:0}.games .open{grid-column:3;grid-row:1/3}.result{grid-row:1/3}.control{min-width:75px}.history h3{font-size:22px}}
</style>
