<template>
  <div class="fish-modal-mask" @click.self="$emit('close')">
    <div class="fish-modal-card guide-modal">
      <header class="modal-head">
        <div>
          <h3>深海鱼种图鉴与玩法说明</h3>
          <small>12 种卡通海底生态鱼 + 3 种特色机制鱼 · 尾刀独得 / Boss 伤害分红</small>
        </div>
        <button class="close-btn" @click="$emit('close')">✕</button>
      </header>

      <div class="rule-summary">
        <span>🎯 <b>纯血量制</b>：炮倍越高单发伤害越高，子弹碰壁最多反弹 5 次</span>
        <span>👑 <b>Boss 分红</b>：黄金巨鲨、紫晶章鱼王、深海蓝鲸采用 <b>40% 尾刀 + 60% 伤害占比分红</b></span>
        <span>⚡ <b>特技鱼</b>：闪电电鳗连锁电击 · 冰冻水母全场定身 5 秒 · 爆裂河豚范围爆破</span>
      </div>

      <div class="species-grid">
        <article v-for="sp in fishSpeciesList" :key="sp.speciesId" class="species-card" :class="{ boss: sp.isBoss, special: sp.specialType > 0 }">
          <div class="sp-head">
            <strong>{{ sp.name }}</strong>
            <span class="sp-tag" v-if="sp.specialType === 1">⚡ 连锁电击</span>
            <span class="sp-tag freeze" v-else-if="sp.specialType === 2">❄️ 冰冻 5s</span>
            <span class="sp-tag bomb" v-else-if="sp.specialType === 3">💥 范围爆破</span>
            <span class="sp-tag boss" v-else-if="sp.isBoss">👑 伤害分红</span>
            <span class="sp-tag normal" v-else>尾刀独得</span>
          </div>
          <div class="sp-stats">
            <span>基础血量 <b>{{ sp.baseHp }}</b></span>
            <span>基础奖豆 <b class="beans">{{ sp.baseRewardBeans }}</b></span>
          </div>
          <p>{{ sp.description }}</p>
        </article>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { fishSpeciesList } from '../../utils/fishArtCatalog'

defineEmits<{ close: [] }>()
</script>

<style scoped>
.fish-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(5, 22, 34, 0.78);
  display: grid;
  place-items: center;
  z-index: 950;
  backdrop-filter: blur(4px);
}
.guide-modal {
  width: min(860px, 95vw);
  max-height: 86vh;
  overflow-y: auto;
  background: linear-gradient(160deg, #0b2d3d, #071b27);
  border: 1px solid rgba(103, 232, 249, 0.45);
  border-radius: 16px;
  padding: 20px 22px;
  color: #e0f2fe;
}
.modal-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  margin-bottom: 12px;
}
.modal-head h3 {
  margin: 0;
  color: #fef08a;
}
.modal-head small {
  color: #93c5fd;
  font-size: 12px;
}
.close-btn {
  background: rgba(15, 23, 42, 0.5);
  color: #e2e8f0;
  border: 1px solid rgba(148, 163, 184, 0.4);
  border-radius: 8px;
  width: 32px;
  height: 32px;
  cursor: pointer;
}
.rule-summary {
  display: grid;
  gap: 6px;
  background: rgba(8, 47, 73, 0.65);
  border: 1px solid rgba(56, 189, 248, 0.25);
  border-radius: 10px;
  padding: 10px 14px;
  font-size: 12px;
  color: #bae6fd;
  margin-bottom: 14px;
}
.species-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.species-card {
  background: rgba(15, 45, 64, 0.72);
  border: 1px solid rgba(56, 189, 248, 0.28);
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.species-card.boss {
  border-color: rgba(250, 204, 21, 0.62);
  background: rgba(54, 42, 18, 0.52);
}
.species-card.special {
  border-color: rgba(167, 139, 250, 0.6);
  background: rgba(30, 34, 68, 0.6);
}
.sp-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
}
.sp-tag {
  font-size: 10px;
  padding: 2px 6px;
  border-radius: 999px;
  background: rgba(56, 189, 248, 0.22);
  color: #7dd3fc;
}
.sp-tag.boss {
  background: rgba(250, 204, 21, 0.24);
  color: #fde047;
}
.sp-tag.freeze {
  background: rgba(125, 211, 252, 0.28);
  color: #e0f2fe;
}
.sp-tag.bomb {
  background: rgba(244, 63, 94, 0.26);
  color: #fda4af;
}
.sp-tag.normal {
  background: rgba(45, 212, 191, 0.16);
  color: #99f6e4;
}
.sp-stats {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #cbd5e1;
}
.sp-stats b.beans {
  color: #fde047;
}
.species-card p {
  margin: 0;
  font-size: 11px;
  line-height: 1.45;
  color: #94a3b8;
}
@media (max-width: 720px) {
  .species-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
