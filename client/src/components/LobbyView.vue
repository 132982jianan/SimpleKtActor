<template>
  <main class="game-scene lobby">
    <header class="hud">
      <button class="profile" aria-label="玩家资料" @click="open('profile')">
        <span class="portrait">{{ initial }}</span>
        <span class="profile-copy">
          <strong>{{ store.player?.nickname }}</strong>
          <small>{{ store.player?.guildName || '自由玩家' }}</small>
        </span>
      </button>
      <div class="resources stats-row">
        <span title="大厅通用积分"><i class="stone white"></i>积分 <b>{{ store.player?.score ?? 0 }}</b></span>
        <span title="大厅通用豆子"><i class="coin"></i>豆子 <b class="beans">{{ String(store.player?.beans ?? 0) }}</b></span>
      </div>
      <button class="hud-options" aria-label="设置" @click="open('settings')"><img :src="icons.settings" alt="" /></button>
    </header>

    <!-- 多游戏大厅广场 -->
    <section class="plaza">
      <div class="plaza-head">
        <div class="mode"><span></span>多玩法棋牌大厅<span></span></div>
        <h1>松间游艺大厅</h1>
      </div>

      <!-- 统一匹配状态横幅（五子棋 / 斗地主 / 经典麻将 / 5v5 英雄峡谷 / 球球大作战互斥） -->
      <div v-if="anyMatching" class="match-banner" role="status">
        <div class="match-banner-copy">
          <span class="pulse-dot"></span>
          <strong v-if="store.matching">正在匹配 · 经典五子棋（{{ store.matchQueueSize }} / 2 人）</strong>
          <strong v-else-if="ddz.matching">正在匹配 · 欢乐斗地主 · {{ ddz.matchingTierName }}（{{ ddz.matchingQueueSize }} / 3 人）</strong>
          <strong v-else-if="mj.matching">正在匹配 · 经典大众麻将 · {{ mj.matchingTierName }}（{{ mj.matchingQueueSize }} / 4 人）</strong>
          <strong v-else-if="ball.matching">正在匹配 · 球球大作战 · {{ ball.matchingTierName }}（排队 {{ ball.matchingQueueCount }} 人）</strong>
          <strong v-else>正在匹配 · 5v5 英雄峡谷（{{ moba.pvpQueueSize }} / 10 人）</strong>
        </div>
        <button class="btn danger sm" @click="cancelCurrentMatch">取消匹配</button>
      </div>

      <!-- 可扩展多游戏卡片网格 -->
      <div class="game-grid">
        <!-- 卡片 1：经典五子棋 -->
        <article class="hall-card gomoku-card">
          <div class="card-top">
            <span class="game-seal">弈</span>
            <div>
              <small>双人对弈 · 经典无禁手</small>
              <h2>经典五子棋</h2>
            </div>
          </div>
          <p class="card-desc">十五路木盘黑白交锋，支持随时断线续盘与 72 小时棋谱回放。</p>
          <div class="card-tags">
            <span>入场 {{ globalConfig.matchEntryFee }} 豆</span>
            <span>胜 +{{ globalConfig.scoreWinDelta }} 积分</span>
          </div>
          <div class="card-actions">
            <button
              v-if="store.matching"
              class="gold-action compact"
              @click="store.cancelMatch()"
            >
              取消匹配
            </button>
            <button
              v-else
              class="gold-action compact"
              :disabled="ddz.matching || mj.matching || moba.matching || ball.matching"
              @click="store.startMatch()"
            >
              开始匹配 <small>›</small>
            </button>
            <button class="rule-link" @click="open('rules')">五子棋规则</button>
          </div>
        </article>

        <!-- 卡片 2：欢乐斗地主 -->
        <article class="hall-card ddz-card">
          <div class="card-top">
            <span class="game-seal ddz">牌</span>
            <div>
              <small>三人叫分 · 炸弹春天翻倍</small>
              <h2>欢乐斗地主</h2>
            </div>
          </div>
          <p class="card-desc">经典叫分抢地主，14 种标准牌型与智能提示，新手/进阶/大师多场次畅玩。</p>
          <div class="card-tags">
            <span>多档底分场次</span>
            <span>防负豆守恒结算</span>
            <span>超时自动托管</span>
          </div>
          <div class="card-actions">
            <button
              v-if="ddz.matching"
              class="gold-action compact"
              @click="ddz.cancelMatch()"
            >
              取消匹配
            </button>
            <button
              v-else
              class="gold-action compact"
              :disabled="store.matching || mj.matching || moba.matching || ball.matching"
              @click="open('ddzTiers')"
            >
              选择场次 <small>›</small>
            </button>
            <button class="rule-link" @click="open('ddzRules')">斗地主规则</button>
          </div>
        </article>

        <!-- 卡片 3：经典大众麻将 -->
        <article class="hall-card mj-card">
          <div class="card-top">
            <span class="game-seal mj">雀</span>
            <div>
              <small>四人经典 · 吃碰杠胡翻倍</small>
              <h2>经典大众麻将</h2>
            </div>
          </div>
          <p class="card-desc">136 张无花牌经典国粹，支持一炮多响、抢杠胡、合法听牌提示与四家明牌复盘。</p>
          <div class="card-tags">
            <span>20+ 番型翻倍</span>
            <span>一炮多响守恒</span>
            <span>分级托管</span>
          </div>
          <div class="card-actions">
            <button
              v-if="mj.matching"
              class="gold-action compact"
              @click="mj.cancelMatch()"
            >
              取消匹配
            </button>
            <button
              v-else
              class="gold-action compact"
              :disabled="store.matching || ddz.matching || moba.matching || ball.matching"
              @click="open('mjTiers')"
            >
              选择场次 <small>›</small>
            </button>
            <button class="rule-link" @click="open('mjRules')">麻将规则</button>
          </div>
        </article>

        <!-- 卡片 4：深海多人捕鱼 -->
        <article class="hall-card fish-card">
          <div class="card-top">
            <span class="game-seal fish">渔</span>
            <div>
              <small>4 座联机 · 10 人观战 · 实时同步</small>
              <h2>深海多人捕鱼</h2>
            </div>
          </div>
          <p class="card-desc">12 种卡通海鱼与 3 种特技鱼同屏巡游，纯血量 Boss 集火分红，随时进出与房内买弹连打。</p>
          <div class="card-tags">
            <span>闪电/冰冻/爆破</span>
            <span>Boss 伤害分红</span>
            <span>鱼潮编队来袭</span>
          </div>
          <div class="card-actions">
            <button
              class="gold-action compact"
              :disabled="anyMatching"
              @click="open('fishTiers')"
            >
              选择场次 <small>›</small>
            </button>
            <button class="rule-link" @click="open('fishRules')">捕鱼规则</button>
          </div>
        </article>

        <!-- 卡片 5：5v5 英雄峡谷 -->
        <article class="hall-card moba-card">
          <div class="card-top">
            <span class="game-seal moba">峡</span>
            <div>
              <small>3D 帧同步 · 10 英雄 · 20Hz</small>
              <h2>5v5 英雄峡谷</h2>
            </div>
          </div>
          <p class="card-desc">高仿经典三路 MOBA 写实 3D 峡谷！支持快速人机、好友约战开黑与 5v5 排位，全量 72h 帧同步复盘。</p>
          <div class="card-tags">
            <span>人机 / 约战 / 5v5</span>
            <span>战争迷雾 / 大小龙</span>
            <span>72h 3D 回放</span>
          </div>
          <div class="card-actions">
            <button
              v-if="moba.matching"
              class="gold-action compact"
              @click="moba.cancelPvpMatch()"
            >
              取消匹配
            </button>
            <button
              v-else
              class="gold-action compact"
              :disabled="store.matching || ddz.matching || mj.matching || ball.matching"
              @click="open('mobaEntry')"
            >
              进入峡谷 <small>›</small>
            </button>
            <button class="rule-link" @click="open('mobaRules')">峡谷规则</button>
          </div>
        </article>

        <!-- 卡片 6：球球大作战 -->
        <article class="hall-card ball-card">
          <div class="card-top">
            <span class="game-seal ball">球</span>
            <div>
              <small>30~50 人混战 · 动态 AOI · 60fps</small>
              <h2>球球大作战</h2>
            </div>
          </div>
          <p class="card-desc">大球吃小球实时吞噬！支持 Space 分身冲刺、W 吐孢子喂刺炸裂，三档场次掉落宝箱入背包。</p>
          <div class="card-tags">
            <span>三档场次</span>
            <span>分身 / 绿刺</span>
            <span>掉落宝箱</span>
          </div>
          <div class="card-actions">
            <button
              v-if="ball.matching"
              class="gold-action compact"
              @click="ball.cancelMatch()"
            >
              取消匹配
            </button>
            <button
              v-else
              class="gold-action compact"
              :disabled="store.matching || ddz.matching || mj.matching || moba.matching"
              @click="open('ballTiers')"
            >
              选择场次 <small>›</small>
            </button>
            <button class="rule-link" @click="open('ballRules')">球球规则</button>
          </div>
        </article>

        <!-- 卡片 7：王国远征 SLG -->
        <article class="hall-card slg-card">
          <div class="card-top">
            <span class="game-seal slg">王</span>
            <div>
              <small>600×600 无缝沙盘 · 实时战斗 · 跨服 KvK</small>
              <h2>王国远征 SLG</h2>
            </div>
          </div>
          <p class="card-desc">欧陆奇幻 2.5D 大地图自由行军与无极穿云缩放！内城 14 座建筑全开放，三层技能战斗引擎、联盟集结、三服互迁与跨服王座争霸。</p>
          <div class="card-tags">
            <span>自由行军 / A* 绕障</span>
            <span>三服迁服 / KvK</span>
            <span>全功能即开</span>
          </div>
          <div class="card-actions">
            <button
              class="gold-action compact"
              :disabled="anyMatching"
              @click="slg.enterSlgWorld()"
            >
              进入王国 <small>›</small>
            </button>
          </div>
        </article>
      </div>
    </section>

    <footer class="dock">
      <div class="location"><span class="mini-brand">松间游艺</span><small>多玩法大厅</small></div>
      <nav class="tabs" aria-label="大厅功能">
        <button
          v-for="item in entries"
          :key="item.id"
          class="launch"
          :aria-label="item.label"
          :aria-description="notices[item.id] || undefined"
          @click="open(item.id)"
        >
          <span class="medallion">
            <img :src="icons[item.id]" alt="" />
            <i v-if="item.id === 'friend' && store.pendingApplyCount" class="badge">{{ store.pendingApplyCount }}</i>
            <NoticeDot v-else-if="notices[item.id]" :label="notices[item.id]" />
          </span>
          <span>{{ item.label }}</span>
        </button>
      </nav>
      <time title="服务器时间（上海时区）">{{ clockText }}</time>
    </footer>

    <GameDialog
      v-if="panel && !(panel === 'history' && moba.replayPlayResp)"
      :key="panel"
      :title="title"
      :icon="panelIcon"
      :compact="!wide"
      @close="close"
    >
      <ChatPanel v-if="panel === 'chat'" @join-guild="open('guild')" />
      <RankPanel v-else-if="panel === 'rank'" />
      <FriendPanel v-else-if="panel === 'friend'" @private-chat="openPrivate" />
      <GuildPanel v-else-if="panel === 'guild'" @guild-chat="openGuild" />
      <ReplayHistoryPanel v-else-if="panel === 'history'" />
      <ActivityPanel v-else-if="panel === 'activity'" />
      <TaskPanel v-else-if="panel === 'tasks'" />
      <ShopPanel v-else-if="panel === 'shop'" />
      <AuctionPanel v-else-if="panel === 'auction'" />
      <MailPanel v-else-if="panel === 'mail'" />
      <ItemBagPanel v-else-if="panel === 'bag'" />
      <DdzTierDialog
        v-else-if="panel === 'ddzTiers'"
        @close="close"
        @goto-shop="open('shop')"
        @goto-tasks="open('tasks')"
      />
      <MjTierDialog
        v-else-if="panel === 'mjTiers'"
        @close="close"
        @goto-shop="open('shop')"
        @goto-tasks="open('tasks')"
      />
      <FishTierDialog
        v-else-if="panel === 'fishTiers'"
        @close="close"
      />
      <MobaEntryDialog
        v-else-if="panel === 'mobaEntry'"
        @close="close"
      />
      <BallTierDialog
        v-else-if="panel === 'ballTiers'"
        @close="close"
        @goto-shop="open('shop')"
        @goto-tasks="open('tasks')"
      />

      <!-- 三玩法个人资料 -->
      <div v-else-if="panel === 'profile'" class="profile-panel">
        <dl class="info">
          <dt>昵称</dt><dd>{{ store.player?.nickname }}</dd>
          <dt>玩家 ID</dt><dd>{{ store.myPlayerId }}</dd>
          <dt>所属公会</dt><dd>{{ store.player?.guildName || '未加入' }}</dd>
        </dl>
        <h4 class="stat-section-title">经典五子棋战绩</h4>
        <dl class="info">
          <dt>胜 / 负 / 平</dt>
          <dd>{{ gomokuStats.wins }} 胜　{{ gomokuStats.losses }} 负　{{ gomokuStats.draws }} 平</dd>
        </dl>
        <h4 class="stat-section-title">欢乐斗地主战绩</h4>
        <dl class="info">
          <dt>总战绩</dt>
          <dd>{{ ddzStats.wins }} 胜　{{ ddzStats.losses }} 负</dd>
          <dt>地主胜率</dt>
          <dd>{{ rateText(ddzStats.landlordWins, ddzStats.landlordGames) }}（{{ ddzStats.landlordWins }}/{{ ddzStats.landlordGames }}）</dd>
          <dt>农民胜率</dt>
          <dd>{{ rateText(ddzStats.farmerWins, ddzStats.farmerGames) }}（{{ ddzStats.farmerWins }}/{{ ddzStats.farmerGames }}）</dd>
          <dt>春天 / 反春</dt>
          <dd>{{ ddzStats.springCount }} 次</dd>
          <dt>历史最高倍数</dt>
          <dd>{{ ddzStats.maxMultiplier > 0 ? `×${ddzStats.maxMultiplier}` : '暂无' }}</dd>
        </dl>
        <h4 class="stat-section-title">经典麻将战绩</h4>
        <dl class="info">
          <dt>胜 / 负 / 平</dt>
          <dd>{{ mjStats.wins }} 胜　{{ mjStats.losses }} 负　{{ mjStats.draws }} 平</dd>
          <dt>自摸 / 接炮</dt>
          <dd>自摸 {{ mjStats.zimoWins }} 次　接炮 {{ mjStats.dianpaoWins }} 次</dd>
          <dt>点炮次数</dt>
          <dd>{{ mjStats.dianpaoCount }} 次</dd>
          <dt>最高番数 / 倍数</dt>
          <dd>{{ mjStats.maxMultiplier > 0 ? `${mjStats.maxFan} 番 · ×${mjStats.maxMultiplier}` : '暂无' }}</dd>
        </dl>
        <h4 class="stat-section-title">深海捕鱼战绩</h4>
        <dl class="info">
          <dt>当前子弹库存</dt>
          <dd>{{ String(store.player?.fishBullets ?? 0) }} 发</dd>
          <dt>累计捕获鱼数</dt>
          <dd>{{ fishStats.totalCaught }} 条（Boss {{ fishStats.bossCaught }} 次）</dd>
          <dt>累计发射子弹</dt>
          <dd>{{ fishStats.totalBulletsFired }} 发</dd>
          <dt>捕鱼总赢豆</dt>
          <dd>{{ fishStats.totalBeansEarned }} 豆（单鱼最高 {{ fishStats.maxSingleReward }} 豆）</dd>
        </dl>
        <h4 class="stat-section-title">5v5 英雄峡谷战绩</h4>
        <dl class="info">
          <dt>5v5 排位战绩</dt>
          <dd>{{ mobaStats.pvpWins }} 胜　{{ mobaStats.pvpLosses }} 负</dd>
          <dt>人机 / 约战</dt>
          <dd>人机 {{ mobaStats.botWins }} 胜 {{ mobaStats.botLosses }} 负 · 约战 {{ mobaStats.customGames }} 局</dd>
          <dt>累计 K / D / A</dt>
          <dd>{{ mobaStats.totalKills }} / {{ mobaStats.totalDeaths }} / {{ mobaStats.totalAssists }}（单局最高 {{ mobaStats.maxKills }} 杀）</dd>
          <dt>MVP / 推塔</dt>
          <dd>MVP {{ mobaStats.mvpCount }} 次 · 累计推塔 {{ mobaStats.totalTowers }} 座</dd>
        </dl>
        <h4 class="stat-section-title">球球大作战战绩</h4>
        <dl class="info">
          <dt>总对局 / 夺冠 / 前三</dt>
          <dd>{{ ballStats.games }} 局 · 夺冠 {{ ballStats.firstPlaceCount }} 次 · 前三 {{ ballStats.top3Count }} 次</dd>
          <dt>历史最高质量 / 击杀</dt>
          <dd>最高质量 {{ ballStats.bestMass }} · 累计吞噬 {{ ballStats.totalKills }} 次</dd>
          <dt>累计吞食彩豆</dt>
          <dd>{{ ballStats.totalFoodsEaten }} 颗</dd>
        </dl>
      </div>

      <div v-else-if="panel === 'settings'" class="settings">
        <p>当前账号　{{ store.lastLoginName }}</p>
        <button class="btn" @click="store.resetToLogin()">退出登录</button>
      </div>

      <div v-else-if="panel === 'ddzRules'" class="rules">
        <p>三人经典叫分制：随机首叫，依次选择不叫、1 分、2 分或 3 分；叫 3 分直定地主，三人均不叫自动流局重发。</p>
        <dl class="info">
          <dt>牌型规则</dt><dd>标准 14 种牌型（含顺子、连对、飞机、四带二、炸弹、王炸）</dd>
          <dt>翻倍机制</dt><dd>炸弹/王炸、春天/反春均 ×2，按场次封顶</dd>
          <dt>豆子结算</dt><dd>底分 × 最终倍数（地主 1v2 双份），防负豆守恒结算</dd>
          <dt>倒计时托管</dt><dd>叫分 {{ globalConfig.ddzBidTimeoutSec }}s / 出牌 {{ globalConfig.ddzPlayTimeoutSec }}s，超时或断线自动托管</dd>
        </dl>
        <p>断线重连自动恢复牌桌并解除托管，终局 72 小时内可在「对局历史」查看三家明牌复盘。</p>
      </div>

      <div v-else-if="panel === 'mjRules'" class="rules">
        <p>四人经典大众麻将（136 张无花牌）：随机定庄，庄家起手 14 张直接出牌，闲家 13 张，一局一结。</p>
        <dl class="info">
          <dt>核心操作</dt><dd>支持吃、碰、直杠、补杠、暗杠、自摸、点炮、抢杠胡与一炮多响</dd>
          <dt>翻倍番制</dt><dd>平胡 0 番（1 倍）起胡，约 20 种番型累加，2^总番 封顶至场次上限</dd>
          <dt>付费归属</dt><dd>自摸三家共付，点炮/抢杠胡放炮者独付；流局不扣豆，破产按比例守恒分摊</dd>
          <dt>过水与托管</dt><dd>同巡弃胡过水不胡；出牌 {{ globalConfig.mjDiscardTimeoutSec }}s / 响应 {{ globalConfig.mjClaimTimeoutSec }}s，响应窗超时仅自动过不强制托管</dd>
        </dl>
        <p>选牌时自动展示合法无作弊听牌余张提示；终局 72 小时内可在「对局历史」查看四家明牌复盘。</p>
      </div>

      <div v-else-if="panel === 'fishRules'" class="rules">
        <p>多人在线实时捕鱼：初级/中级/高级三档场次，单房固定 4 个炮台座位 + 最多 10 人观战，随时进出与自由换座。</p>
        <dl class="info">
          <dt>经济与弹药</dt><dd>使用大厅豆子在弹药商店购买子弹，开炮耗弹，捕鱼直接赢取大厅通用豆子（不增减竞技积分）</dd>
          <dt>血量与分润</dt><dd>纯血量制 + 多档炮倍（1x~10x）；普通鱼尾刀独得，巨型/Boss 鱼 40% 尾刀奖 + 60% 伤害占比分红</dd>
          <dt>特技与鱼潮</dt><dd>闪电电鳗连锁电击、冰冻水母全场定身 5 秒、爆裂河豚范围爆破，每 {{ globalConfig.fishTideIntervalSec }}s 触发鱼潮来袭</dd>
          <dt>保护机制</dt><dd>在座断线保留 {{ globalConfig.fishDisconnectGraceSec }}s 重连，连续 {{ globalConfig.fishAfkStandUpSec }}s 未开火自动起立观战并归还全部剩余子弹</dd>
        </dl>
      </div>

      <div v-else-if="panel === 'mobaRules'" class="rules">
        <p>5v5 英雄峡谷（20Hz 确定性帧同步）：三路对称 3D 峡谷、10 位经典英雄、12 件装备、草丛战争迷雾、元素小龙与纳什男爵。</p>
        <dl class="info">
          <dt>三大入口</dt><dd>快速人机（单人秒开 1v9 AI，每日 3 次胜局 +30 豆）、好友约战房（2~10 人邀友内战）、5v5 真人匹配（预扣 50 豆，胜方 +90 豆 & +25 分）</dd>
          <dt>键鼠操作</dt><dd>右键移动/锁定普攻、A 键攻移、S 停步、Q/W/E/R 施法（Ctrl+键加点）、D/F 闪现治疗、B 回城、P 泉水商店、Tab 战绩、Space/Y 相机</dd>
          <dt>断线与投降</dt><dd>断线 5 秒自动切确定性 AI 托管，重连自动高速追帧恢复操作；满 8 分钟支持队内投降，满 25 分钟按推塔 &gt; 击杀 &gt; 总经济裁决</dd>
          <dt>72h 回放</dt><dd>终局稀疏帧流 GZIP 归档 72 小时，可在「对局历史」切换上帝/蓝/红视野、0.5x~4x 倍速与进度条任意拖拽复盘</dd>
        </dl>
      </div>

      <div v-else-if="panel === 'ballRules'" class="rules">
        <p>球球大作战（20Hz 权威物理 + 10Hz 动态 AOI 同步）：30~50 人大地图自由吞噬，支持 4 秒极速匹配与 AI 补位。</p>
        <dl class="info">
          <dt>核心操作</dt><dd>鼠标指针控制移动方向与速率，Space 键分身弹射（最多 16 个分身），W 键吐孢子喂刺或加速</dd>
          <dt>吞噬与炸刺</dt><dd>质量大于目标 1.25 倍即可吞噬；撞击绿色荆棘刺球会瞬间爆裂成多个小球，连续喂食 7 颗孢子可分裂刺球阴人</dd>
          <dt>三档场次</dt><dd>新手免费场（每日 5 次领奖）、赏金进阶场（入场 50 豆）、巅峰王座场（入场 200 豆），前 10 名分豆并掉落宝箱道具</dd>
          <dt>安全与离线</dt><dd>全灭后 3 秒无敌护盾复活；局中离线自动托管，终局奖励若不在线将通过「邮箱」附件补发</dd>
        </dl>
      </div>

      <div v-else class="rules">
        <p>黑棋先行。横、竖或斜向连成五子即获胜，无禁手。</p>
        <dl class="info">
          <dt>入场</dt><dd>{{ globalConfig.matchEntryFee }} 豆</dd>
          <dt>胜局</dt><dd>积分 +{{ globalConfig.scoreWinDelta }}</dd>
          <dt>负局</dt><dd>积分 {{ globalConfig.scoreLoseDelta }}，最低 0 分</dd>
          <dt>和局</dt><dd>积分不变</dd>
        </dl>
        <p>开局前取消匹配可退回入场豆。开局后入场豆不退，对局不发豆。可通过任务、商城与好友送礼补充豆子。</p>
        <p>断线后可重新登录，继续未结束的对局。</p>
      </div>
    </GameDialog>

    <!-- 5v5 英雄峡谷全屏 3D 回放：移出 GameDialog 顶层挂载，彻底避免原生 <dialog> 遮挡 -->
    <MobaReplayPlayer
      v-if="panel === 'history' && moba.replayPlayResp"
      :replay="moba.replayPlayResp"
      @back="moba.requestReplayList()"
    />
  </main>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { proto } from '../proto/game_proto'
import { globalConfig } from '../config/globalConfig'
import { useGameStore } from '../stores/gameStore'
import { useDdzStore } from '../stores/ddzStore'
import { useMjStore } from '../stores/mjStore'
import { useFishStore } from '../stores/fishStore'
import { useMobaStore } from '../stores/mobaStore'
import { useBallStore } from '../stores/ballStore'
import { useSlgStore } from '../stores/slgStore'
import { useMailStore } from '../stores/mailStore'
import { useItemStore } from '../stores/itemStore'
import GameDialog from './GameDialog.vue'
import NoticeDot from './NoticeDot.vue'
import ChatPanel from './ChatPanel.vue'
import RankPanel from './RankPanel.vue'
import FriendPanel from './FriendPanel.vue'
import GuildPanel from './GuildPanel.vue'
import ReplayHistoryPanel from './ReplayHistoryPanel.vue'
import ActivityPanel from './ActivityPanel.vue'
import activity from '../assets/game/activity.svg'
import TaskPanel from './TaskPanel.vue'
import ShopPanel from './ShopPanel.vue'
import AuctionPanel from './AuctionPanel.vue'
import MailPanel from './MailPanel.vue'
import ItemBagPanel from './ItemBagPanel.vue'
import DdzTierDialog from './ddz/DdzTierDialog.vue'
import MjTierDialog from './mj/MjTierDialog.vue'
import FishTierDialog from './fish/FishTierDialog.vue'
import MobaEntryDialog from './moba/MobaEntryDialog.vue'
import MobaReplayPlayer from './moba/MobaReplayPlayer.vue'
import BallTierDialog from './ball/BallTierDialog.vue'
import chat from '../assets/game/chat.webp'
import friend from '../assets/game/friend.webp'
import guild from '../assets/game/guild.webp'
import rank from '../assets/game/rank.webp'
import history from '../assets/game/history.svg'
import tasks from '../assets/game/tasks.svg'
import shop from '../assets/game/shop/stall.webp'
import auction from '../assets/game/auction/pavilion.png'
import mail from '../assets/game/mail.svg'
import bag from '../assets/game/bag.svg'
import settings from '../assets/game/settings.webp'

const icons = { chat, friend, guild, rank, history, shop, auction, tasks, activity, mail, bag, settings }
const entries = [
  { id: 'chat', label: '聊天室' },
  { id: 'friend', label: '好友' },
  { id: 'guild', label: '公会' },
  { id: 'rank', label: '排行榜' },
  { id: 'history', label: '对局历史' },
  { id: 'activity', label: '活动' },
  { id: 'tasks', label: '任务' },
  { id: 'shop', label: '商城' },
  { id: 'auction', label: '拍卖行' },
  { id: 'mail', label: '邮箱' },
  { id: 'bag', label: '背包' },
] as const

type Panel = keyof typeof icons | 'profile' | 'rules' | 'ddzRules' | 'ddzTiers' | 'mjRules' | 'mjTiers' | 'fishRules' | 'fishTiers' | 'mobaEntry' | 'mobaRules' | 'ballTiers' | 'ballRules'

const store = useGameStore()
const ddz = useDdzStore()
const mj = useMjStore()
const fish = useFishStore()
const moba = useMobaStore()
const ball = useBallStore()
const slg = useSlgStore()
const mailStore = useMailStore()
const itemStore = useItemStore()

const anyMatching = computed(() => store.matching || ddz.matching || mj.matching || moba.matching || ball.matching)
const gomokuStats = computed(() => ({
  wins: store.player?.gomokuStats?.wins ?? 0,
  losses: store.player?.gomokuStats?.losses ?? 0,
  draws: store.player?.gomokuStats?.draws ?? 0,
}))
const ddzStats = computed(() => ({
  wins: store.player?.ddzStats?.wins ?? 0,
  losses: store.player?.ddzStats?.losses ?? 0,
  landlordWins: store.player?.ddzStats?.landlordWins ?? 0,
  landlordGames: store.player?.ddzStats?.landlordGames ?? 0,
  farmerWins: store.player?.ddzStats?.farmerWins ?? 0,
  farmerGames: store.player?.ddzStats?.farmerGames ?? 0,
  springCount: store.player?.ddzStats?.springCount ?? 0,
  maxMultiplier: store.player?.ddzStats?.maxMultiplier ?? 0,
}))
const mjStats = computed(() => ({
  wins: store.player?.mjStats?.wins ?? 0,
  losses: store.player?.mjStats?.losses ?? 0,
  draws: store.player?.mjStats?.draws ?? 0,
  zimoWins: store.player?.mjStats?.zimoWins ?? 0,
  dianpaoWins: store.player?.mjStats?.dianpaoWins ?? 0,
  dianpaoCount: store.player?.mjStats?.dianpaoCount ?? 0,
  maxFan: store.player?.mjStats?.maxFan ?? 0,
  maxMultiplier: store.player?.mjStats?.maxMultiplier ?? 0,
}))
const fishStats = computed(() => ({
  totalCaught: String(store.player?.fishStats?.totalCaught ?? 0),
  bossCaught: store.player?.fishStats?.bossCaught ?? 0,
  totalBulletsFired: String(store.player?.fishStats?.totalBulletsFired ?? 0),
  totalBeansEarned: String(store.player?.fishStats?.totalBeansEarned ?? 0),
  maxSingleReward: String(store.player?.fishStats?.maxSingleReward ?? 0),
}))
const mobaStats = computed(() => ({
  pvpWins: store.player?.mobaStats?.pvpWins ?? 0,
  pvpLosses: store.player?.mobaStats?.pvpLosses ?? 0,
  botWins: store.player?.mobaStats?.botWins ?? 0,
  botLosses: store.player?.mobaStats?.botLosses ?? 0,
  customGames: store.player?.mobaStats?.customGames ?? 0,
  totalKills: store.player?.mobaStats?.totalKills ?? 0,
  totalDeaths: store.player?.mobaStats?.totalDeaths ?? 0,
  totalAssists: store.player?.mobaStats?.totalAssists ?? 0,
  mvpCount: store.player?.mobaStats?.mvpCount ?? 0,
  totalTowers: store.player?.mobaStats?.towersDestroyed ?? 0,
  maxKills: store.player?.mobaStats?.maxKillsInGame ?? 0,
}))
const ballStats = computed(() => ({
  games: store.player?.ballStats?.games ?? 0,
  firstPlaceCount: store.player?.ballStats?.firstPlaceCount ?? 0,
  top3Count: store.player?.ballStats?.top3Count ?? 0,
  totalKills: store.player?.ballStats?.totalKills ?? 0,
  bestMass: store.player?.ballStats?.bestMass ?? 0,
  totalFoodsEaten: String(store.player?.ballStats?.totalFoodsEaten ?? 0),
}))

function rateText(wins: number, games: number): string {
  if (!games) return '0%'
  return `${Math.round((wins / games) * 100)}%`
}

function cancelCurrentMatch() {
  if (store.matching) store.cancelMatch()
  else if (ddz.matching) ddz.cancelMatch()
  else if (mj.matching) mj.cancelMatch()
  else if (moba.matching) moba.cancelPvpMatch()
  else if (ball.matching) ball.cancelMatch()
}

const notices = computed(() => ({
  chat: store.hasChatUnread ? '有未读聊天' : '',
  friend: [
    store.pendingApplyCount && '待处理好友申请',
    store.canClaimFriendGift && '有礼物可领取',
    store.hasUnreadFriendChat && '有未读私聊',
  ].filter(Boolean).join('、'),
  guild: [
    store.pendingGuildApplies && '待审批入会申请',
    store.unreadGuild && '有未读公会聊天',
  ].filter(Boolean).join('、'),
  shop: store.hasFreeShopItem ? '今日赠礼可领取' : '',
  auction: '',
  rank: '',
  history: '',
  activity: store.hasActivityReward ? '有活动奖励可领取' : '',
  tasks: store.hasTaskReward ? '有任务奖励可领取' : '',
  mail: mailStore.hasNotice ? '有未读邮件或待领附件' : '',
  bag: itemStore.usableItemCount > 0 ? '背包中有可使用道具' : '',
}))

const panel = ref<Panel | null>(null)
const titles: Record<Panel, string> = {
  chat: '聊天室',
  friend: '好友',
  guild: '公会',
  rank: '排行榜',
  shop: '棋亭商城',
  auction: '松间拍卖行',
  activity: '活动中心',
  tasks: '大厅任务',
  history: '对局历史',
  mail: '大厅邮箱',
  bag: '道具背包',
  settings: '设置',
  profile: '玩家资料',
  rules: '五子棋规则',
  ddzRules: '斗地主规则',
  ddzTiers: '欢乐斗地主 · 选择场次',
  mjRules: '经典麻将规则',
  mjTiers: '经典大众麻将 · 选择场次',
  fishRules: '深海多人捕鱼规则',
  fishTiers: '深海多人捕鱼 · 选择场次',
  mobaEntry: '5v5 英雄峡谷 · 选择模式',
  mobaRules: '5v5 英雄峡谷规则',
  ballTiers: '球球大作战 · 选择场次',
  ballRules: '球球大作战规则',
}
const title = computed(() => (panel.value ? titles[panel.value] : ''))
const panelIcon = computed(() => (panel.value && panel.value in icons ? icons[panel.value as keyof typeof icons] : undefined))
const wide = computed(() => ['chat', 'friend', 'guild', 'rank', 'history', 'shop', 'auction', 'tasks', 'activity', 'mail', 'bag', 'ddzTiers', 'mjTiers', 'fishTiers', 'mobaEntry', 'ballTiers'].includes(panel.value || ''))
const initial = computed(() => Array.from(store.player?.nickname || '棋')[0].toUpperCase())
const clockFormat = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: 'long',
  day: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23',
})
const clockText = computed(() => clockFormat.format(store.serverTimeMillis))

function close() {
  if (panel.value === 'history') {
    moba.closeReplay()
  }
  panel.value = null
}

function open(key: Panel) {
  panel.value = key
  if (key === 'activity') store.requestActivityList()
  if (key === 'tasks') store.requestTaskList()
  if (key === 'shop') store.requestShopList()
  if (key === 'auction') store.requestAuctionList()
  if (key === 'rank') store.requestRankList(store.rankType)
  if (key === 'friend') {
    store.requestFriendList()
    store.requestFriendApplies()
    store.requestFriendRecommends()
  }
  if (key === 'guild') {
    store.requestMyGuild()
    store.requestGuildList()
  }
  if (key === 'ddzTiers') {
    ddz.requestTierList()
  }
  if (key === 'mjTiers') {
    mj.requestTierList()
  }
  if (key === 'fishTiers') {
    fish.requestTierList()
  }
  if (key === 'ballTiers') {
    ball.requestTierList()
  }
  if (key === 'mail') {
    mailStore.requestList()
  }
  if (key === 'bag') {
    itemStore.requestList()
  }
}

function openPrivate(id: string, name: string) {
  store.openPrivateChat(id, name)
  open('chat')
}

function openGuild() {
  store.chatChannel = proto.ChatChannel.ChatGuild
  open('chat')
}
</script>

<style scoped>
.lobby { background-image:url('../assets/game/lobby.webp'); display:grid; grid-template-rows:auto 1fr auto; }
.hud {display:flex;align-items:center;gap:16px;padding:clamp(12px,2vw,26px) 4vw; background:linear-gradient(180deg,#0b2024b5,transparent);}
.profile {background:linear-gradient(90deg,#0c2027e8,#10282a70,transparent);border:0;display:flex;gap:12px;align-items:center;color:#f6ecd8;text-align:left;padding:5px 25px 5px 5px;}
.portrait {display:grid;place-items:center;width:48px;height:48px;color:#fff1c9; font:600 26px var(--display);background:radial-gradient(at 20% 0%,#59998a,#143d3d);border:1px solid #dec085;outline:1px solid #aa8d60;outline-offset:3px;border-radius:8px;}
.profile-copy {display:grid;gap:4px;}.profile-copy strong{font-size:17px}.profile-copy small{color:#c8d7c9;font-size:11px;}
.resources {margin-left:auto;display:flex;gap:8px;align-items:center;}.resources span {background:#102125db;border:1px solid #c6ae7875;padding:6px 12px;display:flex;gap:8px;align-items:center;font-size:12px;color:#dbcba8;border-radius:16px;}.resources b{color:#fff0c6;font-size:16px;}
.stone,.coin {width:14px;height:14px;border-radius:50%;box-shadow:0 1px 3px #0008;}.white {background:radial-gradient(at 30% 20%,white,#aab8ba);}.coin {background:radial-gradient(circle,#71603c 20%,#efcf7c 23%,#bb934f 64%,#e0c57f 69%);}
.hud-options {padding:0;background:#102125cc;border:1px solid #b99e6e;border-radius:50%;width:38px;height:38px;overflow:hidden;}.hud-options img{width:100%;height:100%;object-fit:cover;}

.plaza { align-self:center; padding: clamp(10px, 2vh, 22px) 5vw; display:grid; gap:14px; max-width:1240px; width:100%; margin:0 auto; }
.plaza-head { text-shadow:0 2px 16px #061817; }
.mode { display:flex; align-items:center; gap:10px; font:14px var(--display); color:#f7deb0; letter-spacing:.26em; }
.mode span { width:24px; height:1px; background:#edcf96; }
h1 { margin:8px 0 0; color:#fff2d5; font:600 clamp(34px,4.4vw,56px)/1.12 var(--display); letter-spacing:.08em; }

.match-banner {
  display:flex; justify-content:space-between; align-items:center; gap:12px; flex-wrap:wrap;
  padding:12px 18px; border-radius:10px;
  background:linear-gradient(90deg, rgba(16,44,46,0.92), rgba(29,56,48,0.92));
  border:1px solid #e6c680; box-shadow:0 8px 24px rgba(0,0,0,0.4);
}
.match-banner-copy { display:flex; align-items:center; gap:10px; color:#ffefc4; font-size:15px; }
.pulse-dot { width:10px; height:10px; border-radius:50%; background:#5eead4; box-shadow:0 0 10px #5eead4; }

.game-grid { display:grid; grid-template-columns:repeat(3, minmax(0, 1fr)); gap:14px; }
.hall-card {
  border-radius:14px; padding:17px 18px; display:flex; flex-direction:column; gap:11px;
  background:linear-gradient(160deg, rgba(14,35,39,0.88), rgba(9,23,27,0.94));
  border:1px solid rgba(212,182,120,0.45);
  box-shadow:0 12px 32px rgba(3,14,18,0.52);
  backdrop-filter:blur(6px);
  transition:transform 0.18s ease, border-color 0.18s ease;
}
.hall-card:hover:not(.soon-card) { transform:translateY(-3px); border-color:#f0cf87; }
.ddz-card { background:linear-gradient(160deg, rgba(32,46,42,0.9), rgba(14,24,27,0.95)); border-color:rgba(229,185,104,0.62); }
.mj-card { background:linear-gradient(160deg, rgba(16,52,48,0.92), rgba(10,27,30,0.95)); border-color:rgba(116,216,192,0.58); }
.fish-card { background:linear-gradient(160deg, rgba(11,56,74,0.92), rgba(7,26,38,0.95)); border-color:rgba(56,189,248,0.62); }
.moba-card { background:linear-gradient(160deg, rgba(35,28,70,0.92), rgba(12,18,36,0.96)); border-color:rgba(167,139,250,0.68); }
.ball-card { background:linear-gradient(160deg, rgba(12,48,74,0.92), rgba(14,22,48,0.96)); border-color:rgba(34,211,238,0.68); }
.card-top { display:flex; align-items:center; gap:14px; }
.game-seal {
  width:50px; height:50px; border-radius:10px; display:grid; place-items:center; flex-shrink:0;
  font:700 26px var(--display); color:#fff2cc;
  background:radial-gradient(at 25% 15%, #427a72, #153538);
  border:1px solid #d9bc82;
}
.game-seal.ddz { background:radial-gradient(at 25% 15%, #c24b2d, #682115); border-color:#f4c77b; }
.game-seal.mj { background:radial-gradient(at 25% 15%, #1d8a72, #0d453b); border-color:#8eead2; }
.game-seal.fish { background:radial-gradient(at 25% 15%, #0284c7, #0c4a6e); border-color:#7dd3fc; }
.game-seal.moba { background:radial-gradient(at 25% 15%, #7c3aed, #312e81); border-color:#c4b5fd; }
.game-seal.ball { background:radial-gradient(at 25% 15%, #06b6d4, #1d4ed8); border-color:#67e8f9; }
.card-top small { color:#ccb582; font-size:12px; letter-spacing:.08em; }
.card-top h2 { margin:3px 0 0; font:600 24px var(--display); color:#fff1d0; }
.card-desc { margin:0; font-size:13px; line-height:1.55; color:#cdd9d0; }
.card-tags { display:flex; flex-wrap:wrap; gap:6px; }
.card-tags span { font-size:11px; padding:3px 8px; border-radius:999px; background:rgba(232,200,128,0.13); border:1px solid rgba(232,200,128,0.3); color:#eed49a; }
.card-actions { margin-top:auto; display:flex; align-items:center; gap:12px; flex-wrap:wrap; padding-top:4px; }
.gold-action.compact { padding:9px 22px; font-size:17px; }
.gold-action.compact small { margin-left:8px; font:18px serif; }
.rule-link { border:0; border-bottom:1px solid #ccb88888; color:#e5d3ae; background:transparent; font-size:12px; padding:2px 0; }

.dock {padding:9px 4vw 12px;display:grid;grid-template-columns:1fr auto 1fr;align-items:center;gap:12px;border-top:1px solid #c6ac756b;background:linear-gradient(90deg,#102327ef,#162b2be6,#0f2127ed);}
.location {display:grid;gap:3px;}.mini-brand{font:24px var(--display);color:#f2d8a6;letter-spacing:.12em;}.location small,.dock time{font-size:11px;color:#b7c3bc;letter-spacing:.15em}.dock time{justify-self:end;text-align:right;font-variant-numeric:tabular-nums;letter-spacing:.03em;}
.tabs { display:flex;gap:clamp(6px,1.5vw,24px); }.launch{background:transparent;border:0;color:#ecdec4;display:grid;justify-items:center;gap:4px;min-width:62px;font:600 15px var(--display);}
.medallion{position:relative;display:grid;place-items:center;width:54px;height:52px;}.medallion img {width:100%;height:100%;object-fit:contain;border-radius:11px;filter:drop-shadow(0 2px 3px #030d12b3)}.launch:hover .medallion{filter:brightness(1.2);}
.badge {position:absolute;right:0;top:1px;background:#c25936;color:white;font:10px sans-serif; border:1px solid #f3d098;border-radius:20px;padding:2px 4px}.medallion :deep(.notice-dot){position:absolute;top:1px;right:0;}

.settings{display:grid;gap:14px;text-align:center;justify-items:center;}.settings p,.rules p{font-size:14px;color:#d4ded5;line-height:1.6;}
.profile-panel{display:grid;gap:12px;}
.stat-section-title{margin:8px 0 0;padding-top:10px;border-top:1px solid #a88f6048;font:600 15px var(--display);color:#ebd199;letter-spacing:.1em;}
.info{display:grid;grid-template-columns:auto 1fr;gap:10px 14px;font-size:14px;margin:0;}.info dt{color:#b8c6bc;}.info dd{margin:0;text-align:right;color:#f3ebda;}

@media(max-width:1180px){
  .game-grid { grid-template-columns:repeat(3, minmax(0, 1fr)); }
}
@media(max-width:960px){
  .game-grid { grid-template-columns:1fr 1fr; }
}
@media(max-width:650px){
  .lobby{background-position:63% center}
  .hud{gap:7px;padding:14px 3vw;align-items:start}
  .profile{padding-right:3px;gap:7px;}
  .portrait{width:33px;height:33px;font-size:19px;}
  .profile-copy strong{font-size:13px}
  .resources{gap:3px;flex-wrap:wrap;justify-content:end;}
  .resources span{padding:4px 6px;gap:3px;font-size:10px;}
  .resources b{font-size:12px}
  .hud-options{width:26px;height:26px;flex-shrink:0;}
  .game-grid { grid-template-columns:1fr; }
  .dock{display:block;padding:8px 3vw}
  .location{display:none}
  .dock time{display:block;text-align:center;margin-top:6px}
  .tabs{justify-content:space-around;gap:0}
  .launch{padding:0 2px;min-width:48px;font-size:13px;}
  .medallion{width:44px;height:44px}
}
@media(max-width:390px){.launch{min-width:0;font-size:12px}.medallion{width:38px;height:38px}.tabs{gap:2px}}
</style>
