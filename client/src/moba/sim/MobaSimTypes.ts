// 5v5 英雄峡谷确定性逻辑核全量状态结构与可序列化快照类型

export interface SeatInitInput {
  seat: number;
  team: number; // 1=蓝 2=红
  roleSlot: number; // 1=上 2=野 3=中 4=射 5=辅
  isBot: boolean;
  playerId: string;
  nickname: string;
  heroId: number;
  summonerD: number; // 1=闪现 2=治疗
  summonerF: number;
}

export interface MatchInitInput {
  roomId: string;
  replayId: string;
  modeType: number; // 1=Bot 2=Custom 3=PvpMatch
  aiDifficulty: number; // 1=Easy 2=Normal 3=Hard
  matchSeed: number;
  tickMs: number;
  seats: SeatInitInput[];
}

export interface FrameCmdInput {
  seat: number;
  cmdType: number;
  param1: number;
  param2: number;
  param3: number;
}

export interface FrameDataInput {
  frameIndex: number;
  cmds: FrameCmdInput[];
}

export interface IncomingDamageEntry {
  atMs: number;
  sourceKey: string;
  sourceName: string;
  sourceKind: 'hero' | 'turret' | 'minion' | 'jungle';
  heroId?: number;
  dmgType: number; // 1物理 2法术 3真实
  amount: number;
}

export interface DeathRecapEntry {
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

export interface HeroUnit {
  entityId: number;
  seat: number;
  team: number;
  roleSlot: number;
  isBot: boolean;
  aiTakeover: boolean;
  playerId: string;
  nickname: string;
  heroId: number;
  summonerD: number;
  summonerF: number;

  x: number;
  z: number;
  prevX: number;
  prevZ: number;
  facingDeg10: number;
  radiusFp: number;

  level: number;
  exp: number;
  skillPoints: number;
  skillLevels: [number, number, number, number];
  skillCooldownMs: [number, number, number, number];
  summonerCooldownMs: [number, number];

  hp: number;
  maxHp: number;
  mp: number;
  maxMp: number;
  shield: number;
  shieldUntilMs: number;

  gold: number;
  totalGold: number;
  items: number[];

  alive: boolean;
  respawnTimerMs: number;
  kills: number;
  deaths: number;
  assists: number;
  creepScore: number;
  heroDamage: number;
  towersDestroyed: number;

  // 控制与增益态（毫秒剩余时长或截止逻辑时间）
  stunUntilMs: number;
  rootUntilMs: number;
  silenceUntilMs: number;
  slowUntilMs: number;
  slowPct: number;
  hasteUntilMs: number;
  hastePct: number;
  dmgReduceUntilMs: number;
  dmgReducePct: number;
  thornsUntilMs: number; // 安妮 E 熔岩护盾反伤
  focusBuffUntilMs: number; // 艾希 Q 4 秒持续箭雨 / 石头人 W 4 秒持续顺劈护甲
  bleedStacks: number; // 诺手出血被动层数（0..5，满 5 层触发血怒）
  bleedUntilMs: number;
  bleedTickTimerMs: number;
  bleedSourceSeat: number;
  noxianMightUntilMs: number; // 诺手触发满层血怒后 +30% 攻击力 5 秒
  deathMarkUntilMs: number; // 影刃 R 死亡印记倒计时展示
  empoweredAttackUntilMs: number;
  empoweredBonusDmg: number;
  empoweredCcType: number;
  empoweredCcMs: number;
  spinUntilMs: number;
  spinTickTimerMs: number;
  spinSkillLevel: number;
  baronUntilMs: number;
  blueBuffUntilMs: number;
  redBuffUntilMs: number;
  gaCooldownUntilMs: number;
  ludenCooldownUntilMs: number;
  passiveStacks: number; // 例如烈焰萝莉 4 层眩晕 / 圣枪双连发

  // 移动、普攻、回城与草丛视野态
  moveTargetX: number;
  moveTargetZ: number;
  hasMoveTarget: boolean;
  attackMove: boolean;
  attackTargetEntityId: number;
  attackCooldownMs: number;
  attackAnimMs: number;
  castAnimMs: number;
  recalling: boolean;
  recallRemainingMs: number;
  bushId: number;
  revealedUntilMs: number;
  lastDamagedBySeat: number;
  lastDamagedByMs: number;
  recentAssisters: Array<{ seat: number; atMs: number }>;
  recentDamageLog: IncomingDamageEntry[];
  lastDeathRecap: DeathRecapEntry[];
  lastDeathTotalDmg: number;
  lastDeathDurationMs: number;

  // AI 内部决策节流计时
  aiNextThinkMs: number;
  aiLane: number;
}

export interface MinionUnit {
  entityId: number;
  team: number;
  lane: number; // 1=Top 2=Mid 3=Bot
  kind: 'melee' | 'ranged' | 'cannon' | 'super';
  x: number;
  z: number;
  prevX: number;
  prevZ: number;
  facingDeg10: number;
  radiusFp: number;
  hp: number;
  maxHp: number;
  attack: number;
  armor: number;
  rangeFp: number;
  moveSpeed: number;
  waypointIdx: number;
  attackCooldownMs: number;
  alive: boolean;
  bushId: number;
  revealedUntilMs: number;
}

export interface JungleUnit {
  entityId: number;
  campId: number;
  kind: 'blue_buff' | 'red_buff' | 'wolves' | 'raptors' | 'dragon' | 'baron';
  name: string;
  homeX: number;
  homeZ: number;
  x: number;
  z: number;
  prevX: number;
  prevZ: number;
  facingDeg10: number;
  radiusFp: number;
  hp: number;
  maxHp: number;
  attack: number;
  gold: number;
  exp: number;
  alive: boolean;
  respawnAtMs: number;
  aggroEntityId: number;
  attackCooldownMs: number;
}

export interface TurretUnit {
  entityId: number;
  specId: string;
  team: number;
  lane: number;
  tier: number; // 1=外塔 2=高地塔 3=门牙塔 4=水晶
  x: number;
  z: number;
  radiusFp: number;
  hp: number;
  maxHp: number;
  attack: number;
  armor: number;
  rangeFp: number;
  prereqIds: string[];
  alive: boolean;
  targetEntityId: number;
  consecutiveHeroHits: number;
  attackCooldownMs: number;
}

export interface ProjectileUnit {
  entityId: number;
  ownerEntityId: number;
  ownerSeat: number;
  team: number;
  kind: 'basic' | 'skill' | 'turret' | 'minion' | 'cannon';
  skillId: number;
  x: number;
  z: number;
  prevX: number;
  prevZ: number;
  startX?: number;
  startZ?: number;
  initDistFp?: number;
  dirX: number;
  dirZ: number;
  speedFp: number;
  radiusFp: number;
  remainingRangeFp: number;
  targetEntityId: number; // >0 表示追踪弹道，0 表示非指向直线弹道
  damage: number;
  damageType: number; // 1物理 2法术 3真实 4治疗
  ccType: number;
  ccDurationMs: number;
  pierceLeft: number;
  hitEntityIds: number[];
  color: string;
  alive: boolean;
}

export interface ZoneUnit {
  entityId: number;
  ownerEntityId: number;
  ownerSeat: number;
  team: number;
  skillId: number;
  x: number;
  z: number;
  radiusFp: number;
  delayMs: number;
  durationMs: number;
  tickIntervalMs: number;
  tickAccumMs: number;
  damage: number;
  damageType: number;
  ccType: number;
  ccDurationMs: number;
  revealVision: boolean;
  followEntityId?: number; // 若 >0 则区域持续跟随目标单位（如劫 R 死亡印记二段引爆）
  color: string;
  triggered: boolean;
  alive: boolean;
}

export interface SummonUnit {
  entityId: number;
  ownerEntityId: number;
  ownerSeat: number;
  team: number;
  name: string;
  x: number;
  z: number;
  prevX: number;
  prevZ: number;
  facingDeg10: number;
  radiusFp: number;
  hp: number;
  maxHp: number;
  attack: number;
  burnDps: number;
  remainingMs: number;
  attackCooldownMs: number;
  burnTimerMs: number;
  alive: boolean;
}

export interface SimVisualEvent {
  frameIndex: number;
  kind:
    | 'move_click'
    | 'attack_beam'
    | 'melee_slash'
    | 'skill_cast'
    | 'skill_hit'
    | 'cone_wave'
    | 'laser_beam'
    | 'sky_execute'
    | 'dash_trail'
    | 'spin_slash'
    | 'buff_aura'
    | 'meteor_slam'
    | 'damage_text'
    | 'heal_text'
    | 'gold_text'
    | 'kill_banner'
    | 'tower_destroy'
    | 'epic_kill'
    | 'level_up'
    | 'nexus_explode';
  x: number;
  z: number;
  x2?: number;
  z2?: number;
  radiusFp?: number;
  facingDeg10?: number;
  skillId?: number;
  color?: string;
  text?: string;
  team?: number;
  seat?: number;
  targetSeat?: number;
  emphasis?: 'normal' | 'crit' | 'self_hurt';
  heroId?: number;
}

export interface MobaSimSnapshot {
  frameIndex: number;
  simTimeMs: number;
  rngState: number;
  nextEntityId: number;
  waveCount: number;
  nextWaveAtMs: number;
  suddenDeath: boolean;
  blueDragonStacks: number;
  redDragonStacks: number;
  blueKills: number;
  redKills: number;
  winnerTeam: number;
  endReason: number;
  heroes: HeroUnit[];
  minions: MinionUnit[];
  jungles: JungleUnit[];
  turrets: TurretUnit[];
  projectiles: ProjectileUnit[];
  zones: ZoneUnit[];
  summons: SummonUnit[];
}
