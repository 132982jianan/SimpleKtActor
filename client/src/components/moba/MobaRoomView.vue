<template>
  <!-- 阶段分发：约战备战厅 -> 25s 盲选 -> 15s 加载 -> 3D 英雄峡谷实况 -->
  <MobaCustomLobbyView v-if="moba.phase === 'custom_lobby'" />
  <MobaHeroSelectView v-else-if="moba.phase === 'hero_select'" />
  <MobaLoadingView v-else-if="moba.phase === 'loading'" />

  <div v-else class="moba-battle-root" @contextmenu.prevent>
    <!-- 3D Three.js 全屏画布（左键/中键拖拽平移地图，右键/轻点移动攻击，滚轮缩放视野） -->
    <div
      ref="canvasHost"
      class="three-viewport"
      :class="{
        'attack-cursor': attackMoveArmed,
        'panning-cursor': isPanningMap,
        'dead-grayscale': myHero && !myHero.alive && !moba.gameOverData,
      }"
      @mousedown="onCanvasMouseDown"
      @mousemove="onCanvasMouseMove"
      @mouseup="onCanvasMouseUp"
      @mouseleave="onCanvasMouseLeave"
      @wheel.prevent="onWheel"
    ></div>

    <!-- 屏幕投影血条与伤害飘字层 -->
    <div class="proj-overlay">
      <div
        v-for="bar in hpBars"
        :key="bar.id"
        class="unit-hp-bar"
        :class="{ hero: bar.isHero, self: bar.isSelf, turret: bar.isTurret, minion: bar.isMinion, 'big-minion': bar.isBigMinion }"
        :style="{ left: `${bar.screenX}px`, top: `${bar.screenY}px` }"
      >
        <!-- 英雄专属 Buff / Debuff 层数与控制状态标记（诺手 1~5 层流血/血怒、劫死亡印记、安妮嗜火、眩晕/沉默/禁锢/双连射等） -->
        <div
          v-if="bar.isHero && ((bar.bleedStacks ?? 0) > 0 || bar.hasDeathMark || (bar.annieStacks ?? 0) > 0 || bar.noxianMight || bar.statusTag)"
          class="buff-badges"
        >
          <span v-if="bar.statusTag" class="buff-pill status">{{ bar.statusTag }}</span>
          <span v-if="(bar.bleedStacks ?? 0) > 0" class="buff-pill bleed" :class="{ full: (bar.bleedStacks ?? 0) >= 5 }">
            <i v-for="n in 5" :key="n" class="blood-pip" :class="{ on: n <= (bar.bleedStacks ?? 0) }"></i>
            <b>{{ (bar.bleedStacks ?? 0) >= 5 ? '血怒 5' : `流血 ${bar.bleedStacks}` }}</b>
          </span>
          <span v-if="bar.noxianMight" class="buff-pill might">⚔ 血怒+30%攻</span>
          <span v-if="bar.hasDeathMark" class="buff-pill mark">☠ 死亡印记</span>
          <span v-if="(bar.annieStacks ?? 0) > 0" class="buff-pill annie" :class="{ ready: (bar.annieStacks ?? 0) >= 3 }">
            {{ (bar.annieStacks ?? 0) >= 3 ? '🔥 眩晕就绪' : `🔥 ${bar.annieStacks}/3` }}
          </span>
        </div>
        <!-- 水晶枢纽双门牙塔保护提示 -->
        <div v-if="bar.isTurret && bar.statusTag" class="buff-badges">
          <span class="buff-pill status">{{ bar.statusTag }}</span>
        </div>
        <div v-if="bar.isHero" class="unit-name">{{ bar.label }}</div>
        <div class="bar-row">
          <span v-if="bar.isHero" class="lv-chip">{{ bar.level }}</span>
          <div class="hp-shell">
            <div
              class="hp-fill"
              :class="bar.isSelf ? 'self-hp' : bar.team === moba.myTeam ? 'ally-hp' : bar.team === 0 ? 'neutral-hp' : 'enemy-hp'"
              :style="{ width: `${bar.hpPct}%` }"
            ></div>
            <div v-if="bar.shieldPct > 0" class="shield-fill" :style="{ width: `${bar.shieldPct}%` }"></div>
          </div>
        </div>
        <div v-if="bar.isHero" class="mp-shell">
          <div class="mp-fill" :style="{ width: `${bar.mpPct}%` }"></div>
        </div>
      </div>

      <div
        v-for="ft in floatTexts"
        :key="ft.id"
        class="float-text"
        :class="ft.emphasis"
        :style="{
          left: `${ft.screenX}px`,
          top: `${ft.screenY}px`,
          color: ft.color,
          opacity: ft.opacity,
        }"
      >
        {{ ft.text }}
      </div>
    </div>

    <!-- 顶部计分与状态栏 -->
    <header class="top-hud">
      <div class="hud-team blue">
        <span class="label">蓝方</span>
        <strong>{{ hudState.blueKills }}</strong>
        <small>塔 {{ hudState.blueTowersLeft }}</small>
      </div>

      <div class="hud-center">
        <div class="match-clock">{{ matchClockText }}</div>
        <div class="epic-timers">
          <span>小龙: {{ hudState.dragonText }}</span>
          <span>男爵: {{ hudState.baronText }}</span>
        </div>
      </div>

      <div class="hud-team red">
        <small>塔 {{ hudState.redTowersLeft }}</small>
        <strong>{{ hudState.redKills }}</strong>
        <span class="label">红方</span>
      </div>

      <div class="hud-right-tools">
        <span class="sync-badge" :class="{ desync: moba.desyncDetected }">
          {{ moba.desyncDetected ? '状态校验预警' : `20Hz 同步 · #${moba.currentFrameIndex}` }}
        </span>
        <button class="btn sm" @click="toggleCameraLock">
          {{ cameraLocked ? '锁屏 (Y)' : '自由视角 (Y)' }}
        </button>
        <button class="btn danger sm" @click="onSurrenderClick">
          {{ moba.modeType === proto.MobaModeType.MobaModeBot ? '认输结束' : '发起投降' }}
        </button>
      </div>
    </header>

    <!-- 击杀 / 推塔 / 大小龙横幅 -->
    <div v-if="bannerText" class="event-banner" :class="{ blue: bannerTeam === 1, red: bannerTeam === 2 }">
      {{ bannerText }}
    </div>

    <!-- 投降表决浮窗 -->
    <aside v-if="moba.surrenderState && !moba.surrenderState.finished" class="surrender-card">
      <div class="sr-title">队友发起了投降表决</div>
      <div class="sr-progress">
        赞成 {{ moba.surrenderState.agreeCount }} / 需 {{ moba.surrenderState.requiredAgree }} 票（反对 {{ moba.surrenderState.rejectCount }}）
      </div>
      <div class="sr-btns">
        <button class="btn danger sm" @click="moba.sendSurrender(true)">同意投降</button>
        <button class="btn sm" @click="moba.sendSurrender(false)">继续战斗</button>
      </div>
    </aside>

    <!-- 左下角双频道聊天面板（队内 ChatTeam / 全员 ChatRoom） -->
    <aside class="battle-chat">
      <div class="bc-tabs">
        <button :class="{ active: chatTab === 'team' }" @click="chatTab = 'team'">队内频道</button>
        <button :class="{ active: chatTab === 'all' }" @click="chatTab = 'all'">全场频道</button>
      </div>
      <div class="bc-list">
        <div v-for="(msg, i) in activeChatList" :key="i" class="bc-line">
          <b :class="chatTab === 'team' ? 'team-c' : 'all-c'">{{ msg.senderName }}：</b>
          <span>{{ msg.content }}</span>
        </div>
      </div>
      <div class="bc-input">
        <input
          v-model.trim="chatInput"
          class="input"
          placeholder="回车发送消息..."
          @keydown.stop
          @keyup.enter="sendBattleChat"
        />
        <button class="btn primary sm" @click="sendBattleChat">发</button>
      </div>
    </aside>

    <!-- 英雄阵亡屏幕中央复活倒计时 + 承伤来源明细（死亡回放，不遮挡商店购买与拖拽观战操作） -->
    <div v-if="myHero && !myHero.alive && !moba.gameOverData" class="death-respawn-overlay">
      <div class="death-panel">
        <div class="death-badge">
          <span class="death-title">已阵亡 · 等待复活</span>
          <strong class="death-sec">{{ Math.max(1, Math.ceil(myHero.respawnTimerMs / 1000)) }}<em>s</em></strong>
          <small>阵亡期间可按 P 键在泉水商店提前购装，或拖拽地图观察战况</small>
        </div>

        <div v-if="myHero.lastDeathRecap && myHero.lastDeathRecap.length > 0" class="death-recap-card">
          <div class="dr-head">
            <span>⚔ 死亡承伤明细</span>
            <small>
              {{ (myHero.lastDeathDurationMs / 1000).toFixed(1) }} 秒内共承受
              <b>{{ myHero.lastDeathTotalDmg }}</b> 点伤害
            </small>
          </div>
          <div class="dr-list">
            <div v-for="item in myHero.lastDeathRecap" :key="item.sourceKey" class="dr-row">
              <div class="dr-top">
                <div class="dr-name">
                  <span class="dr-kind" :class="item.sourceKind">
                    {{
                      item.sourceKind === 'hero'
                        ? '英雄'
                        : item.sourceKind === 'turret'
                          ? '防御塔'
                          : item.sourceKind === 'jungle'
                            ? '野怪'
                            : '小兵'
                    }}
                  </span>
                  <strong>{{ item.sourceName }}</strong>
                  <span v-if="item.isKiller" class="dr-killer-tag">致命击杀</span>
                </div>
                <div class="dr-num">
                  <b>{{ item.totalDmg }}</b>
                  <small>
                    ({{ Math.max(1, Math.round((item.totalDmg / Math.max(1, myHero.lastDeathTotalDmg)) * 100)) }}%)
                  </small>
                </div>
              </div>
              <div class="dr-bar">
                <div
                  v-if="item.physicalDmg > 0"
                  class="dr-seg phys"
                  :style="{ width: `${(item.physicalDmg / Math.max(1, myHero.lastDeathTotalDmg)) * 100}%` }"
                ></div>
                <div
                  v-if="item.magicDmg > 0"
                  class="dr-seg magic"
                  :style="{ width: `${(item.magicDmg / Math.max(1, myHero.lastDeathTotalDmg)) * 100}%` }"
                ></div>
                <div
                  v-if="item.trueDmg > 0"
                  class="dr-seg true"
                  :style="{ width: `${(item.trueDmg / Math.max(1, myHero.lastDeathTotalDmg)) * 100}%` }"
                ></div>
              </div>
              <div class="dr-breakdown">
                <span v-if="item.physicalDmg > 0" class="c-phys">物理 {{ item.physicalDmg }}</span>
                <span v-if="item.magicDmg > 0" class="c-magic">法术 {{ item.magicDmg }}</span>
                <span v-if="item.trueDmg > 0" class="c-true">真实 {{ item.trueDmg }}</span>
              </div>
            </div>
          </div>
          <div class="dr-legend">
            <span><i class="dot phys"></i>物理伤害</span>
            <span><i class="dot magic"></i>法术伤害</span>
            <span><i class="dot true"></i>真实伤害</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 回城 4 秒居中动态引导进度条 -->
    <div v-if="myHero?.recalling" class="recall-channel-bar">
      <div class="rc-top">
        <span>✦ 正在回城传送至己方泉水…</span>
        <b>{{ (myHero.recallRemainingMs / 1000).toFixed(1) }}s</b>
      </div>
      <div class="rc-track">
        <div
          class="rc-fill"
          :style="{ width: `${Math.max(0, Math.min(100, ((4000 - myHero.recallRemainingMs) / 4000) * 100))}%` }"
        ></div>
      </div>
    </div>

    <!-- 底部中置英雄技能、装备与属性栏 -->
    <footer v-if="myHero" class="bottom-hud">
      <!-- 英雄头像与个人战绩 -->
      <div class="hero-card">
        <div
          class="avatar"
          :style="{
            background: `radial-gradient(circle at 30% 25%, ${myHeroDef.accentColor}, ${myHeroDef.primaryColor})`,
          }"
        >
          {{ myHeroDef.name.slice(0, 1) }}
          <span class="lv-tag">{{ myHero.level }}</span>
        </div>
        <div class="hero-meta">
          <strong>{{ myHeroDef.name }}</strong>
          <small>{{ myHero.kills }}/{{ myHero.deaths }}/{{ myHero.assists }} · 补刀 {{ myHero.creepScore }}</small>
          <span class="gold-text">💰 {{ myHero.gold }} 金币</span>
          <span v-if="!myHero.alive" class="dead-timer">
            复活中 {{ Math.ceil(myHero.respawnTimerMs / 1000) }}s
          </span>
          <span v-else-if="myHero.recalling" class="recall-tag">
            回城引导 {{ (myHero.recallRemainingMs / 1000).toFixed(1) }}s
          </span>
        </div>
      </div>

      <!-- 技能 QWER + DF + B + 血蓝条 -->
      <div class="skills-center">
        <div class="skill-row">
          <div v-for="(sk, idx) in myHeroSkills" :key="sk.skillId" class="skill-slot-wrap">
            <button
              v-if="canLevelUp(idx)"
              class="lv-up-btn"
              :title="`点击升级技能 (Shift+${sk.keyName} 或数字键 ${idx + 1})`"
              @click="levelUpSkill(idx)"
            >
              +
            </button>
            <button
              class="skill-btn"
              :class="{
                unlearned: myHero.skillLevels[idx] <= 0,
                oncd: myHero.skillCooldownMs[idx] > 0,
              }"
              :title="`${sk.keyName} · ${sk.name}：${sk.desc}`"
              @click="castSkillSlot(idx)"
            >
              <span class="key-cap">{{ sk.keyName }}</span>
              <span class="sk-name">{{ sk.name.slice(0, 3) }}</span>
              <span class="sk-pips">Lv.{{ myHero.skillLevels[idx] }}</span>
              <div v-if="myHero.skillCooldownMs[idx] > 0" class="cd-mask">
                {{ (myHero.skillCooldownMs[idx] / 1000).toFixed(1) }}
              </div>
            </button>
          </div>

          <div class="divider-v"></div>

          <!-- 召唤师 D/F 与 B 回城 -->
          <button
            class="sum-slot"
            :class="{ oncd: myHero.summonerCooldownMs[0] > 0 }"
            @click="castSummonerSlot(0)"
          >
            <span class="key-cap">D</span>
            <span>{{ myHero.summonerD === 1 ? '闪现' : '治疗' }}</span>
            <div v-if="myHero.summonerCooldownMs[0] > 0" class="cd-mask">
              {{ Math.ceil(myHero.summonerCooldownMs[0] / 1000) }}
            </div>
          </button>
          <button
            class="sum-slot"
            :class="{ oncd: myHero.summonerCooldownMs[1] > 0 }"
            @click="castSummonerSlot(1)"
          >
            <span class="key-cap">F</span>
            <span>{{ myHero.summonerF === 1 ? '闪现' : '治疗' }}</span>
            <div v-if="myHero.summonerCooldownMs[1] > 0" class="cd-mask">
              {{ Math.ceil(myHero.summonerCooldownMs[1] / 1000) }}
            </div>
          </button>
          <button
            class="sum-slot recall-btn"
            :class="{ channeling: myHero.recalling }"
            :style="
              myHero.recalling
                ? {
                    background: `conic-gradient(#38bdf8 ${Math.max(0, Math.min(360, ((4000 - myHero.recallRemainingMs) / 4000) * 360))}deg, #10243a 0deg)`,
                  }
                : undefined
            "
            title="B 键回城（4秒传送回泉水）"
            @click="triggerRecall"
          >
            <span class="key-cap">B</span>
            <span>{{ myHero.recalling ? `${(myHero.recallRemainingMs / 1000).toFixed(1)}s` : '回城' }}</span>
          </button>
        </div>

        <!-- 宽幅血条 / 蓝条 -->
        <div class="bars-stack">
          <div class="big-bar hp">
            <div class="fill" :style="{ width: `${(myHero.hp / Math.max(1, myHero.maxHp)) * 100}%` }"></div>
            <span>{{ Math.round(myHero.hp) }} / {{ Math.round(myHero.maxHp) }}</span>
          </div>
          <div class="big-bar mp">
            <div class="fill" :style="{ width: `${(myHero.mp / Math.max(1, myHero.maxMp)) * 100}%` }"></div>
            <span>{{ Math.round(myHero.mp) }} / {{ Math.round(myHero.maxMp) }}</span>
          </div>
        </div>
      </div>

      <!-- 6 格装备槽 + 泉水商店入口 -->
      <div class="items-panel">
        <div class="bag-grid">
          <div
            v-for="slotIdx in 6"
            :key="slotIdx"
            class="bag-slot"
            :title="myHero.items[slotIdx - 1] ? `${getItemDef(myHero.items[slotIdx - 1])?.name}（右键出售）` : '空装备格'"
            @contextmenu.prevent="sellItem(slotIdx - 1)"
          >
            <span v-if="myHero.items[slotIdx - 1]">
              {{ (getItemDef(myHero.items[slotIdx - 1])?.name || '装').slice(0, 2) }}
            </span>
          </div>
        </div>
        <button class="btn warn sm shop-btn" @click="shopOpen = !shopOpen">
          商店 (P) · 💰{{ myHero.gold }}
        </button>
      </div>
    </footer>

    <!-- 右下角实时小地图（点击/拖拽移动相机） -->
    <div class="minimap-wrap">
      <div class="controls-hint">拖拽地图/滚轮调视野 · 方向键/点击移动 · QWER技能 · Space回中</div>
      <canvas
        ref="minimapEl"
        width="180"
        height="180"
        class="battle-minimap"
        @mousedown="onMinimapDown"
        @mousemove="onMinimapMove"
      ></canvas>
    </div>

    <!-- P 键泉水装备商店弹窗 -->
    <div v-if="shopOpen" class="shop-overlay" @click.self="shopOpen = false">
      <div class="shop-card">
        <header class="shop-head">
          <div>
            <h3>峡谷泉水商店</h3>
            <small v-if="canUseShop" class="shop-ok">✅ 当前位于己方基地，可直接购买/出售 · 金币：💰 {{ myHero?.gold ?? 0 }}</small>
            <small v-else class="shop-warn">⚠️ 当前在基地外，需回城至己方基地广场（或阵亡期间）方可购买 · 金币：💰 {{ myHero?.gold ?? 0 }}</small>
          </div>
          <div class="shop-head-ops">
            <button v-if="!canUseShop" class="btn primary sm" @click="recallAndCloseShop">B 键立即回城</button>
            <button class="btn sm" @click="shopOpen = false">关闭 (P)</button>
          </div>
        </header>
        <div class="shop-grid">
          <div
            v-for="item in MOBA_ITEM_LIST"
            :key="item.itemId"
            class="shop-item"
            :class="{ affordable: (myHero?.gold ?? 0) >= item.price, rec: myHeroDef.recItems.includes(item.itemId) }"
          >
            <div class="si-top">
              <strong>{{ item.name }}</strong>
              <span class="si-price">💰 {{ item.price }}</span>
            </div>
            <p class="si-desc">{{ item.desc }}</p>
            <div class="si-foot">
              <small>{{ item.roleHint }}</small>
              <button
                class="btn primary sm"
                :disabled="
                  (myHero?.gold ?? 0) < item.price ||
                  isItemOwned(item.itemId) ||
                  isBootsBlocked(item)
                "
                @click="buyItem(item.itemId)"
              >
                {{ isItemOwned(item.itemId) ? '已拥有' : isBootsBlocked(item) ? '限穿一双' : '购买' }}
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- Tab 按住实时 5v5 计分板 -->
    <div v-if="tabPressed" class="scoreboard-overlay">
      <div class="sb-card">
        <h4>5v5 英雄峡谷实时战绩（按住 Tab 查看）</h4>
        <div class="sb-cols">
          <div v-for="teamId in [1, 2]" :key="teamId" class="sb-team" :class="teamId === 1 ? 'blue' : 'red'">
            <div class="sb-team-head">{{ teamId === 1 ? '蓝方阵营' : '红方阵营' }}</div>
            <div v-for="h in teamHeroes(teamId)" :key="h.seat" class="sb-row">
              <span class="sb-hero">{{ getHeroDef(h.heroId).name }} (Lv.{{ h.level }})</span>
              <span class="sb-nick">
                {{ h.nickname }}
                <em v-if="h.isBot">[AI]</em>
                <em v-else-if="moba.seatStatusMap[h.seat]?.aiTakeover" class="ai-take">[AI托管]</em>
              </span>
              <span class="sb-kda">{{ h.kills }}/{{ h.deaths }}/{{ h.assists }}</span>
              <span class="sb-cs">补 {{ h.creepScore }}</span>
              <span class="sb-gold">💰{{ h.totalGold }}</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 断线重连高速追帧遮罩 -->
    <div v-if="moba.catchingUp" class="catchup-mask">
      <div class="catchup-card">
        <h3>断线重连 · 确定性逻辑核高速追帧中</h3>
        <div class="catchup-bar">
          <div class="catchup-fill" :style="{ width: `${moba.catchupProgressPct}%` }"></div>
        </div>
        <p>已追至第 {{ moba.currentFrameIndex }} / {{ moba.serverFrameIndex }} 帧（{{ moba.catchupProgressPct }}%）</p>
      </div>
    </div>

    <!-- 水晶被摧毁终局演播横幅（镜头平滑拉至爆裂水晶，2.4s 后弹出结算面板） -->
    <div v-if="nexusFinaleBanner && !settleModalVisible" class="nexus-finale-banner" :class="nexusFinaleBanner.isWin ? 'win' : 'lose'">
      <div class="nf-title">{{ nexusFinaleBanner.title }}</div>
      <div class="nf-sub">{{ nexusFinaleBanner.sub }}</div>
    </div>

    <!-- 终局结算弹窗 -->
    <MobaSettleModal
      v-if="moba.gameOverData && settleModalVisible && !inlineReplayOpen"
      :data="moba.gameOverData"
      @open-replay="onOpenInlineReplay"
    />

    <!-- 结算后直接查看全屏 3D 回放 -->
    <div v-if="inlineReplayOpen && moba.replayLoading" class="inline-replay-mask">
      <p class="loading-tip">正在解压 72h 帧同步回放…</p>
    </div>
    <MobaReplayPlayer
      v-if="inlineReplayOpen && !moba.replayLoading && moba.replayPlayResp"
      :replay="moba.replayPlayResp"
      :show-close="true"
      @back="inlineReplayOpen = false"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { proto } from '../../proto/game_proto'
import { getHeroDef, getHeroSkills, getItemDef, MOBA_ITEM_LIST } from '../../moba/sim/MobaConfigData'
import { BLUE_NEXUS_POS, isInShopRange, RED_NEXUS_POS } from '../../moba/sim/MobaMapData'
import type { HeroUnit } from '../../moba/sim/MobaSimTypes'
import { MobaSceneRenderer, type ProjectedFloatText, type ProjectedHpBar } from '../../moba/render/MobaSceneRenderer'
import { useGameStore } from '../../stores/gameStore'
import { useMobaStore } from '../../stores/mobaStore'
import MobaCustomLobbyView from './MobaCustomLobbyView.vue'
import MobaHeroSelectView from './MobaHeroSelectView.vue'
import MobaLoadingView from './MobaLoadingView.vue'
import MobaSettleModal from './MobaSettleModal.vue'
import MobaReplayPlayer from './MobaReplayPlayer.vue'

const gameStore = useGameStore()
const moba = useMobaStore()

const canvasHost = ref<HTMLElement | null>(null)
const minimapEl = ref<HTMLCanvasElement | null>(null)

const hpBars = ref<ProjectedHpBar[]>([])
const floatTexts = ref<ProjectedFloatText[]>([])
const bannerText = ref('')
const bannerTeam = ref(0)
const shopOpen = ref(false)
const tabPressed = ref(false)
const attackMoveArmed = ref(false)
const cameraLocked = ref(true)
const isPanningMap = ref(false)
const chatTab = ref<'team' | 'all'>('team')
const chatInput = ref('')
const inlineReplayOpen = ref(false)
const settleModalVisible = ref(false)
const nexusFinaleBanner = ref<{ title: string; sub: string; isWin: boolean } | null>(null)
let settleRevealTimer: number | undefined

const hudHeroes = ref<HeroUnit[]>([])
const hudState = ref({
  blueKills: 0,
  redKills: 0,
  blueTowersLeft: 7,
  redTowersLeft: 7,
  simTimeMs: 0,
  dragonText: '02:00',
  baronText: '05:00',
})

const myHero = computed(() => hudHeroes.value.find((h) => h.seat === moba.mySeat) ?? null)
const myHeroDef = computed(() => getHeroDef(myHero.value?.heroId ?? 101))
const myHeroSkills = computed(() => getHeroSkills(myHero.value?.heroId ?? 101))
const activeChatList = computed(() => (chatTab.value === 'team' ? moba.teamChats : moba.roomChats))

const matchClockText = computed(() => {
  const sec = Math.floor(Math.max(0, hudState.value.simTimeMs) / 1000)
  return `${String(Math.floor(sec / 60)).padStart(2, '0')}:${String(sec % 60).padStart(2, '0')}`
})

function teamHeroes(teamId: number): HeroUnit[] {
  return hudHeroes.value.filter((h) => h.team === teamId)
}

const canUseShop = computed(() => {
  const h = myHero.value
  if (!h) return false
  return !h.alive || isInShopRange(h.team, h.x, h.z)
})

function canLevelUp(slot: number): boolean {
  const h = myHero.value
  if (!h || h.skillPoints <= 0) return false
  if (slot === 3) {
    const maxR = h.level >= 10 ? 3 : h.level >= 7 ? 2 : h.level >= 4 ? 1 : 0
    return h.skillLevels[3] < maxR
  }
  return h.skillLevels[slot] < 5
}

let renderer: MobaSceneRenderer | null = null
let rafId = 0
let lastTs = 0
let accumRenderMs = 0
let bannerTimer: number | undefined
let lastMouseX = -1
let lastMouseY = -1
let mouseInsideCanvas = false
let mapDragActive = false
let mapDragMoved = false
let mapDragButton = -1
let mapDragStartX = 0
let mapDragStartY = 0
let mapDragPrevX = 0
let mapDragPrevY = 0
let minimapDragging = false
let uiSyncCounter = 0
const pressedArrows = new Set<string>()
let lastArrowCmdAtMs = 0
let prevHeroRecalling = false
let prevHeroAlive = true

function pushArrowMoveIfHeld(forceNow = false) {
  if (moba.phase !== 'battle' || !myHero.value || !myHero.value.alive) {
    return
  }
  let dx = 0
  let dz = 0
  if (pressedArrows.has('ArrowLeft')) dx -= 1
  if (pressedArrows.has('ArrowRight')) dx += 1
  if (pressedArrows.has('ArrowUp')) dz -= 1
  if (pressedArrows.has('ArrowDown')) dz += 1
  if (dx === 0 && dz === 0) {
    return
  }
  const now = performance.now()
  if (!forceNow && now - lastArrowCmdAtMs < 130) {
    return
  }
  lastArrowCmdAtMs = now
  const len = Math.hypot(dx, dz) || 1
  const stepFp = 14_000
  const tx = Math.max(4500, Math.min(155_500, Math.round(myHero.value.x + (dx / len) * stepFp)))
  const tz = Math.max(4500, Math.min(155_500, Math.round(myHero.value.z + (dz / len) * stepFp)))
  moba.sendFrameCmd({
    cmdType: proto.MobaCmdType.CmdMove,
    param1: tx,
    param2: tz,
    param3: 0,
  })
}

function showBanner(text: string, team = 0) {
  bannerText.value = text
  bannerTeam.value = team
  window.clearTimeout(bannerTimer)
  bannerTimer = window.setTimeout(() => {
    bannerText.value = ''
  }, 3600)
}

function initRendererIfReady() {
  if (moba.phase !== 'battle' || !moba.simulation || !canvasHost.value) {
    return
  }
  if (renderer) {
    renderer.dispose()
    renderer = null
  }
  renderer = new MobaSceneRenderer(canvasHost.value, moba.simulation, moba.mySeat, moba.myTeam)
  renderer.cameraLocked = cameraLocked.value
  syncHudFromSim()
}

function syncHudFromSim() {
  const sim = moba.simulation
  if (!sim) return
  let bTow = 0
  let rTow = 0
  for (const t of sim.turrets) {
    if (!t.alive || t.tier === 4) continue
    if (t.team === 1) bTow++
    else rTow++
  }
  let dragonText = '存活'
  let baronText = '存活'
  for (const j of sim.jungles) {
    if (j.kind === 'dragon') {
      dragonText = j.alive ? '存活' : `${Math.max(0, Math.ceil((j.respawnAtMs - sim.simTimeMs) / 1000))}s`
    } else if (j.kind === 'baron') {
      baronText = j.alive ? '存活' : `${Math.max(0, Math.ceil((j.respawnAtMs - sim.simTimeMs) / 1000))}s`
    }
  }
  hudState.value = {
    blueKills: sim.blueKills,
    redKills: sim.redKills,
    blueTowersLeft: bTow,
    redTowersLeft: rTow,
    simTimeMs: sim.simTimeMs,
    dragonText,
    baronText,
  }
  hudHeroes.value = sim.heroes.map((h) => ({
    ...h,
    skillLevels: [...h.skillLevels] as [number, number, number, number],
    skillCooldownMs: [...h.skillCooldownMs] as [number, number, number, number],
    summonerCooldownMs: [...h.summonerCooldownMs] as [number, number],
    items: [...h.items],
    lastDeathRecap: h.lastDeathRecap.map((e) => ({ ...e })),
  }))

  // 回城完成落泉 或 阵亡复活落泉时，视野瞬间切回己方泉水英雄位置并重新锁屏，避免回城后找不到自己
  const meNow = sim.heroes[moba.mySeat]
  if (meNow && renderer) {
    const justFinishedRecall =
      prevHeroRecalling && !meNow.recalling && meNow.alive && isInShopRange(meNow.team, meNow.x, meNow.z)
    const justRespawned = !prevHeroAlive && meNow.alive
    if (justFinishedRecall || justRespawned) {
      cameraLocked.value = true
      renderer.cameraLocked = true
      renderer.focusWorldPoint(meNow.x / 1000, meNow.z / 1000)
    }
    prevHeroRecalling = meNow.recalling
    prevHeroAlive = meNow.alive
  }
}

function renderLoop(ts: number) {
  rafId = window.requestAnimationFrame(renderLoop)
  const dtMs = lastTs > 0 ? Math.min(80, ts - lastTs) : 16
  lastTs = ts

  if (moba.phase !== 'battle' || !moba.simulation || inlineReplayOpen.value) {
    return
  }
  if (!renderer && canvasHost.value) {
    initRendererIfReady()
  }
  if (!renderer) {
    return
  }

  const stepped = moba.drainSimulationFrames(4)
  if (stepped > 0) {
    accumRenderMs = 0
  } else {
    accumRenderMs = Math.min(50, accumRenderMs + dtMs)
  }

  // 自由视角下支持屏幕边缘推屏（经典 LOL 体验）
  if (!cameraLocked.value && mouseInsideCanvas && !mapDragActive && !shopOpen.value && !moba.gameOverData) {
    const edgeMargin = 24
    const panSpeed = 46 * (dtMs / 1000)
    let pdx = 0
    let pdz = 0
    if (lastMouseX >= 0 && lastMouseX < edgeMargin) pdx -= panSpeed
    else if (lastMouseX > window.innerWidth - edgeMargin) pdx += panSpeed
    if (lastMouseY >= 0 && lastMouseY < edgeMargin) pdz -= panSpeed
    else if (lastMouseY > window.innerHeight - edgeMargin) pdz += panSpeed
    if (pdx !== 0 || pdz !== 0) {
      renderer.panCameraBy(pdx, pdz)
    }
  }

  const alpha = moba.catchingUp ? 1 : Math.min(1, accumRenderMs / 50)
  const overlay = renderer.renderFrame(moba.simulation, alpha, dtMs / 1000, showBanner)
  hpBars.value = overlay.hpBars
  floatTexts.value = overlay.floatTexts

  if (minimapEl.value) {
    renderer.drawMinimap(minimapEl.value, moba.simulation)
  }

  uiSyncCounter++
  if (stepped > 0 || uiSyncCounter % 6 === 0) {
    syncHudFromSim()
  }
  if (pressedArrows.size > 0) {
    pushArrowMoveIfHeld(false)
  }
}

// ==================== 键鼠操作 -> 帧同步指令 ====================

function pickWorldAtCursor() {
  if (!renderer || lastMouseX < 0 || lastMouseY < 0) return null
  return renderer.pickAtClientPos(lastMouseX, lastMouseY, moba.myTeam, moba.simulation)
}

// 智能施法落点：优先取画布内鼠标悬停点；若鼠标在底部按钮或未移动，则自动瞄准射程内最近敌人或朝向正前方
function resolveSkillAimPoint(): { tx: number; tz: number } {
  const me = myHero.value
  if (!me) {
    return { tx: 80_000, tz: 80_000 }
  }
  // 鼠标位于画面中上部有效画布区（避开底部技能栏误指）时优先按鼠标指向施放
  if (lastMouseX >= 0 && lastMouseY >= 0 && lastMouseY < window.innerHeight - 135) {
    const hit = pickWorldAtCursor()
    if (hit) {
      return { tx: hit.worldXFp, tz: hit.worldZFp }
    }
  }
  // 自动锁敌（最近可见敌方英雄 -> 最近敌方小兵）
  const sim = moba.simulation
  if (sim) {
    let bestX = -1
    let bestZ = -1
    let bestD = 16_000
    for (const eh of sim.heroes) {
      if (!eh.alive || eh.team === me.team) continue
      const d = Math.hypot(eh.x - me.x, eh.z - me.z)
      if (d < bestD) {
        bestD = d
        bestX = eh.x
        bestZ = eh.z
      }
    }
    if (bestX >= 0) {
      return { tx: bestX, tz: bestZ }
    }
    for (const em of sim.minions) {
      if (!em.alive || em.team === me.team) continue
      const d = Math.hypot(em.x - me.x, em.z - me.z)
      if (d < bestD) {
        bestD = d
        bestX = em.x
        bestZ = em.z
      }
    }
    if (bestX >= 0) {
      return { tx: bestX, tz: bestZ }
    }
  }
  const rad = (me.facingDeg10 / 10) * (Math.PI / 180)
  return {
    tx: Math.max(4500, Math.min(155_500, Math.round(me.x + Math.cos(rad) * 7500))),
    tz: Math.max(4500, Math.min(155_500, Math.round(me.z + Math.sin(rad) * 7500))),
  }
}

function onCanvasMouseMove(e: MouseEvent) {
  lastMouseX = e.clientX
  lastMouseY = e.clientY
  mouseInsideCanvas = true

  if (mapDragActive && renderer) {
    const totalMove = Math.hypot(e.clientX - mapDragStartX, e.clientY - mapDragStartY)
    if (!mapDragMoved && totalMove > 6) {
      mapDragMoved = true
      isPanningMap.value = true
      cameraLocked.value = false
      renderer.cameraLocked = false
    }
    if (mapDragMoved) {
      const dxPx = e.clientX - mapDragPrevX
      const dyPx = e.clientY - mapDragPrevY
      const scale = (renderer.cameraZoom / 34) * 0.072
      renderer.panCameraBy(-dxPx * scale, -dyPx * scale)
    }
    mapDragPrevX = e.clientX
    mapDragPrevY = e.clientY
  }
}

function onCanvasMouseLeave() {
  mouseInsideCanvas = false
}

function onCanvasMouseDown(e: MouseEvent) {
  if (!renderer || moba.phase !== 'battle') return
  lastMouseX = e.clientX
  lastMouseY = e.clientY
  mouseInsideCanvas = true

  // 左键或中键按下：先记录拖拽起点，若拖动 >6px 则平移地图，若轻点松开则执行移动/攻击
  if (e.button === 0 || e.button === 1) {
    if (e.button === 1) {
      e.preventDefault()
    }
    mapDragActive = true
    mapDragMoved = false
    mapDragButton = e.button
    mapDragStartX = e.clientX
    mapDragStartY = e.clientY
    mapDragPrevX = e.clientX
    mapDragPrevY = e.clientY
    return
  }

  // 右键：即时响应移动或锁定普攻（含 2.2m 敌方宽容吸附）
  if (e.button === 2) {
    attackMoveArmed.value = false
    const hit = renderer.pickAtClientPos(e.clientX, e.clientY, moba.myTeam, moba.simulation)
    if (!hit) return
    if (hit.hitEntityId > 0 && hit.hitTeam !== moba.myTeam) {
      moba.sendFrameCmd({
        cmdType: proto.MobaCmdType.CmdAttackTarget,
        param1: hit.hitEntityId,
        param2: 0,
        param3: 0,
      })
    } else {
      moba.sendFrameCmd({
        cmdType: proto.MobaCmdType.CmdMove,
        param1: hit.worldXFp,
        param2: hit.worldZFp,
        param3: 0,
      })
    }
  }
}

function onCanvasMouseUp(e: MouseEvent) {
  if (!mapDragActive) return
  const wasDrag = mapDragMoved
  const btn = mapDragButton
  mapDragActive = false
  mapDragMoved = false
  mapDragButton = -1
  isPanningMap.value = false

  // 仅左键轻点（未拖动地图）时触发移动/攻移/普攻（含 2.2m 敌方宽容吸附）
  if (!wasDrag && btn === 0 && renderer && moba.phase === 'battle') {
    const hit = renderer.pickAtClientPos(e.clientX, e.clientY, moba.myTeam, moba.simulation)
    if (!hit) return
    if (attackMoveArmed.value) {
      attackMoveArmed.value = false
      moba.sendFrameCmd({
        cmdType: proto.MobaCmdType.CmdAttackMove,
        param1: hit.worldXFp,
        param2: hit.worldZFp,
        param3: 0,
      })
      return
    }
    if (hit.hitEntityId > 0 && hit.hitTeam !== moba.myTeam) {
      moba.sendFrameCmd({
        cmdType: proto.MobaCmdType.CmdAttackTarget,
        param1: hit.hitEntityId,
        param2: 0,
        param3: 0,
      })
    } else {
      moba.sendFrameCmd({
        cmdType: proto.MobaCmdType.CmdMove,
        param1: hit.worldXFp,
        param2: hit.worldZFp,
        param3: 0,
      })
    }
  }
}

function castSkillSlot(slot: number) {
  const me = myHero.value
  if (!me) return
  if (me.skillLevels[slot] <= 0) {
    gameStore.showToast(
      me.skillPoints > 0 ? '该技能尚未加点，请点击技能上方金色 + 号或按 Shift+键位 / 数字键 1~4 升级' : '等级提升后可解锁该技能（大招 4 级解锁）',
      true,
    )
    return
  }
  if (me.skillCooldownMs[slot] > 0) {
    return
  }
  const { tx, tz } = resolveSkillAimPoint()
  moba.sendFrameCmd({
    cmdType: proto.MobaCmdType.CmdCastSkill,
    param1: slot,
    param2: tx,
    param3: tz,
  })
}

function levelUpSkill(slot: number) {
  moba.sendFrameCmd({
    cmdType: proto.MobaCmdType.CmdLevelUpSkill,
    param1: slot,
    param2: 0,
    param3: 0,
  })
}

function castSummonerSlot(slot: number) {
  const { tx, tz } = resolveSkillAimPoint()
  moba.sendFrameCmd({
    cmdType: proto.MobaCmdType.CmdCastSummoner,
    param1: slot,
    param2: tx,
    param3: tz,
  })
}

function triggerRecall() {
  moba.sendFrameCmd({
    cmdType: proto.MobaCmdType.CmdRecall,
    param1: 0,
    param2: 0,
    param3: 0,
  })
}

function recallAndCloseShop() {
  triggerRecall()
  shopOpen.value = false
  gameStore.showToast('正在引导 4 秒回城至己方泉水，回到基地后即可购买装备')
}

function isItemOwned(itemId: number): boolean {
  return Boolean(myHero.value?.items.includes(itemId))
}

function isBootsBlocked(item: { itemId: number; iconKey: string }): boolean {
  if (!item.iconKey.startsWith('boots_') || !myHero.value) return false
  if (myHero.value.items.includes(item.itemId)) return false
  return myHero.value.items.some((id) => getItemDef(id)?.iconKey.startsWith('boots_'))
}

function buyItem(itemId: number) {
  const me = myHero.value
  if (!me) return
  if (me.items.includes(itemId)) {
    gameStore.showToast('同一件装备限购 1 件，不可重复购买', true)
    return
  }
  const targetDef = getItemDef(itemId)
  if (targetDef?.iconKey.startsWith('boots_') && me.items.some((id) => getItemDef(id)?.iconKey.startsWith('boots_'))) {
    gameStore.showToast('鞋类装备最多穿戴 1 双，请先右键出售现有鞋子', true)
    return
  }
  if (!canUseShop.value) {
    gameStore.showToast('当前不在己方基地内，请先按 B 键回城后再购买装备！', true)
    return
  }
  if (me.items.length >= 6) {
    gameStore.showToast('装备栏已满（最多 6 件），可右键装备格出售', true)
    return
  }
  moba.sendFrameCmd({
    cmdType: proto.MobaCmdType.CmdBuyItem,
    param1: itemId,
    param2: 0,
    param3: 0,
  })
}

function sellItem(bagSlot: number) {
  if (!myHero.value?.items[bagSlot]) return
  moba.sendFrameCmd({
    cmdType: proto.MobaCmdType.CmdSellItem,
    param1: bagSlot,
    param2: 0,
    param3: 0,
  })
}

function toggleCameraLock() {
  cameraLocked.value = !cameraLocked.value
  if (renderer) {
    renderer.cameraLocked = cameraLocked.value
  }
}

function onSurrenderClick() {
  moba.sendSurrender(true)
}

function sendBattleChat() {
  if (!chatInput.value) return
  const ch = chatTab.value === 'team' ? proto.ChatChannel.ChatTeam : proto.ChatChannel.ChatRoom
  moba.sendMobaChat(ch, chatInput.value)
  chatInput.value = ''
}

function onOpenInlineReplay(replayId: string) {
  inlineReplayOpen.value = true
  moba.openReplayById(replayId)
}

function onWheel(e: WheelEvent) {
  renderer?.adjustZoom(e.deltaY > 0 ? 3 : -3)
}

function moveCameraByMinimap(e: MouseEvent) {
  if (!minimapEl.value || !renderer) return
  const rect = minimapEl.value.getBoundingClientRect()
  const nx = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width))
  const nz = Math.max(0, Math.min(1, (e.clientY - rect.top) / rect.height))
  cameraLocked.value = false
  renderer.cameraLocked = false
  renderer.focusWorldPoint(nx * 160, nz * 160)
}

function onMinimapDown(e: MouseEvent) {
  minimapDragging = true
  moveCameraByMinimap(e)
}

function onMinimapMove(e: MouseEvent) {
  if (minimapDragging) {
    moveCameraByMinimap(e)
  }
}

function onWindowMouseUp() {
  minimapDragging = false
  mapDragActive = false
  mapDragMoved = false
  isPanningMap.value = false
}

function onKeyDown(e: KeyboardEvent) {
  if (moba.phase !== 'battle') return
  const tag = (e.target as HTMLElement | null)?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA') return

  if (e.key === 'Tab' || e.code === 'Tab') {
    e.preventDefault()
    tabPressed.value = true
    return
  }

  // 方向键（↑↓←→）8 方向丝滑移动英雄，同时自动切回锁屏跟随确保角色绝不跑出镜头
  if (e.key === 'ArrowUp' || e.key === 'ArrowDown' || e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
    e.preventDefault()
    if (!cameraLocked.value) {
      cameraLocked.value = true
      if (renderer) {
        renderer.cameraLocked = true
      }
    }
    const wasNew = !pressedArrows.has(e.key)
    pressedArrows.add(e.key)
    if (wasNew) {
      pushArrowMoveIfHeld(true)
    }
    return
  }

  // 优先按物理键位 e.code 识别，兼容中文输入法开启状态下 QWER/DF/B 等键无法触发的问题
  const code = e.code
  const key = e.key.toLowerCase()

  // 数字键 1/2/3/4 快捷升级 Q/W/E/R 技能（彻底避开浏览器 Ctrl+W 关网页、Ctrl+R 刷新、Ctrl+E 跳转地址栏的冲突！）
  const levelDigitMap: Record<string, number> = { Digit1: 0, Digit2: 1, Digit3: 2, Digit4: 3 }
  if (!e.ctrlKey && !e.altKey && !e.metaKey && code in levelDigitMap) {
    e.preventDefault()
    levelUpSkill(levelDigitMap[code])
    return
  }

  const skillCodeMap: Record<string, number> = { KeyQ: 0, KeyW: 1, KeyE: 2, KeyR: 3 }
  const skillKeyMap: Record<string, number> = { q: 0, w: 1, e: 2, r: 3 }
  const slot = code in skillCodeMap ? skillCodeMap[code] : key in skillKeyMap ? skillKeyMap[key] : -1
  if (slot >= 0) {
    // 若按住 Alt/Ctrl/Meta 则拦截默认行为（Alt+E 菜单 / Ctrl+E 地址栏等），改用 Shift+QWER 或 1~4 升级技能
    e.preventDefault()
    if (e.shiftKey || e.ctrlKey) {
      levelUpSkill(slot)
    } else if (!e.altKey && !e.metaKey) {
      castSkillSlot(slot)
    }
    return
  }

  if (e.ctrlKey || e.altKey || e.metaKey) {
    return
  }

  if (code === 'KeyD' || key === 'd') {
    e.preventDefault()
    castSummonerSlot(0)
  } else if (code === 'KeyF' || key === 'f') {
    e.preventDefault()
    castSummonerSlot(1)
  } else if (code === 'KeyB' || key === 'b') {
    e.preventDefault()
    triggerRecall()
  } else if (code === 'KeyA' || key === 'a') {
    e.preventDefault()
    attackMoveArmed.value = true
  } else if (code === 'KeyS' || key === 's') {
    e.preventDefault()
    attackMoveArmed.value = false
    moba.sendFrameCmd({ cmdType: proto.MobaCmdType.CmdStop, param1: 0, param2: 0, param3: 0 })
  } else if (code === 'KeyP' || key === 'p') {
    e.preventDefault()
    shopOpen.value = !shopOpen.value
  } else if (code === 'KeyY' || key === 'y') {
    e.preventDefault()
    toggleCameraLock()
  } else if (code === 'Space' || key === ' ') {
    e.preventDefault()
    if (renderer && myHero.value) {
      renderer.focusWorldPoint(myHero.value.x / 1000, myHero.value.z / 1000)
    }
  } else if (code === 'Escape' || key === 'escape') {
    e.preventDefault()
    shopOpen.value = false
    attackMoveArmed.value = false
  }
}

function onKeyUp(e: KeyboardEvent) {
  if (e.key === 'Tab') {
    tabPressed.value = false
  }
  if (pressedArrows.has(e.key)) {
    pressedArrows.delete(e.key)
    if (pressedArrows.size === 0 && moba.phase === 'battle') {
      moba.sendFrameCmd({ cmdType: proto.MobaCmdType.CmdStop, param1: 0, param2: 0, param3: 0 })
    } else if (pressedArrows.size > 0) {
      pushArrowMoveIfHeld(true)
    }
  }
}

function onResize() {
  renderer?.resize()
}

watch(
  () => [moba.phase, moba.simulation] as const,
  ([phase]) => {
    if (phase === 'battle') {
      window.setTimeout(() => initRendererIfReady(), 0)
    } else if (renderer) {
      renderer.dispose()
      renderer = null
    }
  },
)

watch(
  () => moba.gameOverData,
  (over) => {
    window.clearTimeout(settleRevealTimer)
    if (!over) {
      settleModalVisible.value = false
      nexusFinaleBanner.value = null
      renderer?.clearCinematic()
      return
    }
    shopOpen.value = false
    tabPressed.value = false
    const isNexusDestroyed = over.endReason === proto.MobaEndReason.MobaEndNexusDestroyed
    if (isNexusDestroyed && renderer) {
      // 将镜头平滑拉至被摧毁的水晶枢纽并触发爆裂大特效，等待 2.4 秒让玩家清晰看到水晶炸裂后再弹出结算面板
      const destroyedTeam = over.winnerTeam === 1 ? 2 : 1
      const targetPos = destroyedTeam === 1 ? BLUE_NEXUS_POS : RED_NEXUS_POS
      const isWin = over.winnerTeam === moba.myTeam
      cameraLocked.value = false
      renderer.startNexusCinematic(targetPos.x / 1000, targetPos.z / 1000, destroyedTeam)
      nexusFinaleBanner.value = {
        title: destroyedTeam === 1 ? '💥 蓝方水晶枢纽已被摧毁！' : '💥 红方水晶枢纽已被摧毁！',
        sub: isWin ? 'VICTORY · 胜利！即将进入结算面板…' : 'DEFEAT · 败北！即将进入结算面板…',
        isWin,
      }
      settleModalVisible.value = false
      settleRevealTimer = window.setTimeout(() => {
        settleModalVisible.value = true
      }, 2400)
    } else {
      nexusFinaleBanner.value = null
      settleModalVisible.value = true
    }
  },
  { immediate: true },
)

onMounted(() => {
  window.addEventListener('keydown', onKeyDown)
  window.addEventListener('keyup', onKeyUp)
  window.addEventListener('mouseup', onWindowMouseUp)
  window.addEventListener('resize', onResize)
  initRendererIfReady()
  rafId = window.requestAnimationFrame(renderLoop)
})

onUnmounted(() => {
  window.cancelAnimationFrame(rafId)
  window.clearTimeout(bannerTimer)
  window.clearTimeout(settleRevealTimer)
  window.removeEventListener('keydown', onKeyDown)
  window.removeEventListener('keyup', onKeyUp)
  window.removeEventListener('mouseup', onWindowMouseUp)
  window.removeEventListener('resize', onResize)
  renderer?.dispose()
  renderer = null
})
</script>

<style scoped>
.moba-battle-root {
  position: fixed;
  inset: 0;
  width: 100%;
  height: 100%;
  overflow: hidden;
  background: #040911;
  user-select: none;
}
.three-viewport {
  width: 100%;
  height: 100%;
}
.three-viewport.attack-cursor {
  cursor: crosshair;
}
.three-viewport.panning-cursor {
  cursor: grabbing;
}
.three-viewport.dead-grayscale {
  filter: grayscale(92%) brightness(0.82) contrast(1.06);
  transition: filter 0.35s ease;
}
.death-respawn-overlay {
  position: absolute;
  inset: 0;
  pointer-events: none;
  display: grid;
  place-items: center;
  background: radial-gradient(circle at center, transparent 42%, rgba(4, 8, 16, 0.56) 100%);
  z-index: 24;
}
.death-panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  max-width: 440px;
  width: 92vw;
}
.death-badge {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 16px 32px;
  border-radius: 14px;
  background: rgba(10, 14, 24, 0.86);
  border: 1px solid rgba(248, 113, 113, 0.65);
  box-shadow: 0 12px 36px rgba(0, 0, 0, 0.68);
  backdrop-filter: blur(4px);
}
.death-recap-card {
  width: 100%;
  padding: 12px 16px;
  border-radius: 12px;
  background: rgba(9, 15, 27, 0.9);
  border: 1px solid rgba(212, 168, 83, 0.45);
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.65);
  backdrop-filter: blur(6px);
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.dr-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  font-weight: 700;
  color: #fde68a;
  border-bottom: 1px solid rgba(148, 163, 184, 0.22);
  padding-bottom: 6px;
}
.dr-head small {
  font-weight: 500;
  font-size: 12px;
  color: #cbd5e1;
}
.dr-head b {
  color: #fca5a5;
}
.dr-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 220px;
  overflow-y: auto;
}
.dr-row {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.dr-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.dr-name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #f8fafc;
}
.dr-kind {
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
  font-weight: 700;
}
.dr-kind.hero {
  background: rgba(239, 68, 68, 0.25);
  color: #fca5a5;
  border: 1px solid rgba(248, 113, 113, 0.5);
}
.dr-kind.turret {
  background: rgba(250, 204, 21, 0.2);
  color: #fde047;
  border: 1px solid rgba(250, 204, 21, 0.45);
}
.dr-kind.minion {
  background: rgba(148, 163, 184, 0.2);
  color: #cbd5e1;
  border: 1px solid rgba(148, 163, 184, 0.4);
}
.dr-kind.jungle {
  background: rgba(168, 85, 247, 0.24);
  color: #d8b4fe;
  border: 1px solid rgba(192, 132, 252, 0.45);
}
.dr-killer-tag {
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
  background: #b91c1c;
  color: #fef2f2;
  font-weight: 700;
}
.dr-num {
  font-size: 13px;
  color: #f8fafc;
  font-variant-numeric: tabular-nums;
}
.dr-num small {
  color: #94a3b8;
  font-size: 11px;
  margin-left: 3px;
}
.dr-bar {
  display: flex;
  height: 7px;
  border-radius: 4px;
  overflow: hidden;
  background: rgba(30, 41, 59, 0.85);
}
.dr-seg.phys {
  background: linear-gradient(90deg, #ea580c, #fb923c);
}
.dr-seg.magic {
  background: linear-gradient(90deg, #9333ea, #c084fc);
}
.dr-seg.true {
  background: #f8fafc;
}
.dr-breakdown {
  display: flex;
  gap: 10px;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}
.dr-breakdown .c-phys {
  color: #fdba74;
}
.dr-breakdown .c-magic {
  color: #d8b4fe;
}
.dr-breakdown .c-true {
  color: #f8fafc;
}
.dr-legend {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  font-size: 11px;
  color: #94a3b8;
  padding-top: 4px;
  border-top: 1px solid rgba(148, 163, 184, 0.16);
}
.dr-legend span {
  display: flex;
  align-items: center;
  gap: 4px;
}
.dr-legend .dot {
  width: 8px;
  height: 8px;
  border-radius: 2px;
  display: inline-block;
}
.dr-legend .dot.phys {
  background: #fb923c;
}
.dr-legend .dot.magic {
  background: #c084fc;
}
.dr-legend .dot.true {
  background: #f8fafc;
}
.death-title {
  font-size: 15px;
  font-weight: 700;
  letter-spacing: 0.14em;
  color: #fca5a5;
}
.death-sec {
  font-size: 48px;
  line-height: 1;
  font-weight: 900;
  color: #fef08a;
  font-variant-numeric: tabular-nums;
  text-shadow: 0 0 18px rgba(248, 113, 113, 0.65);
}
.death-sec em {
  font-style: normal;
  font-size: 20px;
  margin-left: 4px;
  color: #fca5a5;
}
.death-badge small {
  font-size: 12px;
  color: #cbd5e1;
}
.proj-overlay {
  position: absolute;
  inset: 0;
  pointer-events: none;
  overflow: hidden;
}
.unit-hp-bar {
  position: absolute;
  transform: translate(-50%, -100%);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 1px;
}
.buff-badges {
  display: flex;
  align-items: center;
  gap: 3px;
  margin-bottom: 1px;
}
.buff-pill {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 1px 5px;
  border-radius: 999px;
  font-size: 9px;
  font-weight: 800;
  white-space: nowrap;
  box-shadow: 0 2px 5px rgba(0, 0, 0, 0.75);
}
.buff-pill.status {
  background: rgba(15, 23, 42, 0.92);
  border: 1px solid rgba(250, 204, 21, 0.78);
  color: #fef08a;
}
.buff-pill.bleed {
  background: rgba(69, 10, 10, 0.92);
  border: 1px solid rgba(239, 68, 68, 0.85);
  color: #fecaca;
}
.buff-pill.bleed.full {
  background: linear-gradient(90deg, #991b1b, #dc2626);
  border-color: #fde047;
  color: #fef08a;
  box-shadow: 0 0 10px rgba(239, 68, 68, 0.9);
}
.blood-pip {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.22);
  display: inline-block;
}
.blood-pip.on {
  background: #ef4444;
  box-shadow: 0 0 4px #ef4444;
}
.buff-pill.bleed.full .blood-pip.on {
  background: #fde047;
}
.buff-pill.might {
  background: rgba(127, 29, 29, 0.92);
  border: 1px solid #f59e0b;
  color: #fde047;
}
.buff-pill.mark {
  background: rgba(88, 28, 135, 0.92);
  border: 1px solid #ef4444;
  color: #fda4af;
}
.buff-pill.annie {
  background: rgba(124, 45, 18, 0.9);
  border: 1px solid #fb923c;
  color: #fed7aa;
}
.buff-pill.annie.ready {
  background: linear-gradient(90deg, #ea580c, #f59e0b);
  border-color: #fef08a;
  color: #ffffff;
}
.unit-name {
  font-size: 10px;
  color: #f8fafc;
  text-shadow: 0 1px 3px #000;
  white-space: nowrap;
}
.bar-row {
  display: flex;
  align-items: center;
  gap: 2px;
}
.lv-chip {
  background: #0f172a;
  color: #fde047;
  border: 1px solid #475569;
  border-radius: 3px;
  font-size: 9px;
  padding: 0 3px;
  font-weight: 700;
}
.hp-shell {
  position: relative;
  width: 52px;
  height: 7px;
  background: rgba(6, 12, 22, 0.86);
  border: 1px solid rgba(212, 168, 83, 0.65);
  border-radius: 2px;
  overflow: hidden;
  box-shadow: 0 2px 6px rgba(0, 0, 0, 0.6);
}
.unit-hp-bar.hero {
  z-index: 4;
}
.unit-hp-bar.turret {
  z-index: 3;
}
.unit-hp-bar.minion {
  z-index: 1;
}
.unit-hp-bar.minion .hp-shell {
  width: 34px;
  height: 4px;
  border: 1px solid rgba(15, 23, 42, 0.92);
  border-radius: 1px;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.7);
}
.unit-hp-bar.minion.big-minion .hp-shell {
  width: 44px;
  height: 5px;
  border-color: rgba(250, 204, 21, 0.78);
}
.unit-hp-bar.hero .hp-shell {
  width: 78px;
  height: 9px;
  background-image: repeating-linear-gradient(
    90deg,
    transparent,
    transparent 14px,
    rgba(0, 0, 0, 0.32) 14px,
    rgba(0, 0, 0, 0.32) 15px
  );
}
.unit-hp-bar.turret .hp-shell {
  width: 88px;
  height: 9px;
}
.hp-fill {
  height: 100%;
}
.self-hp {
  background: #22c55e;
}
.ally-hp {
  background: #38bdf8;
}
.enemy-hp {
  background: #ef4444;
}
.neutral-hp {
  background: #f59e0b;
}
.shield-fill {
  position: absolute;
  top: 0;
  right: 0;
  height: 100%;
  background: rgba(248, 250, 252, 0.72);
}
.mp-shell {
  width: 72px;
  height: 3px;
  background: rgba(0, 0, 0, 0.75);
}
.mp-fill {
  height: 100%;
  background: #3b82f6;
}
.float-text {
  position: absolute;
  z-index: 14;
  transform: translate(-50%, -50%);
  font-weight: 900;
  font-size: 16px;
  letter-spacing: 0.02em;
  -webkit-text-stroke: 0.9px rgba(0, 0, 0, 0.88);
  text-shadow: 0 2px 5px rgba(0, 0, 0, 0.95), 0 0 8px rgba(0, 0, 0, 0.75);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.float-text.self_hurt {
  font-size: 19px;
  -webkit-text-stroke: 1.1px rgba(45, 0, 0, 0.95);
  text-shadow: 0 2px 8px rgba(185, 28, 28, 0.95), 0 0 10px rgba(0, 0, 0, 0.9);
}
.float-text.crit {
  font-size: 21px;
  -webkit-text-stroke: 1.1px rgba(0, 0, 0, 0.95);
  text-shadow: 0 2px 10px rgba(250, 204, 21, 0.75), 0 0 8px rgba(0, 0, 0, 0.95);
}
.top-hud {
  position: absolute;
  top: 10px;
  left: 50%;
  transform: translateX(-50%);
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 8px 18px;
  border-radius: 12px;
  background: linear-gradient(180deg, rgba(12, 24, 42, 0.92), rgba(7, 15, 28, 0.92));
  border: 1px solid rgba(212, 168, 83, 0.58);
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.55);
  backdrop-filter: blur(8px);
  z-index: 20;
}
.hud-team {
  display: flex;
  align-items: baseline;
  gap: 8px;
}
.hud-team.blue strong {
  color: #38bdf8;
  font-size: 24px;
}
.hud-team.red strong {
  color: #f87171;
  font-size: 24px;
}
.hud-team small {
  color: #94a3b8;
  font-size: 11px;
}
.hud-center {
  text-align: center;
  padding: 0 12px;
  border-left: 1px solid #334155;
  border-right: 1px solid #334155;
}
.match-clock {
  font-size: 20px;
  font-weight: 800;
  color: #fef3c7;
  font-variant-numeric: tabular-nums;
}
.epic-timers {
  display: flex;
  gap: 10px;
  font-size: 11px;
  color: #cbd5e1;
}
.hud-right-tools {
  display: flex;
  align-items: center;
  gap: 8px;
}
.sync-badge {
  font-size: 11px;
  padding: 3px 8px;
  border-radius: 999px;
  background: rgba(16, 185, 129, 0.2);
  color: #6ee7b7;
  border: 1px solid rgba(52, 211, 153, 0.4);
  font-variant-numeric: tabular-nums;
}
.sync-badge.desync {
  background: rgba(239, 68, 68, 0.25);
  color: #fca5a5;
  border-color: #f87171;
}
.event-banner {
  position: absolute;
  top: 76px;
  left: 50%;
  transform: translateX(-50%);
  padding: 8px 26px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.92);
  border: 1px solid #fbbf24;
  color: #fef08a;
  font-size: 16px;
  font-weight: 700;
  z-index: 25;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.55);
}
.event-banner.blue {
  border-color: #38bdf8;
}
.event-banner.red {
  border-color: #f87171;
}
.surrender-card {
  position: absolute;
  top: 80px;
  right: 16px;
  z-index: 30;
  width: 250px;
  background: rgba(15, 23, 42, 0.94);
  border: 1px solid #f59e0b;
  border-radius: 10px;
  padding: 12px;
  display: grid;
  gap: 8px;
}
.sr-title {
  font-weight: 700;
  color: #fde68a;
  font-size: 13px;
}
.sr-progress {
  font-size: 12px;
  color: #cbd5e1;
}
.sr-btns {
  display: flex;
  gap: 8px;
}
.battle-chat {
  position: absolute;
  left: 14px;
  bottom: 14px;
  width: 268px;
  background: rgba(10, 18, 32, 0.8);
  border: 1px solid rgba(148, 163, 184, 0.28);
  border-radius: 10px;
  padding: 8px;
  display: grid;
  gap: 6px;
  z-index: 20;
}
.bc-tabs {
  display: flex;
  gap: 4px;
}
.bc-tabs button {
  flex: 1;
  background: #1e293b;
  color: #94a3b8;
  border: 1px solid #334155;
  border-radius: 5px;
  padding: 3px;
  font-size: 11px;
  cursor: pointer;
}
.bc-tabs button.active {
  background: #2563eb;
  color: #fff;
  border-color: #60a5fa;
}
.bc-list {
  height: 92px;
  overflow-y: auto;
  font-size: 12px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.team-c {
  color: #38bdf8;
}
.all-c {
  color: #fbbf24;
}
.bc-input {
  display: flex;
  gap: 4px;
}
.bc-input input {
  flex: 1;
  min-width: 0;
  padding: 4px 8px;
  font-size: 12px;
}
.recall-channel-bar {
  position: absolute;
  left: 50%;
  bottom: 146px;
  transform: translateX(-50%);
  width: 280px;
  padding: 8px 14px;
  border-radius: 10px;
  background: rgba(8, 22, 38, 0.92);
  border: 1px solid #38bdf8;
  box-shadow: 0 0 22px rgba(56, 189, 248, 0.45);
  z-index: 25;
  display: grid;
  gap: 5px;
}
.rc-top {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #bae6fd;
  font-weight: 600;
}
.rc-top b {
  color: #fde047;
  font-variant-numeric: tabular-nums;
}
.rc-track {
  height: 7px;
  border-radius: 999px;
  background: #0f172a;
  overflow: hidden;
}
.rc-fill {
  height: 100%;
  background: linear-gradient(90deg, #0284c7, #38bdf8, #bae6fd);
  transition: width 0.06s linear;
}
.bottom-hud {
  position: absolute;
  left: 50%;
  bottom: 12px;
  transform: translateX(-50%);
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 10px 14px;
  border-radius: 12px;
  background: rgba(10, 18, 32, 0.9);
  border: 1px solid rgba(212, 182, 120, 0.45);
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.65);
  z-index: 20;
}
.hero-card {
  display: flex;
  align-items: center;
  gap: 10px;
}
.avatar {
  position: relative;
  width: 56px;
  height: 56px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  font-size: 24px;
  font-weight: 800;
  color: #fff;
  border: 2px solid #fbbf24;
}
.lv-tag {
  position: absolute;
  right: -4px;
  bottom: -4px;
  background: #0f172a;
  color: #fde047;
  border: 1px solid #fbbf24;
  border-radius: 999px;
  font-size: 11px;
  padding: 0 5px;
}
.hero-meta {
  display: grid;
  gap: 2px;
  font-size: 12px;
  white-space: nowrap;
}
.hero-meta strong {
  color: #fef3c7;
  font-size: 14px;
}
.gold-text {
  color: #fbbf24;
  font-weight: 700;
}
.dead-timer {
  color: #f87171;
  font-weight: 700;
}
.recall-tag {
  color: #38bdf8;
  font-weight: 700;
}
.skills-center {
  display: grid;
  gap: 6px;
}
.skill-row {
  display: flex;
  align-items: flex-end;
  gap: 6px;
}
.skill-slot-wrap {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
}
.lv-up-btn {
  width: 24px;
  height: 18px;
  border: none;
  border-radius: 4px;
  background: #f59e0b;
  color: #111827;
  font-weight: 900;
  cursor: pointer;
  line-height: 1;
}
.skill-btn,
.sum-slot {
  position: relative;
  width: 54px;
  height: 54px;
  border-radius: 8px;
  background: linear-gradient(160deg, #1e293b, #0f172a);
  border: 1px solid #60a5fa;
  color: #f8fafc;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  cursor: pointer;
  overflow: hidden;
  font-size: 11px;
}
.sum-slot {
  width: 44px;
  height: 44px;
  border-color: #facc15;
}
.sum-slot.recall-btn {
  border-color: #38bdf8;
}
.skill-btn.unlearned {
  opacity: 0.45;
  border-color: #475569;
}
.key-cap {
  position: absolute;
  top: 2px;
  left: 4px;
  font-size: 10px;
  font-weight: 800;
  color: #fde047;
}
.sk-name {
  font-weight: 600;
}
.sk-pips {
  font-size: 9px;
  color: #93c5fd;
}
.cd-mask {
  position: absolute;
  inset: 0;
  background: rgba(2, 6, 23, 0.76);
  display: grid;
  place-items: center;
  font-size: 14px;
  font-weight: 800;
  color: #fef08a;
}
.divider-v {
  width: 1px;
  height: 44px;
  background: #334155;
  margin: 0 2px;
}
.bars-stack {
  display: grid;
  gap: 4px;
}
.big-bar {
  position: relative;
  height: 15px;
  border-radius: 4px;
  background: #0f172a;
  border: 1px solid #334155;
  overflow: hidden;
  display: grid;
  place-items: center;
}
.big-bar .fill {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  transition: width 0.08s linear;
}
.big-bar.hp .fill {
  background: linear-gradient(90deg, #16a34a, #22c55e);
}
.big-bar.mp .fill {
  background: linear-gradient(90deg, #1d4ed8, #3b82f6);
}
.big-bar span {
  position: relative;
  font-size: 10px;
  font-weight: 700;
  text-shadow: 0 1px 2px #000;
}
.items-panel {
  display: grid;
  gap: 6px;
}
.bag-grid {
  display: grid;
  grid-template-columns: repeat(3, 38px);
  gap: 4px;
}
.bag-slot {
  width: 38px;
  height: 32px;
  border-radius: 6px;
  background: #1e293b;
  border: 1px solid #475569;
  display: grid;
  place-items: center;
  font-size: 11px;
  color: #fde68a;
  cursor: pointer;
}
.shop-btn {
  width: 100%;
}
.minimap-wrap {
  position: absolute;
  right: 14px;
  bottom: 14px;
  display: grid;
  justify-items: end;
  gap: 4px;
  z-index: 20;
}
.battle-minimap {
  border-radius: 10px;
  border: 2px solid rgba(212, 182, 120, 0.65);
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.65);
  cursor: pointer;
}
.controls-hint {
  font-size: 10px;
  color: #cbd5e1;
  background: rgba(10, 18, 32, 0.78);
  padding: 2px 8px;
  border-radius: 6px;
}
.shop-overlay {
  position: fixed;
  inset: 0;
  z-index: 80;
  background: rgba(4, 10, 18, 0.65);
  display: grid;
  place-items: center;
}
.shop-card {
  width: 780px;
  max-width: 94vw;
  max-height: 82vh;
  overflow-y: auto;
  background: #0f172a;
  border: 1px solid #f59e0b;
  border-radius: 14px;
  padding: 16px;
  display: grid;
  gap: 12px;
}
.shop-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.shop-head h3 {
  margin: 0;
  color: #fef3c7;
}
.shop-head small.shop-ok {
  color: #4ade80;
}
.shop-head small.shop-warn {
  color: #fbbf24;
}
.shop-head-ops {
  display: flex;
  align-items: center;
  gap: 8px;
}
.shop-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 10px;
}
.shop-item {
  background: #1e293b;
  border: 1px solid #334155;
  border-radius: 8px;
  padding: 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.shop-item.rec {
  border-color: #38bdf8;
}
.shop-item.affordable {
  background: #24344c;
}
.si-top {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
}
.si-price {
  color: #fbbf24;
  font-weight: 700;
}
.si-desc {
  margin: 0;
  font-size: 11px;
  color: #cbd5e1;
  line-height: 1.45;
}
.si-foot {
  margin-top: auto;
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.si-foot small {
  color: #93c5fd;
  font-size: 11px;
}
.scoreboard-overlay {
  position: fixed;
  inset: 0;
  z-index: 70;
  display: grid;
  place-items: center;
  pointer-events: none;
}
.sb-card {
  width: 780px;
  max-width: 94vw;
  background: rgba(10, 18, 32, 0.92);
  border: 1px solid rgba(148, 163, 184, 0.45);
  border-radius: 12px;
  padding: 14px 18px;
}
.sb-card h4 {
  margin: 0 0 10px;
  text-align: center;
  color: #fef3c7;
}
.sb-cols {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
.sb-team-head {
  font-weight: 700;
  margin-bottom: 6px;
}
.sb-team.blue .sb-team-head {
  color: #38bdf8;
}
.sb-team.red .sb-team-head {
  color: #f87171;
}
.sb-row {
  display: grid;
  grid-template-columns: 1.2fr 1.1fr 0.7fr 0.6fr 0.7fr;
  gap: 4px;
  font-size: 12px;
  padding: 4px 6px;
  border-radius: 5px;
  background: rgba(30, 41, 59, 0.65);
  margin-bottom: 4px;
}
.ai-take {
  color: #f59e0b;
  font-style: normal;
}
.catchup-mask,
.inline-replay-mask {
  position: fixed;
  inset: 0;
  z-index: 950;
  background: rgba(4, 10, 18, 0.86);
  display: grid;
  place-items: center;
  padding: 20px;
}
.catchup-card {
  width: 440px;
  max-width: 92vw;
  background: #0f172a;
  border: 1px solid #38bdf8;
  border-radius: 12px;
  padding: 22px;
  text-align: center;
}
.catchup-bar {
  height: 10px;
  background: #1e293b;
  border-radius: 999px;
  overflow: hidden;
  margin: 14px 0;
}
.catchup-fill {
  height: 100%;
  background: linear-gradient(90deg, #0284c7, #38bdf8);
}
.inline-replay-box {
  width: 1080px;
  max-width: 96vw;
}
.loading-tip {
  text-align: center;
  color: #93c5fd;
  font-size: 16px;
}
@media (max-width: 1320px) {
  .top-hud {
    white-space: nowrap;
    transform: translateX(-50%) scale(0.9);
    transform-origin: top center;
  }
  .recall-channel-bar {
  position: absolute;
  left: 50%;
  bottom: 146px;
  transform: translateX(-50%);
  width: 280px;
  padding: 8px 14px;
  border-radius: 10px;
  background: rgba(8, 22, 38, 0.92);
  border: 1px solid #38bdf8;
  box-shadow: 0 0 22px rgba(56, 189, 248, 0.45);
  z-index: 25;
  display: grid;
  gap: 5px;
}
.rc-top {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #bae6fd;
  font-weight: 600;
}
.rc-top b {
  color: #fde047;
  font-variant-numeric: tabular-nums;
}
.rc-track {
  height: 7px;
  border-radius: 999px;
  background: #0f172a;
  overflow: hidden;
}
.rc-fill {
  height: 100%;
  background: linear-gradient(90deg, #0284c7, #38bdf8, #bae6fd);
  transition: width 0.06s linear;
}
.bottom-hud {
    transform: translateX(-50%) scale(0.84);
    transform-origin: bottom center;
  }
  .battle-chat {
    width: 200px;
  }
  .battle-minimap {
    width: 146px;
    height: 146px;
  }
  .controls-hint {
    max-width: 210px;
    text-align: right;
  }
}
.nexus-finale-banner {
  position: fixed;
  top: 15%;
  left: 50%;
  transform: translateX(-50%);
  z-index: 900;
  pointer-events: none;
  padding: 16px 36px;
  border-radius: 14px;
  text-align: center;
  backdrop-filter: blur(6px);
  box-shadow: 0 18px 48px rgba(0, 0, 0, 0.72);
  animation: nexusBannerIn 0.35s ease-out;
}
.nexus-finale-banner.win {
  background: linear-gradient(135deg, rgba(14, 116, 144, 0.92), rgba(15, 23, 42, 0.94));
  border: 2px solid rgba(250, 204, 21, 0.85);
}
.nexus-finale-banner.lose {
  background: linear-gradient(135deg, rgba(153, 27, 27, 0.92), rgba(15, 23, 42, 0.94));
  border: 2px solid rgba(248, 113, 113, 0.85);
}
.nf-title {
  font-size: 26px;
  font-weight: 800;
  color: #fef08a;
  letter-spacing: 0.06em;
  text-shadow: 0 2px 12px rgba(0, 0, 0, 0.85);
}
.nf-sub {
  margin-top: 6px;
  font-size: 14px;
  color: #e2e8f0;
  letter-spacing: 0.08em;
}
@keyframes nexusBannerIn {
  from {
    opacity: 0;
    transform: translate(-50%, -18px) scale(0.92);
  }
  to {
    opacity: 1;
    transform: translate(-50%, 0) scale(1);
  }
}
</style>
