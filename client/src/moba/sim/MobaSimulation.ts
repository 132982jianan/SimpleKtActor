// 5v5 英雄峡谷 20Hz 确定性帧同步总推进器（纯整数定点数演算，零 Three.js/DOM/Date.now 依赖）
// 严格遵循 8 阶段单帧管线：指令 -> AI -> 刷兵/野怪/跳钱 -> 移动碰撞 -> 弹道/区域 -> 普攻/塔/死亡 -> 视野草丛 -> 终局检测

import { DetRng } from './DetRng';
import {
  applyResistDamage,
  atan2Deg10,
  distFp,
  DT_MS,
  fpClamp,
  normalizeDirFp,
} from './FixedMath';
import { getHeroDef, getHeroSkills, getItemDef } from './MobaConfigData';
import {
  BLUE_FOUNTAIN,
  BLUE_SPAWN_POINTS,
  findBushIdAt,
  isInFountain,
  isInShopRange,
  JUNGLE_CAMP_SPECS,
  LANE_WAYPOINTS,
  MAP_SIZE_FP,
  RED_FOUNTAIN,
  RED_SPAWN_POINTS,
  resolveMapCollision,
  TURRET_SPECS,
} from './MobaMapData';
import { castHeroSkill, castSummonerSkill, SkillExecContext } from './MobaHeroSkills';
import { updateBotHeroAI } from './MobaBotBrain';
import {
  FrameDataInput,
  HeroUnit,
  JungleUnit,
  MatchInitInput,
  MinionUnit,
  MobaSimSnapshot,
  ProjectileUnit,
  SimVisualEvent,
  SummonUnit,
  TurretUnit,
  ZoneUnit,
} from './MobaSimTypes';
import { computeMobaStateHash } from './MobaStateHash';
import { MobaVisionSystem } from './MobaVisionSystem';

const LEVEL_EXP_THRESHOLDS = [0, 0, 260, 620, 1080, 1650, 2320, 3100, 4000, 5050, 6250];
const MAX_HERO_LEVEL = 10;
const SUDDEN_DEATH_MS = 900_000; // 15 分钟决胜时刻
const MAX_DURATION_MS = 1_500_000; // 25 分钟防僵局强制判胜
const WAVE_INTERVAL_MS = 25_000;

export class MobaSimulation {
  readonly initInfo: MatchInitInput;
  readonly rng: DetRng;
  readonly vision = new MobaVisionSystem();

  frameIndex = -1;
  simTimeMs = 0;
  nextEntityId = 1000;
  waveCount = 0;
  nextWaveAtMs = 5000; // 开局 5 秒发首波兵线
  suddenDeath = false;
  blueDragonStacks = 0;
  redDragonStacks = 0;
  blueKills = 0;
  redKills = 0;
  winnerTeam = 0; // 0=进行中, 1=蓝胜, 2=红胜
  endReason = 0; // 1=推水晶, 2=投降, 3=25min强判

  heroes: HeroUnit[] = [];
  minions: MinionUnit[] = [];
  jungles: JungleUnit[] = [];
  turrets: TurretUnit[] = [];
  projectiles: ProjectileUnit[] = [];
  zones: ZoneUnit[] = [];
  summons: SummonUnit[] = [];

  // 本帧产生的表现事件队列（渲染层消费清空，绝不回写逻辑核）
  visualEvents: SimVisualEvent[] = [];

  constructor(initInfo: MatchInitInput) {
    this.initInfo = initInfo;
    this.rng = new DetRng(initInfo.matchSeed);
    this.initWorld();
  }

  private allocEntityId(): number {
    return ++this.nextEntityId;
  }

  private initWorld(): void {
    // 1. 初始化 10 名英雄（按 seat 0..9 严格升序）
    const sortedSeats = this.initInfo.seats.slice().sort((a, b) => a.seat - b.seat);
    for (let i = 0; i < sortedSeats.length; i++) {
      const s = sortedSeats[i];
      const def = getHeroDef(s.heroId);
      const teamIdx = s.seat % 5;
      const sp = s.team === 1 ? BLUE_SPAWN_POINTS[teamIdx] : RED_SPAWN_POINTS[teamIdx];
      const aiLane = s.roleSlot === 1 ? 1 : s.roleSlot === 3 ? 2 : s.roleSlot === 4 || s.roleSlot === 5 ? 3 : 2;
      this.heroes.push({
        entityId: this.allocEntityId(),
        seat: s.seat,
        team: s.team,
        roleSlot: s.roleSlot,
        isBot: s.isBot,
        aiTakeover: false,
        playerId: s.playerId,
        nickname: s.nickname,
        heroId: s.heroId,
        summonerD: s.summonerD || 1,
        summonerF: s.summonerF || 2,
        x: sp.x,
        z: sp.z,
        prevX: sp.x,
        prevZ: sp.z,
        facingDeg10: s.team === 1 ? 3150 : 1350,
        radiusFp: 1200,
        level: 1,
        exp: 0,
        skillPoints: 1,
        skillLevels: [1, 0, 0, 0], // 默认开局 1 级 Q，方便上手，保留 1 技能点或 0 点？设为开局自动点 1 级 Q，2 级起获得技能点
        skillCooldownMs: [0, 0, 0, 0],
        summonerCooldownMs: [0, 0],
        hp: def.baseHp,
        maxHp: def.baseHp,
        mp: def.baseMp,
        maxMp: def.baseMp,
        shield: 0,
        shieldUntilMs: 0,
        gold: 500,
        totalGold: 500,
        items: [],
        alive: true,
        respawnTimerMs: 0,
        kills: 0,
        deaths: 0,
        assists: 0,
        creepScore: 0,
        heroDamage: 0,
        towersDestroyed: 0,
        stunUntilMs: 0,
        rootUntilMs: 0,
        silenceUntilMs: 0,
        slowUntilMs: 0,
        slowPct: 0,
        hasteUntilMs: 0,
        hastePct: 0,
        dmgReduceUntilMs: 0,
        dmgReducePct: 0,
        thornsUntilMs: 0,
        focusBuffUntilMs: 0,
        bleedStacks: 0,
        bleedUntilMs: 0,
        bleedTickTimerMs: 0,
        bleedSourceSeat: -1,
        noxianMightUntilMs: 0,
        deathMarkUntilMs: 0,
        empoweredAttackUntilMs: 0,
        empoweredBonusDmg: 0,
        empoweredCcType: 0,
        empoweredCcMs: 0,
        spinUntilMs: 0,
        spinTickTimerMs: 0,
        spinSkillLevel: 1,
        baronUntilMs: 0,
        blueBuffUntilMs: 0,
        redBuffUntilMs: 0,
        gaCooldownUntilMs: 0,
        ludenCooldownUntilMs: 0,
        passiveStacks: 0,
        moveTargetX: sp.x,
        moveTargetZ: sp.z,
        hasMoveTarget: false,
        attackMove: false,
        attackTargetEntityId: 0,
        attackCooldownMs: 0,
        attackAnimMs: 0,
        castAnimMs: 0,
        recalling: false,
        recallRemainingMs: 0,
        bushId: 0,
        revealedUntilMs: 0,
        lastDamagedBySeat: -1,
        lastDamagedByMs: 0,
        recentAssisters: [],
        recentDamageLog: [],
        lastDeathRecap: [],
        lastDeathTotalDmg: 0,
        lastDeathDurationMs: 0,
        aiNextThinkMs: 600 + s.seat * 50,
        aiLane,
      });
      this.heroes[this.heroes.length - 1].skillPoints = 0; // 1 级 Q 已自动点亮
    }

    // 2. 初始化 16 座防御塔 + 2 座水晶枢纽
    for (let i = 0; i < TURRET_SPECS.length; i++) {
      const sp = TURRET_SPECS[i];
      this.turrets.push({
        entityId: this.allocEntityId(),
        specId: sp.id,
        team: sp.team,
        lane: sp.lane,
        tier: sp.tier,
        x: sp.x,
        z: sp.z,
        radiusFp: sp.tier === 4 ? 3200 : 2100,
        hp: sp.maxHp,
        maxHp: sp.maxHp,
        attack: sp.attack,
        armor: sp.armor,
        rangeFp: sp.rangeFp,
        prereqIds: sp.prereqIds.slice(),
        alive: true,
        targetEntityId: 0,
        consecutiveHeroHits: 0,
        attackCooldownMs: 0,
      });
    }

    // 3. 初始化 10 处野怪与大小龙刷新槽
    for (let i = 0; i < JUNGLE_CAMP_SPECS.length; i++) {
      const sp = JUNGLE_CAMP_SPECS[i];
      this.jungles.push({
        entityId: this.allocEntityId(),
        campId: sp.campId,
        kind: sp.kind,
        name: sp.name,
        homeX: sp.x,
        homeZ: sp.z,
        x: sp.x,
        z: sp.z,
        prevX: sp.x,
        prevZ: sp.z,
        facingDeg10: 0,
        radiusFp: sp.radiusFp,
        hp: sp.maxHp,
        maxHp: sp.maxHp,
        attack: sp.attack,
        gold: sp.gold,
        exp: sp.exp,
        alive: false,
        respawnAtMs: sp.firstSpawnSec * 1000,
        aggroEntityId: 0,
        attackCooldownMs: 0,
      });
    }

    this.vision.recompute(this.heroes, this.minions, this.turrets, this.zones, this.summons);
  }

  // ==================== 8 阶段确定性单帧推进 ====================

  stepFrame(frameData: FrameDataInput, collectVisualEvents = true): void {
    if (this.winnerTeam !== 0) {
      return;
    }

    this.frameIndex = frameData.frameIndex;
    this.simTimeMs = (this.frameIndex + 1) * DT_MS;
    if (!collectVisualEvents) {
      this.visualEvents.length = 0;
    }

    // 保存上帧位置供 60fps 插值渲染
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      h.prevX = h.x;
      h.prevZ = h.z;
    }
    for (let i = 0; i < this.minions.length; i++) {
      const m = this.minions[i];
      m.prevX = m.x;
      m.prevZ = m.z;
    }
    for (let i = 0; i < this.jungles.length; i++) {
      const j = this.jungles[i];
      j.prevX = j.x;
      j.prevZ = j.z;
    }
    for (let i = 0; i < this.projectiles.length; i++) {
      const p = this.projectiles[i];
      p.prevX = p.x;
      p.prevZ = p.z;
    }
    for (let i = 0; i < this.summons.length; i++) {
      const s = this.summons[i];
      s.prevX = s.x;
      s.prevZ = s.z;
    }

    // Stage 1: 按 seat 升序消化本帧全部玩家与服务端注入指令
    this.applyFrameCommands(frameData, collectVisualEvents);
    if (this.winnerTeam !== 0) {
      return;
    }

    // Stage 2: 运行所有机器人与断线托管英雄的确定性五路 AI 决策
    this.updateAiControllers(collectVisualEvents);

    // Stage 3: 兵线刷兵、野怪/大小龙重生、自然跳钱与 15min 决胜时刻
    this.updateSpawnersAndTimers(collectVisualEvents);

    // Stage 4: 英雄/小兵/野怪/召唤物移动、碰撞与回城引导
    this.updateMovementAndRecall(collectVisualEvents);

    // Stage 5: 弹道与延时技能区域推进与命中结算
    this.updateProjectilesAndZones(collectVisualEvents);

    // Stage 6: 普攻、旋风持续伤、防御塔仇恨激光与死亡/击杀/助攻结算
    this.updateCombatAndTurrets(collectVisualEvents);

    // Stage 7: 每 2 帧（100ms）重算蓝红双方共享视野位图（含飞行中的寒冰 E 猎鹰沿途开视野）
    if (this.frameIndex % 2 === 0) {
      this.vision.recompute(this.heroes, this.minions, this.turrets, this.zones, this.summons, this.projectiles);
    }

    // Stage 8: 检测水晶归零或 25min 防僵局强判
    this.checkVictoryOrTimeout(collectVisualEvents);
  }

  private pushEvent(collect: boolean, ev: SimVisualEvent): void {
    if (collect) {
      this.visualEvents.push(ev);
    }
  }

  private applyFrameCommands(frameData: FrameDataInput, collectVisualEvents: boolean): void {
    const cmds = frameData.cmds;
    if (!cmds || cmds.length === 0) {
      return;
    }
    for (let i = 0; i < cmds.length; i++) {
      const cmd = cmds[i];
      // 服务端权威投降指令
      if (cmd.cmdType === 12) {
        const surrenderTeam = cmd.param1 === 1 ? 1 : 2;
        this.winnerTeam = surrenderTeam === 1 ? 2 : 1;
        this.endReason = 2;
        return;
      }
      const hero = this.heroes[cmd.seat];
      if (!hero) {
        continue;
      }
      if (cmd.cmdType === 11) {
        // 服务端权威 AI 接管切换
        hero.aiTakeover = cmd.param1 === 1;
        continue;
      }
      if (hero.aiTakeover) {
        continue;
      }

      switch (cmd.cmdType) {
        case 1: // CmdMove
          hero.moveTargetX = fpClamp(cmd.param1, 4500, MAP_SIZE_FP - 4500);
          hero.moveTargetZ = fpClamp(cmd.param2, 4500, MAP_SIZE_FP - 4500);
          hero.hasMoveTarget = true;
          hero.attackMove = false;
          hero.attackTargetEntityId = 0;
          hero.recalling = false;
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'move_click',
            x: hero.moveTargetX,
            z: hero.moveTargetZ,
            color: '#4ade80',
            seat: hero.seat,
          });
          break;
        case 2: // CmdAttackTarget
          hero.attackTargetEntityId = cmd.param1;
          hero.hasMoveTarget = false;
          hero.attackMove = false;
          hero.recalling = false;
          break;
        case 3: // CmdAttackMove
          hero.moveTargetX = fpClamp(cmd.param1, 4500, MAP_SIZE_FP - 4500);
          hero.moveTargetZ = fpClamp(cmd.param2, 4500, MAP_SIZE_FP - 4500);
          hero.hasMoveTarget = true;
          hero.attackMove = true;
          hero.attackTargetEntityId = 0;
          hero.recalling = false;
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'move_click',
            x: hero.moveTargetX,
            z: hero.moveTargetZ,
            color: '#f87171',
            seat: hero.seat,
          });
          break;
        case 4: // CmdStop
          hero.hasMoveTarget = false;
          hero.attackMove = false;
          hero.attackTargetEntityId = 0;
          hero.recalling = false;
          break;
        case 5: // CmdCastSkill
          castHeroSkill(this.makeSkillCtx(collectVisualEvents), hero, cmd.param1, cmd.param2, cmd.param3);
          break;
        case 6: // CmdCastSummoner
          castSummonerSkill(this.makeSkillCtx(collectVisualEvents), hero, cmd.param1, cmd.param2, cmd.param3);
          break;
        case 7: // CmdRecall
          if (hero.alive && !hero.recalling && hero.stunUntilMs <= this.simTimeMs) {
            hero.recalling = true;
            hero.recallRemainingMs = 4000;
            hero.hasMoveTarget = false;
            hero.attackTargetEntityId = 0;
            this.pushEvent(collectVisualEvents, {
              frameIndex: this.frameIndex,
              kind: 'buff_aura',
              x: hero.x,
              z: hero.z,
              radiusFp: 2600,
              color: '#38bdf8',
              text: '开始回城 (4s)',
            });
          }
          break;
        case 8: // CmdLevelUpSkill
          this.levelUpSkill(hero, cmd.param1);
          break;
        case 9: // CmdBuyItem
          this.buyItem(hero, cmd.param1, collectVisualEvents);
          break;
        case 10: // CmdSellItem
          this.sellItem(hero, cmd.param1);
          break;
        default:
          break;
      }
    }
  }

  private updateAiControllers(collectVisualEvents: boolean): void {
    const botCtx = {
      simTimeMs: this.simTimeMs,
      aiDifficulty: this.initInfo.aiDifficulty || 2,
      rng: this.rng,
      vision: this.vision,
      heroes: this.heroes,
      minions: this.minions,
      jungles: this.jungles,
      turrets: this.turrets,
      isTurretAttackable: (t: TurretUnit) => this.isTurretAttackable(t),
      onLevelUpSkill: (h: HeroUnit, slot: number) => this.levelUpSkill(h, slot),
      onBuyItem: (h: HeroUnit, itemId: number) => this.buyItem(h, itemId),
      onCastSkill: (h: HeroUnit, slot: number, tx: number, tz: number) =>
        castHeroSkill(this.makeSkillCtx(collectVisualEvents), h, slot, tx, tz),
      onCastSummoner: (h: HeroUnit, slot: number, tx: number, tz: number) =>
        castSummonerSkill(this.makeSkillCtx(collectVisualEvents), h, slot, tx, tz),
    };
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      if (h.isBot || h.aiTakeover) {
        updateBotHeroAI(botCtx, h);
      }
    }
  }

  private updateSpawnersAndTimers(collectVisualEvents: boolean): void {
    // 1. 决胜时刻检测（15 分钟）
    if (!this.suddenDeath && this.simTimeMs >= SUDDEN_DEATH_MS) {
      this.suddenDeath = true;
      for (let i = 0; i < this.turrets.length; i++) {
        this.turrets[i].armor = Math.trunc((this.turrets[i].armor * 60) / 100);
      }
    }

    // 2. 每秒自然跳钱（4g/s）+ 英雄冷却/生命法力自然回复 + 复活计时
    const isFullSecond = this.simTimeMs % 1000 === 0;
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      for (let s = 0; s < 4; s++) {
        if (h.skillCooldownMs[s] > 0) {
          h.skillCooldownMs[s] = Math.max(0, h.skillCooldownMs[s] - DT_MS);
        }
      }
      for (let s = 0; s < 2; s++) {
        if (h.summonerCooldownMs[s] > 0) {
          h.summonerCooldownMs[s] = Math.max(0, h.summonerCooldownMs[s] - DT_MS);
        }
      }
      if (h.attackCooldownMs > 0) {
        h.attackCooldownMs = Math.max(0, h.attackCooldownMs - DT_MS);
      }
      if (h.attackAnimMs > 0) {
        h.attackAnimMs = Math.max(0, h.attackAnimMs - DT_MS);
      }
      if (h.castAnimMs > 0) {
        h.castAnimMs = Math.max(0, h.castAnimMs - DT_MS);
      }
      if (h.shield > 0 && this.simTimeMs >= h.shieldUntilMs) {
        h.shield = 0;
      }

      if (isFullSecond) {
        h.gold += 4;
        h.totalGold += 4;
      }

      if (!h.alive) {
        h.respawnTimerMs -= DT_MS;
        if (h.respawnTimerMs <= 0) {
          const sp = h.team === 1 ? BLUE_SPAWN_POINTS[h.seat % 5] : RED_SPAWN_POINTS[h.seat % 5];
          this.recalcHeroMaxHpMp(h, false);
          h.alive = true;
          h.hp = h.maxHp;
          h.mp = h.maxMp;
          h.x = sp.x;
          h.z = sp.z;
          h.prevX = sp.x;
          h.prevZ = sp.z;
          h.hasMoveTarget = false;
          h.attackTargetEntityId = 0;
          h.recalling = false;
          h.bushId = 0;
          h.bleedStacks = 0;
          h.bleedUntilMs = 0;
          h.deathMarkUntilMs = 0;
          h.recentDamageLog = [];
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'meteor_slam',
            x: sp.x,
            z: sp.z,
            radiusFp: 2800,
            color: h.team === 1 ? '#38bdf8' : '#f87171',
            text: '复活!',
          });
        }
      } else if (isFullSecond) {
        const inBase = isInFountain(h.team, h.x, h.z);
        const hpRegen = inBase ? Math.trunc(h.maxHp * 0.12) : 6 + h.level * 2;
        const mpRegen = inBase ? Math.trunc(h.maxMp * 0.15) : 5 + (h.blueBuffUntilMs > this.simTimeMs ? 14 : 0);
        const needHeal = inBase && h.hp < h.maxHp;
        h.hp = Math.min(h.maxHp, h.hp + hpRegen);
        h.mp = Math.min(h.maxMp, h.mp + mpRegen);
        if (needHeal) {
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'heal_text',
            x: h.x,
            z: h.z,
            color: '#4ade80',
            text: `+${hpRegen}`,
          });
        }
      }
    }

    // 3. 三路兵线每 25 秒刷新一波
    if (this.simTimeMs >= this.nextWaveAtMs) {
      this.waveCount += 1;
      this.nextWaveAtMs = this.simTimeMs + WAVE_INTERVAL_MS;
      this.spawnMinionWave();
    }

    // 4. 野怪与大小龙重生
    for (let i = 0; i < this.jungles.length; i++) {
      const j = this.jungles[i];
      if (!j.alive && this.simTimeMs >= j.respawnAtMs) {
        const scalePct = 100 + Math.trunc(this.simTimeMs / 60_000) * 6;
        const spec = JUNGLE_CAMP_SPECS[i];
        j.maxHp = Math.trunc((spec.maxHp * scalePct) / 100);
        j.hp = j.maxHp;
        j.attack = Math.trunc((spec.attack * scalePct) / 100);
        j.x = j.homeX;
        j.z = j.homeZ;
        j.prevX = j.homeX;
        j.prevZ = j.homeZ;
        j.aggroEntityId = 0;
        j.alive = true;
      }
    }
  }

  private spawnMinionWave(): void {
    const isCannonWave = this.waveCount % 3 === 0;
    const hpBoost = 100 + this.waveCount * 6;
    for (let team = 1; team <= 2; team++) {
      const hasBaron = this.heroes.some((h) => h.team === team && h.baronUntilMs > this.simTimeMs);
      for (let lane = 1; lane <= 3; lane++) {
        // 检查敌方该路高地塔是否已倒，若倒则刷超级兵
        const enemyHighlandId = `${team === 1 ? 'R' : 'B'}_${lane === 1 ? 'TOP' : lane === 2 ? 'MID' : 'BOT'}_2`;
        const enemyHighlandDown = this.turrets.some((t) => t.specId === enemyHighlandId && !t.alive);
        const pts = LANE_WAYPOINTS[lane];
        // 从己方基地高地出口处刷兵，避开水晶碰撞体，一路推进至敌方水晶
        const spawnPt = team === 1 ? pts[1] : pts[pts.length - 2];

        const kinds: Array<'melee' | 'ranged' | 'cannon' | 'super'> = ['melee', 'melee', 'ranged', 'ranged'];
        if (enemyHighlandDown || this.suddenDeath) {
          kinds.push('super');
        } else if (isCannonWave) {
          kinds.push('cannon');
        }

        for (let k = 0; k < kinds.length; k++) {
          const kind = kinds[k];
          const offset = (k - 2) * 1400;
          const baseHp = kind === 'super' ? 1150 : kind === 'cannon' ? 680 : kind === 'melee' ? 420 : 280;
          const baseAtk = kind === 'super' ? 68 : kind === 'cannon' ? 44 : kind === 'melee' ? 22 : 28;
          const baronMult = hasBaron ? 135 : 100;
          const maxHp = Math.trunc((baseHp * hpBoost * baronMult) / 10_000);
          const pos = resolveMapCollision(spawnPt.x + offset, spawnPt.z - offset, 700);
          this.minions.push({
            entityId: this.allocEntityId(),
            team,
            lane,
            kind,
            x: pos.x,
            z: pos.z,
            prevX: pos.x,
            prevZ: pos.z,
            facingDeg10: team === 1 ? 3150 : 1350,
            radiusFp: kind === 'super' ? 1100 : kind === 'cannon' ? 950 : 750,
            hp: maxHp,
            maxHp,
            attack: Math.trunc((baseAtk * baronMult) / 100),
            armor: kind === 'super' ? 35 : 8,
            rangeFp: kind === 'ranged' || kind === 'cannon' ? 6500 : 2400,
            moveSpeed: 4300,
            waypointIdx: team === 1 ? 2 : pts.length - 3,
            attackCooldownMs: 0,
            alive: true,
            bushId: 0,
            revealedUntilMs: 0,
          });
        }
      }
    }
  }

  private updateMovementAndRecall(collectVisualEvents: boolean): void {
    // 1. 英雄移动、回城与攻击追击
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      if (!h.alive) {
        continue;
      }

      // 回城引导（4 秒读条完成后在起点与泉水同时爆发青蓝传送光柱）
      if (h.recalling) {
        h.recallRemainingMs -= DT_MS;
        if (h.recallRemainingMs <= 0) {
          h.recalling = false;
          const oldX = h.x;
          const oldZ = h.z;
          const f = h.team === 1 ? BLUE_FOUNTAIN : RED_FOUNTAIN;
          h.x = f.x;
          h.z = f.z;
          h.prevX = f.x;
          h.prevZ = f.z;
          h.bushId = 0;
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'buff_aura',
            x: oldX,
            z: oldZ,
            radiusFp: 3000,
            color: '#38bdf8',
          });
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'meteor_slam',
            x: f.x,
            z: f.z,
            radiusFp: 3200,
            color: '#38bdf8',
            text: '回城完成!',
          });
        }
        continue;
      }

      if (h.stunUntilMs > this.simTimeMs || h.rootUntilMs > this.simTimeMs) {
        continue;
      }

      const stats = this.getHeroStats(h);
      const stepDist = Math.trunc((stats.moveSpeed * DT_MS) / 1000);

      // 若锁定了攻击目标，不在射程内则自动追击
      if (h.attackTargetEntityId > 0) {
        const target = this.findAttackableById(h.attackTargetEntityId, h.team);
        if (!target) {
          h.attackTargetEntityId = 0;
        } else {
          const d = distFp(h.x, h.z, target.x, target.z);
          if (d > stats.attackRange + target.radiusFp) {
            this.moveHeroToward(h, target.x, target.z, stepDist);
          }
          continue;
        }
      }

      // 攻击移动自动沿途索敌
      if (h.hasMoveTarget && h.attackMove) {
        const autoTarget = this.findNearestHostileForHero(h, stats.attackRange + 3500);
        if (autoTarget) {
          h.attackTargetEntityId = autoTarget.entityId;
          continue;
        }
      }

      if (h.hasMoveTarget) {
        const effectiveTarget = this.resolveWalkablePos(h.moveTargetX, h.moveTargetZ, h.radiusFp, h.seat);
        const d = distFp(h.x, h.z, effectiveTarget.x, effectiveTarget.z);
        if (d <= stepDist + 250) {
          h.x = effectiveTarget.x;
          h.z = effectiveTarget.z;
          h.hasMoveTarget = false;
          h.attackMove = false;
        } else {
          this.moveHeroToward(h, effectiveTarget.x, effectiveTarget.z, stepDist);
        }
      }
      h.bushId = findBushIdAt(h.x, h.z);
    }

    // 1.5 同阵营或邻近英雄柔和防重叠分离（避免多名英雄挤成一团，保持确定性 seat 升序）
    for (let i = 0; i < this.heroes.length; i++) {
      const a = this.heroes[i];
      if (!a.alive) continue;
      for (let j = i + 1; j < this.heroes.length; j++) {
        const b = this.heroes[j];
        if (!b.alive) continue;
        const dx = b.x - a.x;
        const dz = b.z - a.z;
        const minSep = 1500;
        const distSq = dx * dx + dz * dz;
        if (distSq < minSep * minSep) {
          const dir = distSq > 4 ? normalizeDirFp(dx, dz) : { nx: 1000, nz: 0, dist: 1 };
          const push = Math.trunc((minSep - dir.dist) / 4);
          if (push > 0) {
            const ra = this.resolveWalkablePos(a.x - Math.trunc((dir.nx * push) / 1000), a.z - Math.trunc((dir.nz * push) / 1000), a.radiusFp, a.seat);
            const rb = this.resolveWalkablePos(b.x + Math.trunc((dir.nx * push) / 1000), b.z + Math.trunc((dir.nz * push) / 1000), b.radiusFp, b.seat);
            a.x = ra.x;
            a.z = ra.z;
            b.x = rb.x;
            b.z = rb.z;
          }
        }
      }
    }

    // 2. 小兵沿三路航点推进或追击附近敌方
    for (let i = 0; i < this.minions.length; i++) {
      const m = this.minions[i];
      if (!m.alive) {
        continue;
      }
      if (m.attackCooldownMs > 0) {
        m.attackCooldownMs = Math.max(0, m.attackCooldownMs - DT_MS);
      }
      const target = this.findNearestHostileForMinion(m, 9000);
      const stepDist = Math.trunc((m.moveSpeed * DT_MS) / 1000);
      if (target) {
        const d = distFp(m.x, m.z, target.x, target.z);
        if (d <= m.rangeFp + target.radiusFp) {
          m.facingDeg10 = atan2Deg10(target.z - m.z, target.x - m.x);
          if (m.attackCooldownMs <= 0) {
            m.attackCooldownMs = 1100;
            this.applyMinionAttack(m, target, collectVisualEvents);
          }
        } else {
          const dir = normalizeDirFp(target.x - m.x, target.z - m.z);
          const next = this.resolveWalkablePos(
            m.x + Math.trunc((dir.nx * stepDist) / 1000),
            m.z + Math.trunc((dir.nz * stepDist) / 1000),
            m.radiusFp,
            m.entityId,
          );
          m.x = next.x;
          m.z = next.z;
          m.facingDeg10 = atan2Deg10(dir.nz, dir.nx);
        }
      } else {
        const pts = LANE_WAYPOINTS[m.lane];
        const wp = pts[fpClamp(m.waypointIdx, 0, pts.length - 1)];
        const d = distFp(m.x, m.z, wp.x, wp.z);
        if (d < 3000) {
          if (m.team === 1 && m.waypointIdx < pts.length - 1) {
            m.waypointIdx += 1;
          } else if (m.team === 2 && m.waypointIdx > 0) {
            m.waypointIdx -= 1;
          }
        } else {
          const dir = normalizeDirFp(wp.x - m.x, wp.z - m.z);
          const next = this.resolveWalkablePos(
            m.x + Math.trunc((dir.nx * stepDist) / 1000),
            m.z + Math.trunc((dir.nz * stepDist) / 1000),
            m.radiusFp,
            m.entityId,
          );
          m.x = next.x;
          m.z = next.z;
          m.facingDeg10 = atan2Deg10(dir.nz, dir.nx);
        }
      }
      m.bushId = findBushIdAt(m.x, m.z);
    }

    // 3. 野怪仇恨追击与拉脱回巢
    for (let i = 0; i < this.jungles.length; i++) {
      const j = this.jungles[i];
      if (!j.alive) {
        continue;
      }
      if (j.attackCooldownMs > 0) {
        j.attackCooldownMs = Math.max(0, j.attackCooldownMs - DT_MS);
      }
      if (j.aggroEntityId > 0) {
        const targetHero = this.heroes.find((h) => h.entityId === j.aggroEntityId && h.alive);
        if (!targetHero || distFp(j.homeX, j.homeZ, targetHero.x, targetHero.z) > 14_000) {
          j.aggroEntityId = 0;
        } else {
          const d = distFp(j.x, j.z, targetHero.x, targetHero.z);
          if (d <= j.radiusFp + targetHero.radiusFp + 1800) {
            j.facingDeg10 = atan2Deg10(targetHero.z - j.z, targetHero.x - j.x);
            if (j.attackCooldownMs <= 0) {
              j.attackCooldownMs = 1200;
              this.dealDamageToHero(-1, targetHero, j.attack, 1, 0, 0, collectVisualEvents, {
                key: `jungle_${j.campId}`,
                name: j.name,
                kind: 'jungle',
              });
            }
          } else {
            const dir = normalizeDirFp(targetHero.x - j.x, targetHero.z - j.z);
            j.x += Math.trunc((dir.nx * 200) / 1000);
            j.z += Math.trunc((dir.nz * 200) / 1000);
          }
          continue;
        }
      }
      // 脱战回巢并回血
      const dHome = distFp(j.x, j.z, j.homeX, j.homeZ);
      if (dHome > 400) {
        const dir = normalizeDirFp(j.homeX - j.x, j.homeZ - j.z);
        j.x += Math.trunc((dir.nx * 240) / 1000);
        j.z += Math.trunc((dir.nz * 240) / 1000);
        j.hp = Math.min(j.maxHp, j.hp + Math.trunc(j.maxHp * 0.03));
      }
    }

    // 4. 召唤物（提伯斯火焰巨熊）追击与灼烧
    for (let i = 0; i < this.summons.length; i++) {
      const s = this.summons[i];
      if (!s.alive) {
        continue;
      }
      s.remainingMs -= DT_MS;
      if (s.remainingMs <= 0) {
        s.alive = false;
        continue;
      }
      if (s.attackCooldownMs > 0) {
        s.attackCooldownMs = Math.max(0, s.attackCooldownMs - DT_MS);
      }
      s.burnTimerMs += DT_MS;
      if (s.burnTimerMs >= 1000) {
        s.burnTimerMs = 0;
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: 'skill_hit',
          x: s.x,
          z: s.z,
          radiusFp: 4800,
          color: '#f97316',
        });
        for (let hi = 0; hi < this.heroes.length; hi++) {
          const eh = this.heroes[hi];
          if (eh.alive && eh.team !== s.team && distFp(s.x, s.z, eh.x, eh.z) <= 5000) {
            this.dealDamageToHero(s.ownerSeat, eh, s.burnDps, 2, 0, 0, collectVisualEvents);
          }
        }
      }
      const targetHero = this.heroes.find((h) => h.alive && h.team !== s.team && distFp(s.x, s.z, h.x, h.z) <= 14_000);
      if (targetHero) {
        const d = distFp(s.x, s.z, targetHero.x, targetHero.z);
        if (d <= 2800) {
          if (s.attackCooldownMs <= 0) {
            s.attackCooldownMs = 1000;
            this.dealDamageToHero(s.ownerSeat, targetHero, s.attack, 2, 0, 0, collectVisualEvents);
          }
        } else {
          const dir = normalizeDirFp(targetHero.x - s.x, targetHero.z - s.z);
          s.x += Math.trunc((dir.nx * 260) / 1000);
          s.z += Math.trunc((dir.nz * 260) / 1000);
          s.facingDeg10 = atan2Deg10(dir.nz, dir.nx);
        }
      }
    }
    this.summons = this.summons.filter((s) => s.alive);
  }

  // 英雄平滑移动：遇到石壁或防御塔时自动沿切线绕行，绝不卡死在塔前或墙角
  private moveHeroToward(h: HeroUnit, tx: number, tz: number, stepDist: number): void {
    const dir = normalizeDirFp(tx - h.x, tz - h.z);
    const nx = h.x + Math.trunc((dir.nx * stepDist) / 1000);
    const nz = h.z + Math.trunc((dir.nz * stepDist) / 1000);
    const resolved = this.resolveWalkablePos(nx, nz, h.radiusFp, h.seat);
    // 若直行被障碍正顶导致实际位移不足，则尝试左右 60° 切线滑移绕障
    if (distFp(h.x, h.z, resolved.x, resolved.z) < Math.trunc(stepDist / 3)) {
      const sign = h.seat % 2 === 0 ? 1 : -1;
      const slideX = h.x + Math.trunc(((dir.nx * 500 - dir.nz * 866 * sign) * stepDist) / 1_000_000);
      const slideZ = h.z + Math.trunc(((dir.nz * 500 + dir.nx * 866 * sign) * stepDist) / 1_000_000);
      const slid = this.resolveWalkablePos(slideX, slideZ, h.radiusFp, h.seat);
      h.x = slid.x;
      h.z = slid.z;
    } else {
      h.x = resolved.x;
      h.z = resolved.z;
    }
    h.facingDeg10 = atan2Deg10(dir.nz, dir.nx);
  }

  // 统一地图边界、野区石壁与防御塔/水晶平滑绕行碰撞求解（纯整数确定性）
  private resolveWalkablePos(x: number, z: number, unitRadiusFp: number, tieBreaker: number): { x: number; z: number } {
    const pos = resolveMapCollision(x, z, unitRadiusFp);
    let rx = pos.x;
    let rz = pos.z;
    for (let i = 0; i < this.turrets.length; i++) {
      const t = this.turrets[i];
      if (!t.alive) continue;
      // 略收紧物理碰撞半径，确保三路兵线两侧拥有宽敞通行空间
      const minDist = (t.tier === 4 ? 3200 : 1850) + unitRadiusFp;
      const dx = rx - t.x;
      const dz = rz - t.z;
      const distSq = dx * dx + dz * dz;
      if (distSq < minDist * minDist) {
        if (distSq <= 4) {
          const sign = tieBreaker % 2 === 0 ? 1 : -1;
          rx = t.x + minDist * sign;
        } else {
          const dir = normalizeDirFp(dx, dz);
          rx = t.x + Math.trunc((dir.nx * minDist) / 1000);
          rz = t.z + Math.trunc((dir.nz * minDist) / 1000);
        }
      }
    }
    return {
      x: fpClamp(rx, 4500, MAP_SIZE_FP - 4500),
      z: fpClamp(rz, 4500, MAP_SIZE_FP - 4500),
    };
  }

  private updateProjectilesAndZones(collectVisualEvents: boolean): void {
    // 1. 推进弹道
    for (let i = 0; i < this.projectiles.length; i++) {
      const p = this.projectiles[i];
      if (!p.alive) {
        continue;
      }
      const step = Math.trunc((p.speedFp * DT_MS) / 1000);
      if (p.targetEntityId > 0) {
        const target = this.findAnyUnitPos(p.targetEntityId);
        if (!target) {
          p.alive = false;
          continue;
        }
        const d = distFp(p.x, p.z, target.x, target.z);
        if (d <= step + target.radiusFp) {
          p.x = target.x;
          p.z = target.z;
          p.alive = false;
          this.applyTrackedProjectileHit(p, collectVisualEvents);
          continue;
        }
        const dir = normalizeDirFp(target.x - p.x, target.z - p.z);
        p.x += Math.trunc((dir.nx * step) / 1000);
        p.z += Math.trunc((dir.nz * step) / 1000);
      } else {
        p.x += Math.trunc((p.dirX * step) / 1000);
        p.z += Math.trunc((p.dirZ * step) / 1000);
        p.remainingRangeFp -= step;
        if (p.remainingRangeFp <= 0 || p.x < 1000 || p.x > MAP_SIZE_FP - 1000 || p.z < 1000 || p.z > MAP_SIZE_FP - 1000) {
          p.alive = false;
          // 寒冰 E 鹰击长空：猎鹰飞抵终点后爆开并展开 5 秒侦查视野区
          if (p.skillId === 1073) {
            const lx = fpClamp(p.x, 6000, MAP_SIZE_FP - 6000);
            const lz = fpClamp(p.z, 6000, MAP_SIZE_FP - 6000);
            this.pushEvent(collectVisualEvents, {
              frameIndex: this.frameIndex,
              kind: 'skill_hit',
              x: lx,
              z: lz,
              radiusFp: 4200,
              skillId: 1073,
              color: '#7dd3fc',
            });
            this.zones.push({
              entityId: this.allocEntityId(),
              ownerEntityId: p.ownerEntityId,
              ownerSeat: p.ownerSeat,
              team: p.team,
              skillId: 1073,
              x: lx,
              z: lz,
              radiusFp: 14_000,
              delayMs: 0,
              durationMs: 5000,
              tickIntervalMs: 5000,
              tickAccumMs: 0,
              damage: 0,
              damageType: 4,
              ccType: 0,
              ccDurationMs: 0,
              revealVision: true,
              color: '#7dd3fc',
              triggered: true,
              alive: true,
            });
          }
          continue;
        }
        this.checkSkillshotCollision(p, collectVisualEvents);
      }
    }
    this.projectiles = this.projectiles.filter((p) => p.alive);

    // 2. 推进延时技能区域（光辉 E、诺克 Q 跟随施法者、星灵 Q/E、寒冰 E 鹰眼）
    for (let i = 0; i < this.zones.length; i++) {
      const z = this.zones[i];
      if (!z.alive) {
        continue;
      }
      // 诺克 Q 大杀四方：0.5s 蓄力期间紧跟诺克移动，触发时爆发 360° 猩红大斧环斩！
      if (z.skillId === 1021) {
        const owner = this.heroes[z.ownerSeat];
        if (owner && owner.alive) {
          z.x = owner.x;
          z.z = owner.z;
        }
      }
      // 跟随目标单位的延时印记区域（如影刃 R 死亡印记 2.5s 后在目标身上引爆）
      if (z.followEntityId && z.followEntityId > 0) {
        const victim = this.heroes.find((h) => h.entityId === z.followEntityId);
        if (!victim || !victim.alive) {
          z.alive = false;
          continue;
        }
        z.x = victim.x;
        z.z = victim.z;
      }
      z.durationMs -= DT_MS;
      if (z.delayMs > 0) {
        z.delayMs -= DT_MS;
      }
      if (!z.triggered && z.delayMs <= 0) {
        z.triggered = true;
        // 影刃 R 死亡印记二段引爆
        if (z.skillId === 10349 && z.followEntityId) {
          const victim = this.heroes.find((h) => h.entityId === z.followEntityId && h.alive);
          if (victim) {
            victim.deathMarkUntilMs = 0;
            const markDmg = z.damage + Math.trunc(((victim.maxHp - victim.hp) * 20) / 100);
            this.dealDamageToHero(z.ownerSeat, victim, markDmg, 1, 0, 0, collectVisualEvents);
            this.pushEvent(collectVisualEvents, {
              frameIndex: this.frameIndex,
              kind: 'sky_execute',
              x: victim.x,
              z: victim.z,
              radiusFp: 3200,
              skillId: 1034,
              color: '#dc2626',
              text: '死亡印记引爆!',
            });
          }
          continue;
        }

        let dariusOuterHeroHits = 0;
        let sorakaQHeroHits = 0;
        for (let hi = 0; hi < this.heroes.length; hi++) {
          const h = this.heroes[hi];
          if (h.alive && h.team !== z.team && distFp(z.x, z.z, h.x, h.z) <= z.radiusFp + h.radiusFp) {
            // 诺克 Q 外圈双倍暴击伤害 + 施加流血层数 + 外圈命中敌方英雄才回血！
            const isDariusOuter = z.skillId === 1021 && distFp(z.x, z.z, h.x, h.z) >= Math.trunc((z.radiusFp * 45) / 100);
            const effDmg = isDariusOuter ? Math.trunc((z.damage * 150) / 100) : z.damage;
            this.dealDamageToHero(z.ownerSeat, h, effDmg, z.damageType, z.ccType, z.ccDurationMs, collectVisualEvents);
            if (isDariusOuter) {
              dariusOuterHeroHits += 1;
              this.applyDariusBleed(z.ownerSeat, h, collectVisualEvents);
            }
            if (z.skillId === 1101) {
              sorakaQHeroHits += 1;
            }
          }
        }
        // 诺克 Q 外圈命中敌方英雄回血（每命中 1 名敌方英雄回复 12% 已损生命，最高 36%）
        if (z.skillId === 1021 && dariusOuterHeroHits > 0) {
          const darius = this.heroes[z.ownerSeat];
          if (darius && darius.alive) {
            const pct = Math.min(36, dariusOuterHeroHits * 12);
            const healAmt = Math.trunc(((darius.maxHp - darius.hp) * pct) / 100);
            if (healAmt > 0) {
              this.healHero(darius.seat, darius, healAmt, collectVisualEvents);
            }
          }
        }
        // 星灵圣女 Q 流星坠落命中敌方英雄：自身回血 + 15% 加速 2 秒（活力焕发）
        if (z.skillId === 1101 && sorakaQHeroHits > 0) {
          const soraka = this.heroes[z.ownerSeat];
          if (soraka && soraka.alive) {
            const sStats = this.getHeroStats(soraka);
            const healAmt = 80 + Math.trunc((sStats.ap * 30) / 100);
            this.healHero(soraka.seat, soraka, healAmt, collectVisualEvents);
            soraka.hastePct = Math.max(soraka.hastePct, 15);
            soraka.hasteUntilMs = Math.max(soraka.hasteUntilMs, this.simTimeMs + 2000);
          }
        }
        for (let mi = 0; mi < this.minions.length; mi++) {
          const m = this.minions[mi];
          if (m.alive && m.team !== z.team && distFp(z.x, z.z, m.x, m.z) <= z.radiusFp + m.radiusFp) {
            this.dealDamageToMinion(z.ownerSeat, m, z.damage, z.damageType, collectVisualEvents);
          }
        }
        for (let ji = 0; ji < this.jungles.length; ji++) {
          const j = this.jungles[ji];
          if (j.alive && distFp(z.x, z.z, j.x, j.z) <= z.radiusFp + j.radiusFp) {
            this.dealDamageToJungle(z.ownerSeat, j, z.damage, z.damageType, collectVisualEvents);
          }
        }
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: z.skillId === 1021 ? 'spin_slash' : 'skill_hit',
          x: z.x,
          z: z.z,
          radiusFp: z.radiusFp,
          skillId: z.skillId,
          color: z.color,
        });
      }
      if (z.durationMs <= 0) {
        z.alive = false;
      }
    }
    this.zones = this.zones.filter((z) => z.alive);
  }

  private checkSkillshotCollision(p: ProjectileUnit, collectVisualEvents: boolean): void {
    // 寒冰 E 鹰击长空高空飞越所有单位，不产生伤害碰撞
    if (p.skillId === 1073) {
      return;
    }
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      if (!h.alive || h.team === p.team || p.hitEntityIds.includes(h.entityId)) {
        continue;
      }
      if (distFp(p.x, p.z, h.x, h.z) <= p.radiusFp + h.radiusFp) {
        p.hitEntityIds.push(h.entityId);
        // 寒冰 R 魔法水晶箭：飞行越远眩晕越久（1.2s~2.5s），并在命中点爆开 4.5m 寒冰范围减速！
        let effCcMs = p.ccDurationMs;
        if (p.skillId === 1074) {
          const flown = Math.max(0, 120_000 - p.remainingRangeFp);
          effCcMs = fpClamp(1200 + Math.trunc((flown * 1300) / 40_000), 1200, 2500);
        }
        this.dealDamageToHero(p.ownerSeat, h, p.damage, p.damageType, p.ccType, effCcMs, collectVisualEvents);

        // 盲僧 Q 天音波命中 -> 回音击飞踢突进 + 12% 目标已损生命物理斩杀伤害！
        if (p.skillId === 1041) {
          const caster = this.heroes[p.ownerSeat];
          if (caster && caster.alive) {
            const oldX = caster.x;
            const oldZ = caster.z;
            const approach = normalizeDirFp(caster.x - h.x, caster.z - h.z);
            const pos = resolveMapCollision(
              h.x + Math.trunc((approach.nx * 2000) / 1000),
              h.z + Math.trunc((approach.nz * 2000) / 1000),
              caster.radiusFp,
            );
            caster.x = pos.x;
            caster.z = pos.z;
            this.pushEvent(collectVisualEvents, {
              frameIndex: this.frameIndex,
              kind: 'dash_trail',
              x: oldX,
              z: oldZ,
              x2: caster.x,
              z2: caster.z,
              radiusFp: 2000,
              skillId: 1041,
              color: '#facc15',
            });
            const execDmg = 55 + Math.trunc(((h.maxHp - h.hp) * 12) / 100);
            this.dealDamageToHero(caster.seat, h, execDmg, 1, 0, 0, collectVisualEvents);
          }
        } else if (p.skillId === 1082) {
          // 圣枪游侠 W 热诚烈弹命中：十字爆裂并赋予卢锡安 +35% 移速 2 秒！
          const caster = this.heroes[p.ownerSeat];
          if (caster && caster.alive) {
            caster.hastePct = Math.max(caster.hastePct, 35);
            caster.hasteUntilMs = Math.max(caster.hasteUntilMs, this.simTimeMs + 2000);
          }
        } else if (p.skillId === 1074) {
          // 寒冰 R 爆开 4.5m 冰霜冲击波减速周围敌人
          for (let oi = 0; oi < this.heroes.length; oi++) {
            const other = this.heroes[oi];
            if (other.alive && other.team !== p.team && other.entityId !== h.entityId && distFp(h.x, h.z, other.x, other.z) <= 4500) {
              this.dealDamageToHero(p.ownerSeat, other, Math.trunc(p.damage / 2), 2, 1, 2000, collectVisualEvents);
            }
          }
        }
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: p.skillId === 1074 ? 'meteor_slam' : 'skill_hit',
          x: h.x,
          z: h.z,
          radiusFp: p.skillId === 1074 ? 4500 : 2000,
          color: p.color,
        });
        p.pierceLeft -= 1;
        if (p.pierceLeft <= 0) {
          p.alive = false;
          return;
        }
      }
    }
    // 寒冰 R 魔法水晶箭严格穿透小兵与野怪，只命中敌方英雄！
    if (p.skillId === 1074) {
      return;
    }
    for (let i = 0; i < this.minions.length; i++) {
      const m = this.minions[i];
      if (!m.alive || m.team === p.team || p.hitEntityIds.includes(m.entityId)) {
        continue;
      }
      if (distFp(p.x, p.z, m.x, m.z) <= p.radiusFp + m.radiusFp) {
        p.hitEntityIds.push(m.entityId);
        this.dealDamageToMinion(p.ownerSeat, m, p.damage, p.damageType, collectVisualEvents);
        p.pierceLeft -= 1;
        if (p.pierceLeft <= 0) {
          p.alive = false;
          return;
        }
      }
    }
    for (let i = 0; i < this.jungles.length; i++) {
      const j = this.jungles[i];
      if (!j.alive || p.hitEntityIds.includes(j.entityId)) {
        continue;
      }
      if (distFp(p.x, p.z, j.x, j.z) <= p.radiusFp + j.radiusFp) {
        p.hitEntityIds.push(j.entityId);
        this.dealDamageToJungle(p.ownerSeat, j, p.damage, p.damageType, collectVisualEvents);
        // 盲僧 Q 命中大型野怪也能飞踢突进抢龙！
        if (p.skillId === 1041) {
          const caster = this.heroes[p.ownerSeat];
          if (caster && caster.alive) {
            const oldX = caster.x;
            const oldZ = caster.z;
            const approach = normalizeDirFp(caster.x - j.x, caster.z - j.z);
            const pos = resolveMapCollision(
              j.x + Math.trunc((approach.nx * (j.radiusFp + 1400)) / 1000),
              j.z + Math.trunc((approach.nz * (j.radiusFp + 1400)) / 1000),
              caster.radiusFp,
            );
            caster.x = pos.x;
            caster.z = pos.z;
            this.pushEvent(collectVisualEvents, {
              frameIndex: this.frameIndex,
              kind: 'dash_trail',
              x: oldX,
              z: oldZ,
              x2: caster.x,
              z2: caster.z,
              radiusFp: 2000,
              skillId: 1041,
              color: '#facc15',
            });
          }
        }
        p.pierceLeft -= 1;
        if (p.pierceLeft <= 0) {
          p.alive = false;
          return;
        }
      }
    }
  }

  private applyTrackedProjectileHit(p: ProjectileUnit, collectVisualEvents: boolean): void {
    const envSource =
      p.kind === 'turret'
        ? { key: 'turret', name: '敌方防御塔', kind: 'turret' as const }
        : p.kind === 'cannon'
          ? { key: 'minion_cannon', name: '敌方炮车', kind: 'minion' as const }
          : p.kind === 'minion'
            ? { key: 'minion_ranged', name: '敌方远程兵', kind: 'minion' as const }
            : undefined;
    if (p.kind === 'turret' || p.kind === 'cannon') {
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'skill_hit',
        x: p.x,
        z: p.z,
        radiusFp: p.kind === 'turret' ? 1600 : 1100,
        color: p.color,
      });
    }
    const hero = this.heroes.find((h) => h.entityId === p.targetEntityId && h.alive);
    if (hero) {
      this.dealDamageToHero(p.ownerSeat, hero, p.damage, p.damageType, p.ccType, p.ccDurationMs, collectVisualEvents, envSource);
      return;
    }
    const minion = this.minions.find((m) => m.entityId === p.targetEntityId && m.alive);
    if (minion) {
      this.dealDamageToMinion(p.ownerSeat, minion, p.damage, p.damageType, collectVisualEvents);
      return;
    }
    const jungle = this.jungles.find((j) => j.entityId === p.targetEntityId && j.alive);
    if (jungle) {
      this.dealDamageToJungle(p.ownerSeat, jungle, p.damage, p.damageType, collectVisualEvents);
      return;
    }
    const turret = this.turrets.find((t) => t.entityId === p.targetEntityId && t.alive);
    if (turret) {
      this.dealDamageToTurret(p.ownerSeat, turret, p.damage, collectVisualEvents);
      return;
    }
    const summon = this.summons.find((s) => s.entityId === p.targetEntityId && s.alive);
    if (summon) {
      summon.hp -= p.damage;
      if (summon.hp <= 0) {
        summon.alive = false;
      }
    }
  }

  private updateCombatAndTurrets(collectVisualEvents: boolean): void {
    // 1. 英雄普攻、德玛旋风斩、日炎灼烧
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      if (!h.alive) {
        continue;
      }

      // 德玛 E 持续旋转伤害
      if (h.spinUntilMs > this.simTimeMs) {
        h.spinTickTimerMs += DT_MS;
        if (h.spinTickTimerMs >= 400) {
          h.spinTickTimerMs = 0;
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'spin_slash',
            x: h.x,
            z: h.z,
            radiusFp: 4200,
            skillId: 1013,
            color: '#facc15',
          });
          const stats = this.getHeroStats(h);
          const spinDmg = 36 + (h.spinSkillLevel - 1) * 16 + Math.trunc((stats.ad * 42) / 100);
          for (let hi = 0; hi < this.heroes.length; hi++) {
            const eh = this.heroes[hi];
            if (eh.alive && eh.team !== h.team && distFp(h.x, h.z, eh.x, eh.z) <= 4400 + eh.radiusFp) {
              this.dealDamageToHero(h.seat, eh, spinDmg, 1, 0, 0, collectVisualEvents);
            }
          }
          for (let mi = 0; mi < this.minions.length; mi++) {
            const em = this.minions[mi];
            if (em.alive && em.team !== h.team && distFp(h.x, h.z, em.x, em.z) <= 4400 + em.radiusFp) {
              this.dealDamageToMinion(h.seat, em, spinDmg, 1, collectVisualEvents);
            }
          }
          for (let ji = 0; ji < this.jungles.length; ji++) {
            const ej = this.jungles[ji];
            if (ej.alive && distFp(h.x, h.z, ej.x, ej.z) <= 4400 + ej.radiusFp) {
              this.dealDamageToJungle(h.seat, ej, spinDmg, 1, collectVisualEvents);
            }
          }
        }
      }

      // 诺克萨斯之手出血被动（1~5 层每秒流血伤害，到期清零）
      if (h.bleedStacks > 0) {
        if (h.bleedUntilMs <= this.simTimeMs) {
          h.bleedStacks = 0;
          h.bleedTickTimerMs = 0;
        } else {
          h.bleedTickTimerMs += DT_MS;
          if (h.bleedTickTimerMs >= 1000) {
            h.bleedTickTimerMs = 0;
            const srcHero = h.bleedSourceSeat >= 0 ? this.heroes[h.bleedSourceSeat] : null;
            const perStack = 10 + (srcHero ? srcHero.level * 2 : 2);
            this.dealDamageToHero(h.bleedSourceSeat, h, perStack * h.bleedStacks, 1, 0, 0, collectVisualEvents);
          }
        }
      }

      // 日炎圣盾（209）每秒灼烧 + 炽热火焰波动圈
      if (this.simTimeMs % 1000 === 0 && h.items.includes(209)) {
        const burnDmg = 28 + h.level * 4;
        let burnedAny = false;
        for (let hi = 0; hi < this.heroes.length; hi++) {
          const eh = this.heroes[hi];
          if (eh.alive && eh.team !== h.team && distFp(h.x, h.z, eh.x, eh.z) <= 4200) {
            this.dealDamageToHero(h.seat, eh, burnDmg, 2, 0, 0, collectVisualEvents);
            burnedAny = true;
          }
        }
        if (burnedAny) {
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'skill_hit',
            x: h.x,
            z: h.z,
            radiusFp: 4200,
            color: '#fb923c',
          });
        }
      }

      if (h.stunUntilMs > this.simTimeMs || h.recalling || h.attackCooldownMs > 0) {
        continue;
      }
      if (h.attackTargetEntityId <= 0) {
        continue;
      }
      const target = this.findAttackableById(h.attackTargetEntityId, h.team);
      if (!target) {
        h.attackTargetEntityId = 0;
        continue;
      }
      const stats = this.getHeroStats(h);
      const d = distFp(h.x, h.z, target.x, target.z);
      if (d <= stats.attackRange + target.radiusFp) {
        h.facingDeg10 = atan2Deg10(target.z - h.z, target.x - h.x);
        h.attackCooldownMs = stats.attackIntervalMs;
        h.attackAnimMs = 280;
        h.revealedUntilMs = Math.max(h.revealedUntilMs, this.simTimeMs + 1500);

        let rawDmg = stats.ad;
        let ccType = 0;
        let ccMs = 0;
        if (stats.critPct > 0 && this.rng.chancePct(stats.critPct)) {
          const critMult = h.items.includes(203) ? 205 : 175;
          rawDmg = Math.trunc((rawDmg * critMult) / 100);
        }
        // 寒冰 Q 射手的专注：4 秒内每次普攻化作箭雨造成 120% 伤害 + 寒冰冰霜射击被动减速
        if (h.heroId === 107) {
          if (h.focusBuffUntilMs > this.simTimeMs) {
            rawDmg = Math.trunc((rawDmg * 120) / 100);
          }
          if (ccType === 0) {
            ccType = 1;
            ccMs = 1500;
          }
        }
        // 熔岩 W 雷霆拍击：4 秒内持续顺劈增伤不因单次普攻消耗
        const keepEmpowered = h.heroId === 109 && h.focusBuffUntilMs > this.simTimeMs;
        if (h.empoweredAttackUntilMs > this.simTimeMs) {
          rawDmg += h.empoweredBonusDmg;
          ccType = h.empoweredCcType;
          ccMs = h.empoweredCcMs;
          if (!keepEmpowered) {
            h.empoweredAttackUntilMs = 0;
          }
        }
        if (h.redBuffUntilMs > this.simTimeMs) {
          rawDmg += 15 + h.level * 3;
          if (ccType === 0) {
            ccType = 1;
            ccMs = 1200;
          }
        }
        // 圣枪游侠被动双连发 + 命中英雄减少 E 冷酷追击冷却 1.5s
        if (h.heroId === 108 && h.passiveStacks > 0) {
          h.passiveStacks = 0;
          rawDmg = Math.trunc((rawDmg * 145) / 100);
          if (target.kind === 'hero' && h.skillCooldownMs[2] > 0) {
            h.skillCooldownMs[2] = Math.max(0, h.skillCooldownMs[2] - 1500);
          }
        }

        if (stats.attackRange >= 5000) {
          // 远程普攻生成追踪弹道
          this.projectiles.push({
            entityId: this.allocEntityId(),
            ownerEntityId: h.entityId,
            ownerSeat: h.seat,
            team: h.team,
            kind: 'basic',
            skillId: 0,
            x: h.x,
            z: h.z,
            prevX: h.x,
            prevZ: h.z,
            dirX: 1000,
            dirZ: 0,
            speedFp: 24_000,
            radiusFp: 600,
            remainingRangeFp: 30_000,
            targetEntityId: target.entityId,
            damage: rawDmg,
            damageType: 1,
            ccType,
            ccDurationMs: ccMs,
            pierceLeft: 1,
            hitEntityIds: [],
            color: getHeroDef(h.heroId).accentColor,
            alive: true,
          });
        } else {
          // 近战直接结算 + 清晰弧形剑气/斧光特效
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'melee_slash',
            x: h.x,
            z: h.z,
            facingDeg10: h.facingDeg10,
            radiusFp: stats.attackRange + 700,
            color: h.empoweredAttackUntilMs > this.simTimeMs ? '#fde047' : getHeroDef(h.heroId).accentColor,
          });
          this.applyDirectBasicHit(h, target, rawDmg, ccType, ccMs, collectVisualEvents);
        }
      }
    }

    // 2. 防御塔经典仇恨机制与递增伤害激光
    for (let i = 0; i < this.turrets.length; i++) {
      const t = this.turrets[i];
      if (!t.alive || t.tier === 4) {
        continue;
      }
      if (t.attackCooldownMs > 0) {
        t.attackCooldownMs = Math.max(0, t.attackCooldownMs - DT_MS);
      }

      // 验证当前目标是否仍在射程内存活
      let currentTarget = t.targetEntityId > 0 ? this.findTurretTargetById(t, t.targetEntityId) : null;
      if (!currentTarget) {
        t.targetEntityId = 0;
        t.consecutiveHeroHits = 0;
        currentTarget = this.selectTurretTarget(t);
        if (currentTarget) {
          t.targetEntityId = currentTarget.entityId;
        }
      }

      if (currentTarget && t.attackCooldownMs <= 0) {
        t.attackCooldownMs = 1150;
        let dmg = t.attack;
        if (currentTarget.isHero) {
          const ramp = t.consecutiveHeroHits === 0 ? 100 : t.consecutiveHeroHits === 1 ? 140 : 180;
          dmg = Math.trunc((dmg * ramp) / 100);
          t.consecutiveHeroHits = Math.min(3, t.consecutiveHeroHits + 1);
        } else {
          t.consecutiveHeroHits = 0;
        }
        // 防御塔发射追踪能量炮弹（经典 LOL 塔弹，从塔顶水晶弧线飞向目标，命中时结算伤害）
        const dir = normalizeDirFp(currentTarget.x - t.x, currentTarget.z - t.z);
        this.projectiles.push({
          entityId: this.allocEntityId(),
          ownerEntityId: t.entityId,
          ownerSeat: -1,
          team: t.team,
          kind: 'turret',
          skillId: 0,
          x: t.x,
          z: t.z,
          prevX: t.x,
          prevZ: t.z,
          startX: t.x,
          startZ: t.z,
          initDistFp: Math.max(1000, distFp(t.x, t.z, currentTarget.x, currentTarget.z)),
          dirX: dir.nx,
          dirZ: dir.nz,
          speedFp: 16_000,
          radiusFp: 700,
          remainingRangeFp: t.rangeFp + 12_000,
          targetEntityId: currentTarget.entityId,
          damage: dmg,
          damageType: 1,
          ccType: 0,
          ccDurationMs: 0,
          pierceLeft: 1,
          hitEntityIds: [],
          color: t.team === 1 ? '#38bdf8' : '#ef4444',
          alive: true,
        });
      }
    }

    // 清理已阵亡小兵
    this.minions = this.minions.filter((m) => m.alive);
  }

  private checkVictoryOrTimeout(collectVisualEvents: boolean): void {
    const blueNexus = this.turrets.find((t) => t.specId === 'B_NEXUS');
    const redNexus = this.turrets.find((t) => t.specId === 'R_NEXUS');
    if (blueNexus && !blueNexus.alive) {
      this.winnerTeam = 2;
      this.endReason = 1;
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'nexus_explode',
        x: blueNexus.x,
        z: blueNexus.z,
        team: 2,
        text: '蓝方水晶枢纽已被摧毁！红方获得胜利！',
      });
      return;
    }
    if (redNexus && !redNexus.alive) {
      this.winnerTeam = 1;
      this.endReason = 1;
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'nexus_explode',
        x: redNexus.x,
        z: redNexus.z,
        team: 1,
        text: '红方水晶枢纽已被摧毁！蓝方获得胜利！',
      });
      return;
    }

    // 满 25 分钟按推塔数 > 击杀数 > 总经济强制判胜
    if (this.simTimeMs >= MAX_DURATION_MS) {
      const blueTowersDestroyed = this.turrets.filter((t) => t.team === 2 && t.tier < 4 && !t.alive).length;
      const redTowersDestroyed = this.turrets.filter((t) => t.team === 1 && t.tier < 4 && !t.alive).length;
      const blueGold = this.heroes.filter((h) => h.team === 1).reduce((s, h) => s + h.totalGold, 0);
      const redGold = this.heroes.filter((h) => h.team === 2).reduce((s, h) => s + h.totalGold, 0);

      if (blueTowersDestroyed !== redTowersDestroyed) {
        this.winnerTeam = blueTowersDestroyed > redTowersDestroyed ? 1 : 2;
      } else if (this.blueKills !== this.redKills) {
        this.winnerTeam = this.blueKills > this.redKills ? 1 : 2;
      } else {
        this.winnerTeam = blueGold >= redGold ? 1 : 2;
      }
      this.endReason = 3;
    }
  }

  // ==================== 战斗与属性计算辅助 ====================

  getHeroStats(h: HeroUnit): {
    maxHp: number;
    maxMp: number;
    ad: number;
    ap: number;
    armor: number;
    mr: number;
    moveSpeed: number;
    attackRange: number;
    attackIntervalMs: number;
    critPct: number;
    cdrPct: number;
    lifestealPct: number;
    armorPen: number;
    healBonusPct: number;
  } {
    const def = getHeroDef(h.heroId);
    const lvOffset = h.level - 1;
    let maxHp = def.baseHp + lvOffset * def.hpPerLevel;
    let maxMp = def.baseMp + lvOffset * def.mpPerLevel;
    let ad = def.baseAd + lvOffset * def.adPerLevel;
    let ap = def.baseAp + lvOffset * def.apPerLevel;
    let armor = def.baseArmor + lvOffset * def.armorPerLevel;
    let mr = def.baseMr + lvOffset * def.mrPerLevel;
    let moveSpeed = def.moveSpeed;
    let asPct = lvOffset * 3;
    let critPct = 0;
    let cdrPct = 0;
    let lifestealPct = 0;
    let armorPen = 0;
    let healBonusPct = 0;
    let hasRabadon = false;

    for (let i = 0; i < h.items.length; i++) {
      const it = getItemDef(h.items[i]);
      if (!it) {
        continue;
      }
      maxHp += it.hp;
      ad += it.ad;
      ap += it.ap;
      armor += it.armor;
      mr += it.mr;
      moveSpeed += it.moveSpeed;
      asPct += it.attackSpeedPct;
      critPct += it.critPct;
      cdrPct += it.cdrPct;
      lifestealPct += it.lifestealPct;
      armorPen += it.armorPen;
      if (it.passiveTag === 'rabadon_ap') {
        hasRabadon = true;
      }
      if (it.passiveTag === 'redemption_heal') {
        healBonusPct += 20;
      }
    }

    if (hasRabadon) {
      ap = Math.trunc((ap * 120) / 100);
    }

    // 元素小龙全队增益（每层 +8% 双攻 +5% 移速）
    const dragonStacks = h.team === 1 ? this.blueDragonStacks : this.redDragonStacks;
    if (dragonStacks > 0) {
      ad = Math.trunc((ad * (100 + dragonStacks * 8)) / 100);
      ap = Math.trunc((ap * (100 + dragonStacks * 8)) / 100);
      moveSpeed = Math.trunc((moveSpeed * (100 + dragonStacks * 5)) / 100);
    }
    if (h.baronUntilMs > this.simTimeMs) {
      ad += 38;
      ap += 55;
    }
    // 诺克萨斯血怒满 5 层：攻击力暴涨 +30%！
    if (h.noxianMightUntilMs > this.simTimeMs) {
      ad = Math.trunc((ad * 130) / 100);
    }
    // 寒冰 Q 射手的专注：4 秒 +40% 攻速；熔岩 W 雷霆拍击：4 秒 +25% 护甲
    if (h.focusBuffUntilMs > this.simTimeMs) {
      if (h.heroId === 107) {
        asPct += 40;
      } else if (h.heroId === 109) {
        armor = Math.trunc((armor * 125) / 100);
      }
    }
    if (h.hasteUntilMs > this.simTimeMs) {
      moveSpeed = Math.trunc((moveSpeed * (100 + h.hastePct)) / 100);
    }
    if (h.slowUntilMs > this.simTimeMs) {
      moveSpeed = Math.trunc((moveSpeed * (100 - fpClamp(h.slowPct, 0, 75))) / 100);
    }

    const attackIntervalMs = Math.max(360, Math.trunc((def.attackIntervalMs * 100) / (100 + asPct)));
    return {
      maxHp,
      maxMp,
      ad,
      ap,
      armor,
      mr,
      moveSpeed: Math.max(2500, moveSpeed),
      attackRange: def.attackRange,
      attackIntervalMs,
      critPct: Math.min(100, critPct),
      cdrPct: Math.min(45, cdrPct),
      lifestealPct,
      armorPen,
      healBonusPct,
    };
  }

  private recalcHeroMaxHpMp(h: HeroUnit, healDiff: boolean): void {
    const stats = this.getHeroStats(h);
    const hpDiff = stats.maxHp - h.maxHp;
    const mpDiff = stats.maxMp - h.maxMp;
    h.maxHp = stats.maxHp;
    h.maxMp = stats.maxMp;
    if (healDiff && h.alive) {
      if (hpDiff > 0) {
        h.hp = Math.min(h.maxHp, h.hp + hpDiff);
      }
      if (mpDiff > 0) {
        h.mp = Math.min(h.maxMp, h.mp + mpDiff);
      }
    } else {
      h.hp = Math.min(h.maxHp, h.hp);
      h.mp = Math.min(h.maxMp, h.mp);
    }
  }

  private makeSkillCtx(collectVisualEvents: boolean): SkillExecContext {
    return {
      frameIndex: this.frameIndex,
      simTimeMs: this.simTimeMs,
      heroes: this.heroes,
      minions: this.minions,
      jungles: this.jungles,
      summons: this.summons,
      projectiles: this.projectiles,
      zones: this.zones,
      allocEntityId: () => this.allocEntityId(),
      getHeroStats: (h) => this.getHeroStats(h),
      dealDamageToHero: (attackerSeat, target, rawDmg, dmgType, ccType, ccMs) =>
        this.dealDamageToHero(attackerSeat, target, rawDmg, dmgType, ccType, ccMs, collectVisualEvents),
      dealDamageToMinion: (attackerSeat, target, rawDmg, dmgType) =>
        this.dealDamageToMinion(attackerSeat, target, rawDmg, dmgType, collectVisualEvents),
      dealDamageToJungle: (attackerSeat, target, rawDmg, dmgType) =>
        this.dealDamageToJungle(attackerSeat, target, rawDmg, dmgType, collectVisualEvents),
      healHero: (healerSeat, target, amount) => this.healHero(healerSeat, target, amount, collectVisualEvents),
      pushEvent: (ev) => this.pushEvent(collectVisualEvents, ev),
    };
  }

  private healHero(_healerSeat: number, target: HeroUnit, amount: number, collectVisualEvents: boolean): void {
    if (!target.alive || amount <= 0) {
      return;
    }
    target.hp = Math.min(target.maxHp, target.hp + amount);
    this.pushEvent(collectVisualEvents, {
      frameIndex: this.frameIndex,
      kind: 'heal_text',
      x: target.x,
      z: target.z,
      color: '#4ade80',
      text: `+${amount}`,
    });
  }

  private dealDamageToHero(
    attackerSeat: number,
    target: HeroUnit,
    rawDmg: number,
    dmgType: number,
    ccType: number,
    ccMs: number,
    collectVisualEvents: boolean,
    envSource?: { key: string; name: string; kind: 'turret' | 'minion' | 'jungle' },
  ): boolean {
    if (!target.alive || rawDmg <= 0) {
      return false;
    }
    const targetStats = this.getHeroStats(target);
    const attacker = attackerSeat >= 0 ? this.heroes[attackerSeat] : null;
    const attackerPen = attacker ? this.getHeroStats(attacker).armorPen : 0;

    let finalDmg = rawDmg;
    if (dmgType === 1) {
      finalDmg = applyResistDamage(rawDmg, targetStats.armor - attackerPen);
    } else if (dmgType === 2) {
      finalDmg = applyResistDamage(rawDmg, targetStats.mr);
    }
    if (target.dmgReduceUntilMs > this.simTimeMs) {
      finalDmg = Math.max(1, Math.trunc((finalDmg * (100 - target.dmgReducePct)) / 100));
    }

    // 吸收护盾
    let shieldAbsorbed = 0;
    if (target.shield > 0) {
      shieldAbsorbed = Math.min(target.shield, finalDmg);
      target.shield -= shieldAbsorbed;
      finalDmg -= shieldAbsorbed;
    }

    // 施加控制效果
    if (ccType > 0 && ccMs > 0) {
      if (ccType === 1) {
        target.slowUntilMs = Math.max(target.slowUntilMs, this.simTimeMs + ccMs);
        target.slowPct = Math.max(target.slowPct, 35);
      } else if (ccType === 2 || ccType === 5) {
        target.stunUntilMs = Math.max(target.stunUntilMs, this.simTimeMs + ccMs);
        this.pushEvent(collectVisualEvents, { frameIndex: this.frameIndex, kind: 'damage_text', x: target.x, z: target.z, color: '#fde047', text: ccType === 5 ? '击飞!' : '眩晕!' });
      } else if (ccType === 3) {
        target.silenceUntilMs = Math.max(target.silenceUntilMs, this.simTimeMs + ccMs);
        this.pushEvent(collectVisualEvents, { frameIndex: this.frameIndex, kind: 'damage_text', x: target.x, z: target.z, color: '#e879f9', text: '沉默!' });
      } else if (ccType === 4) {
        target.rootUntilMs = Math.max(target.rootUntilMs, this.simTimeMs + ccMs);
        this.pushEvent(collectVisualEvents, { frameIndex: this.frameIndex, kind: 'damage_text', x: target.x, z: target.z, color: '#facc15', text: '禁锢!' });
      }
    }

    if (target.recalling && finalDmg > 0) {
      target.recalling = false;
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'damage_text',
        x: target.x,
        z: target.z,
        color: '#fb923c',
        text: '回城被打断!',
      });
    } else {
      target.recalling = false;
    }
    const srcKey = attacker ? `hero_${attacker.seat}` : envSource ? envSource.key : 'env_unknown';
    const srcName = attacker
      ? `${getHeroDef(attacker.heroId).name}${attacker.isBot ? '' : ` (${attacker.nickname})`}`
      : envSource
        ? envSource.name
        : '敌方单位';
    const srcKind: 'hero' | 'turret' | 'minion' | 'jungle' = attacker
      ? 'hero'
      : envSource
        ? envSource.kind
        : 'minion';

    if (finalDmg > 0) {
      target.hp -= finalDmg;
      // 记录最近 15 秒承伤明细，用于死亡时展示清晰“死亡回放 / 承伤构成”
      const cutoff = this.simTimeMs - 15_000;
      if (target.recentDamageLog.length > 0 && target.recentDamageLog[0].atMs < cutoff) {
        target.recentDamageLog = target.recentDamageLog.filter((e) => e.atMs >= cutoff);
      }
      target.recentDamageLog.push({
        atMs: this.simTimeMs,
        sourceKey: srcKey,
        sourceName: srcName,
        sourceKind: srcKind,
        heroId: attacker?.heroId,
        dmgType,
        amount: finalDmg,
      });
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'damage_text',
        x: target.x,
        z: target.z,
        seat: attackerSeat,
        targetSeat: target.seat,
        emphasis: finalDmg >= 220 ? 'crit' : 'normal',
        color: dmgType === 3 ? '#ffffff' : dmgType === 2 ? '#c084fc' : '#fb923c',
        text: `-${finalDmg}`,
      });
    } else if (shieldAbsorbed > 0) {
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'damage_text',
        x: target.x,
        z: target.z,
        seat: attackerSeat,
        targetSeat: target.seat,
        color: '#cbd5e1',
        text: `护盾 -${shieldAbsorbed}`,
      });
    }

    if (attacker) {
      attacker.heroDamage += finalDmg;
      // 吸血
      const lsPct = this.getHeroStats(attacker).lifestealPct;
      if (lsPct > 0 && dmgType === 1 && finalDmg > 0) {
        attacker.hp = Math.min(attacker.maxHp, attacker.hp + Math.trunc((finalDmg * lsPct) / 100));
      }
      target.lastDamagedBySeat = attacker.seat;
      target.lastDamagedByMs = this.simTimeMs;
      const existingAssist = target.recentAssisters.find((a) => a.seat === attacker.seat);
      if (existingAssist) {
        existingAssist.atMs = this.simTimeMs;
      } else {
        target.recentAssisters.push({ seat: attacker.seat, atMs: this.simTimeMs });
      }

      // 安妮 E 熔岩护盾火焰反伤（受到敌方英雄攻击时反弹法术伤害）
      if (target.thornsUntilMs > this.simTimeMs && attacker.alive && attacker.seat !== target.seat && finalDmg > 0) {
        const thornsDmg = 28 + target.level * 5;
        attacker.hp = Math.max(1, attacker.hp - thornsDmg);
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: 'damage_text',
          x: attacker.x,
          z: attacker.z,
          seat: target.seat,
          targetSeat: attacker.seat,
          color: '#fb923c',
          text: `反伤 -${thornsDmg}`,
        });
      }
      // 防御塔经典仇恨机制：在敌方防御塔射程内伤害敌方英雄，立刻拉起防御塔仇恨！
      for (let ti = 0; ti < this.turrets.length; ti++) {
        const tower = this.turrets[ti];
        if (
          tower.alive &&
          tower.tier < 4 &&
          tower.team === target.team &&
          distFp(attacker.x, attacker.z, tower.x, tower.z) <= tower.rangeFp
        ) {
          tower.targetEntityId = attacker.entityId;
        }
      }
    }

    if (target.hp <= 0) {
      // 守护天使（212）触发原地 50% 血复活（180s CD）
      if (target.items.includes(212) && this.simTimeMs >= target.gaCooldownUntilMs) {
        target.gaCooldownUntilMs = this.simTimeMs + 180_000;
        target.hp = Math.trunc(target.maxHp / 2);
        target.stunUntilMs = this.simTimeMs + 1200;
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: 'meteor_slam',
          x: target.x,
          z: target.z,
          radiusFp: 3200,
          color: '#fde047',
          text: '守护天使复活!',
        });
        return false;
      }

      // 阵亡灵魂破碎爆发特效
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'skill_hit',
        x: target.x,
        z: target.z,
        radiusFp: 3400,
        color: target.team === 1 ? '#38bdf8' : '#ef4444',
      });
      target.alive = false;
      target.hp = 0;
      target.deaths += 1;
      const baseRespawnMs = 8000 + target.level * 2500;
      target.respawnTimerMs = this.suddenDeath ? Math.trunc((baseRespawnMs * 150) / 100) : baseRespawnMs;

      // 聚合本次死亡前 15 秒内的所有承伤来源明细（按伤害降序排列）
      const recapCutoff = this.simTimeMs - 15_000;
      const recapMap = new Map<
        string,
        {
          sourceKey: string;
          sourceName: string;
          sourceKind: 'hero' | 'turret' | 'minion' | 'jungle';
          heroId?: number;
          physicalDmg: number;
          magicDmg: number;
          trueDmg: number;
          totalDmg: number;
          isKiller: boolean;
        }
      >();
      let firstHitMs = this.simTimeMs;
      let totalTaken = 0;
      for (let li = 0; li < target.recentDamageLog.length; li++) {
        const entry = target.recentDamageLog[li];
        if (entry.atMs < recapCutoff) continue;
        if (entry.atMs < firstHitMs) firstHitMs = entry.atMs;
        totalTaken += entry.amount;
        let rec = recapMap.get(entry.sourceKey);
        if (!rec) {
          rec = {
            sourceKey: entry.sourceKey,
            sourceName: entry.sourceName,
            sourceKind: entry.sourceKind,
            heroId: entry.heroId,
            physicalDmg: 0,
            magicDmg: 0,
            trueDmg: 0,
            totalDmg: 0,
            isKiller: entry.sourceKey === srcKey,
          };
          recapMap.set(entry.sourceKey, rec);
        }
        if (entry.dmgType === 2) rec.magicDmg += entry.amount;
        else if (entry.dmgType === 3) rec.trueDmg += entry.amount;
        else rec.physicalDmg += entry.amount;
        rec.totalDmg += entry.amount;
        if (entry.sourceKey === srcKey) {
          rec.isKiller = true;
        }
      }
      target.lastDeathRecap = Array.from(recapMap.values()).sort((a, b) => b.totalDmg - a.totalDmg);
      target.lastDeathTotalDmg = totalTaken;
      target.lastDeathDurationMs = Math.max(100, this.simTimeMs - firstHitMs);
      target.recentDamageLog = [];

      const killerSeat = attackerSeat >= 0 ? attackerSeat : target.lastDamagedByMs >= this.simTimeMs - 10_000 ? target.lastDamagedBySeat : -1;
      if (killerSeat >= 0) {
        const killer = this.heroes[killerSeat];
        killer.kills += 1;
        killer.gold += 300;
        killer.totalGold += 300;
        this.grantExp(killer, 260, collectVisualEvents);
        if (killer.team === 1) {
          this.blueKills += 1;
        } else {
          this.redKills += 1;
        }
        // 助攻分发（10 秒内参与伤害的队友）
        for (let ai = 0; ai < target.recentAssisters.length; ai++) {
          const rec = target.recentAssisters[ai];
          if (rec.seat !== killerSeat && rec.atMs >= this.simTimeMs - 10_000) {
            const assister = this.heroes[rec.seat];
            if (assister && assister.team === killer.team) {
              assister.assists += 1;
              assister.gold += 150;
              assister.totalGold += 150;
              this.grantExp(assister, 120, collectVisualEvents);
            }
          }
        }
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: 'kill_banner',
          x: target.x,
          z: target.z,
          team: killer.team,
          seat: killer.seat,
          text: `${killer.nickname} 击杀了 ${target.nickname} (+300g)`,
        });
      }
      target.recentAssisters = [];
      return true;
    }
    return false;
  }

  private dealDamageToMinion(
    attackerSeat: number,
    m: MinionUnit,
    rawDmg: number,
    dmgType: number,
    collectVisualEvents: boolean,
  ): boolean {
    if (!m.alive || rawDmg <= 0) {
      return false;
    }
    const finalDmg = dmgType === 1 ? applyResistDamage(rawDmg, m.armor) : rawDmg;
    m.hp -= finalDmg;
    if (attackerSeat >= 0 && finalDmg > 0) {
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'damage_text',
        x: m.x,
        z: m.z,
        seat: attackerSeat,
        color: dmgType === 3 ? '#ffffff' : dmgType === 2 ? '#c084fc' : '#fdba74',
        text: `-${finalDmg}`,
      });
    }
    if (m.hp <= 0) {
      m.alive = false;
      m.hp = 0;
      const goldReward = m.kind === 'super' ? 65 : m.kind === 'cannon' ? 55 : m.kind === 'melee' ? 24 : 18;
      const expReward = m.kind === 'super' ? 95 : m.kind === 'cannon' ? 80 : 48;
      if (attackerSeat >= 0) {
        const killer = this.heroes[attackerSeat];
        if (killer) {
          killer.creepScore += 1;
          killer.gold += goldReward;
          killer.totalGold += goldReward;
          this.pushEvent(collectVisualEvents, {
            frameIndex: this.frameIndex,
            kind: 'gold_text',
            x: m.x,
            z: m.z,
            color: '#facc15',
            text: `+${goldReward}g`,
            seat: killer.seat,
          });
        }
      }
      // 周围 14m 内敌方阵营存活英雄共享小兵经验
      for (let i = 0; i < this.heroes.length; i++) {
        const h = this.heroes[i];
        if (h.alive && h.team !== m.team && distFp(h.x, h.z, m.x, m.z) <= 14_000) {
          this.grantExp(h, expReward, collectVisualEvents);
        }
      }
      return true;
    }
    return false;
  }

  private dealDamageToJungle(
    attackerSeat: number,
    j: JungleUnit,
    rawDmg: number,
    _dmgType: number,
    collectVisualEvents: boolean,
  ): boolean {
    if (!j.alive || rawDmg <= 0) {
      return false;
    }
    j.hp -= rawDmg;
    if (attackerSeat >= 0 && rawDmg > 0) {
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'damage_text',
        x: j.x,
        z: j.z,
        seat: attackerSeat,
        emphasis: rawDmg >= 220 ? 'crit' : 'normal',
        color: '#fb923c',
        text: `-${rawDmg}`,
      });
    }
    if (attackerSeat >= 0 && this.heroes[attackerSeat]) {
      j.aggroEntityId = this.heroes[attackerSeat].entityId;
    }
    if (j.hp <= 0) {
      j.alive = false;
      j.hp = 0;
      const spec = JUNGLE_CAMP_SPECS.find((s) => s.campId === j.campId);
      j.respawnAtMs = this.simTimeMs + (spec ? spec.respawnSec : 90) * 1000;
      if (attackerSeat >= 0) {
        const killer = this.heroes[attackerSeat];
        if (killer) {
          killer.creepScore += 1;
          killer.gold += j.gold;
          killer.totalGold += j.gold;
          this.grantExp(killer, j.exp, collectVisualEvents);
          if (j.kind === 'blue_buff') {
            killer.blueBuffUntilMs = this.simTimeMs + 90_000;
          } else if (j.kind === 'red_buff') {
            killer.redBuffUntilMs = this.simTimeMs + 90_000;
          } else if (j.kind === 'dragon') {
            if (killer.team === 1) {
              this.blueDragonStacks += 1;
            } else {
              this.redDragonStacks += 1;
            }
            this.pushEvent(collectVisualEvents, {
              frameIndex: this.frameIndex,
              kind: 'epic_kill',
              x: j.x,
              z: j.z,
              team: killer.team,
              text: `${killer.team === 1 ? '蓝方' : '红方'} 击杀了元素巨龙！全队永久双攻+8%`,
            });
          } else if (j.kind === 'baron') {
            for (let hi = 0; hi < this.heroes.length; hi++) {
              const ally = this.heroes[hi];
              if (ally.team === killer.team) {
                ally.baronUntilMs = this.simTimeMs + 90_000;
                ally.gold += 200;
                ally.totalGold += 200;
              }
            }
            this.pushEvent(collectVisualEvents, {
              frameIndex: this.frameIndex,
              kind: 'epic_kill',
              x: j.x,
              z: j.z,
              team: killer.team,
              text: `${killer.team === 1 ? '蓝方' : '红方'} 击杀了纳什男爵！获得90秒男爵之手`,
            });
          }
        }
      }
      return true;
    }
    return false;
  }

  private dealDamageToTurret(
    attackerSeat: number,
    t: TurretUnit,
    rawDmg: number,
    collectVisualEvents: boolean,
  ): boolean {
    if (!t.alive || rawDmg <= 0 || !this.isTurretAttackable(t)) {
      return false;
    }
    // 无敌方小兵在塔下时，防御塔享受 60% 偷塔减伤（水晶枢纽暴露后仅保留轻微保护，且判定范围按 13m 计算避免 rangeFp=0 永不命中）
    const minionCheckRange = t.tier === 4 ? 13_000 : t.rangeFp + 1500;
    const hasEnemyMinionNear = this.minions.some(
      (m) => m.alive && m.team !== t.team && distFp(m.x, m.z, t.x, t.z) <= minionCheckRange,
    );
    const backdoorPct = t.tier === 4 ? 75 : 40;
    const effDmg = applyResistDamage(hasEnemyMinionNear ? rawDmg : Math.trunc((rawDmg * backdoorPct) / 100), t.armor);
    t.hp -= effDmg;
    if (attackerSeat >= 0 && effDmg > 0) {
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'damage_text',
        x: t.x,
        z: t.z,
        seat: attackerSeat,
        color: '#fde047',
        text: `-${effDmg}`,
      });
    }
    if (t.hp <= 0) {
      t.alive = false;
      t.hp = 0;
      t.targetEntityId = 0;
      const attackerTeam = t.team === 1 ? 2 : 1;
      if (t.tier < 4) {
        if (attackerSeat >= 0 && this.heroes[attackerSeat]) {
          this.heroes[attackerSeat].towersDestroyed += 1;
        }
        // 推塔全队奖金 +180g
        for (let hi = 0; hi < this.heroes.length; hi++) {
          const ally = this.heroes[hi];
          if (ally.team === attackerTeam) {
            ally.gold += 180;
            ally.totalGold += 180;
          }
        }
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: 'tower_destroy',
          x: t.x,
          z: t.z,
          team: attackerTeam,
          text: `${attackerTeam === 1 ? '蓝方' : '红方'} 摧毁了一座防御塔！`,
        });
      }
      return true;
    }
    return false;
  }

  private grantExp(h: HeroUnit, exp: number, collectVisualEvents: boolean): void {
    if (h.level >= MAX_HERO_LEVEL) {
      return;
    }
    h.exp += exp;
    while (h.level < MAX_HERO_LEVEL && h.exp >= LEVEL_EXP_THRESHOLDS[h.level + 1]) {
      h.level += 1;
      h.skillPoints += 1;
      this.recalcHeroMaxHpMp(h, true);
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'level_up',
        x: h.x,
        z: h.z,
        seat: h.seat,
        text: `LV.${h.level}`,
      });
    }
  }

  private levelUpSkill(h: HeroUnit, slot: number): void {
    if (h.skillPoints <= 0 || slot < 0 || slot > 3) {
      return;
    }
    if (slot === 3) {
      const maxR = h.level >= 10 ? 3 : h.level >= 7 ? 2 : h.level >= 4 ? 1 : 0;
      if (h.skillLevels[3] >= maxR) {
        return;
      }
    } else if (h.skillLevels[slot] >= 5) {
      return;
    }
    h.skillLevels[slot] += 1;
    h.skillPoints -= 1;
  }

  private buyItem(h: HeroUnit, itemId: number, collectVisualEvents = false): void {
    if (h.items.length >= 6) {
      return;
    }
    // 同一件装备限购 1 件；且鞋类装备（201/202）最多穿戴 1 双
    if (h.items.includes(itemId)) {
      return;
    }
    const itemDef = getItemDef(itemId);
    if (!itemDef || h.gold < itemDef.price) {
      return;
    }
    if (
      itemDef.iconKey.startsWith('boots_') &&
      h.items.some((ownedId) => getItemDef(ownedId)?.iconKey.startsWith('boots_'))
    ) {
      return;
    }
    // 在己方基地广场（28m 商店范围）或死亡复活期间均可购买/出售
    if (h.alive && !isInShopRange(h.team, h.x, h.z)) {
      return;
    }
    h.gold -= itemDef.price;
    h.items.push(itemId);
    this.recalcHeroMaxHpMp(h, true);
    this.pushEvent(collectVisualEvents, {
      frameIndex: this.frameIndex,
      kind: 'buff_aura',
      x: h.x,
      z: h.z,
      radiusFp: 2400,
      color: '#fbbf24',
      text: `购入 ${itemDef.name}`,
    });
  }

  private sellItem(h: HeroUnit, bagSlot: number): void {
    if (bagSlot < 0 || bagSlot >= h.items.length) {
      return;
    }
    if (h.alive && !isInShopRange(h.team, h.x, h.z)) {
      return;
    }
    const itemId = h.items[bagSlot];
    const itemDef = getItemDef(itemId);
    h.items.splice(bagSlot, 1);
    if (itemDef) {
      h.gold += Math.trunc((itemDef.price * 70) / 100);
    }
    this.recalcHeroMaxHpMp(h, false);
  }

  isTurretAttackable(t: TurretUnit): boolean {
    if (!t.alive) {
      return false;
    }
    if (t.prereqIds.length === 0) {
      return true;
    }
    // 经典 LOL 规则：水晶枢纽（tier=4）必须等两座门牙塔全部被推掉后才能受到攻击；
    // 门牙塔（tier=3）只需任意一路高地塔倒塌即可开放攻击。
    if (t.tier === 4) {
      for (let i = 0; i < t.prereqIds.length; i++) {
        const reqId = t.prereqIds[i];
        const prereq = this.turrets.find((other) => other.specId === reqId);
        if (prereq && prereq.alive) {
          return false;
        }
      }
      return true;
    }
    for (let i = 0; i < t.prereqIds.length; i++) {
      const reqId = t.prereqIds[i];
      const prereq = this.turrets.find((other) => other.specId === reqId);
      if (!prereq || !prereq.alive) {
        return true;
      }
    }
    return false;
  }

  // 诺克萨斯之手出血被动：叠加 1~5 层流血，刷新 5 秒持续时间；叠满 5 层触发血怒（+30% 攻击力）
  private applyDariusBleed(dariusSeat: number, victim: HeroUnit, collectVisualEvents: boolean): void {
    const darius = this.heroes[dariusSeat];
    if (!darius || !victim.alive || darius.heroId !== 102) {
      return;
    }
    const prevStacks = victim.bleedUntilMs > this.simTimeMs ? victim.bleedStacks : 0;
    const nextStacks = Math.min(5, prevStacks + 1);
    victim.bleedStacks = nextStacks;
    victim.bleedUntilMs = this.simTimeMs + 5000;
    victim.bleedSourceSeat = dariusSeat;
    if (nextStacks === 5) {
      darius.noxianMightUntilMs = this.simTimeMs + 5000;
      if (prevStacks < 5) {
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: 'buff_aura',
          x: victim.x,
          z: victim.z,
          radiusFp: 2600,
          color: '#dc2626',
        });
        this.pushEvent(collectVisualEvents, {
          frameIndex: this.frameIndex,
          kind: 'damage_text',
          x: victim.x,
          z: victim.z,
          seat: dariusSeat,
          targetSeat: victim.seat,
          emphasis: 'crit',
          color: '#ef4444',
          text: '血怒 5层!',
        });
      }
    }
  }

  private applyDirectBasicHit(
    attacker: HeroUnit,
    target: { entityId: number; kind: 'hero' | 'minion' | 'jungle' | 'turret'; ref: any },
    rawDmg: number,
    ccType: number,
    ccMs: number,
    collectVisualEvents: boolean,
  ): void {
    if (target.kind === 'hero') {
      const victim = target.ref as HeroUnit;
      const killed = this.dealDamageToHero(attacker.seat, victim, rawDmg, 1, ccType, ccMs, collectVisualEvents);
      // 诺克普攻 / W 叠加出血被动；若 W 击杀目标返还 50% W 冷却
      if (attacker.heroId === 102) {
        this.applyDariusBleed(attacker.seat, victim, collectVisualEvents);
        if (killed && attacker.skillCooldownMs[1] > 0) {
          attacker.skillCooldownMs[1] = Math.trunc(attacker.skillCooldownMs[1] / 2);
        }
      }
    } else if (target.kind === 'minion') {
      const killed = this.dealDamageToMinion(attacker.seat, target.ref as MinionUnit, rawDmg, 1, collectVisualEvents);
      if (attacker.heroId === 102 && killed && attacker.skillCooldownMs[1] > 0) {
        attacker.skillCooldownMs[1] = Math.trunc(attacker.skillCooldownMs[1] / 2);
      }
    } else if (target.kind === 'jungle') {
      this.dealDamageToJungle(attacker.seat, target.ref as JungleUnit, rawDmg, 1, collectVisualEvents);
    } else if (target.kind === 'turret') {
      this.dealDamageToTurret(attacker.seat, target.ref as TurretUnit, rawDmg, collectVisualEvents);
    }

    // 熔岩巨像 W 雷霆拍击：4 秒内普攻触发 3.5m 范围顺劈物理伤害！
    if (attacker.heroId === 109 && attacker.focusBuffUntilMs > this.simTimeMs) {
      const cleaveDmg = Math.max(25, Math.trunc(rawDmg * 0.45));
      const tx = target.ref.x;
      const tz = target.ref.z;
      this.pushEvent(collectVisualEvents, {
        frameIndex: this.frameIndex,
        kind: 'skill_hit',
        x: tx,
        z: tz,
        radiusFp: 3400,
        color: '#f97316',
      });
      for (let hi = 0; hi < this.heroes.length; hi++) {
        const eh = this.heroes[hi];
        if (eh.alive && eh.team !== attacker.team && eh.entityId !== target.entityId && distFp(tx, tz, eh.x, eh.z) <= 3500) {
          this.dealDamageToHero(attacker.seat, eh, cleaveDmg, 1, 0, 0, collectVisualEvents);
        }
      }
      for (let mi = 0; mi < this.minions.length; mi++) {
        const em = this.minions[mi];
        if (em.alive && em.team !== attacker.team && em.entityId !== target.entityId && distFp(tx, tz, em.x, em.z) <= 3500) {
          this.dealDamageToMinion(attacker.seat, em, cleaveDmg, 1, collectVisualEvents);
        }
      }
    }
  }

  private applyMinionAttack(
    m: MinionUnit,
    target: { entityId: number; x: number; z: number; kind: 'hero' | 'minion' | 'turret'; ref: any },
    collectVisualEvents: boolean,
  ): void {
    // 远程法师兵发射发光魔法弹，炮车发射抛物线铁质炮弹（真实追踪子弹，不再画激光直线）
    if (m.kind === 'ranged' || m.kind === 'cannon') {
      const dir = normalizeDirFp(target.x - m.x, target.z - m.z);
      this.projectiles.push({
        entityId: this.allocEntityId(),
        ownerEntityId: m.entityId,
        ownerSeat: -1,
        team: m.team,
        kind: m.kind === 'cannon' ? 'cannon' : 'minion',
        skillId: 0,
        x: m.x,
        z: m.z,
        prevX: m.x,
        prevZ: m.z,
        startX: m.x,
        startZ: m.z,
        initDistFp: Math.max(1000, distFp(m.x, m.z, target.x, target.z)),
        dirX: dir.nx,
        dirZ: dir.nz,
        speedFp: m.kind === 'cannon' ? 14_500 : 12_500,
        radiusFp: m.kind === 'cannon' ? 500 : 350,
        remainingRangeFp: 16_000,
        targetEntityId: target.entityId,
        damage: m.attack,
        damageType: 1,
        ccType: 0,
        ccDurationMs: 0,
        pierceLeft: 1,
        hitEntityIds: [],
        color: m.team === 1 ? '#60a5fa' : '#f87171',
        alive: true,
      });
      return;
    }
    if (target.kind === 'hero') {
      const mLabel = m.kind === 'super' ? '敌方超级兵' : '敌方近战兵';
      this.dealDamageToHero(-1, target.ref as HeroUnit, m.attack, 1, 0, 0, collectVisualEvents, {
        key: `minion_${m.kind}`,
        name: mLabel,
        kind: 'minion',
      });
    } else if (target.kind === 'minion') {
      this.dealDamageToMinion(-1, target.ref as MinionUnit, m.attack, 1, collectVisualEvents);
    } else if (target.kind === 'turret') {
      this.dealDamageToTurret(-1, target.ref as TurretUnit, m.attack, collectVisualEvents);
    }
  }

  private findAttackableById(
    entityId: number,
    attackerTeam: number,
  ): { entityId: number; x: number; z: number; radiusFp: number; kind: 'hero' | 'minion' | 'jungle' | 'turret'; ref: any } | null {
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      if (h.entityId === entityId && h.alive && h.team !== attackerTeam) {
        return { entityId: h.entityId, x: h.x, z: h.z, radiusFp: h.radiusFp, kind: 'hero', ref: h };
      }
    }
    for (let i = 0; i < this.minions.length; i++) {
      const m = this.minions[i];
      if (m.entityId === entityId && m.alive && m.team !== attackerTeam) {
        return { entityId: m.entityId, x: m.x, z: m.z, radiusFp: m.radiusFp, kind: 'minion', ref: m };
      }
    }
    for (let i = 0; i < this.jungles.length; i++) {
      const j = this.jungles[i];
      if (j.entityId === entityId && j.alive) {
        return { entityId: j.entityId, x: j.x, z: j.z, radiusFp: j.radiusFp, kind: 'jungle', ref: j };
      }
    }
    for (let i = 0; i < this.turrets.length; i++) {
      const t = this.turrets[i];
      if (t.entityId === entityId && t.alive && t.team !== attackerTeam && this.isTurretAttackable(t)) {
        return { entityId: t.entityId, x: t.x, z: t.z, radiusFp: t.radiusFp, kind: 'turret', ref: t };
      }
    }
    return null;
  }

  private findAnyUnitPos(entityId: number): { x: number; z: number; radiusFp: number } | null {
    for (let i = 0; i < this.heroes.length; i++) {
      if (this.heroes[i].entityId === entityId && this.heroes[i].alive) {
        return this.heroes[i];
      }
    }
    for (let i = 0; i < this.minions.length; i++) {
      if (this.minions[i].entityId === entityId && this.minions[i].alive) {
        return this.minions[i];
      }
    }
    for (let i = 0; i < this.jungles.length; i++) {
      if (this.jungles[i].entityId === entityId && this.jungles[i].alive) {
        return this.jungles[i];
      }
    }
    for (let i = 0; i < this.turrets.length; i++) {
      if (this.turrets[i].entityId === entityId && this.turrets[i].alive) {
        return this.turrets[i];
      }
    }
    for (let i = 0; i < this.summons.length; i++) {
      if (this.summons[i].entityId === entityId && this.summons[i].alive) {
        return this.summons[i];
      }
    }
    return null;
  }

  private findNearestHostileForHero(h: HeroUnit, rangeFp: number): { entityId: number } | null {
    let bestId = 0;
    let bestDist = rangeFp;
    for (let i = 0; i < this.heroes.length; i++) {
      const other = this.heroes[i];
      if (!other.alive || other.team === h.team) {
        continue;
      }
      if (!this.vision.isUnitVisibleToTeam(h.team, other.team, other.x, other.z, other.bushId, other.revealedUntilMs, this.simTimeMs)) {
        continue;
      }
      const d = distFp(h.x, h.z, other.x, other.z);
      if (d < bestDist) {
        bestDist = d;
        bestId = other.entityId;
      }
    }
    if (bestId > 0) {
      return { entityId: bestId };
    }
    for (let i = 0; i < this.minions.length; i++) {
      const m = this.minions[i];
      if (!m.alive || m.team === h.team) {
        continue;
      }
      const d = distFp(h.x, h.z, m.x, m.z);
      if (d < bestDist) {
        bestDist = d;
        bestId = m.entityId;
      }
    }
    if (bestId > 0) {
      return { entityId: bestId };
    }
    for (let i = 0; i < this.turrets.length; i++) {
      const t = this.turrets[i];
      if (!t.alive || t.team === h.team || !this.isTurretAttackable(t)) {
        continue;
      }
      const d = distFp(h.x, h.z, t.x, t.z);
      if (d < bestDist + 2000) {
        bestDist = d;
        bestId = t.entityId;
      }
    }
    return bestId > 0 ? { entityId: bestId } : null;
  }

  private findNearestHostileForMinion(
    m: MinionUnit,
    rangeFp: number,
  ): { entityId: number; x: number; z: number; radiusFp: number; kind: 'hero' | 'minion' | 'turret'; ref: any } | null {
    let bestDist = rangeFp;
    let best: { entityId: number; x: number; z: number; radiusFp: number; kind: 'hero' | 'minion' | 'turret'; ref: any } | null = null;
    for (let i = 0; i < this.minions.length; i++) {
      const o = this.minions[i];
      if (!o.alive || o.team === m.team) {
        continue;
      }
      const d = distFp(m.x, m.z, o.x, o.z);
      if (d < bestDist) {
        bestDist = d;
        best = { entityId: o.entityId, x: o.x, z: o.z, radiusFp: o.radiusFp, kind: 'minion', ref: o };
      }
    }
    if (best) {
      return best;
    }
    for (let i = 0; i < this.turrets.length; i++) {
      const t = this.turrets[i];
      if (!t.alive || t.team === m.team || !this.isTurretAttackable(t)) {
        continue;
      }
      const d = distFp(m.x, m.z, t.x, t.z);
      if (d < bestDist + 2500) {
        bestDist = d;
        best = { entityId: t.entityId, x: t.x, z: t.z, radiusFp: t.radiusFp, kind: 'turret', ref: t };
      }
    }
    if (best) {
      return best;
    }
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      if (!h.alive || h.team === m.team) {
        continue;
      }
      const d = distFp(m.x, m.z, h.x, h.z);
      if (d < bestDist) {
        bestDist = d;
        best = { entityId: h.entityId, x: h.x, z: h.z, radiusFp: h.radiusFp, kind: 'hero', ref: h };
      }
    }
    return best;
  }

  private findTurretTargetById(
    t: TurretUnit,
    entityId: number,
  ): { entityId: number; x: number; z: number; isHero: boolean; hero?: HeroUnit; minion?: MinionUnit; summon?: SummonUnit } | null {
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      if (h.entityId === entityId && h.alive && h.team !== t.team && distFp(t.x, t.z, h.x, h.z) <= t.rangeFp) {
        return { entityId: h.entityId, x: h.x, z: h.z, isHero: true, hero: h };
      }
    }
    for (let i = 0; i < this.minions.length; i++) {
      const m = this.minions[i];
      if (m.entityId === entityId && m.alive && m.team !== t.team && distFp(t.x, t.z, m.x, m.z) <= t.rangeFp) {
        return { entityId: m.entityId, x: m.x, z: m.z, isHero: false, minion: m };
      }
    }
    for (let i = 0; i < this.summons.length; i++) {
      const s = this.summons[i];
      if (s.entityId === entityId && s.alive && s.team !== t.team && distFp(t.x, t.z, s.x, s.z) <= t.rangeFp) {
        return { entityId: s.entityId, x: s.x, z: s.z, isHero: false, summon: s };
      }
    }
    return null;
  }

  // 防御塔优先仇恨：炮车/超级兵 -> 近战兵 -> 远程兵 -> 召唤物 -> 敌方英雄
  private selectTurretTarget(
    t: TurretUnit,
  ): { entityId: number; x: number; z: number; isHero: boolean; hero?: HeroUnit; minion?: MinionUnit; summon?: SummonUnit } | null {
    let bestMinion: MinionUnit | null = null;
    let bestPriority = -1;
    let bestDist = t.rangeFp + 1;
    for (let i = 0; i < this.minions.length; i++) {
      const m = this.minions[i];
      if (!m.alive || m.team === t.team) {
        continue;
      }
      const d = distFp(t.x, t.z, m.x, m.z);
      if (d <= t.rangeFp) {
        const prio = m.kind === 'super' || m.kind === 'cannon' ? 3 : m.kind === 'melee' ? 2 : 1;
        if (prio > bestPriority || (prio === bestPriority && d < bestDist)) {
          bestPriority = prio;
          bestDist = d;
          bestMinion = m;
        }
      }
    }
    if (bestMinion) {
      return { entityId: bestMinion.entityId, x: bestMinion.x, z: bestMinion.z, isHero: false, minion: bestMinion };
    }
    for (let i = 0; i < this.summons.length; i++) {
      const s = this.summons[i];
      if (s.alive && s.team !== t.team && distFp(t.x, t.z, s.x, s.z) <= t.rangeFp) {
        return { entityId: s.entityId, x: s.x, z: s.z, isHero: false, summon: s };
      }
    }
    for (let i = 0; i < this.heroes.length; i++) {
      const h = this.heroes[i];
      if (h.alive && h.team !== t.team && distFp(t.x, t.z, h.x, h.z) <= t.rangeFp) {
        return { entityId: h.entityId, x: h.x, z: h.z, isHero: true, hero: h };
      }
    }
    return null;
  }

  // ==================== 哈希、战绩上报与 10s 回放快照 ====================

  computeStateHash(): number {
    return computeMobaStateHash(this.frameIndex, this.rng.getState(), this.heroes, this.turrets);
  }

  getBattleStats(): Array<{
    seat: number;
    heroLevel: number;
    kills: number;
    deaths: number;
    assists: number;
    creepScore: number;
    totalGold: number;
    heroDamage: number;
    towersDestroyed: number;
    items: number[];
  }> {
    return this.heroes.map((h) => ({
      seat: h.seat,
      heroLevel: h.level,
      kills: h.kills,
      deaths: h.deaths,
      assists: h.assists,
      creepScore: h.creepScore,
      totalGold: h.totalGold,
      heroDamage: h.heroDamage,
      towersDestroyed: h.towersDestroyed,
      items: h.items.slice(),
    }));
  }

  exportSnapshot(): MobaSimSnapshot {
    return JSON.parse(
      JSON.stringify({
        frameIndex: this.frameIndex,
        simTimeMs: this.simTimeMs,
        rngState: this.rng.getState(),
        nextEntityId: this.nextEntityId,
        waveCount: this.waveCount,
        nextWaveAtMs: this.nextWaveAtMs,
        suddenDeath: this.suddenDeath,
        blueDragonStacks: this.blueDragonStacks,
        redDragonStacks: this.redDragonStacks,
        blueKills: this.blueKills,
        redKills: this.redKills,
        winnerTeam: this.winnerTeam,
        endReason: this.endReason,
        heroes: this.heroes,
        minions: this.minions,
        jungles: this.jungles,
        turrets: this.turrets,
        projectiles: this.projectiles,
        zones: this.zones,
        summons: this.summons,
      }),
    ) as MobaSimSnapshot;
  }

  restoreSnapshot(snapshot: MobaSimSnapshot): void {
    const clone = JSON.parse(JSON.stringify(snapshot)) as MobaSimSnapshot;
    this.frameIndex = clone.frameIndex;
    this.simTimeMs = clone.simTimeMs;
    this.rng.setState(clone.rngState);
    this.nextEntityId = clone.nextEntityId;
    this.waveCount = clone.waveCount;
    this.nextWaveAtMs = clone.nextWaveAtMs;
    this.suddenDeath = clone.suddenDeath;
    this.blueDragonStacks = clone.blueDragonStacks;
    this.redDragonStacks = clone.redDragonStacks;
    this.blueKills = clone.blueKills;
    this.redKills = clone.redKills;
    this.winnerTeam = clone.winnerTeam;
    this.endReason = clone.endReason;
    this.heroes = clone.heroes;
    this.minions = clone.minions;
    this.jungles = clone.jungles;
    this.turrets = clone.turrets;
    this.projectiles = clone.projectiles;
    this.zones = clone.zones;
    this.summons = clone.summons;
    this.visualEvents.length = 0;
    this.vision.recompute(this.heroes, this.minions, this.turrets, this.zones, this.summons);
  }
}
