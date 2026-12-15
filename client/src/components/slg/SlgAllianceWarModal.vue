<template>
  <div class="slg-modal-mask" @click.self="emit('close')">
    <div class="slg-modal">
      <header class="slg-modal-head">
        <h3>🏰 联盟战争、集结与帝国王座</h3>
        <button class="close-btn" @click="emit('close')">✕</button>
      </header>

      <nav class="tab-bar">
        <button :class="{ active: tab === 'rally' }" @click="tab = 'rally'; slg.requestRallies()">⚔ 联盟集结</button>
        <button :class="{ active: tab === 'help' }" @click="tab = 'help'; slg.requestGuildHelps()">🤝 联盟互助</button>
        <button :class="{ active: tab === 'tech' }" @click="tab = 'tech'">🔬 联盟科技</button>
        <button :class="{ active: tab === 'wonder' }" @click="tab = 'wonder'; slg.requestWonderInfo(0)">👑 王座与关隘</button>
      </nav>

      <div class="modal-body">
        <!-- 联盟集结 -->
        <div v-if="tab === 'rally'">
          <div v-if="!slg.activeRallies.length" class="empty">当前暂无进行中的联盟集结（点击地图上的精英巨龙或敌城可发起集结）</div>
          <div v-for="r in slg.activeRallies" :key="String(r.rallyId)" class="row-card">
            <div>
              <strong>{{ r.leaderName }} 发起集结 → {{ r.targetName }} ({{ r.targetX }},{{ r.targetY }})</strong>
              <small>兵力 {{ r.totalTroops ?? 0 }} / {{ r.maxTroops ?? 0 }} · 成员 {{ r.members?.length ?? 0 }} 人</small>
            </div>
            <button class="gold-btn" @click="emit('join-rally', Number(r.rallyId))">派兵驰援</button>
          </div>
        </div>

        <!-- 联盟互助 -->
        <div v-else-if="tab === 'help'">
          <div class="help-bar">
            <span>待帮助盟友队列：<strong>{{ slg.guildHelps.length }}</strong></span>
            <button class="gold-btn" :disabled="!slg.guildHelps.length" @click="slg.clickGuildHelp(false)">🤝 一键帮助全部盟友</button>
          </div>
          <div v-if="!slg.guildHelps.length" class="empty">暂无待帮助的盟友队列</div>
          <div v-for="h in slg.guildHelps" :key="h.helpId || ''" class="row-card">
            <div>
              <strong>{{ h.nickname }}</strong>
              <small>队列类型 #{{ h.queueType }} · 已助 {{ h.helpCount }}/{{ h.maxHelpCount }}</small>
            </div>
          </div>
        </div>

        <!-- 联盟科技 -->
        <div v-else-if="tab === 'tech'">
          <div v-for="t in allianceTechs" :key="t.id" class="row-card">
            <div>
              <strong>{{ t.name }}（Lv.{{ slg.guildTechLevels[String(t.id)] ?? 0 }}）</strong>
              <small>{{ t.desc }} · 经验 {{ slg.guildTechExp[String(t.id)] ?? 0 }}</small>
            </div>
            <button class="gold-btn" @click="slg.donateGuildTech(t.id, 1001)">捐献资源</button>
          </div>
        </div>

        <!-- 王座与关隘 -->
        <div v-else>
          <div v-if="slg.wonderInfo" class="wonder-card">
            <div>
              <strong>👑 帝国王座霸主：{{ slg.wonderInfo.kingNickname || '虚位以待（中立守军）' }}</strong>
              <small>占领联盟：{{ slg.wonderInfo.kingGuildName || '无' }}</small>
            </div>
            <button class="gold-btn" @click="slg.jumpCameraTo(300, 300, 1.0); emit('close')">定位王座</button>
          </div>
          <div class="node-list">
            <div v-for="n in slg.wonderInfo?.nodes ?? []" :key="String(n.objId)" class="row-card">
              <div>
                <strong>{{ n.name }} ({{ n.x }},{{ n.y }})</strong>
                <small>归属联盟：{{ n.ownerGuildName || '中立守军' }}</small>
              </div>
              <button class="btn-outline" @click="slg.jumpCameraTo(Number(n.x), Number(n.y), 1.05); emit('close')">前往</button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useSlgStore } from '../../stores/slgStore'

const emit = defineEmits<{ close: []; 'join-rally': [rallyId: number] }>()
const slg = useSlgStore()
const tab = ref<'rally' | 'help' | 'tech' | 'wonder'>('rally')

const allianceTechs = [
  { id: 301, name: '联盟征伐战鼓', desc: '全体盟友部队攻击力 +3%/级' },
  { id: 302, name: '领地扩张旗帜', desc: '联盟领地与集结兵力上限 +5%/级' },
  { id: 303, name: '帝国贸易驿站', desc: '全体盟友大地图采集与行军加速 +4%/级' },
]

onMounted(() => {
  slg.requestRallies()
  slg.requestGuildHelps()
  slg.requestWonderInfo(0)
})
</script>

<style scoped>
.slg-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(8, 13, 22, 0.78);
  display: grid;
  place-items: center;
  z-index: 600;
}
.slg-modal {
  width: min(640px, 95vw);
  max-height: 84vh;
  display: flex;
  flex-direction: column;
  background: linear-gradient(180deg, #221c16, #141210);
  border: 2px solid #c59b47;
  border-radius: 14px;
  color: #fef3c7;
  overflow: hidden;
}
.slg-modal-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 13px 18px;
  background: linear-gradient(90deg, #3b2a19, #241b12);
  border-bottom: 1px solid rgba(197, 155, 71, 0.45);
}
.slg-modal-head h3 {
  margin: 0;
  font-size: 16px;
}
.close-btn {
  background: none;
  border: none;
  color: #fcd34d;
  font-size: 18px;
  cursor: pointer;
}
.tab-bar {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  background: rgba(0, 0, 0, 0.35);
  border-bottom: 1px solid rgba(197, 155, 71, 0.3);
}
.tab-bar button {
  padding: 10px 8px;
  background: none;
  border: none;
  color: #cbd5e1;
  cursor: pointer;
  font-size: 13px;
}
.tab-bar button.active {
  background: rgba(217, 179, 98, 0.2);
  color: #fcd34d;
  font-weight: 700;
  border-bottom: 2px solid #fbbf24;
}
.modal-body {
  padding: 14px 18px;
  overflow-y: auto;
}
.help-bar, .wonder-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: rgba(217, 179, 98, 0.14);
  border: 1px solid rgba(217, 179, 98, 0.4);
  border-radius: 10px;
  padding: 10px 12px;
  margin-bottom: 12px;
}
.wonder-card small {
  display: block;
  color: #cbd5e1;
  margin-top: 2px;
}
.row-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.08);
  margin-bottom: 8px;
}
.row-card small {
  display: block;
  color: #94a3b8;
  margin-top: 2px;
}
.empty {
  text-align: center;
  color: #94a3b8;
  padding: 28px 0;
  font-size: 13px;
}
.gold-btn {
  background: linear-gradient(180deg, #eab308, #b45309);
  color: #1c130a;
  font-weight: 700;
  border: 1px solid #fef08a;
  border-radius: 8px;
  padding: 6px 12px;
  cursor: pointer;
}
.gold-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.btn-outline {
  background: rgba(56, 189, 248, 0.16);
  border: 1px solid rgba(56, 189, 248, 0.5);
  color: #bae6fd;
  border-radius: 8px;
  padding: 6px 12px;
  cursor: pointer;
}
</style>
