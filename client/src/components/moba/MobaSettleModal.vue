<template>
  <div class="settle-mask">
    <div class="settle-card">
      <header class="settle-header" :class="isVictory ? 'win' : 'lose'">
        <div>
          <span class="result-word">{{ isVictory ? 'VICTORY · 胜利' : 'DEFEAT · 败北' }}</span>
          <p class="sub-line">
            {{ modeText }} · {{ reasonText }} · 对局时长 {{ durationText }} · 共 {{ data.totalFrames ?? 0 }} 逻辑帧
          </p>
        </div>
        <div class="settle-actions">
          <button v-if="data.replayId && String(data.replayId) !== '0'" class="btn primary" @click="onReplay">
            立即 3D 回放
          </button>
          <button class="btn success" @click="moba.exitMobaToLobby()">返回大厅</button>
        </div>
      </header>

      <div class="teams-grid">
        <section v-for="teamId in [1, 2]" :key="teamId" class="team-block" :class="teamId === 1 ? 'blue' : 'red'">
          <div class="team-title">
            <strong>{{ teamId === 1 ? '蓝方阵营' : '红方阵营' }}</strong>
            <span class="win-tag" v-if="data.winnerTeam === teamId">胜方</span>
          </div>

          <table class="settle-table">
            <thead>
              <tr>
                <th>英雄 / 玩家</th>
                <th>K / D / A</th>
                <th>补刀</th>
                <th>英雄伤害</th>
                <th>推塔</th>
                <th>装备</th>
                <th>结算</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="row in teamRows(teamId)"
                :key="row.seat ?? 0"
                :class="{ self: String(row.playerId) === gameStore.myPlayerId }"
              >
                <td class="hero-cell">
                  <span
                    class="h-icon"
                    :style="{ background: getHeroDef(row.heroId || 101).primaryColor }"
                  >
                    {{ getHeroDef(row.heroId || 101).name.slice(0, 1) }}
                  </span>
                  <div>
                    <div class="name-line">
                      <b>{{ getHeroDef(row.heroId || 101).name }}</b>
                      <small>Lv.{{ row.heroLevel ?? 1 }}</small>
                      <span v-if="row.isMvp" class="mvp-badge">MVP</span>
                    </div>
                    <small class="nick">{{ row.nickname }}<template v-if="row.isBot"> [AI]</template></small>
                  </div>
                </td>
                <td class="num">{{ statOf(row).kills }} / {{ statOf(row).deaths }} / {{ statOf(row).assists }}</td>
                <td class="num">{{ statOf(row).creepScore }}</td>
                <td class="num">{{ statOf(row).heroDamage }}</td>
                <td class="num">{{ statOf(row).towersDestroyed }}</td>
                <td class="items-td">
                  <div class="items-cell">
                    <span
                      v-for="(itemId, idx) in statOf(row).items.slice(0, 6)"
                      :key="idx"
                      class="item-chip"
                      :title="getItemDef(itemId)?.name || ''"
                    >
                      {{ (getItemDef(itemId)?.name || '装').slice(0, 2) }}
                    </span>
                    <small v-if="!statOf(row).items.length" class="ai-muted">—</small>
                  </div>
                </td>
                <td class="delta-td">
                  <div class="delta-cell">
                    <template v-if="!row.isBot">
                      <span :class="Number(row.beansDelta ?? 0) >= 0 ? 'pos' : 'neg'">
                        {{ fmtDelta(Number(row.beansDelta ?? 0)) }}豆
                      </span>
                      <span :class="Number(row.scoreDelta ?? 0) >= 0 ? 'pos' : 'neg'">
                        {{ fmtDelta(Number(row.scoreDelta ?? 0)) }}分
                      </span>
                    </template>
                    <small v-else class="ai-muted">AI</small>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </section>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import { getHeroDef, getItemDef } from '../../moba/sim/MobaConfigData'
import { useGameStore } from '../../stores/gameStore'
import { useMobaStore } from '../../stores/mobaStore'

const props = defineProps<{
  data: ProtoView<proto.IMobaGameOverPush>
}>()

const emit = defineEmits<{ openReplay: [replayId: string] }>()

const gameStore = useGameStore()
const moba = useMobaStore()

const isVictory = computed(() => props.data.winnerTeam === moba.myTeam)

const modeText = computed(() => {
  switch (props.data.modeType) {
    case proto.MobaModeType.MobaModeBot:
      return '快速人机'
    case proto.MobaModeType.MobaModeCustom:
      return '好友约战'
    case proto.MobaModeType.MobaModePvpMatch:
      return '5v5 真人匹配'
    default:
      return '英雄峡谷'
  }
})

const reasonText = computed(() => {
  switch (props.data.endReason) {
    case proto.MobaEndReason.MobaEndNexusDestroyed:
      return props.data.winnerTeam === 1 ? '红方水晶枢纽已被摧毁' : '蓝方水晶枢纽已被摧毁'
    case proto.MobaEndReason.MobaEndSurrender:
      return '投降 / 认输结束'
    case proto.MobaEndReason.MobaEndTimeoutForce:
      return '25 分钟到达强制裁决'
    case proto.MobaEndReason.MobaEndAllOffline:
      return '全员离线中止'
    default:
      return '对局结束'
  }
})

const durationText = computed(() => {
  const sec = Math.max(0, Number(props.data.durationSec ?? 0))
  const m = Math.floor(sec / 60)
  const s = sec % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
})

function teamRows(teamId: number) {
  return (props.data.settleList ?? []).filter((r) => Number(r.team) === teamId)
}

const localStatsBySeat = computed(() => {
  const map = new Map<number, ReturnType<NonNullable<typeof moba.simulation>['getBattleStats']>[number]>()
  if (moba.simulation) {
    for (const s of moba.simulation.getBattleStats()) {
      map.set(s.seat, s)
    }
  }
  return map
})

function statOf(row: ProtoView<proto.IMobaPlayerSettleInfo>) {
  const hasServerStats =
    (row.kills ?? 0) + (row.deaths ?? 0) + (row.assists ?? 0) + (row.creepScore ?? 0) + (row.heroDamage ?? 0) > 0 ||
    (row.items?.length ?? 0) > 0
  if (hasServerStats) {
    return {
      kills: row.kills ?? 0,
      deaths: row.deaths ?? 0,
      assists: row.assists ?? 0,
      creepScore: row.creepScore ?? 0,
      heroDamage: row.heroDamage ?? 0,
      towersDestroyed: row.towersDestroyed ?? 0,
      items: row.items ?? [],
    }
  }
  const local = localStatsBySeat.value.get(Number(row.seat ?? -1))
  return {
    kills: local?.kills ?? 0,
    deaths: local?.deaths ?? 0,
    assists: local?.assists ?? 0,
    creepScore: local?.creepScore ?? 0,
    heroDamage: local?.heroDamage ?? 0,
    towersDestroyed: local?.towersDestroyed ?? 0,
    items: local?.items ?? [],
  }
}

function fmtDelta(v: number): string {
  return (v >= 0 ? '+' : '') + String(v)
}

function onReplay() {
  if (!props.data.replayId) return
  emit('openReplay', String(props.data.replayId))
}
</script>

<style scoped>
.settle-mask {
  position: fixed;
  inset: 0;
  z-index: 920;
  background: rgba(4, 10, 18, 0.84);
  backdrop-filter: blur(6px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 18px;
}
.settle-card {
  width: 1120px;
  max-width: 98vw;
  max-height: 92vh;
  overflow-y: auto;
  background: #0f172a;
  border: 1px solid rgba(148, 163, 184, 0.35);
  border-radius: 14px;
  box-shadow: 0 20px 56px rgba(0, 0, 0, 0.72);
  color: #f1f5f9;
}
.settle-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding: 18px 22px;
  border-bottom: 1px solid rgba(148, 163, 184, 0.25);
}
.settle-header.win {
  background: linear-gradient(90deg, rgba(14, 116, 144, 0.45), rgba(15, 23, 42, 0.95));
}
.settle-header.lose {
  background: linear-gradient(90deg, rgba(153, 27, 27, 0.45), rgba(15, 23, 42, 0.95));
}
.result-word {
  font-size: 26px;
  font-weight: 800;
  letter-spacing: 0.08em;
  color: #fef3c7;
}
.sub-line {
  margin: 4px 0 0;
  font-size: 13px;
  color: #cbd5e1;
}
.settle-actions {
  display: flex;
  gap: 10px;
}
.teams-grid {
  display: grid;
  gap: 16px;
  padding: 16px 20px 20px;
}
.team-block {
  border-radius: 10px;
  border: 1px solid rgba(148, 163, 184, 0.25);
  overflow: hidden;
  background: rgba(15, 23, 42, 0.7);
}
.team-block.blue {
  border-color: rgba(56, 189, 248, 0.45);
}
.team-block.red {
  border-color: rgba(248, 113, 113, 0.45);
}
.team-title {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 14px;
  background: rgba(30, 41, 59, 0.8);
  font-size: 14px;
}
.team-block.blue .team-title strong {
  color: #38bdf8;
}
.team-block.red .team-title strong {
  color: #f87171;
}
.win-tag {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(250, 204, 21, 0.22);
  color: #fde047;
}
.settle-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}
.settle-table th {
  text-align: left;
  padding: 8px 10px;
  color: #94a3b8;
  border-bottom: 1px solid rgba(148, 163, 184, 0.2);
}
.settle-table td {
  padding: 8px 10px;
  border-bottom: 1px solid rgba(148, 163, 184, 0.12);
}
.settle-table tr.self {
  background: rgba(251, 191, 36, 0.12);
}
.hero-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}
.h-icon {
  width: 30px;
  height: 30px;
  border-radius: 7px;
  display: grid;
  place-items: center;
  font-weight: 700;
  color: #fff;
  flex-shrink: 0;
}
.name-line {
  display: flex;
  align-items: center;
  gap: 6px;
}
.mvp-badge {
  background: linear-gradient(90deg, #f59e0b, #fde047);
  color: #1e293b;
  font-weight: 800;
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 4px;
}
.nick {
  color: #94a3b8;
}
.num {
  font-variant-numeric: tabular-nums;
}
.items-cell {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.item-chip {
  font-size: 10px;
  padding: 2px 5px;
  border-radius: 4px;
  background: #1e293b;
  border: 1px solid #475569;
  color: #e2e8f0;
}
.delta-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-variant-numeric: tabular-nums;
}
.pos {
  color: #4ade80;
}
.neg {
  color: #f87171;
}
.ai-muted {
  color: #64748b;
}
</style>
