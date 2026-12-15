<template>
  <main class="game-scene login-scene">
    <header class="top"><button class="scene-btn" @click="settings = true">连接设置</button></header>
    <div class="cover">
      <div class="wordmark"><h1>松间弈</h1><span class="seal">五子棋</span></div>
      <div class="rule" aria-hidden="true">◆</div>
      <form v-if="store.stage === 'login'" class="entry" @submit.prevent="store.loginAccount(loginName)">
        <label for="account">棋手账号</label>
        <input id="account" v-model="loginName" class="field" placeholder="输入账号名" autocomplete="username" maxlength="32" />
        <button class="gold-action" :disabled="store.connecting">{{ store.connecting ? '连接中…' : '登录账号' }}</button>
      </form>
      <div v-else class="entry">
        <div class="account-line">{{ store.lastLoginName }} <button class="link" @click="store.resetToLogin()">切换账号</button></div>
        <button class="sector-row" @click="choosing = true"><span><i></i>{{ selected?.sectorName || '读取区服中…' }}</span><small>选择区服　›</small></button>
        <button class="gold-action" :disabled="!selected?.sectorId" @click="selected?.sectorId && store.enterSector(selected.sectorId)">进入游戏</button>
      </div>
    </div>
    <GameDialog v-if="settings" title="连接设置" compact @close="settings = false">
      <form class="settings-form" @submit.prevent="settings = false">
        <input v-model.trim="store.portalUrl" class="input" aria-label="Portal 地址" placeholder="http://127.0.0.1:20000" />
        <button class="btn primary">完成</button>
      </form>
    </GameDialog>
    <GameDialog v-if="choosing" title="选择王国区服（每账号一角色）" compact @close="choosing = false">
      <button v-for="sector in store.sectors" :key="sector.sectorId || 0" class="sector-row" @click="selectedId = sector.sectorId || 0; choosing = false">
        <span><i></i>{{ sector.sectorName }}<em v-if="sector.hasRole" style="margin-left:6px;color:#fcd34d;font-style:normal;font-size:12px;">[已有角色]</em></span>
        <small>{{ selected?.sectorId === sector.sectorId ? '已选择' : sector.allowMigrateIn ? '开放' : '选择' }}</small>
      </button>
    </GameDialog>
  </main>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import GameDialog from './GameDialog.vue'
import { useGameStore } from '../stores/gameStore'
const store = useGameStore()
const loginName = ref(store.lastLoginName)
const settings = ref(false), choosing = ref(false), selectedId = ref(0)
const selected = computed(() => store.sectors.find(s => s.sectorId === selectedId.value) || store.sectors[0])
</script>
<style scoped>
.login-scene { background-image:url('../assets/game/login.webp'); display:grid; place-items:center; padding:70px 20px; }
.top { position:absolute; inset:22px 3vw auto; display:flex; justify-content:flex-end; align-items:center; }
.login-scene::before { background:radial-gradient(ellipse at 50% 49%,#0b2229c9 0%,#0c202a96 21%,#0e24303d 48%,transparent 72%),linear-gradient(0deg,#101f254d,transparent 30%); }
.cover { width:min(354px,90vw); text-align:center; text-shadow:0 2px 12px #071616; }
.wordmark { display:inline-flex; justify-content:center; align-items:center; position:relative; }
.wordmark .seal { position:absolute; left:100%; margin-left:5px; }
h1 { font: 600 clamp(68px,6.4vw,94px)/1.12 var(--display); margin:0; white-space:nowrap; letter-spacing:.09em; text-indent:.09em; color:#fff0cb; }
.rule { display:flex; align-items:center; gap:11px; color:#ebc681; font-size:8px; margin:21px 0 26px; }
.rule::before,.rule::after {content:'';height:1px;background:linear-gradient(90deg,#ad955e,transparent);flex:1}.rule::before {transform:rotate(180deg)}
.entry,.settings-form { display:grid;gap:14px; }.entry label,.account-line { font-size:14px;color:#efe5c9; }
.field,.sector-row { border:1px solid #b99f68a1;background:#12252bcf;color:#fff5d9;padding:12px 15px;border-radius:3px; }
.field {font-size:16px;min-width:0;text-align:center;}.field::placeholder {color:#b9c6ba}.gold-action {margin:6px 4px; }
.sector-row,.account-line { display:flex;align-items:center;justify-content:space-between; }.sector-row {width:100%;}.sector-row small {color:#c5d4c7;}
.sector-row i {display:inline-block;width:7px;height:7px;border-radius:50%;background:#85d6a5;margin-right:9px;}
.link {padding:4px 0;background:none;border:0;border-bottom:1px solid #bfad87;color:#efdfbb;}
@media(max-width:650px){.login-scene{background-position:66% center}.cover{width:min(310px,86vw)}.wordmark .seal{position:static;transform:none;margin-left:4px}}
</style>
