<template>
  <div class="slg-world-root">
    <!-- 全屏 2.5D 万国觉醒风无闪烁大地图画布 -->
    <canvas
      ref="canvasRef"
      class="world-canvas"
      @mousedown="onPointerDown"
      @mousemove="onPointerMove"
      @mouseup="onPointerUp"
      @wheel.prevent="onWheel"
    />

    <!-- ==================== 左上角：万国觉醒风领主头像徽章 + 战力银条 + 坐标搜索条 ==================== -->
    <header class="rok-top-left">
      <div class="rok-crest-wrap">
        <div class="rok-avatar-medallion" @click="slg.jumpCameraTo(slg.myCityPos.x, slg.myCityPos.y, 1.05)" title="回到我的主城">
          <div class="rok-avatar-inner">
            <svg viewBox="0 0 36 36" class="svg-icon-lg">
              <path d="M18 4l3.5 7 7.5 1-5.5 5.2 1.3 7.5L18 21l-6.8 3.7 1.3-7.5L7 12l7.5-1L18 4z" fill="#fde047" stroke="#92400e" stroke-width="1.2"/>
              <path d="M9 28c2-4 5.5-5.5 9-5.5s7 1.5 9 5.5v3H9v-3z" fill="#e2e8f0" stroke="#475569" stroke-width="1"/>
            </svg>
          </div>
          <span class="rok-avatar-lv">{{ castleLevel }}</span>
        </div>

        <div class="rok-top-bars">
          <div class="rok-bar-row">
            <!-- 银白拉丝战力牌 -->
            <div class="rok-power-plate">
              <svg viewBox="0 0 20 20" class="plate-sword">
                <path d="M15.5 2.5L9 9l-2-2-1.5 1.5 2 2-4.5 4.5 2 2 4.5-4.5 2 2L13 13l-2-2 6.5-6.5V2.5h-2z" fill="#475569"/>
              </svg>
              <span class="power-num">{{ slg.resources.power.toLocaleString() }}</span>
            </div>

            <!-- 王国坐标条 (1服 X:75 Y:576 🔍 ⭐) -->
            <div class="rok-coord-wrap">
              <div class="rok-coord-strip">
                <span class="coord-server">{{ slg.currentMapId >= 10000 ? 'KvK战场' : `${slg.citySnapshot?.sectorId || 1}服` }}</span>
                <span class="coord-xy clickable" title="点击输入坐标快速跳转" @click="toggleCoordJump">
                  X:{{ Math.round(camera.centerX) }} Y:{{ Math.round(camera.centerY) }}
                </span>
                <button class="coord-mini-btn" title="输入坐标快速跳转" @click="toggleCoordJump">
                  <svg viewBox="0 0 20 20" class="svg-mini">
                    <circle cx="8.5" cy="8.5" r="5" fill="none" stroke="currentColor" stroke-width="2"/>
                    <path d="M12.5 12.5L17 17" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/>
                  </svg>
                </button>
                <button class="coord-star-btn" title="收藏当前坐标" @click="slg.addBookmark('标记点', Math.round(camera.centerX), Math.round(camera.centerY))">
                  ★
                </button>
              </div>
            </div>
          </div>

          <div class="rok-sub-row">
            <span class="rok-vip-pill">👑 {{ game.player?.nickname || '执政官' }}</span>
            <span class="rok-zoom-pill">
              <button @click="adjustZoom(0.75)" title="缩小至战略沙盘">－</button>
              <span>{{ Math.round(camera.zoom * 100) }}%</span>
              <button @click="adjustZoom(1.28)" title="放大战术视野">＋</button>
            </span>
            <button
              class="rok-grid-toggle"
              :class="{ active: showGridCoords }"
              title="显示或隐藏大地图格子坐标、实体占格范围及部队落点格"
              @click="showGridCoords = !showGridCoords"
            >
              ⊞ 网格坐标
            </button>
          </div>
        </div>
      </div>
    </header>

    <!-- ==================== 右上角：万国觉醒风紧凑资源条 + 快捷护盾/迁城 ==================== -->
    <aside class="rok-top-right">
      <div class="rok-res-strip">
        <div class="rok-res-item"><span class="res-dot food">🌾</span><b>{{ formatCompact(slg.resources.food) }}</b></div>
        <div class="rok-res-item"><span class="res-dot wood">🪵</span><b>{{ formatCompact(slg.resources.wood) }}</b></div>
        <div class="rok-res-item"><span class="res-dot stone">🪨</span><b>{{ formatCompact(slg.resources.stone) }}</b></div>
        <div class="rok-res-item"><span class="res-dot gold">🪙</span><b>{{ formatCompact(slg.resources.gold) }}</b></div>
        <div class="rok-res-item stamina"><span class="res-dot">⚡</span><b>{{ slg.resources.stamina }}</b></div>
      </div>

      <div class="rok-quick-chips">
        <button
          class="rok-chip cyan"
          :class="{ shielded: myShieldRemainSec > 0 }"
          @click="slg.activatePeaceShield(50101)"
          :title="myShieldRemainSec > 0 ? `和平护盾剩余 ${formatDuration(myShieldRemainSec)}（点击可续期 8 小时）` : '开启 8 小时和平护盾'"
        >
          <svg viewBox="0 0 20 20" class="svg-mini"><path d="M10 2l7 3v5c0 4.2-3 7.3-7 8.5C6 17.3 3 14.2 3 10V5l7-3z" fill="currentColor"/></svg>
          {{ myShieldRemainSec > 0 ? formatDuration(myShieldRemainSec) : '护盾' }}
        </button>
        <button class="rok-chip slate" @click="slg.relocateCity(1)" title="随机迁城">
          <svg viewBox="0 0 20 20" class="svg-mini"><path d="M10 2a6 6 0 00-6 6c0 4.5 6 10 6 10s6-5.5 6-10a6 6 0 00-6-6zm0 8a2 2 0 110-4 2 2 0 010 4z" fill="currentColor"/></svg>
          迁城
        </button>
        <button class="rok-chip gold" @click="slg.buildGuildFlag(proto.SlgMapObjType.SlgMapObjAllianceFlag, Math.round(camera.centerX), Math.round(camera.centerY))" title="在当前视野中心插旗建领地">
          <svg viewBox="0 0 20 20" class="svg-mini"><path d="M4 2v16h2v-6h9l-2.2-3L15 6H6V2H4z" fill="currentColor"/></svg>
          插旗
        </button>
      </div>
    </aside>

    <!-- ==================== 左侧边：敌袭红光告警 & 我的在外部队快捷列 ==================== -->
    <aside class="rok-left-stack">
      <div
        v-for="w in slg.attackWarnings"
        :key="String(w.attackerTroopId)"
        class="rok-warn-chip"
        @click="slg.jumpCameraTo(Number(w.targetX), Number(w.targetY), 1.15)"
      >
        🚨 敌袭：{{ w.attackerName }} → ({{ w.targetX }},{{ w.targetY }})
      </div>

      <div v-if="slg.myActiveTroops.length" class="rok-troop-dock">
        <div class="dock-head">⚔ 活跃行军 ({{ slg.myActiveTroops.length }})</div>
        <div
          v-for="t in slg.myActiveTroops"
          :key="String(t.troopId)"
          class="dock-troop-card"
          :class="{ active: selectedTroopId === String(t.troopId) }"
          @click="focusTroop(t)"
        >
          <div class="troop-row">
            <strong>{{ unitClassName(Number(t.primaryUnitClass || 1)) }} #{{ String(t.troopId).slice(-4) }}</strong>
            <span class="troop-state">{{ troopStateLabel(Number(t.state || 0)) }}</span>
          </div>
          <div class="troop-sub">兵力 {{ Number(t.currentTroops ?? 0).toLocaleString() }}</div>
          <template v-if="Number(t.state || 0) === proto.SlgTroopState.SlgTroopGathering">
            <div class="dock-gather-box">
              <div class="dock-gather-row">
                <span>
                  {{ resourceMeta(t.carriedResourceItemId).icon }}
                  {{ resourceMeta(t.carriedResourceItemId).name }}
                  {{ getLiveTroopGather(t).carried.toLocaleString() }}
                  <template v-if="getLiveTroopGather(t).loadCap > 0">
                    / {{ formatCompact(getLiveTroopGather(t).loadCap) }}
                  </template>
                </span>
                <span class="dock-gather-eta">
                  {{ getLiveTroopGather(t).remainSec > 0 ? `剩 ${formatDuration(getLiveTroopGather(t).remainSec)}` : `${getLiveTroopGather(t).pct}%` }}
                </span>
              </div>
              <div v-if="getLiveTroopGather(t).loadCap > 0" class="dock-gather-bar">
                <div class="dock-gather-fill" :style="{ width: `${getLiveTroopGather(t).pct}%` }" />
              </div>
            </div>
          </template>
          <div
            v-else-if="Number(t.state || 0) === proto.SlgTroopState.SlgTroopReturning && Number(t.carriedAmount ?? 0) > 0"
            class="dock-return-loot"
          >
            携带 {{ resourceMeta(t.carriedResourceItemId).icon }} {{ Number(t.carriedAmount ?? 0).toLocaleString() }} 返城中
          </div>
          <div class="troop-ops">
            <button
              v-if="Number(t.state || 0) !== proto.SlgTroopState.SlgTroopGathering"
              class="op-btn gold"
              @click.stop="slg.speedupMarch(String(t.troopId))"
            >
              ⚡加速
            </button>
            <button class="op-btn red" @click.stop="slg.recallMarch(String(t.troopId))">↩撤军</button>
          </div>
        </div>
      </div>
    </aside>

    <!-- ==================== 左下角：万国觉醒经典蓝金双圆钮（上方雷达搜索 + 下方超大回城内）+ 底部暗色广播条 ==================== -->
    <div class="rok-bottom-left-cluster">
      <!-- 弹出式精美雷达搜索抽屉 -->
      <transition name="fade-slide">
        <div v-if="showRadarDrawer" class="rok-radar-drawer">
          <div class="radar-drawer-head">
            <span>🔭 斥候雷达探索</span>
            <button class="drawer-close" @click="showRadarDrawer = false">✕</button>
          </div>
          <div class="radar-grid">
            <button class="radar-tile" @click="doRadarSearch(proto.SlgMapObjType.SlgMapObjMonster)">
              <span class="tile-ico">👹</span><span>荒野蛮族</span>
            </button>
            <button class="radar-tile" @click="doRadarSearch(proto.SlgMapObjType.SlgMapObjEliteBoss)">
              <span class="tile-ico">🐉</span><span>暗焰龙巢</span>
            </button>
            <button class="radar-tile" @click="doRadarSearch(proto.SlgMapObjType.SlgMapObjFarmNode)">
              <span class="tile-ico">🌾</span><span>丰饶农田</span>
            </button>
            <button class="radar-tile" @click="doRadarSearch(proto.SlgMapObjType.SlgMapObjWoodNode)">
              <span class="tile-ico">🪵</span><span>古林伐木</span>
            </button>
            <button class="radar-tile" @click="doRadarSearch(proto.SlgMapObjType.SlgMapObjStoneNode)">
              <span class="tile-ico">🪨</span><span>晶石矿脉</span>
            </button>
            <button class="radar-tile" @click="doRadarSearch(proto.SlgMapObjType.SlgMapObjGoldNode)">
              <span class="tile-ico">🪙</span><span>皇家金矿</span>
            </button>
            <button class="radar-tile" @click="doRadarSearch(proto.SlgMapObjType.SlgMapObjDiscovery)">
              <span class="tile-ico">✨</span><span>神秘遗迹</span>
            </button>
          </div>
        </div>
      </transition>

      <!-- 上圆钮：万国觉醒标志性“瞄准镜放大镜”蓝金搜索钮 -->
      <button
        class="rok-medallion md search-btn"
        :class="{ active: showRadarDrawer }"
        title="搜索野怪 / 矿点 / 遗迹"
        @click="showRadarDrawer = !showRadarDrawer"
      >
        <svg viewBox="0 0 40 40" class="medallion-svg">
          <!-- 放大镜镜圈 -->
          <circle cx="17.5" cy="17.5" r="9.2" fill="none" stroke="#ffffff" stroke-width="3.2"/>
          <!-- 镜内准星十字 -->
          <line x1="17.5" y1="11.5" x2="17.5" y2="23.5" stroke="#ffffff" stroke-width="2" stroke-linecap="round"/>
          <line x1="11.5" y1="17.5" x2="23.5" y2="17.5" stroke="#ffffff" stroke-width="2" stroke-linecap="round"/>
          <!-- 放大镜手柄 -->
          <line x1="24.5" y1="24.5" x2="32.5" y2="32.5" stroke="#ffffff" stroke-width="4.2" stroke-linecap="round"/>
        </svg>
      </button>

      <!-- 底部主行：超大蓝金“回城内”城堡钮 + 万国觉醒风半透明王国播报条 -->
      <div class="rok-bottom-left-row">
        <button class="rok-medallion xl city-btn" title="切换进入 2.5D 内城" @click="slg.viewMode = 'city'">
          <svg viewBox="0 0 48 48" class="medallion-svg-xl">
            <path
              d="M11 37V21h4v-7h5v4h8v-4h5v7h4v16H28v-8a4 4 0 00-8 0v8H11zm3-22v-4h4v4h-4zm16 0v-4h4v4h-4zm-8 0v-5h4v5h-4z"
              fill="#ffffff"
            />
          </svg>
        </button>

        <div class="rok-chat-ticker">
          <div class="ticker-icon">
            <svg viewBox="0 0 24 24" class="svg-chat">
              <path d="M4 5h16a2 2 0 012 2v9a2 2 0 01-2 2H9l-5 4v-4H4a2 2 0 01-2-2V7a2 2 0 012-2zm3 4v2h10V9H7zm0 4v2h7v-2H7z" fill="#ffffff"/>
            </svg>
          </div>
          <div class="ticker-lines">
            <div class="t-line">
              <span class="t-tag">[王国播报]</span>
              <span>欢迎执政官 {{ game.player?.nickname || '领主' }} 莅临 S{{ slg.citySnapshot?.sectorId || 1 }} 大地图，滚轮可平滑无极缩放！</span>
            </div>
            <div class="t-line">
              <span class="t-tag cyan">[坐标导航]</span>
              <span class="t-link" @click="slg.jumpCameraTo(slg.myCityPos.x, slg.myCityPos.y, 1.05)">
                我的主城 ({{ slg.myCityPos.x }}, {{ slg.myCityPos.y }})
              </span>
              <span v-if="slg.myActiveTroops.length"> · 当前 {{ slg.myActiveTroops.length }} 支军团正在野外行军</span>
              <span v-else> · 点击建筑或点击左上方 🔍 搜索目标出征</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- ==================== 右下角：万国觉醒风蓝金圆钮功能矩阵 ==================== -->
    <footer class="rok-bottom-right">
      <button class="rok-medallion-item" @click="showHeroes = true">
        <span class="rok-medallion sm">
          <svg viewBox="0 0 36 36" class="medallion-svg-sm">
            <!-- 统帅头盔矢量图标 -->
            <path d="M18 6c-6 0-10 4.5-10 10.5V24l4 3h12l4-3v-7.5C28 10.5 24 6 18 6zm-5 12h10v2.5l-5 2-5-2V18z" fill="#ffffff"/>
            <path d="M16 4h4v4h-4z" fill="#fde047"/>
          </svg>
        </span>
        <span class="medallion-label">统帅</span>
      </button>

      <button class="rok-medallion-item" @click="showFormation = true">
        <span class="rok-medallion sm">
          <svg viewBox="0 0 36 36" class="medallion-svg-sm">
            <!-- 预设编队阵型矢量图标 -->
            <rect x="8" y="9" width="6" height="6" rx="1.5" fill="#ffffff"/>
            <rect x="17" y="10.5" width="11" height="3" rx="1.5" fill="#ffffff"/>
            <rect x="8" y="18" width="6" height="6" rx="1.5" fill="#fde047"/>
            <rect x="17" y="19.5" width="11" height="3" rx="1.5" fill="#ffffff"/>
            <rect x="8" y="27" width="6" height="3" rx="1.2" fill="#ffffff"/>
            <rect x="17" y="27" width="11" height="3" rx="1.2" fill="#ffffff"/>
          </svg>
        </span>
        <span class="medallion-label">编队</span>
      </button>

      <button class="rok-medallion-item" @click="showAllianceWar = true">
        <span class="rok-medallion sm">
          <svg viewBox="0 0 36 36" class="medallion-svg-sm">
            <!-- 联盟战旗盾牌矢量图标 -->
            <path d="M18 5l10 4v8.5c0 6-4.2 10.7-10 12.5-5.8-1.8-10-6.5-10-12.5V9l10-4zm0 5.2L12.5 12v5.2c0 3.7 2.4 6.8 5.5 8 3.1-1.2 5.5-4.3 5.5-8V12L18 10.2z" fill="#ffffff"/>
          </svg>
        </span>
        <span class="medallion-label">联盟</span>
      </button>

      <button class="rok-medallion-item" @click="openMoveCamp()">
        <span class="rok-medallion sm">
          <svg viewBox="0 0 36 36" class="medallion-svg-sm">
            <!-- 扎营军帐矢量图标 -->
            <path d="M18 7L6 27h24L18 7zm0 8.5l4.2 11.5h-8.4L18 15.5z" fill="#ffffff"/>
          </svg>
        </span>
        <span class="medallion-label">扎营</span>
      </button>

      <button class="rok-medallion-item" @click="showMigrate = true">
        <span class="rok-medallion sm">
          <svg viewBox="0 0 36 36" class="medallion-svg-sm">
            <!-- 迁服罗盘地球图标 -->
            <circle cx="18" cy="18" r="10.5" fill="none" stroke="#ffffff" stroke-width="2.4"/>
            <ellipse cx="18" cy="18" rx="5" ry="10.5" fill="none" stroke="#ffffff" stroke-width="1.8"/>
            <line x1="7.5" y1="18" x2="28.5" y2="18" stroke="#ffffff" stroke-width="1.8"/>
          </svg>
        </span>
        <span class="medallion-label">迁服</span>
      </button>

      <button class="rok-medallion-item" @click="showKvk = true">
        <span class="rok-medallion sm kvk-ring">
          <svg viewBox="0 0 36 36" class="medallion-svg-sm">
            <!-- 跨服双剑交叉矢量图标 -->
            <path d="M10 8l3 0 5 7 5-7 3 0-6 9 6 9-3 0-5-7-5 7-3 0 6-9-6-9z" fill="#fde047"/>
          </svg>
          <span class="red-dot-badge">KvK</span>
        </span>
        <span class="medallion-label">跨服战</span>
      </button>

      <button class="rok-medallion-item" @click="slg.leaveSlgToLobby()">
        <span class="rok-medallion sm exit-ring">
          <svg viewBox="0 0 36 36" class="medallion-svg-sm">
            <path d="M15 9H9v18h6v-2.5h-3.5v-13H15V9zm6.5 3.5L27 18l-5.5 5.5-1.8-1.8 2.4-2.4H14v-2.6h8.1l-2.4-2.4 1.8-1.8z" fill="#ffffff"/>
          </svg>
        </span>
        <span class="medallion-label">大厅</span>
      </button>
    </footer>

    <!-- ==================== 选中实体精巧操作浮卡 ==================== -->
    <div v-if="selectedObj" class="rok-inspect-card">
      <header class="inspect-head">
        <div class="inspect-title-box">
          <span class="inspect-lv-hex">{{ selectedObj.level }}</span>
          <div>
            <strong>{{ cleanObjName(selectedObj) }}</strong>
            <small>
              坐标 ({{ selectedObj.x }}, {{ selectedObj.y }}) ·
              <span v-if="isSelectedMyCity" class="faction-tag mine">🟢 我的主城</span>
              <span v-else-if="isSelectedAllyCity" class="faction-tag ally">🔵 同盟盟友 [{{ selectedObj.guildName }}]</span>
              <span v-else-if="isSelectedEnemyCity" class="faction-tag enemy">
                🔴 敌对领主{{ selectedObj.guildName ? ` [${selectedObj.guildName}]` : '（无联盟）' }}
              </span>
              <span v-else-if="isSelectedAllyBuilding" class="faction-tag ally">
                🔵 本盟占领 [{{ selectedObj.guildName }}]
              </span>
              <span v-else-if="selectedResourceInfo?.isMyGathering" class="faction-tag mine">🟢 我的部队采集中</span>
              <span v-else-if="selectedResourceInfo?.isAllyGathering" class="faction-tag ally">
                🔵 盟友采集中{{ selectedResourceInfo.gatheringGuildName ? ` [${selectedResourceInfo.gatheringGuildName}]` : '' }}
              </span>
              <span v-else-if="selectedResourceInfo?.isGathering" class="faction-tag enemy">
                🔴 敌方采集中{{ selectedResourceInfo.gatheringGuildName ? ` [${selectedResourceInfo.gatheringGuildName}]` : '' }}
              </span>
              <template v-else>{{ selectedObj.guildName ? `[${selectedObj.guildName}]` : '中立目标' }}</template>
            </small>
          </div>
        </div>
        <button class="close-x" @click="selectedObjId = null; slg.clearSearchBeacon()">✕</button>
      </header>

      <!-- 资源点专属：储量 + 正在采集进度与预计完成时间 -->
      <div v-if="isResourceNode(selectedObj.objType) && selectedResourceInfo" class="inspect-res-panel">
        <div class="res-meta-row">
          <span class="res-tag" :style="{ color: selectedResourceInfo.res.color }">
            {{ selectedResourceInfo.res.icon }} 产出：{{ selectedResourceInfo.res.name }}
          </span>
          <span v-if="selectedResourceInfo.baseRate > 0" class="res-rate">
            基础速率 {{ selectedResourceInfo.baseRate.toLocaleString() }}/分
          </span>
        </div>

        <div class="res-progress-block">
          <div class="res-progress-label">
            <span>矿点储量</span>
            <strong v-if="selectedResourceInfo.total > 0">
              {{ selectedResourceInfo.remain.toLocaleString() }} / {{ selectedResourceInfo.total.toLocaleString() }}
              ({{ selectedResourceInfo.remainPct }}%)
            </strong>
            <strong v-else>读取储量中...</strong>
          </div>
          <div class="res-bar-track">
            <div class="res-bar-fill reserve" :style="{ width: `${selectedResourceInfo.remainPct}%` }" />
          </div>
        </div>

        <div v-if="selectedResourceInfo.isGathering" class="gather-live-card">
          <div class="gather-live-head">
            <span class="gather-who">
              ⛏ 采集中 ·
              <strong>
                {{
                  selectedResourceInfo.isMyGathering
                    ? '我的部队'
                    : selectedResourceInfo.isAllyGathering
                      ? `盟友 · ${selectedResourceInfo.gatheringPlayerName || '领主部队'}`
                      : (selectedResourceInfo.gatheringPlayerName || '领主部队')
                }}
              </strong>
              <small v-if="selectedResourceInfo.gatheringTroopCount > 0">
                ({{ selectedResourceInfo.gatheringTroopCount.toLocaleString() }} 兵)
              </small>
            </span>
            <span v-if="selectedResourceInfo.speedPerMin > 0" class="gather-speed">
              {{ selectedResourceInfo.speedPerMin.toLocaleString() }}/分
            </span>
          </div>
          <div class="res-bar-track lg">
            <div class="res-bar-fill active" :style="{ width: `${selectedResourceInfo.gatherPct}%` }" />
          </div>
          <div class="gather-live-foot">
            <span>
              已采集 {{ selectedResourceInfo.res.icon }}
              <strong>{{ selectedResourceInfo.gathered.toLocaleString() }}</strong>
              <template v-if="selectedResourceInfo.sessionTarget > 0">
                / {{ selectedResourceInfo.sessionTarget.toLocaleString() }} ({{ selectedResourceInfo.gatherPct }}%)
              </template>
            </span>
            <span class="gather-eta">
              {{ selectedResourceInfo.remainSec > 0 ? `预计剩余 ${formatDuration(selectedResourceInfo.remainSec)}` : '即将完成' }}
            </span>
          </div>
        </div>
      </div>

      <!-- 玩家主城专属：和平护盾倒计时 + 城墙耐久血条 + 燃烧状态 + 战力 -->
      <div v-else-if="selectedObj.objType === 1 && selectedCityInfo" class="inspect-city-panel">
        <div v-if="selectedCityInfo.shieldRemainSec > 0" class="city-shield-banner">
          <span>🛡 和平护盾保护中 · 剩余 <strong>{{ formatDuration(selectedCityInfo.shieldRemainSec) }}</strong></span>
          <small v-if="isSelectedMyCity">打怪/采集不破盾，主动攻打或侦查其他玩家将立即破盾</small>
        </div>

        <div class="res-progress-block">
          <div class="res-progress-label">
            <span>🧱 城墙耐久</span>
            <strong v-if="selectedCityInfo.maxWallHp > 0">
              {{ selectedCityInfo.wallHp.toLocaleString() }} / {{ selectedCityInfo.maxWallHp.toLocaleString() }}
              ({{ selectedCityInfo.wallPct }}%)
            </strong>
            <strong v-else>{{ selectedCityInfo.wallPct }}%</strong>
          </div>
          <div class="res-bar-track">
            <div
              class="res-bar-fill"
              :class="selectedCityInfo.wallPct > 50 ? 'active' : selectedCityInfo.wallPct > 25 ? 'warn' : 'danger'"
              :style="{ width: `${selectedCityInfo.wallPct}%` }"
            />
          </div>
          <div v-if="selectedCityInfo.isBurning" class="city-burn-banner">
            🔥 城墙燃烧中<template v-if="selectedCityInfo.burnRemainSec > 0"> · 剩余 {{ formatDuration(selectedCityInfo.burnRemainSec) }}</template>（耐久归零将被打飞随机迁城）
          </div>
        </div>

        <div v-if="selectedCityInfo.power > 0" class="city-power-row">
          <span>⚔ 领主战力：<strong>{{ selectedCityInfo.power.toLocaleString() }}</strong></span>
        </div>

        <div v-if="isSelectedEnemyCity && myShieldRemainSec > 0 && selectedCityInfo.shieldRemainSec <= 0" class="pvp-break-tip">
          ⚠ 提示：您当前处于和平护盾中，攻打或侦查该敌方主城将立即破除自身护盾！
        </div>
      </div>

      <!-- 非资源非主城目标简要详情（守军兵力 / 领主战力） -->
      <div
        v-else-if="selectedObjDetailMatch && (Number(selectedObjDetailMatch.garrisonTroopCount || 0) > 0 || Number(selectedObjDetailMatch.power || 0) > 0)"
        class="inspect-meta-strip"
      >
        <span v-if="Number(selectedObjDetailMatch.garrisonTroopCount || 0) > 0">
          🛡 守军兵力：<strong>{{ Number(selectedObjDetailMatch.garrisonTroopCount).toLocaleString() }}</strong>
        </span>
        <span v-if="Number(selectedObjDetailMatch.power || 0) > 0">
          ⚔ 领主战力：<strong>{{ Number(selectedObjDetailMatch.power).toLocaleString() }}</strong>
        </span>
      </div>

      <div class="inspect-actions">
        <!-- 点击自己主城：专属内城 / 护盾 / 迁城入口，绝不显示侦查或集结自己 -->
        <template v-if="isSelectedMyCity">
          <button class="rok-act-btn gold" @click="selectedObjId = null; slg.viewMode = 'city'">
            🏰 进入内城
          </button>
          <button class="rok-act-btn cyan" @click="slg.activatePeaceShield(50101); selectedObjId = null">
            🛡 开启护盾
          </button>
          <button class="rok-act-btn slate" @click="slg.relocateCity(1); selectedObjId = null">
            🎲 随机迁城
          </button>
          <button
            class="rok-act-btn slate"
            @click="slg.addBookmark(cleanObjName(selectedObj), Number(selectedObj.x), Number(selectedObj.y)); selectedObjId = null"
          >
            ⭐ 收藏坐标
          </button>
        </template>

        <template v-else>
          <button
            v-if="isResourceNode(selectedObj.objType) && selectedResourceInfo?.isMyGathering && selectedResourceInfo.gatheringTroopId"
            class="rok-act-btn red"
            @click="slg.recallMarch(selectedResourceInfo.gatheringTroopId); selectedObjId = null"
          >
            ↩ 撤回部队（带回已采资源）
          </button>
          <button
            v-else-if="isResourceNode(selectedObj.objType) && selectedResourceInfo?.isAllyGathering"
            class="rok-act-btn cyan"
            disabled
          >
            🤝 盟友采集中（不可抢夺）
          </button>
          <button
            v-else-if="isResourceNode(selectedObj.objType)"
            class="rok-act-btn"
            :class="selectedResourceInfo?.isGathering ? 'red' : 'green'"
            @click="openMarchForObj(selectedObj, proto.SlgMarchType.SlgMarchGatherResource, selectedResourceInfo?.isGathering ? '派出部队抢夺矿点' : '派出部队采集')"
          >
            {{ selectedResourceInfo?.isGathering ? '⚔ 抢夺矿点' : '🌾 采集资源' }}
          </button>
          <button
            v-if="selectedObj.objType === 6 || selectedObj.objType === 7"
            class="rok-act-btn red"
            @click="openMarchForObj(selectedObj, proto.SlgMarchType.SlgMarchAttackMonster, '讨伐野怪')"
          >
            ⚔ 讨伐攻击
          </button>
          <button
            v-if="isSelectedAllyCity"
            class="rok-act-btn cyan"
            disabled
          >
            🤝 同盟友军（不可攻击）
          </button>
          <button
            v-else-if="isSelectedEnemyCity && selectedCityInfo && selectedCityInfo.shieldRemainSec > 0"
            class="rok-act-btn cyan"
            disabled
          >
            🛡 目标护盾保护中（无法攻打）
          </button>
          <button
            v-else-if="isSelectedEnemyCity"
            class="rok-act-btn red"
            @click="openMarchForObj(selectedObj, proto.SlgMarchType.SlgMarchAttackCity, '攻打敌方主城')"
          >
            🔥 攻城掠夺
          </button>
          <button
            v-if="isSelectedAllyBuilding"
            class="rok-act-btn cyan"
            disabled
          >
            🤝 本盟已占领（不可攻击）
          </button>
          <button
            v-else-if="selectedObj.objType === 10 || selectedObj.objType === 11 || selectedObj.objType === 12"
            class="rok-act-btn red"
            @click="openMarchForObj(selectedObj, proto.SlgMarchType.SlgMarchAttackBuilding, '争夺战略据点')"
          >
            👑 攻占要塞
          </button>
          <button
            v-if="selectedObj.objType === 13"
            class="rok-act-btn cyan"
            @click="openMarchForObj(selectedObj, proto.SlgMarchType.SlgMarchExploreDiscovery, '探索远古遗迹')"
          >
            ✨ 探索遗迹
          </button>
          <button
            v-if="selectedObj.objType === 7 || (selectedObj.objType === 12 && !isSelectedAllyBuilding) || (isSelectedEnemyCity && !(selectedCityInfo && selectedCityInfo.shieldRemainSec > 0))"
            class="rok-act-btn gold"
            @click="openRallyCreate(selectedObj)"
          >
            🚩 发起集结
          </button>
          <button
            v-if="!isSelectedAllyCity && !isSelectedAllyBuilding && !selectedResourceInfo?.isMyGathering && !selectedResourceInfo?.isAllyGathering && !(isSelectedEnemyCity && selectedCityInfo && selectedCityInfo.shieldRemainSec > 0)"
            class="rok-act-btn slate"
            @click="slg.sendScout(Number(selectedObj.x), Number(selectedObj.y), Number(selectedObj.objId)); selectedObjId = null"
          >
            🦅 斥候侦查
          </button>
          <button
            class="rok-act-btn slate"
            @click="slg.addBookmark(cleanObjName(selectedObj), Number(selectedObj.x), Number(selectedObj.y)); selectedObjId = null"
          >
            ⭐ 收藏坐标
          </button>
        </template>
      </div>
    </div>

    <!-- ==================== 选中空地操作浮卡（定点迁城 / 扎营 / 插旗 / 收藏） ==================== -->
    <div v-else-if="selectedTile" class="rok-inspect-card">
      <header class="inspect-head">
        <div class="inspect-title-box">
          <span class="inspect-lv-hex">📍</span>
          <div>
            <strong>空地 ({{ selectedTile.x }}, {{ selectedTile.y }})</strong>
            <small>无实体占据 · 黄色虚线框为 2×2 主城迁城落点预览</small>
          </div>
        </div>
        <button class="close-x" @click="selectedTile = null">✕</button>
      </header>
      <div class="inspect-actions">
        <button
          class="rok-act-btn gold"
          @click="slg.relocateCity(2, selectedTile.x, selectedTile.y); selectedTile = null"
        >
          🏰 定点迁城至此
        </button>
        <button
          class="rok-act-btn green"
          @click="openMarchToEmptyTile(selectedTile.x, selectedTile.y)"
        >
          ⛺ 行军扎营
        </button>
        <button
          class="rok-act-btn cyan"
          @click="slg.buildGuildFlag(proto.SlgMapObjType.SlgMapObjAllianceFlag, selectedTile.x, selectedTile.y); selectedTile = null"
        >
          🚩 在此插旗
        </button>
        <button
          class="rok-act-btn slate"
          @click="slg.addBookmark(`空地(${selectedTile.x},${selectedTile.y})`, selectedTile.x, selectedTile.y); selectedTile = null"
        >
          ⭐ 收藏坐标
        </button>
      </div>
    </div>

    <!-- ==================== 坐标定位跳转居中弹窗 ==================== -->
    <transition name="fade-slide">
      <div
        v-if="showCoordJump"
        class="rok-coord-backdrop"
        @click.stop
        @mousedown.stop
        @mouseup.stop
        @wheel.stop.prevent
      >
        <div class="rok-coord-modal" @click.stop>
          <div class="coord-pop-head">
            <span>🎯 坐标定位跳转</span>
            <button class="drawer-close" @click="showCoordJump = false">✕</button>
          </div>
          <div class="coord-pop-inputs">
            <label>
              <span>X</span>
              <input
                v-model.number="jumpInputX"
                type="number"
                :min="0"
                :max="slg.mapSize - 1"
                @keyup.enter="submitCoordJump"
              />
            </label>
            <label>
              <span>Y</span>
              <input
                v-model.number="jumpInputY"
                type="number"
                :min="0"
                :max="slg.mapSize - 1"
                @keyup.enter="submitCoordJump"
              />
            </label>
            <button class="coord-go-btn" @click="submitCoordJump">前往</button>
          </div>
          <div class="coord-pop-shortcuts">
            <button class="coord-shortcut-btn" @click="jumpToQuickCoord(slg.myCityPos.x, slg.myCityPos.y, '我的主城')">
              🏰 我的主城 ({{ slg.myCityPos.x }},{{ slg.myCityPos.y }})
            </button>
            <button class="coord-shortcut-btn" @click="jumpToQuickCoord(300, 300, '帝国王座')">
              👑 帝国王座 (300,300)
            </button>
          </div>
        </div>
      </div>
    </transition>

    <!-- ==================== 2.5D 万国觉醒风内城视图 ==================== -->
    <SlgInnerCityView
      v-if="slg.viewMode === 'city'"
      @to-world="slg.viewMode = 'world'"
      @open-heroes="showHeroes = true"
      @open-alliance="showAllianceWar = true"
      @open-migrate="showMigrate = true"
      @open-kvk="showKvk = true"
    />

    <!-- ==================== 业务弹窗 ==================== -->
    <SlgHeroFormationModal
      v-if="showHeroes"
      @close="showHeroes = false"
      @open-formation="showHeroes = false; showFormation = true"
    />
    <SlgFormationModal v-if="showFormation" @close="showFormation = false" />
    <SlgMigrateDialog v-if="showMigrate" @close="showMigrate = false" />
    <SlgKvkDialog v-if="showKvk" @close="showKvk = false" />
    <SlgAllianceWarModal
      v-if="showAllianceWar"
      @close="showAllianceWar = false"
      @join-rally="openRallyJoin"
    />
    <SlgMarchModal
      v-if="marchDialog"
      :mode="marchDialog.mode"
      :title="marchDialog.title"
      :march-type="marchDialog.marchType"
      :target-x="marchDialog.targetX"
      :target-y="marchDialog.targetY"
      :target-obj-id="marchDialog.targetObjId"
      :rally-id="marchDialog.rallyId"
      @close="marchDialog = null"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import { useGameStore } from '../../stores/gameStore'
import { useSlgStore } from '../../stores/slgStore'
import {
  computeVisibleWorldBounds,
  renderSlgWorldFrame,
  screenToWorld,
  worldToScreen,
  type SlgCameraState,
  type SlgSpriteAtlas,
} from '../../slg/slgWorldRenderer'

// 全套 2.5D 透明精灵资源（建筑、资源、野怪、环境森林山脉、四大兵种行军编队）
import castleUrl from '../../assets/slg/city/b_castle.png'
import wonderUrl from '../../assets/slg/wonder.png'
import dragonLairUrl from '../../assets/slg/dragon_lair.png'
import farmUrl from '../../assets/slg/farm.png'
import woodUrl from '../../assets/slg/city/b_wood.png'
import stoneUrl from '../../assets/slg/city/b_stone.png'
import goldUrl from '../../assets/slg/city/b_gold.png'
import barbarianUrl from '../../assets/slg/barbarian_camp.png'
import wallUrl from '../../assets/slg/city/b_wall.png'
import embassyUrl from '../../assets/slg/city/b_embassy.png'
import mageUrl from '../../assets/slg/city/b_mage.png'
import academyUrl from '../../assets/slg/city/b_academy.png'
import envTreesUrl from '../../assets/slg/env_trees.png'
import envMountainUrl from '../../assets/slg/env_mountain.png'
import unitInfantryUrl from '../../assets/slg/unit_infantry.png'
import unitCavalryUrl from '../../assets/slg/unit_cavalry.png'
import unitArcherUrl from '../../assets/slg/unit_archer.png'
import unitMageUrl from '../../assets/slg/unit_mage.png'
import unitInfantryWalkUrl from '../../assets/slg/world/unit_infantry_walk.png'
import unitCavalryWalkUrl from '../../assets/slg/world/unit_cavalry_walk.png'
import unitArcherWalkUrl from '../../assets/slg/world/unit_archer_walk.png'
import unitMageWalkUrl from '../../assets/slg/world/unit_mage_walk.png'
import unitInfantryWalkBackUrl from '../../assets/slg/world/unit_infantry_walk_back.png'
import unitCavalryWalkBackUrl from '../../assets/slg/world/unit_cavalry_walk_back.png'
import unitArcherWalkBackUrl from '../../assets/slg/world/unit_archer_walk_back.png'
import unitMageWalkBackUrl from '../../assets/slg/world/unit_mage_walk_back.png'
import unitInfantryAttackUrl from '../../assets/slg/world/unit_infantry_attack.png'
import unitCavalryAttackUrl from '../../assets/slg/world/unit_cavalry_attack.png'
import unitArcherAttackUrl from '../../assets/slg/world/unit_archer_attack.png'
import unitMageAttackUrl from '../../assets/slg/world/unit_mage_attack.png'

import SlgInnerCityView from './SlgInnerCityView.vue'
import SlgHeroFormationModal from './SlgHeroFormationModal.vue'
import SlgFormationModal from './SlgFormationModal.vue'
import SlgMarchModal from './SlgMarchModal.vue'
import SlgMigrateDialog from './SlgMigrateDialog.vue'
import SlgKvkDialog from './SlgKvkDialog.vue'
import SlgAllianceWarModal from './SlgAllianceWarModal.vue'

const game = useGameStore()
const slg = useSlgStore()

const canvasRef = ref<HTMLCanvasElement | null>(null)
const selectedObjId = ref<string | null>(null)
const selectedTile = ref<{ x: number; y: number } | null>(null)
const selectedTroopId = ref<string | null>(null)
const showRadarDrawer = ref(false)
const showHeroes = ref(false)
const showFormation = ref(false)
const showMigrate = ref(false)
const showKvk = ref(false)
const showAllianceWar = ref(false)
const showGridCoords = ref(false)
const showCoordJump = ref(false)
const jumpInputX = ref(300)
const jumpInputY = ref(300)

const marchDialog = ref<{
  mode: 'march' | 'rallyCreate' | 'rallyJoin'
  title: string
  marchType: proto.SlgMarchType
  targetX: number
  targetY: number
  targetObjId?: number
  rallyId?: number
} | null>(null)

const camera = reactive<SlgCameraState>({
  centerX: 300,
  centerY: 300,
  zoom: 1.0,
  targetZoom: 1.0,
})

const sprites: SlgSpriteAtlas = {}
let rafId = 0
let subTimer: ReturnType<typeof setTimeout> | null = null
let uiClockTimer: ReturnType<typeof setInterval> | null = null
const uiNowMs = ref(Date.now())
let dragging = false
let dragMoved = false
let lastDragX = 0
let lastDragY = 0

const selectedObj = computed(() => (selectedObjId.value ? slg.mapObjs[selectedObjId.value] ?? null : null))
const selectedObjDetailMatch = computed(() => {
  if (!selectedObjId.value || !slg.selectedObjDetail) return null
  return String(slg.selectedObjDetail.brief?.objId ?? '') === selectedObjId.value ? slg.selectedObjDetail : null
})

function resourceMeta(itemId?: number | null, objType?: number | null): { icon: string; name: string; color: string } {
  const id = Number(itemId || 0)
  const ot = Number(objType || 0)
  if (id === 50001 || ot === 2) return { icon: '🌾', name: '粮食', color: '#86efac' }
  if (id === 50002 || ot === 3) return { icon: '🪵', name: '木材', color: '#fbbf24' }
  if (id === 50003 || ot === 4) return { icon: '🪨', name: '石料', color: '#93c5fd' }
  if (id === 50004 || ot === 5) return { icon: '🪙', name: '金币', color: '#fde047' }
  return { icon: '⛏', name: '资源', color: '#fef08a' }
}

function formatDuration(totalSec: number): string {
  const sec = Math.max(0, Math.floor(totalSec))
  const h = Math.floor(sec / 3600)
  const m = Math.floor((sec % 3600) / 60)
  const s = sec % 60
  const pad = (v: number) => String(v).padStart(2, '0')
  if (h > 0) return `${h}:${pad(m)}:${pad(s)}`
  return `${pad(m)}:${pad(s)}`
}

function getLiveTroopGather(t: ProtoView<proto.ISlgTroopBrief>) {
  const tid = String(t.troopId)
  const syncedAt = slg.troopSyncAtMs[tid] ?? uiNowMs.value
  const elapsedSec = Math.max(0, Math.min(30, (uiNowMs.value - syncedAt) / 1000))
  const ratePerMin = Number(t.gatherRatePerMin ?? 0)
  const baseCarried = Number(t.carriedAmount ?? 0)
  const loadCap = Number(t.loadCap ?? 0)
  const carried = loadCap > 0
    ? Math.min(loadCap, Math.floor(baseCarried + (ratePerMin / 60) * elapsedSec))
    : Math.floor(baseCarried + (ratePerMin / 60) * elapsedSec)
  const pct = loadCap > 0 ? Math.min(100, Math.round((carried / loadCap) * 100)) : 0
  const remainCap = loadCap > 0 ? Math.max(0, loadCap - carried) : 0
  const remainSec = ratePerMin > 0 && remainCap > 0 ? Math.ceil(remainCap / (ratePerMin / 60)) : 0
  return { carried, loadCap, pct, ratePerMin, remainSec }
}

const selectedResourceInfo = computed(() => {
  const obj = selectedObj.value
  if (!obj || !isResourceNode(obj.objType)) return null
  const detail = selectedObjDetailMatch.value
  const res = resourceMeta(detail?.resourceItemId, obj.objType)

  // 优先使用详情中的采集部队信息，详情未返回时用视野内同目标采集部队兜底
  const fallbackTroop = Object.values(slg.mapTroops).find(
    t =>
      Number(t.state || 0) === proto.SlgTroopState.SlgTroopGathering &&
      (String(t.targetObjId || '') === String(obj.objId) ||
        (Number(t.targetX) === Number(obj.x) && Number(t.targetY) === Number(obj.y))),
  )

  const detailTroopId = detail && Number(detail.gatheringTroopId || 0) > 0 ? String(detail.gatheringTroopId) : ''
  const gatheringTroopId = detailTroopId || (fallbackTroop ? String(fallbackTroop.troopId) : '')
  const isGathering = Boolean(gatheringTroopId)
  const gatheringTroop = gatheringTroopId ? (slg.mapTroops[gatheringTroopId] ?? fallbackTroop) : fallbackTroop
  const gatheringPlayerId = detailTroopId
    ? String(detail?.gatheringPlayerId ?? '')
    : (fallbackTroop ? String(fallbackTroop.ownerPlayerId ?? '') : '')
  const isMyGathering = isGathering && game.myPlayerId !== '' && gatheringPlayerId === game.myPlayerId
  const gatheringOwnerCity = gatheringPlayerId
    ? Object.values(slg.mapObjs).find(o => o.objType === 1 && String(o.ownerPlayerId ?? '') === gatheringPlayerId)
    : undefined
  const detailGuildId = detail?.brief && Number(detail.brief.guildId || 0) > 0 ? String(detail.brief.guildId) : ''
  const troopGuildId = gatheringTroop && Number(gatheringTroop.guildId || 0) > 0 ? String(gatheringTroop.guildId) : ''
  const cityGuildId = gatheringOwnerCity && Number(gatheringOwnerCity.guildId || 0) > 0 ? String(gatheringOwnerCity.guildId) : ''
  const gatheringGuildId = detailGuildId || troopGuildId || cityGuildId
  const myGuildId = String(game.myGuild?.guildId ?? '')
  const isAllyGathering = isGathering && !isMyGathering && Boolean(myGuildId && myGuildId !== '0' && gatheringGuildId === myGuildId)
  const gatheringGuildName = String(
    detail?.occupyGuildName || detail?.brief?.guildName || gatheringOwnerCity?.guildName || '',
  )
  const gatheringPlayerName = detailTroopId
    ? String(detail?.gatheringPlayerName ?? '')
    : String(fallbackTroop?.ownerName ?? '')
  const gatheringTroopCount = detailTroopId
    ? Number(detail?.gatheringTroopCount ?? 0)
    : Number(fallbackTroop?.currentTroops ?? 0)

  const total = Number(detail?.totalResource ?? 0)
  const baseRate = Number(detail?.baseGatherRatePerMin ?? 0)
  const speedPerMin = detailTroopId
    ? Number(detail?.gatherSpeedPerMin ?? baseRate)
    : Number(fallbackTroop?.gatherRatePerMin ?? baseRate)
  const loadCap = detailTroopId
    ? Number(detail?.gatherLoadCap ?? 0)
    : Number(fallbackTroop?.loadCap ?? 0)

  const fetchedAt = detailTroopId
    ? (slg.selectedObjDetailFetchedAtMs || uiNowMs.value)
    : (fallbackTroop ? (slg.troopSyncAtMs[String(fallbackTroop.troopId)] ?? uiNowMs.value) : uiNowMs.value)
  const elapsedSec = isGathering ? Math.max(0, Math.min(30, (uiNowMs.value - fetchedAt) / 1000)) : 0
  const deltaGain = speedPerMin > 0 ? Math.floor((speedPerMin / 60) * elapsedSec) : 0

  const baseRemain = Number(detail?.remainResource ?? 0)
  const baseGathered = detailTroopId
    ? Number(detail?.gatheredAmount ?? 0)
    : Number(fallbackTroop?.carriedAmount ?? 0)

  const maxTakeFromNode = total > 0 ? baseRemain : Number.MAX_SAFE_INTEGER
  const maxTakeByCap = loadCap > 0 ? Math.max(0, loadCap - baseGathered) : Number.MAX_SAFE_INTEGER
  const actualDelta = Math.min(deltaGain, maxTakeFromNode, maxTakeByCap)

  const remain = total > 0 ? Math.max(0, baseRemain - actualDelta) : 0
  const remainPct = total > 0
    ? Math.max(0, Math.min(100, Math.round((remain / total) * 100)))
    : Math.max(0, Math.min(100, Math.round(Number(obj.hpRatioPermille ?? 1000) / 10)))

  const gathered = baseGathered + actualDelta
  const sessionTarget = loadCap > 0
    ? (total > 0 ? Math.min(loadCap, baseGathered + baseRemain) : loadCap)
    : (total > 0 ? baseGathered + baseRemain : 0)
  const gatherPct = sessionTarget > 0 ? Math.max(0, Math.min(100, Math.round((gathered / sessionTarget) * 100))) : 0

  const remainToFinish = sessionTarget > 0 ? Math.max(0, sessionTarget - gathered) : 0
  const remainSec = speedPerMin > 0 && remainToFinish > 0
    ? Math.ceil(remainToFinish / (speedPerMin / 60))
    : Math.max(0, Number(detail?.gatherRemainSec ?? 0) - Math.floor(elapsedSec))

  return {
    res,
    total,
    remain,
    remainPct,
    baseRate,
    isGathering,
    isMyGathering,
    isAllyGathering,
    gatheringGuildName,
    gatheringTroopId,
    gatheringPlayerName,
    gatheringTroopCount,
    gathered,
    loadCap,
    sessionTarget,
    gatherPct,
    speedPerMin,
    remainSec,
  }
})
const isSelectedMyCity = computed(() => {
  const obj = selectedObj.value
  if (!obj || obj.objType !== 1) return false
  return (
    (game.myPlayerId !== '' && String(obj.ownerPlayerId) === game.myPlayerId) ||
    (slg.citySnapshot?.cityObjId && String(obj.objId) === String(slg.citySnapshot.cityObjId))
  )
})
const isSelectedAllyCity = computed(() => {
  const obj = selectedObj.value
  if (!obj || obj.objType !== 1 || isSelectedMyCity.value) return false
  const myGuildId = String(game.myGuild?.guildId ?? '')
  return Boolean(myGuildId && myGuildId !== '0' && String(obj.guildId ?? '') === myGuildId)
})
const isSelectedAllyBuilding = computed(() => {
  const obj = selectedObj.value
  if (!obj || ![8, 9, 10, 11, 12].includes(Number(obj.objType))) return false
  const myGuildId = String(game.myGuild?.guildId ?? '')
  return Boolean(myGuildId && myGuildId !== '0' && String(obj.guildId ?? '') === myGuildId)
})
const isSelectedEnemyCity = computed(() => {
  const obj = selectedObj.value
  if (!obj || obj.objType !== 1) return false
  return !isSelectedMyCity.value && !isSelectedAllyCity.value
})
const myShieldRemainSec = computed(() => {
  const endMs = Number(slg.citySnapshot?.shieldEndTimeMs ?? 0)
  const serverNow = uiNowMs.value + slg.serverTimeOffsetMs
  return endMs > serverNow ? Math.ceil((endMs - serverNow) / 1000) : 0
})
const selectedCityInfo = computed(() => {
  const obj = selectedObj.value
  if (!obj || obj.objType !== 1) return null
  const detail = selectedObjDetailMatch.value
  const serverNow = uiNowMs.value + slg.serverTimeOffsetMs
  const shieldEndMs = isSelectedMyCity.value
    ? Math.max(Number(slg.citySnapshot?.shieldEndTimeMs ?? 0), Number(obj.shieldEndTimeMs ?? 0))
    : Number(obj.shieldEndTimeMs ?? 0)
  const shieldRemainSec = shieldEndMs > serverNow ? Math.ceil((shieldEndMs - serverNow) / 1000) : 0
  const maxWallHp = isSelectedMyCity.value
    ? Number(slg.citySnapshot?.maxWallHp ?? detail?.maxWallHp ?? 0)
    : Number(detail?.maxWallHp ?? 0)
  const wallHp = isSelectedMyCity.value
    ? Number(slg.citySnapshot?.wallHp ?? detail?.wallHp ?? 0)
    : Number(detail?.wallHp ?? 0)
  const wallPct = maxWallHp > 0
    ? Math.max(0, Math.min(100, Math.round((wallHp / maxWallHp) * 100)))
    : Math.max(0, Math.min(100, Math.round(Number(obj.hpRatioPermille ?? 1000) / 10)))
  const burnEndMs = isSelectedMyCity.value
    ? Math.max(Number(slg.citySnapshot?.burnEndTimeMs ?? 0), Number(detail?.burnEndTimeMs ?? 0))
    : Number(detail?.burnEndTimeMs ?? 0)
  const burnRemainSec = burnEndMs > serverNow ? Math.ceil((burnEndMs - serverNow) / 1000) : 0
  const isBurning = Boolean(obj.burning) || burnRemainSec > 0
  const power = isSelectedMyCity.value
    ? Number(slg.resources.power ?? detail?.power ?? 0)
    : Number(detail?.power ?? 0)
  return {
    shieldRemainSec,
    wallHp,
    maxWallHp,
    wallPct,
    isBurning,
    burnRemainSec,
    power,
  }
})
const castleLevel = computed(() => {
  const b = (slg.citySnapshot?.buildings ?? []).find(x => Number(x.buildingType) === 1)
  return Number(b?.level ?? 1)
})

watch(
  () => slg.cameraJumpTarget,
  target => {
    if (!target) return
    camera.centerX = target.x
    camera.centerY = target.y
    if (target.zoom) {
      camera.zoom = target.zoom
      camera.targetZoom = target.zoom
    }
    pushViewportSubscribe(true)
  },
)

watch(
  () => slg.searchBeacon,
  beacon => {
    if (!beacon) return
    // 搜索或坐标跳转定位到目标时强制居中；有实体 ID 时自动选中弹出详情卡
    camera.centerX = beacon.x
    camera.centerY = beacon.y
    camera.zoom = 1.18
    camera.targetZoom = 1.18
    if (beacon.objId) {
      selectedObjId.value = beacon.objId
      slg.requestObjDetail(beacon.objId)
    }
    pushViewportSubscribe(true)
  },
)

function toggleCoordJump() {
  showCoordJump.value = !showCoordJump.value
  if (showCoordJump.value) {
    jumpInputX.value = Math.round(camera.centerX)
    jumpInputY.value = Math.round(camera.centerY)
  }
}

function submitCoordJump() {
  const tx = Number.isFinite(jumpInputX.value) ? Math.max(0, Math.min(slg.mapSize - 1, Math.round(jumpInputX.value))) : 300
  const ty = Number.isFinite(jumpInputY.value) ? Math.max(0, Math.min(slg.mapSize - 1, Math.round(jumpInputY.value))) : 300
  jumpInputX.value = tx
  jumpInputY.value = ty
  showCoordJump.value = false
  slg.setCoordBeacon(tx, ty)
}

function jumpToQuickCoord(x: number, y: number, label: string) {
  showCoordJump.value = false
  slg.setCoordBeacon(x, y, label)
}

function loadImg(url: string): HTMLImageElement {
  const img = new Image()
  img.src = url
  return img
}

function formatCompact(n: number): string {
  if (n >= 100000) return `${(n / 10000).toFixed(1)}万`
  return n.toLocaleString()
}

function cleanObjName(obj: ProtoView<proto.ISlgMapObjBrief>): string {
  return (obj.name || `实体#${obj.objId}`).replace(/^Lv\.\d+\s*/i, '')
}

function unitClassName(cls: number): string {
  return ['', '步兵团', '骑兵团', '弓兵团', '法术团'][cls] || '军团'
}

function doRadarSearch(objType: proto.SlgMapObjType) {
  slg.searchMapObj(objType, 0)
  showRadarDrawer.value = false
}

function resizeCanvas() {
  const c = canvasRef.value
  if (!c) return
  const dpr = Math.min(window.devicePixelRatio || 1, 2)
  c.width = Math.floor(window.innerWidth * dpr)
  c.height = Math.floor(window.innerHeight * dpr)
  const ctx = c.getContext('2d')
  if (ctx) ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
}

function sendViewportSubscribeNow() {
  const w = window.innerWidth
  const h = window.innerHeight
  const bounds = computeVisibleWorldBounds(camera, w, h, slg.mapSize)
  const lod = camera.zoom < 0.36 ? 2 : camera.zoom < 0.65 ? 1 : 0
  slg.subscribeViewport(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY, lod)
}

/** 防抖视口订阅：缩放拖动结束后再统一拉取，彻底消除连续缩放时的视口抖动 */
function pushViewportSubscribe(force = false) {
  if (subTimer) {
    clearTimeout(subTimer)
    subTimer = null
  }
  if (force) {
    sendViewportSubscribeNow()
    return
  }
  subTimer = setTimeout(() => {
    subTimer = null
    sendViewportSubscribeNow()
  }, 240)
}

function adjustZoom(factor: number) {
  camera.targetZoom = Math.max(0.16, Math.min(2.35, camera.targetZoom * factor))
  pushViewportSubscribe()
}

function onWheel(e: WheelEvent) {
  const factor = e.deltaY < 0 ? 1.14 : 0.88
  camera.targetZoom = Math.max(0.16, Math.min(2.35, camera.targetZoom * factor))
  pushViewportSubscribe()
}

function onPointerDown(e: MouseEvent) {
  dragging = true
  dragMoved = false
  lastDragX = e.clientX
  lastDragY = e.clientY
}

function onPointerMove(e: MouseEvent) {
  if (!dragging) return
  const dx = e.clientX - lastDragX
  const dy = e.clientY - lastDragY
  if (Math.abs(dx) > 3 || Math.abs(dy) > 3) dragMoved = true
  lastDragX = e.clientX
  lastDragY = e.clientY

  const w = window.innerWidth
  const h = window.innerHeight
  const before = screenToWorld(w * 0.5, h * 0.5, camera, w, h)
  const after = screenToWorld(w * 0.5 - dx, h * 0.5 - dy, camera, w, h)
  camera.centerX = Math.max(0, Math.min(slg.mapSize - 1, camera.centerX + (after.wx - before.wx)))
  camera.centerY = Math.max(0, Math.min(slg.mapSize - 1, camera.centerY + (after.wy - before.wy)))
  pushViewportSubscribe()
}

function onPointerUp(e: MouseEvent) {
  if (!dragging) return
  dragging = false
  if (dragMoved) {
    pushViewportSubscribe(true)
    return
  }
  handleCanvasClick(e.clientX, e.clientY)
}

function handleCanvasClick(sx: number, sy: number) {
  const w = window.innerWidth
  const h = window.innerHeight
  if (camera.zoom < 0.30) {
    camera.targetZoom = 1.0
    pushViewportSubscribe(true)
    return
  }

  const clickedWorld = screenToWorld(sx, sy, camera, w, h)
  const tx = Math.max(0, Math.min(slg.mapSize - 1, Math.round(clickedWorld.wx)))
  const ty = Math.max(0, Math.min(slg.mapSize - 1, Math.round(clickedWorld.wy)))

  let hitObj: ProtoView<proto.ISlgMapObjBrief> | null = null
  let minHitDist = 48
  for (const obj of Object.values(slg.mapObjs)) {
    const pt = worldToScreen(Number(obj.x), Number(obj.y), camera, w, h)
    const d = Math.hypot(pt.sx - sx, pt.sy - sy)
    if (d < minHitDist) {
      minHitDist = d
      hitObj = obj
    }
  }
  if (hitObj) {
    const hitId = String(hitObj.objId)
    if (slg.searchBeacon && slg.searchBeacon.objId !== hitId) {
      slg.clearSearchBeacon()
    }
    selectedTile.value = null
    selectedObjId.value = hitId
    slg.requestObjDetail(hitId)
    return
  }

  if (selectedTroopId.value) {
    slg.redirectMarch(selectedTroopId.value, tx, ty, 0, 0, true)
    selectedTile.value = null
    return
  }
  selectedObjId.value = null
  slg.clearSearchBeacon()
  selectedTile.value = { x: tx, y: ty }
}

function focusTroop(t: ProtoView<proto.ISlgTroopBrief>) {
  selectedTroopId.value = String(t.troopId)
  if (Number(t.state || 0) === proto.SlgTroopState.SlgTroopGathering) {
    const gx = Number(t.targetX || (Number(t.curX ?? 0) / 100))
    const gy = Number(t.targetY || (Number(t.curY ?? 0) / 100))
    slg.jumpCameraTo(gx, gy, 1.15)
    if (Number(t.targetObjId || 0) > 0) {
      const oid = String(t.targetObjId)
      selectedObjId.value = oid
      slg.requestObjDetail(oid)
    }
    return
  }
  slg.jumpCameraTo(Number(t.curX ?? 0) / 100, Number(t.curY ?? 0) / 100, 1.15)
}

function isResourceNode(objType?: number | null): boolean {
  const t = Number(objType || 0)
  return t >= 2 && t <= 5
}

function troopStateLabel(s: number): string {
  const labels = ['空闲', '行军中', '扎营中', '采集中', '交战中', '驻防中', '返城中']
  return labels[s] ?? '活跃'
}

function openMarchForObj(obj: ProtoView<proto.ISlgMapObjBrief>, marchType: proto.SlgMarchType, title: string) {
  marchDialog.value = {
    mode: 'march',
    title,
    marchType,
    targetX: Number(obj.x),
    targetY: Number(obj.y),
    targetObjId: Number(obj.objId),
  }
  selectedObjId.value = null
}

function openRallyCreate(obj: ProtoView<proto.ISlgMapObjBrief>) {
  marchDialog.value = {
    mode: 'rallyCreate',
    title: `发起联盟集结 → ${cleanObjName(obj)}`,
    marchType: proto.SlgMarchType.SlgMarchRallyStart,
    targetX: Number(obj.x),
    targetY: Number(obj.y),
    targetObjId: Number(obj.objId),
  }
  selectedObjId.value = null
}

function openRallyJoin(rallyId: number) {
  showAllianceWar.value = false
  marchDialog.value = {
    mode: 'rallyJoin',
    title: `派兵驰援联盟集结 #${rallyId}`,
    marchType: proto.SlgMarchType.SlgMarchRallyJoin,
    targetX: Math.round(camera.centerX),
    targetY: Math.round(camera.centerY),
    rallyId,
  }
}

function openMoveCamp() {
  marchDialog.value = {
    mode: 'march',
    title: '自由行军野外扎营',
    marchType: proto.SlgMarchType.SlgMarchMoveAndCamp,
    targetX: Math.round(camera.centerX),
    targetY: Math.round(camera.centerY),
  }
}

function openMarchToEmptyTile(tx: number, ty: number) {
  marchDialog.value = {
    mode: 'march',
    title: `行军扎营 → (${tx}, ${ty})`,
    marchType: proto.SlgMarchType.SlgMarchMoveAndCamp,
    targetX: tx,
    targetY: ty,
  }
  selectedTile.value = null
}

function renderLoop() {
  // 丝滑指数插值缩放（无跳跃、无顿挫）
  const diff = camera.targetZoom - camera.zoom
  if (Math.abs(diff) > 0.0005) {
    camera.zoom += diff * 0.14
  } else {
    camera.zoom = camera.targetZoom
  }

  // 缩放 >= 2.15x 且视口中心贴近己方主城时，平滑无缝切入内城
  if (
    slg.viewMode === 'world' &&
    camera.zoom >= 2.15 &&
    Math.hypot(camera.centerX - slg.myCityPos.x, camera.centerY - slg.myCityPos.y) <= 8
  ) {
    camera.targetZoom = 1.15
    camera.zoom = 1.15
    slg.viewMode = 'city'
  }

  const c = canvasRef.value
  const ctx = c?.getContext('2d')
  if (c && ctx && slg.viewMode === 'world') {
    renderSlgWorldFrame({
      ctx,
      width: window.innerWidth,
      height: window.innerHeight,
      mapSize: slg.mapSize,
      camera,
      nowMs: Date.now(),
      serverTimeOffsetMs: slg.serverTimeOffsetMs,
      myPlayerId: game.myPlayerId,
      myGuildId: String(game.myGuild?.guildId ?? ''),
      selectedObjId: selectedObjId.value,
      selectedTroopId: selectedTroopId.value,
      objs: Object.values(slg.mapObjs),
      troops: Object.values(slg.mapTroops),
      troopSyncAtMs: slg.troopSyncAtMs,
      lines: Object.values(slg.marchLines),
      battles: Object.values(slg.activeBattles),
      macro: slg.macroMap,
      sprites,
      showGridCoords: showGridCoords.value,
      searchBeacon: slg.searchBeacon,
      selectedTile: selectedTile.value,
    })
  }
  rafId = requestAnimationFrame(renderLoop)
}

onMounted(() => {
  sprites.castle = loadImg(castleUrl)
  sprites.wonder = loadImg(wonderUrl)
  sprites.dragonLair = loadImg(dragonLairUrl)
  sprites.farm = loadImg(farmUrl)
  sprites.wood = loadImg(woodUrl)
  sprites.stone = loadImg(stoneUrl)
  sprites.gold = loadImg(goldUrl)
  sprites.barbarian = loadImg(barbarianUrl)
  sprites.wall = loadImg(wallUrl)
  sprites.embassy = loadImg(embassyUrl)
  sprites.mage = loadImg(mageUrl)
  sprites.academy = loadImg(academyUrl)
  sprites.envTrees = loadImg(envTreesUrl)
  sprites.envMountain = loadImg(envMountainUrl)
  sprites.unitInfantry = loadImg(unitInfantryUrl)
  sprites.unitCavalry = loadImg(unitCavalryUrl)
  sprites.unitArcher = loadImg(unitArcherUrl)
  sprites.unitMage = loadImg(unitMageUrl)
  sprites.unitInfantryWalk = loadImg(unitInfantryWalkUrl)
  sprites.unitCavalryWalk = loadImg(unitCavalryWalkUrl)
  sprites.unitArcherWalk = loadImg(unitArcherWalkUrl)
  sprites.unitMageWalk = loadImg(unitMageWalkUrl)
  sprites.unitInfantryWalkBack = loadImg(unitInfantryWalkBackUrl)
  sprites.unitCavalryWalkBack = loadImg(unitCavalryWalkBackUrl)
  sprites.unitArcherWalkBack = loadImg(unitArcherWalkBackUrl)
  sprites.unitMageWalkBack = loadImg(unitMageWalkBackUrl)
  sprites.unitInfantryAttack = loadImg(unitInfantryAttackUrl)
  sprites.unitCavalryAttack = loadImg(unitCavalryAttackUrl)
  sprites.unitArcherAttack = loadImg(unitArcherAttackUrl)
  sprites.unitMageAttack = loadImg(unitMageAttackUrl)

  resizeCanvas()
  window.addEventListener('resize', resizeCanvas)
  if (slg.myCityPos.x && slg.myCityPos.y) {
    camera.centerX = slg.myCityPos.x
    camera.centerY = slg.myCityPos.y
  }
  pushViewportSubscribe(true)
  uiClockTimer = setInterval(() => {
    uiNowMs.value = Date.now()
    if (
      selectedObjId.value &&
      selectedObj.value &&
      isResourceNode(selectedObj.value.objType) &&
      uiNowMs.value - slg.selectedObjDetailFetchedAtMs >= 10000
    ) {
      slg.requestObjDetail(selectedObjId.value)
    }
  }, 1000)
  rafId = requestAnimationFrame(renderLoop)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeCanvas)
  cancelAnimationFrame(rafId)
  if (subTimer) clearTimeout(subTimer)
  if (uiClockTimer) clearInterval(uiClockTimer)
})
</script>

<style scoped>
.slg-world-root {
  position: fixed;
  inset: 0;
  overflow: hidden;
  user-select: none;
  background: #8aa65d;
  color: #f8fafc;
  font-family: "PingFang SC", "Microsoft YaHei", system-ui, sans-serif;
}
.world-canvas {
  display: block;
  width: 100vw;
  height: 100vh;
  cursor: grab;
}
.world-canvas:active {
  cursor: grabbing;
}

/* ==================== 左上角：万国觉醒风领主徽章与坐标条 ==================== */
.rok-top-left {
  position: fixed;
  top: 10px;
  left: 12px;
  z-index: 120;
  pointer-events: none;
}
.rok-crest-wrap {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  pointer-events: auto;
}
.rok-avatar-medallion {
  position: relative;
  width: 56px;
  height: 56px;
  border-radius: 50%;
  background: linear-gradient(160deg, #ffe799 0%, #c88e2b 52%, #7a4e10 100%);
  padding: 3.5px;
  box-shadow: 0 5px 14px rgba(0, 0, 0, 0.45), inset 0 1px 2px rgba(255, 255, 255, 0.75);
  cursor: pointer;
  flex-shrink: 0;
  transition: transform 0.15s ease;
}
.rok-avatar-medallion:hover {
  transform: scale(1.05);
}
.rok-avatar-inner {
  width: 100%;
  height: 100%;
  border-radius: 50%;
  background: radial-gradient(circle at 32% 28%, #3b82f6, #1e40af 70%, #172554 100%);
  border: 2px solid #1e3a8a;
  display: grid;
  place-items: center;
}
.svg-icon-lg {
  width: 30px;
  height: 30px;
}
.rok-avatar-lv {
  position: absolute;
  bottom: -4px;
  right: -2px;
  min-width: 22px;
  height: 20px;
  padding: 0 5px;
  border-radius: 6px;
  background: linear-gradient(180deg, #ffffff, #cbd5e1);
  border: 1.5px solid #334155;
  color: #0f172a;
  font-size: 11px;
  font-weight: 800;
  display: grid;
  place-items: center;
  box-shadow: 0 2px 5px rgba(0, 0, 0, 0.45);
}
.rok-top-bars {
  display: flex;
  flex-direction: column;
  gap: 5px;
  margin-top: 2px;
}
.rok-bar-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.rok-power-plate {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 14px 0 9px;
  border-radius: 4px;
  background: linear-gradient(180deg, #f8fafc 0%, #dce3ec 55%, #b8c4d4 100%);
  border: 1.5px solid #64748b;
  box-shadow: 0 3px 8px rgba(0, 0, 0, 0.32), inset 0 1px 0 #ffffff;
  color: #1e293b;
}
.plate-sword {
  width: 15px;
  height: 15px;
}
.power-num {
  font-size: 14px;
  font-weight: 800;
  letter-spacing: 0.3px;
}
.rok-coord-strip {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 8px 0 10px;
  border-radius: 5px;
  background: rgba(24, 30, 20, 0.68);
  border: 1px solid rgba(255, 255, 255, 0.2);
  backdrop-filter: blur(4px);
  font-size: 12px;
  font-weight: 700;
  color: #f1f5f9;
  box-shadow: 0 3px 8px rgba(0, 0, 0, 0.25);
}
.coord-server {
  color: #fde047;
}
.coord-mini-btn {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border: none;
  border-radius: 4px;
  background: rgba(255, 255, 255, 0.14);
  color: #ffffff;
  cursor: pointer;
}
.coord-mini-btn:hover {
  background: rgba(255, 255, 255, 0.28);
}
.coord-star-btn {
  width: 22px;
  height: 22px;
  border-radius: 4px;
  border: 1px solid #f59e0b;
  background: linear-gradient(180deg, #fbbf24, #d97706);
  color: #ffffff;
  font-size: 13px;
  line-height: 1;
  display: grid;
  place-items: center;
  cursor: pointer;
  box-shadow: 0 2px 4px rgba(0, 0, 0, 0.35);
}
.rok-sub-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rok-vip-pill {
  padding: 2px 10px;
  border-radius: 999px;
  background: linear-gradient(180deg, rgba(180, 120, 24, 0.92), rgba(114, 70, 12, 0.92));
  border: 1px solid #fde047;
  font-size: 11px;
  font-weight: 700;
  color: #fef9c3;
  box-shadow: 0 2px 6px rgba(0, 0, 0, 0.3);
}
.rok-zoom-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(20, 28, 18, 0.65);
  border: 1px solid rgba(255, 255, 255, 0.18);
  font-size: 11px;
  color: #e2e8f0;
}
.rok-zoom-pill button {
  background: none;
  border: none;
  color: #fde047;
  font-weight: 800;
  cursor: pointer;
  padding: 0 3px;
}
.rok-grid-toggle {
  padding: 2px 9px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.72);
  border: 1px solid rgba(255, 255, 255, 0.24);
  color: #e2e8f0;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
  transition: all 0.15s ease;
}
.rok-grid-toggle:hover {
  border-color: #fde047;
  color: #fef08a;
}
.rok-grid-toggle.active {
  background: linear-gradient(180deg, rgba(250, 204, 21, 0.28), rgba(202, 138, 4, 0.32));
  border-color: #fde047;
  color: #fef08a;
  box-shadow: 0 0 10px rgba(250, 204, 21, 0.35);
}

/* ==================== 右上角：万国觉醒风清爽资源栏 ==================== */
.rok-top-right {
  position: fixed;
  top: 10px;
  right: 12px;
  z-index: 120;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 7px;
}
.rok-res-strip {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-radius: 8px;
  background: rgba(20, 26, 16, 0.72);
  border: 1px solid rgba(226, 200, 130, 0.45);
  backdrop-filter: blur(5px);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.32);
}
.rok-res-item {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 2px 7px;
  border-radius: 5px;
  background: rgba(0, 0, 0, 0.25);
  font-size: 12px;
  color: #f8fafc;
}
.rok-res-item.stamina {
  color: #fde047;
}
.rok-quick-chips {
  display: flex;
  gap: 6px;
}
.rok-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  border-radius: 999px;
  border: 1.5px solid rgba(255, 232, 168, 0.7);
  color: #ffffff;
  font-size: 11.5px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: 0 3px 8px rgba(0, 0, 0, 0.32);
  transition: transform 0.12s ease;
}
.rok-chip:hover {
  transform: translateY(-1px);
}
.rok-chip.cyan {
  background: linear-gradient(180deg, #0ea5e9, #0369a1);
}
.rok-chip.slate {
  background: linear-gradient(180deg, #475569, #1e293b);
}
.rok-chip.gold {
  background: linear-gradient(180deg, #eab308, #b45309);
  color: #1c130a;
}
.svg-mini {
  width: 13px;
  height: 13px;
}

/* ==================== 左侧行军与告警队列 ==================== */
.rok-left-stack {
  position: fixed;
  top: 84px;
  left: 12px;
  width: 210px;
  display: grid;
  gap: 8px;
  z-index: 120;
}
.rok-warn-chip {
  padding: 7px 10px;
  border-radius: 8px;
  background: linear-gradient(180deg, rgba(220, 38, 38, 0.94), rgba(153, 27, 27, 0.94));
  border: 1.5px solid #fca5a5;
  font-size: 11.5px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.4);
}
.rok-troop-dock {
  background: rgba(20, 26, 16, 0.78);
  border: 1.5px solid rgba(212, 175, 90, 0.65);
  border-radius: 10px;
  padding: 8px;
  backdrop-filter: blur(5px);
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.35);
}
.dock-head {
  font-size: 11.5px;
  font-weight: 800;
  color: #fde047;
  margin-bottom: 6px;
}
.dock-troop-card {
  padding: 6px 8px;
  border-radius: 7px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid transparent;
  margin-bottom: 5px;
  cursor: pointer;
}
.dock-troop-card.active {
  border-color: #fde047;
  background: rgba(250, 204, 21, 0.16);
}
.troop-row {
  display: flex;
  justify-content: space-between;
  font-size: 11.5px;
}
.troop-state {
  color: #86efac;
  font-weight: 700;
}
.troop-sub {
  font-size: 11px;
  color: #cbd5e1;
  margin: 2px 0 5px;
}
.dock-gather-box {
  margin: 2px 0 6px;
}
.dock-gather-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
  font-size: 10.5px;
  color: #fef08a;
  margin-bottom: 3px;
}
.dock-gather-eta {
  color: #86efac;
  font-weight: 700;
  white-space: nowrap;
}
.dock-gather-bar {
  height: 5px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.14);
  overflow: hidden;
}
.dock-gather-fill {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #22c55e, #fde047);
  transition: width 0.4s ease;
}
.dock-return-loot {
  font-size: 10.5px;
  color: #fde047;
  margin: 0 0 5px;
}
.troop-ops {
  display: flex;
  gap: 5px;
}
.op-btn {
  border: none;
  border-radius: 5px;
  padding: 2px 8px;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
}
.op-btn.gold {
  background: linear-gradient(180deg, #fbbf24, #d97706);
  color: #1c130a;
}
.op-btn.red {
  background: linear-gradient(180deg, #ef4444, #b91c1c);
  color: #ffffff;
}

/* ==================== 万国觉醒灵魂：光泽皇室蓝+立体雕金圆钮 ==================== */
.rok-medallion {
  position: relative;
  border-radius: 50%;
  border: none;
  padding: 0;
  display: grid;
  place-items: center;
  cursor: pointer;
  background:
    radial-gradient(circle at 35% 24%, rgba(125, 211, 252, 0.85) 0%, rgba(37, 132, 224, 0) 46%),
    radial-gradient(circle at 50% 60%, #1d78c8 0%, #0d4b8c 72%, #08305e 100%);
  box-shadow:
    0 0 0 3.5px #e6be6a,
    0 0 0 5.5px #6f4a14,
    0 7px 18px rgba(0, 0, 0, 0.55),
    inset 0 2px 5px rgba(255, 255, 255, 0.55),
    inset 0 -4px 8px rgba(4, 24, 52, 0.72);
  transition: transform 0.14s ease, filter 0.14s ease;
}
.rok-medallion:hover {
  transform: scale(1.06);
  filter: brightness(1.08);
}
.rok-medallion:active {
  transform: scale(0.96);
}
.rok-medallion.xl {
  width: 68px;
  height: 68px;
  box-shadow:
    0 0 0 4.5px #f0cb75,
    0 0 0 7px #6c4610,
    0 10px 22px rgba(0, 0, 0, 0.58),
    inset 0 3px 6px rgba(255, 255, 255, 0.62),
    inset 0 -5px 10px rgba(4, 24, 52, 0.75);
}
.rok-medallion.md {
  width: 52px;
  height: 52px;
}
.rok-medallion.sm {
  width: 48px;
  height: 48px;
}
.rok-medallion.search-btn.active {
  box-shadow:
    0 0 0 3.5px #fde047,
    0 0 0 6px #92400e,
    0 0 18px rgba(253, 224, 71, 0.75),
    inset 0 2px 5px rgba(255, 255, 255, 0.65);
}
.rok-medallion.kvk-ring {
  background:
    radial-gradient(circle at 35% 24%, rgba(252, 165, 165, 0.75) 0%, rgba(220, 38, 38, 0) 46%),
    radial-gradient(circle at 50% 60%, #dc2626 0%, #991b1b 72%, #5c0b0b 100%);
}
.rok-medallion.exit-ring {
  background:
    radial-gradient(circle at 35% 24%, rgba(203, 213, 225, 0.55) 0%, rgba(71, 85, 105, 0) 46%),
    radial-gradient(circle at 50% 60%, #475569 0%, #1e293b 78%, #0f172a 100%);
}
.medallion-svg {
  width: 32px;
  height: 32px;
  filter: drop-shadow(0 2px 2px rgba(0, 0, 0, 0.45));
}
.medallion-svg-xl {
  width: 42px;
  height: 42px;
  filter: drop-shadow(0 2px 3px rgba(0, 0, 0, 0.5));
}
.medallion-svg-sm {
  width: 28px;
  height: 28px;
  filter: drop-shadow(0 2px 2px rgba(0, 0, 0, 0.45));
}

/* ==================== 左下角集群：上方放大镜 + 下方大回城 + 播报条 ==================== */
.rok-bottom-left-cluster {
  position: fixed;
  bottom: 14px;
  left: 16px;
  z-index: 130;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 16px;
}
.rok-bottom-left-row {
  display: flex;
  align-items: flex-end;
  gap: 14px;
}
.rok-chat-ticker {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 7px 14px;
  min-width: 340px;
  max-width: min(460px, 44vw);
  border-radius: 8px;
  background: linear-gradient(90deg, rgba(16, 20, 14, 0.78), rgba(16, 20, 14, 0.56));
  border: 1px solid rgba(255, 255, 255, 0.12);
  backdrop-filter: blur(4px);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.35);
}
.ticker-icon {
  width: 24px;
  height: 24px;
  flex-shrink: 0;
  opacity: 0.9;
}
.svg-chat {
  width: 22px;
  height: 22px;
}
.ticker-lines {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 11.5px;
  line-height: 1.38;
  color: #e2e8f0;
  overflow: hidden;
}
.t-line {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.t-tag {
  color: #fde047;
  font-weight: 700;
  margin-right: 4px;
}
.t-tag.cyan {
  color: #38bdf8;
}
.t-link {
  color: #6ee743;
  font-weight: 700;
  cursor: pointer;
  text-decoration: underline;
}

/* 悬浮雷达搜索抽屉 */
.rok-radar-drawer {
  position: absolute;
  bottom: 146px;
  left: 0;
  width: 312px;
  padding: 12px;
  border-radius: 14px;
  background: linear-gradient(180deg, rgba(32, 42, 26, 0.95), rgba(18, 24, 15, 0.96));
  border: 2px solid #d4a84f;
  box-shadow: 0 14px 32px rgba(0, 0, 0, 0.58);
}
.radar-drawer-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
  font-size: 13px;
  font-weight: 800;
  color: #fde047;
}
.drawer-close {
  background: none;
  border: none;
  color: #cbd5e1;
  font-size: 15px;
  cursor: pointer;
}
.radar-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 7px;
}
.radar-tile {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 8px 4px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(212, 168, 79, 0.38);
  color: #f8fafc;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
  transition: background 0.12s ease, transform 0.12s ease;
}
.radar-tile:hover {
  background: rgba(250, 204, 21, 0.22);
  border-color: #fde047;
  transform: translateY(-1px);
}
.tile-ico {
  font-size: 18px;
}

/* ==================== 右下角：万国觉醒蓝金圆钮功能排 ==================== */
.rok-bottom-right {
  position: fixed;
  bottom: 14px;
  right: 16px;
  z-index: 130;
  display: flex;
  align-items: flex-end;
  gap: 14px;
}
.rok-medallion-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 5px;
  background: none;
  border: none;
  padding: 0;
  cursor: pointer;
}
.medallion-label {
  font-size: 11.5px;
  font-weight: 800;
  color: #ffffff;
  text-shadow: 0 1px 4px rgba(0, 0, 0, 0.95), 0 0 2px rgba(0, 0, 0, 0.95);
  letter-spacing: 0.4px;
}
.red-dot-badge {
  position: absolute;
  top: -5px;
  right: -6px;
  padding: 1px 5px;
  border-radius: 999px;
  background: linear-gradient(180deg, #ef4444, #b91c1c);
  border: 1.5px solid #ffffff;
  color: #ffffff;
  font-size: 9px;
  font-weight: 800;
  box-shadow: 0 2px 5px rgba(0, 0, 0, 0.5);
}

/* ==================== 选中实体精巧操作浮卡 ==================== */
.rok-inspect-card {
  position: fixed;
  bottom: 92px;
  left: 50%;
  transform: translateX(-50%);
  width: min(490px, 92vw);
  background: linear-gradient(180deg, rgba(36, 44, 28, 0.96), rgba(18, 24, 15, 0.96));
  border: 2px solid #d4a84f;
  border-radius: 14px;
  padding: 12px 14px;
  z-index: 200;
  box-shadow: 0 18px 40px rgba(0, 0, 0, 0.62);
}
.inspect-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}
.inspect-title-box {
  display: flex;
  align-items: center;
  gap: 10px;
}
.inspect-lv-hex {
  min-width: 28px;
  height: 26px;
  padding: 0 6px;
  border-radius: 6px;
  background: linear-gradient(180deg, #ffffff, #cbd5e1);
  border: 1.5px solid #334155;
  color: #0f172a;
  font-weight: 800;
  font-size: 13px;
  display: grid;
  place-items: center;
}
.inspect-head small {
  display: block;
  color: #cbd5e1;
  font-size: 11.5px;
  margin-top: 2px;
}
.close-x {
  background: none;
  border: none;
  color: #fde047;
  font-size: 16px;
  cursor: pointer;
}
.inspect-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}
.inspect-res-panel {
  margin-bottom: 10px;
  padding: 9px 10px;
  border-radius: 10px;
  background: rgba(15, 23, 18, 0.72);
  border: 1px solid rgba(212, 168, 79, 0.35);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.res-meta-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
}
.res-tag {
  font-weight: 800;
}
.res-rate {
  color: #cbd5e1;
  font-size: 11.5px;
}
.res-progress-block {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.res-progress-label {
  display: flex;
  justify-content: space-between;
  font-size: 11.5px;
  color: #cbd5e1;
}
.res-progress-label strong {
  color: #f8fafc;
}
.res-bar-track {
  height: 6px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.12);
  overflow: hidden;
}
.res-bar-track.lg {
  height: 8px;
}
.res-bar-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 0.35s ease;
}
.res-bar-fill.reserve {
  background: linear-gradient(90deg, #38bdf8, #818cf8);
}
.res-bar-fill.active {
  background: linear-gradient(90deg, #22c55e, #a3e635, #fde047);
}
.gather-live-card {
  padding: 8px 9px;
  border-radius: 8px;
  background: rgba(34, 197, 94, 0.12);
  border: 1px solid rgba(74, 222, 128, 0.45);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.gather-live-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  color: #dcfce7;
}
.gather-who small {
  color: #bbf7d0;
  margin-left: 3px;
}
.gather-speed {
  color: #fde047;
  font-weight: 800;
  font-size: 11.5px;
}
.gather-live-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 11.5px;
  color: #e2e8f0;
}
.gather-live-foot strong {
  color: #fef08a;
}
.gather-eta {
  color: #86efac;
  font-weight: 800;
}
.inspect-meta-strip {
  margin-bottom: 10px;
  padding: 7px 10px;
  border-radius: 8px;
  background: rgba(15, 23, 42, 0.55);
  border: 1px solid rgba(148, 163, 184, 0.25);
  display: flex;
  gap: 14px;
  font-size: 12px;
  color: #cbd5e1;
}
.inspect-meta-strip strong {
  color: #fef08a;
}
.rok-act-btn {
  padding: 7px 13px;
  border-radius: 8px;
  border: 1.5px solid rgba(255, 255, 255, 0.25);
  color: #ffffff;
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: 0 3px 8px rgba(0, 0, 0, 0.35);
}
.rok-act-btn.green { background: linear-gradient(180deg, #16a34a, #15803d); border-color: #86efac; }
.rok-act-btn.red { background: linear-gradient(180deg, #ef4444, #b91c1c); border-color: #fca5a5; }
.rok-act-btn.cyan { background: linear-gradient(180deg, #0ea5e9, #0369a1); border-color: #7dd3fc; }
.rok-act-btn.gold { background: linear-gradient(180deg, #f59e0b, #b45309); color: #1c130a; border-color: #fef08a; }
.rok-act-btn.slate { background: linear-gradient(180deg, #475569, #334155); }
.rok-act-btn:disabled {
  opacity: 0.72;
  cursor: not-allowed;
}
.rok-coord-wrap {
  position: relative;
}
.coord-xy.clickable {
  cursor: pointer;
}
.coord-xy.clickable:hover {
  color: #fde047;
}
.rok-coord-backdrop {
  position: fixed;
  inset: 0;
  z-index: 420;
  display: grid;
  place-items: center;
  background: rgba(8, 12, 8, 0.45);
  backdrop-filter: blur(2px);
}
.rok-coord-modal {
  width: min(340px, 90vw);
  padding: 14px 16px;
  border-radius: 14px;
  background: linear-gradient(180deg, rgba(34, 44, 28, 0.98), rgba(16, 22, 14, 0.98));
  border: 2px solid #d4a84f;
  box-shadow: 0 20px 44px rgba(0, 0, 0, 0.72);
}
.coord-pop-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  font-weight: 800;
  color: #fde047;
  margin-bottom: 8px;
}
.coord-pop-inputs {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
}
.coord-pop-inputs label {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 11.5px;
  font-weight: 800;
  color: #cbd5e1;
  flex: 1;
}
.coord-pop-inputs input {
  width: 100%;
  min-width: 0;
  padding: 4px 6px;
  border-radius: 6px;
  border: 1px solid rgba(212, 168, 79, 0.45);
  background: rgba(15, 23, 42, 0.85);
  color: #f8fafc;
  font-size: 12px;
  font-weight: 700;
}
.coord-go-btn {
  padding: 5px 11px;
  border-radius: 7px;
  border: 1px solid #fef08a;
  background: linear-gradient(180deg, #f59e0b, #b45309);
  color: #1c130a;
  font-size: 12px;
  font-weight: 800;
  cursor: pointer;
  white-space: nowrap;
}
.coord-pop-shortcuts {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.coord-shortcut-btn {
  flex: 1;
  padding: 4px 7px;
  border-radius: 6px;
  border: 1px solid rgba(255, 255, 255, 0.16);
  background: rgba(255, 255, 255, 0.08);
  color: #e2e8f0;
  font-size: 10.5px;
  font-weight: 700;
  cursor: pointer;
  white-space: nowrap;
}
.coord-shortcut-btn:hover {
  border-color: #fde047;
  color: #fef08a;
}
.rok-chip.cyan.shielded {
  box-shadow: 0 0 12px rgba(56, 189, 248, 0.6);
  border-color: #bae6fd;
}
.faction-tag {
  font-weight: 800;
}
.faction-tag.mine { color: #86efac; }
.faction-tag.ally { color: #67e8f9; }
.faction-tag.enemy { color: #fca5a5; }
.inspect-city-panel {
  margin-bottom: 10px;
  padding: 9px 10px;
  border-radius: 10px;
  background: rgba(15, 23, 18, 0.72);
  border: 1px solid rgba(212, 168, 79, 0.35);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.city-shield-banner {
  padding: 7px 9px;
  border-radius: 8px;
  background: rgba(14, 165, 233, 0.16);
  border: 1px solid rgba(125, 211, 252, 0.55);
  color: #e0f2fe;
  font-size: 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.city-shield-banner strong {
  color: #7dd3fc;
}
.city-shield-banner small {
  color: #bae6fd;
  font-size: 11px;
}
.res-bar-fill.warn {
  background: linear-gradient(90deg, #f59e0b, #fbbf24);
}
.res-bar-fill.danger {
  background: linear-gradient(90deg, #dc2626, #f87171);
}
.city-burn-banner {
  margin-top: 2px;
  font-size: 11.5px;
  font-weight: 700;
  color: #fb923c;
}
.city-power-row {
  font-size: 12px;
  color: #cbd5e1;
}
.city-power-row strong {
  color: #fef08a;
}
.pvp-break-tip {
  padding: 6px 8px;
  border-radius: 7px;
  background: rgba(245, 158, 11, 0.15);
  border: 1px solid rgba(251, 191, 36, 0.45);
  color: #fde68a;
  font-size: 11px;
  font-weight: 700;
}

.fade-slide-enter-active,
.fade-slide-leave-active {
  transition: opacity 0.16s ease, transform 0.16s ease;
}
.fade-slide-enter-from,
.fade-slide-leave-to {
  opacity: 0;
  transform: translateY(8px);
}
</style>
