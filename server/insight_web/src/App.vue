<template>
  <div class="page">
    <header class="topbar">
      <div>
        <h1>Game Insight 分布式运维控制台</h1>
        <p class="subtitle">分布式逻辑时间同步 · 全集群节点健康巡检 · Luban 全局配置热重载</p>
      </div>
      <div class="actions">
        <input v-model="apiBase" class="api-input" placeholder="Insight 地址，如 http://127.0.0.1:20900" />
        <button class="btn" @click="refreshAll" :disabled="loading">刷新全部</button>
      </div>
    </header>

    <div v-if="toast" class="toast" :class="{ err: toastError }">{{ toast }}</div>

    <!-- 分布式时钟控制卡片 -->
    <section class="card">
      <div class="card-head">
        <h2>分布式逻辑时钟（Asia/Shanghai）</h2>
        <span class="badge">当前业务日: {{ timeState?.dayKey || '-' }}</span>
      </div>

      <div class="clock-grid">
        <div class="clock-box">
          <div class="label">物理系统时间</div>
          <div class="value">{{ formatTime(liveSystemMillis) }}</div>
        </div>
        <div class="clock-box highlight">
          <div class="label">全服分布式逻辑时间</div>
          <div class="value">{{ formatTime(liveGameMillis) }}</div>
        </div>
        <div class="clock-box">
          <div class="label">时间偏移量</div>
          <div class="value">{{ formatOffset(timeState?.offsetMillis ?? 0) }}</div>
        </div>
      </div>

      <div class="controls">
        <button class="btn primary" @click="adjustTime({ operation: 'ADD_HOURS', deltaHours: 1 })" :disabled="loading">
          +1 小时
        </button>
        <button class="btn primary" @click="adjustTime({ operation: 'ADD_HOURS', deltaHours: 6 })" :disabled="loading">
          +6 小时
        </button>
        <button class="btn accent" @click="adjustTime({ operation: 'NEXT_DAY' })" :disabled="loading">
          跨到次日 00:00（测试每日领豆/送礼重置）
        </button>
        <button class="btn accent" @click="adjustTime({ operation: 'NEXT_WEEK' })" :disabled="loading">
          跨到下周一 00:00
        </button>
        <button class="btn danger" @click="adjustTime({ operation: 'RESET' })" :disabled="loading">
          重置为系统时间
        </button>
      </div>

      <div class="custom-set">
        <label>指定目标逻辑时间：</label>
        <input type="datetime-local" v-model="customDateTime" class="dt-input" />
        <button class="btn" @click="setCustomTime" :disabled="loading || !customDateTime">应用指定时间</button>
      </div>

      <div v-if="lastSyncNodes.length > 0" class="sync-result">
        <h3>最近一次集群时间同步明细</h3>
        <table>
          <thead>
            <tr>
              <th>节点</th>
              <th>可达</th>
              <th>已应用</th>
              <th>节点偏移</th>
              <th>节点逻辑时间</th>
              <th>说明</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="n in lastSyncNodes" :key="`${n.nodeKind}-${n.nodeId}`">
              <td>{{ n.nodeKind }}{{ n.nodeId }}</td>
              <td><span :class="n.reachable ? 'ok' : 'bad'">{{ n.reachable ? '在线' : '失联' }}</span></td>
              <td><span :class="n.applied ? 'ok' : 'bad'">{{ n.applied ? '成功' : '拒绝/失败' }}</span></td>
              <td>{{ formatOffset(n.currentOffsetMillis) }}</td>
              <td>{{ n.currentGameTimeMillis > 0 ? formatTime(n.currentGameTimeMillis) : '-' }}</td>
              <td>{{ n.message }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 全集群节点状态 -->
    <section class="card">
      <div class="card-head">
        <h2>集群节点实时状态（Nacos + DaemonRpcService）</h2>
        <span class="badge">节点总数: {{ nodes.length }}</span>
      </div>
      <table>
        <thead>
          <tr>
            <th>进程</th>
            <th>内网 RPC</th>
            <th>对外端口</th>
            <th>状态</th>
            <th>节点逻辑时间</th>
            <th>偏移量</th>
            <th>堆内存</th>
            <th>CPU 核</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="node in nodes" :key="node.processName">
            <td><strong>{{ node.processName }}</strong></td>
            <td>{{ node.privateIp }}:{{ node.privateRpcPort }}</td>
            <td>{{ node.publicPort > 0 ? `${node.publicIp}:${node.publicPort}` : '-' }}</td>
            <td><span :class="node.reachable ? 'ok' : 'bad'">{{ node.reachable ? '健康' : node.error }}</span></td>
            <td>{{ node.gameTimeMillis > 0 ? formatTime(node.gameTimeMillis) : '-' }}</td>
            <td>{{ node.offsetMillis >= 0 ? formatOffset(node.offsetMillis) : '-' }}</td>
            <td>{{ node.usedMemoryMb }} / {{ node.maxMemoryMb }} MB</td>
            <td>{{ node.availableProcessors }}</td>
          </tr>
          <tr v-if="nodes.length === 0">
            <td colspan="8" class="empty">暂无节点数据，请确认 Insight 服务已启动</td>
          </tr>
        </tbody>
      </table>
    </section>

    <!-- Luban 全局配置查看与热重载 -->
    <section class="card">
      <div class="card-head">
        <h2>Luban 全局竖表配置（tbglobalconfig.json）</h2>
        <button class="btn primary" @click="reloadConfigs" :disabled="loading">全服热重载配置</button>
      </div>
      <div v-if="globalConfig" class="cfg-grid">
        <div v-for="(val, key) in globalConfig" :key="String(key)" class="cfg-item">
          <span class="cfg-key">{{ key }}</span>
          <span class="cfg-val">{{ val }}</span>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'

interface GameTimeResponse {
  systemTimeMillis: number
  gameTimeMillis: number
  offsetMillis: number
  dayKey: string
  timezone: string
}

interface UpdateGameTimeResponse {
  success: boolean
  message: string
  nodes: NodeTimeSyncResult[]
}

interface NodeConfigReloadResponse {
  nodeKind: string
  nodeId: number
  ok: boolean
  message: string
}

interface NodeTimeSyncResult {
  nodeKind: string
  nodeId: number
  reachable: boolean
  applied: boolean
  currentOffsetMillis: number
  currentGameTimeMillis: number
  message: string
}

interface ClusterNodeStatusResponse {
  nodeKind: string
  nodeId: number
  processName: string
  privateIp: string
  privateRpcPort: number
  publicIp: string
  publicPort: number
  reachable: boolean
  startInstant: number
  systemTimeMillis: number
  gameTimeMillis: number
  offsetMillis: number
  usedMemoryMb: number
  maxMemoryMb: number
  availableProcessors: number
  error: string
}

const apiBase = ref('')
const loading = ref(false)
const toast = ref('')
const toastError = ref(false)
const timeState = ref<GameTimeResponse | null>(null)
const nodes = ref<ClusterNodeStatusResponse[]>([])
const globalConfig = ref<Record<string, unknown> | null>(null)
const lastSyncNodes = ref<NodeTimeSyncResult[]>([])
const customDateTime = ref('')

const liveSystemMillis = ref(Date.now())
const liveGameMillis = ref(Date.now())
let sampleTick = performance.now()

function updateClockDisplay() {
  const sample = timeState.value
  if (sample) {
    const elapsed = performance.now() - sampleTick
    liveSystemMillis.value = sample.systemTimeMillis + elapsed
    liveGameMillis.value = sample.gameTimeMillis + elapsed
  }
}

let tickTimer: number | undefined

function showToast(msg: string, isError = false) {
  toast.value = msg
  toastError.value = isError
  window.setTimeout(() => {
    if (toast.value === msg) {
      toast.value = ''
    }
  }, 4000)
}

function endpoint(path: string): string {
  const base = apiBase.value.trim().replace(/\/+$/, '')
  return base ? `${base}${path}` : path
}

async function fetchTime() {
  const res = await fetch(endpoint('/api/game-time'))
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`)
  }
  const data = (await res.json()) as GameTimeResponse
  timeState.value = data
  sampleTick = performance.now()
  updateClockDisplay()
}

async function fetchNodes() {
  const res = await fetch(endpoint('/api/nodes'))
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`)
  }
  nodes.value = (await res.json()) as ClusterNodeStatusResponse[]
}

async function fetchGlobalConfig() {
  const res = await fetch(endpoint('/api/config/global'))
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`)
  }
  globalConfig.value = (await res.json()) as Record<string, unknown>
}

async function refreshAll() {
  loading.value = true
  try {
    await Promise.all([fetchTime(), fetchNodes(), fetchGlobalConfig()])
  } catch (err) {
    showToast(`拉取 Insight 数据失败: ${String(err)}`, true)
  } finally {
    loading.value = false
  }
}

async function adjustTime(payload: { operation: string; targetTimeMillis?: number; deltaHours?: number }) {
  loading.value = true
  try {
    const res = await fetch(endpoint('/api/game-time/update'), {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    })
    const timeUpdate = (await res.json()) as UpdateGameTimeResponse
    lastSyncNodes.value = timeUpdate.nodes || []
    showToast(timeUpdate.message || (timeUpdate.success ? '同步成功' : '同步失败'), !timeUpdate.success)
    await Promise.all([fetchTime(), fetchNodes()])
  } catch (err) {
    showToast(`调整时间失败: ${String(err)}`, true)
  } finally {
    loading.value = false
  }
}

async function setCustomTime() {
  if (!customDateTime.value) {
    return
  }
  const targetMillis = new Date(customDateTime.value).getTime()
  if (Number.isNaN(targetMillis)) {
    showToast('时间格式无效', true)
    return
  }
  await adjustTime({ operation: 'SET', targetTimeMillis: targetMillis })
}

async function reloadConfigs() {
  loading.value = true
  try {
    const res = await fetch(endpoint('/api/config/reload'), { method: 'POST' })
    if (!res.ok) {
      throw new Error(`HTTP ${res.status}`)
    }
    const nodeResults = (await res.json()) as NodeConfigReloadResponse[]
    const okCount = nodeResults.filter(node => node.ok).length
    showToast(`全服配置热重载完成：${okCount}/${nodeResults.length} 个节点成功`)
    await fetchGlobalConfig()
  } catch (err) {
    showToast(`配置热重载失败: ${String(err)}`, true)
  } finally {
    loading.value = false
  }
}

function formatTime(ms: number): string {
  if (!ms) {
    return '-'
  }
  const d = new Date(ms)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

function formatOffset(ms: number): string {
  if (ms < 0) {
    return '-'
  }
  const totalSec = Math.floor(ms / 1000)
  const days = Math.floor(totalSec / 86400)
  const hours = Math.floor((totalSec % 86400) / 3600)
  const mins = Math.floor((totalSec % 3600) / 60)
  const secs = totalSec % 60
  return `+${days}天 ${hours}时 ${mins}分 ${secs}秒`
}

onMounted(() => {
  refreshAll()
  tickTimer = window.setInterval(updateClockDisplay, 1000)
  document.addEventListener('visibilitychange', updateClockDisplay)
})

onUnmounted(() => {
  document.removeEventListener('visibilitychange', updateClockDisplay)
  if (tickTimer !== undefined) {
    clearInterval(tickTimer)
  }
})
</script>

<style scoped>
:global(body) {
  margin: 0;
  background: #0f172a;
  color: #e2e8f0;
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif;
}
.page {
  max-width: 1200px;
  margin: 0 auto;
  padding: 24px;
}
.topbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 16px;
  margin-bottom: 20px;
}
h1 {
  margin: 0;
  font-size: 24px;
}
.subtitle {
  margin: 4px 0 0;
  color: #94a3b8;
  font-size: 13px;
}
.actions {
  display: flex;
  gap: 10px;
  align-items: center;
}
.api-input, .dt-input {
  background: #1e293b;
  border: 1px solid #334155;
  color: #f8fafc;
  padding: 8px 12px;
  border-radius: 8px;
  font-size: 13px;
}
.api-input {
  width: 240px;
}
.card {
  background: #1e293b;
  border: 1px solid #334155;
  border-radius: 12px;
  padding: 20px;
  margin-bottom: 20px;
}
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
.card-head h2 {
  margin: 0;
  font-size: 17px;
}
.badge {
  background: #0f172a;
  border: 1px solid #475569;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
  color: #38bdf8;
}
.clock-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}
.clock-box {
  background: #0f172a;
  border: 1px solid #334155;
  border-radius: 10px;
  padding: 14px;
}
.clock-box.highlight {
  border-color: #38bdf8;
  box-shadow: 0 0 0 1px rgba(56, 189, 248, 0.25);
}
.clock-box .label {
  font-size: 12px;
  color: #94a3b8;
  margin-bottom: 6px;
}
.clock-box .value {
  font-size: 20px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.controls {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 14px;
}
.custom-set {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 13px;
  color: #cbd5e1;
}
.btn {
  background: #334155;
  color: #f8fafc;
  border: none;
  padding: 8px 14px;
  border-radius: 8px;
  cursor: pointer;
  font-size: 13px;
  font-weight: 500;
}
.btn:hover:not(:disabled) {
  filter: brightness(1.12);
}
.btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.btn.primary {
  background: #2563eb;
}
.btn.accent {
  background: #0891b2;
}
.btn.danger {
  background: #dc2626;
}
table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
th, td {
  text-align: left;
  padding: 10px 8px;
  border-bottom: 1px solid #334155;
}
th {
  color: #94a3b8;
  font-weight: 600;
}
.ok {
  color: #4ade80;
  font-weight: 600;
}
.bad {
  color: #f87171;
  font-weight: 600;
}
.empty {
  text-align: center;
  color: #64748b;
  padding: 24px;
}
.toast {
  background: #065f46;
  color: #ecfdf5;
  padding: 10px 14px;
  border-radius: 8px;
  margin-bottom: 16px;
  font-size: 13px;
}
.toast.err {
  background: #991b1b;
}
.sync-result {
  margin-top: 18px;
}
.sync-result h3 {
  font-size: 14px;
  margin: 0 0 8px;
  color: #94a3b8;
}
.cfg-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 10px;
}
.cfg-item {
  background: #0f172a;
  border: 1px solid #334155;
  border-radius: 8px;
  padding: 10px 12px;
  display: flex;
  justify-content: space-between;
  font-size: 13px;
}
.cfg-key {
  color: #94a3b8;
}
.cfg-val {
  color: #38bdf8;
  font-weight: 600;
}
</style>
